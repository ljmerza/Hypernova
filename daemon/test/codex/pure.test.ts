// windows.ts, asks.ts, and the two state-file stores.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { windowsOf } from '../../src/codex/windows.ts'
import { cardOf, replyTo } from '../../src/codex/asks.ts'
import { openThreadBook } from '../../src/codex/threadbook.ts'
import { openLinkBook } from '../../src/codex/linkbook.ts'
import { makeHost, tempDir } from './host-stub.ts'

const host = makeHost()
const ah = { maskSecrets: host.maskSecrets, toolLine: host.toolLine }
test.after(() => host.cleanup())

test('windowsOf: both windows', () => {
  const w = windowsOf({
    primary: { usedPercent: 12.5, windowDurationMins: 300, resetsAt: 1000 },
    secondary: { usedPercent: 140, windowDurationMins: 10080, resetsAt: 2000 },
  }, 42)
  assert.deepEqual(w, { fiveHour: { pct: 12.5, resetsAt: 1_000_000 }, sevenDay: { pct: 100, resetsAt: 2_000_000 }, limited: false, observedAt: 42 })
})

test('windowsOf: a week alone in primary, unusual durations, limited, missing usedPercent', () => {
  assert.deepEqual(windowsOf({ primary: { usedPercent: 5, windowDurationMins: 10080 }, secondary: null }, 1),
    { fiveHour: null, sevenDay: { pct: 5, resetsAt: 0 }, limited: false, observedAt: 1 })
  assert.deepEqual(windowsOf({ primary: { usedPercent: -3, windowDurationMins: 60, resetsAt: 5 }, secondary: { usedPercent: 7, windowDurationMins: 2880 } }, 1),
    { fiveHour: { pct: 0, resetsAt: 5000 }, sevenDay: { pct: 7, resetsAt: 0 }, limited: false, observedAt: 1 })
  // a missing duration counts as short; an unusual short one doesn't replace the first
  assert.deepEqual(windowsOf({ primary: { usedPercent: 1 }, secondary: { usedPercent: 2, windowDurationMins: 120 } }, 1).fiveHour, { pct: 1, resetsAt: 0 })
  assert.equal(windowsOf({ rateLimitReachedType: 'primary' }, 1).limited, true)
  assert.deepEqual(windowsOf({ primary: { windowDurationMins: 300 }, secondary: { usedPercent: '9', windowDurationMins: 10080 } }, 1),
    { fiveHour: null, sevenDay: null, limited: false, observedAt: 1 })
  assert.deepEqual(windowsOf(null, 3), { fiveHour: null, sevenDay: null, limited: false, observedAt: 3 })
})

test('cardOf: a command', () => {
  const m = { id: 1, method: 'item/commandExecution/requestApproval', params: {
    threadId: 't', turnId: 'u', itemId: 'i', command: 'cd x && TOKEN=sk-secret make', commandActions: [{ type: 'unknown', command: 'make' }], cwd: '/w', reason: 'build',
  } }
  assert.deepEqual(cardOf(m, 's1', () => [], ah), {
    sessionId: 's1', canAlways: false, questions: null, plan: null, reason: 'build', kind: 'tool', toolName: 'Bash',
    summary: 'Bash: make', input: { command: 'cd x && TOKEN=*** make', cwd: '/w' },
  })
  const two = cardOf({ method: 'item/commandExecution/requestApproval', params: { command: 'a sk-secret; b', commandActions: [{ command: 'a' }, { command: 'b' }] } }, 's', () => [], ah)!
  assert.equal(two.summary, 'Bash: a ***; b')
  assert.deepEqual(two.input, { command: 'a ***; b' })
  assert.equal(two.reason, null)
})

test('cardOf: file changes', () => {
  const m = { method: 'item/fileChange/requestApproval', params: { itemId: 'f', grantRoot: '/root' } }
  assert.deepEqual(cardOf(m, 's', () => ['/a', '/b', '/c'], ah), {
    sessionId: 's', canAlways: false, questions: null, plan: null, reason: null, kind: 'tool', toolName: 'Edit',
    summary: 'Edit: /a and 2 more', input: { file_path: '/a', files: ['/a', '/b', '/c'] },
  })
  const one = cardOf(m, 's', () => ['/a'], ah)!
  assert.equal(one.summary, 'Edit: /a')
  assert.deepEqual(one.input, { file_path: '/a' })
  assert.deepEqual(cardOf(m, 's', () => [], ah)!.input, { file_path: '/root' })
  assert.deepEqual(cardOf({ method: 'item/fileChange/requestApproval', params: {} }, 's', () => [], ah)!.input, { file_path: '' })
})

