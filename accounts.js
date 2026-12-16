// Multi-account store and bulk login. Accounts live in .accounts.json (git-ignored: it holds
// passwords and tokens). The account you signed in with is mirrored in as the "primary" one.
const fs = require('fs');
const path = require('path');
const mt = require('./mt');

const FILE = path.join(__dirname, '.accounts.json');
const SESSION_FILE = path.join(__dirname, '.session.json');
const MAX_ACCOUNTS = 2000;

/* ------------------------------------------------------------------ storage */

function load() {
  try {
    const list = JSON.parse(fs.readFileSync(FILE, 'utf8'));
    return Array.isArray(list) ? list : [];
  } catch {
    return [];
  }
}

let accounts = load();
let saveTimer = null;

function save() {
  if (saveTimer) return;
  saveTimer = setTimeout(() => {
    saveTimer = null;
    try { fs.writeFileSync(FILE, JSON.stringify(accounts, null, 2)); } catch {}
    cloudPush();
  }, 300);
}

// Mirror to MongoDB (tied to your license). The "primary" entry is just the signed-in session, so it stays local.
const cloud = require('./cloud');
const cloudList = () => accounts.filter((a) => !a.primary);
function cloudPush() { cloud.push('account', cloudList, (a) => norm(a.email)); }

// Merge what is stored in your license with what is on this computer (newest login wins), then push the result.
async function syncFromCloud() {
  const remote = await cloud.pull('account');
  const byEmail = new Map(accounts.map((a) => [norm(a.email), a]));
  let pulled = 0;
  for (const r of remote) {
    if (!r || !r.email) continue;
    if (r.status === 'working') r.status = 'pending';
    const mine = byEmail.get(norm(r.email));
    if (!mine) { accounts.push(r); byEmail.set(norm(r.email), r); pulled++; }
    else if (!mine.primary && (r.at || 0) > (mine.at || 0)) { Object.assign(mine, r); pulled++; }
  }
  cloud.markReady('account');
  try { fs.writeFileSync(FILE, JSON.stringify(accounts, null, 2)); } catch {}
  await cloud.pushNow('account', cloudList(), (a) => norm(a.email));
  return { pulled, total: accounts.length };
}

const norm = (email) => String(email || '').trim().toLowerCase();

// Mirrors the signed-in session into the list so it can be used for likes too.
function syncPrimary() {
  let s = null;
  try { s = JSON.parse(fs.readFileSync(SESSION_FILE, 'utf8')); } catch {}
  accounts = accounts.filter((a) => !a.primary || (s && s.token && norm(a.email) === norm(s.email || 'primary')));
  if (!s || !s.token) return;
  const email = s.email || 'primary';
  let a = accounts.find((x) => norm(x.email) === norm(email));
  const fresh = !a;
  if (fresh) {
    a = { email, password: '', primary: true };
    accounts.unshift(a);
  }
  Object.assign(a, {
    token: s.token,
    uid: s.uid || a.uid || '',
    nickname: s.nickname || a.nickname || '',
    device: s.device || a.device,
    status: 'ok',
    reason: '',
    label: '',
    detail: ''
  });
}

/* ------------------------------------------------------------------ parsing */

// One account per line: email:password (also accepts | ; , tab or a space between them).
// The password is everything after the first separator, so it may contain those characters.
function parseText(text) {
  const out = [];
  const invalid = [];
  const seen = new Set();
  String(text || '').split(/\r?\n/).forEach((raw, i) => {
    const line = raw.trim();
    if (!line || line.startsWith('#')) return;
    const m = line.match(/^([^\s:|;,@]+@[^\s:|;,@]+\.[^\s:|;,@]+)[\s:|;,]+(.+)$/);
    if (!m) { invalid.push(i + 1); return; }
    const key = norm(m[1]);
    if (seen.has(key)) return;
    seen.add(key);
    out.push({ email: m[1], password: m[2] });
  });
  return { list: out, invalid };
}

/* ----------------------------------------------------------- failure reasons */

function classify(res) {
  const msg = String(res.message || '');
  const m = msg.toLowerCase();
  if (res.network) return { reason: 'network', label: 'Network error or timeout', retry: true };
  if (res.status === 429 || /too many|frequent|try again later|rate limit|too fast/.test(m)) {
    return { reason: 'rate_limited', label: 'Rate limited (too many attempts)', retry: true };
  }
  if (res.status >= 500) return { reason: 'server', label: `Server error (HTTP ${res.status})`, retry: true };
  if (/format/.test(m)) return { reason: 'bad_email', label: 'Invalid email format', retry: false };
  if (/incorrect|wrong|invalid password|not exist|not found|no such|not registered/.test(m)) {
    return { reason: 'bad_credentials', label: 'Wrong email or password', retry: false };
  }
  if (/ban|block|suspend|disabled|frozen|forbidden/.test(m)) {
    return { reason: 'blocked', label: 'Account blocked or disabled', retry: false };
  }
  return { reason: 'other', label: msg ? `Rejected: ${msg.slice(0, 80)}` : 'Rejected by the server', retry: false };
}

