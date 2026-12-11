// Questions (AskUserQuestion) in a named `claude agents` job, as the owner's are, against the real Claude Code
// in a throwaway home with the fake provider and the daemon's own hooks. The owner, 2026-12-07: "I can submit
// them but then it gets stuck in the terminal with Submit answers". A question answered on the phone's card
// while the hook waits reaches Claude through the hook's answers; one handed back to the terminal (nobody
// answered in time) is answered on the phone's terminal card, question by question, and then Claude Code shows
// its review ("1. Submit answers", "2. Cancel", under "Review your answers" up to 2.1.337 and under no heading
// from 2.1.339). A named session draws its name in a rule under that review, and the review must still read as
// the session's menu, or the card goes and the terminal waits on Submit answers. Each question's card is titled
// with the question's own words and has the form's pages, whichever way Claude Code draws its tabs (2.1.339:
// "Ask  Q1 ✔   Q2   Q3   Submit"). Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { locateClaude, sleep } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor } from './helpers/kit.ts'

const realClaude = locateClaude()
/** HN_SIDE_DUMP=<folder> keeps the side-call tests' transcripts, as they are, to record fixtures from (read before the throwaway clears HN_ names). */
const sideDump = process.env.HN_SIDE_DUMP
const skip = realClaude ? false : 'Claude Code isn’t installed here'
const place = await throwaway('hn-ask-hook-', { clean: true, quiet: true, ports: true, made: ['home', 'zdot', 'tmp', 'claude', 'proj'], env: realClaude ? { CLAUDE_BIN: realClaude } : {} })
const claudeDir = place.claude!
const proj = place.at('proj')

/** [n] questions of two options each; the phone answers "Bravo k" to question k. */
const questionsOf = (n: number) => ({
  questions: Array.from({ length: n }, (_, i) => ({
    question: `Question number ${i + 1}: which one?`,
    header: `Q${i + 1}`,
    multiSelect: false,
    options: [{ label: `Alpha ${i + 1}`, description: 'The first' }, { label: `Bravo ${i + 1}`, description: 'The second' }],
  })),
})
const bravos = (n: number): Record<string, string> => Object.fromEntries(Array.from({ length: n }, (_, i) => [`Question number ${i + 1}: which one?`, `Bravo ${i + 1}`]))

// The fake asks the prompt's questions ("[Hypernova test] ask <n> <label>") once, and keeps what the tool answered by label.
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const answered = new Map<string, string>()
const textOf = (c: unknown): string => (typeof c === 'string' ? c : Array.isArray(c) ? c.map((b: { text?: string }) => b?.text ?? '').join(' ') : '')
// "[Hypernova test] side <label>": a question and a Bash call in one reply; what came back for the Bash call, by label.
const SIDE_Q = { question: 'Which side?', header: 'Side', multiSelect: false, options: [{ label: 'Left', description: 'The left' }, { label: 'Right', description: 'The right' }] }
const sideBash = new Map<string, { content: string; isError: boolean }>()
const fake = await startFake({
  dir: place.at('fake'),
  script: (_sid, body) => {
    if (!body.tools?.length || body.stream !== true) return null
    const msgs: { role: string; content: unknown }[] = body.messages ?? []
    const side = /\[Hypernova test\] side (\w+)/.exec(msgs.map((m) => textOf(m.content)).join(' '))
    if (side) {
      const blocks = msgs.flatMap((m) => (Array.isArray(m.content) ? (m.content as { type?: string; id?: string; name?: string; tool_use_id?: string; content?: unknown; is_error?: boolean }[]) : []))
      const bashId = blocks.find((b) => b?.type === 'tool_use' && b.name === 'Bash')?.id
      const result = blocks.find((b) => b?.type === 'tool_result' && b.tool_use_id === bashId)
      if (result) {
        sideBash.set(side[1]!, { content: textOf(result.content), isError: result.is_error === true })
        return { blocks: [{ text: 'Side noted.' }], outputTokens: 10 }
      }
      if (msgs.some((m) => m.role === 'assistant')) return null
      return { blocks: [{ tool: 'AskUserQuestion', input: { questions: [SIDE_Q] } }, { tool: 'Bash', input: { command: `touch ${side[1]}.txt`, description: 'make the side file' } }], outputTokens: 20 }
    }
    const asked = /\[Hypernova test\] ask (\d) (\w+)/.exec(msgs.map((m) => textOf(m.content)).join(' '))
    if (!asked) return null
    const last = msgs[msgs.length - 1]
    const result = Array.isArray(last?.content) ? (last.content as { type?: string; content?: unknown }[]).find((b) => b?.type === 'tool_result') : null
    if (result) {
      answered.set(asked[2]!, typeof result.content === 'string' ? result.content : JSON.stringify(result.content))
      return { blocks: [{ text: 'Thanks, noted.' }], outputTokens: 10 }
    }
    if (msgs.some((m) => m.role === 'assistant')) return null
    return { blocks: [{ tool: 'AskUserQuestion', input: questionsOf(Number(asked[1])) }], outputTokens: 20 }
  },
})
trustFolders(claudeDir, [proj])

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { attachAgentsTerm, createAgentsSession, scanTtys: scanTerms, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { pollClaudeAgents } = await import('../src/claude-agents.ts')
const hooks = await import('../src/hooks.ts')
const { wholeTranscript } = await import('../src/normalize.ts')
const TOKEN = 'test-device-token-ask-hook-0123456789'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })
const until = (what: string, check: () => unknown, ms = 45_000) => waitFor(what, check, { ms, every: 200 })
const waitingIn = (id: string) => hub.pendingPermits().filter((a) => a.chatRef === id)
const menu = (id: string) => hub.getChat(id)?.dialog ?? null

