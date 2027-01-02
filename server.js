const fs = require('fs');
const zlib = require('zlib');
const os = require('os');
const path = require('path');
const logs = require('./logs');
const http = require('http');
const mt = require('./mt');
const { ViewRunner } = require('./runner');
const proxyLib = require('./proxy');
const proxyFetch = require('./proxyfetch');
const accountsLib = require('./accounts');
const gmailLib = require('./gmail');
const mailbox = require('./mailbox');
const license = require('./keycheck');
const cloud = require('./cloud');
const auth = require('./auth');
let creatingAccount = false;
// For the kuku clean-up: every email that belongs to a real worker account is kept.
mailbox.setKeepProvider(async () => {      // local workers plus the ones stored in your database; if the database cannot be read, nothing is deleted
  try {
    if (!require('./keycheck').current().id) return null;
    const keep = new Set(accountsLib.view().map((a) => String(a.email || '').toLowerCase()).filter(Boolean));
    for (const r of await require('./cloud').pull('account')) if (r && r.email) keep.add(String(r.email).toLowerCase());
    return keep;
  } catch { return null; }
});

// Pull shared state (accounts, mailboxes, main, presets, favourites, proxies) from the
// cloud and merge it in. Runs when the license becomes valid, and on demand from /api/sync/now,
// so any server (the one on your phone, your always-on PC, a VPS) can sync with the others when you choose.
async function syncAll() {
  const a = await accountsLib.syncFromCloud();
  await mailbox.syncFromCloud();
  try { await mainLib.syncFromCloud(); await presetsSync(); await favoritesSync(); } catch {}
  await syncProxiesFromCloud();
  cloud.markReady('prefs');
  return { total: a.total, pulled: a.pulled };
}
license.onValid(async () => {
  const a = await syncAll();
  console.log(`  license ok: ${a.total} Mobi accounts in sync (${a.pulled} pulled from the cloud)`);
});
const likesLib = require('./likes');
const mainLib = require('./main');
const socialLib = require('./social');
mainLib.setSessionProvider(() => loadSession());

const PORT = Number(process.env.PORT || 8799);
const SESSION_FILE = path.join(__dirname, '.session.json');
const PROXY_FILE = path.join(__dirname, '.proxies.json');
const PUBLIC_DIR = path.join(__dirname, 'public');

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.png': 'image/png',
  '.svg': 'image/svg+xml',
  '.json': 'application/json; charset=utf-8',
  '.webmanifest': 'application/manifest+json; charset=utf-8'
};
const HISTORY_FILE = path.join(__dirname, '.history.json');
const pendingRegisterDevices = new Map();

function loadHistory() {
  try {
    const h = JSON.parse(fs.readFileSync(HISTORY_FILE, 'utf8'));
    return Array.isArray(h) ? h : [];
  } catch {
    return [];
  }
}

function addLikeHistory(s) {
  if (!s || !s.novel || s.phase === 'error' && !s.actionsDone) return;
  const list = loadHistory();
  list.unshift({
    kind: 'like',
    novelId: String(s.novel.id || ''),
    at: s.finishedAt || Date.now(),
    episodeId: String(s.novel.firstEpisodeId || ''),
    title: s.novel.title || '',
    cover: s.novel.cover || '',
    total: s.actionsTotal,
    ok: (s.liked || 0) + (s.already || 0),
    fail: s.failed || 0,
    liked: s.liked || 0,
    already: s.already || 0,
    accounts: s.accountsTotal,
    pages: s.pages,
    mode: s.mode,
    phase: s.phase,
    elapsedMs: s.elapsedMs || (s.finishedAt - s.startedAt) || 0
  });
  try { fs.writeFileSync(HISTORY_FILE, JSON.stringify(list.slice(0, 300), null, 2)); } catch {}
}

function addHistory(s) {
  if (!s || !s.done) return;
  const list = loadHistory();
  list.unshift({
    kind: 'view',
    novelId: String((s.novel && s.novel.id) || ''),
    at: s.endedAt || Date.now(),
    episodeId: s.episodeId,
    title: s.novel?.title || '',
    cover: s.novel?.cover || '',
    total: s.total,
    ok: s.ok,
    fail: s.fail,
    retried: s.retried || 0,
    elapsedMs: s.elapsedMs,
    rate: s.rate,
    lanes: s.processes
  });
  try {
    fs.writeFileSync(HISTORY_FILE, JSON.stringify(list.slice(0, 300), null, 2));
  } catch {}
}

/* ---------------- proxy config ---------------- */
// Shape on disk: { enabled, mode: 'failover'|'rotate', fallbackDirect, proxies: [{host,port,proto,user,pass}] }
function loadProxyConfig() {
  try {
    const c = JSON.parse(fs.readFileSync(PROXY_FILE, 'utf8'));
    return {
      enabled: Boolean(c.enabled),
      mode: c.mode === 'rotate' ? 'rotate' : 'failover',
      fallbackDirect: Boolean(c.fallbackDirect),
      proxies: Array.isArray(c.proxies) ? c.proxies : []
    };
  } catch {
    // fallbackDirect defaults OFF: the point of proxies is to never expose the real IP.
    return { enabled: false, mode: 'failover', fallbackDirect: false, proxies: [] };
  }
}

function saveProxyConfig(c) {
  try { fs.writeFileSync(PROXY_FILE, JSON.stringify(c, null, 2)); } catch {}
  cloud.push('proxy', () => [loadProxyConfig()], () => 'list');
}

// The proxy list follows your license too. If the database already has one, it is the truth.
async function syncProxiesFromCloud() {
  try {
    const remote = (await cloud.pull('proxy'))[0];
    if (remote && Array.isArray(remote.proxies)) { try { fs.writeFileSync(PROXY_FILE, JSON.stringify(remote, null, 2)); } catch {} }
    cloud.markReady('proxy');
    await cloud.pushNow('proxy', [loadProxyConfig()], () => 'list');
  } catch (e) { console.error('proxy sync:', e.message); }
}

// A proxy line as the user sees it, with any password hidden.
function proxyLabel(p) {
  const scheme = p.proto && p.proto !== 'auto' ? `${p.proto}://` : '';
  const cred = p.user ? `${p.user}:••@` : '';
  return `${scheme}${cred}${p.host}:${p.port}`;
}

// The UI shows saved proxies with the password masked (user:••@host:port). When that text is
// sent back, restore the real password from the saved entry instead of storing the mask.
const MASK = '••';
function parseProxyText(text) {
  const saved = loadProxyConfig().proxies;
  const res = proxyLib.parseList(String(text || ''));
  res.list = res.list.map((p) => {
    if (p.pass !== MASK) return p;
    const old = saved.find((s) => s.host === p.host && s.port === p.port && s.user === p.user);
    return { ...p, pass: old ? old.pass : '' };
  });
  return res;
}

// The payload workers need to run a proxied job, or null when direct.
// Favourite people: the heart on a profile adds it here, the Favourites page lists them. Shared between your devices.
const FAV_FILE = path.join(__dirname, '.favorites.json');
let favorites = [];
try { favorites = JSON.parse(fs.readFileSync(FAV_FILE, 'utf8')); if (!Array.isArray(favorites)) favorites = []; } catch {}
const favKey = (f) => String(f.id);
function saveFavorites() { try { fs.writeFileSync(FAV_FILE, JSON.stringify(favorites, null, 2)); } catch {} cloud.push('favorites', () => favorites, favKey); }
async function favoritesSync() {
  const remote = (await cloud.pull('favorites')).filter((r) => r && r.id);
  const seen = new Set(favorites.map(favKey));
  for (const r of remote) if (!seen.has(favKey(r))) favorites.push(r);
  fs.writeFileSync(FAV_FILE, JSON.stringify(favorites, null, 2));
  cloud.markReady('favorites');
  await cloud.pushNow('favorites', favorites, favKey);
}

// Ready-made comments the workers pick from (one each, in turn).
const PRESETS_FILE = path.join(__dirname, '.presets.json');
let presets = [];
try { presets = JSON.parse(fs.readFileSync(PRESETS_FILE, 'utf8')); if (!Array.isArray(presets)) presets = []; } catch {}
function savePresets() { try { fs.writeFileSync(PRESETS_FILE, JSON.stringify(presets, null, 2)); } catch {} cloud.push('presets', () => presets.map((t, i) => ({ k: String(i), t })), (r) => r.k); }
async function presetsSync() {
  const remote = (await cloud.pull('presets')).map((r) => r && r.t).filter(Boolean);
  presets = [...new Set([...presets, ...remote])];
  fs.writeFileSync(PRESETS_FILE, JSON.stringify(presets, null, 2));
  cloud.markReady('presets');
  await cloud.pushNow('presets', presets.map((t, i) => ({ k: String(i), t })), (r) => r.k);
}
const workersOnly = (emails) => accountsLib.usable(emails).filter((a) => !mainLib.isMain(a.email));
// Which accounts a request may see: the admin sees every account, each other user only their own.
const acctScope = (req) => { const u = auth.who(req); return auth.isAdmin(u) ? null : u; };

function activeProxyPayload() {
  const c = loadProxyConfig();
  if (!c.enabled || !c.proxies.length) return null;
  return { mode: c.mode, fallbackDirect: c.fallbackDirect, list: c.proxies };
}

// One real request before a run so a bad token / episode fails fast.
// When proxies are on, this probes them (never the real IP). The bar to start is the
// same one "Test all" uses — a proxy whose tunnel reaches the host — so a green proxy
// always lets you start, and the run's own retry/failover handles per-view flakiness.
// It still blocks on a dead session, and when NOTHING connects at all.
async function preflight(token, episodeId, proxy, kind = '') {
  if (!proxy) return mt.readPage(token, episodeId, { kind }, undefined);

  const list = proxy.list.slice();
  let cursor = 0;
  let good = null;       // a proxy returned a healthy page (best case)
  let authErr = null;    // a definitive account error (e.g. expired session): more proxies won't help
  let reachable = false; // at least one proxy tunnel reaches the host — same bar as "Test all"

  async function lane() {
    while (cursor < list.length && !good && !authErr) {
      const p = list[cursor++];
      // 1) Full page read: catches a healthy page or a dead session fast.
      const ag = new proxyLib.ProxyAgent({ ...p });
      let read = null;
      try { read = await mt.readPage(token, episodeId, { kind }, ag); }
      catch { /* flaky at the page read; fall through to a plain reachability check */ }
      finally { ag.destroy(); }
      if (read) {
        if (read.ok) { good = read; break; }
        reachable = true; // a reply came back, so the tunnel works
        if (read.errorCode === -1000 || read.errorCode === 404) { authErr = read; break; }
        continue;
      }
      // 2) The page read threw. Is the tunnel itself reachable (what Test all checks)?
      if (!reachable) {
        const t = await proxyLib.testProxy({ ...p }).catch(() => ({ ok: false }));
        if (t.ok) reachable = true;
      }
    }
  }
  await Promise.all(Array.from({ length: Math.min(8, list.length) }, lane));

  if (good) return good;
  if (authErr) return authErr;
  // A green proxy can reach the host: let the run start and retry per view.
  if (reachable) return { ok: true, status: 200, viaProxyTunnel: true };
  // Nothing connected. Only touch the real IP if the user explicitly opted in.
  if (proxy.fallbackDirect) return mt.readPage(token, episodeId, { kind }, undefined);
  return {
    ok: false,
    status: 0,
    proxyAllDown: true,
    message: 'None of your proxies could reach the server right now. Re-test them in Settings — free proxies drop in and out.'
  };
}

const runner = new ViewRunner();
const clients = new Set();
let broadcastTimer = null;

// The signed-in session. With the license gate there is no separate Mobi sign-in any more:
// when no session is saved, the first logged-in account from the Accounts tab is used.
function loadSession() {
  // One identity everywhere: the main account when there is one (its name and picture show in the profile and sidebar,
  // and it does the searching), otherwise the account you signed in with.
  const mn = mainLib.stored();
  if (mn) return { token: mn.token, email: mn.email, nickname: mn.nickname || '', uid: mn.uid || '', udid: mn.device && mn.device._udid, device: mn.device, isMain: true };
  try {
    const s = JSON.parse(fs.readFileSync(SESSION_FILE, 'utf8'));
    if (s && s.token) return s;
  } catch {}
  const a = accountsLib.usable()[0];
  if (!a) return null;
  return { token: a.token, email: a.email, nickname: a.nickname || '', uid: a.uid || '', udid: a.device && a.device._udid, device: a.device, fromAccounts: true };
}

