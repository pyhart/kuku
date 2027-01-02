// Talks to the local instaddr app (the instaddr folder in this project) to get a throwaway address and read its OTP.
// Start it separately (npm start in the instaddr folder) and log in once in the Chrome window it opens.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const BASE = (process.env.INSTADDR_URL || 'http://127.0.0.1:8801').replace(/\/$/, '');
const KEY = process.env.INSTADDR_KEY || '';
const CFG = path.join(__dirname, '.create.json'); // holds the shared password; git-ignored


// npm start brings instaddr up too. It lives in the instaddr folder inside this project
// and is not running yet. It keeps running on its own, so Chrome and the kuku login stay put.
function killPort(port) {
  const cp = require('child_process');
  try {
    if (process.platform === 'win32') {
      const out = cp.execSync('netstat -ano -p tcp', { encoding: 'utf8' });
      const pids = new Set(out.split(/\r?\n/).filter((l) => new RegExp(`[:.]${port}\\s.*LISTENING`).test(l)).map((l) => l.trim().split(/\s+/).pop()));
      pids.forEach((pid) => { if (/^\d+$/.test(pid) && Number(pid) !== process.pid) try { cp.execSync(`taskkill /F /PID ${pid}`, { stdio: 'ignore' }); } catch {} });
    } else {
      try { cp.execSync(`fuser -k ${port}/tcp`, { stdio: 'ignore' }); } catch { cp.execSync(`kill $(lsof -t -i:${port} -sTCP:LISTEN)`, { stdio: 'ignore', shell: '/bin/sh' }); }
    }
  } catch {}
}

async function ensureInstaddr() {
  if (process.env.LIWOO_LOCAL === '1') return 'embedded';
  if (useMailtm()) return 'not-needed';
  if (!/^https?:\/\/(127\.0\.0\.1|localhost)/.test(BASE)) return 'remote';
  try {
    const r = await fetch(BASE + '/api/status', { signal: AbortSignal.timeout(2000) });
    if (r.status) {
      let v = 0; try { v = (await r.json()).version || 0; } catch {}
      if (v >= 2) return 'running';
      killPort(new URL(BASE).port || 80);   // an older instaddr was left running after an update: restart it so it has the new code
      await new Promise((ok) => setTimeout(ok, 1500));
    }
  } catch {}
  // the copy inside this project first, then one next to it, or wherever INSTADDR_DIR points
  const dir = [process.env.INSTADDR_DIR, path.join(__dirname, 'instaddr'), path.join(__dirname, '..', 'instaddr')].find((d) => d && fs.existsSync(path.join(d, 'server.js')));
  if (!dir) return 'missing';
  const entry = path.join(dir, 'server.js');
  try {
    const child = require('child_process').spawn(process.execPath, [entry], { cwd: dir, detached: true, stdio: 'ignore', windowsHide: true });
    child.on('error', () => {});
    child.unref();
    return 'started';
  } catch { return 'failed'; }
}

let reviving = null;
// The helper is not answering: start it again (once at a time) and wait until it is up. Not for a remote helper.
function revive() {
  if (reviving) return reviving;
  reviving = (async () => {
    const st = await ensureInstaddr();
    if (st !== 'started' && st !== 'running') return false;
    for (let i = 0; i < 24; i++) {
      try { await fetch(BASE + '/api/status', { signal: AbortSignal.timeout(2000) }); return true; } catch {}
      await new Promise((ok) => setTimeout(ok, 500));
    }
    return false;
  })().finally(() => { reviving = null; });
  return reviving;
}

