const $ = (id) => document.getElementById(id);
const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

/* ---------------- state ---------------- */
const DEFAULTS = { theme: 'auto', retries: 4, defViews: 100, defProcs: 20, notify: false };
let settings = { ...DEFAULTS, ...safeParse(localStorage.getItem('mv.settings')) };
let authMode = 'creds';
let selectedNovel = null;
let manualMode = false;
let sse = null;
let wasRunning = false;
let hostCores = 4;
let otpTimer = null;
let profile = null;
let currentTab = 'dashboard';

function safeParse(s) { try { return JSON.parse(s) || {}; } catch { return {}; } }
let prefsTimer = null;
function saveSettings() {
  localStorage.setItem('mv.settings', JSON.stringify(settings));
  clearTimeout(prefsTimer);
  prefsTimer = setTimeout(() => {
    fetch('/api/prefs', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ prefs: settings }) }).catch(() => {});
  }, 1200);
}
// Settings that follow your license to another computer (the theme stays per device).
async function syncPrefs() {
  try {
    const p = (await api('/api/prefs')).prefs;
    if (!p) return;
    for (const k of ['retries', 'defViews', 'defProcs', 'notify', 'followWorker']) if (p[k] !== undefined) settings[k] = p[k];
    localStorage.setItem('mv.settings', JSON.stringify(settings));
    $('retriesInput').value = settings.retries; $('retriesVal').textContent = settings.retries;
    $('defViews').value = settings.defViews; $('defProcs').value = settings.defProcs;
    $('viewsInput').value = settings.defViews; $('procsInput').value = settings.defProcs;
  } catch {}
}
const fmt = (n) => Number(n || 0).toLocaleString();
// Small icons from the icon pack, used in place of dots and text buttons.
const ico = (id) => `<svg class="ic" aria-hidden="true"><use href="/assets/icons.svg#i-${id}"/></svg>`;
function stIcon(state) {
  const el = document.createElement('span');
  const kind = /^(ok|done)$/.test(state) ? 'check' : state === 'failed' ? 'alert' : 'clock-ic';
  el.className = `st-ic ${kind === 'check' ? 'good' : kind === 'alert' ? 'bad' : ''} ${/^(running|working)$/.test(state) ? 'spin' : ''}`;
  el.innerHTML = ico(kind);
  return el;
}

let licenseBounce = false;
async function api(url, opts) {
  const res = await fetch(url, opts);
  const data = await res.json().catch(() => ({}));
  // The license was turned off or expired while the app was open: go back to the license screen.
  if ((res.status === 402 && data.license) || (res.status === 401 && data.auth)) {
    if (!licenseBounce) { licenseBounce = true; setTimeout(() => { licenseBounce = false; init(); }, 0); }
  }
  if (!res.ok) throw new Error(data.error || data.message || `HTTP ${res.status}`);
  return data;
}
const post = (url, body) => api(url, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body || {}) });

function showMsg(el, msg) {
  el.textContent = msg || '';
  el.classList.toggle('hidden', !msg);
}

function toast(msg, ms = 3200) {
  const t = document.createElement('div');
  t.className = 'toast';
  t.textContent = msg;
  $('toasts').appendChild(t);
  setTimeout(() => { t.classList.add('out'); setTimeout(() => t.remove(), 320); }, ms);
}

function initialOf(name) { return (name || '?').trim().charAt(0).toUpperCase() || '?'; }
function setAvatar(el, url, name) {
  el.textContent = '';
  if (url) {
    const img = document.createElement('img');
    img.alt = '';
    img.referrerPolicy = 'no-referrer';
    img.onerror = () => { el.textContent = initialOf(name); };
    img.src = url;
    el.appendChild(img);
  } else el.textContent = initialOf(name);
}

/* ---------------- segmented controls ---------------- */
function moveThumb(seg) {
  const thumb = seg.querySelector('.seg-thumb');
  const active = seg.querySelector('.seg.active');
  if (!thumb || !active || !active.offsetWidth) return;
  thumb.style.width = `${active.offsetWidth}px`;
  thumb.style.transform = `translateX(${active.offsetLeft - 2}px)`;
}
function refreshThumbs() { $$('.segmented').forEach(moveThumb); }
window.addEventListener('resize', refreshThumbs);

/* ---------------- theme ---------------- */
function applyTheme() {
  if (settings.theme === 'auto') delete document.documentElement.dataset.theme;
  else document.documentElement.dataset.theme = settings.theme;
  $$('#themeSeg .seg').forEach((b) => b.classList.toggle('active', b.dataset.theme === settings.theme));
  const dark = settings.theme === 'dark' || (settings.theme === 'auto' && matchMedia('(prefers-color-scheme: dark)').matches);
  const bar = dark ? '#0a0c0f' : '#f5f6f8';
  // replace the tag (some Android versions only re-read the bars when the tag is new) and paint the page the same colour behind the bars
  const old = $('themeColor'), tag = old.cloneNode();
  tag.content = bar; old.replaceWith(tag);
  document.documentElement.style.backgroundColor = bar;
  document.body.style.backgroundColor = bar;
  // the system bars (status and navigation) follow the app's theme, not only the phone's
  $('colorScheme').content = dark ? 'dark' : 'light';
  document.documentElement.style.colorScheme = dark ? 'dark' : 'light';
  requestAnimationFrame(() => moveThumb($('themeSeg')));
}

/* ---------------- icons ---------------- */
// Icons come from the reinhart-py/svg pack (assets/icons.svg): outline when idle, solid when active.
const ICONS = { dashboard: 'dashboard', follow: 'follow', likes: 'star', accounts: 'users', history: 'clock', settings: 'settings', search: 'search', grabber: 'package' };
$$('.ic-slot').forEach((el) => {
  const id = ICONS[el.dataset.ic] || 'dashboard';
  el.innerHTML =
    `<svg class="ico ico-line" aria-hidden="true"><use href="/assets/icons.svg#i-${id}-line"/></svg>` +
    `<svg class="ico ico-fill" aria-hidden="true"><use href="/assets/icons.svg#i-${id}-filled"/></svg>`;
});
const TITLES = { dashboard: 'Dashboard', follow: 'Follow', likes: 'Likes', accounts: 'Accounts', grabber: 'Grabber', history: 'History', settings: 'Settings', profile: 'Profile' };

function moveSideThumb() {
  const thumb = $('sideThumb');
  const active = document.querySelector('#sideNav .side-item.active');
  if (!thumb) return;
  if (!active || !active.offsetHeight) { thumb.style.opacity = '0'; return; }
  thumb.style.height = `${active.offsetHeight}px`;
  thumb.style.transform = `translateY(${active.offsetTop}px)`;
  thumb.style.opacity = '1';
}
window.addEventListener('resize', moveSideThumb);

/* ---------------- micro-interactions ---------------- */
// Count numbers up or down instead of snapping.
const numTween = new WeakMap();
function setNum(el, value) {
  const to = Number(value) || 0;
  const from = Number(el.dataset.n ?? '0') || 0;
  if (from === to && el.dataset.n !== undefined) return;
  el.dataset.n = String(to);
  cancelAnimationFrame(numTween.get(el));
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches || Math.abs(to - from) < 2) {
    el.textContent = fmt(to);
    return;
  }
  const t0 = performance.now();
  const dur = 420;
  const step = (now) => {
    const k = Math.min(1, (now - t0) / dur);
    const e = 1 - Math.pow(1 - k, 3);
    el.textContent = fmt(Math.round(from + (to - from) * e));
    if (k < 1) numTween.set(el, requestAnimationFrame(step));
  };
  numTween.set(el, requestAnimationFrame(step));
}

// Material-style touch ripple on buttons, rows and nav items.
document.addEventListener('pointerdown', (e) => {
  const host = e.target.closest('.btn, .bar-pill, .side-item, .link-row, .result-item, .preset, .h-item, .seg');
  if (!host || host.disabled) return;
  host.classList.add('rip-host');
  const r = host.getBoundingClientRect();
  const size = Math.max(r.width, r.height) * 2;
  const dot = document.createElement('span');
  dot.className = 'ripple';
  dot.style.cssText = `width:${size}px;height:${size}px;left:${e.clientX - r.left - size / 2}px;top:${e.clientY - r.top - size / 2}px`;
  host.appendChild(dot);
  setTimeout(() => dot.parentNode && dot.parentNode.removeChild(dot), 650);
}, { passive: true });

function skeletons(list, n = 4) {
  list.innerHTML = '';
  for (let i = 0; i < n; i++) { const d = document.createElement('div'); d.className = 'skel'; list.appendChild(d); }
}

// Top bar gains a shadow once the page scrolls (phones).
window.addEventListener('scroll', () => {
  const nav = document.querySelector('.app-main > .nav');
  if (nav) nav.classList.toggle('scrolled', window.scrollY > 4);
}, { passive: true });

// Ctrl/Cmd+K jumps to the search box of the current page.
function focusSearch() {
  const tab = currentTab === 'likes' ? 'likes' : 'dashboard';
  if (currentTab !== tab) showTab(tab);
  setTimeout(() => $(tab === 'likes' ? 'likeSearchInput' : 'searchInput').focus(), 60);
}
document.addEventListener('keydown', (e) => {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k' && !$('appView').classList.contains('hidden')) {
    e.preventDefault();
    focusSearch();
  }
});
$('sideSearch').onclick = focusSearch;

// Floating action dock: appears once a book is picked.
function updateDock() {
  const dock = $('dock');
  let show = false;
  if (currentTab === 'dashboard' && selectedNovel && !$('startBtn').classList.contains('hidden')) {
    show = true;
    $('dockTitle').textContent = selectedNovel.title;
    $('dockSub').textContent = `${fmt(selectedNovel.watch)} views · ${selectedNovel.episodes} eps`;
    $('dockBtn').textContent = 'Start';
    dock.dataset.for = 'dashboard';
  } else if (currentTab === 'likes' && likeNovel && !$('likeStart').classList.contains('hidden')) {
    const n = acctData ? acctData.active : 0;
    show = n > 0;
    $('dockTitle').textContent = likeNovel.title;
    $('dockSub').textContent = `${fmt(n)} worker${n === 1 ? '' : 's'} · ${likeMode === 'first' ? 'first page' : 'all pages'}`;
    $('dockBtn').textContent = 'Like now';
    dock.dataset.for = 'likes';
  }
  dock.classList.toggle('show', show);
}
$('dockBtn').onclick = () => (($('dock').dataset.for === 'likes') ? $('likeStart') : $('startBtn')).click();
setInterval(updateDock, 600);

/* ---------------- tabs ---------------- */
let licLocked = false;
function showTab(name) {
  if (!['dashboard', 'likes', 'follow', 'accounts', 'grabber', 'history', 'settings', 'profile'].includes(name)) name = 'dashboard';
  if (licLocked && name !== 'settings') { toast('Add a valid license in Settings first.'); name = 'settings'; }
  currentTab = name;
  $$('.pane').forEach((p) => p.classList.toggle('hidden', p.id !== `tab-${name}`));
  $$('.side-item, .bar-item').forEach((b) => b.classList.toggle('active', b.dataset.tab === name));
  $('barTitle').textContent = TITLES[name] || 'Dashboard';
  document.body.classList.toggle('no-head', name === 'follow' || name === 'profile');
  moveSideThumb();
  updateDock();
  if (location.hash !== `#${name}`) history.replaceState(null, '', `#${name}`);
  window.scrollTo({ top: 0 });
  if (name === 'accounts') { loadAccounts(); loadCreateInfo(); requestAnimationFrame(refreshThumbs); }
  if (name === 'likes') { loadAccounts(); pollLikes(); requestAnimationFrame(refreshThumbs); }
  if (name === 'follow' && window.loadFollow) window.loadFollow();
  if (name === 'history') loadHistory();
  if (name === 'grabber') loadGrabber();
  if (name === 'profile') { loadProfile(); loadHistory(); if (window.loadProfileMain) window.loadProfileMain(); }
  if (name === 'settings') { fillFollowWorkers(); loadProxy(); loadSettingsExtra(); requestAnimationFrame(refreshThumbs); }
}
$$('[data-tab]').forEach((b) => (b.onclick = () => showTab(b.dataset.tab)));
$$('[data-go]').forEach((b) => (b.onclick = (e) => { e.preventDefault(); showTab(b.dataset.go); }));

/* ---------------- auth ---------------- */
function setAuthMode(mode) {
  authMode = mode;
  ['Creds', 'Register', 'Token'].forEach((m) => $(`mode${m}`).classList.toggle('active', m.toLowerCase() === mode));
  $('credsFields').classList.toggle('hidden', mode !== 'creds');
  $('registerFields').classList.toggle('hidden', mode !== 'register');
  $('tokenFields').classList.toggle('hidden', mode !== 'token');
  $('authTitle').textContent = mode === 'register' ? 'Create account' : 'Welcome back';
  $('authSubtitle').textContent = mode === 'register'
    ? 'Verify your email and you are in.'
    : mode === 'token' ? 'Paste an access token to continue.' : 'Sign in with your MangaToon account.';
  $('loginBtn').textContent = mode === 'register' ? 'Create account' : 'Continue';
  showMsg($('authError'), '');
  showMsg($('authInfo'), '');
  moveThumb($('modeCreds').parentElement);
}
$('modeCreds').onclick = () => setAuthMode('creds');
$('modeRegister').onclick = () => setAuthMode('register');
$('modeToken').onclick = () => setAuthMode('token');

// Every eye button: show or hide the value in its input. Text buttons ("Show") and icon buttons both work.
function setEye(b, show) {
  if (b.classList.contains('eye-ic')) b.firstElementChild.firstElementChild.setAttribute('href', `/assets/icons.svg#i-eye${show ? '-off' : ''}`);
  else b.textContent = show ? 'Hide' : 'Show';
  b.setAttribute('aria-label', show ? 'Hide' : 'Show');
}
$$('[data-eye]').forEach((b) => {
  b.onclick = () => {
    const inp = $(b.dataset.eye);
    const show = inp.type === 'password';
    inp.type = show ? 'text' : 'password';
    setEye(b, show);
  };
});

