// The main account: one Mobi account that is only used to look things up (search, profiles, group members, follower
// lists) and to be edited (name, picture). It is never used for views, likes, follows or comments, so it cannot get limited.
// Stored in .main.json and mirrored to your database, so every computer on the licence has it.
const fs = require('fs');
const path = require('path');
const mt = require('./mt');
const cloud = require('./cloud');

const FILE = path.join(__dirname, '.main.json');
let main = null;
try { main = JSON.parse(fs.readFileSync(FILE, 'utf8')); } catch {}
// The account you are signed in with is the main account, unless you set a different one.
let sessionOf = () => null;
function setSessionProvider(fn) { sessionOf = fn; }
function fromSession() {
  const s = sessionOf();
  return s && s.token && !s.fromAccounts ? { email: s.email || '', token: s.token, uid: s.uid || '', device: s.device, nickname: s.nickname || '', password: '', session: true } : null;
}
const cur = () => (main && main.token ? main : fromSession());

function save() {
  try { fs.writeFileSync(FILE, JSON.stringify(main || {}, null, 2)); } catch {}
  cloud.push('main', () => (main && main.email ? [main] : []), () => 'main');
}

async function syncFromCloud() {
  const remote = (await cloud.pull('main'))[0];
  if (remote && remote.email && (!main || !main.token || (remote.at || 0) > (main.at || 0))) { main = remote; try { fs.writeFileSync(FILE, JSON.stringify(main, null, 2)); } catch {} }
  cloud.markReady('main');
  await cloud.pushNow('main', main && main.email ? [main] : [], () => 'main');
}

const emailOf = () => { const c = cur(); return c && c.email ? String(c.email).toLowerCase() : ''; };
const isMain = (email) => Boolean(emailOf()) && String(email || '').trim().toLowerCase() === emailOf();

async function login(email, password, useDevice) {
  email = String(email || '').trim();
  if (!email || !password) throw new Error('Email and password are required.');
  const device = useDevice || (main && main.device && main.email === email ? main.device : mt.englishDevice());
  const r = await mt.login(email, password, undefined, device);
  if (!r.ok) throw new Error(r.message || 'Mobi did not accept this email and password.');
  main = { email, password, token: r.token, uid: r.uid, device: r.device || device, at: Date.now() };
  const p = await mt.profile(r.token, undefined, main.device).catch(() => ({}));
  main.uid = main.uid || String(p.data && p.data.id || '');
  main.nickname = (p.data && p.data.nickname) || '';
  save();
  return status();
}

function logout() { main = null; try { fs.unlinkSync(FILE); } catch {} cloud.push('main', () => [], () => 'main'); }

// Run a Mobi call with the main account; if the session was rejected, sign in again once and retry.
async function withToken(fn) {
  const main = cur();
  if (!main) throw new Error('Add the main account first (Profile > Main account).');
  let r = await fn(main.token, main.device);
  const rejected = (x) => x && x.status === 'error' && /token|login|auth|permission/i.test(String(x.message || ''));
  if (rejected(r) && main.password) {
    const l = await mt.login(main.email, main.password, undefined, main.device);
    if (l.ok) { main.token = l.token; main.at = Date.now(); save(); r = await fn(main.token, main.device); }
  }
  return r;
}

const call = (p, extra = {}) => withToken((tk, dev) => mt.call(p, { _token: tk, ...extra }, null, undefined, dev).then((x) => x.data));

function pick(d, keys) { for (const k of keys) if (d && d[k] !== undefined && d[k] !== null && d[k] !== '') return d[k]; return 0; }

// The account's own numbers, read from Mobi: name, picture, points, level, followers, following.
async function status() {
  const main = cur();
  if (!main) return { has: false };
  const out = { has: true, session: Boolean(main.session), email: main.email, uid: main.uid, nickname: main.nickname || '', image: '', points: 0, level: '', followers: 0, following: 0, intro: '' };
  try {
    const [pr, inf] = await Promise.all([
      withToken((tk, dev) => mt.profile(tk, undefined, dev)),
      call('/api/users/info', { user_id: main.uid })
    ]);
    const d = (pr && pr.data) || {}, i = (inf && inf.data) || {};
    out.nickname = d.nickname || i.nickname || out.nickname;
    out.image = i.image_url || d.image_url || '';
    out.points = Number(pick(i, ['attraction', 'points', 'score'])) || 0;
    out.intro = i.intro || i.biography || '';
    out.followers = Number(pick(i, ['followers_count', 'fans_count', 'follower_count', 'fans'])) || 0;
    out.following = Number(pick(i, ['follows_count', 'following_count', 'follow_count'])) || 0;
    out.coupons = Number(d.coupons_count) || 0;
    const med = (i.medals || []).map((m) => m.image_url).filter(Boolean);
    out.badges = med.slice(0, 4);
    main.nickname = out.nickname; main.image = out.image;
    if (!out.followers) { const f = await userList('followers', main.uid, 0); out.followers = f.items.length >= 20 ? 20 : f.items.length; out.followersIsMin = f.next > 0; }
  } catch (e) { out.error = e.message; }
  return out;
}

