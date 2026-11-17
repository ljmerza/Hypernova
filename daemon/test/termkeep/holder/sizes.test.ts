import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { launch, stop, Conn, type Msg } from './helpers.ts'

let n = 0
/** The agent's PTY size as `stty size` sees it inside the stand-in: [cols, rows]. */
async function ptySize(ctl: Conn): Promise<[number, number]> {
  const k = ++n
  ctl.send({ t: 'keys', data: `{{size:${k}}}` })
  const text = await ctl.waitScreen(t => new RegExp(`SIZE \\d+ \\d+ #${k}\\b`).test(t), 10000, `size #${k}`)
  const m = new RegExp(`SIZE (\\d+) (\\d+) #${k}\\b`).exec(text)!
  return [Number(m[2]), Number(m[1])]
}

/** Waits until the state says cols x rows, and the agent's PTY agrees. */
async function expectSize(ctl: Conn, cols: number, rows: number): Promise<void> {
  await ctl.wait(() => {
    const s = ctl.lastState()
    return s && s.cols === cols && s.rows === rows
  }, 10000, `state ${cols}x${rows} (last ${JSON.stringify(ctl.lastState())})`)
  assert.deepEqual(await ptySize(ctl), [cols, rows])
}

/**
 * Asserts the size did not change. Callers make sure the holder has already handled what could have changed it (a
 * hello that was answered, or a message from `ctl` itself); the holder sends `state` while handling it, so the answer
 * to a later `screen` request on `ctl` comes after any such state.
 */
async function expectStays(ctl: Conn, cols: number, rows: number): Promise<void> {
  await ctl.screen()
  const s = ctl.lastState() as Msg
  assert.equal(s.cols, cols)
  assert.equal(s.rows, rows)
  assert.deepEqual(await ptySize(ctl), [cols, rows])
}

test('sizes: windows, phones watching, typing and resizing, leaving', async () => {
  const h = await launch({ args: ['--quiet'], cols: 100, rows: 30 })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    await expectSize(ctl, 100, 30)
    // A window joining takes the size.
    const w1 = await Conn.hello(h.id, 'tty', { cols: 90, rows: 28 })
    await expectSize(ctl, 90, 28)
    // A phone joining while a window is there only watches.
    const p = await Conn.hello(h.id, 'phone', { cols: 50, rows: 20 })
    await expectStays(ctl, 90, 28)
    // That phone typing takes it.
    p.type('x')
    await expectSize(ctl, 50, 20)
    // The window typing takes it back.
    w1.type('y')
    await expectSize(ctl, 90, 28)
    // The phone resizing takes it.
    p.send({ t: 'resize', cols: 60, rows: 22 })
    await expectSize(ctl, 60, 22)
    // Control resizing doesn't count.
    ctl.send({ t: 'resize', cols: 200, rows: 50 })
    await expectStays(ctl, 60, 22)
    // A second window takes it; when it leaves, the size goes back to the one used before it.
    const w2 = await Conn.hello(h.id, 'tty', { cols: 120, rows: 40 })
    await expectSize(ctl, 120, 40)
    w2.close()
    await expectSize(ctl, 60, 22)
    // The phone leaving gives it to the window.
    p.close()
    await expectSize(ctl, 90, 28)
    // The last viewer leaving: nobody qualifies, the size stays.
    w1.send({ t: 'detach' })
    w1.close()
    await ctl.waitMsg(m => m.t === 'state' && m.tty === 0)
    await expectStays(ctl, 90, 28)
  } finally {
    await stop(h)
  }
})

test('sizes: a phone alone takes the size; a watching phone left alone decides', async () => {
  const h = await launch({ args: ['--quiet'], cols: 100, rows: 30 })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    const p = await Conn.hello(h.id, 'phone', { cols: 44, rows: 18 })
    await expectSize(ctl, 44, 18)
    const w = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
    await expectSize(ctl, 80, 24)
    const p2 = await Conn.hello(h.id, 'phone', { cols: 70, rows: 21 })
    await expectStays(ctl, 80, 24)
    // The window leaves: of the phones, the one that used the screen decides (p said hello alone).
    w.send({ t: 'detach' })
    w.close()
    await expectSize(ctl, 44, 18)
    p.close()
    // Only the watching phone is left: it is the only viewer whose size is known.
    await expectSize(ctl, 70, 21)
    p2.close()
  } finally {
    await stop(h)
  }
})

