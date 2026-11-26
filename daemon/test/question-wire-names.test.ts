// A question ask reaches the phone in the wire's names (the Question rows), whatever names Claude Code wrote it in.
// 0.28.140 passed AskUserQuestion's list through as it came, so the phone's card had no question and no answers.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { askIn, inquiriesOf } from '../src/own-names.ts'

const claudeCodes = [
  {
    question: 'Which mic was it?',
    header: 'Which mic',
    multiSelect: true,
    options: [
      { label: 'Message box', description: 'The mic in a chat.' },
      { label: 'Keyboard', description: 'The keyboard’s own.' },
    ],
  },
]

test('an AskUserQuestion list goes out as inquiry, chip, pickMany and alternatives of caption and about', () => {
  assert.deepEqual(inquiriesOf(claudeCodes), [
    {
      inquiry: 'Which mic was it?',
      chip: 'Which mic',
      pickMany: true,
      alternatives: [
        { caption: 'Message box', about: 'The mic in a chat.' },
        { caption: 'Keyboard', about: 'The keyboard’s own.' },
      ],
    },
  ])
})

test('the ask the approvals take carries the renamed list, and none of Claude Code’s own names', () => {
  const out = askIn({
    sessionId: 's1', kind: 'question', toolName: 'AskUserQuestion', summary: 'Which mic was it?', input: {},
    reason: null, canAlways: false, questions: claudeCodes, plan: null,
  } as Parameters<typeof askIn>[0])
  const text = JSON.stringify(out.inquiries)
  for (const old of ['"question"', '"header"', '"multiSelect"', '"options"', '"label"', '"description"']) assert.ok(!text.includes(old), old)
  assert.equal((out.inquiries as any)[0].alternatives[1].caption, 'Keyboard')
})

test('no list stays no list, and an entry that isn’t an object is dropped', () => {
  assert.equal(inquiriesOf(null), null)
  assert.deepEqual(inquiriesOf(['x', { question: 'Q?', header: 'H', multiSelect: false, options: [] }]), [
    { inquiry: 'Q?', chip: 'H', pickMany: false, alternatives: [] },
  ])
})
