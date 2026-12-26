const crypto = require('crypto');
const https = require('https');
const zlib = require('zlib');

const HOST = process.env.MT_HOST || 'api.itoon.org';
const SALT = '66c10a61bd916c23f3b33810d3785d17';
const ALPHA = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
const PUBLIC_KEY = [
  '-----BEGIN PUBLIC KEY-----',
  'MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDOAp3D6f1i548Y5LXUXqpVhODehqkTQ4G6nqfcp08',
  'Rw4iqO85DcIPTfEXUYL1832q3Zw87yh4hpgiot+CGKX6q6hHueiUqAKLHxL0r9h0DEoV0m0JdDh4+Dx',
  'QmS4xDvQ8mFpGUI1RIoSTfPcG8cxwCYtHtg1IDL2YyBDgvffMlVwIDAQAB',
  '-----END PUBLIC KEY-----'
].join('\n');

const defaultAgent = new https.Agent({
  keepAlive: true,
  maxSockets: 32,
  keepAliveMsecs: 30000
});

// Cache DNS results in-process. A burst of concurrent requests (feed scan, follower list, member
// lookups) would otherwise fire a getaddrinfo per socket and swamp libuv's small DNS thread pool,
// which then returns spurious ENOTFOUND / ETIMEDOUT even though the host is perfectly reachable.
// We resolve each host at most once per TTL and, if a later lookup hiccups, serve the last good IP.
const dns = require('dns');
const dnsCache = new Map();          // hostname -> { address, family, at }
const dnsPending = new Map();        // hostname -> [cb,...] waiting on one in-flight lookup
const DNS_TTL = 5 * 60 * 1000;
function cachedLookup(hostname, options, cb) {
  if (typeof options === 'function') { cb = options; options = {}; }
  options = options || {};
  if (options.all) return dns.lookup(hostname, options, cb);   // callers wanting every address bypass the cache
  const hit = dnsCache.get(hostname);
  if (hit && (Date.now() - hit.at) < DNS_TTL) return process.nextTick(() => cb(null, hit.address, hit.family));
  // Single-flight: a cold-cache burst must not fire one getaddrinfo per socket (that is the storm).
  // The first caller does the lookup; everyone else for the same host rides on its result.
  const waiting = dnsPending.get(hostname);
  if (waiting) { waiting.push(cb); return; }
  const list = [cb];
  dnsPending.set(hostname, list);
  dns.lookup(hostname, { family: options.family || 0 }, (err, address, family) => {
    dnsPending.delete(hostname);
    if (!err) dnsCache.set(hostname, { address, family, at: Date.now() });
    const prev = dnsCache.get(hostname);                       // last good IP, if this attempt failed
    for (const w of list) {
      if (err) { if (prev) w(null, prev.address, prev.family); else w(err); }
      else w(null, address, family);
    }
  });
}
cachedLookup(HOST, {}, () => {});    // warm the cache at startup so the first cycle never storms

function toonData(jsonStr, ts) {
  const buf = Buffer.from(jsonStr, 'utf8');
  const chunks = [];
  for (let i = 0; i < buf.length; i += 117) {
    chunks.push(
      crypto.publicEncrypt(
        { key: PUBLIC_KEY, padding: crypto.constants.RSA_PKCS1_PADDING },
        buf.subarray(i, i + 117)
      )
    );
  }
  const b64 = Buffer.concat(chunks).toString('base64');
  const shift = ts % 64;
  let out = '';
  for (let i = 0; i < b64.length; i++) {
    const ch = b64[i];
    const idx = ALPHA.indexOf(ch);
    out += idx >= 0 ? ALPHA[(idx + shift) % 64] : ch;
  }
  return out;
}

function randomUdid() {
  return crypto.randomBytes(8).toString('hex');
}

