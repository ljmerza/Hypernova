import { scratch } from './env.ts'
import { describe, test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import http from 'node:http'
import path from 'node:path'
import { WebSocketServer } from 'ws'
import { termsDir, metaPathOf, codexBridgePathOf, freshKeeperId } from '../../src/termkeep/wire.ts'
import { codexStateFile, agentConfigDir } from '../../src/termkeep/host.ts'
import { sessionIdFromArgs, terminalFromEnv, ageText, isInteractive, RESET_MODES } from '../../src/termkeep/hn.ts'
import {
  launch, agentSpec, HolderPeer, sleep, until, alive, waitGone, tmpFile, events, wrapper, hnPty, hnPlain,
} from './helpers.ts'

const CLEAR = '\x1b[H\x1b[2J\x1b[3J'
const dim = (s: string) => `\x1b[2m${s}\x1b[0m`

after(() => {
  for (const f of fs.readdirSync(termsDir)) {
    if (!f.endsWith('.json')) continue
    try {
      const m = JSON.parse(fs.readFileSync(path.join(termsDir, f), 'utf8'))
      if (m.pid !== process.pid) process.kill(m.pid, 'SIGKILL')
    } catch {}
  }
})

function metaOf(id: string): any {
  try { return JSON.parse(fs.readFileSync(metaPathOf(id), 'utf8')) } catch { return null }
}

/** A folder marked as the daemon's own (term/hidden.ts). */
function hiddenFolder(): string {
  const d = fs.mkdtempSync(path.join(scratch, 'hid-'))
  fs.writeFileSync(path.join(d, '.hypernova-hidden'), '')
  return d
}

/** A separate state folder with hand-written meta files (pid = this process, so they look alive). */
function stubState(metas: any[], registry: Record<string, object> = {}): Record<string, string> {
  const dir = fs.mkdtempSync(path.join(scratch, 'fake-'))
  fs.mkdirSync(path.join(dir, 'terms'), { recursive: true })
  fs.mkdirSync(path.join(dir, 'agent', 'sessions'), { recursive: true })
  for (const m of metas) fs.writeFileSync(path.join(dir, 'terms', `${m.id}.json`), JSON.stringify(m))
  for (const [pid, r] of Object.entries(registry)) fs.writeFileSync(path.join(dir, 'agent', 'sessions', `${pid}.json`), JSON.stringify(r))
  return { HYPERNOVA_SUPPORT: dir, CLAUDE_CONFIG_DIR: path.join(dir, 'agent') }
}

function meta(over: object): any {
  return {
    v: 1, id: freshKeeperId(), pid: process.pid, childPid: null, cwd: '/tmp/proj', args: [], origin: 'terminal', sessionId: null,
    createdAt: Date.now(), terminal: { app: null }, title: '', tty: 0, phone: 0, ...over,
  }
}

async function liveKeeper(folder: string, opts: object = {}, over: object = {}) {
  const cwd = path.join(scratch, folder)
  fs.mkdirSync(cwd, { recursive: true })
  const ev = tmpFile('ev')
  const k = await launch(agentSpec('echo', { events: ev, ...opts }, { cwd, ...over }))
  await until(() => metaOf(k.id)?.childPid, 3000, 'meta with child')
  return { ...k, ev, evs: () => events(ev) }
}

async function stopKeeper(k: { id: string; pid: number }) {
  try { process.kill(k.pid, 'SIGTERM') } catch {}
  await waitGone(k.pid)
}

describe('hn pieces', () => {
  test('session id from args', () => {
    const u = '0123abcd-0123-4567-89ab-0123456789ab'
    assert.equal(sessionIdFromArgs(['--session-id', 'abc']), 'abc')
    assert.equal(sessionIdFromArgs(['x', '--session-id=def']), 'def')
    assert.equal(sessionIdFromArgs(['--session-id']), null)
    assert.equal(sessionIdFromArgs(['-r', u]), u)
    assert.equal(sessionIdFromArgs(['--resume', u, '-m', 'x']), u)
    assert.equal(sessionIdFromArgs(['--resume', u, '--fork-session']), null)
    assert.equal(sessionIdFromArgs(['--resume', 'short']), null)
    assert.equal(sessionIdFromArgs(['--resume']), null)
    assert.equal(sessionIdFromArgs([]), null)
  })

  test('terminal app detection', () => {
    assert.deepEqual(terminalFromEnv({ ALACRITTY_SOCKET: '/s', KITTY_WINDOW_ID: '1' }), { app: 'alacritty', socket: '/s' })
    assert.deepEqual(terminalFromEnv({ ALACRITTY_WINDOW_ID: '3' }), { app: 'alacritty', socket: null })
    assert.deepEqual(terminalFromEnv({ ALACRITTY_LOG: '/l' }), { app: 'alacritty', socket: null })
    assert.deepEqual(terminalFromEnv({ KITTY_WINDOW_ID: '1', TERM_PROGRAM: 'vscode' }), { app: 'kitty' })
    const map: Record<string, string> = {
      Apple_Terminal: 'terminal', 'iTerm.app': 'iterm', ghostty: 'ghostty', WezTerm: 'wezterm', vscode: 'vscode', WarpTerminal: 'warp',
    }
    for (const [k, v] of Object.entries(map)) assert.deepEqual(terminalFromEnv({ TERM_PROGRAM: k }), { app: v })
    assert.deepEqual(terminalFromEnv({ TERM_PROGRAM: 'tmux' }), { app: null })
    assert.deepEqual(terminalFromEnv({}), { app: null })
  })

  test('age text', () => {
    assert.equal(ageText(0), '0s')
    assert.equal(ageText(89_000), '89s')
    assert.equal(ageText(90_000), '2m')
    assert.equal(ageText(89 * 60_000), '89m')
    assert.equal(ageText(90 * 60_000), '2h')
    assert.equal(ageText(35 * 3600_000), '35h')
    assert.equal(ageText(36 * 3600_000), '2d')
    assert.equal(ageText(10 * 86400_000), '10d')
  })

  test('what is interactive', () => {
    assert.equal(isInteractive([]), true)
    assert.equal(isInteractive(['fix the bug']), true)
    assert.equal(isInteractive(['--model', 'x']), true)
    assert.equal(isInteractive(['config']), false)
    assert.equal(isInteractive(['x', '--output-format=json']), false)
  })
})

describe('hn without a terminal', () => {
  test('run and run-codex exit 97, attach exits 2, help', async () => {
    assert.equal((await hnPlain(['run'])).code, 97)
    assert.equal((await hnPlain(['run-codex'])).code, 97)
    const a = await hnPlain(['attach'])
    assert.equal(a.code, 2)
    assert.equal(a.stderr, '`hn attach` has to run in a terminal.\n')
    assert.equal((await hnPlain(['a', 'x'])).code, 2)
    const h = await hnPlain([])
    assert.match(h.stdout, /hn run/)
    assert.match((await hnPlain(['bogus'])).stdout, /hn attach/)
  })

  test('ls with none running', async () => {
    const r = await hnPlain(['ls'], { env: stubState([]) })
    assert.equal(r.code, 0)
    assert.equal(r.stdout, 'No shared terminals are running.\n')
    const r2 = await hnPlain(['list'], { env: stubState([meta({ pid: 999999 }), meta({ cwd: hiddenFolder() }), { id: 'nopid' }]) })
    assert.equal(r2.stdout, 'No shared terminals are running.\n')
  })

  test('ls output exactly', async () => {
    const now = Date.now()
    const env = stubState([
      meta({ id: 'aaaaaaaaaa', cwd: '/x/oldest', createdAt: now - 3 * 86400_000 }),
      meta({ id: 'bbbbbbbbbb', cwd: '/x/proj', createdAt: now - 30_000, tty: 1, sessionId: 'fedcba98-7654' }),
      meta({ id: 'cccccccccc', cwd: '/x/codexy', createdAt: now - 45 * 60_000, phone: 2, agent: 'codex', childPid: 4242, sessionId: 'thread-123456789' }),
      meta({ id: 'dddddddddd', cwd: '/x/a-very-long-folder-name-indeed', createdAt: now - 5 * 3600_000, tty: 2, phone: 1, childPid: 4343, sessionId: 'old' }),
    ], { 4242: { sessionId: 'ignored-for-codex' }, 4343: { sessionId: '11112222-from-registry' } })
    const r = await hnPlain(['ls'], { env })
    assert.equal(r.code, 0)
    // The age is read a moment after this test made the row: under load it's a second or two more.
    assert.equal(r.stdout.replace(/  3\ds  window open/, '  30s  window open'), [
      'bbbbbbbbbb  proj                  30s  window open  (session fedcba98)',
      'cccccccccc  codex  codexy                45m  no window, on a phone  (session thread-1)',
      'dddddddddd  a-very-long-folder-name-indeed   5h  window open, on a phone  (session 11112222)',
      'aaaaaaaaaa  oldest                 3d  no window',
      '',
    ].join('\n'))
  })
})

describe('hn run', () => {
  test('exit 97 for everything that is not an interactive session', async () => {
    fs.writeFileSync(path.join(scratch, 'claude-commands.json'), JSON.stringify(['newcmd']))
    const prog = wrapper('claude', 'echo')
    const cases: string[][] = [
      ...'agents attach auth auto-mode doctor gateway import install logs mcp plugin plugins purge respawn rm setup-token stop kill ultrareview update upgrade config migrate-installer newcmd'
        .split(' ').map(c => [c]),
      ['-p', 'hi'], ['x', '--print'], ['-v'], ['--version'], ['-h'], ['--help'], ['--bg'], ['--background'],
      ['--output-format=json'], ['--output-format', 'json'], ['--input-format', 'stream-json'],
    ]
    for (let i = 0; i < cases.length; i += 8) {
      const runs = await Promise.all(cases.slice(i, i + 8).map(c => hnPty(['run', ...c], { env: { HYPERNOVA_CLAUDE: prog } })))
      const codes = await Promise.all(runs.map(r => r.exited()))
      codes.forEach((code, j) => assert.equal(code, 97, JSON.stringify(cases[i + j])))
    }
    // no program
    const none = await hnPty(['run'], { env: { HYPERNOVA_CLAUDE: undefined, PATH: '/nonexistent' } })
    assert.equal(await none.exited(), 97)
    fs.unlinkSync(path.join(scratch, 'claude-commands.json'))
  })

  test('starts, attaches, passes args, keys and the exit code', async () => {
    const ev = tmpFile('ev')
    const prog = wrapper('claude', 'echo', { events: ev })
    const cwd = path.join(scratch, 'runproj')
    fs.mkdirSync(cwd, { recursive: true })
    const r = await hnPty(['run', '--session-id', 'sid-1', 'hello world'], { env: { HYPERNOVA_CLAUDE: prog, KITTY_WINDOW_ID: '7' }, cwd, cols: 90, rows: 25 })
    await r.waitFor('READY 90x25')
    await r.waitFor('ARGS:["--session-id","sid-1","hello world"]')
    assert.ok(!r.out.includes(CLEAR))
    await until(() => fs.readdirSync(termsDir).some(f => f.endsWith('.json') && JSON.parse(fs.readFileSync(path.join(termsDir, f), 'utf8')).cwd === cwd && JSON.parse(fs.readFileSync(path.join(termsDir, f), 'utf8')).tty === 1))
    const ls = await hnPlain(['ls'])
    const line = ls.stdout.split('\n').find(l => l.includes('runproj'))!
    assert.match(line, /^[0-9a-f]{10}  runproj {14} +\d+s  window open  \(session sid-1\)$/)
    const id = line.slice(0, 10)
    const m = metaOf(id)
    assert.equal(m.origin, 'terminal')
    assert.equal(m.sessionId, 'sid-1')
    assert.deepEqual(m.terminal, { app: 'kitty' })
    assert.equal(m.cwd, cwd)
    r.write('typed keys')
    await until(() => events(ev).some(e => e.got === 'typed keys'))
    // window resize
    const ctl = await HolderPeer.open(id, { role: 'control' })
    r.p.resize(70, 20)
    await until(() => ctl.lastState()?.cols === 70 && ctl.lastState()?.rows === 20, 3000, 'resized')
    r.write('EXIT5')
    assert.equal(await r.exited(), 5)
    await until(() => !alive(m.pid))
  })

  test('--resume reading', async () => {
    const u = '0123abcd-0123-4567-89ab-0123456789ab'
    const prog = wrapper('claude', 'echo')
    const r = await hnPty(['run', '--resume', u], { env: { HYPERNOVA_CLAUDE: prog } })
    await r.waitFor('READY')
    const ctl = (await hnPlain(['ls'])).stdout.split('\n').find(l => l.includes(`(session ${u.slice(0, 8)})`))
    assert.ok(ctl)
    r.write('EXIT0')
    assert.equal(await r.exited(), 0)
  })

  test('an agent that cannot start: fallback exits 97', async () => {
    const r = await hnPty(['run'], { env: { HYPERNOVA_CLAUDE: '/nonexistent/claude' } })
    assert.equal(await r.exited(), 97)
  })

  test('a note is printed and modes reset', async () => {
    // A keeper whose agent can't start, attached by `hn attach` (a reattach): no fallback exit, the note shows.
    const k = await launch(agentSpec('echo', {}, { file: 'no-such-program-xyz', args: [], waitForTty: true, cwd: path.join(scratch) }))
    const r = await hnPty(['attach', k.id])
    const code = await r.exited()
    assert.equal(code, 127)
    assert.ok(r.out.includes(RESET_MODES + '\r\nStarting the agent failed: '), JSON.stringify(r.out))
  })

  test('detach with Ctrl+\\, and the chunk before it still goes', async () => {
    const ev = tmpFile('ev')
    const prog = wrapper('claude', 'echo', { events: ev })
    const r = await hnPty(['run'], { env: { HYPERNOVA_CLAUDE: prog } })
    await r.waitFor('READY')
    r.write('before\x1cafter')
    assert.equal(await r.exited(), 0)
    const id = /hn attach ([0-9a-f]{10})/.exec(r.out)![1]
    assert.ok(r.out.endsWith(RESET_MODES + '\r\n' + dim(`[hn] Detached. Still running: reopen it from the app or with \`hn attach ${id}\`.`) + '\r\n'))
    await until(() => events(ev).some(e => e.got === 'before'))
    assert.ok(!events(ev).some(e => e.got.includes('after')))
    const m = metaOf(id)
    assert.ok(alive(m.pid))
    await until(() => metaOf(id)?.tty === 0)

    // reattach: clean screen first, then the snapshot; kitty-form detach
    const r2 = await hnPty(['attach', id])
    await r2.waitFor('READY')
    assert.ok(r2.out.startsWith(CLEAR), JSON.stringify(r2.out.slice(0, 40)))
    r2.write('more\x1b[92;5u')
    assert.equal(await r2.exited(), 0)
    await until(() => events(ev).some(e => e.got === 'more'))
    assert.ok(r2.out.includes(RESET_MODES))
    // a detached window does not end the session
    await sleep(300)
    assert.ok(alive(m.pid))
    process.kill(m.pid, 'SIGTERM')
    await waitGone(m.pid)
  })
})

describe('hn attach', () => {
  test('matching by id, start of id, session id, folder', async () => {
    const a = await liveKeeper('Alpha', {}, { sessionId: 'sess-alpha-1' })
    const b = await liveKeeper('beta')
    try {
      for (const q of [a.id, a.id.slice(0, 4), 'sess-alpha', 'alpha']) {
        const r = await hnPty(['attach', q])
        await r.waitFor('READY')
        assert.ok(r.out.startsWith(CLEAR))
        r.write('\x1c')
        assert.equal(await r.exited(), 0, q)
        assert.ok(r.out.includes(`hn attach ${a.id}`))
      }
      // alias
      const r = await hnPty(['a', b.id])
      await r.waitFor('READY')
      r.write('hi from hn')
      await until(() => b.evs().some(e => e.got === 'hi from hn'))
      r.write('\x1c')
      assert.equal(await r.exited(), 0)
    } finally {
      await stopKeeper(a)
      await stopKeeper(b)
    }
  })

  test('several match, no match, pick one, none at all', async () => {
    const none = await hnPty(['attach'], { env: stubState([]) })
    assert.equal(await none.exited(), 1)
    assert.match(none.out, /^No shared terminals are running\.\r\n$/)

    const env = stubState([
      meta({ id: 'aaaa000001', cwd: '/x/one', createdAt: 3 }),
      meta({ id: 'aaaa000002', cwd: '/x/two', createdAt: 2, tty: 1 }),
      meta({ id: 'bbbb000003', cwd: '/x/three', createdAt: 1 }),
    ])
    const sev = await hnPty(['attach', 'aaaa'], { env })
    assert.equal(await sev.exited(), 1)
    assert.equal(sev.out, 'Several match. Pick one:\r\n  hn attach aaaa000001   one\r\n  hn attach aaaa000002   two (window open)\r\n')
    const sev2 = await hnPty(['attach'], { env })
    assert.equal(await sev2.exited(), 1)
    assert.equal(sev2.out, 'Several match. Pick one:\r\n  hn attach aaaa000001   one\r\n  hn attach bbbb000003   three\r\n')
    const no = await hnPty(['attach', 'Zzz'], { env })
    assert.equal(await no.exited(), 1)
    assert.equal(no.out, 'Nothing matches “Zzz”. Running:\r\n  hn attach aaaa000001   one\r\n  hn attach aaaa000002   two (window open)\r\n  hn attach bbbb000003   three\r\n')
    const env2 = stubState([meta({ id: 'cccc000001', cwd: '/x/one', tty: 1 })])
    const pick = await hnPty(['attach'], { env: env2 })
    assert.equal(await pick.exited(), 1)
    assert.equal(pick.out, 'Pick one:\r\n  hn attach cccc000001   one (window open)\r\n')
  })

  test('already inside; a just-ended one', async () => {
    const env = stubState([meta({ id: 'dddd000001', cwd: '/x/one' })])
    const inside = await hnPty(['attach', 'dddd'], { env: { ...env, HYPERNOVA_TERM: 'dddd000001' } })
    assert.equal(await inside.exited(), 1)
    assert.equal(inside.out, "You're already inside that session.\r\n")
    const ended = await hnPty(['attach', 'dddd'], { env })
    assert.equal(await ended.exited(), 1)
    assert.equal(ended.out, 'That session has ended.\r\n')
  })

  test('moved: follows to the other keeper on a clean screen', async () => {
    const a = await liveKeeper('movefrom', { title: 'A' })
    const b = await liveKeeper('moveto', { title: 'B' })
    const r = await hnPty(['attach', a.id])
    await r.waitFor('READY')
    const ctl = await HolderPeer.open(a.id, { role: 'control' })
    // b's screen has something distinctive
    const pb = await HolderPeer.open(b.id, { role: 'control' })
    pb.send({ t: 'keys', data: 'ON-B-SCREEN' })
    await sleep(200)
    const mark = r.out.length
    ctl.send({ t: 'move', to: b.id, text: 'moving' })
    await r.waitFor(/ON-B-SCREEN/)
    const after = r.out.slice(mark)
    assert.ok(after.indexOf(RESET_MODES) >= 0 && after.indexOf(RESET_MODES) < after.indexOf(CLEAR), JSON.stringify(after.slice(0, 200)))
    await waitGone(a.pid)
    await sleep(200)
    assert.equal(r.code, null, 'still attached after the old keeper went')
    r.write('typed after move')
    await until(() => b.evs().some(e => e.got === 'typed after move'))
    r.write('\x1c')
    assert.equal(await r.exited(), 0)
    assert.ok(r.out.includes(`hn attach ${b.id}`))
    await stopKeeper(b)
  })

  test('moved with no destination, and to one that is not there', async () => {
    const a = await liveKeeper('movenone')
    const r = await hnPty(['attach', a.id])
    await r.waitFor('READY')
    const ctl = await HolderPeer.open(a.id, { role: 'control' })
    ctl.send({ t: 'move', to: null, text: 'Continued elsewhere.' })
    assert.equal(await r.exited(), 0)
    assert.ok(r.out.endsWith(RESET_MODES + '\r\n' + dim('[hn] Continued elsewhere.') + '\r\n'), JSON.stringify(r.out.slice(-120)))
    await waitGone(a.pid)

    const b = await liveKeeper('movegone')
    const r2 = await hnPty(['attach', b.id])
    await r2.waitFor('READY')
    const ctl2 = await HolderPeer.open(b.id, { role: 'control' })
    ctl2.send({ t: 'move', to: 'ffffffffff' })
    assert.equal(await r2.exited(8000), 1)
    assert.ok(r2.out.endsWith(RESET_MODES + '\r\n' + dim('[hn] This conversation moved to another session. Open it from the app, or `hn attach ffffffffff`.') + '\r\n'))
  })

  test('a lost socket', async () => {
    const a = await liveKeeper('lost')
    const r = await hnPty(['attach', a.id])
    await r.waitFor('READY')
    process.kill(a.pid, 'SIGKILL')
    assert.equal(await r.exited(), 1)
    assert.ok(r.out.endsWith(RESET_MODES + '\r\n' + dim(`[hn] The link to this session dropped. If it's still running, \`hn attach ${a.id}\` reopens it.`) + '\r\n'))
    try { process.kill(metaOf(a.id)?.childPid, 'SIGKILL') } catch {}
  })

  test('SIGTERM resets modes and exits 0', async () => {
    const a = await liveKeeper('sigterm')
    const r = await hnPty(['attach', a.id])
    await r.waitFor('READY')
    r.p.kill('SIGTERM')
    assert.equal(await r.exited(), 0)
    assert.ok(r.out.endsWith(RESET_MODES))
    await stopKeeper(a)
  })
})

describe('hn run-codex', () => {
  test('its checks, then a real start', async () => {
    const prog = wrapper('codex', 'echo')
    fs.rmSync(codexStateFile, { force: true })
    const sock = path.join(scratch, 'codex-up.sock')
    const run = async (args: string[], env: Record<string, string | undefined> = {}) => {
      const r = await hnPty(['run-codex', ...args], { env: { HYPERNOVA_CODEX: undefined, ...env } })
      return r
    }
    // not interactive
    assert.equal(await (await run(['exec', 'x'])).exited(), 97)
    // no state file
    assert.equal(await (await run([])).exited(), 97)
    // state not ok
    fs.writeFileSync(codexStateFile, JSON.stringify({ ok: false, socket: sock, binary: prog }))
    assert.equal(await (await run([])).exited(), 97)
    // invalid
    fs.writeFileSync(codexStateFile, '{nope')
    assert.equal(await (await run([])).exited(), 97)
    // socket file missing
    fs.writeFileSync(codexStateFile, JSON.stringify({ ok: true, socket: sock, binary: prog }))
    assert.equal(await (await run([])).exited(), 97)
    // the socket exists; no program
    const server = http.createServer()
    const wss = new WebSocketServer({ server })
    await new Promise<void>(r => server.listen(sock, r))
    fs.writeFileSync(codexStateFile, JSON.stringify({ ok: true, socket: sock }))
    assert.equal(await (await run([])).exited(), 97)
    // HYPERNOVA_CODEX supplies the program
    const r = await run(['resume', '0123abcd-0123-4567-89ab-0123456789ab'], { HYPERNOVA_CODEX: prog })
    await r.waitFor('READY')
    let line = ''
    await until(async () => {
      line = (await hnPlain(['ls'])).stdout.split('\n').find(l => l.includes('codex  ') && l.includes('window open')) ?? ''
      return line
    })
    const id = line.slice(0, 10)
    assert.match(line, /^[0-9a-f]{10}  codex  [^ ]+ +\d+s  window open  \(session 0123abcd\)$/)
    assert.ok(r.out.includes(`ARGS:${JSON.stringify(['resume', '--remote', `unix://${codexBridgePathOf(id)}`, '--cd', scratch, '0123abcd-0123-4567-89ab-0123456789ab'])}`), r.out)
    const m = metaOf(id)
    assert.equal(m.agent, 'codex')
    assert.equal(m.sessionId, '0123abcd-0123-4567-89ab-0123456789ab')
    r.write('EXIT0')
    assert.equal(await r.exited(), 0)
    wss.close()
    server.close()
    fs.rmSync(codexStateFile, { force: true })
  })
})

void agentConfigDir