async function updateProfile({ nickname, image }) {
  const main = cur();
  if (!main) throw new Error('Add the main account first (Profile > Main account).');
  const fields = {};
  if (image && image.length) {
    const up = await mt.uploadImage(main.token, image, { uid: main.uid, device: main.device });
    if (!up.ok) throw new Error(`Picture upload failed: ${up.message}`);
    fields.image_url = up.key;
  }
  if (nickname) fields.nickname = String(nickname).trim().slice(0, 30);
  if (!Object.keys(fields).length) throw new Error('Nothing to change.');
  const r = await mt.updateProfile(main.token, fields, undefined, main.device);
  if (!r.ok) throw new Error(`Mobi refused: ${r.message || 'unknown reason'}`);
  if (fields.nickname) { main.nickname = fields.nickname; save(); }
  return status();
}

/* ---------------- search: text without fonts ---------------- */
// "𝓡𝔶𝓪𝓷", "ＲＹＡＮ", "ⓡⓨⓐⓝ", "ʀʏᴀɴ" and "R̶y̶a̶n̶" all become "ryan", so a search for plain text finds them.
const SMALLCAP = { 'ᴀ': 'a', 'ʙ': 'b', 'ᴄ': 'c', 'ᴅ': 'd', 'ᴇ': 'e', 'ꜰ': 'f', 'ɢ': 'g', 'ʜ': 'h', 'ɪ': 'i', 'ᴊ': 'j', 'ᴋ': 'k', 'ʟ': 'l', 'ᴍ': 'm', 'ɴ': 'n', 'ᴏ': 'o', 'ᴘ': 'p', 'ʀ': 'r', 'ꜱ': 's', 'ᴛ': 't', 'ᴜ': 'u', 'ᴠ': 'v', 'ᴡ': 'w', 'ʏ': 'y', 'ᴢ': 'z' };
const LOOK = { 'а': 'a', 'е': 'e', 'о': 'o', 'р': 'p', 'с': 'c', 'х': 'x', 'у': 'y', 'і': 'i', 'ѕ': 's', 'ј': 'j', 'ø': 'o', 'ł': 'l', 'đ': 'd', 'ß': 'ss', 'æ': 'ae', 'œ': 'oe' };
const NON_WORD = (() => {
  try { return new RegExp('[^\\p{L}\\p{N}]+', 'gu'); }
  catch { return /[^a-z0-9\u00c0-\u024f\u0400-\u04ff\u0e00-\u0e7f\u3040-\u30ff\u4e00-\u9fff]+/g; }
})();
function plain(s) {
  let t = String(s || '').normalize('NFKC').normalize('NFD').replace(/[̀-ͯ᪰-᫿᷀-᷿⃐-⃿︠-︯]/g, '');
  t = Array.from(t).map((c) => SMALLCAP[c] || LOOK[c] || c).join('');
  return t.toLowerCase().replace(NON_WORD, ' ').replace(/\s+/g, ' ').trim();
}

async function searchAuthors(word, page = 0) {
  return withToken((tk, dev) => mt.call('/api/v2/mangatoon-api/search/authors', { _token: tk, word: String(word), page: String(page) }, null, undefined, dev).then((x) => x.data)).then((d) => (Array.isArray(d.data) ? d.data : []).map((u) => ({ id: String(u.user_id || u.id || ''), name: u.nickname || '', image: u.image_url || '', description: u.description || '', src: 'author' })).filter((u) => u.id));
}


