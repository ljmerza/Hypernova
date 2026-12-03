// SPEC.md, A: reading a transcript (parseTranscript): what stops a session, what the phone shows, and what
// the transcript tells the account.
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { after, describe, test } from 'node:test'
import { endWorld, makeWorld, view, withoutTs } from './helpers/world.ts'

const fixtures = join(import.meta.dirname, '..', 'fixtures')
const world = await makeWorld('hn-transcript-blockers-', join(fixtures, 'fake-claude.sh'))

// The product, only after the environment.
const { wholeTranscript: parseTranscript } = await import('../../src/normalize.ts')
const { cancelSignin: cancelLogin } = await import('../../src/account.ts')

after(async () => {
  await endWorld(world, cancelLogin)
})

const lines: Record<string, any> = JSON.parse(readFileSync(join(fixtures, 'account-lines', 'lines.json'), 'utf8'))

/** A transcript: entries as JSON, one per line, joined with "\n". */
const transcript = (...entries: unknown[]): string => entries.map((e) => JSON.stringify(e)).join('\n')
const at = (entry: Record<string, any>): number => Date.parse(entry.timestamp)
const textOf = (entry: Record<string, any>): string => entry.message.content[0].text

const limitText = textOf(lines.limit)
const limitResetsAt: number = lines.limit.apiErrorParams.rate_limit_info.resetsAt * 1000
const replyText = textOf(lines.reply)
const armedText = 'Usage limit reached · continuing automatically at 11:15am (Europe/Lisbon)'
const cancelledText = 'Automatic continue cancelled'
const signedOutText = textOf(lines.signedOut)

/** A new prompt of the person's, a fresh uuid, at [iso]. */
function newPrompt(iso: string, words: string, parentUuid: string | null): Record<string, any> {
  return { ...lines.prompt, uuid: randomUUID(), timestamp: iso, parentUuid, message: { role: 'user', content: words } }
}

/** A new reply of Claude's to [parent], a fresh uuid, at [iso]. */
function newReply(iso: string, words: string, parentUuid: string): Record<string, any> {
  return {
    ...lines.reply,
    uuid: randomUUID(),
    timestamp: iso,
    parentUuid,
    message: { ...lines.reply.message, id: `msg_test_${randomUUID().slice(0, 8)}`, content: [{ type: 'text', text: words }] },
  }
}

const kinds = (xs: unknown[]): string[] => xs.map((x) => view(x).kind)
const notes = (xs: unknown[]): { kind: string; at: number }[] => xs.map((x) => ({ kind: view(x).kind, at: view(x).at }))
const eventById = (events: unknown[], id: string): Record<string, any> => {
  const found = events.find((e) => view(e).id === id)
  assert.ok(found, `no event with id ${id} among ${JSON.stringify(events)}`)
  return view(found)
}

