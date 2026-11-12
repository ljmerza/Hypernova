import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openStore, type ManagedSession, type Store, type Device } from '../../src/store/core.ts'
import { setup, notInside, sameSecret } from './helpers.ts'

function session(id: string, over: Partial<ManagedSession> = {}): ManagedSession {
  return { id, cwd: `/work/${id}`, providerId: 'anthropic', model: 'claude-opus-5-5', permissionMode: 'default', createdAt: 1, ...over }
}

test('settings: a changed field reaches the file and a second open sees it', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.settings.lanAccess = true
  s.settings.terminalApp = null
  s.settings.debugUntil = 123
  s.saveSettings()
  assert.deepEqual(h.readJsonFile('settings.json'), { projectsRoot: s.settings.projectsRoot, lanAccess: true, terminalApp: null, debugUntil: 123 })
  const again = openStore(h.host)
  assert.equal(again.settings.lanAccess, true)
  assert.equal(again.settings.debugUntil, 123)
  assert.equal(again.settings.terminalApp, null)
})

test('settings is the live object, also when taken off the store', t => {
  const h = setup(t)
  const s = openStore(h.host)
  const { settings, saveSettings } = s
  assert.equal(settings, s.settings)
  settings.codex = true
  saveSettings()
  assert.equal((h.readJsonFile('settings.json') as Record<string, unknown>).codex, true)
})

test('identity is a live object', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.identity.label = 'x'
  assert.equal(openStore(h.host).identity.id, s.identity.id)
})

test('managed sessions: save, replace, isSdk, getManaged', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.saveManaged(session('a'))
  s.saveManaged(session('b', { engine: 'sdk' }))
  s.saveManaged(session('c', { engine: 'term' }))
  assert.deepEqual(s.managedSessions().map(m => m.id), ['a', 'b', 'c'])
  assert.equal(s.isSdk('a'), true, 'no engine is sdk')
  assert.equal(s.isSdk('b'), true)
  assert.equal(s.isSdk('c'), false)
  assert.equal(s.isSdk('zzz'), false)
  assert.equal(s.getManaged('zzz'), undefined)

  const a = s.getManaged('a')!
  a.title = 'Renamed'
  s.saveManaged(a)
  assert.deepEqual(s.managedSessions().map(m => m.id), ['b', 'c', 'a'], 'replaced at the end')
  s.saveManaged(session('b', { title: 'fresh' }))
  assert.deepEqual(s.managedSessions().map(m => [m.id, m.title]), [['c', undefined], ['a', 'Renamed'], ['b', 'fresh']])
  const file = h.readJsonFile('sessions.json') as ManagedSession[]
  assert.deepEqual(file.map(m => m.id), ['c', 'a', 'b'])
  assert.equal(file[1]!.title, 'Renamed')
  assert.equal(h.mode('sessions.json'), 0o600)
  assert.deepEqual(openStore(h.host).managedSessions(), s.managedSessions())
})

test('sessions from an older file keep unknown fields', t => {
  const h = setup(t)
  h.put('sessions.json', JSON.stringify([{ ...session('old'), legacy: 'yes' }]))
  const s = openStore(h.host)
  assert.equal(s.isSdk('old'), true)
  s.saveManaged(session('new'))
  assert.equal((h.readJsonFile('sessions.json') as Record<string, unknown>[])[0]!.legacy, 'yes')
})

test('setManagedProvider', t => {
  const h = setup(t)
  const s = openStore(h.host)
  s.saveManaged(session('a', { providerId: 'p-old', effort: 'high', title: 'T' }))
  s.saveManaged(session('b'))
  const before = h.writes.length
  assert.equal(s.setManagedProvider('nope', 'p-new'), null)
  assert.equal(h.writes.length, before, 'unknown id writes nothing')

  h.clock.t += 5000
  const old = s.getManaged('a')!
  const m = s.setManagedProvider('a', 'p-new')!
  assert.deepEqual(m, { ...session('a', { effort: 'high', title: 'T' }), providerId: 'p-new', model: null, providerAt: h.clock.t, providerFrom: 'p-old' })
  assert.notEqual(m, old, 'a new record')
  assert.equal(s.getManaged('a'), m)
  assert.deepEqual(s.managedSessions().map(x => x.id), ['b', 'a'])
  assert.deepEqual((h.readJsonFile('sessions.json') as ManagedSession[])[1], m)
})