async function call(p, opt = {}, ms = 15000) {
  const headers = { 'content-type': 'application/json' };
  if (KEY) headers.authorization = `Bearer ${KEY}`;
  let r;
  const send = () => fetch(BASE + p, { ...opt, headers, signal: AbortSignal.timeout(ms) });
  try {
    r = await send();
  } catch (e) {
    // refused or unreachable (not a timeout): the helper is down, so bring it back and try once more
    if (e && e.name === 'TimeoutError') throw new Error(`instaddr at ${BASE} did not answer in time.`);
    if (!(await revive().catch(() => false))) throw new Error(`Can't reach instaddr at ${BASE}, and it could not be started here. Run npm run online on the computer that holds the kuku login.`);
    try { r = await send(); } catch { throw new Error(`Can't reach instaddr at ${BASE}. It was started but did not answer.`); }
  }
  const body = await r.json().catch(() => ({}));
  return { status: r.status, body };
}

// The kuku login follows you: a person logs in once (captcha and all) in Chrome on one computer, the cookies are kept
// in your database, and any other computer, a phone in Termux included, picks them up and needs no browser.
let lastSessionPush = 0, lastSessionPull = 0;
async function syncKukuSession(st) {
  try {
    const cloud = require('./cloud');
    if (st.loggedIn && st.mode === 'chrome' && Date.now() - lastSessionPush > 300000) {
      lastSessionPush = Date.now();
      const r = await call('/api/session/export');
      if (r.status === 200 && r.body.cookies) { cloud.markReady('kukusession'); await cloud.pushNow('kukusession', [r.body], () => 'main'); }
      return st;
    }
    if (!st.loggedIn && Date.now() - lastSessionPull > 60000) {
      lastSessionPull = Date.now();
      const saved = (await cloud.pull('kukusession'))[0];
      if (saved && saved.cookies) {
        await call('/api/session/import', { method: 'POST', body: JSON.stringify(saved) });
        const again = await call('/api/status');
        if (again.status === 200) return again.body;
      }
    }
  } catch {}
  return st;
}

const DEFAULTS = { prefix: 'cindrella029', next: 1, off: [], last: '', box: '', proxy: true, randomProfile: true, provider: 'kuku', blocked: [] };
function config() {
  let c = {};
  try { c = JSON.parse(fs.readFileSync(CFG, 'utf8')); } catch {}
  let dirty = false;
  if (!c.password) { c.password = crypto.randomBytes(9).toString('base64url') + 'a1'; dirty = true; }
  for (const k of Object.keys(DEFAULTS)) if (c[k] === undefined) { c[k] = DEFAULTS[k]; dirty = true; }
  if (dirty) { try { fs.writeFileSync(CFG, JSON.stringify(c, null, 2)); } catch {} }
  return c;
}

// Change prefix / next number / switched-off domains / last-used domain. Saved locally and in MongoDB.
function saveSettings(patch) {
  const c = config();
  if (patch.prefix !== undefined) {
    const p = String(patch.prefix).trim().toLowerCase();
    if (!/^[a-z0-9][a-z0-9._-]{0,24}$/.test(p)) throw new Error('Prefix: letters, numbers, dot, dash or underscore (up to 25).');
    c.prefix = p;
  }
  if (patch.next !== undefined) {
    const n = Math.floor(Number(patch.next));
    if (!(n >= 0 && n <= 99999)) throw new Error('Next number must be between 0 and 99999.');
    c.next = n;
  }
  if (Array.isArray(patch.off)) c.off = [...new Set(patch.off.map((d) => String(d).toLowerCase()))];
  if (patch.last !== undefined) c.last = String(patch.last).toLowerCase();
  if (patch.randomProfile !== undefined) c.randomProfile = Boolean(patch.randomProfile);
  if (patch.proxy !== undefined) c.proxy = Boolean(patch.proxy);
  if (Array.isArray(patch.blocked)) c.blocked = [...new Set(patch.blocked.map((d) => String(d).toLowerCase()))];
  if (patch.provider !== undefined) {
    if (!['kuku', 'mailtm'].includes(patch.provider)) throw new Error('Mail service must be kuku or mailtm.');
    c.provider = patch.provider;
    c.last = '';
  }
  if (patch.box !== undefined) c.box = String(patch.box);
  fs.writeFileSync(CFG, JSON.stringify(c, null, 2));
  cloud.push('config', () => [config()], () => 'create');
  return c;
}