function startOtpCooldown(seconds) {
  clearInterval(otpTimer);
  let left = seconds;
  const btn = $('sendOtpBtn');
  btn.disabled = true;
  btn.textContent = `${left}s`;
  otpTimer = setInterval(() => {
    if (--left <= 0) {
      clearInterval(otpTimer);
      btn.disabled = false;
      btn.textContent = 'Send code';
    } else btn.textContent = `${left}s`;
  }, 1000);
}

$('sendOtpBtn').onclick = async () => {
  showMsg($('authError'), '');
  showMsg($('authInfo'), '');
  const email = $('regEmailInput').value.trim();
  if (!email.includes('@')) return showMsg($('authError'), 'Enter a valid email first.');
  const btn = $('sendOtpBtn');
  btn.disabled = true;
  btn.textContent = '…';
  try {
    await post('/api/register/send-code', { email });
    showMsg($('authInfo'), `Code sent to ${email}.`);
    startOtpCooldown(60);
  } catch (err) {
    btn.disabled = false;
    btn.textContent = 'Send code';
    showMsg($('authError'), err.message);
  }
};

$('loginForm').onsubmit = async (e) => {
  e.preventDefault();
  showMsg($('authError'), '');
  showMsg($('authInfo'), '');
  const btn = $('loginBtn');
  const label = btn.textContent;
  btn.disabled = true;
  btn.textContent = 'Please wait…';
  try {
    if (authMode === 'register') {
      const email = $('regEmailInput').value.trim();
      const code = $('regCodeInput').value.trim();
      const password = $('regPasswordInput').value;
      if (!email || !code || !password) throw new Error('Enter your email, code and a password.');
      await post('/api/register', { email, code, password });
    } else if (authMode === 'token') {
      const token = $('tokenInput').value.trim();
      if (!token) throw new Error('Paste your access token.');
      await post('/api/login', { token });
    } else {
      const email = $('emailInput').value.trim();
      const password = $('passwordInput').value;
      if (!email || !password) throw new Error('Enter your email and password.');
      await post('/api/login', { email, password });
    }
    await init();
  } catch (err) {
    showMsg($('authError'), err.message);
  } finally {
    btn.disabled = false;
    btn.textContent = label;
  }
};

async function doSignOut() {
  await post('/api/logout');
  if (sse) sse.close();
  selectedNovel = null;
  profile = null;
  renderSelected();
  await init();
}

/* ---------------- profile / history ---------------- */
function setSideUser(name, mail, avatar) {
  $('sideName').textContent = name || '-';
  $('sideMail').textContent = mail || '';
  setAvatar($('sideAvatar'), avatar, name);
}

async function loadProfile() {
  try {
    profile = await api('/api/profile');
  } catch { return; }
  const name = profile.nickname || profile.email || 'Account';
  $('profName').textContent = name;
  $('profEmail').textContent = profile.email || '-';
  $('profUid').textContent = profile.uid || '-';
  $('profToken').textContent = profile.tokenMasked || '-';
  $('profPoints').textContent = fmt(profile.points);
  if (profile.uid) api('/api/people/user?id=' + encodeURIComponent(profile.uid)).then((i) => { $('profFollowers').textContent = fmt(i.followers); $('profFollowing').textContent = fmt(i.following); }).catch(() => {});
  $('profStatus').textContent = profile.stale ? 'Signed in (offline data)' : 'Signed in';
  setAvatar($('profAvatar'), profile.avatar, name);
  setAvatar($('navAvatar'), profile.avatar, name);
  setSideUser(name, profile.email, profile.avatar);
}
let tokenShown = false;
$('profTokenEye').onclick = async () => {
  tokenShown = !tokenShown;
  setEye($('profTokenEye'), tokenShown);
  if (!tokenShown) { loadProfile(); return; }
  try { $('profToken').textContent = (await api('/api/session/token')).token || '-'; } catch (e) { toast(e.message); }
};
$('refreshProfile').onclick = async () => { await loadProfile(); toast('Refreshed'); };

/* ---- bottom sheets: a panel slides up, closes with a swipe down or a tap outside ---- */
let sheetNode = null, sheetHome = null;
function openSheet(node, title) {
  closeSheet();
  sheetNode = node; sheetHome = node.parentNode;
  $('sheetTitle').textContent = title || node.dataset.title || '';
  $('sheetBody').appendChild(node);
  $('sheetRoot').classList.remove('hidden');
  $('sheet').scrollTop = 0;
}
window.closeSheet = closeSheet;
function closeSheet() {
  if (sheetNode && sheetHome) sheetHome.appendChild(sheetNode);
  sheetNode = null; sheetHome = null;
  $('sheetRoot').classList.add('hidden');
  $('sheetBody').innerHTML = '';
}
$('sheetDim').onclick = closeSheet;
document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && !$('sheetRoot').classList.contains('hidden')) closeSheet(); });
(function swipe() {
  const g = $('sheetGrab'), sh = $('sheet'); let y0 = null;
  g.addEventListener('pointerdown', (e) => { y0 = e.clientY; g.setPointerCapture(e.pointerId); sh.style.transition = 'none'; });
  g.addEventListener('pointermove', (e) => { if (y0 !== null) sh.style.transform = `translateY(${Math.max(0, e.clientY - y0)}px)`; });
  const end = (e) => { if (y0 === null) return; const d = e.clientY - y0; y0 = null; sh.style.transition = ''; sh.style.transform = ''; if (d > 90) closeSheet(); };
  g.addEventListener('pointerup', end); g.addEventListener('pointercancel', end);
})();
$('pfOpenMain').onclick = () => openSheet($('shMain'));
$('pfOpenSession').onclick = () => openSheet($('shSession'));
$('logoutBtn').onclick = () => {
  const box = document.createElement('div'); box.dataset.title = 'Sign out?';
  box.innerHTML = '<div class="actions"><button class="btn danger block" type="button" id="soYes">Sign out</button><button class="btn block" type="button" id="soNo">Cancel</button></div>';
  openSheet(box);
  box.querySelector('#soNo').onclick = closeSheet;
  box.querySelector('#soYes').onclick = () => { closeSheet(); doSignOut(); };
};

let historyItems = [];
let historyBook = null;
function bookKey(h) { return h.novelId || (h.title ? 't:' + h.title : 'e:' + h.episodeId); }
function mkCover(h) {
  if (h.cover) { const img = document.createElement('img'); img.alt = ''; img.loading = 'lazy'; img.referrerPolicy = 'no-referrer'; img.src = h.cover; return img; }
  const ph = document.createElement('div'); ph.className = 'h-ph'; return ph;
}
function when(t) { return new Date(t).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }); }
function renderHistory() {
  const list = $('historyList');
  list.innerHTML = '';
  const detail = historyBook !== null;
  $('historyBack').classList.toggle('hidden', !detail);
  $('clearHistory').classList.toggle('hidden', detail || historyItems.length === 0);
  $('historyEmpty').classList.toggle('hidden', detail || historyItems.length > 0);
  if (detail) {
    const runs = historyItems.filter((h) => bookKey(h) === historyBook);
    const first = runs[0];
    $('historyTitle').textContent = (first && (first.title || `Episode ${first.episodeId}`)) || 'History';
    for (const h of runs) {
      const row = document.createElement('div'); row.className = 'h-item';
      const tag = document.createElement('span'); tag.className = 'h-tag ' + (h.kind === 'like' ? 'like' : 'view'); tag.textContent = h.kind === 'like' ? 'Likes' : 'Views';
      const main = document.createElement('div'); main.className = 'h-main';
      const t = document.createElement('div'); t.className = 'sel-title'; t.textContent = when(h.at);
      const m = document.createElement('div'); m.className = 'h-meta';
      m.textContent = h.kind === 'like'
        ? `${fmt(h.accounts || 0)} accounts · ${fmt(h.pages || 0)} page${h.pages === 1 ? '' : 's'} · ${((h.elapsedMs || 0) / 1000).toFixed(1)}s`
        : `${((h.elapsedMs || 0) / 1000).toFixed(1)}s · ${h.rate}/s`;
      main.append(t, m);
      const res = document.createElement('div'); res.className = 'h-res';
      const s1 = document.createElement('strong'); s1.textContent = `${fmt(h.ok)} / ${fmt(h.total)}`;
      const s2 = document.createElement('span');
      s2.textContent = h.fail ? `${fmt(h.fail)} failed` : (h.kind === 'like' && h.already ? `${fmt(h.already)} were already liked` : 'All delivered');
      if (h.fail) s2.className = 'bad';
      res.append(s1, s2);
      row.append(tag, main, res);
      list.appendChild(row);
    }
    return;
  }
  $('historyTitle').textContent = 'History';
  const books = new Map();
  for (const h of historyItems) {
    const k = bookKey(h);
    let b = books.get(k);
    if (!b) { b = { key: k, first: h, views: 0, likes: 0, runs: 0 }; books.set(k, b); }
    b.runs++;
    if (!b.first.cover && h.cover) b.first = { ...b.first, cover: h.cover };
    if (h.kind === 'like') b.likes += h.ok || 0; else b.views += h.ok || 0;
  }
  for (const b of books.values()) {
    const h = b.first;
    const row = document.createElement('button'); row.type = 'button'; row.className = 'h-item h-book';
    const main = document.createElement('div'); main.className = 'h-main';
    const t = document.createElement('div'); t.className = 'sel-title'; t.textContent = h.title || `Episode ${h.episodeId}`;
    const m = document.createElement('div'); m.className = 'h-meta'; m.textContent = `${b.runs} run${b.runs === 1 ? '' : 's'} · last ${when(h.at)}`;
    main.append(t, m);
    const res = document.createElement('div'); res.className = 'h-res';
    const s1 = document.createElement('strong'); s1.textContent = `${fmt(b.views)} views`;
    const s2 = document.createElement('span'); s2.textContent = `${fmt(b.likes)} likes`;
    res.append(s1, s2);
    row.append(mkCover(h), main, res);
    row.onclick = () => { historyBook = b.key; renderHistory(); };
    list.appendChild(row);
  }
}
async function loadHistory() {
  try { historyItems = (await api('/api/history')).items || []; } catch { return; }
  if (historyBook !== null && !historyItems.some((h) => bookKey(h) === historyBook)) historyBook = null;
  renderHistory();
}
$('historyBack').onclick = () => { historyBook = null; renderHistory(); };
$('clearHistory').onclick = async () => {
  if (!confirm('Clear all run history?')) return;
  await post('/api/history/clear');
  loadHistory();
};

/* ---------------- settings ---------------- */
function bindSettings() {
  $$('#themeSeg .seg').forEach((b) => (b.onclick = () => { settings.theme = b.dataset.theme; saveSettings(); applyTheme(); }));
  const r = $('retriesInput');
  r.value = settings.retries;
  $('retriesVal').textContent = settings.retries;
  r.oninput = () => { settings.retries = Number(r.value); $('retriesVal').textContent = r.value; saveSettings(); };
  $('defViews').value = settings.defViews;
  $('defProcs').value = settings.defProcs;
  $('defViews').onchange = () => { settings.defViews = Math.max(1, Math.floor(Number($('defViews').value) || 100)); $('defViews').value = settings.defViews; saveSettings(); };
  $('defProcs').onchange = () => { settings.defProcs = Math.max(1, Math.floor(Number($('defProcs').value) || 20)); $('defProcs').value = settings.defProcs; saveSettings(); };
  $('optNotify').checked = settings.notify;
  $('optNotify').onchange = async () => {
    settings.notify = $('optNotify').checked;
    if (settings.notify && 'Notification' in window && Notification.permission === 'default') {
      const p = await Notification.requestPermission();
      if (p !== 'granted') toast('Notifications blocked - you will still get an in-app alert.');
    }
    saveSettings();
  };
  $('viewsInput').value = settings.defViews;
  $('procsInput').value = settings.defProcs;
}

/* ---------------- proxies ---------------- */
let proxyMode = 'failover';
function setProxyMode(m) {
  proxyMode = m === 'rotate' ? 'rotate' : 'failover';
  $$('#proxyModeSeg .seg').forEach((b) => b.classList.toggle('active', b.dataset.pmode === proxyMode));
  requestAnimationFrame(() => moveThumb($('proxyModeSeg')));
}
$$('#proxyModeSeg .seg').forEach((b) => (b.onclick = () => setProxyMode(b.dataset.pmode)));

async function loadProxy() {
  let c;
  try { c = await api('/api/proxy'); } catch { return; }
  $('proxyEnabled').checked = c.enabled;
  $('proxyFallback').checked = c.fallbackDirect;
  $('proxyCount').textContent = c.count;
  $('proxyList').value = (c.proxies || []).join('\n');
  setProxyMode(c.mode);
  loadFetchStatus();
}

async function saveProxy(silent) {
  const body = {
    enabled: $('proxyEnabled').checked,
    mode: proxyMode,
    fallbackDirect: $('proxyFallback').checked,
    text: $('proxyList').value
  };
  const r = await post('/api/proxy', body);
  $('proxyCount').textContent = r.count;
  $('proxyList').value = (r.proxies || []).join('\n');
  if (!silent) {
    let msg = `Saved ${r.count} prox${r.count === 1 ? 'y' : 'ies'}`;
    if (r.invalid) msg += ` · ${r.invalid} line${r.invalid === 1 ? '' : 's'} skipped`;
    toast(msg);
  }
  return r;
}
$('proxySave').onclick = async () => {
  const btn = $('proxySave');
  btn.disabled = true;
  try { await saveProxy(false); } catch (err) { toast(err.message); } finally { btn.disabled = false; }
};
// Persist quietly when the toggles flip so a run picks them up without a Save tap.
$('proxyEnabled').onchange = () => saveProxy(true).catch(() => {});
$('proxyFallback').onchange = () => saveProxy(true).catch(() => {});