function saveSession(data) {
  fs.writeFileSync(SESSION_FILE, JSON.stringify(data, null, 2));
}

function clearSession() {
  try {
    fs.unlinkSync(SESSION_FILE);
  } catch {}
}

function maskToken(t) {
  const x = String(t || '');
  return x.length <= 10 ? '••••' : `${x.slice(0, 4)}••••••••${x.slice(-4)}`;
}

function pushEvent(state) {
  const payload = `data: ${JSON.stringify(state)}\n\n`;
  for (const res of clients) {
    res.write(payload);
  }
}

runner.on('start', (s) => pushEvent(s));
runner.on('done', (s) => {
  addHistory(s);
  if (s.fail > 0) logs.add('views', `${s.fail} of ${s.done} views failed`, { ok: s.ok, retried: s.retried, proxies: s.proxies, blocked: s.blocked ? 'yes' : '' });
  if (broadcastTimer) {
    clearTimeout(broadcastTimer);
    broadcastTimer = null;
  }
  pushEvent(s);
});
runner.on('update', () => {
  if (broadcastTimer) return;
  broadcastTimer = setTimeout(() => {
    broadcastTimer = null;
    pushEvent(runner.getState());
  }, 50);
});

function readBody(req, maxSize = 1e6) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (c) => {
      size += c.length;
      if (size > maxSize) {
        req.destroy();
        reject(new Error('Payload too large'));
        return;
      }
      chunks.push(c);
    });
    req.on('end', () => {
      try {
        resolve(chunks.length ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : {});
      } catch {
        reject(new Error('Invalid JSON'));
      }
    });
    req.on('error', reject);
  });
}

function wantsGzip(req) {
  return /gzip/.test(String((req && req.headers && req.headers['accept-encoding']) || ''));
}

function json(res, status, data, req) {
  const body = Buffer.from(JSON.stringify(data));
  const headers = { 'content-type': 'application/json; charset=utf-8' };
  if (req && body.length > 800 && wantsGzip(req)) {
    const z = zlib.gzipSync(body);
    headers['content-encoding'] = 'gzip';
    headers['content-length'] = z.length;
    res.writeHead(status, headers);
    return res.end(z);
  }
  headers['content-length'] = body.length;
  res.writeHead(status, headers);
  res.end(body);
}

const STATIC_GZ = new Map();
function serveStatic(res, urlPath, req) {
  const rel = urlPath === '/' ? 'index.html' : urlPath.replace(/^\/+/, '');
  const full = path.normalize(path.join(PUBLIC_DIR, rel));
  if (!full.startsWith(PUBLIC_DIR) || !fs.existsSync(full)) {
    res.writeHead(404);
    res.end('Not found');
    return;
  }
  const ext = path.extname(full);
  const headers = {
    'content-type': MIME[ext] || 'application/octet-stream',
    'cache-control': ext === '.png' ? 'public, max-age=86400' : 'no-cache'
  };
  if (['.html', '.js', '.css', '.svg', '.json'].includes(ext) && wantsGzip(req)) {
    const mtime = fs.statSync(full).mtimeMs;
    let hit = STATIC_GZ.get(full);
    if (!hit || hit.mtime !== mtime) {
      hit = { mtime, data: zlib.gzipSync(fs.readFileSync(full)) };
      STATIC_GZ.set(full, hit);
    }
    headers['content-encoding'] = 'gzip';
    headers['content-length'] = hit.data.length;
    res.writeHead(200, headers);
    return res.end(hit.data);
  }
  res.writeHead(200, headers);
  fs.createReadStream(full).pipe(res);
}

// One signup: mailbox -> Mobi code -> register -> save. Used by the single button and by the bulk run.
const manualDevices = new Map();
async function createOne(body, ctl) {
  const res = null;
  const json = (_r, status, data) => ({ status, body: data });
  let name = String(body.name || '').trim().toLowerCase();
  const cfgNow = mailbox.config();
  const viaGmail = gmailLib.enabled();
  const domain = viaGmail ? 'gmail.com' : String(body.domain || cfgNow.last || '').trim().toLowerCase();
  if (viaGmail) name = '';
  if (name && !/^[a-z0-9][a-z0-9._-]{2,30}$/.test(name)) {
    return json(res, 400, { ok: false, step: 'input', message: 'Name: 3 to 31 letters, numbers, dot, dash or underscore.' });
  }
  if (!domain) return json(res, 400, { ok: false, step: 'input', message: 'Pick a domain.' });
  if ((cfgNow.off || []).includes(domain)) return json(res, 400, { ok: false, step: 'input', message: `${domain} is switched off in Settings.` });
  if (body.password) {
    const pw = String(body.password);
    if (pw.length < 6) return json(res, 400, { ok: false, step: 'input', message: 'Password must be at least 6 characters.' });
    mailbox.setPassword(pw);
  }
  const password = mailbox.config().password;
  if (!ctl) {
    if (creatingAccount) return json(res, 409, { ok: false, step: 'busy', message: 'One account is already being created. Wait for it to finish.' });
    creatingAccount = true;
  }
  let step = 'mailbox';
  let agent, usedProxyKey = '';
  let madeEmail = '', signedUp = false;
  try {
    let email;
    if (viaGmail) {
      email = gmailLib.nextAlias();                                   // 1. next plus address of the Gmail inbox
      name = email.split('@')[0];
    } else if (name) {
      email = await mailbox.createAddress(name, domain);              // 1. make the address the user typed
    } else {
      // No name typed: prefix + next number, skipping any that are already taken.
      let made = '';
      const c0 = mailbox.config();
      const reserve = () => lockRun(async () => { const cc = mailbox.config(); const n = cc.next; mailbox.saveSettings({ next: n + 1 }); return n; });   // quick: only the number is handed out one at a time
      let em = '';
      for (let tries = 0; tries < 40 && !em; tries++) {
        const n = await reserve();
        try { em = await mailbox.createAddress(`${c0.prefix}${n}`, domain); made = `${c0.prefix}${n}`; }
        catch (e) { if (!e.taken) throw e; }
      }
      if (!em) throw new Error('Could not find a free name after 40 tries. Change the prefix in Settings.');
      email = em;
      name = made;
    }
    madeEmail = viaGmail ? '' : email;
    if (!viaGmail) mailbox.saveSettings({ last: domain });
    step = 'otp';
    const device = mt.randomDevice();                                 // always a brand-new phone (id, model, region, network)
    // Sign up from a proxy too, so accounts do not all share your IP. Same proxy for the code and the signup.
    // A dead proxy must not stop the signup: try a few, then go direct if "fallback to direct" is on.
    const pc = loadProxyConfig();
    const useProxy = mailbox.config().proxy !== false && pc.proxies.length;
    const knownDead = (k) => { const c = proxyOkCache.get(k); return Boolean(c && !c.ok && Date.now() - c.at < 300000); };
    const free = () => pc.proxies.filter((p) => { const k = proxyLib.keyOf(p); return !coolingDown(k) && !proxyBusy.has(k) && !knownDead(k); });
    if (ctl && ctl.stopped) throw new Error('Stopped.');
    const waiting = viaGmail ? gmailLib.waitOtp(email) : mailbox.waitOtp(email);   // 2. start listening first
    waiting.catch(() => {});
    let sent = null, lastErr = null;
    const limited = (r) => r && !r.ok && /try again|later|too many|frequent/i.test(r.message || '');
    // Reserve a proxy for this signup alone, send the code through it, and keep it until the signup ends.
    const tryProxy = async (p) => {
      const k = proxyLib.keyOf(p);
      if (proxyBusy.has(k) || coolingDown(k)) return false;
      proxyBusy.add(k);
      const a = new proxyLib.ProxyAgent({ ...p });
      try {
        const r = await mt.sendCode(email, device, a);
        if (limited(r)) { lastErr = new Error('Mobi rate-limited this proxy'); coolDown(k); proxyBusy.delete(k); a.destroy(); return false; }
        sent = r; agent = a; usedProxyKey = k; setLastGoodProxy(k); return true;
      } catch (e) { lastErr = e; proxyBusy.delete(k); a.destroy(); return false; }
    };
    if (useProxy) {
      // Wait a little if every working proxy is busy with another signup.
      for (let w = 0; w < 60 && !free().length && pc.proxies.some((p) => proxyBusy.has(proxyLib.keyOf(p))); w++) { if (ctl && ctl.stopped) throw new Error('Stopped.'); await new Promise((r) => setTimeout(r, 1000)); }
      const mem = lastGoodProxy();
      const mine = mem && free().find((p) => proxyLib.keyOf(p) === mem);
      if (mine) await tryProxy(mine);                                  // first the one that worked last time, no testing
      if (!sent) {
        const cand = free().sort(() => Math.random() - 0.5).slice(0, 8);
        const tested = await Promise.all(cand.map(async (p) => {
          const k = proxyLib.keyOf(p), c = proxyOkCache.get(k);
          if (c && Date.now() - c.at < 300000) return { p, ok: c.ok, ms: c.ms };
          const r = await proxyLib.testProxy({ ...p }, 4000).catch(() => ({ ok: false }));
          proxyOkCache.set(k, { ok: Boolean(r.ok), ms: r.ms || 99999, at: Date.now() });
          return { p, ok: r.ok, ms: r.ms || 99999 };
        }));
        const good = tested.filter((x) => x.ok).sort((x, y) => x.ms - y.ms).slice(0, 5);
        for (const g of good) { if (await tryProxy(g.p)) break; }
      }
      if (!sent && pc.fallbackDirect === false) throw new Error(`None of the proxies could reach Mobi${lastErr ? ' (' + lastErr.message + ')' : ''}. Test and clean your proxies in Settings.`);
    }
    await new Promise((r) => setTimeout(r, sent ? 0 : 1500));
    if (!sent) { agent = undefined; sent = await mt.sendCode(email, device); }   // 3. Mobi sends the code
    if (!sent.ok) {
      // Mobi answers in the language of the fake phone, so ask once more with an English one to be sure.
      const dom = email.split('@')[1];
      let refused = /not supported/i.test(sent.message || '');
      if (!refused && !/try again|later/i.test(sent.message || '')) {
        const probe = await mt.sendCode(`probe${Date.now().toString(36)}@${dom}`, mt.englishDevice()).catch(() => null);
        refused = Boolean(probe && !probe.ok && /not supported/i.test(probe.message || ''));
      }
      if (refused && !viaGmail) mailbox.markBlocked(dom);
      return json(res, 400, { ok: false, step, email, blocked: refused ? (domain || email.split('@')[1]) : '', message: refused ? `Mobi does not accept ${email.split('@')[1]}. It is now greyed out in Settings. Pick another domain.` : `Mobi would not send the code: ${sent.message || 'unknown reason'}` });
    }
    if (ctl && ctl.stopped) throw new Error('Stopped.');
    const code = await (ctl ? Promise.race([waiting, ctl.wake.then(() => { throw new Error('Stopped.'); })]) : waiting);   // 4. read the code from the mailbox
    step = 'register';
    const reg = await mt.register(email, password, code, sent.device || device, agent); // 5. create the account
    if (!reg.ok) return json(res, 400, { ok: false, step, email, message: `Mobi rejected the signup: ${reg.message || 'unknown reason'}` });
    signedUp = true;
    const acct = await accountsLib.addCreated({ email, password, token: reg.token, uid: reg.uid, device: reg.device || sent.device || device, made: { domain: email.split('@')[1], proxy: usedProxyKey ? usedProxyKey.replace(/^.*@/, '') : 'direct' }, owner: auth.who(req) });
    // Give it a name and a picture so it does not stay "Anonymous" (best effort: never fails the signup).
    let profileNote = '';
    if (mailbox.config().randomProfile !== false) {
      try {
        const dir = path.join(__dirname, 'avatars');
        const pics = fs.existsSync(dir) ? fs.readdirSync(dir).filter((f) => /\.(jpe?g|png|webp)$/i.test(f)) : [];
        const pic = pics.length ? pics[Math.floor(Math.random() * pics.length)] : '';
        const r = await accountsLib.editProfile(email, { nickname: accountsLib.randomName(), image: pic ? fs.readFileSync(path.join(dir, pic)) : null, imageName: pic, agent });
        acct.nickname = r.nickname;
      } catch (e) { profileNote = ` (name/picture not set: ${e.message})`; }
    }
    return json(res, 200, { ok: true, email, note: profileNote, uid: acct.uid, nickname: acct.nickname, ...accountsLib.summary(acctScope(req)), accounts: accountsLib.view(acctScope(req)) });
  } catch (e) {
    return json(res, 400, { ok: false, step, message: e.message });
  } finally {
    if (agent) agent.destroy();
    if (usedProxyKey) proxyBusy.delete(usedProxyKey);
    if (madeEmail) { mailbox.release(madeEmail); if (!signedUp) mailbox.removeAddress(madeEmail).catch(() => {}); }   // a failed signup leaves no mailbox behind
    if (!ctl) creatingAccount = false;
  }
}

