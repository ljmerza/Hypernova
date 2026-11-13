// Claude Code's state, the snapshot, start(), and the state and switch routes, end to end.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, ADMIN, DEVICE } from './settings-harness.ts'
import { openSettings } from '../../src/http/settings.ts'
import { standIn } from './settings-host.ts'

const err = (code: string, message: string) => ({ error: { code, message } })

test('claudeState: its shape, its defaults and the version the update notice is about', () => {
  const s = standIn()
  const piece = openSettings(s.host)
  assert.deepEqual(piece.claudeState(), {
    available: true, version: '2.0.1', sdk: true, agents: false, loginContinue: true, startMode: 'default',
    update: { agent: 'claude', version: '2.0.2' },
  })
  s.host.settings.claudeAgents = true
  s.host.settings.loginContinue = false
  assert.deepEqual(piece.claudeState(), {
    available: true, version: '2.0.1', sdk: true, agents: true, loginContinue: false, startMode: 'default',
    update: { agent: 'claude', version: '2.0.2' },
  })
  const t = standIn({ claudeInstalledVersion: () => null })
  assert.deepEqual((openSettings(t.host).claudeState() as any).update, { agent: 'claude', version: '2.0.1' })
  // Nothing of the host is read when the piece opens.
  const u = standIn()
  openSettings(u.host)
  assert.equal(u.calls.length, 0)
})

test('sendClaudeStartMode tells the first time and then only a change', () => {
  let mode = 'default'
  const s = standIn({ claudeStartMode: () => mode })
  const piece = openSettings(s.host)
  piece.sendClaudeStartMode()
  assert.equal(s.broadcasts().length, 1)
  assert.equal(s.broadcasts()[0].t, 'claude')
  assert.equal(s.broadcasts()[0].claude.startMode, 'default')
  piece.sendClaudeStartMode()
  piece.sendClaudeStartMode()
  assert.equal(s.broadcasts().length, 1)
  mode = 'plan'
  piece.sendClaudeStartMode()
  assert.equal(s.broadcasts().length, 2)
  assert.deepEqual(s.broadcasts()[1], { t: 'claude', claude: piece.claudeState() })
  piece.sendClaudeStartMode()
  assert.equal(s.broadcasts().length, 2)
  mode = 'default'
  piece.sendClaudeStartMode()
  assert.equal(s.broadcasts().length, 3)
})

test('start() wires the debug log’s changes and the agents’ updates', () => {
  let codexVersion: string | null = '0.50.0'
  let installed: string | null = '2.0.2'
  const s = standIn({ codexState: () => (codexVersion === null ? null : { version: codexVersion }), claudeInstalledVersion: () => installed })
  const piece = openSettings(s.host)
  assert.equal(s.called('onDebugChange'), false)
  piece.start()
  const [[debugChanged]] = s.of('onDebugChange') as [[() => void]]
  debugChanged!()
  assert.deepEqual(s.broadcasts(), [{ t: 'debug', debug: { on: false } }])

  const [[onChange, daily, notice]] = s.of('startAgentUpdates') as [[(a: string) => void, any, (a: string) => void]]
  s.calls.length = 0
  onChange!('claude')
  assert.deepEqual(s.broadcasts(), [{ t: 'claude', claude: piece.claudeState() }, { t: 'agent_settings', agent: 'claude' }])
  s.calls.length = 0
  onChange!('codex')
  assert.deepEqual(s.broadcasts(), [{ t: 'codex', codex: { version: '0.50.0' } }, { t: 'agent_settings', agent: 'codex' }])
  s.calls.length = 0
  notice!('codex')
  assert.deepEqual(s.broadcasts(), [{ t: 'codex', codex: { version: '0.50.0' } }])
  s.calls.length = 0
  notice!('claude')
  assert.deepEqual(s.broadcasts(), [{ t: 'claude', claude: piece.claudeState() }])

  assert.equal(daily.codexOn(), false)
  s.host.settings.codex = true
  assert.equal(daily.codexOn(), true)
  assert.equal(daily.versionNow('claude'), '2.0.2')
  installed = null
  assert.equal(daily.versionNow('claude'), '2.0.1')
  assert.equal(daily.versionNow('codex'), '0.50.0')
  codexVersion = null
  assert.equal(daily.versionNow('codex'), null)
})