function renderProxyResults(results) {
  const box = $('proxyResults');
  box.innerHTML = '';
  box.classList.toggle('hidden', !results.length);
  for (const r of results) {
    const row = document.createElement('div');
    row.className = 'proxy-res ' + (r.ok ? 'up' : 'down');
    const dot = document.createElement('span'); dot.className = 'pr-dot';
    const name = document.createElement('span'); name.className = 'pr-name'; name.textContent = r.proxy;
    const info = document.createElement('span'); info.className = 'pr-info';
    info.textContent = r.ok ? `${r.passed ? r.passed + '/3 · ' : ''}${r.proto || 'ok'} · ${r.ms}ms` : (r.error || 'failed');
    row.append(dot, name, info);
    box.appendChild(row);
  }
}
$('proxyTest').onclick = async () => {
  const btn = $('proxyTest');
  const label = btn.textContent;
  btn.disabled = true;
  btn.textContent = 'Testing…';
  $('proxyResults').classList.add('hidden');
  try {
    // Test exactly what is in the box right now, saved or not.
    const r = await post('/api/proxy/test', { text: $('proxyList').value });
    renderProxyResults(r.results || []);
    if (!r.results || !r.results.length) toast('Add some proxies first.');
    else {
      const up = r.results.filter((x) => x.ok).length;
      toast(`${up} of ${r.results.length} working`);
    }
  } catch (err) { toast(err.message); } finally {
    btn.disabled = false;
    btn.textContent = label;
  }
};

function showCleanBar(j) {
  const box = $('proxyProg');
  box.classList.remove('hidden');
  const pct = j.total ? Math.round((j.done / j.total) * 100) : 0;
  box.querySelector('.pp-fill').style.width = pct + '%';
  const t = (s) => (s >= 60 ? Math.floor(s / 60) + 'm ' + (s % 60) + 's' : s + 's');
  box.querySelector('.pp-text').textContent = `${j.done} of ${j.total} tested · ${pct}% · ${t(j.elapsedSec || 0)} so far` + (j.running && j.etaSec ? ` · about ${t(j.etaSec)} left` : '');
}
function finishClean(r) {
  renderProxyResults((r.results || []).map((x) => ({ ...x, error: x.ok ? '' : x.error })));
  if (!r.results || !r.results.length) toast('Add some proxies first.');
  else if (r.none) toast('None worked, so nothing was removed. Check your internet and try again.', 5000);
  else {
    $('proxyList').value = (r.proxies || []).join('\n');
    $('proxyCount').textContent = r.count;
    toast(`Kept ${r.kept}, removed ${r.removed}`);
  }
}
let cleaning = false;
$('proxyClean').onclick = async () => {
  const btn = $('proxyClean');
  if (cleaning) { btn.disabled = true; btn.textContent = 'Stopping…'; await post('/api/proxy/clean/stop').catch(() => {}); return; }
  const label = btn.textContent;
  cleaning = true;
  btn.textContent = 'Stop';
  $('proxyResults').classList.add('hidden');
  try {
    const st = await post('/api/proxy/clean', { text: $('proxyList').value });
    if (!st.started) { finishClean(st.result || {}); return; }
    let j;
    do {
      await new Promise((ok) => setTimeout(ok, 700));
      j = await api('/api/proxy/clean/status');
      showCleanBar(j);
    } while (j.running);
    if (j.error) throw new Error(j.error);
    if (j.result && j.result.stopped) toast('Stopped. Your list was not changed.');
    else finishClean(j.result || {});
  } catch (err) { toast(err.message); } finally {
    cleaning = false;
    $('proxyProg').classList.add('hidden');
    btn.disabled = false;
    btn.textContent = label;
  }
};

/* ---- auto-fetch free proxies ---- */
function showFetchStatus(s) {
  if (!s) return;
  if ($('proxyAutoFetch')) $('proxyAutoFetch').checked = !!s.auto;
  if ($('proxyFetchInterval') && s.intervalMin) $('proxyFetchInterval').value = String(s.intervalMin);
  const el = $('proxyFetchStatus'); if (!el) return;
  if (s.running) { el.textContent = `Testing ${s.done}/${s.total}…`; return; }
  if (s.lastRun) {
    const mins = Math.max(0, Math.round((Date.now() - s.lastRun) / 60000));
    el.textContent = `Last run ${mins === 0 ? 'just now' : mins + ' min ago'} · added ${s.lastAdded} (found ${s.lastFound})` + (s.error ? ' · ' + s.error : '');
  } else el.textContent = s.error || '';
}
async function loadFetchStatus() { try { showFetchStatus(await api('/api/proxy/fetch/status')); } catch {} }
let fetchPoll = null;
function pollFetch() {
  if (fetchPoll) clearInterval(fetchPoll);
  fetchPoll = setInterval(async () => {
    let s; try { s = await api('/api/proxy/fetch/status'); } catch { return; }
    showFetchStatus(s);
    if (!s.running) { clearInterval(fetchPoll); fetchPoll = null; loadProxy().catch(() => {}); }
  }, 1500);
}
if ($('proxyAutoFetch')) $('proxyAutoFetch').onchange = async () => {
  try { await post('/api/proxy/fetch/auto', { on: $('proxyAutoFetch').checked, intervalMin: Number($('proxyFetchInterval').value) }); toast($('proxyAutoFetch').checked ? 'Auto-fetch on' : 'Auto-fetch off'); }
  catch (err) { toast(err.message); }
};
if ($('proxyFetchInterval')) $('proxyFetchInterval').onchange = async () => {
  if (!$('proxyAutoFetch').checked) return;
  try { await post('/api/proxy/fetch/auto', { on: true, intervalMin: Number($('proxyFetchInterval').value) }); } catch {}
};
if ($('proxyFetchNow')) $('proxyFetchNow').onclick = async () => {
  const btn = $('proxyFetchNow'); btn.disabled = true; const label = btn.textContent; btn.textContent = 'Fetching…';
  try { await post('/api/proxy/fetch', {}); pollFetch(); }
  catch (err) { toast(err.message); } finally { setTimeout(() => { btn.disabled = false; btn.textContent = label; }, 1500); }
};

/* ---------------- target / search ---------------- */
function makeCover(url, w) {
  if (!url) return null;
  const img = document.createElement('img');
  img.alt = '';
  img.loading = 'lazy';
  img.referrerPolicy = 'no-referrer';
  img.src = url;
  return img;
}

function renderSelected() {
  const box = $('selectedCard');
  box.innerHTML = '';
  if (!selectedNovel) return box.classList.add('hidden');
  box.classList.remove('hidden');
  const cover = makeCover(selectedNovel.cover);
  if (cover) box.appendChild(cover);
  const meta = document.createElement('div');
  meta.className = 'sel-meta';
  const t = document.createElement('div'); t.className = 'sel-title'; t.textContent = selectedNovel.title;
  const s = document.createElement('div'); s.className = 'sel-sub';
  s.textContent = `${fmt(selectedNovel.watch)} views · ${selectedNovel.episodes} eps · ep ${selectedNovel.firstEpisodeId}`;
  meta.append(t, s);
  const btn = document.createElement('button');
  btn.className = 'btn ghost sm'; btn.type = 'button'; btn.textContent = 'Refresh';
  btn.onclick = () => refreshNovelDetail(selectedNovel.id, true);
  box.append(meta, btn);
}

async function refreshNovelDetail(id, manual) {
  if (!id) return;
  try {
    const { item } = await api(`/api/detail?id=${encodeURIComponent(id)}`);
    if (item && selectedNovel && selectedNovel.id === item.id) {
      selectedNovel = { ...selectedNovel, ...item };
      renderSelected();
      if (manual) toast('Updated');
    }
  } catch (err) { if (manual) toast(err.message); }
}

let lastResults = [];
function renderResults(items, fresh) {
  lastResults = items;
  const list = $('resultsList');
  list.classList.toggle('fresh', Boolean(fresh));
  const empty = $('resultsEmpty');
  list.innerHTML = '';
  empty.classList.toggle('hidden', items.length > 0);
  if (!items.length) { empty.textContent = 'No books found.'; return; }
  for (const item of items) {
    const row = document.createElement('div');
    row.className = 'result-item' + (selectedNovel?.id === item.id ? ' active' : '');
    row.style.setProperty('--i', String(list.children.length));
    const cover = makeCover(item.cover);
    if (cover) row.appendChild(cover);
    const meta = document.createElement('div');
    meta.className = 'sel-meta';
    const t = document.createElement('div'); t.className = 'sel-title'; t.textContent = item.title;
    const s = document.createElement('div'); s.className = 'sel-sub';
    s.textContent = `${item.author || 'Unknown'} · ${fmt(item.watch)} views · ${item.episodes} eps`;
    meta.append(t, s);
    row.appendChild(meta);
    row.onclick = () => {
      selectedNovel = item;
      manualMode = false;
      $('manualBox').classList.add('hidden');
      $('manualToggle').textContent = 'Use episode ID';
      renderSelected();
      renderResults(lastResults);
      if (window.innerWidth < 860) $('selectedCard').scrollIntoView({ behavior: 'smooth', block: 'center' });
    };
    list.appendChild(row);
  }
}

$('manualToggle').onclick = () => {
  manualMode = !manualMode;
  $('manualBox').classList.toggle('hidden', !manualMode);
  $('manualToggle').textContent = manualMode ? 'Search instead' : 'Use episode ID';
  if (manualMode) $('manualEpisodeInput').focus();
};

$('searchForm').onsubmit = async (e) => {
  e.preventDefault();
  const q = $('searchInput').value.trim();
  if (!q) return;
  $('searchInput').blur();
  skeletons($('resultsList'));
  $('resultsEmpty').classList.add('hidden');
  try {
    renderResults((await api(`/api/search?q=${encodeURIComponent(q)}`)).items, true);
  } catch (err) {
    $('resultsEmpty').textContent = err.message;
  }
};

/* ---------------- run config ---------------- */
function updateSplitPreview() {
  const v = Math.max(1, Math.floor(Number($('viewsInput').value) || 0));
  const p = Math.max(1, Math.min(v, Math.floor(Number($('procsInput').value) || 1)));
  const os = Math.max(1, Math.min(hostCores, p));
  const per = Math.ceil(v / p);
  $('splitBadge').textContent = `${p} lanes · ${os} procs · ~${per}/lane`;
  $$('.preset').forEach((b) => b.classList.toggle('active', Number(b.dataset.v) === v && Number(b.dataset.p) === Number($('procsInput').value)));
}
$('viewsInput').oninput = updateSplitPreview;
$('procsInput').oninput = updateSplitPreview;
$$('.preset').forEach((btn) => {
  btn.onclick = () => { $('viewsInput').value = btn.dataset.v; $('procsInput').value = btn.dataset.p; updateSplitPreview(); };
});

$('startBtn').onclick = async () => {
  showMsg($('runError'), '');
  const ep = manualMode ? $('manualEpisodeInput').value.trim() : (selectedNovel?.firstEpisodeId || $('manualEpisodeInput').value.trim());
  const totalViews = Math.floor(Number($('viewsInput').value));
  const processes = Math.floor(Number($('procsInput').value));
  if (!ep) return showMsg($('runError'), 'Select a book or enter an episode ID.');
  if (!(totalViews >= 1)) return showMsg($('runError'), 'Enter at least 1 view.');
  if (!(processes >= 1)) return showMsg($('runError'), 'Concurrency must be at least 1.');
  const btn = $('startBtn');
  btn.disabled = true;
  btn.textContent = 'Checking…';
  try {
    await post('/api/start', { episodeId: ep, totalViews, processes, retries: settings.retries, novel: selectedNovel });
  } catch (err) {
    showMsg($('runError'), err.message);
  } finally {
    btn.textContent = 'Start';
    btn.disabled = false;
  }
};
$('stopBtn').onclick = () => post('/api/stop');

/* ---------------- live state ---------------- */
function renderWorkers(s) {
  const wrap = $('workersWrap');
  const grid = $('workersGrid');
  if (!s.workers || !s.workers.length) { wrap.classList.add('hidden'); grid.innerHTML = ''; return; }
  wrap.classList.remove('hidden');
  $('workersTitle').textContent = `${s.osProcesses} processes · ${s.processes} lanes`;
  if (grid.children.length !== s.workers.length) {
    grid.innerHTML = '';
    for (let i = 0; i < s.workers.length; i++) {
      const chip = document.createElement('div');
      chip.className = 'worker-chip';
      chip.innerHTML = '<div class="worker-row"><span class="w-id"></span><span class="w-count"></span></div><div class="worker-bar"><div class="worker-fill"></div></div>';
      grid.appendChild(chip);
    }
  }
  s.workers.forEach((w, i) => {
    const chip = grid.children[i];
    chip.querySelector('.w-id').textContent = `P${w.id}`;
    chip.querySelector('.w-count').textContent = `${w.done}/${w.target}`;
    chip.querySelector('.worker-fill').style.width = `${w.target ? Math.round((w.done / w.target) * 100) : 0}%`;
  });
}