describe('reading a transcript: what stops the session', () => {
  test('A1: a usage limit is one warn notice with blocker "limit", never Claude\'s words', () => {
    const read = parseTranscript(transcript(lines.limit))

    assert.equal(read.events.length, 1, `events: ${JSON.stringify(read.events)}`)
    const [event] = read.events
    assert.deepEqual(withoutTs(event), { id: lines.limit.uuid, kind: 'notice', text: limitText, tone: 'warn', blocker: 'limit' })
    assert.equal(typeof view(event).ts, 'number', 'the notice has a time')
    assert.ok(!read.events.some((e) => view(e).kind === 'assistant'), 'the limit never shows as Claude\'s words')
    assert.notEqual(read.lastText, limitText, 'the limit never becomes lastText')

    assert.deepEqual(read.blocker, {
      id: lines.limit.uuid,
      at: at(lines.limit),
      blocked: { kind: 'limit', text: limitText, resetsAt: limitResetsAt, autoResumeAt: null },
    })
  })

  test('A2: a reply before the limit stays the last words; the continue line after it arms the auto-resume', () => {
    // A second prompt between the reply and the limit, and the limit answering it.
    const second = newPrompt('2026-11-05T09:01:55.000Z', 'Now run the whole test suite', lines.reply.uuid)
    assert.ok(at(lines.reply) < at(second) && at(second) < at(lines.limit))
    const limit = { ...lines.limit, parentUuid: second.uuid }

    const read = parseTranscript(transcript(lines.prompt, lines.reply, second, limit, lines.armed))

    assert.equal(read.lastText, replyText)
    assert.deepEqual(kinds(read.events), ['user', 'assistant', 'user', 'notice', 'notice'], JSON.stringify(read.events))
    assert.equal(view(read.events[0]).text, lines.prompt.message.content)
    assert.equal(view(read.events[1]).text, replyText)
    assert.equal(view(read.events[2]).text, 'Now run the whole test suite')
    assert.deepEqual(withoutTs(read.events[3]), { id: lines.limit.uuid, kind: 'notice', text: limitText, tone: 'warn', blocker: 'limit' })
    assert.deepEqual(withoutTs(read.events[4]), { id: lines.armed.uuid, kind: 'notice', text: armedText, tone: 'info' })
    assert.ok(!('blocker' in view(read.events[4])), 'the armed line carries no blocker')

    assert.deepEqual(read.blocker, {
      id: lines.limit.uuid,
      at: at(lines.limit),
      blocked: { kind: 'limit', text: limitText, resetsAt: limitResetsAt, autoResumeAt: limitResetsAt },
    })

    assert.deepEqual(notes(read.account), [
      { kind: 'healthy', at: at(lines.prompt) }, // the time of the prompt the reply answered, not the reply's own
      { kind: 'blocker', at: at(lines.limit) },
      { kind: 'notice', at: at(lines.armed) },
    ])
  })

  test('A3: the auto-continue cancelled: still blocked, no auto-resume; the line stops before its re-arming hint', () => {
    const read = parseTranscript(transcript(lines.limit, lines.armed, lines.cancelled))

    const blocker = view(read.blocker)
    assert.ok(read.blocker, 'the limit still blocks')
    assert.equal(blocker.id, lines.limit.uuid)
    assert.deepEqual(blocker.blocked, { kind: 'limit', text: limitText, resetsAt: limitResetsAt, autoResumeAt: null })

    const cancelled = eventById(read.events, lines.cancelled.uuid)
    assert.deepEqual(withoutTs(cancelled), { id: lines.cancelled.uuid, kind: 'notice', text: cancelledText, tone: 'info' })
    assert.ok(!cancelled.text.includes('re-arm'), `the re-arming hint is left out: ${cancelled.text}`)
  })

  test('A4: "available again" ends the limit', () => {
    const read = parseTranscript(transcript(lines.limit, lines.availableAgain))
    assert.equal(read.blocker, null)
  })

  test('A5: a reply after the limit ends it and becomes the last words', () => {
    const prompt = newPrompt('2026-11-05T11:20:00.000Z', 'Carry on with the callers', lines.limit.uuid)
    const reply = newReply('2026-11-05T11:20:41.000Z', 'Done: the last two callers now use readSettings.', prompt.uuid)

    const read = parseTranscript(transcript(lines.limit, prompt, reply))

    assert.equal(read.blocker, null)
    assert.equal(read.lastText, 'Done: the last two callers now use readSettings.')
  })

  test('A6: signed out blocks as "logged_out"; a /login that worked ends it', () => {
    const out = parseTranscript(transcript(lines.signedOut))
    assert.ok(out.blocker, 'signed out blocks')
    assert.deepEqual(view(out.blocker).blocked, { kind: 'logged_out', text: signedOutText, resetsAt: null, autoResumeAt: null })
    assert.equal(view(out.blocker).id, lines.signedOut.uuid)
    assert.equal(view(out.blocker).at, at(lines.signedOut))
    const notice = eventById(out.events, lines.signedOut.uuid)
    assert.equal(notice.kind, 'notice')
    assert.equal(notice.tone, 'error')
    assert.equal(notice.blocker, 'logged_out')
    assert.ok(!out.events.some((e) => view(e).kind === 'assistant'), 'the error never shows as Claude\'s words')

    const back = parseTranscript(transcript(lines.signedOut, lines.loginDone))
    assert.equal(back.blocker, null)
    assert.deepEqual(kinds(back.account), ['blocker', 'login'])
  })

  test('A7: a helper\'s limit in the session\'s own transcript shows nothing and blocks nothing, but tells the account', () => {
    const read = parseTranscript(transcript({ ...lines.limit, isSidechain: true }))
    assert.deepEqual(read.events, [])
    assert.equal(read.blocker, null)
    assert.deepEqual(kinds(read.account), ['blocker'])
  })

  test('A8: a fork\'s copies of its parent show but neither block nor tell the account; its own limit does', () => {
    const fork = randomUUID()
    const parent = lines.prompt.sessionId
    const copy = (entry: Record<string, any>) => ({ ...entry, sessionId: fork, forkedFrom: { sessionId: parent, messageUuid: entry.uuid } })
    const copies = [copy(lines.prompt), copy(lines.limit)]

    const copied = parseTranscript(transcript(...copies))
    assert.deepEqual(kinds(copied.events), ['user', 'notice'], JSON.stringify(copied.events))
    assert.equal(view(copied.events[1]).id, lines.limit.uuid)
    assert.equal(view(copied.events[1]).blocker, 'limit')
    assert.equal(copied.blocker, null, 'the parent\'s limit doesn\'t block the fork')
    assert.deepEqual(copied.account, [], 'the parent\'s entries tell the account nothing again')

    const ownPrompt: Record<string, any> = { ...newPrompt('2026-11-05T09:30:00.000Z', 'Try it on the fork', lines.limit.uuid), sessionId: fork }
    const ownLimit = { ...lines.limit, uuid: randomUUID(), timestamp: '2026-11-05T09:30:02.000Z', parentUuid: ownPrompt.uuid, sessionId: fork }

    const own = parseTranscript(transcript(...copies, ownPrompt, ownLimit))
    assert.ok(own.blocker, 'the fork\'s own limit blocks it')
    assert.equal(view(own.blocker).id, ownLimit.uuid)
    assert.deepEqual(kinds(own.account), ['blocker'])
  })
})
