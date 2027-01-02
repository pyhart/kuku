// AI accounts: pick an account, give it a role (persona + rules + knowledge) and turn on triggers.
// A role runs on the server even when the app is closed. Deterministic steps (follow back, post a
// confession) use no AI at all; only a reply needs the brain, and that is a single cheap call.
const fs = require('fs');
const path = require('path');
const mt = require('./mt');
const groups = require('./groups');
const crypto = require('crypto');
const cp = require('child_process');
const os = require('os');

const FILE = path.join(__dirname, '.agents.json');
const enc = encodeURIComponent;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// The brain. Each app user keeps their own provider keys under store.providers[userId]; a role names a
// provider, a main model and an ordered fallback list. store.key is a legacy single OpenRouter key that
// still works for everyone as a shared fallback (so older setups keep running).
let store = { key: '', roles: {}, providers: {} };   // providers: { [userId]: { openrouter, anthropic, gemini, geminiSession } }
try { Object.assign(store, JSON.parse(fs.readFileSync(FILE, 'utf8'))); } catch {}
if (!store.providers || typeof store.providers !== 'object') store.providers = {};

// The AI accounts also live in MongoDB, gzip-compressed, so the store is small and shared with the
// server's own database rather than stuck in one PC's file. The local .agents.json stays as a fast
// cache and an offline fallback; the database copy is the source of truth once it exists.
const zlib = require('zlib');
const keycheck = require('./keycheck');
let dbReady = false, dbTimer = null, dbSaving = false;
async function agentCol() { return (await keycheck.db()).collection('ai_agents'); }
async function loadFromDb() {
  const d = await (await agentCol()).findOne({ _id: 'store' });
  if (!d || !d.gz) return null;
  const buf = d.gz.buffer ? Buffer.from(d.gz.buffer) : Buffer.from(d.gz);
  return JSON.parse(zlib.gunzipSync(buf).toString('utf8'));
}
async function saveToDb() {
  const gz = zlib.gzipSync(Buffer.from(JSON.stringify(store)));
  await (await agentCol()).updateOne({ _id: 'store' }, { $set: { gz, at: new Date() } }, { upsert: true });
}
function scheduleDbSave() {
  if (!dbReady) return;                               // only after initDb has run, so we never clobber the db before reading it
  clearTimeout(dbTimer);
  dbTimer = setTimeout(() => { if (dbSaving) return; dbSaving = true; saveToDb().catch(() => {}).finally(() => { dbSaving = false; }); }, 500);
}
// On startup, prefer the database copy; if there is none yet, seed it from whatever the local file held.
async function initDb() {
  try {
    const fromDb = await loadFromDb();
    if (fromDb && fromDb.roles) {
      store.key = fromDb.key || '';
      store.roles = fromDb.roles || {};
      store.providers = (fromDb.providers && typeof fromDb.providers === 'object') ? fromDb.providers : {};
    } else {
      await saveToDb();
    }
    dbReady = true;
  } catch { dbReady = false; }                        // no database reachable: stay on the local file
}

const save = () => {
  try { fs.writeFileSync(FILE, JSON.stringify(store)); } catch {}
  scheduleDbSave();
};

// Only suggestions for the picker; you may type any model id the provider accepts. OpenRouter free ones end in :free.
const PROVIDER_MODELS = {
  openrouter: [
    'deepseek/deepseek-chat-v3-0324:free', 'meta-llama/llama-3.3-70b-instruct:free', 'google/gemini-2.0-flash-exp:free',
    'google/gemini-flash-1.5-8b', 'anthropic/claude-3.5-haiku', 'openai/gpt-4o-mini', 'meta-llama/llama-3.3-70b-instruct',
    'mistralai/mistral-nemo:free', 'qwen/qwen-2.5-72b-instruct',
  ],
  anthropic: ['claude-haiku-4-5-20251001', 'claude-haiku-5-5', 'claude-sonnet-4-6', 'claude-sonnet-5-6'],
  gemini: ['gemini-2.0-flash', 'gemini-1.5-flash', 'gemini-1.5-flash-8b', 'gemini-1.5-pro'],
  groq: ['qwen/qwen3.8-27b', 'openai/gpt-oss-120b', 'openai/gpt-oss-20b', 'allam-2-7b'],
  gemini_web: [],
};
const MODELS = PROVIDER_MODELS.openrouter;    // kept for the older /api/agent response shape

let getAccounts = () => [];
const setAccountProvider = (fn) => { getAccounts = fn; };
const acct = (email) => (getAccounts([email])[0] || null);

// Which app user owns a role's account, so a role run in the background uses that user's keys.
function ownerOf(email) { try { return require('./accounts').ownerOf(email) || ''; } catch { return ''; } }
// An account with no owner belongs to the admin pool, so its role uses the admin's provider keys.
function adminId() { try { return (require('./auth').list().find((u) => u.role === 'admin') || {}).id || ''; } catch { return ''; } }
// The provider keys a user may use: their own, with the shared OpenRouter key as a fallback.
function keysFor(userId) {
  const p = store.providers[userId || ''] || {};
  return {
    openrouter: String(p.openrouter || store.key || '').trim(),
    anthropic: String(p.anthropic || '').trim(),
    gemini: String(p.gemini || '').trim(),
    groq: String(p.groq || '').trim(),
    geminiSession: p.geminiSession || null,
  };
}

/* ---- Live model catalog -------------------------------------------------
 * The picker should show every model a provider offers, not a short hand list.
 * We fetch each provider's /models endpoint (OpenRouter's is public, so its
 * full catalogue shows even before any key is added), cache it, and merge it
 * with the static suggestions. Refreshes in the background, throttled. */
