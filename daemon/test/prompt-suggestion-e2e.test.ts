// Typing into a session whose input box shows Claude Code's prompt suggestion (the dim words it offers in an idle box after
// a turn), with the real Claude Code in a throwaway home against the fake provider. The owner, 2026-11-10: a rename from the
// phone was refused as "Claude is showing something in the terminal (a question or a menu)", and the terminal showed only
// an idle box holding a suggestion. The suggestion wasn't the cause: the session was a `claude agents` job, and Claude Code
// draws a job for one size, the last of its `claude attach` clients to attach or resize; a holder of another size got a
// screen with its box cut off, until the phone opened it and it was drawn again (terms.ts, redrawAttach). Skipped where
// Claude Code isn't installed (CI). HN_SUGGEST_CAPTURE=<folder> keeps the screens seen (fixtures/suggestion-screens).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { chmodSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { connect } from 'node:net'
import { join } from 'node:path'
import { addPhone, clearAgentEnv, locateClaude, phoneCalls, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const capture = process.env.HN_SUGGEST_CAPTURE ?? null
const scratch = scratchDir('hn-ps-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, {
  CLAUDE_CONFIG_DIR: claudeDir,
  CODEX_HOME: join(scratch, 'codex'),
  // Suggestions are behind a server-side flag the fake provider can't serve; this turns them on (measured on 2.1.322).
  CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION: '1',
  ...(realClaude ? { CLAUDE_BIN: realClaude } : {}),
})
const { api: API } = await usePorts()

const SUGGESTION = 'check if the tests pass now'
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    const all = JSON.stringify(body.messages ?? [])
    // Claude Code asks for a suggestion after a turn, once the conversation has two of Claude's replies.
    if (all.includes('[SUGGESTION MODE')) return { blocks: [{ text: SUGGESTION }], outputTokens: 6 }
    if (!body.tools?.length) return null
    // A long reply, so a frame drawn for a taller client fills the screen.
    if (all.includes('[Hypernova test] long') && !all.includes('Line 79 of a long reply')) return { blocks: [{ text: Array.from({ length: 80 }, (_, k) => `Line ${k} of a long reply.`).join('\n\n') }], outputTokens: 400 }
    return { blocks: [{ text: 'All done.' }], outputTokens: 10 }
  },
})
const env = { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake', CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION: '1' }
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))
// A status line of several lines below the box, as the owner's.
const statusScript = join(scratch, 'status.sh')
writeFileSync(statusScript, "#!/bin/sh\nprintf 'Session: [\\342\\226\\210\\342\\226\\210      ] 14.0%% | Weekly: [\\342\\226\\210\\342\\226\\210\\342\\226\\210     ] 48.0%% | M: fake\\nContext: [\\342\\226\\210       ] 138k/1.0M (14%%) | \\342\\216\\207main | Thinking: high\\nWeekly Reset: 3d 2hr 32m | 4:32 hr | D4/7: Cool -8%%\\n'\n")
chmodSync(statusScript, 0o755)
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ statusLine: { type: 'command', command: statusScript } }))

const hub = await import('../src/hub.ts')
const { storePhone: addDevice, settings } = await import('../src/store.ts')
const { createAgentsSession, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const { boxLines, newTermId, sessionEnv, spawnHolder } = await import('../src/term-link.ts')
const { socketPathOf, packJson, FrameReader, FRAME_JSON } = await import('../src/termkeep/wire.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const hooks = await import('../src/hooks.ts')
const TOKEN = 'test-device-token-prompt-suggestion-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

const until = waiter({ ms: 45_000, every: 150 })
const call = phoneCalls(API, TOKEN)

/** The holder's screen as its own serialised snapshot: every cell's colours and attributes, dim included. */
function snapshotOf(tid: string): Promise<string> {
  return new Promise((resolve, reject) => {
    const sock = connect(socketPathOf(tid))
    const reader = new FrameReader((type, payload) => {
      if (type !== FRAME_JSON) return
      const m = JSON.parse(payload.toString('utf8'))
      if (m.t === 'snapshot') {
        sock.destroy()
        resolve(m.data)
      }
    })
    sock.on('data', (c: Buffer) => reader.push(c))
    sock.on('error', reject)
    // A phone's hello with no size: it takes nothing from the terminal's size.
    sock.write(packJson({ t: 'hello', v: 1, role: 'phone', cols: 0, rows: 0, snapshot: true }))
  })
}

/** A phone opening holder [tid] at [cols] by [rows] for a moment, as the owner's did: Claude Code draws the job for it. */
async function lookAt(tid: string, cols: number, rows: number): Promise<void> {
  const s = connect(socketPathOf(tid))
  s.on('error', () => {})
  s.on('data', () => {})
  s.write(packJson({ t: 'hello', v: 1, role: 'phone', cols, rows: rows - 1 }))
  s.write(packJson({ t: 'resize', cols, rows: rows - 1 }))
  await sleep(300)
  s.write(packJson({ t: 'resize', cols, rows }))
  await sleep(300)
  s.destroy()
  await sleep(1500)
}

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
after(async () => {
  for (const t of timers) clearInterval(t)
  for (const s of hub.listChats()) hub.settleChatPermits(s.ref)
  await closeServers?.()
  if (realClaude) await new Promise<void>((ok) => execFile(realClaude, ['daemon', 'stop', '--any'], { cwd: proj, timeout: 30_000 }, () => ok()))
  for (const dir of [join(process.env.HYPERNOVA_SUPPORT!, 'terms'), join(claudeDir, 'sessions')]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  await fake.close()
  // The test sessions' transcripts go with it.
  rmSync(scratch, { recursive: true, force: true })
})

const viewOf = (id: string) => hub.view(hub.getChat(id)!)
const save = (name: string, text: string) => {
  if (capture) writeFileSync(join(capture, name), text)
}
const screenOf = async (tid: string) => (await termScreen(tid))?.text ?? ''

function setUp(): void {
  if (closeServers) return
  hooks.setupIntegration()
  const withHooks = JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8').trim() || '{}')
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ ...withHooks, env }))
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 500), setInterval(pollClaudeAgents, 1000))
}

