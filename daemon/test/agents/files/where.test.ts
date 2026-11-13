import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import {
  agentFileIn, findIn, isAgentId, isRunId, isSafeId, metaFileIn, runSummariesFolder, subagentsFolder,
} from '../../../src/agents/files/where.ts'
import { A1, RUN, put, tmp } from './helpers.ts'

test('isAgentId: just inside and just outside', () => {
  assert.equal(isAgentId('a0123456789abcdef'), true)
  assert.equal(isAgentId('affffffffffffffff'), true)
  assert.equal(isAgentId('a0123456789abcde'), false)   // 15
  assert.equal(isAgentId('a0123456789abcdef0'), false) // 17
  assert.equal(isAgentId('a0123456789ABCDEF'), false)  // upper case
  assert.equal(isAgentId('A0123456789abcdef'), false)
  assert.equal(isAgentId('b0123456789abcdef'), false)
  assert.equal(isAgentId('a0123456789abcdeg'), false)
  assert.equal(isAgentId('a0123456789abcde/'), false)
  assert.equal(isAgentId('a0123456789abcd..'), false)
  assert.equal(isAgentId('../../x'), false)
  assert.equal(isAgentId('/etc/passwd'), false)
  assert.equal(isAgentId('a0123456789abcdef\n'), false)
  assert.equal(isAgentId(' a0123456789abcdef'), false)
  assert.equal(isAgentId(''), false)
  for (const v of [null, undefined, 1, {}, ['a0123456789abcdef'], { toString: () => 'a0123456789abcdef' }]) {
    assert.equal(isAgentId(v), false)
  }
})

test('isRunId: just inside and just outside', () => {
  assert.equal(isRunId('wf_0a1b2c3d-4e5'), true)
  assert.equal(isRunId('wf_0'), true)                    // 1
  assert.equal(isRunId('wf_-'), true)
  assert.equal(isRunId('wf_' + 'a'.repeat(40)), true)    // 40
  assert.equal(isRunId('wf_'), false)                    // 0
  assert.equal(isRunId('wf_' + 'a'.repeat(41)), false)   // 41
  assert.equal(isRunId('wf_abcg'), false)                // a letter past f
  assert.equal(isRunId('wf_ABC'), false)
  assert.equal(isRunId('WF_abc'), false)
  assert.equal(isRunId('wf_ab/c'), false)
  assert.equal(isRunId('wf_..'), false)
  assert.equal(isRunId('..'), false)
  assert.equal(isRunId('wf_abc\n'), false)
  assert.equal(isRunId(null), false)
  assert.equal(isRunId(42), false)
})

test('isSafeId: just inside and just outside', () => {
  assert.equal(isSafeId('a'), true)
  assert.equal(isSafeId('Az09_-'), true)
  assert.equal(isSafeId('x'.repeat(64)), true)  // 64
  assert.equal(isSafeId('x'.repeat(65)), false) // 65
  assert.equal(isSafeId(''), false)
  assert.equal(isSafeId('a/b'), false)
  assert.equal(isSafeId('..'), false)
  assert.equal(isSafeId('a.b'), false)
  assert.equal(isSafeId('é'), false)
  assert.equal(isSafeId('a b'), false)
  assert.equal(isSafeId('ab\n'), false)
  assert.equal(isSafeId(undefined), false)
  assert.equal(isSafeId(7), false)
})

test('subagentsFolder and runSummariesFolder: every row of the table', () => {
  const rows: [string, string, string, string][] = [
    ['/p/proj/S1.jsonl', 'S1', '/p/proj/S1/subagents', '/p/proj/S1/workflows'],
    ['/p/proj/OTHER.jsonl', 'S1', '/p/proj/OTHER/subagents', '/p/proj/OTHER/workflows'],
    ['/p/proj/.jsonl', 'S1', '/p/proj/S1/subagents', '/p/proj/S1/workflows'],
    ['/p/proj/S1.txt', 'S1', '/p/proj/S1/subagents', '/p/proj/S1/workflows'],
  ]
  for (const [t, s, sub, runs] of rows) {
    assert.equal(subagentsFolder(t, s), sub, t)
    assert.equal(runSummariesFolder(t, s), runs, t)
  }
})

