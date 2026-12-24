// Full setup backup. Bundles the config files that hold the accounts, the AI roles (with their keys
// and the saved Gemini cookie) and the app settings, so the whole setup can move to another machine.
// It deliberately leaves out .license.json, so the license check still runs normally after a restore:
// the machine keeps its own license, and a backup can never carry one in or bypass the check.
// Users and the auth secret also live in MongoDB (the source of truth); restoring onto the same
// database just resyncs. Import writes the files; the server must be restarted to load them.
const fs = require('fs');
const path = require('path');

// Config and setup only. Not: .license.json (license), and not the logs/stats/caches.
const FILES = ['.accounts.json', '.session.json', '.agents.json', '.grabber.json', '.langnames.json', '.create.json', '.gmail.json', '.auth.json'];

function exportAll() {
  const files = {};
  for (const name of FILES) {
    try { files[name] = JSON.parse(fs.readFileSync(path.join(__dirname, name), 'utf8')); } catch {}
  }
  return { app: 'kuku-backup', version: 1, at: Date.now(), files };
}

function importAll(obj) {
  if (!obj || obj.app !== 'kuku-backup' || !obj.files || typeof obj.files !== 'object') throw new Error('Not a KUKU backup file.');
  const restored = [];
  for (const name of FILES) {                 // only our known files, by this list; never .license.json
    if (!(name in obj.files)) continue;
    try { fs.writeFileSync(path.join(__dirname, name), JSON.stringify(obj.files[name], null, 2)); restored.push(name); } catch {}
  }
  if (!restored.length) throw new Error('The backup had nothing to restore.');
  return restored;
}

module.exports = { exportAll, importAll, FILES };
