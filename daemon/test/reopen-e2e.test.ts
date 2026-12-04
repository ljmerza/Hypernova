// Resume with nothing sent: a session ended and taken to History comes
// back through `POST /v1/sessions/{id}/resume`, as the phone's History menu and an ended session's key call it, with the
// real Claude Code in a throwaway home against the fake provider. Hooks are installed for the test daemon (the route
// needs them to use shared terminals) and turned off in that home's settings, so nothing reaches the owner's own Claude
// Code, daemon or phone. What's proven: two calls at once start one terminal; it resumes the same conversation in the mode
// it had; it comes back idle on Home with its box ready; and no request to the provider follows. Skipped where Claude Code
// isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readFileSync, readdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { locateClaude, sleep } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const place = await throwaway('hn-reopen-', { clean: true, quiet: true, ports: true, make: ['proj'], env: realClaude ? { CLAUDE_BIN: realClaude } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const proj = place.at('proj')

const T = '[Hypernova test]'
let messages = 0
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake'), onMessages: () => void messages++ })
const settingsFile = join(claudeDir, 'settings.json')
useProvider(claudeDir, fake.url)
trustFolders(claudeDir, [proj])

const hub = await import('../src/hub.ts')
const { createSharedChat: createSharedSession, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { boxLines } = await import('../src/term-link.ts')
const hooks = await import('../src/hooks.ts')
const TOKEN = 'test-device-token-reopen-e2e-0123456789'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })

const until = (what: string, check: () => boolean | Promise<boolean>, ms = 60_000) => waitFor(what, check, { ms, every: 200 })
const call = daemon.call
/** Every request the provider got (the control API's own aren't counted), as "METHOD path". */
async function providerLog(): Promise<string[]> {
  const r = await fetch(`${fake.url}/_fake/faults`, { headers: { 'x-fake-token': fake.token } })
  return ((await r.json()) as { log: { method: string; path: string }[] }).log.map((l) => `${l.method} ${l.path}`)
}
/** The transcript's user messages, as text. */
function userLines(path: string): string[] {
  if (!existsSync(path)) return []
  const entries = readFileSync(path, 'utf8').split('\n').filter(Boolean).map((text) => JSON.parse(text))
  return entries
    .filter((entry) => entry.type === 'user' && !entry.isMeta)
    .map((entry) => {
      const words = entry.message?.content
      if (typeof words === 'string') return words
      return (Array.isArray(words) ? words : []).map((part: any) => part?.text ?? '').join('')
    })
}
/** The holders of session [id] there are now: each one's file name and what it runs. A file that can't be read is passed over. */
function holdersOf(id: string): { name: string; args: string[] }[] {
  const folder = join(place.support, 'terms')
  const names = existsSync(folder) ? readdirSync(folder).filter((name) => name.endsWith('.json')) : []
  return names.flatMap((name) => {
    try {
      const record = JSON.parse(readFileSync(join(folder, name), 'utf8'))
      return record.sessionId === id ? [{ name, args: record.args }] : []
    } catch {
      return []
    }
  })
}
const holderFiles = (id: string): string[] => holdersOf(id).map((holder) => holder.name)
const holderArgs = (id: string): string[][] => holdersOf(id).map((holder) => holder.args)

const timers: NodeJS.Timeout[] = []
const skip = realClaude ? false : 'Claude Code isn’t installed here'
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  // Only what this test started: the holders and their claudes, by the pids their own files name.
  if (realClaude) await stopAgentDaemon(realClaude, proj)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  fake.server.closeAllConnections?.()
  await fake.close()
})

const view = (id: string) => hub.listChats().find((s: any) => s.ref === id) as any
const screenOf = async (tid: string) => (await termScreen(tid))?.text ?? ''

