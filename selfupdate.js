// Backend self-update: report the running version, and pull the latest code from GitHub then
// let the supervisor (kuku-start.cmd on the always-on PC) relaunch the process with the new code.
// A bundled backend (the one inside the Android app) has no git repo, so it reports that instead.
const { execFile } = require('child_process');
const { promisify } = require('util');
const run = promisify(execFile);
const DIR = __dirname;

async function git(args) {
  const { stdout } = await run('git', ['-C', DIR, ...args], { timeout: 25000, env: { ...process.env, GIT_TERMINAL_PROMPT: '0', GCM_INTERACTIVE: 'never' } });
  return String(stdout || '').trim();
}

async function version() {
  try {
    const sha = await git(['rev-parse', '--short', 'HEAD']);
    const date = await git(['log', '-1', '--format=%cd', '--date=format:%Y-%m-%d %H:%M']);
    const subject = await git(['log', '-1', '--format=%s']);
    const branch = await git(['rev-parse', '--abbrev-ref', 'HEAD']);
    return { repo: true, sha, date, subject, branch };
  } catch {
    return { repo: false, sha: '', date: '', subject: 'Bundled build (updates with the app)', branch: '' };
  }
}

// Pull origin/main fast-forward only. If the code changed, exit shortly after replying so the
// keepalive relaunches the fresh code. Returns a short status for the app to show.
async function update() {
  let before;
  try { before = await git(['rev-parse', '--short', 'HEAD']); }
  catch { return { ok: false, message: 'This backend is bundled inside the app and updates when you install a new app build, not from GitHub.' }; }
  try { await git(['fetch', 'origin', 'main']); }
  catch (e) { return { ok: false, message: 'Could not reach GitHub: ' + (e.stderr || e.message || e) }; }
  try { await git(['pull', '--ff-only', 'origin', 'main']); }
  catch (e) { return { ok: false, message: 'Update failed: ' + (e.stderr || e.message || e) }; }
  const after = await git(['rev-parse', '--short', 'HEAD']);
  const changed = before !== after;
  if (changed) setTimeout(() => process.exit(0), 800);   // supervisor restarts the process with the new code
  return { ok: true, updated: changed, before, after, message: changed ? `Updated ${before} to ${after}. Restarting the backend...` : 'Already on the latest version.' };
}

module.exports = { version, update };
