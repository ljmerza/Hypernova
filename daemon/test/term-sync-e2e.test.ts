// The terminal view kept in step, and side questions that never leave a /btw panel open, with the real Claude Code. The
// owner, 2026-11-17, on a `claude agents`
// job: its terminal on the phone was scrambled (frames drawn over each other, lines wrapped at the right edge), and a side
// question was refused as "a question in the terminal" with none to see. Measured here: Claude Code draws a job for the
// last of its `claude attach` clients to attach or resize, so a second client at another size (his own window) scrambles
// Hypernova's holder; a phone opening it at the size it already had never made Claude Code draw for it; and a /btw panel
// asked while another client drew last could never be read, so it was never put away, and the next one was refused.
// A throwaway home against the fake provider; nothing reaches a model. HN_SYNC_DUMP=<folder> keeps the screens seen.
// Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { CLAUDE_MISSING, clearAgentEnv, locateClaude, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const bin = realClaude ? realpathSync(realClaude) : ''
const dump = process.env.HN_SYNC_DUMP
const scratch = scratchDir('hn-sync-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: bin } : {}) })
await usePorts()

const T = '[Hypernova test]'
const SIDE = 'The side answer, from the fake provider.'
const { CANNED, launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // Side questions get their own words; a "slow" one takes 20 s, so it's still being answered when the next comes.
  script: (_sid: string, body: any) => {
    const users = (body.messages ?? []).filter((m: any) => m.role === 'user')
    const last = users.at(-1)
    const text = typeof last?.content === 'string' ? last.content : (last?.content ?? []).map((b: any) => b.text ?? '').join('\n')
    if (body.stream !== true || !text.includes(`${T} side`)) return null
    return { blocks: [{ text: SIDE }], outputTokens: 10, waitMs: text.includes('slow') ? 20_000 : 3000 }
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ disableAllHooks: true, env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { attachAgentsTerm, createAgentsSession, pushKeys: pressKeys, bridgePhone: relayPhone, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, enterText: typeInto, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { askAside, asideOf, readAside } = await import('../src/aside.ts')
/** Any /btw panel on a screen (its footer offering to close it), whatever its question. */
const panelOf = (text: string) => /esc to close/i.test(text) && /^ {0,8}\/btw\s/m.test(text)
const { locateBox: findBox } = await import('../src/termkeep/screen.ts')
const pty = await import('node-pty')
const { Terminal } = (await import('@xterm/headless')).default
const { UnicodeGraphemesAddon } = (await import('@xterm/addon-unicode-graphemes')).default

const until = waiter({ ms: 60_000, every: 150 })
const transcript = (id: string) => {
  const r = hub.getChat(id)
  if (!r) return ''
  const p = hub.transcriptFile(r.workFolder, id)
  return existsSync(p) ? readFileSync(p, 'utf8') : ''
}
const replied = (id: string) => transcript(id).includes(CANNED)

const timers: NodeJS.Timeout[] = []
const others: { kill: (s?: string) => void }[] = []
before(() => {
  if (skip) return
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(pollClaudeAgents, 1000), setInterval(scanTerms, 500), setInterval(watchMenus, 800))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  for (const o of others) {
    try {
      o.kill('SIGKILL')
    } catch {}
  }
  if (realClaude) await new Promise((ok) => execFile(bin, ['daemon', 'stop', '--any'], { cwd: proj, timeout: 20_000 }, () => ok(null)))
  // Only what this test started: the holders and their claudes, by the pids their own files name.
  for (const dir of [join(process.env.HYPERNOVA_SUPPORT!, 'terms'), join(claudeDir, 'sessions')]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  fake.server.closeAllConnections?.()
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

const save = (name: string, text: string) => {
  if (!dump) return
  mkdirSync(dump, { recursive: true })
  writeFileSync(join(dump, `${name}.txt`), text)
}
const lines = async (tid: string) => (await termScreen(tid))?.text.split('\n') ?? []
/** The job's registry entry says it waits (a /btw panel or a dialog is open). */
const waiting = (id: string) => {
  const pid = (hub.getChat(id) as any)?.pid
  try {
    return JSON.parse(readFileSync(join(claudeDir, 'sessions', `${pid}.json`), 'utf8')).status === 'waiting'
  } catch {
    return false
  }
}

/** The owner's own window: `claude attach <job>` in a terminal of [cols] × [rows], which Hypernova knows nothing of. */
function otherWindow(job: string, cols: number, rows: number) {
  const p = pty.spawn(bin, ['attach', job], { name: 'xterm-256color', cols, rows, cwd: proj, env: process.env as Record<string, string> })
  p.onData(() => {})
  others.push(p)
  return p
}

/** A phone's view through the daemon's relay, drawn into a terminal of its own as the phone's page draws it. */
function phone(tid: string, cols: number, rows: number) {
  const term = new Terminal({ cols, rows, scrollback: 2000, allowProposedApi: true })
  term.loadAddon(new UnicodeGraphemesAddon())
  let chain = Promise.resolve()
  const put = (f: () => void | Promise<void>) => {
    chain = chain.then(f)
  }
  const write = (d: string | Uint8Array) => new Promise<void>((ok) => term.write(d, ok))
  let snapshots = 0
  const on: Record<string, (...x: any[]) => void> = {}
  const ws = {
    OPEN: 1,
    readyState: 1,
    bufferedAmount: 0,
    send: (d: unknown, o?: { binary?: boolean }) => {
      if (o?.binary) {
        const bytes = new Uint8Array(d as Buffer)
        put(() => write(bytes))
        return
      }
      const m = JSON.parse(String(d))
      if (m.topic === 'tty.opened') term.unicode.activeVersion = m.unicode === '15-graphemes' ? '15-graphemes' : '6'
      if ((m.topic === 'tty.opened' || m.topic === 'tty.status') && m.width && m.height) put(() => term.resize(m.width, m.height))
      if (m.topic === 'tty.screen') {
        snapshots++
        put(async () => {
          term.reset()
          await write(m.contents)
        })
      }
    },
    close: () => {},
    on: (ev: string, f: (...x: any[]) => void) => void (on[ev] = f),
  }
  relayPhone(tid, ws as any, cols, rows)
  return {
    snapshots: () => snapshots,
    screen: async () => {
      await chain
      const b = term.buffer.active
      return Array.from({ length: term.rows }, (_, i) => b.getLine(b.viewportY + i)?.translateToString(true) ?? '')
    },
    close: () => {
      ws.readyState = 3
      on.close?.()
    },
  }
}

let id = ''
let job = ''
let tid = ''

/** Each test starts from the box: the owner's windows closed, and any /btw panel a failed test left put away. */
async function fromTheBox(): Promise<void> {
  for (const o of others.splice(0)) {
    try {
      o.kill()
    } catch {}
  }
  for (let i = 0; i < 20 && !findBox(await lines(tid)); i++) {
    if (await panelOf((await lines(tid)).join('\n'))) pressKeys(tid, ' ')
    await sleep(500)
  }
  await until('the session at rest', () => hub.getChat(id)?.condition === 'resting' && !waiting(id), 30_000)
}

test('a phone opening a job’s terminal that another `claude attach` drew last sees it drawn for its own size', { skip, timeout: 240_000 }, async () => {
  settings.claudeAgents = true
  id = await createAgentsSession({ cwd: proj, prompt: `${T} a job`, extraArgs: ['--name', 'hn-sync-test'] })
  await until('its first reply', () => replied(id))
  await until('the daemon to know the job', () => hub.agentJobOf(id) != null)
  job = hub.agentJobOf(id)!
  tid = (await attachAgentsTerm(id, proj, job))!
  assert.ok(tid, 'Hypernova’s claude attach opened')
  await until('its box', async () => !!findBox(await lines(tid)))
  // The owner's window, wider: Claude Code now draws the job for it, and Hypernova's 100-column holder is scrambled.
  otherWindow(job, 140, 40)
  await until('the holder drawn for the other window', async () => !findBox(await lines(tid)), 20_000)
  save('1-scrambled', (await lines(tid)).join('\n'))
  // The phone opens the terminal at the size the holder already has.
  const p = phone(tid, 100, 34)
  try {
    await until('the phone’s snapshot', () => p.snapshots() > 0, 10_000)
    await until('the holder drawn for its own size again', async () => !!findBox(await lines(tid)), 10_000)
    await sleep(1500)
    const theirs = await lines(tid)
    const mine = await p.screen()
    save('1-holder-after-phone', theirs.join('\n'))
    save('1-phone-after-phone', mine.join('\n'))
    assert.ok(findBox(mine), `the phone shows the input box\n${mine.join('\n')}`)
    assert.deepEqual(mine.map((l) => l.trimEnd()), theirs.map((l) => l.trimEnd()), 'the phone shows what the holder shows')
  } finally {
    p.close()
  }
})

test('a /btw panel another client’s drawing hid is still read, and put away', { skip, timeout: 240_000 }, async () => {
  await fromTheBox()
  const q = `${T} side while hidden`
  const a = await askAside(id, q)
  assert.equal(a.condition, 'thinking_it_over')
  await until('the panel open', () => waiting(id), 15_000)
  // The owner's window resizes while the panel is open: Claude Code draws for it again, and the panel can't be read here.
  const w = otherWindow(job, 150, 40)
  await sleep(1500)
  save('2-hidden', (await lines(tid)).join('\n'))
  await until('the answer', () => asideOf(id)?.condition !== 'thinking_it_over', 60_000)
  assert.equal(asideOf(id)?.condition, 'replied', JSON.stringify(asideOf(id)))
  assert.equal(asideOf(id)?.explanation, SIDE)
  await until('the panel put away', async () => !waiting(id) && readAside((await lines(tid)).join('\n'), q) === null, 15_000)
})

test('a /btw panel left open is put away before the next question; one still answering is named', { skip, timeout: 240_000 }, async () => {
  await fromTheBox()
  // Left open as an older server left it: typed straight in, its answer never read, so the panel is never put away.
  const left = `${T} side left open`
  const typed = await typeInto(tid, `/btw ${left}`)
  assert.ok(typed.ok, JSON.stringify(typed))
  await until('the panel answered and left open', async () => readAside((await lines(tid)).join('\n'), left)?.state === 'answered', 30_000)
  assert.ok(waiting(id), 'the job waits while the panel is open')
  const q = `${T} side after the one left open`
  const a = await askAside(id, q)
  assert.equal(a.condition, 'thinking_it_over')
  await until('the answer', () => asideOf(id)?.condition !== 'thinking_it_over', 45_000)
  assert.equal(asideOf(id)?.condition, 'replied', JSON.stringify(asideOf(id)))
  await until('the panel put away', async () => !waiting(id), 15_000)

  // A panel still being answered isn't ours to close: the refusal names its question.
  const slow = `${T} side slow one`
  assert.ok((await typeInto(tid, `/btw ${slow}`)).ok)
  await until('the slow panel open', async () => readAside((await lines(tid)).join('\n'), slow)?.state === 'asking', 15_000)
  await assert.rejects(askAside(id, `${T} side behind the slow one`), (e: any) => {
    assert.equal(e.code, 'dialog_open')
    assert.match(e.message, /still being answered in the terminal: “\[Hypernova test\] side slow one”/)
    return true
  })
  await until('the slow one answered', async () => readAside((await lines(tid)).join('\n'), slow)?.state === 'answered', 40_000)
  pressKeys(tid, ' ')
  await until('the slow panel put away', async () => !waiting(id), 15_000)
})

test('a side question refused for a menu in the terminal names its question and choices', { skip, timeout: 120_000 }, async () => {
  await fromTheBox()
  assert.ok((await typeInto(tid, '/model')).ok)
  await until('the model menu', async () => (await lines(tid)).some((l) => /❯\s*1\./.test(l)), 15_000)
  save('4-menu', (await lines(tid)).join('\n'))
  await assert.rejects(askAside(id, `${T} side behind a menu`), (e: any) => {
    save('4-refusal', e.message)
    assert.equal(e.code, 'dialog_open')
    assert.match(e.message, /^Claude is asking in the terminal: “.+” \(1\. .+ · 2\. .+\)\. Answer it first, in the chat or in the terminal\.$/)
    assert.equal(e.extra?.onScreen?.category, 'dialog')
    return true
  })
  pressKeys(tid, '\x1b')
  await until('the menu gone', async () => !!findBox(await lines(tid)), 10_000)
  settings.claudeAgents = false
})
