// The `hypernova` command as it's installed: src/cli/hypernova.ts run by Node, through host.ts into the piece in
// src/cli/core (written from a description in the sealed sandbox; its own tests are test/cli/). Each run gets a
// throwaway HOME, its own state and log folders, ports nothing answers on, and stand-ins for systemctl, loginctl and
// claude first on PATH, so nothing here can reach this machine's own service, Claude Code or shell files.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { commandFileText } from '../src/cli/core/index.ts'
import { unusedPort } from './helpers/e2e.ts'
import { throwaway } from './helpers/kit.ts'

const DAEMON = join(import.meta.dirname, '..')
const ENTRY = join(DAEMON, 'src', 'cli', 'hypernova.ts')
const VERSION = JSON.parse(readFileSync(join(DAEMON, 'package.json'), 'utf8')).version as string
const { dir: scratch } = await throwaway('hn-cli-link-', { real: false, claude: false, zdot: false, made: [] })

/** A loopback port nothing answers on. */
const deadPort = unusedPort
/** The line that starts a stopped daemon, as a pattern: the LaunchAgent on a Mac (cli/launchd.ts, startHint), the unit on Linux. */
const START = process.platform === 'darwin' ? 'launchctl kickstart -k gui/\\d+/com\\.prudnikweb\\.hypernova\\.daemon' : 'systemctl --user start hypernova'

let n = 0
/** A throwaway home with stand-in programs, and the environment to run the command in. */
async function home(): Promise<{ dir: string; env: NodeJS.ProcessEnv; calls: string }> {
  const dir = join(scratch, `home-${++n}`)
  const bin = join(dir, 'fake-bin')
  mkdirSync(bin, { recursive: true })
  const calls = join(dir, 'calls.log')
  // Every stand-in records what it was asked; systemctl has no user manager to talk to, loginctl knows no lingering.
  const fake = (name: string, body: string) => {
    writeFileSync(join(bin, name), `#!/bin/sh\necho "${name} $*" >> '${calls}'\n${body}\n`)
    chmodSync(join(bin, name), 0o755)
  }
  fake('systemctl', 'echo "Failed to connect to bus: No medium found" >&2; exit 1')
  fake('loginctl', 'echo no; exit 0')
  fake('claude', 'case "$1" in --version) echo "2.1.302 (Claude Code)";; auth) echo \'{"loggedIn":false,"subscriptionType":null}\'; exit 1;; esac')
  writeFileSync(join(dir, '.bashrc'), '# the owner\'s own\n')
  const api = await deadPort()
  const local = await deadPort()
  const env: NodeJS.ProcessEnv = {
    HOME: dir,
    USER: 'ada',
    PATH: `${bin}:/usr/bin:/bin`,
    SHELL: '/bin/bash',
    HYPERNOVA_SUPPORT: join(dir, 'state'),
    HYPERNOVA_LOGS: join(dir, 'logs'),
    HYPERNOVA_API_PORT: String(api),
    HYPERNOVA_LOCAL_PORT: String(local),
    HYPERNOVA_LAN_PORT: '0',
    HYPERNOVA_WSL: '0',
    CLAUDE_BIN: join(bin, 'claude'),
    CLAUDE_CONFIG_DIR: join(dir, '.claude'),
  }
  return { dir, env, calls }
}

function run(env: NodeJS.ProcessEnv, args: string[], file = ENTRY): { code: number | null; out: string; err: string } {
  const r = spawnSync(file === ENTRY ? process.execPath : file, file === ENTRY ? ['--disable-warning=ExperimentalWarning', ENTRY, ...args] : args, { env, encoding: 'utf8', timeout: 60_000, stdio: ['pipe', 'pipe', 'pipe'] })
  return { code: r.status, out: r.stdout, err: r.stderr }
}

