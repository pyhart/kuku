// Gift box grabber. Box ids go up one by one across the whole app, so we follow the newest id, watch every box,
// and open it the moment only one slot is left (the last slot). Optional second pass takes old boxes that still have slots.
// No messages are read and no group is needed: only the box calls (detail, open) are used.
const fs = require('fs');
const path = require('path');
const mt = require('./mt');

const FILE = path.join(__dirname, '.grabber.json');
const enc = encodeURIComponent;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let cfg = { enabled: false, accounts: [], noWorker: [], old: false, oldOnly: false, mode: 'first', exclude: [], scope: 'all', only: [], lookout: '', lang: 0, head: 0,
  // Safe mode (off by default, so the fast behaviour is unchanged): human-like pauses, daily limits, rests, and slower background polling.
  safe: { on: false, delayMin: 1, delayMax: 4, maxBoxes: 40, maxPoints: 400, restEvery: 10, restMin: 10, skip: 10 }, used: { day: '', boxes: 0, points: 0, restUntil: 0 } };
try { Object.assign(cfg, JSON.parse(fs.readFileSync(FILE, 'utf8'))); } catch {}
const sf = () => cfg.safe || {};
const today = () => new Date().toISOString().slice(0, 10);
function usedToday() { if (!cfg.used || cfg.used.day !== today()) cfg.used = { day: today(), boxes: 0, points: 0, restUntil: 0 }; return cfg.used; }
// Safe mode gate: returns why we must not grab right now, or '' when it is fine.
function safeBlock() {
  const s = sf(); if (!s.on) return '';
  const u = usedToday();
  if (s.maxBoxes > 0 && u.boxes >= s.maxBoxes) return 'daily box limit reached';
  if (s.maxPoints > 0 && u.points >= s.maxPoints) return 'daily points limit reached';
  if (Date.now() < u.restUntil) return 'resting';
  return '';
}
const save = () => { try { fs.writeFileSync(FILE, JSON.stringify(cfg)); } catch {} };

let getAccounts = () => [];            // set by the server: (emails) => [{ email, token, device, password }]
const setAccountProvider = (fn) => { getAccounts = fn; };

const stats = { grabbed: 0, points: 0, missed: 0, oldMissed: 0, since: 0, errors: 0, lastGrab: null, lastMs: null, head: 0, watching: 0, oldLeft: 0, oldPass: 0, skipped: 0, full: 0, beat: 0, byLang: {} };
// The counters survive a restart; Reset (in the app) starts them from zero again.
const STATS_FILE = path.join(__dirname, '.grabber-stats.json');
try { const o = JSON.parse(fs.readFileSync(STATS_FILE, 'utf8')); for (const k of ['grabbed', 'points', 'missed', 'oldMissed', 'errors', 'skipped', 'lastGrab', 'lastMs']) if (o[k] !== undefined) stats[k] = o[k]; if (o.byLang) stats.byLang = o.byLang; stats.since = o.since || Date.now(); } catch { stats.since = Date.now(); }
let lastSaved = ''; let lastLog = '';
setInterval(() => { try { const lj = JSON.stringify(log); if (lj !== lastLog) { fs.writeFileSync(LOG_FILE, lj); lastLog = lj; } } catch {} try { const j = JSON.stringify({ grabbed: stats.grabbed, points: stats.points, missed: stats.missed, oldMissed: stats.oldMissed, errors: stats.errors, skipped: stats.skipped, lastGrab: stats.lastGrab, lastMs: stats.lastMs, byLang: stats.byLang, since: stats.since }); if (j !== lastSaved) { fs.writeFileSync(STATS_FILE, j); lastSaved = j; } } catch {} }, 10000).unref();
function resetStats() { for (const k of ['grabbed', 'points', 'missed', 'oldMissed', 'errors', 'skipped']) stats[k] = 0; stats.byLang = {}; stats.lastGrab = null; stats.lastMs = null; stats.since = Date.now(); log.length = 0; return true; }
const LOG_FILE = path.join(__dirname, '.grabber-log.json');
const log = [];
try { const o = JSON.parse(fs.readFileSync(LOG_FILE, 'utf8')); if (Array.isArray(o)) log.push(...o.slice(0, 300)); } catch {}
const pushLog = (e) => { log.unshift({ at: Date.now(), ...e }); if (log.length > 300) log.length = 300; };