// Make many accounts one after another, until the wanted number is reached. The job is saved to disk, so a restart of the app carries on with it.
const BULK_FILE = path.join(__dirname, '.bulkjob.json');
let bulk = { running: false, stop: false, total: 0, ok: 0, fail: 0, attempts: 0, last: '', error: '', why: {}, startedAt: 0, endedAt: 0 };
function saveBulk() {
  try { const { ctl, kill, ...b } = bulk; fs.writeFileSync(BULK_FILE, JSON.stringify(b)); } catch {}
}
const noteWhy = (msg) => { const k = String(msg || 'unknown').replace(/\s+/g, ' ').slice(0, 140); bulk.why[k] = (bulk.why[k] || 0) + 1; };
async function runBulk(count, base) {
  let domain = base.domain, consec = 0, inflight = 0;
  const kills = new Set();
  bulk.kill = () => { for (const k of kills) k(); };
  const nextDomain = async () => {
    const info = await mailbox.info().catch(() => null);
    const c = mailbox.config();
    return info && (info.domains || []).find((d) => d !== domain && !(c.off || []).includes(d) && !(c.blocked || []).includes(d));
  };
  // How many at once: as asked, but never more than the proxies that really work (each signup gets its own IP).
  // Test them all together first (about 4 seconds), so a dead proxy never takes a worker's place.
  const pc = loadProxyConfig();
  const wantProxy = mailbox.config().proxy !== false && pc.proxies.length;
  let par = Math.max(1, Math.min(10, base.parallel || 1, count));
  if (wantProxy) {
    const tested = await Promise.all(pc.proxies.map(async (p) => {
      const k = proxyLib.keyOf(p);
      const r = await proxyLib.testProxy({ ...p }, 4000).catch(() => ({ ok: false }));
      proxyOkCache.set(k, { ok: Boolean(r.ok), ms: r.ms || 99999, at: Date.now() });
      return Boolean(r.ok) && !coolingDown(k);
    }));
    const working = tested.filter(Boolean).length;
    bulk.proxiesWorking = working; bulk.proxiesTotal = pc.proxies.length;
    if (pc.fallbackDirect === false) {
      if (!working) { bulk.error = 'None of your proxies work right now. Test and clean them in Settings.'; bulk.stop = true; saveBulk(); return; }
      par = Math.max(1, Math.min(par, working));
    }
  }
  bulk.parallel = par;
  saveBulk();
  const limit = base.name ? bulk.attempts + 1 : count * 3 + par;
  async function worker(idx) {
    await new Promise((r) => setTimeout(r, idx * 1500));              // start them a moment apart
    while (!bulk.stop && bulk.ok + inflight < count && bulk.attempts < limit) {
      bulk.attempts++; inflight++;
      // Each attempt has its own switch, so a stuck one can be cut off (Stop, or 150 seconds) without blocking the others.
      const att = { stopped: false }; att.wake = new Promise((r) => { att.fire = r; });
      const kill = () => { att.stopped = true; att.fire(); };
      kills.add(kill);
      const cur = createOne({ name: base.name, domain, password: base.password }, att).catch((e) => ({ body: { ok: false, message: e.message } }));
      let timer;
      const timeout = new Promise((r) => { timer = setTimeout(() => { kill(); r({ body: { ok: false, message: 'Took longer than 150 seconds (Mobi or the mailbox did not answer).' } }); }, 150000); });
      const out = await Promise.race([cur, att.wake.then(() => ({ body: { ok: false, message: 'Stopped.' } })), timeout]);
      clearTimeout(timer); kills.delete(kill); inflight--;
      if (bulk.stop) break;
      if (out.body.ok) { bulk.ok++; consec = 0; bulk.last = out.body.email; bulk.error = ''; }
      else {
        bulk.fail++; consec++; bulk.error = out.body.message || 'It failed.'; noteWhy(bulk.error);
        if (out.body.message !== 'Stopped.') logs.add('create', bulk.error, { step: out.body.step, email: out.body.email, domain: domain, blocked: out.body.blocked ? 'yes' : '' });
        if (out.body.blocked) {                         // Mobi refused this domain: move to another one
          const next = await nextDomain();
          if (!next) { bulk.error = 'No domain is left that Mobi accepts.'; bulk.stop = true; break; }
          domain = next;
        } else if (consec === 2 || consec === 4) {      // failing on one domain: try another one
          const next = await nextDomain(); if (next) domain = next;
        }
        if (consec >= 6 + par) { bulk.error = `Stopped after ${consec} failures in a row. Last reason: ${bulk.error}`; bulk.stop = true; break; }
      }
      saveBulk();
    }
  }
  await Promise.all(Array.from({ length: par }, (_, i) => worker(i)));
  if (bulk.error && /^(Stopped after|No domain)/.test(bulk.error)) { /* keep the reason on screen */ }
}

