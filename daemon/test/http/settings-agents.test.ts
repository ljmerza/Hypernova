// The agents' settings, the form, versions, MCP and the module routes, end to end.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE } from './settings-harness.ts'
import { within } from '../../src/http/settings-util.ts'
import { CODEX_MODELS_WAIT_MS } from '../../src/http/settings.ts'
import { sleep, until } from './settings-wait.ts'

const D = DEVICE('d1')

test('GET /api/engines/preferences: Codex’s models, Claude Code’s models and choices', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('GET', '/api/engines/preferences', { token: D })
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
    const reply = await r.ask('GET', '/api/engines/preferences', { token: D })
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
    const reply = await r.ask('GET', '/api/engines/preferences', { token: D })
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

test('PUT /api/engines/preferences: a rule change, a setting change, a change that changed nothing', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('PUT', '/api/engines/preferences', { token: D, body: { policy: 'Bash(ls)', engine: 'claude' } })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { altered: true, engine: 'claude', field: 'permissions' })
    assert.equal(r.called('changeSetting'), false)
    assert.deepEqual(r.broadcasts(), [{ topic: 'preferences.changed', engine: 'claude' }, { topic: 'claude.changed', claude: r.piece.claudeState() }])

    r.calls.length = 0
    reply = await r.ask('PUT', '/api/engines/preferences', { token: D, body: { engine: 'claude', field: 'theme', same: true } })
    assert.deepEqual(reply.body, { altered: false, engine: 'claude', field: 'theme' })
    assert.deepEqual(r.broadcasts(), [])

    // A Codex model change: told, Codex's state sent, and its models asked again in the background.
    r.calls.length = 0
    reply = await r.ask('PUT', '/api/engines/preferences', { token: D, body: { engine: 'codex', field: 'model' } })
    assert.deepEqual(reply.body, { altered: true, engine: 'codex', field: 'model' })
    assert.deepEqual(r.broadcasts(), [{ topic: 'preferences.changed', engine: 'codex' }])
    assert.equal(r.of('sendCodexState').length, 1)
    await until(() => r.of('codexModels').some((a) => a[0] === true))
    const order = r.calls.map((c) => c.name).filter((n) => ['broadcast', 'sendCodexState', 'codexModels'].includes(n))
    assert.deepEqual(order, ['broadcast', 'sendCodexState', 'codexModels'])

    r.calls.length = 0
    await r.ask('PUT', '/api/engines/preferences', { token: D, body: { engine: 'codex', field: 'model_reasoning_effort' } })
    await until(() => r.of('codexModels').some((a) => a[0] === true))

    r.calls.length = 0
    await r.ask('PUT', '/api/engines/preferences', { token: D, body: { engine: 'codex', field: 'sandbox_mode' } })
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
      return { altered: false, engine: 'claude', field: 'x' }
    },
  })
  try {
    await r.ask('PUT', '/api/engines/preferences', { token: D, body: { engine: 'claude' } })
    assert.deepEqual(seen, [['choices'], { list: ['gpt'], fresh: false }])
  } finally {
    await r.close()
  }
})

test('a failed background ask for Codex’s models is ignored', async () => {
  const r = await rig({ codexModels: async () => { throw new Error('no') } })
  try {
    const reply = await r.ask('PUT', '/api/engines/preferences', { token: D, body: { engine: 'codex', field: 'model' } })
    assert.equal(reply.status, 200)
    await sleep(20)
    const again = await r.ask('GET', '/api/codex-engine', { token: D })
    assert.equal(again.status, 200)
  } finally {
    await r.close()
  }
})

test('the undo routes always tell a setting changed', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/api/engines/preferences/revert', { token: D, body: { engine: 'claude', field: 'theme' } })
    assert.deepEqual(reply.body, { engine: 'claude', field: 'theme', undone: true })
    assert.deepEqual(r.broadcasts()[0], { topic: 'preferences.changed', engine: 'claude' })
    r.calls.length = 0
    reply = await r.ask('POST', '/api/engines/preferences/all-fields/revert', { token: D, body: { engine: 'codex', field: 'model' } })
    assert.deepEqual(reply.body, { engine: 'codex', field: 'model', undone: true })
    assert.deepEqual(r.broadcasts(), [{ topic: 'preferences.changed', engine: 'codex' }])
    assert.equal(r.of('sendCodexState').length, 1)
    await until(() => r.of('codexModels').some((a) => a[0] === true))
  } finally {
    await r.close()
  }
})

