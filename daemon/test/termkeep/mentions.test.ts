// What reaches the agent's terminal when a prompt ends in a file mention, quoted or not. The phone sends files already on
// the server as `@"<path>"` mentions before the words, and with no words just the mentions; the hub and the daemon trim the
// text, so the holder has to put back the space that keeps Claude Code's file suggestions from taking the Enter. A path
// with a space in it is quoted, and gets the same space (docs/DECISIONS.md, "Files in Attach…").
import { scratch } from './env.ts'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { launch, agentSpec, Client, until, waitGone, tmpFile, events } from './helpers.ts'

void scratch

const cases: [string, string, string][] = [
  ['only a quoted mention with a space in its path', '@"/tmp/a b.txt"', '@"/tmp/a b.txt" '],
  ['only a quoted mention', '@"/tmp/a.txt"', '@"/tmp/a.txt" '],
  ['two quoted mentions, the last with a space', '@"/tmp/a.txt" @"/tmp/b c.txt"', '@"/tmp/a.txt" @"/tmp/b c.txt" '],
  ['two quoted mentions, the first with a space', '@"/tmp/a b.txt" @"/tmp/c.txt"', '@"/tmp/a b.txt" @"/tmp/c.txt" '],
  ['mentions followed by words', '@"/tmp/a b.txt" @"/tmp/c.txt"\n\nsummarise these', '@"/tmp/a b.txt" @"/tmp/c.txt"\n\nsummarise these'],
  ['words, then a quoted mention with a space', 'look at @"/tmp/a b.txt"', 'look at @"/tmp/a b.txt" '],
  ['a quote that closes inside words is no mention', 'mail @"x y" now', 'mail @"x y" now'],
]

test('a prompt ending in a mention, quoted or not, reaches the terminal with a space before the Enter', async () => {
  const ev = tmpFile('ev')
  const k = await launch(agentSpec('box', { events: ev }))
  const c = await Client.open(k.id, { role: 'phone', cols: 100, rows: 30, snapshot: true })
  try {
    await until(async () => /shift\+tab to cycle/.test(await c.screen()), 5000, 'the box drawn')
    for (const [, text] of cases) {
      const r = await c.request({ t: 'paste', text }, 'pasted', 30000)
      assert.equal(r.ok, true, `${JSON.stringify(text)}: ${JSON.stringify(r)}`)
    }
    const typed = events(ev).filter((e: any) => e.paste !== undefined || e.enter !== undefined)
    // Each case's pasted text and the box's text when Enter came, side by side with its name.
    const got = cases.map(([name], i) => [name, typed[2 * i], typed[2 * i + 1]])
    const want = cases.map(([name, , sent]) => [name, { paste: sent }, { enter: sent }])
    assert.deepEqual(got, want)
    assert.equal(typed.length, 2 * cases.length)
  } finally {
    c.send({ t: 'kill' })
    await waitGone(k.pid)
  }
})
