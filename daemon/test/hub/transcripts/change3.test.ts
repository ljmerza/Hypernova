// Change 3: events keep the transcript reader's own names inside the server; the live feed's post.added is the one
// place one leaves, through the host's postOut.

import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeHost, userLine, replyLine, toolUseLine, toolResultLine, systemLine, T0 } from './host.ts'

const keys = (o: object): string[] => Object.keys(o).sort()

test('change 3: a read transcript line keeps the reader\'s names in eventsFor', () => {
  const s = makeHost()
  try {
    const path = s.transcript('k1', [
      systemLine('s0', T0),
      userLine('u1', 's0', 'List the files', T0 + 1),
      replyLine('a1', 'u1', 'm1', 'Listing them now.', T0 + 2),
      toolUseLine('a2', 'a1', 'm2', 'toolu_ls', 'Bash', { command: 'ls -la', description: 'List files' }, T0 + 3),
      toolResultLine('r1', 'a2', 'toolu_ls', 'a.ts\nb.ts', T0 + 503),
    ])
    s.rec('k1', { transcriptPath: path })
    const evs: any[] = s.t.eventsFor('k1')
    assert.deepEqual(evs.map((e) => [e.id, e.kind]), [['u1', 'user'], ['t:m1', 'assistant'], ['toolu_ls', 'tool']])
    assert.deepEqual(evs[0], { id: 'u1', kind: 'user', ts: T0 + 1, text: 'List the files' })
    assert.deepEqual(evs[1], { id: 't:m1', kind: 'assistant', ts: T0 + 2, text: 'Listing them now.', streaming: false })
    const tool = evs[2]
    assert.deepEqual(keys(tool), ['diff', 'durationMs', 'exitCode', 'id', 'input', 'kind', 'name', 'output', 'path', 'status', 'summary', 'toolUseId', 'ts'])
    assert.equal(tool.toolUseId, 'toolu_ls')
    assert.equal(tool.name, 'Bash')
    assert.equal(tool.status, 'done')
    assert.equal(tool.output, 'a.ts\nb.ts')
    assert.equal(tool.exitCode, 0)
    assert.equal(tool.durationMs, 500)
    assert.deepEqual(tool.input, { command: 'ls -la', description: 'List files' })
    // A notice the server makes takes the reader's words too.
    s.t.notice('k1', 'Careful', 'warn')
    const n: any = s.t.eventsFor('k1').at(-1)
    assert.deepEqual(keys(n), ['id', 'kind', 'text', 'tone', 'ts'])
    assert.equal(n.kind, 'notice')
    assert.equal(n.tone, 'warn')
    assert.match(n.id, /^n:/)
  } finally {
    s.close()
  }
})

test('change 3: post.added carries what host.postOut gave, and post.gone names the event\'s id as ref', () => {
  const s = makeHost()
  try {
    const path = s.transcript('k2', [systemLine('s0'), userLine('u1', 's0', 'go'), toolUseLine('a1', 'u1', 'm1', 'toolu_1', 'Read', { file_path: '/a/b.ts' })])
    const r = s.rec('k2', { transcriptPath: path })
    s.t.ensureParsed(r)
    s.sent.length = 0
    s.calls.length = 0
    const given: unknown[] = []
    const real = s.host.postOut
    s.host.postOut = (ev) => {
      const out = real(ev)
      given.push(out)
      return out
    }
    // emitEvent, putEvent (through notice) and the live read each send what postOut gave, for that event.
    s.t.emitEvent('k2', 'toolu_1')
    s.t.notice('k2', 'Saved')
    s.append(path, [toolResultLine('r1', 'a1', 'toolu_1', 'contents')])
    s.t.readQueueNow('k2')
    const added = s.sent.filter((m) => m.topic === 'post.added')
    assert.ok(added.length >= 3)
    assert.equal(added.length, given.length)
    added.forEach((m, i) => {
      assert.deepEqual(keys(m), ['chatRef', 'post', 'topic'])
      assert.equal(m.chatRef, 'k2')
      assert.deepEqual(m.post, given[i], 'the post is what postOut gave')
    })
    const st = r.parse!
    assert.equal(added[0].post.ref, 'toolu_1')
    assert.equal(added[0].post.category, 'tool', 'the stand-in renamed id, kind and ts: the call was made')
    assert.equal('id' in added[0].post, false)
    assert.equal(added.at(-1).post.ref, 'toolu_1')
    assert.equal(added.at(-1).post.status, 'done', 'the read result went out through postOut too')
    assert.equal(added[0].post.status, 'running')
    // The event the reading keeps is not changed by postOut.
    assert.equal(st.byId.get('toolu_1')!.id, 'toolu_1')
    assert.equal((st.byId.get('toolu_1') as any).ref, undefined)
    // post.gone: the event's id as ref.
    const nid = st.events.find((e) => e.kind === 'notice')!.id
    s.t.dropEvent('k2', nid)
    assert.deepEqual(s.sent.at(-1), { topic: 'post.gone', chatRef: 'k2', ref: nid })
  } finally {
    s.close()
  }
})