test('the snapshot: its shape and keys in order', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('POST', '/v1/snapshot', { token: DEVICE('d1') })
    assert.equal(reply.status, 200)
    assert.equal(reply.headers['content-type'], 'application/json; charset=utf-8')
    const b = reply.body
    assert.deepEqual(Object.keys(b), ['mac', 'usage', 'sessions', 'replaced', 'approvals', 'projects', 'providers', 'account', 'lan', 'claude', 'codex'])
    assert.deepEqual(b.mac, {
      id: 'srv-1', name: 'Studio', daemonVersion: '9.9.9', claudeVersion: '2.0.1', projectsRoot: '/projects', app: { app: 1 }, battery: { level: 0.5 },
      tz: 'Europe/Paris', files: { browseOutsideProjects: false }, update: { autoUpdate: true }, debug: { on: false }, platform: 'darwin',
      unavailable: { voice: 'no microphone' },
    })
    assert.deepEqual(Object.keys(b.mac), ['id', 'name', 'daemonVersion', 'claudeVersion', 'projectsRoot', 'app', 'battery', 'tz', 'files', 'update', 'debug', 'platform', 'unavailable'])
    assert.deepEqual(b.usage, { today: 1 })
    assert.equal(b.sessions.length, 4)
    assert.deepEqual(b.replaced, { old: 'new' })
    assert.deepEqual(b.approvals, [{ id: 'a1' }])
    assert.deepEqual(b.projects, [{ path: '/projects/a' }, { path: '/projects/b' }])
    assert.deepEqual(b.providers.map((p: any) => p.id), ['anthropic', 'or1', 'c1'])
    assert.deepEqual(b.account, { signedIn: true })
    assert.deepEqual(b.lan, { port: 4443, addresses: ['192.168.1.2'], fingerprint: 'ab:cd', deviceCert: true })
    assert.equal(b.claude.available, true)
    assert.deepEqual(b.codex, { enabled: false, version: '0.50.0' })
  } finally {
    await r.close()
  }
})

test('the snapshot’s lan is null while lanInfo is null', async () => {
  const r = await rig({ lanInfo: () => null })
  try {
    const reply = await r.ask('GET', '/v1/snapshot', { token: DEVICE('d1') })
    assert.equal(reply.body.lan, null)
    assert.equal(r.called('hasDeviceCert'), false)
  } finally {
    await r.close()
  }
})

test('usage, codex, refresh, models and unknown routes', async () => {
  const r = await rig()
  try {
    assert.deepEqual((await r.ask('DELETE', '/v1/usage', { token: DEVICE('d1') })).body, { today: 1 })
    assert.deepEqual((await r.ask('GET', '/v1/codex', { token: DEVICE('d1') })).body, { codex: { enabled: false, version: '0.50.0' } })
    assert.deepEqual((await r.ask('POST', '/v1/codex/refresh', { token: DEVICE('d1') })).body, { codex: { refreshed: true } })
    assert.deepEqual((await r.ask('GET', '/v1/codex/models', { token: DEVICE('d1') })).body, { models: { list: ['gpt'], fresh: false } })
    assert.deepEqual((await r.ask('GET', '/v1/codex/models?fresh=1', { token: DEVICE('d1') })).body, { models: { list: ['gpt'], fresh: true } })
    assert.deepEqual((await r.ask('GET', '/v1/codex/models?fresh=true', { token: DEVICE('d1') })).body, { models: { list: ['gpt'], fresh: false } })
    assert.deepEqual((await r.ask('POST', '/v1/usage/refresh', { token: DEVICE('d1') })).body, { usage: { fresh: true } })
    for (const [m, p] of [['GET', '/v1/nothing'], ['DELETE', '/v1/codex'], ['GET', '/v1/claude'], ['GET', '/v1/codex/refresh'], ['POST', '/v1/codex/models'], ['GET', '/v1/usage/refresh'], ['PUT', '/v1/mac/files'], ['GET', '/v1/snapshot/x']]) {
      const reply = await r.ask(m!, p!, { token: DEVICE('d1') })
      assert.equal(reply.status, 404, `${m} ${p}`)
      assert.deepEqual(reply.body, err('not_found', 'Unknown endpoint.'))
    }
  } finally {
    await r.close()
  }
})