test('detached functions all work', t => {
  const h = setup(t)
  const store = openStore(h.host)
  const {
    listDevices, addDevice, deviceForToken, getDevice, deviceForCert, setDeviceCert, hasDeviceCert, removeDevice,
    getProvider, findProvider, isSubscription, providerRemoved, useProvider, providerStatusSource, providerBalanceSource,
    listProviders, editProvider, saveProvider, deleteProvider, saveSettings,
    managedSessions, isSdk, getManaged, saveManaged, setManagedProvider,
  }: Store = store

  addDevice({ id: 'd', name: 'n', model: 'm', createdAt: 0, lastSeenAt: 0 }, 'detached-token')
  assert.equal(listDevices().length, 1)
  assert.equal(deviceForToken('detached-token')?.id, 'd')
  assert.equal(getDevice('d')?.id, 'd')
  assert.equal(setDeviceCert('d', 'fp', h.clock.t + 10), true)
  assert.equal(deviceForCert('fp')?.id, 'd')
  assert.equal(hasDeviceCert(getDevice('d')), true)
  assert.equal(removeDevice('d'), true)

  assert.equal(getProvider(null).id, 'anthropic')
  assert.equal(findProvider('anthropic')?.builtIn, true)
  assert.equal(isSubscription(undefined), true)
  assert.equal(providerRemoved('x'), true)
  assert.equal(useProvider('').id, 'anthropic')
  providerStatusSource(() => ({ state: 'down', text: 'Down', since: 1, resetsAt: null, budget: false }))
  providerBalanceSource(() => null)
  const r = editProvider({ kind: 'custom', baseUrl: 'https://d.example' })
  assert.equal(saveProvider({ name: 'Z' }, r.provider.id).name, 'Z')
  assert.equal(listProviders()[1]!.status?.state, 'down')
  assert.equal(deleteProvider(r.provider.id), true)
  saveSettings()

  saveManaged(session('s', { engine: 'term' }))
  assert.equal(managedSessions().length, 1)
  assert.equal(isSdk('s'), false)
  assert.equal(getManaged('s')?.id, 's')
  assert.equal(setManagedProvider('s', 'p')?.providerId, 'p')
})

test('no secret lands in a file it should not be in', t => {
  const h = setup(t)
  const s = openStore(h.host)
  const deviceToken = 'device-bearer-token-zzzzzzzzzzzzzzzzzzzzz'
  const providerKey = 'sk-provider-secret-yyyyyyyyyyyyyyyy'
  s.addDevice({ id: 'd', name: 'n', model: 'm', createdAt: 0, lastSeenAt: 0 }, deviceToken)
  h.clock.t += 120_000
  s.deviceForToken(deviceToken)
  s.saveProvider({ kind: 'custom', baseUrl: 'https://gw.example', apiKey: providerKey })
  s.saveManaged(session('x'))
  s.settings.lanAccess = true
  s.saveSettings()
  s.identity.note = 'n'

  for (const f of ['devices.json', 'settings.json', 'sessions.json', 'daemon.json']) {
    const text = h.read(f)
    notInside(text, s.adminToken, `admin token in ${f}`)
    notInside(text, s.hookSecret, `hook secret in ${f}`)
    notInside(text, deviceToken, `device token in ${f}`)
    notInside(text, providerKey, `provider key in ${f}`)
  }
  notInside(h.read('providers.json'), s.adminToken, 'admin token in providers.json')
  notInside(h.read('providers.json'), s.hookSecret, 'hook secret in providers.json')
  notInside(h.read('admin-token'), s.hookSecret, 'hook secret in admin-token')
  notInside(JSON.stringify(s.listProviders()), providerKey, 'key in listProviders')
  notInside(JSON.stringify(s.listDevices()), deviceToken, 'token in listDevices')
  // the device file holds the hash, never the token
  const dev = (h.readJsonFile('devices.json') as Device[])[0]!
  assert.match(dev.tokenHash, /^[0-9a-f]{64}$/)
  sameSecret(h.read('admin-token'), `${s.adminToken}\n`, 'admin-token file')
})
