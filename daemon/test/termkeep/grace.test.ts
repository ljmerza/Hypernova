import './env.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { launch, agentSpec, Client, sleep, alive, waitGone } from './helpers.ts'

// The 30-second window-close grace runs on the real clock. Four keepers run side by side.
test('a closed window ends a terminal-started session after 30 s; detach, phone origin and a new viewer keep it', { timeout: 60000 }, async () => {
  const fast = !!process.env.FAST
  const [a, b, c, d] = await Promise.all([
    launch(agentSpec('echo', {}, { origin: 'terminal' })),
    launch(agentSpec('echo', {}, { origin: 'terminal' })),
    launch(agentSpec('echo', {}, { origin: 'hypernova' })),
    launch(agentSpec('echo', {}, { origin: 'terminal' })),
  ])
  const win = await Promise.all([a, b, c, d].map(k => Client.open(k.id, { role: 'tty', cols: 80, rows: 24, snapshot: true })))
  const ctl = await Client.open(a.id, { role: 'control' })
  await sleep(300)
  win[1].send({ t: 'detach' })
  await sleep(50)
  const t0 = Date.now()
  for (const w of win) w.close()

  await sleep(1000)
  for (const k of [a, b, c, d]) assert.ok(alive(k.pid))
  // a phone arriving at d cancels its timer
  const phone = await Client.open(d.id, { role: 'phone', cols: 80, rows: 24 })

  if (fast) {
    // FAST: the ~30 s assertions are skipped; just clean up.
    for (const k of [a, b, c, d]) process.kill(k.pid, 'SIGTERM')
    return
  }
  const ex = await ctl.next('exit', undefined, 40000)
  const took = Date.now() - t0
  assert.ok(took > 29500 && took < 32500, `ended after ${took} ms`)
  assert.equal(ex.code, 129) // the stand-in exits on SIGHUP
  await waitGone(a.pid)
  await sleep(Math.max(0, 31500 - (Date.now() - t0)))
  assert.ok(alive(b.pid), 'detached window keeps the session')
  assert.ok(alive(c.pid), 'a phone-started session keeps running')
  assert.ok(alive(d.pid), 'a new viewer cancelled the timer')
  phone.close()
  for (const k of [b, c, d]) process.kill(k.pid, 'SIGTERM')
  await Promise.all([b, c, d].map(k => waitGone(k.pid)))
})
