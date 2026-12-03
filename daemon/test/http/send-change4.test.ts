/** Change 4: the rest of the wire's names (batch T2) in the sending routes' bodies and refusals. */
import { describe, test, beforeEach, afterEach } from 'node:test'
import assert from 'node:assert/strict'
import { join } from 'node:path'
import { openSending, type Sending, type KeysSent } from '../../src/http/send.ts'
import { makeStand, noSleep, type Stand } from './send-host.ts'
import { openDoor, type Door } from './send-http.ts'

let st: Stand
let sx: Sending
let door: Door
beforeEach(async () => { st = makeStand(); sx = openSending(st.host, noSleep); door = await openDoor(sx.routes) })
afterEach(async () => { await door.close(); st.cleanup() })

describe('change 4: the say body', () => {
  test('change 4: {content, sendRef, park} reaches the terminal with the words and the reference', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const r = await door.send('POST', '/api/chats/s1/say', { content: 'hi', sendRef: 'ref-1', park: true })
    assert.equal(r.status, 200)
    assert.deepEqual(r.body, { chat: st.host.sessionView('s1'), addedToUpcoming: false })
    assert.deepEqual(st.called('typeInto'), [['t1', 'hi', false, 'ref-1']])
    // The reference is the send's: the same one again is one send.
    await door.send('POST', '/api/chats/s1/say', { content: 'hi', sendRef: 'ref-1', park: true })
    assert.equal(st.called('typeInto').length, 1)
  })
  test('change 4: park with sendRef holds it under that reference while Claude waits', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
    const r = await door.send('POST', '/api/chats/s1/say', { content: 'hi', sendRef: 'ref-1', park: true })
    assert.equal(r.body.wasParked, true)
    assert.deepEqual(st.called('hold'), [['s1', 'hi', 'ref-1']])
  })
  test('change 4: uploads go with the words, and overwrite replaces', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const f = st.attachment('a.txt')
    const r = await door.send('POST', '/api/chats/s1/say', { content: 'hi', uploads: [f], overwrite: true })
    assert.equal(r.status, 200)
    assert.deepEqual(st.called('typeInto'), [['t1', `hi\n[files: ${f}]`, true, undefined]])
  })
  test('change 4: uploads alone are something to send; uploads are checked', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const f = st.attachment('b.txt')
    assert.equal((await door.send('POST', '/api/chats/s1/say', { uploads: [f] })).status, 200)
    assert.deepEqual(await door.send('POST', '/api/chats/s1/say', { content: 'x', uploads: ['/etc/passwd'] }),
      { status: 410, body: { refusal: { cause: 'upload_missing', sentence: 'An attached file is no longer on the Mac. Attach it again.' } } })
    assert.deepEqual(sx.attachedFiles({ uploads: [f] }), [f])
  })
  test('change 4: a body with only the old `text` is refused as empty', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    assert.deepEqual(await door.send('POST', '/api/chats/s1/say', { text: 'hi' }),
      { status: 400, body: { refusal: { cause: 'nothing_given', sentence: 'Write something first.' } } })
    assert.equal(st.called('typeInto').length, 0)
  })
  test('change 4: the old `clientId` and `attachments` are no longer read', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const f = st.attachment('c.txt')
    await door.send('POST', '/api/chats/s1/say', { content: 'hi', clientId: 'old-1', attachments: [f] })
    await door.send('POST', '/api/chats/s1/say', { content: 'hi', clientId: 'old-1', attachments: [f] })
    assert.deepEqual(st.called('typeInto'), [['t1', 'hi', false, undefined], ['t1', 'hi', false, undefined]])
    assert.deepEqual(await door.send('POST', '/api/chats/s1/say', { attachments: [f] }),
      { status: 400, body: { refusal: { cause: 'nothing_given', sentence: 'Write something first.' } } })
  })
})

describe('change 4: the proceed body', () => {
  test('change 4: {cause: "cap_hit"} carries on with the limit’s own words', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const r = await door.send('POST', '/api/chats/s1/proceed', { cause: 'cap_hit' })
    assert.equal(r.status, 200)
    assert.deepEqual(st.called('typeContinue'), [['continue please']])
    assert.deepEqual(st.called('typeInto'), [['t1', 'continue please', false, undefined]])
  })
  test('change 4: {cause: "limit"} is a plain Continue', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    const r = await door.send('POST', '/api/chats/s1/proceed', { cause: 'limit' })
    assert.equal(r.status, 200)
    assert.equal(st.called('typeContinue').length, 0)
    assert.deepEqual(st.called('typeInto'), [['t1', "I'm back. Please continue where you left off.", false, undefined]])
  })
  test('change 4: cap_hit on Codex is refused; limit on Codex is a plain Continue', async () => {
    st.addSession({ ref: 'cx' }); st.codex.add('cx')
    assert.deepEqual(await door.send('POST', '/api/chats/cx/proceed', { cause: 'cap_hit' }),
      { status: 409, body: { refusal: { cause: 'engine_cannot', sentence: 'Codex sessions can’t do this.' } } })
    assert.equal((await door.send('POST', '/api/chats/cx/proceed', { cause: 'limit' })).status, 200)
    assert.deepEqual(st.called('promptCodex').map(c => c[1]), ["I'm back. Please continue where you left off."])
  })
})