// The proxy that last got a signup through, remembered so it is used first next time (no testing).
const LAST_PROXY_FILE = path.join(__dirname, '.lastproxy.json');
// Proxies Mobi rate-limited for signups: skipped for signups only until the time passes. They stay in the list and keep working for views and likes.
const proxyBusy = new Set();                 // proxies being used by a signup right now: parallel signups never share one
const proxyOkCache = new Map();              // proxy -> { ok, ms, at }: a test is trusted for 5 minutes
let nameChain = Promise.resolve();           // names are handed out one at a time, so parallel signups never pick the same number
const lockRun = (fn) => { const p = nameChain.then(fn, fn); nameChain = p.catch(() => {}); return p; };
const signupCooldown = new Map();
const coolingDown = (k) => (signupCooldown.get(k) || 0) > Date.now();
const coolDown = (k) => signupCooldown.set(k, Date.now() + 15 * 60 * 1000);
const lastGoodProxy = () => { try { return JSON.parse(fs.readFileSync(LAST_PROXY_FILE, 'utf8')).key || ''; } catch { return ''; } };
const setLastGoodProxy = (key) => { try { fs.writeFileSync(LAST_PROXY_FILE, JSON.stringify({ key })); } catch {} };
let proxyJob = { running: false, done: 0, total: 0, startedAt: 0, endedAt: 0, result: null, error: '' };
const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);

  // Safe defaults for every response: no sniffing, no framing, no referrer leaks, API never cached.
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('X-Frame-Options', 'DENY');
  res.setHeader('Referrer-Policy', 'no-referrer');
  if (url.pathname.startsWith('/api/')) res.setHeader('Cache-Control', 'no-store');

  try {
    /* ---------------- app login (ID + password) ---------------- */
    // State-changing calls must come from this site itself, never from another website in the browser.
    if (url.pathname.startsWith('/api/') && req.method !== 'GET' && req.method !== 'HEAD') {
      const o = req.headers.origin;
      if (o && new URL(o).host !== req.headers.host) return json(res, 403, { error: 'Cross-site request blocked.' });
    }
    // Public probe: lets the app list and health-check saved backends by device name, before sign-in.
    if (url.pathname === '/api/whoami' && req.method === 'GET') {
      return json(res, 200, { app: 'liwoo', host: os.hostname(), name: (process.env.LIWOO_NAME || os.hostname()) });
    }
    if (url.pathname === '/api/auth/state' && req.method === 'GET') {
      await auth.ensureLoaded();
      const me = auth.who(req);
      return json(res, 200, { setup: !auth.hasUser(), loggedIn: Boolean(me), user: me || '', admin: auth.isAdmin(me), canSetup: auth.isLocal(req), needsDb: !license.hasDatabase(), perms: auth.permsOf(me) });
    }
    // First run on a new computer: type the database address once. Only on the computer itself, only if none is set.
    if (url.pathname === '/api/db/connect' && req.method === 'POST') {
      if (!auth.isLocal(req)) return json(res, 403, { error: 'Do this on the computer that runs the app, or set MONGO_URI before npm start.' });
      if (license.hasDatabase()) return json(res, 400, { error: 'A database is already connected.' });
      try {
        const b = await readBody(req);
        const boot = license.bootUrl();
        if (!boot) return json(res, 400, { error: 'No gateway address in defaults.json.' });
        let r;
        try { r = await fetch(boot, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ id: b.id, password: b.password }), signal: AbortSignal.timeout(15000) }); }
        catch { return json(res, 400, { error: 'Could not reach the gateway. Check your internet.' }); }
        const d = await r.json().catch(() => ({}));
        if (!r.ok || !d.mongoUri) return json(res, r.status === 401 ? 401 : 400, { error: d.error || 'The gateway refused.' });
        await license.setDatabase(d.mongoUri);
        license.saveRelayKey(d.relayKey);
        try { require('./relay').start({ port: PORT }); } catch {}
        await auth.ensureLoaded();
        return json(res, 200, { ok: true });
      } catch (e) { return json(res, 400, { error: e.message }); }
    }
    if (url.pathname === '/api/auth/setup' && req.method === 'POST') {
      // first run only, and only from this computer
      if (!auth.isLocal(req)) return json(res, 403, { error: 'Create the login on the computer that runs the app.' });
      const b = await readBody(req);
      try {
        const id = await auth.setup(b.id, b.password);
        res.setHeader('Set-Cookie', await auth.login(req, id, b.password));
        await auth.saveLicenseKey(id, license.savedKey());
        return json(res, 200, { ok: true });
      } catch (e) { return json(res, 400, { ok: false, error: e.message }); }
    }
    if (url.pathname === '/api/auth/login' && req.method === 'POST') {
      const b = await readBody(req);
      try {
        res.setHeader('Set-Cookie', await auth.login(req, b.id, b.password));
        await auth.restoreLicense(b.id);
        await auth.saveLicenseKey(String(b.id).trim().toLowerCase(), license.savedKey());
        return json(res, 200, { ok: true });
      } catch (e) { return json(res, 401, { ok: false, error: e.message }); }
    }
    if (url.pathname === '/api/auth/logout' && req.method === 'POST') {
      res.setHeader('Set-Cookie', auth.clearCookie());
      return json(res, 200, { ok: true });
    }
    // Peer sync: another of the user's own servers (phone, PC, VPS) pulls this server's agent
    // config. Allowed from localhost, or with the matching shared sync key, so it needs no login.
    if (url.pathname === '/api/agent/export' && req.method === 'GET') {
      const ag = require('./agent');
      const k = ag.syncKey(), given = url.searchParams.get('key') || '';
      if (!auth.isLocal(req) && !(k && given === k)) return json(res, 403, { error: 'Bad or missing sync key.' });
      return json(res, 200, ag.exportState());
    }
    // everything else under /api needs the signed-in user
    if (url.pathname.startsWith('/api/') && !auth.who(req)) {
      return json(res, 401, { error: 'Sign in first.', auth: true });
    }
    if (url.pathname.startsWith('/api/')) {
      const who0 = auth.who(req), shared = req.method === 'GET' && (url.pathname === '/api/accounts' || url.pathname === '/api/grabber');   // lists the other pages pick accounts from
      const need = shared ? '' : auth.featureOf(url.pathname);
      if (need && !auth.can(who0, need)) return json(res, 403, { error: 'You do not have access to this.', denied: true });
    }
    if (url.pathname === '/api/auth/password' && req.method === 'POST') {
      const b = await readBody(req);
      try { await auth.changePassword(auth.who(req), b.current, b.next); return json(res, 200, { ok: true }); }
      catch (e) { return json(res, 400, { ok: false, error: e.message }); }
    }

    /* ---------------- users: only the admin manages them ---------------- */
    if (url.pathname.startsWith('/api/users')) {
      const me = auth.who(req);
      if (!auth.isAdmin(me)) return json(res, 403, { error: 'Only the admin can do this.' });
      if (url.pathname === '/api/users' && req.method === 'GET') { await auth.sync(); return json(res, 200, { users: auth.list(), me }); }
      const b = await readBody(req);
      try {
        if (url.pathname === '/api/users/create') await auth.createUser(b.id, b.password);
        else if (url.pathname === '/api/users/rename') {
          const to = await auth.renameUser(b.from, b.to);
          if (String(b.from).trim().toLowerCase() === me) res.setHeader('Set-Cookie', auth.cookieFor(to, Boolean(req.headers['x-mv-relay'])));
        }
        else if (url.pathname === '/api/users/password') await auth.setUserPassword(b.id, b.password);
        else if (url.pathname === '/api/users/remove') await auth.removeUser(b.id, me);
        else if (url.pathname === '/api/users/perms') await auth.setPerms(b.id, b.perms);
        else return json(res, 404, { error: 'Not found' });
        return json(res, 200, { ok: true, users: auth.list() });
      } catch (e) { return json(res, 400, { ok: false, error: e.message }); }
    }

    /* ---------------- full backup / restore: only the admin ---------------- */
    if (url.pathname.startsWith('/api/backup')) {
      if (!auth.isAdmin(auth.who(req))) return json(res, 403, { error: 'Only the admin can back up or restore.' });
      const backup = require('./backup');
      const splitCats = (s) => String(s || '').split(',').map((x) => x.trim()).filter(Boolean);
      if (url.pathname === '/api/backup/catalog' && req.method === 'GET') return json(res, 200, { categories: backup.catalog() });
      if (url.pathname === '/api/backup/export' && req.method === 'GET') return json(res, 200, backup.exportAll(splitCats(url.searchParams.get('cats'))));
      if (url.pathname === '/api/backup/import' && req.method === 'POST') {
        const b = await readBody(req, 50e6);   // backups can be large (many accounts)
        try { return json(res, 200, { ok: true, restored: backup.importAll(b.backup, Array.isArray(b.cats) ? b.cats : null), restart: true }); }
        catch (e) { return json(res, 400, { ok: false, error: e.message }); }
      }
      return json(res, 404, { error: 'Not found' });
    }

    /* ---------------- license (managed from Settings) ---------------- */
    if (url.pathname === '/api/license/key' && req.method === 'GET') {
      // only the admin may see the key; everyone else gets a hidden version
      const k = license.savedKey() || '';
      return json(res, 200, { key: auth.isAdmin(auth.who(req)) ? k : (k ? k.slice(0, 4) + '…' + k.slice(-3) : '') });
    }
    if (url.pathname === '/api/license' && req.method === 'GET') {
      await license.isValid();
      return json(res, 200, license.publicState());
    }
    if (url.pathname === '/api/license/activate' && req.method === 'POST') {
      const key = String((await readBody(req)).key || '');
      const r = await license.activate(key);
      if (r.ok) await auth.saveLicenseKey(auth.who(req), key.trim());
      return json(res, r.ok ? 200 : 400, r);
    }
    if (url.pathname === '/api/license/deactivate' && req.method === 'POST') {
      license.deactivate();
      return json(res, 200, { ok: true });
    }
    // everything else under /api needs a valid license too
    if (url.pathname.startsWith('/api/') && !(await license.isValid())) {
      return json(res, 402, { error: 'A valid license is required.', license: true });
    }

    // The few app settings that should follow you (not the theme: that is per device).
    if (url.pathname === '/api/app/update' && req.method === 'GET') {
      try { const i = await require('./appupdate').latest(); return json(res, 200, { code: i.code, size: i.size, name: i.name }); } catch (e) { return json(res, 502, { error: e.message }); }
    }
    if (url.pathname === '/api/app/apk' && req.method === 'GET') {
      try { return await require('./appupdate').sendApk(res); } catch (e) { return json(res, 502, { error: e.message }); }
    }
    if (url.pathname.startsWith('/api/groups')) {
      const gp = require('./groups'); const p = url.pathname;
      try {
        if (p === '/api/groups' && req.method === 'GET') { gp.warm(url.searchParams.get('email') || ''); return json(res, 200, await gp.list(url.searchParams.get('email') || '', url.searchParams.get('lang') || '')); }
        if (p === '/api/groups/members' && req.method === 'GET') return json(res, 200, await gp.members(url.searchParams.get('id') || '', url.searchParams.get('email') || ''));
        if (p === '/api/groups/conversations' && req.method === 'GET') return json(res, 200, await gp.conversations(url.searchParams.get('email') || ''));
        if (p === '/api/groups/join' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.startJoin({ ids: b.ids, emails: b.emails, lang: b.lang })); }
        if (p === '/api/groups/join/stop' && req.method === 'POST') return json(res, 200, gp.stopJoin());
        if (p === '/api/groups/job' && req.method === 'GET') return json(res, 200, gp.jobStatus());
        if (p === '/api/groups/chat' && req.method === 'GET') return json(res, 200, await gp.history(url.searchParams.get('id') || '', url.searchParams.get('email') || ''));
        if (p === '/api/groups/notices' && req.method === 'GET') return json(res, 200, await gp.notices(url.searchParams.get('email') || ''));
        if (p === '/api/groups/mentions' && req.method === 'GET') return json(res, 200, await gp.mentions(url.searchParams.get('email') || ''));
        if (p === '/api/groups/review' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.review(b.conv, b.id, b.action, b.email)); }
        if (p === '/api/groups/voice' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.voice(b.id, Buffer.from(String(b.audio || ''), 'base64'), Number(b.dur) || 1, b.email)); }
        if (p === '/api/groups/image' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.image(b.id, Buffer.from(String(b.data || ''), 'base64'), Number(b.w) || 0, Number(b.h) || 0, b.email)); }
        if (p === '/api/groups/send' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.send(b.id, b.text, b.email, b.reply)); }
        if (p === '/api/groups/retract' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.retract(b.id, b.messageId, b.email)); }
        if (p === '/api/groups/kick' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.kick(b.id, b.userIds, b.email)); }
        if (p === '/api/groups/admin' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.setAdmin(b.id, b.userIds, b.on, b.email)); }
        if (p === '/api/groups/quit' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.quit(b.id, b.email)); }
        if (p === '/api/groups/pin' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.sticky(b.id, b.messageId, b.on, b.email)); }
        if (p === '/api/groups/config' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.config(b.id, b, b.email)); }
        if (p === '/api/groups/box' && req.method === 'GET') return json(res, 200, await gp.boxInfo(url.searchParams.get('id') || '', url.searchParams.get('email') || ''));
        if (p === '/api/groups/box/open' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.openBox(b.id, b.conv, b.email)); }
        if (p === '/api/groups/box/drop' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.dropBox(b.conv, b.amount, b.count, b.type, b.desc, b.email)); }
        if (p === '/api/groups/box/thank' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await gp.thankBox(b.conv, b.box, b.content, b.email)); }
      } catch (e) { return json(res, 400, { error: e.message }); }
    }
    if (url.pathname === '/api/grabber' && (req.method === 'GET' || req.method === 'POST')) {
      const g = require('./grabber');
      if (req.method === 'POST') g.setConfig(await readBody(req));
      const mn = mainLib.stored();
      const choices = (mn ? [{ email: mn.email, uid: String(mn.uid || ''), nickname: mn.nickname || '', image: mn.image || '', main: true }] : []).concat(accountsLib.everyone(acctScope(req)));
      return json(res, 200, { ...g.status(), choices });
    }
    // Groups the skip list can pick from: the groups joined by the accounts that grab (the same accounts that read the live feed).
    if (url.pathname === '/api/feeder' && (req.method === 'GET' || req.method === 'POST')) {
      const f = require('./feeder');
      return json(res, 200, req.method === 'POST' ? f.setConfig(await readBody(req)) : f.status());
    }
    if (url.pathname === '/api/grabber/reset' && req.method === 'POST') { require('./grabber').resetStats(); return json(res, 200, { ok: true }); }
    // AI accounts: roles for any signed-in user; the brain key is admin only.
    if (url.pathname.startsWith('/api/agent')) {
      const ag = require('./agent');
      const uid = auth.who(req);
      try {
        if (url.pathname === '/api/agent' && req.method === 'GET') return json(res, 200, ag.listRoles(uid));
        if (url.pathname === '/api/agent/role' && req.method === 'GET') return json(res, 200, ag.getRole(url.searchParams.get('email') || ''));
        if (url.pathname === '/api/agent/role' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, ag.setRole(b.email, b)); }
        if (url.pathname === '/api/agent/role/remove' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, { ok: ag.removeRole(b.email) }); }
        if (url.pathname === '/api/agent/compile' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await ag.compile(b.email, b.prompt)); }
        // In-chat operator command (/cc, /active, /pause...). Never sent to the other person.
        if (url.pathname === '/api/agent/cmd' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, ag.applyCommand(b.email, b.conv, b.text)); }
        // The shared secret that lets this server's config be pulled by the user's other servers.
        if (url.pathname === '/api/agent/synckey' && req.method === 'GET') return json(res, 200, { set: Boolean(ag.syncKey()) });
        if (url.pathname === '/api/agent/synckey' && req.method === 'POST') { const b = await readBody(req); ag.setSyncKey(b.key); return json(res, 200, { ok: true, set: Boolean(ag.syncKey()) }); }
        // Each user's own provider keys (OpenRouter, Anthropic, Gemini key, Gemini session). Never returns a raw key.
        if (url.pathname === '/api/agent/providers' && req.method === 'GET') return json(res, 200, { providers: ag.userProviders(uid), hasAny: ag.hasAnyProvider(uid) });
        if (url.pathname === '/api/agent/providers' && req.method === 'POST') {
          const b = await readBody(req); ag.setProvider(uid, b.provider, b.value, { cookie: b.cookie, psid: b.psid, psidts: b.psidts });
          return json(res, 200, { ok: true, providers: ag.userProviders(uid), hasAny: ag.hasAnyProvider(uid) });
        }
        // Legacy single key: now the admin's shared OpenRouter fallback that every user falls back to.
        if (url.pathname === '/api/agent/key' && req.method === 'GET') {
          const admin = auth.isAdmin(uid);
          return json(res, 200, { hasKey: ag.hasKey(), admin, key: admin ? ag.rawKey() : ag.maskedKey() });
        }
        if (url.pathname === '/api/agent/key' && req.method === 'POST') {
          if (!auth.isAdmin(uid)) return json(res, 403, { error: 'Only the admin can set the shared key.' });
          const b = await readBody(req); ag.setKey(b.key); return json(res, 200, { ok: true, hasKey: ag.hasKey() });
        }
      } catch (e) { return json(res, 400, { error: e.message }); }
      return json(res, 404, { error: 'Not found' });
    }
    if (url.pathname === '/api/grabber/groups' && req.method === 'GET') {
      const st = require('./grabber').status(); const gp2 = require('./groups');
      const lang = url.searchParams.get('lang') || '';     // browse another server's ranking (en, id, es, ...)
      const who = (st.accounts || []).slice(0, 4); const seen = new Map();
      for (const em of (who.length ? who : [''])) {
        try { const r = await gp2.list(em, lang); (r.joined || []).forEach((x) => { if (!seen.has(x.id)) seen.set(x.id, { id: x.id, name: x.name, image: x.image || '', joined: true }); }); (r.rank || []).forEach((x) => { if (!seen.has(x.id)) seen.set(x.id, { id: x.id, name: x.name, image: x.image || '', joined: false }); }); } catch {}
      }
      return json(res, 200, { accounts: who, lang, items: [...seen.values()] });
    }
    if (url.pathname === '/api/prefs' && req.method === 'GET') {
      const p = (await cloud.pull('prefs'))[0];
      return json(res, 200, { prefs: p || null });
    }
    if (url.pathname === '/api/prefs' && req.method === 'POST') {
      const b = (await readBody(req)).prefs || {};
      const p = {
        retries: Math.min(10, Math.max(0, Math.floor(Number(b.retries) || 0))),
        defViews: Math.max(1, Math.floor(Number(b.defViews) || 100)),
        defProcs: Math.max(1, Math.floor(Number(b.defProcs) || 20)),
        notify: Boolean(b.notify),
        followWorker: String(b.followWorker || '').trim().toLowerCase().slice(0, 120)   // '' = all workers, otherwise that one worker's email
      };
      cloud.markReady('prefs');
      cloud.push('prefs', () => [p], () => 'main');
      return json(res, 200, { ok: true });
    }

    // reveal buttons (the eye next to a hidden value) fetch the real value here, only for the signed-in user
    if (req.method === 'GET' && url.pathname === '/api/session/token') {
      const s = loadSession();
      return json(res, 200, { token: s && s.token || '' });
    }

    if (req.method === 'GET' && url.pathname === '/api/session') {
      const s = loadSession();
      if (!s || !s.token) return json(res, 200, { loggedIn: false });
      return json(res, 200, {
        loggedIn: true,
        email: s.email || '',
        nickname: s.nickname || '',
        uid: s.uid || ''
      });
    }

    if (req.method === 'POST' && url.pathname === '/api/session/switch') {
      const b = await readBody(req);
      let a = accountsLib.credsOf(b.email);
      const mst = mainLib.stored();
      if (!a && mst && String(mst.email).toLowerCase() === String(b.email || '').toLowerCase()) a = { email: mst.email, password: mst.password || '', token: mst.token, uid: String(mst.uid || ''), nickname: mst.nickname || '', device: mst.device };
      if (!a) return json(res, 404, { ok: false, message: 'Unknown account' });
      let token = '', uid = a.uid, nick = a.nickname;
      if (a.token) { const p = await mt.profile(a.token, undefined, a.device); if (p.status === 'success') { token = a.token; nick = p.data?.nickname || nick; uid = String(p.data?.id || uid); } }
      if (!token) {
        if (!a.password) return json(res, 401, { ok: false, message: 'This account has no saved password' });
        const l = await mt.login(a.email, a.password, undefined, a.device);
        if (!l.ok) return json(res, 401, { ok: false, message: l.message || 'Sign in failed' });
        token = l.token; uid = l.uid || uid;
      }
      accountsLib.demotePrimary();
      saveSession({ token, email: a.email, nickname: nick, uid, device: a.device });
      if (b.main) {
        if (!a.password) return json(res, 401, { ok: false, message: 'This account has no saved password' });
        try { await mainLib.login(a.email, a.password, a.device); } catch (e) { return json(res, 401, { ok: false, message: e.message || 'Sign in failed' }); }
      }
      return json(res, 200, { ok: true, email: a.email, nickname: nick, uid });
    }

    if (req.method === 'POST' && url.pathname === '/api/login') {
      const body = await readBody(req);
      // Sign-in goes direct: it is a one-off, low-rate call that must be reliable.
      // Only the high-volume view requests are rate-limited, so only those use proxies.
      if (body.token) {
        const tk = String(body.token).trim();
        const p = await mt.profile(tk);
        if (p.status !== 'success') return json(res, 401, { ok: false, message: 'Invalid token' });
        const s = {
          token: tk,
          email: p.data?.email || '',
          nickname: p.data?.nickname || '',
          uid: String(p.data?.id || '')
        };
        saveSession(s);
        return json(res, 200, { ok: true, email: s.email, nickname: s.nickname, uid: s.uid });
      }
      const mail = String(body.email || '').trim();
      const password = String(body.password || '');
      if (!mail || !password) return json(res, 400, { ok: false, message: 'Email and password required' });
      const loginRes = await mt.login(mail, password);
      if (!loginRes.ok) return json(res, 401, { ok: false, message: loginRes.message || 'Sign in failed' });
      const p = await mt.profile(loginRes.token);
      const s = {
        token: loginRes.token,
        email: mail,
        nickname: p.data?.nickname || '',
        uid: loginRes.uid || String(p.data?.id || '')
      };
      saveSession(s);
      return json(res, 200, { ok: true, email: s.email, nickname: s.nickname, uid: s.uid });
    }

    if (req.method === 'POST' && url.pathname === '/api/register/send-code') {
      const body = await readBody(req);
      const email = String(body.email || '').trim();
      if (!email || !email.includes('@')) {
        return json(res, 400, { ok: false, message: 'Valid email required' });
      }
      const device = mt.randomDevice();
      pendingRegisterDevices.set(email.toLowerCase(), device);
      const r = await mt.sendCode(email, device);
      if (!r.ok) return json(res, 400, { ok: false, message: r.message || 'Could not send OTP' });
      return json(res, 200, { ok: true, message: r.message || 'OTP sent' });
    }

    if (req.method === 'POST' && url.pathname === '/api/register') {
      const body = await readBody(req);
      const email = String(body.email || '').trim();
      const password = String(body.password || '');
      const code = String(body.code || '').trim();
      if (!email || !password || !code) {
        return json(res, 400, { ok: false, message: 'Email, OTP code and password required' });
      }
      const key = email.toLowerCase();
      const device = pendingRegisterDevices.get(key) || mt.randomDevice();
      pendingRegisterDevices.delete(key);
      const reg = await mt.register(email, password, code, device);
      if (!reg.ok) return json(res, 400, { ok: false, message: reg.message || 'Registration failed' });
      const p = await mt.profile(reg.token, undefined, reg.device);
      const s = {
        token: reg.token,
        email,
        nickname: p.data?.nickname || '',
        uid: reg.uid || String(p.data?.id || ''),
        udid: reg.udid,
        device: reg.device
      };
      saveSession(s);
      return json(res, 200, { ok: true, email: s.email, nickname: s.nickname, uid: s.uid });
    }

    if (req.method === 'POST' && url.pathname === '/api/logout') {
      runner.stop();
      clearSession();
      return json(res, 200, { ok: true });
    }

    if (req.method === 'GET' && url.pathname === '/api/search') {
      const s = loadSession();
      if (!s?.token) return json(res, 401, { error: 'Not signed in' });
      const q = (url.searchParams.get('q') || '').trim();
      const page = Number(url.searchParams.get('page') || 0);
      if (!q) return json(res, 200, { items: [] });
      const items = await mt.search(s.token, q, page);
      return json(res, 200, { items });
    }

    if (req.method === 'GET' && url.pathname === '/api/detail') {
      const s = loadSession();
      if (!s?.token) return json(res, 401, { error: 'Not signed in' });
      const id = (url.searchParams.get('id') || '').trim();
      if (!id) return json(res, 400, { error: 'Missing id' });
      const item = await mt.detail(s.token, id);
      return json(res, 200, { item });
    }

    if (req.method === 'GET' && url.pathname === '/api/profile') {
      const s = loadSession();
      if (!s?.token) return json(res, 401, { error: 'Not signed in' });
      const p = await mt.profile(s.token, undefined, s.device).catch(() => ({ status: 'error' }));   // the token belongs to this account's own device
      if (p.status !== 'success') {
        // Upstream hiccup: show the cached identity instead of failing the page
        return json(res, 200, {
          nickname: s.nickname, email: s.email, uid: s.uid, avatar: '',
          tokenMasked: maskToken(s.token), stale: true
        });
      }
      const d = p.data || {};
      if (d.nickname && s.nickname !== d.nickname && !s.fromAccounts && !s.isMain) { try { saveSession({ ...s, nickname: d.nickname }); } catch {} }
      return json(res, 200, {
        nickname: d.nickname || s.nickname || '',
        email: d.email || s.email || '',
        uid: String(d.id || s.uid || ''),
        avatar: String(d.image_url || d.avatar_url || d.avatar || '').replace(/^http:\/\//, 'https://'),
        tokenMasked: maskToken(s.token),
        points: Number(d.points || 0), coins: Number(d.coin_balance || 0),
        stale: false
      });
    }

    // Daily coupon: status and claim for the signed-in account (Mobi's own daily claim).
    if (url.pathname === '/api/daily' && (req.method === 'GET' || req.method === 'POST')) {
      const s = loadSession(); if (!s?.token) return json(res, 401, { error: 'Not signed in' });
      const take = req.method === 'POST';
      // Every language server has its own daily bonus, so each chosen region is read or claimed on its own.
      const REGION = { en: ['en_US', 'en', '0'], id: ['id_ID', 'id', '7'], es: ['es_MX', 'es', '-6'], pt: ['pt_BR', 'pt', '-3'], fr: ['fr_FR', 'fr', '1'], de: ['de_DE', 'de', '1'], th: ['th_TH', 'th', '7'], vi: ['vi_VN', 'vi', '7'], ar: ['ar_SA', 'ar', '3'] };
      const want = String(url.searchParams.get('regions') || 'en').split(',').map((x) => x.trim()).filter((x) => REGION[x]);
      const regions = want.length ? want.slice(0, 9) : ['en'];
      const out = [];
      for (const k of regions) {
        const [loc, lang, tz] = REGION[k];
        const dev = { ...(s.device || {}), _locale: loc, _language: lang, _tz: tz };
        const r = await mt.call(take ? '/api/activityDailyCoupon/takeCoupons' : '/api/activityDailyCoupon/index', { _token: s.token }, take ? '' : null, undefined, dev).catch(() => ({ data: {} }));
        const d = r.data || {}; const list = Array.isArray(d.data) ? d.data : [];
        const left = list.filter((t) => t && t.is_received === false).length;
        out.push({ region: k, ok: d.status === 'success', total: list.length, left, claimed: take ? d.status === 'success' : left === 0 && list.length > 0, message: String(d.message || '') });
        if (k !== regions[regions.length - 1]) await new Promise((r2) => setTimeout(r2, 3000));
      }
      const first = out[0];
      return json(res, 200, { ok: out.some((x) => x.ok), total: first.total, left: out.reduce((n, x) => n + x.left, 0), claimed: out.every((x) => x.claimed), message: first.message, regions: out });
    }

    if (req.method === 'GET' && url.pathname === '/api/history') {
      return json(res, 200, { items: loadHistory() });
    }

    if (req.method === 'POST' && url.pathname === '/api/history/clear') {
      try { fs.unlinkSync(HISTORY_FILE); } catch {}
      return json(res, 200, { ok: true });
    }

    // Which version this backend is running, and (admin only) update it from GitHub then restart.
    if (url.pathname === '/api/version' && req.method === 'GET') return json(res, 200, { ...(await require('./selfupdate').version()), app: 'liwoo', host: os.hostname() });
    if (url.pathname === '/api/update' && req.method === 'POST') {
      if (!auth.isAdmin(auth.who(req))) return json(res, 403, { error: 'Only the admin can update the backend.' });
      return json(res, 200, await require('./selfupdate').update());
    }

    // Sync this server with the others on demand. Tries the cloud (if this machine has a valid
    // license) and, when given a peer URL, pulls that peer's agent config over HTTP and merges it.
    // Neither failure throws, so the phone's local server (which has no license) still syncs from a peer.
    if (req.method === 'POST' && url.pathname === '/api/sync/now') {
      const b = await readBody(req).catch(() => ({}));
      const out = { ok: true, cloud: null, peer: null };
      try { out.cloud = await syncAll(); } catch (e) { out.cloud = { error: String(e && e.message || e) }; }
      const from = String((b && b.from) || '').trim();
      if (from) {
        try {
          const k = String((b && b.key) || '');
          const u = from.replace(/\/+$/, '') + '/api/agent/export' + (k ? ('?key=' + encodeURIComponent(k)) : '');
          const r = await fetch(u, { signal: AbortSignal.timeout(15000) });
          if (!r.ok) throw new Error('peer returned ' + r.status);
          out.peer = require('./agent').importState(await r.json());
        } catch (e) { out.peer = { error: String(e && e.message || e) }; out.ok = false; }
      }
      const pulled = (out.peer && out.peer.roles) || (out.cloud && out.cloud.total) || 0;
      return json(res, 200, { ...out, total: pulled });
    }

    if (req.method === 'GET' && url.pathname === '/api/proxy') {
      const c = loadProxyConfig();
      return json(res, 200, {
        enabled: c.enabled,
        mode: c.mode,
        fallbackDirect: c.fallbackDirect,
        count: c.proxies.length,
        proxies: c.proxies.map(proxyLabel)
      });
    }

    if (req.method === 'POST' && url.pathname === '/api/proxy') {
      const body = await readBody(req);
      const { list, invalid } = parseProxyText(body.text);
      const c = {
        enabled: Boolean(body.enabled),
        mode: body.mode === 'rotate' ? 'rotate' : 'failover',
        fallbackDirect: Boolean(body.fallbackDirect),
        proxies: list
      };
      saveProxyConfig(c);
      return json(res, 200, {
        ok: true,
        enabled: c.enabled,
        mode: c.mode,
        fallbackDirect: c.fallbackDirect,
        count: list.length,
        invalid,
        proxies: list.map(proxyLabel)
      });
    }

    // Best of 3 with early stop: keep a proxy if it works twice, drop it if it fails twice.
    // Test and clean runs in the background so the page can show a progress bar.
    if (req.method === 'GET' && url.pathname === '/api/proxy/clean/status') {
      const j = proxyJob;
      const elapsed = j.startedAt ? (j.running ? Date.now() : j.endedAt) - j.startedAt : 0;
      const eta = j.running && j.done > 0 ? Math.round(((elapsed / j.done) * (j.total - j.done)) / 1000) : 0;
      return json(res, 200, { running: j.running, done: j.done, total: j.total, elapsedSec: Math.round(elapsed / 1000), etaSec: eta, result: j.running ? null : j.result, error: j.error });
    }
    if (req.method === 'POST' && url.pathname === '/api/proxy/clean/stop') { if (proxyJob.running) proxyJob.stop = true; return json(res, 200, { ok: true }); }
    if (req.method === 'POST' && url.pathname === '/api/proxy/clean') {
      const body = await readBody(req);
      const c = loadProxyConfig();
      const list = typeof body.text === 'string' && body.text.trim() ? parseProxyText(body.text).list : c.proxies;
      if (!list.length) return json(res, 200, { started: false, result: { results: [], kept: 0, removed: 0 } });
      if (proxyJob.running) return json(res, 409, { error: 'A proxy test is already running.' });
      proxyJob = { running: true, stop: false, done: 0, total: list.length, startedAt: Date.now(), endedAt: 0, result: null, error: '' };
      const job = proxyJob;
      proxyLib.cleanAll(list.map((p) => ({ ...p })), { onProgress: (d) => { job.done = d; }, stopped: () => job.stop }).then((out) => {
        if (job.stop) { job.result = { stopped: true, results: [], kept: 0, removed: 0 }; return; }
        const results = list.map((p, i) => ({ proxy: proxyLabel(p), ok: out[i].ok, passed: out[i].passed, ms: out[i].ms, proto: out[i].proto, error: out[i].error }));
        // Fastest first, so the best proxies are used first and sit at the top of the list.
        const ranked = list.map((p, i) => ({ p, r: results[i] })).filter((x) => x.r.ok).sort((x, y) => x.r.ms - y.r.ms);
        const keep = ranked.map((x) => x.p);
        results.sort((x, y) => (y.ok - x.ok) || (x.ms - y.ms));
        // Never wipe the list because of one bad moment (for example the internet dropped): keep it and say so.
        if (!keep.length) job.result = { results, kept: 0, removed: 0, none: true, proxies: list.map(proxyLabel), count: list.length };
        else { saveProxyConfig({ ...loadProxyConfig(), proxies: keep }); job.result = { results, kept: keep.length, removed: list.length - keep.length, proxies: keep.map(proxyLabel), count: keep.length }; }
      }).catch((e) => { job.error = e.message; }).finally(() => { job.running = false; job.endedAt = Date.now(); });
      return json(res, 200, { started: true, total: list.length });
    }

    if (req.method === 'POST' && url.pathname === '/api/proxy/test') {
      const body = await readBody(req);
      let list;
      if (typeof body.text === 'string' && body.text.trim()) {
        list = parseProxyText(body.text).list;
      } else {
        list = loadProxyConfig().proxies;
      }
      if (!list.length) return json(res, 200, { results: [] });
      const results = await proxyLib.testAll(list);
      return json(res, 200, {
        results: list.map((p, i) => ({ proxy: proxyLabel(p), ...results[i] }))
      });
    }

    // Auto-fetch free proxies from public no-key lists, test them, add the working ones.
    if (req.method === 'GET' && url.pathname === '/api/proxy/fetch/status') {
      return json(res, 200, proxyFetch.status());
    }
    if (req.method === 'POST' && url.pathname === '/api/proxy/fetch') {
      // fire-and-forget: fetch + test + add in the background; the page polls /status
      return json(res, 200, { ...proxyFetch.kick(), started: true });
    }
    if (req.method === 'POST' && url.pathname === '/api/proxy/fetch/auto') {
      const body = await readBody(req);
      const c = proxyFetch.setAuto(Boolean(body.on), body.intervalMin);
      return json(res, 200, { ok: true, auto: c.auto, intervalMin: c.intervalMin });
    }

    /* ---------------- accounts + likes ---------------- */
    if (req.method === 'GET' && url.pathname === '/api/accounts') {
      const sc = acctScope(req);
      return json(res, 200, { ...accountsLib.summary(sc), accounts: accountsLib.view(sc) }, req);
    }

    // Create ONE new account: throwaway address (instaddr) -> Mobi emails the OTP -> we read it -> register -> save.
    if (req.method === 'GET' && url.pathname === '/api/accounts/create/info') {
      return json(res, 200, await mailbox.info());
    }

    if (req.method === 'POST' && url.pathname === '/api/accounts/create/password') {
      const pw = String((await readBody(req)).password || '').trim();
      if (pw.length < 6) return json(res, 400, { ok: false, message: 'Password must be at least 6 characters.' });
      const c = mailbox.setPassword(pw);
      return json(res, 200, { ok: true, history: c.history });
    }

    // Ask Mobi about every domain that is switched on: it answers "not supported" for the ones it blocks.
    if (req.method === 'POST' && url.pathname === '/api/accounts/create/check-domains') {
      const info = await mailbox.info();
      const c = mailbox.config();
      const todo = info.domains.filter((d) => !(c.off || []).includes(d) && !(c.blocked || []).includes(d));
      const blocked = [];
      // Slowly and one at a time: Mobi answers "try again later" when it is asked too fast, and that is not a block.
      for (const d of todo) {
        for (let t = 0; t < 4; t++) {
          let r;
          try { r = await mt.sendCode(`check${Date.now().toString(36)}${Math.floor(Math.random() * 99)}@${d}`, mt.englishDevice()); } catch { break; }
          if (r.ok) break;
          if (/not supported/i.test(r.message || '')) { mailbox.markBlocked(d); blocked.push(d); break; }
          if (/try again/i.test(r.message || '')) { await new Promise((ok) => setTimeout(ok, 7000)); continue; }
          break;
        }
        await new Promise((ok) => setTimeout(ok, 1200));
      }
      return json(res, 200, { ok: true, checked: todo.length, blocked });
    }

    if (url.pathname === '/api/gmail') {
      if (req.method === 'GET') return json(res, 200, gmailLib.status());
      if (req.method === 'POST') {
        const b = await readBody(req);
        try {
          if (b.remove) return json(res, 200, gmailLib.remove());
          if (b.use !== undefined && !b.email) return json(res, 200, gmailLib.setUse(b.use));
          return json(res, 200, await gmailLib.save(b.email, b.password));
        } catch (e) { return json(res, 400, { ok: false, error: e.message }); }
      }
    }

    if (req.method === 'POST' && url.pathname === '/api/accounts/create/start') {
      return json(res, 200, { ok: true, result: await mailbox.ensureInstaddr() });
    }

    if (req.method === 'GET' && url.pathname === '/api/accounts/create/mailbox-account') {
      try { return json(res, 200, { ok: true, ...(await mailbox.account()) }); }
      catch (e) { return json(res, 200, { ok: false, message: e.message }); }
    }

    if (req.method === 'POST' && url.pathname === '/api/accounts/create/mailbox-login') {
      const body = await readBody(req);
      try {
        if (body.logout) { const r = await mailbox.logout(); mailbox.saveSettings({ box: '' }); return json(res, 200, r); }
        if (body.forget) { mailbox.forgetMailbox(String(body.forget)); return json(res, 200, { ok: true, saved: mailbox.listMailboxes() }); }
        const id = String(body.id || '').trim();
        const password = body.password || mailbox.passwordOf(id);   // empty password = use the remembered one (one-click switch)
        const r = await mailbox.login({ id, password, remember: false, confirmcode: body.confirmcode });
        if (r.ok) mailbox.saveSettings({ box: id });
        if (r.ok && body.remember) mailbox.rememberMailbox(id, password);
        return json(res, 200, { ...r, saved: mailbox.listMailboxes() });
      } catch (e) {
        return json(res, 400, { ok: false, message: e.message });
      }
    }

    if (req.method === 'POST' && url.pathname === '/api/accounts/create/settings') {
      try { const c = mailbox.saveSettings(await readBody(req)); return json(res, 200, { ok: true, prefix: c.prefix, next: c.next, off: c.off, last: c.last, provider: c.provider }); }
      catch (e) { return json(res, 400, { ok: false, message: e.message }); }
    }

    // Change one account's name and picture (image sent as base64 so the JSON helper can carry it)
    if (req.method === 'POST' && url.pathname === '/api/accounts/profile') {
      const body = await readBody(req);
      try {
        const image = body.image ? Buffer.from(String(body.image), 'base64') : null;
        if (image && image.length > 5e6) return json(res, 400, { ok: false, message: 'Picture is too big (max 5 MB).' });
        return json(res, 200, await accountsLib.editProfile(String(body.email || ''), { nickname: body.nickname, image, imageName: body.imageName }));
      } catch (e) { return json(res, 400, { ok: false, message: e.message }); }
    }

    if (url.pathname === '/api/logs' && req.method === 'GET') {
      if (!auth.isAdmin(auth.who(req))) return json(res, 403, { error: 'Only the admin can read the logs.' });
      return json(res, 200, logs.list({ kind: url.searchParams.get('kind') || '', limit: Number(url.searchParams.get('limit')) || 300 }));
    }
    if (url.pathname === '/api/logs/export' && req.method === 'GET') {
      if (!auth.isAdmin(auth.who(req))) return json(res, 403, { error: 'Only the admin can read the logs.' });
      res.writeHead(200, { 'content-type': 'text/plain; charset=utf-8', 'content-disposition': 'attachment; filename="logs.txt"', 'cache-control': 'no-store' });
      return res.end(logs.text());
    }
    if (url.pathname === '/api/logs/clear' && req.method === 'POST') {
      if (!auth.isAdmin(auth.who(req))) return json(res, 403, { error: 'Only the admin can clear the logs.' });
      logs.clear(); return json(res, 200, { ok: true });
    }
    if (url.pathname === '/api/accounts/create/bulk/status' && req.method === 'GET') {
      const b = bulk;
      const el = b.startedAt ? ((b.running ? Date.now() : b.endedAt) - b.startedAt) : 0;
      const eta = b.running && b.ok > 0 ? Math.round(((el / b.ok) * (b.total - b.ok)) / 1000) : 0;
      const why = Object.entries(b.why || {}).sort((x, y) => y[1] - x[1]).slice(0, 3).map(([m, n]) => ({ message: m, count: n }));
      return json(res, 200, { running: b.running, parallel: b.parallel || 1, asked: b.asked || 0, proxiesWorking: b.proxiesWorking, proxiesTotal: b.proxiesTotal, total: b.total, ok: b.ok, fail: b.fail, last: b.last, error: b.error, why, stopping: b.stop && b.running, elapsedSec: Math.round(el / 1000), etaSec: eta });
    }
    if (url.pathname === '/api/accounts/create/bulk/stop' && req.method === 'POST') { if (bulk.running) { bulk.stop = true; if (bulk.kill) bulk.kill(); saveBulk(); } return json(res, 200, { ok: true }); }
    if (url.pathname === '/api/accounts/create/bulk' && req.method === 'POST') {
      const body = await readBody(req);
      const count = Math.max(1, Math.min(200, Math.floor(Number(body.count) || 0)));
      if (bulk.running) return json(res, 409, { error: 'A batch is already running.' });
      if (!count) return json(res, 400, { error: 'Type how many accounts to create.' });
      const domain = gmailLib.enabled() ? 'gmail.com' : String(body.domain || mailbox.config().last || '').trim().toLowerCase();
      if (!domain) return json(res, 400, { error: 'Pick a domain.' });
      if (body.password) { const pw = String(body.password); if (pw.length < 6) return json(res, 400, { error: 'Password must be at least 6 characters.' }); mailbox.setPassword(pw); }
      bulk = { running: true, stop: false, asked: Math.floor(Number(body.parallel) || 1), parallel: Math.floor(Number(body.parallel) || 1), total: count, ok: 0, fail: 0, attempts: 0, last: '', error: '', why: {}, domain, name: count === 1 ? String(body.name || '').trim().toLowerCase() : '', startedAt: Date.now(), endedAt: 0 };
      runBulk(count, { name: count === 1 ? String(body.name || '').trim().toLowerCase() : '', domain, parallel: Math.floor(Number(body.parallel) || 1), password: mailbox.config().password }).catch((e) => { bulk.error = e.message; }).finally(() => { bulk.running = false; bulk.endedAt = Date.now(); saveBulk(); });
      return json(res, 200, { started: true, total: count });
    }
    // Own email, code typed by hand: the code is sent to the address, the person types it, the account joins the list (the signed-in session is not touched).
    if (req.method === 'POST' && url.pathname === '/api/accounts/create/manual/send') {
      const body = await readBody(req);
      const email = String(body.email || '').trim();
      if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email)) return json(res, 400, { ok: false, message: 'Type a valid email.' });
      const device = mt.randomDevice();
      const sent = await mt.sendCode(email, device);
      if (!sent.ok) return json(res, 400, { ok: false, message: sent.message || 'Mobi did not send the code.' });
      manualDevices.set(email.toLowerCase(), sent.device || device);
      return json(res, 200, { ok: true });
    }
    if (req.method === 'POST' && url.pathname === '/api/accounts/create/manual/finish') {
      const body = await readBody(req);
      const email = String(body.email || '').trim();
      const code = String(body.code || '').trim();
      const password = String(body.password || mailbox.config().password || '');
      const device = manualDevices.get(email.toLowerCase());
      if (!device) return json(res, 400, { ok: false, message: 'Send the code first.' });
      if (!code || password.length < 6) return json(res, 400, { ok: false, message: 'Type the code and a password of 6 or more characters.' });
      const reg = await mt.register(email, password, code, device);
      if (!reg.ok) return json(res, 400, { ok: false, message: reg.message || 'Mobi did not accept the code.' });
      manualDevices.delete(email.toLowerCase());
      const acct = await accountsLib.addCreated({ email, password, token: reg.token, uid: reg.uid, device: reg.device || device, made: { domain: email.split('@')[1], proxy: '' }, owner: auth.who(req) });
      return json(res, 200, { ok: true, email, uid: acct.uid, nickname: acct.nickname });
    }
    if (req.method === 'POST' && url.pathname === '/api/accounts/create') {
      const out = await createOne(await readBody(req));
      return json(res, out.status, out.body);
    }

    // Export the workers as email:password lines (admin only), to keep or to import on another computer.
    if (req.method === 'GET' && url.pathname === '/api/accounts/export') {
      if (!auth.isAdmin(auth.who(req))) return json(res, 403, { error: 'Only the admin can export.' });
      const text = accountsLib.exportText();
      res.writeHead(200, { 'content-type': 'text/plain; charset=utf-8', 'content-disposition': 'attachment; filename="workers.txt"', 'cache-control': 'no-store' });
      return res.end(text);
    }
    if (req.method === 'POST' && url.pathname === '/api/accounts/import') {
      const body = await readBody(req);
      const { list, invalid } = accountsLib.parseText(body.text);
      if (!list.length) {
        return json(res, 400, { error: invalid.length ? 'No valid lines. Use one email:password per line.' : 'Nothing to import' });
      }
      const { added, updated } = accountsLib.addMany(list, auth.who(req));
      if (body.login !== false) accountsLib.startLogin('pending');
      return json(res, 200, { ok: true, added, updated, invalid, ...accountsLib.summary(acctScope(req)) });
    }

    if (req.method === 'POST' && url.pathname === '/api/accounts/login') {
      const body = await readBody(req);
      const scope = ['all', 'failed', 'pending'].includes(body.scope) ? body.scope : 'pending';
      const started = accountsLib.startLogin(scope);
      return json(res, 200, { ok: true, started, ...accountsLib.summary(acctScope(req)) });
    }

    if (req.method === 'POST' && url.pathname === '/api/accounts/stop') {
      accountsLib.stopLogin();
      return json(res, 200, { ok: true });
    }

    if (req.method === 'POST' && url.pathname === '/api/accounts/remove') {
      const body = await readBody(req);
      const scope = Array.isArray(body.emails) ? body.emails : body.scope;
      const removed = accountsLib.remove(scope, acctScope(req));
      return json(res, 200, { ok: true, removed, ...accountsLib.summary(acctScope(req)) });
    }

    // Admin only: give one or more accounts to a user (or clear the owner, back to the admin pool).
    if (req.method === 'POST' && url.pathname === '/api/accounts/assign') {
      if (!auth.isAdmin(auth.who(req))) return json(res, 403, { error: 'Only the admin can assign accounts.' });
      const body = await readBody(req);
      const assigned = accountsLib.assign(body.emails, String(body.user || '').trim());
      return json(res, 200, { ok: true, assigned, ...accountsLib.summary(null), accounts: accountsLib.view(null) });
    }

    /* ---------------- main account + people (follow page) ---------------- */
    if (url.pathname.startsWith('/api/main') || url.pathname.startsWith('/api/people') || url.pathname.startsWith('/api/social') || url.pathname.startsWith('/api/presets') || url.pathname.startsWith('/api/favorites')) {
      const p = url.pathname;
      try {
        if (p === '/api/main' && req.method === 'GET') return json(res, 200, await mainLib.status());
        if (p === '/api/main/login' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await mainLib.login(b.email, b.password)); }
        if (p === '/api/main/logout' && req.method === 'POST') { mainLib.logout(); return json(res, 200, { ok: true }); }
        if (p === '/api/main/profile' && req.method === 'POST') {
          const b = await readBody(req);
          const image = b.image ? Buffer.from(String(b.image).replace(/^data:[^,]+,/, ''), 'base64') : null;
          return json(res, 200, await mainLib.updateProfile({ nickname: b.nickname, image }));
        }
        if (p === '/api/people/search' && req.method === 'GET') {
          const q = (url.searchParams.get('q') || '').trim();
          if (!q) return json(res, 200, { items: [], members: mainLib.membersStatus() });
          return json(res, 200, { items: await mainLib.search(q, url.searchParams.get('scope') || 'all'), members: mainLib.membersStatus() });
        }
        if (p === '/api/people/members' && req.method === 'GET') return json(res, 200, mainLib.membersStatus());
        if (p === '/api/people/members/refresh' && req.method === 'POST') { mainLib.buildMembers(); return json(res, 200, mainLib.membersStatus()); }
        if (p === '/api/people/post' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await mainLib.createPost(b)); }
        if (p === '/api/people/topics' && req.method === 'GET') return json(res, 200, await mainLib.topics(url.searchParams.get('word') || ''));
        if (p === '/api/people/topic/posts' && req.method === 'GET') return json(res, 200, await mainLib.topicPosts(url.searchParams.get('id') || '', url.searchParams.get('type') || 'new', url.searchParams.get('page') || 0));
        if (p === '/api/people/post/comments' && req.method === 'GET') return json(res, 200, await mainLib.postComments(url.searchParams.get('id') || '', url.searchParams.get('page') || 0));
        if (p === '/api/people/post/replies' && req.method === 'GET') return json(res, 200, await mainLib.commentReplies(url.searchParams.get('post') || '', url.searchParams.get('id') || '', url.searchParams.get('page') || 0));
        if (p === '/api/people/post/comment' && req.method === 'POST') return json(res, 200, await mainLib.writeComment(await readBody(req)));
        if (p === '/api/people/post/comment/like' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await mainLib.likeComment({ id: b.id, postId: b.postId, commentId: b.commentId, on: b.on !== false, reply: Boolean(b.reply) })); }
        if (p === '/api/people/notices' && req.method === 'GET') return json(res, 200, await mainLib.notices());
        if (p === '/api/people/library' && req.method === 'GET') return json(res, 200, await mainLib.library());
        if (p === '/api/people/post/like' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await mainLib.likePost(b.id, b.on !== false)); }
        if (p === '/api/people/block' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await mainLib.blockUser(b.id, b.on !== false)); }
        if (p === '/api/people/blocklist' && req.method === 'GET') return json(res, 200, await mainLib.blockList(Number(url.searchParams.get('page') || 0)));
        if (p === '/api/people/blockedme' && req.method === 'GET') return json(res, 200, { items: mainLib.blockedByList(), status: mainLib.blockedByStatus() });
        if (p === '/api/people/blockedme/scan' && req.method === 'POST') { await mainLib.scanBlockedBy(); return json(res, 200, { status: mainLib.blockedByStatus() }); }
        if (p === '/api/people/blockedme/stop' && req.method === 'POST') return json(res, 200, { status: mainLib.stopBlockedByScan() });
        if (p === '/api/people/language' && req.method === 'GET') return json(res, 200, mainLib.language());
        if (p === '/api/people/language' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, mainLib.setLanguage(b.lang)); }
        if (p === '/api/people/post/delete' && req.method === 'POST') { const b = await readBody(req); return json(res, 200, await mainLib.deletePost(b.id)); }
        if (p === '/api/people/posts' && req.method === 'GET') return json(res, 200, await mainLib.posts(url.searchParams.get('id') || '', url.searchParams.get('page')));
        if (p === '/api/people/find' && req.method === 'GET') return json(res, 200, await mainLib.find(url.searchParams.get('word') || '', url.searchParams.get('page')));
        if (p === '/api/people/find/hot' && req.method === 'GET') return json(res, 200, await mainLib.hotWords());
        if (p === '/api/people/works' && req.method === 'GET') return json(res, 200, await mainLib.works(url.searchParams.get('id')));
        if (p === '/api/people/user' && req.method === 'GET') return json(res, 200, await mainLib.userInfo(url.searchParams.get('id')));
        if (p === '/api/people/list' && req.method === 'GET') return json(res, 200, await mainLib.userList(url.searchParams.get('kind') === 'follows' ? 'follows' : 'followers', url.searchParams.get('id'), Number(url.searchParams.get('page') || 0)));
        if (p === '/api/people/comments' && req.method === 'GET') return json(res, 200, { items: await mainLib.comments(url.searchParams.get('contentId'), url.searchParams.get('episodeId'), Number(url.searchParams.get('page') || 0)) });
        if (p === '/api/favorites' && req.method === 'GET') return json(res, 200, { items: favorites });
        if (p === '/api/favorites' && req.method === 'POST') {
          const b = await readBody(req);
          const id = String(b.id || '');
          if (!id) return json(res, 400, { error: 'Missing person' });
          const i = favorites.findIndex((f) => favKey(f) === id);
          if (b.on === false || (b.on === undefined && i >= 0)) { if (i >= 0) favorites.splice(i, 1); }
          else if (i < 0) favorites.unshift({ id, name: String(b.name || ''), image: String(b.image || ''), at: Date.now() });
          saveFavorites();
          return json(res, 200, { items: favorites, on: favorites.some((f) => favKey(f) === id) });
        }
        if (p === '/api/presets' && req.method === 'GET') return json(res, 200, { items: presets });
        if (p === '/api/presets' && req.method === 'POST') {
          const b = await readBody(req);
          const list = (Array.isArray(b.items) ? b.items : String(b.text || '').split(/\r?\n/)).map((x) => String(x).trim()).filter(Boolean).slice(0, 200);
          if (b.replace) presets = [...new Set(list)]; else presets = [...new Set([...presets, ...list])];
          savePresets();
          return json(res, 200, { items: presets });
        }
        if (p === '/api/social/status' && req.method === 'GET') return json(res, 200, socialLib.getState());
        if (p === '/api/social/stop' && req.method === 'POST') { socialLib.stop(); return json(res, 200, { ok: true }); }
        if (p === '/api/social/start' && req.method === 'POST') {
          const b = await readBody(req);
          if (socialLib.getState().running) return json(res, 409, { error: 'A follow or comment run is already active' });
          const kind = ['follow', 'unfollow', 'followunfollow', 'comment'].includes(b.kind) ? b.kind : '';
          if (!kind) return json(res, 400, { error: 'Unknown action' });
          // Follow, unfollow and comment use every worker, or the one account chosen in Settings > Follow (the main account too, when chosen on purpose)
          const chosen = String(b.email || ((await cloud.pull('prefs'))[0] || {}).followWorker || '').trim().toLowerCase();
          let accts;
          if (chosen) {
            accts = accountsLib.usable().filter((a) => String(a.email || '').toLowerCase() === chosen);
            if (!accts.length) { const one = accountsLib.byEmail(chosen); if (one) accts = [one]; }
            if (!accts.length) return json(res, 400, { error: 'The account chosen in Settings > Follow is not logged in. Pick another or choose all workers.' });
          } else {
            accts = workersOnly();
            if (!accts.length) return json(res, 400, { error: 'No logged-in worker accounts. Add accounts first.' });
          }
          const opts = { kind, accounts: accts, proxy: activeProxyPayload(), relogin: (a) => accountsLib.relogin(a) };
          if (kind === 'comment') {
            const texts = (Array.isArray(b.texts) ? b.texts : []).map((x) => String(x).trim()).filter(Boolean);
            const list = texts.length ? texts : presets;
            if (!list.length) return json(res, 400, { error: 'Add at least one preset comment first.' });
            if (!b.contentId || !b.episodeId) return json(res, 400, { error: 'Pick a book first.' });
            opts.comment = { contentId: String(b.contentId), episodeId: String(b.episodeId), commentId: b.commentId ? String(b.commentId) : '', texts: list, title: String(b.title || '') };
          } else {
            const targets = (Array.isArray(b.targets) ? b.targets : []).map((t) => ({ id: String(t.id || ''), name: String(t.name || '') })).filter((t) => t.id).slice(0, 2000);
            if (!targets.length) return json(res, 400, { error: 'Pick at least one person.' });
            opts.targets = targets;
          }
          socialLib.start(opts);
          return json(res, 200, socialLib.getState());
        }
      } catch (e) { return json(res, 400, { error: e.message || 'Failed' }); }
    }

    if (req.method === 'GET' && url.pathname === '/api/likes/status') {
      return json(res, 200, likesLib.getState());
    }

    if (req.method === 'POST' && url.pathname === '/api/likes/start') {
      const body = await readBody(req);
      const novel = body.novel || {};
      const firstEpisodeId = String(novel.firstEpisodeId || body.episodeId || '').trim();
      if (!firstEpisodeId) return json(res, 400, { error: 'Pick a book first' });
      if (likesLib.getState().running) return json(res, 409, { error: 'A like run is already active' });
      const accts = accountsLib.usable(body.emails);
      if (!accts.length) return json(res, 400, { error: 'No logged-in accounts. Add accounts first.' });
      const mode = body.mode === 'first' ? 'first' : 'all';
      likesLib.start({
        novel: {
          id: String(novel.id || ''),
          title: String(novel.title || ''),
          cover: novel.cover || null,
          firstEpisodeId
        },
        mode,
        accounts: accts,
        proxy: activeProxyPayload(),
        onDone: addLikeHistory
      });
      return json(res, 200, likesLib.getState());
    }

    if (req.method === 'POST' && url.pathname === '/api/likes/stop') {
      likesLib.stop();
      return json(res, 200, { ok: true });
    }

    if (req.method === 'GET' && url.pathname === '/api/status') {
      return json(res, 200, runner.getState());
    }

    if (req.method === 'GET' && url.pathname === '/api/events') {
      res.writeHead(200, {
        'content-type': 'text/event-stream',
        'cache-control': 'no-cache',
        connection: 'keep-alive'
      });
      res.write(`retry: 1000\ndata: ${JSON.stringify(runner.getState())}\n\n`);
      clients.add(res);
      req.on('close', () => clients.delete(res));
      return;
    }

    if (req.method === 'POST' && url.pathname === '/api/start') {
      const s = loadSession();
      if (!s?.token) return json(res, 401, { error: 'Not signed in' });
      const body = await readBody(req);
      const episodeId = String(body.episodeId || '').trim();
      const totalViews = Number(body.totalViews || 0);
      const processes = Number(body.processes || 1);
      if (!episodeId || totalViews < 1) {
        return json(res, 400, { error: 'Valid episodeId and totalViews required' });
      }
      if (runner.getState().running) return json(res, 409, { error: 'A run is already active' });
      const retries = Math.max(0, Math.min(8, Math.floor(Number(body.retries ?? 4))));
      const proxy = activeProxyPayload();
      // Preflight: one real request so a bad token / episode fails fast, not after N failures.
      // When proxies are on, probe through a working one so a direct block does not stop the run.
      let kind = '';
      let probe = await preflight(s.token, episodeId, proxy).catch((e) => ({ ok: false, status: 0, message: e.message }));
      if (!probe.ok && probe.errorCode === 404) {     // not a book: a comic keeps its pages in another place
        const comic = await preflight(s.token, episodeId, proxy, 'comic').catch(() => null);
        if (comic && comic.ok) { probe = comic; kind = 'comic'; }
      }
      if (!probe.ok) {
        const why = probe.proxyAllDown ? 'None of your proxies could reach the server. Test them in Settings.'
          : probe.status === 0 ? 'Cannot reach the MangaToon server'
          : probe.status >= 500 ? `MangaToon server error (HTTP ${probe.status}), try again shortly`
          : probe.errorCode === -1000 ? 'Session expired - please sign in again'
          : probe.errorCode === 404 ? 'The first page of this book was not found (removed or hidden). Pick another book.'
          : probe.message || `Episode rejected (HTTP ${probe.status})`;
        return json(res, 400, { error: why });
      }
      const state = runner.start({
        token: s.token,
        episodeId,
        totalViews,
        processes,
        retries,
        proxy,
        kind,
        novel: body.novel || null
      });
      return json(res, 200, state);
    }

    if (req.method === 'POST' && url.pathname === '/api/stop') {
      return json(res, 200, runner.stop());
    }

    if (req.method === 'GET') {
      serveStatic(res, url.pathname, req);
      return;
    }

    res.writeHead(404);
    res.end();
  } catch (err) {
    json(res, 500, { error: err.message || 'Server error' });
  }
});

