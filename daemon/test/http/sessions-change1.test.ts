// Change 1: the wire's new names. The terminal ticket's answer, and the old paths no longer this piece's.
import assert from 'node:assert/strict'
import { afterEach, beforeEach, test } from 'node:test'
import { err, oldShape, rig, type Rig } from './sessions-harness.ts'

let r: Rig
beforeEach(async () => { r = await rig() })
afterEach(async () => { await r.close() })

test('change 1: the terminal ticket’s answer has the new keys and the new socket address', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('termOf', () => 'term-id')
  r.fake.set('terminalTicket', () => 'ticket')
  const res = await r.ask('POST', '/api/chats/s1/tty', { as: 'phone1' })
  assert.equal(res.status, 200)
  // exactly the contract fixture (wire/after/rest-session-terminal.json)
  assert.deepEqual(res.body, { ttyRef: 'term-id', link: '/api/ttys/term-id/live?pass=ticket' })
  const link = new URL(res.body.link, 'http://x')
  assert.equal(link.pathname, '/api/ttys/term-id/live')
  assert.deepEqual([...link.searchParams.keys()], ['pass'])
  // a ticket can't add a parameter of its own
  r.fake.set('terminalTicket', () => 'a&ticket=b')
  const odd = new URL((await r.ask('POST', '/api/chats/s1/tty', { as: 'phone1' })).body.link, 'http://x')
  assert.deepEqual([...odd.searchParams.entries()], [['pass', 'a&ticket=b']])
})

test('change 1: an old /v1/… or /v2/… path is not answered by this piece', async () => {
  r.fake.addSession({ ref: 's1' })
  r.fake.set('termOf', () => 't1')
  r.fake.set('claudeAgentsOn', () => true)
  const old: [string, string][] = [
    ['GET', '/v1/sessions/s1/events'], ['POST', '/v1/sessions/s1/terminal'], ['POST', '/v1/sessions/s1/interrupt'],
    ['POST', '/v1/sessions/s1/open'], ['POST', '/v1/sessions/s1/menu'], ['POST', '/v1/sessions/s1/mode'],
    ['POST', '/v1/sessions/s1/rename'], ['POST', '/v1/sessions/s1/stop'], ['POST', '/v1/sessions/s1/respawn'],
    ['POST', '/v1/sessions/s1/restart'], ['DELETE', '/v1/sessions/s1'], ['GET', '/v1/sessions/s1/mcp'],
    ['GET', '/v1/sessions/s1/mcp/live'], ['POST', '/v1/sessions/s1/mcp/live'], ['GET', '/v1/sessions/s1/mcp/live/tools'],
    ['GET', '/v1/sessions/s1/agents'], ['GET', '/v1/sessions/s1/agents/ab12/events'], ['GET', '/v1/sessions/s1/usage'],
    ['GET', '/v1/sessions/s1/todos'], ['POST', '/v1/sessions/s1/rewind'], ['GET', '/v1/sessions/s1/changes'],
    ['GET', '/v1/sessions/s1/changes/diff'], ['GET', '/v1/sessions/s1/permissions'], ['GET', '/v1/sessions/s1/btw'],
    ['POST', '/v1/sessions/s1/btw'], ['POST', '/v1/sessions/s1/switch/preview'], ['POST', '/v1/sessions/s1/switch'],
    ['POST', '/v1/sessions/s1/auto-continue'], ['GET', '/v1/sessions/s1/blocked'], ['POST', '/v1/sessions/s1/blocked/b1/retry'],
    ['DELETE', '/v1/sessions/s1/blocked/b1'], ['POST', '/v1/sessions/s1/allow'], ['PUT', '/v1/sessions/s1/held/h1'],
    ['DELETE', '/v1/sessions/s1/held/h1'], ['DELETE', '/v1/sessions/s1/queue/q1'], ['POST', '/v1/sessions/s1/queue/q1/edit'],
    ['POST', '/v1/approvals/a1'], ['POST', '/v1/jobs/respawn'],
    ['GET', '/v2/deferred'], ['POST', '/v2/deferred'], ['POST', '/v2/deferred/paused'], ['PUT', '/v2/deferred/d1'],
    ['DELETE', '/v2/deferred/d1'], ['POST', '/v2/deferred/d1/retry'], ['POST', '/v2/deferred/d1/send-now'],
    ['GET', '/v1/terms/t1/ws'],
  ]
  for (const [m, p] of old) {
    const res = await r.ask(m, p, { as: 'phone1', body: { decision: 'allow', ids: ['a'], text: 'x', sessionId: 's1', when: 'idle' } })
    // the route resolved false: the front door's own 404, in today's shape (another piece answers these for old apps)
    assert.deepEqual(err(res), { status: 404, code: 'not_found', message: 'Unknown endpoint.' }, `${m} ${p}`)
    assert.ok(oldShape(res), `${m} ${p}`)
  }
  assert.deepEqual(r.fake.calls, [], 'no host function was called for an old path')
})
