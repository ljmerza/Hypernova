// An older holder (one started before holders put the space back themselves) gets the space after a prompt that ends in a
// file mention from the daemon instead. A quoted mention, a path with a space in it included, gets it too (docs/DECISIONS.md,
// "Files in Attach…").
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import { setup, makeHost, addSession, endAll, sid, olderHolder, boxScreen, type Rig } from './helpers.ts'

const env = await setup('mentions')
const rigs: Rig[] = []
after(async () => {
  for (const r of rigs) await endAll(r, [])
  fs.rmSync(env.dirs.root, { recursive: true, force: true })
})

async function older(t: any, opts: any = {}) {
  const h = await olderHolder(env, opts)
  t.after(() => h.stop())
  const rr = makeHost(env)
  rigs.push(rr)
  const s = sid()
  addSession(rr, env.dirs, s, { pid: 910700 + Math.floor(Math.random() * 1000) })
  rr.holders.scan()
  assert.ok(await rr.holders.waitFor(h.id))
  rr.upsert(s, { term: { id: h.id, mac: 0, phone: 0 } })
  return { h, rr }
}

const cases: [string, string, string][] = [
  ['only a quoted mention with a space in its path', '@"/tmp/a b.txt"', '@"/tmp/a b.txt" '],
  ['only a quoted mention', '@"/tmp/a.txt"', '@"/tmp/a.txt" '],
  ['two quoted mentions, the last with a space', '@"/tmp/a.txt" @"/tmp/b c.txt"', '@"/tmp/a.txt" @"/tmp/b c.txt" '],
  ['two quoted mentions, the first with a space', '@"/tmp/a b.txt" @"/tmp/c.txt"', '@"/tmp/a b.txt" @"/tmp/c.txt" '],
  ['mentions followed by words', '@"/tmp/a b.txt" @"/tmp/c.txt"\n\nsummarise these', '@"/tmp/a b.txt" @"/tmp/c.txt"\n\nsummarise these'],
  ['words, then a quoted mention with a space', 'look at @"/tmp/a b.txt"', 'look at @"/tmp/a b.txt" '],
  ['a quote that closes inside words is no mention', 'mail @"x y" now', 'mail @"x y" now'],
]

test('older holder: a prompt ending in a mention, quoted or not, is sent with a space after it', async t => {
  const { h, rr } = await older(t)
  h.state.screen = boxScreen('')
  for (const [name, text] of cases) {
    h.state.answers.push({ ok: true })
    const r = await rr.sessionsApi.typeInto(h.id, text, false)
    assert.equal(r.ok, true, `${name}: ${JSON.stringify(r)}`)
  }
  const got = cases.map(([name], i) => [name, h.pastes()[i]?.text])
  const want = cases.map(([name, , sent]) => [name, sent])
  assert.deepEqual(got, want)
})

test('a holder that puts the space back itself is sent the text as it is', async t => {
  const { h, rr } = await older(t, { caps: ['replace', 'mode', 'queued', 'unqueue'] })
  h.state.answers.push({ ok: true, queued: false })
  await rr.sessionsApi.typeInto(h.id, '@"/tmp/a b.txt"', false)
  assert.equal(h.pastes()[0].text, '@"/tmp/a b.txt"')
})
