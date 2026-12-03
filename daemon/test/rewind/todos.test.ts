import { test, describe } from 'node:test'
import assert from 'node:assert/strict'
import { tasksOf, todoNow, TODO_TOOLS, type TodoEvent } from '../../src/todos.ts'

let clock = 1_000
function tool(name: string, input: Record<string, unknown>, extra: Partial<TodoEvent> & Record<string, unknown> = {}): TodoEvent {
  clock += 10
  return { kind: 'tool', ts: clock, name, status: 'done', input, output: null, ...extra }
}
const write = (todos: unknown, extra: Partial<TodoEvent> & Record<string, unknown> = {}) => tool('TodoWrite', { todos }, extra)
const create = (id: string | null, subject: unknown, extra: Record<string, unknown> = {}, more: Partial<TodoEvent> = {}) =>
  tool('TaskCreate', { subject, ...extra }, { output: id === null ? 'Something else happened' : `Task #${id} created successfully: ${String(subject)}`, ...more })
const update = (input: Record<string, unknown>, more: Partial<TodoEvent> = {}) => tool('TaskUpdate', input, more)

describe('TodoWrite', () => {
  test('the spec example: trimmed text, left-out items still count for positions, unknown status pending', () => {
    const ev = write([{ content: ' Draft the plan ', activeForm: 'Drafting the plan', status: 'in_progress' }, 42, { subject: 'Ship', status: 'later' }])
    assert.deepEqual(tasksOf([ev]), {
      checklist: [
        { ref: '1', content: 'Draft the plan', ongoing: 'Drafting the plan', standing: 'in_progress' },
        { ref: '3', content: 'Ship', ongoing: null, standing: 'pending' },
      ],
      revisedTime: ev.ts,
    })
  })

  test('fields come out in the order ref, content, ongoing, standing', () => {
    const got = tasksOf([write([{ content: 'Paint the fence', status: 'completed', activeForm: 'Painting', id: 'f' }])])
    assert.deepEqual(Object.keys(got!.checklist[0]), ['ref', 'content', 'ongoing', 'standing'])
  })

  test('a running TodoWrite counts', () => {
    const ev = write([{ content: 'Water plants' }], { status: 'running' })
    assert.deepEqual(tasksOf([ev])?.checklist, [{ ref: '1', content: 'Water plants', ongoing: null, standing: 'pending' }])
  })

  test('an error TodoWrite is ignored entirely', () => {
    const first = write([{ content: 'Feed the cat' }])
    const bad = write([{ content: 'Never' }], { status: 'error' })
    assert.deepEqual(tasksOf([first, bad]), { checklist: [{ ref: '1', content: 'Feed the cat', ongoing: null, standing: 'pending' }], revisedTime: first.ts })
    assert.equal(tasksOf([bad]), null)
  })

  test('a todos that is not an array changes nothing', () => {
    const first = write([{ content: 'Sweep' }])
    assert.deepEqual(tasksOf([first, write('[truncated…]'), tool('TodoWrite', {})]), {
      checklist: [{ ref: '1', content: 'Sweep', ongoing: null, standing: 'pending' }],
      revisedTime: first.ts,
    })
    assert.equal(tasksOf([write({ 0: { content: 'x' } })]), null)
  })

  test('the new list replaces the old one', () => {
    const a = write([{ content: 'One' }, { content: 'Two' }])
    const b = write([{ content: 'Three' }])
    assert.deepEqual(tasksOf([a, b]), { checklist: [{ ref: '1', content: 'Three', ongoing: null, standing: 'pending' }], revisedTime: b.ts })
  })

  test('items without content or subject text, and non-objects, are left out', () => {
    const got = tasksOf([write([null, 'string', ['arr'], { content: '   ' }, { subject: 7 }, {}, { content: 'Kept' }])])
    assert.deepEqual(got?.checklist, [{ ref: '7', content: 'Kept', ongoing: null, standing: 'pending' }])
  })

  test('content wins over subject; subject used when content is not text', () => {
    const got = tasksOf([write([{ content: 'From content', subject: 'From subject' }, { content: '  ', subject: ' Fallback ' }])])
    assert.deepEqual(got?.checklist.map((t) => t.content), ['From content', 'Fallback'])
  })

  test('a text id is used (trimmed); a non-text id falls back to the position', () => {
    const got = tasksOf([write([{ content: 'A', id: ' alpha ' }, { content: 'B', id: 5 }, { content: 'C', id: '  ' }])])
    assert.deepEqual(got?.checklist.map((t) => t.ref), ['alpha', '2', '3'])
  })

  test('activeForm text or null; each valid status kept', () => {
    const got = tasksOf([
      write([
        { content: 'A', activeForm: '  ', status: 'pending' },
        { content: 'B', activeForm: 'Doing B', status: 'in_progress' },
        { content: 'C', activeForm: 3, status: 'completed' },
        { content: 'D', status: 'deleted' },
      ]),
    ])
    assert.deepEqual(got?.checklist.map((t) => [t.ongoing, t.standing]), [
      [null, 'pending'],
      ['Doing B', 'in_progress'],
      [null, 'completed'],
      [null, 'pending'],
    ])
  })

  test('an empty array makes the list empty: null', () => {
    assert.equal(tasksOf([write([{ content: 'Only one' }]), write([])]), null)
  })
})

