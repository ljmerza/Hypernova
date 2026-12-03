// One waiting message removed or edited, with the real Claude Code in a throwaway home against the fake
// provider (docs/PROTOCOL.md, "Taking a prompt out of the queue"): what reaches /v1/messages says what Claude
// really got. Claude Code's queue only gives back all of it at once, so what stays is typed back in; a
// message being edited sits in the daemon's held line, where nothing sends it. Nothing reaches a model
// or the owner's own Claude Code. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, clearAgentEnv, locateClaude, phoneCalls, scratchDir, sleep, throwawayEnv, usePorts, waiter } from './helpers/e2e.ts'

const realClaude = locateClaude()
const scratch = scratchDir('hn-qedit-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) })
const { api: API } = await usePorts()

const requests: string[] = []
let slowMs = 0
let toolsAhead = 0
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  onMessages: (_sid, body) => {
    if (!body.tools?.length) return
    requests.push((body.messages ?? []).filter((m: any) => m.role === 'user').map((m: any) => (typeof m.content === 'string' ? m.content : m.content.map((b: any) => b.text ?? '').join('\n'))).join('\n'))
  },
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    if (toolsAhead > 0) {
      toolsAhead--
      return { blocks: [{ tool: 'Bash', input: { command: 'sleep 7', description: 'wait a bit' } }], outputTokens: 20 }
    }
    const waitMs = slowMs
    slowMs = 0
    return { blocks: [{ text: 'All done.' }], outputTokens: 30, waitMs }
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' }, permissions: { allow: ['Bash(sleep:*)'] } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { storePhone: addDevice } = await import('../src/store.ts')
const { pushKeys: pressKeys, scanTtys: scanTerms, ttyOf: termOf, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const hooks = await import('../src/hooks.ts')
const TOKEN = 'test-device-token-qedit-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

const until = waiter({ ms: 60_000, every: 150 })
const call = phoneCalls(API, TOKEN)

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
before(() => {
  if (!realClaude) return
  hooks.setupIntegration()
  closeServers = startServers()
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  if (realClaude) await new Promise<void>((ok) => execFile(realClaude, ['daemon', 'stop', '--any'], { cwd: proj, timeout: 30_000 }, () => ok()))
  for (const dir of [join(process.env.HYPERNOVA_SUPPORT!, 'terms'), join(claudeDir, 'sessions')]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  fake.server.closeAllConnections?.()
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

const send = (id: string, text: string, clientId: string) => call('POST', `/api/chats/${id}/say`, { content: text, sendRef: clientId, park: true })
const view = (id: string) => hub.listChats().find((s: any) => s.ref === id) as any
const heard = (words: string) => requests.some((r) => r.includes(words))
const heardBefore = (a: string, b: string) => requests.findIndex((r) => r.includes(a)) < requests.findIndex((r) => r.includes(b))
const events = async (id: string) => ((await call('GET', `/api/chats/${id}/posts`)).json?.posts ?? []) as any[]

/** A session at rest, then a slow turn with [queued] waiting in Claude Code's own queue. */
async function queuedUp(name: string, queued: string[], ms = 25_000): Promise<string> {
  const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: `[Hypernova test] ${name}`, askMode: 'default' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref as string
  await until(`${name}: its reply`, () => {
    const f = hub.transcriptFile(hub.getChat(id)!.workFolder, id)
    return existsSync(f) && readFileSync(f, 'utf8').includes('All done.')
  })
  await until(`${name}: its terminal`, () => {
    scanTerms()
    return termOf(id) != null && view(id)?.condition === 'resting'
  })
  await sleep(800)
  slowMs = ms
  await send(id, `[Hypernova test] ${name}: the slow turn`, `${name}-slow`)
  await until(`${name}: working`, () => view(id)?.condition === 'busy')
  await sleep(1500)
  for (const [i, t] of queued.entries()) assert.equal((await send(id, t, `${name}-${i}`)).status, 200)
  await until(`${name}: all queued`, () => view(id)?.upcoming?.length === queued.length)
  return id
}
const queueId = (id: string, words: string) => view(id).upcoming.find((q: any) => q.content === words).ref as string

const skip = realClaude ? false : CLAUDE_MISSING

test('remove one of three: Claude gets the other two, in order, and nothing goes back to the owner’s box', { skip, timeout: 120_000 }, async () => {
  const [a, b, c] = ['rm one [Hypernova test]', 'rm two [Hypernova test]', 'rm three [Hypernova test]']
  const id = await queuedUp('remove', [a, b, c])
  assert.equal(view(id).upcomingEdit, true, 'a holder of this version can')
  const r = await call('DELETE', `/api/chats/${id}/upcoming/${encodeURIComponent(queueId(id, b))}`)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the two back in the queue', () => view(id)?.upcoming?.length === 2, 15_000)
  assert.deepEqual(view(id).upcoming.map((q: any) => [q.content, q.sendRef]), [[a, 'remove-0'], [c, 'remove-2']], 'in order, still named as the sends they were')
  await until('Claude gets them', () => heard(a) && heard(c), 60_000)
  assert.ok(!heard(b), 'never the one removed')
  assert.ok(heardBefore(a, c) || requests.findIndex((x) => x.includes(a)) === requests.findIndex((x) => x.includes(c)), 'in order')
  assert.ok(!(await events(id)).some((e) => e.category === 'heads_up' && e.notDelivered), 'no notice takes anything back')
})

test('edit the second of three: the first goes on, the second and third wait however the turn ends, and the new words go when saved', { skip, timeout: 180_000 }, async () => {
  const [a, b, c] = ['ed one [Hypernova test]', 'ed two [Hypernova test]', 'ed three [Hypernova test]']
  const id = await queuedUp('edit', [a, b, c], 12_000)
  const r = await call('POST', `/api/chats/${id}/upcoming/${encodeURIComponent(queueId(id, b))}/reopen`)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.content, b, 'its words, whole, for the edit sheet')
  assert.ok(r.json.parkedRef)
  assert.deepEqual(r.json.chat.parked.map((h: any) => [h.content, h.openForChange ?? false]), [[b, true], [c, false]], 'it and what’s behind it are in the held line')
  await until('the first back in the queue', () => view(id)?.upcoming?.length === 1, 15_000)
  // The turn ends, the first runs, and everything goes quiet: nothing sends what's being edited.
  await until('the first reaches Claude', () => heard(a), 60_000)
  await until('at rest', () => view(id)?.condition === 'resting' && !view(id)?.upcoming?.length, 60_000)
  await sleep(6000)
  assert.ok(!heard(b) && !heard(c), 'not while it’s being edited, nor what’s behind it')
  assert.equal(view(id).parked.length, 2)
  const edited = 'ed two, changed [Hypernova test]'
  const put = await call('PUT', `/api/chats/${id}/parked/${r.json.parkedRef}`, { content: edited })
  assert.equal(put.status, 200, JSON.stringify(put.json))
  assert.equal(put.json.chat.parked[0].openForChange, undefined, 'no longer being edited')
  await until('the new words reach Claude, then the next', () => heard(edited) && heard(c), 60_000)
  assert.ok(!heard(b), 'never the old words')
  assert.ok(requests.findIndex((x) => x.includes(edited)) <= requests.findIndex((x) => x.includes(c)), 'in order')
})

test('edit, then change your mind: it goes as it was', { skip, timeout: 120_000 }, async () => {
  const [a] = ['cancel one [Hypernova test]']
  const id = await queuedUp('cancel', [a], 8_000)
  const r = await call('POST', `/api/chats/${id}/upcoming/${encodeURIComponent(queueId(id, a))}/reopen`)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('at rest', () => view(id)?.condition === 'resting', 40_000)
  await sleep(4000)
  assert.ok(!heard(a), 'held back meanwhile')
  const u = await call('PUT', `/api/chats/${id}/parked/${r.json.parkedRef}`, { openForChange: false })
  assert.equal(u.status, 200, JSON.stringify(u.json))
  await until('it goes', () => heard(a), 30_000)
})

test('being edited during a tool step: the step ends and Claude doesn’t get it, as it gets what’s still queued', { skip, timeout: 120_000 }, async () => {
  const r0 = await call('POST', '/api/chats', { workspacePath: proj, prompt: '[Hypernova test] step', askMode: 'default' })
  const id = r0.json.chat.ref as string
  await until('its reply', () => {
    const f = hub.transcriptFile(hub.getChat(id)!.workFolder, id)
    return existsSync(f) && readFileSync(f, 'utf8').includes('All done.')
  })
  await until('its terminal', () => {
    scanTerms()
    return termOf(id) != null && view(id)?.condition === 'resting'
  })
  await sleep(800)
  toolsAhead = 1
  await send(id, '[Hypernova test] a step with a tool', 'step-go')
  await until('the tool runs', () => String(view(id)?.busyWith ?? '').startsWith('Bash'))
  const [a, b] = ['step one [Hypernova test]', 'step two [Hypernova test]']
  await send(id, a, 'step-0')
  await send(id, b, 'step-1')
  await until('both queued', () => view(id)?.upcoming?.length === 2, 5000)
  const r = await call('POST', `/api/chats/${id}/upcoming/${encodeURIComponent(queueId(id, b))}/reopen`)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the first reaches Claude', () => heard(a), 40_000)
  await until('at rest', () => view(id)?.condition === 'resting', 40_000)
  await sleep(3000)
  assert.ok(!heard(b), 'not the one being edited')
  await call('DELETE', `/api/chats/${id}/parked/${r.json.parkedRef}`)
})

test('too late: it reached Claude before the choice did. The answer says so, and so does the chat', { skip, timeout: 120_000 }, async () => {
  const a = 'late one [Hypernova test]'
  const id = await queuedUp('late', [a], 6_000)
  const q = queueId(id, a)
  await until('it reaches Claude', () => heard(a), 40_000)
  await until('it left the queue', () => !view(id)?.upcoming?.length, 20_000)
  const r = await call('DELETE', `/api/chats/${id}/upcoming/${encodeURIComponent(q)}`)
  assert.equal(r.status, 404)
  assert.equal(r.json.refusal.cause, 'no_queued')
  const said = (await events(id)).filter((e) => e.category === 'heads_up' && /already gone to Claude/.test(e.content))
  assert.equal(said.length, 1, 'one line in the chat')
})

test('unsent words in the terminal’s box stop it before anything comes out', { skip, timeout: 120_000 }, async () => {
  const a = 'box one [Hypernova test]'
  const id = await queuedUp('box', [a], 14_000)
  pressKeys(termOf(id)!, 'half typed')
  await sleep(600)
  const r = await call('DELETE', `/api/chats/${id}/upcoming/${encodeURIComponent(queueId(id, a))}`)
  assert.equal(r.status, 409)
  assert.equal(r.json.refusal.cause, 'unsent_text')
  assert.equal(r.json.refusal.unsentText, 'half typed')
  assert.deepEqual(view(id).upcoming.map((q: any) => q.content), [a], 'still queued')
  await until('it reaches Claude', () => heard(a), 40_000)
})
