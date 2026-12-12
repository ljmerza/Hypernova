// Change 1: live command output is masked before it reaches a client, including secrets split across pieces.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { cutHeld, KEEP_TAIL, HOLD_LIMIT, QUIET_MS } from '../../src/codex/liveoutput.ts'
import { rig, until, pause, type Rig } from './helpers.ts'

// A fake maskSecrets that knows one token shape: `tok_` and at least 12 letters or digits.
const fakeMask = (t: string) => t.replace(/tok_[A-Za-z0-9]{12,}/g, '[masked]')

// Secret bodies use capitals only; everything else in these tests is lower case.
const S1 = 'tok_QWERTYUIOPASDF'
const S2 = 'tok_ZXCVBNMLKJHGFD'
const S3 = 'tok_POIUYTREWQMNBV'

/** True when any 4-character piece of the secret (or `tok_` itself) shows in the text. */
function leaks(text: string | null | undefined, secret: string): boolean {
  if (!text) return false
  for (let i = 0; i + 4 <= secret.length; i++) if (text.includes(secret.slice(i, i + 4))) return true
  return false
}

const filler = (n: number) => Array.from({ length: n }, (_, i) => `filler line ${String(i).padStart(4, '0')} ok\n`).join('')

type Observed = { evId: string; output: string }

/** A rig whose maskSecrets is the fake, recording every output a client could see. */
async function liveRig(): Promise<{ r: Rig; seen: Observed[]; id: string; turn: string }> {
  const seen: Observed[] = []
  const r = await rig({
    before: (h) => {
      h.maskSecrets = fakeMask
      const resend = h.resendEvent.bind(h)
      h.resendEvent = (id, evId) => {
        const ev = h.chatOf(id).byId.get(evId)
        if (ev && typeof ev.output === 'string') seen.push({ evId, output: ev.output })
        resend(id, evId)
      }
    },
  })
  r.fake.autoPlay = false
  const id = await r.codex.startConversation({ cwd: '/w', context: '' })
  await r.codex.sendPrompt(id, 'go')
  await until(() => r.codex.forTests.turnOf(id) !== null, 2000, 'a running turn')
  return { r, seen, id, turn: r.codex.forTests.turnOf(id)! }
}

async function startCmd(r: Rig, id: string, turn: string, itemId: string): Promise<void> {
  r.fake.notify('item/started', { threadId: id, turnId: turn, item: { id: itemId, type: 'commandExecution', command: 'run', status: 'inProgress' } })
  await until(() => r.host.events(id).some((e) => e.id === itemId), 2000, 'the tool row')
}

const outputOf = (r: Rig, id: string, itemId: string) => r.host.events(id).find((e) => e.id === itemId)?.output as string | null | undefined

/** Sends pieces one by one, checking after each that nothing a client can see leaks. */
async function play(r: Rig, id: string, itemId: string, pieces: string[], secrets: string[], seen: Observed[]): Promise<void> {
  for (const d of pieces) {
    r.fake.notify('item/commandExecution/outputDelta', { threadId: id, itemId, delta: d })
    await pause(5)
    for (const s of secrets) assert.ok(!leaks(outputOf(r, id, itemId), s), `leaked ${s}: ${outputOf(r, id, itemId)}`)
  }
  for (const x of seen) for (const s of secrets) assert.ok(!leaks(x.output, s), `a send leaked ${s}`)
}

/** What was shown so far is a prefix of the masked whole stream. */
function isPrefixOfMasked(shown: string | null | undefined, whole: string): void {
  assert.ok(fakeMask(whole).startsWith(shown ?? ''), `not a prefix of the masked stream: ${JSON.stringify(shown?.slice(-80))}`)
}

