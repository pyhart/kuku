// Auto-fetch free proxies from several no-key sources, test each one against the Mobi host with the
// existing proxy.js validator, and add the working ones to the proxy list. Can run once on demand, or
// on a repeating interval when auto is on. Only proxies that really reach Mobi are kept, so a dead
// free proxy never lands in the list. Config lives in .proxyfetch.json; the proxy list itself stays in
// .proxies.json (shared with the manual Settings page), so manual and auto proxies live together.
const https = require('https');
const http = require('http');
const fs = require('fs');
const path = require('path');
const proxy = require('./proxy');

const CFG_FILE = path.join(__dirname, '.proxyfetch.json');
const DEFAULT_INTERVAL = 60;   // minutes between automatic runs
const MIN_INTERVAL = 10;
const MAX_TEST = 200;          // most new candidates tested in one run (keeps load on Mobi gentle)
const MAX_TOTAL = 500;         // cap on the saved proxy list

// No-key, no-signup sources. Mixed protocols; proxy.js auto-detects socks5/socks4/http per proxy.
const SOURCES = [
  'https://api.proxyscrape.com/v4/free-proxy-list/get?request=display_proxies&proxy_format=protocolipport&format=text',
  'https://free-proxy-list.net/api/free-proxy-list.txt',
  'https://proxmint.com/api/free-proxies?protocol=socks5&format=txt',
  'https://proxmint.com/api/free-proxies?protocol=http&format=txt',
  'https://proxy-free.com/free-api/proxies/?format=txt',
  'https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/http.txt',
  'https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/socks5.txt',
  'https://raw.githubusercontent.com/monosans/proxy-list/main/proxies/all.txt'
];

let store = null;              // { load, save } for the proxy list, injected by the server
let log = () => {};

function loadCfg() {
  try {
    const c = JSON.parse(fs.readFileSync(CFG_FILE, 'utf8'));
    return {
      auto: Boolean(c.auto),
      intervalMin: Number(c.intervalMin) >= MIN_INTERVAL ? Number(c.intervalMin) : DEFAULT_INTERVAL,
      sources: Array.isArray(c.sources) && c.sources.length ? c.sources : SOURCES.slice()
    };
  } catch {
    return { auto: false, intervalMin: DEFAULT_INTERVAL, sources: SOURCES.slice() };
  }
}
function saveCfg(c) { try { fs.writeFileSync(CFG_FILE, JSON.stringify(c, null, 2)); } catch {} }

// GET a url as text, following one or two redirects, with a hard timeout. Never throws.
function get(url, timeout = 15000, hops = 0) {
  return new Promise((resolve) => {
    let req;
    try {
      const lib = url.startsWith('http://') ? http : https;
      req = lib.get(url, { timeout, headers: { 'user-agent': 'Mozilla/5.0', accept: 'text/plain,*/*' } }, (res) => {
        if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location && hops < 3) { res.resume(); return resolve(get(res.headers.location, timeout, hops + 1)); }
        if (res.statusCode !== 200) { res.resume(); return resolve(''); }
        let data = ''; res.setEncoding('utf8');
        res.on('data', (d) => { data += d; if (data.length > 8e6) { try { req.destroy(); } catch {} } });
        res.on('end', () => resolve(data));
        res.on('error', () => resolve(data));
      });
    } catch { return resolve(''); }
    req.on('error', () => resolve(''));
    req.on('timeout', () => { try { req.destroy(); } catch {} resolve(''); });
  });
}

const state = { running: false, startedAt: 0, done: 0, total: 0, lastRun: 0, lastAdded: 0, lastFound: 0, lastTested: 0, error: '' };

