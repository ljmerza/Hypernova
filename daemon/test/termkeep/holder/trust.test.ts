import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { describe, test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { launch, stop, Conn, agent, agentEnvFor, root, until, readLog } from './helpers.ts'

let n = 0
type Happening = { k: string; data?: string; option?: string; at: number }

/**
 * What a run waits for before its events are read:
 * - 'chose': the stand-in got Enter;
 * - a RegExp: the holder logged that (for this holder);
 * - { reference }: a holder that does answer (Claude Code's or Codex's prompt), started once this one's prompt is
 *   drawn, has answered: had this holder been going to answer, it would have by then.
 */
type Done = 'chose' | RegExp | { reference: 'claude' | 'codex' }

async function run(opts: {
  name?: string; autoTrust?: boolean; env?: Record<string, string>; codex?: boolean; done: Done
}): Promise<{ events: Happening[]; screen: string; id: string; tChose: number | null; readEvents: () => Happening[] }> {
  const log = path.join(root, `trust-${++n}.jsonl`)
  const file = agent('trust', opts.name ?? 'claude')
  const h = await launch({
    file,
    autoTrust: opts.autoTrust ?? true,
    env: agentEnvFor({ TRUST_LOG: log, ...(opts.codex ? { TRUST_KIND: 'codex' } : {}), ...(opts.env ?? {}) }),
    ...(opts.codex ? { agent: 'codex' as const, codexSocket: path.join(root, 'no-codex-here.sock') } : {}),
  })
  const events = (): Happening[] =>
    fs.existsSync(log) ? fs.readFileSync(log, 'utf8').split('\n').filter(Boolean).map(l => JSON.parse(l)) : []
  try {
    const ctl = await Conn.hello(h.id, 'control')
    await ctl.waitScreen(t => t.includes('Enter to confirm'), 10000, 'the trust prompt')
    const done = opts.done
    if (done === 'chose') await until(() => events().some(e => e.k === 'chose'), 15000, 'the choice')
    else if (done instanceof RegExp) {
      await until(() => readLog().split('\n').some(l => l.includes(`[${h.id}] `) && done.test(l)), 15000, String(done))
    } else {
      const ref = await run(done.reference === 'codex' ? { codex: true, name: 'codex-tui', done: 'chose' } : { done: 'chose' })
      assert.ok(ref.events.some(e => e.k === 'chose'), 'the reference answered')
    }
    const ev = events()
    const drawn = ev.find(e => e.k === 'drawn')
    const chose = ev.find(e => e.k === 'chose')
    // Timed from the stand-in's first drawing, which comes before the holder can see the prompt.
    const tChose = drawn && chose ? chose.at - drawn.at : null
    return { events: ev, screen: (await ctl.screen()).text, id: h.id, tChose, readEvents: events }
  } finally {
    await stop(h)
  }
}

const keys = (ev: Happening[]): string[] => ev.filter(e => e.k === 'key').map(e => e.data as string)

describe('the trust prompt', { concurrency: true }, () => {
  test('Claude Code: moves down to the answer under the cursor, then presses Enter', async () => {
    const r = await run({ done: 'chose' })
    assert.deepEqual(keys(r.events), ['\x1b[B', '\r'])
    assert.equal(r.events.find(e => e.k === 'chose')?.option, 'Yes, I trust this folder')
    assert.ok(r.tChose !== null && r.tChose >= 1200, `answered at ${r.tChose} ms (0.9 s wait, then a Down and 0.4 s)`)
    assert.match(readLog(), new RegExp(`\\[${r.id}\\] answered the trust prompt`))
  })

  test('Claude Code: already under the cursor, without a number', async () => {
    const r = await run({ env: { TRUST_OPTIONS: JSON.stringify(['Yes, I trust this folder', 'No, exit']), TRUST_NUMBERS: '0' }, done: 'chose' })
    assert.deepEqual(keys(r.events), ['\r'])
  })

  test('Claude Code: never found under the cursor: six Downs and nothing more', async () => {
    const r0 = await run({ env: { TRUST_CURSOR: '>' }, done: /could not find the trust answer/ })
    // The holder logs that 0.4 s after its last Down; on a busy machine the stand-in may record it a bit later.
    const r = { ...r0, events: await until(() => {
      const ev = r0.readEvents()
      return keys(ev).length >= 6 ? ev : null
    }, 10000, 'six Downs') }
    assert.deepEqual(keys(r.events), Array(6).fill('\x1b[B'))
    assert.match(readLog(), new RegExp(`\\[${r.id}\\] could not find the trust answer`))
  })

  test('Claude Code: other wording is never answered', async () => {
    const r = await run({ env: { TRUST_OPTIONS: JSON.stringify(['No, exit', 'Yes, I trust this repository']) }, done: { reference: 'claude' } })
    assert.deepEqual(keys(r.events), [])
  })

  test('without autoTrust nothing is pressed', async () => {
    const r = await run({ autoTrust: false, done: { reference: 'claude' } })
    assert.deepEqual(keys(r.events), [])
  })

  test('another program is never answered', async () => {
    const [r, r2] = await Promise.all([
      run({ name: 'claude-helper', done: { reference: 'claude' } }),
      run({ name: 'Claude', done: { reference: 'claude' } }),
    ])
    assert.deepEqual(keys(r.events), [])
    assert.deepEqual(keys(r2.events), [])
  })

  test("Codex: Enter on '› 1. Trust and continue'", async () => {
    const r = await run({ codex: true, name: 'codex-tui', done: 'chose' })
    assert.deepEqual(keys(r.events), ['\r'])
    assert.equal(r.events.find(e => e.k === 'chose')?.option, 'Trust and continue')
    assert.ok(r.tChose !== null && r.tChose >= 500, `answered at ${r.tChose} ms`)
    assert.match(readLog(), new RegExp(`\\[${r.id}\\] answered Codex's trust prompt`))
  })

  test('Codex: with the cursor elsewhere, nothing is pressed', async () => {
    const r = await run({ codex: true, name: 'codex-tui', env: { TRUST_START: '1' }, done: /could not answer Codex's trust prompt/ })
    assert.deepEqual(keys(r.events), [])
    assert.match(readLog(), new RegExp(`\\[${r.id}\\] could not answer Codex's trust prompt`))
  })

  test("Codex's wording on a Claude Code holder is not answered, nor Claude Code's on a Codex holder", async () => {
    const [r, r2] = await Promise.all([
      run({ env: { TRUST_KIND: 'codex' }, done: { reference: 'claude' } }),
      run({ codex: true, name: 'claude', env: { TRUST_KIND: 'claude', TRUST_START: '1' }, done: { reference: 'codex' } }),
    ])
    assert.deepEqual(keys(r.events), [])
    assert.deepEqual(keys(r2.events), [])
  })
})