/* -------------------------------------------------------------- login engine */

const job = {
  running: false,
  total: 0,
  done: 0,
  ok: 0,
  fail: 0,
  inflight: 0,
  startedAt: 0,
  finishedAt: 0
};
let queue = [];
let stopFlag = false;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function loginOne(a) {
  const device = a.device || mt.randomDevice();
  let last = { network: true, message: '' };
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      const r = await mt.login(a.email, a.password, undefined, device);
      if (r.ok) {
        let nickname = a.nickname || '';
        try {
          const p = await mt.profile(r.token, undefined, device);
          nickname = p.data?.nickname || nickname;
          if (!r.uid && p.data?.id) r.uid = String(p.data.id);
        } catch {}
        Object.assign(a, {
          device, token: r.token, uid: r.uid, nickname,
          status: 'ok', reason: '', label: '', detail: '', at: Date.now()
        });
        return;
      }
      last = r;
    } catch (e) {
      last = { network: true, message: e.message };
    }
    const c = classify(last);
    if (!c.retry) break;
    await sleep(1200 * (attempt + 1) + Math.random() * 600);
  }
  const c = classify(last);
  Object.assign(a, {
    device, token: '', status: 'failed', reason: c.reason, label: c.label,
    detail: String(last.message || '').slice(0, 160), at: Date.now()
  });
  require('./logs').add('login', `${c.label || c.reason || 'Login failed'}`, { email: a.email, reason: c.reason, detail: a.detail });
}

async function lane() {
  while (queue.length && !stopFlag) {
    const a = queue.shift();
    job.inflight++;
    a.status = 'working';
    try { await loginOne(a); } finally { job.inflight--; }
    job.done++;
    if (a.status === 'ok') job.ok++; else job.fail++;
    save();
    await sleep(80 + Math.random() * 120);
  }
}

// scope: 'all' | 'failed' | 'pending' | array of emails
function startLogin(scope = 'pending', concurrency = 6) {
  if (job.running) return false;
  const withPw = accounts.filter((a) => a.password);
  const pick = Array.isArray(scope)
    ? withPw.filter((a) => scope.map(norm).includes(norm(a.email)))
    : scope === 'all' ? withPw
    : scope === 'failed' ? withPw.filter((a) => a.status === 'failed')
    : withPw.filter((a) => a.status !== 'ok');
  if (!pick.length) return false;
  queue = pick.slice();
  stopFlag = false;
  Object.assign(job, {
    running: true, total: pick.length, done: 0, ok: 0, fail: 0, inflight: 0,
    startedAt: Date.now(), finishedAt: 0
  });
  for (const a of pick) a.status = 'pending';
  Promise.all(Array.from({ length: Math.min(concurrency, pick.length) }, lane)).then(() => {
    job.running = false;
    job.finishedAt = Date.now();
    for (const a of pick) if (a.status === 'pending' || a.status === 'working') a.status = 'pending';
    save();
  });
  return true;
}

function stopLogin() { stopFlag = true; queue = []; }

/* ----------------------------------------------------------------- public API */

function addMany(list, owner) {
  let added = 0;
  let updated = 0;
  for (const item of list) {
    const found = accounts.find((a) => norm(a.email) === norm(item.email));
    if (found) {
      if (owner && !found.owner) found.owner = owner;
      if (found.password !== item.password) {
        found.password = item.password;
        if (!found.primary) { found.status = 'pending'; found.token = ''; }
        updated++;
      }
    } else if (accounts.length < MAX_ACCOUNTS) {
      accounts.push({ email: item.email, password: item.password, status: 'pending', reason: '', label: '', detail: '', ...(owner ? { owner } : {}) });
      added++;
    }
  }
  save();
  return { added, updated };
}

// Saves an account that was just registered here (already has a token), as a ready worker.
// A short, safe summary of the phone and place an account was created from (no tokens, no passwords).
function madeFrom(device, extra, at) {
  const d = device || {};
  const loc = String(d._locale || ''), cc = loc.split('_')[1] || '';
  return {
    at: at || 0, country: cc, locale: loc, language: d._language || '', tz: d._tz === undefined ? '' : String(d._tz),
    network: d._network || '', brand: d._brand || '', model: d._model || '', android: d._ov || '', screen: d._resolution || '',
    ram: d._ram ? Math.round(Number(d._ram) / 1000000) : 0, udid: d._udid || '',
    proxy: (extra && extra.proxy) || '', domain: (extra && extra.domain) || ''
  };
}