test('cutHeld: the tail, the last line, a mask across the cut, quiet, the limit', () => {
  // short text: nothing goes yet
  assert.deepEqual(cutHeld('hello\n', fakeMask, 'piece'), { send: '', keep: 'hello\n' })
  // complete lines past the tail go out, the rest stays
  const text = filler(20)
  const c = cutHeld(text, fakeMask, 'piece')
  assert.equal(c.send + c.keep, text)
  assert.ok(c.keep.length >= KEEP_TAIL && c.keep.length < KEEP_TAIL + 30)
  // the cut doesn't end inside the unfinished last line
  const growing = 'done\n' + 'x'.repeat(400)
  assert.deepEqual(cutHeld(growing, fakeMask, 'piece'), { send: 'done\n', keep: 'x'.repeat(400) })
  // a token right across the cut: held back to before it, the token never split
  const across = 'a '.repeat(100) + S1 + ' ' + 'b '.repeat(140) + '\n'
  const cut = cutHeld(across, fakeMask, 'piece')
  assert.ok(!leaks(cut.send, S1))
  assert.equal(cut.send + fakeMask(cut.keep), fakeMask(across))
  // quiet: every complete line, masked; the unfinished line stays
  assert.deepEqual(cutHeld(`one ${S1}\ntwo\npart tok_QW`, fakeMask, 'quiet'), { send: 'one [masked]\ntwo\n', keep: 'part tok_QW' })
  // the limit: one line with no line ending, past 64 KB: the oldest goes out, masked
  const big = S2 + ' ' + 'y '.repeat(HOLD_LIMIT / 2 + 100)
  const b = cutHeld(big, fakeMask, 'piece')
  assert.ok(b.keep.length <= HOLD_LIMIT)
  assert.ok(b.send.startsWith('[masked] y'))
  assert.equal(b.send + fakeMask(b.keep), fakeMask(big))
  // the limit with no break at all: the oldest goes, exactly down to the limit
  const solid = 'z'.repeat(HOLD_LIMIT + 10)
  assert.deepEqual(cutHeld(solid, fakeMask, 'piece'), { send: 'z'.repeat(10), keep: 'z'.repeat(HOLD_LIMIT) })
  // a token right on the limit's cut, no break before it: the cut moves past the token, never through it
  const onCut = 'q'.repeat(HOLD_LIMIT - 5) + ' ' + S3 + ' ' + 'r'.repeat(20)
  const oc = cutHeld('p'.repeat(10) + onCut, fakeMask, 'piece')
  assert.ok(!leaks(oc.send, S3))
  assert.equal(oc.send + fakeMask(oc.keep), fakeMask('p'.repeat(10) + onCut))
})

test('live output: a token whole in a piece', async () => {
  const { r, seen, id, turn } = await liveRig()
  try {
    await startCmd(r, id, turn, 'c1')
    const pieces = [`key=${S1}\n`, filler(20)]
    await play(r, id, 'c1', pieces, [S1], seen)
    await until(() => (outputOf(r, id, 'c1') ?? '').includes('key=[masked]\n'), 2000, 'the masked line')
    isPrefixOfMasked(outputOf(r, id, 'c1'), pieces.join(''))
  } finally { await r.done() }
})

test('live output: a token split across two pieces, and across three', async () => {
  const { r, seen, id, turn } = await liveRig()
  try {
    await startCmd(r, id, turn, 'c2')
    const two = [filler(12) + 'first ' + S1.slice(0, 9), S1.slice(9) + ' end\n' + filler(12)]
    await play(r, id, 'c2', two, [S1], seen)
    // the masked line is held until the quiet flush (too little text after it), so wait for the flush, with room
    await until(() => (outputOf(r, id, 'c2') ?? '').includes('first [masked] end\n'), QUIET_MS + 3000, 'two pieces masked')
    isPrefixOfMasked(outputOf(r, id, 'c2'), two.join(''))

    await startCmd(r, id, turn, 'c3')
    const three = [filler(15) + 'x tok_', 'POIUY', 'TREWQMNBV y\n' + filler(12)]
    await play(r, id, 'c3', three, [S3], seen)
    // the same: only the quiet flush lets this line out, so wait for the flush, with room
    await until(() => (outputOf(r, id, 'c3') ?? '').includes('x [masked] y\n'), QUIET_MS + 3000, 'three pieces masked')
    isPrefixOfMasked(outputOf(r, id, 'c3'), three.join(''))
  } finally { await r.done() }
})

