import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { withSandbox } from './helpers.ts'

const mode = (p: string): number => statSync(p).mode & 0o777
const ISO = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/

test('log: exact line format for strings, errors with and without a stack, objects and numbers', () =>
  withSandbox((s) => {
    const r = s.run<{ stack: string; before: string; after: string }>(`
      const before = new Date().toISOString()
      const e = new Error('boom')
      const bare = new Error('no stack here'); bare.stack = undefined
      u.log('paired', 'Pixel 9', { n: 2 })
      u.log('failed', e)
      u.log('bare', bare, 42, null, [1, 'a'])
      return { stack: e.stack, before, after: new Date().toISOString() }
    `)
    const file = join(s.logs, 'daemon.log')
    const text = readFileSync(file, 'utf8')
    assert.ok(text.endsWith('\n'))
    const lines = text.slice(0, -1).split('\n')
    const [first, ...restOfFirst] = lines[0]!.split(' ')
    assert.match(first!, ISO)
    assert.ok(first! >= r.before && first! <= r.after, 'the time is now')
    assert.equal(restOfFirst.join(' '), 'paired Pixel 9 {"n":2}')
    const second = text.slice(0, -1).split('\n').slice(1).join('\n') // the stack spans several lines
    assert.match(second, /^\S+ failed /)
    assert.ok(second.includes(` failed ${r.stack}\n`), 'an Error is written as its stack')
    const last = lines.at(-1)!
    assert.match(last, /^\S+ bare no stack here 42 null \[1,"a"\]$/)
    assert.equal(mode(file), 0o600)
  }))

test('log: lines are appended to what is there, the file stays 0600', () =>
  withSandbox((s) => {
    s.run(`u.log('one')`)
    s.run(`u.log('two')`)
    const lines = readFileSync(join(s.logs, 'daemon.log'), 'utf8').trim().split('\n')
    assert.deepEqual(
      lines.map((l) => l.split(' ').slice(1).join(' ')),
      ['one', 'two'],
    )
    assert.equal(mode(join(s.logs, 'daemon.log')), 0o600)
  }))

test('log: a log file it creates (after the old one was removed) has mode 0600', () =>
  withSandbox((s) => {
    s.run(`fs.rmSync(path.join(process.env.HYPERNOVA_LOGS, 'daemon.log')); process.umask(0); u.log('fresh')`)
    assert.equal(mode(join(s.logs, 'daemon.log')), 0o600)
  }))

test('log: never throws when the log folder is gone', () =>
  withSandbox((s) => {
    const r = s.run(`
      fs.rmSync(process.env.HYPERNOVA_LOGS, { recursive: true, force: true })
      for (let i = 0; i < 3; i++) u.log('into the void', i)
      return 'survived'
    `)
    assert.equal(r, 'survived')
    assert.equal(existsSync(s.logs), false)
  }))

test('log: standard output only with HYPERNOVA_LOG_STDOUT (the child output is a pipe)', () =>
  withSandbox((s) => {
    const quiet = s.runRaw(`u.log('hello', 1)`)
    assert.equal(quiet.status, 0)
    assert.equal(quiet.stdout, '')
    const empty = s.runRaw(`u.log('hello', 1)`, { env: { HYPERNOVA_LOG_STDOUT: '' } })
    assert.equal(empty.stdout, '', 'an empty variable counts as absent')
    const loud = s.runRaw(`u.log('hello', 1)`, { env: { HYPERNOVA_LOG_STDOUT: '1' } })
    assert.match(loud.stdout, /^\d{4}-\d{2}-\d{2}T\S+Z hello 1\n$/)
    const fileLines = readFileSync(join(s.logs, 'daemon.log'), 'utf8').trim().split('\n')
    assert.equal(fileLines.at(-1) + '\n', loud.stdout, 'the same line as in the file')
  }))

test('rollLog: below the limit, at it, a missing file; .1 replaced, never a .2, both 0600', () =>
  withSandbox((s) => {
    const r = s.run<Record<string, unknown>>(`
      const dir = fs.mkdtempSync(path.join(process.env.HOME, 'roll-'))
      const f = path.join(dir, 'x.log')
      const mode = (p) => fs.statSync(p).mode & 0o777
      const out = {}
      out.missing = u.cycleLog(f, 10)
      out.missingMadeNothing = fs.readdirSync(dir).length
      fs.writeFileSync(f, '123456789', { mode: 0o644 })
      out.below = u.cycleLog(f, 10)
      out.belowSize = fs.statSync(f).size
      fs.writeFileSync(f, '0123456789')
      out.at = u.cycleLog(f, 10)
      out.atNew = fs.readFileSync(f, 'utf8')
      out.atOld = fs.readFileSync(f + '.1', 'utf8')
      out.modes1 = [mode(f), mode(f + '.1')]
      fs.writeFileSync(f, 'second round, longer than ten')
      out.again = u.cycleLog(f, 10)
      out.againOld = fs.readFileSync(f + '.1', 'utf8')
      out.files = fs.readdirSync(dir).sort()
      out.modes2 = [mode(f), mode(f + '.1')]
      fs.writeFileSync(f, 'x'.repeat(5 * 1024 * 1024 - 1))
      out.defaultBelow = u.cycleLog(f)
      fs.appendFileSync(f, 'x')
      out.defaultAt = u.cycleLog(f)
      return out
    `)
    assert.equal(r.missing, false)
    assert.equal(r.missingMadeNothing, 0)
    assert.equal(r.below, false)
    assert.equal(r.belowSize, 9)
    assert.equal(r.at, true)
    assert.equal(r.atNew, '')
    assert.equal(r.atOld, '0123456789')
    assert.deepEqual(r.modes1, [0o600, 0o600])
    assert.equal(r.again, true)
    assert.equal(r.againOld, 'second round, longer than ten')
    assert.deepEqual(r.files, ['x.log', 'x.log.1'])
    assert.deepEqual(r.modes2, [0o600, 0o600])
    assert.equal(r.defaultBelow, false)
    assert.equal(r.defaultAt, true)
  }))

test('log: rolls on its first line and then only on every 200th', () =>
  withSandbox((s) => {
    const rolled = s.run<number[]>(`
      const f = path.join(process.env.HYPERNOVA_LOGS, 'daemon.log')
      const big = 'x'.repeat(u.LOG_CAP_BYTES) + '\\n'
      const rolledAt = []
      for (let n = 1; n <= 450; n++) {
        if (fs.statSync(f).size < u.LOG_CAP_BYTES) fs.writeFileSync(f, big) // always past the limit before a line
        u.log('line', n)
        if (fs.statSync(f).size < u.LOG_CAP_BYTES) rolledAt.push(n)
      }
      return rolledAt
    `)
    assert.deepEqual(rolled, [1, 201, 401])
    const last = readFileSync(join(s.logs, 'daemon.log'), 'utf8')
    assert.ok(last.startsWith('x'), 'the lines after a roll stay in the big file until the next check')
    assert.match(readFileSync(join(s.logs, 'daemon.log.1'), 'utf8').slice(-40), /line 400\n$/)
    assert.equal(mode(join(s.logs, 'daemon.log.1')), 0o600)
    assert.equal(existsSync(join(s.logs, 'daemon.log.2')), false)
  }))
