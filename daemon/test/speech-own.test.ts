// The server's own speech recogniser: its files fetched and checked (speech/files.ts), its process kept (speech/engine.ts),
// and which recogniser a take gets (speech.ts). Small archives and a stand-in process: nothing is downloaded.
import { after, test, type TestContext } from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { EventEmitter } from 'node:events'
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { engineLimits, speechEngine } from '../src/speech/engine.ts'
import { NEEDS, piecesFor, speechFiles, type Piece } from '../src/speech/files.ts'
import { openSpeech } from '../src/speech.ts'

const root = mkdtempSync(join(tmpdir(), 'hn-own-'))
after(() => rmSync(root, { recursive: true, force: true }))
let n = 0
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms))
const until = async (what: string, is: () => boolean) => { for (let i = 0; i < 600; i++) { if (is()) return; await sleep(5) } assert.fail(what) }

/** An archive as the makers' are: one folder, with [text] in `inner/file`. */
function archive(name: string, text: string, how: 'z' | 'j'): Buffer {
  const at = join(root, `make${++n}`)
  mkdirSync(join(at, name, 'inner'), { recursive: true })
  writeFileSync(join(at, name, 'inner', 'file'), text)
  execFileSync('python3', ['-I', '-c', 'import sys,tarfile\nt=tarfile.open(sys.argv[1],"w:"+sys.argv[2])\nt.add(sys.argv[3],sys.argv[4])\nt.close()', join(at, 'a'), how === 'z' ? 'gz' : 'bz2', join(at, name), name])
  return readFileSync(join(at, 'a'))
}
const one = archive('package', 'engine', 'z')
const two = archive('model-v2', 'model', 'j')
const pieces = (): Piece[] => [
  { url: 'https://a.test/engine.tgz', bytes: one.length, algorithm: 'sha512', digest: createHash('sha512').update(one).digest('base64'), into: 'node_modules/engine' },
  { url: 'https://b.test/model.tar.bz2', bytes: two.length, algorithm: 'sha256', digest: createHash('sha256').update(two).digest('hex'), into: 'model' },
]
function files(o: { serve?: Record<string, Buffer | number>; memory?: number; disk?: number; pieces?: Piece[] | null; tar?: string } = {}) {
  const serve: Record<string, Buffer | number> = { 'https://a.test/engine.tgz': one, 'https://b.test/model.tar.bz2': two, ...o.serve }
  const asked: string[] = []
  const dir = join(root, `own${++n}`)
  const f = speechFiles({
    dir, tar: o.tar, pieces: o.pieces !== undefined ? o.pieces : pieces(), memory: () => o.memory ?? 16 * 2 ** 30, freeDisk: () => o.disk ?? 50 * 2 ** 30, log: () => {},
    fetch: (async (url: string) => { asked.push(url); const a = serve[url]!; return typeof a === 'number' ? new Response('no', { status: a }) : new Response(new Uint8Array(a)) }) as unknown as typeof fetch,
  })
  return { f, dir, asked }
}

test('it is fetched, checked and put in place, once', async () => {
  const { f, asked } = files()
  assert.deepEqual(f.state(), { condition: 'absent', got: 0, bytes: one.length + two.length, cannot: null, trouble: null })
  f.start()
  f.start()
  assert.equal(f.state().condition, 'fetching')
  assert.equal(f.ready(), false)
  await f.settled()
  assert.equal(f.state().condition, 'ready')
  assert.equal(f.state().got, one.length + two.length)
  assert.equal(readFileSync(join(f.home, 'node_modules', 'engine', 'inner', 'file'), 'utf8'), 'engine')
  assert.equal(readFileSync(join(f.home, 'model', 'inner', 'file'), 'utf8'), 'model')
  f.start()
  assert.equal(asked.length, 2, 'nothing is fetched twice')
  await f.remove()
  assert.equal(f.state().condition, 'absent')
})

