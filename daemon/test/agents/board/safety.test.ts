import { test, mock } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { syncBuiltinESMExports } from 'node:module'
import * as path from 'node:path'
import {
  world, A1, A2, RUN, T0, SEC, MIN, end, agentLink, workflowLink, launch, storeJson, writeLines, metaFile, workerTranscript, said,
} from './host.ts'

/** Records every path the file system is asked about while `fn` runs. */
function pathsTouched(fn: () => void): string[] {
  const seen: string[] = []
  const names = ['statSync', 'lstatSync', 'openSync', 'readdirSync', 'realpathSync', 'readFileSync', 'existsSync'] as const
  const mocks = names.map(n => mock.method(fs, n, function (this: unknown, ...args: unknown[]) {
    if (typeof args[0] === 'string') seen.push(args[0])
    return (mocks[names.indexOf(n)]!.mock as unknown as { original: (...a: unknown[]) => unknown }).original.apply(this, args)
  }))
  syncBuiltinESMExports()
  try {
    fn()
  } finally {
    for (const m of mocks) m.mock.restore()
    syncBuiltinESMExports()
  }
  return seen
}

test('an agent id that isn\'t one never makes a path and never reads a file', () => {
  const w = world()
  try {
    w.session('S1')
    const bad = ['../x', 'a0123456789abcde', '..', 'A0123456789ABCDEF', 'a0123456789abcdef/../../x']
    // Files that would be found if a path were made from them.
    fs.mkdirSync(w.sub('S1'), { recursive: true })
    storeJson(path.join(w.sub('S1'), 'agent-a0123456789abcde.meta.json'), { description: 'should not be read' })
    storeJson(path.join(w.sub('S1'), 'agent-a0123456789abcde.jsonl'), '')
    storeJson(path.join(w.dir, 'proj', 'S1', 'agent-x.meta.json'), { description: 'outside' })
    const touched = pathsTouched(() => {
      for (const id of bad) {
        w.board.hookActivity('S1', id, 'x', 'Read', 'a')
        w.board.hookSubagentStop('S1', id, 'x', [])
        w.board.hookToolDone('S1', id)
        w.board.agentLabel('S1', id)
        w.board.applyLinks('S1', [
          agentLink({ agentId: id, toolUseId: 't', ts: T0 }),
          end({ taskId: id, status: 'completed' }, T0),
          { kind: 'resume', ts: T0, agentId: id },
        ])
        w.board.sdkTask('S1', { subtype: 'task_started', task_id: id, description: 'sdk' })
        w.board.sdkTask('S1', { subtype: 'task_updated', task_id: id, patch: { status: 'completed' } })
        w.board.sdkTask('S1', { subtype: 'task_notification', task_id: id, status: 'completed' })
        w.board.hookStop('S1', [{ id, type: 'subagent', status: 'running' }])
      }
      w.clock.now += 20 * 60 * 1000
      w.board.pollAgents()
      w.board.listAgents('S1')
      w.board.endSessionAgents('S1')
    })
    assert.ok(touched.some(p => p.startsWith(w.sub('S1'))), 'the recorder saw the look')
    for (const p of touched) {
      for (const id of ['a0123456789abcde', '../x', '..', 'A0123456789ABCDEF']) {
        assert.ok(!p.includes(`agent-${id}`), `${p} made from ${id}`)
      }
      assert.ok(!path.normalize(p).includes(`${path.sep}..${path.sep}`))
    }
    // The 15-hex id is a safe id: the SDK may name an agent by it, but it never has a file.
    assert.equal(w.board.listAgents('S1').workers.every(a => a.finalWords !== 'should not be read'), true)
    assert.equal(w.board.agentLabel('S1', 'a0123456789abcde'), 'sdk')
    assert.deepEqual(w.rec.logs.filter(l => l[0] === 'agent hook not counted: no meta file for').map(l => l[1]), ['a0123456789abcde', 'A0123456789ABCDEF'], 'only safe ids are logged')
  } finally { w.done() }
})

test('a run id that isn\'t one in a folder is ignored; summaries named otherwise ignored', () => {
  const w = world()
  try {
    w.session('S1')
    const runs = path.join(w.sub('S1'), 'workflows')
    for (const name of ['wf_XYZ', 'wf_', 'notarun', `wf_${'a'.repeat(41)}`]) {
      writeLines(path.join(runs, name, 'journal.jsonl'), [{ type: 'started', agentId: A1, key: 'k' }])
      storeJson(path.join(w.sums('S1'), `${name}.json`), { status: 'completed', workflowProgress: [{ type: 'workflow_agent', agentId: A2, state: 'completed' }] })
    }
    w.board.pollAgents()
    const list = w.board.listAgents('S1')
    assert.deepEqual(list.pipelines, [])
    assert.deepEqual(list.workers, [])
  } finally { w.done() }
})