const CIRC = 2 * Math.PI * 52;
function renderState(s) {
  if (s.cores && s.cores !== hostCores) { hostCores = s.cores; updateSplitPreview(); }
  const pct = s.total ? Math.min(100, Math.floor((s.done / s.total) * 100)) : 0;
  $('progressPct').textContent = `${pct}%`;
  $('progressText').textContent = `${fmt(s.done)} / ${fmt(s.total)}`;
  $('ringFill').style.strokeDashoffset = String(CIRC * (1 - pct / 100));
  setNum($('mOk'), s.ok);
  setNum($('mFail'), s.fail);
  $('mRate').textContent = `${s.rate}/s`;
  $('mTime').textContent = `${(s.elapsedMs / 1000).toFixed(1)}s`;

  const badge = $('statusBadge');
  badge.textContent = s.running ? 'Running' : (s.done ? 'Done' : 'Idle');
  badge.classList.toggle('live', s.running);

  $('startBtn').classList.toggle('hidden', s.running);
  $('stopBtn').classList.toggle('hidden', !s.running);

  if (s.blocked && !renderState.warned) { renderState.warned = true; toast('MangaToon restricted this account - run stopped.', 7000); }
  if (s.running && !s.blocked) renderState.warned = false;
  const rn = $('retryNote');
  rn.classList.toggle('hidden', !s.retried);
  if (s.retried) rn.textContent = `${fmt(s.retried)} views recovered after automatic retry`;

  const pn = $('proxyNote');
  pn.classList.toggle('hidden', !s.proxies);
  if (s.proxies) {
    const mode = s.proxyMode === 'rotate' ? 'Rotating' : 'Failover';
    const sw = s.proxySwitches ? ` · ${fmt(s.proxySwitches)} switch${s.proxySwitches === 1 ? '' : 'es'}` : '';
    $('proxyNoteText').textContent = `${mode} across ${s.proxies} prox${s.proxies === 1 ? 'y' : 'ies'}${sw}`;
  }

  renderWorkers(s);

  if (s.running) document.title = `${pct}% · LIWOO`;
  if (wasRunning && !s.running) {
    document.title = 'LIWOO';
    const msg = s.fail ? `Finished: ${fmt(s.ok)} delivered, ${fmt(s.fail)} failed` : `Finished: all ${fmt(s.ok)} views delivered`;
    toast(msg, 5000);
    if (settings.notify && 'Notification' in window && Notification.permission === 'granted' && document.hidden) {
      new Notification('LIWOO', { body: msg, icon: '/assets/logo-192.png' });
    }
    if (selectedNovel?.id) refreshNovelDetail(selectedNovel.id);
    loadHistory();
  }
  wasRunning = s.running;
}

function connectEvents() {
  if (sse) sse.close();
  sse = new EventSource('/api/events');
  sse.onmessage = (ev) => { try { renderState(JSON.parse(ev.data)); } catch {} };
}

/* ---------------- init ---------------- */
function renderLicense(l) {
  $('licStatus').textContent = l.valid ? (l.offline ? 'Valid (offline)' : 'Valid') : 'Not active';
  $('licStatus').className = l.valid ? 'ok-text' : 'danger-text';
  $('licOwner').textContent = l.owner || '-';
  $('licPlan').textContent = l.valid ? (l.type === 'timer' ? 'Timed' : 'Standard') : '-';
  $('licExp').textContent = l.valid ? (l.expiresAt ? new Date(l.expiresAt).toLocaleDateString() : 'Lifetime') : '-';
  $('licDev').textContent = l.device || '-';
}

function showLogin(state) {
  $('dbView').classList.add('hidden');
  if (state.needsDb) {
    $('appView').classList.add('hidden'); $('authView').classList.add('hidden'); $('loginView').classList.add('hidden');
    $('dbView').classList.remove('hidden');
    if (!state.canSetup) showMsg($('dbMsg'), 'Do this on the computer that runs the app.');
    return;
  }
  $('appView').classList.add('hidden');
  $('authView').classList.add('hidden');
  $('loginView').classList.remove('hidden');
  const setup = state.setup;
  $('lgTitle').textContent = setup ? 'Create your login' : 'Sign in';
  { const t = setup && !state.canSetup ? 'The first login must be created on the computer that runs the app.' : ''; $('lgSub').textContent = t; $('lgSub').classList.toggle('hidden', !t); }
  $('lgGo').textContent = setup ? 'Create login' : 'Sign in';
  $('lgGo').disabled = setup && !state.canSetup;
  $('lgPw').autocomplete = setup ? 'new-password' : 'current-password';
  loginSetup = setup;
  setTimeout(() => $('lgId').focus(), 50);
}
let loginSetup = false;

$('loginAppForm').onsubmit = async (e) => {
  e.preventDefault();
  const m = $('lgMsg'); showMsg(m, '');
  const id = $('lgId').value.trim(), password = $('lgPw').value;
  if (!id || !password) return showMsg(m, 'Type your ID and password.');
  $('lgGo').disabled = true;
  try {
    const res = await fetch(loginSetup ? '/api/auth/setup' : '/api/auth/login', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ id, password }) });
    const d = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(d.error || 'Could not sign in.');
    $('lgPw').value = '';
    $('loginView').classList.add('hidden');
    await init();
  } catch (err) { showMsg(m, err.message); }
  finally { $('lgGo').disabled = false; }
};

let offlineTimer = 0;
async function init() {
  // 1. Who are you? The app login (ID + password) comes first.
  const st = await fetch('/api/auth/state').then((r) => r.json()).catch(() => null);
  if (!st || st.error) {
    showLogin({ setup: false });
    $('lgGo').disabled = true;
    showMsg($('lgMsg'), st && st.error ? 'Your main computer is offline. Turn it on and run  npm run online  there. This page works while that computer is running the app. Trying again every few seconds.' : 'Cannot reach the app. Is it running?');
    clearTimeout(offlineTimer); offlineTimer = setTimeout(init, 6000);
    return;
  }
  $('lgGo').disabled = false;
  if (st.needsDb || st.setup || !st.loggedIn) { showLogin(st); return; }
  $('loginView').classList.add('hidden');

  // 2. The license lives in Settings. Without a valid one only Settings opens.
  const lic = await api('/api/license').catch(() => ({ valid: false }));
  renderLicense(lic);
  licLocked = !lic.valid;
  $('appView').classList.remove('hidden');
  $('authView').classList.add('hidden');
  if (licLocked) {
    setAvatar($('navAvatar'), '', 'Locked');
    setSideUser('License needed', 'Add it in Settings', '');
    showTab('settings');
    openSettingsPage('license');
    if (lic.message && lic.hasKey) showMsg($('licMsg'), lic.message);
    return;
  }

  await syncPrefs();
  const session = await api('/api/session').catch(() => ({ loggedIn: false }));
  connectEvents();
  loadHistory();
  if (!session.loggedIn) {
    // Signed in and licensed, but no Mobi account yet: open Accounts so one can be added or created.
    setAvatar($('navAvatar'), '', 'No account');
    setSideUser('No account yet', 'Add one in Accounts', '');
    showTab('accounts');
  } else {
    const name = session.nickname || session.email || '';
    setAvatar($('navAvatar'), '', name);
    setSideUser(name, session.email, '');
    loadProfile();
    showTab((location.hash || '#dashboard').slice(1));
  }
  requestAnimationFrame(refreshThumbs);
}

/* ---- Settings: license, new-account rules, kuku account, app login ---- */
let setInfo = null;
async function loadSettingsExtra() {
  const [lic, key, st] = await Promise.all([
    api('/api/license').catch(() => ({})),
    api('/api/license/key').catch(() => ({ key: '' })),
    fetch('/api/auth/state').then((r) => r.json()).catch(() => ({}))
  ]);
  renderLicense(lic);
  if (!$('licKey').dataset.dirty) $('licKey').value = key.key || '';
  $('appUser').textContent = st.user || '-';
  isAdmin = Boolean(st.admin);
  const uc = document.querySelector('.set-card[data-page="users"]'); if (uc) uc.classList.toggle('hidden', !isAdmin);
  const wc = document.querySelector('.set-card[data-page="workers"]'); if (wc) wc.classList.toggle('hidden', !isAdmin);
  const lc = document.querySelector('.set-card[data-page="logs"]'); if (lc) lc.classList.toggle('hidden', !isAdmin);
  if (isAdmin) loadUsers();
  if (licLocked) return;
  try { setInfo = await api('/api/accounts/create/info'); } catch { return; }
  renderNewAcctSettings();
}
function nextNamePreview() {
  if (!setInfo) return;
  $('setNextName').textContent = `${setInfo.prefix}${setInfo.next}`;
}
function renderNewAcctSettings() {
  const i = setInfo;
  if (document.activeElement !== $('setPrefix')) $('setPrefix').value = i.prefix;
  if (document.activeElement !== $('setNext')) $('setNext').value = i.next;
  nextNamePreview();
  $('setProxy').checked = i.proxy !== false;
  $('setProfile').checked = i.randomProfile !== false;
  renderMbCard(i);
  $$('#provSeg .seg').forEach((b) => b.classList.toggle('active', b.dataset.prov === (i.provider || 'kuku')));
  moveThumb($('provSeg'));
  document.querySelectorAll('.set-card[data-page="kuku"]').forEach((el) => el.classList.toggle('hide-prov', i.provider === 'mailtm'));
  document.querySelectorAll('[data-sec="kuku"]').forEach((el) => el.classList.toggle('hide-prov', i.provider === 'mailtm'));
  if (!$('mbId').value && i.account) $('mbId').value = i.account.id;
  renderSaved(i.saved);
  const t = $('domToggles');
  if (!i.domains.length) { t.innerHTML = `<small>${i.problem || 'No domains yet.'}</small>`; return; }
  t.innerHTML = '';
  i.domains.forEach((d) => {
    const l = document.createElement('label');
    l.className = 'dom-toggle';
    l.innerHTML = `<span></span><input class="switch" type="checkbox">`;
    l.firstChild.textContent = d;
    const c = l.querySelector('input');
    const bl = (i.blocked || []).includes(d);
    c.checked = !bl && !(i.off || []).includes(d);
    if (bl) { c.disabled = true; l.classList.add('blocked'); l.title = 'Mobi does not accept this domain'; }
    c.onchange = () => saveDomains();
    c.dataset.d = d;
    t.appendChild(l);
  });
}
async function saveDomains(all) {
  const boxes = $$('#domToggles input');
  if (all !== undefined) boxes.forEach((c) => (c.checked = all));
  const off = boxes.filter((c) => !c.checked).map((c) => c.dataset.d);
  try { const r = await post('/api/accounts/create/settings', { off }); setInfo.off = r.off; } catch (e) { toast(e.message); }
}
$('setProxy').onchange = () => post('/api/accounts/create/settings', { proxy: $('setProxy').checked }).catch((e) => toast(e.message));
$('setProfile').onchange = () => post('/api/accounts/create/settings', { randomProfile: $('setProfile').checked }).catch((e) => toast(e.message));
$('domAll').onclick = () => saveDomains(true);
$('domNone').onclick = () => saveDomains(false);
let setTimer = null;
function saveNewAcct() {
  clearTimeout(setTimer);
  setTimer = setTimeout(async () => {
    try {
      const r = await post('/api/accounts/create/settings', { prefix: $('setPrefix').value, next: $('setNext').value });
      setInfo.prefix = r.prefix; setInfo.next = r.next; nextNamePreview();
    } catch (e) { toast(e.message); }
  }, 500);
}
$('setPrefix').oninput = $('setNext').oninput = () => {
  if (setInfo) { setInfo.prefix = $('setPrefix').value.trim().toLowerCase(); setInfo.next = $('setNext').value; nextNamePreview(); }
  saveNewAcct();
};

$('licKey').oninput = () => { $('licKey').dataset.dirty = '1'; };
$('licGo').onclick = async () => {
  const key = $('licKey').value.trim();
  if (!key) return showMsg($('licMsg'), 'Paste a license key first.');
  $('licGo').disabled = true;
  try {
    await post('/api/license/activate', { key });
    showMsg($('licMsg'), '');
    delete $('licKey').dataset.dirty;
    toast('License saved');
    await init();
  } catch (e) { $('licMsg').className = 'note err'; showMsg($('licMsg'), e.message); }
  finally { $('licGo').disabled = false; }
};
$('licOff').onclick = async () => {
  if (!confirm('Remove the license from this computer? You will need to enter the key again. Your accounts stay safe in the cloud.')) return;
  await post('/api/license/deactivate');
  $('licKey').value = ''; delete $('licKey').dataset.dirty;
  await init();
};

