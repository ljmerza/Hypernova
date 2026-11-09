import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { buildToolsMissing, findDaemonIn, holdsDaemon, installOrigin, integrationHome, placeDaemonFiles } from '../../src/cli/core/index.ts'
import { type Answerer, makeDaemonSource, makeHome, testMachine, writeFile } from './helpers.ts'

const TOOLS = ['make', 'g++', 'python3', 'npm']

test('holdsDaemon and findDaemonIn', (t) => {
  const root = makeHome(t)
  const dir = makeDaemonSource(root)
  assert.equal(holdsDaemon(dir), true)
  assert.equal(holdsDaemon(root), false)
  assert.equal(findDaemonIn(dir), dir)
  assert.equal(findDaemonIn(root), dir)
  const rel = path.relative(process.cwd(), root)
  assert.equal(findDaemonIn(rel), dir)
  assert.equal(findDaemonIn(path.join(root, 'nothing')), null)

  writeFile(path.join(root, 'other', 'package.json'), JSON.stringify({ name: 'something-else' }))
  writeFile(path.join(root, 'other', 'src', 'main.ts'), '')
  assert.equal(holdsDaemon(path.join(root, 'other')), false)
  writeFile(path.join(root, 'broken', 'package.json'), '{')
  assert.equal(holdsDaemon(path.join(root, 'broken')), false)
  fs.rmSync(path.join(dir, 'src', 'main.ts'))
  assert.equal(holdsDaemon(dir), false)
})

test('installOrigin', () => {
  assert.equal(installOrigin('/r/daemon', (p) => p === '/r/daemon/.git'), 'checkout')
  assert.equal(installOrigin('/r/daemon', (p) => p === '/r/.git'), 'checkout')
  assert.equal(installOrigin('/r/daemon', () => false), 'package')
})

test('integrationHome', () => {
  const m = { daemonDir: '/app/daemon', selfDaemonDir: '/self/daemon' }
  const has = (dirs: string[]) => (p: string) => dirs.some((d) => p === `${d}/src/cli/integration.ts` || p === `${d}/node_modules/ws`)
  assert.equal(integrationHome(m, has(['/app/daemon', '/self/daemon'])), '/app/daemon')
  assert.equal(integrationHome(m, has(['/self/daemon'])), '/self/daemon')
  assert.equal(integrationHome(m, (p) => p === '/app/daemon/src/cli/integration.ts'), null)
  assert.equal(integrationHome(m, () => false), null)
})

test('buildToolsMissing', (t) => {
  assert.deepEqual(buildToolsMissing(testMachine(t, { locate: ['g++'] }).m), ['make', 'python3'])
  assert.deepEqual(buildToolsMissing(testMachine(t, { locate: ['make', 'g++', 'python3'] }).m), [])
  assert.deepEqual(buildToolsMissing(testMachine(t, { locate: [], os: 'darwin' }).m), [])
})

/** Stand-in answers for npm ci and the terminal module probe. */
function buildAnswers(o: { ptyWorks?: (cwd: string) => boolean; npmFails?: boolean; onNpm?: (cwd: string) => void } = {}): Answerer {
  return (c) => {
    if (c.base === 'npm') {
      o.onNpm?.(c.opts!.cwd!)
      if (o.npmFails) return { code: 1, stderr: 'npm ERR! one\nnpm ERR! two\n' }
      fs.mkdirSync(path.join(c.opts!.cwd!, 'node_modules', 'node-pty'), { recursive: true })
      return { code: 0 }
    }
    if (c.args[0] === '-e') {
      const works = o.ptyWorks ? o.ptyWorks(c.opts!.cwd!) : fs.existsSync(path.join(c.opts!.cwd!, 'node_modules', 'node-pty'))
      return works ? { code: 0 } : { code: 1, stderr: 'Error: Cannot find module\n  at a\n  at b\n  at c\n' }
    }
    return undefined
  }
}