const DEVICE_PROFILES = [
  { _brand: 'Google', _model: 'Pixel 6', _ov: '13', _resolution: '1080x2400', _ram: '8000000' },
  { _brand: 'Google', _model: 'Pixel 7', _ov: '14', _resolution: '1080x2400', _ram: '8000000' },
  { _brand: 'Google', _model: 'Pixel 8', _ov: '14', _resolution: '1080x2400', _ram: '8000000' },
  { _brand: 'Google', _model: 'Pixel 7a', _ov: '13', _resolution: '1080x2400', _ram: '8000000' },
  { _brand: 'samsung', _model: 'SM-S911B', _ov: '14', _resolution: '1080x2340', _ram: '8000000' },
  { _brand: 'samsung', _model: 'SM-S918B', _ov: '14', _resolution: '1440x3088', _ram: '12000000' },
  { _brand: 'samsung', _model: 'SM-A546B', _ov: '13', _resolution: '1080x2340', _ram: '8000000' },
  { _brand: 'samsung', _model: 'SM-G991B', _ov: '13', _resolution: '1080x2400', _ram: '8000000' },
  { _brand: 'Xiaomi', _model: '22101316G', _ov: '13', _resolution: '1080x2400', _ram: '8000000' },
  { _brand: 'Xiaomi', _model: '23049PCD8G', _ov: '14', _resolution: '1080x2400', _ram: '12000000' },
  { _brand: 'Redmi', _model: '2201117TY', _ov: '12', _resolution: '1080x2400', _ram: '6000000' },
  { _brand: 'OnePlus', _model: 'CPH2449', _ov: '14', _resolution: '1440x3216', _ram: '12000000' },
  { _brand: 'OnePlus', _model: 'NE2215', _ov: '13', _resolution: '1440x3216', _ram: '8000000' },
  { _brand: 'OPPO', _model: 'CPH2521', _ov: '13', _resolution: '1080x2412', _ram: '8000000' },
  { _brand: 'vivo', _model: 'V2250', _ov: '13', _resolution: '1080x2400', _ram: '8000000' },
  { _brand: 'motorola', _model: 'moto g84 5G', _ov: '13', _resolution: '1080x2400', _ram: '12000000' }
];

// Places a phone could plausibly be: [locale, language, timezone offset in hours]
const REGIONS = [
  ['en_US', 'en', '-5'], ['en_US', 'en', '-8'], ['en_US', 'en', '-6'], ['en_GB', 'en', '0'], ['en_CA', 'en', '-5'],
  ['en_AU', 'en', '10'], ['en_IN', 'en', '5.5'], ['en_PH', 'en', '8'], ['en_SG', 'en', '8'], ['en_ZA', 'en', '2'],
  ['id_ID', 'id', '7'], ['es_MX', 'es', '-6'], ['pt_BR', 'pt', '-3'], ['es_ES', 'es', '1'], ['fr_FR', 'fr', '1'], ['de_DE', 'de', '1']
];
const NETWORKS = ['WIFI', 'WIFI', 'WIFI', '4G', '5G'];
const RAMS = ['6000000', '8000000', '8000000', '12000000'];

// A whole new phone: its own id, model, screen, memory, region and connection type.
function randomDevice() {
  const base = DEVICE_PROFILES[crypto.randomInt(DEVICE_PROFILES.length)];
  const [loc, lang, tz] = REGIONS[crypto.randomInt(REGIONS.length)];
  return {
    ...base,
    _ram: crypto.randomInt(4) === 0 ? RAMS[crypto.randomInt(RAMS.length)] : base._ram,
    _locale: loc, _language: lang, _tz: tz,
    _network: NETWORKS[crypto.randomInt(NETWORKS.length)],
    _udid: randomUdid()
  };
}

// Searching and reading must look like a normal English phone, so the shared default keeps the plain region.
// A fresh phone that always answers in English, so messages from Mobi can be read reliably.
function englishDevice() { return { ...randomDevice(), _locale: 'en_US', _language: 'en', _tz: '0', _network: 'WIFI' }; }
// Made on first use (a Cloudflare Worker may not generate random values while it loads).
let _dd = null;
const dd = () => _dd || (_dd = { ...randomDevice(), _locale: 'en_US', _language: 'en', _tz: '0', _network: 'WIFI' });

function commonParams(ts, device = dd()) {
  return {
    _package: 'mobi.mangatoon.comics.aphone',
    _v: '3.39.05',
    _vc: '25755',
    _ov: device._ov,
    _brand: device._brand,
    _model: device._model,
    _locale: device._locale || 'en_US',
    _language: device._language || 'en',
    _cpu: 'aarch64',
    _lat: '0',
    _udid: device._udid,
    _resolution: device._resolution,
    _ram: device._ram,
    _: String(ts),
    _tz: device._tz || '0',
    _network: device._network || 'WIFI',
    _it: String(ts - 100)
  };
}