describe('TaskCreate', () => {
  test('the id comes from the result; activeForm kept', () => {
    const ev = create('12', 'Tidy the desk', { activeForm: 'Tidying the desk' })
    assert.deepEqual(tasksOf([ev]), { checklist: [{ ref: '12', content: 'Tidy the desk', ongoing: 'Tidying the desk', standing: 'pending' }], revisedTime: ev.ts })
  })

  test('an id that is not a number is the run of non-whitespace after #', () => {
    const ev = tool('TaskCreate', { subject: 'Odd' }, { output: 'Task #ab-9 created successfully' })
    assert.equal(tasksOf([ev])?.checklist[0].ref, 'ab-9')
  })

  test('no id in the result, or no output, changes nothing', () => {
    assert.equal(tasksOf([create(null, 'Nothing')]), null)
    assert.equal(tasksOf([tool('TaskCreate', { subject: 'Nothing' }, { output: null })]), null)
  })

  test('no subject text changes nothing', () => {
    assert.equal(tasksOf([create('4', '   ')]), null)
    assert.equal(tasksOf([create('4', undefined)]), null)
  })

  test('a running one without a result adds nothing; a running one with a result counts', () => {
    assert.equal(tasksOf([tool('TaskCreate', { subject: 'Wait' }, { status: 'running', output: null })]), null)
    assert.equal(tasksOf([create('5', 'Early', {}, { status: 'running' })])?.checklist[0].ref, '5')
  })

  test('an error one adds nothing', () => {
    assert.equal(tasksOf([create('5', 'Broken', {}, { status: 'error' })]), null)
  })

  test('a re-created id replaces the old item, at the end', () => {
    const got = tasksOf([create('1', 'First'), create('2', 'Second'), create('1', 'First again')])
    assert.deepEqual(got?.checklist.map((t) => [t.ref, t.content]), [['2', 'Second'], ['1', 'First again']])
  })

  test('the spec example: create then complete', () => {
    const got = tasksOf([
      tool('TaskCreate', { subject: 'Tidy' }, { output: 'Task #7 created successfully: Tidy' }),
      update({ taskId: '7', status: 'completed' }),
    ])
    assert.deepEqual(got?.checklist, [{ ref: '7', content: 'Tidy', ongoing: null, standing: 'completed' }])
  })
})

