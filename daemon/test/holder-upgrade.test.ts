// A server update happens while holders keep running: a holder started by the code that was replaced
// (the holder and shared.ts from the commit before the keeper, out of git) keeps working with today's
// daemon and today's `nb` (docs/PROTOCOL.md, "The holder's socket"). The old holder runs for real, in a
// throwaway home, over a stand-in for claude. Skipped where that commit isn't in the history. So does one of the
// last release called Hypernova, over the move to Nebrio: it knows its folder and itself by the old names.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync, spawn } from 'node:child_process'
import { chmodSync, existsSync, mkdirSync, readFileSync, symlinkSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import pty from 'node-pty'
import { sleep } from './helpers/e2e.ts'
import { throwaway } from './helpers/kit.ts'

const OLD = [
  { what: 'the holder before the keeper', commit: '737a32b5', file: ['term', 'holder.ts'], id: 'a7a7a7a7a7' },
  { what: 'the last Hypernova’s', commit: '9e0efabe', file: ['termkeep', 'keeper.ts'], id: 'b8b8b8b8b8' },
]
const repo = join(import.meta.dirname, '..', '..')
const inHistory = (commit: string): boolean => {
  try {
    execFileSync('git', ['-C', repo, 'cat-file', '-e', `${commit}^{commit}`], { stdio: 'ignore' })
    return true
  } catch { return false }
}

const { dir: scratch } = await throwaway('hn-upgrade-', { real: false, zdot: false })

const { TERMS } = await import('../src/term-link.ts')
const { endTty: endTerm, bridgePhone: relayPhone, changeTtyMode: switchTermMode, ttyAlive: termAlive, ttyScreen: termScreen, enterText: typeInto, awaitTty: waitForTerm, ensureTty: ensureTerm } = await import('../src/terms.ts')

const pids: number[] = []
after(() => {
  for (const pid of pids) {
    try {
      process.kill(pid, 'SIGKILL')
    } catch {}
  }
})

// Stands in for claude: a box between rules, a mode line under it, what was sent above it.
const STAND_IN = `
const RULE = '─'.repeat(40)
const modes = ['manual mode on', 'accept edits on', 'plan mode on']
let box = '', got = [], m = 0
const draw = () => process.stdout.write('\\x1b[H\\x1b[2J' + got.map((g) => 'SENT:' + g + '\\r\\n').join('') + 'STAND-IN-READY\\r\\n' + RULE + '\\r\\n❯ ' + box + '\\r\\n' + RULE + '\\r\\n  ' + modes[m] + '\\r\\n')
process.stdout.write('\\x1b[?2004h')
process.stdin.setRawMode(true)
process.stdin.on('data', (d) => {
  let s = d.toString('utf8')
  if (s.includes('\\x1b[Z')) m = (m + 1) % modes.length
  else if (s.includes('\\x1b[200~')) box += s.replace('\\x1b[200~', '').replace('\\x1b[201~', '')
  else if (s === '\\r') { got.push(box); box = '' }
  else box += s
  draw()
})
draw()
`

async function until(what: string, cond: () => boolean | Promise<boolean>, ms = 15_000): Promise<void> {
  const t0 = Date.now()
  while (!(await cond())) {
    if (Date.now() - t0 > ms) throw new Error(`timed out waiting for ${what}`)
    await sleep(50)
  }
}

for (const { what, commit, file, id } of OLD) test(`a holder started by the old code keeps working after the new daemon takes over: ${what}`, { skip: inHistory(commit) ? false : 'the old commit is not in this history' }, async () => {
  // The old code, as it was on disk before the update.
  const old = join(scratch, `old-${id}`)
  mkdirSync(old)
  const tar = join(scratch, `old-${id}.tar`)
  execFileSync('git', ['-C', repo, 'archive', '-o', tar, commit, 'daemon/src', 'daemon/package.json'])
  execFileSync('tar', ['-xf', tar, '-C', old])
  symlinkSync(join(import.meta.dirname, '..', 'node_modules'), join(old, 'daemon', 'node_modules'), 'dir')
  const oldHolder = join(old, 'daemon', 'src', ...file)
  assert.ok(existsSync(oldHolder), 'the old holder is on disk')

  const claude = join(scratch, 'stand-in.mjs')
  writeFileSync(claude, STAND_IN)
  const specFile = join(TERMS, `${id}.spec`)
  writeFileSync(
    specFile,
    JSON.stringify({ id, cwd: scratch, file: process.execPath, args: [claude], env: { PATH: process.env.PATH!, HOME: process.env.HOME!, TERM: 'xterm-256color', LANG: 'en_US.UTF-8' }, cols: 80, rows: 24, origin: 'hypernova', sessionId: null, terminal: { app: null }, waitForTty: false, autoTrust: false }),
    { mode: 0o600 },
  )
  chmodSync(specFile, 0o600)
  // The holder's own start-up, as the old spawnHolder ran it, with this test's state.
  const child = spawn(process.execPath, ['--disable-warning=ExperimentalWarning', oldHolder, specFile], {
    detached: true,
    stdio: 'ignore',
    cwd: scratch,
    env: { HOME: process.env.HOME!, PATH: process.env.PATH!, HYPERNOVA_SUPPORT: process.env.NEBRIO_SUPPORT!, HYPERNOVA_LOGS: process.env.NEBRIO_LOGS!, CLAUDE_CONFIG_DIR: process.env.CLAUDE_CONFIG_DIR! },
  })
  child.unref()
  pids.push(child.pid!)

  // From here on everything is today's daemon code talking to that old process.
  assert.ok(await waitForTerm(id, 10_000), 'the daemon found the old holder')
  ensureTerm(id)
  assert.equal(JSON.parse(readFileSync(join(TERMS, `${id}.json`), 'utf8')).origin, 'hypernova', 'it goes on writing the old word')
  await until('the stand-in on the old holder', async () => ((await termScreen(id))?.text ?? '').includes('STAND-IN-READY'))

  // A phone joins through the new relay, and types.
  const got: string[] = []
  const on: Record<string, (...x: any[]) => void> = {}
  const ws = { OPEN: 1, readyState: 1, bufferedAmount: 0, send: (d: unknown) => void got.push(String(d)), close: () => {}, on: (ev: string, f: (...x: any[]) => void) => void (on[ev] = f) }
  relayPhone(id, ws as any, 80, 24)
  await until('the old holder’s snapshot on the phone', () => got.some((m) => m.includes('"tty.screen"') && m.includes('STAND-IN-READY')))

  // A prompt typed by the old holder for the new daemon (caps from its hello).
  const typed = await typeInto(id, 'typed through the old holder', false, 'upgrade-1')
  assert.equal(typed.ok, true, JSON.stringify(typed))
  await until('the prompt reaching the stand-in', async () => ((await termScreen(id))?.text ?? '').includes('SENT:typed through the old holder'))

  // A mode change through the old holder.
  const moded = await switchTermMode(id, 'plan')
  assert.equal(moded.ok, true, JSON.stringify(moded))
  await until('the mode line', async () => ((await termScreen(id))?.text ?? '').includes('plan mode on'))

  // Today's `nb attach` draws the old holder's screen and its keys reach the agent; Ctrl+\ detaches and it keeps running.
  const CLI = join(import.meta.dirname, '..', 'src', 'termkeep', 'nb.ts')
  const a = pty.spawn(process.execPath, ['--disable-warning=ExperimentalWarning', CLI, 'attach', id], {
    name: 'xterm-256color', cols: 80, rows: 24, cwd: scratch,
    env: { PATH: process.env.PATH!, HOME: process.env.HOME!, NEBRIO_SUPPORT: process.env.NEBRIO_SUPPORT!, NEBRIO_LOGS: process.env.NEBRIO_LOGS!, CLAUDE_CONFIG_DIR: process.env.CLAUDE_CONFIG_DIR!, TERM: 'xterm-256color', LANG: 'en_US.UTF-8' },
  })
  let screen = ''
  let exit: number | null = null
  a.onData((d) => (screen += d))
  a.onExit(({ exitCode }) => (exit = exitCode))
  try {
    await until('hn drawing the old holder', () => screen.includes('STAND-IN-READY'))
    a.write('from-hn')
    await until('keys from hn on the old holder', async () => ((await termScreen(id))?.text ?? '').includes('from-hn'))
    a.write('\x1c')
    await until('hn detaching', () => exit !== null)
    assert.equal(exit, 0)
    await sleep(300)
    assert.ok(termAlive(id, child.pid!), 'the old holder is still running after hn detached')
  } finally {
    a.kill()
  }

  // The phone is still attached and the new daemon can end the old holder.
  on.close?.()
  endTerm(id)
  await until('the old holder ending', () => {
    try {
      process.kill(child.pid!, 0)
      return false
    } catch {
      return true
    }
  })
  assert.equal(existsSync(join(TERMS, `${id}.json`)), false, 'its meta file is gone')
})