function makeSign(params, pathName) {
  const keys = Object.keys(params)
    .filter((k) => params[k] !== undefined && params[k] !== null && params[k] !== '')
    .sort();
  const query = keys.map((k) => `${k}=${encodeURIComponent(params[k])}`).join('&');
  return crypto.createHash('md5').update(pathName + query + SALT).digest('hex');
}

function signedPath(pathName, extra, ts, device = dd()) {
  const params = Object.assign(commonParams(ts, device), extra);
  params.sign = makeSign(params, pathName);
  const td = toonData(JSON.stringify(params), ts);
  return `${pathName}?toon_data=${encodeURIComponent(td)}&toon_s=${ts}`;
}

function requestRaw(method, pathAndQuery, body = null, agent = defaultAgent, device = dd(), contentType = 'application/x-www-form-urlencoded') {
  return new Promise((resolve, reject) => {
    const headers = {
      'user-agent': `Dalvik/2.1.0 (Linux; U; Android ${device._ov}; ${device._model})`,
      'toon-network-state': 'true',
      'accept-encoding': 'gzip'
    };
    let payload = null;
    if (body !== null) {
      payload = Buffer.isBuffer(body) ? body : Buffer.from(body, 'utf8');
      headers['content-type'] = contentType;
      headers['content-length'] = payload.length;
    }
    const req = https.request(
      {
        hostname: HOST,
        port: 443,
        path: pathAndQuery,
        method,
        headers,
        agent,
        lookup: cachedLookup,
        timeout: 10000
      },
      (res) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => {
          let raw = Buffer.concat(chunks);
          if (/gzip/i.test(res.headers['content-encoding'] || '')) {
            try { raw = zlib.gunzipSync(raw); } catch (e) { /* keep raw */ }
          }
          resolve({
            status: res.statusCode || 0,
            retryAfter: Number(res.headers['retry-after']) || 0,
            body: raw.toString('utf8')
          });
        });
      }
    );
    req.on('timeout', () => req.destroy(new Error('ETIMEDOUT')));
    req.on('error', reject);
    if (payload) req.write(payload);
    req.end();
  });
}

function parseJson(text) {
  try {
    return JSON.parse(text);
  } catch {
    return {};
  }
}

async function call(pathName, extra = {}, body = null, agent = defaultAgent, device = dd(), contentType) {
  const ts = Math.floor(Date.now() / 1000);
  const pq = signedPath(pathName, extra, ts, device);
  const res = await requestRaw(body !== null ? 'POST' : 'GET', pq, body, agent, device, contentType);
  return { status: res.status, data: parseJson(res.body) };
}

async function login(mail, password, agent, device) {
  const body = `mail=${encodeURIComponent(mail)}&password=${encodeURIComponent(password)}&type=2`;
  const { status, data } = await call('/api/users/loginEmail', {}, body, agent, device);
  const token = data.access_token || data.data?.access_token || '';
  const uid = String(data.user_id || data.data?.user_id || data.data?.id || '');
  const ok = data.status === 'success' && Boolean(token);
  return {
    ok,
    status,
    token,
    uid: uid === 'undefined' ? '' : uid,
    errorCode: data.error_code || 0,
    message: data.message || (ok ? '' : `Upstream HTTP ${status} (server down or blocked)`)
  };
}

function normalizeDevice(device) {
  if (typeof device === 'string') return { ...dd(), _udid: device };
  return device || randomDevice();
}

async function sendCode(email, device = randomDevice(), agent = defaultAgent) {
  const dev = normalizeDevice(device);
  const body = `type=2&email=${encodeURIComponent(email)}`;
  const { data } = await call('/api/v2/passport/verify/sendVerifyCode', {}, body, agent, dev);
  return {
    ok: data.status === 'success',
    device: dev,
    udid: dev._udid,
    message: data.message || ''
  };
}

async function register(mail, password, code, device = randomDevice(), agent = defaultAgent) {
  const dev = normalizeDevice(device);
  const body =
    `password=${encodeURIComponent(password)}&code=${encodeURIComponent(code)}` +
    `&mail=${encodeURIComponent(mail)}&type=1`;
  const { data } = await call('/api/v2/passport/users/registerWithEmail', {}, body, agent, dev);
  const token = data.access_token || data.data?.access_token || '';
  const uid = String(data.user_id || data.data?.user_id || data.data?.id || '');
  return {
    ok: data.status === 'success' && Boolean(token),
    token,
    uid: uid === 'undefined' ? '' : uid,
    device: dev,
    udid: dev._udid,
    message: data.message || ''
  };
}

