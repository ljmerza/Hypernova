import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost, setMtime, userLine, replyLine, CWD, T0 } from './host.ts'

const DAY = 24 * 60 * 60 * 1000

function convo(prompt: string, reply: string, at = T0): object[] {
  return [userLine('u1', null, prompt, at), replyLine('a1', 'u1', 'm1', reply, at + 1000)]
}

test('change 5: discover leaves out a recent transcript the host calls headless, asking with its id and path, and adds the others as before', () => {
  const s = makeHost()
  try {
    const now = Date.now()
    const headlessPath = s.transcript('hl1', convo('a scripted run', 'done'))
    const personPath = s.transcript('ok1', convo('a real conversation', 'the reply'))
    setMtime(headlessPath, now - 1000)
    setMtime(personPath, now - 2000)
    s.opts.headless = (id) => id === 'hl1'
    s.t.discover()
    assert.equal(s.recs.get('hl1'), undefined, 'no record for the headless run')
    assert.ok(!s.upserts.some((u) => u.id === 'hl1'), 'nothing upserted for it')
    assert.deepEqual(s.headless, [{ id: 'hl1', path: headlessPath }, { id: 'ok1', path: personPath }])
    const r = s.recs.get('ok1')
    assert.ok(r, 'the other transcript is added')
    assert.equal(r.workFolder, CWD)
    assert.equal(r.transcriptPath, personPath)
    assert.equal(r.heading, 'a real conversation')
    assert.equal(r.latestWords, 'the reply')
    assert.equal(r.condition, 'over')
    assert.equal(s.of('startAfterBoot').length, 1, 'startAfterBoot still called once')
  } finally {
    s.close()
  }
})

test('change 5: a managed session with its transcript on disk is listed as before, asked only in the recent-transcripts pass', () => {
  const s = makeHost()
  try {
    const now = Date.now()
    const path = s.transcript('m1', convo('started by the server', 'ok'))
    setMtime(path, now - 1000)
    // An old managed session whose transcript is past the 30 days: never asked.
    const oldPath = s.transcript('m2', convo('old one', 'ok'))
    setMtime(oldPath, now - 40 * DAY)
    s.opts.managed = [
      { id: 'm1', cwd: CWD, createdAt: now - 5000, engine: 'sdk' },
      { id: 'm2', cwd: CWD, createdAt: now - 50 * DAY, engine: 'sdk' },
    ]
    s.t.discover()
    assert.deepEqual(s.headless, [{ id: 'm1', path }], 'asked once, for the recent transcript only')
    const r = s.recs.get('m1')!
    assert.equal(r.startedIn, 'this_app')
    assert.equal(r.transcriptPath, path)
    assert.equal(r.heading, 'started by the server')
    assert.equal(r.condition, 'over', 'the recent pass goes on as before')
    const r2 = s.recs.get('m2')!
    assert.equal(r2.startedIn, 'this_app')
    assert.equal(r2.condition, 'resting')
    assert.equal(r2.transcriptPath, oldPath)
  } finally {
    s.close()
  }
})

test('change 5: discoverOlder leaves out an older transcript the host calls headless, without counting it or resyncing', async () => {
  const s = makeHost()
  try {
    const old = Date.now() - 60 * DAY
    const path = s.transcript('ohl', convo('scripted', 'done'))
    setMtime(path, old)
    s.opts.offered.add(path)
    s.opts.headless = (id) => id === 'ohl'
    assert.equal(await s.t.discoverOlder(), 0)
    assert.equal(s.recs.get('ohl'), undefined)
    assert.deepEqual(s.headless, [{ id: 'ohl', path }])
    assert.equal(s.of('resyncClients').length, 0, 'no resync when the only one was headless')

    const other = s.transcript('ook', convo('a person', 'reply'))
    setMtime(other, old + 1000)
    s.opts.offered.add(other)
    s.headless.length = 0
    assert.equal(await s.t.discoverOlder(), 1, 'only the other one counts')
    assert.ok(s.recs.get('ook'))
    assert.equal(s.recs.get('ohl'), undefined)
    assert.deepEqual(s.headless, [{ id: 'ook', path: other }, { id: 'ohl', path }])
    assert.equal(s.of('resyncClients').length, 1)
  } finally {
    s.close()
  }
})

test('change 5: discoverOlder asks only about transcripts its other checks let through', async () => {
  const s = makeHost()
  try {
    const old = Date.now() - 60 * DAY
    const notOffered = s.transcript('no1', convo('x', 'y'))
    setMtime(notOffered, old)
    const replaced = s.transcript('rp1', convo('x', 'y'))
    setMtime(replaced, old)
    s.opts.offered.add(replaced)
    s.opts.replaced.add('rp1')
    assert.equal(await s.t.discoverOlder(), 0)
    assert.deepEqual(s.headless, [])
  } finally {
    s.close()
  }
})

test('change 5: a transcript with no cwd: the host is asked first, and with false it is still left out for its missing cwd', () => {
  const s = makeHost()
  try {
    const path = s.transcript('nocwd', [
      { type: 'user', uuid: 'u1', parentUuid: null, timestamp: new Date(T0).toISOString(), message: { role: 'user', content: 'hi' } },
    ])
    setMtime(path, Date.now())
    const order: string[] = []
    s.opts.headless = (id) => {
      order.push(`asked ${id}`)
      return false
    }
    const newParseState = s.host.newParseState
    s.host.newParseState = () => {
      order.push('read')
      return newParseState()
    }
    s.t.discover()
    assert.deepEqual(order, ['asked nocwd', 'read'], 'asked before its head is read')
    assert.equal(s.recs.get('nocwd'), undefined, 'left out for its missing cwd')
  } finally {
    s.close()
  }
})

test('change 5: a transcript called headless is not read at all', () => {
  const s = makeHost()
  try {
    const path = s.transcript('hl2', convo('scripted', 'done'))
    setMtime(path, Date.now())
    s.opts.headless = () => true
    let reads = 0
    const newParseState = s.host.newParseState
    s.host.newParseState = () => {
      reads++
      return newParseState()
    }
    s.t.discover()
    assert.equal(reads, 0)
    assert.equal(s.recs.get('hl2'), undefined)
  } finally {
    s.close()
  }
})