$('pwGo').onclick = async () => {
  const m = $('pwMsg');
  try {
    await post('/api/auth/password', { current: $('pwCur').value, next: $('pwNew').value });
    $('pwCur').value = ''; $('pwNew').value = '';
    m.className = 'note ok'; showMsg(m, 'Password changed.');
  } catch (e) { m.className = 'note err'; showMsg(m, e.message); }
};
let isAdmin = false;
async function loadUsers() {
  let d; try { d = await api('/api/users'); } catch { return; }
  const box = $('userList'); box.innerHTML = '';
  d.users.forEach((u) => {
    const r = document.createElement('div'); r.className = 'row-item';
    const nm = document.createElement('span'); const b = document.createElement('b'); b.textContent = u.id;
    const sm = document.createElement('small'); sm.className = 'inl'; sm.textContent = u.role === 'admin' ? 'admin' : '';
    nm.append(b, sm);
    const act = document.createElement('span'); act.style.display = 'flex';
    const mk = (icon, label, fn) => { const x = document.createElement('button'); x.type = 'button'; x.className = 'ibtn'; x.title = label; x.setAttribute('aria-label', label); x.innerHTML = '<svg class="ic" aria-hidden="true"><use href="/assets/icons.svg#' + icon + '"/></svg>'; x.onclick = fn; act.appendChild(x); };
    mk('i-pencil', 'Change ID', async () => {
      const to = prompt('New ID for ' + u.id, u.id); if (!to || to === u.id) return;
      try { await post('/api/users/rename', { from: u.id, to }); toast('ID changed.'); await init(); } catch (e) { toast(e.message); }
    });
    mk('i-eye', 'Set a new password', async () => {
      const pw = prompt('New password for ' + u.id + ' (at least 8 characters)'); if (!pw) return;
      try { await post('/api/users/password', { id: u.id, password: pw }); toast('Password set.'); } catch (e) { toast(e.message); }
    });
    if (u.role !== 'admin') mk('i-trash', 'Remove', async () => {
      if (!confirm('Remove ' + u.id + '? They will not be able to sign in.')) return;
      try { await post('/api/users/remove', { id: u.id }); loadUsers(); } catch (e) { toast(e.message); }
    });
    r.append(nm, act); box.appendChild(r);
  });
}
let logKind = '';
async function loadLogs() {
  const box = $('lgList');
  try {
    const d = await api('/api/logs?limit=300' + (logKind ? '&kind=' + logKind : ''));
    box.innerHTML = '';
    if (!d.items.length) { box.innerHTML = '<p class="foot left" style="margin:12px">No failures saved' + (logKind ? ' for this type' : '') + '.</p>'; return; }
    for (const x of d.items) {
      const { t, kind, message, ...rest } = x;
      const row = document.createElement('div'); row.className = 'log-row';
      const head = document.createElement('div'); head.className = 'log-head';
      const k = document.createElement('span'); k.className = 'log-kind'; k.textContent = kind;
      const w = document.createElement('span'); w.className = 'log-time'; w.textContent = new Date(t).toLocaleString();
      head.append(k, w);
      const m = document.createElement('div'); m.className = 'log-msg'; m.textContent = message;
      row.append(head, m);
      const more = Object.entries(rest).map(([a2, b2]) => `${a2}: ${b2}`).join('  ·  ');
      if (more) { const e = document.createElement('div'); e.className = 'log-more'; e.textContent = more; row.appendChild(e); }
      box.appendChild(row);
    }
  } catch (e) { box.innerHTML = ''; const p = document.createElement('p'); p.className = 'note err'; p.textContent = e.message; box.appendChild(p); }
}
$$('#lgFilter .seg').forEach((b) => (b.onclick = () => { logKind = b.dataset.lk; $$('#lgFilter .seg').forEach((x) => x.classList.toggle('active', x === b)); moveThumb($('lgFilter')); loadLogs(); }));
$('lgRefresh').onclick = loadLogs;
$('lgExport').onclick = async () => {
  try {
    const r = await fetch('/api/logs/export'); if (!r.ok) throw new Error('Could not download.');
    const link = document.createElement('a'); link.href = URL.createObjectURL(new Blob([await r.text()], { type: 'text/plain' })); link.download = 'logs.txt'; document.body.appendChild(link); link.click(); link.parentNode.removeChild(link);
  } catch (e) { toast(e.message); }
};
$('lgClear').onclick = async () => { if (!confirm('Delete all saved logs?')) return; await post('/api/logs/clear'); loadLogs(); };
$('wkExport').onclick = async () => {
  const m = $('wkMsg');
  try {
    const r = await fetch('/api/accounts/export');
    if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || 'Could not export.');
    const text = await r.text();
    const a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob([text], { type: 'text/plain' }));
    a.download = 'workers.txt'; document.body.appendChild(a); a.click(); a.remove();
    m.className = 'note ok'; const n = text.split(String.fromCharCode(10)).filter(Boolean).length; showMsg(m, `Exported ${n} workers. The file holds passwords, keep it safe.`);
  } catch (e) { m.className = 'note err'; showMsg(m, e.message); }
};
$('wkImport').onclick = () => $('wkFile').click();
$('wkFile').onchange = async () => {
  const m = $('wkMsg'), f = $('wkFile').files[0];
  if (!f) return;
  try {
    const r = await post('/api/accounts/import', { text: await f.text() });
    m.className = 'note ok'; showMsg(m, `Added ${r.added}, updated ${r.updated}` + (r.invalid && r.invalid.length ? `, ${r.invalid.length} lines skipped` : '') + '. Logging them in now.');
    loadAccounts();
  } catch (e) { m.className = 'note err'; showMsg(m, e.message); }
  $('wkFile').value = '';
};
$('nuGo').onclick = async () => {
  const m = $('nuMsg');
  try { await post('/api/users/create', { id: $('nuId').value, password: $('nuPw').value }); $('nuId').value = ''; $('nuPw').value = ''; m.className = 'note ok'; showMsg(m, 'Added.'); loadUsers(); }
  catch (e) { m.className = 'note err'; showMsg(m, e.message); }
};
$('appOut').onclick = async () => { await post('/api/auth/logout').catch(() => {}); location.reload(); };

applyTheme();
bindSettings();
updateSplitPreview();
init();
window.addEventListener('load', () => { refreshThumbs(); setTimeout(refreshThumbs, 200); });
window.addEventListener('hashchange', () => {
  if (!$('appView').classList.contains('hidden')) {
    const n = location.hash.slice(1);
    if (n !== currentTab) showTab(n);
  }
});


/* ================= grabber ================= */
let gb = null, gbTimer = null, gbBusy = false, gbGroups = [];
function gbStop() { if (gbTimer) { clearInterval(gbTimer); gbTimer = null; } }
async function loadGrabber() {
  gbStop();
  try { gbGroups = ((await api('/api/grabber/groups')).items || []); } catch {}
  await gbRefresh();
  gbTimer = setInterval(() => { if (currentTab !== 'grabber') return gbStop(); gbRefresh(); }, 2000);
}
async function gbRefresh() {
  if (gbBusy) return;
  try { gb = await api('/api/grabber'); } catch { return; }
  gbDraw();
}
function gbDraw() {
  if (!gb) return;
  $('gbOn').checked = !!gb.enabled; $('gbOld').checked = !!gb.old; $('gbOldOnly').checked = !!gb.oldOnly;
  if (gb.safe && !gbBusy) { const s = gb.safe; $('gbSafe').checked = !!s.on; $('gbSafeBox').hidden = !s.on; if (document.activeElement && !String(document.activeElement.id).startsWith('gbS')) { $('gbSdMin').value = s.delayMin; $('gbSdMax').value = s.delayMax; $('gbSBoxes').value = s.maxBoxes; $('gbSPts').value = s.maxPoints; $('gbSEvery').value = s.restEvery; $('gbSRest').value = s.restMin; $('gbSSkip').value = s.skip; } }
  document.querySelectorAll('#gbMode .seg').forEach((b) => b.classList.toggle('active', b.dataset.mode === (gb.mode || 'last')));
document.querySelectorAll('#gbScope .seg').forEach((b) => b.classList.toggle('active', b.dataset.scope === (gb.scope || 'all')));
  const st = gb.stats || {};
  $('gbGrabbed').textContent = st.grabbed || 0; $('gbPoints').textContent = st.points || 0; $('gbMissed').textContent = st.missed || 0;
  $('gbSpeed').textContent = st.lastMs ? st.lastMs + ' ms' : '-';
  const stEl = $('gbState'); stEl.textContent = gb.enabled ? (gb.running ? 'Running' : 'Starting') : 'Off';
  const q = ($('gbSearch').value || '').trim().toLowerCase();
  const sel = new Set(gb.accounts || []); const noW = new Set(gb.noWorker || []);
  const box = $('gbAccts');
  const items = (gb.choices || []).filter((c) => !q || String(c.email).toLowerCase().includes(q) || String(c.nickname || '').toLowerCase().includes(q));
  if (!box.contains(document.activeElement) || !box.children.length || box.dataset.q !== q || box.dataset.n !== String(items.length)) {
    box.dataset.q = q; box.dataset.n = String(items.length);
    box.innerHTML = '';
    items.slice(0, 200).forEach((c) => {
      const em = String(c.email).toLowerCase();
      const l = document.createElement('div'); l.className = 'row-item';
      const t = document.createElement('span'); t.textContent = (c.nickname ? c.nickname + ' · ' : '') + c.email + (c.main ? ' (main)' : '');
      const mk = (kind, label, on) => { const w = document.createElement('label'); w.style.cssText = 'display:flex;align-items:center;gap:6px;font-size:12px'; const i = document.createElement('input'); i.type = 'checkbox'; i.className = 'switch'; i.dataset.email = em; i.dataset.kind = kind; i.checked = on; i.onchange = gbSave; w.append(label, i); return w; };
      const sw = document.createElement('div'); sw.style.cssText = 'display:flex;gap:14px;align-items:center';
      sw.append(mk('grab', 'Grab', sel.has(em)));
      if (!c.main) sw.append(mk('worker', 'Worker', !noW.has(em)));
      l.append(t, sw); box.append(l);
    });
  } else box.querySelectorAll('input').forEach((i) => { i.checked = i.dataset.kind === 'worker' ? !noW.has(i.dataset.email) : sel.has(i.dataset.email); });
  gbSkipDraw(); gbOnlyDraw();
  const log = $('gbLog'); log.innerHTML = '';
  (gb.log || []).slice(0, 25).forEach((e) => {
    const d = document.createElement('div'); d.className = 'row-item';
    const when = new Date(e.at).toLocaleTimeString();
    const txt = e.info ? e.info : e.ok ? `Grabbed ${e.value || ''} points · ${e.why}${e.ms ? ' · ' + e.ms + ' ms' : ''}` : e.missed ? `Missed · ${e.why}` : `Failed · ${e.msg || e.why}`;
    const a = document.createElement('span'); a.textContent = txt; const b = document.createElement('small'); b.textContent = when;
    d.append(a, b); log.append(d);
  });
}
function gbSkipDraw() {
  const ex = new Set(gb.exclude || []); $('gbSkipN').textContent = ex.size;
  const q = ($('gbSkipSearch').value || '').trim().toLowerCase(); const box = $('gbSkipList');
  const rows = gbGroups.filter((g) => !q || String(g.name).toLowerCase().includes(q));
  if (box.contains(document.activeElement) && box.dataset.q === q && box.dataset.n === String(rows.length)) return;
  box.dataset.q = q; box.dataset.n = String(rows.length); box.innerHTML = '';
  rows.forEach((g) => {
    const l = document.createElement('label'); l.className = 'row-item';
    const t = document.createElement('span'); t.textContent = g.name;
    const i = document.createElement('input'); i.type = 'checkbox'; i.className = 'switch'; i.dataset.id = g.id; i.checked = ex.has(g.id); i.onchange = gbSave;
    l.append(t, i); box.append(l);
  });
}
function gbOnlyDraw() {
  const on = new Set(gb.only || []); $('gbOnlyN').textContent = on.size; $('gbOnlyCard').hidden = gb.scope !== 'only';
  const q = ($('gbOnlySearch').value || '').trim().toLowerCase(); const box = $('gbOnlyList');
  const rows = gbGroups.filter((g) => !q || String(g.name).toLowerCase().includes(q));
  if (box.contains(document.activeElement) && box.dataset.q === q && box.dataset.n === String(rows.length)) return;
  box.dataset.q = q; box.dataset.n = String(rows.length); box.innerHTML = '';
  rows.forEach((g) => {
    const l = document.createElement('label'); l.className = 'row-item';
    const t = document.createElement('span'); t.textContent = g.name;
    const i = document.createElement('input'); i.type = 'checkbox'; i.className = 'switch'; i.dataset.id = g.id; i.checked = on.has(g.id); i.onchange = gbSave;
    l.append(t, i); box.append(l);
  });
}
function gbOnly() {
  const known = new Set(gbGroups.map((g) => g.id));
  const kept = ((gb && gb.only) || []).filter((id) => !known.has(id));
  return [...kept, ...[...$('gbOnlyList').querySelectorAll('input:checked')].map((i) => i.dataset.id)];
}
function gbExclude() {
  const known = new Set(gbGroups.map((g) => g.id));
  const kept = ((gb && gb.exclude) || []).filter((id) => !known.has(id));
  return [...kept, ...[...$('gbSkipList').querySelectorAll('input:checked')].map((i) => i.dataset.id)];
}
async function gbSave() {
  gbBusy = true;
  const accounts = [...$('gbAccts').querySelectorAll('input[data-kind=grab]:checked')].map((i) => i.dataset.email);
  const noWorker = [...$('gbAccts').querySelectorAll('input[data-kind=worker]:not(:checked)')].map((i) => i.dataset.email);
  try { gb = Object.assign(gb || {}, await post('/api/grabber', { enabled: $('gbOn').checked, old: $('gbOld').checked, oldOnly: $('gbOldOnly').checked, scope: (document.querySelector('#gbScope .seg.active') || {}).dataset?.scope || 'all', only: gbOnly(), safe: { on: $('gbSafe').checked, delayMin: $('gbSdMin').value, delayMax: $('gbSdMax').value, maxBoxes: $('gbSBoxes').value, maxPoints: $('gbSPts').value, restEvery: $('gbSEvery').value, restMin: $('gbSRest').value, skip: $('gbSSkip').value }, mode: (document.querySelector('#gbMode .seg.active') || {}).dataset?.mode || 'last', exclude: gbExclude(), accounts, noWorker })); }
  catch (e) { toast(e.message || 'Could not save'); }
  gbBusy = false; await gbRefresh();
}
$('gbOn').onchange = async () => {
  const accounts = [...$('gbAccts').querySelectorAll('input[data-kind=grab]:checked')];
  if ($('gbOn').checked && !accounts.length) { $('gbOn').checked = false; return toast('Pick an account first.'); }
  gbSave();
};
$('gbOld').onchange = gbSave;
$('gbOldOnly').onchange = gbSave;
['gbSafe', 'gbSdMin', 'gbSdMax', 'gbSBoxes', 'gbSPts', 'gbSEvery', 'gbSRest', 'gbSSkip'].forEach((k) => { $(k).onchange = gbSave; });
$('gbSkipSearch').oninput = () => { if (gb) gbSkipDraw(); };
document.querySelectorAll('#gbScope .seg').forEach((b) => { b.onclick = () => { document.querySelectorAll('#gbScope .seg').forEach((x) => x.classList.toggle('active', x === b)); gbSave(); }; });
$('gbOnlySearch').oninput = () => { if (gb) gbOnlyDraw(); };
document.querySelectorAll('#gbMode .seg').forEach((b) => { b.onclick = () => { document.querySelectorAll('#gbMode .seg').forEach((x) => x.classList.toggle('active', x === b)); gbSave(); }; });
$('gbSearch').oninput = () => { $('gbAccts').dataset.q = '#'; gbDraw(); };

