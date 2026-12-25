// Groups: list the groups an account is in, list the ranked groups to join, join one / many / all with one or more
// accounts, read the history Mobi still serves (a cache about a day old, REST has no live chat) and send a message.
const mt = require('./mt');

const enc = encodeURIComponent;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let getAccounts = () => [];                          // set by the server: (emails | 'all') => [{ email, token, device, password, nickname, main }]
const setAccountProvider = (fn) => { getAccounts = fn; };

const authBad = (r) => r && r.status === 'error' && /login|token|auth/i.test(String(r.message || ''));
const LOCALES = { en: 'en_US', id: 'id_ID', es: 'es_MX', pt: 'pt_BR', fr: 'fr_FR', de: 'de_DE', th: 'th_TH', vi: 'vi_VN', ar: 'ar_SA' };
// The language the phone reports is the "server" Mobi answers from: each language has its own group ranking.
const asLang = (dev, lang) => (lang && LOCALES[lang] ? { ...dev, _language: lang, _locale: LOCALES[lang] } : dev);
async function call(a, p, extra, body, lang) {
  const go = async () => (await mt.call(p, { _token: a.token, ...(extra || {}) }, body === undefined ? null : body, undefined, asLang(a.device, lang))).data || {};
  const tk = a.token; let r = await go();
  if (authBad(r) && a.password) {
    if (a.token === tk) { try { const l = await mt.login(a.email, a.password, undefined, a.device); if (l.ok) a.token = l.token; } catch {} }
    r = await go();
  }
  return r;
}
const pick = (emails) => { const list = getAccounts(emails); return list[0] || null; };

// ----- lists (short server cache so scrolling the app does not hit Mobi every time)
const cache = new Map();
const fresh = async (key, ttl, fn) => {
  const c = cache.get(key); if (c && Date.now() - c.at < ttl) return c.v;
  const v = await fn(); cache.set(key, { at: Date.now(), v }); return v;
};

async function list(email, lang) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  lang = LOCALES[lang] ? String(lang) : '';
  return fresh('list:' + a.email + ':' + lang, 30000, async () => {
    const gl = await call(a, '/api/feeds/getGroupChatList', {});
    if (gl.status === 'error') throw new Error(gl.message || 'Could not read the groups.');
    const joined = []; (Array.isArray(gl.data) ? gl.data : []).forEach((s) => (s.list || []).forEach((g) => joined.push({ id: g.conversation_id, name: g.name, image: g.image_url || '', at: g.created_at || 0 })));
    const ids = new Set(joined.map((g) => g.id));
    // the ranking comes in pages of 50 (page 0, 1, ...); keep going until a page is empty
    const rows = [];
    for (let p = 0; p < 8; p++) {
      const rk = await call(a, '/api/groupChat/groupChatRank', { page: String(p) }, undefined, lang);
      const part = Array.isArray(rk.data) ? rk.data : [];
      if (!part.length) break;
      rows.push(...part);
    }
    const seen = new Set();
    const rank = rows.filter((x) => x.group_id && !seen.has(x.group_id) && seen.add(x.group_id)).map((x) => ({ id: x.group_id, rank: Number(x.index || 0), name: String(x.name || '').trim(), image: x.image_url || '', members: Number(x.chat_user_count || 0), full: !!x.is_full, joined: !!x.is_joined || ids.has(x.group_id) }));
    // teach the grabber which language code these group ids belong to, so it can name its server numbers
    try { require('./grabber').learnCodes(lang || 'en', [...joined.map((g) => g.id), ...rank.map((r) => r.id)]); } catch {}
    return { account: a.email, joined, rank, lang: lang || 'en', at: Date.now() };
  });
}

// ----- joining (a background job: it keeps going when the app is closed)
const job = { running: false, total: 0, done: 0, ok: 0, failed: 0, already: 0, log: [], startedAt: 0, note: '' };
const jlog = (e) => { job.log.unshift({ at: Date.now(), ...e }); if (job.log.length > 60) job.log.length = 60; };

async function joinOne(a, id, lang) {
  const r = await call(a, '/api/feeds/join', {}, `conversation_id=${enc(id)}&remarks=`, lang);
  if (r.status === 'success') return { ok: true };
  const msg = String(r.message || '');
  if (/already/i.test(msg)) return { already: true, msg };
  return { ok: false, msg: msg || 'Rejected' };
}