test('findIn: flat, in a run folder, run-like names only, missing folder', () => {
  const t = tmp()
  try {
    const sub = path.join(t.dir, 'subagents')
    assert.equal(findIn(sub, 'x.jsonl'), null) // missing folder: null, not an error
    put(path.join(sub, 'flat.jsonl'))
    put(path.join(sub, 'workflows', RUN, 'inrun.jsonl'))
    put(path.join(sub, 'workflows', 'not-a-run', 'odd.jsonl'))
    put(path.join(sub, 'workflows', 'wf_xyz', 'odd2.jsonl'))
    assert.equal(findIn(sub, 'flat.jsonl'), path.join(sub, 'flat.jsonl'))
    assert.equal(findIn(sub, 'inrun.jsonl'), path.join(sub, 'workflows', RUN, 'inrun.jsonl'))
    assert.equal(findIn(sub, 'nothing.jsonl'), null)
    // A folder named like no run id is skipped at step 2; step 3's search may still reach it
    // (two levels down, plain folders), so it is found there, by the search, not by step 2.
    assert.equal(findIn(sub, 'odd.jsonl'), path.join(sub, 'workflows', 'not-a-run', 'odd.jsonl'))
  } finally { t.done() }
})

test('findIn: step 2 skips folders not named as a run id (proven by order)', () => {
  const t = tmp()
  try {
    const sub = path.join(t.dir, 'subagents')
    // Step 2 would find this one first if it looked at non-run names; step 3 finds the nearer one.
    put(path.join(sub, 'workflows', 'wf_zzz', 'x.jsonl'))
    put(path.join(sub, 'near', 'x.jsonl'))
    assert.equal(findIn(sub, 'x.jsonl'), path.join(sub, 'near', 'x.jsonl'))
    // And a run folder wins over a nearer folder: step 2 comes before step 3.
    put(path.join(sub, 'workflows', RUN, 'y.jsonl'))
    put(path.join(sub, 'near', 'y.jsonl'))
    assert.equal(findIn(sub, 'y.jsonl'), path.join(sub, 'workflows', RUN, 'y.jsonl'))
  } finally { t.done() }
})

test('findIn: 5 levels down found, 6 not; nearest first', () => {
  const t = tmp()
  try {
    const sub = path.join(t.dir, 'subagents')
    put(path.join(sub, '1', '2', '3', '4', '5', 'five.jsonl'))
    put(path.join(sub, '1', '2', '3', '4', '5', '6', 'six.jsonl'))
    assert.equal(findIn(sub, 'five.jsonl'), path.join(sub, '1', '2', '3', '4', '5', 'five.jsonl'))
    assert.equal(findIn(sub, 'six.jsonl'), null)
    put(path.join(sub, 'a', 'b', 'c', 'two.jsonl'))
    put(path.join(sub, 'z', 'two.jsonl'))
    assert.equal(findIn(sub, 'two.jsonl'), path.join(sub, 'z', 'two.jsonl'))
  } finally { t.done() }
})

test('findIn: links are never followed nor matched in the search', () => {
  const t = tmp()
  try {
    const sub = path.join(t.dir, 'subagents')
    const outside = path.join(t.dir, 'outside')
    put(path.join(outside, 'deep.jsonl'), 'secret\n')
    put(path.join(outside, 'inner', 'deeper.jsonl'), 'secret\n')
    fs.mkdirSync(path.join(sub, 'd'), { recursive: true })
    fs.symlinkSync(outside, path.join(sub, 'd', 'linked'))                      // a linked folder
    fs.symlinkSync(path.join(outside, 'deep.jsonl'), path.join(sub, 'd', 'file.jsonl')) // a linked file deeper down
    assert.equal(findIn(sub, 'deep.jsonl'), null)
    assert.equal(findIn(sub, 'deeper.jsonl'), null)
    assert.equal(findIn(sub, 'file.jsonl'), null)
    // A linked folder as a run: step 2 follows it (the phone's own check refuses it later).
    fs.mkdirSync(path.join(sub, 'workflows'))
    fs.symlinkSync(outside, path.join(sub, 'workflows', RUN))
    assert.equal(findIn(sub, 'deep.jsonl'), path.join(sub, 'workflows', RUN, 'deep.jsonl'))
    // Step 1 follows a link to a file; a dangling one doesn't exist.
    fs.symlinkSync(path.join(outside, 'deep.jsonl'), path.join(sub, 'top.jsonl'))
    assert.equal(findIn(sub, 'top.jsonl'), path.join(sub, 'top.jsonl'))
    fs.symlinkSync(path.join(outside, 'gone.jsonl'), path.join(sub, 'dangling.jsonl'))
    assert.equal(findIn(sub, 'dangling.jsonl'), null)
  } finally { t.done() }
})

