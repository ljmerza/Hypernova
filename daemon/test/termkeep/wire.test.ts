import { scratch } from './env.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import {
  FRAME_BYTES, FRAME_JSON, FrameReader, packFrame, packJson, agentEnv, freshKeeperId, codexTuiArgsFor, codexBridgePathOf,
  agentBusy, socketPathOf, metaPathOf, termsDir,
} from '../../src/termkeep/wire.ts'
import { agentConfigDir } from '../../src/termkeep/host.ts'
import { workDir } from './helpers.ts'

function collect(): { frames: [number, Buffer][]; reader: FrameReader } {
  const frames: [number, Buffer][] = []
  return { frames, reader: new FrameReader((t, p) => frames.push([t, p])) }
}

test('terms folder is created 0700 and paths live in it', () => {
  assert.equal(termsDir, path.join(scratch, 'terms'))
  assert.equal(fs.statSync(termsDir).mode & 0o777, 0o700)
  assert.equal(metaPathOf('abc'), path.join(termsDir, 'abc.json'))
  assert.equal(socketPathOf('abc'), path.join(termsDir, 'abc.sock'))
  assert.equal(codexBridgePathOf('abc'), path.join(termsDir, 'abc.cx.sock'))
})

test('packFrame layout', () => {
  const f = packFrame(FRAME_BYTES, 'hé')
  assert.deepEqual([...f.subarray(0, 5)], [1, 0, 0, 0, 3])
  assert.equal(f.subarray(5).toString('utf8'), 'hé')
  const j = packJson({ t: 'x' })
  assert.equal(j[0], FRAME_JSON)
  assert.deepEqual(JSON.parse(j.subarray(5).toString()), { t: 'x' })
})

test('round trip, split at every boundary', () => {
  const frames = [packFrame(1, 'hello'), packJson({ t: 'state', n: 1 }), packFrame(1, Buffer.alloc(0)), packFrame(7, 'zz'), packFrame(1, '✳ ünï')]
  const all = Buffer.concat(frames)
  for (let i = 0; i <= all.length; i++) {
    for (const j of [i, Math.min(all.length, i + 3), all.length]) {
      const { frames: got, reader } = collect()
      reader.push(all.subarray(0, i))
      reader.push(all.subarray(i, j))
      reader.push(all.subarray(j))
      assert.equal(got.length, 5, `split ${i}/${j}`)
      assert.equal(got[0][1].toString(), 'hello')
      assert.deepEqual(JSON.parse(got[1][1].toString()), { t: 'state', n: 1 })
      assert.equal(got[2][1].length, 0)
      assert.equal(got[3][0], 7)
      assert.equal(got[4][1].toString(), '✳ ünï')
    }
  }
  // one byte at a time
  const { frames: got, reader } = collect()
  for (const b of all) reader.push(Buffer.from([b]))
  assert.equal(got.length, 5)
})

test('several frames in one chunk', () => {
  const { frames, reader } = collect()
  reader.push(Buffer.concat([packFrame(1, 'a'), packFrame(1, 'b'), packFrame(2, '{}')]))
  assert.deepEqual(frames.map(f => [f[0], f[1].toString()]), [[1, 'a'], [1, 'b'], [2, '{}']])
})

test('zero-length payload', () => {
  const { frames, reader } = collect()
  reader.push(packFrame(1, ''))
  assert.equal(frames.length, 1)
  assert.equal(frames[0][1].length, 0)
})

test('oversized header throws; exactly 32 MiB header does not', () => {
  const { reader } = collect()
  const head = Buffer.alloc(5)
  head[0] = 1
  head.writeUInt32BE(32 * 1024 * 1024 + 1, 1)
  assert.throws(() => reader.push(head))
  const ok = collect()
  head.writeUInt32BE(32 * 1024 * 1024, 1)
  ok.reader.push(head)
  assert.equal(ok.frames.length, 0)
  assert.throws(() => packFrame(1, Buffer.alloc(32 * 1024 * 1024 + 1)))
})

const REMOVED = [
  'CLAUDECODE', 'CLAUDE_CODE_SESSION_ID', 'CLAUDE_CODE_CHILD_SESSION', 'CLAUDE_CODE_MESSAGING_SOCKET', 'CLAUDE_CODE_MESSAGING_TOKEN',
  'CLAUDE_PID', 'CLAUDE_CODE_ENTRYPOINT', 'CLAUDE_CODE_SESSION_ATTENDED', 'CLAUDE_EFFORT', 'CLAUDE_CODE_EXECPATH',
]