const cloud = require('./cloud');
const BOXES = path.join(__dirname, '.mailboxes.json'); // kuku accounts you chose to remember (git-ignored)

// Saves the shared password and keeps the last few you used, newest first.
function setPassword(pw) {
  const c = config();
  c.password = String(pw);
  c.history = [c.password, ...(c.history || []).filter((x) => x !== c.password)].slice(0, 8);
  fs.writeFileSync(CFG, JSON.stringify(c, null, 2));
  cloud.push('config', () => [config()], () => 'create');
  return c;
}

/* ---- remembered kuku accounts (ID + password), mirrored to MongoDB ---- */
function readBoxes() { try { const l = JSON.parse(fs.readFileSync(BOXES, 'utf8')); return Array.isArray(l) ? l : []; } catch { return []; } }
function writeBoxes(list) {
  fs.writeFileSync(BOXES, JSON.stringify(list, null, 2));
  cloud.push('mailbox', readBoxes, (b) => b.id);
}
const listMailboxes = () => readBoxes().map((b) => ({ id: b.id }));
const passwordOf = (id) => (readBoxes().find((b) => b.id === id) || {}).password || '';
function rememberMailbox(id, password) {
  const list = readBoxes();
  const hit = list.find((b) => b.id === id);
  if (hit) hit.password = password; else list.push({ id, password });
  writeBoxes(list);
}
function forgetMailbox(id) { writeBoxes(readBoxes().filter((b) => b.id !== id)); }

// Merge with what your license holds in MongoDB, then push the result. Runs once the license is valid.
async function syncFromCloud() {
  const boxes = readBoxes();
  for (const r of await cloud.pull('mailbox')) if (r && r.id && !boxes.find((b) => b.id === r.id)) boxes.push(r);
  fs.writeFileSync(BOXES, JSON.stringify(boxes, null, 2));
  cloud.markReady('mailbox');
  await cloud.pushNow('mailbox', boxes, (b) => b.id);

  const remote = (await cloud.pull('config'))[0];
  if (remote && remote.password) {
    const local = config();
    const history = [...new Set([...(remote.history || []), ...(local.history || [])])].slice(0, 8);
    const off = remote.off || local.off;
    const blocked = [...new Set([...(remote.blocked || []), ...(local.blocked || [])])];
    fs.writeFileSync(CFG, JSON.stringify({ ...local, password: remote.password, history, prefix: remote.prefix || local.prefix, next: Math.max(Number(remote.next) || 0, Number(local.next) || 0), off, blocked, last: remote.last || local.last, box: remote.box || local.box }, null, 2));
  }
  cloud.markReady('config');
  await cloud.pushNow('config', [config()], () => 'create');
}


