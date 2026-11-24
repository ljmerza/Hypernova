// The local API's own routes, end to end.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, ADMIN } from './settings-harness.ts'

// /local/… is kept: its own keys and fields stay; the pieces' values in it come as the host gives them (the wire's names).
test('/local/status: its shape, keys in order, live sessions only, no device certificate', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('GET', '/local/status', { token: ADMIN })
    assert.equal(reply.status, 200)
    const b = reply.body
    assert.deepEqual(Object.keys(b), [
      'daemonVersion', 'apiPort', 'claude', 'codex', 'hooks', 'statusLine', 'shell', 'devices', 'connectedClients', 'sessions', 'approvals', 'usage',
      'projectsRoot', 'files', 'update', 'account', 'lan', 'downloadUrl', 'downloadLocal', 'downloadTrusted', 'apk',
    ])
    assert.deepEqual(b, {
      daemonVersion: '9.9.9', apiPort: 4321,
      claude: { path: '/usr/local/bin/stand-in-agent', version: '2.0.1', sdk: { installed: true, version: '1.0' } },
      codex: { isOn: false, release: '0.50.0' },
      hooks: { installed: true }, statusLine: { on: true }, shell: { on: false },
      devices: [{ id: 'd1' }], connectedClients: 2,
      sessions: [{ ref: 's1', engine: 'claude', condition: 'busy', workFolder: '/projects/a' }, { ref: 's2', engine: 'codex', condition: 'resting', workFolder: '/elsewhere' }],
      approvals: [{ ref: 'a1' }], usage: { today: 1 }, projectsRoot: '/projects', files: { openBeyondWorkspaces: false }, update: { automatic: true },
      account: { signedIn: true }, lan: { listenOn: 4443, ips: ['192.168.1.2'], certHash: 'ab:cd', deviceCert: false },
      downloadUrl: 'http://10.0.2.2:4321/app.apk', downloadLocal: true, downloadTrusted: false, apk: { apk: 'x' },
    })
    assert.deepEqual(r.of('downloadTarget'), [['http://10.0.2.2:4321']])
    assert.equal((await r.ask('POST', '/local/status', { token: ADMIN })).status, 200)
  } finally {
    await r.close()
  }
})

test('/local/integration install and uninstall', async () => {
  const r = await rig()
  try {
    assert.deepEqual((await r.ask('POST', '/local/integration/install', { token: ADMIN })).body, { installed: true })
    assert.deepEqual((await r.ask('POST', '/local/integration/uninstall', { token: ADMIN })).body, { installed: false })
    assert.equal((await r.ask('GET', '/local/integration/install', { token: ADMIN })).status, 404)
    assert.equal((await r.ask('GET', '/local/nothing', { token: ADMIN })).status, 404)
    assert.equal((await r.ask('GET', '/local/settings', { token: ADMIN })).status, 404)
  } finally {
    await r.close()
  }
})

test('/local/settings: everything, in order', async () => {
  const r = await rig()
  try {
    const reply = await r.ask('POST', '/local/settings', {
      token: ADMIN,
      body: {
        debugHours: 2, debugLog: true, projectsRoot: '/new-root', releaseCheck: true, autoUpdate: true, browseOutsideProjects: false,
        codex: true, lanAccess: false, claudeAgents: true, loginContinue: false,
      },
    })
    assert.equal(reply.status, 200)
    assert.deepEqual(reply.body, { projectsRoot: '/new-root', claudeAgents: false, codex: false, releaseCheck: true })
    const order = r.calls.map((c) => [c.name, ...c.args]).filter((c) => !['exists', 'updateView', 'claudeFound', 'claudeVersion', 'sdkState', 'claudeStartMode', 'claudeInstalledVersion', 'updateNotice', 'now'].includes(c[0] as string))
    assert.deepEqual(order, [
      ['setDebug', true, 2],
      ['saveSettings'],
      ['checkReleaseNow'],
      ['setAutoUpdate', true],
      ['checkReleaseNow'],
      ['broadcast', { topic: 'upgrade.changed', upgrade: { automatic: true } }],
      ['setBrowseOutside', false],
      ['setCodexEnabled', true],
      ['setLanAccess', false],
      ['setClaudeAgents', true],
      ['setLoginContinue', false],
      ['broadcast', { topic: 'claude.changed', claude: r.piece.claudeState() }],
    ])
  } finally {
    await r.close()
  }
})

test('/local/settings: the defaults, a missing projects root, and nothing given', async () => {
  const r = await rig()
  try {
    let reply = await r.ask('POST', '/local/settings', { token: ADMIN, body: { debugLog: false, projectsRoot: '/missing', releaseCheck: false, autoUpdate: false, loginContinue: true } })
    assert.equal(reply.status, 200)
    assert.deepEqual(r.of('setDebug'), [[false, 24]])
    assert.equal(r.host.settings.projectsRoot, '/projects')
    assert.equal(r.host.settings.releaseCheck, false)
    assert.equal(r.called('checkReleaseNow'), false)
    assert.deepEqual(r.broadcasts().map((b) => b.topic), ['upgrade.changed', 'claude.changed'])
    r.calls.length = 0
    reply = await r.ask('POST', '/local/settings', { token: ADMIN })
    assert.equal(reply.status, 200)
    assert.deepEqual(r.calls.map((c) => c.name), ['saveSettings'])
    // The edge: exactly the host's most hours is fine.
    reply = await r.ask('POST', '/local/settings', { token: ADMIN, body: { debugHours: 24, debugLog: true } })
    assert.equal(reply.status, 200)
    assert.deepEqual(r.of('setDebug').at(-1), [true, 24])
    reply = await r.ask('POST', '/local/settings', { token: ADMIN, body: { debugHours: 0.5, debugLog: true } })
    assert.deepEqual(r.of('setDebug').at(-1), [true, 0.5])
  } finally {
    await r.close()
  }
})
