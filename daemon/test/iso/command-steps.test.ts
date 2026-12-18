// What `hypernova isolated watch` is given of a session's own words (iso/command-steps.ts; docs/SECURITY-MODEL.md, risk 28):
// terminal escapes and control characters out, secrets masked, long text cut; and the steps read from the server's copy.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdirSync } from 'node:fs'
import { join } from 'node:path'
import { throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-iso-steps-', { make: ['copy/projects/-srv-dev-atlas'] })
const { REPORT_MAX, STEPS_MAX, StepReader, plainLines, plainWords } = await import('../../src/iso/command-steps.ts')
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

test('plainLines: the same cleaning, the lines kept; cut, and it says so', () => {
  const { lines, isCut } = plainLines(`\n\n# Done\r\n\x1b[31m12:00:00 ended    all good\x1b[0m\r\n\n\n\n\tif (a\u202e) {\u2028  b \x1b]0;owned\x07\n  key sk-ant-${'a1b2'.repeat(10)}\n\n`)
  assert.deepEqual(lines, ['# Done', '12:00:00 ended    all good', '', ' if (a) {', '  b', '  key •••'])
  assert.equal(isCut, false)
  for (let c = 0; c < 0xa0; c++) assert.ok(!/[\u0000-\u001f\u007f-\u009f\u2028\u2029]/.test(plainLines(`a${String.fromCharCode(c)}b`).lines.join('')), `U+${c.toString(16)}`)
  const all = plainLines('x'.repeat(REPORT_MAX))
  assert.deepEqual([all.lines[0].length, all.isCut], [REPORT_MAX, false])
  const long = plainLines('12345678\n'.repeat(10_000))
  assert.equal(long.isCut, true)
  assert.equal(long.lines.join('\n').length, REPORT_MAX)
  assert.ok(long.lines.at(-1)!.endsWith('…'))
  assert.ok(!plainLines(`${'x '.repeat(40)}sk-ant-${'a1b2'.repeat(10)}`, { max: 100 }).lines.join('').includes('a1b2'))
  assert.deepEqual(plainLines('\u200b\n \x1b[0m'), { lines: [], isCut: false })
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

// ── The end of a turn ───────────────────────────────────────────────────────────────────────────

const asks = (content: string) => line({ type: 'user', promptSource: 'typed', message: { role: 'user', content } })
const turnEnd = () => line({ type: 'system', subtype: 'turn_duration', durationMs: 1, isMeta: false })
const fileOf = (name: string) => `projects/-srv-dev-atlas/${name}.jsonl`
const readerOf = (file: string) => new StepReader({ root: dir, files: () => [file], known: [], since: 0 })

test('once a turn’s end is read, all of what it said last comes as one report, under a key that stays the same', () => {
  const file = fileOf('22222222-2222-4333-8444-555555555555')
  const add = (text: string) => appendFileSync(join(dir, file), text)
  const r = readerOf(file)
  add(asks('Tidy it') + says('On it.') + call('t1', 'Bash', { command: 'npm test' }) + result('t1', 'ok', false) + says('All done.\n\n- one\n- two'))
  assert.deepEqual(r.read().map((s) => s.step), ['asked', 'says', 'tool', 'says'], 'not before the end')
  assert.deepEqual([r.turnsRead, r.isAtTurnEnd], [0, false])
  add(turnEnd())
  const [report, ...more] = r.read()
  assert.deepEqual(more, [])
  assert.deepEqual([report.step, report.content, report.lines, report.isCut], ['report', 'All done. - one - two', ['All done.', '', '- one', '- two'], undefined])
  assert.deepEqual([r.turnsRead, r.isAtTurnEnd], [1, true])
  add(line({ type: 'last-prompt' }))
  r.read()
  assert.equal(r.isAtTurnEnd, true, 'lines that are no part of a turn change nothing')
  add(asks('And now') + turnEnd())
  assert.deepEqual(r.read().map((s) => s.step), ['asked'], 'a turn that said nothing has none, and never the one before’s')
  assert.deepEqual(r.steps, readerOf(file).readAll())
  assert.equal(new Set(r.steps.map((s) => s.key)).size, r.steps.length)
})

test('a turn whose end isn’t in the transcript: its report under the same key when it’s closed, unless it did something after', () => {
  const file = fileOf('33333333-2222-4333-8444-555555555555')
  appendFileSync(join(dir, file), asks('Tidy it') + says('All\ndone.'))
  const closed = readerOf(file)
  closed.readAll()
  closed.closeTurn()
  closed.closeTurn()
  assert.deepEqual(closed.steps.map((s) => s.step), ['asked', 'says', 'report'], 'once')
  appendFileSync(join(dir, file), turnEnd())
  assert.deepEqual(closed.read(), [], 'and not again when its end comes after all')
  assert.deepEqual(readerOf(file).readAll(), closed.steps)
  appendFileSync(join(dir, file), asks('More') + says('I’ll\nlook.') + call('t9', 'Bash', { command: 'ls' }))
  const cut = readerOf(file)
  cut.readAll()
  cut.closeTurn()
  assert.equal(cut.steps.at(-1)!.step, 'tool', 'stopped in the middle: no report')
})

test('a helper’s end is no end of the session’s turn', () => {
  const file = `projects/-srv-dev-atlas/${ID}/subagents/agent-a1.jsonl`
  mkdirSync(join(dir, 'projects', '-srv-dev-atlas', ID, 'subagents'), { recursive: true })
  appendFileSync(join(dir, file), (line({ type: 'assistant', message: { id: 'h1', role: 'assistant', content: [{ type: 'text', text: 'a\nb' }] } }) + turnEnd()).replaceAll('"isSidechain":false', '"isSidechain":true'))
  const r = readerOf(file)
  assert.deepEqual(r.readAll().map((s) => s.step), ['says'])
  r.closeTurn()
  assert.deepEqual([r.steps.length, r.turnsRead, r.isAtTurnEnd], [1, 0, false])
})

// ── Keys ────────────────────────────────────────────────────────────────────────────────────────

test('a step’s key is its own: the same from a rebuilt reader, whatever order the files come in, and never shared', () => {
  const id = '44444444-2222-4333-8444-555555555555'
  const main = fileOf(id)
  const helpers = ['a1', 'b2'].map((h) => `projects/-srv-dev-atlas/${id}/subagents/agent-${h}.jsonl`)
  mkdirSync(join(dir, 'projects', '-srv-dev-atlas', id, 'subagents'), { recursive: true })
  const side = (text: string) => says(text).replace('"isSidechain":false', '"isSidechain":true')
  appendFileSync(join(dir, main), asks('Tidy it') + says('On it.') + call('t1', 'Bash', { command: 'npm test' }) + result('t1', 'boom', true) + says('All done.\nTwo lines.'))
  for (const h of helpers) appendFileSync(join(dir, h), side(`${h} looks`) + side(`${h} looked`))
  const of = (files: () => string[]) => new StepReader({ root: dir, files, known: [], since: 0 })
  const byKey = (steps: { key: string }[]) => new Map(steps.map((s) => [s.key, JSON.stringify(s)]))
  const first = of(() => [main, ...helpers])
  first.readAll()
  first.closeTurn()
  const keys = first.steps.map((s) => s.key)
  assert.equal(new Set(keys).size, keys.length, 'no two steps share a key, though both helpers have a step number 0')
  assert.equal(keys.length, 5 + 4 + 1, 'the session’s five, the helpers’ four, and the report')
  // Another order of the files, and the helpers coming later than the session's own, make other orders of steps, not other keys.
  const turned = of(() => [...helpers].reverse().concat(main))
  turned.readAll()
  turned.closeTurn()
  assert.notDeepEqual(turned.steps.map((s) => s.key), keys)
  assert.deepEqual(byKey(turned.steps), byKey(first.steps))
  let found = [main]
  const later = of(() => found)
  later.readAll()
  found = [...helpers, main]
  later.readAll()
  later.closeTurn()
  assert.deepEqual(byKey(later.steps), byKey(first.steps))
  // The end of the turn read afterwards makes the report the closing made, under its key.
  appendFileSync(join(dir, main), turnEnd())
  const ended = of(() => [main, ...helpers])
  assert.deepEqual(byKey(ended.readAll()), byKey(first.steps))
  assert.equal(first.steps.filter((s) => s.step === 'report')[0].key, `-srv-dev-atlas/${id}.jsonl:4:report`)
})

test('the key of the one problem that says no more is shown is the same, and no other step has it', () => {
  const many = 'projects/-srv-dev-atlas/55555555-2222-4333-8444-555555555555.jsonl'
  appendFileSync(join(dir, many), Array.from({ length: STEPS_MAX + 50 }, () => says('x')).join(''))
  const keys = [1, 2].map(() => {
    const r = new StepReader({ root: dir, files: () => [many], known: [], since: 0 })
    return r.readAll().map((s) => s.key)
  })
  assert.deepEqual(keys[0], keys[1])
  assert.equal(keys[0].length, STEPS_MAX + 1)
  assert.equal(new Set(keys[0]).size, keys[0].length)
  assert.equal(keys[0].at(-1), 'no-more')
})