describe('change 4: a new project', () => {
  test('change 4: {prompt, createWorkspace: {handle, isRepo}} makes the project', async () => {
    const r = await door.send('POST', '/api/chats', { prompt: 'x', createWorkspace: { handle: 'fresh', isRepo: true } })
    assert.equal(r.status, 200)
    assert.deepEqual(st.called('createProject'), [['fresh', true]])
    assert.equal((st.called('createSharedTerminal')[0]![0] as any).cwd, join(st.projects, 'fresh'))
  })
  test('change 4: the old `name` is no longer read', async () => {
    const r = await door.send('POST', '/api/chats', { prompt: 'x', createWorkspace: { name: 'fresh', isRepo: true } })
    assert.deepEqual(r, { status: 400, body: { refusal: { cause: 'workspace_not_given', sentence: 'Pick a project for the session.' } } })
    assert.equal(st.called('createProject').length, 0)
  })
})

describe('change 4: refusals’ fields', () => {
  test('change 4: the unsent_text refusal carries unsentText, not pending', async () => {
    st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
    st.host.typeInto = async () => ({ ok: false, reason: 'busy_input', text: 'half typed' })
    const r = await door.send('POST', '/api/chats/s1/say', { content: 'hi' })
    assert.deepEqual(r, { status: 409, body: { refusal: { cause: 'unsent_text', sentence: 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.', unsentText: 'half typed' } } })
    assert.equal('pending' in r.body.refusal, false)
  })

  const typingCases: { typed: KeysSent; obstacle: string; words: string; more: Record<string, unknown> }[] = [
    { typed: { ok: false, reason: 'no_input' }, obstacle: 'dialog_open', words: 'Claude is showing something in the terminal (a question or a menu). Answer it first, then change the KIND.', more: {} },
    { typed: { ok: false, reason: 'busy_input', text: 'left here' }, obstacle: 'unsent_text', words: 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.', more: { unsentText: 'left here' } },
    { typed: { ok: false, reason: 'busy_input' }, obstacle: 'unsent_text', words: 'There’s unsent text in this session’s terminal on the Mac. Send or clear it there first.', more: {} },
    { typed: { ok: false, reason: 'not_started' }, obstacle: 'still_launching', words: 'The session is still starting. Try again in a moment.', more: {} },
    { typed: { ok: false, reason: 'not_sent' }, obstacle: 'tty_occupied', words: 'The terminal didn’t answer. Try again in a moment.', more: {} },
  ]
  for (const kind of ['model', 'effort'] as const) {
    const path = kind === 'model' ? 'llm' : 'depth'
    const body = kind === 'model' ? { llm: 'opus' } : { depth: 'high' }
    for (const c of typingCases) {
      test(`change 4: ${kind}: typing ${c.typed.reason}${c.typed.text ? ' with text' : ''} → occupied with obstacle ${c.obstacle}`, async () => {
        st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
        st.host.typeAsking = async () => ({ typed: c.typed, asked: null })
        const r = await door.send('POST', `/api/chats/s1/${path}`, body)
        assert.deepEqual(r, { status: 409, body: { refusal: { cause: 'occupied', sentence: c.words.replace('KIND', kind), obstacle: c.obstacle, ...c.more } } })
        assert.equal('reason' in r.body.refusal, false); assert.equal('pending' in r.body.refusal, false)
      })
    }
    test(`change 4: ${kind}: a drifted terminal and a job that didn’t open → obstacle tty_occupied`, async () => {
      st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.drifted.add('t1')
      let r = await door.send('POST', `/api/chats/s1/${path}`, body)
      assert.deepEqual(r.body, { refusal: { cause: 'occupied', sentence: 'The terminal shows another session. Try again in a moment.', obstacle: 'tty_occupied' } })
      st.terms.delete('s1'); st.flags.agentsOn = true; st.jobs.set('s1', 'j1')
      st.host.attachAgentsTerm = async () => null
      r = await door.send('POST', `/api/chats/s1/${path}`, body)
      assert.deepEqual(r.body, { refusal: { cause: 'occupied', sentence: 'The background session didn’t open. Try again in a moment.', obstacle: 'tty_occupied' } })
    })
    test(`change 4: ${kind}: Claude Code’s question → obstacle dialog_open, then tty_occupied (twice)`, async () => {
      st.addSession({ ref: 's1' }); st.terms.set('s1', 't1')
      const about = kind === 'model' ? 'switching models' : 'changing the effort level'
      const ask = (at: object) => { st.host.typeAsking = async () => ({ typed: { ok: true }, asked: { title: 'T?', warning: [] }, ...at }) }
      ask({ stuck: true, answered: null })
      let r = await door.send('POST', `/api/chats/s1/${path}`, body)
      assert.deepEqual(r.body, { refusal: { cause: 'occupied', sentence: `Claude Code’s question about ${about} didn’t close. Answer it in the terminal.`, obstacle: 'dialog_open' } })
      ask({ answered: null })
      r = await door.send('POST', `/api/chats/s1/${path}`, body)
      assert.deepEqual(r.body, { refusal: { cause: 'occupied', sentence: `Claude Code’s question about ${about} was answered in the terminal first. The ${kind} shows what it did in a moment.`, obstacle: 'tty_occupied' } })
      ask({ answered: 'no' })
      r = await door.send('POST', `/api/chats/s1/${path}`, { ...body, okToSwitch: true })
      assert.deepEqual(r.body, { refusal: { cause: 'occupied', sentence: `Claude Code’s question about ${about} didn’t take Yes, so the ${kind} stays as it was. Try again in a moment.`, obstacle: 'tty_occupied' } })
    })
    test(`change 4: ${kind}: an approval pending → obstacle permit_open (moved by change 5)`, async () => {
      st.addSession({ ref: 's1' }); st.terms.set('s1', 't1'); st.pending.add('s1')
      const r = await door.send('POST', `/api/chats/s1/${path}`, body)
      assert.deepEqual(r.body, { refusal: { cause: 'occupied', sentence: `Claude is waiting for your answer. Answer it first, then change the ${kind}.`, obstacle: 'permit_open' } })
    })
  }
})
