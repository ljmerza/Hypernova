import { test } from 'node:test'
import assert from 'node:assert/strict'
import http from 'node:http'
import { CANNED } from '../fake-provider/server.ts'
import { start, ctl, addFault, faultsAndLog, message, streamEvents, delay } from './helpers.ts'

const orShape = (j: any, code: number) => {
  assert.deepEqual(Object.keys(j), ['error'])
  assert.equal(j.error.code, code)
  assert.equal(typeof j.error.message, 'string')
  assert.equal(typeof j.error.metadata, 'object')
  assert.ok(j.error.metadata !== null)
}
const anthropicShape = (j: any, type: string) => {
  assert.deepEqual(Object.keys(j).sort(), ['error', 'type'])
  assert.equal(j.type, 'error')
  assert.deepEqual(Object.keys(j.error).sort(), ['message', 'type'])
  assert.equal(j.error.type, type)
  assert.equal(typeof j.error.message, 'string')
}

type Case = { kind: string; status: number; check: (res: Response, text: string, fault: any) => void; extra?: Record<string, unknown> }

const cases: Case[] = [
  {
    kind: 'credits',
    status: 402,
    check: (_r, t) => {
      const j = JSON.parse(t)
      orShape(j, 402)
      assert.match(j.error.message, /^Insufficient credits\. \S/)
    },
  },
  {
    kind: 'budget',
    status: 403,
    check: (_r, t) => {
      const j = JSON.parse(t)
      orShape(j, 403)
      assert.equal(j.error.message, 'Key limit exceeded')
    },
  },
  {
    kind: 'in_flight',
    status: 402,
    check: (r, t) => {
      const j = JSON.parse(t)
      orShape(j, 402)
      assert.match(j.error.message, /in-flight budget/)
      assert.match(j.error.message, /retry/i)
      const ra = Number(r.headers.get('retry-after'))
      assert.ok(ra > 0 && ra < 60, `default under a minute: ${ra}`)
    },
  },
  {
    kind: 'in_flight',
    status: 402,
    extra: { retryAfter: 7 },
    check: (r) => assert.equal(r.headers.get('retry-after'), '7'),
  },
  {
    kind: 'rate',
    status: 429,
    check: (r, t) => {
      const j = JSON.parse(t)
      orShape(j, 429)
      assert.equal(j.error.message, 'Rate limit exceeded: free-models-per-min.')
      const ra = Number(r.headers.get('retry-after'))
      assert.ok(ra > 0 && ra <= 3600)
      assert.ok(r.headers.get('x-ratelimit-limit'))
      assert.equal(r.headers.get('x-ratelimit-remaining'), '0')
      const reset = Number(r.headers.get('x-ratelimit-reset'))
      assert.ok(Math.abs(reset - (Date.now() + 3600_000)) < 10_000, 'an hour ahead in ms')
      assert.equal(j.error.metadata.headers['X-RateLimit-Limit'], r.headers.get('x-ratelimit-limit'))
      assert.equal(j.error.metadata.headers['X-RateLimit-Remaining'], '0')
      assert.equal(j.error.metadata.headers['X-RateLimit-Reset'], String(reset))
    },
  },
  {
    kind: 'rate',
    status: 429,
    extra: { retryAfter: 12 },
    check: (r) => assert.equal(r.headers.get('retry-after'), '12'),
  },
  {
    kind: 'rate_short',
    status: 429,
    check: (r, t) => {
      anthropicShape(JSON.parse(t), 'rate_limit_error')
      const ra = Number(r.headers.get('retry-after'))
      assert.ok(ra > 0 && ra <= 10, `a few seconds: ${ra}`)
    },
  },
  {
    kind: 'rate_bare',
    status: 429,
    check: (r, t) => {
      assert.equal(r.headers.get('content-type'), 'text/plain')
      assert.equal(t, 'Too Many Requests')
    },
  },
  {
    kind: 'key',
    status: 401,
    check: (_r, t) => {
      const j = JSON.parse(t)
      anthropicShape(j, 'authentication_error')
      assert.equal(j.error.message, 'invalid x-api-key')
    },
  },
  {
    kind: 'forbidden',
    status: 403,
    check: (_r, t) => anthropicShape(JSON.parse(t), 'permission_error'),
  },
  {
    kind: 'overloaded',
    status: 529,
    check: (_r, t) => {
      const j = JSON.parse(t)
      anthropicShape(j, 'overloaded_error')
      assert.equal(j.error.message, 'Overloaded')
    },
  },
  {
    kind: 'limit_sub',
    status: 429,
    check: (r, t) => {
      anthropicShape(JSON.parse(t), 'rate_limit_error')
      assert.equal(r.headers.get('anthropic-ratelimit-unified-status'), 'rejected')
      assert.equal(r.headers.get('anthropic-ratelimit-unified-representative-claim'), 'five_hour')
      assert.equal(r.headers.get('anthropic-ratelimit-unified-5h-status'), 'rejected')
      assert.equal(r.headers.get('anthropic-ratelimit-unified-5h-utilization'), '1.0')
      const reset = Number(r.headers.get('anthropic-ratelimit-unified-reset'))
      assert.equal(r.headers.get('anthropic-ratelimit-unified-5h-reset'), String(reset))
      assert.ok(Number.isInteger(reset))
      assert.ok(Math.abs(reset - (Date.now() / 1000 + 3600)) < 10, 'about an hour ahead, in seconds')
    },
  },
]

