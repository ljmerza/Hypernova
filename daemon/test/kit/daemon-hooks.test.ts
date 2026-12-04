// D rows, exactly: the server's two modules are swapped (by a module resolve hook) for recording fakes, so this
// file sees what the kit loads, when it opens and closes, what it pairs and what it asks. It never loads the real
// modules, so it holds the same against the real server. daemon.test.ts runs the kit against the real modules.
import assert from 'node:assert/strict'
import { createServer, type IncomingHttpHeaders } from 'node:http'
import { registerHooks } from 'node:module'
import { after, before, test } from 'node:test'
import { callDaemon, usePorts } from '../helpers/e2e.ts'
import { pairedDaemon, rawCall, throwaway } from '../helpers/kit.ts'
import { count, fake } from './fixtures/fake-state.ts'

const swap = new Map([
  [new URL('../../src/http.ts', import.meta.url).href, new URL('./fixtures/fake-http.ts', import.meta.url).href],
  [new URL('../../src/store.ts', import.meta.url).href, new URL('./fixtures/fake-store.ts', import.meta.url).href],
])
registerHooks({
  resolve(specifier, context, nextResolve) {
    const found = nextResolve(specifier, context)
    const to = swap.get(found.url)
    return to ? { ...found, url: to } : found
  },
})

const place = await throwaway('kit-daemon-hooks-', { ports: true, clean: true })
// Listeners take their ports from the variables when opened, so each open below names its daemon's ports first.
const usingPorts = (ports: { api: number; local: number }): void => {
  process.env.HYPERNOVA_API_PORT = `${ports.api}`
  process.env.HYPERNOVA_LOCAL_PORT = `${ports.local}`
}
const loads = (): { http: number; store: number } => ({ http: fake.httpLoads, store: fake.storeLoads })
const loadedAtImport = loads()

// D2: an unset (or empty) port variable fails at once, before anything is loaded.
const missing: Record<string, string> = {}
for (const [name, value] of [['HYPERNOVA_API_PORT', undefined], ['HYPERNOVA_LOCAL_PORT', undefined], ['HYPERNOVA_API_PORT', '']] as const) {
  const was = process.env[name]
  if (value === undefined) delete process.env[name]
  else process.env[name] = value
  missing[`${name}=${value}`] = await pairedDaemon().then(
    () => 'resolved',
    (error: Error) => error.message,
  )
  process.env[name] = was
}
const loadedAfterMissing = loads()
const pairedAfterMissing = fake.phones.length

// D4 `before` (the default), with listeners that start listening only after 150 ms. Its after hook is registered
// at the call, so it runs before the one this file registers next.
fake.plans.set(place.api!, { listenAfter: 150 })
const firstStarted = Date.now()
const calling = pairedDaemon()
let closedBeforeMine = false
after(() => {
  closedBeforeMine = count(fake.stops, place.api!) === 1
})
const first = await calling
const firstEnded = Date.now()
const loadedAfterCall = loads()

// D4 `now`, with a health check that answers 503 three times first.
const nowPorts = await usePorts()
fake.plans.set(nowPorts.api, { health: (asked) => (asked < 3 ? 503 : 200) })
const second = await pairedDaemon({ start: 'now', token: 'given-token', phone: { id: 'second', name: 'Second', model: 'Tab' } })
const openedRightAfterNow = count(fake.opens, nowPorts.api)

// D4 `later`, with listeners that start listening only after 150 ms (refused until then).
const laterPorts = await usePorts()
fake.plans.set(laterPorts.api, { listenAfter: 150 })
const third = await pairedDaemon({ start: 'later', phone: { name: 'Third' } })

// D5a: listeners whose health never answers 2xx.
const neverPorts = await usePorts()
fake.plans.set(neverPorts.api, { health: () => 500 })
const never = await pairedDaemon({ start: 'later', phone: { id: 'never' } })

// D6, D7: a daemon never opened; this file's own recorder listens on its API port instead.
const recPorts = await usePorts()
const rec = await pairedDaemon({ start: 'later', phone: { id: 'rec' } })
type Seen = { method: string; url: string; headers: IncomingHttpHeaders; body: string }
const seen: Seen[] = []
const recorder = createServer((req, res) => {
  let body = ''
  req.setEncoding('utf8')
  req.on('data', (part: string) => (body += part))
  req.on('end', () => {
    seen.push({ method: req.method!, url: req.url!, headers: req.headers, body })
    res.writeHead(201, { 'content-type': 'application/json', 'x-recorder': 'yes' }).end('{"seen":true}')
  })
})
await new Promise<void>((done) => recorder.listen(recPorts.api, '127.0.0.1', () => done()))

