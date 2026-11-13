// The agents' settings, the form, versions, MCP and the module routes, end to end.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE } from './settings-harness.ts'
import { within } from '../../src/http/settings-util.ts'
import { CODEX_MODELS_WAIT_MS } from '../../src/http/settings.ts'
import { sleep, until } from './settings-wait.ts'

const D = DEVICE('d1')

test('GET /v1/agents/settings: Codex’s models, Claude Code’s models and choices', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('GET', '/v1/agents/settings', { token: D })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { codexModels: { list: ['gpt'], fresh: false }, claudeModels: ['opus'], claudeChoices: ['choices'] })
    assert.deepEqual(r.of('codexModels'), [[]])
  } finally {
    await r.close()
  }
})

test('Codex’s models for the settings: a failure is null', async () => {
  const r = await rig({ codexModels: async () => { throw new Error('codex is down') } })
  try {
    const reply = await r.ask('GET', '/v1/agents/settings', { token: D })
    assert.equal(reply.status, 200)
    assert.equal(reply.body.codexModels, null)
  } finally {
    await r.close()
  }
})

test('Codex’s models for the settings wait at most 3 seconds (a real wait)', async () => {
  assert.equal(CODEX_MODELS_WAIT_MS, 3000)
  const r = await rig({ codexModels: () => new Promise(() => {}) })
  try {
    const t0 = Date.now()
    const reply = await r.ask('GET', '/v1/agents/settings', { token: D })
    const took = Date.now() - t0
    assert.equal(reply.status, 200)
    assert.equal(reply.body.codexModels, null)
    assert.ok(took >= 2900, `waited ${took} ms`)
    assert.ok(took < 4500, `waited ${took} ms`)
  } finally {
    await r.close()
  }
})

test('within(): the answer when it comes in time, null when late or failing, and the timer cleared', async () => {
  assert.deepEqual(await within(async () => 7, 50), 7)
  assert.equal(await within(() => sleep(100).then(() => 1), 20), null)
  assert.equal(await within(async () => { throw new Error('x') }, 50), null)
  assert.equal(await within(() => { throw new Error('sync') }, 50), null)
  await sleep(120) // the late one's own sleep ends
  // A quick answer leaves no timer behind: a long limit doesn't keep the test waiting.
  const timers = () => (process as any).getActiveResourcesInfo().filter((n: string) => n === 'Timeout').length
  const before = timers()
  const t0 = Date.now()
  assert.equal(await within(async () => 'fast', 60_000), 'fast')
  assert.ok(Date.now() - t0 < 1000)
  assert.equal(timers(), before, 'the timer was cleared')
})

test('PUT /v1/agents/settings: a rule change, a setting change, a change that changed nothing', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('PUT', '/v1/agents/settings', { token: D, body: { rule: 'Bash(ls)', agent: 'claude' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { changed: true, agent: 'claude', key: 'permissions' })
    assert.equal(r.called('changeSetting'), false)
    assert.deepEqual(r.broadcasts(), [{ t: 'agent_settings', agent: 'claude' }, { t: 'claude', claude: r.piece.claudeState() }])

    r.calls.length = 0
    reply = await r.ask('PUT', '/v1/agents/settings', { token: D, body: { agent: 'claude', key: 'theme', same: true } })
    assert.deepEqual(reply.body, { changed: false, agent: 'claude', key: 'theme' })
    assert.deepEqual(r.broadcasts(), [])

    // A Codex model change: told, Codex's state sent, and its models asked again in the background.
    r.calls.length = 0
    reply = await r.ask('PUT', '/v1/agents/settings', { token: D, body: { agent: 'codex', key: 'model' } })
    assert.deepEqual(reply.body, { changed: true, agent: 'codex', key: 'model' })
    assert.deepEqual(r.broadcasts(), [{ t: 'agent_settings', agent: 'codex' }])
    assert.equal(r.of('sendCodexState').length, 1)
    await until(() => r.of('codexModels').some((a) => a[0] === true))
    const order = r.calls.map((c) => c.name).filter((n) => ['broadcast', 'sendCodexState', 'codexModels'].includes(n))
    assert.deepEqual(order, ['broadcast', 'sendCodexState', 'codexModels'])

    r.calls.length = 0
    await r.ask('PUT', '/v1/agents/settings', { token: D, body: { agent: 'codex', key: 'model_reasoning_effort' } })
    await until(() => r.of('codexModels').some((a) => a[0] === true))

    r.calls.length = 0
    await r.ask('PUT', '/v1/agents/settings', { token: D, body: { agent: 'codex', key: 'sandbox_mode' } })
    await sleep(20)
    assert.equal(r.called('codexModels'), false)
  } finally {
    await r.close()
  }
})

