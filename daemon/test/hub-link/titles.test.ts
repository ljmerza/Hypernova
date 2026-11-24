// B3. A session's title comes from its first prompt, the same in History (discover) as when it is opened
// (the whole transcript read): settings-like commands are passed over for a plain prompt, a transcript of
// only such commands is named by its first command as typed, and keys in a command's words are masked.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { join } from 'node:path'
import { fakeKey, makeWorld, Transcript } from './world.ts'

const world = makeWorld('titles')
after(() => world.remove())

const hub = await import('../../src/hub.ts')

type Case = { name: string; id: string; title: string }
const cases: Case[] = []

function transcript(folder: string): Transcript {
  const id = randomUUID()
  const cwd = world.folder(folder)
  return new Transcript(world.transcriptFor(cwd, id), id, cwd)
}

// Every transcript is on disk before discover() runs.
{
  const t = transcript('quarry-ledger')
  t.write(
    t.builtin('/model', 'opus'),
    t.builtin('/effort', 'high'),
    t.builtin('/permissions', ''),
    t.prompt('total the gravel invoices by month', { promptSource: 'typed' }),
    t.prompt('then flag anything over budget', { promptSource: 'typed' }),
  )
  cases.push({ name: 'settings commands, then a plain prompt', id: t.sessionId, title: 'total the gravel invoices by month' })
}
{
  const t = transcript('orchard-sync')
  t.write(t.builtin('/status', ''), t.prompt([{ type: 'text', text: 'pair the pear rows with their sensors' }], { promptSource: 'typed' }))
  cases.push({ name: 'a settings command, then a plain prompt given as text blocks', id: t.sessionId, title: 'pair the pear rows with their sensors' })
}
{
  const t = transcript('kiln-notes')
  t.write(t.builtin('/theme', 'light'), t.builtin('/model', 'sonnet'), t.builtin('/cost', ''))
  cases.push({ name: 'only settings commands', id: t.sessionId, title: '/theme light' })
}
{
  const t = transcript('ferry-deploy')
  const key = fakeKey.sk()
  t.write(t.custom('/ship-ferry', `stage berth seven using ${key} then wait`))
  cases.push({ name: 'a custom command with an sk- key in its words', id: t.sessionId, title: '/ship-ferry stage berth seven using ••• then wait' })
}
{
  const t = transcript('loom-release')
  const key = fakeKey.ghp()
  const cmd = t.custom('/weave-release', `tag v3 with ${key} and announce`)
  t.write(cmd, t.skillBase(cmd.uuid, join(world.home, '.claude', 'skills', 'weave-release'), '# Weave release\nTag and announce.'))
  cases.push({ name: 'a skill with a ghp_ token in its words', id: t.sessionId, title: '/weave-release tag v3 with ••• and announce' })
}
{
  const t = transcript('silo-audit')
  const key = fakeKey.akia()
  t.write(t.custom('/audit-silo', `north bucket ${key} read only`), t.prompt('and summarise what you found'))
  cases.push({ name: 'a custom command with an AKIA key in its words, then a prompt', id: t.sessionId, title: '/audit-silo north bucket ••• read only' })
}

before(() => hub.discover())

for (const c of cases) {
  test(`title from ${c.name}: the same in History and when opened`, () => {
    const rec = hub.getSession(c.id)
    assert.ok(rec, `discover() lists the transcript of session ${c.id}`)
    assert.equal(rec.heading, c.title, 'History’s title')
    hub.ensureParsed(rec)
    assert.equal(hub.getSession(c.id)!.heading, c.title, 'the title once the whole transcript is read')
  })
}
