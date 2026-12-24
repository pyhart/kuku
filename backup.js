// Full setup backup, by feature. The user ticks what to export, and on import ticks what to restore
// (like Tachiyomi). Each category is a group of config files. .license.json is never touched, so the
// machine keeps its own license and the license check still runs; a backup can never carry one in.
// Users and the auth secret also live in MongoDB (the source of truth); restoring onto the same
// database just resyncs. Import writes the files; the server must be restarted to load them.
const fs = require('fs');
const path = require('path');

// Each feature maps to the config files that hold it. Never includes .license.json or logs/caches.
const CATEGORIES = [
  { key: 'ai', label: 'AI accounts (roles, keys, Gemini login)', files: ['.agents.json'] },
  { key: 'accounts', label: 'Mobi accounts', files: ['.accounts.json', '.session.json'] },
  { key: 'grabber', label: 'Grabber settings', files: ['.grabber.json', '.langnames.json'] },
  { key: 'mail', label: 'Mailbox and Gmail for new accounts', files: ['.create.json', '.gmail.json'] },
  { key: 'users', label: 'App users and passwords', files: ['.auth.json'] },
];

function catsFor(keys) {
  const set = Array.isArray(keys) && keys.length ? new Set(keys) : null;
  return CATEGORIES.filter((c) => !set || set.has(c.key));
}

// Export only the chosen categories (all when keys is empty/absent). Lists which categories actually had data.
function exportAll(keys) {
  const files = {};
  const categories = [];
  for (const c of catsFor(keys)) {
    let any = false;
    for (const name of c.files) {
      try { files[name] = JSON.parse(fs.readFileSync(path.join(__dirname, name), 'utf8')); any = true; } catch {}
    }
    if (any) categories.push(c.key);
  }
  return { app: 'kuku-backup', version: 2, at: Date.now(), categories, files };
}

// Restore only the chosen categories, and only the files that are actually in the backup.
function importAll(obj, keys) {
  if (!obj || obj.app !== 'kuku-backup' || !obj.files || typeof obj.files !== 'object') throw new Error('Not a KUKU backup file.');
  const restored = [];
  for (const c of catsFor(keys)) {
    for (const name of c.files) {
      if (!(name in obj.files)) continue;        // only our known files, by this list; never .license.json
      try { fs.writeFileSync(path.join(__dirname, name), JSON.stringify(obj.files[name], null, 2)); restored.push(name); } catch {}
    }
  }
  if (!restored.length) throw new Error('Nothing selected was in the backup.');
  return restored;
}

const catalog = () => CATEGORIES.map(({ key, label }) => ({ key, label }));

module.exports = { exportAll, importAll, catalog, CATEGORIES };
