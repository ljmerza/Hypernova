import { test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdirSync, symlinkSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { makeHost, setMtime, userLine, replyLine, CWD, T0 } from './host.ts'

const DAY = 24 * 60 * 60 * 1000

function convo(prompt: string, reply: string, at = T0): object[] {
  return [userLine('u1', null, prompt, at), replyLine('a1', 'u1', 'm1', reply, at + 1000)]
}

test('rule 5: a big first prompt (one line of 600 KB of pasted images) still gives its session a folder and a title in History', () => {
  const s = makeHost()
  try {
    const image = { type: 'image', source: { type: 'base64', media_type: 'image/png', data: 'A'.repeat(600 * 1024) } }
    const big = {
      type: 'user', uuid: 'u1', parentUuid: null, isSidechain: false, timestamp: new Date(T0).toISOString(),
      message: { role: 'user', content: [{ type: 'text', text: 'Make the header look like this' }, image] },
    }
    // The folder's next line comes after the big one, and far from the end.
    const later: object[] = [{ type: 'system', subtype: 'informational', level: 'info', content: 'x', uuid: 's1', cwd: CWD, timestamp: new Date(T0 + 1).toISOString() }]
    for (let i = 0; i < 400; i++) later.push({ type: 'progress', uuid: `p${i}`, data: 'y'.repeat(300) })
    const path = s.transcript('big1', [big, ...later])
    const now = Date.now()
    setMtime(path, now - 1000)
    s.t.discover()
    const r = s.recs.get('big1')
    assert.ok(r, 'the session is in History')
    assert.equal(r.workFolder, CWD)
    assert.match(r.heading, /^Make the header look like this/)
    assert.equal(r.transcriptPath, path)
    assert.equal(r.condition, 'over')
    assert.equal(r.madeTime, T0, 'created when its first line was written')
    assert.equal(Math.round(r.recentTime / 1000), Math.round((now - 1000) / 1000))
  } finally {
    s.close()
  }
})

test('rule 6: a rename beats the AI\'s title, though Claude Code writes the AI\'s after it (History)', () => {
  const s = makeHost()
  try {
    const path = s.transcript('ren1', [
      ...convo('first prompt', 'the reply'),
      { type: 'ai-title', aiTitle: 'Old AI title' },
      { type: 'custom-title', customTitle: 'My rename' },
      { type: 'ai-title', aiTitle: 'Newer AI title' },
    ])
    setMtime(path, Date.now())
    s.t.discover()
    assert.equal(s.recs.get('ren1')!.heading, 'My rename')
  } finally {
    s.close()
  }
})

test('rule 6: a rename beats the AI\'s title, though Claude Code writes the AI\'s after it (following)', () => {
  const s = makeHost()
  try {
    const path = s.transcript('ren2', convo('first prompt', 'the reply'))
    const r = s.rec('ren2', { transcriptPath: path })
    s.t.ensureParsed(r)
    assert.equal(r.heading, 'first prompt')
    appendFileSync(path, JSON.stringify({ type: 'ai-title', aiTitle: 'AI title' }) + '\n')
    s.t.readQueueNow('ren2')
    assert.equal(r.heading, 'AI title')
    appendFileSync(path, JSON.stringify({ type: 'custom-title', customTitle: 'My rename' }) + '\n')
    appendFileSync(path, JSON.stringify({ type: 'ai-title', aiTitle: 'Later AI title' }) + '\n')
    s.t.readQueueNow('ren2')
    assert.equal(r.heading, 'My rename')
  } finally {
    s.close()
  }
})

test('rule 6: in History a rename far from the end, found by the head reading, still beats an AI title at the end', () => {
  const s = makeHost()
  try {
    const filler: object[] = []
    for (let i = 0; i < 300; i++) filler.push({ type: 'progress', uuid: `p${i}`, data: 'z'.repeat(300) })
    const path = s.transcript('ren3', [
      { type: 'custom-title', customTitle: 'Early rename' },
      ...convo('prompt', 'reply'),
      ...filler,
      { type: 'ai-title', aiTitle: 'AI title at the end' },
    ])
    setMtime(path, Date.now())
    s.t.discover()
    assert.equal(s.recs.get('ren3')!.heading, 'Early rename')
  } finally {
    s.close()
  }
})

test('History takes Claude\'s last words from the newest real reply, and an AI title when there is no rename', () => {
  const s = makeHost()
  try {
    const path = s.transcript('lw1', [
      ...convo('do it', 'first answer'),
      replyLine('a2', 'a1', 'm2', 'the real last words', T0 + 2000),
      { type: 'assistant', uuid: 'a3', isSidechain: true, message: { id: 'm3', model: 'x', content: [{ type: 'text', text: 'side agent' }] } },
      { type: 'assistant', uuid: 'a4', isApiErrorMessage: true, message: { id: 'm4', model: 'x', content: [{ type: 'text', text: 'API error' }] } },
      { type: 'assistant', uuid: 'a5', message: { id: 'm5', model: '<synthetic>', content: [{ type: 'text', text: 'synthetic' }] } },
      { type: 'assistant', uuid: 'a6', message: { id: 'm6', model: 'x', content: [{ type: 'text', text: '   ' }] } },
      { type: 'ai-title', aiTitle: 'Doing it' },
    ])
    setMtime(path, Date.now())
    s.t.discover()
    const r = s.recs.get('lw1')!
    assert.equal(r.latestWords, 'the real last words')
    assert.equal(r.heading, 'Doing it', 'with no rename, the AI title beats the first prompt')
  } finally {
    s.close()
  }
})

test('discover: managed sessions\' states, transcript paths and activity; replaced ones left out', () => {
  const s = makeHost()
  try {
    const created = Date.now() - 10 * DAY
    const termPath = s.transcript('m-term', convo('term prompt', 'r'), '-somewhere-else')
    setMtime(termPath, created + DAY)
    s.opts.managed.push(
      { id: 'm-term', cwd: '/a', createdAt: created, engine: 'term' },
      { id: 'm-sdk', cwd: '/b', createdAt: created, engine: 'sdk' },
      { id: 'm-del', cwd: '/c', createdAt: created },
      { id: 'm-rep', cwd: '/d', createdAt: created },
    )
    s.opts.deleted.add('m-del')
    s.opts.replaced.add('m-rep')
    s.opts.sdk.add('m-sdk')
    s.t.discover()
    const term = s.recs.get('m-term')!
    assert.equal(term.condition, 'over')
    assert.equal(term.startedIn, 'this_app')
    assert.equal(term.transcriptPath, termPath, 'wherever Claude Code wrote it')
    assert.equal(Math.round(term.recentTime), Math.round(created + DAY))
    const sdk = s.recs.get('m-sdk')!
    assert.equal(sdk.condition, 'resting')
    assert.equal(sdk.recentTime, created)
    const sdkPatch = s.upserts.find((u) => u.id === 'm-sdk')!.patch
    assert.equal('transcriptPath' in sdkPatch, false, 'no transcript found: no path')
    assert.equal(s.recs.get('m-del')!.condition, 'over')
    assert.equal(s.recs.has('m-rep'), false)
  } finally {
    s.close()
  }
})

test('discover: only the 300 newest transcripts of the last 30 days, without replaced or hidden ones', () => {
  const s = makeHost()
  try {
    const now = Date.now()
    for (let i = 0; i < 302; i++) {
      const p = s.transcript(`s${String(i).padStart(3, '0')}`, convo(`prompt ${i}`, 'r'))
      setMtime(p, now - (i + 1) * 60_000)
    }
    const old = s.transcript('old', convo('old one', 'r'))
    setMtime(old, now - 31 * DAY)
    const hidden = s.transcript('hid', [{ ...userLine('u1', null, 'mine'), cwd: '/server/own' }])
    setMtime(hidden, now)
    s.opts.hidden.add('/server/own')
    s.opts.replaced.add('s005')
    const nocwd = s.transcript('nocwd', [{ type: 'ai-title', aiTitle: 'x' }])
    setMtime(nocwd, now)
    s.t.discover()
    assert.equal(s.recs.has('old'), false, 'older than 30 days')
    assert.equal(s.recs.has('hid'), false, 'the server\'s own folder')
    assert.equal(s.recs.has('nocwd'), false, 'no folder')
    assert.equal(s.recs.has('s005'), false, 'replaced')
    assert.equal(s.recs.has('s296'), true)
    // The 300 newest are hid, nocwd and s000…s297; s298 onwards are past the limit.
    assert.equal(s.recs.has('s297'), true)
    assert.equal(s.recs.has('s298'), false)
    assert.equal(s.recs.size, 297)
  } finally {
    s.close()
  }
})

test('discover: the same id in two folders is the one written last', () => {
  const s = makeHost()
  try {
    const a = s.transcript('dup', [{ ...userLine('u1', null, 'older copy'), cwd: '/older' }], '-a')
    const b = s.transcript('dup', [{ ...userLine('u1', null, 'newer copy'), cwd: '/newer' }], '-b')
    setMtime(a, Date.now() - 1000)
    setMtime(b, Date.now() - 500)
    mkdirSync(join(s.claudeDir, 'projects', 'unreadable-file-not-folder'), { recursive: true })
    writeFileSync(join(s.claudeDir, 'projects', 'stray.jsonl'), 'x')
    s.t.discover()
    assert.equal(s.recs.get('dup')!.workFolder, '/newer')
    assert.equal(s.recs.get('dup')!.transcriptPath, b)
  } finally {
    s.close()
  }
})

test('only regular files are read: in History a transcript that is a link is not read', () => {
  const s = makeHost()
  try {
    const real = join(s.root, 'real.jsonl')
    writeFileSync(real, JSON.stringify(userLine('u1', null, 'through a link')) + '\n')
    mkdirSync(join(s.claudeDir, 'projects', '-x'), { recursive: true })
    symlinkSync(real, join(s.claudeDir, 'projects', '-x', 'linked.jsonl'))
    s.t.discover()
    assert.equal(s.recs.has('linked'), false)
  } finally {
    s.close()
  }
})

test('discover: startAfterBoot gets lastActivity (ended, not SDK, not deleted) and termSessions (term, not deleted)', () => {
  const s = makeHost()
  try {
    s.opts.managed.push(
      { id: 't1', cwd: '/a', createdAt: 100, engine: 'term' },
      { id: 't2', cwd: '/a', createdAt: 100, engine: 'term' },
      { id: 'k1', cwd: '/a', createdAt: 100, engine: 'sdk' },
    )
    s.opts.deleted.add('t2')
    s.opts.sdk.add('k1')
    s.t.discover()
    const [[lastActivity, termSessions]] = s.of('startAfterBoot') as [[(id: string) => number | undefined, () => string[]]]
    assert.equal(lastActivity('t1'), 100)
    assert.equal(lastActivity('t2'), undefined, 'deleted')
    s.recs.get('k1')!.condition = 'over'
    assert.equal(lastActivity('k1'), undefined, 'SDK')
    s.recs.get('t1')!.condition = 'resting'
    assert.equal(lastActivity('t1'), undefined, 'not ended')
    assert.equal(lastActivity('nobody'), undefined)
    assert.deepEqual(termSessions(), ['t1'])
  } finally {
    s.close()
  }
})

test('an SDK session found in History that is not deleted keeps its state', () => {
  const s = makeHost()
  try {
    const p = s.transcript('sdk1', convo('sdk prompt', 'r'))
    setMtime(p, Date.now())
    s.opts.sdk.add('sdk1')
    s.t.discover()
    assert.equal(s.recs.get('sdk1')!.condition, 'resting')
  } finally {
    s.close()
  }
})

test('discoverOlder adds only offered or deleted transcripts, quietly, with one resync, and counts them', async () => {
  const s = makeHost()
  try {
    const now = Date.now()
    const paths: Record<string, string> = {}
    for (let i = 0; i < 45; i++) {
      const id = `o${String(i).padStart(2, '0')}`
      paths[id] = s.transcript(id, convo(`old ${i}`, 'r'))
      setMtime(paths[id], now - 40 * DAY - i * 1000)
    }
    s.opts.offered.add(paths.o01)
    s.opts.offered.add(paths.o30)
    s.opts.offered.add(paths.o44)
    s.opts.deleted.add('o02')
    s.opts.offered.add(paths.o03)
    s.opts.replaced.add('o03')
    s.opts.offered.add(paths.o04)
    s.rec('o04', { heading: 'held already' })
    s.sent.length = 0
    s.upserts.length = 0
    let yielded = false
    setImmediate(() => {
      yielded = true
    })
    const added = await s.t.discoverOlder()
    assert.equal(added, 4)
    assert.ok(yielded, 'it yields to the event loop')
    assert.deepEqual([...s.recs.keys()].sort(), ['o01', 'o02', 'o04', 'o30', 'o44'])
    assert.equal(s.recs.get('o04')!.heading, 'held already')
    assert.ok(s.upserts.length >= 4 && s.upserts.every((u) => u.quiet), 'quietly')
    assert.deepEqual(s.sent, [])
    assert.equal(s.of('resyncClients').length, 1)
    assert.equal(s.recs.get('o02')!.condition, 'over')
    assert.equal(s.recs.get('o01')!.heading, 'old 1')

    assert.equal(await s.t.discoverOlder(), 0)
    assert.equal(s.of('resyncClients').length, 1, 'none added: no resync')
  } finally {
    s.close()
  }
})

test('hasTranscript: its path exists, or some project folder has <id>.jsonl', () => {
  const s = makeHost()
  try {
    const a = s.rec('h1', { transcriptPath: join(s.root, 'nowhere.jsonl') })
    assert.equal(s.t.hasTranscript(a), false)
    s.transcript('h1', [], '-moved')
    assert.equal(s.t.hasTranscript(a), true)
    const p = join(s.root, 'direct.jsonl')
    writeFileSync(p, '')
    const b = s.rec('h2', { transcriptPath: p })
    assert.equal(s.t.hasTranscript(b), true)
  } finally {
    s.close()
  }
})

test('carryClearedTitle carries the title on when the new session has none of its own', () => {
  const s = makeHost()
  try {
    s.rec('from', { heading: 'Refactor the parser' })
    const to = s.rec('to', { transcriptPath: join(s.root, 'none.jsonl') })
    s.t.ensureParsed(to)
    s.upserts.length = 0
    s.t.carryClearedTitle('from', 'to')
    assert.equal(to.heading, 'Refactor the parser')
    assert.equal(s.upserts.length, 1)
    s.t.carryClearedTitle('from', 'to')
    assert.equal(s.upserts.length, 1, 'same title: nothing')
    s.t.carryClearedTitle('from', 'missing')
    s.t.carryClearedTitle('missing', 'to')
    assert.equal(s.upserts.length, 1)
  } finally {
    s.close()
  }
})

test('carryClearedTitle leaves a new session that has a title of its own', () => {
  const s = makeHost()
  try {
    s.rec('from', { heading: 'Refactor the parser' })
    const p = s.transcript('to', [userLine('u1', null, 'a brand new topic')])
    const to = s.rec('to', { transcriptPath: p })
    s.t.ensureParsed(to)
    s.upserts.length = 0
    s.t.carryClearedTitle('from', 'to')
    assert.equal(to.heading, 'a brand new topic')
    assert.deepEqual(s.upserts, [])
  } finally {
    s.close()
  }
})
