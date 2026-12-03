// Change 3: an agent waiting on its own work isn't ended by the cap while that work still runs.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import {
  world, A1, A2, T0, SEC, MIN, HOUR, end, launch, storeJson, writeLines, appendLines, metaFile, workerTranscript, said, answered,
  setTime, readTaskEnd, type Scene,
} from './host.ts'

function data(name: string): string {
  return fs.readFileSync(new URL(`../../fixtures/agent-waits/${name}`, import.meta.url), 'utf8')
}

const lastTime = (text: string): number => {
  const lines = text.split('\n').filter(l => l.trim() !== '')
  return Date.parse(JSON.parse(lines.at(-1)!).timestamp)
}

const shell = (w: Scene, id: string) => w.host.shells.list('S1').find(s => s.ref === id)

test('the recorded case: an agent waiting on its sleep stays in_flight past 3 h and 13 h, then ends when woken', () => {
  const w = world()
  try {
    w.session('S1')
    const id = 'aa53b08c635deac66'
    const hooks = JSON.parse(data('hooks.json'))
    const waiting = data('agent-waiting.jsonl')
    const woken = data('agent-woken.jsonl')
    const firstTs = Date.parse(JSON.parse(waiting.split('\n')[0]!).timestamp)
    const lastWrite = lastTime(waiting)

    w.clock.now = firstTs
    const ev = launch(w, 'S1', id, 'toolu_NLcdGxtjUsVmzOWV', { label: 'Shell waiter', type: 'general-purpose' })
    fs.mkdirSync(w.sub('S1'), { recursive: true })
    fs.writeFileSync(workerTranscript(w, 'S1', id), waiting)
    setTime(workerTranscript(w, 'S1', id), lastWrite)

    w.clock.now = lastWrite + 50
    const stop0 = hooks.subagentStop[0]
    w.board.hookSubagentStop('S1', id, stop0.last_assistant_message, stop0.background_tasks)
    const note = readTaskEnd(data('main-notification.txt'))!
    assert.equal(note.waiting, true)
    w.clock.now = lastWrite + 100
    w.board.applyLinks('S1', [{ kind: 'end', ts: w.clock.now, ...note }])
    w.clock.now = lastWrite + 200
    w.board.hookStop('S1', hooks.stop[1].background_tasks)
    w.fire()

    let a = w.lastAgent(id)!
    assert.equal(a.progress, 'in_flight')
    assert.equal(a.busyWith, 'Waiting for its background command')
    assert.equal(w.board.agentsRunning('S1'), 1)
    assert.equal(shell(w, 'bgfaqkk1b')!.progress, 'in_flight')
    assert.equal(ev.status, 'running')

    for (const after of [3 * HOUR, 13 * HOUR]) {
      w.clock.now = lastWrite + after
      w.board.pollAgents()
      w.fire()
      assert.equal(w.board.agentOnBoard('S1', id)!.status, 'running', `still running ${after / HOUR} h past its last write`)
      assert.equal(w.lastAgent(id)!.progress, 'in_flight')
      assert.equal(w.board.agentsRunning('S1'), 1)
      assert.equal(shell(w, 'bgfaqkk1b')!.progress, 'in_flight')
    }
    assert.ok(!w.rec.logs.some(l => String(l[0]).includes('waited past its cap')))

    fs.appendFileSync(workerTranscript(w, 'S1', id), woken)
    setTime(workerTranscript(w, 'S1', id), w.clock.now)
    w.clock.now += SEC
    const stop1 = hooks.subagentStop[1]
    w.board.hookSubagentStop('S1', id, stop1.last_assistant_message, stop1.background_tasks)
    w.fire()
    a = w.lastAgent(id)!
    assert.equal(a.progress, 'finished')
    assert.equal(a.finalWords, 'My shell finished.')
    assert.equal(w.board.agentsRunning('S1'), 0)
    assert.notEqual(shell(w, 'bgfaqkk1b')!.progress, 'in_flight')
    assert.equal(ev.status, 'completed')
  } finally { w.done() }
})

function setupWith(lines: unknown[]) {
  const w = world()
  w.session('S1')
  const ev = launch(w, 'S1', A1, 'toolu_1', { label: 'Fix' })
  storeJson(metaFile(w, 'S1', A1), { agentType: 'general-purpose', description: 'Fix', toolUseId: 'toolu_1' }, T0)
  const file = workerTranscript(w, 'S1', A1)
  writeLines(file, [...lines, said({ ts: T0 + 4 * SEC, text: 'Waiting for it.', stop: 'end_turn' })], T0 + 5 * SEC)
  return { w, ev, file }
}

function bgCommand(id: string, task: string, ts: number): unknown[] {
  return [
    said({ ts, tools: [{ id, name: 'Bash', input: { command: `run ${task}`, description: task, run_in_background: true } }] }),
    answered({ ts: ts + 100, toolUseId: id, content: `Command running in background with ID: ${task}.`, result: { backgroundTaskId: task } }),
  ]
}

const LAST_WRITE = T0 + 5 * SEC