test('the models the settings’ functions get: Claude Code’s choices, Codex’s within the wait', async () => {
  let seen: unknown[] = []
  const r = await rig({
    changeSetting: async (_b: unknown, models: (a: string) => Promise<unknown>) => {
      seen = [await models('claude'), await models('codex')]
      return { changed: false, agent: 'claude', key: 'x' }
    },
  })
  try {
    await r.ask('PUT', '/v1/agents/settings', { token: D, body: { agent: 'claude' } })
    assert.deepEqual(seen, [['choices'], { list: ['gpt'], fresh: false }])
  } finally {
    await r.close()
  }
})

test('a failed background ask for Codex’s models is ignored', async () => {
  const r = await rig({ codexModels: async () => { throw new Error('no') } })
  try {
    const reply = await r.ask('PUT', '/v1/agents/settings', { token: D, body: { agent: 'codex', key: 'model' } })
    assert.equal(reply.status, 200)
    await sleep(20)
    const again = await r.ask('GET', '/v1/codex', { token: D })
    assert.equal(again.status, 200)
  } finally {
    await r.close()
  }
})

test('the undo routes always tell a setting changed', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/v1/agents/settings/undo', { token: D, body: { agent: 'claude', key: 'theme' } })
    assert.deepEqual(reply.body, { agent: 'claude', key: 'theme', undone: true })
    assert.deepEqual(r.broadcasts()[0], { t: 'agent_settings', agent: 'claude' })
    r.calls.length = 0
    reply = await r.ask('POST', '/v1/agents/settings/form/undo', { token: D, body: { agent: 'codex', key: 'model' } })
    assert.deepEqual(reply.body, { agent: 'codex', key: 'model', undone: true })
    assert.deepEqual(r.broadcasts(), [{ t: 'agent_settings', agent: 'codex' }])
    assert.equal(r.of('sendCodexState').length, 1)
    await until(() => r.of('codexModels').some((a) => a[0] === true))
  } finally {
    await r.close()
  }
})

test('the settings form: its agent checked, its changes told', async () => {
  const r = await rig()
  try {
    for (const q of ['', '?agent=gemini', '?agent=CLAUDE']) {
      const reply = await r.ask('GET', `/v1/agents/settings/form${q}`, { token: D })
      assert.equal(reply.status, 400)
      assert.deepEqual(reply.body, { error: { code: 'bad_agent', message: 'That isn’t an agent with settings here.' } })
    }
    assert.equal(r.called('settingsForm'), false)
    assert.deepEqual((await r.ask('GET', '/v1/agents/settings/form?agent=codex', { token: D })).body, { form: 'codex' })
    let reply = await r.ask('PUT', '/v1/agents/settings/form', { token: D, body: { agent: 'claude', key: 'x' } })
    assert.deepEqual(reply.body, { changed: true, agent: 'claude', key: 'x' })
    assert.deepEqual(r.broadcasts().map((b) => b.t), ['agent_settings', 'claude'])
    r.calls.length = 0
    reply = await r.ask('PUT', '/v1/agents/settings/form', { token: D, body: { agent: 'claude', same: true } })
    assert.deepEqual(r.broadcasts(), [])
    assert.equal((await r.ask('DELETE', '/v1/agents/settings/form', { token: D })).status, 404)
  } finally {
    await r.close()
  }
})

