import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { openInstall, versionAtLeast, newestOf, FLOOR_VERSION, CHECKED_VERSION, type InstallDeps } from '../../src/codex/install.ts'
import { tempDir } from './host-stub.ts'
import { fakeCodexProgram, linesOf } from './helpers.ts'

function deps(home: string, over: Partial<InstallDeps> = {}): InstallDeps & { traces: any[] } {
  const traces: any[] = []
  return {
    env: {},
    platform: 'linux',
    homeDir: home,
    packageManagerDirs: () => [],
    loginShell: () => '/bin/false',
    underWsl: () => false,
    onWindowsDrive: () => false,
    trace: (area, event, fields) => { traces.push({ area, event, fields }) },
    describeExit: (e: any) => (e ? e.code ?? 'error' : 0),
    describeArgs: (a) => ({ sub: a.filter((x) => !x.startsWith('-')).join(' '), flags: a.filter((x) => x.startsWith('-')) }),
    traces,
    ...over,
  }
}

// A codex installed system-wide on this computer would be found by the fixed candidates; those tests skip then.
const systemCodex = ['/usr/local/bin/codex', '/usr/bin/codex'].some((p) => fs.existsSync(p))
const locateOpts = { skip: systemCodex ? 'a codex is installed system-wide here' : false }

function withTemp(f: (dir: string) => Promise<void> | void) {
  return async () => {
    const dir = tempDir('codex-install-')
    try { await f(dir) } finally { fs.rmSync(dir, { recursive: true, force: true }) }
  }
}

test('versionAtLeast around the floor', () => {
  assert.equal(FLOOR_VERSION, '0.163.0')
  assert.equal(CHECKED_VERSION, '0.164.0')
  assert.equal(versionAtLeast('0.163.0', FLOOR_VERSION), true)
  assert.equal(versionAtLeast('0.162.9', FLOOR_VERSION), false)
  assert.equal(versionAtLeast('0.164.0', FLOOR_VERSION), true)
  assert.equal(versionAtLeast('1.0.0', FLOOR_VERSION), true)
  assert.equal(versionAtLeast('0.163', FLOOR_VERSION), true)
  assert.equal(versionAtLeast('0.163.0-alpha', FLOOR_VERSION), true)
  assert.equal(versionAtLeast('0.163.0', '0.163.0-1'), false)
  assert.equal(versionAtLeast('0.x.0', '0.1.0'), false)
})

test('newestOf every case', () => {
  const v: Record<string, string | null> = { a: '0.163.0', b: '0.164.0', c: '0.164.0', d: null, e: null }
  const of = (b: string) => v[b] ?? null
  assert.equal(newestOf([], of), null)
  assert.equal(newestOf(['a'], of), 'a')
  assert.equal(newestOf(['a', 'b'], of), 'b')
  assert.equal(newestOf(['b', 'a'], of), 'b')
  assert.equal(newestOf(['b', 'c'], of), 'b')
  assert.equal(newestOf(['c', 'b'], of), 'c')
  assert.equal(newestOf(['d', 'a'], of), 'a')
  assert.equal(newestOf(['a', 'd'], of), 'a')
  assert.equal(newestOf(['d', 'e'], of), 'd')
})

test('locate: HYPERNOVA_CODEX existing wins', locateOpts, withTemp((dir) => {
  const bin = fakeCodexProgram(dir)
  const inst = openInstall(deps(path.join(dir, 'home'), { env: { HYPERNOVA_CODEX: bin } }))
  assert.equal(inst.locate(), bin)
}))

test('locate: HYPERNOVA_CODEX missing and nothing found gives null without asking the shell', locateOpts, withTemp((dir) => {
  let asked = 0
  const inst = openInstall(deps(path.join(dir, 'home'), { env: { HYPERNOVA_CODEX: path.join(dir, 'nope') }, loginShell: () => { asked++; return '/bin/false' } }))
  assert.equal(inst.locate(), null)
  assert.equal(asked, 0)
}))

test('locate: candidates under a fake home and package manager dirs, newest wins in any order', locateOpts, withTemp((dir) => {
  const home = path.join(dir, 'home')
  fs.mkdirSync(path.join(home, '.local/bin'), { recursive: true })
  const pmOld = path.join(dir, 'pm-old'); fs.mkdirSync(pmOld)
  const pmNew = path.join(dir, 'pm-new'); fs.mkdirSync(pmNew)

  // only a package manager one
  fakeCodexProgram(pmNew, '0.164.0')
  let inst = openInstall(deps(home, { packageManagerDirs: () => [pmOld, pmNew] }))
  assert.equal(inst.locate(), path.join(pmNew, 'codex'))

  // several: the newest, even when it's found later
  fakeCodexProgram(path.join(home, '.local/bin'), '0.163.0')
  fakeCodexProgram(pmOld, '0.163.5')
  inst = openInstall(deps(home, { packageManagerDirs: () => [pmOld, pmNew] }))
  assert.equal(inst.locate(), path.join(pmNew, 'codex'))
  inst = openInstall(deps(home, { packageManagerDirs: () => [pmNew, pmOld] }))
  assert.equal(inst.locate(), path.join(pmNew, 'codex'))

  // HYPERNOVA_CODEX set but missing: candidates still count
  inst = openInstall(deps(home, { env: { HYPERNOVA_CODEX: path.join(dir, 'gone') }, packageManagerDirs: () => [pmOld] }))
  assert.equal(inst.locate(), path.join(pmOld, 'codex'))
}))