// ---- mail.tm: a normal mail service with a plain HTTP API, so no browser is needed ----
const TM = 'https://api.mail.tm';
const tmTokens = new Map(); // address -> bearer token
async function tm(p, opt = {}, token = '') {
  const headers = { 'content-type': 'application/json' };
  if (token) headers.authorization = `Bearer ${token}`;
  let r;
  try { r = await fetch(TM + p, { ...opt, headers, signal: AbortSignal.timeout(15000) }); }
  catch { throw new Error("Can't reach mail.tm. Check your internet."); }
  const body = await r.json().catch(() => ({}));
  return { status: r.status, body };
}
async function tmDomains() {
  const r = await tm('/domains');
  return (r.body['hydra:member'] || []).filter((d) => d.isActive && !d.isPrivate).map((d) => d.domain);
}
async function tmCreate(user, domain) {
  const address = `${user}@${domain}`;
  const password = crypto.randomBytes(9).toString('base64url');
  const r = await tm('/accounts', { method: 'POST', body: JSON.stringify({ address, password }) });
  if (r.status !== 201) {
    const msg = String(r.body['hydra:description'] || r.body.detail || r.body.message || `mail.tm said ${r.status}`);
    const taken = /already used|exists/i.test(msg);
    const e = new Error(taken ? `${address} is not available` : msg);
    e.taken = taken;
    throw e;
  }
  const t = await tm('/token', { method: 'POST', body: JSON.stringify({ address, password }) });
  if (!t.body.token) throw new Error('mail.tm gave no mailbox token');
  tmTokens.set(address, t.body.token);
  return address;
}
async function tmOtp(address, timeout) {
  const token = tmTokens.get(address);
  if (!token) throw new Error('This mailbox was not created in this session.');
  const end = Date.now() + timeout * 1000;
  const seen = new Set();
  while (Date.now() < end) {
    await new Promise((ok) => setTimeout(ok, 2000));
    const list = await tm('/messages', {}, token).catch(() => null);
    for (const msg of (list && list.body['hydra:member']) || []) {
      if (seen.has(msg.id)) continue;
      seen.add(msg.id);
      const full = await tm('/messages/' + msg.id, {}, token).catch(() => null);
      const text = String((full && (full.body.text || full.body.intro)) || msg.intro || '');
      const code = /\b(\d{4,8})\b/.exec(text);
      if (code) return code[1];
    }
  }
  throw new Error('No code arrived');
}
// Mobi refuses some mail domains ("This email address is not supported"). Remember them so they stay greyed out.
function markBlocked(domain) {
  const d = String(domain || '').toLowerCase();
  if (!d) return;
  const c = config();
  if (!(c.blocked || []).includes(d)) saveSettings({ blocked: [...(c.blocked || []), d] });
}
function useMailtm() { return config().provider === 'mailtm'; }

async function info() {
  const c = config();
  const out = { blocked: c.blocked || [], password: c.password, history: c.history || [], prefix: c.prefix, next: c.next, off: c.off, last: c.last, box: c.box, proxy: c.proxy !== false, randomProfile: c.randomProfile !== false, instaddr: BASE, ready: false, domains: [], problem: '', saved: listMailboxes() };
  if (useMailtm()) {
    out.provider = 'mailtm';
    try { out.domains = await tmDomains(); out.ready = out.domains.length > 0; if (!out.ready) out.problem = 'mail.tm returned no domains.'; }
    catch (e) { out.problem = e.message; }
    return out;
  }
  out.provider = 'kuku';
  try {
    const s = await call('/api/status', {}, 45000);
    if (s.status !== 200) throw new Error('instaddr refused the request (API key needed? set INSTADDR_KEY)');
    s.body = await syncKukuSession(s.body);
    if (!s.body.loggedIn) {
      const why = {
        nochrome: 'This PC has no Chrome or Edge, and kuku refused the saved login. Install Chrome on this PC and restart the app: it opens by itself and passes the check.',
        cloudflare: "kuku's protection (Cloudflare) blocked this network. Install Chrome on this PC and restart the app: it opens by itself and passes the check.",
        expired: 'The saved kuku login has expired. Log in once in the Chrome window that opens; it is then kept for your other computers.',
        login: 'Log in to kuku once in the Chrome window that opened; it is then kept for your other computers.'
      }[s.body.reason];
      out.problem = why || ('kuku is not connected' + (s.body.error ? ': ' + s.body.error : '.'));
      return out;
    }
    const who = await call('/api/account').catch(() => null);
    // Keep the logged-in kuku account's ID and password in your database too, so any computer can use it.
    if (who && who.status === 200 && who.body.id && who.body.password && passwordOf(who.body.id) !== who.body.password) { try { rememberMailbox(who.body.id, who.body.password); } catch {} }
    if (who && who.status === 200 && who.body.id) { out.account = { id: who.body.id, recovery: who.body.recovery || '', twofa: who.body.twofa || '' }; out.box = who.body.id; if (c.box !== who.body.id) saveSettings({ box: who.body.id }); }
    const d = await call('/api/domains');
    out.domains = d.body.domains || [];
    out.ready = out.domains.length > 0;
    if (!out.ready) out.problem = 'instaddr returned no domains.';
  } catch (e) { out.problem = e.message; }
  if (out.problem && out.problem !== lastProblem) { lastProblem = out.problem; console.log('  mail service: ' + out.problem); try { require('./logs').add('kuku', 'mail service not connected: ' + out.problem, {}); } catch {} }
  if (!out.problem) lastProblem = '';
  return out;
}
let lastProblem = '';

