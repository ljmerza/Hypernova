import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdirSync, symlinkSync, writeFileSync, utimesSync } from 'node:fs'
import { join, relative } from 'node:path'
import { makeHost, start, T0, shellOf, tempDir, writeOutput } from './host.ts'
import { parseEnd, pathAllowed, lookAtOutput } from '../../../src/agents/shells/outputfile.ts'

const tmp = tempDir()
after(tmp.cleanup)
let n = 0

/** Starts a command whose output file holds `content`, then lets the session settle once. */
function settled(content: string, mtime = T0 + 300) {
  const id = `bout${n++}`
  const path = writeOutput(tmp.dir, id, content, mtime)
  const t = makeHost()
  t.shells.started('S', start(id, { output: path }), T0)
  t.shells.settle('S', true)
  return { t, id, path, s: shellOf(t, 'S', id) }
}

test('[exited with code 0] is done, 0, at the file time', () => {
  const { s } = settled('building…\nok\n[exited with code 0]\n')
  assert.equal(s.progress, 'finished')
  assert.equal(s.exitStatus, 0)
  assert.equal(s.closeTime, T0 + 300)
})

test('[exited with code N] is error, N (negative too)', () => {
  let { s } = settled('x\n[exited with code 3]')
  assert.equal(s.progress, 'broke')
  assert.equal(s.exitStatus, 3)
  ;({ s } = settled('x\n[exited with code -15]\n  \n'))
  assert.equal(s.progress, 'broke')
  assert.equal(s.exitStatus, -15)
})

test('[killed] is stopped, no code', () => {
  const { s } = settled('[killed]\n')
  assert.equal(s.progress, 'halted')
  assert.equal(s.exitStatus, null)
})

test('[process exited while detached; exit code unknown] is done, no code', () => {
  const { s } = settled('out\r\n[process exited while detached; exit code unknown]\r\n')
  assert.equal(s.progress, 'finished')
  assert.equal(s.exitStatus, null)
})

test('a line only looking like an end says nothing', () => {
  for (const content of [
    '[exited with code 0]\nmore output\n',      // not at the end
    'echo [exited with code 0]\n',              // not at a line's start
    'x [killed]',
    '[exited with code 0] trailing',
    '[exited with code ]\n',
    '[Killed]\n',
    '',
  ]) {
    const { s } = settled(content)
    assert.equal(s.progress, 'in_flight', JSON.stringify(content))
  }
})

test('only the last 128 bytes are read', () => {
  // The end line followed by more than 128 bytes of whitespace is outside the window.
  let { s } = settled('[exited with code 0]' + ' '.repeat(129))
  assert.equal(s.progress, 'in_flight')
  // Followed by 108 bytes: the line itself (20 bytes) is exactly within 128.
  ;({ s } = settled('x'.repeat(5000) + '\n[exited with code 0]' + ' '.repeat(108)))
  assert.equal(s.progress, 'finished')
  // Cut in the middle of the window: the line must start at a line break or at the window's start.
  ;({ s } = settled('y'.repeat(5000) + '[killed]' + '\n'.repeat(119)))
  assert.equal(s.progress, 'in_flight')
  ;({ s } = settled('[killed]' + '\n'.repeat(120)))
  assert.equal(s.progress, 'halted')
})

test('the window start counts as a line start', () => {
  assert.deepEqual(parseEnd('[killed]'), { status: 'stopped', exitCode: null })
  assert.equal(parseEnd('a[killed]'), null)
})

test('paths refused: relative, with .., another file name', () => {
  const id = 'brefused'
  writeOutput(tmp.dir, id, '[killed]\n', T0 + 300)
  writeOutput(tmp.dir, id, '[killed]\n', T0 + 300, 'other.output')
  writeOutput(tmp.dir, id, '[killed]\n', T0 + 300, `${id}.output.txt`)
  mkdirSync(join(tmp.dir, 'sub'))
  const good = join(tmp.dir, `${id}.output`)
  const bad = [
    relative(process.cwd(), good),
    join(tmp.dir, 'sub') + '/../' + `${id}.output`,
    join(tmp.dir, 'other.output'),
    join(tmp.dir, `${id}.output.txt`),
    `${tmp.dir}/..${id}.output`,
  ]
  for (const p of bad) {
    assert.equal(pathAllowed(p, id), false, p)
    const t = makeHost()
    t.shells.started('S', start(id, { output: p }), T0)
    t.shells.gone('S')
    assert.equal(shellOf(t, 'S', id).progress, 'unclear', p)
  }
  assert.equal(pathAllowed(good, id), true)
  assert.equal(pathAllowed(good, 'bother'), false)
})

test('a link named right is refused', () => {
  const id = 'blinked'
  const target = writeOutput(tmp.dir, id, '[exited with code 0]\n', T0 + 300, 'target.txt')
  mkdirSync(join(tmp.dir, 'links'))
  const link = join(tmp.dir, 'links', `${id}.output`)
  symlinkSync(target, link)
  const t = makeHost()
  t.shells.started('S', start(id, { output: link }), T0)
  t.shells.settle('S', true)
  t.shells.gone('S')
  assert.equal(shellOf(t, 'S', id).progress, 'unclear')
  assert.equal(lookAtOutput(link, id, { size: null }, true), null)
})

test('a folder or a missing file says nothing', () => {
  const id = 'bdir'
  mkdirSync(join(tmp.dir, `${id}.output`))
  assert.equal(lookAtOutput(join(tmp.dir, `${id}.output`), id, { size: null }, true), null)
  assert.equal(lookAtOutput(join(tmp.dir, 'bmissing.output'), 'bmissing', { size: null }, true), null)
})

test('read only when its size changed, and again when forced', () => {
  const id = 'bsize'
  const path = writeOutput(tmp.dir, id, 'line one\n', T0 + 100)
  const t = makeHost()
  t.shells.started('S', start(id, { output: path }), T0)
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', id).progress, 'in_flight')
  // Same size, now ending: a regular look doesn't read it.
  writeFileSync(path, '[killed]\n')
  utimesSync(path, (T0 + 200) / 1000, (T0 + 200) / 1000)
  t.shells.settle('S', true)
  assert.equal(shellOf(t, 'S', id).progress, 'in_flight')
  // A forced look reads it whatever the size.
  t.shells.gone('S')
  let s = shellOf(t, 'S', id)
  assert.equal(s.progress, 'halted')
  assert.equal(s.closeTime, T0 + 200)
  // And a size change makes a regular look read it.
  const id2 = 'bsize2'
  const path2 = writeOutput(tmp.dir, id2, 'working\n', T0 + 100)
  const t2 = makeHost()
  t2.shells.started('S', start(id2, { output: path2 }), T0)
  t2.shells.settle('S', true)
  appendFileSync(path2, '[exited with code 7]\n')
  utimesSync(path2, (T0 + 900) / 1000, (T0 + 900) / 1000)
  t2.shells.settle('S', true)
  s = shellOf(t2, 'S', id2)
  assert.equal(s.progress, 'broke')
  assert.equal(s.exitStatus, 7)
  assert.equal(s.closeTime, T0 + 900)
})

test("nothing of the file's content is sent or kept", () => {
  const { t } = settled('SECRET-CONTENT sk-ant-zzz\n[exited with code 0]\n')
  const all = JSON.stringify(t.sent) + JSON.stringify(t.shells.list('S')) + JSON.stringify(t.counts)
  assert.ok(!all.includes('SECRET-CONTENT'))
  assert.ok(!t.masked.some(m => m.includes('SECRET-CONTENT')))
})