// Change name / picture / gender / bio. `fields` is any of nickname, gender, image_url, biography.
async function updateProfile(token, fields, agent = defaultAgent, device = dd()) {
  const body = Object.entries(fields).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&');
  const { data } = await call('/api/users/update', { _token: token }, body, agent, device);
  return { ok: data.status === 'success' || data.status === undefined && !data.error_code, message: data.message || '', data };
}

// Upload a profile picture the way the real app does it (confirmed by capturing the app):
//   1. GET common/tencentCredentials -> short-lived keys for Tencent COS (bucket client-1252907045, ap-singapore)
//   2. PUT the file to COS at userheader/<userId>/<timestamp>.jpeg, signed with those keys (COS v5 signature)
//   3. POST users/update with image_url = that key (done by updateProfile)
function sniffImage(b) {
  if (b[0] === 0xff && b[1] === 0xd8) return { type: 'image/jpeg', ext: 'jpeg' };
  if (b[0] === 0x89 && b[1] === 0x50) return { type: 'image/png', ext: 'png' };
  if (b.slice(0, 4).toString() === 'RIFF' && b.slice(8, 12).toString() === 'WEBP') return { type: 'image/webp', ext: 'webp' };
  return null;
}

function cosPut({ host, key, bytes, type, creds, agent }) {
  const sha1 = (x) => crypto.createHash('sha1').update(x).digest('hex');
  const hmac = (k, x) => crypto.createHmac('sha1', k).update(x).digest('hex');
  const now = Math.floor(Date.now() / 1000);
  const keyTime = `${now - 1};${now + 3600}`;
  const md5 = crypto.createHash('md5').update(bytes).digest('base64');
  const hdr = { 'content-length': String(bytes.length), 'content-md5': md5, 'content-type': type, host };
  const names = Object.keys(hdr).sort();
  const headerStr = names.map((n) => `${n}=${encodeURIComponent(hdr[n])}`).join('&');
  const httpString = `put
/${key}

${headerStr}
`;
  const signKey = hmac(creds.tmp_secret_key, keyTime);
  const signature = hmac(signKey, `sha1
${keyTime}
${sha1(httpString)}
`);
  const auth = `q-sign-algorithm=sha1&q-ak=${creds.tmp_secret_id}&q-sign-time=${keyTime}&q-key-time=${keyTime}` +
    `&q-header-list=${names.join(';')}&q-url-param-list=&q-signature=${signature}`;
  return new Promise((resolve, reject) => {
    const req = https.request({
      hostname: host, port: 443, path: `/${key}`, method: 'PUT', agent, timeout: 30000,
      headers: { Authorization: auth, 'x-cos-security-token': creds.token, 'Content-Type': type, 'Content-MD5': md5, 'Content-Length': bytes.length, 'User-Agent': 'cos-android-sdk-5.9.44', Connection: 'Keep-Alive' }
    }, (res) => {
      const chunks = [];
      res.on('data', (c) => chunks.push(c));
      res.on('end', () => resolve({ status: res.statusCode || 0, body: Buffer.concat(chunks).toString('utf8') }));
    });
    req.on('timeout', () => req.destroy(new Error('ETIMEDOUT')));
    req.on('error', reject);
    req.end(bytes);
  });
}

// Returns { ok, key, message }. `key` is what users/update wants as image_url.
async function uploadImage(token, bytes, { uid, agent = defaultAgent, device = dd() } = {}) {
  const kind = sniffImage(bytes);
  if (!kind) return { ok: false, key: '', message: 'Use a JPEG, PNG or WebP picture.' };
  if (!uid) return { ok: false, key: '', message: 'This account has no user id yet.' };
  const { data } = await call('/api/v2/mangatoon-api/common/tencentCredentials', { _token: token }, null, agent, device);
  const c = data.data;
  if (data.status !== 'success' || !c || !c.credentials) return { ok: false, key: '', message: data.message || 'Could not get upload permission.' };
  const key = `userheader/${uid}/${Date.now()}${crypto.randomInt(100, 999)}.${kind.ext}`;
  const host = `${c.bucket}.cos.${c.region}.myqcloud.com`;
  const r = await cosPut({ host, key, bytes, type: kind.type, creds: c.credentials, agent });
  if (r.status !== 200) return { ok: false, key: '', message: `Picture server said ${r.status}: ${r.body.replace(/<[^>]+>/g, ' ').trim().slice(0, 120)}` };
  return { ok: true, key, message: '' };
}