let run = 0;                           // generation: a new start makes older loops stop
const langOf = new Map();              // treasure_box_id -> language code of the server it was dropped on (the feed tells us)
// Learn which language NAME each server NUMBER is, without guessing: a box carries a number and a group,
// and the group rankings know the code, so where they meet we label the number. Persisted in stats.
const LANG_FILE = path.join(__dirname, '.langnames.json');
const groupCode = new Map();           // conversation_id -> code (from the group rankings the app fetches)
let langNames = {}; try { langNames = JSON.parse(fs.readFileSync(LANG_FILE, 'utf8')) || {}; } catch {}
let langNamesDirty = false;
// Called by groups.list after a ranking: remember each group's language code.
function learnCodes(code, ids) { if (!code || !Array.isArray(ids)) return; for (const id of ids) if (id) groupCode.set(String(id), String(code)); }
function labelFromGroup(num, group) {
  const code = groupCode.get(String(group)); if (!code || !num) return;
  if (langNames[String(num)] !== code) { langNames[String(num)] = code; langNamesDirty = true; }
}
setInterval(() => { if (langNamesDirty) { try { fs.writeFileSync(LANG_FILE, JSON.stringify(langNames)); langNamesDirty = false; } catch {} } }, 15000).unref();
const bump = (lang, field, n) => { const k = String(lang || 0); const o = stats.byLang[k] || (stats.byLang[k] = { boxes: 0, points: 0, missed: 0 }); o[field] += n; };
const handled = new Set();             // boxes we are finished with
const active = new Map();              // id -> { total, opened, next, born }
const failSeen = new Map();
let accts = [];

const authBad = (r) => r && r.status === 'error' && /login|token|auth/i.test(String(r.message || ''));

// One re-login at a time per account: parallel logins would invalidate each other's token.
async function relogin(a, badToken) {
  if (!a.password) return false;
  if (a._relog) return a._relog;
  if (badToken && a.token !== badToken) return true;     // someone already refreshed it
  a._relog = (async () => {
    try { const l = await mt.login(a.email, a.password, undefined, a.device); if (l.ok) { a.token = l.token; return true; } } catch {}
    return false;
  })().finally(() => { a._relog = null; });
  return a._relog;
}

async function call(a, p, extra, body) {
  const go = async () => (await mt.call(p, { _token: a.token, ...(extra || {}) }, body === undefined ? null : body, undefined, a.device)).data || {};
  const tk = a.token; let r = await go();
  if (authBad(r) && await relogin(a, tk)) r = await go();
  return r;
}

const det = async (a, id) => {
  const r = await call(a, '/api/treasureBox/detail', { id: String(id), page: '0' });
  if (r.status !== 'success') return { missing: true, rate: /frequent|too fast|later/i.test(String(r.message || '')) };
  const d = r.data || {};
  return { total: Number(d.total_count || 0), opened: Number(d.opened_count || 0), records: d.records || [] };
};

const valueOf = (txt) => { const m = /(\d+)/.exec(String(txt || '')); return m ? Number(m[1]) : 0; };