test('agentEnv removes, forces and layers', () => {
  const base: NodeJS.ProcessEnv = { KEEP: '1', UNDEF: undefined, HYPERNOVA_X: 'a', HYPERNOVA_TERM: 'old', TERM: 'dumb', CLAUDE_CODE_OTHER: 'kept' }
  for (const k of REMOVED) base[k] = 'x'
  const e = agentEnv(base, 'id1')
  for (const k of REMOVED) assert.equal(k in e, false, k)
  assert.equal('HYPERNOVA_X' in e, false)
  assert.equal('UNDEF' in e, false)
  assert.equal(e.KEEP, '1')
  assert.equal(e.CLAUDE_CODE_OTHER, 'kept')
  assert.equal(e.TERM, 'xterm-256color')
  assert.equal(e.COLORTERM, 'truecolor')
  assert.equal(e.LANG, 'en_US.UTF-8')
  assert.equal(e.HYPERNOVA_TERM, 'id1')

  const e2 = agentEnv({ COLORTERM: '24bit', LANG: 'de_DE.UTF-8' }, 'id2', { TERM: 'xterm', HYPERNOVA_TERM: 'nope', NEW: 'n', LANG: 'C' })
  assert.equal(e2.COLORTERM, '24bit')
  assert.equal(e2.TERM, 'xterm')
  assert.equal(e2.LANG, 'C')
  assert.equal(e2.NEW, 'n')
  assert.equal(e2.HYPERNOVA_TERM, 'id2')
  assert.equal(agentEnv({ LANG: 'de_DE.UTF-8' }, 'x').LANG, 'de_DE.UTF-8')
})

test('freshKeeperId shape', () => {
  const ids = new Set<string>()
  for (let i = 0; i < 200; i++) {
    const id = freshKeeperId()
    assert.match(id, /^[0-9a-f]{10}$/)
    ids.add(id)
  }
  assert.ok(ids.size > 190)
})

test('codexTuiArgsFor', () => {
  const r = ['--remote', `unix://${codexBridgePathOf('k1')}`]
  assert.deepEqual(codexTuiArgsFor('k1', [], '/w'), [...r, '--cd', '/w'])
  assert.deepEqual(codexTuiArgsFor('k1', ['hi there'], '/w'), [...r, '--cd', '/w', 'hi there'])
  assert.deepEqual(codexTuiArgsFor('k1', ['resume', 'abc', '-m', 'x'], '/w'), ['resume', ...r, '--cd', '/w', 'abc', '-m', 'x'])
  assert.deepEqual(codexTuiArgsFor('k1', ['fork', 'abc'], '/w'), ['fork', ...r, '--cd', '/w', 'abc'])
  assert.deepEqual(codexTuiArgsFor('k1', ['-C', '/x'], '/w'), [...r, '-C', '/x'])
  assert.deepEqual(codexTuiArgsFor('k1', ['--cd', '/x'], '/w'), [...r, '--cd', '/x'])
  assert.deepEqual(codexTuiArgsFor('k1', ['resume', '--cd=/x'], '/w'), ['resume', ...r, '--cd=/x'])
})

test('agentBusy', () => {
  const dir = path.join(agentConfigDir, 'sessions')
  fs.mkdirSync(dir, { recursive: true })
  fs.writeFileSync(path.join(dir, '901.json'), JSON.stringify({ status: 'busy' }))
  fs.writeFileSync(path.join(dir, '902.json'), JSON.stringify({ status: 'idle' }))
  fs.writeFileSync(path.join(dir, '903.json'), '{not json')
  fs.writeFileSync(path.join(dir, '904.json'), 'null')
  assert.equal(agentBusy(901), true)
  assert.equal(agentBusy(902), false)
  assert.equal(agentBusy(903), false)
  assert.equal(agentBusy(904), false)
  assert.equal(agentBusy(905), false)
  assert.equal(agentBusy(null), false)
  assert.equal(agentBusy(undefined), false)
})

test('socket path falls back to a short private folder when the terms folder is long', () => {
  const long = path.join(scratch, 'x'.repeat(90))
  const code = `const w = await import(${JSON.stringify(path.join(workDir, 'wire.ts'))});
    console.log(JSON.stringify([w.socketPathOf('abcdef0123'), w.codexBridgePathOf('abcdef0123'), w.metaPathOf('abcdef0123')]))`
  const r = spawnSync(process.execPath, ['--input-type=module', '-e', code], {
    env: { ...process.env, HYPERNOVA_SUPPORT: long }, encoding: 'utf8',
  })
  assert.equal(r.status, 0, r.stderr)
  const [sock, cx, meta] = JSON.parse(r.stdout)
  const d = `/tmp/hypernova-${process.getuid!()}`
  assert.equal(sock, `${d}/abcdef0123.sock`)
  assert.equal(cx, `${d}/abcdef0123.cx.sock`)
  assert.equal(meta, path.join(long, 'terms', 'abcdef0123.json'))
  const st = fs.statSync(d)
  assert.equal(st.mode & 0o077, 0)

  // a short one stays in terms
  const r2 = spawnSync(process.execPath, ['--input-type=module', '-e', code], {
    env: { ...process.env, HYPERNOVA_SUPPORT: path.join(scratch, 's') }, encoding: 'utf8',
  })
  assert.equal(JSON.parse(r2.stdout)[0], path.join(scratch, 's', 'terms', 'abcdef0123.sock'))
})
