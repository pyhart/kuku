// App login: one owner, an ID and a password. The password is never stored, only a scrypt hash,
// kept in .auth.json (git-ignored) and mirrored to MongoDB so a new computer knows you.
// Sessions are a signed cookie (HttpOnly, SameSite=Strict), so they survive a restart and other websites cannot use them.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const license = require('./keycheck');

const FILE = path.join(__dirname, '.auth.json');
const COOKIE = 'mv_auth';
const MAX_AGE = 30 * 24 * 3600; // seconds

function read() { try { return JSON.parse(fs.readFileSync(FILE, 'utf8')); } catch { return {}; } }
function write(d) { fs.writeFileSync(FILE, JSON.stringify(d, null, 2)); }
function secret() {
  const d = read();
  if (!d.secret) { d.secret = crypto.randomBytes(32).toString('hex'); write(d); }
  return d.secret;
}
const hashPw = (pw, salt) => crypto.scryptSync(String(pw), salt, 64).toString('hex');
const safeEq = (a, b) => { const x = Buffer.from(String(a)), y = Buffer.from(String(b)); return x.length === y.length && crypto.timingSafeEqual(x, y); };
const norm = (id) => String(id || '').trim().toLowerCase();

// Users live in MongoDB (source of truth) and are cached in .auth.json as { users: { id: {salt,hash,role} } }.
// The first user is the admin. Only the admin adds people, renames IDs or resets passwords.
function users() {
  const d = read();
  if (!d.users) {                                   // older file: one owner, becomes the admin
    d.users = d.user ? { [d.user.id]: { salt: d.user.salt, hash: d.user.hash, role: 'admin' } } : {};
    delete d.user; write(d);
  }
  return d.users;
}
const saveUsers = (u) => { const d = read(); d.users = u; delete d.user; write(d); };
const hasUser = () => Object.keys(users()).length > 0;
const isAdmin = (id) => Boolean(id) && (users()[id] || {}).role === 'admin';
const list = () => Object.entries(users()).map(([id, u]) => ({ id, role: u.role || 'user', perms: Array.isArray(u.perms) ? u.perms : null })).sort((a, b) => (a.role === 'admin' ? -1 : 1) - (b.role === 'admin' ? -1 : 1) || a.id.localeCompare(b.id));

// Pull every user from MongoDB into the local cache. Returns false if the database cannot be reached.
async function sync() {
  try {
    const c = (await license.db()).collection('mobi_users');
    const docs = await c.find({}).sort({ createdAt: 1 }).toArray();
    if (docs.length && !docs.some((u) => u.role === 'admin')) { docs[0].role = 'admin'; await c.updateOne({ id: docs[0].id }, { $set: { role: 'admin' } }); }
    const m = {};
    for (const u of docs) m[u.id] = { salt: u.salt, hash: u.hash, role: u.role || 'user', ...(Array.isArray(u.perms) ? { perms: u.perms } : {}) };
    if (docs.length) saveUsers(m);
    // One cookie secret for every computer and the website, so a sign-in works wherever the app answers.
    const cfgc = (await license.db()).collection('mobi_config');
    const sc = await cfgc.findOne({ _id: 'auth' });
    if (sc && sc.secret) { const d = read(); if (d.secret !== sc.secret) { d.secret = sc.secret; write(d); } }
    else await cfgc.updateOne({ _id: 'auth' }, { $set: { secret: secret() } }, { upsert: true });
    return true;
  } catch { return false; }
}
async function ensureLoaded() { if (!hasUser()) await sync(); }
const col = async () => (await license.db()).collection('mobi_users');