test('real Claude Code: Resume brings an ended session back idle in one shared terminal, in its mode, and nothing reaches the provider', { skip, timeout: 300_000 }, async () => {
  // The integration for the test daemon (the route uses shared terminals only with it), then hooks off in this home.
  hooks.setupIntegration()
  const withHooks = JSON.parse(readFileSync(settingsFile, 'utf8'))
  writeFileSync(settingsFile, JSON.stringify({ ...withHooks, disableAllHooks: true }))
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))

  // A session that ran once, in Accept edits, then was taken off Home: its terminal closes and it's in History.
  const id = createSharedSession({ cwd: proj, prompt: `${T} first words`, permissionMode: 'acceptEdits' })
  const file = () => hub.transcriptFile(proj, id)
  await until('its first reply, at rest', () => {
    scanTerms()
    return termOf(id) != null && view(id)?.condition === 'resting' && messages > 0
  })
  const removed = await call('DELETE', `/api/chats/${id}`)
  assert.equal(removed.status, 200, JSON.stringify(removed.json))
  await until('it to end, its terminal gone', () => {
    scanTerms()
    return view(id)?.condition === 'over' && termOf(id) == null && holderArgs(id).length === 0
  })
  const usersBefore = userLines(file())
  assert.deepEqual(usersBefore.filter((t) => t.startsWith(T)), [`${T} first words`])
  await sleep(1500)
  const logBefore = (await providerLog()).length
  const messagesBefore = messages

  // A double tap: two at once. Every holder that appears for it meanwhile is counted, even one that soon goes.
  const seen = new Set<string>()
  const watch = setInterval(() => holderFiles(id).forEach((f) => seen.add(f)), 50)
  timers.push(watch)
  const t0 = Date.now()
  const [a, b] = await Promise.all([call('POST', `/api/chats/${id}/pick-up`, {}), call('POST', `/api/chats/${id}/pick-up`, {})])
  console.log(`the route answered in ${Date.now() - t0} ms: ${a.json?.chat?.condition}, ${b.json?.chat?.condition}`)
  for (const r of [a, b]) {
    assert.equal(r.status, 200, JSON.stringify(r.json))
    assert.equal(r.json.chat.ref, id, 'the same session')
    assert.equal(r.json.branchedOff, false)
    assert.notEqual(r.json.chat.condition, 'over')
  }

  // Back on Home, idle, with its box ready, in one shared terminal resuming the same conversation in its mode.
  await until('it at rest in a terminal', () => {
    scanTerms()
    return termOf(id) != null && view(id)?.condition === 'resting'
  })
  const tid = termOf(id)!
  await until('its box', async () => boxLines((await screenOf(tid)).split('\n')) != null, 30_000)
  const held = holderArgs(id)
  assert.equal(held.length, 1, `one terminal, not two: ${JSON.stringify(held)}`)
  const args = held[0]!
  assert.deepEqual(args.slice(args.indexOf('--resume'), args.indexOf('--resume') + 2), ['--resume', id], JSON.stringify(args))
  assert.deepEqual(args.slice(args.indexOf('--permission-mode'), args.indexOf('--permission-mode') + 2), ['--permission-mode', 'acceptEdits'], JSON.stringify(args))
  assert.ok(!args.includes('--'), `no prompt: ${JSON.stringify(args)}`)
  assert.equal(view(id)?.askMode, 'acceptEdits')
  const removedFile = JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'deleted-sessions.json'), 'utf8'))
  assert.ok(!Object.hasOwn(removedFile, id), 'its line left the removed list: it is on Home again')

  // Nothing sent: give Claude Code time to do whatever it does at start, then look.
  await sleep(8000)
  clearInterval(watch)
  assert.equal(seen.size, 1, `one terminal was ever started for it: ${[...seen].join(', ')}`)
  const after = (await providerLog()).slice(logBefore)
  console.log(`requests to the provider after Resume: ${after.length ? after.join(', ') : 'none'}`)
  assert.equal(messages, messagesBefore, `no message reached the provider: ${after.join(', ')}`)
  assert.deepEqual(after.filter((l) => l.endsWith('/v1/messages')), [])
  assert.deepEqual(userLines(file()), usersBefore, 'nothing new in the conversation')
  assert.equal(view(id)?.condition, 'resting')
})
