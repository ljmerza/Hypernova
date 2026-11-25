// Change 4: a provider's status takes the `Provider.status` rows, and the `limited` word is `capped`.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rig, DEVICE } from './settings-harness.ts'
import type { ProviderView } from '../../src/http/settings.ts'

const D = DEVICE('d1')

function view(id: string, extra: Record<string, unknown>): ProviderView {
  return { id, name: id, kind: 'custom', baseUrl: 'https://gw.example.com', models: {}, builtIn: false, hasKey: true, balance: null, ...extra }
}

test('change 4: a provider’s status with every field goes out as condition, content, beganTime, refillTime, spendCap, with each state word renamed', async () => {
  const words: [string, string][] = [['no_credit', 'credit_out'], ['bad_key', 'key_refused'], ['limited', 'capped'], ['down', 'unreachable_now']]
  const views = words.map(([w], i) =>
    view(`p${i}`, { status: { state: w, text: `went ${w}`, since: 1800000000000 + i, resetsAt: 1800000600000 + i, budget: 25 + i } }),
  )
  const r = await rig({ listProviders: () => views })
  try {
    const overview = await r.ask('GET', '/api/overview', { token: D })
    const listed = await r.ask('GET', '/api/backends', { token: D })
    assert.equal(overview.status, 200)
    assert.equal(listed.status, 200)
    for (const backends of [overview.body.backends, listed.body.backends]) {
      words.forEach(([, wire], i) => {
        const standing = backends[i].standing
        assert.deepEqual(Object.keys(standing), ['condition', 'content', 'beganTime', 'refillTime', 'spendCap'])
        assert.deepEqual(standing, {
          condition: wire,
          content: `went ${words[i][0]}`,
          beganTime: 1800000000000 + i,
          refillTime: 1800000600000 + i,
          spendCap: 25 + i,
        })
      })
    }
    // The order is the host's: the same fields given in another order keep that order.
    const shuffled = await rig({ listProviders: () => [view('q', { status: { budget: 1, text: 't', state: 'limited', resetsAt: 2, since: 3 } })] })
    try {
      const b = (await shuffled.ask('GET', '/api/backends', { token: D })).body.backends[0]
      assert.deepEqual(Object.keys(b.standing), ['spendCap', 'content', 'condition', 'refillTime', 'beganTime'])
    } finally {
      await shuffled.close()
    }
    // The store's views are not changed in place: the host still has its own names.
    assert.deepEqual(Object.keys(views[0].status as object), ['state', 'text', 'since', 'resetsAt', 'budget'])
    assert.equal((views[2].status as { state: string }).state, 'limited')
  } finally {
    await r.close()
  }
})

test('change 4: a provider whose own state is limited goes out as capped', async () => {
  const r = await rig({ listProviders: () => [view('p1', { state: 'limited', status: null })] })
  try {
    const listed = await r.ask('GET', '/api/backends', { token: D })
    assert.equal(listed.status, 200)
    assert.equal(listed.body.backends[0].condition, 'capped')
    assert.ok(!('state' in listed.body.backends[0]))
    assert.equal((await r.ask('GET', '/api/overview', { token: D })).body.backends[0].condition, 'capped')
    assert.ok(!listed.text.includes('"limited"'))
  } finally {
    await r.close()
  }
})