// Fetch every source, parse, drop ones already saved, test the rest, add the survivors.
async function runOnce() {
  if (!store) throw new Error('proxy fetcher not initialised');
  if (state.running) return { started: false, running: true };
  state.running = true; state.error = ''; state.startedAt = Date.now(); state.done = 0; state.total = 0;
  try {
    const cfg = loadCfg();
    const texts = await Promise.all(cfg.sources.map((u) => get(u)));
    const combined = texts.join('\n');
    const parsed = proxy.parseList(combined).list;
    state.lastFound = parsed.length;

    const current = store.load();
    const have = new Set((current.proxies || []).map((p) => proxy.keyOf(p)));
    let candidates = parsed.filter((p) => !have.has(proxy.keyOf(p)));
    if (candidates.length > MAX_TEST) candidates = candidates.slice(0, MAX_TEST);
    state.total = candidates.length; state.lastTested = candidates.length;

    if (!candidates.length) { state.lastRun = Date.now(); log('proxyfetch', `no new proxies (${parsed.length} found, all already saved)`); return { started: true, found: parsed.length, tested: 0, added: 0, total: (current.proxies || []).length }; }

    const results = await proxy.cleanAll(candidates.map((p) => ({ ...p })), { onProgress: (d) => { state.done = d; }, stopped: () => false });
    const working = candidates.filter((_, i) => results[i] && results[i].ok)
      .map((p, i) => ({ ...p, detected: results.filter((r) => r && r.ok)[i] && results.filter((r) => r && r.ok)[i].proto }));

    // merge: existing first, then new working, de-duplicated, capped
    const fresh = store.load();                 // re-read in case Settings changed it mid-run
    const merged = (fresh.proxies || []).slice();
    const seen = new Set(merged.map((p) => proxy.keyOf(p)));
    let added = 0;
    for (let i = 0; i < candidates.length; i++) {
      if (!(results[i] && results[i].ok)) continue;
      const p = candidates[i]; const k = proxy.keyOf(p);
      if (seen.has(k)) continue;
      seen.add(k);
      merged.push({ host: p.host, port: p.port, proto: results[i].proto || p.proto || 'auto', user: p.user || '', pass: p.pass || '' });
      added++;
    }
    const capped = merged.slice(0, MAX_TOTAL);
    store.save({ ...fresh, proxies: capped });
    state.lastAdded = added; state.lastRun = Date.now();
    log('proxyfetch', `added ${added} working of ${candidates.length} tested (${parsed.length} found); list now ${capped.length}`);
    return { started: true, found: parsed.length, tested: candidates.length, added, total: capped.length };
  } catch (e) { state.error = e.message; log('proxyfetch', 'error: ' + e.message); return { started: false, error: e.message }; }
  finally { state.running = false; }
}

let timer = null;
function startLoop() {
  stopLoop();
  const c = loadCfg();
  const ms = Math.max(MIN_INTERVAL, c.intervalMin) * 60000;
  timer = setInterval(() => { runOnce().catch(() => {}); }, ms);
  setTimeout(() => { runOnce().catch(() => {}); }, 10000);   // one run shortly after boot
}
function stopLoop() { if (timer) { clearInterval(timer); timer = null; } }

function setAuto(on, intervalMin) {
  const c = loadCfg();
  c.auto = Boolean(on);
  if (Number(intervalMin) >= MIN_INTERVAL) c.intervalMin = Number(intervalMin);
  saveCfg(c);
  if (c.auto) startLoop(); else stopLoop();
  return c;
}

function status() {
  const c = loadCfg();
  return { auto: c.auto, intervalMin: c.intervalMin, sources: c.sources.length, running: state.running, done: state.done, total: state.total, lastRun: state.lastRun, lastAdded: state.lastAdded, lastFound: state.lastFound, lastTested: state.lastTested, error: state.error };
}

// run a fetch in the background (fire-and-forget); the UI polls status()
function kick() { if (!state.running) runOnce().catch(() => {}); return status(); }

function init(deps) {
  store = deps.store; if (deps.log) log = deps.log;
  const c = loadCfg();
  if (c.auto) startLoop();
}

module.exports = { init, runOnce, kick, setAuto, status, startLoop, stopLoop, SOURCES };