test('an agent waiting on an agent of its own that still runs is not capped; once that agent ends, the cap counts from the last look that saw it running', () => {
  const w = world()
  try {
    w.session('S1')
    const child = launch(w, 'S1', A2, 'toolu_2', { label: 'Child' })
    launch(w, 'S1', A1, 'toolu_1', { label: 'Fix' })
    storeJson(metaFile(w, 'S1', A1), { agentType: 'general-purpose', description: 'Fix', toolUseId: 'toolu_1' }, T0)
    writeLines(workerTranscript(w, 'S1', A1), [
      said({ ts: T0, tools: [{ id: 'c1', name: 'Agent', input: { prompt: 'x', run_in_background: true } }] }),
      answered({ ts: T0 + 100, toolUseId: 'c1', result: { status: 'async_launched', agentId: A2 } }),
      said({ ts: T0 + 4 * SEC, text: 'Waiting for it.', stop: 'end_turn' }),
    ], LAST_WRITE)
    w.clock.now = T0 + 6 * SEC
    w.board.hookSubagentStop('S1', A1, 'Waiting for it.', [])
    w.fire()
    assert.equal(w.lastAgent(A1)!.busyWith, 'Waiting for the agents it started')

    let seen = 0
    for (let h = 1; h <= 5; h++) {
      w.clock.now = LAST_WRITE + h * HOUR
      w.board.hookActivity('S1', A2, 'general-purpose', 'Bash', 'make')
      w.board.pollAgents()
      seen = w.clock.now
      assert.equal(w.board.agentOnBoard('S1', A2)!.status, 'running')
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running', `not capped at ${h} h`)
    }
    assert.equal(w.board.agentsRunning('S1'), 2)
    w.clock.now = seen + MIN
    w.board.applyLinks('S1', [end({ taskId: A2, toolUseId: 'toolu_2', status: 'completed', summary: 'Agent "Child" finished', result: 'ok' }, w.clock.now)])
    assert.equal(w.board.agentOnBoard('S1', A2)!.status, 'done')
    assert.equal(child.status, 'completed')

    w.clock.now = seen + 2 * HOUR - SEC
    w.board.pollAgents()
    assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
    w.clock.now = seen + 2 * HOUR + MIN
    w.board.pollAgents()
    const a = w.lastAgent(A1)!
    assert.equal(a.progress, 'finished')
    assert.equal(a.finalWords, 'Waiting for it.')
    assert.equal(a.closeTime, LAST_WRITE)
    assert.deepEqual(w.rec.logs.at(-1), ['agent ended done: waited past its cap on background work:', A1, 'in', 'S1', `(last write ${Math.round((w.clock.now - LAST_WRITE) / MIN)} min ago)`])
  } finally { w.done() }
})

test('a command the shells piece has ended while the agent never woke: capped 2 h after the later of its last write and the last look that saw it going', () => {
  for (const notReported of [false, true]) {
    const { w, ev } = setupWith(bgCommand('c1', 'b1', T0))
    try {
      w.clock.now = T0 + 6 * SEC
      w.board.hookSubagentStop('S1', A1, 'Waiting for it.', [{ id: 'b1', type: 'shell', status: 'running' }])
      if (notReported) {
        w.board.applyLinks('S1', [end({ taskId: A1, status: 'completed', summary: 'Agent "Fix" is waiting on its own background work', result: 'Agent "Fix" has not reported yet' }, w.clock.now)])
      }
      w.fire()
      const seen = LAST_WRITE + HOUR
      w.clock.now = seen
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running')
      w.clock.now = seen + 30 * MIN
      w.host.shells.ended('S1', 'b1', 'done', w.clock.now)
      assert.equal(shell(w, 'b1')!.progress, 'finished')
      w.clock.now = seen + 2 * HOUR - MIN
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running', 'not yet 2 h after the last look that saw its command going')
      w.clock.now = seen + 2 * HOUR + MIN
      w.board.pollAgents()
      const a = w.lastAgent(A1)!
      if (notReported) {
        assert.equal(a.progress, 'halted')
        assert.equal(ev.status, 'stopped')
        assert.equal(w.rec.logs.at(-1)![0], 'agent ended stopped: waited past its cap on background work:')
      } else {
        assert.equal(a.progress, 'finished')
        assert.equal(a.finalWords, 'Waiting for it.')
        assert.equal(a.closeTime, LAST_WRITE)
        assert.equal(w.rec.logs.at(-1)![0], 'agent ended done: waited past its cap on background work:')
      }
      assert.equal(w.board.agentsRunning('S1'), 0)
    } finally { w.done() }
  }
})

test('a waiting agent whose session ends is still ended, its command still in_flight in the shells piece', () => {
  for (const how of ['ended state', 'endSessionAgents'] as const) {
    const { w } = setupWith(bgCommand('c1', 'b1', T0))
    try {
      w.clock.now = T0 + 6 * SEC
      w.board.hookSubagentStop('S1', A1, 'Waiting for it.', [{ id: 'b1', type: 'shell', status: 'running' }])
      w.fire()
      w.clock.now = LAST_WRITE + 3 * HOUR
      w.board.pollAgents()
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'running', 'not capped while its command runs')
      let progressAtEnd: string | undefined
      const finish = w.host.finishLauncher
      w.host.finishLauncher = (e, info, at) => {
        progressAtEnd = shell(w, 'b1')?.progress
        return finish(e, info, at)
      }
      w.clock.now += 3 * MIN
      // Its session ends (the server marks it ended), or its claude process goes while the server still has it live.
      if (how === 'ended state') {
        w.sessions.get('S1')!.state = 'ended'
        w.board.pollAgents()
      } else {
        w.board.endSessionAgents('S1')
      }
      assert.equal(w.board.agentOnBoard('S1', A1)!.status, 'done', how)
      assert.equal(progressAtEnd, 'in_flight', `${how}: its command was still in_flight when it ended`)
      const why = how === 'ended state' ? 'its session ended while it waited' : 'its claude process is gone'
      assert.ok(w.rec.logs.some(l => l[0] === `agent ended done: ${why}:`), how)
      assert.equal(w.board.agentsRunning('S1'), 0)
    } finally { w.done() }
  }
})
