// Claude Code's one-time notices in an isolated session (docs/PROTOCOL.md, "Claude Code's own one-time questions"): which menus
// may be one, which choice keeps things as they are, and what the server does about one nobody answers. Real screens read by the
// real screen reader (test/fixtures/iso-notices, trust-screens, permission-screens, question-screens); no terminal, container
// or Claude Code is started: the keeper is given a stand-in for what it asks of the server.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { dialogOf } from '../../src/term-link.ts'
import { NOTICE_WAIT_MS, NoticeKeeper, readNotice, type NoticeMenu } from '../../src/iso/notice.ts'

const fixtures = join(import.meta.dirname, '..', 'fixtures')
const menuOf = (dir: string, name: string): NoticeMenu => {
  const m = dialogOf(readFileSync(join(fixtures, dir, name), 'utf8').split('\n'))
  assert.ok(m, `${dir}/${name} reads as a menu`)
  return m as NoticeMenu
}
const idle = { condition: 'resting', hasAsk: false }
const names = (dir: string): string[] => readdirSync(join(fixtures, dir)).filter((f) => f.endsWith('.txt')).sort()

// ── Which menus may be a one-time notice, and which answer keeps things as they are ─────────────

test('the autocompact notice of 2.1.353 is a notice, and "Keep 1M" is the choice that changes nothing', () => {
  const m = menuOf('iso-notices', 'autocompact-2.1.353.txt')
  assert.deepEqual(m.alternatives.map((a) => a.caption), ['Apply (all models)', 'Apply (Sonnet 5.5 only)', 'Keep 1M'])
  assert.deepEqual(readNotice(m, idle), { kind: 'notice', keep: 2 })
})

test('an unknown notice is a notice too; its keep choice is the one that says so, and none or two means none', () => {
  assert.deepEqual(readNotice(menuOf('iso-notices', 'unknown-with-keep.txt'), idle), { kind: 'notice', keep: 1 }, '"Not now"')
  assert.deepEqual(readNotice(menuOf('iso-notices', 'unknown-no-keep.txt'), idle), { kind: 'notice', keep: null }, 'a colour has no keep choice')
  assert.deepEqual(readNotice(menuOf('iso-notices', 'unknown-two-keeps.txt'), idle), { kind: 'notice', keep: null }, 'two that keep: which is least can’t be told')
})

test('the trust question is never one, in any of its forms', () => {
  const all = names('trust-screens')
  assert.ok(all.length >= 6, all.join())
  for (const f of all) {
    const m = dialogOf(readFileSync(join(fixtures, 'trust-screens', f), 'utf8').split('\n'))
    if (m) assert.deepEqual(readNotice(m as NoticeMenu, idle), { kind: 'not', why: 'trust' }, f)
  }
  assert.ok(all.some((f) => dialogOf(readFileSync(join(fixtures, 'trust-screens', f), 'utf8').split('\n'))), 'at least one is read as a menu')
})

test('a permission ask is never one', () => {
  for (const f of names('permission-screens')) assert.deepEqual(readNotice(menuOf('permission-screens', f), idle), { kind: 'not', why: 'permission' }, f)
})

test('the task’s own questions are never one: a form, its review, a question with a way to type', () => {
  const all = names('question-screens')
  assert.ok(all.length >= 6, all.join())
  for (const f of all) {
    const m = dialogOf(readFileSync(join(fixtures, 'question-screens', f), 'utf8').split('\n'))
    if (m) assert.deepEqual(readNotice(m as NoticeMenu, idle), { kind: 'not', why: 'task' }, f)
  }
})

test('the same words are not one while the server knows of a question waiting, or while a turn is working', () => {
  const m = menuOf('iso-notices', 'unknown-with-keep.txt')
  assert.deepEqual(readNotice(m, { condition: 'resting', hasAsk: true }), { kind: 'not', why: 'task' })
  assert.deepEqual(readNotice(m, { condition: 'busy', hasAsk: false }), { kind: 'not', why: 'working' })
  assert.equal(readNotice(m, { condition: 'launching', hasAsk: false }).kind, 'notice')
  assert.equal(readNotice(m, { condition: null, hasAsk: false }).kind, 'notice')
})