test('every kind with a plain error answers exactly, then with times: 1 the next request is normal', async () => {
  const f = await start()
  try {
    for (const c of cases) {
      for (const stream of [true, false]) {
        const add = await addFault(f, { kind: c.kind, times: 1, ...c.extra })
        assert.equal(add.status, 200)
        const res = await message(f, { sid: 's', stream })
        const text = await res.text()
        assert.equal(res.status, c.status, `${c.kind} status`)
        if (c.kind !== 'rate_bare') assert.equal(res.headers.get('content-type'), 'application/json', `${c.kind} content type`)
        c.check(res, text, add.json.fault)
        const next = await message(f, { sid: 's', stream: false })
        assert.equal(next.status, 200, `${c.kind}: the next request goes through`)
        assert.equal(((await next.json()) as any).content[0].text, CANNED)
        const { faults, log } = await faultsAndLog(f)
        const mine = faults.find((x) => x.id === add.json.fault.id)
        assert.equal(mine.used, 1)
        assert.equal(log.at(-2).fault, add.json.fault.id)
        assert.equal(log.at(-2).status, c.status)
        assert.equal(log.at(-1).fault, null)
      }
    }
  } finally {
    await f.stop()
  }
})

test('rate with until: the reset is until in ms; the day window; after until it goes through', async () => {
  const f = await start()
  try {
    const until = Math.floor(Date.now() / 1000) + 2
    await addFault(f, { kind: 'rate', until, window: 'day' })
    const res = await message(f)
    assert.equal(res.status, 429)
    const j = (await res.json()) as any
    assert.equal(j.error.message, 'Rate limit exceeded: free-models-per-day.')
    assert.equal(res.headers.get('x-ratelimit-reset'), String(until * 1000))
    assert.equal(j.error.metadata.headers['X-RateLimit-Reset'], String(until * 1000))
    const ra = Number(res.headers.get('retry-after'))
    assert.ok(ra >= 1 && ra <= 3, `retry-after follows the reset: ${ra}`)
    // Still answered before until.
    assert.equal((await message(f, { stream: false })).status, 429)
    await delay(until * 1000 - Date.now() + 50)
    const after = await message(f, { stream: false })
    assert.equal(after.status, 200)
    // `for` gives until too, and limit_sub announces it in seconds.
    await ctl(f, 'DELETE', '/_fake/faults')
    const add = await addFault(f, { kind: 'limit_sub', for: 120 })
    const u = add.json.fault.until
    assert.ok(Math.abs(u - (Date.now() / 1000 + 120)) < 2)
    const r2 = await message(f)
    assert.equal(r2.status, 429)
    assert.equal(r2.headers.get('anthropic-ratelimit-unified-reset'), String(Math.ceil(u)))
    assert.equal(r2.headers.get('anthropic-ratelimit-unified-5h-reset'), String(Math.ceil(u)))
    await r2.text()
  } finally {
    await f.stop()
  }
})

test('sid prefix; faults tried in order; delete one; delete all', async () => {
  const f = await start()
  try {
    const a = (await addFault(f, { kind: 'key', sid: 'abc' })).json.fault
    const b = (await addFault(f, { kind: 'overloaded' })).json.fault
    assert.equal((await message(f, { sid: 'abcdef-1' })).status, 401, 'prefix match, first fault wins')
    assert.equal((await message(f, { sid: 'abc' })).status, 401)
    assert.equal((await message(f, { sid: 'xabc' })).status, 529, 'not a prefix: the next fault')
    assert.equal((await message(f)).status, 529, 'no session id: the sid fault never matches')
    const { faults } = await faultsAndLog(f)
    assert.deepEqual(faults.map((x) => [x.id, x.used]), [[a.id, 2], [b.id, 2]])

    assert.deepEqual(await ctl(f, 'DELETE', `/_fake/faults/${a.id}`), { status: 200, json: { ok: true } })
    assert.deepEqual(await ctl(f, 'DELETE', '/_fake/faults/nope'), { status: 200, json: { ok: true } })
    assert.equal((await message(f, { sid: 'abcdef-1' })).status, 529)
    assert.deepEqual((await faultsAndLog(f)).faults.map((x) => x.id), [b.id])

    // Only for one session: other sessions go through.
    await ctl(f, 'DELETE', `/_fake/faults/${b.id}`)
    await addFault(f, { kind: 'credits', sid: 'only-me' })
    assert.equal((await message(f, { sid: 'someone-else', stream: false })).status, 200)
    assert.equal((await message(f, { stream: false })).status, 200)
    assert.equal((await message(f, { sid: 'only-me-123', stream: false })).status, 402)

    await addFault(f, { kind: 'budget' })
    assert.deepEqual(await ctl(f, 'DELETE', '/_fake/faults'), { status: 200, json: { ok: true } })
    assert.deepEqual((await faultsAndLog(f)).faults, [])
    assert.equal((await message(f, { sid: 'only-me-123', stream: false })).status, 200)
  } finally {
    await f.stop()
  }
})

