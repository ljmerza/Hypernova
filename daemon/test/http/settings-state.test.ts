// Claude Code's state, the snapshot, start(), and the state and switch routes, end to end.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, ADMIN, DEVICE } from './settings-harness.ts'
import { openSettings } from '../../src/http/settings.ts'
import { standIn } from './settings-host.ts'

const err = (cause: string, sentence: string) => ({ refusal: { cause, sentence } })

test('claudeState: its shape, its defaults and the version the update notice is about', () => {
  const s = standIn()
  const piece = openSettings(s.host)
  assert.deepEqual(piece.claudeState(), {
    present: true, release: '2.0.1', hasAgentKit: true, asJobs: false, loginContinue: true, startMode: 'default',
    upgrade: { agent: 'claude', version: '2.0.2' },
  })
  s.host.settings.claudeAgents = true
  s.host.settings.loginContinue = false
  assert.deepEqual(piece.claudeState(), {
    present: true, release: '2.0.1', hasAgentKit: true, asJobs: true, loginContinue: false, startMode: 'default',
    upgrade: { agent: 'claude', version: '2.0.2' },
  })
  const t = standIn({ claudeInstalledVersion: () => null })
  assert.deepEqual((openSettings(t.host).claudeState() as any).upgrade, { agent: 'claude', version: '2.0.1' })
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
  assert.equal(s.broadcasts()[0].topic, 'claude.changed')
  assert.equal(s.broadcasts()[0].claude.startMode, 'default')
  piece.sendClaudeStartMode()
  piece.sendClaudeStartMode()
  assert.equal(s.broadcasts().length, 1)
  mode = 'plan'
  piece.sendClaudeStartMode()
  assert.equal(s.broadcasts().length, 2)
  assert.deepEqual(s.broadcasts()[1], { topic: 'claude.changed', claude: piece.claudeState() })
  piece.sendClaudeStartMode()
  assert.equal(s.broadcasts().length, 2)
  mode = 'default'
  piece.sendClaudeStartMode()
  assert.equal(s.broadcasts().length, 3)
})

test('start() wires the debug log’s changes and the agents’ updates', () => {
  let codexVersion: string | null = '0.50.0'
  let installed: string | null = '2.0.2'
  const s = standIn({ codexState: () => (codexVersion === null ? null : { release: codexVersion }), claudeInstalledVersion: () => installed })
  const piece = openSettings(s.host)
  assert.equal(s.called('onDebugChange'), false)
  piece.start()
  const [[debugChanged]] = s.of('onDebugChange') as [[() => void]]
  debugChanged!()
  assert.deepEqual(s.broadcasts(), [{ topic: 'tracing.changed', tracing: { engaged: false } }])

  const [[onChange, daily, notice]] = s.of('startAgentUpdates') as [[(a: string) => void, any, (a: string) => void]]
  s.calls.length = 0
  onChange!('claude')
  assert.deepEqual(s.broadcasts(), [{ topic: 'claude.changed', claude: piece.claudeState() }, { topic: 'preferences.changed', engine: 'claude' }])
  s.calls.length = 0
  onChange!('codex')
  assert.deepEqual(s.broadcasts(), [{ topic: 'codex.changed', codex: { release: '0.50.0' } }, { topic: 'preferences.changed', engine: 'codex' }])
  s.calls.length = 0
  notice!('codex')
  assert.deepEqual(s.broadcasts(), [{ topic: 'codex.changed', codex: { release: '0.50.0' } }])
  s.calls.length = 0
  notice!('claude')
  assert.deepEqual(s.broadcasts(), [{ topic: 'claude.changed', claude: piece.claudeState() }])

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
    // The overview answers any method, as the snapshot did.
    const reply = await r.ask('POST', '/api/overview', { token: DEVICE('d1') })
    assert.equal(reply.status, 200)
    assert.equal(reply.headers['content-type'], 'application/json; charset=utf-8')
    const b = reply.body
    assert.deepEqual(Object.keys(b), ['computer', 'allowance', 'chats', 'supersededBy', 'permits', 'workspaces', 'backends', 'identity', 'localNet', 'claude', 'codex'])
    assert.deepEqual(b.computer, {
      ref: 'srv-1', handle: 'Studio', release: '9.9.9', claudeRelease: '2.0.1', workspacesBase: '/projects', latestApk: { build: 4200, release: '0.42.0' },
      power: { level: 0.5 }, timeZone: 'Europe/Paris', browsing: { openBeyondWorkspaces: false }, upgrade: { automatic: true }, tracing: { engaged: false },
      os: 'darwin', missingFeatures: { showWindow: 'no screen' },
    })
    assert.deepEqual(Object.keys(b.computer), ['ref', 'handle', 'release', 'claudeRelease', 'workspacesBase', 'latestApk', 'power', 'timeZone', 'browsing', 'upgrade', 'tracing', 'os', 'missingFeatures'])
    assert.deepEqual(b.allowance, { today: 1 })
    assert.equal(b.chats.length, 4)
    assert.deepEqual(b.supersededBy, { old: 'new' })
    assert.deepEqual(b.permits, [{ ref: 'a1' }])
    assert.deepEqual(b.workspaces, [{ location: '/projects/a' }, { location: '/projects/b' }])
    assert.deepEqual(b.backends.map((p: any) => p.ref), ['anthropic', 'or1', 'c1'])
    assert.deepEqual(b.identity, { signedIn: true })
    assert.deepEqual(b.localNet, { listenOn: 4443, ips: ['192.168.1.2'], certHash: 'ab:cd', hasDeviceCertificate: true })
    assert.equal(b.claude.present, true)
    assert.deepEqual(b.codex, { isOn: false, release: '0.50.0' })
  } finally {
    await r.close()
  }
})