test('a long list is not a notice', () => {
  const m = { ...menuOf('iso-notices', 'unknown-with-keep.txt'), beyondShown: true }
  assert.deepEqual(readNotice(m, idle), { kind: 'not', why: 'task' })
})

// ── What the server does with one nobody answers ────────────────────────────────────────────────

type Pressed = { id: string; menu: string; choice: number }
function world(up: { menu: NoticeMenu | null; condition?: string | null; hasAsk?: boolean; pickOk?: boolean }) {
  const w = { now: 1_000_000, up, pressed: [] as Pressed[], logs: [] as string[] }
  const keeper = new NoticeKeeper({
    menu: async () => w.up.menu,
    pick: async (id, menu, choice) => {
      w.pressed.push({ id, menu, choice })
      return w.up.pickOk ?? true
    },
    condition: () => w.up.condition ?? 'resting',
    hasPending: () => w.up.hasAsk ?? false,
    log: (...p) => void w.logs.push(p.join(' ')),
    now: () => w.now,
  })
  return { w, keeper }
}

test('2 minutes of the known notice unanswered, in a run nobody reads along with: "Keep 1M" is pressed, once, and said', async () => {
  const m = menuOf('iso-notices', 'autocompact-2.1.353.txt')
  const { w, keeper } = world({ menu: m })
  assert.equal(NOTICE_WAIT_MS, 120_000)
  assert.equal(await keeper.look('run1', 'sess1', true), null, 'seen now: nothing yet')
  w.now += NOTICE_WAIT_MS - 1000
  assert.equal(await keeper.look('run1', 'sess1', true), null, 'a second short')
  assert.deepEqual(w.pressed, [])
  w.now += 1000
  const settled = await keeper.look('run1', 'sess1', true)
  assert.deepEqual(w.pressed, [{ id: 'sess1', menu: m.ref, choice: 2 }])
  assert.deepEqual(settled, { time: w.now, heading: 'Autocompact now defaults to 400k tokens', caption: 'Keep 1M', number: 3 })
  assert.ok(w.logs.some((l) => /answered a one-time question/.test(l)), w.logs.join('\n'))
  // It went away, as it does when answered: nothing more.
  w.up.menu = null
  w.now += NOTICE_WAIT_MS * 2
  assert.equal(await keeper.look('run1', 'sess1', true), null)
  assert.equal(w.pressed.length, 1)
})

test('the same for an unknown notice that has a keep choice', async () => {
  const m = menuOf('iso-notices', 'unknown-with-keep.txt')
  const { w, keeper } = world({ menu: m })
  await keeper.look('run1', 'sess1', true)
  w.now += NOTICE_WAIT_MS
  const settled = await keeper.look('run1', 'sess1', true)
  assert.deepEqual(w.pressed, [{ id: 'sess1', menu: m.ref, choice: 1 }])
  assert.deepEqual([settled?.caption, settled?.number], ['Not now', 2])
})

test('one with no keep choice is never answered, however long', async () => {
  for (const f of ['unknown-no-keep.txt', 'unknown-two-keeps.txt']) {
    const { w, keeper } = world({ menu: menuOf('iso-notices', f) })
    await keeper.look('run1', 'sess1', true)
    w.now += NOTICE_WAIT_MS * 10
    assert.equal(await keeper.look('run1', 'sess1', true), null, f)
    assert.deepEqual(w.pressed, [], f)
  }
})

test('a permission ask, the trust question and the task’s questions are never answered, however long', async () => {
  const cases: [string, string][] = [['permission-screens', 'attach-ask-rule.txt'], ['trust-screens', 'folder-2.1.353.txt'], ['trust-screens', 'home-2.1.353.txt'],
    ['question-screens', 'two-questions.txt'], ['question-screens', 'review.txt'], ['question-screens', 'v339-q1.txt']]
  for (const [dir, f] of cases) {
    const { w, keeper } = world({ menu: menuOf(dir, f) })
    await keeper.look('run1', 'sess1', true)
    w.now += NOTICE_WAIT_MS * 10
    assert.equal(await keeper.look('run1', 'sess1', true), null, f)
    assert.deepEqual(w.pressed, [], `${dir}/${f}`)
  }
})