test('cardOf: permissions', () => {
  const card = (permissions: any) => cardOf({ method: 'item/permissions/requestApproval', params: { permissions } }, 's', () => [], ah)!
  assert.equal(card({ network: { enabled: true }, fileSystem: { write: ['/x'] } }).summary, 'More access: the network and more folders, for this turn')
  assert.equal(card({ network: { enabled: true } }).summary, 'More access: the network, for this turn')
  assert.equal(card({ fileSystem: {} }).summary, 'More access: more folders, for this turn')
  assert.equal(card({}).summary, 'More access: more access, for this turn')
  assert.equal(card({}).toolName, 'Permissions')
  assert.deepEqual(cardOf({ method: 'item/permissions/requestApproval', params: {} }, 's', () => [], ah)!.input, { permissions: {} })
})

test('cardOf: questions, and the secret one is null', () => {
  const qs = [{ id: 'q1', header: 'Pick', question: 'Which?', options: [{ label: 'A', description: 'first' }, { label: 'B' }] }, { id: 'q2', question: 'Why?' }]
  const c = cardOf({ method: 'item/tool/requestUserInput', params: { questions: qs } }, 's', () => [], ah)!
  const shaped = [
    { question: 'Which?', header: 'Pick', options: [{ label: 'A', description: 'first' }, { label: 'B', description: '' }], multiSelect: false },
    { question: 'Why?', header: '', options: [], multiSelect: false },
  ]
  assert.deepEqual(c, { sessionId: 's', canAlways: false, questions: shaped, plan: null, reason: null, kind: 'question', toolName: 'AskUserQuestion', summary: 'A question for you', input: { questions: shaped } })
  assert.equal(cardOf({ method: 'item/tool/requestUserInput', params: { questions: [...qs, { id: 'p', question: 'Password?', isSecret: true }] } }, 's', () => [], ah), null)
  assert.equal(cardOf({ method: 'item/tool/requestUserInput', params: { questions: [] } }, 's', () => [], ah), null)
  assert.equal(cardOf({ method: 'something/else', params: {} }, 's', () => [], ah), null)
})

test('replyTo every case', () => {
  const cmd = { method: 'item/commandExecution/requestApproval', params: {} }
  assert.deepEqual(replyTo(cmd, { decision: 'allow' }), { decision: 'accept' })
  assert.deepEqual(replyTo(cmd, { decision: 'always' }), { decision: 'accept' })
  assert.deepEqual(replyTo(cmd, { decision: 'session' }), { decision: 'accept' })
  assert.deepEqual(replyTo(cmd, { decision: 'deny' }), { decision: 'decline' })
  assert.deepEqual(replyTo(cmd, { decision: 'timeout' }), { decision: 'cancel' })
  assert.deepEqual(replyTo({ method: 'item/fileChange/requestApproval', params: {} }, { decision: 'deny' }), { decision: 'decline' })

  const perm = { method: 'item/permissions/requestApproval', params: { permissions: { network: { enabled: true }, fileSystem: null, other: undefined } } }
  assert.deepEqual(replyTo(perm, { decision: 'allow' }), { permissions: { network: { enabled: true } }, scope: 'turn' })
  assert.deepEqual(replyTo(perm, { decision: 'deny' }), { permissions: {}, scope: 'turn' })
  assert.deepEqual(replyTo(perm, { decision: 'timeout' }), { permissions: {}, scope: 'turn' })

  const q = { method: 'item/tool/requestUserInput', params: { questions: [{ id: 'q1', question: 'Which?' }, { id: 'q2', question: 'Why?' }, { id: 'q3', question: 'Else?' }] } }
  assert.deepEqual(replyTo(q, { decision: 'allow', answers: { 'Which?': 'A', q2: 'because' } }), {
    answers: { q1: { answers: ['A'] }, q2: { answers: ['because'] }, q3: { answers: [] } },
  })
  assert.deepEqual(replyTo(q, { decision: 'deny', answers: { 'Which?': 'A' } }), {
    answers: { q1: { answers: [] }, q2: { answers: [] }, q3: { answers: [] } },
  })
  assert.deepEqual(replyTo(q, { decision: 'allow' }), { answers: { q1: { answers: [] }, q2: { answers: [] }, q3: { answers: [] } } })
})