async function addCreated({ email, password, token, uid, device, made, owner }) {
  let nickname = '';
  try {
    const p = await mt.profile(token, undefined, device);
    nickname = p.data?.nickname || '';
    if (!uid && p.data?.id) uid = String(p.data.id);
  } catch {}
  let a = accounts.find((x) => norm(x.email) === norm(email));
  if (!a) { a = { email }; accounts.push(a); }
  Object.assign(a, {
    password, token, uid: uid || '', nickname, device,
    status: 'ok', reason: '', label: '', detail: '', at: Date.now(), created: true,
    made: madeFrom(device, made, Date.now()),
    ...(owner && !a.owner ? { owner } : {})
  });
  save();
  return a;
}

const FIRST = ['Mika','Luna','Kai','Nora','Leo','Aria','Finn','Zoe','Milo','Ivy','Jude','Maya','Theo','Ruby','Axel','Esme','Noel','Cleo','Owen','Tess','Remy','Sana','Hugo','Lila','Jonas','Vera','Niko','Iris','Dane','Yuki'];
function randomName() {
  const n = require('crypto').randomInt;
  return `${FIRST[n(FIRST.length)]}${n(2) ? '_' : ''}${FIRST[n(FIRST.length)].toLowerCase()}${n(10, 999)}`;
}

// Change an account's name and/or picture on Mobi. image = Buffer. Uses that account's own device.
async function editProfile(email, { nickname, image, imageName, agent } = {}) {
  const a = accounts.find((x) => norm(x.email) === norm(email));
  if (!a || !a.token) throw new Error('That account is not logged in.');
  const fields = {};
  if (image && image.length) {
    const up = await mt.uploadImage(a.token, image, { uid: a.uid, agent, device: a.device });
    if (!up.ok) throw new Error(`Picture upload failed: ${up.message || 'unknown reason'}`);
    fields.image_url = up.key;
  }
  if (nickname) fields.nickname = String(nickname).trim().slice(0, 30);
  if (!Object.keys(fields).length) throw new Error('Nothing to change.');
  const r = await mt.updateProfile(a.token, fields, agent, a.device);
  if (!r.ok) throw new Error(`Mobi refused: ${r.message || 'unknown reason'}`);
  if (fields.nickname) { a.nickname = fields.nickname; save(); }
  return { ok: true, nickname: a.nickname || '', image_url: fields.image_url || '' };
}

// Admin only: hand one or more accounts to a user (owner = user id), or clear owner (back to the admin pool).
function assign(emails, owner) {
  const set = new Set((Array.isArray(emails) ? emails : [emails]).map(norm));
  let n = 0;
  for (const a of accounts) if (set.has(norm(a.email)) && !a.primary) { if (owner) a.owner = String(owner); else delete a.owner; n++; }
  if (n) save();
  return n;
}

function remove(scope, owner) {
  const before = accounts.length;
  const keepByOwner = (a) => !owns(a, owner);   // a non-admin may only remove their own accounts
  if (Array.isArray(scope)) {
    const set = new Set(scope.map(norm));
    accounts = accounts.filter((a) => a.primary || keepByOwner(a) || !set.has(norm(a.email)));
  } else if (scope === 'failed') accounts = accounts.filter((a) => a.primary || keepByOwner(a) || a.status !== 'failed');
  else if (scope === 'all') accounts = accounts.filter((a) => a.primary || keepByOwner(a));
  save();
  return before - accounts.length;
}

// email:password, one per line, for the accounts that have a password.
function exportText() {
  syncPrimary();
  return accounts.filter((a) => a.email && a.password && !a.primary).map((a) => `${a.email}:${a.password}`).join(String.fromCharCode(10)) + String.fromCharCode(10);
}

// Which accounts a given app user may see. owner null = the admin, who sees every account.
const owns = (a, owner) => !owner || a.owner === owner;
function ownerOf(email) { const a = accounts.find((x) => norm(x.email) === norm(email)); return a ? (a.owner || '') : ''; }