test('a question the server knows is waiting, or a turn at work, keeps even a notice’s words from being answered', async () => {
  for (const up of [{ hasAsk: true }, { condition: 'busy' }]) {
    const { w, keeper } = world({ menu: menuOf('iso-notices', 'unknown-with-keep.txt'), ...up })
    await keeper.look('run1', 'sess1', true)
    w.now += NOTICE_WAIT_MS * 10
    await keeper.look('run1', 'sess1', true)
    assert.deepEqual(w.pressed, [], JSON.stringify(up))
  }
})

test('a session an app started is never answered for: a person is there', async () => {
  const { w, keeper } = world({ menu: menuOf('iso-notices', 'unknown-with-keep.txt') })
  await keeper.look('run1', 'sess1', false)
  w.now += NOTICE_WAIT_MS * 10
  assert.equal(await keeper.look('run1', 'sess1', false), null)
  assert.deepEqual(w.pressed, [])
})

test('another question taking its place starts the wait again, and a permission ask in its place is not answered by the notice’s clock', async () => {
  const first = menuOf('iso-notices', 'unknown-with-keep.txt')
  const { w, keeper } = world({ menu: first })
  await keeper.look('run1', 'sess1', true)
  w.now += NOTICE_WAIT_MS - 1000
  w.up.menu = menuOf('iso-notices', 'autocompact-2.1.353.txt')
  await keeper.look('run1', 'sess1', true)
  w.now += 2000
  assert.equal(await keeper.look('run1', 'sess1', true), null, 'the new one was seen 2 seconds ago')
  w.up.menu = menuOf('permission-screens', 'attach-ask-rule.txt')
  w.now += NOTICE_WAIT_MS
  assert.equal(await keeper.look('run1', 'sess1', true), null)
  assert.deepEqual(w.pressed, [])
})

test('a press that found the screen changed is not an answer: nothing is said, and it is tried again a little later', async () => {
  const m = menuOf('iso-notices', 'autocompact-2.1.353.txt')
  const { w, keeper } = world({ menu: m, pickOk: false })
  await keeper.look('run1', 'sess1', true)
  w.now += NOTICE_WAIT_MS
  assert.equal(await keeper.look('run1', 'sess1', true), null)
  assert.equal(w.pressed.length, 1)
  assert.equal(await keeper.look('run1', 'sess1', true), null, 'not at once')
  assert.equal(w.pressed.length, 1)
  w.up.pickOk = true
  w.now += 30_000
  assert.equal((await keeper.look('run1', 'sess1', true))?.caption, 'Keep 1M')
  assert.equal(w.pressed.length, 2)
})

test('what is up: the server says it is a one-time question, when it will answer and with which choice', async () => {
  const m = menuOf('iso-notices', 'autocompact-2.1.353.txt')
  const { w, keeper } = world({ menu: m })
  const a = keeper.see('run1', 'sess1', m, true)
  assert.deepEqual(a, { isOneTime: true, answersAt: w.now + NOTICE_WAIT_MS, answer: { number: 3, caption: 'Keep 1M' } })
  w.now += 5000
  assert.deepEqual(keeper.see('run1', 'sess1', m, true), a, 'the same while it stays')
  assert.deepEqual(keeper.see('run1', 'sess1', menuOf('iso-notices', 'unknown-no-keep.txt'), true), { isOneTime: true })
  assert.equal(keeper.see('run1', 'sess1', menuOf('trust-screens', 'folder-2.1.353.txt'), true), null)
  assert.equal(keeper.see('run1', 'sess1', menuOf('permission-screens', 'attach-ask-rule.txt'), true), null)
  assert.equal(keeper.see('run1', 'sess1', menuOf('question-screens', 'two-questions.txt'), true), null)
})
