// AI accounts: pick an account, give it a role (persona + rules + knowledge) and turn on triggers.
// A role runs on the server even when the app is closed. Deterministic steps (follow back, post a
// confession) use no AI at all; only a reply needs the brain, and that is a single cheap call.
const fs = require('fs');
const path = require('path');
const mt = require('./mt');
const groups = require('./groups');

const FILE = path.join(__dirname, '.agents.json');
const enc = encodeURIComponent;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// The brain: one OpenRouter key (admin only). A role names a main model and an ordered fallback list.
let store = { key: '', roles: {} };          // roles: { [email]: role }, state kept under role._state
try { Object.assign(store, JSON.parse(fs.readFileSync(FILE, 'utf8'))); } catch {}
const save = () => { try { fs.writeFileSync(FILE, JSON.stringify(store)); } catch {} };

// Only suggestions for the picker; the admin may type any OpenRouter model id. Free ones end in :free.
const MODELS = [
  'deepseek/deepseek-chat-v3-0324:free', 'meta-llama/llama-3.3-70b-instruct:free', 'google/gemini-2.0-flash-exp:free',
  'google/gemini-flash-1.5-8b', 'anthropic/claude-3.5-haiku', 'openai/gpt-4o-mini', 'meta-llama/llama-3.3-70b-instruct',
  'mistralai/mistral-nemo:free', 'qwen/qwen-2.5-72b-instruct',
];
const FALLBACKS = [];

let getAccounts = () => [];
const setAccountProvider = (fn) => { getAccounts = fn; };
const acct = (email) => (getAccounts([email])[0] || null);

function blankRole(email) {
  return {
    email, enabled: false, model: '', fallbacks: [], thinking: false,
    persona: '', rules: '', knowledge: '', refusal: "Sorry, I can only help with what I'm set up for.",
    hours: { from: 0, to: 24 },                       // 0..24 local; from==to or 0..24 means always
    mode: 'simple',                                   // 'simple' = the switches below, 'workflow' = the compiled task
    triggers: { followBack: false, replyDM: false, confession: false },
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

// --- the brain. Returns the model's text, or '' when it could not answer.
async function ask(role, userText, sysOverride) {
  if (!store.key) throw new Error('No AI key set.');
  const sys = sysOverride || [
    role.persona ? `You are this account. Personality and voice: ${role.persona}` : 'You are a friendly account.',
    role.rules ? `What you may do: ${role.rules}` : '',
    role.knowledge ? `Use only this knowledge; do not make things up beyond it:\n${role.knowledge}` : '',
    `If a request is outside what you may do, reply with exactly: ${role.refusal}`,
    'Keep replies short and human, like a chat message. Never say you are an AI or a bot.',
  ].filter(Boolean).join('\n\n');
  const chain = [role.model, ...(role.fallbacks || [])].map((m) => String(m || '').trim()).filter(Boolean);
  if (!chain.length) throw new Error('No model chosen for this account.');
  const body = {
    models: chain,
    messages: [{ role: 'system', content: sys }, { role: 'user', content: String(userText || '').slice(0, 2000) }],
    temperature: 0.7, max_tokens: 500,
  };
  if (role.thinking) body.reasoning = { effort: 'low' };
  const res = await fetch('https://openrouter.ai/api/v1/chat/completions', {
    method: 'POST',
    headers: { 'Authorization': 'Bearer ' + store.key, 'Content-Type': 'application/json', 'X-Title': 'KUKU' },
    body: JSON.stringify(body),
  });
  if (!res.ok) throw new Error('Brain error ' + res.status);
  const j = await res.json();
  return String(j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content || '').trim();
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
  stop: 'stop this rule now',
};
const catalogueText = () =>
  'TRIGGERS (the "on" value):\n' + Object.entries(TRIGGERS).map(([k, v]) => `- ${k}: ${v}`).join('\n') +
  '\n\nACTIONS (the "action" value in each step):\n' + Object.entries(ACTIONS).map(([k, v]) => `- ${k}: ${v}`).join('\n') +
  '\n\nPlaceholders like {{text}}, {{follower_name}}, {{reply}}, {{n}}, {{date}} are filled at run time.';

function interpolate(s, vars) {
  return String(s == null ? '' : s).replace(/\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g, (_, k) => (vars[k] !== undefined && vars[k] !== null ? String(vars[k]) : ''));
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
  const raw = await ask({ model: role.model, fallbacks: role.fallbacks, persona: '', rules: '', knowledge: '', refusal: '', thinking: false, _sys: sys }, prompt, sys);
  let parsed; try { parsed = JSON.parse(raw.replace(/^```json\s*|\s*```$/g, '').trim()); } catch { throw new Error('The brain did not return a clean workflow. Try rewording.'); }
  const rules = (Array.isArray(parsed.rules) ? parsed.rules : []).filter((r) => TRIGGERS[r.on]).slice(0, 20).map((r) => ({
    on: r.on, do: (Array.isArray(r.do) ? r.do : []).filter((s) => ACTIONS[s.action]).slice(0, 10),
  })).filter((r) => r.do.length);
  if (!rules.length) throw new Error('The workflow came back empty. Try a clearer instruction.');
  role.workflow = { rules }; role.workflowPrompt = String(prompt).slice(0, 1000); role.mode = 'workflow';
  save(); return getRole(email);
}

const logs = [];
const log = (email, text) => { logs.unshift({ at: Date.now(), email, text: String(text).slice(0, 160) }); if (logs.length > 200) logs.length = 200; };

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

  // follow back new followers
  if (tg.followBack) {
    try {
      const fr = await mt.relList(a.token, 'followers', a.uid, 0, undefined);
      const ids = fr.map((u) => String(u.id)).filter(Boolean);
      const seen = new Set(st.followers);
      const fresh = ids.filter((id) => !seen.has(id));
      if (st.followers.length === 0) { st.followers = ids.slice(0, 500); }   // first run: learn, don't mass-follow
      else {
        for (const id of fresh.slice(0, 10)) { try { await mt.follow(a.token, id, undefined, a.device); log(role.email, 'followed back ' + id); await sleep(800); } catch {} }
        st.followers = [...new Set([...ids, ...st.followers])].slice(0, 500);
      }
    } catch (e) { log(role.email, 'followers: ' + e.message); }
  }

  // read private chats, act on new incoming messages
  if (tg.replyDM || tg.confession) {
    try {
      const cv = await groups.conversations(role.email).catch(() => null);
      const dms = ((cv && cv.items) || []).filter((c) => String(c.id).startsWith('sc_'));
      for (const c of dms.slice(0, 20)) {
        const id = c.id;
        const h = await groups.history(id, role.email).catch(() => null);
        const msgs = (h && h.messages) || [];
        const me = String((h && h.me) || a.uid || '');
        const last = Number(st.convs[id] || 0);
        const incoming = msgs.filter((m) => Number(m.id) > last && String(m.from) !== me && String(m.text || '').trim());
        if (!msgs.length) continue;
        st.convs[id] = Math.max(last, ...msgs.map((m) => Number(m.id) || 0));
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
          } else if (tg.replyDM) {
            try {
              const reply = await ask(role, text);
              if (reply) { await groups.send(id, reply, role.email); log(role.email, 'replied in ' + id); await sleep(1000); }
            } catch (e) { log(role.email, 'reply: ' + e.message); }
          }
        }
      }
    } catch (e) { log(role.email, 'chats: ' + e.message); }
  }
  save();
}

