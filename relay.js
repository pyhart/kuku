// Keeps this computer reachable from your website (mobi-suite.pages.dev) with no open port and no tunnel.
// It connects OUT to your relay and answers the requests it passes on by calling this same app on localhost.
// Only runs on the computer you chose to keep online: "relay": true in .license.json, or MOBI_RELAY=1.
// The main computer (MOBI_MAIN=1) always claims the website. Any other computer that starts the server
// checks first and, if the main is already serving, leaves the website to it instead of taking over.
const http = require('http');
const license = require('./keycheck');

// The relay address. Override with MOBI_RELAY_SITE, or "relaySite" in .license.json; else the default.
const DEFAULT_SITE = 'wss://mobi-suite.pages.dev/relay-pc';
const SITE = (() => {
  const env = String(process.env.MOBI_RELAY_SITE || '').trim();
  if (env) return env;
  try { const c = JSON.parse(require('fs').readFileSync(require('path').join(__dirname, '.license.json'), 'utf8')); if (c.relaySite) return String(c.relaySite).trim(); } catch {}
  return DEFAULT_SITE;
})();
const SITE_HTTP = SITE.replace(/^ws(s?):/i, 'http$1:').replace(/\/[^/]*$/, '');
const SKIP = new Set(['connection', 'keep-alive', 'transfer-encoding', 'content-length', 'upgrade', 'host', 'accept-encoding']);

let started = false;
// The relay key is kept in the database, so any computer that can reach the database gets it by itself.
async function keyFromDb(key) {
  try {
    const c = (await license.db()).collection('mobi_config');
    if (key) { await c.updateOne({ _id: 'relay' }, { $set: { key } }, { upsert: true }); return key; }
    const d = await c.findOne({ _id: 'relay' });
    if (d && d.key) { license.saveRelayKey(d.key); return d.key; }
  } catch {}
  return key;
}
// Ask the website whether a computer is already connected to it. 503 means none; a reply we can read
// (even a 401 that needs a login) means one is already serving. If the site cannot be reached, treat it
// as free so a lone computer still comes online.
async function relayHasPc() {
  try {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), 8000);
    const r = await fetch(SITE_HTTP + '/api/status', { signal: ctrl.signal }).catch(() => null);
    clearTimeout(timer);
    if (!r) return false;
    return r.status !== 503;
  } catch { return false; }
}
async function start({ port }) {
  const s = license.relaySettings();
  if (started || !s.on || process.env.MOBI_NO_RELAY === '1' || typeof WebSocket === 'undefined') return;
  const key = await keyFromDb(s.key);
  if (!key) { console.log('  relay: no relay key yet. Connect this computer with your ID and password, or run cloud-setup once on the first computer.'); return; }
  // Unless this is the main computer, stand aside if another computer is already serving the website.
  if (process.env.MOBI_MAIN !== '1' && (await relayHasPc())) {
    console.log('  relay: KUKU is already running on the main computer, so this one is not taking over the website');
    return;
  }
  if (started) return;
  started = true;
  let wait = 2000;
  let ws = null;
  const live = new Map(); // request id -> local http request

  function connect() {
    try { ws = new WebSocket(`${SITE}?k=${encodeURIComponent(key)}`); } catch { return setTimeout(connect, wait); }
    let ping = null;
    ws.onopen = () => { wait = 2000; console.log('  relay: online at ' + SITE_HTTP); ping = setInterval(() => { try { ws.send('p'); } catch {} }, 25000); };
    ws.onmessage = (e) => handle(String(e.data));
    const lost = () => {
      clearInterval(ping);
      for (const r of live.values()) { try { r.destroy(); } catch {} }
      live.clear();
      setTimeout(connect, wait);
      wait = Math.min(wait * 2, 30000);
    };
    ws.onclose = (e) => {
      // Another computer took over the website. Stay quiet instead of fighting over it.
      if (e && e.reason === 'replaced') { clearInterval(ping); console.log('  relay: another computer is now serving the website'); return; }
      lost();
    };
    ws.onerror = () => { try { ws.close(); } catch {} };
  }

  const send = (o) => { try { ws.send(JSON.stringify(o)); } catch {} };

  function handle(text) {
    if (text === 'q') return;
    let m; try { m = JSON.parse(text); } catch { return; }
    if (m.t === 'req') {
      const headers = {};
      for (const [k, v] of Object.entries(m.headers || {})) if (!SKIP.has(k.toLowerCase())) headers[k] = v;
      headers.host = (m.headers && m.headers.host) || `localhost:${port}`;
      headers['x-mv-relay'] = '1';
      headers['x-mv-ip'] = (m.headers && m.headers['x-forwarded-for']) || 'web';
      const req = http.request({ host: '127.0.0.1', port, method: m.method, path: m.path, headers }, (res) => {
        const hs = [];
        for (let i = 0; i < res.rawHeaders.length; i += 2) hs.push([res.rawHeaders[i], res.rawHeaders[i + 1]]);
        send({ t: 'res', id: m.id, status: res.statusCode, headers: hs });
        res.on('data', (c) => { for (let i = 0; i < c.length; i += 200000) send({ t: 'b', id: m.id, d: c.subarray(i, i + 200000).toString('base64') }); });
        res.on('end', () => { send({ t: 'e', id: m.id }); live.delete(m.id); });
        res.on('error', () => { send({ t: 'err', id: m.id, m: 'Read failed' }); live.delete(m.id); });
      });
      req.on('error', (e) => { send({ t: 'err', id: m.id, m: e.message }); live.delete(m.id); });
      live.set(m.id, req);
    } else if (m.t === 'rb') {
      const r = live.get(m.id); if (r) r.write(Buffer.from(m.d, 'base64'));
    } else if (m.t === 're') {
      const r = live.get(m.id); if (r) r.end();
    } else if (m.t === 'x') {
      const r = live.get(m.id); if (r) { r.destroy(); live.delete(m.id); }
    }
  }

  connect();
}

module.exports = { start };