/* ================= accounts (bulk login) ================= */
let acctData = null;
let acctFilter = 'all';
let acctTimer = null;

const REASON_EMPTY = 'No failures.';

function renderReasons(box, reasons) {
  box.innerHTML = '';
  for (const r of reasons || []) {
    const el = document.createElement('span');
    el.className = 'reason';
    el.append(document.createTextNode(r.label + ' '));
    const b = document.createElement('b'); b.textContent = fmt(r.count);
    el.appendChild(b);
    box.appendChild(el);
  }
}

function acctInfo(a) {
  if (a.status === 'ok') return a.nickname ? a.nickname : (a.primary ? 'signed in here' : 'active');
  if (a.status === 'failed') return a.label || 'failed';
  if (a.status === 'working') return 'logging in…';
  return 'waiting';
}

function madeText(m) {
  let country = m.country;
  try { if (country) country = `${new Intl.DisplayNames(['en'], { type: 'region' }).of(country)} (${m.locale})`; } catch {}
  const tz = m.tz === '' ? '' : `UTC${Number(m.tz) >= 0 ? '+' : ''}${m.tz}`;
  const when = m.at ? new Date(m.at).toLocaleString() : '';
  return [
    m.model ? `Phone: ${m.brand} ${m.model}${m.android ? ', Android ' + m.android : ''}${m.screen ? ', ' + m.screen : ''}${m.ram ? ', ' + m.ram + ' GB' : ''}` : '',
    country ? `Country: ${country}` : '', tz ? `Time zone: ${tz}` : '', m.network ? `Network: ${m.network}` : '',
    m.udid ? `Device ID: ${m.udid}` : '', m.proxy ? `Proxy: ${m.proxy}` : '', m.domain ? `Mail: ${m.domain}` : '', when ? `Created: ${when}` : ''
  ].filter(Boolean).join('  ·  ');
}

function renderAccounts() {
  const d = acctData;
  if (!d) return;
  setNum($('acActive'), d.active);
  setNum($('acFailed'), d.failed);
  setNum($('acPending'), d.pending);
  setNum($('acTotal'), d.total);
  const sc = $('sideAcctCount'); sc.textContent = fmt(d.active); sc.classList.toggle('hidden', !d.active);
  $('likeWorkers').textContent = `${fmt(d.active)} worker${d.active === 1 ? '' : 's'}`;
  const job = d.job || {};
  const badge = $('acctBadge');
  badge.textContent = job.running ? 'Logging in' : d.total ? 'Done' : 'Idle';
  badge.classList.toggle('live', Boolean(job.running));
  $('acctProgressWrap').classList.toggle('hidden', !job.running);
  if (job.running) {
    const pct = job.total ? Math.round((job.done / job.total) * 100) : 0;
    $('acctBar').style.width = `${pct}%`;
    $('acctProgressText').textContent = `${fmt(job.done)} of ${fmt(job.total)} · ${fmt(job.ok)} in · ${fmt(job.fail)} failed · ${fmt(job.inflight)} working now`;
  }
  $('acctStop').classList.toggle('hidden', !job.running);
  $('acctRetry').disabled = Boolean(job.running) || !d.failed;
  $('acctRecheck').disabled = Boolean(job.running) || !d.total;
  renderReasons($('acctReasons'), d.reasons);
  if (!d.reasons.length) $('acctReasons').innerHTML = `<span class="foot" style="margin:0">${REASON_EMPTY}</span>`;

  const rows = (d.accounts || []).filter((a) => {
    if (acctFilter === 'ok') return a.status === 'ok';
    if (acctFilter === 'failed') return a.status === 'failed';
    return true;
  });
  const list = $('acctList');
  list.innerHTML = '';
  $('acctEmpty').classList.toggle('hidden', rows.length > 0);
  $('acctEmpty').textContent = d.accounts.length ? 'Nothing in this view.' : 'No accounts yet. Add some above.';
  for (const a of rows) {
    const row = document.createElement('div');
    row.className = `acct-row ${a.status}`;
    const dot = stIcon(a.status);
    const name = document.createElement('span'); name.className = 'name'; name.textContent = a.email + (a.primary ? '  ·  this device' : '');
    const info = document.createElement('span'); info.className = 'info'; info.textContent = acctInfo(a);
    if (a.detail && a.status === 'failed') info.title = a.detail;
    row.append(dot, name, info);
    if (a.status === 'ok') {
      const ed = document.createElement('button');
      ed.type = 'button'; ed.className = 'ibtn'; ed.innerHTML = ico('pencil'); ed.title = 'Edit'; ed.setAttribute('aria-label', 'Edit');
      ed.onclick = () => openProfileEditor(a);
      row.appendChild(ed);
    }
    if (!a.primary) {
      const rm = document.createElement('button');
      rm.type = 'button'; rm.className = 'ibtn danger'; rm.innerHTML = ico('trash'); rm.title = 'Remove'; rm.setAttribute('aria-label', 'Remove');
      rm.onclick = async () => {
        const r = await post('/api/accounts/remove', { emails: [a.email] });
        toast(r.removed ? 'Account removed' : 'Nothing removed');
        loadAccounts();
      };
      row.appendChild(rm);
    }
    list.appendChild(row);
    if (a.made) {                                               // tap an account to see which phone and place it was made from
      const det = document.createElement('div'); det.className = 'acct-det hidden'; det.textContent = madeText(a.made);
      row.classList.add('has-det'); row.addEventListener('click', (e) => { if (!e.target.closest('button')) det.classList.toggle('hidden'); });
      list.appendChild(det);
    }
  }
  updateLikeHint();
}

async function loadAccounts() {
  clearTimeout(acctTimer);
  try { acctData = await api('/api/accounts'); } catch { return; }
  renderAccounts();
  if (acctData.job && acctData.job.running) acctTimer = setTimeout(loadAccounts, document.hidden ? 5000 : 700);
}

async function importAccounts(text) {
  showMsg($('acctMsg'), '');
  const btn = $('acctImport');
  btn.disabled = true;
  try {
    const r = await post('/api/accounts/import', { text });
    const bits = [`${r.added} added`];
    if (r.updated) bits.push(`${r.updated} updated`);
    if (r.invalid && r.invalid.length) bits.push(`${r.invalid.length} bad line${r.invalid.length === 1 ? '' : 's'} skipped (${r.invalid.slice(0, 5).join(', ')}${r.invalid.length > 5 ? '…' : ''})`);
    const el = $('acctMsg'); el.className = 'note ok'; el.textContent = bits.join(' · ');
    $('acctText').value = '';
    acctData = r.accounts ? r : acctData;
    await loadAccounts();
  } catch (err) {
    const el = $('acctMsg'); el.className = 'note err'; el.textContent = err.message;
  } finally { btn.disabled = false; }
}

$('acctImport').onclick = () => {
  const t = $('acctText').value.trim();
  if (!t) { const el = $('acctMsg'); el.className = 'note err'; el.textContent = 'Paste some email:password lines first.'; return; }
  importAccounts(t);
};
$('acctFile').onchange = async (e) => {
  const f = e.target.files && e.target.files[0];
  if (!f) return;
  const text = await f.text();
  e.target.value = '';
  $('acctText').value = text;
  importAccounts(text);
};
/* ---- create one account with a throwaway mailbox (instaddr) ---- */
let mkReady = false;
function mkPreview() {
  const typed = $('mkName').value.trim().toLowerCase();
  const n = typed || (setInfo ? `${setInfo.prefix}${setInfo.next}` : 'next name');
  $('mkPreview').textContent = `${n}@${$('mkDomain').value || 'domain'}`;
}
function mkSetDomain(d) {
  $('mkDomain').value = d;
  $('mkDomainPick').textContent = d ? `· ${d}` : '';
  $$('#mkDomains button').forEach((b) => b.classList.toggle('on', b.dataset.d === d));
  mkPreview();
}
function mkRenderDomains(list, last) {
  const cur = $('mkDomain').value;
  const box = $('mkDomains');
  box.innerHTML = '';
  if (!list.length) { box.innerHTML = '<small class="foot left">Every domain is switched off. Turn some on in Settings.</small>'; mkSetDomain(''); return; }
  list.forEach((d) => {
    const b = document.createElement('button');
    b.type = 'button'; b.dataset.d = d; b.textContent = d;
    b.onclick = () => mkSetDomain(d);
    box.appendChild(b);
  });
  mkSetDomain(list.includes(cur) ? cur : (list.includes(last) ? last : list[0]));
}
// connected or not, as an icon (the reason is in the tooltip)
function setConn(el, ok, why) {
  el.innerHTML = `<svg class="ico" aria-hidden="true"><use href="/assets/icons.svg#i-link-${ok ? 'on' : 'off'}"/></svg>`;
  el.classList.toggle('bad', !ok); el.classList.toggle('good', Boolean(ok));
  el.title = ok ? 'Mail service connected' : `Mail service not connected${why ? ': ' + why : ''}`;
  el.setAttribute('role', 'img');
}
async function loadCreateInfo() {
  const badge = $('mkBadge');
  try {
    const i = await api('/api/accounts/create/info');
    setInfo = i;
    mkReady = i.ready;
    $('mkBox').textContent = i.box || 'not set';
    $('mkPassList').innerHTML = (i.history || []).map((p) => `<option value="${p.replace(/"/g, '&quot;')}">`).join('');
    setConn(badge, i.ready, i.problem);
    $('mkStart').classList.toggle('hidden', i.ready);
    resumeBulk();
    $('mkGo').disabled = !i.ready;
    $('mkGo').title = i.ready ? '' : 'The mail service is not running. Press Start, or pick mail.tm in Settings.';
    if (i.ready) {
      mkRenderDomains(i.domains.filter((d) => !(i.off || []).includes(d) && !(i.blocked || []).includes(d)), i.last);
      if (!$('mkPass').value) $('mkPass').value = i.password;
      if (!$('mkMsg').classList.contains('ok')) showMsg($('mkMsg'), '');
    } else {
      const el = $('mkMsg'); el.className = 'note err'; el.textContent = i.problem || 'The server has not connected.';
      if (!$('mkPass').value) $('mkPass').value = i.password || '';
    }
    if (currentTab === 'settings') renderNewAcctSettings();
  } catch (e) {
    setConn(badge, false, e.message); mkReady = false;
    $('mkGo').disabled = true;
    $('mkStart').classList.remove('hidden');
    const el = $('mkMsg'); el.className = 'note err'; el.textContent = e.message;
  }
  mkPreview();
}
/* ---- mailbox (kuku) account login ---- */
let mbAcct = null;
async function renderMbCard(i) {
  const card = $('mbCard');
  if (!i || !i.account) {
    mbAcct = null; card.classList.add('hidden');
    $('mbNow').textContent = 'Not logged in';
    return;
  }
  $('mbNow').textContent = 'Logged in';
  card.classList.remove('hidden');
  try { mbAcct = await api('/api/accounts/create/mailbox-account'); } catch { mbAcct = null; }
  if (!mbAcct || !mbAcct.ok) { card.classList.add('hidden'); return; }
  $('mbCardId').textContent = mbAcct.id;
  $('mbCardRec').textContent = mbAcct.recovery || 'None';
  const pw = $('mbCardPw'); pw.dataset.hidden = '1'; pw.textContent = '••••••••';
  setEyeIcon($('mbCardEye'), false);
}
function setEyeIcon(btn, shown) { btn.querySelector('use').setAttribute('href', '/assets/icons.svg#' + (shown ? 'i-eye-off' : 'i-eye')); btn.setAttribute('aria-label', shown ? 'Hide' : 'Show'); }
function mbText() { return `ID: ${mbAcct.id}\nPassword: ${mbAcct.password}${mbAcct.recovery ? '\nRecovery email: ' + mbAcct.recovery : ''}\n`; }
function mbFile(name, blob) { const u = URL.createObjectURL(blob); const l = document.createElement('a'); l.href = u; l.download = name; document.body.appendChild(l); l.click(); l.parentNode.removeChild(l); setTimeout(() => URL.revokeObjectURL(u), 2000); }
$('mbCardEye').onclick = () => {
  if (!mbAcct) return;
  const pw = $('mbCardPw'), hide = pw.dataset.hidden !== '1';
  pw.dataset.hidden = hide ? '1' : '0'; pw.textContent = hide ? '••••••••' : mbAcct.password; setEyeIcon($('mbCardEye'), !hide);
};
$('mbCopy').onclick = async () => { if (!mbAcct) return; try { await navigator.clipboard.writeText(mbText()); toast('Copied'); } catch { toast('Could not copy'); } };
$('mbDl').onclick = () => { if (mbAcct) mbFile(`kuku-${mbAcct.id}.txt`, new Blob([mbText()], { type: 'text/plain' })); };
function loadQr() {
  return window.qrcode ? Promise.resolve() : new Promise((ok, no) => { const s = document.createElement('script'); s.src = '/assets/qr.js'; s.onload = ok; s.onerror = no; document.head.appendChild(s); });
}
$('mbQr').onclick = async () => {
  if (!mbAcct) return;
  const box = $('mbQrBox');
  if (!box.classList.contains('hidden')) { box.classList.add('hidden'); return; }
  try { await loadQr(); } catch { toast('Could not load the QR maker'); return; }
  const q = window.qrcode(0, 'M'); q.addData(mbText()); q.make();
  const c = $('mbQrCanvas'), n = q.getModuleCount(), px = Math.floor(c.width / (n + 4)), off = Math.floor((c.width - px * n) / 2), x = c.getContext('2d');
  x.fillStyle = '#fff'; x.fillRect(0, 0, c.width, c.height); x.fillStyle = '#000';
  for (let r = 0; r < n; r++) for (let k = 0; k < n; k++) if (q.isDark(r, k)) x.fillRect(off + k * px, off + r * px, px, px);
  box.classList.remove('hidden');
};
$('mbQrDl').onclick = () => { $('mbQrCanvas').toBlob((b) => mbAcct && mbFile(`kuku-${mbAcct.id}.png`, b)); };
function renderSaved(list) {
  const box = $('mbSaved'); box.innerHTML = '';
  if (!list || !list.length) return;
  list.forEach((s) => {
    const b = document.createElement('button');
    b.type = 'button'; b.className = 'saved-chip'; b.textContent = s.id; b.title = 'Log in with this account';
    b.onclick = () => { $('mbId').value = s.id; mbLogin(s.id, ''); };
    box.appendChild(b);
  });
}
async function mbLogin(id, password) {
  const el = $('mbMsg'); el.className = 'note'; showMsg(el, 'Logging in…');
  $('mbGo').disabled = true;
  try {
    const r = await post('/api/accounts/create/mailbox-login', { id, password, remember: $('mbRem').checked, confirmcode: $('mbCode').value.trim() });
    if (r.need === '2fa') { $('mbCodeRow').classList.remove('hidden'); showMsg(el, r.message || 'Enter the verification code.'); return; }
    if (!r.ok) { el.className = 'note err'; showMsg(el, 'kuku needs a choice we did not expect: ' + r.need); return; }
    $('mbCodeRow').classList.add('hidden'); $('mbCode').value = ''; $('mbPw').value = '';
    el.className = 'note ok'; showMsg(el, r.already ? `Already logged in as ${id}.` : `Logged in as ${id}. New mailboxes will be created in this account.`);
    loadCreateInfo();
  } catch (e) { el.className = 'note err'; showMsg(el, e.message); } finally { $('mbGo').disabled = false; }
}
$('mbGo').onclick = () => {
  const id = $('mbId').value.trim(), pw = $('mbPw').value;
  if (!id) { const el = $('mbMsg'); el.className = 'note err'; showMsg(el, 'Type the ID.'); return; }
  mbLogin(id, pw);   // empty password = the saved one
};
$('mbOut').onclick = async () => {
  const el = $('mbMsg');
  try { await post('/api/accounts/create/mailbox-login', { logout: true }); el.className = 'note ok'; showMsg(el, 'Logged out. Log in with another account.'); loadCreateInfo(); }
  catch (e) { el.className = 'note err'; showMsg(el, e.message); }
};