test('the settings form: its agent checked, its changes told', async () => {
  const r = await rig()
  try {
    for (const q of ['', '?engine=gemini', '?engine=CLAUDE']) {
      const reply = await r.ask('GET', `/api/engines/preferences/all-fields${q}`, { token: D })
      assert.equal(reply.status, 400)
      assert.deepEqual(reply.body, { refusal: { cause: 'unknown_engine', sentence: 'That isn’t an agent with settings here.' } })
    }
    assert.equal(r.called('settingsForm'), false)
    assert.deepEqual((await r.ask('GET', '/api/engines/preferences/all-fields?engine=codex', { token: D })).body, { form: 'codex' })
    let reply = await r.ask('PUT', '/api/engines/preferences/all-fields', { token: D, body: { engine: 'claude', field: 'x' } })
    assert.deepEqual(reply.body, { altered: true, engine: 'claude', field: 'x' })
    assert.deepEqual(r.broadcasts().map((b) => b.topic), ['preferences.changed', 'claude.changed'])
    r.calls.length = 0
    reply = await r.ask('PUT', '/api/engines/preferences/all-fields', { token: D, body: { engine: 'claude', same: true } })
    assert.deepEqual(r.broadcasts(), [])
    assert.equal((await r.ask('DELETE', '/api/engines/preferences/all-fields', { token: D })).status, 404)
  } finally {
    await r.close()
  }
})

test('versions: the module answers, its deps are given, and the route is noted for the debug log', async () => {
  let deps: any = null
  const r = await rig({
    versionRoute: async (path: string, method: string, url: URL, res: any, json: any, d: any) => {
      if (path === '/api/engines/release/none') return false
      deps = d
      json(res, 202, { path, method, engine: url.searchParams.get('engine'), body: await d.body() })
      return true
    },
  })
  try {
    const reply = await r.ask('POST', '/api/engines/release/upgrade?engine=codex', { token: D, body: { to: '1.2' } })
    assert.equal(reply.status, 202)
    assert.deepEqual(reply.body, { path: '/api/engines/release/upgrade', method: 'POST', engine: 'codex', body: { to: '1.2' } })
    assert.equal(deps.running('claude'), 1)
    assert.equal(deps.running('codex'), 1)
    assert.deepEqual(r.of('dbg'), [['plugin', 'route', { method: 'POST', route: '/api/engines/release/upgrade', agent: 'codex', status: 202 }]])
    const none = await r.ask('GET', '/api/engines/release/none', { token: D })
    assert.equal(none.status, 404)
    assert.equal(r.of('dbg').length, 1)
    assert.equal((await r.ask('GET', '/api/engines/releases', { token: D })).status, 404)
  } finally {
    await r.close()
  }
})

test('MCP and the module routes: mcp first, then extras, deps, debug notes and changes told', async () => {
  let deps: any = null
  const r = await rig({
    mcpRoute: async (path: string, _m: string, _u: URL, res: any, json: any, d: any) => {
      deps = d
      if (!path.startsWith('/api/engines/tool-servers')) return false
      json(res, 200, { mcp: path })
      return true
    },
    extrasRoute: async (path: string, _m: string, _u: URL, res: any, json: any) => {
      if (path === '/api/engines/rule-lists') return false
      json(res, 201, { extras: path })
      return true
    },
  })
  try {
    let reply = await r.ask('GET', '/api/engines/tool-servers/health?engine=claude', { token: D })
    assert.deepEqual(reply.body, { mcp: '/api/engines/tool-servers/health' })
    assert.equal(r.called('extrasRoute'), false)
    assert.deepEqual(r.of('dbg').at(-1), ['mcp', 'route', { method: 'GET', route: '/api/engines/tool-servers/health', agent: 'claude', status: 200 }])
    // Every project's path, then every session's cwd that has one (ended ones too).
    assert.deepEqual(deps.folders(), ['/projects/a', '/projects/b', '/projects/a', '/elsewhere', '/gone'])

    for (const p of ['/api/engines/extensions', '/api/engines/extensions/x', '/api/engines/abilities', '/api/engines/env-vars', '/api/engines/env-vars/K', '/api/engines/settings-file', '/api/engines/settings-file/revert']) {
      reply = await r.ask('PUT', p, { token: D })
      assert.equal(reply.status, 201, p)
      assert.deepEqual(reply.body, { extras: p })
      assert.deepEqual(r.of('dbg').at(-1), ['plugin', 'route', { method: 'PUT', route: p, agent: null, status: 201 }])
    }
    reply = await r.ask('GET', '/api/engines/rule-lists', { token: D })
    assert.equal(reply.status, 404)
    for (const p of ['/api/engines/abilities/x', '/api/engines/settings-file/x', '/api/engines/rule-listsx', '/api/engines/tool-serversx']) {
      assert.equal((await r.ask('GET', p, { token: D })).status, 404, p)
    }

    // changed(): told and the start mode sent, without asking for models again.
    r.calls.length = 0
    deps.changed('codex')
    assert.deepEqual(r.broadcasts(), [{ topic: 'preferences.changed', engine: 'codex' }])
    assert.equal(r.of('sendCodexState').length, 1)
    r.calls.length = 0
    deps.changed('claude')
    assert.deepEqual(r.broadcasts(), [{ topic: 'preferences.changed', engine: 'claude' }, { topic: 'claude.changed', claude: r.piece.claudeState() }])
    await sleep(20)
    assert.equal(r.called('codexModels'), false)
  } finally {
    await r.close()
  }
})