function stopJoin() { if (job.running) { job.stop = true; job.note = 'Stopped'; } return jobStatus(); }
async function startJoin({ ids, emails, lang }) {
  lang = LOCALES[lang] ? String(lang) : '';
  if (job.running) throw new Error('A join is already running.');
  const accts = getAccounts(emails === 'all' || !emails ? 'all' : emails);
  if (!accts.length) throw new Error('Pick at least one logged-in account.');
  // which groups: given ids, or every ranked group the account is not in yet
  const plans = [];
  for (const a of accts) {
    let gids = Array.isArray(ids) && ids.length ? ids.slice() : null;
    const l = await list(a.email, lang).catch(() => null);
    if (!gids) gids = ((l && l.rank) || []).filter((g) => !g.joined && !g.full).map((g) => g.id);
    else if (l) { const have = new Set(l.joined.map((g) => g.id)); gids = gids.filter((g) => !have.has(g)); }
    plans.push({ a, gids });
  }
  Object.assign(job, { stop: false, running: true, total: plans.reduce((n, p) => n + p.gids.length, 0), done: 0, ok: 0, failed: 0, already: 0, log: [], startedAt: Date.now(), note: '' });
  (async () => {
    // accounts run side by side, each account joins one group at a time (gentle on Mobi)
    await Promise.all(plans.map(async ({ a, gids }) => {
      for (const id of gids) {
        if (job.stop) break;
        try {
          const r = await joinOne(a, id, lang);
          if (r.ok) { job.ok++; jlog({ account: a.email, id, ok: true }); }
          else if (r.already) { job.already++; }
          else { job.failed++; jlog({ account: a.email, id, ok: false, msg: String(r.msg || '').slice(0, 80) }); }
        } catch (e) { job.failed++; jlog({ account: a.email, id, ok: false, msg: e.message }); }
        job.done++;
        await sleep(450);
      }
      for (const k of [...cache.keys()]) if (k.startsWith('list:' + a.email)) cache.delete(k);
    }));
    job.running = false;
  })().catch((e) => { job.running = false; job.note = e.message; });
  return jobStatus();
}
const jobStatus = () => ({ ...job });