// A person's works (comics, novels, chat stories) as sections of cards.
async function works(id) {
  // Mobi only lists a person's works in the viewer's language, so try the common ones until one has results.
  const tries = [['en', 'en_US'], ['id', 'in_ID'], ['fr', 'fr_FR'], ['es', 'es_ES'], ['pt', 'pt_BR'], ['th', 'th_TH'], ['vi', 'vi_VN']];
  for (const [lang, loc] of tries) {
    const d = await withToken((tk, dev) => mt.call('/api/v2/mangatoon-api/userZone/contents', { _token: tk, user_id: String(id) }, null, undefined, { ...dev, _language: lang, _locale: loc }).then((x) => x.data));
    const cards = [];
    for (const sec of Array.isArray(d.data) ? d.data : []) {
      for (const o of Array.isArray(sec.items) ? sec.items : []) {
        cards.push({ id: String(o.content_id || ''), title: String(o.title || ''), image: String(o.image_url || '').replace(/^http:\/\//, 'https://'), views: String(o.watch_count || ''), tags: String(o.subtitle || ''), kind: String(sec.name || '') });
      }
    }
    if (cards.length) return { items: cards, lang };
  }
  return { items: [] };
}

const https = (u) => String(u || '').replace(/^http:\/\//, 'https://');
const postOf = (o) => ({
  id: String(o.id), text: String(o.content || ''), title: String(o.title || ''), at: Number(o.created_at || 0),
  likes: Number(o.like_count || 0), comments: Number(o.comment_count || 0), liked: Boolean(o.is_liked),
  user: { id: String((o.user && o.user.id) || o.user_id || ''), name: String((o.user && o.user.nickname) || ''), image: https(o.user && o.user.image_url) },
  images: (o.images || []).map((i) => https(i.image_middle_url || i.image_min2_url || i.image_min_url)).filter(Boolean).slice(0, 9),
});
// Posts: a person's moments (user id) or the following feed (no id).
const LANGS = [['en', 'en_US'], ['id', 'in_ID'], ['fr', 'fr_FR'], ['es', 'es_ES'], ['pt', 'pt_BR'], ['th', 'th_TH'], ['vi', 'vi_VN']];
// Mobi lists content in the viewer's language, so try the common ones until something comes back.
async function inLangs(path, extra) {
  let d = { data: [] };
  for (const [lang, loc] of LANGS) {
    d = await withToken((tk, dev) => mt.call(path, { _token: tk, ...extra }, null, undefined, { ...dev, _language: lang, _locale: loc }).then((x) => x.data));
    if (Array.isArray(d.data) && d.data.length) return d;
  }
  return d;
}
async function posts(id, page) {
  const d = id
    ? await inLangs('/api/post/getUserPostList', { list_type: '1', user_id: String(id), page: String(page || 0) })
    : await call('/api/post/feeds', { page: String(page || 0) });
  return { items: (Array.isArray(d.data) ? d.data : []).map(postOf), next: d.next_page || 0 };
}
// Posts under one hashtag (topic). defined_type: new, hot, recommend or excellent.
async function topicPosts(id, type, page) {
  const d = await call('/api/post/list', { topic_id: String(id), defined_type: String(type || 'new'), page: String(page || 0) });
  return { items: (Array.isArray(d.data) ? d.data : []).map(postOf), next: d.next_page || 0 };
}
// Search books and the hot words shown under the search box.
async function find(word, page) {
  const d = await call('/api/v2/mangatoon-api/search/list', { word: String(word), type: '0', page: String(page || 0) });
  const items = (Array.isArray(d.data) ? d.data : []).map((o) => ({ id: String(o.id), title: String(o.title || ''), image: https(o.image_url || o.cover), desc: String(o.description || ''), watch: Number(o.watch_count || 0), likes: Number(o.like_count || 0), score: Number(o.score || 0), comments: Number(o.comment_count || 0) }));
  return { items, next: d.next_page || 0, total: Number(d.total_count || 0) };
}
async function hotWords() {
  const d = await call('/api/search/hotWords', {});
  return { words: (Array.isArray(d.data) ? d.data : []).map((w) => (typeof w === 'string' ? w : String(w.word || w.name || ''))).filter(Boolean) };
}

// Write a text post as the main account, or delete one of its posts.
const form = (o) => Object.entries(o).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&');
const YT = /(?:youtu\.be\/|youtube\.com\/(?:watch\?v=|shorts\/|embed\/|live\/))([A-Za-z0-9_-]{6,})/;
// A post: text, plus pictures (base64), a YouTube link, a recommended book, topics (hashtags).
async function createPost({ text, images, youtube, work, topics } = {}) {
  const t = String(text || '').trim();
  const fields = { content: t.slice(0, 2000), content_id: String(work || 0), topic_ids: (topics || []).join(',') };
  const pics = Array.isArray(images) ? images.slice(0, 9) : [];
  const yt = String(youtube || '').trim();
  if (yt) {
    const k = yt.match(YT);
    fields.youtube_video_id = k ? k[1] : yt;
    fields.type = '3';
  } else if (pics.length) {
    const cur0 = cur();
    if (!cur0) throw new Error('Add the main account first.');
    const list = [];
    for (const b64 of pics) {
      const bytes = Buffer.from(String(b64).replace(/^data:[^,]+,/, ''), 'base64');
      const up = await mt.uploadImage(cur0.token, bytes, { uid: cur0.uid, device: cur0.device });
      if (!up.ok) throw new Error('Picture upload failed: ' + up.message);
      list.push({ path: up.key, width: 0, height: 0, size: bytes.length });
    }
    fields.images = JSON.stringify(list);
    fields.type = '1';
  } else {
    if (!t && !work) throw new Error('Write something first.');
    fields.type = work ? '2' : '1';
  }
  const d = await withToken((tk, dev) => mt.call('/api/post/create', { _token: tk }, form(fields), undefined, dev).then((x) => x.data));
  if (d.status !== 'success') throw new Error(d.message || 'Mobi did not accept the post.');
  const x = d.data || {};
  return { ok: true, id: String(x.id || x.post_id || d.id || '') };
}
// Hashtags (topics): the hot list, or a search.
async function topics(word) {
  const w = String(word || '').trim();
  const d = w ? await call('/api/post/searchTopic', { word: w }) : await call('/api/post/hotTopics', {});
  return { items: (Array.isArray(d.data) ? d.data : []).map((o) => ({ id: String(o.id), name: String(o.name || '') })).filter((o) => o.name) };
}
// What the main account read lately (the Library page).
async function library() {
  const d = await call('/api/v2/mangatoon-api/contentReadHistory/getHistories', {});
  const out = [];
  for (const o of Array.isArray(d.data) ? d.data : []) {
    const c = o.content || o;
    out.push({ id: String(c.content_id || c.id || o.content_id || ''), title: String(c.title || c.content_title || o.title || ''), image: https(c.image_url || c.cover_url || c.cover || o.image_url || ''), sub: String(o.episode_title || o.last_read_episode_title || (o.episode_weight ? 'Ep. ' + o.episode_weight : '') || '') });
  }
  return { items: out.filter((x) => x.title) };
}

// Comments under a post, with the first replies of each. The mentioned people are kept so the app can show them.
const commentOf = (c) => ({
  id: String(c.id), text: String(c.content || ''), at: Number(c.created_at || 0), likes: Number(c.like_count || 0), replies: Number(c.reply_count || 0), liked: Boolean(c.is_liked),
  author: Boolean(c.is_author), user: { id: String((c.user && c.user.id) || ''), name: String((c.user && c.user.nickname) || ''), image: https(c.user && c.user.image_url) },
  replyTo: c.mentioned_user_info ? String(c.mentioned_user_info.nickname || '') : '',
  recent: (Array.isArray(c.recent_replies) ? c.recent_replies : []).map((r) => ({ id: String(r.id), text: String(r.content || ''), at: Number(r.created_at || 0), likes: Number(r.like_count || 0), liked: Boolean(r.is_liked), user: { id: String((r.user && r.user.id) || ''), name: String((r.user && r.user.nickname) || ''), image: https(r.user && r.user.image_url) }, replyTo: r.mentioned_user_info ? String(r.mentioned_user_info.nickname || '') : '' })),
});
async function postComments(id, page = 0) {
  const d = await withToken((tk, dev) => mt.call('/api/postComments/index', { _token: tk, content_id: String(id), type: '1', page: String(page) }, null, undefined, dev).then((x) => x.data));
  if (d.status && d.status !== 'success') throw new Error(d.message || 'Could not read the comments.');
  return { items: (Array.isArray(d.data) ? d.data : []).map(commentOf), next: d.next_page || 0 };
}
async function commentReplies(postId, commentId, page = 0) {
  const d = await withToken((tk, dev) => mt.call('/api/postComments/detail', { _token: tk, content_id: String(postId), comment_id: String(commentId), type: '1', page: String(page) }, null, undefined, dev).then((x) => x.data));
  if (d.status && d.status !== 'success') throw new Error(d.message || 'Could not read the replies.');
  const list = Array.isArray(d.data) ? d.data : [];
  return { items: list.map((r) => ({ ...commentOf(r), replyTo: r.mentioned_user_info ? String(r.mentioned_user_info.nickname || '') : '' })), next: d.next_page || 0 };
}
// text may contain @Name; mentions = [{name, id}] for the people tagged with @.
async function writeComment({ postId, text, commentId, replyId, mentions }) {
  text = String(text || '').trim();
  if (!text) throw new Error('Write something first.');
  const tags = (Array.isArray(mentions) ? mentions : []).filter((x) => x && x.id && text.includes('@' + x.name)).map((x) => ({ content: '@' + x.name, user_id: Number(x.id) }));
  const body = { content_id: String(postId), content: text };
  if (commentId) { body.comment_id = String(commentId); body.reply_id = String(replyId || '-1'); }
  if (tags.length) body.mentioned_users_json = JSON.stringify(tags);
  const r = await withToken((tk, dev) => mt.call(commentId ? '/api/postComments/reply' : '/api/postComments/create', { _token: tk }, form(body), undefined, dev).then((x) => x.data));
  if (r.status !== 'success') throw new Error(r.message || 'Not accepted.');
  return { ok: true };
}
async function likeComment({ id, postId, commentId, on, reply }) {
  const path = reply ? (on ? '/api/postComments/likeReply' : '/api/postComments/unlikeReply') : (on ? '/api/postComments/like' : '/api/postComments/unlike');
  const body = reply ? { comment_id: String(commentId), reply_id: String(id), content_id: String(postId) } : { comment_id: String(id), content_id: String(postId) };
  const r = await withToken((tk, dev) => mt.call(path, { _token: tk }, form(body), undefined, dev).then((x) => x.data));
  if (r.status !== 'success') throw new Error(r.message || 'Not accepted.');
  return { ok: true };
}
// Messages from Mobi itself (announcements, rewards) for the main account.
async function notices() {
  const d = await withToken((tk, dev) => mt.call('/api/SystemMessages/index', { _token: tk }, null, undefined, dev).then((x) => x.data));
  if (d.status && d.status !== 'success') throw new Error(d.message || 'Could not read the notices.');
  return { items: (Array.isArray(d.data) ? d.data : []).map((n) => ({ id: String(n.id), title: String(n.title || ''), text: String(n.content || ''), url: String(n.click_url || '') })) };
}
async function likePost(id, on) {
  const r = await withToken((tk, dev) => mt.call(on ? '/api/post/like' : '/api/post/unLike', { _token: tk }, form({ post_id: String(id) }), undefined, dev).then((x) => x.data));
  if (r.status !== 'success') throw new Error(r.message || 'Not accepted.');
  return { ok: true };
}
async function blockUser(id, on) {
  const r = await withToken((tk, dev) => mt.call(on ? '/api/relationship/block' : '/api/relationship/unBlock', { _token: tk }, form({ user_id: String(id) }), undefined, dev).then((x) => x.data));
  if (r.status !== 'success') throw new Error(r.message || 'Not accepted.');
  return { ok: true };
}
// The people the main account has blocked. Mobi has no endpoint for who has blocked you, so that list is not possible.
async function blockList(page = 0) {
  const d = await call('/api/relationship/blacklist', { page: String(page) });
  const items = (Array.isArray(d.data) ? d.data : []).map((u) => ({ id: String(u.id || u.user_id || ''), name: u.nickname || '', image: u.image_url || '' })).filter((u) => u.id);
  return { items, next: Number(d.next_page) || 0 };
}
// Story language of the main account: Mobi shows works and posts in this language.
function language() { const m = cur(); const d = (m && m.device) || {}; return { lang: d._locale === 'zh_TW' ? 'tw' : d._language || 'en' }; }
function setLanguage(lang) {
  const m = cur(); if (!m) throw new Error('Add the main account first.');
  const map = { en: 'en_US', id: 'in_ID', vi: 'vi_VN', th: 'th_TH', es: 'es_ES', pt: 'pt_BR', fr: 'fr_FR', ar: 'ar_SA', de: 'de_DE', it: 'it_IT', nl: 'nl_NL', zh: 'zh_CN', tw: 'zh_TW' };
  if (!map[lang]) throw new Error('Unknown language');
  m.device = { ...(m.device || mt.englishDevice()), _language: lang === 'tw' ? 'zh' : lang, _locale: map[lang] };
  save();
  return language();
}
async function deletePost(id) {
  const d = await withToken((tk, dev) => mt.call('/api/post/delete', { _token: tk }, form({ id: String(id) }), undefined, dev).then((x) => x.data));
  if (d.status !== 'success') throw new Error(d.message || 'Could not delete.');
  return { ok: true };
}

async function userInfo(id) {
  const d = await call('/api/users/info', { user_id: String(id) });
  if (d.status !== 'success') throw new Error(d.message || 'User not found');
  const i = d.data || {};
  const out = {
    id: String(i.id || id), name: i.nickname || '', image: i.image_url || '', intro: i.intro || i.biography || '',
    points: Number(pick(i, ['attraction', 'points', 'score'])) || 0,
    followers: Number(pick(i, ['followers_count', 'fans_count', 'follower_count', 'fans'])) || 0,
    following: Number(pick(i, ['follows_count', 'following_count', 'follow_count'])) || 0,
    isFollowing: Boolean(i.is_following), badges: (i.medals || []).map((m) => m.image_url).filter(Boolean).slice(0, 4), raw: undefined,
    cover: String(i.big_image_url || i.original_image_url || '').replace(/^http:\/\//, 'https://'), frame: String(i.avatar_box_url || '').replace(/^http:\/\//, 'https://'),
    gender: Number(i.gender || 0), vip: Number(i.vip_level || 0), chat: String(i.conversation_id || ''), mutual: Boolean(i.is_mutual_following),
    // is_blocking = you blocked them; is_blocked = they blocked you (Mobi has no list of the second kind, only this per-person flag)
    blockedThem: Boolean(i.is_blocking || i.is_black), blockedYou: Boolean(i.is_blocked)
  };
  noteBlockedBy(String(i.id || id), out.name, out.image, out.blockedYou);
  return out;
}

// --- who has blocked the main account. Mobi has no list for this, so we find them one by one: from every profile we
// open, and from a slow sweep of the people in your groups. A profile's is_blocked flag means that person blocked you.
const blockedBy = new Map();
const blkScan = { running: false, done: 0, total: 0, progress: '', at: 0 };
function noteBlockedBy(id, name, image, yes) {
  id = String(id || ''); if (!id) return;
  if (yes) { const e = blockedBy.get(id) || { id, at: Date.now() }; if (name) e.name = name; if (image) e.image = image; blockedBy.set(id, e); }
  else blockedBy.delete(id);
}
function blockedByList() { return [...blockedBy.values()].sort((a, b) => (b.at || 0) - (a.at || 0)).map((e) => ({ id: e.id, name: e.name || '', image: e.image || '', at: e.at || 0 })); }
function blockedByStatus() { return { running: blkScan.running, done: blkScan.done, total: blkScan.total, found: blockedBy.size, progress: blkScan.progress, at: blkScan.at }; }
function stopBlockedByScan() { blkScan.running = false; return blockedByStatus(); }
async function scanBlockedBy() {
  if (blkScan.running) return blockedByStatus();
  blkScan.running = true; blkScan.done = 0; blkScan.total = 0; blkScan.progress = 'Reading your groups…';
  (async () => {
    try {
      if (!members.at && !members.building) await buildMembers();
      while (members.building) await new Promise((r) => setTimeout(r, 1000));
      const list = members.list.slice();
      blkScan.total = list.length;
      for (const u of list) {
        if (!blkScan.running) break;
        try { await userInfo(u.id); } catch {}
        blkScan.done++; blkScan.at = Date.now();
        blkScan.progress = `Checked ${blkScan.done} of ${blkScan.total} group members, ${blockedBy.size} found`;
        await new Promise((r) => setTimeout(r, 400));   // slow on purpose: Mobi flags fast lookups
      }
      blkScan.progress = `Done. ${blockedBy.size} people have blocked you.`;
    } catch (e) { blkScan.progress = e.message || 'Could not finish the scan.'; }
    blkScan.running = false; blkScan.at = Date.now();
  })();
  return blockedByStatus();
}

async function userList(kind, id, page = 0) {
  const d = await call(kind === 'followers' ? '/api/relationship/followers' : '/api/relationship/follows', { user_id: String(id), page: String(page) });
  const items = (Array.isArray(d.data) ? d.data : []).map((u) => ({ id: String(u.id || u.user_id || ''), name: u.nickname || '', image: u.image_url || '', following: Boolean(u.is_following) })).filter((u) => u.id);
  return { items, next: Number(d.next_page) || 0 };
}

/* ---------------- groups: every member of every group the main account joined, in one list ---------------- */
let members = { at: 0, building: false, groups: [], list: [], progress: '', error: '' };

async function buildMembers() {
  if (members.building) return;
  members.building = true; members.error = ''; members.progress = 'Reading your groups…';
  try {
    const gl = await withToken((tk, dev) => mt.call('/api/feeds/getGroupChatList', { _token: tk }, null, undefined, dev).then((x) => x.data));
    const groups = [];
    for (const sec of Array.isArray(gl.data) ? gl.data : []) for (const g of sec.list || []) if (g.conversation_id) groups.push({ id: String(g.conversation_id), name: g.name || '' });
    const byId = new Map();
    let gi = 0;
    for (const g of groups) {
      gi++;
      let n = 0;
      let token = '', same = 0;
      for (let pg = 0; pg < 400; pg++) {
        members.progress = `Group ${gi} of ${groups.length}: ${g.name || g.id} (${n} members read)`;
        const d = await call('/api/feeds/getParticipants', token ? { conversation_id: g.id, page_token: token } : { conversation_id: g.id });
        const rows = Array.isArray(d.data) ? d.data : [];
        let fresh = 0;
        for (const u of rows) {
          const id = String(u.id || u.user_id || '');
          if (!id) continue;
          let e = byId.get(id);
          if (!e) { e = { id, name: u.nickname || '', image: u.image_url || '', groups: [], key: plain(u.nickname) }; byId.set(id, e); fresh++; }
          if (!e.groups.includes(g.name)) e.groups.push(g.name);
          n++;
        }
        const next = d.next_page_token !== undefined && d.next_page_token !== null ? String(d.next_page_token) : '';
        same = fresh ? 0 : same + 1;
        if (!d.has_more || !next || next === token || same >= 3 || !rows.length) break;
        token = next;
      }
      g.members = n;
    }
    members.groups = groups; members.list = [...byId.values()]; members.at = Date.now();
    members.progress = `${members.list.length} people in ${groups.length} groups`;
  } catch (e) { members.error = e.message; members.progress = ''; }
  members.building = false;
}

function membersStatus() { return { at: members.at, building: members.building, groups: members.groups.length, people: members.list.length, progress: members.progress, error: members.error }; }

function searchMembers(q, limit = 40) {
  const w = plain(q);
  if (!w) return [];
  const words = w.split(' ');
  return members.list.filter((u) => words.every((x) => u.key.includes(x))).slice(0, limit).map((u) => ({ id: u.id, name: u.name, image: u.image, description: u.groups.slice(0, 2).join(', '), src: 'group' }));
}

// One search for everything: authors on Mobi plus the people in your groups, no duplicates.
async function search(q, scope = 'all') {
  const out = [], seen = new Set();
  const add = (list) => { for (const u of list) if (!seen.has(u.id)) { seen.add(u.id); out.push(u); } };
  if (scope === 'all' || scope === 'members') { if (!members.at && !members.building) buildMembers(); add(searchMembers(q)); }
  if (scope === 'all' || scope === 'authors') { try { add(await searchAuthors(q)); } catch (e) { if (scope === 'authors') throw e; } }
  return out;
}

async function comments(contentId, episodeId, page = 0) {
  return withToken((tk, dev) => mt.listComments(tk, contentId, episodeId, page)).then((r) => (Array.isArray(r) ? r : []));
}

module.exports = { notices, postComments, commentReplies, writeComment, likeComment, stored: () => (main && main.token ? main : null), setSessionProvider, comments, syncFromCloud, login, logout, status, updateProfile, isMain, emailOf, search, searchAuthors, userInfo, works, createPost, deletePost, topics, library, likePost, blockUser, blockList, blockedByList, blockedByStatus, scanBlockedBy, stopBlockedByScan, language, setLanguage, posts, topicPosts, find, hotWords, userList, buildMembers, membersStatus, plain };