const viaRelay = (req) => Boolean(req.headers['x-mv-relay']);
const isLocal = (req) => !viaRelay(req) && ['127.0.0.1', '::1', '::ffff:127.0.0.1'].includes(req.socket.remoteAddress);
const checkId = (id) => { if (!/^[a-z0-9._@-]{3,40}$/.test(id)) throw new Error('ID: 3 to 40 letters, numbers or . _ - @'); };
const checkPw = (pw) => { if (String(pw || '').length < 8) throw new Error('Password must be at least 8 characters.'); };
function makeHash(pw) { const salt = crypto.randomBytes(16).toString('hex'); return { salt, hash: hashPw(pw, salt) }; }

async function setup(id, password) {
  id = norm(id); checkId(id); checkPw(password);
  await ensureLoaded();
  if (hasUser()) throw new Error('A login already exists.');
  const u = { id, ...makeHash(password), role: 'admin' };
  saveUsers({ [id]: { salt: u.salt, hash: u.hash, role: 'admin' } });
  try { await (await col()).updateOne({ id }, { $set: { ...u, createdAt: new Date() } }, { upsert: true }); } catch {}
  return id;
}

// Admin tools
async function createUser(id, password) {
  id = norm(id); checkId(id); checkPw(password);
  await sync();
  if (users()[id]) throw new Error('That ID is taken.');
  await (await col()).insertOne({ id, ...makeHash(password), role: 'user', createdAt: new Date() });
  await sync();
}
async function renameUser(from, to) {
  from = norm(from); to = norm(to); checkId(to);
  await sync();
  if (!users()[from]) throw new Error('No such user.');
  if (from !== to && users()[to]) throw new Error('That ID is taken.');
  await (await col()).updateOne({ id: from }, { $set: { id: to } });
  await sync();
  return to;
}
async function setUserPassword(id, password) {
  id = norm(id); checkPw(password);
  await sync();
  if (!users()[id]) throw new Error('No such user.');
  await (await col()).updateOne({ id }, { $set: { ...makeHash(password), updatedAt: new Date() } });
  await sync();
}
async function removeUser(id, me) {
  id = norm(id);
  await sync();
  if (!users()[id]) throw new Error('No such user.');
  if (id === me || users()[id].role === 'admin') throw new Error('The admin cannot be removed.');
  await (await col()).deleteOne({ id });
  await sync();
}


/* ---- what each person may use. No list saved = everything (older users keep working); the admin always has everything. ---- */
const FEATURES = ['views', 'likes', 'follow', 'moments', 'chats', 'grabber', 'accounts', 'create', 'proxies', 'ai'];
// path prefix -> feature (the first match wins, so the longer prefixes go first)
const AREAS = [
  ['/api/people/notices', 'chats'], ['/api/accounts/create', 'create'], ['/api/accounts', 'accounts'], ['/api/agent', 'ai'], ['/api/groups', 'chats'], ['/api/social', 'follow'],
  ['/api/likes', 'likes'], ['/api/grabber', 'grabber'], ['/api/proxy', 'proxies'], ['/api/people', 'moments'],
  ['/api/start', 'views'], ['/api/stop', 'views'], ['/api/status', 'views'], ['/api/history', 'views'], ['/api/search', 'views'], ['/api/detail', 'views'],
];
const featureOf = (p) => { const hit = AREAS.find(([pre]) => p === pre || p.startsWith(pre + '/')); return hit ? hit[1] : ''; };
const permsOf = (id) => { const u = users()[id]; return u && u.role !== 'admin' && Array.isArray(u.perms) ? u.perms : null; };
const can = (id, feature) => { if (!feature || isAdmin(id)) return true; const p = permsOf(id); return !p || p.includes(feature); };
async function setPerms(id, perms) {
  id = norm(id);
  await sync();
  if (!users()[id]) throw new Error('No such user.');
  if (users()[id].role === 'admin') throw new Error('The admin always has full access.');
  const clean = [...new Set((Array.isArray(perms) ? perms : []).map(String).filter((x) => FEATURES.includes(x)))];
  await (await col()).updateOne({ id }, { $set: { perms: clean, updatedAt: new Date() } });
  await sync();
}

