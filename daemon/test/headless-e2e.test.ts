// A `claude -p` run started outside Hypernova, with the real Claude Code in a throwaway home against the fake provider,
// while a test daemon runs with its hooks installed: it never appears on Home or in History, no client hears of it, and
// its permission ask is answered as if Hypernova weren't there, so the run carries on by itself. Once with
// `--no-session-persistence` (as a script run, the owner's case), once with its transcript kept, which History doesn't
// read in at start either. A session Hypernova starts through the Agent SDK at the same time stays listed. The registry
// entry the run writes is the one in fixtures/headless. Nothing reaches a model or the owner's own Claude Code. Skipped
// where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { existsSync, readFileSync, readdirSync, realpathSync } from 'node:fs'
import { join } from 'node:path'
import { CLAUDE_MISSING, locateClaude } from './helpers/e2e.ts'
import { endRecorded, pairedDaemon, throwaway, trustFolders, until as waitFor, useProvider } from './helpers/kit.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : CLAUDE_MISSING
const place = await throwaway('hn-headless-', { clean: true, quiet: true, ports: true, make: ['proj'], env: realClaude ? { CLAUDE_BIN: realpathSync(realClaude) } : {} })
const scratch = place.dir
const claudeDir = place.claude!
const proj = place.at('proj')
const T = '[Hypernova test]'

/** What Claude Code told the model of each Bash call's ask: the tool_result it sent back. */
const toolResults: string[] = []
const textOf = (c: unknown): string => (typeof c === 'string' ? c : Array.isArray(c) ? c.map((b: any) => b?.text ?? '').join('\n') : '')
const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    const last = (body.messages ?? []).filter((m: any) => m.role === 'user').at(-1)
    const blocks = Array.isArray(last?.content) ? last.content : []
    const result = blocks.find((b: any) => b?.type === 'tool_result')
    if (result) {
      toolResults.push(textOf(result.content))
      return { blocks: [{ text: 'Done.' }], outputTokens: 5, waitMs: 1500 }
    }
    const said = JSON.stringify(body.messages ?? [])
    // A headless run asks to run something that needs a yes, slowly enough for the registry poll to see it live.
    if (said.includes(`${T} headless`)) return { blocks: [{ tool: 'Bash', input: { command: 'touch made-by-test.txt', description: 'make a file' } }], outputTokens: 5, waitMs: 2500 }
    return { blocks: [{ text: 'All done.' }], outputTokens: 5, waitMs: 2500 }
  },
})
useProvider(claudeDir, fake.url)
trustFolders(claudeDir, [proj])

const hub = await import('../src/hub.ts')
const hooks = await import('../src/hooks.ts')
const { setDebug, debugFile } = await import('../src/debug-log.ts')
const { createChat, deliverPrompt } = await import('../src/runner.ts')
const daemon = await pairedDaemon({ start: 'later', token: 'test-device-token-headless-0123456789', phone: { model: 'P' } })
const FIXTURE = JSON.parse(readFileSync(join(import.meta.dirname, 'fixtures', 'headless', 'registry-sdk-cli.json'), 'utf8'))

const until = (what: string, check: () => unknown, ms = 60_000) => waitFor(what, check, { ms, every: 100 })
const sessionsDir = join(claudeDir, 'sessions')
/** Every registry entry seen while the test ran, by session id (the last one seen of each). */
const entries = new Map<string, Record<string, any>>()
/** Every session id a client was ever shown, every one asked about on the phone, and every broadcast. */
const everListed = new Set<string>()
const everAsked = new Set<string>()
const sent: string[] = []
hub.tapFanOut((msg) => sent.push(JSON.stringify(msg)))

function look(): void {
  try {
    for (const name of readdirSync(sessionsDir)) {
      if (!name.endsWith('.json')) continue
      try {
        const e = JSON.parse(readFileSync(join(sessionsDir, name), 'utf8'))
        if (typeof e?.sessionId === 'string') entries.set(e.sessionId, e)
      } catch {}
    }
  } catch {}
  for (const s of hub.listChats()) everListed.add(s.ref)
  for (const a of hub.pendingPermits() as any[]) {
    everAsked.add(a.chatRef)
    // Before the fix an ask reached the phone and held the run: let it go, so the test ends and says why.
    hub.settlePermit(a.ref, { verdict: 'deny' } as never, 'phone')
  }
}

const timers: NodeJS.Timeout[] = []
before(async () => {
  if (skip) return
  hooks.setupIntegration()
  setDebug(true, 1, 'test')
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 300), setInterval(hub.scanTranscripts, 300), setInterval(look, 50))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  setDebug(false, 1, 'test')
  await daemon.close()
  // Only what this test started: the claudes, by the pids their own session files name.
  endRecorded([sessionsDir])
  fake.server.closeAllConnections?.()
  await fake.close()
})