describe('TaskUpdate', () => {
  test('only done ones count', () => {
    const c = create('1', 'Job')
    const got = tasksOf([c, update({ taskId: '1', status: 'completed' }, { status: 'running' }), update({ taskId: '1', status: 'completed' }, { status: 'error' })])
    assert.deepEqual(got, { checklist: [{ ref: '1', content: 'Job', ongoing: null, standing: 'pending' }], revisedTime: c.ts })
  })

  test('deleted removes the item', () => {
    const del = update({ taskId: '1', status: 'deleted' })
    const got = tasksOf([create('1', 'Gone'), create('2', 'Stays'), del])
    assert.deepEqual(got, { checklist: [{ ref: '2', content: 'Stays', ongoing: null, standing: 'pending' }], revisedTime: del.ts })
    assert.equal(tasksOf([create('1', 'Gone'), update({ taskId: '1', status: 'deleted' })]), null)
  })

  test('each field is kept when not given', () => {
    const base = [create('1', 'Write', { activeForm: 'Writing' })]
    assert.deepEqual(tasksOf([...base, update({ taskId: '1', subject: 'Rewrite' })])?.checklist[0], { ref: '1', content: 'Rewrite', ongoing: 'Writing', standing: 'pending' })
    assert.deepEqual(tasksOf([...base, update({ taskId: '1', activeForm: 'Rewriting' })])?.checklist[0], { ref: '1', content: 'Write', ongoing: 'Rewriting', standing: 'pending' })
    assert.deepEqual(tasksOf([...base, update({ taskId: '1', status: 'in_progress' })])?.checklist[0], { ref: '1', content: 'Write', ongoing: 'Writing', standing: 'in_progress' })
    assert.deepEqual(tasksOf([...base, update({ taskId: '1', subject: '  ', activeForm: '' })])?.checklist[0], { ref: '1', content: 'Write', ongoing: 'Writing', standing: 'pending' })
  })

  test('an unknown status keeps the old one', () => {
    const got = tasksOf([create('1', 'Thing'), update({ taskId: '1', status: 'in_progress' }), update({ taskId: '1', status: 'blocked' })])
    assert.equal(got?.checklist[0].standing, 'in_progress')
  })

  test('no list yet: nothing changes', () => {
    assert.equal(tasksOf([update({ taskId: '1', status: 'completed' })]), null)
  })

  test('no taskId text: nothing changes, time stays', () => {
    const c = create('1', 'Thing')
    const got = tasksOf([c, update({ taskId: 1, status: 'completed' }), update({ status: 'completed' })])
    assert.deepEqual(got, { checklist: [{ ref: '1', content: 'Thing', ongoing: null, standing: 'pending' }], revisedTime: c.ts })
  })

  test('an unknown id still moves the time', () => {
    const u = update({ taskId: '99', status: 'completed' })
    const got = tasksOf([create('1', 'Thing'), u])
    assert.deepEqual(got, { checklist: [{ ref: '1', content: 'Thing', ongoing: null, standing: 'pending' }], revisedTime: u.ts })
  })

  test('updates items written by TodoWrite by their id', () => {
    const got = tasksOf([write([{ content: 'A' }, { content: 'B' }]), update({ taskId: '2', status: 'completed' })])
    assert.deepEqual(got?.checklist.map((t) => t.standing), ['pending', 'completed'])
  })
})

describe('the list as a whole', () => {
  test('the two ways mixed, revisedTime the last change', () => {
    const w = write([{ content: 'Plan', status: 'completed' }])
    const c = create('8', 'Build')
    const other = { kind: 'assistant', ts: clock + 500, text: 'chatter' }
    const got = tasksOf([w, c, other])
    assert.deepEqual(got, {
      checklist: [
        { ref: '1', content: 'Plan', ongoing: null, standing: 'completed' },
        { ref: '8', content: 'Build', ongoing: null, standing: 'pending' },
      ],
      revisedTime: c.ts,
    })
    const w2 = write([{ content: 'Restart' }])
    assert.deepEqual(tasksOf([w, c, w2])?.checklist.map((t) => t.content), ['Restart'])
  })

  test('an all-completed list is still returned', () => {
    const got = tasksOf([write([{ content: 'A', status: 'completed' }, { content: 'B', status: 'completed' }])])
    assert.equal(got?.checklist.length, 2)
  })

  test('no events, or no list events: null', () => {
    assert.equal(tasksOf([]), null)
    assert.equal(tasksOf([tool('Bash', { command: 'ls' })]), null)
  })

  test('other kinds and wider shapes are ignored', () => {
    const wide = {
      kind: 'tool', ts: 77, name: 'TodoWrite', status: 'done', id: 'e-1', toolUseId: 'tu', parent: null,
      input: { todos: [{ content: 'Wide', extra: true }] }, output: 'ok', durationMs: 4,
    }
    const notTool = { kind: 'user', ts: 80, name: 'TodoWrite', input: { todos: [{ content: 'Nope' }] }, text: 'hi' }
    const events: TodoEvent[] = [wide, notTool]
    assert.deepEqual(tasksOf(events), { checklist: [{ ref: '1', content: 'Wide', ongoing: null, standing: 'pending' }], revisedTime: 77 })
  })

  test('a tool event without an input object is ignored safely', () => {
    const ev: TodoEvent = { kind: 'tool', ts: 5, name: 'TodoWrite', status: 'done' }
    assert.equal(tasksOf([ev]), null)
  })
})

