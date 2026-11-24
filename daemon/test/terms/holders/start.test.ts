import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { setup, makeHost, writeAgent, readRec, endAll, until, pidAlive, screenShows } from './helpers.ts'

const { dirs, wire, mod } = await setup('start')
const started: { id: string; pid: number | null }[] = []
const made: any[] = []
after(async () => {
  for (const h of made) await endAll(h, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

function fresh(over: Record<string, any> = {}) {
  const h = makeHost(dirs, over)
  const holders = mod.openHolders(h.host as any)
  made.push(holders)
  return { ...h, holders }
}

function track(holders: any, id: string) {
  const meta = (() => { try { return JSON.parse(fs.readFileSync(wire.metaPathOf(id), 'utf8')) } catch { return null } })()
  started.push({ id, pid: meta?.pid ?? null })
}

const SID = '12345678-aaaa-bbbb-cccc-1234567890ab'

test('startTermSession: no Claude Code is a 409', () => {
  const { holders, calls } = fresh({ claude: null })
  assert.throws(() => holders.startTermSession({ sessionId: SID, cwd: dirs.work, args: [], env: {}, origin: 'hypernova' }), (e: any) => {
    assert.equal(e.message, 'Claude Code isn’t installed on this server.')
    assert.equal(e.status, 409)
    return true
  })
  assert.deepEqual(calls.log, [])
})

test('startTermSession: Claude Code (a stand-in) with its args at 100 by 34, the extra env, logged and debug-noted', async () => {
  const agent = writeAgent(dirs.work, 'claude-standin')
  const { holders, calls } = fresh({ claude: agent.file, app: 'Ghostty' })
  const id = holders.startTermSession({ sessionId: SID, cwd: dirs.work, args: ['--resume', SID], env: { FROM_SESSION: 'yes' }, origin: 'terminal' })
  assert.equal(await holders.waitFor(id), true)
  track(holders, id)
  assert.ok(await until(() => readRec(agent.rec) !== null))
  const rec = readRec(agent.rec)!
  assert.deepEqual(rec.argv, ['--resume', SID])
  assert.deepEqual(rec.sizes[0], [100, 34])
  assert.equal(rec.env.FROM_SESSION, 'yes')
  assert.equal(rec.env.HYPERNOVA_TERM, id)
  assert.equal(rec.env.TERM, 'xterm-256color')
  assert.equal(rec.env.HYPERNOVA_SUPPORT, undefined)
  assert.equal(fs.realpathSync(rec.cwd), fs.realpathSync(dirs.work))
  const meta = holders.info(id)!.meta
  assert.equal(meta.sessionId, SID)
  assert.equal(meta.origin, 'terminal')
  assert.deepEqual(meta.terminal, { app: 'Ghostty' })
  assert.deepEqual(calls.log, [['started shared terminal', id, 'for', '12345678', 'in', dirs.work]])
  assert.deepEqual(calls.debugProc, [[agent.file, ['--resume', SID], { term: id, session: SID }]])
  // Its end closes the debug record with the code, and not debugExit. The exit code 3 is the
  // stand-in's answer to "x": wait until it has drawn its ready line (it listens by then).
  assert.ok(await screenShows(holders, id, /READY claude-standin/))
  assert.equal(holders.pressKeys(id, 'x'), true)
  assert.ok(await until(() => calls.debugEnded.length === 1))
  assert.deepEqual(calls.debugEnded, [[{ term: id, session: SID }, 3]])
  assert.deepEqual(calls.debugExit, [])
})

test('startLoginTerm: no Claude Code is a 409 no_claude', () => {
  const { holders } = fresh({ claude: null })
  assert.throws(() => holders.startLoginTerm('subscription'), (e: any) => {
    assert.equal(e.message, 'Claude Code isn’t installed on this server.')
    assert.equal(e.status, 409)
    assert.equal(e.code, 'no_claude')
    return true
  })
})

test('startLoginTerm: auth login, in the home folder, 500 by 40, the provider env; endLoginTerms stops only sign-ins', async () => {
  const agent = writeAgent(dirs.work, 'login-standin')
  const { holders, calls } = fresh({ claude: agent.file, debug: false })
  const r = holders.startLoginTerm('subscription')
  started.push({ id: r.termId, pid: r.pid })
  assert.equal(typeof r.pid, 'number')
  assert.equal(await holders.waitFor(r.termId), true)
  assert.ok(await until(() => readRec(agent.rec) !== null))
  const rec = readRec(agent.rec)!
  assert.deepEqual(rec.argv, ['auth', 'login', '--claudeai'])
  assert.deepEqual(rec.sizes[0], [500, 40])
  assert.equal(rec.env.PROVIDER_ONLY, 'yes')
  assert.equal(fs.realpathSync(rec.cwd), fs.realpathSync(dirs.home))
  const meta = holders.info(r.termId)!.meta
  assert.equal(meta.origin, 'hypernova')
  assert.equal(meta.sessionId, null)
  assert.deepEqual(calls.log, [['started a sign-in terminal', r.termId]])

  const agent2 = writeAgent(dirs.work, 'console-standin')
  const { holders: h2 } = fresh({ claude: agent2.file })
  const r2 = h2.startLoginTerm('console')
  started.push({ id: r2.termId, pid: r2.pid })
  assert.equal(await h2.waitFor(r2.termId), true)
  assert.ok(await until(() => readRec(agent2.rec) !== null))
  assert.deepEqual(readRec(agent2.rec)!.argv, ['auth', 'login', '--console'])

  // A session holder that isn't a sign-in.
  const other = writeAgent(dirs.work, 'not-login')
  const s = holders.startHolder({ file: other.file, cwd: dirs.work, args: ['login', 'auth'], env: {}, cols: 80, rows: 24, origin: 'hypernova', sessionId: null, autoTrust: false })
  started.push(s)
  assert.equal(await holders.waitFor(s.id), true)

  // A fresh object (a restarted server) that knows none of them: only the sign-ins are stopped.
  const { holders: h3 } = fresh()
  h3.endLoginTerms()
  assert.ok(await until(() => !pidAlive(r.pid) && !pidAlive(r2.pid)))
  assert.equal(pidAlive(s.pid), true)
  assert.ok(await until(() => !holders.has(r.termId) && !h2.has(r2.termId)))
  assert.equal(holders.has(s.id), true)
})

test('startCodexTerm: unavailable without a binary or a socket', () => {
  for (const over of [{ codexBinary: null, codexSocket: '/tmp/x.sock' }, { codexBinary: '/tmp/x', codexSocket: null }]) {
    const { holders } = fresh(over)
    assert.throws(() => holders.startCodexTerm({ sessionId: null, cwd: dirs.work, args: [], origin: 'hypernova', autoTrust: true }), (e: any) => {
      assert.equal(e.status, 409)
      assert.equal(e.code, 'codex_unavailable')
      assert.equal(e.message, 'Codex isn’t reachable on this computer right now.')
      return true
    })
  }
})

test('startCodexTerm: the TUI arguments, a codex holder, logged with and without a session', async () => {
  const agent = writeAgent(dirs.work, 'codex-standin')
  const sockPath = path.join(dirs.root, 'codex.sock')
  const { holders, calls } = fresh({ codexBinary: agent.file, codexSocket: sockPath })
  const id = holders.startCodexTerm({ sessionId: null, cwd: dirs.work, args: ['--model', 'm'], origin: 'terminal', autoTrust: false, env: { CX: '1' } })
  track(holders, id)
  assert.equal(await holders.waitFor(id), true)
  started[started.length - 1].pid = holders.info(id)!.meta.pid
  assert.ok(await until(() => readRec(agent.rec) !== null))
  const rec = readRec(agent.rec)!
  assert.deepEqual(rec.argv, wire.codexTuiArgsFor(id, ['--model', 'm'], dirs.work))
  assert.deepEqual(rec.sizes[0], [100, 34])
  assert.equal(rec.env.CX, '1')
  assert.equal(holders.info(id)!.meta.agent, 'codex')
  assert.deepEqual(calls.log, [['started a codex terminal', id, '', 'in', dirs.work]])
  assert.equal(calls.debugProc.length, 1)
  const id2 = holders.startCodexTerm({ sessionId: SID, cwd: dirs.work, args: [], origin: 'hypernova', autoTrust: true })
  assert.equal(await holders.waitFor(id2), true)
  track(holders, id2)
  assert.deepEqual(calls.log[1], ['started a codex terminal', id2, 'for 12345678', 'in', dirs.work])
  assert.equal(holders.sessionOf(id2), SID)
})

test('openCodexTerminal: errors, a new TUI resuming the session, then the same holder again', async () => {
  const agent = writeAgent(dirs.work, 'codex-open')
  const threads = new Map([
    ['11111111-0000-0000-0000-000000000000', { cwd: dirs.work, started: true }],
    ['22222222-0000-0000-0000-000000000000', { cwd: dirs.work, started: false }],
  ])
  const { holders: none } = fresh({ threads, codexBinary: null, codexSocket: null })
  await assert.rejects(none.openCodexTerminal('33333333-0000-0000-0000-000000000000'), (e: any) => e.status === 404 && e.code === 'no_session' && e.message === 'That session no longer exists.')
  await assert.rejects(none.openCodexTerminal('22222222-0000-0000-0000-000000000000'), (e: any) => e.status === 409 && e.code === 'not_started' && e.message === 'Codex hasn’t started this conversation yet. Send a message first.')
  await assert.rejects(none.openCodexTerminal('11111111-0000-0000-0000-000000000000'), (e: any) => e.status === 409 && e.code === 'codex_unavailable')

  const { holders, sessions, host } = fresh({ threads, codexBinary: agent.file, codexSocket: path.join(dirs.root, 'cx.sock') })
  host.upsertSession('11111111-0000-0000-0000-000000000000', { workFolder: dirs.work })
  const id = await holders.openCodexTerminal('11111111-0000-0000-0000-000000000000')
  track(holders, id)
  assert.equal(holders.has(id), true)
  assert.ok(await until(() => readRec(agent.rec) !== null))
  assert.deepEqual(readRec(agent.rec)!.argv.slice(0, 2), ['resume', '--remote'])
  assert.ok(readRec(agent.rec)!.argv.includes('11111111-0000-0000-0000-000000000000'))
  assert.equal(sessions.get('11111111-0000-0000-0000-000000000000').tty.ref, id)
  assert.equal(await holders.openCodexTerminal('11111111-0000-0000-0000-000000000000'), id)
})

test('openCodexTerminal: a TUI that never comes up is terminal_busy', async () => {
  const agent = writeAgent(dirs.work, 'codex-never')
  const threads = new Map([['44444444-0000-0000-0000-000000000000', { cwd: path.join(dirs.root, 'no-such-folder'), started: true }]])
  const { holders } = fresh({ threads, codexBinary: agent.file, codexSocket: path.join(dirs.root, 'cx.sock') })
  await assert.rejects(holders.openCodexTerminal('44444444-0000-0000-0000-000000000000'), (e: any) =>
    e.status === 409 && e.code === 'terminal_busy' && e.message === 'The terminal didn’t start. Try again in a moment.')
  // The spec file it left (with an environment in it) is cleaned up by a scan once it is stale.
  for (const f of fs.readdirSync(wire.termsDir)) if (f.endsWith('.spec')) fs.rmSync(path.join(wire.termsDir, f))
})

test('sharedTerminalsAvailable: loads the library once; a failure is logged once; needs Claude Code', async () => {
  const { holders, calls, cfg } = fresh({ claude: '/x/claude-standin' })
  assert.equal(await holders.sharedTerminalsAvailable(), true)
  assert.equal(await holders.sharedTerminalsAvailable(), true)
  assert.equal(calls.loadPty, 1)
  cfg.claude = null
  assert.equal(await holders.sharedTerminalsAvailable(), false)
  assert.equal(calls.loadPty, 1)

  const bad = fresh({ claude: '/x/claude-standin', ptyFails: true })
  assert.equal(await bad.holders.sharedTerminalsAvailable(), false)
  assert.equal(await bad.holders.sharedTerminalsAvailable(), false)
  assert.equal(bad.calls.loadPty, 1)
  assert.equal(bad.calls.log.length, 1)
  assert.equal(bad.calls.log[0][0], 'shared terminals unavailable: node-pty failed to load')
  assert.match(String((bad.calls.log[0][1] as Error).message), /no pty here/)
})