const modelCache = {};            // provider -> { at, list }
const MODEL_TTL = 10 * 60 * 1000;
async function httpModels(url, headers) {
  const res = await fetch(url, { headers: headers || {} });
  if (!res.ok) throw new Error('http ' + res.status);
  return res.json();
}
async function fetchProviderModels(provider, keys) {
  try {
    if (provider === 'openrouter') {
      const d = await httpModels('https://openrouter.ai/api/v1/models');
      return (d.data || []).map((m) => m.id).filter(Boolean);
    }
    if (provider === 'groq' && keys.groq) {
      const d = await httpModels('https://api.groq.com/openai/v1/models', { Authorization: 'Bearer ' + keys.groq });
      return (d.data || []).map((m) => m.id).filter(Boolean);
    }
    if (provider === 'anthropic' && keys.anthropic) {
      const d = await httpModels('https://api.anthropic.com/v1/models', { 'x-api-key': keys.anthropic, 'anthropic-version': '2023-06-01' });
      return (d.data || []).map((m) => m.id).filter(Boolean);
    }
    if (provider === 'gemini' && keys.gemini) {
      const d = await httpModels('https://generativelanguage.googleapis.com/v1beta/models?key=' + encodeURIComponent(keys.gemini));
      return (d.models || []).map((m) => String(m.name || '').replace(/^models\//, '')).filter(Boolean);
    }
  } catch {}
  return null;
}
function refreshModels(userId) {
  const keys = keysFor(userId);
  for (const p of ['openrouter', 'groq', 'anthropic', 'gemini']) {
    const c = modelCache[p];
    if (c && Date.now() - c.at < MODEL_TTL) continue;
    modelCache[p] = { at: Date.now(), list: (c && c.list) || [] };   // mark fresh now, so we fetch once per window
    fetchProviderModels(p, keys).then((list) => { if (list && list.length) modelCache[p] = { at: Date.now(), list }; }).catch(() => {});
  }
}
function mergedModels(userId) {
  refreshModels(userId);
  const out = {};
  for (const p of Object.keys(PROVIDER_MODELS)) {
    const live = (modelCache[p] && modelCache[p].list) || [];
    out[p] = [...new Set([...PROVIDER_MODELS[p], ...live])];
  }
  return out;
}

function blankRole(email) {
  return {
    email, enabled: false, provider: 'openrouter', model: '', fallbacks: [], thinking: false, summarize: true,
    persona: '', rules: '', knowledge: '', refusal: "Sorry, I can only help with what I'm set up for.",
    hours: { from: 0, to: 24 },                       // 0..24 local; from==to or 0..24 means always
    mode: 'simple',                                   // 'simple' = the switches below, 'workflow' = the compiled task
    chatMode: 'all',                                  // 'all' = reply in every chat; 'custom' = only the chats in allowChats
    allowChats: [],                                   // conversation ids the account is allowed to reply in (custom mode)
    triggers: { followBack: false, replyDM: false, confession: false, mention: false },
    confession: { header: 'Confession', count: 0, topicId: '', asImage: false },
    workflow: null, workflowPrompt: '',               // the brain-built task
    _state: { followers: [], convs: {} }, _counters: {},
  };
}

// --- active hours (server local time). from<to is a normal window; from>to wraps past midnight.
function withinHours(h) {
  if (!h || (h.from === h.to) || (h.from === 0 && h.to === 24)) return true;
  const n = new Date().getHours();
  return h.from < h.to ? (n >= h.from && n < h.to) : (n >= h.from || n < h.to);
}

// --- in-chat operator commands. Typed in the app chat ("/cc give her the same energy"),
// never sent to the other person. They steer how the account talks, per chat or account-wide,
// and control when it is active. Returns a short line to show the operator.
function applyCommand(email, conv, text) {
  email = String(email || '').toLowerCase();
  if (!email) return { ok: false, message: 'No account.' };
  const r = store.roles[email] || (store.roles[email] = blankRole(email));
  const st = r._state || (r._state = { followers: [], convs: {} });
  const raw = String(text || '').trim();
  const m = raw.match(/^\/(\w+)\s*([\s\S]*)$/);
  if (!m) return { ok: false, message: 'Not a command. Try /help.' };
  const cmd = m[1].toLowerCase(), arg = m[2].trim();
  const clearish = (s) => !s || /^(clear|reset|off|none)$/i.test(s);
  if (cmd === 'cc' || cmd === 'flow' || cmd === 'style') {
    if (!conv) return { ok: false, message: 'Open a chat first, then /cc how to handle it.' };
    if (!st.steer) st.steer = {};
    if (clearish(arg)) { delete st.steer[conv]; save(); return { ok: true, kind: 'steer', message: 'Cleared the steer for this chat.' }; }
    st.steer[conv] = arg; save();
    return { ok: true, kind: 'steer', message: 'Got it. I will handle this chat that way.' };
  }
  if (cmd === 'ccall' || cmd === 'persona' || cmd === 'allchats') {
    if (clearish(arg)) { r.liveNote = ''; save(); return { ok: true, message: 'Cleared the account-wide steer.' }; }
    r.liveNote = arg; save(); return { ok: true, message: 'Applied to every chat on this account.' };
  }
  if (cmd === 'active' || cmd === 'hours') {
    if (clearish(arg) || /^(on|always)$/i.test(arg)) { r.hours = { from: 0, to: 24 }; save(); return { ok: true, kind: 'active', message: 'Always active now.' }; }
    const mm = arg.match(/^(\d{1,2})(?::\d{2})?\s*-\s*(\d{1,2})(?::\d{2})?$/);
    if (!mm) return { ok: false, message: 'Use /active 9-23 (hours), or /active off.' };
    const from = Math.max(0, Math.min(24, parseInt(mm[1], 10))), to = Math.max(0, Math.min(24, parseInt(mm[2], 10)));
    r.hours = { from, to }; save();
    return { ok: true, kind: 'active', message: `Active ${from}:00-${to}:00.` };
  }
  if (cmd === 'pause' || cmd === 'mute' || cmd === 'stop') { r.paused = true; save(); return { ok: true, kind: 'pause', message: 'Paused. It will not reply until /resume.' }; }
  if (cmd === 'resume' || cmd === 'unmute' || cmd === 'start') { r.paused = false; save(); return { ok: true, kind: 'pause', message: 'Resumed.' }; }
  if (cmd === 'help' || cmd === 'commands') return { ok: true, message: '/cc <how to handle this chat> | /cc clear | /ccall <all chats> | /active 9-23 | /active off | /pause | /resume' };
  return { ok: false, message: 'Unknown command. Try /help.' };
}

// The operator's live steer for a chat (per-chat plus account-wide), as one private note.
function steerNote(role, conv) {
  const st = role._state || {};
  const perChat = (st.steer && st.steer[conv]) || '';
  return [role.liveNote, perChat].filter(Boolean).join(' ');
}

// In custom mode the account only replies in the chats the operator picked.
function allowedChat(role, conv) {
  if (role.chatMode !== 'custom') return true;
  return Array.isArray(role.allowChats) && role.allowChats.map(String).includes(String(conv));
}

// The account cannot see pictures. When the other person sent one, tell the model to brush it off
// naturally only if they ask about it, and otherwise ignore it. Never invent what the picture shows.
const IMAGE_NOTE = 'The other person sent a photo or sticker, which you cannot open or see. If they ask about it or ask what you think of it, say casually that it is not loading on your phone right now and move on. Do not describe it, guess what it is, or bring it up yourself.';
function sawImage(msgs) {
  return (msgs || []).slice(-6).some((m) => Number(m.type) === 3 || (m.image && String(m.image).trim()) || (m.media && String(m.media).trim()));
}

// --- sync between the user's own servers (phone, always-on PC, VPS). No cloud/license needed:
// one server pulls another's agent config (roles, personas, models, provider keys) over HTTP.
function exportState() { return { roles: store.roles, providers: store.providers, key: store.key }; }
function importState(bundle) {
  if (!bundle || typeof bundle !== 'object') return { roles: 0, providers: 0 };
  let roles = 0, providers = 0;
  if (bundle.roles && typeof bundle.roles === 'object') {
    for (const [email, r] of Object.entries(bundle.roles)) {
      if (!r || typeof r !== 'object') continue;
      const keepState = store.roles[email] && store.roles[email]._state;   // never clobber local chat memory
      store.roles[email] = r;
      if (keepState) store.roles[email]._state = keepState;
      roles++;
    }
  }
  if (bundle.providers && typeof bundle.providers === 'object') {
    for (const [uid, p] of Object.entries(bundle.providers)) { store.providers[uid] = Object.assign({}, store.providers[uid], p); providers++; }
  }
  if (!store.key && bundle.key) store.key = bundle.key;
  save();
  return { roles, providers };
}
function syncKey() { return String(store.syncKey || ''); }
function setSyncKey(k) { store.syncKey = String(k || '').trim(); save(); return true; }

// --- the providers. Each returns the model's text, or throws.
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0 Safari/537.36';

const AI_TIMEOUT_MS = 12000;

async function callOpenRouter(key, chain, sys, text, thinking) {
  if (!chain.length) throw new Error('No model chosen for this account.');
  const body = { models: chain, messages: [{ role: 'system', content: sys }, { role: 'user', content: text }], temperature: 0.7, max_tokens: 500 };
  if (thinking) body.reasoning = { effort: 'low' };
  const res = await fetch('https://openrouter.ai/api/v1/chat/completions', {
    method: 'POST', headers: { 'Authorization': 'Bearer ' + key, 'Content-Type': 'application/json', 'X-Title': 'KUKU' }, body: JSON.stringify(body),
    signal: AbortSignal.timeout(AI_TIMEOUT_MS),
  });
  if (!res.ok) throw new Error('OpenRouter error ' + res.status);
  const j = await res.json();
  return String(j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content || '').trim();
}
// Map retired/unavailable model aliases to current fast equivalents so stale DB configs never waste a 404 round-trip.
const RETIRED_MODELS = {
  'claude-3-5-haiku-latest': 'claude-haiku-4-5-20251001',
  'claude-3-haiku-20240307': 'claude-haiku-4-5-20251001',
  'llama-3.1-8b-instant': 'qwen/qwen3.8-27b',
  'llama-3.3-70b-versatile': 'qwen/qwen3.8-27b',
};
const resolveModel = (m, fallback) => { const k = String(m || '').trim(); return RETIRED_MODELS[k] || k || fallback; };

async function callAnthropic(key, model, sys, text, thinking) {
  const body = { model: resolveModel(model, 'claude-haiku-4-5-20251001'), max_tokens: thinking ? 1500 : 500, messages: [{ role: 'user', content: text }] };
  if (sys) body.system = sys;
  if (thinking) body.thinking = { type: 'enabled', budget_tokens: 1024 }; else body.temperature = 0.7;
  const res = await fetch('https://api.anthropic.com/v1/messages', {
    method: 'POST', headers: { 'x-api-key': key, 'anthropic-version': '2023-06-01', 'content-type': 'application/json' }, body: JSON.stringify(body),
    signal: AbortSignal.timeout(AI_TIMEOUT_MS),
  });
  if (!res.ok) throw new Error('Anthropic error ' + res.status);
  const j = await res.json();
  return (Array.isArray(j.content) ? j.content : []).filter((p) => p && p.type === 'text').map((p) => p.text).join('').trim();
}
async function callGemini(key, model, sys, text, thinking) {
  const m = model || 'gemini-2.0-flash';
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(m)}:generateContent?key=${encodeURIComponent(key)}`;
  const body = { contents: [{ role: 'user', parts: [{ text }] }], generationConfig: { maxOutputTokens: thinking ? 1500 : 500, temperature: 0.7 } };
  if (sys) body.systemInstruction = { parts: [{ text: sys }] };
  const res = await fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body), signal: AbortSignal.timeout(AI_TIMEOUT_MS) });
  if (!res.ok) throw new Error('Gemini error ' + res.status);
  const j = await res.json();
  return (((j.candidates && j.candidates[0] && j.candidates[0].content && j.candidates[0].content.parts) || []).map((p) => p.text || '').join('')).trim();
}
// Groq: OpenAI-compatible chat/completions, fast and free-tier. See console.groq.com for a key.
async function callGroq(key, model, sys, text, thinking) {
  const body = { model: resolveModel(model, 'qwen/qwen3.8-27b'), messages: [{ role: 'system', content: sys }, { role: 'user', content: text }], temperature: 0.7, max_tokens: thinking ? 1500 : 500 };
  const res = await fetch('https://api.groq.com/openai/v1/chat/completions', {
    method: 'POST', headers: { 'Authorization': 'Bearer ' + key, 'Content-Type': 'application/json' }, body: JSON.stringify(body),
    signal: AbortSignal.timeout(AI_TIMEOUT_MS),
  });
  if (!res.ok) throw new Error('Groq error ' + res.status);
  const j = await res.json();
  return String(j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content || '').trim();
}
// Cache Gemini web session tokens so we do not re-download the whole /app HTML on every single reply.
const geminiTokenCache = new Map(); // cookieHash -> { at, bl, fsid, lang, ts }
const GEMINI_TOKEN_TTL_MS = 30 * 60 * 1000;

// Experimental: drive gemini.google.com with a saved Google session cookie (no key, uses the account's own plan).
// Fragile by nature: Google may change this at any time or flag the account. Used only when it is chosen.
async function callGeminiWeb(sess, text) {
  if (!sess || !(sess.cookie || sess.psid)) throw new Error('No Google session saved.');
  // Prefer the full cookie header captured by the in-app login; fall back to the two __Secure cookies.
  const cookie = sess.cookie ? sess.cookie : (`__Secure-1PSID=${sess.psid}` + (sess.psidts ? `; __Secure-1PSIDTS=${sess.psidts}` : ''));
  const H = { 'Cookie': cookie, 'User-Agent': UA };
  // Google's RPC endpoints want a SAPISIDHASH auth header derived from the SAPISID cookie.
  const origin = 'https://gemini.google.com';
  const cval = (n) => { const m = cookie.match(new RegExp('(?:^|;\\s*)' + n.replace(/-/g, '\\-') + '=([^;]+)')); return m ? m[1] : ''; };
  const ts = Math.floor(Date.now() / 1000);
  const sha1 = (s) => crypto.createHash('sha1').update(s).digest('hex');
  const hp = [];
  const sapi = cval('SAPISID'); if (sapi) hp.push('SAPISIDHASH ' + ts + '_' + sha1(ts + ' ' + sapi + ' ' + origin));
  const p1 = cval('__Secure-1PAPISID'); if (p1) hp.push('SAPISID1PHASH ' + ts + '_' + sha1(ts + ' ' + p1 + ' ' + origin));
  const p3 = cval('__Secure-3PAPISID'); if (p3) hp.push('SAPISID3PHASH ' + ts + '_' + sha1(ts + ' ' + p3 + ' ' + origin));
  const authHeader = hp.join(' ');
  const cacheKey = sha1(cookie);
  let tok = geminiTokenCache.get(cacheKey);
  if (!tok || (Date.now() - tok.ts) > GEMINI_TOKEN_TTL_MS) {
    const home = await fetch('https://gemini.google.com/app', { headers: H, signal: AbortSignal.timeout(AI_TIMEOUT_MS) });
    const html = await home.text();
    const at = (html.match(/"SNlM0e":"(.*?)"/) || [])[1];
    if (!at) { geminiTokenCache.delete(cacheKey); throw new Error('Google session expired. Log in again under AI providers.'); }
    tok = {
      at,
      bl: (html.match(/"cfb2h":"(.*?)"/) || [])[1] || '',
      fsid: (html.match(/"FdrFJe":"(.*?)"/) || [])[1] || '',
      lang: (html.match(/"TuX5cc":"(.*?)"/) || [])[1] || 'en',
      ts: Date.now(),
    };
    geminiTokenCache.set(cacheKey, tok);
  }
  const { at, bl, fsid, lang } = tok;
  // The real request shape used by the web app (mirrors HanaokaYuzu/Gemini-API): an 81-slot array.
  const inner = new Array(81).fill(null);
  inner[0] = [String(text), 0, null, [], null, null, 0];
  inner[1] = [lang];
  inner[2] = ['', '', '', null, null, null, null, null, null, ''];
  inner[6] = [1]; inner[7] = 1; inner[10] = 1; inner[11] = 0;
  inner[17] = [[0]]; inner[18] = 0; inner[27] = 1; inner[30] = [4]; inner[41] = [1];
  inner[53] = 0; inner[59] = crypto.randomUUID().toUpperCase(); inner[61] = [];
  inner[68] = 1; inner[79] = 1; inner[80] = 1;
  const freq = JSON.stringify([null, JSON.stringify(inner)]);
  const qs = new URLSearchParams({ hl: lang, _reqid: String(Math.floor(Math.random() * 90000) + 10000), rt: 'c' });
  if (bl) qs.set('bl', bl);
  if (fsid) qs.set('f.sid', fsid);
  const res = await fetch('https://gemini.google.com/_/BardChatUi/data/assistant.lamda.BardFrontendService/StreamGenerate?' + qs.toString(), {
    method: 'POST',
    headers: { ...H, 'Content-Type': 'application/x-www-form-urlencoded;charset=utf-8', 'Origin': 'https://gemini.google.com', 'Referer': 'https://gemini.google.com/', 'X-Same-Domain': '1', 'x-goog-ext-525005358-jspb': JSON.stringify([crypto.randomUUID(), 1]), ...(authHeader ? { 'Authorization': authHeader, 'X-Goog-AuthUser': '0' } : {}) },
    body: new URLSearchParams({ at, 'f.req': freq }).toString(),
    signal: AbortSignal.timeout(AI_TIMEOUT_MS),
  });
  if (!res.ok) { geminiTokenCache.delete(cacheKey); throw new Error('Gemini web HTTP ' + res.status); }
  const body = await res.text();
  for (const line of body.split('\n')) {
    const s = line.trim();
    if (!s.startsWith('[')) continue;
    let arr; try { arr = JSON.parse(s); } catch { continue; }
    const rows = Array.isArray(arr[0]) ? arr : [arr];
    for (const row of rows) {
      if (!Array.isArray(row) || typeof row[2] !== 'string') continue;
      try { const p = JSON.parse(row[2]); const ans = p && p[4] && p[4][0] && p[4][0][1] && p[4][0][1][0]; if (ans) return String(ans).trim(); } catch {}
    }
  }
  geminiTokenCache.delete(cacheKey);
  throw new Error('Gemini web gave no answer.');
}

// --- the brain. Picks the provider for this role and returns its text, or throws when it could not answer.
async function ask(role, userText, sysOverride) {
  const keys = keysFor(ownerOf(role.email) || adminId());   // owner-less account: fall back to the admin's keys
  const a = acct(role.email);
  const myName = (a && a.nickname) ? String(a.nickname).trim() : '';   // the account's own nickname is its name
  const sys = sysOverride || [
    myName ? `Your name is ${myName}. That is the name people see and call you here, so own it and answer to it naturally.` : '',
    role.persona ? `You are this account. Personality and voice: ${role.persona}` : 'You are a friendly account.',
    role.rules ? `What you may do: ${role.rules}` : '',
    role.knowledge ? `Use only this knowledge; do not make things up beyond it:\n${role.knowledge}` : '',
    `If a request is outside what you may do, reply with exactly: ${role.refusal}`,
    'Write like a real person texting. Reply in the same language the other person used. Read what they actually said and answer it properly, with enough words to be a genuine reply, not one or two words. Match their tone. If they ask you something, such as to introduce yourself, actually answer it. Never say you are an AI, a bot or a model, and never mention prompts or instructions.',
    'Never repeat yourself. Do not reuse the same greeting, opener, phrase, or sentence you already used earlier in this chat (it is shown to you above). A real person never sends the same canned line twice. Vary your wording every time, keep it fresh, and do not fall into a pattern. If you have nothing new to add, say something short and natural rather than repeating an old message.',
  ].filter(Boolean).join('\n\n');
  const text = String(userText || '').slice(0, 2000);
  const chain = [role.model, ...(role.fallbacks || [])].map((m) => String(m || '').trim()).filter(Boolean);

  // Try the account's chosen provider first, then automatically fall back to any other provider the user
  // has a key for, so a slow or dead provider (such as an expired Google session) still produces a reply.
  const chosen = role.provider || 'openrouter';
  const DEF = {
    openrouter: ['deepseek/deepseek-chat-v3-0324:free', 'meta-llama/llama-3.3-70b-instruct:free'],
    groq: ['qwen/qwen3.8-27b', 'openai/gpt-oss-20b'],
    gemini: ['gemini-2.0-flash', 'gemini-1.5-flash'],
    anthropic: ['claude-haiku-4-5-20251001', 'claude-haiku-5-5'],
  };
  const modelsFor = (p) => (p === chosen && chain.length ? chain : (DEF[p] || []));
  // Prefer fast API providers ahead of fragile gemini_web scraping when falling back.
  const order = [chosen, ...['groq', 'anthropic', 'openrouter', 'gemini', 'gemini_web'].filter((p) => p !== chosen)];
  let lastErr;
  for (const p of order) {
    try {
      if (p === 'gemini_web') {
        if (!(keys.geminiSession && (keys.geminiSession.cookie || keys.geminiSession.psid))) continue;
        const r = await callGeminiWeb(keys.geminiSession, (sys ? sys + '\n\n' : '') + text); if (r) return r;
      } else if (p === 'anthropic') {
        if (!keys.anthropic) continue;
        for (const m of modelsFor(p)) { try { const r = await callAnthropic(keys.anthropic, m, sys, text, role.thinking); if (r) return r; } catch (e) { lastErr = e; } }
      } else if (p === 'gemini') {
        if (!keys.gemini) continue;
        for (const m of modelsFor(p)) { try { const r = await callGemini(keys.gemini, m, sys, text, role.thinking); if (r) return r; } catch (e) { lastErr = e; } }
      } else if (p === 'groq') {
        if (!keys.groq) continue;
        for (const m of modelsFor(p)) { try { const r = await callGroq(keys.groq, m, sys, text, role.thinking); if (r) return r; } catch (e) { lastErr = e; } }
      } else {
        if (!keys.openrouter) continue;
        const r = await callOpenRouter(keys.openrouter, modelsFor('openrouter'), sys, text, role.thinking); if (r) return r;
      }
    } catch (e) { lastErr = e; }
  }
  throw lastErr || new Error('No AI provider could answer. Add a key under AI providers.');
}

// --- post as a given account (not the main one): the same call the app uses, with this account's token.
async function postAs(a, text) {
  const d = (await mt.call('/api/post/create', { _token: a.token }, `content=${enc(String(text).slice(0, 2000))}&type=1`, undefined, a.device)).data || {};
  if (d.status !== 'success') throw new Error(d.message || 'Post refused.');
  return String((d.data && (d.data.id || d.data.post_id)) || '');
}

// --- image card: draw the text as a clean chat-style card and post it as a picture.
// Rasterising needs @resvg/resvg-js; if it is not installed we fall back to a text post.
let Resvg;
function resvg() { if (Resvg === undefined) { try { Resvg = require('@resvg/resvg-js').Resvg; } catch { Resvg = null; } } return Resvg; }
const xml = (s) => String(s == null ? '' : s).replace(/[<>&'"]/g, (c) => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', "'": '&apos;', '"': '&quot;' }[c]));
function wrap(text, perLine) {
  const out = [];
  for (const para of String(text).split(/\n/)) {
    if (!para.trim()) { out.push(''); continue; }
    let line = '';
    for (const w of para.split(/\s+/)) {
      if ((line + ' ' + w).trim().length > perLine) { if (line) out.push(line); line = w.length > perLine ? w.slice(0, perLine) : w; }
      else line = (line ? line + ' ' : '') + w;
    }
    if (line) out.push(line);
  }
  return out.slice(0, 26);
}
// Returns { png, w, h } or null when no rasteriser is available.
function renderCard(title, text) {
  const R = resvg(); if (!R) return null;
  const W = 1080, pad = 90, fs = 44, lh = 64, perLine = 30;
  const lines = wrap(text, perLine);
  const bubbleTop = 250, bubblePad = 56;
  const bubbleH = bubblePad * 2 + lines.length * lh;
  const H = Math.max(900, bubbleTop + bubbleH + 170);
  const tspans = lines.map((ln, i) => `<tspan x="${pad + bubblePad}" dy="${i === 0 ? 0 : lh}">${xml(ln) || ' '}</tspan>`).join('');
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}">
  <defs><linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#1b1013"/><stop offset="1" stop-color="#2b151b"/></linearGradient></defs>
  <rect width="${W}" height="${H}" fill="url(#bg)"/>
  <circle cx="${pad + 34}" cy="150" r="34" fill="#b23048"/>
  <text x="${pad + 90}" y="140" fill="#ffffff" font-family="Arial, sans-serif" font-size="40" font-weight="700">${xml(title || 'Anonymous')}</text>
  <text x="${pad + 90}" y="186" fill="#c99" font-family="Arial, sans-serif" font-size="30">anonymous</text>
  <rect x="${pad}" y="${bubbleTop}" width="${W - pad * 2}" height="${bubbleH}" rx="40" fill="#3a1f27"/>
  <text x="${pad + bubblePad}" y="${bubbleTop + bubblePad + fs}" fill="#f3e9ec" font-family="Arial, sans-serif" font-size="${fs}">${tspans}</text>
  <text x="${W - pad}" y="${H - 70}" text-anchor="end" fill="#8a6b73" font-family="Arial, sans-serif" font-size="30">KUKU</text>
  </svg>`;
  try { const png = new R(svg, { fitTo: { mode: 'width', value: W } }).render().asPng(); return { png, w: W, h: H }; }
  catch { return null; }
}
async function postCardAs(a, title, text) {
  const card = renderCard(title, text);
  if (!card) return postAs(a, `${title}\n\n${text}`);   // no rasteriser: fall back to text
  const up = await mt.uploadImage(a.token, card.png, { uid: a.uid, device: a.device });
  if (!up.ok) throw new Error('card upload failed: ' + up.message);
  const fields = { content: title || '', images: JSON.stringify([{ path: up.key, width: card.w, height: card.h, size: card.png.length }]), type: '1' };
  const body = Object.entries(fields).map(([k, v]) => `${k}=${enc(v)}`).join('&');
  const d = (await mt.call('/api/post/create', { _token: a.token }, body, undefined, a.device)).data || {};
  if (d.status !== 'success') throw new Error(d.message || 'Post refused.');
  return String((d.data && (d.data.id || d.data.post_id)) || '');
}
function canRenderCard() { return Boolean(resvg()); }

/* ---------------- workflow engine (the "tasker") ----------------
 * The brain turns a plain prompt into JSON: { rules: [ { on, do: [ step, ... ] } ] }.
 * A step is { action, ...args }. Steps run in order; args may use {{placeholders}} from the event
 * and from earlier ai steps. Only the "ai" and "ai_gate" steps call the brain; everything else is free.
 */
const TRIGGERS = {
  new_message: 'someone sends this account a private message (fields: text, from, name, conv)',
  new_follower: 'someone follows this account (fields: follower_id, follower_name)',
  tick: 'a timer, while the account is on and within its hours (no fields)',
};
const ACTIONS = {
  follow_sender: 'follow the person from the event (new_follower, or the sender of a message)',
  send_message: 'send a private reply in the same chat. arg: text',
  create_post: 'publish a post on this account. arg: text',
  post_card: 'publish what someone sent as a clean image card (good for confessions). args: title, text',
  ai: 'ask the brain and keep the answer. args: prompt, into (a name to store it under, e.g. "reply")',
  ai_gate: 'ask the brain a yes/no; if the answer is no, stop this rule. arg: prompt',
  count: 'add one to a running number for this role and keep it. arg: into (e.g. "n")',
  run_script: 'run a small script on the server and keep its output. args: script (the shell/Node code; the event fields are in the MOBI_* env vars and as JSON at $MOBI_ARGS_FILE), into (name to store the output under, e.g. "out"). Its printed output becomes {{out}}.',
  stop: 'stop this rule now',
};
const catalogueText = () =>
  'TRIGGERS (the "on" value):\n' + Object.entries(TRIGGERS).map(([k, v]) => `- ${k}: ${v}`).join('\n') +
  '\n\nACTIONS (the "action" value in each step):\n' + Object.entries(ACTIONS).map(([k, v]) => `- ${k}: ${v}`).join('\n') +
  '\n\nPlaceholders like {{text}}, {{follower_name}}, {{reply}}, {{n}}, {{date}} are filled at run time.';

function interpolate(s, vars) {
  return String(s == null ? '' : s).replace(/\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g, (_, k) => (vars[k] !== undefined && vars[k] !== null ? String(vars[k]) : ''));
}

// Run a small script the operator wrote, the way Mika runs plugin scripts: through the system shell,
// with the event fields handed in as MOBI_* env vars and a JSON file at $MOBI_ARGS_FILE. Output is
// captured and capped, and the process is killed on timeout so one script can never hang a role.
function runScript(code, vars, timeoutMs = 15000) {
  return new Promise((resolve) => {
    code = String(code || '').trim();
    if (!code) return resolve('');
    let argsFile = '';
    try {
      argsFile = path.join(os.tmpdir(), 'liwoo_args_' + Date.now() + '_' + Math.random().toString(36).slice(2) + '.json');
      fs.writeFileSync(argsFile, JSON.stringify(vars || {}));
    } catch { argsFile = ''; }
    const env = { ...process.env };
    if (argsFile) env.MOBI_ARGS_FILE = argsFile;
    for (const [k, v] of Object.entries(vars || {})) if (/^[a-zA-Z0-9_]+$/.test(k)) env['MOBI_' + k.toUpperCase()] = String(v == null ? '' : v).slice(0, 4000);
    const CAP = 100000;
    let out = '', err = '', done = false;
    const finish = (s) => { if (done) return; done = true; try { if (argsFile) fs.unlinkSync(argsFile); } catch {} resolve(String(s).slice(0, CAP).trim()); };
    let child;
    try { child = cp.spawn(code, { shell: true, env, windowsHide: true }); }
    catch (e) { return finish('script error: ' + e.message); }
    const timer = setTimeout(() => { try { child.kill('SIGKILL'); } catch {} finish((out || err || '') + '\n[script timed out]'); }, timeoutMs);
    child.stdout.on('data', (d) => { if (out.length < CAP) out += d.toString(); });
    child.stderr.on('data', (d) => { if (err.length < CAP) err += d.toString(); });
    child.on('error', (e) => { clearTimeout(timer); finish('script error: ' + e.message); });
    child.on('close', () => { clearTimeout(timer); finish(out.trim() || err.trim()); });
  });
}

async function runSteps(a, role, steps, vars) {
  for (const step of (steps || []).slice(0, 10)) {
    const act = String(step.action || '');
    try {
      if (act === 'stop') return;
      else if (act === 'follow_sender') { const id = vars.follower_id || vars.from; if (id) { await mt.follow(a.token, String(id), undefined, a.device); log(role.email, 'followed ' + id); } }
      else if (act === 'send_message') { if (vars.conv) { await groups.send(vars.conv, interpolate(step.text, vars), role.email); log(role.email, 'sent a message'); } }
      else if (act === 'create_post') { await postAs(a, interpolate(step.text, vars)); log(role.email, 'posted'); }
      else if (act === 'post_card') { await postCardAs(a, interpolate(step.title, vars), interpolate(step.text, vars)); log(role.email, 'posted a card'); }
      else if (act === 'count') { const k = step.into || 'n'; role._counters = role._counters || {}; role._counters[k] = (role._counters[k] || 0) + 1; vars[k] = role._counters[k]; }
      else if (act === 'ai') { vars[step.into || 'reply'] = await ask(role, interpolate(step.prompt, vars)); }
      else if (act === 'ai_gate') { const yn = (await ask(role, interpolate(step.prompt, vars) + '\n\nAnswer only yes or no.')).toLowerCase(); if (!yn.startsWith('y')) { log(role.email, 'gate stopped the rule'); return; } }
      else if (act === 'run_script') { vars[step.into || 'out'] = await runScript(interpolate(step.script, vars), vars); log(role.email, 'ran a script'); }
      await sleep(600);
    } catch (e) { log(role.email, act + ': ' + e.message); }
  }
}

// Ask the brain to build a workflow from the plain prompt. Runs once, on save.
async function compile(email, prompt) {
  email = String(email).toLowerCase();
  const role = store.roles[email] || (store.roles[email] = blankRole(email));
  const sys = 'You turn a plain instruction into a small automation for a social account. ' +
    'Reply with ONLY JSON, no prose, shaped exactly as: {"rules":[{"on":"<trigger>","do":[{"action":"<action>",...args}]}]}. ' +
    'Use only the triggers and actions listed. Keep it minimal. ' +
    'For a reply, first an "ai" step with into "reply", then send_message with text "{{reply}}". ' +
    'For posting what people send (a confession box), use create_post with the sender text, and do not reply.\n\n' + catalogueText();
  const raw = await ask({ email, provider: role.provider, model: role.model, fallbacks: role.fallbacks, persona: '', rules: '', knowledge: '', refusal: '', thinking: false }, prompt, sys);
  let parsed; try { parsed = JSON.parse(raw.replace(/^```json\s*|\s*```$/g, '').trim()); } catch { throw new Error('The brain did not return a clean workflow. Try rewording.'); }
  const rules = (Array.isArray(parsed.rules) ? parsed.rules : []).filter((r) => TRIGGERS[r.on]).slice(0, 20).map((r) => ({
    on: r.on, do: (Array.isArray(r.do) ? r.do : []).filter((s) => ACTIONS[s.action]).slice(0, 10),
  })).filter((r) => r.do.length);
  if (!rules.length) throw new Error('The workflow came back empty. Try a clearer instruction.');
  role.workflow = { rules }; role.workflowPrompt = String(prompt).slice(0, 1000); role.mode = 'workflow';
  save(); return getRole(email);
}

const logs = [];
const log = (email, text) => { logs.unshift({ at: Date.now(), email, text: String(text).slice(0, 160) }); if (logs.length > 200) logs.length = 200; try { console.log('[agent] ' + email + ': ' + text); } catch {} };

// Short per-conversation memory, kept in the role's saved state, so a reply remembers the thread.
// Each conversation (a DM or a group) holds a running summary plus its most recent turns, each turn
// tagged with who said it, so in a group with several people the brain can tell who it is talking to.
// Shape: mem[conv] = { summary: '', turns: [{ who, text }] }  (old array shape is migrated on read).
function convMem(st, conv) {
  const mem = st.mem || (st.mem = {});
  let e = mem[conv];
  if (Array.isArray(e)) e = mem[conv] = { summary: '', turns: e };                 // migrate older shape
  if (!e || typeof e !== 'object') e = mem[conv] = { summary: '', turns: [] };
  if (!Array.isArray(e.turns)) e.turns = [];
  if (typeof e.summary !== 'string') e.summary = '';
  return e;
}
function recall(st, conv) {
  const e = convMem(st, conv);
  const parts = [];
  if (e.summary) parts.push('Summary of the earlier conversation: ' + e.summary);
  if (e.turns.length) parts.push('Recent messages (oldest first):\n' + e.turns.map((t) => `${t.who}: ${t.text}`).join('\n'));
  if (!parts.length) return '';
  return 'What you remember of this conversation. Stay consistent. In a group, several people may talk to you, so use each name to keep track of who said what.\n' + parts.join('\n\n');
}
function keep(st, conv, who, text) {
  const e = convMem(st, conv);
  e.turns.push({ who: String(who || 'They').slice(0, 40), text: String(text || '').slice(0, 500) });
  if (e.turns.length > 40) e.turns = e.turns.slice(-40);                            // safety cap
  const ids = Object.keys(st.mem); if (ids.length > 300) delete st.mem[ids[0]];     // and only so many threads
}
// Compact: once a thread gets long, fold the older turns into the running summary and keep only the
// recent ones verbatim, so memory stays small but the gist is never lost. One cheap AI call, and only
// when the thread has grown past the threshold.
const compacting = new Set();
async function compact(role, st, conv) {
  const e = convMem(st, conv);
  if (e.turns.length <= 16) return;                 // not long enough yet
  const key = role.email + ':' + conv;
  if (compacting.has(key)) return;
  compacting.add(key);
  try {
    const take = e.turns.length - 6;                  // keep the last 6 turns as-is
    const old = e.turns.slice(0, take);
    const base = e.summary ? `Earlier summary:\n${e.summary}\n\n` : '';
    const transcript = old.map((t) => `${t.who}: ${t.text}`).join('\n');
    const sys = 'You keep a short running memory of a chat. Update the summary in 3 to 5 short sentences: who the people are, what they want, any decisions, and the tone. Keep only what helps future replies. Output only the summary, nothing else.';
    const s = await ask(role, `${base}New messages to fold in:\n${transcript}`, sys);
    if (s) { e.summary = String(s).slice(0, 1200); e.turns = e.turns.slice(take); }
    else if (e.turns.length > 24) e.turns = e.turns.slice(-16);
    save();
  } catch { if (e.turns.length > 24) e.turns = e.turns.slice(-16); }   // on failure, just trim
  finally { compacting.delete(key); }
}

// Collect what happened since last pass: new followers and new incoming messages.
async function gatherEvents(a, role) {
  const st = role._state || (role._state = { followers: [], convs: {} });
  const events = [];
  // a tick fires at most every 30 minutes, so a scheduled post does not repeat every pass
  if (Date.now() - (st.lastTick || 0) > 30 * 60 * 1000) { st.lastTick = Date.now(); events.push({ type: 'tick', vars: { date: new Date().toISOString().slice(0, 10) } }); }
  try {
    const fr = await mt.relList(a.token, 'followers', a.uid, 0, undefined);
    const ids = fr.map((u) => String(u.id)).filter(Boolean);
    const seen = new Set(st.followers);
    if (st.followers.length === 0) st.followers = ids.slice(0, 500);
    else {
      fr.filter((u) => u.id && !seen.has(String(u.id))).slice(0, 10).forEach((u) => events.push({ type: 'new_follower', vars: { follower_id: String(u.id), follower_name: u.name || '' } }));
      st.followers = [...new Set([...ids, ...st.followers])].slice(0, 500);
    }
  } catch {}
  try {
    const cv = await groups.conversations(role.email).catch(() => null);
    const dms = ((cv && cv.items) || []).filter((c) => String(c.id).startsWith('sc_'));
    for (const c of dms.slice(0, 20)) {
      const h = await groups.history(c.id, role.email).catch(() => null);
      const msgs = (h && h.messages) || []; if (!msgs.length) continue;
      const me = String((h && h.me) || a.uid || ''); const last = Number(st.convs[c.id] || 0);
      msgs.filter((m) => Number(m.id) > last && String(m.from) !== me && String(m.text || '').trim()).slice(-3)
        .forEach((m) => events.push({ type: 'new_message', vars: { text: String(m.text).trim(), from: String(m.from), name: c.name || '', conv: c.id, date: new Date().toISOString().slice(0, 10) } }));
      st.convs[c.id] = Math.max(last, ...msgs.map((m) => Number(m.id) || 0));
    }
  } catch {}
  return events;
}

// The agent's own read of group @-mentions, straight from Mobi's feed with its own persisted cursor,
// so each cycle only fetches new messages instead of re-scanning 7 days every time.
const authBadMsg = (r) => r && /login|token|auth/i.test(String(r.message || ''));
async function feedMentions(a, st) {
  let me = String(a.uid || '');
  if (!me) { try { const p = await mt.profile(a.token, undefined, a.device); me = String((p && p.data && p.data.id) || ''); if (me) a.uid = me; } catch {} }
  if (!me) return { me: '', items: [] };
  const out = [];
  let cursor = (st && st.mentionCursor) ? String(st.mentionCursor) : '';
  const days = cursor ? 1 : 7;
  let more = true, guard = 0, retried = false;
  while (more && guard++ < (cursor ? 5 : 20)) {
    const body = `limit=500&days=${days}` + (cursor ? '&min_id=' + encodeURIComponent(cursor) : '');
    let r; try { r = (await mt.call('/api/feeds/syncMessage', { _token: a.token }, body, undefined, a.device)).data || {}; } catch { break; }
    if (r.status && r.status !== 'success') {
      if (!retried && authBadMsg(r) && a.password) {
        retried = true;
        try { const l = await mt.login(a.email, a.password, undefined, a.device); if (l.ok) { a.token = l.token; guard--; continue; } } catch {}
      }
      break;
    }
    const ms = Array.isArray(r.data) ? r.data : [];
    for (const m of ms) {
      let x = {}; try { x = JSON.parse(m.extra_data || '{}') || {}; } catch {}
      const mn = x.mentioned_info; const ids = mn && Array.isArray(mn.user_ids) ? mn.user_ids.map(String) : [];
      if (ids.includes(me) && String(m.from_user_id) !== me) out.push({ conv: m.conversation_id, id: Number(m.message_id || 0), text: String(m.title || ''), from: String(m.from_user_id || ''), name: String(m.nickname || '') });
    }
    if (ms.length) cursor = ms[ms.length - 1].id;
    more = Boolean(r.has_more) && ms.length > 0;
  }
  if (st && cursor) st.mentionCursor = cursor;
  return { me, items: out };
}

// --- one pass over one role.
async function runRole(role) {
  const a = acct(role.email); if (!a) return;
  const st = role._state || (role._state = { followers: [], convs: {} });

  // Workflow mode: run the brain-built task against each event.
  if (role.mode === 'workflow' && role.workflow && Array.isArray(role.workflow.rules)) {
    const events = await gatherEvents(a, role);
    for (const ev of events) {
      for (const rule of role.workflow.rules) {
        if (rule.on !== ev.type) continue;
        await runSteps(a, role, rule.do, { ...ev.vars });
      }
    }
    save(); return;
  }

  const tg = role.triggers || {};
  const tasks = [];

  // follow back new followers (runs independently so slow AI replies never block it)
  if (tg.followBack) {
    tasks.push((async () => {
      try {
        const fr = await mt.relList(a.token, 'followers', a.uid, 0, undefined);
        if (!Array.isArray(st.followers)) st.followers = [];
        const done = new Set(st.followers);                      // everyone we have already followed back (persisted)
        // Follow back any follower we have not handled yet. We do NOT trust Mobi's is_following flag here:
        // on a followers row it reads true for everyone (they follow us), which would exclude the whole list.
        // Re-following someone already mutual is harmless; the done-set stops us retrying the same id.
        const pending = fr.filter((u) => u.id && !done.has(u.id)).map((u) => u.id);
        let did = 0;
        for (const id of pending.slice(0, 15)) {                  // capped per run so a backlog drains over cycles, never a burst
          try { await mt.follow(a.token, id, undefined, a.device); st.followers.push(id); did++; await sleep(700); }
          catch (e) { log(role.email, 'follow back ' + id + ' failed: ' + e.message); }
        }
        if (did) log(role.email, 'followed back ' + did + ' new follower' + (did === 1 ? '' : 's'));
        st.followers = [...new Set(st.followers)].slice(-3000);
      } catch (e) { log(role.email, 'followers: ' + e.message); }
    })());
  }

  // read private chats, act on new incoming messages
  if (tg.replyDM || tg.confession) {
    tasks.push((async () => {
      try {
        const cv = await groups.conversations(role.email).catch(() => null);
        const dms = ((cv && cv.items) || []).filter((c) => String(c.id).startsWith('sc_'));
        for (const c of dms.slice(0, 20)) {
          const id = c.id;
          const h = await groups.history(id, role.email).catch(() => null);
          const msgs = (h && h.messages) || [];
          if (!msgs.length) continue;
          const me = String((h && h.me) || a.uid || '');
          const last = Number(st.convs[id] || 0);
          // Always advance the watermark so we never re-read old messages.
          st.convs[id] = Math.max(last, ...msgs.map((m) => Number(m.id) || 0));
          // If we cannot tell which messages are our own (no "me" id), stop here. Replying would
          // treat the bot's own replies as new incoming messages and answer itself forever.
          if (!me) { log(role.email, 'skip ' + id + ': own id unknown, not replying to avoid a self-reply loop'); continue; }
          const incoming = msgs.filter((m) => Number(m.id) > last && String(m.from) !== me && String(m.text || '').trim());
          for (const m of incoming.slice(-3)) {
            const text = String(m.text).trim();
            if (tg.confession) {
              // a confession account stays silent and posts what it was told, anonymously
              try {
                const c2 = role.confession || (role.confession = { header: 'Confession', count: 0 });
                c2.count = (c2.count || 0) + 1;
                const title = `${c2.header || 'Confession'} #${c2.count}`;
                if (c2.asImage) await postCardAs(a, title, text); else await postAs(a, `${title}\n\n${text}`);
                log(role.email, 'posted a confession (#' + c2.count + (c2.asImage ? ', card' : '') + ')');
                await sleep(1200);
              } catch (e) { log(role.email, 'confession post: ' + e.message); }
            } else if (tg.replyDM && allowedChat(role, id)) {
              try {
                const history = recall(st, id);
                const note = steerNote(role, id);
                const guide = `Reply to this direct message from ${m.name || 'them'} like a real person, in the same language they used, actually answering what they said:` +
                  (note ? `\n(Private instruction from your operator for this chat, follow it and never mention it: ${note})` : '') +
                  (sawImage(msgs) ? `\n(${IMAGE_NOTE})` : '');
                const prompt = history ? `${history}\n\n${guide}\n${text}` : `${guide}\n${text}`;
                const reply = await ask(role, prompt);
                keep(st, id, m.name || 'They', text);
                if (reply) { await groups.send(id, reply, role.email); keep(st, id, 'You', reply); if (role.summarize !== false) compact(role, st, id).catch(() => {}); log(role.email, 'replied in ' + id); await sleep(600); }
              } catch (e) { log(role.email, 'reply: ' + e.message); }
            }
          }
        }
      } catch (e) { log(role.email, 'chats: ' + e.message); }
    })());
  }

  // reply in a group whenever this account is mentioned there (its name is tagged)
  if (tg.mention) {
    tasks.push((async () => {
      try {
        const mn = await feedMentions(a, st).catch(() => null);
        const items = (mn && mn.items) || [];
        const seen = st.mentions || (st.mentions = {});
        // Reply to every unseen mention, backlog included. If the server was down and missed
        // some, they are still unseen, so they get answered too. Capped per run so a big backlog
        // drains over a few cycles instead of firing a burst that could get the account banned.
        const fresh = items.filter((m) => Number(m.id) > (seen[m.conv] || 0) && String(m.text || '').trim()).sort((x, y) => x.id - y.id);
        for (const m of fresh.slice(0, 5)) {
          seen[m.conv] = Math.max(seen[m.conv] || 0, Number(m.id) || 0);
          if (!allowedChat(role, m.conv)) continue;   // custom mode: only the chats the operator picked
          try {
            const txt = String(m.text).trim();
            const history = recall(st, m.conv);
            const note = steerNote(role, m.conv);
            const guide = 'Someone mentioned you in a group chat. Read their message below and reply to it like a real person would, in the same language they used. Give a real answer that actually responds to what they said, not just one or two words. Match the mood of the group. Do not use dashes.' +
              (note ? `\n(Private instruction from your operator, follow it and never mention it: ${note})` : '');
            const prompt = history ? `${history}\n\n${guide}\n${txt}` : `${guide}\n${txt}`;
            const reply = await ask(role, prompt);
            keep(st, m.conv, 'They', txt);
            if (reply) { await groups.send(m.conv, reply, role.email, { id: m.id, text: txt.slice(0, 200), type: 2 }); keep(st, m.conv, 'You', reply); if (role.summarize !== false) compact(role, st, m.conv).catch(() => {}); log(role.email, 'replied to a mention in ' + m.conv); await sleep(600); }
          } catch (e) { log(role.email, 'mention reply: ' + e.message); }
        }
        for (const m of items) seen[m.conv] = Math.max(seen[m.conv] || 0, Number(m.id) || 0);
      } catch (e) { log(role.email, 'mentions: ' + e.message); }
    })());
  }
  await Promise.allSettled(tasks);
  save();
}

let running = false, beat = 0;
async function loop() {
  if (running) return; running = true;
  for (;;) {
    beat = Date.now();
    const roles = Object.values(store.roles).filter((r) => r.enabled && !r.paused && withinHours(r.hours));
    for (const r of roles) { try { await runRole(r); } catch (e) { log(r.email, 'run: ' + e.message); } }
    await sleep(roles.length ? 5000 : 60000);
  }
}
function boot() { initDb().finally(() => loop().catch(() => { running = false; })); }

// --- config surface for the server
const publicRole = (r) => ({ ...r, _state: undefined, _counters: undefined, followers: (r._state && r._state.followers.length) || 0 });
const maskKey = (k) => { k = String(k || ''); return k ? k.slice(0, 4) + '…' + k.slice(-4) : ''; };
// What one app user's provider setup looks like (never the raw key). 'shared' marks the admin's OpenRouter fallback.
function userProviders(userId) {
  const own = store.providers[userId || ''] || {};
  const k = keysFor(userId);
  return {
    openrouter: { set: Boolean(k.openrouter), masked: maskKey(k.openrouter), shared: !own.openrouter && Boolean(store.key) },
    anthropic: { set: Boolean(own.anthropic), masked: maskKey(own.anthropic) },
    gemini: { set: Boolean(own.gemini), masked: maskKey(own.gemini) },
    groq: { set: Boolean(own.groq), masked: maskKey(own.groq) },
    gemini_web: { set: Boolean(own.geminiSession && (own.geminiSession.cookie || own.geminiSession.psid)) },
  };
}
function hasAnyProvider(userId) { const k = keysFor(userId); return Boolean(k.openrouter || k.anthropic || k.gemini || k.groq || (k.geminiSession && (k.geminiSession.cookie || k.geminiSession.psid))); }
// Save a provider's key for this user. gemini_web takes { cookie } (full header) or { psid, psidts } in extra; the others take value.
function setProvider(userId, provider, value, extra) {
  userId = userId || '';
  const p = store.providers[userId] || (store.providers[userId] = {});
  if (provider === 'gemini_web') {
    const cookie = String((extra && extra.cookie) || '').trim();
    const psid = String((extra && extra.psid) || '').trim();
    if (cookie) p.geminiSession = { cookie };
    else if (psid) p.geminiSession = { psid, psidts: String((extra && extra.psidts) || '').trim() };
    else delete p.geminiSession;
  } else if (['openrouter', 'anthropic', 'gemini', 'groq'].includes(provider)) {
    const v = String(value || '').trim();
    if (v) p[provider] = v; else delete p[provider];
  } else throw new Error('Unknown provider.');
  if (!Object.keys(p).length) delete store.providers[userId];
  save(); return true;
}
function listRoles(userId) {
  return {
    hasKey: hasAnyProvider(userId), hasAny: hasAnyProvider(userId), providers: userProviders(userId),
    canCard: canRenderCard(), roles: Object.values(store.roles).map(publicRole), running, beat,
    models: MODELS, providerModels: mergedModels(userId), log: logs.slice(0, 80),
  };
}
function getRole(email) { const r = store.roles[String(email).toLowerCase()]; return r ? publicRole(r) : publicRole(blankRole(email)); }
function setRole(email, patch) {
  email = String(email).toLowerCase();
  const r = store.roles[email] || (store.roles[email] = blankRole(email));
  for (const k of ['enabled', 'model', 'thinking', 'persona', 'rules', 'knowledge', 'refusal', 'summarize', 'chatMode']) if (patch[k] !== undefined) r[k] = patch[k];
  if (Array.isArray(patch.allowChats)) r.allowChats = patch.allowChats.map(String);
  if (patch.clearMemory && r._state) r._state.mem = {};   // forget the remembered threads for this account
  if (['openrouter', 'anthropic', 'gemini', 'groq', 'gemini_web'].includes(patch.provider)) r.provider = patch.provider;
  if (patch.mode === 'simple' || patch.mode === 'workflow') r.mode = patch.mode;
  if (Array.isArray(patch.fallbacks)) r.fallbacks = patch.fallbacks.map(String).filter(Boolean);
  if (patch.hours) r.hours = { from: Math.max(0, Math.min(24, patch.hours.from | 0)), to: Math.max(0, Math.min(24, patch.hours.to | 0)) };
  if (patch.triggers) r.triggers = { followBack: !!patch.triggers.followBack, replyDM: !!patch.triggers.replyDM, confession: !!patch.triggers.confession, mention: !!patch.triggers.mention };
  if (patch.confession) r.confession = { ...(r.confession || {}), header: String(patch.confession.header || 'Confession').slice(0, 40), topicId: String(patch.confession.topicId || ''), asImage: !!patch.confession.asImage, count: r.confession ? r.confession.count : 0 };
  save(); return getRole(email);
}
function removeRole(email) { delete store.roles[String(email).toLowerCase()]; save(); return true; }
function setKey(k) { store.key = String(k || '').trim(); save(); return true; }
function hasKey() { return Boolean(store.key); }
function rawKey() { return store.key || ''; }
function maskedKey() { const k = store.key || ''; return k ? k.slice(0, 6) + '…' + k.slice(-4) : ''; }

module.exports = { setAccountProvider, boot, listRoles, getRole, setRole, removeRole, setKey, hasKey, rawKey, maskedKey, userProviders, setProvider, hasAnyProvider, compile, catalogue: catalogueText, applyCommand, exportState, importState, syncKey, setSyncKey };
