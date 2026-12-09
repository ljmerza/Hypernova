// One session's MCP servers (mcp-session.ts) for each kind of session, with the terminal played from real screens and stand-ins for the rest. Whether each
// reaches a real session's process is mcp-session-e2e.test.ts's; this is what's said, and when nothing's said.
import assert from 'node:assert/strict'
import { readFileSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { after, beforeEach, test } from 'node:test'
import { playedTerm } from './played-mcp-term.ts'
import { throwaway } from './helpers/kit.ts'

const place = await throwaway('hn-mcp-session-', { clean: true, zdot: false, codex: 'codex', make: ['app'] })

const hub = await import('../src/hub.ts')
const { kindFrom, offers, outcomeOf, sessionMcpAct, sessionMcpLive, sessionMcpTools, useMcpTimes, useTermOps } = await import('../src/mcp-session.ts')
const { useProbe, useSaveWait } = await import('../src/mcp-probe.ts')
const { useCodex, useThreadRpc } = await import('../src/mcp-codex.ts')
const { probeTurn: testTurn } = await import('../src/runner.ts')
const { storeManaged: saveManaged } = await import('../src/store.ts')
const { storeCodexRecord: saveThread } = await import('../src/codex-link.ts')
const { McpRefused } = await import('../src/mcp-edit.ts')

useMcpTimes({ poll: 1, open: 200, act: 100, settle: 30, settlePoll: 1 })
useSaveWait(50)
const folder = place.at('app')
const SECRET = 'PLANTEDsecret0123456789abcdef'
const configFile = join(place.claude!, '.claude.json')
const config = (o: object = {}) => writeFileSync(configFile, JSON.stringify({ projects: { [folder]: { hasTrustDialogAccepted: true, mcpServers: { many: { command: '/usr/bin/many', args: ['--token', SECRET], env: { API_TOKEN: SECRET } } }, ...o } } }))
const secretFree = (v: unknown) => assert.ok(!JSON.stringify(v).includes(SECRET), `a secret in ${JSON.stringify(v)}`)
const refusal = async (p: Promise<unknown>, status: number, code: string) => {
  try {
    await p
  } catch (e) {
    assert.ok(e instanceof McpRefused, String(e))
    assert.equal(e.code, code)
    assert.equal(e.status, status)
    return e
  }
  throw new Error(`no refusal: wanted ${code}`)
}
const row = (r: { connections: Record<string, unknown>[] }, name: string) => r.connections.find((s) => s.handle === name) as any
const terminal = (id: string) => hub.upsertChat(id, { workFolder: folder, condition: 'resting', tty: { ref: `t-${id}`, computerCols: 0, handsetCols: 0 } as never })

beforeEach(() => config())
after(() => {
  useTermOps(null)
  useProbe(null)
  useCodex(null)
  useThreadRpc(null)
})

test('which kind a session is', () => {
  const all = { ended: false, codex: false, sdk: false, turn: false, term: false, job: false }
  assert.equal(kindFrom({ ...all, ended: true, term: true, codex: true }), 'ended')
  assert.equal(kindFrom({ ...all, codex: true }), 'codex')
  assert.equal(kindFrom({ ...all, sdk: true }), 'rest')
  assert.equal(kindFrom({ ...all, sdk: true, turn: true }), 'turn')
  assert.equal(kindFrom({ ...all, job: true }), 'job')
  assert.equal(kindFrom({ ...all, job: true, term: true }), 'job')
  assert.equal(kindFrom({ ...all, term: true }), 'terminal')
  assert.equal(kindFrom(all), 'watched')
})

test('what each kind offers', () => {
  assert.deepEqual(offers('terminal', true, 'connected'), ['reconnect', 'disable'])
  assert.deepEqual(offers('terminal', true, 'failed'), ['reconnect', 'disable'])
  assert.deepEqual(offers('terminal', true, 'needs-auth'), ['reconnect', 'disable'])
  assert.deepEqual(offers('terminal', true, 'disabled'), ['enable'])
  assert.deepEqual(offers('terminal', true, 'pending'), ['disable'])
  assert.deepEqual(offers('terminal', true, 'waiting'), [])
  assert.deepEqual(offers('terminal', true, 'rejected'), [])
  assert.deepEqual(offers('terminal', true, 'connected', { cut: true }), [])
  assert.deepEqual(offers('terminal', true, 'connected', { offForNew: true }), ['enable', 'disable'])
  assert.deepEqual(offers('job', true, 'connected'), ['reconnect', 'disable'])
  assert.deepEqual(offers('turn', true, 'connected'), ['reconnect', 'disable'])
  // Nothing's connected at rest, so nothing to reconnect.
  assert.deepEqual(offers('rest', false, 'connected'), ['disable'])
  assert.deepEqual(offers('rest', false, 'failed'), ['disable'])
  assert.deepEqual(offers('rest', false, 'disabled'), ['enable'])
  // Codex's reload leaves a healthy server alone (measured), so it's no reconnect.
  assert.deepEqual(offers('codex', true, 'connected'), ['disable'])
  assert.deepEqual(offers('codex', true, 'failed'), ['reconnect', 'disable'])
  assert.deepEqual(offers('codex', false, 'connected'), ['disable'])
  assert.deepEqual(offers('watched', false, 'connected'), [])
  assert.deepEqual(offers('ended', false, 'disabled'), [])
})

test('the state read back decides what was done, never the answer alone', () => {
  const ok = { said: 'ok' as const, words: 'x' }
  assert.equal(outcomeOf('reconnect', 'connected', ok), 'done')
  assert.equal(outcomeOf('reconnect', 'failed', ok), 'failed', 'it said so, and it isn’t')
  assert.equal(outcomeOf('reconnect', 'connected', null), 'unconfirmed', 'connected, but nothing says it’s a new connection')
  assert.equal(outcomeOf('reconnect', 'connected', { said: 'failed', words: 'x' }), 'failed')
  assert.equal(outcomeOf('reconnect', null, ok), 'failed', 'gone from the list')
  assert.equal(outcomeOf('disable', 'disabled', null), 'done')
  assert.equal(outcomeOf('disable', 'connected', ok), 'failed')
  assert.equal(outcomeOf('enable', 'connected', null), 'done')
  assert.equal(outcomeOf('enable', 'pending', null), 'done')
  assert.equal(outcomeOf('enable', 'failed', ok), 'failed', 'on, but it didn’t connect')
  assert.equal(outcomeOf('enable', 'connected', { said: 'other_session', words: 'x' }), 'no_change')
})

test('a terminal: read from its /mcp, closed again, nothing of its command in the answer', async () => {
  const p = playedTerm()
  useTermOps(p)
  terminal('s-read')
  const r = await sessionMcpLive('s-read')
  assert.equal(r.category, 'tty')
  assert.equal(r.fromRunning, true)
  assert.equal(p.shown(), 'box', 'left open')
  assert.deepEqual(p.typed, ['/mcp'])
  assert.equal(row(r, 'many').standing, 'linked')
  assert.equal(row(r, 'many').toolCount, 30)
  assert.equal(row(r, 'many').connectVia, 'stdio')
  assert.equal(row(r, 'many').launcher, 'many', 'the same allow-list as the Home card’s sheet')
  assert.equal(row(r, 'broken').standing, 'broke')
  assert.deepEqual(row(r, 'broken').actions, ['reconnect', 'switch_off'])
  secretFree(r)
  assert.ok(!JSON.stringify(r).includes('--token'))
  assert.ok(!JSON.stringify(r).includes('.claude.json'))
})

test('a terminal with no servers: empty, with nothing left to close', async () => {
  const p = playedTerm({ list: 'result-no-servers' })
  const type = p.type
  let added = false
  p.type = async (t, x) => {
    added = true
    return x === '/mcp' ? { ok: true } : type(t, x)
  }
  const screen = p.screen
  p.screen = async (t) => (added ? `${await screen(t)}\n  ⎿  No MCP servers configured. Run claude doctor` : screen(t))
  useTermOps(p)
  terminal('s-none')
  const r = await sessionMcpLive('s-none')
  assert.deepEqual(r.connections, [])
  assert.equal(r.missedNote, undefined)
  assert.deepEqual(p.pressed, [], 'Esc with nothing open stops a turn')
})

test('a terminal that can’t be read says why, and no rows pretend to be it', async () => {
  for (const [reason, code] of [['no_input', 'dialog_open'], ['busy_input', 'unsent_text'], ['not_started', 'still_launching'], ['not_seen', 'undelivered'], ['unreachable', 'tty_occupied']] as const) {
    const p = playedTerm()
    p.refuse = reason
    useTermOps(p)
    terminal(`s-${reason}`)
    const r = await sessionMcpLive(`s-${reason}`)
    assert.equal(r.missedNote?.cause, code)
    assert.ok(r.missedNote?.phrase)
    assert.deepEqual(r.connections, [])
    p.refuse = reason
    await refusal(sessionMcpAct(`s-${reason}`, 'reconnect', 'many'), 409, code)
    assert.deepEqual(p.pressed, [], 'nothing pressed')
  }
})

test('a screen that never shows /mcp is said, and no Esc goes in', async () => {
  const p = playedTerm()
  const type = p.type
  p.type = async (t, x) => {
    const r = await type(t, x)
    return r
  }
  const screen = p.screen
  p.screen = async () => 'something else altogether'
  void screen
  useTermOps(p)
  terminal('s-unseen')
  const r = await sessionMcpLive('s-unseen')
  assert.equal(r.missedNote?.cause, 'unseen')
  assert.deepEqual(p.pressed, [], 'Esc on a screen that isn’t its dialog would stop a turn')
})

test('reconnect: typed, answered, read back', async () => {
  const p = playedTerm({ answers: { '/mcp reconnect many': '  ⎿  Successfully reconnected to many' } })
  useTermOps(p)
  terminal('s-rec')
  const a = await sessionMcpAct('s-rec', 'reconnect', 'many')
  assert.deepEqual(p.typed, ['/mcp', '/mcp reconnect many', '/mcp'])
  assert.equal(a.ending, 'finished')
  assert.equal(a.spokenText, 'Successfully reconnected to many')
  assert.equal(a.connector!.standing, 'linked')
  assert.equal(p.shown(), 'box')
  assert.equal(row(a.response, 'broken').standing, 'broke', 'the whole list comes back')
})

test('a reconnect that fails says so, however it answered', async () => {
  const p = playedTerm({ answers: { '/mcp reconnect broken': '  ⎿  Failed to reconnect to broken' } })
  useTermOps(p)
  terminal('s-fail')
  const a = await sessionMcpAct('s-fail', 'reconnect', 'broken')
  assert.equal(a.ending, 'broke')
  assert.equal(a.spokenText, 'Failed to reconnect to broken')
  assert.equal(a.connector!.standing, 'broke')
})

test('no answer on the screen, and connected: not said to have reconnected', async () => {
  const p = playedTerm()
  useTermOps(p)
  terminal('s-quiet')
  const a = await sessionMcpAct('s-quiet', 'reconnect', 'many')
  assert.equal(a.ending, 'unconfirmed')
})

test('an older answer of the same words on the screen isn’t this one', async () => {
  const p = playedTerm({ box: 'result-reconnected' })
  useTermOps(p)
  terminal('s-old')
  const a = await sessionMcpAct('s-old', 'reconnect', 'many')
  assert.equal(a.ending, 'unconfirmed', 'that answer was already there')
})

test('disable and enable: what’s read back, whichever the screen says', async () => {
  const p = playedTerm({ answers: { '/mcp disable tiny': '  ⎿  MCP server "tiny" disabled' }, list: 'busy-list-disabled' })
  useTermOps(p)
  terminal('s-off')
  const off = await sessionMcpAct('s-off', 'switch_off', 'tiny')
  assert.equal(off.ending, 'finished')
  assert.equal(off.connector!.standing, 'disabled')
  assert.deepEqual(off.connector!.actions, ['switch_on'])
  // Said to be off, and it isn't.
  const q = playedTerm({ answers: { '/mcp disable many': '  ⎿  MCP server "many" disabled' } })
  useTermOps(q)
  terminal('s-liar')
  assert.equal((await sessionMcpAct('s-liar', 'switch_off', 'many')).ending, 'broke')
})

test('turned off for new sessions elsewhere: said on the row, and on again only changes the list', async () => {
  config({ disabledMcpServers: ['many'] })
  let toggled: boolean | null = null
  useProbe(async (_c, _w, work) =>
    work({
      mcpServerStatus: async () => [],
      reconnectMcpServer: async () => {},
      toggleMcpServer: async (_n: string, on: boolean) => {
        toggled = on
        config()
      },
    } as never),
  )
  const p = playedTerm()
  useTermOps(p)
  terminal('s-new')
  const r = await sessionMcpLive('s-new')
  assert.equal(row(r, 'many').standing, 'linked')
  assert.equal(row(r, 'many').offForNew, true)
  assert.deepEqual(row(r, 'many').actions, ['switch_on', 'switch_off'])
  const a = await sessionMcpAct('s-new', 'switch_on', 'many')
  assert.equal(a.ending, 'new_chats')
  assert.equal(toggled, true)
  assert.ok(!p.typed.some((t) => t.startsWith('/mcp enable')), '/mcp wouldn’t do it, and says so')
  assert.equal(row(a.response, 'many').offForNew, undefined)
})

test('/mcp’s own word for another session’s off comes through as no change', async () => {
  const p = playedTerm({ answers: { '/mcp enable many': `  ⎿  "many" is still available in this session, but another session disabled it — it keeps working here and\n     won't reconnect after the next launch. Disable and re-enable it in /mcp to persist the re-enable.` } })
  useTermOps(p)
  terminal('s-other')
  const a = await sessionMcpAct('s-other', 'switch_on', 'many')
  assert.equal(a.ending, 'no_change')
  assert.match(a.spokenText!, /another session disabled it/)
})

test('an action that can’t be read back is unconfirmed, with why', async () => {
  const p = playedTerm({ answers: { '/mcp reconnect many': '  ⎿  Successfully reconnected to many' } })
  const type = p.type
  p.type = async (t, x) => {
    const r = await type(t, x)
    // A question comes up over the box just after it's typed.
    if (x.startsWith('/mcp reconnect')) p.refuse = 'no_input'
    return r
  }
  useTermOps(p)
  terminal('s-unconfirmed')
  const a = await sessionMcpAct('s-unconfirmed', 'reconnect', 'many')
  assert.equal(a.ending, 'unconfirmed')
  assert.equal(a.response.missedNote?.cause, 'dialog_open')
  assert.equal(a.spokenText, 'Successfully reconnected to many')
})

test('refused before anything is typed: an unknown server, a project’s not approved, a cut name, “all”', async () => {
  const p = playedTerm()
  useTermOps(p)
  terminal('s-no')
  await refusal(sessionMcpAct('s-no', 'reconnect', 'nosuch'), 404, 'no_server')
  assert.ok(!p.typed.some((t) => t.includes('nosuch')))
  const cut = playedTerm({ list: 'list-narrow-cut' })
  useTermOps(cut)
  terminal('s-cut')
  const r = await sessionMcpLive('s-cut')
  const first = r.connections[0] as any
  assert.equal(first.trimmed, true)
  assert.deepEqual(first.actions, [])
  await refusal(sessionMcpAct('s-cut', 'reconnect', 'x y\nz'), 400, 'handle_wrong')
  await refusal(sessionMcpAct('s-cut', 'explode', 'many'), 400, 'unknown_intent')
  await refusal(sessionMcpAct('s-gone', 'reconnect', 'many'), 404, 'chat_missing')
})

test('a project’s servers it never started are rows of their own, with nothing to do from here', async () => {
  writeFileSync(join(folder, '.mcp.json'), JSON.stringify({ mcpServers: { waits: { command: 'x', args: [] } } }))
  const p = playedTerm()
  useTermOps(p)
  terminal('s-held')
  const r = await sessionMcpLive('s-held')
  assert.equal(row(r, 'waits').standing, 'queued_up')
  assert.deepEqual(row(r, 'waits').actions, [])
  await refusal(sessionMcpAct('s-held', 'reconnect', 'waits'), 404, 'no_server')
  rmSync(join(folder, '.mcp.json'))
})

test('a cut name a file has is whole, and acts', async () => {
  const name = 'srv-00-with-a-rather-long-name-indeed'
  config({ mcpServers: { [name]: { command: 'x', args: [] } } })
  const p = playedTerm({ list: 'list-narrow-cut' })
  useTermOps(p)
  terminal('s-whole')
  const r = await sessionMcpLive('s-whole')
  assert.equal(r.connections[0]!.handle, name)
  assert.equal((r.connections[0] as any).trimmed, undefined)
})

test('a list too long for the screen is paged through', async () => {
  const p = playedTerm({ list: 'list-narrow-cut' })
  const screen = p.screen
  let down = 0
  const keys = p.keys
  p.keys = (t, d) => {
    if (d === '\x1b[B') down++
    return keys(t, d)
  }
  p.screen = async (t) => (down > 0 && p.shown() === 'list' ? (await import('./played-mcp-term.ts')).screenFile('list-narrow-cut-end') : screen(t))
  useTermOps(p)
  terminal('s-long')
  const r = await sessionMcpLive('s-long')
  assert.ok(down > 0)
  assert.ok(r.connections.some((s) => s.handle === 'usertiny'), 'the row past the first screen')
  assert.equal(p.shown(), 'box')
})

test('a server’s tools: through its page, and back out to the box', async () => {
  const p = playedTerm()
  useTermOps(p)
  terminal('s-tools')
  const t = await sessionMcpTools('s-tools', 'many')
  assert.equal(t.fromRunning, true)
  assert.equal(t.functions[0]!.handle, 'tool_00')
  assert.equal(t.functions[0]!.sideEffectFree, true)
  assert.equal(t.functions[1]!.destructive, true)
  assert.ok(t.functions.length >= 25)
  assert.equal(p.shown(), 'box')
  // A page with no tools option has none to show.
  const q = playedTerm({ page: 'page-failed' })
  useTermOps(q)
  terminal('s-no-tools')
  assert.deepEqual((await sessionMcpTools('s-no-tools', 'broken')).functions, [])
  assert.equal(q.shown(), 'box')
  await refusal(sessionMcpTools('s-tools', 'nosuch'), 404, 'no_server')
})

// ── What has no terminal ──

const probe = (calls: string[] = []) =>
  useProbe(async (_c, _w, work) =>
    work({
      mcpServerStatus: async () => [
        { name: 'many', status: 'connected', source: 'local', tools: [{ name: 'echo', annotations: { readOnly: true } }] },
        { name: 'bad', status: 'failed', source: 'user', error: `no --token ${SECRET}`, tools: [] },
      ],
      reconnectMcpServer: async (n: string) => void calls.push(`reconnect ${n}`),
      toggleMcpServer: async (n: string, on: boolean) => {
        calls.push(`toggle ${n} ${on}`)
        config(on ? {} : { disabledMcpServers: [n] })
      },
    } as never),
  )

test('a terminal not shared: what a new session would get, not its connections, and nothing to do', async () => {
  probe()
  hub.upsertChat('s-watched', { workFolder: folder, condition: 'resting' })
  const r = await sessionMcpLive('s-watched', { fresh: true })
  assert.equal(r.category, 'watched')
  assert.equal(r.fromRunning, false)
  assert.deepEqual(row(r, 'many').actions, [])
  secretFree(r)
  await refusal(sessionMcpAct('s-watched', 'reconnect', 'many'), 409, 'not_here')
  await refusal(sessionMcpAct('s-watched', 'switch_off', 'many'), 409, 'not_here')
})

test('ended: the same', async () => {
  probe()
  hub.upsertChat('s-ended', { workFolder: folder, condition: 'over' })
  const r = await sessionMcpLive('s-ended', { fresh: true })
  assert.equal(r.category, 'over')
  assert.equal(r.fromRunning, false)
  assert.deepEqual(row(r, 'many').actions, [])
  await refusal(sessionMcpAct('s-ended', 'switch_on', 'many'), 409, 'not_here')
})

const sdk = (id: string) => {
  saveManaged({ id, cwd: folder, providerId: 'anthropic', permissionMode: 'default', createdAt: Date.now() } as never)
  hub.upsertChat(id, { workFolder: folder, condition: 'resting', startedIn: 'this_app' })
}

test('an SDK session at rest: no reconnect, and a toggle is for its next turn', async () => {
  const calls: string[] = []
  probe(calls)
  sdk('s-rest')
  const r = await sessionMcpLive('s-rest', { fresh: true })
  assert.equal(r.category, 'remainder')
  assert.equal(r.fromRunning, false)
  assert.deepEqual(row(r, 'many').actions, ['switch_off'])
  await refusal(sessionMcpAct('s-rest', 'reconnect', 'many'), 409, 'not_here')
  const a = await sessionMcpAct('s-rest', 'switch_off', 'many')
  assert.equal(a.ending, 'following_round')
  assert.deepEqual(calls, ['toggle many false'])
  assert.ok(JSON.parse(readFileSync(configFile, 'utf8')).projects[folder].disabledMcpServers.includes('many'))
})

test('an SDK session in a turn: its own process, whatever happened read back', async () => {
  sdk('s-turn')
  const state: Record<string, string> = { many: 'connected', bad: 'failed' }
  const calls: string[] = []
  const q = {
    setPermissionMode: async () => {},
    mcpServerStatus: async () => Object.entries(state).map(([name, status]) => ({ name, status, source: 'local', tools: [{ name: 'echo' }], ...(status === 'failed' ? { error: `no --token ${SECRET}` } : {}) })),
    reconnectMcpServer: async (n: string) => {
      calls.push(`reconnect ${n}`)
      if (n === 'bad') throw new Error(`Connection closed --token ${SECRET}`)
    },
    toggleMcpServer: async (n: string, on: boolean) => {
      calls.push(`toggle ${n} ${on}`)
      state[n] = on ? 'connected' : 'disabled'
    },
  }
  testTurn('s-turn', q as never)
  const r = await sessionMcpLive('s-turn')
  assert.equal(r.category, 'round')
  assert.equal(r.fromRunning, true)
  assert.equal(row(r, 'many').toolCount, 1)
  assert.deepEqual(row(r, 'many').functions, [{ handle: 'echo' }])
  secretFree(r)
  assert.equal((await sessionMcpTools('s-turn', 'many')).functions[0]!.handle, 'echo')
  const again = await sessionMcpAct('s-turn', 'reconnect', 'many')
  assert.equal(again.ending, 'finished')
  const bad = await sessionMcpAct('s-turn', 'reconnect', 'bad')
  assert.equal(bad.ending, 'broke')
  secretFree(bad)
  assert.match(bad.spokenText!, /Connection closed/)
  const off = await sessionMcpAct('s-turn', 'switch_off', 'many')
  assert.equal(off.ending, 'finished')
  assert.equal(off.connector!.standing, 'disabled')
  assert.deepEqual(calls, ['reconnect many', 'reconnect bad', 'toggle many false'])
  // The turn ended before an action: at rest now, and said as that.
  testTurn('s-turn', null)
  probe()
  assert.equal((await sessionMcpLive('s-turn', { fresh: true })).category, 'remainder')
  await refusal(sessionMcpAct('s-turn', 'reconnect', 'many'), 409, 'not_here')
})

// ── Codex ──

const codexList = (extra: object[] = []) => ({ stdout: JSON.stringify([{ name: 'fetch', enabled: true, transport: { type: 'stdio', command: 'x', args: [] } }, ...extra]), stderr: '', code: 0 })
const thread = (id: string) => {
  saveThread({ id, cwd: folder, title: '[Hypernova test]', createdAt: Date.now(), lastActivityAt: Date.now(), origin: 'hypernova', started: true } as never)
  hub.upsertChat(id, { workFolder: folder, condition: 'resting', engine: 'codex' as never })
}

test('Codex: a loaded thread’s own status; on and off everywhere, read back; a reload only for what’s down', async () => {
  thread('th-1')
  let runtime = { fetch: 'failed' } as Record<string, string>
  let afterReload = 'connected'
  const calls: string[] = []
  useThreadRpc(async (method, params: any) => {
    calls.push(method)
    if (method === 'mcpServerStatus/list') {
      assert.equal(params.threadId, 'th-1')
      return { data: Object.entries(runtime).map(([name, runtimeStatus]) => ({ name, runtimeStatus, tools: { echo: { name: 'echo', inputSchema: {} } }, serverInfo: { name, version: '1' }, authStatus: 'unsupported', toolsError: null, resources: [] })) }
    }
    if (method === 'config/mcpServer/reload') runtime = { fetch: afterReload }
    return {}
  })
  useCodex({ cli: async () => codexList(), rpc: async (work) => work(async () => ({})) })
  const r = await sessionMcpLive('th-1')
  assert.equal(r.engine, 'codex')
  assert.equal(r.category, 'codex')
  assert.equal(r.fromRunning, true)
  assert.equal(row(r, 'fetch').standing, 'broke')
  assert.deepEqual(row(r, 'fetch').actions, ['reconnect', 'switch_off'])
  const again = await sessionMcpAct('th-1', 'reconnect', 'fetch')
  assert.equal(again.ending, 'finished')
  assert.ok(calls.includes('config/mcpServer/reload'))
  assert.deepEqual(again.connector!.actions, ['switch_off'], 'a healthy one has nothing to reconnect')
  afterReload = 'disabled'
  const off = await sessionMcpAct('th-1', 'switch_off', 'fetch')
  assert.equal(off.ending, 'finished')
  assert.equal(off.connector!.standing, 'disabled')
})

test('Codex: a thread not loaded isn’t said to be connected; a toggle counts from its next turn', async () => {
  thread('th-2')
  useThreadRpc(async (method) => {
    if (method === 'mcpServerStatus/list') throw new Error('thread not found: th-2')
    return {}
  })
  useCodex({ cli: async () => codexList(), rpc: async (work) => work(async (m: string) => (m === 'mcpServerStatus/list' ? { data: [{ name: 'fetch', tools: {}, serverInfo: { name: 'fetch' }, authStatus: 'unsupported', toolsError: null }] } : {})) })
  const r = await sessionMcpLive('th-2', { fresh: true })
  assert.equal(r.fromRunning, false)
  assert.equal(row(r, 'fetch').standing, 'linked')
  assert.deepEqual(row(r, 'fetch').actions, ['switch_off'])
  const off = await sessionMcpAct('th-2', 'switch_off', 'fetch')
  assert.equal(off.ending, 'following_round')
})

test('Codex: no connection to the shared app-server, so a reconnect says nothing reaches it', async () => {
  thread('th-3')
  useThreadRpc(null)
  useCodex({ cli: async () => codexList(), rpc: async (work) => work(async (m: string) => (m === 'mcpServerStatus/list' ? { data: [{ name: 'fetch', tools: {}, serverInfo: { name: 'fetch' }, authStatus: 'unsupported', toolsError: null }] } : {})) })
  assert.equal((await sessionMcpLive('th-3', { fresh: true })).fromRunning, false)
  await refusal(sessionMcpAct('th-3', 'reconnect', 'fetch'), 409, 'not_here')
})

// ── Claude Code 2.1.327's screens (fixtures v327-*) ──

const v327 = (o: Parameters<typeof playedTerm>[0] = {}) => playedTerm({ list: 'v327-list', page: 'v327-page-connected', tools: 'v327-tools', box: 'v327-idle', ...o })

test('2.1.327: a terminal read from its “MCP servers” list, closed again', async () => {
  const p = v327()
  useTermOps(p)
  terminal('s-327-read')
  const r = await sessionMcpLive('s-327-read')
  assert.equal(r.missedNote, undefined, JSON.stringify(r.missedNote))
  assert.equal(row(r, 'tiny').standing, 'linked')
  assert.equal(row(r, 'tiny').toolCount, 2)
  assert.deepEqual(row(r, 'tiny').actions, ['reconnect', 'switch_off'])
  assert.equal(row(r, 'broken').standing, 'broke')
  assert.equal(p.shown(), 'box', 'left open')
  assert.deepEqual(p.pressed, ['\x1b'])
})

test('2.1.327: reconnect, a failed one, off and on, each by its new words and read back', async () => {
  const p = v327({ answers: { '/mcp reconnect tiny': '  ⎿  Reconnected to tiny', '/mcp reconnect broken': '  ⎿  Couldn\'t reconnect to broken' } })
  useTermOps(p)
  terminal('s-327-act')
  const a = await sessionMcpAct('s-327-act', 'reconnect', 'tiny')
  assert.equal(a.ending, 'finished')
  assert.equal(a.spokenText, 'Reconnected to tiny')
  const f = await sessionMcpAct('s-327-act', 'reconnect', 'broken')
  assert.equal(f.ending, 'broke')
  assert.equal(f.spokenText, 'Couldn\'t reconnect to broken')
  assert.equal(p.shown(), 'box')
  const q = v327({ list: 'v327-list-off', answers: { '/mcp disable tiny': '  ⎿  Turned off MCP server "tiny"' } })
  useTermOps(q)
  terminal('s-327-off')
  const off = await sessionMcpAct('s-327-off', 'switch_off', 'tiny')
  assert.equal(off.ending, 'finished')
  assert.equal(off.spokenText, 'Turned off MCP server "tiny"')
  assert.deepEqual(off.connector!.actions, ['switch_on'])
})

test('2.1.327: a server’s tools through its unnumbered page, and back out to the box', async () => {
  const p = v327()
  useTermOps(p)
  terminal('s-327-tools')
  const t = await sessionMcpTools('s-327-tools', 'tiny')
  assert.deepEqual(t.functions, [{ handle: 'echo', sideEffectFree: true }, { handle: 'wipe', destructive: true }])
  assert.equal(p.shown(), 'box')
  const q = v327({ page: 'v327-page-failed' })
  useTermOps(q)
  terminal('s-327-no-tools')
  assert.deepEqual((await sessionMcpTools('s-327-no-tools', 'broken')).functions, [])
  assert.equal(q.shown(), 'box')
})

test('a page that opens below View tools: the cursor goes up to it, and Enter only on it', async () => {
  for (const [p, name, count] of [[playedTerm(), 'many', 25], [v327(), 'tiny', 2]] as const) {
    p.pageStart = 2
    useTermOps(p)
    terminal(`s-up-${name}`)
    const t = await sessionMcpTools(`s-up-${name}`, name)
    assert.ok(t.functions.length >= count, name)
    assert.ok(p.pressed.includes('\x1b[A'), name)
    assert.equal(p.shown(), 'box')
  }
})

test('2.1.327: “No MCP servers loaded” is no servers, with nothing left to close', async () => {
  const p = v327({ list: 'v327-no-servers' })
  const type = p.type
  let added = false
  p.type = async (t, x) => {
    added = true
    return x === '/mcp' ? { ok: true } : type(t, x)
  }
  const screen = p.screen
  p.screen = async (t) => (added ? (await import('./played-mcp-term.ts')).screenFile('v327-no-servers') : screen(t))
  useTermOps(p)
  terminal('s-327-none')
  const r = await sessionMcpLive('s-327-none')
  assert.deepEqual(r.connections, [])
  assert.equal(r.missedNote, undefined, JSON.stringify(r.missedNote))
  assert.deepEqual(p.pressed, [], 'Esc with nothing open stops a turn')
})

// 2.1.329: a remote server that refused the connection needs sign-in, and its page alone says what the server said.
const v329 = (o: Parameters<typeof playedTerm>[0] = {}) => playedTerm({ list: 'v329-list-refused', page: 'v329-page-issue', pages: { 1: 'v329-page-message-narrow', 3: 'v329-page-connected' }, tools: 'v327-tools', box: 'v327-idle', ...o })
const LONG_MESSAGE =
  'This server only accepts connections from approved clients. Your client was refused because its token expired on 2026-11-01; ' +
  'sign in again at https://auth.example.test/login?api_key [redacted] and then reconnect. Token presented: --token •••'

test('2.1.329: a look opens the page of each server needing sign-in, carries its message whole and masked, and closes again', async () => {
  const p = v329()
  useTermOps(p)
  terminal('s-329-read')
  const r = await sessionMcpLive('s-329-read')
  assert.equal(r.missedNote, undefined, JSON.stringify(r.missedNote))
  assert.equal(row(r, 'gate403').standing, 'needs-auth')
  assert.equal(row(r, 'gate403').serverMessage, LONG_MESSAGE)
  for (const name of ['gate', 'gatelong', 'tiny']) assert.ok(!('serverMessage' in row(r, name)), name)
  assert.ok(!JSON.stringify(r).includes('RECsecretValue'), 'the token Claude Code left in it')
  // Only that one page, opened with Enter on its row; nothing pressed on the page but Esc; the dialog closed.
  assert.deepEqual(p.opened, [1])
  assert.equal(p.pressed.filter((k) => k === '\r').length, 1)
  assert.equal(p.shown(), 'box', 'left open')
})

test('2.1.329: what’s read back after an action carries the message too; a tools look and a list with no sign-in open no page for it', async () => {
  const p = v329({ answers: { '/mcp reconnect gate403': '  ⎿  gate403 needs sign-in. Run /mcp to authenticate.' } })
  useTermOps(p)
  terminal('s-329-act')
  const a = await sessionMcpAct('s-329-act', 'reconnect', 'gate403')
  assert.equal(a.ending, 'broke')
  assert.equal(a.connector!.serverMessage, LONG_MESSAGE)
  assert.equal(row(a.response, 'gate403').serverMessage, LONG_MESSAGE)
  // Read twice (before the action, without pages; after it, with), and only the after opened the page.
  assert.deepEqual(p.opened, [1])
  assert.equal(p.shown(), 'box')
  const q = v329()
  useTermOps(q)
  terminal('s-329-tools')
  assert.deepEqual((await sessionMcpTools('s-329-tools', 'tiny')).functions, [{ handle: 'echo', sideEffectFree: true }, { handle: 'wipe', destructive: true }])
  assert.deepEqual(q.opened, [3], 'only the tools’ own page')
  const none = v327()
  useTermOps(none)
  terminal('s-329-none')
  const r = await sessionMcpLive('s-329-none')
  assert.ok(r.connections.every((s) => !('serverMessage' in s)))
  assert.deepEqual(none.opened, [])
  assert.deepEqual(none.pressed, ['\x1b'])
})

// 2.1.341 (v341-*): the same screens with their key hints in lower case.
const v341 = (o: Parameters<typeof playedTerm>[0] = {}) => playedTerm({ list: 'v341-list', page: 'v341-page-failed', pages: { 1: 'v341-page-message', 2: 'v341-page-connected' }, tools: 'v341-tools', box: 'v341-idle', ...o })

test('2.1.341: a terminal read from its list, the refusing server’s message off its page, and closed again', async () => {
  const p = v341()
  useTermOps(p)
  terminal('s-341-read')
  const r = await sessionMcpLive('s-341-read')
  assert.equal(r.missedNote, undefined, JSON.stringify(r.missedNote))
  assert.equal(row(r, 'tiny').standing, 'linked')
  assert.equal(row(r, 'tiny').toolCount, 2)
  assert.deepEqual(row(r, 'tiny').actions, ['reconnect', 'switch_off'])
  assert.equal(row(r, 'broken').standing, 'broke')
  assert.equal(row(r, 'gate').standing, 'needs-auth')
  assert.equal(row(r, 'gate').serverMessage, 'Access denied for this client')
  assert.deepEqual(p.opened, [1], 'only the page of the server needing sign-in')
  assert.equal(p.shown(), 'box', 'left open')
  for (const never of ['tiny.mjs', '.claude.json', '127.0.0.1']) assert.ok(!JSON.stringify(r).includes(never), never)
})

test('2.1.341: a list of one server, which has no “to navigate”, is read and closed', async () => {
  const p = v341({ list: 'v341-list-one', page: 'v341-page-one', pages: {} })
  useTermOps(p)
  terminal('s-341-one')
  const r = await sessionMcpLive('s-341-one')
  assert.equal(r.missedNote, undefined, JSON.stringify(r.missedNote))
  assert.deepEqual(r.connections.filter((s) => s.handle === 'tiny').map((s) => [s.standing, s.toolCount]), [['linked', 2]])
  assert.deepEqual(p.pressed, ['\x1b'])
  assert.equal(p.shown(), 'box')
})

test('2.1.341: a server’s tools through its page, and back out to the box', async () => {
  const p = v341()
  useTermOps(p)
  terminal('s-341-tools')
  const t = await sessionMcpTools('s-341-tools', 'tiny')
  assert.deepEqual(t.functions, [{ handle: 'echo', sideEffectFree: true }, { handle: 'wipe', destructive: true }])
  assert.deepEqual(p.opened, [2])
  assert.equal(p.shown(), 'box')
})