test('the snapshot’s lan is null while lanInfo is null', async () => {
  const r = await rig({ lanInfo: () => null })
  try {
    const reply = await r.ask('GET', '/api/overview', { token: DEVICE('d1') })
    assert.equal(reply.body.localNet, null)
    assert.equal(r.called('hasDeviceCert'), false)
  } finally {
    await r.close()
  }
})

test('usage, codex, refresh, models and unknown routes', async () => {
  const r = await rig()
  try {
    assert.deepEqual((await r.ask('DELETE', '/api/allowance', { token: DEVICE('d1') })).body, { today: 1 })
    assert.deepEqual((await r.ask('GET', '/api/codex-engine', { token: DEVICE('d1') })).body, { codex: { isOn: false, release: '0.50.0' } })
    assert.deepEqual((await r.ask('POST', '/api/codex-engine/recheck', { token: DEVICE('d1') })).body, { codex: { refreshed: true } })
    assert.deepEqual((await r.ask('GET', '/api/codex-engine/llms', { token: DEVICE('d1') })).body, { llms: { list: ['gpt'], fresh: false } })
    assert.deepEqual((await r.ask('GET', '/api/codex-engine/llms?recheck=1', { token: DEVICE('d1') })).body, { llms: { list: ['gpt'], fresh: true } })
    assert.deepEqual((await r.ask('GET', '/api/codex-engine/llms?recheck=true', { token: DEVICE('d1') })).body, { llms: { list: ['gpt'], fresh: false } })
    assert.deepEqual((await r.ask('GET', '/api/codex-engine/llms?fresh=1', { token: DEVICE('d1') })).body, { llms: { list: ['gpt'], fresh: false } })
    assert.deepEqual((await r.ask('POST', '/api/allowance/recheck', { token: DEVICE('d1') })).body, { allowance: { fresh: true } })
    for (const [m, p] of [['GET', '/api/nothing'], ['DELETE', '/api/codex-engine'], ['GET', '/api/claude-engine'], ['GET', '/api/codex-engine/recheck'], ['POST', '/api/codex-engine/llms'], ['GET', '/api/allowance/recheck'], ['PUT', '/api/computer/browsing'], ['GET', '/api/overview/x']]) {
      const reply = await r.ask(m!, p!, { token: DEVICE('d1') })
      assert.equal(reply.status, 404, `${m} ${p}`)
      assert.deepEqual(reply.body, err('nothing_there', 'Unknown endpoint.'))
    }
  } finally {
    await r.close()
  }
})