test('placeDaemonFiles: a full copy with install.json, the swap, and daemon.old gone', async (t) => {
  const root = makeHome(t)
  const src = makeDaemonSource(path.join(root, 'repo'), { version: '1.2.3' })
  fs.mkdirSync(path.join(root, 'repo', '.git'))
  writeFile(path.join(root, 'repo', 'Fonts', 'JetBrainsMono.ttf'), 'font')
  const npmDirs: string[] = []
  const { m, tools } = testMachine(t, { locate: TOOLS, answer: buildAnswers({ onNpm: (d) => npmDirs.push(d) }) })
  writeFile(path.join(m.daemonDir, 'old-file'), 'old')
  const said: string[] = []
  const before = Date.now()
  const r = await placeDaemonFiles(m, '/n/bin/node', path.join(root, 'repo'), (s) => said.push(s))
  assert.deepEqual(r, { copied: true, built: true })
  assert.equal(fs.readFileSync(path.join(m.daemonDir, 'src', 'main.ts'), 'utf8'), '// the daemon\n')
  assert.ok(fs.existsSync(path.join(m.daemonDir, 'package.json')))
  assert.ok(fs.existsSync(path.join(m.daemonDir, 'package-lock.json')))
  assert.ok(!fs.existsSync(path.join(m.daemonDir, 'old-file')))
  assert.ok(!fs.existsSync(path.join(m.programDir, 'daemon.old')))
  assert.ok(!fs.existsSync(path.join(m.programDir, 'daemon.new')))
  const installText = fs.readFileSync(path.join(m.daemonDir, 'install.json'), 'utf8')
  assert.ok(installText.endsWith('}\n') && installText.split('\n').length === 2)
  const install = JSON.parse(installText)
  assert.deepEqual(Object.keys(install), ['source', 'version', 'at'])
  assert.equal(install.source, 'checkout')
  assert.equal(install.version, '1.2.3')
  assert.ok(install.at >= before && install.at <= Date.now())
  assert.equal(fs.statSync(path.join(m.daemonDir, 'install.json')).mode & 0o777, 0o600)
  assert.equal(fs.readFileSync(path.join(m.programDir, 'Fonts', 'JetBrainsMono.ttf'), 'utf8'), 'font')
  assert.deepEqual(said, ['Installing the daemon’s packages and building its terminal module (a minute or two)…'])
  assert.deepEqual(npmDirs, [path.join(m.programDir, 'daemon.new')])
  const npm = tools.calls.find((c) => c.base === 'npm')!
  assert.deepEqual(npm.args, ['ci', '--omit=dev', '--no-audit', '--no-fund', '--loglevel=error'])
  assert.ok(npm.opts!.env!.PATH!.startsWith('/n/bin:'))
  assert.equal(npm.opts!.timeoutMs, 20 * 60 * 1000)
  assert.ok(src)
})

test('placeDaemonFiles reuses matching packages', async (t) => {
  const root = makeHome(t)
  makeDaemonSource(path.join(root, 'repo'), { lock: 'LOCK-A' })
  const { m, tools } = testMachine(t, { locate: TOOLS, answer: buildAnswers() })
  writeFile(path.join(m.daemonDir, 'package-lock.json'), 'LOCK-A')
  writeFile(path.join(m.daemonDir, 'node_modules', 'node-pty', 'index.js'), 'pty')
  fs.symlinkSync('node-pty/index.js', path.join(m.daemonDir, 'node_modules', 'link'))
  const r = await placeDaemonFiles(m, '/n/bin/node', path.join(root, 'repo'))
  assert.deepEqual(r, { copied: true, built: false })
  assert.equal(fs.readlinkSync(path.join(m.daemonDir, 'node_modules', 'link')), 'node-pty/index.js')
  assert.equal(fs.readFileSync(path.join(m.daemonDir, 'node_modules', 'node-pty', 'index.js'), 'utf8'), 'pty')
  assert.ok(!tools.calls.some((c) => c.base === 'npm'))
  assert.equal(JSON.parse(fs.readFileSync(path.join(m.daemonDir, 'install.json'), 'utf8')).source, 'package')
})

test('placeDaemonFiles builds again when the lock file changed', async (t) => {
  const root = makeHome(t)
  makeDaemonSource(path.join(root, 'repo'), { lock: 'LOCK-B' })
  const { m, tools } = testMachine(t, { locate: TOOLS, answer: buildAnswers() })
  writeFile(path.join(m.daemonDir, 'package-lock.json'), 'LOCK-A')
  writeFile(path.join(m.daemonDir, 'node_modules', 'node-pty', 'index.js'), 'pty')
  assert.deepEqual(await placeDaemonFiles(m, '/n/bin/node', path.join(root, 'repo')), { copied: true, built: true })
  assert.ok(tools.calls.some((c) => c.base === 'npm'))
})

test('placeDaemonFiles: missing build tools leave nothing behind and no daemon.new', async (t) => {
  const root = makeHome(t)
  makeDaemonSource(path.join(root, 'repo'))
  const { m } = testMachine(t, { locate: ['g++', 'npm'], answer: buildAnswers() })
  writeFile(path.join(m.daemonDir, 'keep'), 'old daemon')
  await assert.rejects(placeDaemonFiles(m, '/n/bin/node', path.join(root, 'repo')), {
    message: 'Building the terminal module needs make, python3. Install them with:\n  sudo apt-get install -y build-essential python3\nthen run hypernova setup again.',
  })
  assert.ok(!fs.existsSync(path.join(m.programDir, 'daemon.new')))
  assert.equal(fs.readFileSync(path.join(m.daemonDir, 'keep'), 'utf8'), 'old daemon')
})

test('placeDaemonFiles: npm ci failing removes daemon.new and says why', async (t) => {
  const root = makeHome(t)
  makeDaemonSource(path.join(root, 'repo'))
  const { m } = testMachine(t, { locate: TOOLS, answer: buildAnswers({ npmFails: true }) })
  await assert.rejects(placeDaemonFiles(m, '/n/bin/node', path.join(root, 'repo')), {
    message: `npm ci failed in ${path.join(m.programDir, 'daemon.new')}:\nnpm ERR! one\nnpm ERR! two`,
  })
  assert.ok(!fs.existsSync(path.join(m.programDir, 'daemon.new')))
  assert.ok(!fs.existsSync(m.daemonDir))
})

