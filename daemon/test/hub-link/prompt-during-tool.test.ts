// B2. A prompt submitted while a tool call runs leaves the session's activity as it was; with no tool call
// running (the session idle), the same prompt makes it say 'Thinking'.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { makeWorld } from './world.ts'

const world = makeWorld('tool')
after(() => world.remove())

const hub = await import('../../src/hub.ts')
const hooks = await import('../../src/hooks.ts')

const noReq = {} as never
const doneRes = { on() {}, writableEnded: true } as never

test('a prompt arriving mid tool call keeps the activity, and after the session goes idle it reads Thinking', async () => {
  const id = randomUUID()
  const cwd = world.folder('tide-tables')
  const rec = hub.upsertSession(id, {
    workFolder: cwd,
    transcriptPath: world.transcriptFor(cwd, id), // never written: the record only needs a place
    startedIn: 'tty',
  })
  hub.ensureParsed(rec)

  hub.startTool(id, `toolu_${randomUUID().replace(/-/g, '').slice(0, 20)}`, 'Bash', { command: 'du -sh ./harbour-charts', description: 'Size the chart folder' })
  const words = 'Measuring harbour charts'
  hub.setState(id, 'busy', words)
  assert.equal(hub.getSession(id)!.busyWith, words, 'the activity set while the tool runs is what the session says')

  await hooks.handleHook({ session_id: id, hook_event_name: 'UserPromptSubmit', cwd, prompt: 'and list the oldest chart too' }, noReq, doneRes)
  assert.equal(hub.getSession(id)!.busyWith, words, 'a prompt during the tool call does not replace what the session says it is doing')

  hub.setState(id, 'resting')
  await hooks.handleHook({ session_id: id, hook_event_name: 'UserPromptSubmit', cwd, prompt: 'now compare tide heights for May' }, noReq, doneRes)
  assert.equal(hub.getSession(id)!.busyWith, 'Thinking', 'a prompt to an idle session makes it say Thinking')
})