/** `claude -p` in the project, outside Hypernova, as a script runs it: its session id, once it has ended. */
function claudeP(extra: string[]): Promise<{ code: number | null; sid: string; out: any }> {
  return new Promise((done, fail) => {
    const child = spawn(realClaude!, ['-p', `${T} headless run`, '--output-format', 'json', ...extra], { cwd: proj, env: process.env, stdio: ['ignore', 'pipe', 'pipe'] })
    let out = ''
    let err = ''
    child.stdout!.on('data', (d: Buffer) => (out += d))
    child.stderr!.on('data', (d: Buffer) => (err += d))
    const timer = setTimeout(() => child.kill('SIGKILL'), 90_000)
    child.on('close', (code) => {
      clearTimeout(timer)
      try {
        const json = JSON.parse(out)
        done({ code, sid: json.session_id, out: json })
      } catch {
        fail(new Error(`claude -p said: ${out.slice(-400)} ${err.slice(-400)}`))
      }
    })
  })
}

/** The debug log's hook lines for [sid]: the hooks did reach the daemon. */
const hookLines = (sid: string) => {
  const f = debugFile()
  return existsSync(f) ? readFileSync(f, 'utf8').split('\n').filter((l) => l.includes(sid.slice(0, 8)) && /\bhook\b/.test(l)) : []
}

async function headlessRun(extra: string[]): Promise<string> {
  const before = toolResults.length
  const run = await claudeP(extra)
  assert.equal(run.code, 0, JSON.stringify(run.out).slice(0, 400))
  const { sid } = run
  look()
  // What it wrote to the registry: the fixture's shape, as `claude -p` (sdk-cli) and not a person's terminal.
  const entry = entries.get(sid)
  assert.ok(entry, 'its registry entry was seen while it ran')
  assert.equal(entry.entrypoint, 'sdk-cli')
  assert.equal(entry.kind, 'interactive')
  assert.deepEqual(Object.keys(entry).sort(), Object.keys(FIXTURE).sort(), 'the fixture has the fields it writes')
  // Its hooks came, PermissionRequest among them, and were answered as if Hypernova weren't there.
  await until('its hooks in the debug log', () => hookLines(sid).some((l) => l.includes('PermissionRequest')), 10_000)
  assert.equal(everAsked.has(sid), false, 'no ask on the phone')
  assert.equal(toolResults.length, before + 1)
  assert.doesNotMatch(toolResults.at(-1)!, /Hypernova/, 'Claude Code decided the ask by itself')
  // Nowhere on Home, in History or on the wire.
  assert.equal(everListed.has(sid), false, 'never listed')
  assert.equal(hub.getChat(sid), undefined)
  assert.deepEqual(sent.filter((m) => m.includes(sid)), [], 'no client heard of it')
  const overview = await daemon.call('GET', '/api/overview')
  assert.equal(overview.status, 200)
  assert.doesNotMatch(overview.text, new RegExp(sid))
  return sid
}

test('claude -p --no-session-persistence outside Hypernova: no card, no History row, no ask, nothing sent', { skip, timeout: 150_000 }, async () => {
  await headlessRun(['--no-session-persistence'])
})

test('claude -p with its transcript kept: the same, and History doesn’t read it in at start', { skip, timeout: 150_000 }, async () => {
  const sid = await headlessRun([])
  const kept = readdirSync(join(claudeDir, 'projects')).some((f) => existsSync(join(claudeDir, 'projects', f, `${sid}.jsonl`)))
  assert.ok(kept, 'its transcript was kept')
  hub.discover()
  assert.equal(hub.getChat(sid), undefined)
  assert.equal(hub.listChats().some((s) => s.ref === sid), false)
})

test('a session Hypernova starts through the Agent SDK at the same time stays listed', { skip, timeout: 150_000 }, async () => {
  const made = createChat({ cwd: proj, title: `${T} own sdk session` } as never)
  const id = typeof made === 'string' ? made : (made as { id: string }).id
  deliverPrompt(id, `${T} own session`)
  const other = claudeP(['--no-session-persistence'])
  await until('its registry entry', () => entries.has(id))
  assert.equal(entries.get(id)!.entrypoint, 'sdk-ts', 'the SDK’s own entrypoint: the rule has to tell it apart by its record')
  await until('its reply', () => {
    const r = hub.getChat(id)
    const f = r && hub.transcriptFile(r.workFolder, id)
    return !!f && existsSync(f) && readFileSync(f, 'utf8').includes('All done.')
  })
  const run = await other
  assert.equal(everListed.has(run.sid), false)
  assert.ok(everListed.has(id))
  assert.ok(hub.listChats().some((s) => s.ref === id), 'still listed')
})
