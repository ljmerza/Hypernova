// follow-default.ts on its own: which sessions are on Default, and what a restart does with them.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { after } from 'node:test'
import { FOLLOW_PATH, lastPick, openFollowDefault, TRY_EVERY_MS, TRY_FOR_MS, type FollowDeps } from '../src/follow-default.ts'

const dir = mkdtempSync(join(tmpdir(), 'hn-fd-'))
after(() => rmSync(dir, { recursive: true, force: true }))
let n = 0
const transcript = (...lines: unknown[]) => { const p = join(dir, `t${n++}.jsonl`); writeFileSync(p, lines.map((l) => (typeof l === 'string' ? l : JSON.stringify(l))).join('\n') + '\n'); return p }
const said = (words: string) => ({ type: 'system', subtype: 'local_command', content: `<local-command-stdout>${words}</local-command-stdout>` })
const job = (id: string, flags: unknown) => { mkdirSync(join(dir, 'jobs', id), { recursive: true }); writeFileSync(join(dir, 'jobs', id, 'state.json'), JSON.stringify({ respawnFlags: flags })) }
const occupied = () => Object.assign(new Error('busy'), { code: 'occupied' })

function open(over: Partial<FollowDeps> = {}) {
  const did: string[] = []
  let on = true
  const deps: FollowDeps = {
    isOn: () => on, setOn: (v) => { on = v }, jobsDir: join(dir, 'jobs'),
    session: () => ({ llm: 'claude-opus-5-5', transcriptPath: null, backendRef: null }),
    isCodex: () => false, startedOn: () => null, sessionOfJob: () => 's1',
    target: async () => ({ value: null, llm: 'claude-opus-5-6' }),
    switchJob: async (id, value) => void did.push(`switch ${id} ${value}`),
    sleep: async (ms) => void did.push(`sleep ${ms}`), log: () => {}, ...over,
  }
  return { f: openFollowDefault(deps), did }
}
const restarted = async (over: Partial<FollowDeps> = {}) => {
  const { f } = open(over)
  let model: string | null | undefined
  await f.restartTerminal('s1', async () => { model = f.start<{ resume?: string; model?: string }>({ resume: 's1' }).model })
  assert.equal(f.start<{ resume?: string; model?: string }>({ resume: 's1' }).model, undefined, 'only while it restarts')
  return model
}

test('the last /model in a transcript: Default, a named one, or none; a No and quoted words count for nothing', async () => {
  assert.equal(await lastPick(null), null)
  assert.equal(await lastPick(transcript({ type: 'user', message: { content: 'hello' } })), null)
  assert.equal(await lastPick(transcript(said('Set model to `Opus 5.6 (default)` and saved as your default for new sessions'))), 'default')
  assert.equal(await lastPick(transcript(said('Set model to `Opus 5.6 (default)`'), said('Set model to `Sonnet 5.6`'))), 'named')
  assert.equal(await lastPick(transcript(said('Set model to Sonnet 5.6'), said('Set model to Opus 5.6 (default)'), said('Kept model as `Opus 5.5`'))), 'default')
  assert.equal(await lastPick(transcript('not json local-command-stdout Set model to', { type: 'user', message: { content: 'see <local-command-stdout>Set model to Haiku</local-command-stdout>' } }, { type: 'assistant', message: { content: [{ type: 'text', text: '<local-command-stdout>Set model to Haiku</local-command-stdout>' }] } })), null)
  assert.equal(await lastPick(join(dir, 'gone.jsonl')), 'named', 'one that can’t be read stays as it is')
})

test('a terminal on Default restarts on what Default is now; any other as it was', async () => {
  assert.equal(await restarted(), 'default')
  assert.equal(await restarted({ target: async () => ({ value: 'sonnet', llm: 'claude-sonnet-5-6' }) }), 'sonnet', 'the owner’s own default')
  assert.equal(await restarted({ isOn: () => false }), undefined, 'the setting off')
  assert.equal(await restarted({ startedOn: () => 'opus' }), undefined, 'started on, or set to, a model')
  assert.equal(await restarted({ startedOn: () => undefined }), undefined, 'not started here')
  assert.equal(await restarted({ isCodex: () => true }), undefined)
  assert.equal(await restarted({ session: () => ({ llm: 'x', transcriptPath: null, backendRef: 'openrouter' }) }), undefined, 'another provider')
  assert.equal(await restarted({ session: () => ({ llm: 'x', transcriptPath: transcript(said('Set model to Haiku 5.5')), backendRef: 'anthropic' }) }), undefined, 'a /model typed in it')
})