test('live output: several tokens on one line', async () => {
  const { r, seen, id, turn } = await liveRig()
  try {
    await startCmd(r, id, turn, 'c4')
    const line = `a=${S1} b=${S2} c=${S3}\n`
    const pieces = [line.slice(0, 10), line.slice(10, 30), line.slice(30), filler(20)]
    await play(r, id, 'c4', pieces, [S1, S2, S3], seen)
    await until(() => (outputOf(r, id, 'c4') ?? '').includes('a=[masked] b=[masked] c=[masked]\n'), 2000, 'all three masked')
    isPrefixOfMasked(outputOf(r, id, 'c4'), pieces.join(''))
  } finally { await r.done() }
})

test('live output: no token, complete lines arrive promptly', async () => {
  const { r, seen, id, turn } = await liveRig()
  try {
    await startCmd(r, id, turn, 'c5')
    let all = ''
    for (let i = 0; i < 40; i++) {
      const line = `building step ${String(i).padStart(3, '0')} of the plain output\n`
      all += line
      r.fake.notify('item/commandExecution/outputDelta', { threadId: id, itemId: 'c5', delta: line })
    }
    // well before the quiet flush: everything but about the last 256 characters is out, cut at a line end
    await until(() => (outputOf(r, id, 'c5') ?? '').length + (r.codex.forTests.heldOf(id).c5 ?? 0) === all.length, 500, 'every piece taken')
    const shown = outputOf(r, id, 'c5')!
    assert.ok(shown.length >= all.length - KEEP_TAIL - 50, 'out promptly')
    assert.ok(shown.endsWith('\n'))
    assert.ok(all.startsWith(shown))
    // and the client heard of it within the throttle
    await until(() => seen.some((x) => x.evId === 'c5'), 500, 'a resend')
  } finally { await r.done() }
})

test('live output: a quiet item lets out what it holds after 2 seconds, except an unfinished line', async () => {
  const { r, seen, id, turn } = await liveRig()
  try {
    await startCmd(r, id, turn, 'c6')
    await play(r, id, 'c6', ['short\n', `token ${S1}\n`, 'enter value: tok_QWER'], [S1], seen)
    assert.equal(outputOf(r, id, 'c6') ?? null, null)
    await pause(1500)
    assert.equal(outputOf(r, id, 'c6') ?? null, null, 'not before 2 s')
    // waits for the quiet flush, with room for a late timer
    await until(() => outputOf(r, id, 'c6') === 'short\ntoken [masked]\n', QUIET_MS + 3000, 'the quiet flush')
    assert.deepEqual(r.codex.forTests.heldOf(id), { c6: 'enter value: tok_QWER'.length })
    assert.ok(!leaks(outputOf(r, id, 'c6'), S1))
    // the rest of the token arrives later and is still masked
    await play(r, id, 'c6', ['TYUIOPASDF\n'], [S1], seen)
    // too little text for a piece to let the line out: waits for the quiet flush, with room for a late timer
    await until(() => outputOf(r, id, 'c6') === 'short\ntoken [masked]\nenter value: [masked]\n', QUIET_MS + 3000, 'the second flush')
    assert.deepEqual(r.codex.forTests.heldOf(id), {})
  } finally { await r.done() }
})

