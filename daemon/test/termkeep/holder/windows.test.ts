// Windows closing: the 30-second rule. These wait for real; they run side by side.
import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { describe, test } from 'node:test'
import assert from 'node:assert/strict'
import { launch, stop, Conn, gone, alive, sleep, readLog } from './helpers.ts'

const FAST = !!process.env.FAST

describe('windows closing', { concurrency: true }, () => {
  test('a terminal-started holder ends about 30 s after its last window closes', async () => {
    const h = await launch({ origin: 'terminal', args: ['--quiet'] })
    const ctl = await Conn.hello(h.id, 'control')
    const w1 = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
    const w2 = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
    w1.close()
    await sleep(1000)
    const t0 = Date.now()
    w2.close() // the last one
    const exit = await ctl.waitMsg(m => m.t === 'exit', 40_000)
    const took = Date.now() - t0
    if (!FAST) assert.ok(took >= 29_900 && took < 31_500, `ended ${took} ms after the window closed`)
    assert.equal(exit.signal, 1)
    await gone(h.pid)
    assert.match(readLog(), new RegExp(`\\[${h.id}\\] ending the session: its window closed`))
  })

  test('leaving again restarts the 30 s', async () => {
    const h = await launch({ origin: 'terminal', args: ['--quiet'] })
    const ctl = await Conn.hello(h.id, 'control')
    const w1 = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
    w1.close()
    await sleep(10_000)
    const w2 = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
    await sleep(2000)
    const t0 = Date.now()
    w2.close()
    const exit = await ctl.waitMsg(m => m.t === 'exit', 40_000)
    const took = Date.now() - t0
    if (!FAST) assert.ok(took >= 29_900 && took < 31_500, `ended ${took} ms after the second window closed`)
    assert.equal(exit.code, 0)
    await gone(h.pid)
  })

  test('a window that detached keeps it', async () => {
    const h = await launch({ origin: 'terminal', args: ['--quiet'] })
    try {
      const w = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
      w.send({ t: 'detach' })
      await sleep(50)
      w.close()
      await sleep(31_500)
      assert.ok(alive(h.pid))
      const ctl = await Conn.hello(h.id, 'control')
      assert.equal(ctl.msgs[0].started, true)
    } finally {
      await stop(h)
    }
  })

  test('a phone-started holder keeps going when its window closes', async () => {
    const h = await launch({ origin: 'hypernova', args: ['--quiet'] })
    try {
      const w = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
      w.close()
      await sleep(31_500)
      assert.ok(alive(h.pid))
    } finally {
      await stop(h)
    }
  })

  test('a phone leaving never starts it', async () => {
    const h = await launch({ origin: 'terminal', args: ['--quiet'] })
    try {
      const p = await Conn.hello(h.id, 'phone', { cols: 80, rows: 24 })
      p.close()
      await sleep(31_500)
      assert.ok(alive(h.pid))
    } finally {
      await stop(h)
    }
  })

  test('a viewer arriving in time keeps it', async () => {
    const h = await launch({ origin: 'terminal', args: ['--quiet'] })
    try {
      const w = await Conn.hello(h.id, 'tty', { cols: 80, rows: 24 })
      w.close()
      await sleep(15_000)
      const p = await Conn.hello(h.id, 'phone', { cols: 80, rows: 24 })
      await sleep(16_500)
      assert.ok(alive(h.pid), 'the phone cancelled it')
      p.close() // and a phone leaving doesn't start it again
      await sleep(1000)
      assert.ok(alive(h.pid))
      const ctl = await Conn.hello(h.id, 'control')
      assert.equal(ctl.msgs[0].started, true)
    } finally {
      await stop(h)
    }
  })
})