test('findIn: a name that is not one plain component is refused', () => {
  const t = tmp()
  try {
    const sub = path.join(t.dir, 'subagents')
    put(path.join(t.dir, 'secret.jsonl'), 'x\n')
    put(path.join(sub, 'd', 'x.jsonl'))
    for (const name of ['../secret.jsonl', '/etc/passwd', path.join(t.dir, 'secret.jsonl'), 'd/x.jsonl', '..', '.', '', 'a\0b']) {
      assert.equal(findIn(sub, name), null, name)
    }
  } finally { t.done() }
})

test('findIn: at most 200 folders entered', () => {
  const t = tmp()
  try {
    const sub = path.join(t.dir, 'subagents')
    // 200 folders at the first level (f000..f199) are all entered; their children are past the limit.
    for (let i = 0; i < 200; i++) fs.mkdirSync(path.join(sub, `f${String(i).padStart(3, '0')}`), { recursive: true })
    put(path.join(sub, 'f199', 'last.jsonl'))
    assert.equal(findIn(sub, 'last.jsonl'), path.join(sub, 'f199', 'last.jsonl'))
    put(path.join(sub, 'f000', 'kid', 'past.jsonl'))
    assert.equal(findIn(sub, 'past.jsonl'), null) // f000/kid would be folder 201
    // One folder fewer at the first level: f000/kid is the 200th and is entered.
    fs.rmSync(path.join(sub, 'f199'), { recursive: true })
    assert.equal(findIn(sub, 'past.jsonl'), path.join(sub, 'f000', 'kid', 'past.jsonl'))
  } finally { t.done() }
})

test('findIn: a folder that cannot be listed is skipped', { skip: process.getuid?.() === 0 }, () => {
  const t = tmp()
  try {
    const sub = path.join(t.dir, 'subagents')
    put(path.join(sub, 'locked', 'x.jsonl'))
    put(path.join(sub, 'open', 'deep', 'x.jsonl'))
    fs.chmodSync(path.join(sub, 'locked'), 0)
    assert.equal(findIn(sub, 'x.jsonl'), path.join(sub, 'open', 'deep', 'x.jsonl'))
  } finally { t.done() }
})

test('agentFileIn: with and without a run id; a non-agent id never makes a path', () => {
  const t = tmp()
  try {
    const sub = path.join(t.dir, 'subagents')
    put(path.join(sub, `agent-${A1}.jsonl`))
    assert.equal(agentFileIn(sub, A1, null), path.join(sub, `agent-${A1}.jsonl`))
    // With a run id: that path only, existing or not.
    assert.equal(agentFileIn(sub, A1, RUN), path.join(sub, 'workflows', RUN, `agent-${A1}.jsonl`))
    // A run id that isn't one: searched for as without.
    assert.equal(agentFileIn(sub, A1, '../..'), path.join(sub, `agent-${A1}.jsonl`))
    put(path.join(t.dir, 'agent-x.jsonl'))
    for (const bad of ['../../x', '../agent-x', '/etc/passwd', 'a0123456789abcde', 'A0123456789ABCDEF', '', 'a0123456789abcdef/..']) {
      assert.equal(agentFileIn(sub, bad, null), null, bad)
      assert.equal(agentFileIn(sub, bad, RUN), null, bad)
    }
    assert.equal(agentFileIn(sub, null as unknown as string, null), null)
  } finally { t.done() }
})

test('metaFileIn: with its run id and without', () => {
  const t = tmp()
  try {
    const sub = path.join(t.dir, 'subagents')
    const A = 'a2222222222222222'
    const B = 'a3333333333333333'
    const C = 'a4444444444444444'
    put(path.join(sub, `agent-${A1}.meta.json`), '{}')
    put(path.join(sub, 'workflows', RUN, `agent-${A}.meta.json`), '{}')
    put(path.join(sub, 'workflows', RUN, 'deeper', `agent-${B}.meta.json`), '{}')
    put(path.join(sub, 'other', RUN, `agent-${C}.meta.json`), '{}')
    assert.deepEqual(metaFileIn(sub, A1), { path: path.join(sub, `agent-${A1}.meta.json`), runId: null })
    assert.deepEqual(metaFileIn(sub, A), { path: path.join(sub, 'workflows', RUN, `agent-${A}.meta.json`), runId: RUN })
    assert.deepEqual(metaFileIn(sub, B), { path: path.join(sub, 'workflows', RUN, 'deeper', `agent-${B}.meta.json`), runId: null })
    assert.deepEqual(metaFileIn(sub, C), { path: path.join(sub, 'other', RUN, `agent-${C}.meta.json`), runId: null })
    assert.equal(metaFileIn(sub, 'a5555555555555555'), null)
    assert.equal(metaFileIn(sub, '../x'), null)
  } finally { t.done() }
})
