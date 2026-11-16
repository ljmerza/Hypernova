import { test, describe } from 'node:test'
import assert from 'node:assert/strict'
import { todosOf, todoNow, TODO_TOOLS, type TodoEvent } from '../../src/todos.ts'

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
    assert.deepEqual(todosOf([ev]), {
      todos: [
        { id: '1', text: 'Draft the plan', active: 'Drafting the plan', status: 'in_progress' },
        { id: '3', text: 'Ship', active: null, status: 'pending' },
      ],
      updatedAt: ev.ts,
    })
  })

  test('fields come out in the order id, text, active, status', () => {
    const got = todosOf([write([{ content: 'Paint the fence', status: 'completed', activeForm: 'Painting', id: 'f' }])])
    assert.deepEqual(Object.keys(got!.todos[0]), ['id', 'text', 'active', 'status'])
  })

  test('a running TodoWrite counts', () => {
    const ev = write([{ content: 'Water plants' }], { status: 'running' })
    assert.deepEqual(todosOf([ev])?.todos, [{ id: '1', text: 'Water plants', active: null, status: 'pending' }])
  })

  test('an error TodoWrite is ignored entirely', () => {
    const first = write([{ content: 'Feed the cat' }])
    const bad = write([{ content: 'Never' }], { status: 'error' })
    assert.deepEqual(todosOf([first, bad]), { todos: [{ id: '1', text: 'Feed the cat', active: null, status: 'pending' }], updatedAt: first.ts })
    assert.equal(todosOf([bad]), null)
  })

  test('a todos that is not an array changes nothing', () => {
    const first = write([{ content: 'Sweep' }])
    assert.deepEqual(todosOf([first, write('[truncated…]'), tool('TodoWrite', {})]), {
      todos: [{ id: '1', text: 'Sweep', active: null, status: 'pending' }],
      updatedAt: first.ts,
    })
    assert.equal(todosOf([write({ 0: { content: 'x' } })]), null)
  })

  test('the new list replaces the old one', () => {
    const a = write([{ content: 'One' }, { content: 'Two' }])
    const b = write([{ content: 'Three' }])
    assert.deepEqual(todosOf([a, b]), { todos: [{ id: '1', text: 'Three', active: null, status: 'pending' }], updatedAt: b.ts })
  })

  test('items without content or subject text, and non-objects, are left out', () => {
    const got = todosOf([write([null, 'string', ['arr'], { content: '   ' }, { subject: 7 }, {}, { content: 'Kept' }])])
    assert.deepEqual(got?.todos, [{ id: '7', text: 'Kept', active: null, status: 'pending' }])
  })

  test('content wins over subject; subject used when content is not text', () => {
    const got = todosOf([write([{ content: 'From content', subject: 'From subject' }, { content: '  ', subject: ' Fallback ' }])])
    assert.deepEqual(got?.todos.map((t) => t.text), ['From content', 'Fallback'])
  })

  test('a text id is used (trimmed); a non-text id falls back to the position', () => {
    const got = todosOf([write([{ content: 'A', id: ' alpha ' }, { content: 'B', id: 5 }, { content: 'C', id: '  ' }])])
    assert.deepEqual(got?.todos.map((t) => t.id), ['alpha', '2', '3'])
  })

  test('activeForm text or null; each valid status kept', () => {
    const got = todosOf([
      write([
        { content: 'A', activeForm: '  ', status: 'pending' },
        { content: 'B', activeForm: 'Doing B', status: 'in_progress' },
        { content: 'C', activeForm: 3, status: 'completed' },
        { content: 'D', status: 'deleted' },
      ]),
    ])
    assert.deepEqual(got?.todos.map((t) => [t.active, t.status]), [
      [null, 'pending'],
      ['Doing B', 'in_progress'],
      [null, 'completed'],
      [null, 'pending'],
    ])
  })

  test('an empty array makes the list empty: null', () => {
    assert.equal(todosOf([write([{ content: 'Only one' }]), write([])]), null)
  })
})