// Create name@domain. Throws with the site's own message when the name is taken.
async function rawCreate(user, domain) {
  if (useMailtm()) return tmCreate(user, domain);
  const r = await call('/api/addresses', { method: 'POST', body: JSON.stringify({ mode: 'manual', user, domain }) }, 90000);
  const a = r.body.created && r.body.created[0];
  if (!a) {
    const e = new Error((r.body.errors && r.body.errors[0]) || r.body.error || 'Could not create the address');
    e.taken = Boolean(r.body.taken);
    e.limit = Boolean(r.body.limit) || /exceeded the maximum permitted number|maximum number of (e-?mail )?addresses/i.test(e.message);
    throw e;
  }
  return a.address;
}

// kuku stops an account at a maximum number of addresses. When that happens, move to a fresh kuku account (the
// site's own "log out" hands back a new account), save its ID and password, and carry on. Old accounts can be merged later on kuku.
let openSignups = 0;       // addresses made and not yet released: the switch waits for them, their codes arrive in the old account
let rotating = null;
const sleepMs = (ms) => new Promise((r) => setTimeout(r, ms));
const inflight = new Set();    // addresses a running signup is using right now: never deleted by the clean-up
function release(address) { openSignups = Math.max(0, openSignups - 1); if (address) inflight.delete(String(address).toLowerCase()); }

// Which emails belong to real worker accounts (set by the server). Everything else on kuku is a leftover of a failed signup.
let keepProvider = () => new Set();
function setKeepProvider(fn) { keepProvider = fn; }
let cleaning = null;
async function cleanupOrphans() {
  if (cleaning) return cleaning;
  cleaning = (async () => {
    const keep = await keepProvider();
    if (!keep || !keep.size) return { deleted: 0, why: 'the worker list is not loaded, so nothing was deleted' };
    const r = await call('/api/addresses?all=1', {}, 120000);
    const all = (r.body.addresses || []);
    const newest = new Set(all.slice(0, 30).map((a) => a.id));        // newest first: a signup on another computer may be running with one of these
    const orphans = all.filter((a) => { const e = a.address.toLowerCase(); return !keep.has(e) && !inflight.has(e) && !newest.has(a.id); });
    let deleted = 0;
    for (let i = 0; i < orphans.length; i += 40) {
      const ids = orphans.slice(i, i + 40).map((a) => a.id);
      const d = await call('/api/addresses', { method: 'DELETE', body: JSON.stringify({ ids }) }, 60000);
      if (d.status === 200) deleted += ids.length;
    }
    try { require('./logs').add('kuku', `address limit reached: checked ${all.length} addresses, deleted ${deleted} that belong to no worker account`, {}); } catch {}
    return { deleted, total: all.length };
  })().finally(() => { cleaning = null; });
  return cleaning;
}

