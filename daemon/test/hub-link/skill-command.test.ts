// B4. When a custom command turns out to be a skill, clients get its event again, now marked a skill, and
// only once.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { join } from 'node:path'
import { waiter } from '../helpers/e2e.ts'
import { eventMsgs, listen, makeWorld, settle, Transcript } from './world.ts'

const world = makeWorld('skill')
after(() => world.remove())

const hub = await import('../../src/hub.ts')

test('a command found to be a skill is resent once as a skill, and not again on the next poll', async () => {
  const id = randomUUID()
  const cwd = world.folder('beehive-dash')
  const name = 'tidy-hive-docs'
  const words = 'the swarm alerts page'

  const t = new Transcript(world.transcriptFor(cwd, id), id, cwd)
  const cmd = t.custom(`/${name}`, words, { promptSource: 'typed' })
  t.write(cmd)

  const rec = hub.upsertSession(id, { workFolder: cwd, transcriptPath: t.path, condition: 'busy', startedIn: 'tty', recentTime: Date.now() })
  hub.ensureParsed(rec)

  const feed = listen(hub.addClient)
  try {
    const until = waiter({ ms: 2000, every: 25, detail: () => `messages so far: ${JSON.stringify(feed.got).slice(0, 1500)}` })

    t.append(t.skillBase(cmd.uuid, join(world.home, '.claude', 'skills', name), '# Tidy hive docs\nKeep pages short.'))
    hub.pollTranscripts()
    await until('an event message for the command line', () => eventMsgs(feed.got, id).some((m) => m.post?.ref === cmd.uuid))
    await settle()

    const resent = eventMsgs(feed.got, id).filter((m) => m.post?.ref === cmd.uuid)
    assert.equal(resent.length, 1, 'the command’s event is sent once')
    assert.deepEqual(resent[0].post.slashCall, { handle: `/${name}`, arguments: words, category: 'ability' }, 'the resent event marks the command a skill')

    const before = feed.got.length
    hub.pollTranscripts()
    await settle()
    assert.deepEqual(eventMsgs(feed.since(before), id), [], 'a poll with nothing appended sends no event for the session')
  } finally {
    feed.remove()
  }
})
