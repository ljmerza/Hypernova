import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { rmSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { describe, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { ON_COMPUTER } from '../../src/platform.ts'
import {
  loadSdk,
  SERVER_ROOT,
  SDK_ABSENT_LINUX,
  SDK_MISSING_COMPUTER,
  SDK_NPM_NAME,
  SDK_PIN_NAME,
  SdkAbsentError,
  sdkIn,
  sdkOpener,
  sdkPresence,
} from '../../src/sdk.ts'
import { scratch, writeFiles } from './helpers.ts'

// A stand-in package of our own: a scoped name, so it sits two folders deep in node_modules.
const PKG = '@hn-test/agent-sdk-standin'
const PKG_DIR = join('node_modules', '@hn-test', 'agent-sdk-standin')

/** An ES module that records each evaluation under a key of its own and says which file it is. */
function moduleSource(marker: string, key: string): string {
  return [
    `globalThis[${JSON.stringify(key)}] = (globalThis[${JSON.stringify(key)}] ?? 0) + 1`,
    `export const marker = ${JSON.stringify(marker)}`,
    `export function query() { throw new Error('the stand-in package starts nothing') }`,
    '',
  ].join('\n')
}

function writePackage(root: string, manifest: object, files: Record<string, string>): void {
  writeFiles(root, { [join(PKG_DIR, 'package.json')]: { name: PKG, type: 'module', ...manifest } })
  writeFiles(
    root,
    Object.fromEntries(Object.entries(files).map(([name, source]) => [join(PKG_DIR, name), source])),
  )
}

const evaluations = (key: string): number => ((globalThis as Record<string, unknown>)[key] as number) ?? 0
const markerOf = (mod: unknown): unknown => (mod as { marker?: unknown }).marker

describe('SdkMissingError', () => {
  test('is a 409 agent_kit_absent refusal whose default message suits this machine', () => {
    const error = new SdkAbsentError()
    assert.ok(error instanceof Error)
    assert.equal(error.status, 409)
    assert.equal(error.code, 'agent_kit_absent')
    assert.equal(error.message, ON_COMPUTER ? SDK_MISSING_COMPUTER : SDK_ABSENT_LINUX)
    assert.equal(error.cause, undefined)
  })

  test('takes a message of its own and a standard cause', () => {
    const cause = new Error('underneath')
    const error = new SdkAbsentError('custom words', { cause })
    assert.equal(error.message, 'custom words')
    assert.equal(error.cause, cause)
    assert.equal(error.status, 409)
    assert.equal(error.code, 'agent_kit_absent')
  })

  test('both messages are exact, use the typographic apostrophe and name hypernova setup', () => {
    assert.equal(
      SDK_MISSING_COMPUTER,
      'Claude Code’s SDK isn’t installed on this Mac yet. Run hypernova setup again: it installs the daemon’s packages with npm.',
    )
    assert.equal(
      SDK_ABSENT_LINUX,
      'Claude Code’s SDK isn’t installed on this server. Run hypernova setup again: it installs the daemon’s packages with npm.',
    )
    for (const message of [SDK_MISSING_COMPUTER, SDK_ABSENT_LINUX]) {
      assert.match(message, /hypernova setup/)
      assert.ok(!message.includes("'"), 'no straight apostrophe')
    }
  })

  test('the constants have their exact values', () => {
    assert.equal(SDK_NPM_NAME, '@anthropic-ai/claude-agent-sdk')
    assert.equal(SDK_PIN_NAME, 'sdk-version')
  })
})

describe('sdkLoader: load()', () => {
  test('a missing package is refused with SdkMissingError and the state says not installed', async (t) => {
    const root = scratch(t)
    const loader = sdkOpener(root, PKG)
    const error = await loader.load().then(
      () => assert.fail('load() should reject'),
      (e: unknown) => e,
    )
    assert.ok(error instanceof SdkAbsentError)
    assert.equal(error.status, 409)
    assert.equal(error.code, 'agent_kit_absent')
    assert.ok([SDK_MISSING_COMPUTER, SDK_ABSENT_LINUX].includes(error.message))
    assert.match(error.message, /hypernova setup/)
    assert.deepEqual(loader.state(0), { installed: false, version: null, wanted: null })
  })

  test('a package that appears after a missing load is loaded by the next load(), then always the same module', async (t) => {
    const root = scratch(t)
    const key = `hn-appears-${randomUUID()}`
    const loader = sdkOpener(root, PKG)
    await assert.rejects(loader.load(), SdkAbsentError)
    await assert.rejects(loader.load(), SdkAbsentError, 'nothing was remembered: it looks again')

    writePackage(root, { version: '1.0.0', exports: './entry.mjs' }, { 'entry.mjs': moduleSource('appeared', key) })
    const first = await loader.load()
    assert.equal(markerOf(first), 'appeared')
    const second = await loader.load()
    assert.equal(second, first)

    // Whatever happens to the folder afterwards, the loaded module stays.
    rmSync(join(root, 'node_modules'), { recursive: true, force: true })
    assert.equal(await loader.load(), first)
    assert.equal(evaluations(key), 1)
  })

  test('a load under way is joined: one import for concurrent calls', async (t) => {
    const root = scratch(t)
    const key = `hn-concurrent-${randomUUID()}`
    writePackage(root, { exports: { '.': './entry.mjs' } }, { 'entry.mjs': moduleSource('joined', key) })
    const loader = sdkOpener(root, PKG)
    const [a, b, c] = await Promise.all([loader.load(), loader.load(), loader.load()])
    assert.equal(a, b)
    assert.equal(b, c)
    assert.equal(evaluations(key), 1)
  })

  test('an entry that throws on import is SdkMissingError with that cause; a good copy then loads afresh', async (t) => {
    const root = scratch(t)
    const key = `hn-broken-${randomUUID()}`
    writePackage(
      root,
      { version: '2.0.0', main: 'entry.mjs' },
      { 'entry.mjs': `throw new Error('half-fetched build ${key}')\n` },
    )
    const loader = sdkOpener(root, PKG)
    const error = await loader.load().then(
      () => assert.fail('load() should reject'),
      (e: unknown) => e,
    )
    assert.ok(error instanceof SdkAbsentError)
    assert.equal(error.status, 409)
    assert.equal(error.code, 'agent_kit_absent')
    assert.equal(error.message, ON_COMPUTER ? SDK_MISSING_COMPUTER : SDK_ABSENT_LINUX)
    assert.ok(error.cause instanceof Error)
    assert.equal(error.cause.message, `half-fetched build ${key}`)

    // Still broken: imported again (not a remembered failure), and refused again.
    const again = await loader.load().then(
      () => assert.fail('load() should reject'),
      (e: unknown) => e,
    )
    assert.ok(again instanceof SdkAbsentError)
    assert.notEqual(again, error)

    // The install fetched a good copy at the same path: the next load imports it afresh.
    writeFileSync(join(root, PKG_DIR, 'entry.mjs'), moduleSource('repaired', key))
    const mod = await loader.load()
    assert.equal(markerOf(mod), 'repaired')
    assert.equal(await loader.load(), mod)
    assert.equal(loader.state(0).installed, true)
  })

  test('a broken entry also loads afresh in a different loader for the same folder', async (t) => {
    const root = scratch(t)
    const key = `hn-broken2-${randomUUID()}`
    writePackage(root, { main: 'entry.mjs' }, { 'entry.mjs': `throw new Error('broken ${key}')\n` })
    await assert.rejects(sdkOpener(root, PKG).load(), SdkAbsentError)
    writeFileSync(join(root, PKG_DIR, 'entry.mjs'), moduleSource('second loader', key))
    assert.equal(markerOf(await sdkOpener(root, PKG).load()), 'second loader')
  })
})

describe('sdkLoader: the entry file', () => {
  const cases: Array<{ name: string; manifest: object; files: string[]; expect: string | null }> = [
    { name: 'exports as a string', manifest: { exports: './lib/a.mjs', main: 'b.mjs' }, files: ['lib/a.mjs', 'b.mjs'], expect: 'lib/a.mjs' },
    { name: 'exports["."] as a string', manifest: { exports: { '.': './dot.mjs' }, main: 'b.mjs' }, files: ['dot.mjs', 'b.mjs'], expect: 'dot.mjs' },
    {
      name: 'the import condition before node and default',
      manifest: { exports: { '.': { default: './d.mjs', node: './n.mjs', import: './i.mjs' } } },
      files: ['d.mjs', 'n.mjs', 'i.mjs'],
      expect: 'i.mjs',
    },
    {
      name: 'the node condition before default',
      manifest: { exports: { '.': { default: './d.mjs', node: './n.mjs', require: './r.cjs' } } },
      files: ['d.mjs', 'n.mjs'],
      expect: 'n.mjs',
    },
    {
      name: 'the default condition',
      manifest: { exports: { '.': { types: './x.d.ts', default: './d.mjs' } } },
      files: ['d.mjs'],
      expect: 'd.mjs',
    },
    {
      name: 'a condition that is not a string is passed over',
      manifest: { exports: { '.': { import: { types: './x.d.ts', default: './nested.mjs' }, node: './n.mjs' } } },
      files: ['nested.mjs', 'n.mjs'],
      expect: 'n.mjs',
    },
    {
      name: 'main when "." names no usable condition',
      manifest: { exports: { '.': { types: './x.d.ts' } }, main: './lib/main.mjs' },
      files: ['lib/main.mjs'],
      expect: 'lib/main.mjs',
    },
    { name: 'main with no exports', manifest: { main: 'main.mjs' }, files: ['main.mjs', 'index.js'], expect: 'main.mjs' },
    { name: 'index.js with neither', manifest: {}, files: ['index.js'], expect: 'index.js' },
    { name: 'a missing entry file is not there', manifest: { main: 'gone.mjs' }, files: ['index.js'], expect: null },
    { name: 'a missing exports target is not there (no fallback to main)', manifest: { exports: './gone.mjs', main: 'm.mjs' }, files: ['m.mjs'], expect: null },
    { name: 'no index.js is not there', manifest: {}, files: ['other.mjs'], expect: null },
  ]

  for (const c of cases) {
    test(c.name, async (t) => {
      const root = scratch(t)
      const key = `hn-entry-${randomUUID()}`
      writePackage(
        root,
        { version: '3.1.4', ...c.manifest },
        Object.fromEntries(c.files.map((file) => [file, moduleSource(file, key)])),
      )
      const loader = sdkOpener(root, PKG)
      if (c.expect === null) {
        assert.deepEqual(loader.state(0), { installed: false, version: null, wanted: null })
        await assert.rejects(loader.load(), SdkAbsentError)
        assert.equal(evaluations(key), 0)
      } else {
        assert.deepEqual(loader.state(0), { installed: true, version: '3.1.4', wanted: null })
        assert.equal(markerOf(await loader.load()), c.expect)
      }
    })
  }

  test('a package.json that is not JSON is not there', async (t) => {
    const root = scratch(t)
    writeFiles(root, { [join(PKG_DIR, 'package.json')]: '{ "name": ', [join(PKG_DIR, 'index.js')]: 'export {}\n' })
    const loader = sdkOpener(root, PKG)
    assert.equal(loader.state(0).installed, false)
    await assert.rejects(loader.load(), SdkAbsentError)
  })

  test('a version that is not a string is null', (t) => {
    const root = scratch(t)
    writePackage(root, { version: 7 }, { 'index.js': 'export {}\n' })
    assert.deepEqual(sdkOpener(root, PKG).state(0), { installed: true, version: null, wanted: null })
  })
})

describe('sdkLoader: wanted', () => {
  const lockfile = (version: unknown) => ({
    name: 'daemon',
    lockfileVersion: 3,
    packages: { '': { name: 'daemon' }, [`node_modules/${PKG}`]: { version }, 'node_modules/other': { version: '9.9.9' } },
  })

  test('from sdk-version, trimmed, before the lockfile', (t) => {
    const root = scratch(t)
    writeFiles(root, { [SDK_PIN_NAME]: '  \n0.4.2-pinned \t\n', 'package-lock.json': lockfile('0.1.0') })
    assert.equal(sdkOpener(root, PKG).state(0).wanted, '0.4.2-pinned')
  })

  test('from the lockfile when sdk-version is empty after trimming', (t) => {
    const root = scratch(t)
    writeFiles(root, { [SDK_PIN_NAME]: ' \n\t\n', 'package-lock.json': lockfile('0.1.0') })
    assert.equal(sdkOpener(root, PKG).state(0).wanted, '0.1.0')
  })

  test('from the lockfile when there is no sdk-version', (t) => {
    const root = scratch(t)
    writeFiles(root, { 'package-lock.json': lockfile('0.2.0') })
    assert.equal(sdkOpener(root, PKG).state(0).wanted, '0.2.0')
  })

  test('null with neither, with a lockfile that does not record the package, or an unusable version', (t) => {
    const root = scratch(t)
    assert.equal(sdkOpener(root, PKG).state(0).wanted, null)
    for (const lock of [lockfile(''), lockfile(12), { packages: {} }, 'not json at all']) {
      const other = scratch(t)
      writeFiles(other, { 'package-lock.json': lock })
      assert.equal(sdkOpener(other, PKG).state(0).wanted, null)
    }
  })
})

describe('sdkLoader: state()', () => {
  test('looks at most once in 5 s by its now, again after 5 s', (t) => {
    const root = scratch(t)
    const loader = sdkOpener(root, PKG)
    assert.equal(loader.state(10_000).installed, false)

    writePackage(root, { version: '5.0.0' }, { 'index.js': 'export {}\n' })
    assert.deepEqual(loader.state(10_000), { installed: false, version: null, wanted: null })
    assert.deepEqual(loader.state(14_999), { installed: false, version: null, wanted: null }, 'the kept look')
    assert.deepEqual(loader.state(15_000), { installed: true, version: '5.0.0', wanted: null }, 'a new look')

    rmSync(join(root, 'node_modules'), { recursive: true, force: true })
    assert.equal(loader.state(19_999).installed, true, 'the kept look')
    assert.deepEqual(loader.state(20_000), { installed: false, version: null, wanted: null })
  })

  test('a successful load throws the kept look away; installed stays true, version follows the folder', async (t) => {
    const root = scratch(t)
    const loader = sdkOpener(root, PKG)
    assert.equal(loader.state(1_000).installed, false)
    writePackage(root, { version: '6.0.0' }, { 'index.js': moduleSource('six', `hn-state-${randomUUID()}`) })
    assert.equal(loader.state(1_001).installed, false, 'still the kept look')
    await loader.load()
    assert.deepEqual(loader.state(1_002), { installed: true, version: '6.0.0', wanted: null }, 'looked again')

    rmSync(join(root, 'node_modules'), { recursive: true, force: true })
    assert.deepEqual(loader.state(1_003), { installed: true, version: '6.0.0', wanted: null }, 'kept')
    assert.deepEqual(loader.state(7_002), { installed: true, version: null, wanted: null }, 'a load succeeded once')
  })

  test('a caller changing the answer does not change the kept look', (t) => {
    const root = scratch(t)
    const loader = sdkOpener(root, PKG)
    const answer = loader.state(0)
    answer.installed = true
    assert.equal(loader.state(1).installed, false)
  })
})

describe('the daemon’s own loader', () => {
  test('DAEMON_DIR is the folder above the one sdk.ts sits in', () => {
    // This test file sits two folders below the daemon's folder, as sdk.ts sits one below.
    const here = dirname(fileURLToPath(import.meta.url))
    assert.equal(SERVER_ROOT, resolve(here, '..', '..'))
  })

  test('sdkAt(dir) reads that folder', (t) => {
    const root = scratch(t)
    writeFiles(root, {
      [SDK_PIN_NAME]: '7.7.7\n',
      [join('node_modules', '@anthropic-ai', 'claude-agent-sdk', 'package.json')]: {
        name: SDK_NPM_NAME,
        version: '7.7.7',
        type: 'module',
        exports: { '.': { import: './sdk.mjs' } },
      },
      [join('node_modules', '@anthropic-ai', 'claude-agent-sdk', 'sdk.mjs')]: 'export {}\n',
    })
    assert.deepEqual(sdkIn(root), { installed: true, version: '7.7.7', wanted: '7.7.7' })
    assert.deepEqual(sdkIn(scratch(t)), { installed: false, version: null, wanted: null })
  })

  test('sdkState() describes DAEMON_DIR', async () => {
    assert.deepEqual(sdkPresence(), sdkIn(SERVER_ROOT))
    if (!sdkPresence().installed) await assert.rejects(loadSdk(), SdkAbsentError)
  })
})
