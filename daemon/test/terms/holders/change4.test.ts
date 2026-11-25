// Change 4: the rest of the keys a phone's terminal gets, under the wire's new names.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { setup, makeHost, fakeHolder, until, FakePhone } from './helpers.ts'

const { dirs, wire, mod } = await setup('change4')
after(() => { fs.rmSync(dirs.root, { recursive: true, force: true }) })

const ESC = '\x1b'
const texts = (p: FakePhone) => p.sent.filter(s => !s.binary).map(s => JSON.parse(String(s.data)))

test('change 4: a holder\'s state, snapshot, exit and moved reach the phone with the batch wire-last keys renamed, tty and fallback kept', async t => {
  const h = makeHost(dirs)
  const holders = mod.openHolders(h.host as any)
  const f = await fakeHolder(wire, {
    hello: { id: 'abcdef0123', caps: [], cols: 80, rows: 24, title: 'T', childPid: 77, tty: 1, phone: 0, started: false, sessionId: 'cx-0' },
  })
  t.after(() => f.stop())
  const phone = new FakePhone()
  holders.relayPhone(f.id, phone, 80, 24)
  assert.ok(await until(() => phone.sent.length >= 1))
  // The holder's own socket keeps its names.
  assert.deepEqual(f.frames[0].json, { t: 'hello', v: 1, role: 'phone', cols: 80, rows: 24, snapshot: true })
  assert.deepEqual(texts(phone)[0], {
    topic: 'tty.opened', v: 1, id: 'abcdef0123', caps: [], width: 80, height: 24, heading: 'T',
    programPid: 77, tty: 1, handsetCols: 0, isRunning: false, chatRef: 'cx-0',
  })

  const n = phone.sent.length
  f.say({ t: 'state', cols: 90, rows: 30, title: 'x', childPid: 4321, tty: 2, phone: 1, started: true, sessionId: 'cx-1' })
  f.say({ t: 'snapshot', data: `${ESC}[2J READY` })
  f.say({ t: 'moved', to: null, text: 'gone to the Mac' })
  f.say({ t: 'exit', code: 0, signal: 15, note: 'ended by signal', fallback: true, text: 'last screen' })
  // Tags the relay doesn't rename, and no tag: passed as before.
  f.say({ t: 'pasted', id: 'r1', ok: true, text: 'kept', started: true })
  f.say({ data: 'untagged', to: 'x', sessionId: 's' })
  assert.ok(await until(() => phone.sent.length === n + 6))
  const got = phone.sent.slice(n).map(s => JSON.parse(String(s.data)))

  assert.deepEqual(got[0], { topic: 'tty.status', width: 90, height: 30, heading: 'x', programPid: 4321, tty: 2, handsetCols: 1, isRunning: true, chatRef: 'cx-1' })
  assert.deepEqual(Object.keys(got[0]), ['topic', 'width', 'height', 'heading', 'programPid', 'tty', 'handsetCols', 'isRunning', 'chatRef'])
  assert.deepEqual(got[1], { topic: 'tty.screen', contents: `${ESC}[2J READY` })
  assert.deepEqual(got[2], { topic: 'tty.relocated', toward: null, content: 'gone to the Mac' })
  assert.deepEqual(Object.keys(got[2]), ['topic', 'toward', 'content'])
  assert.deepEqual(got[3], { topic: 'tty.closed', exitStatus: 0, stoppedBy: 15, remark: 'ended by signal', fallback: true, content: 'last screen' })
  assert.deepEqual(Object.keys(got[3]), ['topic', 'exitStatus', 'stoppedBy', 'remark', 'fallback', 'content'])
  assert.deepEqual(got[4], { topic: 'pasted', id: 'r1', ok: true, text: 'kept', started: true })
  assert.deepEqual(got[5], { data: 'untagged', to: 'x', sessionId: 's' })

  // No old name of these keys reaches the phone on a renamed tag.
  for (const m of got.slice(0, 4)) {
    for (const k of ['childPid', 'started', 'data', 'signal', 'note', 'text', 'to', 'sessionId']) assert.equal(k in m, false, `${m.topic} ${k}`)
  }
  phone.close()
})
