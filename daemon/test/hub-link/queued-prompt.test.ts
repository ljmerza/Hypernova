// B1. A phone's prompt queued behind Claude's turn keeps the phone's name, and the prompt reaches clients
// before the queue they see goes empty.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { waiter } from '../helpers/e2e.ts'
import { eventMsgs, listen, makeWorld, sessionMsgs, settle, Transcript, withClockAhead } from './world.ts'

const world = makeWorld('queued')
after(() => world.remove())

const hub = await import('../../src/hub.ts')

test('a phone prompt queued behind a turn keeps its sender, and its event arrives before the queue shows empty', async () => {
  const id = randomUUID()
  const cwd = world.folder('lantern-maps')
  const termId = `term-${randomUUID().slice(0, 8)}`
  const clientId = `phone-${randomUUID().slice(0, 8)}`
  const words = 'also rename the compass helper to bearingFor'
  const commandUuid = randomUUID()

  const t = new Transcript(world.transcriptFor(cwd, id), id, cwd)
  t.write(t.prompt('draw the coastline tiles at double resolution', { promptSource: 'typed' }))

  const rec = hub.upsertSession(id, {
    cwd,
    transcriptPath: t.path,
    state: 'working',
    origin: 'terminal',
    term: { id: termId, mac: 1, phone: 1 },
    lastActivityAt: Date.now(),
  })
  hub.ensureParsed(rec)

  const feed = listen(hub.addClient)
  try {
    const until = waiter({ ms: 2000, every: 25, detail: () => `messages so far: ${JSON.stringify(feed.got).slice(0, 1500)}` })

    // Step 1: the phone's send into the shared terminal is noted, then Claude Code queues those words.
    hub.notePaste(termId, clientId, words)
    t.append(t.queue('enqueue', { content: words }))
    hub.pollTranscripts()

    await until('a session message for this session with a one-entry queue', () =>
      sessionMsgs(feed.got, id).some((m) => Array.isArray(m.session.queue) && m.session.queue.length === 1),
    )
    const queued = hub.getSession(id)!
    assert.equal(queued.queue.length, 1, 'one prompt is queued')
    assert.equal(queued.queue[0]!.text, words, 'the queue entry holds the words the phone sent')
    assert.equal(queued.queue[0]!.clientId, clientId, 'the queue entry is named as the sending phone’s')
    assert.equal(queued.queued, 1, 'queued counts the one prompt')
    const shown = sessionMsgs(feed.got, id).filter((m) => m.session.queue.length === 1).at(-1)!
    assert.equal(shown.session.queue[0].text, words, 'clients see the queued words')
    assert.equal(shown.session.queue[0].clientId, clientId, 'clients see whose prompt is queued')
    assert.equal(shown.session.queued, 1, 'clients see a count of 1')

    // Step 2: Claude takes the prompt mid-turn; its own line is not written yet.
    const beforeRemove = feed.got.length
    t.append(t.queue('remove', { content: words, reason: 'absorbed_mid_turn', commandUuid }))
    hub.pollTranscripts()
    await settle()

    assert.equal(hub.getSession(id)!.queued, 1, 'queued stays 1 while the absorbed prompt’s own line is not in the transcript')
    for (const m of sessionMsgs(feed.since(beforeRemove), id)) {
      assert.equal(m.session.queued, 1, 'no session message after the remove line shows the queue empty yet')
    }
    assert.equal(
      eventMsgs(feed.got, id).filter((m) => m.event?.id === commandUuid).length,
      0,
      'no event for the absorbed prompt goes out while its line may still be written',
    )

    // Step 3: more than 3 s later, with nothing new in the transcript, the hub gives the prompt out itself.
    const beforeLate = feed.got.length
    withClockAhead(4000, () => hub.pollTranscripts())

    await until('an event message with the commandUuid as its id', () =>
      eventMsgs(feed.got, id).some((m) => m.event?.id === commandUuid),
    )
    await until('a session message for this session whose queued is 0', () => sessionMsgs(feed.got, id).some((m) => m.session.queued === 0))

    const late = feed.since(beforeLate)
    const event = eventMsgs(late, id).find((m) => m.event?.id === commandUuid)
    assert.ok(event, 'the event for the absorbed prompt is sent by the late poll')
    assert.equal(event.event.clientId, clientId, 'the prompt’s event is named as the sending phone’s')
    assert.equal(hub.getSession(id)!.queued, 0, 'the queue is empty once the prompt is given out')

    const eventAt = feed.got.findIndex((m) => m?.t === 'event' && m.sessionId === id && m.event?.id === commandUuid)
    const emptyAt = feed.got.findIndex((m) => m?.t === 'session' && m.session?.id === id && m.session.queued === 0)
    assert.ok(
      eventAt < emptyAt,
      `the prompt's event (message ${eventAt}) comes before the first session message with an empty queue (message ${emptyAt}), so the phone never shows the prompt gone`,
    )
  } finally {
    feed.remove()
  }
})
