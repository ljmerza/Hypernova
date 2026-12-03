// Typing: paste, unqueue and mode against the boxer stand-in. Each test has its own holder; they run side by side.
import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { describe, test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { launch, stop, Conn, agent, agentEnvFor, root, agentDir, until, type Holder, type Msg } from './helpers.ts'

type Happening = { k: string; data?: string; text?: string; busy?: boolean }

class Boxer {
  h!: Holder
  ctl!: Conn
  logFile = ''
  acks = 0
  ids = 0

  static async start(over: Record<string, unknown> = {}, args: string[] = []): Promise<Boxer> {
    const b = new Boxer()
    b.logFile = path.join(root, `boxer-${Math.random().toString(36).slice(2)}.jsonl`)
    b.h = await launch({ file: agent('boxer'), args, env: agentEnvFor({ BOXER_LOG: b.logFile }), cols: 120, rows: 40, ...over })
    b.ctl = await Conn.hello(b.h.id, 'control')
    await b.ctl.waitScreen(t => t.includes('ack:0 '))
    return b
  }

  /** Steers the stand-in and waits until it took it in. */
  async cmd(o: Record<string, unknown>): Promise<void> {
    const n = ++this.acks
    this.ctl.send({ t: 'keys', data: `\x1b]777;${JSON.stringify(o)}\x07` })
    await this.ctl.waitScreen(t => t.includes(`ack:${n} `), 10000, `ack ${n}`)
  }

  /**
   * Waits until the stand-in has read everything written to it so far: a no-op command goes behind it, and the stand-in
   * reads its input in order. Then its log holds every key the holder pressed before, even on a busy machine.
   */
  async settled(): Promise<void> {
    await this.cmd({})
  }

  events(): Happening[] {
    try {
      return fs.readFileSync(this.logFile, 'utf8').split('\n').filter(Boolean).map(l => JSON.parse(l))
    } catch {
      return []
    }
  }
  sent(): string[] {
    return this.events().filter(e => e.k === 'sent').map(e => e.text as string)
  }
  pastes(): string[] {
    return this.events().filter(e => e.k === 'paste').map(e => e.data as string)
  }
  count(k: string): number {
    return this.events().filter(e => e.k === k).length
  }
  mark(): number {
    return this.events().length
  }
  since(n: number): Happening[] {
    return this.events().slice(n)
  }

  ask(msg: Record<string, unknown>, answer: string): Promise<Msg> {
    const id = `q${++this.ids}`
    this.ctl.send({ ...msg, id })
    return this.ctl.waitMsg(m => m.t === answer && m.id === id, 30_000, `${answer} ${id}`)
  }
  paste(text: unknown, extra: Record<string, unknown> = {}): Promise<Msg> {
    return this.ask({ t: 'paste', text, ...extra }, 'pasted')
  }
  unqueue(): Promise<Msg> {
    return this.ask({ t: 'unqueue' }, 'pasted')
  }
  mode(mode: unknown): Promise<Msg> {
    return this.ask({ t: 'mode', mode }, 'moded')
  }
  async boxText(): Promise<string> {
    const s = (await this.ctl.screen()).text as string
    const m = /❯ (.*)/.exec(s)
    return m ? m[1] : ''
  }
  async stop(): Promise<void> {
    await stop(this.h)
  }
}

const strip = (m: Msg): Msg => {
  const { t: _t, id: _id, ...rest } = m
  return rest
}

describe('typing', { concurrency: true }, () => {
  test('paste: typed, seen, sent; answers carry the id (or null)', async () => {
    const b = await Boxer.start()
    try {
      const a = await b.paste('hello there')
      assert.deepEqual(a, { t: 'pasted', id: a.id, ok: true, queued: false })
      assert.deepEqual(b.sent(), ['hello there'])
      assert.deepEqual(b.pastes(), ['hello there'])
      assert.ok(b.events().some(e => e.k === 'input' && e.data!.includes('\x1b[200~hello there\x1b[201~')))
      // No id: the answer's id is null. Non-string text is made a string; missing is empty.
      b.ctl.send({ t: 'paste', text: 12345 })
      const n = await b.ctl.waitMsg(m => m.t === 'pasted' && m.id === null)
      assert.equal(n.ok, true)
      assert.deepEqual(b.sent(), ['hello there', '12345'])
      const e = await b.paste(undefined)
      assert.deepEqual(strip(e), { ok: true, queued: false })
      assert.deepEqual(b.sent(), ['hello there', '12345'], 'an empty paste sends nothing')
    } finally {
      await b.stop()
    }
  })

  test('paste: queued from the box and from the registry', async () => {
    const b = await Boxer.start()
    try {
      await b.cmd({ busy: true })
      const a = await b.paste('while busy')
      assert.deepEqual(strip(a), { ok: true, queued: true })
      await b.ctl.waitScreen(t => t.includes('queued:1'))
      await b.cmd({ busy: false })
      // The registry says busy.
      const pid = b.ctl.msgs[0].childPid
      fs.mkdirSync(path.join(agentDir, 'sessions'), { recursive: true })
      const reg = path.join(agentDir, 'sessions', `${pid}.json`)
      fs.writeFileSync(reg, JSON.stringify({ pid, status: 'busy' }))
      const r = await b.paste('registry busy')
      assert.deepEqual(strip(r), { ok: true, queued: true })
      fs.writeFileSync(reg, JSON.stringify({ pid, status: 'idle' }))
      const i = await b.paste('idle now')
      assert.deepEqual(strip(i), { ok: true, queued: false })
      fs.rmSync(reg)
      assert.deepEqual(b.sent(), ['registry busy', 'idle now'])
    } finally {
      await b.stop()
    }
  })

  test('paste: no_input, busy_input (cut at 500), replace', async () => {
    const b = await Boxer.start()
    try {
      await b.cmd({ nobox: true })
      assert.deepEqual(strip(await b.paste('x')), { ok: false, reason: 'no_input' })
      await b.cmd({ nobox: false, set: 'someone typed this' })
      assert.deepEqual(strip(await b.paste('mine')), { ok: false, reason: 'busy_input', text: 'someone typed this' })
      const long = Array.from({ length: 12 }, (_, i) => String(i).padStart(2, '0') + '-'.repeat(47)).join('\n')
      await b.cmd({ set: long })
      const r = await b.paste('mine')
      assert.equal(r.reason, 'busy_input')
      // Rows after the first keep their indent (only the first loses the prompt mark and spaces).
      assert.equal(r.text, long.split('\n').join('\n  ').slice(0, 500))
      assert.equal(r.text.length, 500)
      await b.settled()
      assert.equal(b.count('ctrl-c'), 0, 'not ours: never cleared')
      // replace clears it (one Ctrl+C) and types.
      const m = b.mark()
      const x = await b.paste('replacing', { replace: true })
      assert.deepEqual(strip(x), { ok: true, queued: false })
      await b.settled()
      assert.equal(b.since(m).filter(e => e.k === 'ctrl-c').length, 1)
      assert.deepEqual(b.sent(), ['replacing'])
      // Only replace: true counts.
      await b.cmd({ set: 'other text' })
      assert.equal((await b.paste('no', { replace: 'yes' })).reason, 'busy_input')
    } finally {
      await b.stop()
    }
  })

  test('paste: clearing fails when Ctrl+C does nothing, and is never tried while busy', async () => {
    const b = await Boxer.start()
    try {
      await b.cmd({ set: 'stuck text', sticky: true })
      const m = b.mark()
      const r = await b.paste('new', { replace: true })
      assert.deepEqual(strip(r), { ok: false, reason: 'busy_input', text: 'stuck text' })
      await b.settled()
      assert.equal(b.since(m).filter(e => e.k === 'ctrl-c').length, 1)
      await b.cmd({ sticky: false, busy: true })
      const m2 = b.mark()
      const r2 = await b.paste('new', { replace: true })
      assert.equal(r2.reason, 'busy_input')
      await b.settled()
      assert.equal(b.since(m2).filter(e => e.k === 'ctrl-c').length, 0, 'no Ctrl+C on a working agent')
    } finally {
      await b.stop()
    }
  })

  test('paste: our own leftover equal to the last text typed is cleared', async () => {
    const b = await Boxer.start()
    try {
      await b.cmd({ nosend: true })
      const a = await b.paste('left over')
      assert.deepEqual(strip(a), { ok: false, reason: 'not_sent' })
      await b.cmd({ nosend: false })
      assert.equal(await b.boxText(), 'left over')
      const m = b.mark()
      const c = await b.paste('next one')
      assert.deepEqual(strip(c), { ok: true, queued: false })
      await b.settled()
      assert.equal(b.since(m).filter(e => e.k === 'ctrl-c').length, 1)
      assert.deepEqual(b.sent(), ['next one'])
    } finally {
      await b.stop()
    }
  })

  test('paste: our own folded leftovers (after a /command, and long) are cleared; someone else\'s fold is not', async () => {
    const b = await Boxer.start()
    try {
      await b.cmd({ nosend: true })
      const long = 'x'.repeat(320)
      const a = await b.paste(`/review ${long}`)
      assert.equal(a.reason, 'not_sent')
      assert.equal(await b.boxText(), '/review [Pasted text #1 +0 lines]')
      await b.cmd({ nosend: false })
      const c = await b.paste('after command fold')
      assert.deepEqual(strip(c), { ok: true, queued: false })
      assert.deepEqual(b.sent(), ['after command fold'])

      await b.cmd({ nosend: true })
      assert.equal((await b.paste('y'.repeat(320))).reason, 'not_sent')
      assert.equal(await b.boxText(), '[Pasted text #2 +0 lines]')
      await b.cmd({ nosend: false })
      assert.deepEqual(strip(await b.paste('after plain fold')), { ok: true, queued: false })

      // A fold after a different command, or a fold when what we typed was short: not ours.
      await b.cmd({ nosend: true })
      assert.equal((await b.paste('/review ' + 'q'.repeat(320))).reason, 'not_sent')
      await b.cmd({ nosend: false, set: '/other [Pasted text #7 +2 lines]' })
      const m = b.mark()
      assert.deepEqual(strip(await b.paste('z')), { ok: false, reason: 'busy_input', text: '/other [Pasted text #7 +2 lines]' })
      assert.equal(await b.boxText(), '/other [Pasted text #7 +2 lines]')
      await b.cmd({ set: '' })
      assert.deepEqual(strip(await b.paste('short')), { ok: true, queued: false })
      await b.cmd({ set: '[Pasted text #3 +5 lines]' })
      assert.equal((await b.paste('z')).reason, 'busy_input')
      await b.settled()
      assert.equal(b.since(m).filter(e => e.k === 'ctrl-c').length, 0)
      assert.deepEqual(b.sent(), ['after command fold', 'after plain fold', 'short'])
    } finally {
      await b.stop()
    }
  })

  test('paste: a long /command is typed in two pieces; markers stripped, \\r normalised', async () => {
    const b = await Boxer.start()
    try {
      const rest = 'z'.repeat(250)
      assert.deepEqual(strip(await b.paste(`/review ${rest}`)), { ok: true, queued: false })
      assert.deepEqual(b.pastes(), ['/review ', rest])
      assert.deepEqual(b.sent(), [`/review ${rest}`])
      // With a line break it splits too, and the second piece folds when long.
      assert.deepEqual(strip(await b.paste(`/plan a\nb${'c'.repeat(400)}`)), { ok: true, queued: false })
      assert.deepEqual(b.pastes().slice(2), ['/plan ', `a\nb${'c'.repeat(400)}`])
      // Markers out, \r\n and \r to \n.
      assert.deepEqual(strip(await b.paste('a\x1b[200~b\x1b[201~c\r\nd\re')), { ok: true, queued: false })
      assert.equal(b.pastes().pop(), 'abc\nd\ne')
      assert.equal(b.sent().pop(), 'abc\nd\ne')
    } finally {
      await b.stop()
    }
  })

  test('paste: the second piece waits until the box shows the first', async () => {
    const b = await Boxer.start()
    try {
      // The stand-in shows a long paste raw first and folds it 500 ms later; the command piece comes first.
      await b.cmd({ foldDelay: 500 })
      const rest = 'w'.repeat(350)
      assert.deepEqual(strip(await b.paste(`/go ${rest}`)), { ok: true, queued: false })
      const inputs = b.events().filter(e => e.k === 'input').map(e => e.data!)
      const i1 = inputs.findIndex(d => d.includes('\x1b[200~/go \x1b[201~'))
      const i2 = inputs.findIndex(d => d.includes(`\x1b[200~${rest}\x1b[201~`))
      assert.ok(i1 >= 0 && i2 > i1, 'two separate writes, in order')
      assert.deepEqual(b.sent(), [`/go ${rest}`])
    } finally {
      await b.stop()
    }
  })

  test('paste: every row of the mention table', async () => {
    const b = await Boxer.start()
    try {
      const rows: [string, string][] = [
        ['look at @src/main.rs', 'look at @src/main.rs '],
        ['@"/data/Q3 plan.md"', '@"/data/Q3 plan.md" '],
        ['@"/data/a.md" @"/data/b c.md"', '@"/data/a.md" @"/data/b c.md" '],
        ['compare @"/x y/1.txt"', 'compare @"/x y/1.txt" '],
        ['@"/data/z w.md"\n\nexplain', '@"/data/z w.md"\n\nexplain'],
        ['mail me@example', 'mail me@example'],
        ['see @"a b" again', 'see @"a b" again'],
        ['open @"never closed', 'open @"never closed'],
        ['x@"/data/q r.md"', 'x@"/data/q r.md"'],
      ]
      for (const [text, typed] of rows) {
        const a = await b.paste(text)
        assert.deepEqual(strip(a), { ok: true, queued: false }, text)
        assert.equal(b.pastes().pop(), typed, text)
        assert.equal(b.sent().pop(), typed, text)
      }
    } finally {
      await b.stop()
    }
  })

  test('paste: without bracketed paste, newlines are typed as spaces', async () => {
    const b = await Boxer.start({}, ['--no-bp'])
    try {
      const a = await b.paste('one\ntwo\r\nthree')
      assert.deepEqual(strip(a), { ok: true, queued: false })
      assert.deepEqual(b.pastes(), [])
      assert.ok(!b.events().some(e => e.k === 'input' && e.data!.includes('\x1b[200~')))
      assert.deepEqual(b.sent(), ['one two three'])
      // Turned on while running: bracketed again.
      await b.cmd({ bp: true })
      await b.paste('four\nfive')
      assert.deepEqual(b.pastes(), ['four\nfive'])
    } finally {
      await b.stop()
    }
  })

  test('paste: two pastes sent together are typed one after the other', async () => {
    const b = await Boxer.start()
    try {
      b.ctl.send({ t: 'paste', id: 'A', text: 'first prompt' })
      b.ctl.send({ t: 'paste', id: 'B', text: 'second prompt' })
      b.ctl.send({ t: 'mode', id: 'C', mode: 'plan' })
      const a = await b.ctl.waitMsg(m => m.t === 'pasted' && m.id === 'A', 10_000)
      const bb = await b.ctl.waitMsg(m => m.t === 'pasted' && m.id === 'B', 10_000)
      const c = await b.ctl.waitMsg(m => m.t === 'moded' && m.id === 'C', 10_000)
      assert.equal(a.ok, true)
      assert.equal(bb.ok, true)
      assert.deepEqual(strip(c), { ok: true, mode: 'plan' })
      const order = b.ctl.msgs.filter(m => m.t === 'pasted' || m.t === 'moded').map(m => m.id)
      assert.deepEqual(order, ['A', 'B', 'C'])
      assert.deepEqual(b.sent(), ['first prompt', 'second prompt'])
      // The second was typed only after the first was sent.
      const ev = b.events()
      const sent1 = ev.findIndex(e => e.k === 'sent' && e.text === 'first prompt')
      const paste2 = ev.findIndex(e => e.k === 'paste' && e.data === 'second prompt')
      assert.ok(sent1 >= 0 && paste2 > sent1)
    } finally {
      await b.stop()
    }
  })

  test('paste: not_seen when the text never shows (nothing pressed), not_sent when Enter does nothing', async () => {
    const b = await Boxer.start()
    try {
      await b.cmd({ noecho: true })
      const t0 = Date.now()
      assert.deepEqual(strip(await b.paste('invisible')), { ok: false, reason: 'not_seen' })
      const took = Date.now() - t0
      assert.ok(took >= 1900 && took < 6000, `not_seen after ${took} ms`)
      await b.settled()
      assert.equal(b.count('enter'), 0)
      await b.cmd({ noecho: false, nosend: true })
      const t1 = Date.now()
      assert.deepEqual(strip(await b.paste('unsent')), { ok: false, reason: 'not_sent' })
      const took1 = Date.now() - t1
      assert.ok(took1 >= 5900 && took1 < 12000, `not_sent after ${took1} ms`)
      await b.settled()
      assert.equal(b.count('enter'), 1)
    } finally {
      await b.stop()
    }
  })

  test('paste, unqueue, mode: not_started without an agent, after it ended, and when it ends while waiting', async () => {
    const w = await launch({ waitForTty: true })
    try {
      const c = await Conn.hello(w.id, 'control')
      for (const [m, ans] of [[{ t: 'paste', id: 1, text: 'x' }, 'pasted'], [{ t: 'unqueue', id: 2 }, 'pasted'], [{ t: 'mode', id: 3, mode: 'plan' }, 'moded']] as const) {
        c.send(m)
        const a = await c.waitMsg(x => x.t === ans && x.id === m.id)
        assert.deepEqual(strip(a), { ok: false, reason: 'not_started' })
      }
    } finally {
      await stop(w)
    }
    const b = await Boxer.start()
    await b.cmd({ nosend: true })
    b.ctl.send({ t: 'paste', id: 'waiting', text: 'never sent' })
    b.ctl.send({ t: 'paste', id: 'queued-behind', text: 'behind' })
    b.ctl.send({ t: 'mode', id: 'mode-behind', mode: 'plan' })
    await until(() => b.count('enter') === 1, 10000, 'Enter')
    b.ctl.send({ t: 'kill' })
    const a = await b.ctl.waitMsg(m => m.t === 'pasted' && m.id === 'waiting')
    assert.deepEqual(strip(a), { ok: false, reason: 'not_started' })
    const a2 = await b.ctl.waitMsg(m => m.t === 'pasted' && m.id === 'queued-behind')
    assert.deepEqual(strip(a2), { ok: false, reason: 'not_started' })
    const a3 = await b.ctl.waitMsg(m => m.t === 'moded' && m.id === 'mode-behind')
    assert.deepEqual(strip(a3), { ok: false, reason: 'not_started' })
    await b.ctl.waitMsg(m => m.t === 'exit')
    // Between the exit and the end of the holder: still not_started.
    b.ctl.send({ t: 'paste', id: 'late', text: 'x' })
    const l = await b.ctl.waitMsg(m => m.t === 'pasted' && m.id === 'late')
    assert.deepEqual(strip(l), { ok: false, reason: 'not_started' })
    await b.stop()
  })

  test('unqueue: queued prompts come back and are cleared; nothing queued; busy_input; no_input', async () => {
    const b = await Boxer.start()
    try {
      assert.deepEqual(strip(await b.unqueue()), { ok: true })
      await b.settled()
      assert.equal(b.count('up'), 1)
      await b.cmd({ busy: true })
      assert.equal((await b.paste('q one')).queued, true)
      assert.equal((await b.paste('q two')).queued, true)
      await b.ctl.waitScreen(t => t.includes('queued:2'))
      await b.cmd({ upDelay: 400 })
      const m = b.mark()
      assert.deepEqual(strip(await b.unqueue()), { ok: true })
      await b.settled()
      const ev = b.since(m)
      assert.equal(ev.filter(e => e.k === 'up').length, 1)
      assert.ok(ev.filter(e => e.k === 'ctrl-u').length >= 2)
      assert.equal(ev.filter(e => e.k === 'ctrl-c').length, 0)
      await b.ctl.waitScreen(t => t.includes('queued:0'))
      assert.equal(await b.boxText(), '')
      await b.cmd({ set: 'typed by hand' })
      assert.deepEqual(strip(await b.unqueue()), { ok: false, reason: 'busy_input', text: 'typed by hand' })
      await b.cmd({ set: '', nobox: true })
      assert.deepEqual(strip(await b.unqueue()), { ok: false, reason: 'no_input' })
    } finally {
      await b.stop()
    }
  })

  test('unqueue: not_sent when the box never empties (200 tries)', async () => {
    const b = await Boxer.start()
    try {
      await b.cmd({ busy: true })
      await b.paste('stays')
      await b.cmd({ sticky: true })
      const m = b.mark()
      const r = await b.unqueue()
      assert.deepEqual(strip(r), { ok: false, reason: 'not_sent' })
      await b.settled()
      assert.equal(b.since(m).filter(e => e.k === 'ctrl-u').length, 200)
    } finally {
      await b.stop()
    }
  })

  test('unqueue: no_input when the box goes', async () => {
    const b = await Boxer.start()
    try {
      await b.cmd({ busy: true })
      await b.paste('gone soon')
      // The stand-in shows a menu instead once Up brought the queue back: emulate by hiding the box on Up.
      await b.cmd({ upDelay: 200 })
      b.ctl.send({ t: 'unqueue', id: 'u' })
      await until(() => b.count('up') === 1, 10000, 'Up')
      await b.cmd({ nobox: true, sticky: true })
      const r = await b.ctl.waitMsg(m => m.t === 'pasted' && m.id === 'u', 15_000)
      assert.deepEqual(strip(r), { ok: false, reason: 'no_input' })
    } finally {
      await b.stop()
    }
  })

  test('mode: cycles to a mode, stays when it is there, unavailable goes back, no_input', async () => {
    const b = await Boxer.start()
    try {
      assert.deepEqual(strip(await b.mode('plan')), { ok: true, mode: 'plan' })
      await b.settled()
      assert.equal(b.count('shift-tab'), 2)
      assert.match((await b.ctl.screen()).text, /plan mode on/)
      const m = b.mark()
      assert.deepEqual(strip(await b.mode('plan')), { ok: true, mode: 'plan' })
      await b.settled()
      assert.equal(b.since(m).filter(e => e.k === 'shift-tab').length, 0)
      const m2 = b.mark()
      const u = await b.mode('bypassPermissions')
      assert.deepEqual(strip(u), { ok: false, reason: 'unavailable', mode: 'plan' })
      await b.settled()
      const presses = b.since(m2).filter(e => e.k === 'shift-tab').length
      assert.equal(presses, 6, 'six presses, which come round to plan again: nothing more to cycle back')
      assert.match((await b.ctl.screen()).text, /plan mode on/)
      // Going back to the start takes presses when six end elsewhere: four modes, from plan.
      await b.cmd({ modes: ['default', 'acceptEdits', 'plan', 'auto'], mode: 'plan' })
      const m3 = b.mark()
      const u2 = await b.mode('bypassPermissions')
      assert.deepEqual(strip(u2), { ok: false, reason: 'unavailable', mode: 'plan' })
      await b.settled()
      assert.equal(b.since(m3).filter(e => e.k === 'shift-tab').length, 6 + 2)
      await b.cmd({ nobox: true })
      assert.deepEqual(strip(await b.mode('default')), { ok: false, reason: 'no_input' })
    } finally {
      await b.stop()
    }
  })

  test("mode: a mode that doesn't change is unavailable; a box that goes while cycling is no_input", async () => {
    const b = await Boxer.start()
    try {
      await b.cmd({ stuck: true })
      const t0 = Date.now()
      const r = await b.mode('acceptEdits')
      assert.deepEqual(strip(r), { ok: false, reason: 'unavailable', mode: 'default' })
      const took = Date.now() - t0
      assert.ok(took >= 5500 && took < 14000, `gave up after ${took} ms`)
      await b.settled()
      assert.equal(b.count('shift-tab'), 6)
      await b.cmd({ stuck: false, modes: ['default', 'acceptEdits', 'plan', 'auto'], vanishAfter: 2 })
      const m = b.mark()
      const v = await b.mode('auto')
      assert.deepEqual(strip(v), { ok: false, reason: 'no_input', mode: null })
      await b.settled()
      assert.equal(b.since(m).filter(e => e.k === 'shift-tab').length, 2)
    } finally {
      await b.stop()
    }
  })
})