const io = { read: <T,>(p: string, fb: T) => host.readJsonFile(p, fb), write: (p: string, v: unknown) => host.writeJsonFile(p, v) }

test('thread records written by a previous version survive a save, unknown fields and all', () => {
  const dir = tempDir()
  try {
    const file = path.join(dir, 'codex-threads.json')
    fs.writeFileSync(file, JSON.stringify([
      { id: 'a', cwd: '/w', title: 'Old', model: null, effort: null, mode: 'read-only', createdAt: 1, lastActivityAt: 2, origin: 'terminal', started: true, legacyField: { keep: 1 } },
      { id: 'b', cwd: '/w', title: 'B', model: 'm', effort: 'low', mode: 'workspace-write', chosen: true, createdAt: 1, lastActivityAt: 2, origin: 'hypernova', started: false },
      'junk', null, { noId: true },
    ]))
    const book = openThreadBook(file, io.read, io.write)
    assert.deepEqual(book.list().map((t) => t.id), ['a', 'b'])
    assert.ok(book.has('a'))
    book.patch('a', { title: 'New' })
    const saved = JSON.parse(fs.readFileSync(file, 'utf8'))
    assert.deepEqual(saved[0], { id: 'a', cwd: '/w', title: 'New', model: null, effort: null, mode: 'read-only', createdAt: 1, lastActivityAt: 2, origin: 'terminal', started: true, legacyField: { keep: 1 } })
    assert.equal(book.patch('zzz', { title: 'x' }), null)
    book.save({ ...book.get('a')!, title: 'Again' })
    assert.deepEqual(book.list().map((t) => t.id), ['b', 'a'])
    assert.deepEqual(book.get('a')!.legacyField, { keep: 1 })
    const before = fs.statSync(file).mtimeMs
    fs.utimesSync(file, new Date(0), new Date(0))
    book.drop('nope')
    assert.equal(fs.statSync(file).mtimeMs, 0)
    book.drop('b')
    assert.notEqual(fs.statSync(file).mtimeMs, 0)
    assert.ok(before > 0)
    assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')).map((t: any) => t.id), ['a'])

    fs.writeFileSync(file, '{ not json')
    assert.deepEqual(openThreadBook(file, io.read, io.write).list(), [])
    fs.writeFileSync(file, '{"a": 1}')
    assert.deepEqual(openThreadBook(file, io.read, io.write).list(), [])
    assert.deepEqual(openThreadBook(path.join(dir, 'missing.json'), io.read, io.write).list(), [])
  } finally { fs.rmSync(dir, { recursive: true, force: true }) }
})

test('switch links written by a previous version, chains, invalid file', () => {
  const dir = tempDir()
  try {
    const file = path.join(dir, 'switches.json')
    fs.writeFileSync(file, JSON.stringify({ a: { to: 'b', note: 'old' }, b: { from: 'a' } }))
    const links = openLinkBook(file, io.read, io.write)
    assert.deepEqual(links.linkOf('a'), { from: null, to: 'b' })
    assert.deepEqual(links.linkOf('b'), { from: 'a', to: null })
    assert.deepEqual(links.linkOf('zzz'), { from: null, to: null })
    links.addLink('b', 'c')
    const saved = JSON.parse(fs.readFileSync(file, 'utf8'))
    assert.deepEqual(saved, { a: { to: 'b', note: 'old' }, b: { from: 'a', to: 'c' }, c: { from: 'b' } })
    assert.deepEqual(links.chainBefore('c'), ['b', 'a'])
    assert.deepEqual(links.chainBefore('c', 1), ['b'])
    links.addLink('c', 'a') // a loop
    assert.deepEqual(links.chainBefore('a'), ['c', 'b'])

    for (const junk of ['[1,2]', 'nope', 'null', '"s"']) {
      fs.writeFileSync(file, junk)
      assert.deepEqual(openLinkBook(file, io.read, io.write).linkOf('a'), { from: null, to: null })
    }
  } finally { fs.rmSync(dir, { recursive: true, force: true }) }
})