test('POST /api/codex-engine: its refusals in order, then the switch', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/api/codex-engine', { token: DEVICE('d1'), body: { startMode: 'read-only' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('start_mode_moved', 'New sessions now start in Sandbox, in this agent’s settings. Update the app.'))
    reply = await r.ask('POST', '/api/codex-engine', { token: DEVICE('d1'), body: { isOn: 'yes' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('setting_wrong', 'Say enabled: true or false.'))
    reply = await r.ask('POST', '/api/codex-engine', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, err('setting_wrong', 'Say enabled: true or false.'))
    // The old name is no longer read.
    reply = await r.ask('POST', '/api/codex-engine', { token: DEVICE('d1'), body: { enabled: true } })
    assert.deepEqual(reply.body, err('setting_wrong', 'Say enabled: true or false.'))
    assert.equal(r.called('setCodexEnabled'), false)
    reply = await r.ask('POST', '/api/codex-engine', { token: DEVICE('d1'), body: { isOn: true, startMode: 'x' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { codex: { isOn: false, release: '0.50.0' } })
    assert.deepEqual(r.of('setCodexEnabled'), [[true]])
    // Not JSON: the kit's refusal passes.
    reply = await r.ask('POST', '/api/codex-engine', { token: DEVICE('d1'), raw: '{nope' })
    assert.deepEqual(reply.body, err('bad_json', 'That request was not valid JSON.'))
  } finally {
    await r.close()
  }
})

test('POST /api/claude-engine: an older app moving its setting, the moved-setting refusal, bad values, and the switches', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/api/claude-engine', { token: DEVICE('d1'), body: { moveStartMode: 'plan', startMode: 'plan' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { claude: r.piece.claudeState() })
    assert.equal(r.called('broadcast'), false)
    reply = await r.ask('POST', '/api/claude-engine', { token: DEVICE('d1'), body: { startMode: 'plan' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('start_mode_moved', 'New sessions now start in Starting permission mode, in this agent’s settings. Update the app.'))
    reply = await r.ask('POST', '/api/claude-engine', { token: DEVICE('d1'), body: { asJobs: 1 } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('setting_wrong', 'Say agents or loginContinue: true or false.'))
    reply = await r.ask('POST', '/api/claude-engine', { token: DEVICE('d1'), body: { agents: true } })
    assert.deepEqual(reply.body, err('setting_wrong', 'Say agents or loginContinue: true or false.'))
    assert.equal(r.called('setClaudeAgents'), false)
    assert.equal(r.called('setLoginContinue'), false)

    reply = await r.ask('POST', '/api/claude-engine', { token: DEVICE('d1'), body: { asJobs: true, loginContinue: 'no' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(r.of('setClaudeAgents'), [[true]])
    assert.equal(r.called('setLoginContinue'), false)
    assert.deepEqual(r.broadcasts(), [{ topic: 'claude.changed', claude: reply.body.claude }])
    assert.deepEqual(Object.keys(reply.body), ['claude'])

    reply = await r.ask('POST', '/api/claude-engine', { token: DEVICE('d1'), body: { loginContinue: false } })
    assert.deepEqual(r.of('setLoginContinue'), [[false]])
    assert.equal(r.broadcasts().length, 2)
  } finally {
    await r.close()
  }
})

test('the computer’s files, update and debug switches', async () => {
  const r = await rig()
  try {
    // The table names the GET answer's key `documents` and the POST answer's `browsing`.
    assert.deepEqual((await r.ask('GET', '/api/computer/browsing', { token: DEVICE('d1') })).body, { documents: { openBeyondWorkspaces: false } })
    let reply = await r.ask('POST', '/api/computer/browsing', { token: DEVICE('d1'), body: { openBeyondWorkspaces: 'true' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('setting_wrong', 'Say browseOutsideProjects: true or false.'))
    reply = await r.ask('POST', '/api/computer/browsing', { token: DEVICE('d1'), body: { openBeyondWorkspaces: true } })
    assert.deepEqual(reply.body, { browsing: { openBeyondWorkspaces: false } })
    assert.deepEqual(r.of('setBrowseOutside'), [[true]])

    assert.deepEqual((await r.ask('GET', '/api/computer/upgrade', { token: DEVICE('d1') })).body, { upgrade: { automatic: true } })
    reply = await r.ask('POST', '/api/computer/upgrade', { token: DEVICE('d1'), body: {} })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('setting_wrong', 'Say autoUpdate: true or false.'))
    reply = await r.ask('POST', '/api/computer/upgrade', { token: DEVICE('d1'), body: { selfUpgrade: false } })
    assert.deepEqual(reply.body, { upgrade: { automatic: true } })
    assert.equal(r.called('checkReleaseNow'), false)
    reply = await r.ask('POST', '/api/computer/upgrade', { token: DEVICE('d1'), body: { selfUpgrade: true } })
    assert.deepEqual(r.of('setAutoUpdate'), [[false], [true]])
    assert.equal(r.of('checkReleaseNow').length, 1)
    assert.deepEqual(r.broadcasts(), [{ topic: 'upgrade.changed', upgrade: { automatic: true } }, { topic: 'upgrade.changed', upgrade: { automatic: true } }])

    assert.deepEqual((await r.ask('GET', '/api/computer/tracing', { token: DEVICE('d1') })).body, { tracing: { engaged: false } })
    reply = await r.ask('POST', '/api/computer/tracing', { token: DEVICE('d1'), body: { engaged: 'yes' } })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('setting_wrong', 'Say on: true or false.'))
    reply = await r.ask('POST', '/api/computer/tracing', { token: DEVICE('d1'), body: { engaged: true } })
    assert.deepEqual(reply.body, { tracing: { engaged: true, hours: 24, by: 'd1' } })
    reply = await r.ask('POST', '/api/computer/tracing', { token: ADMIN, body: { engaged: false } })
    assert.deepEqual(reply.body, { tracing: { engaged: false, hours: 24, by: 'cli' } })
  } finally {
    await r.close()
  }
})

test('activity, history search’s limits, projects, models and commands', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('GET', '/api/stats?span=fortnight', { token: DEVICE('d1') })
    assert.equal(reply.status, 400)
    assert.deepEqual(reply.body, err('bad_period', 'Ask for day, week, month, year or lifetime.'))
    reply = await r.ask('GET', '/api/stats', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, err('bad_period', 'Ask for day, week, month, year or lifetime.'))
    assert.equal(r.called('activityReport'), false)
    reply = await r.ask('GET', '/api/stats?span=week', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { report: { period: 'week' } })

    for (const q of ['', 'a', '%20a%20%20', 'x'.repeat(201)]) {
      reply = await r.ask('GET', `/api/past/find?find=${q}`, { token: DEVICE('d1') })
      assert.equal(reply.status, 400, q)
      assert.deepEqual(reply.body, err('bad_query', 'Ask for 2 to 200 characters.'))
    }
    reply = await r.ask('GET', '/api/past/find', { token: DEVICE('d1') })
    assert.equal(reply.status, 400)
    assert.equal(r.called('searchHistory'), false)
    reply = await r.ask('GET', '/api/past/find?find=%20ab%20', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { results: ['ab'] })
    reply = await r.ask('GET', `/api/past/find?find=${'y'.repeat(200)}`, { token: DEVICE('d1') })
    assert.equal(reply.status, 200)

    reply = await r.ask('GET', '/api/workspaces', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { workspaces: [{ location: '/projects/a' }, { location: '/projects/b' }], topFolder: '/projects' })
    reply = await r.ask('POST', '/api/workspaces', { token: DEVICE('d1'), body: { handle: 'new' } })
    assert.deepEqual(reply.body, { workspace: { name: 'new', git: true } })
    reply = await r.ask('POST', '/api/workspaces', { token: DEVICE('d1'), body: { isRepo: false } })
    assert.deepEqual(reply.body, { workspace: { name: '', git: false } })
    reply = await r.ask('POST', '/api/workspaces', { token: DEVICE('d1'), body: { handle: 42, isRepo: 0 } })
    assert.deepEqual(reply.body, { workspace: { name: '42', git: true } })

    reply = await r.ask('GET', '/api/llms', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { backends: [{ provider: null }] })
    reply = await r.ask('GET', '/api/llms?backend=or1', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { backends: [{ provider: 'or1' }] })

    const folderOf = async (q: string) => (await r.ask('GET', `/api/shortcuts${q}`, { token: DEVICE('d1') })).body.shortcuts[0].folder
    assert.equal(await folderOf('?workspace=/projects/a'), '/projects/a')
    assert.equal(await folderOf('?workspace=/exists'), '/exists')
    assert.equal(await folderOf('?workspace=/nowhere'), '/Users/someone')
    assert.equal(await folderOf(''), '/Users/someone')
  } finally {
    await r.close()
  }
})

test('commands fall back to / when the home folder is empty', async () => {
  const r = await rig({ home: '' })
  try {
    const reply = await r.ask('GET', '/api/shortcuts', { token: DEVICE('d1') })
    assert.deepEqual(reply.body, { shortcuts: [{ folder: '/' }] })
  } finally {
    await r.close()
  }
})
