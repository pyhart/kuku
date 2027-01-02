// App updates: the Android app asks this server for the newest build, and the server fetches it from the private GitHub release.
// The GitHub login comes from GH_TOKEN, a .github-token file, or the login git already stores on this PC (git credential fill).
const https = require('https');
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');

const REPO = 'pyhart/kuku';
const TAG = 'android-latest';
let tokenCache = '';
let info = null, infoAt = 0;

function token() {
  if (process.env.GH_TOKEN) return process.env.GH_TOKEN;
  try { const t = fs.readFileSync(path.join(__dirname, '.github-token'), 'utf8').trim(); if (t) return t; } catch {}
  if (tokenCache) return tokenCache;
  try {
    // stdio stderr 'ignore' so a missing credential never prints "fatal: could not read Username" to the log.
    const out = execFileSync('git', ['credential', 'fill'], { input: 'protocol=https\nhost=github.com\n\n', encoding: 'utf8', timeout: 8000, stdio: ['pipe', 'pipe', 'ignore'], env: { ...process.env, GIT_TERMINAL_PROMPT: '0', GCM_INTERACTIVE: 'never' } });
    const m = /^password=(.+)$/m.exec(out); if (m) tokenCache = m[1].trim();
  } catch {}
  return tokenCache;
}
// A public repo's releases and assets are readable without a token, so only send Authorization when we have one.
const ghAuth = (t) => (t ? { Authorization: 'Bearer ' + t } : {});

function get(url, headers) {
  return new Promise((resolve, reject) => {
    const r = https.get(url, { headers: { 'User-Agent': 'ryanjr-updater', ...headers } }, resolve);
    r.on('error', reject); r.setTimeout(20000, () => r.destroy(new Error('GitHub did not answer')));
  });
}
const readAll = (res) => new Promise((resolve) => { const c = []; res.on('data', (d) => c.push(d)); res.on('end', () => resolve(Buffer.concat(c).toString('utf8'))); });

// The newest build: { code, size, name, assetId }. Cached for 10 minutes so phones asking often cost nothing.
async function latest() {
  if (info && Date.now() - infoAt < 10 * 60 * 1000) return info;
  const t = token();   // optional: public repo releases are readable anonymously
  const res = await get(`https://api.github.com/repos/${REPO}/releases/tags/${TAG}`, { ...ghAuth(t), Accept: 'application/vnd.github+json' });
  const body = await readAll(res);
  if (res.statusCode !== 200) throw new Error('GitHub said ' + res.statusCode);
  const j = JSON.parse(body); const a = (j.assets || []).find((x) => /\.apk$/i.test(x.name));
  const m = /Build\s+(\d+)/i.exec(j.body || '');
  if (!a || !m) throw new Error('No build found on the release.');
  info = { code: Number(m[1]), size: a.size, name: a.name, assetId: a.id, url: a.browser_download_url }; infoAt = Date.now();
  return info;
}

// Streams the APK to the phone.
async function sendApk(res) {
  const i = await latest(); const t = token();
  let r = await get(`https://api.github.com/repos/${REPO}/releases/assets/${i.assetId}`, { ...ghAuth(t), Accept: 'application/octet-stream' });
  for (let hop = 0; r.statusCode >= 300 && r.statusCode < 400 && r.headers.location && hop < 4; hop++) { r.resume(); r = await get(r.headers.location, {}); }
  if (r.statusCode !== 200) { r.resume(); throw new Error('GitHub said ' + r.statusCode); }
  res.writeHead(200, { 'Content-Type': 'application/vnd.android.package-archive', 'Content-Length': String(i.size), 'Content-Disposition': 'attachment; filename="KUKU.apk"' });
  r.pipe(res);
}

module.exports = { latest, sendApk };
