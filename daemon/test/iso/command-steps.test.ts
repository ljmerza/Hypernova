// What `hypernova isolated watch` is given of a session's own words (iso/command-steps.ts; docs/SECURITY-MODEL.md, risk 28):
// terminal escapes and control characters out, secrets masked, long text cut; and the steps read from the server's copy.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdirSync } from 'node:fs'
import { join } from 'node:path'
import { throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-iso-steps-', { make: ['copy/projects/-srv-dev-atlas'] })
const { STEPS_MAX, StepReader, plainWords } = await import('../../src/iso/command-steps.ts')
after(() => {})

test('plainWords: escapes, control, format and direction characters go; the words stay on one line', () => {
  const cases: [string, string][] = [
    ['\x1b[31mred\x1b[0m', 'red'],
    ['\x1b]8;;https://example.com\x1b\\link\x1b]8;;\x1b\\', 'link'],
    ['\x1b]52;c;aGVsbG8=\x07copied', 'copied'],
    ['\x9b2Jcsi', 'csi'],
    ['a\r\nb\rc\x0bd\x0ce\u0085f\u2028g\u2029h', 'a b c d e f g h'],
    ['a\bb\x7fc\x00d', 'abcd'],
    ['abc\u202edef\u2066g\u200bh\ufeff', 'abcdefgh'],
    ['\ud800x', 'x'],
    ['tab\tand   spaces', 'tab and spaces'],
  ]
  for (const [given, want] of cases) assert.equal(plainWords(given), want, JSON.stringify(given))
  for (let c = 0; c < 0xa0; c++) {
    const out = plainWords(`a${String.fromCharCode(c)}b`)
    assert.ok(!/[\u0000-\u001f\u007f-\u009f]/.test(out), `U+${c.toString(16)}`)
  }
})

test('plainWords: a secret is masked even when an escape or an invisible character splits it, and when the cut falls in it', () => {
  const key = `sk-ant-${'a1b2'.repeat(10)}`
  for (const s of [key, `${key.slice(0, 9)}\x1b[1m${key.slice(9)}`, `${key.slice(0, 9)}\u200b${key.slice(9)}`]) {
    assert.ok(!plainWords(`look: ${s}`).includes('a1b2a1b2'), JSON.stringify(s))
  }
  assert.ok(!plainWords(`${'x '.repeat(40)}${key}`, { max: 100 }).includes('a1b2'))
  assert.ok(!plainWords('https://me:hunter2hunter2@example.com/').includes('hunter2'))
  assert.ok(!plainWords('run --password hunter2hunter2').includes('hunter2'))
  assert.ok(!plainWords('value is plain-looking-one', { known: ['plain-looking-one'] }).includes('plain-looking'))
})

test('plainWords: cut, and it says so', () => {
  const out = plainWords('word '.repeat(5000), { max: 50 })
  assert.ok(out.length <= 50)
  assert.ok(out.endsWith('…'))
  assert.equal(plainWords('short', { max: 50 }), 'short')
})

const ID = '0f1e2d3c-4b5a-4968-8778-695a4b3c2d1e'
const dir = join(place.dir, 'copy')
const file = `projects/-srv-dev-atlas/${ID}.jsonl`
let n = 0
const line = (o: object) => `${JSON.stringify({ uuid: `u${++n}`, timestamp: '2026-12-01T10:00:00.000Z', sessionId: ID, isSidechain: false, ...o })}\n`
const says = (text: string) => line({ type: 'assistant', message: { id: `m${n}`, role: 'assistant', content: [{ type: 'text', text }] } })
const call = (id: string, name: string, input: object) => line({ type: 'assistant', message: { id: `m${n}`, role: 'assistant', content: [{ type: 'tool_use', id, name, input }] } })
const result = (id: string, content: string, isError: boolean) => line({ type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content, is_error: isError }] } })
const reader = () => new StepReader({ root: dir, files: () => [file], known: [], since: 0 })

test('steps come once each, in order, however the copy grows, and the same after a new start', () => {
  const r = reader()
  assert.deepEqual(r.read(), [], 'no copy yet')
  mkdirSync(join(dir, 'projects', '-srv-dev-atlas'), { recursive: true })
  const a = line({ type: 'user', promptSource: 'typed', message: { role: 'user', content: 'Tidy it' } }) + says('On it.')
  const half = call('t1', 'Bash', { command: 'npm test' })
  appendFileSync(join(dir, file), a + half.slice(0, 20))
  assert.deepEqual(r.read().map((s) => [s.step, s.content]), [['asked', 'Tidy it'], ['says', 'On it.']])
  appendFileSync(join(dir, file), half.slice(20))
  assert.deepEqual(r.read().map((s) => [s.step, s.tool, s.content]), [['tool', 'Bash', 'npm test']])
  appendFileSync(join(dir, file), result('t1', 'Exit code 1\nboom', true) + 'not json\n' + says('It failed.'))
  assert.deepEqual(r.read().map((s) => [s.step, s.tool, s.content]), [['failed', 'Bash', 'Exit code 1 boom'], ['says', undefined, 'It failed.']])
  assert.deepEqual(r.read(), [])
  assert.deepEqual(r.steps, reader().readAll(), 'read again from the start: the same steps under the same keys')
  assert.equal(new Set(r.steps.map((s) => s.key)).size, r.steps.length)
})

test('a time the session made up isn’t believed', () => {
  const r = new StepReader({ root: dir, files: () => [file], known: [], since: Date.parse('2026-12-05T00:00:00Z') })
  assert.equal(r.readAll().length, 5)
  assert.ok(r.steps.every((s) => s.time >= Date.parse('2026-12-05T00:00:00Z') && s.time <= Date.now()))
})

test('a session that writes without end: watch stops at a number and says so', () => {
  const many = `projects/-srv-dev-atlas/11111111-2222-4333-8444-555555555555.jsonl`
  for (let i = 0; i < 5; i++) appendFileSync(join(dir, many), Array.from({ length: Math.ceil(STEPS_MAX / 4) }, () => says('x')).join(''))
  const r = new StepReader({ root: dir, files: () => [many], known: [], since: 0 })
  const all = r.readAll()
  assert.equal(all.length, STEPS_MAX + 1)
  assert.equal(all.at(-1)!.step, 'problem')
  assert.match(all.at(-1)!.content, /no more/)
  assert.deepEqual(r.read(), [])
})