test('a restart that fails leaves nothing behind, and a model asked for is kept', async () => {
  const { f } = open()
  await assert.rejects(f.restartTerminal('s1', async () => { assert.equal(f.start({ resume: 's1', model: 'haiku' }).model, 'haiku'); throw new Error('no') }))
  assert.equal(f.start<{ resume?: string; model?: string }>({ resume: 's1' }).model, undefined)
})

test('a job on Default is switched once it’s back, the answer not waiting; one with a model, a failed respawn and one already there are not', async () => {
  const ok = async () => ({ ok: true, said: '' })
  const run = async (flags: unknown, over: Partial<FollowDeps> = {}, respawn = ok) => { job('abc123', flags); const { f, did } = open(over); await f.respawnJob('abc123', respawn); await f.idle(); return did }
  assert.deepEqual(await run(['--effort', 'high']), ['switch s1 null'])
  assert.deepEqual(await run(['--model', 'opus']), [])
  assert.deepEqual(await run(['--model=opus']), [])
  assert.deepEqual(await run(null), [], 'flags that can’t be read')
  assert.deepEqual(await run([], { isOn: () => false }), [])
  assert.deepEqual(await run([], {}, async () => ({ ok: false, said: 'no' })), [])
  assert.deepEqual(await run([], { session: () => ({ llm: 'claude-opus-5-6[1m]', transcriptPath: null, backendRef: null }) }), [], 'on it already')
  assert.deepEqual(await run([], { target: async () => ({ value: null, llm: null }) }), ['switch s1 null'], 'the default’s model not known: switched all the same')
})

test('a job busy with a dialog is tried again, not for ever; another refusal isn’t', async () => {
  job('abc123', [])
  let left = 2
  const a = open({ switchJob: async () => { if (left-- > 0) throw occupied(); a.did.push('switched') } })
  await a.f.respawnJob('abc123', async () => ({ ok: true, said: '' })); await a.f.idle()
  assert.deepEqual(a.did, [`sleep ${TRY_EVERY_MS}`, `sleep ${TRY_EVERY_MS}`, 'switched'])
  const b = open({ switchJob: async () => { throw occupied() } })
  await b.f.respawnJob('abc123', async () => ({ ok: true, said: '' })); await b.f.idle()
  assert.equal(b.did.length, TRY_FOR_MS / TRY_EVERY_MS)
  const c = open({ switchJob: async () => { throw new Error('gone') } })
  await c.f.respawnJob('abc123', async () => ({ ok: true, said: '' })); await c.f.idle()
  assert.deepEqual(c.did, [])
})

test('the route: read, set, and a wrong value refused', async () => {
  let on = false
  const { f } = open({ isOn: () => on, setOn: (v) => { on = v } })
  const call = async (method: string, path: string, body?: unknown) => { let out: any; const res = { setHeader() {}, end: (t: string) => { out = JSON.parse(t) }, statusCode: 0 }; const took = await f.route({ method, path, body: async () => body, res } as any); return { took, out } }
  assert.deepEqual(await call('GET', FOLLOW_PATH), { took: true, out: { isOn: false } })
  assert.deepEqual(await call('PUT', FOLLOW_PATH, { isOn: true }), { took: true, out: { isOn: true } })
  await assert.rejects(call('PUT', FOLLOW_PATH, { isOn: 'yes' }), (e: any) => e.status === 400 && e.code === 'setting_wrong')
  assert.equal((await call('POST', FOLLOW_PATH, {})).took, false)
  assert.equal((await call('GET', '/api/other')).took, false)
})
