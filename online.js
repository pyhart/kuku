// npm run online  ->  starts the app on this computer and keeps it reachable from https://mobi-suite.pages.dev.
// No browser window is opened (add --open if you want one). If this computer is not connected to your database yet, it asks for your ID and password right here.
process.env.MOBI_RELAY = '1';
const { spawn, execSync } = require('child_process');
const port = process.env.PORT || 8799;
const open = process.argv.includes('--open');

// If the app is already listening on this port, stop it first, so starting again just restarts it.
freePort(port);

(async () => {
  try { await require('./connect').connect(); } catch (e) { console.log(e.message); }
  require('./server');
  if (open) openPage();
})();

function freePort(p) {
  try {
    if (process.platform === 'win32') {
      const out = execSync('netstat -ano -p tcp', { encoding: 'utf8' });
      const pids = new Set();
      for (const line of out.split(/\r?\n/)) {
        if (line.includes(`:${p} `) && /LISTENING/.test(line)) {
          const m = line.match(/(\d+)\s*$/);
          if (m) pids.add(m[1]);
        }
      }
      for (const pid of pids) { if (pid !== String(process.pid)) { try { execSync(`taskkill /PID ${pid} /F /T`, { stdio: 'ignore' }); } catch {} } }
      if (pids.size) sleep(1200);
    } else {
      const out = execSync(`lsof -ti tcp:${p} -sTCP:LISTEN || true`, { encoding: 'utf8' });
      const pids = out.split(/\s+/).filter(Boolean);
      for (const pid of pids) { if (pid !== String(process.pid)) { try { process.kill(Number(pid), 'SIGKILL'); } catch {} } }
      if (pids.length) sleep(1200);
    }
  } catch {}
}
function sleep(ms) { try { Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms); } catch {} }
function openPage() {
  setTimeout(() => {
    const url = `http://localhost:${port}`;
    try {
      if (process.platform === 'win32') spawn('cmd', ['/c', 'start', '', url], { stdio: 'ignore', detached: true }).unref();
      else if (process.platform === 'darwin') spawn('open', [url], { stdio: 'ignore', detached: true }).unref();
      else spawn('xdg-open', [url], { stdio: 'ignore', detached: true }).on('error', () => {}).unref();
    } catch {}
  }, 1500);
}