const timers: NodeJS.Timeout[] = []
before(async () => {
  if (skip) return
  hooks.setupIntegration()
  const s = JSON.parse(readFileSync(join(claudeDir, 'settings.json'), 'utf8').trim() || '{}')
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ ...s, env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
  settings.claudeAgents = true
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800), setInterval(pollClaudeAgents, 1000))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  // Nothing waits on an answer any more: an ask's hook would hold the server open for its 10 minutes.
  for (const a of hub.pendingPermits()) hub.settleChatPermits(a.chatRef)
  await daemon.close()
  if (realClaude) await stopAgentDaemon(realClaude, proj)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  fake.server.closeAllConnections()
  await fake.close()
  // A Claude Code on its way out writes its .claude.json once more: a moment for that before the folder goes at exit.
  await sleep(3000)
})

/** A named job asking [n] questions, its approval open, and the terminal the phone types into (its `claude attach`). */
async function asking(label: string, n: number): Promise<{ id: string; screen: () => Promise<string> }> {
  const id = await createAgentsSession({ cwd: proj, prompt: `[Hypernova test] ask ${n} ${label}`, extraArgs: ['--name', `Hypernova test ${label}`] })
  await until('the daemon to know the job', () => hub.agentJobOf(id) != null)
  await until('the question’s approval', () => waitingIn(id).length === 1)
  assert.equal(waitingIn(id)[0]!.category, 'inquiry')
  const term = (await attachAgentsTerm(id, proj, hub.agentJobOf(id)!))!
  const screen = async () => (await termScreen(term))?.text ?? ''
  // Claude Code shows its own form beside the hook, the name's rule under it.
  await until('the form in the terminal', async () => (await screen()).includes('Question number 1: which one?'))
  assert.match(await screen(), new RegExp(`─ Hypernova test ${label} ─`))
  return { id, screen }
}