test('placeDaemonFiles: no npm anywhere', async (t) => {
  const root = makeHome(t)
  makeDaemonSource(path.join(root, 'repo'))
  const { m } = testMachine(t, { locate: ['make', 'g++', 'python3'], answer: buildAnswers() })
  await assert.rejects(placeDaemonFiles(m, '/n/bin/node', path.join(root, 'repo')), {
    message: 'npm isn’t installed next to Node.js. Install Node.js 24 from nodejs.org (the install script does), then run hypernova setup again.',
  })
})

test('placeDaemonFiles uses the npm next to node first', async (t) => {
  const root = makeHome(t)
  makeDaemonSource(path.join(root, 'repo'))
  const nodeDir = path.join(root, 'node', 'bin')
  writeFile(path.join(nodeDir, 'npm'), '')
  const { m, tools } = testMachine(t, { locate: ['make', 'g++', 'python3'], answer: buildAnswers() })
  await placeDaemonFiles(m, path.join(nodeDir, 'node'), path.join(root, 'repo'))
  assert.equal(tools.calls.find((c) => c.base === 'npm')!.program, path.join(nodeDir, 'npm'))
})

test('placeDaemonFiles: a terminal module that doesn’t work after building', async (t) => {
  const root = makeHome(t)
  makeDaemonSource(path.join(root, 'repo'))
  const { m } = testMachine(t, { locate: TOOLS, answer: buildAnswers({ ptyWorks: () => false }) })
  writeFile(path.join(m.daemonDir, 'keep'), 'old')
  await assert.rejects(placeDaemonFiles(m, '/n/bin/node', path.join(root, 'repo')), {
    message: 'The terminal module (node-pty) doesn’t work after building: at a at b at c',
  })
  assert.ok(!fs.existsSync(path.join(m.programDir, 'daemon.new')))
  assert.ok(fs.existsSync(path.join(m.daemonDir, 'keep')))
})

test('placeDaemonFiles on a Mac adds the Command Line Tools hint', async (t) => {
  const root = makeHome(t)
  makeDaemonSource(path.join(root, 'repo'))
  const { m } = testMachine(t, { os: 'darwin', locate: ['npm'], answer: buildAnswers({ ptyWorks: () => false }) })
  await assert.rejects(placeDaemonFiles(m, '/n/bin/node', path.join(root, 'repo')), (e: Error) =>
    e.message.endsWith('\nOn a Mac the terminal module comes prebuilt; building it needs Apple’s Command Line Tools: xcode-select --install, then hypernova setup.'))
})

test('placeDaemonFiles in place: working module, building, and failures', async (t) => {
  const { m, tools } = testMachine(t, { locate: TOOLS, answer: buildAnswers() })
  makeDaemonSource(m.programDir)
  // The module isn't there yet: build in place.
  assert.deepEqual(await placeDaemonFiles(m, '/n/bin/node', m.programDir), { copied: false, built: true })
  assert.equal(tools.calls.find((c) => c.base === 'npm')!.opts!.cwd, m.daemonDir)
  // Now it works: nothing to do.
  assert.deepEqual(await placeDaemonFiles(m, '/n/bin/node', m.daemonDir), { copied: false, built: false })
  assert.ok(!fs.existsSync(path.join(m.daemonDir, 'install.json')))

  const missing = testMachine(t, { locate: ['npm'], answer: buildAnswers() })
  makeDaemonSource(missing.m.programDir)
  await assert.rejects(placeDaemonFiles(missing.m, '/n/bin/node', missing.m.daemonDir), /needs make, g\+\+, python3/)

  const broken = testMachine(t, { locate: TOOLS, answer: buildAnswers({ ptyWorks: () => false }) })
  makeDaemonSource(broken.m.programDir)
  await assert.rejects(placeDaemonFiles(broken.m, '/n/bin/node', broken.m.daemonDir), /doesn’t work after building/)
})

test('placeDaemonFiles: a folder without the daemon', async (t) => {
  const root = makeHome(t)
  const { m } = testMachine(t, { locate: TOOLS, answer: buildAnswers() })
  await assert.rejects(placeDaemonFiles(m, '/n/bin/node', root), { message: `${root} doesn’t hold Hypernova’s daemon (no daemon/package.json there).` })
})

test('placeDaemonFiles copies the font from the app’s folder when there is no Fonts folder', async (t) => {
  const root = makeHome(t)
  makeDaemonSource(path.join(root, 'repo'))
  writeFile(path.join(root, 'repo', 'android', 'app', 'src', 'main', 'res', 'font', 'jetbrains_mono.ttf'), 'android font')
  const { m } = testMachine(t, { locate: TOOLS, answer: buildAnswers() })
  await placeDaemonFiles(m, '/n/bin/node', path.join(root, 'repo'))
  assert.equal(fs.readFileSync(path.join(m.programDir, 'Fonts', 'JetBrainsMono.ttf'), 'utf8'), 'android font')
})
