import { test } from 'node:test'
import assert from 'node:assert/strict'
import { operateClaudeSwitch, typeOverPrefill } from '../../src/resume/switch-terminal.ts'
import {
  FakeTerminal,
  readers,
  SCREEN_ARMED,
  SCREEN_CANCELLED,
  SCREEN_CANCELLED_PREFILL,
  SCREEN_CANCELLED_TEXT,
  SCREEN_REARMED,
  SCREEN_BUSY,
  SCREEN_SLEPT_PREFILL,
  SCREEN_ARMED_CONFIRMED,
  SCREEN_NOT_ARMED,
  MENU_OFFER_ARM,
  MENU_OFFER_ARM_FRESH,
  MENU_OFFER_CANCEL,
  MENU_OFFER_CANCEL_ASCII,
  MENU_NEITHER,
  MENU_OTHER,
} from './fakes.ts'

const no = () => false
const ESC = '\x1b'

function noCtrlC(t: FakeTerminal) {
  for (const p of t.pressed) assert.ok(!p.includes('\x03'), 'a Ctrl+C was pressed')
  for (const p of t.typed) assert.ok(!p.includes('\x03'), 'a Ctrl+C was typed')
}

test('off: Esc on an armed session with an empty box', async () => {
  const t = new FakeTerminal([SCREEN_ARMED, SCREEN_CANCELLED])
  const r = await operateClaudeSwitch(t, readers, false, no)
  assert.deepEqual(r, { ok: true })
  assert.deepEqual(t.keyActions(), ['press:"\\u001b"'])
  assert.deepEqual(t.slept, [400])
  noCtrlC(t)
})

test('off: Esc that does nothing falls through to the menu', async () => {
  const t = new FakeTerminal([SCREEN_ARMED, SCREEN_ARMED, MENU_OFFER_CANCEL, SCREEN_CANCELLED])
  const r = await operateClaudeSwitch(t, readers, false, no)
  assert.deepEqual(r, { ok: true })
  assert.deepEqual(t.keyActions(), ['press:"\\u001b"', 'type:/rate-limit-options', 'choose:menu:What do you want to do?:1'])
  assert.equal(t.slept.filter((m) => m === 400).length, 10 + 1 + 1)
  noCtrlC(t)
})

test('off: the ASCII apostrophe is accepted too', async () => {
  const t = new FakeTerminal([MENU_OFFER_CANCEL_ASCII, SCREEN_CANCELLED])
  assert.deepEqual(await operateClaudeSwitch(t, readers, false, no), { ok: true })
  assert.deepEqual(t.chosen, [['menu:What do you want to do?', 1]])
})

test('on: Backspace clears the continue prefill, then /rate-limit-options, then the arm option', async () => {
  const t = new FakeTerminal([SCREEN_CANCELLED_PREFILL, SCREEN_CANCELLED, MENU_OFFER_ARM, SCREEN_REARMED])
  const r = await operateClaudeSwitch(t, readers, true, no)
  assert.deepEqual(r, { ok: true, time: '2am (Europe/Moscow)' })
  assert.deepEqual(t.pressed, ['\x7f'.repeat(8)])
  assert.deepEqual(t.typed, ['/rate-limit-options'])
  assert.deepEqual(t.chosen, [['menu:What do you want to do?', 1]])
  assert.equal(t.slept[0], 200)
  noCtrlC(t)
})

test('on: the prefill after sleeping through a reset is cleared too', async () => {
  const t = new FakeTerminal([SCREEN_SLEPT_PREFILL, SCREEN_NOT_ARMED, MENU_OFFER_ARM_FRESH, SCREEN_ARMED_CONFIRMED])
  const r = await operateClaudeSwitch(t, readers, true, no)
  assert.deepEqual(r, { ok: true, time: '2am (Europe/Moscow)' })
  assert.deepEqual(t.pressed, ['\x7f'.repeat(8)])
})

test('the menu Claude Code opened by itself is answered directly', async () => {
  const t = new FakeTerminal([MENU_OFFER_ARM, SCREEN_REARMED])
  const r = await operateClaudeSwitch(t, readers, true, no)
  assert.deepEqual(r, { ok: true, time: '2am (Europe/Moscow)' })
  assert.deepEqual(t.typed, [])
  assert.deepEqual(t.pressed, [])
  assert.deepEqual(t.chosen, [['menu:What do you want to do?', 1]])
})

test('a menu with neither option: not_available, one Esc', async () => {
  const t = new FakeTerminal([MENU_NEITHER, SCREEN_CANCELLED])
  assert.deepEqual(await operateClaudeSwitch(t, readers, true, no), { ok: false, code: 'not_available' })
  assert.deepEqual(t.pressed, [ESC])
  assert.deepEqual(t.chosen, [])
})

test('the menu offering the other option: one Esc, no pick, ok', async () => {
  const t = new FakeTerminal([MENU_OFFER_CANCEL, SCREEN_ARMED])
  assert.deepEqual(await operateClaudeSwitch(t, readers, true, no), { ok: true, time: '2am (Europe/Moscow)' })
  assert.deepEqual(t.pressed, [ESC])
  assert.deepEqual(t.chosen, [])

  const t2 = new FakeTerminal([MENU_OFFER_ARM, SCREEN_CANCELLED])
  assert.deepEqual(await operateClaudeSwitch(t2, readers, false, no), { ok: true })
  assert.deepEqual(t2.pressed, [ESC])
  assert.deepEqual(t2.chosen, [])
})

test('a menu that is not the limit one: waiting, nothing pressed', async () => {
  const t = new FakeTerminal([MENU_OTHER])
  assert.deepEqual(await operateClaudeSwitch(t, readers, true, no), { ok: false, code: 'waiting' })
  assert.deepEqual(t.actions, [])
})

