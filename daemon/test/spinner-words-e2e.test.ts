// Claude Code's own working words, end to end (docs/PROTOCOL.md, "Working words"): the real Claude Code in a
// throwaway home against the fake provider, in a shared terminal of a throwaway daemon. A project whose fixture
// settings file holds `spinnerVerbs` (replace): the phone's snapshot carries the owner's word while Claude works,
// exactly as the terminal draws it, nothing is learned from it, and the word goes when the turn ends. A project
// with none: the phone gets Claude Code's own word of the turn, and it's learned into the server's small file.
// Nothing reaches a model or the owner's own Claude Code. Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { locateClaude } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, stopAgentDaemon, throwaway, trustFolders, until as waitFor, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const place = await throwaway('hn-words-', { clean: true, quiet: true, ports: true, make: ['own/.claude', 'plain'], env: realClaude ? { CLAUDE_BIN: realClaude } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const own = place.at('own')
const plain = place.at('plain')

const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // The main loop's requests come with tools: a slow reply, so the spinner stands for a while.
  script: (_sid, body) => (body.tools?.length && body.stream === true ? { blocks: [{ text: 'Done.' }], outputTokens: 900, waitMs: 8000 } : null),
})
const WORD = 'Hypernova-testing the words'
useProvider(claudeDir, fake.url)
// The fixture settings file: the project's own words only.
writeFileSync(join(own, '.claude', 'settings.json'), JSON.stringify({ spinnerVerbs: { mode: 'replace', verbs: [WORD] } }))
trustFolders(claudeDir, [own, plain])

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
const { scanTtys: scanTerms, ttyOf: termOf, ttyScreen: termScreen, watchDialogs: watchMenus } = await import('../src/terms.ts')
const hooks = await import('../src/hooks.ts')
const link = await import('../src/spinner-link.ts')
const learnedFile = join(place.support, 'spinner-words.json')
const TOKEN = 'test-device-token-spinner-words-0123456789'
const daemon = await pairedDaemon({ start: 'later', token: TOKEN, phone: { model: 'P' } })

const until = (what: string, check: () => unknown, ms = 45_000) => waitFor(what, check, { ms, every: 100 })
const call = daemon.call
const timers: NodeJS.Timeout[] = []
after(async () => {
  for (const t of timers) clearInterval(t)
  await daemon.close()
  if (realClaude) await stopAgentDaemon(realClaude, plain)
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
})

/** The session as the phone's snapshot has it. */
async function phoneSees(id: string): Promise<any> {
  const r = await call('GET', '/api/overview')
  assert.equal(r.status, 200)
  return (r.json.chats as any[]).find((s) => s.ref === id)
}
/** The spinner line its terminal draws now, if any. */
async function spinnerLine(id: string): Promise<string | null> {
  const t = termOf(id)
  const scr = t ? await termScreen(t) : null
  return scr?.text.split('\n').find((l) => /^\s*[·✢*✶✻✽] .+…/.test(l)) ?? null
}
async function start(cwd: string, prompt: string): Promise<string> {
  const r = await call('POST', '/api/chats', { workspacePath: cwd, prompt, askMode: 'default' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref as string
  await until('its terminal', () => termOf(id) != null)
  return id
}

test('real Claude Code: the phone gets the word its spinner shows, the owner’s own from spinnerVerbs too', { skip: realClaude ? false : 'Claude Code isn’t installed here', timeout: 180_000 }, async () => {
  hooks.setupIntegration()
  settings.claudeAgents = false
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 500), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))

  // ── The project's spinnerVerbs ──
  const mine = await start(own, '[Hypernova test] the owner’s word')
  let s: any = null
  await until('the owner’s word on the phone', async () => (s = await phoneSees(mine))?.verb === WORD, 30_000)
  assert.ok(s.condition === 'launching' || s.condition === 'busy', s.condition)
  const line = await spinnerLine(mine)
  assert.ok(line?.includes(`${WORD}…`), `the terminal draws it: ${line}`)
  await until('the turn’s end', async () => (await phoneSees(mine))?.condition === 'resting', 60_000)
  assert.equal('verb' in (await phoneSees(mine)), false, 'gone with the turn')
  assert.deepEqual(link.learnedWords(), [], 'the owner’s word isn’t learned')

  // ── No spinnerVerbs: Claude Code's own word, learned ──
  const plainId = await start(plain, '[Hypernova test] Claude Code’s word')
  let drawn: string | null = null
  await until('a spinner on its screen', async () => (drawn = await spinnerLine(plainId)) != null, 30_000)
  const word = /^\s*\S (.+?)…/.exec(drawn!)![1]!
  await until('its word on the phone', async () => (s = await phoneSees(plainId))?.verb === word, 15_000)
  assert.ok(link.learnedWords().includes(word), `learned: ${word}`)
  assert.deepEqual(JSON.parse(readFileSync(learnedFile, 'utf8')), { words: [word] }, 'kept in the server’s file, the word alone')
  await until('the turn’s end', async () => (await phoneSees(plainId))?.condition === 'resting', 60_000)
})