// The password is saved as you type, so it is still there after a refresh.
let mkPassTimer = null;
function mkSavePass() {
  const pw = $('mkPass').value.trim();
  const note = $('mkPassNote');
  const say = (t) => { note.textContent = t || ''; note.classList.toggle('hidden', !t); };
  if (pw.length < 6) { say('At least 6 characters.'); return; }
  post('/api/accounts/create/password', { password: pw })
    .then((r) => { say(''); $('mkPassList').innerHTML = (r.history || []).map((p) => `<option value="${p.replace(/"/g, '&quot;')}">`).join(''); })
    .catch((e) => { say(e.message); });
}
$('mkPass').oninput = () => { clearTimeout(mkPassTimer); mkPassTimer = setTimeout(mkSavePass, 500); };
$('mkPass').onchange = mkSavePass;

$('mkName').oninput = mkPreview;
let bulkRunning = false;
function showBulk(j) {
  const box = $('mkProg'); box.classList.remove('hidden');
  const pct = j.total ? Math.round((j.ok / j.total) * 100) : 0;
  box.querySelector('.pp-fill').style.width = pct + '%';
  const t = (s) => (s >= 60 ? Math.floor(s / 60) + 'm ' + (s % 60) + 's' : s + 's');
  box.querySelector('.pp-text').textContent = `${j.ok} of ${j.total} created` + (j.parallel > 1 || j.asked > j.parallel ? ` (${j.parallel} at a time${j.asked > j.parallel && j.proxiesTotal ? `, ${j.proxiesWorking} of ${j.proxiesTotal} proxies work` : ''})` : '') + (j.fail ? ` · ${j.fail} failed` : '') + ` · ${t(j.elapsedSec || 0)}` + (j.running && j.etaSec ? ` · about ${t(j.etaSec)} left` : '') + (j.last ? ` · last: ${j.last}` : '') + (j.why && j.why.length ? ` · why it fails: ${j.why.map((w) => w.message + ' (x' + w.count + ')').join(' | ')}` : '');
}
async function watchBulk() {
  const btn = $('mkGo'), el = $('mkMsg');
  bulkRunning = true; btn.disabled = false; btn.textContent = 'Stop';
  let j, seen = -1;
  try {
    do {
      await new Promise((ok) => setTimeout(ok, 1500));
      j = await api('/api/accounts/create/bulk/status');
      showBulk(j);
      if (j.ok !== seen) { seen = j.ok; loadAccounts(); }
    } while (j.running);
    el.className = j.error ? 'note err' : 'note ok';
    showMsg(el, j.total === 1 && j.ok ? `Created ${j.last}. Saved as a worker.` : `Created ${j.ok} of ${j.total}.` + (j.error ? ' ' + j.error : ''));
    toast(`Created ${j.ok} account${j.ok === 1 ? '' : 's'}`);
  } catch (e) { el.className = 'note err'; showMsg(el, e.message); }
  bulkRunning = false; btn.disabled = false; btn.textContent = 'Create account';
  $('mkProg').classList.add('hidden');
  loadAccounts(); loadCreateInfo();
}
$('mkGo').onclick = async () => {
  const el = $('mkMsg');
  if (bulkRunning) { $('mkGo').disabled = true; $('mkGo').textContent = 'Stopping…'; await post('/api/accounts/create/bulk/stop').catch(() => {}); return; }
  if (!mkReady) { await loadCreateInfo(); if (!mkReady) return; }
  const name = $('mkName').value.trim();
  if (!$('mkDomain').value) { el.className = 'note err'; showMsg(el, 'Pick a domain (or switch one on in Settings).'); return; }
  const count = Math.max(1, Math.min(200, Math.floor(Number($('mkCount').value) || 1)));
  const btn = $('mkGo');
  // Every signup (one or many) runs as a batch on the computer, so any device on the same account sees the same progress and can press Stop.
  try {
    const parallel = Math.max(1, Math.min(10, Math.floor(Number($('mkPar').value) || 1)));
    await post('/api/accounts/create/bulk', { count, parallel, name: count === 1 ? name : '', domain: $('mkDomain').value, password: $('mkPass').value.trim() });
    el.className = 'note'; showMsg(el, count === 1 ? `Creating ${$('mkPreview').textContent} and waiting for Mobi's code…` : `Creating ${count} accounts, one after another…`);
    $('mkName').value = '';
    watchBulk();
  } catch (err) { el.className = 'note err'; showMsg(el, err.message); }
};
// If a batch was already running when the page opened (or was refreshed), pick it back up.
setInterval(() => { if (!document.hidden) resumeBulk(); }, 4000);   // another device started or is running a batch: join it
function resumeBulk() { if (bulkRunning) return; api('/api/accounts/create/bulk/status').then((j) => { if (j.running && !bulkRunning) watchBulk(); }).catch(() => {}); }

$('acctRetry').onclick = async () => { await post('/api/accounts/login', { scope: 'failed' }); loadAccounts(); };
$('acctRecheck').onclick = async () => { await post('/api/accounts/login', { scope: 'all' }); loadAccounts(); };
$('acctStop').onclick = async () => { await post('/api/accounts/stop'); setTimeout(loadAccounts, 400); };
$('acctRemoveFailed').onclick = async () => {
  const r = await post('/api/accounts/remove', { scope: 'failed' });
  toast(`Removed ${r.removed} failed account${r.removed === 1 ? '' : 's'}`);
  loadAccounts();
};
$('acctRemoveAll').onclick = async () => {
  if (!confirm('Remove every account from this list? (The one you signed in with stays.)')) return;
  const r = await post('/api/accounts/remove', { scope: 'all' });
  toast(`Removed ${r.removed}`);
  loadAccounts();
};
$$('#acctFilter .seg').forEach((b) => (b.onclick = () => {
  acctFilter = b.dataset.af;
  $$('#acctFilter .seg').forEach((x) => x.classList.toggle('active', x === b));
  moveThumb($('acctFilter'));
  renderAccounts();
}));

/* ================= likes ================= */
let likeNovel = null;
let likeMode = 'all';
let likeResultsCache = [];
let likeTimer = null;

function updateLikeHint() {
  const n = acctData ? acctData.active : 0;
  const pages = likeNovel ? likeNovel.episodes : 0;
  let t;
  if (!n) t = 'No logged-in accounts yet. Add some in the Accounts tab.';
  else if (!likeNovel) t = `${fmt(n)} worker${n === 1 ? '' : 's'} ready. Pick a book.`;
  else if (likeMode === 'first') t = `${fmt(n)} like${n === 1 ? '' : 's'}: the first page of “${likeNovel.title}” from each account.`;
  else t = `Up to ${fmt(n * (pages || 1))} likes: ${pages ? fmt(pages) + ' pages' : 'every page'} × ${fmt(n)} account${n === 1 ? '' : 's'}.`;
  $('likeHint') && ($('likeHint').textContent = '');
}

function renderLikeSelected() {
  const box = $('likeSelected');
  box.innerHTML = '';
  if (!likeNovel) { box.classList.add('hidden'); return; }
  box.classList.remove('hidden');
  const cover = makeCover(likeNovel.cover);
  if (cover) box.appendChild(cover);
  const meta = document.createElement('div'); meta.className = 'sel-meta';
  const t = document.createElement('div'); t.className = 'sel-title'; t.textContent = likeNovel.title;
  const sub = document.createElement('div'); sub.className = 'sel-sub';
  sub.textContent = `${likeNovel.author || 'Unknown'} · ${likeNovel.episodes} pages`;
  meta.append(t, sub);
  box.appendChild(meta);
}

function renderLikeResults(items, fresh) {
  likeResultsCache = items;
  const list = $('likeResults');
  list.classList.toggle('fresh', Boolean(fresh));
  const empty = $('likeResultsEmpty');
  list.innerHTML = '';
  empty.classList.toggle('hidden', items.length > 0);
  if (!items.length) { empty.textContent = 'No books found.'; return; }
  for (const item of items) {
    const row = document.createElement('div');
    row.className = 'result-item' + (likeNovel?.id === item.id ? ' active' : '');
    row.style.setProperty('--i', String(list.children.length));
    const cover = makeCover(item.cover);
    if (cover) row.appendChild(cover);
    const meta = document.createElement('div'); meta.className = 'sel-meta';
    const t = document.createElement('div'); t.className = 'sel-title'; t.textContent = item.title;
    const s = document.createElement('div'); s.className = 'sel-sub';
    s.textContent = `${item.author || 'Unknown'} · ${fmt(item.watch)} views · ${item.episodes} pages`;
    meta.append(t, s);
    row.appendChild(meta);
    row.onclick = () => {
      likeNovel = item;
      renderLikeSelected();
      renderLikeResults(likeResultsCache);
      updateLikeHint();
    };
    list.appendChild(row);
  }
}

$('likeSearchForm').onsubmit = async (e) => {
  e.preventDefault();
  const q = $('likeSearchInput').value.trim();
  if (!q) return;
  $('likeSearchInput').blur();
  skeletons($('likeResults'));
  $('likeResultsEmpty').classList.add('hidden');
  try { renderLikeResults((await api(`/api/search?q=${encodeURIComponent(q)}`)).items, true); }
  catch (err) { $('likeResultsEmpty').textContent = err.message; }
};

$$('#likeModeSeg .seg').forEach((b) => (b.onclick = () => {
  likeMode = b.dataset.lmode;
  $$('#likeModeSeg .seg').forEach((x) => x.classList.toggle('active', x === b));
  moveThumb($('likeModeSeg'));
  updateLikeHint();
}));

function renderLikes(s) {
  const badge = $('likeBadge');
  const label = { idle: 'Idle', collecting: 'Reading pages', liking: 'Liking', done: 'Finished', stopped: 'Stopped', error: 'Error' }[s.phase] || 'Idle';
  badge.textContent = label;
  badge.classList.toggle('live', s.running);
  $('likeStart').classList.toggle('hidden', s.running);
  $('likeStop').classList.toggle('hidden', !s.running);
  setNum($('lkOk'), s.liked);
  setNum($('lkAlready'), s.already);
  setNum($('lkFail'), s.failed);
  setNum($('lkBusy'), s.accountsActive);
  const pct = s.actionsTotal ? Math.min(100, Math.round((s.actionsDone / s.actionsTotal) * 100)) : 0;
  const bar = $('likeBar');
  bar.style.width = `${pct}%`;
  bar.classList.toggle('done', s.phase === 'done');
  let text = '';
  if (s.phase === 'collecting') text = 'Reading the book’s pages…';
  else if (s.phase === 'error') text = s.error || 'Failed';
  else if (s.phase !== 'idle') {
    text = `${s.novel ? s.novel.title + ' · ' : ''}${fmt(s.pages)} page${s.pages === 1 ? '' : 's'} · ${fmt(s.actionsDone)} / ${fmt(s.actionsTotal)} · ${fmt(s.accountsDone)} of ${fmt(s.accountsTotal)} accounts done`;
  }
  $('likeProgressText').textContent = text;
  renderReasons($('likeReasons'), s.reasons);
  const list = $('likeAccounts');
  list.innerHTML = '';
  // Show the accounts that are busy or have a problem first, so they are never buried.
  const order = { running: 0, failed: 1, done: 2, stopped: 3, queued: 4 };
  const rows = (s.accounts || []).slice().sort((a, b) => (order[a.state] ?? 9) - (order[b.state] ?? 9)).slice(0, 80);
  for (const a of rows) {
    const row = document.createElement('div');
    row.className = `acct-row ${a.state}`;
    const dot = stIcon(a.state);
    const name = document.createElement('span'); name.className = 'name'; name.textContent = a.email;
    const info = document.createElement('span'); info.className = 'info';
    info.textContent = a.state === 'queued' ? 'waiting'
      : a.failed && !a.liked && !a.already ? (a.reason || 'failed')
      : `${a.liked} liked${a.already ? ` · ${a.already} already` : ''}${a.failed ? ` · ${a.failed} failed` : ''}`;
    row.append(dot, name, info);
    list.appendChild(row);
  }
}