test('a system whose tar can’t read it (no bzip2) unpacks it all the same, and one that can’t at all says so', async () => {
  const { f } = files({ tar: 'false' })
  f.start()
  await f.settled()
  assert.equal(f.state().trouble, null)
  assert.equal(readFileSync(join(f.home, 'model', 'inner', 'file'), 'utf8'), 'model')
  const junk = Buffer.from('not an archive')
  const bad = files({ serve: { 'https://b.test/model.tar.bz2': junk }, pieces: pieces().map((p) => (p.into === 'model' ? { ...p, bytes: junk.length, digest: createHash('sha256').update(junk).digest('hex') } : p)) })
  bad.f.start()
  await bad.f.settled()
  assert.match(bad.f.state().trouble!, /couldn’t be unpacked/)
})

test('a file that isn’t the one it should be, is cut off, or isn’t there: nothing is kept, and it says why', async () => {
  const other = Buffer.from(two)
  other[40]! ^= 1
  for (const [serve, why] of [[other, /isn’t the file it should be/], [two.subarray(0, 50), /cut off/], [Buffer.concat([two, two]), /bigger/], [503, /b\.test answered 503/]] as const) {
    const { f, dir } = files({ serve: { 'https://b.test/model.tar.bz2': serve } })
    f.start()
    await f.settled()
    assert.equal(f.state().condition, 'absent')
    assert.match(f.state().trouble!, why)
    assert.deepEqual(readdirSync(dir), [])
  }
})

test('a server it can’t run on says so and fetches nothing', async () => {
  for (const o of [{ memory: NEEDS.memory - 1 }, { pieces: null }]) {
    const { f, asked } = files(o)
    assert.ok(f.state().cannot)
    f.start()
    assert.equal(f.state().condition, 'absent')
    assert.deepEqual(asked, [])
  }
  const full = files({ disk: NEEDS.disk - 1 })
  full.f.start()
  await full.f.settled()
  assert.match(full.f.state().trouble!, /too little room/)
  assert.deepEqual(full.asked, [])
  assert.equal(piecesFor('freebsd-x64'), null)
  for (const s of ['linux-x64', 'linux-arm64', 'darwin-arm64', 'darwin-x64']) assert.ok(piecesFor(s)!.every((p) => p.bytes > 0 && p.url.startsWith('https://')), s)
})

test('stopped on the way, it leaves nothing and is no failure', async () => {
  const { f, dir } = files()
  f.start()
  await f.remove()
  assert.deepEqual([f.state().condition, f.state().trouble, existsSync(dir)], ['absent', null, false])
})

/** A stand-in for reader.ts: says how much it was given; [how] can have it die or hang. */
function engine(t: TestContext, how = '') {
  const script = join(root, `reader${++n}.mjs`)
  const starts = join(root, `starts${n}`)
  writeFileSync(script, `import { appendFileSync } from 'node:fs'
appendFileSync(${JSON.stringify(starts)}, 'x')
process.on('message', ({ id, pcm }) => { ${how}; setTimeout(() => process.send({ id, words: ' heard   ' + pcm.length }), 5) })
process.on('disconnect', () => process.exit(0))
process.send({ ready: true })`)
  const e = speechEngine({ home: root, script, threads: 1, log: () => {} })
  t.after(() => e.stop())
  return { e, starts: () => readFileSync(starts, 'utf8').length }
}

test('one process reads for all, in order, and rests when nobody needs it', async (t) => {
  const { e, starts } = engine(t)
  assert.equal(e.running(), false)
  assert.deepEqual(await Promise.all([10, 20, 30].map((k) => e.read(Buffer.alloc(k)))), ['heard 10', 'heard 20', 'heard 30'])
  assert.equal(starts(), 1)
  const rest = engineLimits.restMs
  t.after(() => { engineLimits.restMs = rest })
  engineLimits.restMs = 30
  await e.read(Buffer.alloc(2))
  await until('it rests', () => !e.running())
  assert.equal(await e.read(Buffer.alloc(4)), 'heard 4', 'and starts again when wanted')
  assert.equal(starts(), 2)
})

