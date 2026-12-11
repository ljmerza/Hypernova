// A question Claude asks in a session the daemon runs through the Agent SDK, answered from the phone, with the real Claude Code in a
// throwaway home against the fake provider. Claude Code 2.1.321 and later check a host's answer to AskUserQuestion before taking it
// (a field it doesn't know, a shown field changed, or `afkTimeoutMs` set is refused), so this proves the phone's answer still reaches
// Claude as an answer and not a refusal. Nothing reaches a model. Skipped where Claude Code
// isn't installed (CI).
// A reply holding the question and a Bash call beside it: Claude Code 2.1.345 never runs the call ("[Tool call skipped:…"
// as its result), and the chat leaves it out; 2.1.341 asks for it, runs it, and it shows as any call does.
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
/** The question-and-touch reply's results, as the request after it carries them, by tool. */
const sideResults: { tool: string; content: string; isError: boolean }[] = []
const SIDE_PROMPT = `${T} ask and touch`
const SIDE_Q = { question: 'Which colour?', header: 'Colour', multiSelect: false, options: [{ label: 'Red', description: 'A red one' }, { label: 'Blue', description: 'A blue one' }] }
const textOf = (c: unknown): string => (typeof c === 'string' ? c : Array.isArray(c) ? c.map((b: any) => b?.text ?? '').join('\n') : '')
const { CANNED, launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    // The last of the person's side (Claude Code may put a system message after it).
    const last = (body.messages ?? []).filter((m: any) => m.role === 'user').at(-1)
    const blocks = Array.isArray(last?.content) ? last.content : []
    if ((body.messages ?? []).some((m: any) => textOf(m.content).includes(SIDE_PROMPT))) {
      const calls = new Map<string, string>()
      for (const m of body.messages ?? []) for (const b of Array.isArray(m.content) ? m.content : []) if (b?.type === 'tool_use') calls.set(b.id, b.name)
      const got = blocks.filter((b: any) => b?.type === 'tool_result')
      if (got.length) {
        for (const b of got) sideResults.push({ tool: calls.get(b.tool_use_id) ?? '', content: textOf(b.content), isError: b.is_error === true })
        return { blocks: [{ text: `Side noted. ${CANNED}` }], outputTokens: 10 }
      }
      if (textOf(last?.content).includes(SIDE_PROMPT)) {
        return {
          blocks: [{ tool: 'AskUserQuestion', input: { questions: [SIDE_Q] } }, { tool: 'Bash', input: { command: 'touch sibling.txt', description: 'make the sibling file' } }],
          outputTokens: 20,
        }
      }
      return null
    }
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
const { wholeTranscript } = await import('../src/normalize.ts')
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

test('a Bash call beside the question: left out of the chat when Claude Code skips it, shown when it runs', { skip, timeout: 180_000 }, async (t) => {
  const feed: any[] = []
  const leave = hub.joinClient({ send: (s: string) => feed.push(JSON.parse(s)) })
  try {
    const made = createSession({ cwd: proj, title: `${T} sdk side call` } as never)
    const id = typeof made === 'string' ? made : (made as { id: string }).id
    sendPrompt(id, SIDE_PROMPT)
    const inquiry = () => hub.pendingPermits().find((a: any) => a.chatRef === id && a.category === 'inquiry') as any
    await until('the question on the phone', () => !!inquiry())
    const r = await call('POST', `/api/permits/${inquiry().ref}`, { verdict: 'grant', responses: { [SIDE_Q.question]: 'Blue' } })
    assert.equal(r.status, 200, JSON.stringify(r.json))
    // 2.1.341 asks for the Bash call next; 2.1.345 never does.
    await until('the reply after both calls', () => {
      const ask = hub.pendingPermits().find((a: any) => a.chatRef === id && a.category === 'call') as any
      if (ask) void call('POST', `/api/permits/${ask.ref}`, { verdict: 'grant' })
      return transcript(id).includes(`Side noted. ${CANNED}`)
    })
    const bash = sideResults.find((x) => x.tool === 'Bash')
    assert.ok(bash, JSON.stringify(sideResults))
    const skipped = bash.isError && bash.content.startsWith('[Tool call skipped:')
    const lines = transcript(id).split('\n').filter(Boolean).map((l) => JSON.parse(l))
    const sibling = lines.flatMap((l: any) => (l.type === 'assistant' && Array.isArray(l.message?.content) ? l.message.content : []))
      .find((b: any) => b?.type === 'tool_use' && b.name === 'Bash')?.id as string
    assert.ok(sibling, 'the Bash call in the transcript')
    const posts = (await call('GET', `/api/chats/${id}/posts`)).json?.posts ?? []
    const row = posts.find((p: any) => p.ref === sibling)
    const fresh = wholeTranscript(transcript(id)).events.find((e) => e.id === sibling)
    if (skipped) {
      assert.equal(existsSync(join(proj, 'sibling.txt')), false, 'the skipped call ran')
      assert.equal(row, undefined, `the skipped call is in the chat: ${JSON.stringify(row)}`)
      assert.equal(fresh, undefined, 'the skipped call is in the transcript read afresh')
      const shown = feed.some((m) => m.topic === 'post.added' && m.chatRef === id && m.post?.ref === sibling)
      if (shown) assert.ok(feed.some((m) => m.topic === 'post.gone' && m.chatRef === id && m.ref === sibling), 'the skipped call is taken back from clients')
      t.diagnostic(shown ? 'the skipped call was shown until its result, then taken back' : 'the skipped call was never shown')
      // The question's own row is untouched.
      assert.equal(posts.find((p: any) => p.handle === 'AskUserQuestion')?.progress, 'finished')
    } else {
      assert.equal(existsSync(join(proj, 'sibling.txt')), true, 'the call didn’t run')
      assert.equal(row?.progress, 'finished', JSON.stringify(row))
      assert.equal((fresh as any)?.status, 'done')
    }
  } finally {
    leave()
  }
})
