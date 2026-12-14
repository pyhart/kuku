// Follow / unfollow people and comment on a book with many worker accounts, one after another per account.
// The main account is never in the account list that comes in here.
const mt = require('./mt');
const { ProxyPool } = require('./proxy');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const blank = () => ({ running: false, kind: '', phase: 'idle', targets: [], accountsTotal: 0, accountsDone: 0, actionsTotal: 0, actionsDone: 0, ok: 0, already: 0, failed: 0, reasons: {}, error: '', startedAt: 0, finishedAt: 0, label: '' });
let state = blank();
let stopFlag = false;

function getState() {
  const s = { ...state, reasons: Object.entries(state.reasons).sort((a, b) => b[1] - a[1]).map(([label, count]) => ({ label, count })) };
  s.elapsedMs = state.startedAt ? (state.finishedAt || Date.now()) - state.startedAt : 0;
  return s;
}
const bump = (l) => { state.reasons[l] = (state.reasons[l] || 0) + 1; };

function reasonOf(r) {
  const m = String(r.message || '').toLowerCase();
  if (r.network) return 'Network error or timeout';
  if (r.status === 429 || /too many|frequent|rate/.test(m)) return 'Rate limited';
  if (r.status >= 500) return `Server error (HTTP ${r.status})`;
  if (/permission|forbidden|not allowed|restrict/.test(m) || r.status === 403) return 'Not allowed right now (Mobi follow limit or restriction, try later)';
  if (/token|login|auth|expired|sign in/.test(m)) return 'Session rejected (log this account in again)';
  return r.message ? `Rejected: ${r.message.slice(0, 70)}` : 'Rejected by the server';
}

async function withRoute(pool, fn) {
  if (!pool) return fn(undefined);
  const it = pool.pick();
  if (!it) return fn(undefined);
  try { const out = await fn(pool.agentOf(it)); pool.good(it); return out; }
  catch (e) { pool.bad(it, true); throw e; }
}

async function once(pool, fn) {
  let last = { ok: false, network: true, message: '' };
  for (let attempt = 0; attempt < 3 && !stopFlag; attempt++) {
    try { last = await withRoute(pool, fn); } catch (e) { last = { ok: false, network: true, message: e.message }; }
    if (last.ok) return last;
    if (!(last.network || last.status === 429 || last.status >= 500)) break;
    await sleep(500 * 2 ** attempt + Math.random() * 400);
  }
  return last;
}

// opts: { kind: 'follow'|'unfollow'|'comment', accounts, targets:[{id,name}], comment:{contentId, episodeId, commentId, texts:[]}, proxy, concurrency }
async function start(opts) {
  if (state.running) return false;
  const { kind, accounts, targets = [], comment, proxy } = opts;
  stopFlag = false;
  state = blank();
  const perAccount = kind === 'comment' ? 1 : targets.length;
  Object.assign(state, { running: true, kind, phase: 'working', targets: targets.slice(0, 8), accountsTotal: accounts.length, actionsTotal: accounts.length * perAccount, startedAt: Date.now(), label: kind === 'comment' ? (comment.title || '') : (targets.length === 1 ? targets[0].name : `${targets.length} people`) });
  const pool = proxy && proxy.list && proxy.list.length ? new ProxyPool(proxy) : null;
  const queue = accounts.map((acct, i) => ({ acct, i }));
  (async () => {
    try {
      const lanes = Math.min(opts.concurrency || 8, queue.length);
      await Promise.all(Array.from({ length: lanes }, async () => {
        while (queue.length && !stopFlag) {
          const { acct, i } = queue.shift();
          const jobs = kind === 'comment' ? [null] : targets;
          for (const t of jobs) {
            if (stopFlag) break;
            const act = async () => {
              let r;
              if (kind === 'followunfollow') {
                // follow, then unfollow straight away: the person is notified of the follow, and the list stays clean
                r = await once(pool, (agent) => mt.follow(acct.token, t.id, agent, acct.device));
                if (r.ok || /already|exist/i.test(r.message || '')) { await sleep(300 + Math.random() * 400); const u = await once(pool, (agent) => mt.unfollow(acct.token, t.id, agent, acct.device)); if (!u.ok) r = u; else r = { ok: true }; }
              }
              else if (kind === 'follow') r = await once(pool, (agent) => mt.follow(acct.token, t.id, agent, acct.device));
              else if (kind === 'unfollow') r = await once(pool, (agent) => mt.unfollow(acct.token, t.id, agent, acct.device));
              else {
                const text = comment.texts[i % comment.texts.length];
                r = await once(pool, (agent) => mt.postComment(acct.token, { contentId: comment.contentId, episodeId: comment.episodeId, commentId: comment.commentId, content: text }, agent, acct.device));
              }
              return r;
            };
            let r = await act();
            // A stale token heals itself: sign in again with the saved password once, then retry this action.
            if (!r.ok && /Session rejected/.test(reasonOf(r)) && opts.relogin && !acct._relogged) {
              acct._relogged = true;
              try { if (await opts.relogin(acct)) r = await act(); } catch {}
            }
            state.actionsDone++;
            if (r.ok) state.ok++;
            else if (/already|exist/i.test(r.message || '')) state.already++;
            else {
              state.failed++;
              const why = reasonOf(r); bump(why);
              if (state.failed === 1 || state.failed % 25 === 0) require('./logs').add(kind, why, { email: acct.email });
              if (/Session rejected|Not allowed right now/.test(why)) { const left = jobs.length - jobs.indexOf(t) - 1; state.failed += left; state.actionsDone += left; break; }
            }
            await sleep(80 + Math.random() * 120);
          }
          state.accountsDone++;
        }
      }));
      state.phase = stopFlag ? 'stopped' : 'done';
    } catch (e) { state.phase = 'error'; state.error = e.message || 'Failed'; }
    finally { state.running = false; state.finishedAt = Date.now(); if (pool) pool.destroy(); }
  })();
  return true;
}

function stop() { stopFlag = true; }
module.exports = { start, stop, getState };