test('real Claude Code: a shared terminal whose box shows only a prompt suggestion takes a rename and a prompt', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 300_000 }, async () => {
  setUp()
  settings.claudeAgents = false
  const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: '[Hypernova test] one' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref as string
  await until('its terminal', () => termOf(id) != null)
  const tid = termOf(id)!
  await until('the first turn at rest', () => viewOf(id).condition === 'resting', 60_000)
  // Under load the registry can say idle before the box has drawn, and typing is refused until it has.
  await until('its box', async () => boxLines((await screenOf(tid)).split('\n')) != null, 30_000)
  const two = await call('POST', `/api/chats/${id}/say`, { content: '[Hypernova test] two' })
  assert.equal(two.status, 200, JSON.stringify(two.json))
  await until('the suggestion', async () => (await screenOf(tid)).includes(SUGGESTION), 60_000)
  await sleep(1000)
  save('box.txt', await screenOf(tid))
  save('box.ansi', await snapshotOf(tid))

  // Typed over the suggestion, as at the keyboard: the prompt goes alone, not with the suggestion's words.
  const sent = await call('POST', `/api/chats/${id}/say`, { content: '[Hypernova test] three' })
  assert.equal(sent.status, 200, JSON.stringify(sent.json))
  await until('the prompt in the terminal', async () => (await screenOf(tid)).includes('❯ [Hypernova test] three'), 20_000)
  await until('at rest', () => viewOf(id).condition === 'resting', 60_000)
  await until('a suggestion again', async () => (await screenOf(tid)).includes(SUGGESTION), 60_000)
  const renamed = await call('POST', `/api/chats/${id}/retitle`, { handle: 'suggested' })
  assert.equal(renamed.status, 200, JSON.stringify(renamed.json))
  await until('the rename in the terminal', async () => (await screenOf(tid)).includes('❯ /rename suggested'), 20_000)
})

test('real Claude Code: a claude agents job drawn for another client’s size takes every kind of typing', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 400_000 }, async () => {
  setUp()
  settings.claudeAgents = true
  const id = await createAgentsSession({ cwd: proj, prompt: '[Hypernova test] job one', permissionMode: 'default' })
  await until('the daemon to read the list', () => hub.agentJobOf(id) != null, 60_000)
  await until('the job at rest', () => viewOf(id).condition === 'resting', 60_000)
  for (const t of ['long', 'job three']) {
    const p = await call('POST', `/api/chats/${id}/say`, { content: `[Hypernova test] ${t}` })
    assert.equal(p.status, 200, JSON.stringify(p.json))
    await until('at rest', () => viewOf(id).condition === 'resting', 60_000)
  }
  const first = termOf(id)!
  await until('the suggestion', async () => (await screenOf(first)).includes(SUGGESTION), 60_000)

  // A second `claude attach` on the job, at the phone's 84 by 59 (the owner's server had two holders on one job). The
  // session's terminal is now that one; the first, 100 by 34, gets frames drawn for 84 by 59.
  const second = newTermId()
  spawnHolder({ id: second, cwd: proj, file: realClaude!, args: ['attach', hub.agentJobOf(id)!], env: sessionEnv(process.env, second, {}), cols: 84, rows: 59, origin: 'terminal', sessionId: id, terminal: { app: null }, waitForTty: false, autoTrust: false })
  await until('the second attach', async () => (await screenOf(second)).includes(SUGGESTION), 30_000)
  await until('the session on the second', () => termOf(id) === second, 10_000)
  save('job-drawn-for-another-size.txt', await screenOf(first))

  // Before each: a phone looks at the first at 84 by 80, so the session's terminal (84 by 59) holds a frame drawn for a
  // taller one, its box below the last row. (A frame for a wider one only wraps, and the box still reads.)
  const asks: [string, string, object][] = [
    ['rename', `/api/chats/${id}/retitle`, { handle: 'renamed job' }],
    ['prompt', `/api/chats/${id}/say`, { content: '[Hypernova test] after a redraw' }],
    ['effort', `/api/chats/${id}/depth`, { depth: 'high' }],
    ['mode', `/api/chats/${id}/ask-mode`, { askMode: 'acceptEdits' }],
    ['model', `/api/chats/${id}/llm`, { llm: null }],
    ['aside', `/api/chats/${id}/aside`, { inquiry: '[Hypernova test] a side question' }],
  ]
  const said: string[] = []
  for (const [what, path, body] of asks) {
    await until('at rest', () => viewOf(id).condition === 'resting', 60_000)
    await lookAt(first, 84, 80)
    const stale = await screenOf(second)
    assert.equal(boxLines(stale.split('\n')), null, `${what}: the session's terminal still had its box, so this proves nothing:\n${stale}`)
    if (what === 'rename') save('job-second-drawn-for-another-size.txt', stale)
    const r = await call('POST', path, body)
    const line = `${what}: ${r.status} ${r.json?.refusal?.cause ?? ''} ${r.json?.refusal?.obstacle ?? ''}`.trim()
    console.log(line)
    said.push(line)
    // What it opened closes by itself (a model dialog the route answered No to); the side question's answer stays, so it's last.
    await sleep(1500)
  }
  for (const line of said) assert.doesNotMatch(line, /dialog_open/, line)
  assert.match(said[0]!, /^rename: 200/)
  assert.match(said[1]!, /^prompt: 200/)
  assert.match(said[3]!, /^mode: 200/)
})