test('live output: finishing or failing an item, or the turn ending, drops what is held', async () => {
  const { r, seen, id, turn } = await liveRig()
  try {
    await startCmd(r, id, turn, 'c7')
    await play(r, id, 'c7', ['ok\n', 'secret ' + S1.slice(0, 8)], [S1], seen)
    assert.ok(r.codex.forTests.heldOf(id).c7! > 0)
    const full = 'ok\nsecret ' + S1 + '\n'
    r.fake.notify('item/completed', { threadId: id, turnId: turn, item: { id: 'c7', type: 'commandExecution', command: 'run', status: 'completed', aggregatedOutput: full, exitCode: 0 } })
    await until(() => outputOf(r, id, 'c7') === fakeMask(full), 2000, 'the finished output')
    assert.equal(r.codex.forTests.heldOf(id).c7, undefined)

    await startCmd(r, id, turn, 'c8')
    await play(r, id, 'c8', ['boom ' + S2.slice(0, 10)], [S2], seen)
    assert.ok(r.codex.forTests.heldOf(id).c8! > 0)
    r.fake.notify('item/completed', { threadId: id, turnId: turn, item: { id: 'c8', type: 'commandExecution', command: 'run', status: 'failed', aggregatedOutput: 'boom ' + S2, exitCode: 1 } })
    await until(() => r.host.events(id).find((e) => e.id === 'c8')?.status === 'error', 2000, 'the failed row')
    assert.equal(outputOf(r, id, 'c8'), 'boom [masked]')
    assert.equal(r.codex.forTests.heldOf(id).c8, undefined)

    await startCmd(r, id, turn, 'c9')
    await play(r, id, 'c9', ['half ' + S3.slice(0, 7)], [S3], seen)
    assert.ok(r.codex.forTests.heldOf(id).c9! > 0)
    r.fake.end(id, 'interrupted')
    await until(() => r.codex.forTests.turnOf(id) === null, 2000, 'the turn ending')
    assert.deepEqual(r.codex.forTests.heldOf(id), {})
    // and the quiet timer doesn't bring it back
    await pause(2200)
    assert.ok(!leaks(outputOf(r, id, 'c9'), S3))
    assert.deepEqual(r.codex.forTests.heldOf(id), {})
  } finally { await r.done() }
})

test('live output: past 64 KB held, the oldest goes out masked', async () => {
  const { r, seen, id, turn } = await liveRig()
  try {
    await startCmd(r, id, turn, 'c10')
    // one long line with no line ending: nothing goes until the limit
    const start = `first ${S1} `
    const chunk = 'w '.repeat(4096)
    const pieces = [start, ...Array.from({ length: 9 }, () => chunk)]
    await play(r, id, 'c10', pieces, [S1], seen)
    const total = pieces.join('').length
    assert.ok(total > HOLD_LIMIT)
    await until(() => (outputOf(r, id, 'c10') ?? '').startsWith('first [masked] w'), 2000, 'the oldest out')
    const held = r.codex.forTests.heldOf(id).c10!
    assert.ok(held <= HOLD_LIMIT, `held ${held}`)
    isPrefixOfMasked(outputOf(r, id, 'c10'), pieces.join(''))
  } finally { await r.done() }
})

test('live output: two items at once are held apart', async () => {
  const { r, seen, id, turn } = await liveRig()
  try {
    await startCmd(r, id, turn, 'ca')
    await startCmd(r, id, turn, 'cb')
    const a = [filler(10) + 'A ' + S1.slice(0, 6), S1.slice(6) + ' a-end\n', filler(20)]
    const b = [filler(10) + 'B ' + S2.slice(0, 11), S2.slice(11) + ' b-end\n', filler(20)]
    for (let i = 0; i < 3; i++) {
      await play(r, id, 'ca', [a[i]!], [S1, S2], seen)
      await play(r, id, 'cb', [b[i]!], [S1, S2], seen)
    }
    await until(() => (outputOf(r, id, 'ca') ?? '').includes('A [masked] a-end\n'), 1000, 'item a')
    await until(() => (outputOf(r, id, 'cb') ?? '').includes('B [masked] b-end\n'), 1000, 'item b')
    isPrefixOfMasked(outputOf(r, id, 'ca'), a.join(''))
    isPrefixOfMasked(outputOf(r, id, 'cb'), b.join(''))
    const held = r.codex.forTests.heldOf(id)
    assert.ok(held.ca! > 0 && held.cb! > 0)
  } finally { await r.done() }
})
