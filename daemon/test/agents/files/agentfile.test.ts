// agentFile: the one file a phone may read. Every way out is refused.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openAgentView } from '../../../src/agents/files/view.ts'
import { A1, A2, L, RUN, jsonl, makeHost, put, session, tmp } from './helpers.ts'

const NAME = `agent-${A1}.jsonl`

test('agentFile: flat, in a run folder, further down; the answer is the real path', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const view = openAgentView(host)
    put(path.join(sub, NAME), jsonl(L.task('u1', 'hi')))
    assert.equal(view.agentFile('S1', A1), path.join(sub, NAME))

    put(path.join(sub, 'workflows', RUN, `agent-${A2}.jsonl`))
    assert.equal(view.agentFile('S1', A2), path.join(sub, 'workflows', RUN, `agent-${A2}.jsonl`))

    const A3 = 'a3333333333333333'
    put(path.join(sub, 'x', 'y', `agent-${A3}.jsonl`))
    assert.equal(view.agentFile('S1', A3), path.join(sub, 'x', 'y', `agent-${A3}.jsonl`))

    // A link inside the folder to a file inside it: the real path, not the link's.
    const A4 = 'a4444444444444444'
    put(path.join(sub, 'store', 'real.jsonl'))
    fs.symlinkSync(path.join(sub, 'store', 'real.jsonl'), path.join(sub, `agent-${A4}.jsonl`))
    assert.equal(view.agentFile('S1', A4), path.join(sub, 'store', 'real.jsonl'))

    // A session folder reached through a link: the answer is still the real path.
    const host2 = makeHost()
    fs.symlinkSync(path.join(t.dir, 'proj'), path.join(t.dir, 'projlink'))
    host2.sessions.set('S1', path.join(t.dir, 'projlink', 'S1.jsonl'))
    assert.equal(openAgentView(host2).agentFile('S1', A1), path.join(sub, NAME))
  } finally { t.done() }
})

test('agentFile: the board\'s run decides the only place looked at', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const view = openAgentView(host)
    put(path.join(sub, NAME))
    host.board.set(`S1/${A1}`, { workflowId: RUN, status: 'running', startedAt: host.clock })
    assert.equal(view.agentFile('S1', A1), null) // not in that run's folder
    put(path.join(sub, 'workflows', RUN, NAME))
    assert.equal(view.agentFile('S1', A1), path.join(sub, 'workflows', RUN, NAME))
    // A workflowId that isn't a run id is ignored, never made into a path.
    host.board.set(`S1/${A1}`, { workflowId: '../../..', status: 'running', startedAt: host.clock })
    assert.equal(view.agentFile('S1', A1), path.join(sub, NAME))
  } finally { t.done() }
})

test('agentFile: a non-agent id is refused before anything else', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    put(path.join(t.dir, 'proj', 'S1', 'agent-x.jsonl'), 'secret\n')
    put(path.join(sub, 'agent-..jsonl'), 'secret\n')
    const view = openAgentView(host)
    const bad = ['../../x', '..', '../agent-x', '/etc/passwd', path.join(t.dir, 'proj', 'S1', 'agent-x.jsonl'),
      'a0123456789abcde', 'a0123456789abcdef0', 'A0123456789ABCDEF', '', '.', 'a0123456789abcdef/../..',
      'a0123456789abcdef\0', '%2e%2e%2fx']
    for (const id of bad) {
      host.calls.length = 0
      assert.equal(view.agentFile('S1', id), null, id)
      assert.equal(view.agentEvents('S1', id), null, id)
      assert.deepEqual(host.calls, [], `the host was asked about ${JSON.stringify(id)}`)
    }
    for (const id of [null, undefined, 42, {}, ['a0123456789abcdef']]) {
      assert.equal(view.agentFile('S1', id as unknown as string), null)
      assert.equal(view.agentEvents('S1', id as unknown as string), null)
    }
    assert.deepEqual(host.calls, [])
    assert.equal(host.readers, 0)
  } finally { t.done() }
})

test('agentFile: an unknown session or a missing file is null', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const view = openAgentView(host)
    assert.equal(view.agentFile('S1', A1), null)
    put(path.join(sub, NAME))
    assert.equal(view.agentFile('NOPE', A1), null)
    assert.equal(view.agentFile('S1', A1), path.join(sub, NAME))
    // No subagents folder at all.
    fs.rmSync(path.join(t.dir, 'proj', 'S1'), { recursive: true })
    assert.equal(view.agentFile('S1', A1), null)
  } finally { t.done() }
})