async function profile(token, agent = defaultAgent, device = dd()) {
  const dev = typeof device === 'string' ? { ...dd(), _udid: device } : device;
  const { data } = await call('/api/users/profile', token ? { _token: token } : {}, null, agent, dev);
  return data;
}

function normalizeNovel(o) {
  const fe = o.first_episode;
  const firstEpisodeId =
    fe && typeof fe === 'object'
      ? String(fe.id || fe.episode_id || '')
      : fe != null
        ? String(fe)
        : '';
  const authorObj = o.author && typeof o.author === 'object' ? o.author : null;
  return {
    id: String(o.id || ''),
    title: o.title || '',
    cover: o.image_url || o.big_image_url || null,
    episodes: Number(o.open_episodes_count || 0),
    watch: Number(o.watch_count || 0),
    isEnd: Boolean(o.is_end),
    author: authorObj ? authorObj.name || '' : String(o.author || ''),
    firstEpisodeId
  };
}

async function search(token, word, page = 0, agent) {
  const extra = { word: String(word), type: '0', page: String(page) };
  if (token) extra._token = token;
  const { data } = await call('/api/v2/mangatoon-api/search/list', extra, null, agent);
  const list = Array.isArray(data.data) ? data.data : [];
  return list.map(normalizeNovel).filter((n) => n.id && n.firstEpisodeId);
}

async function detail(token, contentId, agent) {
  const extra = { content_id: String(contentId) };
  if (token) extra._token = token;
  const { data } = await call('/api/content/detail', extra, null, agent);
  const row = data.data || data;
  return row && row.id ? normalizeNovel(row) : null;
}

async function readPage(token, episodeId, cache, agent) {
  const ts = Math.floor(Date.now() / 1000);
  const ep = String(episodeId);
  if (!cache || cache.ts !== ts || cache.ep !== ep || cache.token !== token) {
    const comic = cache.kind === 'comic';   // comics list their pictures, books (novels) their text
    const extra = comic ? { id: ep } : { id: ep, prefetch: '1' };
    if (token) extra._token = token;
    cache.ts = ts;
    cache.ep = ep;
    cache.token = token;
    cache.pq = signedPath(comic ? '/api/cartoons/pictures' : '/api/fictions/content', extra, ts);
  }
  const res = await requestRaw('GET', cache.pq, null, agent);
  const json = parseJson(res.body);
  return {
    ok: res.status === 200 && json.status === 'success',
    status: res.status,
    retryAfter: res.retryAfter || 0,
    message: json.message || '',
    errorCode: json.error_code || 0
  };
}

// Likes one episode of a book. "Already liked" (error 409) counts as a success so reruns are safe.
async function like(token, contentId, episodeId, agent, device) {
  const body = `content_id=${encodeURIComponent(contentId)}&episode_id=${encodeURIComponent(episodeId)}`;
  const { status, data } = await call('/api/content/like', { _token: token }, body, agent, device);
  const already = data.error_code === 409;
  return {
    ok: data.status === 'success' || already,
    already,
    status,
    errorCode: data.error_code || 0,
    message: data.message || (status === 200 ? '' : `HTTP ${status}`)
  };
}

// Every page of a book is linked to the next one, so walk the chain from the first page.
async function episodeChain(token, firstEpisodeId, agent, max = 1000) {
  const ids = [];
  const seen = new Set();
  let contentId = '';
  let id = String(firstEpisodeId || '');
  let failure = '';
  while (id && !seen.has(id) && ids.length < max) {
    seen.add(id);
    let j = null;
    for (let attempt = 0; attempt < 3 && !j; attempt++) {
      try {
        const ts = Math.floor(Date.now() / 1000);
        const extra = { id, prefetch: '1' };
        if (token) extra._token = token;
        const res = await requestRaw('GET', signedPath('/api/fictions/content', extra, ts), null, agent);
        const parsed = parseJson(res.body);
        if (parsed.status === 'success') j = parsed;
        else failure = parsed.message || `HTTP ${res.status}`;
      } catch (e) { failure = e.message; }
      if (!j) await new Promise((r) => setTimeout(r, 300 * (attempt + 1)));
    }
    if (!j) break;
    ids.push(id);
    contentId = String(j.content_id || contentId);
    id = j.next && j.next.id && String(j.next.id) !== 'null' ? String(j.next.id) : '';
  }
  if (!ids.length) throw new Error(failure || 'Could not read the book');
  return { ids, contentId };
}

