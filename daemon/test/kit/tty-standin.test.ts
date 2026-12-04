// T rows: tty-standin.ts, used by a small program of this file's own whose input is a pipe. Signals go only to
// that child, through its handle.
import assert from 'node:assert/strict'
import { spawn, type ChildProcessWithoutNullStreams } from 'node:child_process'
import { after, test } from 'node:test'
import { throwaway } from '../helpers/kit.ts'
import { rule } from '../helpers/tty-standin.ts'
import { childEnv, fixture } from './fixtures/child.ts'

const place = await throwaway('kit-tty-', { clean: true, quiet: true })

type Program = { child: ChildProcessWithoutNullStreams; lines: any[]; next: () => Promise<any>; exit: Promise<[number | null, NodeJS.Signals | null]> }
const started: ChildProcessWithoutNullStreams[] = []
after(() => {
  for (const child of started) if (child.exitCode === null && child.signalCode === null) child.kill('SIGKILL')
})

/** Starts the keys program; `next()` is its next JSON line. */
function program(mode = ''): Program {
  const child = spawn(process.execPath, [fixture('keys-child.ts'), mode], { cwd: place.dir, env: childEnv(), stdio: 'pipe' })
  started.push(child)
  const lines: any[] = []
  let read = 0
  let buffered = ''
  const waiting: (() => void)[] = []
  child.stdout.setEncoding('utf8').on('data', (part: string) => {
    buffered += part
    const whole = buffered.split('\n')
    buffered = whole.pop()!
    for (const line of whole) lines.push(JSON.parse(line))
    waiting.splice(0).forEach((wake) => wake())
  })
  const next = async (): Promise<any> => {
    while (read >= lines.length) await new Promise<void>((wake) => waiting.push(wake))
    return lines[read++]
  }
  const exit = new Promise<[number | null, NodeJS.Signals | null]>((done) => child.on('exit', (code, signal) => done([code, signal])))
  return { child, lines, next, exit }
}
const stillRunning = async (p: Program, ms: number): Promise<boolean> => {
  await new Promise((done) => setTimeout(done, ms))
  return p.child.exitCode === null && p.child.signalCode === null
}

test('T1: each chunk of input reaches the handler as UTF-8 text; input left as it is on a pipe', async () => {
  const p = program()
  assert.deepEqual(await p.next(), { ready: '───', isRaw: null })
  p.child.stdin.write('hello')
  assert.deepEqual(await p.next(), { keys: 'hello', type: 'string' })
  p.child.stdin.write('\x1b[A\r')
  assert.deepEqual(await p.next(), { keys: '\x1b[A\r', type: 'string' })
  // A character split across two chunks still arrives whole.
  const bytes = Buffer.from('é✓')
  p.child.stdin.write(bytes.subarray(0, 1))
  await new Promise((done) => setTimeout(done, 50))
  p.child.stdin.write(bytes.subarray(1))
  let text = ''
  while (text.length < 2) text += (await p.next()).keys
  assert.equal(text, 'é✓')
  p.child.stdin.end()
  assert.deepEqual(await p.exit, [0, null])
})

test('T1: raw mode is turned on when input is a terminal', async () => {
  const p = program('fake-tty')
  assert.deepEqual(await p.next(), { raw: true })
  assert.equal((await p.next()).ready, '───')
  p.child.stdin.end()
  await p.exit
})

test('T1: the program keeps running while input is open, and ends when it closes', async () => {
  const p = program()
  await p.next()
  assert.equal(await stillRunning(p, 300), true)
  p.child.stdin.end()
  assert.deepEqual(await p.exit, [0, null])
})

for (const signal of ['SIGHUP', 'SIGTERM'] as const) {
  test(`T2: ${signal} makes the program exit with code 0`, async () => {
    const p = program('hangup')
    await p.next()
    p.child.kill(signal)
    assert.deepEqual(await p.exit, [0, null])
  })
}

test('T2: without quitOnHangup, SIGHUP ends the program by the signal (so the test above means something)', async () => {
  const p = program()
  await p.next()
  p.child.kill('SIGHUP')
  assert.deepEqual(await p.exit, [null, 'SIGHUP'])
})

test('T3: rule(width) is width box-drawing characters', () => {
  assert.equal(rule(0), '')
  assert.equal(rule(1), '─')
  assert.equal(rule(5), '─'.repeat(5))
  assert.equal([...rule(80)].length, 80)
  assert.ok([...rule(80)].every((c) => c.codePointAt(0) === 0x2500))
})
