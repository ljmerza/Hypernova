import { test } from 'node:test'
import assert from 'node:assert/strict'
import { appendFileSync, mkdirSync, symlinkSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { makeHost, userLine } from './host.ts'
import type { ToolEv } from '../../../src/hub/transcripts/contract.ts'

const sleep = (ms: number) => new Promise((done) => setTimeout(done, ms))

function setup() {
  const s = makeHost()
  const path = s.transcript('w1', [userLine('u1', null, 'run things')])
  const r = s.rec('w1', { transcriptPath: path })
  const dir = join(s.tasksDir, 'some-folder', 'w1', 'tasks')
  mkdirSync(dir, { recursive: true })
  return { s, r, dir }
}

const outputsOf = (s: ReturnType<typeof makeHost>, id: string): (string | null)[] =>
  s.sent.filter((m) => m.topic === 'post.added' && m.post.ref === id).map((m) => m.post.output)

async function until(f: () => boolean, ms = 3000): Promise<void> {
  const end = Date.now() + ms
  while (!f()) {
    if (Date.now() > end) throw new Error('timed out')
    await sleep(20)
  }
}

test('startTool follows a b….output file born after the start: its text arrives on the event, and the watch stops when the event stops', async () => {
  const { s, r, dir } = setup()
  try {
    const ev = s.t.startTool('w1', 'toolu_1', 'Bash', { command: 'make' })
    const file = join(dir, 'b7k2x.output')
    writeFileSync(file, 'compiling…\n')
    await until(() => ev.output === 'compiling…\n')
    assert.ok(outputsOf(s, 'toolu_1').includes('compiling…\n'), 'emitted to phones')
    appendFileSync(file, 'linking ✓\n')
    await until(() => ev.output === 'compiling…\nlinking ✓\n')
    ev.status = 'done'
    ev.output = 'final'
    await sleep(400)
    appendFileSync(file, 'more after the end\n')
    await sleep(700)
    assert.equal(ev.output, 'final', 'stopped: nothing more is written to the event')
    // Given up: another watch may take it now.
    const ev2 = s.t.startTool('w1', 'toolu_2', 'Bash', { command: 'make again' })
    await until(() => (ev2.output ?? '').includes('more after the end'))
    ev2.status = 'done'
    assert.ok(r.parse)
  } finally {
    await sleep(350)
    s.close()
  }
})

test('the output is kept to its end by keepEnd', async () => {
  const { s, dir } = setup()
  try {
    const ev = s.t.startTool('w1', 'toolu_1', 'Bash', { command: 'yes' })
    writeFileSync(join(dir, 'b1.output'), 'x'.repeat(70_000) + 'END')
    await until(() => (ev.output ?? '').endsWith('END'))
    assert.equal(ev.output!.length, 65536 + 2)
    assert.ok(ev.output!.startsWith('…\n'))
    ev.status = 'done'
  } finally {
    await sleep(350)
    s.close()
  }
})

test('the output is emitted at most once every 250 ms', async (t) => {
  const { s, dir } = setup()
  try {
    let now = Date.now()
    t.mock.method(Date, 'now', () => now)
    const ev = s.t.startTool('w1', 'toolu_1', 'Bash', { command: 'make' })
    const file = join(dir, 'b2.output')
    writeFileSync(file, 'one\n')
    await until(() => ev.output === 'one\n')
    appendFileSync(file, 'two\n')
    await sleep(800) // the clock stands still: no new emit
    assert.equal(ev.output, 'one\n')
    now += 249
    await sleep(400)
    assert.equal(ev.output, 'one\n')
    now += 1
    await until(() => ev.output === 'one\ntwo\n')
    assert.deepEqual(outputsOf(s, 'toolu_1').filter((o) => o !== null), ['one\n', 'one\ntwo\n'])
    ev.status = 'done'
  } finally {
    await sleep(350)
    s.close()
  }
})

test('only regular files are read: agents\' a… and workflows\' w… files, folders and links are never taken', async () => {
  const { s, dir } = setup()
  try {
    const target = join(s.root, 'elsewhere.txt')
    writeFileSync(target, 'secret through a link')
    const ev = s.t.startTool('w1', 'toolu_1', 'Bash', { command: 'make' })
    writeFileSync(join(dir, 'a123.output'), 'agent output')
    writeFileSync(join(dir, 'w456.output'), 'workflow output')
    writeFileSync(join(dir, 'bUPPER.output'), 'not lowercase')
    writeFileSync(join(dir, 'b12.output.txt'), 'wrong shape')
    symlinkSync(target, join(dir, 'b999.output'))
    mkdirSync(join(dir, 'b000.output'))
    await sleep(1000)
    assert.equal(ev.output, null)
    assert.deepEqual(outputsOf(s, 'toolu_1'), [null], 'only the start was told')
    ev.status = 'done'
  } finally {
    await sleep(350)
    s.close()
  }
})

test('a file born more than 3 seconds before the watch started is not taken', async (t) => {
  const { s, dir } = setup()
  try {
    writeFileSync(join(dir, 'b5.output'), 'from an earlier command')
    const real = Date.now
    const shift = 3500
    t.mock.method(Date, 'now', () => real.call(Date) + shift)
    const ev = s.t.startTool('w1', 'toolu_1', 'Bash', { command: 'make' })
    await sleep(800)
    assert.equal(ev.output, null)
    writeFileSync(join(dir, 'b6.output'), 'this one')
    await until(() => ev.output === 'this one')
    ev.status = 'done'
  } finally {
    await sleep(350)
    s.close()
  }
})

test('two watches never take one file', async () => {
  const { s, r, dir } = setup()
  try {
    const one = s.t.startTool('w1', 'toolu_1', 'Bash', { command: 'a' })
    const two = s.t.startTool('w1', 'toolu_2', 'Bash', { command: 'b' })
    writeFileSync(join(dir, 'b1.output'), 'first file')
    await until(() => one.output !== null || two.output !== null)
    await sleep(700)
    const outs = [one.output, two.output]
    assert.equal(outs.filter((o) => o === 'first file').length, 1)
    writeFileSync(join(dir, 'b2.output'), 'second file')
    await until(() => one.output !== null && two.output !== null)
    assert.deepEqual([one.output, two.output].sort(), ['first file', 'second file'])
    for (const e of r.parse!.events) if (e.kind === 'tool') (e as ToolEv).status = 'done'
  } finally {
    await sleep(350)
    s.close()
  }
})

test('the watch never keeps the process alive and only Bash is watched', async () => {
  const { s, dir } = setup()
  try {
    const ev = s.t.startTool('w1', 'toolu_r', 'Read', { file_path: '/x' })
    writeFileSync(join(dir, 'b3.output'), 'not for a Read')
    await sleep(700)
    assert.equal(ev.output, null)
    ev.status = 'done'
  } finally {
    s.close()
  }
})
