import { test } from 'node:test'
import assert from 'node:assert/strict'
import { start, ctl, addFault, faultsAndLog, message, streamEvents } from './helpers.ts'

const ROUTES: Array<[string, string, unknown?]> = [
  ['POST', '/_fake/faults', { kind: 'key' }],
  ['GET', '/_fake/faults'],
  ['DELETE', '/_fake/faults'],
  ['DELETE', '/_fake/faults/f1'],
  ['POST', '/_fake/balance', { status: 500 }],
  ['POST', '/_fake/reply', { text: 'hacked' }],
  ['GET', '/_fake/nothing'],
  ['GET', '/_fake'],
]

test('the control API wants its token on every route', async () => {
  const f = await start()
  try {
    for (const [method, path, body] of ROUTES) {
      for (const token of [null, '', 'wrong', f.token + 'x', f.token.slice(0, -1), f.token.toUpperCase() + '!']) {
        const r = await ctl(f, method, path, body, token)
        assert.equal(r.status, 401, `${method} ${path} with ${JSON.stringify(token)}`)
        assert.deepEqual(r.json, { error: 'token' })
      }
    }
    // Nothing changed.
    const { faults } = await faultsAndLog(f)
    assert.deepEqual(faults, [])
    assert.equal((await message(f, { stream: false })).status, 200)
    assert.notEqual(((await ctl(f, 'POST', '/_fake/reply', {})).json.reply), 'hacked')
    // A wrong token in a query string or the bearer header doesn't count either.
    const r = await fetch(`${f.url}/_fake/faults?token=${f.token}`, { headers: { authorization: `Bearer ${f.token}` } })
    assert.equal(r.status, 401)
  } finally {
    await f.stop()
  }
})

test('bad kinds are refused; unknown routes are 404; query strings are ignored', async () => {
  const f = await start()
  try {
    for (const body of [{}, { kind: 'nope' }, { kind: 5 }, { kind: '' }, { kind: 'KEY' }, [], 'x', null]) {
      const r = await ctl(f, 'POST', '/_fake/faults', body)
      assert.deepEqual(r, { status: 400, json: { error: 'bad_fault' } }, JSON.stringify(body))
    }
    const raw = await fetch(f.url + '/_fake/faults', { method: 'POST', headers: { 'x-fake-token': f.token }, body: '{not json' })
    assert.equal(raw.status, 400)
    assert.deepEqual((await faultsAndLog(f)).faults, [])
    for (const [m, p] of [['GET', '/_fake/nothing'], ['PUT', '/_fake/faults'], ['GET', '/_fake/balance'], ['GET', '/_fake/reply'], ['GET', '/_fake/faults/f1']]) {
      assert.deepEqual(await ctl(f, m!, p!), { status: 404, json: { error: 'no_route' } }, `${m} ${p}`)
    }
    assert.equal((await ctl(f, 'POST', '/_fake/faults?x=1', { kind: 'key' })).status, 200)
    assert.equal((await ctl(f, 'GET', '/_fake/faults?x=1')).json.faults.length, 1)
  } finally {
    await f.stop()
  }
})

