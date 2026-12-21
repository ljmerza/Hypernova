// `hypernova isolated watch` and Claude Code's one-time questions (docs/PROTOCOL.md, "Claude Code's own one-time questions"): when the server says a
// question is one, the command says so plainly, when the server will answer it and with which choice, or that it won't; and what it answered is
// a step of its own. The real command runs against a stand-in for the server's steps route; no server, terminal or container is started.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { createServer, type Server } from 'node:http'
import { throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-iso-notice-', { ports: true, make: ['copy'] })
const { hypernova } = await import('./command-kit.ts')

const ID = '77777777-2222-4333-8444-555555555555'
const session = { ref: ID, folder: '/srv/dev/atlas', reads: [], startedTime: Date.parse('2026-12-01T09:00:00Z'), endBy: Date.parse('2026-12-01T09:30:00Z') }
const QUESTION = 'Autocompact now defaults to 400k tokens. Auto will now compact near 400k tokens instead of 1M.'
const choices = (...captions: string[]) => captions.map((caption) => ({ caption }))
const ANSWERS_AT = Date.parse('2026-12-01T09:14:00Z')
const two = (n: number) => `${n}`.padStart(2, '0')
const clock = `${two(new Date(ANSWERS_AT).getHours())}:${two(new Date(ANSWERS_AT).getMinutes())}`

let menu: Record<string, unknown> | null = null
let settled = false
let looks = 0
const server: Server = createServer((req, res) => {
  const url = new URL(req.url ?? '/', 'http://x')
  if (!url.pathname.endsWith('/steps')) {
    res.writeHead(404).end('{}')
    return
  }
  const last = ++looks > 1
  const steps = last && settled ? [{ key: 'settled-1', step: 'settled', time: ANSWERS_AT, content: 'the server answered a one-time question of Claude Code\'s, "Autocompact now defaults to 400k tokens", that nobody answered in 2 minutes: 3. Keep 1M, which keeps things as they were' }] : []
  res.writeHead(200, { 'content-type': 'application/json' }).end(JSON.stringify({
    session, journal: 'one', steps, next: steps.length, isMore: false,
    waiting: last ? null : 'answer', menu: last ? null : menu,
    ended: last ? { time: Date.parse('2026-12-01T09:20:00Z'), cause: 'closed', why: 'it was closed', checks: [] } : null,
  }))
})
await new Promise<void>((r) => server.listen(place.local!, '127.0.0.1', r))
after(() => void server.close())

const world = { place } as Parameters<typeof hypernova>[0]
const waitingLines = (out: string): string[] => out.split('\n').filter((l) => / waiting /.test(l)).map((l) => l.replace(/^\S+ waiting +/, ''))

test('a one-time question the server will answer: watch says so, when, and with which choice', async () => {
  looks = 0
  settled = false
  menu = { ref: 'a', question: QUESTION, choices: choices('Apply (all models)', 'Apply (Sonnet 5.5 only)', 'Keep 1M'), isOneTime: true, answersAt: ANSWERS_AT, answer: { number: 3, caption: 'Keep 1M' } }
  const r = await hypernova(world, ['watch', ID])
  assert.equal(r.code, 0, r.err)
  assert.deepEqual(waitingLines(r.out), [
    `it asks: ${QUESTION}`,
    '1. Apply (all models)',
    '2. Apply (Sonnet 5.5 only)',
    '3. Keep 1M',
    'it is waiting on a one-time question of Claude Code’s, not on a question of the task',
    `if nobody answers by ${clock} the server answers it: 3. Keep 1M, the choice that keeps things as they are`,
    `answer with hypernova isolated tell ${ID} <number>, or in an app`,
  ])
})

test('a one-time question with no choice that keeps things as they are: said plainly, and that the server will not answer it', async () => {
  looks = 0
  settled = false
  menu = { ref: 'b', question: 'Pick a colour for the status line.', choices: choices('Blue', 'Green', 'Red'), isOneTime: true }
  const r = await hypernova(world, ['watch', ID])
  assert.deepEqual(waitingLines(r.out), [
    'it asks: Pick a colour for the status line.', '1. Blue', '2. Green', '3. Red',
    'it is waiting on a one-time question of Claude Code’s, not on a question of the task',
    'the server can’t tell which choice keeps things as they are, so it won’t answer it: answer it, or stop the run',
    `answer with hypernova isolated tell ${ID} <number>, or in an app`,
  ])
})

test('any other question says nothing of it, as before', async () => {
  looks = 0
  menu = { ref: 'c', question: 'Delete everything?', choices: choices('Yes', 'No') }
  const r = await hypernova(world, ['watch', ID])
  assert.deepEqual(waitingLines(r.out), ['it asks: Delete everything?', '1. Yes', '2. No', `answer with hypernova isolated tell ${ID} <number>, or in an app`])
})

test('--json: the question carries the same, and what the server answered is a step of its own', async () => {
  looks = 0
  settled = true
  menu = { ref: 'a', question: QUESTION, choices: choices('Apply (all models)', 'Keep 1M'), isOneTime: true, answersAt: ANSWERS_AT, answer: { number: 2, caption: 'Keep 1M' } }
  const r = await hypernova(world, ['watch', ID, '--json'])
  const lines = r.out.trimEnd().split('\n').map((l) => JSON.parse(l))
  const waiting = lines.find((l) => l.step === 'waiting')
  assert.deepEqual([waiting.menu.isOneTime, waiting.menu.answersAt, waiting.menu.answer], [true, ANSWERS_AT, { number: 2, caption: 'Keep 1M' }])
  const step = lines.find((l) => l.step === 'settled')
  assert.equal(step.key, 'settled-1')
  assert.match(step.content, /^the server answered a one-time question of Claude Code’?'?s/)
  // And in words.
  looks = 0
  const words = await hypernova(world, ['watch', ID])
  assert.match(words.out, /\d settled +the server answered a one-time question of Claude Code's, "Autocompact now defaults to 400k tokens", that nobody answered in 2 minutes: 3\. Keep 1M/)
})