// ----- history and sending
// Chats come from the live message feed: syncMessage with no group id returns every joined group's messages, and min_id (the last message's id
// string) moves it forward, so a poll that has nothing new is one tiny call. The first walk reads the last day (about 12 s), then it stays current.
const feeds = new Map();               // account email -> { cursor, by: Map(conversation -> last messages), p, at }
async function feedAdvance(a) {
  let f = feeds.get(a.email); if (!f) { f = { cursor: '', by: new Map(), p: null, at: 0 }; feeds.set(a.email, f); }
  if (f.p) return f.p;
  if (Date.now() - f.at < 1200) return;
  f.p = (async () => {
    try {
      let more = true, guard = 0;
      while (more && guard++ < 150) {
        const r = await call(a, '/api/feeds/syncMessage', {}, `limit=500&days=1${f.cursor ? '&min_id=' + enc(f.cursor) : ''}`);
        if (r.status && r.status !== 'success') throw new Error(r.message || 'Mobi did not answer.');
        const ms = Array.isArray(r.data) ? r.data : [];
        for (const m of ms) { let arr = f.by.get(m.conversation_id); if (!arr) f.by.set(m.conversation_id, arr = []); arr.push(m); if (arr.length > 300) arr.splice(0, arr.length - 200); }
        if (ms.length) f.cursor = ms[ms.length - 1].id;
        more = Boolean(r.has_more) && ms.length > 0;
      }
      f.at = Date.now();
    } finally { f.p = null; }
  })();
  return f.p;
}
const warm = (email) => { const a = pick(email ? [email] : 'all'); if (a) feedAdvance(a).catch(() => {}); };
const extraOf = (m) => { try { return JSON.parse(m.extra_data || '{}') || {}; } catch { return {}; } };
const rowOf = (m) => {
  const x = extraOf(m); const rp = x.replied_info || null; const mn = x.mentioned_info || null;
  const tb = x.treasure_box || x.treasureBox || null;
  return {
    id: Number(m.message_id || 0), at: Number(m.created_at || 0), type: Number(m.type || 0), from: String(m.from_user_id || ''), text: String(m.title || ''), sub: String(m.subtitle || ''),
    // the sender's own name and picture, when the message carries them, so chats can show them without the member list
    name: String(m.nickname || m.user_name || (m.user && m.user.nickname) || ''),
    senderImage: String(m.clothes || (m.user && m.user.image_url) || '').replace(/^http:\/\//, 'https://'),
    image: m.image_url || m.original_image_url || '', media: m.media_url || '', dur: Number(m.media_duration || 0),
    box: Number(x.treasure_box_id || m.treasure_box_id || (tb && tb.id) || 0) || undefined,
    reply: rp ? { id: Number(rp.replied_id || 0), text: String(rp.replied_text || ''), type: Number(rp.replied_type || 2) } : undefined,
    mentions: mn && Array.isArray(mn.user_ids) ? mn.user_ids.map(String) : undefined
  };
};

// Every message where this account's own id is in mentioned_info, across all joined groups, from the live
// feed the server already keeps, so mentions show without opening each chat first.
async function mentions(email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  await Promise.race([feedAdvance(a), new Promise((r) => setTimeout(r, 30000))]).catch(() => {});
  let me = String(a.uid || '');
  if (!me) { try { const p = await mt.profile(a.token, undefined, a.device); me = String((p && p.data && p.data.id) || ''); if (me) a.uid = me; } catch {} }
  const f = feeds.get(a.email); const out = [];
  if (f && me) f.by.forEach((arr, id) => {
    for (const m of arr) {
      const x = extraOf(m); const mn = x.mentioned_info;
      const ids = mn && Array.isArray(mn.user_ids) ? mn.user_ids.map(String) : [];
      if (ids.includes(me) && String(m.from_user_id) !== me) out.push({ conv: id, id: Number(m.message_id || 0), at: Number(m.created_at || 0), text: String(m.title || ''), from: String(m.from_user_id || ''), name: String(m.nickname || m.user_name || (m.user && m.user.nickname) || ''), image: '' });
    }
  });
  out.sort((x, y) => y.at - x.at);
  const top = out.slice(0, 200);
  // The feed rows carry no sender name, so fill each sender's name and picture from the group's member list (cached).
  const maps = {};
  await Promise.all([...new Set(top.map((o) => o.conv))].slice(0, 40).map(async (id) => {
    try { const mm = await members(id, a.email); const map = {}; for (const u of (mm.items || [])) map[u.id] = u; maps[id] = map; } catch { maps[id] = {}; }
  }));
  for (const o of top) { const u = (maps[o.conv] || {})[o.from]; if (u) { if (!o.name) o.name = u.name; if (u.image) o.image = u.image; } }
  // A sender not in any member list (for example someone who left the group): look them up directly, capped.
  const unknown = [...new Set(top.filter((o) => !o.name).map((o) => o.from))].filter(Boolean).slice(0, 20);
  const info = {};
  await Promise.all(unknown.map(async (uid) => { try { info[uid] = await peerInfo(a, uid); } catch {} }));
  for (const o of top) { if (!o.name && info[o.from]) { o.name = info[o.from].name; if (!o.image && info[o.from].image) o.image = info[o.from].image; } }
  return { account: a.email, me, items: top };
}

async function history(id, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  await Promise.race([feedAdvance(a), new Promise((r) => setTimeout(r, 30000))]).catch(() => {});
  const f = feeds.get(a.email);
  const ms = ((f && f.by.get(id)) || []).map(rowOf).sort((x, y) => x.id - y.id);
  let me = String(a.uid || '');
  if (!me) { try { const p = await mt.profile(a.token, undefined, a.device); me = String((p && p.data && p.data.id) || ''); if (me) a.uid = me; } catch {} }
  // fill in each sender's name and picture from the member list (cached), so no one shows as a bare id
  try {
    const mm = await members(id, email); const map = {};
    for (const u of (mm.items || [])) map[u.id] = u;
    for (const r of ms) { const u = map[r.from]; if (u) { if (!r.name) r.name = u.name; if (!r.senderImage) r.senderImage = u.image; } }
  } catch {}
  return { id, account: a.email, me, messages: ms.slice(-200), at: Date.now(), live: Boolean(f && f.at) };
}

// Who is in a group: id, name and picture, so chats can show the sender. Cached for 10 minutes.
async function members(id, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  return fresh('mem:' + a.email + ':' + id, 10 * 60 * 1000, async () => {
    const out = []; const seen = new Set();
    for (let p = 0; p < 12; p++) {
      const r = await call(a, '/api/feeds/getParticipants', { conversation_id: String(id), page: String(p) });
      const rows = Array.isArray(r.data) ? r.data : [];
      let added = 0;
      // role 1 is the owner (repeated at the top of every page), 2 an admin, 0 a member
      rows.forEach((u) => { const uid = String(u.id || u.user_id || ''); if (uid && !seen.has(uid)) { seen.add(uid); added++; out.push({ id: uid, name: u.nickname || '', image: String(u.image_url || '').replace(/^http:\/\//, 'https://'), role: Number(u.role || 0), level: Number(u.level || 0) }); } });
      if (!added) break;
    }
    out.sort((x, y) => (x.role === 1 ? 0 : x.role > 1 ? 1 : 2) - (y.role === 1 ? 0 : y.role > 1 ? 1 : 2));
    return { id, items: out, total: out.length };
  });
}

// Every conversation the feed has seen (groups, group invitations, system notices): id, last message and when.
async function peerInfo(a, uid) {
  return fresh('peer:' + uid, 24 * 3600 * 1000, async () => {
    const r = await call(a, '/api/users/info', { user_id: String(uid) });
    const i = (r && r.data) || {};
    return { id: String(uid), name: i.nickname || '', image: String(i.image_url || '').replace(/^http:\/\//, 'https://') };
  });
}
async function conversations(email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  await Promise.race([feedAdvance(a), new Promise((r) => setTimeout(r, 30000))]).catch(() => {});
  const f = feeds.get(a.email); const out = [];
  if (f) f.by.forEach((arr, id) => { const m = arr[arr.length - 1]; out.push({ id, at: Number(m.created_at || 0), text: String(m.title || '').slice(0, 80), sub: String(m.subtitle || ''), url: String(m.click_url || ''), n: arr.length }); });
  out.sort((x, y) => y.at - x.at);
  // Private chats are named sc_<their id>_<your id>: show the other person's name and picture.
  for (const c of out.slice(0, 40)) {
    const mm = /^sc_(\d+)_(\d+)$/.exec(c.id); if (!mm) continue;
    try { const p = await peerInfo(a, mm[1]); if (p.name) { c.name = p.name; c.image = p.image; c.peer = p.id; } } catch {}
  }
  return { account: a.email, items: out };
}

// Mobi rejects messages sent in quick succession with a "sending too fast" style notice.
// Spot that and wait it out instead of dropping the message.
function tooFast(r) {
  const m = String((r && r.message) || '').toLowerCase();
  return /too fast|too frequent|frequent|slow down|try again|a moment|wait a|稍后|请稍|频繁|太快|过快/.test(m);
}

async function send(id, text, email, reply) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const t = String(text || '').trim(); if (!t) throw new Error('Write a message first.');
  let body = `conversation_id=${enc(id)}&type=2&title=${enc(t)}`;
  if (reply && reply.id) body += `&replied_id=${enc(reply.id)}&replied_text=${enc(String(reply.text || '').slice(0, 200))}&replied_type=${enc(reply.type || 2)}`;
  let r;
  for (let attempt = 0; ; attempt++) {
    r = await call(a, '/api/feeds/sendMessage', {}, body);
    if (r.status === 'success') break;
    if (attempt < 4 && tooFast(r)) { await sleep(2000 + attempt * 2000); continue; }  // back off and resend
    throw new Error(r.message || 'Mobi did not send it.');
  }
  cache.delete('chat:' + a.email + ':' + id);
  return { ok: true };
}

// Audio and pictures go to Mobi's storage under feeds/<user id>/ first, then are sent as a message that points at the hosted url.
async function upload(a, bytes, ext, type) {
  const cr = (await call(a, '/api/v2/mangatoon-api/common/tencentCredentials', {})).data;
  if (!cr || !cr.credentials) throw new Error('Could not get upload permission.');
  let uid = a.uid; if (!uid) { try { const p = await mt.profile(a.token, undefined, a.device); uid = p && p.data && p.data.id; } catch {} }
  if (!uid) throw new Error('This account has no user id yet.');
  const key = `feeds/${uid}/${Date.now()}${Math.floor(100 + Math.random() * 900)}.${ext}`;
  const up = await mt.cosPut({ host: `${cr.bucket}.cos.${cr.region}.myqcloud.com`, key, bytes, type, creds: cr.credentials });
  if (up.status !== 200) throw new Error('The upload was refused (' + up.status + ').');
  return (cr.domain_name || 'http://up-pic.mangatoon.mobi/') + key;
}

async function voice(id, audio, seconds, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  if (!audio || audio.length < 200) throw new Error('The recording is empty.');
  if (audio.length > 700 * 1024) throw new Error('The recording is too long.');
  const url = await upload(a, audio, 'm4a', 'audio/mp4');
  // the real app sends media_path (not media_url); the server fills media_url from it
  const r = await call(a, '/api/feeds/sendMessage', {}, `conversation_id=${enc(id)}&type=5&media_path=${enc(url)}&media_duration=${Math.max(1, Math.round(seconds || 1))}`);
  if (r.status !== 'success') { try { require('./logs').add('chat', 'Voice not sent: ' + String(r.message || '').slice(0, 120), { email: a.email, conv: id }); } catch {} throw new Error(r.message || 'Mobi did not send it.'); }
  cache.delete('chat:' + a.email + ':' + id);
  return { ok: true };
}

async function image(id, bytes, w, h, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  if (!bytes || bytes.length < 100) throw new Error('The picture is empty.');
  if (bytes.length > 700 * 1024) throw new Error('The picture is too big.');
  const kind = bytes[0] === 0xff ? ['jpeg', 'image/jpeg'] : bytes[0] === 0x89 ? ['png', 'image/png'] : null;
  if (!kind) throw new Error('Use a JPEG or PNG picture.');
  const url = await upload(a, bytes, kind[0], kind[1]);
  // the real app sends image_path (not image_url); the server fills image_url/original_image_url from it
  let body = `conversation_id=${enc(id)}&type=3&image_path=${enc(url)}`;
  if (w > 0 && h > 0) body += `&image_width=${Math.round(w)}&image_height=${Math.round(h)}`;
  const r = await call(a, '/api/feeds/sendMessage', {}, body);
  if (r.status !== 'success') { try { require('./logs').add('chat', 'Picture not sent: ' + String(r.message || '').slice(0, 120), { email: a.email, conv: id }); } catch {} throw new Error(r.message || 'Mobi did not send it.'); }
  cache.delete('chat:' + a.email + ':' + id);
  return { ok: true };
}

// ----- notices: invites and join requests that wait for an answer carry buttons (actions)
async function notices(email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  return fresh('notices:' + a.email, 15000, async () => {
    const r = await call(a, '/api/feeds/groupChatNotices', {});
    const rows = (Array.isArray(r.data) ? r.data : []).map((x) => ({
      id: Number(x.id || 0), conv: x.conversation_id || '', title: String(x.title || ''), text: String(x.description || ''), remarks: String(x.remarks || ''), status: String(x.status_name || ''),
      at: Number(x.created_at || 0), image: x.image_url || '', user: x.user ? { id: x.user.id, name: x.user.nickname || '', image: x.user.image_url || '' } : null,
      actions: (Array.isArray(x.actions) ? x.actions : []).map((b) => ({ action: Number(b.action), label: String(b.name || b.text || b.title || b.label || b.txt || '') })),
    }));
    return { account: a.email, notices: rows, pending: rows.filter((n) => n.actions.length).length, at: Date.now() };
  });
}
async function review(conv, id, action, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const r = await call(a, '/api/feeds/review', {}, `conversation_id=${enc(conv)}&id=${enc(id)}&action=${enc(action)}`);
  cache.delete('notices:' + a.email); for (const k of [...cache.keys()]) if (k.startsWith('list:' + a.email)) cache.delete(k);
  if (r.status !== 'success') throw new Error(r.message || 'Mobi did not accept that.');
  return { ok: true, message: r.message || '' };
}

// ----- group controls (Mobi checks who is allowed; a normal member gets "Permission denied")
// These calls want their fields as signed params, not a form body (that is how the app sends them).
const okOr = (r, what) => { if (r && r.status === 'success') return { ok: true }; const m = String((r && r.message) || '').trim(); throw new Error(m || (r && r.error_code === 403 ? 'Permission denied' : 'Mobi refused the ' + what + '.')); };
function bust(a, id) { for (const k of [...cache.keys()]) if (k.includes(a.email) && (k.includes(id) || k.startsWith('list:') || k.startsWith('mem:'))) cache.delete(k); }

// Delete a message for everyone. Works for your own where the group allows it, and for any message when you are owner or admin.
async function retract(id, messageId, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const r = await call(a, '/api/feeds/retractMessage', { conversation_id: String(id), message_id: String(messageId) });
  bust(a, id); return okOr(r, 'delete');
}
// Remove (kick) one or more members. Owner or admin only.
async function kick(id, userIds, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const ids = (Array.isArray(userIds) ? userIds : [userIds]).join(',');
  const r = await call(a, '/api/feeds/remove', { conversation_id: String(id), user_ids: ids });
  bust(a, id); return okOr(r, 'remove');
}
// Make (action 1) or remove (action 0) an admin. Owner only.
async function setAdmin(id, userIds, on, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const ids = (Array.isArray(userIds) ? userIds : [userIds]).join(',');
  const r = await call(a, '/api/feeds/setAdmin', { conversation_id: String(id), user_ids: ids, action: on ? '1' : '0' });
  bust(a, id); return okOr(r, 'change');
}
// Leave the group.
async function quit(id, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const r = await call(a, '/api/feeds/quit', { conversation_id: String(id) });
  bust(a, id); return okOr(r, 'leave');
}
// Pin (action 1) or unpin (action 0) a message in the group.
async function sticky(id, messageId, on, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const r = await call(a, '/api/feeds/setStickyMessage', { conversation_id: String(id), message_id: String(messageId), action: on ? '1' : '0' });
  bust(a, id); return okOr(r, 'pin');
}
// Mute / unmute on Mobi's side, or set the group notice. Pass only what you are changing.
async function config(id, fields, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const p = { conversation_id: String(id) };
  if (fields.mute !== undefined) p.no_disturbing = fields.mute ? '1' : '0';
  if (fields.notice !== undefined) { p.notice = String(fields.notice); p.sticky_notice = fields.stickyNotice ? '1' : '0'; }
  if (fields.background !== undefined) p.background_path = String(fields.background);
  const r = await call(a, '/api/feeds/updatConversationConfig', p);
  bust(a, id); return okOr(r, 'change');
}

// ---- Gift (treasure) boxes ----
const boxVal = (txt) => { const m = /(\d+)/.exec(String(txt == null ? '' : txt)); return m ? Number(m[1]) : 0; };

// Counts and who took how much. A lucky-packet: total_amount split across total_count slots, type 1 random, 2 equal.
async function boxInfo(id, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const r = await call(a, '/api/treasureBox/detail', { id: String(id), page: '0' });
  if (r.status !== 'success') throw new Error(String(r.message || 'Box not found.'));
  const d = r.data || {};
  const records = (Array.isArray(d.records) ? d.records : []).map((x) => ({
    value: boxVal(x.value != null ? x.value : x.amount),
    at: Number(x.created_at || 0),
    name: String(x.nickname || x.user_name || x.name || ''),
    uid: String(x.user_id || x.uid || ''),
    image: String(x.image_url || x.avatar || '').replace(/^http:\/\//, 'https://'),
  })).sort((p, q) => q.at - p.at);
  const taken = records.reduce((s, x) => s + x.value, 0);
  return { id: String(id), total: Number(d.total_count || 0), opened: Number(d.opened_count || 0), amount: boxVal(d.total_amount != null ? d.total_amount : d.amount), taken, type: Number(d.type || 0), desc: String(d.desc || d.title || ''), records };
}

// Take a box with the chosen account and auto-claim it (open, then receive). Returns the value won.
async function openBox(id, convId, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const r = await call(a, '/api/treasureBox/open', {}, `id=${encodeURIComponent(String(id))}&conversation_id=${encodeURIComponent(String(convId || ''))}`);
  if (r.status !== 'success') throw new Error(String(r.message || 'Could not open the box.'));
  call(a, '/api/treasureBox/receiveRewards', {}, '').catch(() => {});
  let value = 0;
  try { const d = await call(a, '/api/treasureBox/detail', { id: String(id), page: '0' }); const rec = ((d.data && d.data.records) || []).slice().sort((x, y) => Number(y.created_at || 0) - Number(x.created_at || 0))[0]; value = boxVal(rec && rec.value); } catch {}
  bust(a, convId); return { ok: true, value };
}

// Drop (create) a box in a group. type 1 = random (lucky) split, 2 = equal. Spends the account's coins.
async function dropBox(convId, amount, count, type, desc, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const r = await call(a, '/api/treasureBox/send', { conversation_id: String(convId), total_amount: String(amount), total_count: String(count), type: String(type || 1), desc: String(desc || '') });
  bust(a, convId); return okOr(r, 'gift box');
}

// Change the "thank you for the gift box" message after taking one.
async function thankBox(convId, boxId, content, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const r = await call(a, '/api/treasureBox/sendThankYouMessage', { conversation_id: String(convId), treasure_box_id: String(boxId), content: String(content || '') });
  bust(a, convId); return okOr(r, 'thank you');
}

module.exports = { stopJoin, members, warm, conversations, image, voice, notices, review, setAccountProvider, list, startJoin, jobStatus, history, mentions, send, retract, kick, setAdmin, quit, sticky, config, boxInfo, openBox, dropBox, thankBox };