function summary(owner) {
  syncPrimary();
  const reasons = {};
  let okN = 0, failN = 0, pendingN = 0;
  for (const a of accounts) {
    if (!owns(a, owner)) continue;
    if (a.status === 'ok') okN++;
    else if (a.status === 'failed') { failN++; reasons[a.label || 'Unknown'] = (reasons[a.label || 'Unknown'] || 0) + 1; }
    else pendingN++;
  }
  return {
    total: accounts.filter((a) => owns(a, owner)).length,
    active: okN,
    failed: failN,
    pending: pendingN,
    reasons: Object.entries(reasons).sort((x, y) => y[1] - x[1]).map(([label, count]) => ({ label, count })),
    job: { ...job }
  };
}

// What the UI may see: never the password or the token. owner null = the admin, who sees every account.
function view(owner) {
  return accounts.filter((a) => owns(a, owner))
    .sort((x, y) => (y.primary ? 1 : 0) - (x.primary ? 1 : 0) || (y.at || 0) - (x.at || 0))   // your account first, then newest added/created on top
    .map((a) => ({
    email: a.email,
    nickname: a.nickname || '',
    uid: a.uid || '',
    primary: Boolean(a.primary),
    status: a.status || 'pending',
    label: a.label || '',
    detail: a.detail || '',
    hasPassword: Boolean(a.password),
    owner: a.owner || '',
    made: a.made || (a.device ? madeFrom(a.device, null, a.at) : null)
  }));
}

function usable(emails, includeGrabOnly, owner) {
  syncPrimary();
  const set = Array.isArray(emails) && emails.length ? new Set(emails.map(norm)) : null;
  const mainLib = require('./main');   // the main account is only for lookups: never used for views, likes, follows or comments
  return accounts.filter((a) => a.status === 'ok' && a.token && !mainLib.isMain(a.email) && owns(a, owner) && (includeGrabOnly || !require('./grabber').isNoWorker(a.email)) && (!set || set.has(norm(a.email))));
}

// One stored account by email, the main one included, when it has a token or a saved password to sign in with.
function byEmail(email) { syncPrimary(); const a = accounts.find((x) => norm(x.email) === norm(email)); return a && (a.token || a.password) ? a : null; }
// Signs one account in again with its saved password (used when Mobi rejects its token).
async function relogin(a) { if (!a || !a.password) return false; await loginOne(a); save(); return a.status === 'ok' && Boolean(a.token); }

// Every account (not the main one) with whether it is logged in right now, so lists never lose an account that is busy logging in.
// Credentials of one stored account (used to switch the session to it).
function credsOf(email) {
  const a = accounts.find((x) => norm(x.email) === norm(email));
  return a ? { email: a.email, password: a.password || '', token: a.token || '', uid: String(a.uid || ''), nickname: a.nickname || '', device: a.device } : null;
}
// The account that was only the signed-in session becomes a normal stored account, so switching away does not delete it.
function demotePrimary() { accounts.forEach((a) => { if (a.primary) a.primary = false; }); save(); }

function everyone(owner) {
  syncPrimary();
  const mainLib = require('./main');
  return accounts.filter((x) => !mainLib.isMain(x.email) && owns(x, owner)).map((x) => ({ email: x.email, uid: String(x.uid || ''), nickname: x.nickname || '', image: x.image || '', ready: x.status === 'ok' && !!x.token }));
}

syncPrimary();

// Names and pictures of every account, read once from Mobi and kept in .accounts.json. A slow background pass
// (one lookup every 2 to 3 seconds, through the main account) fills what is missing and refreshes old ones.
let profilesBusy = false;
async function refreshProfiles(maxAge = 3 * 86400000) {
  if (profilesBusy) return;
  profilesBusy = true;
  try {
    const mainLib = require('./main');
    const todo = accounts.filter((a) => a.uid && !a.primary && (!a.image || !a.checkedAt || Date.now() - a.checkedAt > maxAge));
    let n = 0;
    for (const a of todo) {
      try {
        const i = await mainLib.userInfo(a.uid);
        if (i.name) a.nickname = i.name;
        a.image = i.image || a.image || '';
        a.checkedAt = Date.now();
        if (++n % 10 === 0) save();
      } catch (e) { if (/login|token|session/i.test(String(e.message))) break; }
      await new Promise((r) => setTimeout(r, 2000 + Math.random() * 1000));
    }
    if (n) save();
  } catch {}
  profilesBusy = false;
}
setTimeout(() => { refreshProfiles(); setInterval(() => refreshProfiles(), 6 * 3600000); }, 90000).unref();

module.exports = { byEmail, relogin, credsOf, demotePrimary, refreshProfiles, everyone, ownerOf, assign, exportText, editProfile, randomName, syncFromCloud, parseText, addMany, addCreated, remove, startLogin, stopLogin, summary, view, usable, classify };
