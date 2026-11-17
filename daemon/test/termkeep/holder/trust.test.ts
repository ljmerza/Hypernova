import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { describe, test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { launch, stop, Conn, agent, agentEnvFor, root, sleep, readLog } from './helpers.ts'

let n = 0
type Ev = { k: string; data?: string; option?: string }

async function run(opts: {
  name?: string; autoTrust?: boolean; env?: Record<string, string>; codex?: boolean; watch?: number
}): Promise<{ events: Ev[]; screen: string; id: string; tChose: number | null }> {
  const log = path.join(root, `trust-${++n}.jsonl`)
  const file = agent('trust', opts.name ?? 'claude')
  const h = await launch({
    file,
    autoTrust: opts.autoTrust ?? true,
    env: agentEnvFor({ TRUST_LOG: log, ...(opts.codex ? { TRUST_KIND: 'codex' } : {}), ...(opts.env ?? {}) }),
    ...(opts.codex ? { agent: 'codex' as const, codexSocket: path.join(root, 'no-codex-here.sock') } : {}),
  })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    const t0 = Date.now()
    let tChose: number | null = null
    const end = t0 + (opts.watch ?? 3500)
    while (Date.now() < end) {
      const s = await ctl.screen()
      if (tChose === null && s.text.includes('CHOSE')) tChose = Date.now() - t0
      await sleep(50)
    }
    const events = fs.existsSync(log) ? fs.readFileSync(log, 'utf8').split('\n').filter(Boolean).map(l => JSON.parse(l)) : []
    return { events, screen: (await ctl.screen()).text, id: h.id, tChose }
  } finally {
    await stop(h)
  }
}

const keys = (ev: Ev[]): string[] => ev.filter(e => e.k === 'key').map(e => e.data as string)

describe('the trust prompt', { concurrency: true }, () => {
  test('Claude Code: moves down to the answer under the cursor, then presses Enter', async () => {
    const r = await run({})
    assert.deepEqual(keys(r.events), ['\x1b[B', '\r'])
    assert.deepEqual(r.events.find(e => e.k === 'chose'), { k: 'chose', option: 'Yes, I trust this folder' })
    assert.ok(r.tChose !== null && r.tChose >= 1200, `answered at ${r.tChose} ms (0.9 s wait, then a Down and 0.4 s)`)
    assert.match(readLog(), new RegExp(`\\[${r.id}\\] answered the trust prompt`))
  })

  test('Claude Code: already under the cursor, without a number', async () => {
    const r = await run({ env: { TRUST_OPTIONS: JSON.stringify(['Yes, I trust this folder', 'No, exit']), TRUST_NUMBERS: '0' } })
    assert.deepEqual(keys(r.events), ['\r'])
  })

  test('Claude Code: never found under the cursor: six Downs and nothing more', async () => {
    const r = await run({ env: { TRUST_CURSOR: '>' }, watch: 4500 })
    assert.deepEqual(keys(r.events), Array(6).fill('\x1b[B'))
    assert.match(readLog(), new RegExp(`\\[${r.id}\\] could not find the trust answer`))
  })

  test('Claude Code: other wording is never answered', async () => {
    const r = await run({ env: { TRUST_OPTIONS: JSON.stringify(['No, exit', 'Yes, I trust this repository']) } })
    assert.deepEqual(keys(r.events), [])
  })

  test('without autoTrust nothing is pressed', async () => {
    const r = await run({ autoTrust: false })
    assert.deepEqual(keys(r.events), [])
  })

  test('another program is never answered', async () => {
    const r = await run({ name: 'claude-helper' })
    assert.deepEqual(keys(r.events), [])
    const r2 = await run({ name: 'Claude' })
    assert.deepEqual(keys(r2.events), [])
  })

  test("Codex: Enter on '› 1. Trust and continue'", async () => {
    const r = await run({ codex: true, name: 'codex-tui' })
    assert.deepEqual(keys(r.events), ['\r'])
    assert.deepEqual(r.events.find(e => e.k === 'chose'), { k: 'chose', option: 'Trust and continue' })
    assert.ok(r.tChose !== null && r.tChose >= 500, `answered at ${r.tChose} ms`)
    assert.match(readLog(), new RegExp(`\\[${r.id}\\] answered Codex's trust prompt`))
  })

  test('Codex: with the cursor elsewhere, nothing is pressed', async () => {
    const r = await run({ codex: true, name: 'codex-tui', env: { TRUST_START: '1' } })
    assert.deepEqual(keys(r.events), [])
    assert.match(readLog(), new RegExp(`\\[${r.id}\\] could not answer Codex's trust prompt`))
  })

  test("Codex's wording on a Claude Code holder is not answered, nor Claude Code's on a Codex holder", async () => {
    const r = await run({ env: { TRUST_KIND: 'codex' } })
    assert.deepEqual(keys(r.events), [])
    const r2 = await run({ codex: true, name: 'claude', env: { TRUST_KIND: 'claude', TRUST_START: '1' } })
    assert.deepEqual(keys(r2.events), [])
  })
})