test('POST /v1/codex: its refusals in order, then the switch', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/v1/codex', { token: DEVICE('d1'), body: { startMode: 'read-only' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('start_mode_moved', 'New sessions now start in Sandbox, in this agent’s settings. Update the app.'))
    reply = await r.ask('POST', '/v1/codex', { token: DEVICE('d1'), body: { enabled: 'yes' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('bad_value', 'Say enabled: true or false.'))
    reply = await r.ask('POST', '/v1/codex', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, err('bad_value', 'Say enabled: true or false.'))
    assert.equal(r.called('setCodexEnabled'), false)
    reply = await r.ask('POST', '/v1/codex', { token: DEVICE('d1'), body: { enabled: true, startMode: 'x' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { codex: { enabled: false, version: '0.50.0' } })
    assert.deepEqual(r.of('setCodexEnabled'), [[true]])
    // Not JSON: the kit's refusal passes.
    reply = await r.ask('POST', '/v1/codex', { token: DEVICE('d1'), raw: '{nope' })
    assert.deepEqual(reply.body, err('bad_json', 'That request was not valid JSON.'))
  } finally {
    await r.close()
  }
})

test('POST /v1/claude: an older app moving its setting, the moved-setting refusal, bad values, and the switches', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/v1/claude', { token: DEVICE('d1'), body: { moveStartMode: 'plan', startMode: 'plan' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { claude: r.piece.claudeState() })
    assert.equal(r.called('broadcast'), false)
    reply = await r.ask('POST', '/v1/claude', { token: DEVICE('d1'), body: { startMode: 'plan' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('start_mode_moved', 'New sessions now start in Starting permission mode, in this agent’s settings. Update the app.'))
    reply = await r.ask('POST', '/v1/claude', { token: DEVICE('d1'), body: { agents: 1 } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('bad_value', 'Say agents or loginContinue: true or false.'))
    assert.equal(r.called('setClaudeAgents'), false)
    assert.equal(r.called('setLoginContinue'), false)

    reply = await r.ask('POST', '/v1/claude', { token: DEVICE('d1'), body: { agents: true, loginContinue: 'no' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(r.of('setClaudeAgents'), [[true]])
    assert.equal(r.called('setLoginContinue'), false)
    assert.deepEqual(r.broadcasts(), [{ t: 'claude', claude: reply.body.claude }])
    assert.deepEqual(Object.keys(reply.body), ['claude'])

    reply = await r.ask('POST', '/v1/claude', { token: DEVICE('d1'), body: { loginContinue: false } })
    assert.deepEqual(r.of('setLoginContinue'), [[false]])
    assert.equal(r.broadcasts().length, 2)
  } finally {
    await r.close()
  }
})

test('the computer’s files, update and debug switches', async () => {
  const r = await rig()
  try {
    assert.deepEqual((await r.ask('GET', '/v1/mac/files', { token: DEVICE('d1') })).body, { files: { browseOutsideProjects: false } })
    let reply = await r.ask('POST', '/v1/mac/files', { token: DEVICE('d1'), body: { browseOutsideProjects: 'true' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('bad_value', 'Say browseOutsideProjects: true or false.'))
    reply = await r.ask('POST', '/v1/mac/files', { token: DEVICE('d1'), body: { browseOutsideProjects: true } })
    assert.deepEqual(reply.body, { files: { browseOutsideProjects: false } })
    assert.deepEqual(r.of('setBrowseOutside'), [[true]])

    assert.deepEqual((await r.ask('GET', '/v1/mac/update', { token: DEVICE('d1') })).body, { update: { autoUpdate: true } })
    reply = await r.ask('POST', '/v1/mac/update', { token: DEVICE('d1'), body: {} })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('bad_value', 'Say autoUpdate: true or false.'))
    reply = await r.ask('POST', '/v1/mac/update', { token: DEVICE('d1'), body: { autoUpdate: false } })
    assert.deepEqual(reply.body, { update: { autoUpdate: true } })
    assert.equal(r.called('checkReleaseNow'), false)
    reply = await r.ask('POST', '/v1/mac/update', { token: DEVICE('d1'), body: { autoUpdate: true } })
    assert.deepEqual(r.of('setAutoUpdate'), [[false], [true]])
    assert.equal(r.of('checkReleaseNow').length, 1)
    assert.deepEqual(r.broadcasts(), [{ t: 'update', update: { autoUpdate: true } }, { t: 'update', update: { autoUpdate: true } }])

    assert.deepEqual((await r.ask('GET', '/v1/mac/debug', { token: DEVICE('d1') })).body, { debug: { on: false } })
    reply = await r.ask('POST', '/v1/mac/debug', { token: DEVICE('d1'), body: { on: 'yes' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('bad_value', 'Say on: true or false.'))
    reply = await r.ask('POST', '/v1/mac/debug', { token: DEVICE('d1'), body: { on: true } })
    assert.deepEqual(reply.body, { debug: { on: true, hours: 24, by: 'd1' } })
    reply = await r.ask('POST', '/v1/mac/debug', { token: ADMIN, body: { on: false } })
    assert.deepEqual(reply.body, { debug: { on: false, hours: 24, by: 'cli' } })
  } finally {
    await r.close()
  }
})

test('activity, history search’s limits, projects, models and commands', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('GET', '/v2/activity?period=fortnight', { token: DEVICE('d1') })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('bad_period', 'Ask for day, week, month, year or lifetime.'))
    reply = await r.ask('GET', '/v2/activity', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, err('bad_period', 'Ask for day, week, month, year or lifetime.'))
    assert.equal(r.called('activityReport'), false)
    reply = await r.ask('GET', '/v2/activity?period=week', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { report: { period: 'week' } })

    for (const q of ['', 'a', '%20a%20%20', 'x'.repeat(201)]) {
      reply = await r.ask('GET', `/v1/history/search?q=${q}`, { token: DEVICE('d1') })
      assert.equal(reply.status, 400, q)
      assert.deepEqual(reply.body, err('bad_query', 'Ask for 2 to 200 characters.'))
    }
    reply = await r.ask('GET', '/v1/history/search', { token: DEVICE('d1') })
    assert.equal(reply.status, 400)
    assert.equal(r.called('searchHistory'), false)
    reply = await r.ask('GET', '/v1/history/search?q=%20ab%20', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { results: ['ab'] })
    reply = await r.ask('GET', `/v1/history/search?q=${'y'.repeat(200)}`, { token: DEVICE('d1') })
    assert.equal(reply.status, 200)

    reply = await r.ask('GET', '/v1/projects', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { projects: [{ path: '/projects/a' }, { path: '/projects/b' }], root: '/projects' })
    reply = await r.ask('POST', '/v1/projects', { token: DEVICE('d1'), body: { name: 'new' } })
    assert.deepEqual(reply.body, { project: { name: 'new', git: true } })
    reply = await r.ask('POST', '/v1/projects', { token: DEVICE('d1'), body: { git: false } })
    assert.deepEqual(reply.body, { project: { name: '', git: false } })
    reply = await r.ask('POST', '/v1/projects', { token: DEVICE('d1'), body: { name: 42, git: 0 } })
    assert.deepEqual(reply.body, { project: { name: '42', git: true } })

    reply = await r.ask('GET', '/v1/models', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { providers: [{ provider: null }] })
    reply = await r.ask('GET', '/v1/models?provider=or1', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { providers: [{ provider: 'or1' }] })

    const folderOf = async (q: string) => (await r.ask('GET', `/v1/commands${q}`, { token: DEVICE('d1') })).body.commands[0].folder
    assert.equal(await folderOf('?project=/projects/a'), '/projects/a')
    assert.equal(await folderOf('?project=/exists'), '/exists')
    assert.equal(await folderOf('?project=/nowhere'), '/Users/someone')
    assert.equal(await folderOf(''), '/Users/someone')
  } finally {
    await r.close()
  }
})

test('commands fall back to / when the home folder is empty', async () => {
  const r = await rig({ home: '' })
  try {
    const reply = await r.ask('GET', '/v1/commands', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { commands: [{ folder: '/' }] })
  } finally {
    await r.close()
  }
})
