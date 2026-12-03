import { test } from 'node:test'
import assert from 'node:assert/strict'
import { join } from 'node:path'
import { launchStub, CANNED } from '../fake-provider/server.ts'
import { start, tempDir, addFault, faultsAndLog, message, streamEvents } from './helpers.ts'

test('an unexpected failure answers 500 fake_failed when nothing was sent yet', async () => {
  const f = await start({
    onMessages: (sid) => {
      if (sid === 'boom') throw new Error('onMessages failed')
    },
    script: (sid) => {
      if (sid === 'boom2') throw new Error('script failed')
      return null
    },
  })
  try {
    for (const sid of ['boom', 'boom2']) {
      const r = await message(f, { sid })
      assert.equal(r.status, 500)
      assert.equal(r.headers.get('content-type'), 'application/json')
      assert.deepEqual(await r.json(), { error: 'fake_failed' })
    }
    // It keeps working, and the failures were logged.
    assert.equal((await message(f, { stream: false })).status, 200)
    const { log } = await faultsAndLog(f)
    assert.deepEqual(log.map((l: any) => l.status), [500, 500, 200])
  } finally {
    await f.stop()
  }
})

test('a body past 8 MiB counts as {}', async () => {
  const seen: any[] = []
  const f = await start({ onMessages: (_sid, body) => seen.push(body) })
  try {
    const big = JSON.stringify({ model: 'big-model', stream: true, pad: 'x'.repeat(8 * 1024 * 1024 + 10) })
    const r = await fetch(f.url + '/v1/messages', { method: 'POST', headers: { 'content-type': 'application/json' }, body: big })
    assert.equal(r.status, 200)
    const m = (await r.json()) as any
    assert.equal(m.model, 'fake-model', 'not streamed and no model: the body was dropped')
    assert.deepEqual(seen, [{}])
    // Just under the limit is read.
    const ok = JSON.stringify({ model: 'mid-model', pad: 'x'.repeat(1024 * 1024) })
    const r2 = await fetch(f.url + '/v1/messages', { method: 'POST', body: ok })
    assert.equal(((await r2.json()) as any).model, 'mid-model')
    // Arrays and scalars count as {}.
    await (await fetch(f.url + '/v1/messages', { method: 'POST', body: '[1,2]' })).text()
    assert.deepEqual(seen.at(-1), {})
  } finally {
    await f.stop()
  }
})

test('localhost is a loopback host too', async () => {
  const t = await tempDir()
  try {
    const f = await launchStub({ dir: join(t.root, 'fp'), host: 'localhost' })
    try {
      assert.equal(f.url, `http://localhost:${f.port}`)
      const r = await fetch(f.url + '/api/hello')
      assert.deepEqual(await r.json(), { ok: true })
    } finally {
      await f.close()
    }
  } finally {
    await t.done()
  }
})

test('cut and error_event on a request that is not streamed', async () => {
  const f = await start()
  try {
    await addFault(f, { kind: 'error_event', times: 1 })
    const e = await message(f, { stream: false })
    assert.equal(e.status, 529)
    assert.deepEqual(await e.json(), { type: 'error', error: { type: 'overloaded_error', message: 'Overloaded' } })

    await addFault(f, { kind: 'cut', times: 1, bytes: 20 })
    const c = await message(f, { stream: false })
    await assert.rejects(c.text())
    const after = await message(f, { stream: false })
    assert.equal(((await after.json()) as any).content[0].text, CANNED)
  } finally {
    await f.stop()
  }
})

test('error_event and cut faults never ask the script', async () => {
  let asked = 0
  const f = await start({ script: () => (asked++, { blocks: [{ text: 'scripted' }] }) })
  try {
    await addFault(f, { kind: 'error_event', times: 1 })
    const evs = await streamEvents(await message(f))
    assert.deepEqual(evs.map((e) => e.event), ['message_start', 'error'])
    assert.equal(asked, 0)
  } finally {
    await f.stop()
  }
})