// After every daemon's own `after` hook: each was closed exactly as often as it was opened.
after(async () => {
  recorder.closeAllConnections()
  recorder.close()
  const leftOpen = fake.open.size
  for (const stop of [...fake.open]) await stop()
  assert.equal(leftOpen, 0, 'every listener the kit opened was closed by its after hook')
  assert.equal(closedBeforeMine, true, 'the `before` daemon’s after hook ran before the one registered after it')
  assert.deepEqual(
    [place.api!, nowPorts.api, laterPorts.api, neverPorts.api, recPorts.api].map((port) => [count(fake.opens, port), count(fake.stops, port)]),
    [
      [1, 1],
      [2, 2],
      [1, 1],
      [1, 1],
      [0, 0],
    ],
  )
})

const healthOn = (port: number) => fake.health.filter((h) => h.port === port)

test('D1: the server modules are loaded at the call, not when the kit is imported', () => {
  assert.deepEqual(loadedAtImport, { http: 0, store: 0 })
  assert.deepEqual(loadedAfterCall, { http: 1, store: 1 })
})

test('D2: an unset port variable rejects at once, naming it, before anything is loaded', () => {
  assert.match(missing['HYPERNOVA_API_PORT=undefined'], /HYPERNOVA_API_PORT/)
  assert.match(missing['HYPERNOVA_LOCAL_PORT=undefined'], /HYPERNOVA_LOCAL_PORT/)
  assert.match(missing['HYPERNOVA_API_PORT='], /HYPERNOVA_API_PORT/)
  assert.deepEqual(loadedAfterMissing, { http: 0, store: 0 })
  assert.equal(pairedAfterMissing, 0)
})

test('D3: the default phone, seen now, with a fresh random token of 40+ letters and digits', () => {
  const [paired] = fake.phones
  assert.deepEqual({ ...paired.phone, createdAt: 0, lastSeenAt: 0 }, { id: 'phone', name: 'Phone', model: 'Pixel', createdAt: 0, lastSeenAt: 0 })
  assert.equal(paired.phone.createdAt, paired.phone.lastSeenAt)
  assert.ok(paired.phone.createdAt >= firstStarted && paired.phone.createdAt <= firstEnded)
  assert.equal(paired.token, first.token)
  assert.match(first.token, /^[A-Za-z0-9]{40,}$/)
  assert.match(third.token, /^[A-Za-z0-9]{40,}$/)
  assert.equal(new Set([first.token, third.token, never.token, rec.token]).size, 4)
})

test('D3: the phone and token given, each phone field defaulted on its own', () => {
  const given = fake.phones.find((p) => p.phone.id === 'second')!
  assert.equal(given.token, 'given-token')
  assert.equal(second.token, 'given-token')
  assert.equal(given.phone.name, 'Second')
  assert.equal(given.phone.model, 'Tab')
  const partial = fake.phones.find((p) => p.token === third.token)!
  assert.equal(partial.phone.id, 'phone')
  assert.equal(partial.phone.name, 'Third')
  assert.equal(partial.phone.model, 'Pixel')
})

test('D4 before: opened by a before hook the tests waited for, until it answered', async () => {
  assert.equal(count(fake.opens, place.api!), 1)
  assert.equal(healthOn(place.api!).length, 1, 'health answered before the first test')
  assert.ok(Date.now() - firstStarted >= 140)
  assert.equal(first.ready, undefined)
  assert.equal((await rawCall(first.api, { method: 'GET', path: '/api/health' })).status, 200)
})

test('D4 now: opened at once; ready settles once health answers 2xx', async () => {
  assert.equal(openedRightAfterNow, 1)
  assert.ok(second.ready instanceof Promise)
  await second.ready
  assert.deepEqual(
    healthOn(nowPorts.api).map((h) => h.method),
    ['GET', 'GET', 'GET', 'GET'],
    'asked until the first 2xx, and no more',
  )
})

test('D4 later: not opened until the file calls open(); open() waits through refused connections', async () => {
  assert.equal(count(fake.opens, laterPorts.api), 0)
  assert.equal(count(fake.opens, neverPorts.api), 0)
  assert.equal(count(fake.opens, recPorts.api), 0)
  assert.equal(third.ready, undefined)
  usingPorts(laterPorts)
  const started = Date.now()
  await third.open()
  assert.ok(Date.now() - started >= 140, 'waited for the listener')
  assert.equal(count(fake.opens, laterPorts.api), 1)
  assert.equal(healthOn(laterPorts.api).length, 1, 'refused tries are not answers')
  assert.equal((await rawCall(third.api, { method: 'GET', path: '/api/health' })).status, 200)
})