test('no box drawn: waiting; no screen: terminal_busy', async () => {
  const t = new FakeTerminal(['just some output'])
  assert.deepEqual(await operateClaudeSwitch(t, readers, true, no), { ok: false, code: 'waiting' })
  const t2 = new FakeTerminal([null])
  assert.deepEqual(await operateClaudeSwitch(t2, readers, true, no), { ok: false, code: 'terminal_busy' })
  assert.deepEqual([...t.actions, ...t2.actions], [])
})

test("the person's text in the box: typing with pending, nothing pressed", async () => {
  const t = new FakeTerminal([SCREEN_CANCELLED_TEXT])
  assert.deepEqual(await operateClaudeSwitch(t, readers, true, no), { ok: false, code: 'typing', pending: 'please also fix the tests' })
  assert.deepEqual(t.actions, [])
  const long = SCREEN_CANCELLED_TEXT.replace('please also fix the tests', 'x'.repeat(700))
  const r = await operateClaudeSwitch(new FakeTerminal([long]), readers, true, no)
  assert.equal(r.ok, false)
  assert.equal(!r.ok && r.pending?.length, 500)
})

test('busy by spinner and by agentBusy: working, nothing pressed', async () => {
  const t = new FakeTerminal([SCREEN_BUSY])
  assert.deepEqual(await operateClaudeSwitch(t, readers, false, no), { ok: false, code: 'working' })
  assert.deepEqual(t.actions, [])
  const t2 = new FakeTerminal([SCREEN_ARMED], () => true)
  assert.deepEqual(await operateClaudeSwitch(t2, readers, false, no), { ok: false, code: 'working' })
  assert.deepEqual(t2.actions, [])
})

test('an armed line left from before a cancel is not taken for armed', async () => {
  // off on a cancelled screen: no Esc, straight to the menu, which offers arming: already off.
  const t = new FakeTerminal([SCREEN_CANCELLED, MENU_OFFER_ARM, SCREEN_CANCELLED])
  assert.deepEqual(await operateClaudeSwitch(t, readers, false, no), { ok: true })
  assert.deepEqual(t.keyActions(), ['type:/rate-limit-options', 'press:"\\u001b"'])
})

test('a pick that did not take: not_confirmed, though an old armed line is up there', async () => {
  const t = new FakeTerminal([SCREEN_CANCELLED, MENU_OFFER_ARM, SCREEN_CANCELLED])
  assert.deepEqual(await operateClaudeSwitch(t, readers, true, no), { ok: false, code: 'not_confirmed' })
  assert.deepEqual(t.chosen.length, 1)
})

test('a pick that the transcript confirmed counts, even without the screen', async () => {
  let n = 0
  const t = new FakeTerminal([SCREEN_CANCELLED, MENU_OFFER_ARM, null])
  const r = await operateClaudeSwitch(t, readers, true, () => ++n > 2)
  assert.deepEqual(r, { ok: true })
  assert.equal(t.slept.filter((m) => m === 400).length, 1 + 3)
})

test('a refused pick: not_confirmed', async () => {
  const t = new FakeTerminal([MENU_OFFER_ARM])
  t.chooseAnswer = false
  assert.deepEqual(await operateClaudeSwitch(t, readers, true, no), { ok: false, code: 'not_confirmed' })
})

test('the menu never opening: not_confirmed after 10 looks', async () => {
  const t = new FakeTerminal([SCREEN_CANCELLED])
  assert.deepEqual(await operateClaudeSwitch(t, readers, true, no), { ok: false, code: 'not_confirmed' })
  assert.equal(t.slept.length, 10)
})

test('typing the command failing', async () => {
  const t = new FakeTerminal([SCREEN_CANCELLED])
  t.typeAnswers = [{ ok: false, reason: 'busy_input', text: 'hi there' }]
  assert.deepEqual(await operateClaudeSwitch(t, readers, true, no), { ok: false, code: 'typing', pending: 'hi there' })
  const t2 = new FakeTerminal([SCREEN_CANCELLED])
  t2.typeAnswers = [{ ok: false, reason: 'unreachable' }]
  assert.deepEqual(await operateClaudeSwitch(t2, readers, true, no), { ok: false, code: 'waiting' })
})

test('typeOverPrefill over Claude Code’s continue', async () => {
  const t = new FakeTerminal([SCREEN_SLEPT_PREFILL, SCREEN_NOT_ARMED])
  t.typeAnswers = [{ ok: false, reason: 'busy_input', text: ' continue' }, { ok: true }]
  const r = await typeOverPrefill(t, 'go on')
  assert.deepEqual(r, { ok: true })
  assert.deepEqual(t.actions, ['type:go on', 'press:' + JSON.stringify('\x7f'.repeat(9)), 'type:go on'])
  assert.deepEqual(t.slept, [200])
  noCtrlC(t)
})

test('typeOverPrefill leaves other text alone', async () => {
  const t = new FakeTerminal([SCREEN_CANCELLED_TEXT])
  t.typeAnswers = [{ ok: false, reason: 'busy_input', text: 'continue with the tests' }]
  assert.deepEqual(await typeOverPrefill(t, 'go on'), { ok: false, reason: 'busy_input', text: 'continue with the tests' })
  assert.deepEqual(t.pressed, [])
  const t2 = new FakeTerminal([SCREEN_CANCELLED])
  t2.typeAnswers = [{ ok: false, reason: 'unreachable' }]
  assert.deepEqual(await typeOverPrefill(t2, 'go on'), { ok: false, reason: 'unreachable' })
  assert.deepEqual(t2.typed, ['go on'])
  const t3 = new FakeTerminal([SCREEN_CANCELLED])
  assert.deepEqual(await typeOverPrefill(t3, 'go on'), { ok: true })
})
