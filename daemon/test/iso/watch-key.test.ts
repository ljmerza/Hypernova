// `hypernova isolated watch --json` gives each step line the server's own key (docs/LINUX.md; docs/PROTOCOL.md, "From the server's
// command"), so a program that follows a session and replays from the start can tell what it has. The real command runs against a
// stand-in for the server's steps route that is a real StepReader over real transcript files, which is replaced mid-way by a
// reader rebuilt from the same files (what the server does 10 minutes after the last look, or when it restarts).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdirSync } from 'node:fs'
import { createServer, type Server } from 'node:http'
import { join } from 'node:path'
import { throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-iso-key-', { ports: true, make: ['copy/projects/-srv-dev-atlas'] })
const { StepReader } = await import('../../src/iso/command-steps.ts')
const { hypernova } = await import('./command-kit.ts')

const ID = '66666666-2222-4333-8444-555555555555'
const dir = place.at('copy')
const main = `projects/-srv-dev-atlas/${ID}.jsonl`
const helper = `projects/-srv-dev-atlas/${ID}/subagents/agent-a1.jsonl`
mkdirSync(join(dir, 'projects', '-srv-dev-atlas', ID, 'subagents'), { recursive: true })

let n = 0
const line = (o: object) => `${JSON.stringify({ uuid: `u${++n}`, timestamp: '2026-12-01T10:00:00.000Z', sessionId: ID, isSidechain: false, ...o })}\n`
const says = (text: string, side = false) => line({ type: 'assistant', isSidechain: side, message: { id: `m${n}`, role: 'assistant', content: [{ type: 'text', text }] } })
const call = (id: string, name: string, input: object) => line({ type: 'assistant', message: { id: `m${n}`, role: 'assistant', content: [{ type: 'tool_use', id, name, input }] } })
const result = (id: string, content: string, isError: boolean) => line({ type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content, is_error: isError }] } })
const turnEnd = () => line({ type: 'system', subtype: 'turn_duration', durationMs: 1, isMeta: false })

appendFileSync(join(dir, main), line({ type: 'user', promptSource: 'typed', message: { role: 'user', content: 'Tidy it' } }) + says('On it.')
  + call('t1', 'Bash', { command: 'npm test' }) + result('t1', 'Exit code 1\nboom', true) + says('All done.\n\n- one\n- two'))
appendFileSync(join(dir, helper), says('Looking in src.', true) + call('h1', 'Read', { file_path: '/srv/dev/atlas/src/a.ts' }).replace('"isSidechain":false', '"isSidechain":true'))

const reader = (files: string[]) => new StepReader({ root: dir, files: () => files, known: [], since: 0 })

/** The server's steps route, from the first look on: [first] answers the first, [then] every one after it, from another journal. */
let looks = 0
let held: { first: InstanceType<typeof StepReader>; then: InstanceType<typeof StepReader> } | null = null
const session = { ref: ID, folder: '/srv/dev/atlas', reads: [], startedTime: Date.parse('2026-12-01T09:00:00Z'), endBy: Date.parse('2026-12-01T09:30:00Z') }
const server: Server = createServer((req, res) => {
  const url = new URL(req.url ?? '/', 'http://x')
  const look = ++looks
  if (!url.pathname.endsWith('/steps')) {
    res.writeHead(404).end('{}')
    return
  }
  held ??= { first: reader([main, helper]), then: reader([helper, main]) }
  const isFirst = look === 1
  const r = isFirst ? held.first : held.then
  r.readAll()
  // What the server does when no more of the turn is coming: the closing, and the end of the turn if it's in the file by then.
  r.closeTurn()
  const after = Number(url.searchParams.get('after') ?? 0)
  const from = url.searchParams.get('journal') === (isFirst ? 'one' : 'two') ? after : 0
  const steps = r.steps.slice(from)
  res.writeHead(200, { 'content-type': 'application/json' }).end(JSON.stringify({
    session, journal: isFirst ? 'one' : 'two', steps, next: from + steps.length, isMore: false,
    waiting: isFirst ? 'message' : null, menu: null,
    ended: isFirst ? null : { time: Date.parse('2026-12-01T09:20:00Z'), cause: 'closed', why: 'it was closed', checks: [] },
  }))
})
await new Promise<void>((r) => server.listen(place.local!, '127.0.0.1', r))
after(() => void server.close())