test('answered on the phone’s card while the hook waits: the answers reach Claude and the terminal leaves the form, 3 or 4 questions', { skip, timeout: 240_000 }, async () => {
  for (const n of [3, 4]) {
    const label = `card${n}`
    const { id, screen } = await asking(label, n)
    const r = await daemon.call('POST', `/api/permits/${waitingIn(id)[0]!.ref}`, { verdict: 'grant', responses: bravos(n) })
    assert.equal(r.status, 200, JSON.stringify(r.json))
    await until('the answers to reach the model', () => answered.has(label))
    for (let k = 1; k <= n; k++) assert.match(answered.get(label)!, new RegExp(`"Question number ${k}: which one\\?"="Bravo ${k}"`))
    // The form's tab row goes; what stays is Claude Code's line of what was answered.
    await until('the form gone from the terminal', async () => !/✔ Submit|^\s*Ask {2,}Q1/m.test(await screen()))
    assert.match(await screen(), /Answered Claude's questions/)
    assert.doesNotMatch(await screen(), /Review your answers|Submit answers/)
  }
})

test('handed back to the terminal: the phone’s terminal card answers each question, then shows the review, and its Submit answers sends them', { skip, timeout: 240_000 }, async () => {
  const label = 'back3'
  const { id, screen } = await asking(label, 3)
  // The hook answers nothing, as at the end of its 10 minutes: Claude Code's own form asks.
  hub.settleChatPermits(id)
  const pick = (ref: string, selection: number) => daemon.call('POST', `/api/chats/${id}/dialog`, { dialogRef: ref, selection })
  // The card as the phone gets it: the session's dialog in the overview.
  const card = async () => ((await daemon.call('GET', '/api/overview')).json?.chats ?? []).find((c: { ref: string }) => c.ref === id)?.dialog ?? null
  for (let k = 1; k <= 3; k++) {
    await until(`question ${k} on the session`, () => menu(id)?.heading === `Question number ${k}: which one?`, 20_000).catch(async (e) => {
      throw new Error(`${(e as Error).message}; the session's menu: ${JSON.stringify(menu(id))}; the screen:\n${await screen()}`)
    })
    const shown = await card()
    assert.equal(shown?.heading, `Question number ${k}: which one?`, 'the card’s title is the question')
    assert.deepEqual(shown?.pages, { captions: ['Q1', 'Q2', 'Q3'], repliedTo: [1, 2, 3].map((n) => n < k) }, 'the card pages through the questions')
    const m = menu(id)!
    const r = await pick(m.ref, m.alternatives.findIndex((o) => o.caption === `Bravo ${k}`))
    assert.equal(r.status, 200, JSON.stringify(r.json))
  }
  await until('the review in the terminal', async () => (await screen()).includes('Submit answers'))
  await until('the review on the session', () => menu(id)?.alternatives[0]?.caption === 'Submit answers', 10_000).catch(async (e) => {
    throw new Error(`${(e as Error).message}; the session's menu: ${JSON.stringify(menu(id))}; the screen:\n${await screen()}`)
  })
  const review = menu(id)!
  // Its heading up to 2.1.337; 2.1.339 draws none, a line for each answer instead.
  if ((await screen()).includes('Review your answers')) assert.equal(review.heading, 'Review your answers')
  else {
    assert.equal(review.heading, null)
    assert.deepEqual(review.mainText, ['Q1: Bravo 1', 'Q2: Bravo 2', 'Q3: Bravo 3'])
  }
  assert.deepEqual(review.alternatives.map((o) => o.caption), ['Submit answers', 'Cancel'])
  assert.deepEqual(review.pages, { captions: ['Q1', 'Q2', 'Q3'], repliedTo: [true, true, true] })
  const r = await pick(review.ref, 0)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the answers to reach the model', () => answered.has(label))
  for (let k = 1; k <= 3; k++) assert.match(answered.get(label)!, new RegExp(`"Question number ${k}: which one\\?"="Bravo ${k}"`))
  await until('the review gone', async () => !/Review your answers|Submit answers/.test(await screen()) && menu(id) === null)
})

/**
 * A question and a Bash call in one reply, the question answered on the phone's card (a Bash permit granted if one
 * comes). Claude Code 2.1.345 never runs the Bash call ("[Tool call skipped:…" as its result): no row for it in the
 * chat, live or read afresh, and no file. 2.1.341 runs it, and it shows as any call does.
 */
async function sideCall(id: string, label: string, note: (s: string) => void): Promise<void> {
  const feed: any[] = []
  const leave = hub.joinClient({ send: (s: string) => feed.push(JSON.parse(s)) })
  try {
    await until('the question’s approval', () => waitingIn(id).some((a) => a.category === 'inquiry'))
    const ask = waitingIn(id).find((a) => a.category === 'inquiry')!
    const r = await daemon.call('POST', `/api/permits/${ask.ref}`, { verdict: 'grant', responses: { [SIDE_Q.question]: 'Left' } })
    assert.equal(r.status, 200, JSON.stringify(r.json))
    await until('the Bash call’s result to reach the model', () => {
      const call = waitingIn(id).find((a) => a.category === 'call')
      if (call) void daemon.call('POST', `/api/permits/${call.ref}`, { verdict: 'grant' })
      return sideBash.has(label)
    })
    const bash = sideBash.get(label)!
    const skipped = bash.isError && bash.content.startsWith('[Tool call skipped:')
    const file = () => readFileSync(hub.transcriptFile(hub.getChat(id)!.workFolder, id), 'utf8')
    await until('the reply in the transcript', () => file().includes('Side noted.'))
    if (sideDump) writeFileSync(join(sideDump, `${label}.jsonl`), file())
    const sibling = file().split('\n').filter(Boolean).map((l) => JSON.parse(l))
      .flatMap((l: any) => (l.type === 'assistant' && Array.isArray(l.message?.content) ? l.message.content : []))
      .find((b: any) => b?.type === 'tool_use' && b.name === 'Bash')?.id as string
    assert.ok(sibling, 'the Bash call in the transcript')
    const posts = async () => ((await daemon.call('GET', `/api/chats/${id}/posts`)).json?.posts ?? []) as any[]
    await until('the reply in the chat', async () => (await posts()).some((p) => p.category === 'assistant' && p.content === 'Side noted.'))
    const row = (await posts()).find((p) => p.ref === sibling)
    const fresh = wholeTranscript(file()).events.find((e) => e.id === sibling)
    if (skipped) {
      assert.equal(existsSync(join(proj, `${label}.txt`)), false, 'the skipped call ran')
      assert.equal(row, undefined, `the skipped call is in the chat: ${JSON.stringify(row)}`)
      assert.equal(fresh, undefined, 'the skipped call is in the transcript read afresh')
      const shown = feed.some((m) => m.topic === 'post.added' && m.chatRef === id && m.post?.ref === sibling)
      if (shown) assert.ok(feed.some((m) => m.topic === 'post.gone' && m.chatRef === id && m.ref === sibling), 'the skipped call is taken back from clients')
      note(shown ? 'the skipped call was shown until its result, then taken back' : 'the skipped call was never shown')
      assert.equal((await posts()).find((p) => p.handle === 'AskUserQuestion')?.progress, 'finished')
    } else {
      assert.equal(existsSync(join(proj, `${label}.txt`)), true, 'the call didn’t run')
      assert.equal(row?.progress, 'finished', JSON.stringify(row))
      assert.equal((fresh as any)?.status, 'done')
    }
  } finally {
    leave()
  }
}

test('a Bash call beside the question in a claude agents job: left out when Claude Code skips it, shown when it runs', { skip, timeout: 180_000 }, async (t) => {
  const id = await createAgentsSession({ cwd: proj, prompt: '[Hypernova test] side jobside', extraArgs: ['--name', 'Hypernova test jobside'] })
  await until('the daemon to know the job', () => hub.agentJobOf(id) != null)
  await sideCall(id, 'jobside', (s) => t.diagnostic(s))
})

test('a Bash call beside the question in a shared terminal: left out when Claude Code skips it, shown when it runs', { skip, timeout: 180_000 }, async (t) => {
  settings.claudeAgents = false
  try {
    const r = await daemon.call('POST', '/api/chats', { workspacePath: proj, prompt: '[Hypernova test] side termside', askMode: 'default' })
    assert.equal(r.status, 200, JSON.stringify(r.json))
    const id = r.json.chat.ref as string
    assert.equal(hub.agentJobOf(id) ?? null, null, 'a shared terminal, not a job')
    await sideCall(id, 'termside', (s) => t.diagnostic(s))
  } finally {
    settings.claudeAgents = true
  }
})