test('version, help and an unknown command, with their exit codes', async () => {
  const { env } = await home()
  for (const word of ['version', '--version', '-v']) {
    const r = run(env, [word])
    assert.equal(r.code, 0, word)
    assert.equal(r.out, `hypernova ${VERSION}\n`, word)
  }
  for (const word of [[], ['help'], ['--help'], ['-h']]) {
    const r = run(env, word)
    assert.equal(r.code, 0)
    assert.match(r.out, /^hypernova: the Hypernova server, which runs Claude Code and Codex sessions for your phone and desktop\n/)
    assert.match(r.out, /hypernova setup {7}install or repair what this server needs/)
  }
  const r = run(env, ['frobnicate'])
  assert.equal(r.code, 2)
  assert.match(r.out, /^hypernova: no command “frobnicate”\.\n\nhypernova: the Hypernova server/)
})

test('status, pair and logs with no daemon: the words and exit 1, nothing written to the home', async () => {
  const { dir, env } = await home()
  const st = run(env, ['status'])
  assert.equal(st.code, 1)
  assert.match(st.out, /^ {2}Daemon {7}not running, no service installed$/m)
  assert.match(st.out, new RegExp(`Start it: ${START} \\(or hypernova run\\)\\. Why it stopped: hypernova logs`))
  const json = run(env, ['status', '--json'])
  assert.equal(json.code, 1)
  const o = JSON.parse(json.out)
  assert.equal(o.running, false)
  assert.deepEqual(o.claude, { path: env.CLAUDE_BIN, signedIn: false, plan: null })
  const pair = run(env, ['pair', '--no-wait'])
  assert.equal(pair.code, 1)
  assert.match(pair.out, new RegExp(`✗ The daemon isn’t running\\.\\n {6}${START} {3}\\(or hypernova run\\), then hypernova pair`))
  const logs = run(env, ['logs'])
  assert.equal(logs.code, 1)
  assert.match(logs.out, /No log yet at .*daemon\.log: the daemon hasn’t run here\./)
  assert.equal(readFileSync(join(dir, '.bashrc'), 'utf8'), '# the owner\'s own\n')
  assert.ok(!existsSync(join(dir, '.config', 'systemd')))
})

test('the debug command and client logs reach the code beside the piece', async () => {
  const { env } = await home()
  const d = run(env, ['debug', 'status'])
  assert.equal(d.code, 0)
  assert.match(d.out, /· Debug logging is off\./)
  assert.match(d.out, /! The daemon isn’t running\./)
  assert.equal(run(env, ['debug', 'sideways']).code, 2)
  const c = run(env, ['client-logs', '--latest'])
  assert.equal(c.code, 1)
  assert.equal(c.out, '')
})

test('uninstall with no terminal and no --yes removes nothing', async () => {
  const { dir, env, calls } = await home()
  const program = join(dir, 'state', 'app')
  mkdirSync(program, { recursive: true })
  const r = run(env, ['uninstall', '--purge'])
  assert.equal(r.code, 1)
  assert.match(r.out, /there is no terminal to ask in\. Run it with --yes/)
  assert.ok(existsSync(program))
  assert.ok(!existsSync(calls), 'no program was asked anything')
})

test('a command file as setup writes it runs this entry point, and says so when its files are gone', async () => {
  const { dir, env } = await home()
  const file = join(dir, 'hypernova')
  writeFileSync(file, commandFileText({ daemonDir: DAEMON, env: { HYPERNOVA_SUPPORT: env.HYPERNOVA_SUPPORT, HYPERNOVA_LOGS: env.HYPERNOVA_LOGS } }, process.execPath))
  chmodSync(file, 0o755)
  const ok = run(env, ['version'], file)
  assert.equal(ok.code, 0)
  assert.equal(ok.out, `hypernova ${VERSION}\n`)
  writeFileSync(file, commandFileText({ daemonDir: join(dir, 'gone'), env: {} }, process.execPath))
  const gone = run(env, ['status'], file)
  assert.equal(gone.code, 1)
  assert.match(gone.err, /hypernova: its files are gone\. Install it again: curl -fsSL https:\/\/ljmerza\.github\.io\/Hypernova\/get\.sh \| bash/)
})