/** Starts again with the readers made new: from the first look on, and with the end of the turn in the transcript or not. */
function again(): void {
  looks = 0
  held = null
}
const world = { place } as Parameters<typeof hypernova>[0]
const watch = (...flags: string[]) => hypernova(world, ['watch', ID, ...flags])

const KEYED = ['asked', 'says', 'tool', 'failed', 'problem', 'report']
const jsonOf = (out: string): Record<string, any>[] => out.trimEnd().split('\n').map((l) => JSON.parse(l))

test('--json: each step line has the server’s key, and no other line has one', async () => {
  again()
  const r = await watch('--json')
  assert.equal(r.code, 0, r.err)
  const lines = jsonOf(r.out)
  assert.deepEqual(lines.map((l) => l.step).filter((s) => !KEYED.includes(s)), ['started', 'waiting', 'ended', 'checks'])
  for (const l of lines.filter((l) => !KEYED.includes(l.step))) assert.ok(!('key' in l), `${l.step} has none`)
  // What the server has, read from the same files by a reader of its own: step for step.
  const server = reader([main, helper])
  server.readAll()
  server.closeTurn()
  const keyed = lines.filter((l) => KEYED.includes(l.step))
  assert.deepEqual(keyed.map((l) => l.step).sort(), server.steps.map((s) => s.step).sort())
  for (const l of keyed) {
    const s = server.steps.find((x) => x.key === l.key)
    assert.ok(s, `${l.step} ${l.key}: a key the server doesn’t have`)
    assert.deepEqual([l.step, l.content, l.time, l.tool, l.helper], [s.step, s.content, s.time, s.tool, s.helper])
  }
  assert.equal(new Set(keyed.map((l) => l.key)).size, keyed.length, 'once each, though the rebuilt reader sent them all again')
  const report = keyed.find((l) => l.step === 'report')!
  assert.equal(report.key, `-srv-dev-atlas/${ID}.jsonl:4:report`, 'the held report has its own key')
  assert.deepEqual(report.lines, ['All done.', '', '- one', '- two'])
  assert.deepEqual(keyed.find((l) => l.helper)?.key, `-srv-dev-atlas/${ID}/subagents/agent-a1.jsonl:0`)
})

test('the same keys on a second watch from the start, when the end of the turn was in the file the second time, and the files came in another order', async () => {
  again()
  const before = jsonOf((await watch('--json')).out).filter((l) => KEYED.includes(l.step))
  // The report came from the closing of the turn the first time; now Claude Code's own line for the end of the turn is there.
  appendFileSync(join(dir, main), turnEnd())
  again()
  const afterEnd = jsonOf((await watch('--json')).out).filter((l) => KEYED.includes(l.step))
  assert.ok(before.length > 0 && [...before, ...afterEnd].every((l) => typeof l.key === 'string'))
  assert.deepEqual(afterEnd.map((l) => l.key).sort(), before.map((l) => l.key).sort())
  assert.ok(afterEnd.some((l) => l.step === 'report'))
})

test('without --json the lines are as they were: no key', async () => {
  again()
  const r = await watch()
  assert.equal(r.code, 0, r.err)
  const plain = r.out.replace(/^\d\d:\d\d:\d\d /gm, '').replace(/stops at \d\d:\d\d/, 'stops at HH:MM')
  assert.equal(plain, [
    `started  ${ID}  /srv/dev/atlas, internet only, stops at HH:MM at the latest`,
    'asked    Tidy it',
    'says     On it.',
    'tool     Bash: npm test',
    'failed   Bash: Exit code 1 boom',
    'says     All done. - one - two',
    'report   all of what it said last, in its own words:',
    '         | All done.',
    '         |',
    '         | - one',
    '         | - two',
    'says     (helper a1) Looking in src.',
    'tool     (helper a1) Read: /srv/dev/atlas/src/a.ts',
    'waiting  its turn is done: tell it something, or stop it',
    'ended    it was closed',
    'checks   none ran',
  ].join('\n') + '\n')
})