describe('TaskCreate', () => {
  test('the id comes from the result; activeForm kept', () => {
    const ev = create('12', 'Tidy the desk', { activeForm: 'Tidying the desk' })
    assert.deepEqual(todosOf([ev]), { todos: [{ id: '12', text: 'Tidy the desk', active: 'Tidying the desk', status: 'pending' }], updatedAt: ev.ts })
  })

  test('an id that is not a number is the run of non-whitespace after #', () => {
    const ev = tool('TaskCreate', { subject: 'Odd' }, { output: 'Task #ab-9 created successfully' })
    assert.equal(todosOf([ev])?.todos[0].id, 'ab-9')
  })

  test('no id in the result, or no output, changes nothing', () => {
    assert.equal(todosOf([create(null, 'Nothing')]), null)
    assert.equal(todosOf([tool('TaskCreate', { subject: 'Nothing' }, { output: null })]), null)
  })

  test('no subject text changes nothing', () => {
    assert.equal(todosOf([create('4', '   ')]), null)
    assert.equal(todosOf([create('4', undefined)]), null)
  })

  test('a running one without a result adds nothing; a running one with a result counts', () => {
    assert.equal(todosOf([tool('TaskCreate', { subject: 'Wait' }, { status: 'running', output: null })]), null)
    assert.equal(todosOf([create('5', 'Early', {}, { status: 'running' })])?.todos[0].id, '5')
  })

  test('an error one adds nothing', () => {
    assert.equal(todosOf([create('5', 'Broken', {}, { status: 'error' })]), null)
  })

  test('a re-created id replaces the old item, at the end', () => {
    const got = todosOf([create('1', 'First'), create('2', 'Second'), create('1', 'First again')])
    assert.deepEqual(got?.todos.map((t) => [t.id, t.text]), [['2', 'Second'], ['1', 'First again']])
  })

  test('the spec example: create then complete', () => {
    const got = todosOf([
      tool('TaskCreate', { subject: 'Tidy' }, { output: 'Task #7 created successfully: Tidy' }),
      update({ taskId: '7', status: 'completed' }),
    ])
    assert.deepEqual(got?.todos, [{ id: '7', text: 'Tidy', active: null, status: 'completed' }])
  })
})

describe('TaskUpdate', () => {
  test('only done ones count', () => {
    const c = create('1', 'Job')
    const got = todosOf([c, update({ taskId: '1', status: 'completed' }, { status: 'running' }), update({ taskId: '1', status: 'completed' }, { status: 'error' })])
    assert.deepEqual(got, { todos: [{ id: '1', text: 'Job', active: null, status: 'pending' }], updatedAt: c.ts })
  })

  test('deleted removes the item', () => {
    const del = update({ taskId: '1', status: 'deleted' })
    const got = todosOf([create('1', 'Gone'), create('2', 'Stays'), del])
    assert.deepEqual(got, { todos: [{ id: '2', text: 'Stays', active: null, status: 'pending' }], updatedAt: del.ts })
    assert.equal(todosOf([create('1', 'Gone'), update({ taskId: '1', status: 'deleted' })]), null)
  })

  test('each field is kept when not given', () => {
    const base = [create('1', 'Write', { activeForm: 'Writing' })]
    assert.deepEqual(todosOf([...base, update({ taskId: '1', subject: 'Rewrite' })])?.todos[0], { id: '1', text: 'Rewrite', active: 'Writing', status: 'pending' })
    assert.deepEqual(todosOf([...base, update({ taskId: '1', activeForm: 'Rewriting' })])?.todos[0], { id: '1', text: 'Write', active: 'Rewriting', status: 'pending' })
    assert.deepEqual(todosOf([...base, update({ taskId: '1', status: 'in_progress' })])?.todos[0], { id: '1', text: 'Write', active: 'Writing', status: 'in_progress' })
    assert.deepEqual(todosOf([...base, update({ taskId: '1', subject: '  ', activeForm: '' })])?.todos[0], { id: '1', text: 'Write', active: 'Writing', status: 'pending' })
  })

  test('an unknown status keeps the old one', () => {
    const got = todosOf([create('1', 'Thing'), update({ taskId: '1', status: 'in_progress' }), update({ taskId: '1', status: 'blocked' })])
    assert.equal(got?.todos[0].status, 'in_progress')
  })

  test('no list yet: nothing changes', () => {
    assert.equal(todosOf([update({ taskId: '1', status: 'completed' })]), null)
  })

  test('no taskId text: nothing changes, time stays', () => {
    const c = create('1', 'Thing')
    const got = todosOf([c, update({ taskId: 1, status: 'completed' }), update({ status: 'completed' })])
    assert.deepEqual(got, { todos: [{ id: '1', text: 'Thing', active: null, status: 'pending' }], updatedAt: c.ts })
  })

  test('an unknown id still moves the time', () => {
    const u = update({ taskId: '99', status: 'completed' })
    const got = todosOf([create('1', 'Thing'), u])
    assert.deepEqual(got, { todos: [{ id: '1', text: 'Thing', active: null, status: 'pending' }], updatedAt: u.ts })
  })

  test('updates items written by TodoWrite by their id', () => {
    const got = todosOf([write([{ content: 'A' }, { content: 'B' }]), update({ taskId: '2', status: 'completed' })])
    assert.deepEqual(got?.todos.map((t) => t.status), ['pending', 'completed'])
  })
})

