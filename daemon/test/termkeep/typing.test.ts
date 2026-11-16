import { scratch } from './env.ts'
import { describe, test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { agentConfigDir } from '../../src/termkeep/host.ts'
import { launch, agentSpec, Client, sleep, until, waitGone, tmpFile, events, wrapper } from './helpers.ts'

async function boxKeeper(opts: object = {}, over: object = {}) {
  const ev = tmpFile('ev')
  const k = await launch(agentSpec('box', { events: ev, ...opts }, over))
  const c = await Client.open(k.id, { role: 'phone', cols: 100, rows: 30, snapshot: true })
  await until(async () => /shift\+tab to cycle/.test(await c.screen()), 5000, 'the box drawn')
  const stop = async () => {
    c.send({ t: 'kill' })
    await waitGone(k.pid)
  }
  return { k, c, ev, stop, evs: () => events(ev) }
}

const paste = (c: Client, text: string, extra: object = {}) => c.request({ t: 'paste', text, ...extra }, 'pasted', 30000)

describe('typing', { concurrency: true }, () => {
  test('paste into an empty box presses Enter once it shows', async () => {
    const { c, evs, stop } = await boxKeeper()
    const r = await paste(c, 'hello world', { id: 7 })
    assert.deepEqual(r, { t: 'pasted', id: 7, ok: true, queued: false })
    assert.deepEqual(evs().filter(e => !e.key), [{ paste: 'hello world' }, { enter: 'hello world' }])
    c.send({ t: 'paste', text: 'x' })
    const r3 = await c.next('pasted', m => m.id === null)
    assert.equal(r3.ok, true)
    await stop()
  })

  test('no_input with no box', async () => {
    const ev = tmpFile('ev')
    const k = await launch(agentSpec('box', { events: ev, nobox: true }))
    const c = await Client.open(k.id, { role: 'phone', cols: 100, rows: 30, snapshot: true })
    await c.output('Pick something')
    const r = await paste(c, 'hi')
    assert.equal(r.ok, false)
    assert.equal(r.reason, 'no_input')
    const u = await c.request({ t: 'unqueue' }, 'pasted')
    assert.equal(u.reason, 'no_input')
    const m = await c.request({ t: 'mode', mode: 'plan' }, 'moded')
    assert.deepEqual({ ok: m.ok, reason: m.reason }, { ok: false, reason: 'no_input' })
    assert.deepEqual(events(ev), [])
    c.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('busy_input with leftover text, then replace', async () => {
    const { c, evs, stop } = await boxKeeper()
    c.bytes('somebody typed this')
    await until(async () => (await c.screen()).includes('❯ somebody typed this'))
    const r = await paste(c, 'mine')
    assert.deepEqual({ ok: r.ok, reason: r.reason, text: r.text }, { ok: false, reason: 'busy_input', text: 'somebody typed this' })
    assert.ok(!evs().some(e => e.paste))
    const r2 = await paste(c, 'mine', { replace: true })
    assert.equal(r2.ok, true)
    const e = evs()
    const cc = e.findIndex(x => x.key === 'ctrl-c')
    assert.ok(cc >= 0)
    assert.ok(e.findIndex(x => x.paste === 'mine') > cc)
    assert.ok(e.some(x => x.enter === 'mine'))
    await stop()
  })

  test('busy_input text is cut at 500 characters', async () => {
    const { c, stop } = await boxKeeper({ text: 'z'.repeat(700) })
    const r = await paste(c, 'mine')
    assert.equal(r.reason, 'busy_input')
    assert.equal(r.text.replace(/\s/g, ''), 'z'.repeat(r.text.replace(/\s/g, '').length))
    assert.equal(r.text.length, 500)
    await stop()
  })

  test('not_sent, then the own leftover is cleared', async () => {
    const { c, evs, stop } = await boxKeeper()
    c.bytes('\x05') // the stand-in now ignores Enter
    await sleep(100)
    const r = await paste(c, 'first prompt')
    assert.deepEqual({ ok: r.ok, reason: r.reason }, { ok: false, reason: 'not_sent' })
    c.bytes('\x05')
    const r2 = await paste(c, 'second prompt')
    assert.equal(r2.ok, true, JSON.stringify(r2))
    const e = evs()
    assert.ok(e.some(x => x.key === 'ctrl-c'))
    assert.ok(e.some(x => x.enter === 'second prompt'))
    await stop()
  })

  test('a folded leftover of our own long paste is cleared', async () => {
    const { c, evs, stop } = await boxKeeper({ fold: 100, ignoreEnter: true })
    const long = 'word '.repeat(60)
    const r = await paste(c, long)
    assert.equal(r.reason, 'not_sent')
    assert.match(await c.screen(), /❯ \[Pasted text #1 \+1 lines\]/)
    c.bytes('\x05')
    const r2 = await paste(c, 'short one')
    assert.equal(r2.ok, true, JSON.stringify(r2))
    assert.ok(evs().some(x => x.key === 'ctrl-c'))
    await stop()
  })

  test('someone else\'s fold is not cleared', async () => {
    const { c, stop } = await boxKeeper({ text: '[Pasted text #4 +12 lines]' })
    const r = await paste(c, 'short')
    assert.equal(r.reason, 'busy_input')
    assert.equal(r.text, '[Pasted text #4 +12 lines]')
    await stop()
  })

  test('not_seen when the text never shows', async () => {
    const { c, evs, stop } = await boxKeeper({ noEcho: true })
    const r = await paste(c, 'invisible')
    assert.deepEqual({ ok: r.ok, reason: r.reason }, { ok: false, reason: 'not_seen' })
    assert.ok(!evs().some(e => 'enter' in e))
    await stop()
  })

  test('queued when the box looks busy, or the registry says busy', async () => {
    const { c, evs, stop } = await boxKeeper({ busy: true })
    const r = await paste(c, 'later please')
    assert.deepEqual({ ok: r.ok, queued: r.queued }, { ok: true, queued: true })
    assert.ok(evs().some(e => e.enter === 'later please'))
    c.bytes('\x02') // not busy on screen any more
    await sleep(200)
    const pid = c.lastState().childPid
    const reg = path.join(agentConfigDir, 'sessions', `${pid}.json`)
    fs.writeFileSync(reg, JSON.stringify({ status: 'busy' }))
    const r2 = await paste(c, 'registry busy')
    assert.equal(r2.queued, true)
    fs.writeFileSync(reg, JSON.stringify({ status: 'idle' }))
    const r3 = await paste(c, 'idle now')
    assert.equal(r3.queued, false)
    await stop()
  })

  test('a long slash command is pasted in two pieces', async () => {
    const { c, evs, stop } = await boxKeeper()
    const rest = 'please review '.repeat(20).trim()
    const r = await paste(c, `/review ${rest}`)
    assert.equal(r.ok, true, JSON.stringify(r))
    assert.deepEqual(evs().filter(e => e.paste !== undefined).map(e => e.paste), ['/review ', rest])
    const r2 = await paste(c, '/short one')
    assert.equal(r2.ok, true)
    assert.deepEqual(evs().filter(e => e.paste !== undefined).map(e => e.paste).slice(2), ['/short one'])
    await stop()
  })

  test('an @-mention at the end gets a space; bracketed paste markers stripped; CRs normalized', async () => {
    const { c, evs, stop } = await boxKeeper()
    assert.equal((await paste(c, 'look at @src/a.ts')).ok, true)
    assert.equal((await paste(c, '@x')).ok, true)
    assert.equal((await paste(c, 'mail me at a@b')).ok, true)
    assert.equal((await paste(c, 'a\x1b[200~b\x1b[201~c\r\nd\re')).ok, true)
    assert.deepEqual(evs().filter(e => e.paste !== undefined).map(e => e.paste), ['look at @src/a.ts ', '@x ', 'mail me at a@b', 'abc\nd\ne'])
    await stop()
  })

  test('change 2: a quoted @-mention at the end gets a space too', async () => {
    const { c, evs, stop } = await boxKeeper()
    const cases: [string, string][] = [
      ['@"/srv/docs/my notes.md"', '@"/srv/docs/my notes.md" '],
      ['@"/srv/one.md" @"/srv/two words.md"', '@"/srv/one.md" @"/srv/two words.md" '],
      ['read @"/srv/x y/z.md"', 'read @"/srv/x y/z.md" '],
      ['@"/srv/p q.md"\n\nwhat is this', '@"/srv/p q.md"\n\nwhat is this'],
      ['quote @"a b" back', 'quote @"a b" back'],
      ['say @"open but never closed', 'say @"open but never closed'],
      ['x@"/srv/a b.md"', 'x@"/srv/a b.md"'],
    ]
    for (const [text] of cases) assert.equal((await paste(c, text)).ok, true, text)
    const e = evs()
    assert.deepEqual(e.filter(x => x.paste !== undefined).map(x => x.paste), cases.map(([, typed]) => typed))
    assert.deepEqual(e.filter(x => x.enter !== undefined).map(x => x.enter), cases.map(([, typed]) => typed))
    await stop()
  })

  test('without bracketed paste, newlines are typed as spaces', async () => {
    const { c, evs, stop } = await boxKeeper({ bracketed: false })
    const r = await paste(c, 'one\ntwo')
    assert.equal(r.ok, true, JSON.stringify(r))
    assert.ok(!evs().some(e => e.paste !== undefined))
    assert.ok(evs().some(e => e.enter === 'one two'))
    await stop()
  })

  test('two pastes sent together type one after the other', async () => {
    const { c, evs, stop } = await boxKeeper({ drawDelay: 150 })
    c.send({ t: 'paste', text: 'first of two', id: 'a' })
    c.send({ t: 'paste', text: 'second of two', id: 'b' })
    const a = await c.next('pasted', m => m.id === 'a', 20000)
    const b = await c.next('pasted', m => m.id === 'b', 20000)
    assert.equal(a.ok, true)
    assert.equal(b.ok, true)
    const order = evs().filter(e => e.paste || e.enter).map(e => e.paste ? `p:${e.paste}` : `e:${e.enter}`)
    assert.deepEqual(order, ['p:first of two', 'e:first of two', 'p:second of two', 'e:second of two'])
    await stop()
  })

  test('unqueue takes the queue back and clears it; refuses with text in the box', async () => {
    const { c, evs, stop } = await boxKeeper({ queue: ['queued one', 'queued two'] })
    const r = await c.request({ t: 'unqueue', id: 3 }, 'pasted')
    assert.deepEqual(r, { t: 'pasted', id: 3, ok: true })
    const keys = evs().map(e => e.key)
    assert.equal(keys[0], 'up')
    assert.equal(keys.filter(k => k === 'ctrl-u').length, 2)
    c.bytes('typed')
    await until(async () => (await c.screen()).includes('❯ typed'))
    const r2 = await c.request({ t: 'unqueue' }, 'pasted')
    assert.deepEqual({ ok: r2.ok, reason: r2.reason, text: r2.text }, { ok: false, reason: 'busy_input', text: 'typed' })
    await stop()
  })

  test('unqueue with nothing queued leaves an empty box', async () => {
    const { c, evs, stop } = await boxKeeper()
    const r = await c.request({ t: 'unqueue' }, 'pasted')
    assert.equal(r.ok, true)
    assert.deepEqual(evs().map(e => e.key), ['up'])
    await stop()
  })

  test('mode cycles to a target; unavailable restores the start', async () => {
    const { c, evs, stop } = await boxKeeper()
    const r = await c.request({ t: 'mode', mode: 'plan', id: 1 }, 'moded')
    assert.deepEqual(r, { t: 'moded', id: 1, ok: true, mode: 'plan' })
    assert.equal(evs().filter(e => e.key === 'shifttab').length, 2)
    assert.match(await c.screen(), /plan mode on/)
    const r2 = await c.request({ t: 'mode', mode: 'bypassPermissions', id: 2 }, 'moded')
    assert.deepEqual(r2, { t: 'moded', id: 2, ok: false, reason: 'unavailable', mode: 'plan' })
    assert.match(await c.screen(), /plan mode on/)
    const r3 = await c.request({ t: 'mode', mode: 'default', id: 3 }, 'moded')
    assert.deepEqual(r3, { t: 'moded', id: 3, ok: true, mode: 'default' })
    await stop()
  })

  test('not_started once the agent has ended', async () => {
    const ev = tmpFile('ev')
    const k = await launch(agentSpec('echo', { events: ev }))
    const ctl = await Client.open(k.id, { role: 'control' })
    const p = await Client.open(k.id, { role: 'phone', cols: 80, rows: 24 })
    ctl.send({ t: 'paste', text: 'x', id: 'late' })
    p.bytes('EXIT0')
    const r = await ctl.next('pasted', m => m.id === 'late', 10000)
    assert.equal(r.ok, false)
    assert.ok(['not_started', 'no_input'].includes(r.reason))
    await waitGone(k.pid)
  })
})

describe('trust prompt', { concurrency: true }, () => {
  async function trust(opts: object, autoTrust = true, name = 'claude', over: object = {}) {
    const ev = tmpFile('ev')
    const file = wrapper(name, 'trust', { events: ev, ...opts })
    const k = await launch(agentSpec('trust', {}, { file, args: [], autoTrust, ...over }))
    const c = await Client.open(k.id, { role: 'control' })
    return { k, c, evs: () => events(ev) }
  }

  test('accepted with the cursor on it', async () => {
    const { k, c, evs } = await trust({})
    await until(() => evs().some(e => e.enter), 5000)
    assert.deepEqual(evs(), [{ enter: '1. Yes, I trust this folder' }])
    c.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('accepted without a number before the wording', async () => {
    const { k, c, evs } = await trust({ plain: true })
    await until(() => evs().some(e => e.enter), 5000)
    assert.deepEqual(evs(), [{ enter: 'Yes, I trust this folder' }])
    c.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('moves the cursor down to it first', async () => {
    const { k, c, evs } = await trust({ cursor: 1 })
    await until(() => evs().some(e => e.enter), 6000)
    assert.deepEqual(evs(), [{ key: 'down' }, { enter: '1. Yes, I trust this folder' }])
    c.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('never presses Enter when the cursor cannot get there', async () => {
    const { k, c, evs } = await trust({ cursor: 1, stuck: true })
    await until(() => evs().filter(e => e.key === 'down').length === 6, 6000)
    await sleep(600)
    assert.ok(!evs().some(e => e.enter))
    c.send({ t: 'kill' })
    await waitGone(k.pid)
  })

  test('not with other wording, not without autoTrust, not for another program', async () => {
    const a = await trust({ wording: 'Yes, proceed' })
    const b = await trust({}, false)
    const d = await trust({}, true, 'notclaude')
    await sleep(2500)
    for (const x of [a, b, d]) {
      assert.deepEqual(x.evs(), [])
      x.c.send({ t: 'kill' })
      await waitGone(x.k.pid)
    }
  })

  test('Codex trust prompt', async () => {
    const fake = path.join(scratch, 'no-codex.sock')
    const { k, c, evs } = await trust({ codex: true }, true, 'codex', { agent: 'codex', codexSocket: fake })
    await until(() => evs().some(e => e.enter), 5000)
    assert.deepEqual(evs(), [{ enter: '1. Trust and continue' }])
    c.send({ t: 'kill' })
    await waitGone(k.pid)
  })
})
