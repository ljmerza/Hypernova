// A side question from the phone with the real Claude Code (docs/PROTOCOL.md, "Side questions"): the daemon types `/btw …` into a
// session's shared terminal, or a `claude agents` job's through `claude attach`, and reads the answer off Claude Code's own panel
// (aside.ts). Claude Code 2.1.323 changed what reaches /btw in some sessions; this proves its panel is still read (docs/DECISIONS.md,
// "Claude Code 2.1.323"). A throwaway home against the fake provider; nothing reaches a model. HN_BTW_DUMP=<folder> records the
// panels, to refresh test/fixtures/btw-screens. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { CLAUDE_MISSING, clearAgentEnv, findClaude, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = findClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const bin = realClaude ? realpathSync(realClaude) : ''
const dump = process.env.HN_BTW_DUMP
const scratch = scratchDir('hn-btw-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: bin } : {}) })
await usePorts()

const T = '[Hypernova test]'
const SIDE = 'The side answer, from the fake provider.'
const { CANNED, startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // The side question gets its own words, so the panel's answer can't be the session's last reply read from elsewhere.
  script: (_sid, body) => {
    const users = (body.messages ?? []).filter((m: any) => m.role === 'user')
    const last = users.at(-1)
    const text = typeof last?.content === 'string' ? last.content : (last?.content ?? []).map((b: any) => b.text ?? '').join('\n')
    return body.stream === true && text.includes(`${T} side`) ? { blocks: [{ text: SIDE }], outputTokens: 10 } : null
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { createAgentsSession, createSharedSession, scanTerms, termOf, termScreen, watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { askAside, asideOf, readAside } = await import('../src/aside.ts')

const until = waiter({ ms: 60_000, every: 150 })
const transcript = (id: string) => {
  const r = hub.getSession(id)
  if (!r) return ''
  const p = hub.transcriptPathFor(r.workFolder, id)
  return existsSync(p) ? readFileSync(p, 'utf8') : ''
}
const replied = (id: string) => transcript(id).includes(CANNED)

const timers: NodeJS.Timeout[] = []
before(() => {
  if (skip) return
  timers.push(setInterval(hub.pollRegistry, 400), setInterval(hub.pollTranscripts, 300), setInterval(pollClaudeAgents, 1000), setInterval(scanTerms, 500), setInterval(watchMenus, 800))
})
after(async () => {
  for (const t of timers) clearInterval(t)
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

/** Asks [question] as the phone does and waits for the daemon's reading; the panel as it was read, for the record. */
async function ask(id: string, question: string, name: string): Promise<void> {
  await until('the session at rest', () => hub.getSession(id)?.condition === 'resting')
  await sleep(800)
  const a = await askAside(id, question)
  assert.equal(a.condition, 'thinking_it_over')
  let panel = ''
  await until('the answer read off the panel', async () => {
    const tid = termOf(id)
    const s = tid ? await termScreen(tid) : null
    if (s && readAside(s.text, question)?.state === 'answered') panel = s.text
    return asideOf(id)?.condition !== 'thinking_it_over'
  }, 45_000)
  const got = asideOf(id)!
  assert.equal(got.condition, 'replied', `${JSON.stringify(got)}\n${panel}`)
  assert.equal(got.explanation, SIDE)
  if (dump && panel) {
    mkdirSync(dump, { recursive: true })
    writeFileSync(join(dump, `${name}.txt`), panel)
  }
  // The panel is put away, so the box is back for the next prompt.
  await until('the panel closed', async () => {
    const tid = termOf(id)
    const s = tid ? await termScreen(tid) : null
    return !!s && readAside(s.text, question) === null
  }, 10_000)
}

test('a shared terminal: the /btw panel’s answer is read, and the panel put away', { skip, timeout: 180_000 }, async () => {
  const id = createSharedSession({ cwd: proj, prompt: `${T} a terminal` })
  await until('its first reply', () => replied(id))
  await until('its holder', () => !!termOf(id))
  await ask(id, `${T} side question in a terminal`, 'terminal')
  assert.ok(!transcript(id).includes(SIDE), 'the side answer stays out of the transcript')
})

test('a `claude agents` job: the /btw panel’s answer is read through `claude attach`', { skip, timeout: 240_000 }, async () => {
  settings.claudeAgents = true
  try {
    // Named, as the owner's jobs are: an unnamed job's `claude attach` is titled "Claude Code", which the daemon takes for
    // another job's view (docs/DECISIONS.md, "Waiting for you with nothing to answer", 7).
    const id = await createAgentsSession({ cwd: proj, prompt: `${T} a job`, extraArgs: ['--name', 'hn-btw-test'] })
    await until('its first reply', () => replied(id))
    await until('the daemon to know the job', () => hub.agentJobOf(id) != null)
    await ask(id, `${T} side question in a job`, 'job')
  } finally {
    settings.claudeAgents = false
  }
})
