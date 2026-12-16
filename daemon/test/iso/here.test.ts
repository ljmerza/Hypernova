// Isolated sessions on a Mac (iso/here.ts; docs/PROTOCOL.md, "Isolated sessions"): they need Docker on a Linux server,
// so on a Mac their routes answer 501 feature_missing with capability "isolated" and `hypernova isolated` says why and
// exits 1, before anything is started. A Mac is played on any machine by a child Node whose process.platform is darwin.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { pathToFileURL } from 'node:url'
import { throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-iso-here-', { real: true, made: ['home'] })
const SRC = join(import.meta.dirname, '..', '..', 'src')
const AS_MAC = `data:text/javascript,Object.defineProperty(process,'platform',{value:'darwin'})`
const env = { ...process.env, HOME: place.home, HYPERNOVA_SUPPORT: place.support, HYPERNOVA_LOGS: place.logs }

const { ISOLATED_WHY_NOT, isolatedHere, refuseIsolatedHere } = await import('../../src/iso/here.ts')

test('only Linux runs them; elsewhere the refusal is feature_missing, isolated, with why', () => {
  assert.equal(isolatedHere('linux'), true)
  assert.equal(isolatedHere('darwin'), false)
  assert.doesNotThrow(() => refuseIsolatedHere('linux'))
  assert.throws(() => refuseIsolatedHere('darwin'), (e: any) =>
    e.status === 501 && e.code === 'feature_missing' && e.extra?.capability === 'isolated' && e.message === ISOLATED_WHY_NOT)
})

// Each route called as a paired phone would, in a child that is a Mac: what it threw, or that it went on.
const probe = place.at('routes-probe.mjs')
writeFileSync(probe, [
  `const { isolatedSetupRoute } = await import(${JSON.stringify(pathToFileURL(join(SRC, 'iso', 'setup.ts')).href)})`,
  `const { isolatedStartRoute } = await import(${JSON.stringify(pathToFileURL(join(SRC, 'iso', 'route.ts')).href)})`,
  'const call = (method, path, body) => ({ method, path, body: async () => body, res: {} })',
  'const start = isolatedStartRoute({ next: async () => true, on: () => true, localNetwork: () => false })',
  'const asks = {',
  '  setup: () => isolatedSetupRoute(call("GET", "/api/isolated/setup")),',
  '  turnOn: () => isolatedSetupRoute(call("PUT", "/api/isolated/setup", { field: "isolated", setTo: true, sure: true })),',
  '  image: () => isolatedSetupRoute(call("POST", "/api/isolated/image", { sure: true })),',
  '  start: () => start(call("POST", "/api/chats", { isIsolated: true, confirmIsolated: true, workspacePath: "/nowhere" })),',
  '  ordinary: () => start(call("POST", "/api/chats", { workspacePath: "/nowhere" })),',
  '}',
  'const out = {}',
  'for (const [name, ask] of Object.entries(asks)) {',
  '  try { out[name] = ["went", await ask()] } catch (e) { out[name] = [e.status, e.code, e.extra?.capability ?? null, e.message] }',
  '}',
  'console.log(JSON.stringify(out))',
].join('\n'))

test('on a Mac: the setup, turning on, the image and a start are refused; an ordinary session is not theirs', () => {
  const r = spawnSync(process.execPath, ['--import', AS_MAC, probe], { env, encoding: 'utf8', timeout: 60_000 })
  assert.equal(r.status, 0, r.stderr)
  const got = JSON.parse(r.stdout.trim().split('\n').pop()!)
  const refused = [501, 'feature_missing', 'isolated', ISOLATED_WHY_NOT]
  assert.deepEqual(got, { setup: refused, turnOn: refused, image: refused, start: refused, ordinary: ['went', false] })
})

test('on a Mac: hypernova isolated says why and exits 1, for each of its commands; usage still answers', () => {
  const cli = join(SRC, 'cli', 'hypernova.ts')
  for (const words of [['status'], ['on'], ['off'], ['image'], ['token', '--setup'], ['token'], ['run', '--folder', '/nowhere', 'x'], ['watch', 'x'], ['tell', 'x', 'y'], ['stop', 'x']]) {
    const r = spawnSync(process.execPath, ['--import', AS_MAC, cli, 'isolated', ...words], { env, encoding: 'utf8', timeout: 60_000, input: '' })
    assert.equal(r.status, 1, `${words.join(' ')}: ${r.stdout}${r.stderr}`)
    assert.equal(r.stderr, `${ISOLATED_WHY_NOT}\n`, words.join(' '))
    assert.equal(r.stdout, '', words.join(' '))
  }
  const help = spawnSync(process.execPath, ['--import', AS_MAC, cli, 'isolated', 'help'], { env, encoding: 'utf8', timeout: 60_000 })
  assert.equal(help.status, 0)
  assert.match(help.stderr, /^usage: hypernova isolated/)
})