// Open one box with the first selected account that can still take it.
async function claim(id, why, seenAt) {
  const s = sf(); const lang = langOf.get(String(id)) || 0; let lost = false;
  if (s.on) {
    const why2 = safeBlock(); if (why2) { stats.paused = why2; return false; }
    stats.paused = '';
    if (Math.random() * 100 < (s.skip || 0)) { stats.skipped++; pushLog({ id, info: 'left alone on purpose (safe mode)' }); return false; }
    await sleep((s.delayMin + Math.random() * Math.max(0, s.delayMax - s.delayMin)) * 1000);
  }
  for (const a of accts) {
    const r = await call(a, '/api/treasureBox/open', {}, `id=${enc(id)}&conversation_id=`);
    const ms = seenAt ? Date.now() - seenAt : null;
    if (r.status === 'success') {
      let v = 0;
      try { const d = await det(a, id); const rec = (d.records || []).slice().sort((x, y) => Number(y.created_at || 0) - Number(x.created_at || 0))[0]; v = valueOf(rec && rec.value); } catch {}
      if (s.on) { const u = usedToday(); u.boxes++; u.points += v; if (s.restEvery > 0 && u.boxes % s.restEvery === 0) u.restUntil = Date.now() + s.restMin * 60000; save(); }
      stats.grabbed++; stats.points += v; stats.lastGrab = Date.now(); if (ms !== null) stats.lastMs = ms; bump(lang, 'boxes', 1); bump(lang, 'points', v);
      pushLog({ id, ok: true, why, account: a.email, value: v, ms, lang });
      call(a, '/api/treasureBox/receiveRewards', {}, '').catch(() => {});
      return true;
    }
    const msg = String(r.message || '');
    if (/already|opened|received|taken|empty|no rewards|none left/i.test(msg)) { if (!/already (open|receiv)/i.test(msg) && !lost) { lost = true; if (why === 'old box') stats.oldMissed++; else { stats.missed++; bump(lang, 'missed', 1); } pushLog({ id, ok: false, why, missed: true, ms, lang, msg: msg.slice(0, 60) }); } continue; }
    stats.errors++; pushLog({ id, ok: false, why, account: a.email, msg: msg.slice(0, 60) });
    // Keep every distinct failure reason (per account) in the permanent log on this computer, so a ban or restriction can be explained later.
    const fk = a.email + '|' + msg.slice(0, 40);
    if (!failSeen.has(fk) || Date.now() - failSeen.get(fk) > 600000) { failSeen.set(fk, Date.now()); try { require('./logs').add('grabber', /ban|restrict|forbid|suspend|block|permission|disabled/i.test(msg) ? 'Account may be restricted: ' + msg.slice(0, 100) : 'Open failed: ' + msg.slice(0, 100), { email: a.email, box: String(id), why }); } catch {} }
  }
  return false;
}

// Follow the newest id. Finds the first id on start (search), then probes just past the head.
async function findHead(a) {
  let lo = cfg.head > 0 ? cfg.head : 61000000;
  let d = await det(a, lo);
  if (d.missing) { lo = 61000000; d = await det(a, lo); if (d.missing) return 0; }
  let step = 1000;
  while (true) { const x = await det(a, lo + step); if (x.missing) break; lo += step; step *= 2; if (step > 4000000) break; }
  let hi = lo + step;
  while (hi - lo > 1) { const mid = Math.floor((lo + hi) / 2); (await det(a, mid)).missing ? (hi = mid) : (lo = mid); }
  return lo;
}

async function headLoop(gen) {
  let a = accts[0]; let head = await findHead(a); stats.head = head; cfg.head = head; save();
  pushLog({ info: 'started', head });
  // boxes that exist right now with free slots are watched too, so a box opened a moment ago is not missed
  for (let id = head; id > head - 60; id--) active.set(id, { total: 0, opened: 0, next: 0, born: Date.now() });
  while (gen === run) {
    stats.beat = Date.now();
    try {
      let moved = false;
      for (let k = 1; k <= 4; k++) {
        const d = await det(accts[0], head + 1);
        if (d.missing) break;
        head++; moved = true; active.set(head, { total: d.total, opened: d.opened, next: 0, born: Date.now() });
      }
      if (moved) { stats.head = head; cfg.head = head; }
    } catch { stats.errors++; await sleep(500); }
    await sleep(150);
  }
}