test('sizes: values at both ends, fractions, strings and junk', async () => {
  const h = await launch({ args: ['--quiet'], cols: 100, rows: 30 })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    const w = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
    await expectSize(ctl, 80, 24)
    const cases: [unknown, unknown, number, number][] = [
      [19, 5, 20, 6],
      [20, 6, 20, 6],
      [500, 300, 500, 300],
      [501, 301, 500, 300],
      [1e9, 1e9, 500, 300],
      [80.9, 24.7, 80, 24],
      [0.5, 0.5, 20, 6],
      ['77', '33', 77, 33],
      [' 91 ', '25.9', 91, 25],
      ['abc', null, 91, 25], // junk: what this client had
      [0, -3, 91, 25],
      [{}, [], 91, 25],
      [undefined, '40', 91, 40],
      ['', true, 91, 40],
      [NaN, 'Infinity', 91, 40], // NaN reaches the holder as null; "Infinity" isn't finite
      [45, 'x', 45, 40],
    ]
    for (const [c, r, wc, wr] of cases) {
      const from = ctl.msgs.length
      w.send({ t: 'resize', cols: c, rows: r })
      // Messages on w's connection are handled in order: once its screen answer is here, the resize was handled (and
      // any state it caused was sent to ctl before ctl's answer to the screen request in ptySize).
      await w.screen()
      assert.deepEqual(await ptySize(ctl), [wc, wr], `pty for ${JSON.stringify([c, r])}`)
      for (const st of ctl.msgs.slice(from).filter(m => m.t === 'state')) {
        assert.equal(st.cols, wc, `cols for ${JSON.stringify([c, r])}`)
        assert.equal(st.rows, wr, `rows for ${JSON.stringify([c, r])}`)
      }
      assert.equal(ctl.lastState()?.cols, wc)
      assert.equal(ctl.lastState()?.rows, wr)
    }
    // A hello without a usable size is unknown: it doesn't take the screen even as a window.
    const w2 = await Conn.hello(h.id, 'tty', { cols: 'wide', rows: 0 })
    await expectStays(ctl, 45, 40)
    // Until it gives one.
    w2.send({ t: 'resize', cols: 33, rows: 11 })
    await expectSize(ctl, 33, 11)
    // A hello with one good and one bad value is still unknown.
    const w3 = await Conn.hello(h.id, 'tty', { cols: 70 })
    await expectStays(ctl, 33, 11)
    // A resize with rows only keeps the columns it had (70 from its hello): now it is known.
    w3.send({ t: 'resize', rows: 19 })
    await expectSize(ctl, 70, 19)
    w3.send({ t: 'resize', cols: 71, rows: 'junk' })
    await expectSize(ctl, 71, 19)
    // Strings and clamping in a hello.
    const w4 = await Conn.hello(h.id, 'tty', { cols: '1000', rows: '2' })
    await expectSize(ctl, 500, 6)
    w4.close()
    await expectSize(ctl, 71, 19)
  } finally {
    await stop(h)
  }
})

for (const [cols, rows, wc, wr] of [
  [19, 5, 20, 6],
  ['120', '40.5', 120, 40],
  [0, -1, 100, 30],
  ['abc', null, 100, 30],
  [1000, 2000, 500, 300],
  [55.5, 300, 55, 300],
] as [unknown, unknown, number, number][]) {
  test(`sizes: the spec's ${JSON.stringify([cols, rows])} gives ${wc}x${wr}`, async () => {
    const h = await launch({ args: ['--quiet'], cols: cols as number, rows: rows as number })
    try {
      const ctl = await Conn.hello(h.id, 'control')
      assert.equal(ctl.msgs[0].cols, wc)
      assert.equal(ctl.msgs[0].rows, wr)
      assert.deepEqual(await ptySize(ctl), [wc, wr])
    } finally {
      await stop(h)
    }
  })
}
