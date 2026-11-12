import { test } from 'node:test'
import assert from 'node:assert/strict'
import { join, relative, isAbsolute } from 'node:path'
import { readFileSync } from 'node:fs'
import { openStore } from '../../src/store/core.ts'
import { makeHost, tempRoot } from './host.ts'
import { setup, sameSecret } from './helpers.ts'

const B64URL = /^[A-Za-z0-9_-]+$/

test('guard: the host folders are under the temporary folder', t => {
  const h = setup(t)
  const tmp = tempRoot()
  for (const p of [h.root, h.dir, h.home]) {
    const rel = relative(tmp, p)
    assert.ok(rel !== '' && !rel.startsWith('..') && !isAbsolute(rel), `${p} is not under ${tmp}`)
  }
  assert.ok(h.root.includes('store-test-'))
})

test('guard: the code never takes folders from the environment', () => {
  const src = readFileSync(new URL('../../src/store/core.ts', import.meta.url), 'utf8')
  assert.ok(!/homedir\s*\(/.test(src), 'core.ts calls homedir()')
  assert.ok(!/process\.env/.test(src), 'core.ts reads process.env')
  assert.ok(!/child_process/.test(src), 'core.ts imports child_process')
  assert.ok(!/console\./.test(src), 'core.ts logs')
})

test('opening an empty folder creates identity, secrets and settings', t => {
  const h = setup(t)
  const s = openStore(h.host)
  const daemon = h.readJsonFile('daemon.json') as Record<string, unknown>
  assert.equal(typeof daemon.id, 'string')
  assert.equal((daemon.id as string).length, 16)
  assert.match(daemon.id as string, B64URL)
  assert.equal(s.identity.id, daemon.id)

  for (const [name, value] of [['admin-token', s.adminToken], ['hook-secret', s.hookSecret]] as const) {
    const text = h.read(name)
    assert.ok(text.endsWith('\n') && !text.slice(0, -1).includes('\n'), `${name} is one line`)
    assert.equal(text.length, 44, `${name} length`)
    assert.ok(B64URL.test(text.trim()), `${name} is base64url`)
    sameSecret(text.trim(), value, name)
    assert.equal(h.mode(name), 0o600)
  }
  assert.ok(s.adminToken !== s.hookSecret, 'admin token and hook secret differ')
  assert.equal(h.mode('daemon.json'), 0o600)
  assert.deepEqual(h.readJsonFile('settings.json'), { projectsRoot: join(h.home, 'Projects') })
  assert.equal(s.settings.projectsRoot, join(h.home, 'Projects'))
  assert.equal(h.host.exists(join(h.home, 'Projects')), false, 'projectsRoot folder never created')
})

test('opening prefers <home>/Programming when it exists', t => {
  const h = setup(t, { programming: true })
  const s = openStore(h.host)
  assert.equal(s.settings.projectsRoot, join(h.home, 'Programming'))
  assert.deepEqual(h.readJsonFile('settings.json'), { projectsRoot: join(h.home, 'Programming') })
})

test('opening again gives the same identity, secrets and settings and writes nothing', t => {
  const h = setup(t)
  const a = openStore(h.host)
  const before = h.writes.length
  const b = openStore(h.host)
  assert.equal(h.writes.length, before, 'second open wrote nothing')
  assert.equal(b.identity.id, a.identity.id)
  sameSecret(b.adminToken, a.adminToken, 'admin token')
  sameSecret(b.hookSecret, a.hookSecret, 'hook secret')
  assert.deepEqual(b.settings, a.settings)
  assert.equal(b.listProviders()[0]!.id, 'anthropic')
  assert.equal(h.host.exists(h.file('providers.json')), false, 'built-in provider stays in memory')
})

test('an existing daemon.json keeps its other fields', t => {
  const h = setup(t)
  h.put('daemon.json', JSON.stringify({ name: 'box', port: 4000 }))
  const s = openStore(h.host)
  const d = h.readJsonFile('daemon.json') as Record<string, unknown>
  assert.equal(d.name, 'box')
  assert.equal(d.port, 4000)
  assert.equal((d.id as string).length, 16)
  assert.equal(s.identity.name, 'box')
})

test('a daemon.json with an id keeps it and is not written', t => {
  const h = setup(t)
  h.put('daemon.json', JSON.stringify({ id: 'abc', extra: [1] }))
  const s = openStore(h.host)
  assert.equal(s.identity.id, 'abc')
  assert.deepEqual(s.identity.extra, [1])
  assert.ok(!h.writes.includes(h.file('daemon.json')))
})

test('a daemon.json with an empty or non-string id gets a new one', t => {
  for (const id of ['', 42, null]) {
    const h = setup(t)
    h.put('daemon.json', JSON.stringify({ id, keep: true }))
    const s = openStore(h.host)
    assert.equal(s.identity.id.length, 16)
    assert.deepEqual(h.readJsonFile('daemon.json'), { id: s.identity.id, keep: true })
  }
})

test('secret files: trimmed, and whitespace-only gets a new secret', t => {
  const h = setup(t)
  h.put('admin-token', '  given-admin-token \n\n')
  h.put('hook-secret', ' \n\t ')
  const s = openStore(h.host)
  sameSecret(s.adminToken, 'given-admin-token', 'admin token trimmed')
  assert.equal(s.hookSecret.length, 43)
  const text = h.read('hook-secret')
  sameSecret(text, `${s.hookSecret}\n`, 'hook-secret file')
  assert.ok(!h.writes.includes(h.file('admin-token')), 'existing admin token not rewritten')
})

test('settings: startModes is dropped, unknown fields kept', t => {
  const h = setup(t)
  h.put('settings.json', JSON.stringify({ projectsRoot: '/x/y', startModes: { a: 1 }, futureThing: 'keep' }))
  const s = openStore(h.host)
  assert.deepEqual(h.readJsonFile('settings.json'), { projectsRoot: '/x/y', futureThing: 'keep' })
  assert.equal((s.settings as Record<string, unknown>).futureThing, 'keep')
  assert.ok(!('startModes' in s.settings))
})

test('settings with an unknown field and a root are not rewritten', t => {
  const h = setup(t)
  h.put('settings.json', JSON.stringify({ projectsRoot: '/x/y', other: 1 }))
  openStore(h.host)
  assert.ok(!h.writes.includes(h.file('settings.json')))
})

test('broken JSON in each file reads as empty', t => {
  const h = setup(t)
  for (const f of ['daemon.json', 'devices.json', 'providers.json', 'settings.json', 'sessions.json']) h.put(f, '{not json')
  const s = openStore(h.host)
  assert.equal(s.identity.id.length, 16)
  assert.deepEqual(s.listDevices(), [])
  assert.deepEqual(s.listProviders().map(p => p.id), ['anthropic'])
  assert.equal(s.settings.projectsRoot, join(h.home, 'Projects'))
  assert.deepEqual(s.managedSessions(), [])
})

test('files of the wrong shape read as empty', t => {
  const shapes: [string, string, string, string, string][] = [
    ['[]', '{}', '{}', '[]', '{}'],
    ['null', 'null', 'null', 'null', 'null'],
    ['"text"', '5', 'true', '"x"', '7'],
  ]
  for (const [daemon, devices, providers, settings, sessions] of shapes) {
    const h = makeHost()
    try {
      h.put('daemon.json', daemon)
      h.put('devices.json', devices)
      h.put('providers.json', providers)
      h.put('settings.json', settings)
      h.put('sessions.json', sessions)
      const s = openStore(h.host)
      assert.equal(s.identity.id.length, 16)
      assert.ok(!Array.isArray(s.identity))
      assert.deepEqual(h.readJsonFile('daemon.json'), { id: s.identity.id })
      assert.deepEqual(s.listDevices(), [])
      assert.deepEqual(s.listProviders().map(p => p.id), ['anthropic'])
      assert.deepEqual(h.readJsonFile('settings.json'), { projectsRoot: join(h.home, 'Projects') })
      assert.deepEqual(s.managedSessions(), [])
    } finally {
      h.cleanup()
    }
  }
})

test('array elements that are not objects are skipped', t => {
  const h = setup(t)
  h.put('devices.json', JSON.stringify([1, null, 'x', [], { id: 'd1', name: 'n', tokenHash: 'h' }]))
  h.put('sessions.json', JSON.stringify([null, { id: 's1', cwd: '/', providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 1 }, 3]))
  h.put('providers.json', JSON.stringify([false, { id: 'p1', name: 'P', kind: 'custom', baseUrl: 'https://a.example', apiKey: null, models: {}, builtIn: false }]))
  const s = openStore(h.host)
  assert.deepEqual(s.listDevices().map(d => d.id), ['d1'])
  assert.deepEqual(s.managedSessions().map(m => m.id), ['s1'])
  assert.deepEqual(s.listProviders().map(p => p.id), ['anthropic', 'p1'])
})

test('a write that fails is passed on', t => {
  const h = setup(t)
  h.failWrites.on = true
  assert.throws(() => openStore(h.host), /disk full/)
})