async function watchLoop(gen) {
  while (gen === run) {
    stats.beat = Date.now(); const now = Date.now();
    if (cfg.oldOnly) { active.clear(); await sleep(300); continue; }   // only old boxes: new ones are left alone
    const due = []; let fast = 0;
    for (const [id, b] of active) {
      if (handled.has(id) || now - b.born > 15 * 60 * 1000) { active.delete(id); continue; }
      const left = b.total - b.opened;
      if (b.total > 0 && left <= (b.want === undefined ? 2 : b.want + 1)) fast++;
      if (now >= b.next) due.push(id);
    }
    stats.watching = active.size;
    await Promise.all(due.slice(0, 16).map(async (id) => {
      const b = active.get(id); if (!b) return;
      try {
        const seen = Date.now(); const d = await det(accts[0], id);
        if (d.missing) { b.next = Date.now() + (d.rate ? 2000 : 5000); return; }
        const first = b.total === 0; b.total = d.total; b.opened = d.opened;
        if (needFeed() && !b.ok) b.ok = allowed(id, b.born);   // look the group up while we wait, so the claim itself is not delayed
        // A box whose size is not known yet must never count as 'nothing left': wait for the real numbers.
        if (!(d.total > 0)) { b.next = Date.now() + 250; return; }
        const left = d.total - d.opened;
        if (d.total > 0 && left <= 0) { if (first) stats.full++; handled.add(id); active.delete(id); return; }
        // Which slot to take: last (1 left), first (as soon as it is seen), middle (half left), or a random one picked per box.
        if (b.want === undefined) {
          const m = cfg.mode, t = d.total;
          b.want = m === 'first' ? t : m === 'middle' ? Math.max(1, Math.ceil(t / 2)) : m === 'random' ? 1 + Math.floor(Math.random() * Math.max(1, t)) : 1;
        }
        if (left <= b.want) {
          if (!(await (b.ok || allowed(id, b.born)))) { stats.skipped++; pushLog({ id, info: 'skipped, group not allowed by the grab settings' }); handled.add(id); active.delete(id); return; }
          await claim(id, cfg.mode === 'last' ? 'last slot' : cfg.mode + ' slot', seen); handled.add(id); active.delete(id); return;
        }
        const gap = left - b.want;
        b.next = Date.now() + (gap <= 1 ? 60 : gap <= 3 ? 250 : gap <= 6 ? 900 : 2500);
      } catch { stats.errors++; b.next = Date.now() + 1500; }
    }));
    await sleep(60);
  }
}

// Which group a box came from. Mobi's box calls never say, but the message feed does: syncMessage with no group id returns every joined group's
// new messages, and a box message carries the group id and the box number. The cursor (min_id) is the last message id, so each poll is tiny.
const boxGroup = new Map();            // treasure_box_id -> conversation_id
const feed = { ready: false, cursors: new Map(), boxes: 0 };
// The live feed only lists groups the grabbing accounts have joined, so it is what tells us which group a box came from.
const needFeed = () => cfg.exclude.length > 0 || cfg.scope === 'joined' || cfg.scope === 'only' || cfg.lang > 0;

async function feedLoop(gen) {
  while (gen === run) {
    if (!needFeed()) { feed.ready = false; feed.cursors.clear(); await sleep(1500); continue; }
    const lk = cfg.lookout ? (getAccounts([cfg.lookout])[0] || null) : null;
    const list = (lk ? [lk, ...accts.filter((x) => x.email !== lk.email)] : accts).slice(0, 4);
    await Promise.all(list.map(async (a) => {
      let more = true, guard = 0;
      while (more && guard++ < 80 && gen === run) {
        const cur = feed.cursors.get(a.email) || '';
        const r = await call(a, '/api/feeds/syncMessage', {}, `limit=500&days=1${cur ? '&min_id=' + enc(cur) : ''}`);
        const ms = Array.isArray(r.data) ? r.data : [];
        for (const m of ms) {
          if (m.type !== 7) continue;
          try { const bid = String(JSON.parse(m.extra_data || '{}').treasure_box_id || ''); if (bid) { boxGroup.set(bid, m.conversation_id); const lg = Number(JSON.parse(m.extra_data || '{}').language || 0); if (lg) { langOf.set(bid, lg); labelFromGroup(lg, m.conversation_id); } feed.boxes++; } } catch {}
        }
        if (ms.length) feed.cursors.set(a.email, ms[ms.length - 1].id);
        more = Boolean(r.has_more) && ms.length > 0;
      }
      a.feedOk = true;
    }));
    feed.ready = list.length > 0 && list.every((a) => a.feedOk);
    while (boxGroup.size > 6000) boxGroup.delete(boxGroup.keys().next().value);
    while (langOf.size > 6000) langOf.delete(langOf.keys().next().value);
    await sleep(sf().on ? 1500 : 150);
  }
}
// May this box be taken? False only when its group is on the skip list. A box from a group we cannot see is taken.
async function allowed(id, born) {
  if (!needFeed()) return true;
  const strict = cfg.scope === 'joined' || cfg.scope === 'only' || cfg.lang > 0;      // unknown group = not one of ours = leave it
  const until = feed.ready ? (born || 0) + (strict ? 6000 : 450) : Date.now() + 25000;   // strict: the group message can arrive a few seconds after the box, so wait for it
  for (;;) {
    const c = boxGroup.get(String(id));
    if (c) {
      if (cfg.exclude.includes(c)) return false;
      if (cfg.lang > 0 && langOf.get(String(id)) !== cfg.lang) return false;
      if (cfg.scope === 'only') return cfg.only.includes(c);
      return true;
    }
    if (Date.now() >= until) return !strict;
    await sleep(60);
  }
}