test('a reading nobody waits for any more isn’t done, and one that kills the process fails alone', async (t) => {
  const { e } = engine(t, 'if (pcm.length === 666) process.exit(3)')
  const gone = new AbortController()
  const first = e.read(Buffer.alloc(8))
  const dropped = e.read(Buffer.alloc(9), gone.signal)
  gone.abort()
  assert.equal(await first, 'heard 8')
  await assert.rejects(dropped, /stopped/)
  await assert.rejects(e.read(Buffer.alloc(666)), /exited \(3\)/)
  assert.equal(await e.read(Buffer.alloc(5)), 'heard 5')
})

test('one that hangs is ended, and the next reading gets a new one', async (t) => {
  const { e, starts } = engine(t, 'if (pcm.length === 7) return')
  const read = engineLimits.readMs
  t.after(() => { engineLimits.readMs = read })
  engineLimits.readMs = 60
  await assert.rejects(e.read(Buffer.alloc(7)), /too long/)
  engineLimits.readMs = read
  assert.equal(await e.read(Buffer.alloc(6)), 'heard 6')
  assert.equal(starts(), 2)
})

class Ws extends EventEmitter {
  OPEN = 1
  readyState = 1
  sent: any[] = []
  send(t: string) { this.sent.push(JSON.parse(t)) }
  close() { if (this.readyState === 1) { this.readyState = 3; this.emit('close', 1000, Buffer.alloc(0)) } }
  terminate() { this.close() }
}
function server(t: TestContext, has: boolean) {
  const { e } = engine(t)
  let ready = has
  const s = openSpeech({
    at: () => '127.0.0.1:1', setAt() {}, log() {}, engine: e,
    files: { ready: () => ready, state: () => ({ condition: ready ? 'ready' : 'absent', got: 0, bytes: 9, cannot: has ? null : 'Too small.', trouble: null }), start: () => { ready = true }, remove: async () => { ready = false } },
  })
  const ask = async (method: string, path = '/api/speech', body: unknown = null) => {
    let out: any
    const res = { writeHead: () => res, setHeader() {}, getHeader() {}, end(x: any) { out = JSON.parse(String(x)) } }
    const took = await s.route({ path, method, body: async () => body, res, req: { headers: {} } } as any)
    return took ? out : null
  }
  return { s, e, ask }
}

test('with no recogniser here already, the server’s own reads a take', async (t) => {
  const { s, e, ask } = server(t, true)
  assert.deepEqual(await ask('GET'), { at: '127.0.0.1:1', isReady: true, by: 'own', model: { condition: 'ready', got: 0, bytes: 9, cannot: null, trouble: null } })
  assert.equal(e.running(), false, 'asking about it doesn’t start it')
  const ws = new Ws()
  s.live(ws as any)
  await until('it’s loading before there’s sound', () => e.running())
  ws.emit('message', Buffer.alloc(32_000, 1), true)
  ws.emit('message', Buffer.from('{"topic":"speech.done"}'), false)
  await until('the end', () => ws.sent.some((m) => m.topic === 'speech.over'))
  assert.equal(ws.sent.at(-1).words, 'heard 32000')
  assert.equal((await ask('PUT', '/api/speech/model', { isWanted: false })).isReady, false)
  assert.equal(e.running(), false)
})

test('with neither, a take is refused at once, and a server too small can’t have it', async (t) => {
  const { s, ask } = server(t, false)
  const ws = new Ws()
  s.live(ws as any)
  await until('it says so', () => ws.sent.some((m) => m.topic === 'speech.failed'))
  assert.equal((await ask('GET')).by, null)
  await assert.rejects(ask('PUT', '/api/speech/model', { isWanted: true }), (e: any) => e.code === 'speech_cannot' && e.status === 409)
  await assert.rejects(ask('PUT', '/api/speech/model', {}), (e: any) => e.code === 'setting_wrong')
  for (const m of ['GET', 'POST', 'DELETE']) assert.equal(await ask(m, '/api/speech/model'), null)
})