test("a fault's JSON fields and the field rules", async () => {
  const f = await start()
  try {
    const all = (await addFault(f, { kind: 'rate', sid: 'abc', times: 3, until: 2e9, retryAfter: 5, ms: 10, bytes: 20, window: 'day' })).json.fault
    assert.equal(typeof all.id, 'string')
    assert.ok(all.id.length > 0 && all.id.length <= 12)
    assert.deepEqual({ ...all, id: 'x' }, { id: 'x', kind: 'rate', sid: 'abc', times: 3, until: 2e9, retryAfter: 5, ms: 10, bytes: 20, window: 'day', used: 0 })

    const none = (await addFault(f, { kind: 'cut' })).json.fault
    assert.deepEqual({ ...none, id: 'x' }, { id: 'x', kind: 'cut', sid: null, times: null, until: null, retryAfter: null, ms: null, bytes: null, window: 'min', used: 0 })
    assert.notEqual(none.id, all.id)

    // Negative, non-finite or non-numbers count as absent; an empty sid is every session.
    const bad = (await addFault(f, { kind: 'slow', sid: '', times: -1, until: '2000000000', retryAfter: null, ms: 'x', bytes: -0.5, window: 'week', for: -5 })).json.fault
    assert.deepEqual({ ...bad, id: 'x' }, { id: 'x', kind: 'slow', sid: null, times: null, until: null, retryAfter: null, ms: null, bytes: null, window: 'min', used: 0 })
    const huge = (await addFault(f, { kind: 'slow', times: 1e400, ms: true, sid: 5 })).json.fault
    assert.equal(huge.times, null)
    assert.equal(huge.ms, null)
    assert.equal(huge.sid, null)
    // Zero counts.
    assert.equal((await addFault(f, { kind: 'cut', bytes: 0, times: 0 })).json.fault.bytes, 0)

    // `for` gives until; `until` wins when both are given.
    const now = Date.now() / 1000
    const fr = (await addFault(f, { kind: 'rate', for: 600 })).json.fault
    assert.ok(Math.abs(fr.until - (now + 600)) < 2, `until ${fr.until}`)
    const both = (await addFault(f, { kind: 'rate', for: 600, until: 1234 })).json.fault
    assert.equal(both.until, 1234)
    const badUntil = (await addFault(f, { kind: 'rate', for: 60, until: -1 })).json.fault
    assert.ok(Math.abs(badUntil.until - (now + 60)) < 2, 'a refused until leaves for')

    const listed = (await faultsAndLog(f)).faults
    assert.equal(listed.length, 8)
    assert.equal(new Set(listed.map((x: any) => x.id)).size, 8)
    assert.deepEqual(listed[0], all)
  } finally {
    await f.stop()
  }
})

async function key(f: { url: string }, path = '/v1/key', auth: string | null = 'Bearer fake-or-key') {
  const r = await fetch(f.url + path, { headers: auth === null ? {} : { authorization: auth } })
  assert.equal(r.headers.get('content-type'), 'application/json')
  return { status: r.status, json: (await r.json()) as any }
}

test('the balance', async () => {
  const f = await start()
  try {
    for (const path of ['/v1/key', '/or/v1/key', '/or/v1/key?x=1']) {
      await ctl(f, 'POST', '/_fake/balance', {})
      const first = await key(f, path)
      assert.equal(first.status, 200)
      assert.deepEqual(Object.keys(first.json), ['data'])
      const start0 = await (async () => {
        // A fresh stand-in's balance.
        const g = await start()
        try {
          return (await key(g, path)).json.data
        } finally {
          await g.stop()
        }
      })()
      assert.equal(typeof start0.label, 'string')
      assert.ok(start0.limit_remaining > 0)
      assert.ok(start0.limit >= start0.limit_remaining)
      assert.equal(start0.limit_reset, null)
      assert.equal(typeof start0.usage, 'number')
      assert.equal(typeof start0.usage_daily, 'number')
      assert.equal(typeof start0.usage_weekly, 'number')
      assert.equal(typeof start0.usage_monthly, 'number')
      assert.equal(start0.is_free_tier, false)
      const fm = start0.free_model_daily_requests
      assert.equal(fm.used, fm.limit - fm.remaining)
      assert.deepEqual(start0.budgets, [])
      assert.equal(start0.effective_budget, null)

      const set = await ctl(f, 'POST', '/_fake/balance', { remaining: 3.5, usedToday: 1.25, freeLeft: 7, freeLimit: 50 })
      assert.deepEqual(set, { status: 200, json: { balance: { remaining: 3.5, usedToday: 1.25, freeLeft: 7, freeLimit: 50 } } })
      const d = (await key(f, path)).json.data
      assert.equal(d.limit_remaining, 3.5)
      assert.ok(d.limit >= 3.5)
      assert.equal(d.usage_daily, 1.25)
      assert.deepEqual(d.free_model_daily_requests, { used: 43, limit: 50, remaining: 7 })

      const none = await ctl(f, 'POST', '/_fake/balance', { remaining: null })
      assert.equal(none.json.balance.remaining, null)
      assert.equal(none.json.balance.usedToday, 0)
      assert.equal(none.json.balance.freeLeft, none.json.balance.freeLimit)
      const dn = (await key(f, path)).json.data
      assert.equal(dn.limit, null)
      assert.equal(dn.limit_remaining, null)
      assert.equal(dn.usage_daily, 0)
      assert.equal(dn.free_model_daily_requests.used, 0)

      assert.deepEqual((await ctl(f, 'POST', '/_fake/balance', { status: 401 })).json, { balance: { status: 401 } })
      const e = await key(f, path)
      assert.equal(e.status, 401)
      assert.equal(e.json.error.code, 401)
      assert.equal(typeof e.json.error.message, 'string')
      await ctl(f, 'POST', '/_fake/balance', { status: 503 })
      const e5 = await key(f, path)
      assert.equal(e5.status, 503)
      assert.equal(e5.json.error.code, 503)
      await ctl(f, 'POST', '/_fake/balance', { remaining: 2 })

      for (const auth of [null, 'Basic abc', 'bearer x', 'Bearer']) {
        const r = await key(f, path, auth)
        assert.equal(r.status, 401, String(auth))
        assert.equal(r.json.error.code, 401)
        assert.equal(typeof r.json.error.message, 'string')
      }
    }
  } finally {
    await f.stop()
  }
})