async function rotateAccount() {
  if (rotating) return rotating;
  rotating = (async () => {
    for (let i = 0; i < 150 && openSignups > 0; i++) await sleepMs(1000);
    const cur = await account();
    if (!cur.id) throw new Error('kuku account switch: could not read the current account.');
    if (!cur.password && !passwordOf(cur.id)) throw new Error('kuku account switch: the password of the current account is unknown, so it was not switched (you would lose access to it).');
    rememberMailbox(cur.id, cur.password || passwordOf(cur.id));
    if (!passwordOf(cur.id)) throw new Error('kuku account switch: could not save the current account, so it was not switched.');
    const out = await call('/api/logout', { method: 'POST' }, 40000);
    if (out.status !== 200) throw new Error('kuku account switch: ' + (out.body.error || 'log out failed'));
    const nx = await account();
    if (!nx.id || nx.id === cur.id || !nx.password) throw new Error('kuku account switch: the new account could not be read.');
    rememberMailbox(nx.id, nx.password);
    saveSettings({ box: nx.id });
    try { require('./logs').add('kuku', `kuku account full (${cur.id}); switched to a new account ${nx.id}`, {}); } catch {}
    try {   // share the new session with your other computers
      const ex = await call('/api/session/export');
      if (ex.status === 200 && ex.body.cookies) { cloud.markReady('kukusession'); await cloud.pushNow('kukusession', [ex.body], () => 'main'); }
    } catch {}
    return nx;
  })().finally(() => { rotating = null; });
  return rotating;
}

async function createAddress(user, domain) {
  if (rotating) await rotating.catch(() => {});
  let a;
  try { a = await rawCreate(user, domain); }
  catch (e) {
    if (!e.limit || useMailtm()) throw e;
    // 1. kuku is full: delete the addresses that belong to no worker account, and try again.
    let freed = 0;
    try { freed = (await cleanupOrphans()).deleted || 0; } catch {}
    if (freed > 0) {
      try { a = await rawCreate(user, domain); } catch (e2) { if (!e2.limit) throw e2; }
    }
    // 2. nothing to delete (every address is a real worker): move to a fresh kuku account.
    if (!a) {
      try { await rotateAccount(); } catch (r) { throw new Error(`${e.message} (${r.message})`); }
      a = await rawCreate(user, domain);
    }
  }
  openSignups++;
  inflight.add(String(a).toLowerCase());
  return a;
}

// Delete a mailbox that did not become an account, so it does not use up kuku's address limit.
async function removeAddress(address) {
  if (useMailtm()) return;
  await call('/api/addresses', { method: 'DELETE', body: JSON.stringify({ addresses: [address] }) }, 30000);
}

// Start waiting before the mail is sent; resolves with the code. Await it after sending.
function waitOtp(address, { from = 'mangatoon', timeout = 120 } = {}) {
  if (useMailtm()) return tmOtp(address, timeout);
  return call(`/api/otp?address=${encodeURIComponent(address)}&from=${encodeURIComponent(from)}&timeout=${timeout}`, {}, (timeout + 15) * 1000)
    .then((r) => {
      if (!r.body.otp) throw new Error(r.body.error || 'No code arrived');
      return r.body.otp;
    });
}

// Log the mailbox (kuku) account in or out, or list the accounts remembered by instaddr.
async function login({ id, password, remember, confirmcode }) {
  const cur = await account().catch(() => null);
  if (cur && cur.id && cur.id === String(id).trim()) return { ok: true, already: true };
  const r = await call('/api/login', { method: 'POST', body: JSON.stringify({ id, password, remember: Boolean(remember), confirmcode: confirmcode || '' }) }, 40000);
  if (r.status === 200 || r.status === 202) return r.body;
  throw new Error(r.body.error || 'Login failed');
}
async function account() {
  const r = await call('/api/account');
  if (r.status !== 200 || !r.body.id) throw new Error(r.body.error || 'Not logged in');
  return r.body;
}
async function logout() {
  const r = await call('/api/logout', { method: 'POST' }, 30000);
  if (r.status !== 200) throw new Error(r.body.error || 'Could not log out');
  return r.body;
}
module.exports = { setKeepProvider, cleanupOrphans, release, removeAddress, rotateAccount, markBlocked, ensureInstaddr, account, saveSettings, info, createAddress, waitOtp, setPassword, config, login, logout, listMailboxes, passwordOf, rememberMailbox, forgetMailbox, syncFromCloud };