/* ---------------- people: follow, comments, authors, groups ---------------- */
const formBody = (o) => Object.entries(o).filter(([, v]) => v !== undefined && v !== null && v !== '').map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&');
const okOf = (status, data) => ({ ok: data.status === 'success', status, errorCode: data.error_code || 0, message: data.message || (status === 200 ? '' : `HTTP ${status}`), data });

async function follow(token, userId, agent, device) {
  const { status, data } = await call('/api/relationship/follow', { _token: token }, formBody({ user_id: userId, source: 'mobi' }), agent, device);
  return okOf(status, data);
}
async function unfollow(token, userId, agent, device) {
  const { status, data } = await call('/api/relationship/unFollow', { _token: token }, formBody({ user_id: userId, source: 'mobi' }), agent, device);
  return okOf(status, data);
}
async function postComment(token, { contentId, episodeId, content, commentId }, agent, device) {
  const path = commentId ? '/api/comments/reply' : '/api/comments/create';
  const { status, data } = await call(path, { _token: token }, formBody({ content_id: contentId, episode_id: episodeId, comment_id: commentId, content }), agent, device);
  return okOf(status, data);
}
async function listComments(token, contentId, episodeId, page = 0, agent) {
  const extra = { content_id: String(contentId), limit: '20', page: String(page) };
  if (episodeId) extra.episode_id = String(episodeId);
  if (token) extra._token = token;
  const { data } = await call('/api/comments/index', extra, null, agent);
  return (Array.isArray(data.data) ? data.data : []).map((c) => ({ id: c.id, content: c.content || '', user: (c.user && (c.user.nickname || c.user.name)) || 'someone', userId: c.user && c.user.id, likes: c.like_count || c.support_count || 0, replies: c.reply_count || 0 }));
}
const userRow = (u) => ({ id: String(u.user_id || u.id || ''), name: u.nickname || u.name || '', image: u.image_url || '', description: u.description || u.biography || '', following: Boolean(u.is_following) });
async function searchAuthors(token, word, page = 0, agent) {
  const extra = { word: String(word), page: String(page) };
  if (token) extra._token = token;
  const { data } = await call('/api/v2/mangatoon-api/search/authors', extra, null, agent);
  return (Array.isArray(data.data) ? data.data : []).map(userRow).filter((u) => u.id);
}
async function userInfo(token, userId, agent) {
  const { data } = await call('/api/users/info', { _token: token, user_id: String(userId) }, null, agent);
  const d = data.data || data;
  return { ok: Boolean(d && d.id), raw: d, ...userRow(d || {}), id: String(d && d.id || userId) };
}
async function relList(token, kind, userId, page = 0, agent) {
  const extra = { _token: token, user_id: String(userId), page: String(page) };
  const { data } = await call(kind === 'followers' ? '/api/relationship/followers' : '/api/relationship/follows', extra, null, agent);
  return (Array.isArray(data.data) ? data.data : []).map(userRow).filter((u) => u.id);
}
async function groupList(token, agent) {
  const { data } = await call('/api/feeds/getGroupChatList', { _token: token }, null, agent);
  const out = [];
  for (const sec of Array.isArray(data.data) ? data.data : []) for (const g of sec.list || []) if (g.conversation_id) out.push({ id: String(g.conversation_id), name: g.name || '', image: g.image_url || '' });
  return out;
}
async function participants(token, groupId, page = 0, agent) {
  const { data } = await call('/api/feeds/getParticipants', { _token: token, conversation_id: String(groupId), page: String(page) }, null, agent);
  return (Array.isArray(data.data) ? data.data : []).map((u) => ({ id: String(u.id || u.user_id || ''), name: u.nickname || '', image: u.image_url || '', level: u.level || 0, role: u.role || 0 })).filter((u) => u.id);
}

module.exports = {
  follow, unfollow, postComment, listComments, searchAuthors, userInfo, relList, groupList, participants,
  englishDevice,
  like,
  episodeChain,
  randomUdid,
  randomDevice,
  updateProfile,
  uploadImage,
  login,
  sendCode,
  register,
  profile,
  search,
  detail,
  readPage,
  call,
  signedPath,
  requestRaw,
  cosPut
};