test('the routes', async () => {
  const f = await start()
  try {
    for (const m of ['GET', 'POST', 'PUT', 'DELETE', 'PATCH', 'OPTIONS']) {
      for (const p of ['/', '/api/hello', '/or/', '/or/api/hello', '/?a=b', '/api/hello?x']) {
        const r = await fetch(f.url + p, { method: m })
        assert.equal(r.status, 200, `${m} ${p}`)
        assert.equal(r.headers.get('content-type'), 'application/json')
        assert.deepEqual(await r.json(), { ok: true })
      }
    }
    for (const p of ['/', '/api/hello']) {
      const h = await fetch(f.url + p, { method: 'HEAD' })
      assert.equal(h.status, 200)
      assert.equal(await h.text(), '')
    }

    const models = (await (await fetch(f.url + '/v1/models?beta=true')).json()) as any
    assert.equal(models.data.length, 1)
    assert.equal(models.data[0].id, 'fake-model')
    assert.equal(models.data[0].type, 'model')
    assert.equal(typeof models.data[0].display_name, 'string')

    const or = (await (await fetch(f.url + '/or/v1/models')).json()) as any
    assert.ok(or.data.length >= 3)
    for (const m of or.data) {
      assert.equal(typeof m.id, 'string')
      assert.equal(typeof m.name, 'string')
      assert.equal(typeof m.context_length, 'number')
      assert.match(m.pricing.prompt, /^\d+(\.\d+)?$/)
      assert.match(m.pricing.completion, /^\d+(\.\d+)?$/)
      assert.ok(Array.isArray(m.supported_parameters) && m.supported_parameters.every((s: unknown) => typeof s === 'string'))
    }
    assert.ok(or.data.some((m: any) => m.supported_parameters.includes('tools')))
    assert.ok(or.data.some((m: any) => !m.supported_parameters.includes('tools')))
    assert.ok(or.data.some((m: any) => m.id.endsWith(':free') && m.pricing.prompt === '0' && m.pricing.completion === '0'))

    for (const p of ['/v1/messages/count_tokens', '/v1/messages/count_tokens?beta=true', '/or/v1/messages/count_tokens']) {
      const ct = await fetch(f.url + p, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ messages: [] }) })
      assert.equal(ct.status, 200)
      assert.equal(ct.headers.get('content-type'), 'application/json')
      const j = (await ct.json()) as any
      assert.deepEqual(Object.keys(j), ['input_tokens'])
      assert.ok(Number.isInteger(j.input_tokens))
    }

    for (const [m, p] of [['GET', '/nope'], ['GET', '/v1/messages'], ['POST', '/v1/models'], ['GET', '/or'], ['GET', '/or/_fake/faults'], ['GET', '/v1/complete']]) {
      const r = await fetch(f.url + p, { method: m })
      assert.equal(r.status, 404, `${m} ${p}`)
      assert.equal(r.headers.get('content-type'), 'application/json')
      const j = (await r.json()) as any
      assert.equal(j.type, 'error')
      assert.equal(j.error.type, 'not_found_error')
      assert.equal(typeof j.error.message, 'string')
    }

    for (const p of ['/or/v1/messages', '/v1/messages?beta=true', '/or/v1/messages?beta=true']) {
      const r = await message(f, { path: p })
      assert.equal(r.headers.get('content-type'), 'text/event-stream')
      const evs = await streamEvents(r)
      assert.equal(evs[0]!.event, 'message_start')
      assert.equal(evs.at(-1)!.event, 'message_stop')
    }
    // Faults answer at the OpenRouter address too.
    await addFault(f, { kind: 'credits', times: 1 })
    assert.equal((await message(f, { path: '/or/v1/messages?beta=true' })).status, 402)
  } finally {
    await f.stop()
  }
})

