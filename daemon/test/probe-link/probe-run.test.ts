// P1. One usage look on the stand-in Claude Code, end to end: what the probe starts, what it types,
// where it runs it, that the look never shows as a session (not even as a working one), what it reads,
// and that it leaves nothing behind.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { sleep, waiter } from '../helpers/e2e.ts'
import { alive, realpathOr, throwawayWorld, within } from './world.ts'

const world = throwawayWorld('hn-probe-run-')

const hub = await import('../../src/hub.ts')
const { scanTtys: scanTerms } = await import('../../src/terms.ts')
const { TERMS } = await import('../../src/term-link.ts')
const { PROBE_HOME: PROBE_DIR, probeAllowance: probeUsage } = await import('../../src/usage-probe.ts')

after(() => world.remove())

// The /usage screen of Claude Code 2.1.328, with its two dates left to fill.
const SCREEN = ` ▐▛███▜▌   Claude Code v2.1.328
▝▜█████▛▘  Opus 5.5 · Claude Max
  ▘▘ ▝▝    /tmp/probes/usage-probe

❯ /usage

────────────────────────────────────────────────────────────────────────────────────────────────────
  Settings:  Status   Config   Usage   Stats

  Current session
  ████████████                                       24% used
  Resets 4:15pm (America/Toronto)

  Current week (all models)
  ██████████████████████████████                     61% used
  Resets {{WEEK_RESET}}, 10am (America/Toronto)

  Current week (Sonnet only)
  ██████▌                                            13% used
  Resets {{WEEK_RESET}}, 10am (America/Toronto)

  Current week (Fable)
  ███████████████████████▌                           47% used
  Resets {{MODEL_RESET}}, 7:30pm (America/Toronto)

  Esc to cancel
`

const DAY = 24 * 3_600_000
/** A day as Claude Code writes it on the screen: `Nov 22`, by Toronto's calendar. */
const screenDay = (ms: number): string =>
  new Intl.DateTimeFormat('en-US', { timeZone: 'America/Toronto', month: 'short', day: 'numeric' }).format(new Date(ms))