describe('the list as a whole', () => {
  test('the two ways mixed, updatedAt the last change', () => {
    const w = write([{ content: 'Plan', status: 'completed' }])
    const c = create('8', 'Build')
    const other = { kind: 'assistant', ts: clock + 500, text: 'chatter' }
    const got = todosOf([w, c, other])
    assert.deepEqual(got, {
      todos: [
        { id: '1', text: 'Plan', active: null, status: 'completed' },
        { id: '8', text: 'Build', active: null, status: 'pending' },
      ],
      updatedAt: c.ts,
    })
    const w2 = write([{ content: 'Restart' }])
    assert.deepEqual(todosOf([w, c, w2])?.todos.map((t) => t.text), ['Restart'])
  })

  test('an all-completed list is still returned', () => {
    const got = todosOf([write([{ content: 'A', status: 'completed' }, { content: 'B', status: 'completed' }])])
    assert.equal(got?.todos.length, 2)
  })

  test('no events, or no list events: null', () => {
    assert.equal(todosOf([]), null)
    assert.equal(todosOf([tool('Bash', { command: 'ls' })]), null)
  })

  test('other kinds and wider shapes are ignored', () => {
    const wide = {
      kind: 'tool', ts: 77, name: 'TodoWrite', status: 'done', id: 'e-1', toolUseId: 'tu', parent: null,
      input: { todos: [{ content: 'Wide', extra: true }] }, output: 'ok', durationMs: 4,
    }
    const notTool = { kind: 'user', ts: 80, name: 'TodoWrite', input: { todos: [{ content: 'Nope' }] }, text: 'hi' }
    const events: TodoEvent[] = [wide, notTool]
    assert.deepEqual(todosOf(events), { todos: [{ id: '1', text: 'Wide', active: null, status: 'pending' }], updatedAt: 77 })
  })

  test('a tool event without an input object is ignored safely', () => {
    const ev: TodoEvent = { kind: 'tool', ts: 5, name: 'TodoWrite', status: 'done' }
    assert.equal(todosOf([ev]), null)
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
    assert.deepEqual(got, { active: 'Doing B', done: 1, total: 4 })
  })

  test('the text when the item under way has no active form', () => {
    assert.deepEqual(todoNow([write([{ content: 'Bake bread', status: 'in_progress' }])]), { active: 'Bake bread', done: 0, total: 1 })
  })

  test('none under way: active null', () => {
    assert.deepEqual(todoNow([write([{ content: 'A', status: 'completed' }, { content: 'B' }])]), { active: null, done: 1, total: 2 })
  })

  test('over 120 characters is cut to 119 plus an ellipsis', () => {
    const long = 'x'.repeat(130)
    const got = todoNow([write([{ content: 'A', activeForm: long, status: 'in_progress' }])])
    assert.equal(got?.active, 'x'.repeat(119) + '…')
    assert.equal(got?.active?.length, 120)
    assert.ok(got?.active?.endsWith('…'))
  })

  test('121 characters is cut; exactly 120 is left whole', () => {
    const at121 = todoNow([write([{ content: 'y'.repeat(121), status: 'in_progress' }])])
    assert.equal(at121?.active, 'y'.repeat(119) + '…')
    const exact = 'z'.repeat(120)
    assert.equal(todoNow([write([{ content: exact, status: 'in_progress' }])])?.active, exact)
  })
})

test('TODO_TOOLS holds exactly the three names', () => {
  assert.deepEqual([...TODO_TOOLS].sort(), ['TaskCreate', 'TaskUpdate', 'TodoWrite'])
  assert.equal(TODO_TOOLS.size, 3)
})