test('agentFile: a link in the folder to a file outside is null, and never read', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const secret = put(path.join(t.dir, 'secret.jsonl'), jsonl(L.task('s', 'SECRET')))
    fs.symlinkSync(secret, path.join(sub, NAME))
    const view = openAgentView(host)
    assert.equal(view.agentFile('S1', A1), null)
    assert.equal(view.agentEvents('S1', A1), null)
    assert.equal(host.lines, 0)
    // Through a relative link with `..` too.
    fs.unlinkSync(path.join(sub, NAME))
    fs.symlinkSync('../../../secret.jsonl', path.join(sub, NAME))
    assert.equal(fs.readFileSync(path.join(sub, NAME), 'utf8'), jsonl(L.task('s', 'SECRET'))) // the link works
    assert.equal(view.agentFile('S1', A1), null)
    assert.equal(view.agentEvents('S1', A1), null)
    assert.equal(host.lines, 0)
  } finally { t.done() }
})

test('agentFile: a link to the main transcript or to the session folder (outside subagents) is null', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub, transcript } = session(t.dir, host)
    fs.writeFileSync(transcript, jsonl(L.task('m', 'MAIN')))
    fs.symlinkSync(transcript, path.join(sub, NAME))
    const view = openAgentView(host)
    assert.equal(view.agentFile('S1', A1), null)
    // A link to the subagents folder itself (not strictly inside): not a file, and the folder itself.
    fs.unlinkSync(path.join(sub, NAME))
    fs.symlinkSync(sub, path.join(sub, NAME))
    assert.equal(view.agentFile('S1', A1), null)
    fs.unlinkSync(path.join(sub, NAME))
    fs.symlinkSync('.', path.join(sub, NAME))
    assert.equal(view.agentFile('S1', A1), null)
    assert.equal(host.lines, 0)
  } finally { t.done() }
})

test('agentFile: a folder linked in from outside is null (as a run, and deeper down)', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    const outside = path.join(t.dir, 'outside')
    put(path.join(outside, NAME), jsonl(L.task('s', 'SECRET')))
    fs.mkdirSync(path.join(sub, 'workflows'))
    fs.symlinkSync(outside, path.join(sub, 'workflows', RUN))
    const view = openAgentView(host)
    // Found by step 2 (links followed there), refused by the real-path check.
    assert.equal(view.agentFile('S1', A1), null)
    host.board.set(`S1/${A1}`, { workflowId: RUN, status: 'done', startedAt: 0 })
    assert.equal(view.agentFile('S1', A1), null)
    assert.equal(view.agentEvents('S1', A1), null)
    host.board.clear()
    fs.unlinkSync(path.join(sub, 'workflows', RUN))
    // Deeper down: the search never enters a linked folder.
    fs.symlinkSync(outside, path.join(sub, 'deep'))
    assert.equal(view.agentFile('S1', A1), null)
    assert.equal(view.agentEvents('S1', A1), null)
    assert.equal(host.lines, 0)
  } finally { t.done() }
})

test('agentFile: a session whose subagents folder is a link out reads the linked folder only', () => {
  // The subagents folder is the boundary; where it really is is the server's business.
  const t = tmp()
  try {
    const host = makeHost()
    const transcript = put(path.join(t.dir, 'proj', 'S1.jsonl'))
    host.sessions.set('S1', transcript)
    const real = path.join(t.dir, 'elsewhere', 'subs')
    put(path.join(real, NAME))
    fs.mkdirSync(path.join(t.dir, 'proj', 'S1'))
    fs.symlinkSync(real, path.join(t.dir, 'proj', 'S1', 'subagents'))
    assert.equal(openAgentView(host).agentFile('S1', A1), path.join(real, NAME))
  } finally { t.done() }
})

test('agentFile: something that is not a regular file is null', () => {
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    fs.mkdirSync(path.join(sub, NAME)) // a folder by that name
    const view = openAgentView(host)
    assert.equal(view.agentFile('S1', A1), null)
    assert.equal(view.agentEvents('S1', A1), null)
  } finally { t.done() }
})

test('agentFile: a host that throws gives null, never an error', () => {
  const host = makeHost()
  host.transcriptPath = () => { throw new Error('nope') }
  assert.equal(openAgentView(host).agentFile('S1', A1), null)
})

test('agentFile: a session id that tries to climb stays the server\'s own transcript path', () => {
  // The session id only stands in for an empty stem; the host's transcript path is what's trusted.
  const t = tmp()
  try {
    const host = makeHost()
    const { sub } = session(t.dir, host)
    put(path.join(sub, NAME))
    host.sessions.set('../..', path.join(t.dir, 'proj', 'S1.jsonl'))
    assert.equal(openAgentView(host).agentFile('../..', A1), path.join(sub, NAME))
  } finally { t.done() }
})