let running = false, beat = 0;
async function loop() {
  if (running) return; running = true;
  for (;;) {
    beat = Date.now();
    const roles = Object.values(store.roles).filter((r) => r.enabled && withinHours(r.hours));
    for (const r of roles) { try { await runRole(r); } catch (e) { log(r.email, 'run: ' + e.message); } }
    await sleep(roles.length ? 20000 : 60000);
  }
}
function boot() { loop().catch(() => { running = false; }); }

// --- config surface for the server
const publicRole = (r) => ({ ...r, _state: undefined, _counters: undefined, followers: (r._state && r._state.followers.length) || 0 });
function listRoles() {
  return { hasKey: Boolean(store.key), canCard: canRenderCard(), roles: Object.values(store.roles).map(publicRole), running, beat, models: MODELS, log: logs.slice(0, 80) };
}
function getRole(email) { const r = store.roles[String(email).toLowerCase()]; return r ? publicRole(r) : publicRole(blankRole(email)); }
function setRole(email, patch) {
  email = String(email).toLowerCase();
  const r = store.roles[email] || (store.roles[email] = blankRole(email));
  for (const k of ['enabled', 'model', 'thinking', 'persona', 'rules', 'knowledge', 'refusal']) if (patch[k] !== undefined) r[k] = patch[k];
  if (patch.mode === 'simple' || patch.mode === 'workflow') r.mode = patch.mode;
  if (Array.isArray(patch.fallbacks)) r.fallbacks = patch.fallbacks.map(String).filter(Boolean);
  if (patch.hours) r.hours = { from: Math.max(0, Math.min(24, patch.hours.from | 0)), to: Math.max(0, Math.min(24, patch.hours.to | 0)) };
  if (patch.triggers) r.triggers = { followBack: !!patch.triggers.followBack, replyDM: !!patch.triggers.replyDM, confession: !!patch.triggers.confession };
  if (patch.confession) r.confession = { ...(r.confession || {}), header: String(patch.confession.header || 'Confession').slice(0, 40), topicId: String(patch.confession.topicId || ''), asImage: !!patch.confession.asImage, count: r.confession ? r.confession.count : 0 };
  save(); return getRole(email);
}
function removeRole(email) { delete store.roles[String(email).toLowerCase()]; save(); return true; }
function setKey(k) { store.key = String(k || '').trim(); save(); return true; }
function hasKey() { return Boolean(store.key); }
function rawKey() { return store.key || ''; }
function maskedKey() { const k = store.key || ''; return k ? k.slice(0, 6) + '…' + k.slice(-4) : ''; }

module.exports = { setAccountProvider, boot, listRoles, getRole, setRole, removeRole, setKey, hasKey, rawKey, maskedKey, compile, catalogue: catalogueText };