test('versions: the module answers, its deps are given, and the route is noted for the debug log', async () => {
  let deps: any = null
  const r = await rig({
    versionRoute: async (path: string, method: string, url: URL, res: any, json: any, d: any) => {
      if (path === '/v1/agents/version/none') return false
      deps = d
      json(res, 202, { path, method, agent: url.searchParams.get('agent'), body: await d.body() })
      return true
    },
  })
  try {
    const reply = await r.ask('POST', '/v1/agents/version/update?agent=codex', { token: D, body: { to: '1.2' } })
    assert.equal(reply.status, 202)
    assert.deepEqual(reply.body, { path: '/v1/agents/version/update', method: 'POST', agent: 'codex', body: { to: '1.2' } })
    assert.equal(deps.running('claude'), 1)
    assert.equal(deps.running('codex'), 1)
    assert.deepEqual(r.of('dbg'), [['plugin', 'route', { method: 'POST', route: '/v1/agents/version/update', agent: 'codex', status: 202 }]])
    const none = await r.ask('GET', '/v1/agents/version/none', { token: D })
    assert.equal(none.status, 404)
    assert.equal(r.of('dbg').length, 1)
    assert.equal((await r.ask('GET', '/v1/agents/versions', { token: D })).status, 404)
  } finally {
    await r.close()
  }
})

test('MCP and the module routes: mcp first, then extras, deps, debug notes and changes told', async () => {
  let deps: any = null
  const r = await rig({
    mcpRoute: async (path: string, _m: string, _u: URL, res: any, json: any, d: any) => {
      deps = d
      if (!path.startsWith('/v1/agents/mcp')) return false
      json(res, 200, { mcp: path })
      return true
    },
    extrasRoute: async (path: string, _m: string, _u: URL, res: any, json: any) => {
      if (path === '/v1/agents/rules') return false
      json(res, 201, { extras: path })
      return true
    },
  })
  try {
    let reply = await r.ask('GET', '/v1/agents/mcp/servers?agent=claude', { token: D })
    assert.deepEqual(reply.body, { mcp: '/v1/agents/mcp/servers' })
    assert.equal(r.called('extrasRoute'), false)
    assert.deepEqual(r.of('dbg').at(-1), ['mcp', 'route', { method: 'GET', route: '/v1/agents/mcp/servers', agent: 'claude', status: 200 }])
    // Every project's path, then every session's cwd that has one (ended ones too).
    assert.deepEqual(deps.folders(), ['/projects/a', '/projects/b', '/projects/a', '/elsewhere', '/gone'])

    for (const p of ['/v1/agents/plugins', '/v1/agents/plugins/x', '/v1/agents/skills', '/v1/agents/env', '/v1/agents/env/K', '/v1/agents/raw', '/v1/agents/raw/undo']) {
      reply = await r.ask('PUT', p, { token: D })
      assert.equal(reply.status, 201, p)
      assert.deepEqual(reply.body, { extras: p })
      assert.deepEqual(r.of('dbg').at(-1), ['plugin', 'route', { method: 'PUT', route: p, agent: null, status: 201 }])
    }
    reply = await r.ask('GET', '/v1/agents/rules', { token: D })
    assert.equal(reply.status, 404)
    for (const p of ['/v1/agents/skills/x', '/v1/agents/raw/x', '/v1/agents/rulesx', '/v1/agents/mcpx']) {
      assert.equal((await r.ask('GET', p, { token: D })).status, 404, p)
    }

    // changed(): told and the start mode sent, without asking for models again.
    r.calls.length = 0
    deps.changed('codex')
    assert.deepEqual(r.broadcasts(), [{ t: 'agent_settings', agent: 'codex' }])
    assert.equal(r.of('sendCodexState').length, 1)
    r.calls.length = 0
    deps.changed('claude')
    assert.deepEqual(r.broadcasts(), [{ t: 'agent_settings', agent: 'claude' }, { t: 'claude', claude: r.piece.claudeState() }])
    await sleep(20)
    assert.equal(r.called('codexModels'), false)
  } finally {
    await r.close()
  }
})