type Launch = { args: string[]; cwd: string; pid: number; env: Record<string, string | null>; keys: string }
const runFile = join(world.state, 'run.json')
const readRun = (): Launch | null => {
  try {
    return JSON.parse(readFileSync(runFile, 'utf8')) as Launch
  } catch {
    return null
  }
}
const PASTE = /\x1b\[20[01]~/g
const typed = (run: Launch | null): string => (run ? run.keys.replace(PASTE, '') : '')
const termFiles = (): string[] => {
  try {
    return readdirSync(TERMS).filter((f) => f.endsWith('.json') || f.endsWith('.spec'))
  } catch {
    return [] // no folder: no terminal files either
  }
}
const until = waiter({ ms: 5_000, every: 50, detail: () => `run.json: ${JSON.stringify(readRun())}; terminal files: ${termFiles().join(', ') || 'none'}` })

test('a usage look starts the stand-in hidden with the right arguments, types only /usage, reads the model weeks and leaves nothing behind', { timeout: 120_000 }, async () => {
  const now = Date.now()
  writeFileSync(world.screen, SCREEN.replaceAll('{{WEEK_RESET}}', screenDay(now + 3 * DAY)).replaceAll('{{MODEL_RESET}}', screenDay(now + 4 * DAY)))

  const messages: any[] = []
  const removeClient = hub.joinClient({ send: (text: string) => void messages.push(JSON.parse(text)) })

  // The probe's folder, by every name it may go by: as the server names it, and its real path.
  const probeNames = (): Set<string> => {
    const names = new Set([realpathOr(PROBE_DIR)])
    const run = readRun()
    if (run) names.add(realpathOr(run.cwd))
    return names
  }
  const probeSessionId = (): string | null => {
    const run = readRun()
    const at = run ? run.args.indexOf('--session-id') : -1
    return run && at >= 0 ? (run.args[at + 1] ?? null) : null
  }
  /** Shown sessions that are the look itself: in the probe's folder, or under its session id. */
  const lookShown = (): string[] => {
    const names = probeNames()
    const id = probeSessionId()
    return hub.listChats().filter((s) => names.has(realpathOr(s.workFolder)) || (id !== null && s.ref === id)).map((s) => `${s.ref} in ${s.workFolder} (${s.condition})`)
  }
  /** Whether the stand-in's own registry entry is up: the look is under way and the server could see it. */
  const standInRegistered = (): boolean => {
    const run = readRun()
    return run !== null && existsSync(join(world.config, 'sessions', `${run.pid}.json`))
  }

  // During the look (and until it has ended): about every 100 ms, look for terminals and the registry,
  // and note every time the look shows as a session or anything reads as working.
  const failures: string[] = []
  let ticks = 0
  let ticksWhileRegistered = 0
  const tick = (): void => {
    try {
      scanTerms()
      hub.scanRegistry()
      ticks++
      if (standInRegistered()) ticksWhileRegistered++
      const shown = lookShown()
      if (shown.length) failures.push(`tick ${ticks}: the look shows as a session: ${shown.join('; ')}`)
      if (hub.anyBusy()) failures.push(`tick ${ticks}: anythingWorking() is true`)
    } catch (e) {
      failures.push(`tick ${ticks}: ${(e as Error).stack ?? e}`)
    }
  }
  const timer = setInterval(tick, 100)

  try {
    const read = await probeUsage('probe-link test')
    assert.equal(read, true, 'probeUsage resolves true when it read the usage')

    // Claude Code's arguments and environment.
    const run = readRun()
    assert.ok(run, 'the stand-in Claude Code ran and wrote run.json')
    assert.equal(run.args.length, 5, `exactly five arguments, got ${JSON.stringify(run.args)}`)
    assert.deepEqual(run.args.slice(0, 4), ['--settings', '{"disableAllHooks":true}', '--strict-mcp-config', '--session-id'])
    assert.match(run.args[4] ?? '', /^[0-9a-fA-F-]{36}$/, 'the session id is a UUID')
    assert.deepEqual(run.env, {
      DISABLE_AUTOUPDATER: '1',
      DISABLE_TELEMETRY: '1',
      DISABLE_ERROR_REPORTING: '1',
      LANG: 'en_US.UTF-8',
      LC_ALL: 'en_US.UTF-8',
    })
    assert.equal(existsSync(world.decoyUsed), false, 'nothing named claude was started from PATH')

    // Where it ran.
    const ranIn = realpathOr(run.cwd)
    assert.equal(ranIn, realpathOr(PROBE_DIR), 'Claude Code ran in PROBE_DIR')
    assert.ok(within(ranIn, realpathOr(world.tmp)), `Claude Code ran in ${ranIn}, which should be inside TMPDIR ${world.tmp}`)
    assert.ok(!within(ranIn, realpathOr(world.home)), `Claude Code ran in ${ranIn}, which should not be inside HOME ${world.home}`)

    // The usage it read: the screen's model weeks, in the screen's order, and sent to clients.
    const models = hub.getAllowance().perLlm ?? []
    assert.deepEqual(models.map((m) => [m.caption, m.percentUsed]), [['Sonnet', 13], ['Fable', 47]])
    for (const m of models) assert.ok(typeof m.refillTime === 'number' && m.refillTime > 0, `${m.caption}'s week has a reset time: ${m.refillTime}`)
    const lastUsage = (): any => messages.filter((m) => m && m.topic === 'allowance.changed').at(-1)
    await until('a usage message (allowance.changed) to the client carrying the model weeks', () => (lastUsage()?.allowance?.perLlm ?? []).length > 0)
    assert.deepEqual(lastUsage().allowance.perLlm, hub.getAllowance().perLlm, 'the last usage message (allowance.changed) carries the same model weeks')

    // What it typed: the Esc that closes /usage arrives a moment after the look returns.
    await until('the stand-in to receive the Esc that closes /usage', () => typed(readRun()).includes('\x1b'))

    // Afterwards: the terminal ends and takes everything of the look with it.
    await until('the shared terminal to end and remove its .json and .spec', () => termFiles().length === 0)
    await until(`the stand-in Claude Code (pid ${run.pid}) to be gone`, () => !alive(run.pid))
    await until('the transcript the look wrote to be deleted', () => readdirSync(join(world.config, 'projects')).length === 0)
    await sleep(300) // a last tick or two after the end
    tick()
    hub.discover()
    const afterDiscover = lookShown()

    assert.equal(typed(readRun()), '\r/usage\r\x1b', 'it sent Enter (trust), /usage, Enter, one Esc, and nothing else')
    assert.deepEqual(termFiles(), [], 'TERMS holds no .json and no .spec')
    assert.throws(() => process.kill(run.pid, 0), 'the stand-in process is gone')
    assert.deepEqual(readdirSync(join(world.config, 'projects')), [], 'CLAUDE_CONFIG_DIR/projects is an empty folder')
    assert.deepEqual(afterDiscover, [], 'after discover() no shown session is the look')
  } finally {
    clearInterval(timer)
    removeClient()
  }

  assert.ok(ticksWhileRegistered > 0, `the checks ran while the stand-in was registered (${ticks} ticks in all)`)
  assert.deepEqual(failures, [], 'during the look it never showed as a session, and nothing read as working')
})