test('locate: the login shell is asked once, and its answer must exist', locateOpts, withTemp((dir) => {
  const home = path.join(dir, 'home')
  const bin = fakeCodexProgram(dir)
  const shell = path.join(dir, 'shell')
  fs.writeFileSync(shell, `#!/bin/sh\necho x >> "${dir}/shell-count"\necho "${bin}"\n`, { mode: 0o755 })
  const inst = openInstall(deps(home, { loginShell: () => shell }))
  assert.equal(inst.locate(), bin)
  assert.equal(inst.locate(), bin)
  assert.equal(linesOf(path.join(dir, 'shell-count')).length, 1)

  const shell2 = path.join(dir, 'shell2')
  fs.writeFileSync(shell2, `#!/bin/sh\necho "${dir}/missing"\n`, { mode: 0o755 })
  assert.equal(openInstall(deps(home, { loginShell: () => shell2 })).locate(), null)

  const wsl = openInstall(deps(home, { loginShell: () => shell, underWsl: () => true, onWindowsDrive: () => true }))
  assert.equal(wsl.locate(), null)
}))

test('versionOf caches per file time and gives null when the program can’t answer', withTemp((dir) => {
  const bin = fakeCodexProgram(dir, '0.164.0')
  const inst = openInstall(deps(dir))
  assert.equal(inst.versionOf(bin), '0.164.0')
  assert.equal(inst.versionOf(bin), '0.164.0')
  assert.equal(linesOf(path.join(dir, 'version-count')).length, 1)
  // a changed file is asked again
  fakeCodexProgram(dir, '0.165.1')
  const later = new Date(Date.now() + 5000)
  fs.utimesSync(bin, later, later)
  assert.equal(inst.versionOf(bin), '0.165.1')
  assert.equal(linesOf(path.join(dir, 'version-count')).length, 2)

  const silent = path.join(dir, 'silent')
  fs.mkdirSync(silent)
  const s = fakeCodexProgram(silent, null)
  assert.equal(inst.versionOf(s), null)
  assert.equal(inst.versionOf(s), null)
  assert.equal(linesOf(path.join(silent, 'version-count')).length, 1)
  assert.equal(inst.versionOf(path.join(dir, 'does-not-exist')), null)
}))

test('check: missing, too old, exact floor, silent', locateOpts, withTemp((dir) => {
  const home = path.join(dir, 'home')
  assert.deepEqual(openInstall(deps(home, { env: { HYPERNOVA_CODEX: path.join(dir, 'x') } })).check(), { path: null, version: null, ok: false })
  for (const [v, ok] of [['0.162.0', false], ['0.163.0', true], ['0.170.0', true], [null, false]] as const) {
    const d = path.join(dir, 'v' + String(v))
    fs.mkdirSync(d)
    const bin = fakeCodexProgram(d, v)
    const c = openInstall(deps(home, { env: { HYPERNOVA_CODEX: bin } })).check()
    assert.deepEqual(c, { path: bin, version: v, ok })
    assert.deepEqual(linesOf(path.join(d, 'calls.log')), [], 'nothing but --version runs')
  }
}))

test('sharedSocket: the override runs nothing', withTemp(async (dir) => {
  const bin = fakeCodexProgram(dir)
  const d = deps(dir, { env: { HYPERNOVA_CODEX_SOCKET: '/tmp/test.sock' } })
  assert.equal(await openInstall(d).sharedSocket(bin), '/tmp/test.sock')
  assert.deepEqual(linesOf(path.join(dir, 'calls.log')), [])
  assert.equal(d.traces.length, 0)
}))

test('sharedSocket: running, with a ~/ socket path', withTemp(async (dir) => {
  const bin = fakeCodexProgram(dir, '0.164.0', `echo '{"status":"running","socketPath":"~/.codex/app.sock","pid":1}'`)
  const d = deps('/home/someone', {})
  assert.equal(await openInstall(d).sharedSocket(bin), '/home/someone/.codex/app.sock')
  assert.deepEqual(linesOf(path.join(dir, 'calls.log')), ['app-server daemon version'])
  assert.deepEqual(d.traces, [{ area: 'proc', event: 'exit', fields: { bin: 'codex', sub: 'app-server daemon version', flags: [], exit: 0 } }])
}))

test('sharedSocket: starts it when not running', withTemp(async (dir) => {
  const bin = fakeCodexProgram(dir, '0.164.0', `
if [ "$3" = "start" ]; then touch "$here/started"; exit 0; fi
if [ -f "$here/started" ]; then echo '{"status":"running","socketPath":"/run/codex.sock"}'; else echo '{"status":"stopped"}'; fi`)
  const d = deps(dir)
  assert.equal(await openInstall(d).sharedSocket(bin), '/run/codex.sock')
  assert.deepEqual(linesOf(path.join(dir, 'calls.log')), ['app-server daemon version', 'app-server daemon start', 'app-server daemon version'])
  assert.equal(d.traces.length, 3)
  assert.ok(d.traces.every((t) => t.area === 'proc' && t.event === 'exit' && t.fields.bin === 'codex'))
}))

test('sharedSocket: fails clearly when it won’t start', withTemp(async (dir) => {
  const bin = fakeCodexProgram(dir, '0.164.0', `echo '{"status":"stopped"}'`)
  await assert.rejects(openInstall(deps(dir)).sharedSocket(bin), {
    message: 'Codex’s app server didn’t start. Run `codex app-server daemon start` to see why.',
  })
}))

test('sharedSocket: a failing start rejects with its stderr', withTemp(async (dir) => {
  const bin = fakeCodexProgram(dir, '0.164.0', `
if [ "$3" = "start" ]; then echo "  no permission to start  " >&2; exit 3; fi
echo 'not json'`)
  const d = deps(dir)
  await assert.rejects(openInstall(d).sharedSocket(bin), { message: 'no permission to start' })
  assert.equal(d.traces.at(-1).fields.exit, 3)
}))