// The LAN IPv4 addresses so another device on the same Wi-Fi can open the page.
function lanAddresses() {
  const out = [];
  const ifaces = os.networkInterfaces();
  for (const name of Object.keys(ifaces)) {
    for (const ni of ifaces[name] || []) {
      if (ni.family === 'IPv4' && !ni.internal) out.push(ni.address);
    }
  }
  return out;
}

// Listen on 0.0.0.0 so the page is reachable from phones/other devices on the network.
server.on('error', (e) => {
  if (e.code === 'EADDRINUSE') {
    console.log(`
The app is already running on this computer (port ${PORT}).
Open http://localhost:${PORT} in your browser.
To restart it, close the other terminal window first, or stop it with:
  Windows: Get-NetTCPConnection -LocalPort ${PORT} -State Listen | ForEach-Object { Stop-Process -Id $_.OwningProcess -Force }
  Mac/Linux: kill $(lsof -ti :${PORT})
`);
    if (process.env.LIWOO_LOCAL !== '1') process.exit(0);
    return;
  }
  throw e;
});
// A batch that was running when the app stopped carries on from where it was.
function resumeBulkJob() {
  try {
    const j = JSON.parse(fs.readFileSync(BULK_FILE, 'utf8'));
    if (!j.running || j.stop || !(j.total > j.ok)) return;
    bulk = { ...j, running: true, stop: false, why: j.why || {} };
    console.log(`  resuming account batch: ${bulk.ok} of ${bulk.total} done`);
    runBulk(bulk.total, { name: bulk.name || '', parallel: bulk.parallel || 1, domain: bulk.domain || mailbox.config().last, password: mailbox.config().password }).catch((e) => { bulk.error = e.message; }).finally(() => { bulk.running = false; bulk.endedAt = Date.now(); saveBulk(); });
  } catch {}
}
server.listen(PORT, '0.0.0.0', () => {
  try {
    const g = require('./grabber');
    const acctsFor = (emails) => {
      const all = emails === 'all' || !emails;
      const set = new Set((all ? [] : emails).map((e) => String(e).toLowerCase()));
      const out = []; const mn = mainLib.stored();
      if (mn && (all || set.has(String(mn.email).toLowerCase()))) out.push({ email: mn.email, uid: mn.uid, token: mn.token, device: mn.device, password: mn.password, nickname: mn.nickname, main: true });
      accountsLib.usable(null, true).forEach((x) => { if (all || set.has(String(x.email).toLowerCase())) out.push({ email: x.email, uid: x.uid, token: x.token, device: x.device, password: x.password, nickname: x.nickname }); });
      return out;
    };
    g.setAccountProvider(acctsFor);
    require('./groups').setAccountProvider(acctsFor);
    require('./feeder').setAccountProvider(acctsFor);
    try { const ag = require('./agent'); ag.setAccountProvider(acctsFor); ag.boot(); } catch (e) { console.error('agent:', e.message); }
    try { proxyFetch.init({ store: { load: loadProxyConfig, save: saveProxyConfig }, log: (t, m) => { try { logs.add(t, m); } catch {} console.log('  [' + t + '] ' + m); } }); } catch (e) { console.error('proxyfetch:', e.message); }
    g.boot();
  } catch (e) { console.error('grabber:', e.message); }
  setTimeout(resumeBulkJob, 8000);
  try { require('./relay').start({ port: PORT }); } catch (e) { console.error('relay:', e.message); }
  mailbox.ensureInstaddr().then((r) => { if (r === 'started') console.log('  instaddr started'); else if (r === 'missing') console.log('  instaddr folder not found: kuku account creation is off (see README)'); });
  const lines = [
    '',
    `  mobi-views  ready`,
    '',
    `  Local:    http://localhost:${PORT}`
  ];
  const lan = lanAddresses();
  if (lan.length) {
    for (const ip of lan) lines.push(`  Network:  http://${ip}:${PORT}`);
  } else {
    lines.push(`  Network:  (no LAN address found — are you connected to Wi-Fi?)`);
  }
  lines.push('');
  lines.push('  Open a Network URL on another device on the same Wi-Fi.');
  lines.push('');
  process.stdout.write(lines.join('\n') + '\n');
  // Check the saved license now, so your accounts sync from MongoDB as soon as the app starts.
  license.refresh().then((s) => console.log(s.valid ? `  license: valid (${s.owner})` : '  license: not activated yet. Open the page and enter your key.'))
    .catch((e) => console.log('  license check failed:', e.message));
});