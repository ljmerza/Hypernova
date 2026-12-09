// Fork: a pending rename in the held line (held.ts), with stand-in ops. A rename asked for while Claude Code
// shows an approval, a question or a menu waits in the session's held line and is typed as `/rename <name>`
// once the session is ready, by the same rule as held prompts; a later rename replaces it; it keeps its place
// among held messages; it isn't a held message to the clients (`parked`) but the session's pending name; it
// survives a restart as they do; and a session that ends first drops it with a notice that gives no text back.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { throwaway } from './helpers/kit.ts'

await throwaway('hn-held-rename-', { real: false, claude: false, zdot: false, made: ['home'] })

const held = await import('../src/held.ts')

const ready = new Map<string, 'ready' | 'wait' | 'ended'>()
const sent: { sid: string; prompt: string }[] = []
const renamed: { sid: string; name: string }[] = []
const unsent: { sid: string; u: any }[] = []
const fail = new Map<string, string[]>()
held.useHeldOps({
  ready: (sid) => ready.get(sid) ?? 'wait',
  async send(sid, prompt) {
    const code = fail.get(sid)?.shift()
    if (code) throw Object.assign(new Error(code), { code })
    sent.push({ sid, prompt })
  },
  changed: () => {},
  unsent: (sid, u) => void unsent.push({ sid, u }),
  renamed: (sid, name) => void renamed.push({ sid, name }),
})
let clock = 1_000_000
const later = () => (clock += 10_000)

test('a rename waits while the session isn’t ready, then goes as /rename once, and the session is told its name', async () => {
  held.holdRename('r1', 'Parser fix')
  assert.equal(held.pendingName('r1'), 'Parser fix')
  assert.deepEqual(held.heldView('r1'), {}, 'not a held message: parked stays absent')
  await held.drain('r1', () => later())
  assert.deepEqual(sent, [], 'nothing typed while the ask is open')
  ready.set('r1', 'ready')
  await held.drain('r1', () => later())
  assert.deepEqual(sent, [{ sid: 'r1', prompt: '/rename Parser fix' }])
  assert.deepEqual(renamed, [{ sid: 'r1', name: 'Parser fix' }])
  assert.equal(held.pendingName('r1'), null)
  assert.deepEqual(held.heldOf('r1'), [])
})

test('a later rename replaces the pending one: only the newest name is typed', async () => {
  sent.length = 0
  held.holdRename('r2', 'First')
  held.holdRename('r2', 'Second')
  assert.equal(held.pendingName('r2'), 'Second')
  assert.equal(held.heldOf('r2').length, 1)
  ready.set('r2', 'ready')
  await held.drain('r2', () => later())
  assert.deepEqual(sent.map((s) => s.prompt), ['/rename Second'])
})

test('held messages and a rename go in the order they were asked for; a newer rename moves behind what was held since', async () => {
  sent.length = 0
  held.hold('r3', 'first message', 'c1')
  held.holdRename('r3', 'Old name')
  held.hold('r3', 'second message', 'c2')
  held.holdRename('r3', 'New name')
  assert.deepEqual(held.heldView('r3').held?.map((h) => h.content), ['first message', 'second message'], 'parked shows only the messages')
  ready.set('r3', 'ready')
  await held.drain('r3', () => later())
  assert.deepEqual(sent.map((s) => s.prompt), ['first message', 'second message', '/rename New name'])

  sent.length = 0
  held.holdRename('r3b', 'Before the message')
  held.hold('r3b', 'after the rename', 'c3')
  ready.set('r3b', 'ready')
  await held.drain('r3b', () => later())
  assert.deepEqual(sent.map((s) => s.prompt), ['/rename Before the message', 'after the rename'])
})

test('a rename the box doesn’t take stays first in line, and nothing behind it slips ahead', async () => {
  sent.length = 0
  ready.set('r4', 'ready')
  fail.set('r4', ['permit_open'])
  held.holdRename('r4', 'Later')
  held.hold('r4', 'behind it', null)
  const t = later()
  await held.drain('r4', () => t)
  assert.equal(sent.length, 0)
  assert.equal(held.pendingName('r4'), 'Later')
  await held.drain('r4', () => later())
  assert.deepEqual(sent.map((s) => s.prompt), ['/rename Later', 'behind it'])
})

test('the session ends first: the rename is dropped after the grace, with a notice that gives no text back', () => {
  unsent.length = 0
  ready.set('r5', 'ended')
  held.hold('r5', 'a message', 'c5')
  held.holdRename('r5', 'Never given')
  const t0 = Date.now()
  held.tick(t0)
  held.tick(t0 + held.HELD_ENDED_MS)
  assert.equal(held.pendingName('r5'), null)
  assert.deepEqual(held.heldOf('r5'), [])
  const forMessages = unsent.find((x) => x.u.prompts.length > 0)
  assert.deepEqual(forMessages?.u.prompts.map((p: any) => p.text), ['a message'], 'the message comes back to the phone')
  const forName = unsent.find((x) => x.u.prompts.length === 0)
  assert.equal(forName?.u.reason, 'dropped')
  assert.match(forName?.u.text, /Never given/)
  assert.doesNotMatch(JSON.stringify(unsent), /\/rename/, 'no "/rename" ever goes back into a message box')
})

test('typed but Enter didn’t send it: it leaves the line with a notice that gives no text back', async () => {
  unsent.length = 0
  ready.set('r6', 'ready')
  fail.set('r6', ['undelivered'])
  held.holdRename('r6', 'Stuck')
  await held.drain('r6', () => later())
  assert.equal(held.pendingName('r6'), null)
  assert.equal(unsent[0]?.u.reason, 'returned')
  assert.deepEqual(unsent[0]?.u.prompts, [])
  assert.match(unsent[0]?.u.text, /Stuck/)
})

test('a rename the session already took (typed at once later) forgets the pending one', () => {
  held.holdRename('r7', 'Stale')
  held.forgetRename('r7')
  assert.equal(held.pendingName('r7'), null)
  assert.deepEqual(held.heldOf('r7'), [])
})

test('a pending rename can’t be edited as a held message', () => {
  held.holdRename('r8', 'Fixed')
  const e = held.heldOf('r8')[0]!
  assert.equal(held.editHeld('r8', e.id, 'something else'), 'gone')
  assert.equal(held.setHeldEditing('r8', e.id, true), 'gone')
  assert.equal(held.pendingName('r8'), 'Fixed')
  held.forgetRename('r8')
})

test('a pending rename is kept in held.json, as held prompts are, and read back by a daemon started again', async () => {
  held.holdRename('r9', 'Survives')
  const file = join(process.env.HYPERNOVA_SUPPORT!, 'held.json')
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).r9[0].rename, 'Survives')
  const again = (await import(`../src/held.ts?${'restart'}`)) as typeof held
  assert.equal(again.pendingName('r9'), 'Survives')
  assert.deepEqual(again.heldView('r9'), {})
})
