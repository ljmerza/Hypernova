// Files already on the server, sent from the phone as `@"<path>"` mentions, typed
// into a shared terminal running the real Claude Code, in a throwaway home against the fake provider and with no hooks
// (`disableAllHooks`): nothing reaches a model, the owner's own Claude Code or his daemon. Each prompt goes as the phone
// sends it, through the prompt route, into a session of its own. It's sent when Claude Code asks the provider with the last
// mentioned file's words in the conversation. A path with a space in it is quoted, and a prompt of only mentions ends in
// one, which opens Claude Code's file suggestions unless a space follows. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { CLAUDE_MISSING, locateClaude, sleep } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const place = await throwaway('hn-mention-', { clean: true, quiet: true, ports: true, make: ['proj'], env: realClaude ? { CLAUDE_BIN: realClaude } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const proj = place.at('proj')

// The files, each with words of its own that show when Claude Code has read it into the conversation.
const files: Record<string, string> = { 'a b.txt': 'WORDS-OF-A-B', 'a.txt': 'WORDS-OF-A', 'b c.txt': 'WORDS-OF-B-C', 'c.txt': 'WORDS-OF-C' }
for (const [name, words] of Object.entries(files)) writeFileSync(join(proj, name), `${words}\n`)
const at = (name: string) => `@"${join(proj, name)}"`

const T = '[Hypernova test]'
const asked: string[] = []
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    asked.push(JSON.stringify(body.messages ?? []))
    return { blocks: [{ text: 'All done.' }], outputTokens: 5 }
  },
})
useProvider(claudeDir, fake.url)
trustFolders(claudeDir, [proj])

const hub = await import('../src/hub.ts')
const { createSharedChat: createSharedSession, scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const { boxLines } = await import('../src/term-link.ts')
const TOKEN = 'test-device-token-mention-space-0123456789'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })
// No hooks: nothing reaches the owner's own daemon or phone.
const QUIET = ['--settings', '{"disableAllHooks":true}']

const until = (what: string, check: () => unknown, ms = 60_000) => waitFor(what, check, { ms, every: 200 })
const call = daemon.call

const timers: NodeJS.Timeout[] = []
const skip = realClaude ? false : CLAUDE_MISSING
before(async () => {
  if (skip) return
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))
})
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

// As the phone's ServerFiles.forSend makes them: the mentions, then a blank line and the words; with no words, the
// mentions and a space. The last file named is the one whose words must reach the provider.
const cases: [string, string, string][] = [
  ['only a quoted mention with a space in its path', `${at('a b.txt')} `, 'a b.txt'],
  ['only a quoted mention', `${at('a.txt')} `, 'a.txt'],
  ['two mentions, the last with a space', `${at('a.txt')} ${at('b c.txt')} `, 'b c.txt'],
  ['mentions followed by words', `${at('a b.txt')} ${at('c.txt')}\n\n${T} what do these say`, 'c.txt'],
]

test('real Claude Code: files sent as mentions, with or without words, go to Claude in a shared terminal', { skip, timeout: 400_000 }, async () => {
  const seen: string[] = []
  for (const [name, text, last] of cases) {
    const id = createSharedSession({ cwd: proj, prompt: `${T} start`, permissionMode: 'default', extraArgs: QUIET })
    await until(`${name}: its terminal at rest`, () => {
      scanTerms()
      return termOf(id) != null && view(id)?.condition === 'resting'
    })
    const tid = termOf(id)!
    await until(`${name}: its box`, async () => boxLines((await screenOf(tid)).split('\n')) != null, 30_000)
    await sleep(800)
    const before = asked.length
    const r = await call('POST', `/api/chats/${id}/say`, { content: text })
    let reached = true
    try {
      await until(`${name}: the provider asked with ${last}'s words`, () => asked.slice(before).some((m) => m.includes(files[last]!)), 20_000)
    } catch {
      reached = false
    }
    const line = `${name}: route ${r.status} ${r.json?.refusal?.cause ?? ''} ${r.json?.refusal?.obstacle ?? ''} | reached Claude: ${reached}`.replace(/\s+\|/, ' |')
    console.log(line)
    if (!reached) console.log(`${name}: the screen\n${await screenOf(tid)}`)
    seen.push(line)
  }
  assert.deepEqual(seen.map((l) => l.endsWith('reached Claude: true')), cases.map(() => true), seen.join('\n'))
})
