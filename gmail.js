// Gmail as the mailbox for new accounts. Every new account gets its own plus address
// (name+k2@gmail.com), all mail lands in one inbox, and the verification code is read
// over IMAP with a Google app password. The settings live in .gmail.json (git-ignored).
const fs = require('fs');
const path = require('path');
const tls = require('tls');

const FILE = path.join(__dirname, '.gmail.json');
const load = () => { try { return JSON.parse(fs.readFileSync(FILE, 'utf8')); } catch { return {}; } };
const store = (c) => fs.writeFileSync(FILE, JSON.stringify(c, null, 2));

function status() {
  const c = load();
  return { has: Boolean(c.email && c.password), email: c.email || '', next: c.next || 2, tag: c.tag || 'k', use: Boolean(c.use) };
}

// A tiny IMAP client: one TLS connection, one command at a time.
function connect(user, pass) {
  return new Promise((resolve, reject) => {
    const sock = tls.connect(993, 'imap.gmail.com', { servername: 'imap.gmail.com' });
    let buf = '', n = 0, pending = null, greeted = false;
    const fail = (e) => { if (pending) { pending.reject(e); pending = null; } else reject(e); };
    sock.setTimeout(30000, () => { sock.destroy(); fail(new Error('Gmail did not answer in time.')); });
    sock.on('error', fail);
    sock.on('data', (d) => {
      buf += d.toString('latin1');
      if (!greeted) { if (/\r\n/.test(buf)) { greeted = true; buf = ''; step(); } return; }
      if (pending) {
        const m = buf.match(new RegExp('(?:^|\\r\\n)' + pending.tag + ' (OK|NO|BAD)([^\\r\\n]*)'));
        if (m) { const p = pending; pending = null; const text = buf; buf = ''; m[1] === 'OK' ? p.resolve(text) : p.reject(new Error(m[2].trim() || 'Gmail refused')); }
      }
    });
    const cmd = (line) => new Promise((res, rej) => { const tag = 'A' + (++n); pending = { tag, resolve: res, reject: rej }; sock.write(tag + ' ' + line + '\r\n'); });
    const q = (s) => '"' + String(s).replace(/(["\\])/g, '\\$1') + '"';
    async function step() {
      try { await cmd('LOGIN ' + q(user) + ' ' + q(pass)); await cmd('SELECT INBOX'); resolve({ cmd, q, close: () => { try { sock.end(); } catch {} } }); }
      catch (e) { sock.destroy(); reject(new Error(/AUTHENTICATIONFAILED|Invalid credentials|LOGIN/i.test(e.message) ? 'Gmail did not accept this address and app password.' : e.message)); }
    }
  });
}

const qpDecode = (s) => s.replace(/=\r?\n/g, '').replace(/=([0-9A-Fa-f]{2})/g, (_, h) => String.fromCharCode(parseInt(h, 16)));
function bodyText(raw) {
  let t = raw;
  if (/Content-Transfer-Encoding:\s*base64/i.test(t)) {
    t = t.replace(/Content-Transfer-Encoding:\s*base64[\s\S]*?\r?\n\r?\n([A-Za-z0-9+/=\r\n]+)/gi, (_, b) => '\n' + Buffer.from(b.replace(/\s/g, ''), 'base64').toString('utf8') + '\n');
  }
  if (/Content-Transfer-Encoding:\s*quoted-printable/i.test(t)) t = qpDecode(t);
  return t.replace(/<style[\s\S]*?<\/style>/gi, ' ').replace(/<[^>]+>/g, ' ').replace(/&nbsp;/g, ' ');
}
function codeIn(text) {
  const near = text.match(/(?:code|c\xF3digo|c\xF4digo|kode|otp|v\xE9rification|verification|m\xE3|m\u00E3)[^0-9]{0,60}(\d{4,6})(?!\d)/i);
  if (near) return near[1];
  const all = [...text.matchAll(/(?<![\d.\-:])(\d{4,6})(?![\d.\-:])/g)].map((m) => m[1]).filter((x) => !/^(19|20)\d\d$/.test(x));
  return all[0] || '';
}

async function save(email, password) {
  email = String(email || '').trim().toLowerCase();
  password = String(password || '').replace(/\s+/g, '');
  if (!/^[a-z0-9.]+@gmail\.com$/.test(email)) throw new Error('Use a Gmail address (name@gmail.com).');
  if (password.length < 12) throw new Error('Paste the 16 letter app password from Google.');
  const s = await connect(email, password);
  s.close();
  const c = load();
  store({ ...c, email, password, next: c.next || 2, tag: c.tag || 'k', use: true });
  return status();
}
function remove() { try { fs.unlinkSync(FILE); } catch {} return status(); }
function setUse(on) { const c = load(); if (!c.email) throw new Error('Add the Gmail address first.'); store({ ...c, use: Boolean(on) }); return status(); }
function enabled() { const c = load(); return Boolean(c.use && c.email && c.password); }

// The next unused plus address, e.g. jini96x+k2@gmail.com.
function nextAlias() {
  const c = load();
  if (!c.email) throw new Error('Gmail is not set up.');
  const [name, dom] = c.email.split('@');
  const n = c.next || 2;
  store({ ...c, next: n + 1 });
  return `${name}+${c.tag || 'k'}${n}@${dom}`;
}

// Wait for the newest mail sent to this exact address and return the code in it.
async function waitOtp(alias, { timeout = 120 } = {}) {
  const c = load();
  if (!c.email || !c.password) throw new Error('Gmail is not set up.');
  const s = await connect(c.email, c.password);
  try {
    // An open IMAP session only sees mail that arrived before it connected until it is poked, so refresh first.
    const uids = async () => (await s.cmd('NOOP'), ((await s.cmd('UID SEARCH TO ' + s.q(alias))).match(/\* SEARCH([\d ]*)/) || [, ''])[1].trim().split(/\s+/).filter(Boolean).map(Number));
    const before = Math.max(0, ...(await uids()));
    const end = Date.now() + timeout * 1000;
    while (Date.now() < end) {
      await new Promise((r) => setTimeout(r, 5000));
      const now = (await uids()).filter((u) => u > before);
      if (now.length) {
        const raw = await s.cmd('UID FETCH ' + Math.max(...now) + ' (BODY.PEEK[])');
        const code = codeIn(bodyText(raw));
        if (code) return code;
      }
    }
    throw new Error('No code arrived at ' + alias + ' in time.');
  } finally { s.close(); }
}

// For testing the reader on a mail that is already in the inbox.
async function lastCode(alias) {
  const c = load();
  const s = await connect(c.email, c.password);
  try {
    const list = ((await s.cmd('UID SEARCH TO ' + s.q(alias))).match(/\* SEARCH([\d ]*)/) || [, ''])[1].trim().split(/\s+/).filter(Boolean).map(Number);
    if (!list.length) return '';
    return codeIn(bodyText(await s.cmd('UID FETCH ' + Math.max(...list) + ' (BODY.PEEK[])')));
  } finally { s.close(); }
}

module.exports = { status, save, remove, setUse, enabled, nextAlias, waitOtp, lastCode };