test('nothing in a file can make a function throw: malformed JSON, wrong types everywhere, a folder where a file should be', () => {
  const w = world()
  try {
    w.session('S1')
    const sub = w.sub('S1')
    storeJson(metaFile(w, 'S1', A1), [1, 2, 3])
    storeJson(metaFile(w, 'S1', A2), { agentType: 5, description: { x: 1 }, toolUseId: [], parentAgentId: '../x', workflowPhase: 7, model: false })
    fs.mkdirSync(metaFile(w, 'S1', 'a5555555555555555'), { recursive: true })
    fs.mkdirSync(workerTranscript(w, 'S1', A2), { recursive: true }) // a folder where its file should be
    launch(w, 'S1', 'a6666666666666666', 'toolu_6')
    writeLines(workerTranscript(w, 'S1', 'a6666666666666666'), [
      'not json', '[]', '5', 'null', '{"type":"assistant"}', '{"type":"assistant","message":5}',
      { type: 'assistant', timestamp: 'yesterday', message: { content: 'x', usage: 'y', stop_reason: 5, model: 7, id: 3 } },
      { type: 'assistant', message: { content: [null, 5, { type: 'tool_use' }, { type: 'tool_use', id: 5 }, { type: 'tool_use', id: 'x', name: 5, input: 'no' }, { type: 'text', text: 5 }], usage: { input_tokens: 'a', output_tokens: Infinity } } },
      { type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: 5 }, { type: 'tool_result', tool_use_id: 'x', content: null }] }, toolUseResult: [] },
      { type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: 'y' }] }, toolUseResult: { backgroundTaskId: '../../x', status: 'async_launched', agentId: 5, taskId: {} } },
      { type: 'user', message: null, origin: { kind: 'task-notification' } },
      { type: 'user', message: { content: [5, null, { type: 'text', text: '<task-notification><task-id>../x</task-id><status>completed</status></task-notification>' }] } },
      { type: 'attachment', attachment: null },
      { type: 'attachment', attachment: { type: 'queued_command', commandMode: 'task-notification', prompt: [null, 5, { text: 7 }] } },
      { type: 'attachment', attachment: { type: 'structured_output', data: undefined } },
    ])
    const runDir = path.join(sub, 'workflows', RUN)
    fs.mkdirSync(path.join(runDir, 'journal.jsonl'), { recursive: true })
    storeJson(path.join(w.sums('S1'), `${RUN}.json`), { startTime: 'x', workflowName: 5, phases: 'x', taskId: '../x', workflowProgress: [null, 5, { type: 'workflow_agent', agentId: A1, startedAt: 'x', durationMs: 'y', state: 5, tokens: 'z' }], status: 7 })
    fs.mkdirSync(path.join(w.sums('S1'), 'wf_abc.json'), { recursive: true })
    const run = () => {
      w.board.pollAgents()
      w.board.listAgents('S1')
      w.board.hookActivity('S1', A1, null, null as unknown as string, undefined as unknown as string)
      w.board.hookSubagentStop('S1', A1, 5, 'x')
      w.board.hookSubagentStop('S1', 'a6666666666666666', null, [null, 5, { id: 5 }])
      w.board.hookStop('S1', [null, 5, 'x', { id: 7 }, { id: A1, type: 'subagent', status: 5 }, { id: 'w1', type: 'workflow', status: 'completed' }])
      w.board.hookLaunched('S1', 5 as unknown as string, 'x')
      w.board.sdkTask('S1', { subtype: 'task_progress', task_id: A1, usage: 5, summary: {} })
      w.board.sdkTask('S1', { subtype: 'task_updated', task_id: A1, patch: 'x' })
      w.board.sdkTask('S1', { subtype: 'task_notification', task_id: A1, usage: [], status: null })
      w.board.sdkTask(5 as unknown as string, 'x')
      w.board.applyLinks('S1', [null, 5, { kind: 'agent' }, { kind: 'workflow', runId: RUN, phases: 'x' }, { kind: 'end' }, { kind: 'shell' }, { kind: 'failed' }, { kind: 'stop' }] as never)
      w.board.applyLinks('S1', 'x' as never)
      w.board.agentLabel('S1', A1)
      w.board.agentOnBoard('S1', A1)
      w.clock.now += 3 * 60 * 60 * 1000
      w.board.pollAgents()
      w.board.endSessionAgents('S1')
      w.board.listAgents('S1')
    }
    assert.doesNotThrow(run)
    assert.ok(w.rec.logs.every(l => l[0] !== 'agents scan failed' && l[0] !== 'agents end failed'), JSON.stringify(w.rec.logs))
  } finally { w.done() }
})

test('every function works when taken off the object', () => {
  const w = world()
  try {
    w.session('S1')
    const {
      validAgentId, applyLinks, hookActivity, hookSubagentStop, hookToolDone, hookLaunched, launchedInBackground,
      hookStop, sdkTask, endSessionAgents, pollAgents, listAgents, agentsRunning, backgroundRunning, agentLabel, agentOnBoard, quiet,
    } = w.board
    assert.equal(validAgentId(A1), true)
    storeJson(metaFile(w, 'S1', A1), { description: 'Loose' }, T0)
    applyLinks('S1', [agentLink({ agentId: A1, toolUseId: 't1', ts: T0 }), workflowLink({ runId: RUN, toolUseId: 'tw', ts: T0 })])
    hookActivity('S1', A1, 'Explore', 'Read', 'x')
    hookToolDone('S1', A1)
    hookLaunched('S1', 't9', { status: 'async_launched' })
    assert.equal(launchedInBackground('S1', 't9'), true)
    sdkTask('S1', { subtype: 'task_progress', task_id: A1, usage: { total_tokens: 5 } })
    assert.equal(agentsRunning('S1'), 1)
    assert.equal(backgroundRunning('S1'), true)
    assert.equal(agentLabel('S1', A1), 'Loose')
    assert.equal(agentOnBoard('S1', A1)!.status, 'running')
    pollAgents()
    hookSubagentStop('S1', A1, 'Done.', [])
    hookStop('S1', [])
    endSessionAgents('S1')
    assert.equal(quiet(), false)
    assert.equal(listAgents('S1').workers[0]!.progress, 'finished')
    void SEC
    void MIN
    void said
  } finally { w.done() }
})