// Old boxes: walk back through older ids and take any box that still has free slots.
async function oldLoop(gen) {
  let cursor = 0;
  while (gen === run) {
    if (!(cfg.old || cfg.oldOnly) || !stats.head) { stats.oldLeft = 0; await sleep(2000); continue; }
    if (cursor === 0 || cursor < stats.head - 20000) cursor = stats.head - 61;
    const batch = []; for (let i = 0; i < 8 && cursor > 0; i++) batch.push(cursor--);
    await Promise.all(batch.map(async (id) => {
      if (handled.has(id) || active.has(id)) return;
      try {
        const d = await det(accts[0], id);
        if (d.missing) return;
        if (d.total > 0 && d.opened >= d.total) { handled.add(id); return; }
        if (d.total - d.opened >= 1) { if (await allowed(id, 0)) await claim(id, 'old box', null); else { handled.add(id); stats.skipped++; } }
      } catch { stats.errors++; }
    }));
    stats.oldPass = stats.head - cursor;
    await sleep(sf().on ? 1500 : 120);
  }
}

let timer = null;

// Chosen groups the grabbing accounts have not joined cannot be told apart in the feed, so one lookout account joins them and watches.
let lookoutNote = ''; let lookoutBusy = false;
async function ensureLookout() {
  if (cfg.scope !== 'only' || !cfg.only.length || lookoutBusy) return;
  const who = cfg.lookout || (cfg.accounts[0] || '');
  const a = who && getAccounts([who])[0]; if (!a) { lookoutNote = 'No lookout account is signed in'; return; }
  lookoutBusy = true;
  try {
    const gp = require('./groups'); const l = await gp.list(a.email);
    const have = new Set((l.joined || []).map((x) => x.id)); const need = cfg.only.filter((id) => !have.has(id));
    if (!need.length) { lookoutNote = ''; return; }
    lookoutNote = `Joining ${need.length} chosen group${need.length > 1 ? 's' : ''} with the lookout`;
    await gp.startJoin({ ids: need, emails: [a.email] });
    pushLog({ info: `lookout ${a.email} is joining ${need.length} chosen group(s)` });
    setTimeout(() => { lookoutNote = ''; }, 120000);
  } catch (e) { lookoutNote = 'Lookout could not join: ' + String(e.message || e).slice(0, 80); }
  finally { lookoutBusy = false; }
}
function start() {
  stop(true);
  accts = getAccounts(cfg.accounts);
  if (!accts.length) { pushLog({ info: 'no account is selected or logged in' }); return false; }
  ensureLookout();
  const gen = ++run; stats.beat = Date.now();
  const guard = (fn) => fn(gen).catch((e) => { pushLog({ info: 'restarting after: ' + e.message }); if (gen === run && cfg.enabled) setTimeout(() => guard(fn), 2000); });
  guard(headLoop); guard(watchLoop); guard(oldLoop); guard(feedLoop);
  // watchdog: if the loops stop beating, start fresh
  timer = setInterval(() => { if (cfg.enabled && gen === run && Date.now() - stats.beat > 20000) { pushLog({ info: 'stalled, restarting' }); if (!start()) setTimeout(function again() { if (cfg.enabled && !start()) setTimeout(again, 15000); }, 15000); } }, 5000);
  return true;
}
function stop(quiet) { run++; if (timer) { clearInterval(timer); timer = null; } active.clear(); if (!quiet) pushLog({ info: 'stopped' }); }