test('D5: the handle names its ports and token', () => {
  assert.equal(first.api, place.api)
  assert.equal(first.local, place.local)
  assert.equal(second.api, nowPorts.api)
  assert.equal(second.local, nowPorts.local)
})

test('D5: opening while open does nothing; closing twice is fine; it opens again after', async () => {
  await second.ready
  await second.open()
  await second.open()
  assert.equal(count(fake.opens, nowPorts.api), 1)
  await second.close()
  await second.close()
  assert.equal(count(fake.stops, nowPorts.api), 1)
  await assert.rejects(rawCall(second.api, { method: 'GET', path: '/api/health' }), { code: 'ECONNREFUSED' })
  usingPorts(nowPorts)
  await second.open()
  assert.equal(count(fake.opens, nowPorts.api), 2)
  assert.equal((await rawCall(second.api, { method: 'GET', path: '/api/health' })).status, 200)
})

test('D5a: the health question carries no token and no headers beyond host', () => {
  assert.ok(fake.health.length > 0)
  for (const asked of fake.health) {
    assert.equal(asked.method, 'GET')
    assert.equal(asked.headers.host, `127.0.0.1:${asked.port}`)
    assert.deepEqual(Object.keys(asked.headers).filter((name) => !['host', 'connection'].includes(name)), [])
  }
})

test('D5a: with no 2xx answer, open() settles anyway after 100 tries 20 ms apart', async () => {
  usingPorts(neverPorts)
  const started = Date.now()
  await never.open()
  assert.equal(healthOn(neverPorts.api).length, 100)
  assert.ok(Date.now() - started >= 99 * 20)
})

test('D6: call() is callDaemon with the handle’s token', async () => {
  const got = await rec.call('POST', '/api/things?x=1', { a: [1, 'b'] })
  const byHand = await callDaemon(rec.api, rec.token, 'POST', '/api/things?x=1', { a: [1, 'b'] })
  assert.equal(seen.length, 2)
  assert.deepEqual(seen[0], seen[1])
  assert.equal(seen[0].headers.authorization, `Bearer ${rec.token}`)
  assert.equal(seen[0].headers.protocol, '2')
  assert.equal(got.status, 201)
  assert.equal(got.headers['x-recorder'], 'yes')
  assert.equal(got.text, '{"seen":true}')
  assert.deepEqual(got.json, { seen: true })
  assert.deepEqual({ ...got, headers: {} }, { ...byHand, headers: {} })
  await rec.call('GET', '/v1/other')
  assert.equal(seen[2].body, '')
  assert.equal(seen[2].headers.authorization, `Bearer ${rec.token}`)
})

test('D7: callAs() is callDaemon with another token, or none', async () => {
  seen.length = 0
  await rec.callAs('another-token', 'DELETE', '/api/things/1', { why: 'test' })
  await callDaemon(rec.api, 'another-token', 'DELETE', '/api/things/1', { why: 'test' })
  await rec.callAs(null, 'GET', '/api/things')
  await callDaemon(rec.api, null, 'GET', '/api/things')
  assert.deepEqual(seen[0], seen[1])
  assert.equal(seen[0].headers.authorization, 'Bearer another-token')
  assert.deepEqual(seen[2], seen[3])
  assert.equal(seen[2].headers.authorization, undefined)
})

test('D8: pair() pairs another phone, with the same defaults', async () => {
  const before = Date.now()
  await first.pair('tablet-token', { id: 'tablet' })
  await first.pair('watch-token', { id: 'watch', name: 'Watch', model: 'Round' })
  const [tablet, watch] = fake.phones.slice(-2)
  assert.equal(tablet.token, 'tablet-token')
  assert.deepEqual([tablet.phone.id, tablet.phone.name, tablet.phone.model], ['tablet', 'Phone', 'Pixel'])
  assert.equal(tablet.phone.createdAt, tablet.phone.lastSeenAt)
  assert.ok(tablet.phone.createdAt >= before && tablet.phone.createdAt <= Date.now())
  assert.equal(watch.token, 'watch-token')
  assert.deepEqual([watch.phone.id, watch.phone.name, watch.phone.model], ['watch', 'Watch', 'Round'])
})
