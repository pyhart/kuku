// Groups: list the groups an account is in, list the ranked groups to join, join one / many / all with one or more
// accounts, read the history Mobi still serves (a cache about a day old, REST has no live chat) and send a message.
const mt = require('./mt');

const enc = encodeURIComponent;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let getAccounts = () => [];                          // set by the server: (emails | 'all') => [{ email, token, device, password, nickname, main }]
const setAccountProvider = (fn) => { getAccounts = fn; };

const authBad = (r) => r && r.status === 'error' && /login|token|auth/i.test(String(r.message || ''));
async function call(a, p, extra, body) {
  const go = async () => (await mt.call(p, { _token: a.token, ...(extra || {}) }, body === undefined ? null : body, undefined, a.device)).data || {};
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

async function list(email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  return fresh('list:' + a.email, 30000, async () => {
    const gl = await call(a, '/api/feeds/getGroupChatList', {});
    if (gl.status === 'error') throw new Error(gl.message || 'Could not read the groups.');
    const joined = []; (Array.isArray(gl.data) ? gl.data : []).forEach((s) => (s.list || []).forEach((g) => joined.push({ id: g.conversation_id, name: g.name, image: g.image_url || '', at: g.created_at || 0 })));
    const ids = new Set(joined.map((g) => g.id));
    // the ranking comes in pages of 50 (page 0, 1, ...); keep going until a page is empty
    const rows = [];
    for (let p = 0; p < 8; p++) {
      const rk = await call(a, '/api/groupChat/groupChatRank', { page: String(p) });
      const part = Array.isArray(rk.data) ? rk.data : [];
      if (!part.length) break;
      rows.push(...part);
    }
    const seen = new Set();
    const rank = rows.filter((x) => x.group_id && !seen.has(x.group_id) && seen.add(x.group_id)).map((x) => ({ id: x.group_id, rank: Number(x.index || 0), name: String(x.name || '').trim(), image: x.image_url || '', members: Number(x.chat_user_count || 0), full: !!x.is_full, joined: !!x.is_joined || ids.has(x.group_id) }));
    return { account: a.email, joined, rank, at: Date.now() };
  });
}

// ----- joining (a background job: it keeps going when the app is closed)
const job = { running: false, total: 0, done: 0, ok: 0, failed: 0, already: 0, log: [], startedAt: 0, note: '' };
const jlog = (e) => { job.log.unshift({ at: Date.now(), ...e }); if (job.log.length > 60) job.log.length = 60; };

async function joinOne(a, id) {
  const r = await call(a, '/api/feeds/join', {}, `conversation_id=${enc(id)}&remarks=`);
  if (r.status === 'success') return { ok: true };
  const msg = String(r.message || '');
  if (/already/i.test(msg)) return { already: true, msg };
  return { ok: false, msg: msg || 'Rejected' };
}

async function startJoin({ ids, emails }) {
  if (job.running) throw new Error('A join is already running.');
  const accts = getAccounts(emails === 'all' || !emails ? 'all' : emails);
  if (!accts.length) throw new Error('Pick at least one logged-in account.');
  // which groups: given ids, or every ranked group the account is not in yet
  const plans = [];
  for (const a of accts) {
    let gids = Array.isArray(ids) && ids.length ? ids.slice() : null;
    const l = await list(a.email).catch(() => null);
    if (!gids) gids = ((l && l.rank) || []).filter((g) => !g.joined && !g.full).map((g) => g.id);
    else if (l) { const have = new Set(l.joined.map((g) => g.id)); gids = gids.filter((g) => !have.has(g)); }
    plans.push({ a, gids });
  }
  Object.assign(job, { running: true, total: plans.reduce((n, p) => n + p.gids.length, 0), done: 0, ok: 0, failed: 0, already: 0, log: [], startedAt: Date.now(), note: '' });
  (async () => {
    // accounts run side by side, each account joins one group at a time (gentle on Mobi)
    await Promise.all(plans.map(async ({ a, gids }) => {
      for (const id of gids) {
        try {
          const r = await joinOne(a, id);
          if (r.ok) { job.ok++; jlog({ account: a.email, id, ok: true }); }
          else if (r.already) { job.already++; }
          else { job.failed++; jlog({ account: a.email, id, ok: false, msg: String(r.msg || '').slice(0, 80) }); }
        } catch (e) { job.failed++; jlog({ account: a.email, id, ok: false, msg: e.message }); }
        job.done++;
        await sleep(450);
      }
      cache.delete('list:' + a.email);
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
  return {
    id: Number(m.message_id || 0), at: Number(m.created_at || 0), type: Number(m.type || 0), from: String(m.from_user_id || ''), text: String(m.title || ''), sub: String(m.subtitle || ''),
    image: m.image_url || m.original_image_url || '', media: m.media_url || '', dur: Number(m.media_duration || 0),
    box: Number(x.treasure_box_id || 0) || undefined,
    reply: rp ? { id: Number(rp.replied_id || 0), text: String(rp.replied_text || ''), type: Number(rp.replied_type || 2) } : undefined,
    mentions: mn && Array.isArray(mn.user_ids) ? mn.user_ids.map(String) : undefined
  };
};

async function history(id, email) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  await Promise.race([feedAdvance(a), new Promise((r) => setTimeout(r, 30000))]).catch(() => {});
  const f = feeds.get(a.email);
  const ms = ((f && f.by.get(id)) || []).map(rowOf).sort((x, y) => x.id - y.id);
  let me = String(a.uid || '');
  if (!me) { try { const p = await mt.profile(a.token, undefined, a.device); me = String((p && p.data && p.data.id) || ''); if (me) a.uid = me; } catch {} }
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
      rows.forEach((u) => { const uid = String(u.id || u.user_id || ''); if (uid && !seen.has(uid)) { seen.add(uid); added++; out.push({ id: uid, name: u.nickname || '', image: u.image_url || '' }); } });
      if (!added) break;
    }
    return { id, items: out };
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

async function send(id, text, email, reply) {
  const a = pick(email ? [email] : 'all'); if (!a) throw new Error('That account is not logged in.');
  const t = String(text || '').trim(); if (!t) throw new Error('Write a message first.');
  let body = `conversation_id=${enc(id)}&type=2&title=${enc(t)}`;
  if (reply && reply.id) body += `&replied_id=${enc(reply.id)}&replied_text=${enc(String(reply.text || '').slice(0, 200))}&replied_type=${enc(reply.type || 2)}`;
  const r = await call(a, '/api/feeds/sendMessage', {}, body);
  if (r.status !== 'success') throw new Error(r.message || 'Mobi did not send it.');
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
  const r = await call(a, '/api/feeds/sendMessage', {}, `conversation_id=${enc(id)}&type=5&media_url=${enc(url)}&media_duration=${Math.max(1, Math.round(seconds || 1))}`);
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
  let body = `conversation_id=${enc(id)}&type=3&image_url=${enc(url)}&original_image_url=${enc(url)}`;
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
  cache.delete('notices:' + a.email); cache.delete('list:' + a.email);
  if (r.status !== 'success') throw new Error(r.message || 'Mobi did not accept that.');
  return { ok: true, message: r.message || '' };
}

module.exports = { members, warm, conversations, image, voice, notices, review, setAccountProvider, list, startJoin, jobStatus, history, send };