async function pollLikes() {
  clearTimeout(likeTimer);
  let s;
  try { s = await api('/api/likes/status'); } catch { return; }
  renderLikes(s);
  if (s.running || currentTab === 'likes' && s.phase === 'collecting') likeTimer = setTimeout(pollLikes, document.hidden ? 5000 : 600);
}

$('likeStart').onclick = async () => {
  showMsg($('likeError'), '');
  if (!likeNovel) { showMsg($('likeError'), 'Pick a book first.'); return; }
  try {
    const s = await post('/api/likes/start', { novel: likeNovel, mode: likeMode });
    renderLikes(s);
    pollLikes();
  } catch (err) { showMsg($('likeError'), err.message); }
};
$('likeStop').onclick = async () => { await post('/api/likes/stop'); setTimeout(pollLikes, 300); };

/* ---------------- PWA ---------------- */
let installEvent = null;
const standalone = window.matchMedia('(display-mode: standalone)').matches || navigator.standalone;

if ('serviceWorker' in navigator) {
  window.addEventListener('load', () => navigator.serviceWorker.register('/sw.js').catch(() => {}));
}
window.addEventListener('beforeinstallprompt', (e) => { e.preventDefault(); installEvent = e; });
window.addEventListener('appinstalled', () => { installEvent = null; $('installBtn').classList.add('hidden'); toast('Installed'); });
if (standalone) $('installBtn').classList.add('hidden');

$('installBtn').onclick = async () => {
  const info = $('installInfo');
  if (installEvent) {
    installEvent.prompt();
    await installEvent.userChoice.catch(() => {});
    installEvent = null;
    return;
  }
  const ios = /iphone|ipad|ipod/i.test(navigator.userAgent);
  info.classList.remove('hidden');
  $('installInfoText').textContent = !window.isSecureContext
    ? 'Installing needs a secure (https) address. On localhost it works; over plain http on your Wi-Fi the browser hides the install option.'
    : ios ? 'On iPhone: tap Share, then "Add to Home Screen".'
    : 'Open your browser menu and choose "Install app" or "Add to Home screen".';
};


/* ---- edit one account's name and picture on Mobi ---- */
let pfEmail = '';
function openProfileEditor(a) {
  pfEmail = a.email;
  $('pfEmail').textContent = a.email;
  $('pfName').value = a.nickname || '';
  $('pfFile').value = '';
  $('pfPreview').hidden = true;
  showMsg($('pfMsg'), '');
  $('pfBox').classList.remove('hidden');
  $('pfBox').scrollIntoView({ behavior: 'smooth', block: 'nearest' });
}
$('pfClose').onclick = () => $('pfBox').classList.add('hidden');
$('pfFile').onchange = () => {
  const f = $('pfFile').files[0];
  if (!f) { $('pfPreview').hidden = true; return; }
  $('pfPreview').src = URL.createObjectURL(f); $('pfPreview').hidden = false;
};
$('pfSave').onclick = async () => {
  const m = $('pfMsg'); const f = $('pfFile').files[0];
  $('pfSave').disabled = true; m.className = 'note'; showMsg(m, 'Saving…');
  try {
    let image = '';
    if (f) {
      if (f.size > 5e6) throw new Error('Picture is too big (max 5 MB).');
      image = await new Promise((ok, bad) => { const r = new FileReader(); r.onload = () => ok(String(r.result).split(',')[1]); r.onerror = bad; r.readAsDataURL(f); });
    }
    await post('/api/accounts/profile', { email: pfEmail, nickname: $('pfName').value.trim(), image, imageName: f ? f.name : '' });
    m.className = 'note ok'; showMsg(m, 'Saved on Mobi.');
    loadAccounts();
  } catch (e) { m.className = 'note err'; showMsg(m, e.message); }
  finally { $('pfSave').disabled = false; }
};


/* ---- Settings as a menu of pages (no endless scroll) ---- */
const SET_PAGES = [
  { id: 'look', title: 'Appearance and behaviour', sub: 'Theme, notifications', titles: ['Appearance', 'Behaviour'] },
  { id: 'speed', title: 'Performance', sub: 'Retries, default views and concurrency', titles: ['Performance'] },
  { id: 'follow', title: 'Follow', sub: 'One worker or all', titles: ['Follow'] },
  { id: 'proxies', title: 'Proxies', sub: 'Your list, testing and cleaning', titles: ['Proxies'] },
  { id: 'license', title: 'License', sub: 'Status, key and this computer', titles: ['License'] },
  { id: 'newacct', title: 'New accounts', sub: 'Name prefix, domains, proxies, profile', titles: ['New accounts'] },
  { id: 'kuku', title: 'Mailbox account (kuku)', sub: 'The account that holds your mailboxes', titles: ['Mailbox account (kuku)'] },
  { id: 'login', title: 'App login', sub: 'Password and sign out', titles: ['App login'] },
  { id: 'logs', title: 'Logs', sub: 'Every failure, saved', titles: ['Logs'] },
  { id: 'workers', title: 'Export and import', sub: 'Workers as email:password', titles: ['Workers'] },
  { id: 'users', title: 'Users', sub: 'Add people, change IDs (admin only)', titles: ['Users'] },
  { id: 'app', title: 'App', sub: 'Install on your device', titles: ['App'] }
];
function buildSettingsMenu() {
  const pane = $('tab-settings');
  const kids = [...pane.children];
  kids.forEach((el, i) => {
    if (!el.classList.contains('group-title')) return;
    const page = SET_PAGES.find((p) => p.titles.includes(el.textContent.trim()));
    if (!page) return;
    el.dataset.sec = page.id; el.classList.add('sec-title');
    if (kids[i + 1]) kids[i + 1].dataset.sec = page.id;
  });
  $('setMenu').innerHTML = '';
  SET_PAGES.forEach((p) => {
    const b = document.createElement('button');
    b.type = 'button'; b.className = 'set-card'; b.dataset.page = p.id;
    b.innerHTML = '<span class="sc-text"><b></b></span><svg class="ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M9 5l7 7-7 7"/></svg>';
    b.querySelector('b').textContent = p.title;
    b.onclick = () => openSettingsPage(p.id);
    $('setMenu').appendChild(b);
  });
  openSettingsPage('');
}
function openSettingsPage(id) {
  const page = SET_PAGES.find((p) => p.id === id);
  $('tab-settings').querySelectorAll('[data-sec]').forEach((el) => el.classList.toggle('hidden', el.dataset.sec !== id));
  $('setMenu').classList.toggle('hidden', Boolean(id));
  $('setHero').classList.toggle('hidden', Boolean(id));
  $('setHead').classList.toggle('hidden', !id);
  if (page) $('setHeadTitle').textContent = page.title;
  window.scrollTo({ top: 0 });
}
$('setBack').onclick = () => openSettingsPage('');
buildSettingsMenu();

/* ---- Accounts: one page at a time on phones ---- */
function openAccountsPage(ap) {
  $('tab-accounts').dataset.ap = ap;
  $$('#acSwitch .seg').forEach((b) => b.classList.toggle('active', b.dataset.ap === ap));
  moveThumb($('acSwitch'));
}
$$('#acSwitch .seg').forEach((b) => (b.onclick = () => openAccountsPage(b.dataset.ap)));
$('tab-accounts').dataset.ap = 'create';

/* ---- Cards fold up on phones, so each page stays short ---- */
function makeAccordion(card, open) {
  const head = card.querySelector(':scope > .card-head');
  if (!head || card.classList.contains('acc')) return null;
  const body = document.createElement('div');
  body.className = 'card-body';
  [...card.children].filter((c) => c !== head).forEach((c) => body.appendChild(c));
  card.appendChild(body);
  card.classList.add('acc');
  const chev = document.createElement('span');
  chev.className = 'acc-chev';
  chev.innerHTML = '<svg class="ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M6 9l6 6 6-6"/></svg>';
  head.appendChild(chev);
  head.addEventListener('click', (e) => { if (!e.target.closest('button, a, input')) card.classList.toggle('collapsed'); });
  card.classList.toggle('collapsed', !open);
  return card;
}
function accSet(card, open) { if (card) card.classList.toggle('collapsed', !open); }
// run `fn` when an element stops being hidden
function onShown(el, fn) {
  new MutationObserver(() => { if (!el.classList.contains('hidden')) fn(); }).observe(el, { attributes: true, attributeFilter: ['class'] });
}
(function foldCards() {
  const dash = [...document.querySelectorAll('#tab-dashboard .cols article.card')];
  const [dTarget, dSend, dLive] = [makeAccordion(dash[0], true), makeAccordion(dash[1], false), makeAccordion(dash[2], false)];
  onShown($('selectedCard'), () => { accSet(dTarget, false); accSet(dSend, true); });
  onShown($('stopBtn'), () => { accSet(dSend, false); accSet(dLive, true); });
  const lk = [...document.querySelectorAll('#tab-likes .cols article.card')];
  const [lBook, lLike, lLive] = [makeAccordion(lk[0], true), makeAccordion(lk[1], false), makeAccordion(lk[2], false)];
  onShown($('likeSelected'), () => { accSet(lBook, false); accSet(lLike, true); });
  onShown($('likeStop'), () => { accSet(lLike, false); accSet(lLive, true); });
  // a manual episode id skips the search, so open the Send card when one is typed
  $('manualEpisodeInput').addEventListener('input', () => { if ($('manualEpisodeInput').value.trim()) accSet(dSend, true); });
})();

matchMedia('(prefers-color-scheme: dark)').addEventListener('change', () => { if (settings.theme === 'auto') applyTheme(); });

$('mkStart').onclick = async () => {
  const b = $('mkStart'), el = $('mkMsg');
  b.disabled = true;
  try {
    const r = await post('/api/accounts/create/start', {});
    el.className = 'note'; showMsg(el, r.result === 'missing' ? 'The instaddr folder was not found next to this one.' : 'Starting…');
    for (let n = 0; n < 8 && !mkReady; n++) { await new Promise((ok) => setTimeout(ok, 1500)); await loadCreateInfo(); }
  } catch (e) { el.className = 'note err'; showMsg(el, e.message); }
  b.disabled = false;
};

$$('#provSeg .seg').forEach((b) => (b.onclick = async () => {
  try {
    await post('/api/accounts/create/settings', { provider: b.dataset.prov });
    await loadCreateInfo();
    toast(b.dataset.prov === 'mailtm' ? 'Using mail.tm' : 'Using kuku');
  } catch (e) { toast(e.message); }
}));

$('domCheck').onclick = async () => {
  const b = $('domCheck'); b.disabled = true; b.textContent = 'Checking…';
  try {
    const r = await post('/api/accounts/create/check-domains', {});
    toast(r.blocked.length ? `${r.blocked.length} of ${r.checked} not accepted by Mobi` : `All ${r.checked} accepted`);
    await loadCreateInfo();
  } catch (e) { toast(e.message); }
  b.disabled = false; b.textContent = 'Check domains';
};

$('dbForm').onsubmit = async (e) => {
  e.preventDefault();
  const m = $('dbMsg'); showMsg(m, '');
  const id = $('dbId').value.trim(), password = $('dbPw').value;
  if (!id || !password) return showMsg(m, 'Type your ID and password.');
  $('dbGo').disabled = true; $('dbGo').textContent = 'Connecting…';
  try {
    const res = await fetch('/api/db/connect', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ id, password }) });
    const d = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(d.error || 'Could not connect.');
    $('dbPw').value = '';
    $('dbView').classList.add('hidden');
    await init();
  } catch (err) { showMsg(m, err.message); }
  finally { $('dbGo').disabled = false; $('dbGo').textContent = 'Connect'; }
};

/* Follow: pick one worker, or all of them */
async function fillFollowWorkers() {
  const sel = $('followWorker');
  if (!acctData && typeof loadAccounts === 'function') { try { await loadAccounts(); } catch {} }
  const list = (acctData && acctData.accounts ? acctData.accounts : []).filter((x) => x.status === 'ok');
  sel.innerHTML = '<option value="">All workers</option>';
  list.forEach((x) => { const o = document.createElement('option'); o.value = String(x.email).toLowerCase(); o.textContent = x.nickname ? `${x.nickname} · ${x.email}` : x.email; sel.appendChild(o); });
  if (settings.followWorker && !list.some((x) => String(x.email).toLowerCase() === settings.followWorker)) { const o = document.createElement('option'); o.value = settings.followWorker; o.textContent = settings.followWorker; sel.appendChild(o); }
  sel.value = settings.followWorker || '';
}
$('followWorker').onchange = () => { settings.followWorker = $('followWorker').value; saveSettings(); };

// Own profile: tapping Followers or Following opens that list in the Follow tab.
function openMyList(kind) {
  if (!profile || !profile.uid) return;
  const b = document.querySelector('[data-tab="follow"]'); if (b) b.click();
  setTimeout(() => { if (window.openFollowList) window.openFollowList(profile.uid, profile.nickname || profile.email || '', kind); }, 80);
}
$('profFollowersTile').onclick = () => openMyList('followers');
$('profFollowingTile').onclick = () => openMyList('follows');
