// A question Claude asks in a session the daemon runs through the Agent SDK, answered from the phone, with the real Claude Code in a
// throwaway home against the fake provider. Claude Code 2.1.321 and later check a host's answer to AskUserQuestion before taking it
// (a field it doesn't know, a shown field changed, or `afkTimeoutMs` set is refused), so this proves the phone's answer still reaches
// Claude as an answer and not a refusal. Nothing reaches a model. Skipped where Claude Code
// isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync, realpathSync } from 'node:fs'
import { join } from 'node:path'
import { CLAUDE_MISSING, locateClaude } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, throwaway, trustFolders, until as waitFor, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const place = await throwaway('hn-sdkq-', { clean: true, quiet: true, ports: true, make: ['proj', 'logs'], env: realClaude ? { CLAUDE_BIN: realpathSync(realClaude) } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const proj = place.at('proj')

const T = '[Hypernova test]'
const QUESTIONS = [
  { question: 'Which colour should the button be?', header: 'Colour', multiSelect: false, options: [{ label: 'Red', description: 'A red button' }, { label: 'Blue', description: 'A blue button' }] },
  { question: 'Which pages get it?', header: 'Pages', multiSelect: true, options: [{ label: 'Home', description: 'The home page' }, { label: 'Settings', description: 'The settings page' }] },
]
/** What Claude Code sent back for the question, as the next request carries it: its tool_result. */
const results: { content: string; isError: boolean }[] = []
const textOf = (c: unknown): string => (typeof c === 'string' ? c : Array.isArray(c) ? c.map((b: any) => b?.text ?? '').join('\n') : '')
const { CANNED, launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    // The last of the person's side (Claude Code may put a system message after it).
    const last = (body.messages ?? []).filter((m: any) => m.role === 'user').at(-1)
    const blocks = Array.isArray(last?.content) ? last.content : []
    const answer = blocks.find((b: any) => b?.type === 'tool_result')
    if (answer) {
      results.push({ content: textOf(answer.content), isError: answer.is_error === true })
      return { blocks: [{ text: `Noted. ${CANNED}` }], outputTokens: 10 }
    }
    if (textOf(last?.content).includes(`${T} ask me`)) {
      return { blocks: [{ tool: 'AskUserQuestion', input: { questions: QUESTIONS } }], outputTokens: 20 }
    }
    return null
  },
})
useProvider(claudeDir, fake.url)
trustFolders(claudeDir, [proj])

const hub = await import('../src/hub.ts')
const { createChat: createSession, deliverPrompt: sendPrompt } = await import('../src/runner.ts')
const TOKEN = 'test-device-token-sdk-question-0123456789'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })

const until = (what: string, check: () => boolean, ms = 60_000) => waitFor(what, check, { ms, every: 150 })
const call = daemon.call
const transcript = (id: string) => {
  const p = hub.transcriptFile(hub.getChat(id)!.workFolder, id)
  return existsSync(p) ? readFileSync(p, 'utf8') : ''
}

const timers: NodeJS.Timeout[] = []
before(async () => {
  if (skip) return
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  // Only what this test started: the claudes the SDK ran, by the pids their own session files name.
  endRecorded([join(claudeDir, 'sessions')])
  fake.server.closeAllConnections?.()
  await fake.close()
})

test('an SDK session’s question, answered from the phone, reaches Claude as the answer', { skip, timeout: 180_000 }, async () => {
  const made = createSession({ cwd: proj, title: `${T} sdk question` } as never)
  const id = typeof made === 'string' ? made : (made as { id: string }).id
  sendPrompt(id, `${T} ask me`)
  await until('the question on the phone', () => hub.pendingPermits().some((a: any) => a.chatRef === id && a.category === 'inquiry'))
  const ask = hub.pendingPermits().find((a: any) => a.chatRef === id && a.category === 'inquiry') as any
  // In the wire's names, as the phone reads them (the Question rows), never Claude Code's own.
  assert.deepEqual(ask.inquiries.map((q: any) => q.inquiry), QUESTIONS.map((q) => q.question))
  assert.deepEqual(ask.inquiries[0].alternatives.map((o: any) => o.caption), QUESTIONS[0].options.map((o) => o.label))
  assert.equal(ask.inquiries[1].pickMany, true)
  assert.ok(!('question' in ask.inquiries[0]) && !('options' in ask.inquiries[0]), JSON.stringify(ask.inquiries[0]))

  // As the phone sends it: each answer by its question's words, a multiple choice joined with commas.
  const r = await call('POST', `/api/permits/${ask.ref}`, { verdict: 'grant', responses: { [QUESTIONS[0].question]: 'Blue', [QUESTIONS[1].question]: 'Home, Settings' } })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('Claude Code’s answer to the question', () => results.length > 0)
  const got = results[0]
  assert.equal(got.isError, false, `Claude Code refused the phone’s answer: ${got.content}`)
  assert.match(got.content, /Which colour should the button be\?"="Blue"/)
  assert.match(got.content, /Which pages get it\?"="Home, Settings"/)
  await until('the reply after it', () => transcript(id).includes(`Noted. ${CANNED}`))
})