function setConfig(b) {
  if (Array.isArray(b.accounts)) cfg.accounts = b.accounts.map((e) => String(e).trim().toLowerCase()).filter(Boolean);
  if (Array.isArray(b.noWorker)) cfg.noWorker = b.noWorker.map((e) => String(e).trim().toLowerCase()).filter(Boolean);
  if (b.old !== undefined) cfg.old = Boolean(b.old);
  if (b.oldOnly !== undefined) cfg.oldOnly = Boolean(b.oldOnly);
  if (Array.isArray(b.exclude)) cfg.exclude = [...new Set(b.exclude.map((e) => String(e).trim()).filter(Boolean))];
  if (['last', 'first', 'middle', 'random'].includes(b.mode)) cfg.mode = b.mode;
  if (['all', 'joined', 'only'].includes(b.scope)) cfg.scope = b.scope;
  if (b.lang !== undefined) { const l = Math.floor(Number(b.lang)); cfg.lang = Number.isFinite(l) && l > 0 && l < 1000 ? l : 0; }
  if (b.lookout !== undefined) cfg.lookout = String(b.lookout || '').trim().toLowerCase();
  if (Array.isArray(b.only)) cfg.only = [...new Set(b.only.map((e) => String(e).trim()).filter(Boolean))];
  if (b.safe && typeof b.safe === 'object') {
    const n = (v, lo, hi, d) => { const x = Number(v); return Number.isFinite(x) ? Math.max(lo, Math.min(hi, x)) : d; };
    const o = { ...cfg.safe, ...b.safe }; const s = cfg.safe;
    s.on = Boolean(o.on); s.delayMin = n(o.delayMin, 0, 60, 1); s.delayMax = Math.max(s.delayMin, n(o.delayMax, 0, 120, 4));
    s.maxBoxes = n(o.maxBoxes, 0, 5000, 40); s.maxPoints = n(o.maxPoints, 0, 1000000, 400); s.restEvery = n(o.restEvery, 0, 1000, 10); s.restMin = n(o.restMin, 0, 600, 10); s.skip = n(o.skip, 0, 90, 10);
  }
  if (b.enabled !== undefined) cfg.enabled = Boolean(b.enabled);
  save();
  ensureLookout();
  if (cfg.enabled) { if (!start()) cfg.enabled = false; save(); } else stop();
  return status();
}
const isNoWorker = (email) => cfg.noWorker.includes(String(email || '').trim().toLowerCase());
const status = () => ({ lookout: cfg.lookout, lookoutNote, enabled: cfg.enabled, accounts: cfg.accounts, noWorker: cfg.noWorker, old: cfg.old, oldOnly: cfg.oldOnly, mode: cfg.mode, scope: cfg.scope, only: cfg.only, lang: cfg.lang || 0, safe: { ...cfg.safe, used: { ...usedToday() } }, exclude: cfg.exclude, feed: { ready: feed.ready, boxes: feed.boxes }, langNames, running: cfg.enabled && Date.now() - stats.beat < 20000, stats: { ...stats, beat: undefined }, log: log.slice(0, 200) });
// After a restart the accounts may not be signed in yet: keep the switch on and try again until they are.
const boot = () => { if (!cfg.enabled) return; const again = () => { if (cfg.enabled && !start()) setTimeout(again, 15000); }; setTimeout(again, 6000); };

module.exports = { resetStats, isNoWorker, setAccountProvider, setConfig, status, boot, learnCodes};