/* ---- brute-force guard: 6 wrong tries from one address = 2 minute pause ---- */
const fails = new Map();
function throttled(ip) { const f = fails.get(ip); return f && f.until > Date.now() ? Math.ceil((f.until - Date.now()) / 1000) : 0; }
function noteFail(ip) { const f = fails.get(ip) || { n: 0, until: 0 }; f.n++; if (f.n >= 6) { f.until = Date.now() + 120000; f.n = 0; } fails.set(ip, f); }

async function login(req, id, password) {
  const ip = (viaRelay(req) ? 'r:' + (req.headers['x-mv-ip'] || '?') : req.socket.remoteAddress) || '?';
  const wait = throttled(ip);
  if (wait) throw new Error(`Too many tries. Wait ${wait}s.`);
  const uid = norm(id);
  await sync();                                      // pick up users and password changes made on another computer
  const u = users()[uid];
  const ok = u && safeEq(hashPw(password, u.salt), u.hash);
  if (!ok) { noteFail(ip); throw new Error('Wrong ID or password.'); }
  fails.delete(ip);
  return cookieFor(uid, viaRelay(req));
}

function sign(payload) { return crypto.createHmac('sha256', secret()).update(payload).digest('base64url'); }
function cookieFor(id, secure) {
  const p = Buffer.from(JSON.stringify({ u: id, e: Date.now() + MAX_AGE * 1000 })).toString('base64url');
  return `${COOKIE}=${p}.${sign(p)}; HttpOnly; SameSite=Strict; Path=/; Max-Age=${MAX_AGE}${secure ? '; Secure' : ''}`;
}
const clearCookie = () => `${COOKIE}=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0`;

// Who is making this request? Returns the user id, or null.
function who(req) {
  const m = /(?:^|;\s*)mv_auth=([^;]+)/.exec(req.headers.cookie || '');
  if (!m) return null;
  const [p, s] = m[1].split('.');
  if (!p || !s || !safeEq(sign(p), s)) return null;
  try {
    const d = JSON.parse(Buffer.from(p, 'base64url').toString());
    return d.e > Date.now() && users()[d.u] ? d.u : null;
  } catch { return null; }
}

// The license key is kept with the login in the database, so a new computer gets it back after you sign in.
async function saveLicenseKey(id, key) {
  if (!id || !key) return;
  try { const d = await license.db(); await d.collection('mobi_users').updateOne({ id }, { $set: { licenseKey: String(key) } }); } catch {}
}
async function restoreLicense(id) {
  try {
    const d = await license.db();
    const users = d.collection('mobi_users');
    const u = await users.findOne({ id: norm(id) });
    // your own key, or the admin's key when you have none of your own
    const key = (u && u.licenseKey) || ((await users.findOne({ role: 'admin' })) || {}).licenseKey;
    if (!key) return false;
    if (license.savedKey() && await license.isValid()) return false;   // this computer already has a working key
    const r = await license.activate(key);
    return Boolean(r && r.ok);
  } catch { return false; }
}

async function changePassword(id, current, next) {
  const u = users()[id];
  if (!u || !safeEq(hashPw(current, u.salt), u.hash)) throw new Error('Current password is wrong.');
  checkPw(next);
  const h = makeHash(next);
  saveUsers({ ...users(), [id]: { ...u, ...h } });
  try { await (await col()).updateOne({ id }, { $set: { ...h, updatedAt: new Date() } }, { upsert: true }); } catch {}
}

// True when this ID and password match a user.
function check(id, password) { const u = users()[norm(id)]; return Boolean(u && safeEq(hashPw(String(password), u.salt), u.hash)); }

module.exports = { check, saveLicenseKey, restoreLicense, hasUser, ensureLoaded, setup, login, who, clearCookie, changePassword, isLocal, isAdmin, list, createUser, renameUser, setUserPassword, removeUser, cookieFor, sync, setPerms, permsOf, can, featureOf, FEATURES };