test('times counts down and used-up faults stay listed', async () => {
  const f = await start()
  try {
    const a = (await addFault(f, { kind: 'overloaded', times: 2 })).json.fault
    assert.equal((await message(f)).status, 529)
    assert.equal((await message(f)).status, 529)
    assert.equal((await message(f, { stream: false })).status, 200)
    const { faults } = await faultsAndLog(f)
    assert.deepEqual(faults.map((x) => [x.id, x.used]), [[a.id, 2]])
    // times: 0 never answers.
    await addFault(f, { kind: 'overloaded', times: 0 })
    assert.equal((await message(f, { stream: false })).status, 200)
  } finally {
    await f.stop()
  }
})

test('slow waits about its ms then answers normally, without asking the script', async () => {
  let asked = 0
  const f = await start({ script: () => (asked++, { blocks: [{ text: 'scripted' }] }) })
  try {
    const fa = (await addFault(f, { kind: 'slow', ms: 900, times: 1 })).json.fault
    const t0 = Date.now()
    const res = await message(f)
    const evs = await streamEvents(res)
    const took = Date.now() - t0
    assert.ok(took >= 880 && took < 5000, `took ${took} ms`)
    assert.equal(asked, 0)
    assert.equal(evs.at(-1)!.event, 'message_stop')
    assert.equal(
      evs.filter((e) => e.event === 'content_block_delta').map((e) => e.data.delta.text).join(''),
      CANNED,
    )
    const t1 = Date.now()
    await streamEvents(await message(f))
    assert.ok(Date.now() - t1 < 880)
    assert.equal(asked, 1)
    const { log } = await faultsAndLog(f)
    assert.equal(log.at(-2).fault, fa.id)
    assert.ok(log.at(-2).ms >= 880)
  } finally {
    await f.stop()
  }
})

test('a slow fault without ms keeps waiting, and a dropped client ends it (logged once)', async () => {
  const f = await start()
  try {
    await addFault(f, { kind: 'slow' })
    const req = http.request(f.url + '/v1/messages', { method: 'POST', headers: { 'content-type': 'application/json' } })
    req.on('error', () => {})
    req.end(JSON.stringify({ stream: true }))
    await delay(300)
    const { log: before } = await faultsAndLog(f)
    assert.equal(before.length, 0, 'still waiting')
    req.destroy()
    await delay(100)
    const { log } = await faultsAndLog(f)
    assert.equal(log.length, 1, 'the dropped one is logged once')
    assert.equal(log[0].path, '/v1/messages')
  } finally {
    await f.stop()
  }
})

test('cut ends the stream early and is logged once', async () => {
  const f = await start()
  try {
    const fa = (await addFault(f, { kind: 'cut', bytes: 300, times: 1 })).json.fault
    const res = await message(f, { sid: 'cut-session' })
    assert.equal(res.status, 200)
    let text = ''
    let failed = false
    try {
      const dec = new TextDecoder()
      for await (const c of res.body!) text += dec.decode(c, { stream: true })
    } catch {
      failed = true
    }
    assert.ok(failed || !text.includes('message_stop'), 'reading fails or ends short')
    assert.ok(!text.includes('message_stop'))
    assert.ok(Buffer.byteLength(text) <= 300)
    assert.ok(text.startsWith('event: message_start\n'))
    await delay(150)
    const { log } = await faultsAndLog(f)
    const lines = log.filter((l: any) => l.fault === fa.id)
    assert.equal(lines.length, 1)
    assert.equal(lines[0].path, '/v1/messages')
    assert.equal(log.length, 1)

    // The default cut, and one asking for more than the whole stream: never all of it.
    await addFault(f, { kind: 'cut', bytes: 1e9, times: 1 })
    const r2 = await message(f)
    let t2 = ''
    try {
      const dec = new TextDecoder()
      for await (const c of r2.body!) t2 += dec.decode(c, { stream: true })
    } catch {}
    assert.ok(t2.length > 0)
    assert.ok(!t2.endsWith('event: message_stop\ndata: {"type":"message_stop"}\n\n'))
  } finally {
    await f.stop()
  }
})

test('error_event gives the error after message_start and no message_stop', async () => {
  const f = await start()
  try {
    await addFault(f, { kind: 'error_event', times: 1 })
    const evs = await streamEvents(await message(f))
    assert.deepEqual(evs.map((e) => e.event), ['message_start', 'error'])
    assert.deepEqual(evs[1]!.data, { type: 'error', error: { type: 'overloaded_error', message: 'Overloaded' } })
    assert.equal(evs[0]!.data.type, 'message_start')
    const next = await streamEvents(await message(f))
    assert.equal(next.at(-1)!.event, 'message_stop')
  } finally {
    await f.stop()
  }
})