test('the log: one line per provider request, exactly seven keys, sid cut, fault set, no control requests, at most 200', async () => {
  const f = await start()
  try {
    const t0 = Date.now()
    await (await fetch(f.url + '/api/hello?x=1')).text()
    await (await message(f, { sid: '0123456789abcdef', stream: false })).text()
    const fa = (await addFault(f, { kind: 'overloaded', times: 1 })).json.fault
    await (await message(f, { sid: 'short', path: '/or/v1/messages?beta=true' })).text()
    await (await fetch(f.url + '/missing', { method: 'DELETE' })).text()
    await ctl(f, 'POST', '/_fake/reply', { text: 'x' })
    const { log } = await faultsAndLog(f)
    assert.equal(log.length, 4)
    for (const l of log) {
      assert.deepEqual(Object.keys(l).sort(), ['at', 'fault', 'method', 'ms', 'path', 'sid', 'status'])
      assert.ok(l.at >= t0 - 5 && l.at <= Date.now())
      assert.ok(Number.isInteger(l.ms) && l.ms >= 0)
    }
    assert.deepEqual(log.map((l: any) => [l.sid, l.method, l.path, l.status, l.fault]), [
      ['', 'GET', '/api/hello', 200, null],
      ['01234567', 'POST', '/v1/messages', 200, null],
      ['short', 'POST', '/or/v1/messages', 529, fa.id],
      ['', 'DELETE', '/missing', 404, null],
    ])
    for (let i = 0; i < 210; i++) await (await fetch(f.url + '/')).text()
    const { log: l2 } = await faultsAndLog(f)
    assert.equal(l2.length, 200)
    assert.ok(l2.every((l: any) => l.path === '/'), 'the oldest lines went first')
  } finally {
    await f.stop()
  }
})

test('the log never holds a header value, a body or a reply', async () => {
  const secretReply = 'ZQXREPLYSECRET reply words'
  const f = await start({
    script: (sid) => (sid.startsWith('scr') ? { blocks: [{ text: 'ZQXSCRIPTEDSECRET' }, { tool: 'Bash', input: { command: 'ZQXTOOLSECRET' } }] } : null),
  })
  try {
    await ctl(f, 'POST', '/_fake/reply', { text: secretReply })
    const secrets = ['ZQXHEADERSECRET', 'ZQXAUTHSECRET', 'ZQXBODYSECRET', 'ZQXREPLYSECRET', 'ZQXSCRIPTEDSECRET', 'ZQXTOOLSECRET', 'ZQXMODELSECRET', 'ZQXQUERYSECRET', 'ZQXSIDTAIL']
    const headers = { 'x-custom': 'ZQXHEADERSECRET', authorization: 'Bearer ZQXAUTHSECRET', 'x-api-key': 'ZQXHEADERSECRET' }
    const body = { model: 'ZQXMODELSECRET', messages: [{ role: 'user', content: 'ZQXBODYSECRET' }] }
    await (await message(f, { sid: 'scr-____ZQXSIDTAIL', headers, body })).text()
    await (await message(f, { sid: 'plain___ZQXSIDTAIL', headers, body })).text()
    await (await message(f, { sid: 'plain___ZQXSIDTAIL', headers, body, stream: false })).text()
    await (await fetch(f.url + '/v1/messages/count_tokens?q=ZQXQUERYSECRET', { method: 'POST', headers, body: JSON.stringify(body) })).text()
    await (await fetch(f.url + '/v1/key', { headers })).text()
    await addFault(f, { kind: 'cut', times: 1, bytes: 2000 })
    try {
      await (await message(f, { sid: 'plain___ZQXSIDTAIL', headers, body, path: '/v1/messages?k=ZQXQUERYSECRET' })).text()
    } catch {}
    await new Promise((r) => setTimeout(r, 150))
    const r = await fetch(f.url + '/_fake/faults', { headers: { 'x-fake-token': f.token } })
    const text = await r.text()
    for (const s of secrets) assert.ok(!text.includes(s), `the log shows ${s}`)
    assert.ok(!text.includes('reply words'))
    const { log } = JSON.parse(text)
    assert.equal(log.length, 6)
    assert.deepEqual(log.map((l: any) => l.sid), ['scr-____', 'plain___', 'plain___', '', '', 'plain___'])
  } finally {
    await f.stop()
  }
})
