import { test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, mkdirSync, readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { withSandbox } from './helpers.ts'

const mode = (p: string): number => statSync(p).mode & 0o777

test('readJson: a good file, a missing file, a broken file, a folder', () =>
  withSandbox((s) => {
    const dir = join(s.root, 'data')
    mkdirSync(dir)
    writeFileSync(join(dir, 'good.json'), '{"a":[1,2],"b":"c"}')
    writeFileSync(join(dir, 'broken.json'), '{"a":')
    const r = s.run<unknown[]>(`
      const d = ${JSON.stringify(dir)}
      return [
        u.loadJson(path.join(d, 'good.json'), null),
        u.loadJson(path.join(d, 'missing.json'), { fallback: true }),
        u.loadJson(path.join(d, 'broken.json'), 'fb'),
        u.loadJson(d, 7),
      ]
    `)
    assert.deepEqual(r, [{ a: [1, 2], b: 'c' }, { fallback: true }, 'fb', 7])
  }))

test('writeJson/writeText: exact content, 0600 by default, 0644 when asked, no temporary file left', () =>
  withSandbox((s) => {
    const dir = join(s.root, 'data')
    mkdirSync(dir)
    s.run(`
      const d = ${JSON.stringify(dir)}
      process.umask(0o077) // the mode asked for wins over the umask
      u.storeJson(path.join(d, 'a.json'), { x: 1, y: [true, null], z: 'é' })
      u.storeJson(path.join(d, 'b.json'), [1], 0o644)
      u.storeText(path.join(d, 'c.txt'), 'no newline added')
      u.storeText(path.join(d, 'd.txt'), 'line\\n', 0o644)
    `)
    assert.equal(readFileSync(join(dir, 'a.json'), 'utf8'), '{\n  "x": 1,\n  "y": [\n    true,\n    null\n  ],\n  "z": "é"\n}\n')
    assert.equal(readFileSync(join(dir, 'b.json'), 'utf8'), '[\n  1\n]\n')
    assert.equal(readFileSync(join(dir, 'c.txt'), 'utf8'), 'no newline added')
    assert.equal(readFileSync(join(dir, 'd.txt'), 'utf8'), 'line\n')
    assert.equal(mode(join(dir, 'a.json')), 0o600)
    assert.equal(mode(join(dir, 'b.json')), 0o644)
    assert.equal(mode(join(dir, 'c.txt')), 0o600)
    assert.equal(mode(join(dir, 'd.txt')), 0o644)
    assert.deepEqual(readdirSync(dir).sort(), ['a.json', 'b.json', 'c.txt', 'd.txt'])
  }))

test('writeJson/writeText: replacing a file that had another mode gives exactly the mode asked', () =>
  withSandbox((s) => {
    const dir = join(s.root, 'data')
    mkdirSync(dir)
    writeFileSync(join(dir, 'a.json'), 'old')
    chmodSync(join(dir, 'a.json'), 0o666)
    writeFileSync(join(dir, 'b.json'), 'old')
    chmodSync(join(dir, 'b.json'), 0o600)
    writeFileSync(join(dir, 't.txt'), 'old')
    chmodSync(join(dir, 't.txt'), 0o755)
    s.run(`
      const d = ${JSON.stringify(dir)}
      u.storeJson(path.join(d, 'a.json'), { new: 1 })
      u.storeJson(path.join(d, 'b.json'), { new: 2 }, 0o644)
      u.storeText(path.join(d, 't.txt'), 'new')
    `)
    assert.equal(mode(join(dir, 'a.json')), 0o600)
    assert.equal(mode(join(dir, 'b.json')), 0o644)
    assert.equal(mode(join(dir, 't.txt')), 0o600)
    assert.deepEqual(JSON.parse(readFileSync(join(dir, 'b.json'), 'utf8')), { new: 2 })
    assert.equal(readFileSync(join(dir, 't.txt'), 'utf8'), 'new')
    assert.deepEqual(readdirSync(dir).sort(), ['a.json', 'b.json', 't.txt'])
  }))

test('writeJson: a missing folder (and parents) is made with 0700; an existing folder keeps its mode', () =>
  withSandbox((s) => {
    const kept = join(s.root, 'kept')
    mkdirSync(kept)
    chmodSync(kept, 0o755)
    s.run(`
      process.umask(0)
      u.storeJson(path.join(${JSON.stringify(s.root)}, 'new', 'deeper', 'state.json'), { ok: true })
      u.storeText(path.join(${JSON.stringify(kept)}, 'x.txt'), 'x')
    `)
    assert.equal(mode(join(s.root, 'new')), 0o700)
    assert.equal(mode(join(s.root, 'new', 'deeper')), 0o700)
    assert.deepEqual(JSON.parse(readFileSync(join(s.root, 'new', 'deeper', 'state.json'), 'utf8')), { ok: true })
    assert.equal(mode(kept), 0o755)
  }))

test('writeJson: errors are thrown to the caller and no temporary file is left', { skip: process.getuid?.() === 0 ? 'root ignores folder permissions' : false }, () =>
  withSandbox((s) => {
    const locked = join(s.root, 'locked')
    mkdirSync(locked)
    writeFileSync(join(locked, 'a.json'), '{"old":true}')
    const r = s.run<Record<string, unknown>>(`
      const d = ${JSON.stringify(locked)}
      const out = {}
      fs.chmodSync(d, 0o500)
      try { u.storeJson(path.join(d, 'a.json'), { new: true }); out.threw = false } catch (e) { out.threw = e.code }
      fs.chmodSync(d, 0o700)
      // a rename that fails after the temporary file was written: the target is a non-empty folder
      fs.mkdirSync(path.join(d, 'dir.json')); fs.writeFileSync(path.join(d, 'dir.json', 'inside'), '')
      try { u.storeText(path.join(d, 'dir.json'), 'x'); out.threw2 = false } catch (e) { out.threw2 = e.code }
      out.files = fs.readdirSync(d).sort()
      out.old = fs.readFileSync(path.join(d, 'a.json'), 'utf8')
      return out
    `)
    assert.equal(r.threw, 'EACCES')
    assert.ok(typeof r.threw2 === 'string', 'a failed rename is thrown')
    assert.deepEqual(r.files, ['a.json', 'dir.json'])
    assert.equal(r.old, '{"old":true}')
  }))

test('writeJson: a reader never sees a partial file while a large file is replaced many times', async () => {
  await withSandbox(async (s) => {
    const file = join(s.root, 'big.json')
    const stop = join(s.root, 'stop')
    writeFileSync(file, '{"start":true}')
    const reader = s.start(`
      const f = ${JSON.stringify(file)}, stop = ${JSON.stringify(stop)}
      let reads = 0, bad = 0, distinct = new Set()
      while (!fs.existsSync(stop) || reads < 50) {
        try { const v = JSON.parse(fs.readFileSync(f, 'utf8')); distinct.add(v.round ?? -1) } catch { bad++ }
        reads++
      }
      return { reads, bad, distinct: distinct.size }
    `)
    const writer = s.start(`
      const f = ${JSON.stringify(file)}
      const payload = 'y'.repeat(1 << 20)
      for (let round = 0; round < 150; round++) u.storeJson(f, { round, payload, tailMarker: round })
      fs.writeFileSync(${JSON.stringify(stop)}, '')
      return fs.readdirSync(path.dirname(f)).filter((n) => n.includes('big.json') && n !== 'big.json')
    `)
    const w = await writer.done
    const r = await reader.done
    assert.equal(w.code, 0, w.stderr)
    assert.equal(r.code, 0, r.stderr)
    assert.deepEqual(w.result, [], 'no temporary file left behind')
    const rr = r.result as { reads: number; bad: number; distinct: number }
    assert.equal(rr.bad, 0, `every one of ${rr.reads} reads parses`)
    assert.ok(rr.distinct > 1, 'the reader saw the file change')
    assert.equal((JSON.parse(readFileSync(file, 'utf8')) as { round: number }).round, 149)
  })
})