describe('todoNow', () => {
  test('null without a list', () => {
    assert.equal(todoNow([]), null)
    assert.equal(todoNow([write([])]), null)
  })

  test('the item under way by its active form, and the counts', () => {
    const got = todoNow([
      write([
        { content: 'A', status: 'completed' },
        { content: 'B', activeForm: 'Doing B', status: 'in_progress' },
        { content: 'C', activeForm: 'Doing C', status: 'in_progress' },
        { content: 'D' },
      ]),
    ])
    assert.deepEqual(got, { ongoing: 'Doing B', finishedCount: 1, count: 4 })
  })

  test('the text when the item under way has no active form', () => {
    assert.deepEqual(todoNow([write([{ content: 'Bake bread', status: 'in_progress' }])]), { ongoing: 'Bake bread', finishedCount: 0, count: 1 })
  })

  test('none under way: ongoing null', () => {
    assert.deepEqual(todoNow([write([{ content: 'A', status: 'completed' }, { content: 'B' }])]), { ongoing: null, finishedCount: 1, count: 2 })
  })

  test('over 120 characters is cut to 119 plus an ellipsis', () => {
    const long = 'x'.repeat(130)
    const got = todoNow([write([{ content: 'A', activeForm: long, status: 'in_progress' }])])
    assert.equal(got?.ongoing, 'x'.repeat(119) + '…')
    assert.equal(got?.ongoing?.length, 120)
    assert.ok(got?.ongoing?.endsWith('…'))
  })

  test('121 characters is cut; exactly 120 is left whole', () => {
    const at121 = todoNow([write([{ content: 'y'.repeat(121), status: 'in_progress' }])])
    assert.equal(at121?.ongoing, 'y'.repeat(119) + '…')
    const exact = 'z'.repeat(120)
    assert.equal(todoNow([write([{ content: exact, status: 'in_progress' }])])?.ongoing, exact)
  })
})

test('TODO_TOOLS holds exactly the three names', () => {
  assert.deepEqual([...TODO_TOOLS].sort(), ['TaskCreate', 'TaskUpdate', 'TodoWrite'])
  assert.equal(TODO_TOOLS.size, 3)
})

describe('Change 1: the names clients see', () => {
  test('an item has exactly ref, content, ongoing, standing, in that order', () => {
    const got = tasksOf([write([{ id: 'k', content: 'Trim', activeForm: 'Trimming', status: 'in_progress' }])])
    assert.deepEqual(Object.keys(got!.checklist[0]), ['ref', 'content', 'ongoing', 'standing'])
    assert.deepEqual(got!.checklist[0], { ref: 'k', content: 'Trim', ongoing: 'Trimming', standing: 'in_progress' })
    const created = tasksOf([create('3', 'Made')])
    assert.deepEqual(Object.keys(created!.checklist[0]), ['ref', 'content', 'ongoing', 'standing'])
    const updated = tasksOf([create('3', 'Made'), update({ taskId: '3', status: 'completed' })])
    assert.deepEqual(Object.keys(updated!.checklist[0]), ['ref', 'content', 'ongoing', 'standing'])
  })

  test('the list has exactly checklist and revisedTime, in that order', () => {
    const got = tasksOf([write([{ content: 'A' }])])
    assert.deepEqual(Object.keys(got!), ['checklist', 'revisedTime'])
  })

  test('the summary has exactly ongoing, finishedCount, count, in that order', () => {
    const got = todoNow([write([{ content: 'A', status: 'completed' }, { content: 'B', activeForm: 'Doing B', status: 'in_progress' }])])
    assert.deepEqual(Object.keys(got!), ['ongoing', 'finishedCount', 'count'])
    assert.deepEqual(got, { ongoing: 'Doing B', finishedCount: 1, count: 2 })
  })

  test('the status words stay Claude Code’s own', () => {
    const got = tasksOf([write([{ content: 'A', status: 'completed' }, { content: 'B', status: 'in_progress' }, { content: 'C' }])])
    assert.deepEqual(got!.checklist.map((t) => t.standing), ['completed', 'in_progress', 'pending'])
  })

  test('the protocol’s own example list comes out as it shows it', () => {
    const w = tool('TodoWrite', {
      todos: [
        { content: 'Trim the input', activeForm: 'Trimming the input', status: 'completed' },
        { content: 'Run the tests', activeForm: 'Running the tests', status: 'in_progress' },
        { content: 'Update the docs', activeForm: 'Updating the docs', status: 'pending' },
      ],
    }, { ts: 1_800_000_000_000 })
    // Written here as JSON text so key order counts as well as values.
    assert.equal(JSON.stringify(tasksOf([w])), JSON.stringify({
      checklist: [
        { ref: '1', content: 'Trim the input', ongoing: 'Trimming the input', standing: 'completed' },
        { ref: '2', content: 'Run the tests', ongoing: 'Running the tests', standing: 'in_progress' },
        { ref: '3', content: 'Update the docs', ongoing: 'Updating the docs', standing: 'pending' },
      ],
      revisedTime: 1_800_000_000_000,
    }))
  })
})
