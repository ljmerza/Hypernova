// The protocol's contract fixtures (docs/PROTOCOL.md, "Contract fixtures"): every message and answer
// the phone app parses, built here through the daemon's own code (the hub's views, the routes over
// HTTP, the broadcasts as phones hear them) and compared with the golden JSON in protocol/fixtures/.
// The app's ContractTest.kt runs the same files through its parsers, so a change on either side that
// the other doesn't follow fails one of the two suites. Volatile values (times, random ids, scratch
// paths, ports) are normalised before the comparison. A change to the protocol is made on purpose:
// `UPDATE_FIXTURES=1 npm test` (or `UPDATE_FIXTURES=1 node --test test/contract.test.ts`) writes the
// fixtures again; review the diff, then make the app's ContractTest pass.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync, spawn, type ChildProcess } from 'node:child_process'
import { appendFileSync, chmodSync, existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { createServer as httpServer, request } from 'node:http'
import { dirname, join } from 'node:path'
import { fakeCodexExe } from './fake-codex/server.ts'
import { addPhone, callDaemon } from './helpers/e2e.ts'
import { endRecorded, standInClaude, throwaway } from './helpers/kit.ts'

// A zone where it's mid-day, for the whole file: the phone's counts below and the transcripts must all
// land on one day, whatever the hour this runs (the daemon reads the zone as it counts).
process.env.TZ = new Date().getUTCHours() >= 1 && new Date().getUTCHours() <= 22 ? 'UTC' : 'Etc/GMT-12'

const FIXTURES = join(import.meta.dirname, '..', '..', 'protocol', 'fixtures')
const UPDATE = process.env.UPDATE_FIXTURES === '1'

// Its real path: a Mac's temp folder is under a link (/var is /private/var), and the daemon, like Claude
// Code, works in a project's real path, so it wouldn't say the folder these tests named.
const place = await throwaway('hn-contract-', {
  codex: 'codex-home',
  ports: true,
  made: ['home', 'zdot', 'fake', 'fake-auth', 'home/Projects', 'claude/sessions', 'bin'],
  env: { HYPERNOVA_NO_DEV_APK: '1', HYPERNOVA_WSL: '0' },
})
const scratch = place.dir
/**
 * The fixtures are a Linux server's, which is what the phone's parsers are checked against. On a Mac this
 * file still compares everything; the few things a Mac says differently on purpose are checked and then
 * set to what the fixture has ([fixed]). Written for a desktop Mac, as CI's is: a MacBook's battery
 * would differ too.
 */
const MAC = process.platform === 'darwin'
const linuxSays = MAC ? JSON.parse(readFileSync(join(FIXTURES, 'snapshot.json'), 'utf8')).computer : null
/** The daemon's messages call this computer "the Mac" there and "the server" on Linux (platform.ts, machineWord). */
const asServer = <T>(v: T): T => (MAC ? (JSON.parse(JSON.stringify(v).replaceAll('the Mac', 'the server')) as T) : v)
process.env.FAKE_AGENTS_DIR = place.at('fake')
// `claude auth …` goes to the account tests' stand-in (fixtures/fake-claude.sh), signed out until a sign-in here finishes.
process.env.FAKE_CLAUDE_STATE = place.at('fake-auth')
const HOME = place.home
const registry = place.at('claude', 'sessions')
// Codex installed (a stand-in that only says its version) and off: the snapshot's `codex`.
process.env.HYPERNOVA_CODEX = fakeCodexExe(join(scratch, 'codex'), '0.163.0')

// Claude Code as its install lays it out (a file named for its version, `claude` a link to it), a
// stand-in from claude-agents.test.ts cut down to what these routes need: `claude attach <job>`
// draws an empty input box that takes typed lines (eff*), cycles its mode line with Shift+Tab
// (mode*), or shows /btw's panel (btw*, fixtures/fake-claude-btw.mjs); `stop|rm|respawn` succeed.
const fake = standInClaude(place, {
  name: 'versions/2.1.314',
  bin: false,
  script: `#!/bin/sh
S="$FAKE_AGENTS_DIR"
case " $* " in *" stream-json "*) exec "${process.execPath}" "${join(import.meta.dirname, 'fixtures', 'fake-claude-sdk.mjs')}" ;; esac
case "$1" in
  --bg)
    # A folder Claude Code hasn't trusted, as 2.1.337 says it.
    case "$PWD" in *untrusted*) echo 'Workspace not trusted. Run \`claude\` in '"$PWD"' once and accept the trust prompt, then retry.' >&2; exit 1 ;; esac
    n=$(cat "$S/bg-n" 2>/dev/null || echo 0); n=$((n + 1)); echo "$n" > "$S/bg-n"
    echo "$*" > "$S/bg-args-$n"
    sleep 60 >/dev/null 2>&1 &
    printf '{"pid":%s,"sessionId":"c0ffee00-0000-4000-8000-00000000f00%s","cwd":"%s","kind":"bg","jobId":"f00d000%s","status":"busy","updatedAt":%s000}' "$!" "$n" "$PWD" "$n" "$(date +%s)" > "$CLAUDE_CONFIG_DIR/sessions/$!.json"
    echo "backgrounded · f00d000$n · fake"
    ;;
  attach)
    case "$2" in btw*) exec "${process.execPath}" "${join(import.meta.dirname, 'fixtures', 'fake-claude-btw.mjs')}" "$2" ;; esac
    case "$2" in box*) exec "${process.execPath}" "${join(import.meta.dirname, 'fixtures', 'fake-claude-box.mjs')}" "$2" ;; esac
    case "$2" in model*) FAKE_MODEL_DIR="$S/model" exec "${process.execPath}" "${join(import.meta.dirname, 'fixtures', 'fake-claude-model.mjs')}" ;; esac
    case "$2" in esc*)
      stty -echo -icanon min 1 time 0 2>/dev/null
      printf '\\033[2J\\033[H\\033]0;Mine\\007\\n────────────────────\\n❯ \\n────────────────────\\n\\033[3;3H'
      while k=$(dd bs=1 count=1 2>/dev/null) && [ -n "$k" ]; do printf '%s' "$k" | od -An -tx1 >> "$S/keys-$2"; done
      exit 0 ;;
    esac
    case "$2" in mode*)
      m=0
      draw() {
        case $m in 0) l='manual mode on';; 1) l='accept edits on';; *) l='plan mode on';; esac
        printf '\\033[2J\\033[H\\033]0;Mine\\007\\n────────────────────\\n❯ \\n────────────────────\\n  ⏵⏵ %s (shift+tab to cycle)\\n' "$l"
      }
      stty -echo -icanon min 1 time 0 2>/dev/null; draw
      while k=$(dd bs=3 count=1 2>/dev/null) && [ -n "$k" ]; do
        case "$k" in *Z*) m=$(( (m + 1) % 3 )); draw ;; esac
      done
      exit 0 ;;
    esac
    # Room under the first line: a long typed line wraps (a Mac's temp folder makes for one), and with no
    # room it would type over the rule. Claude Code's own box grows instead.
    draw() { printf '\\033[2J\\033[H\\033]0;Mine\\007\\n────────────────────\\n❯ \\n\\n\\n────────────────────\\n\\033[3;3H'; }
    stty echo icanon 2>/dev/null; draw
    while IFS= read -r l; do echo "$l" >> "$S/typed-$2"; draw; done
    exit 0
    ;;
  --version) echo "2.1.314 (Claude Code)" ;;
  auth) exec /bin/sh "${join(import.meta.dirname, 'fixtures', 'fake-claude.sh')}" "$@" ;;
  stop|rm|respawn) echo "$1 $2" >> "$S/verbs"; echo "Done $2" ;;
  *) exec sleep 30 ;;
esac
`,
})
symlinkSync(fake, join(scratch, 'bin', 'claude'))
process.env.CLAUDE_BIN = join(scratch, 'bin', 'claude')

const API = place.api!

// The app the computer hands out (http.ts, findApk): the snapshot's `mac.app`, then `{t:"app"}`.
const apkDir = place.at('support', 'android')
mkdirSync(apkDir, { recursive: true })
writeFileSync(join(apkDir, 'hypernova.apk'), 'not really an apk')
writeFileSync(join(apkDir, 'hypernova.json'), JSON.stringify({ versionCode: 4200, versionName: '0.42.0' }))
// One session that ran isolated (docs/PROTOCOL.md, "Isolated sessions"), as the server's own book has it: Session.isolation.
const ISOLATED = '9e1c0a52-4d3b-4f6a-8c21-7b5e9d0f3a14'
mkdirSync(place.at('support', 'iso'), { recursive: true })
writeFileSync(place.at('support', 'iso', 'sessions.json'), JSON.stringify({ [ISOLATED]: { cwd: join(place.home, 'Projects', 'app'), network: 'lan', madeTime: 1,
  startedBy: '5b7d2c10-8e4f-4a39-9c6b-1d0e3f2a7b84',
  folders: [{ path: join(place.home, 'Projects', 'app'), writable: true }, { path: join(place.home, 'Projects', 'notes'), writable: false }] } }))

// An isolated session's copy of a project, made as the guide makes it, with its start on record (docs/PROTOCOL.md, "Review and bring back"):
// git's dates are fixed, so the commits' ids are the same in every run and the fixtures can hold them.
const REVIEWED = '6a0d3e91-2b7c-4c58-9e14-0f8a5d7c1b32'
const dated = (cwd: string, ...a: string[]): string => execFileSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@t', '-c', 'init.defaultBranch=main', '-c', 'commit.gpgsign=false', ...a], {
  cwd, encoding: 'utf8', env: { ...process.env, GIT_AUTHOR_DATE: '2027-01-15T08:00:00Z', GIT_COMMITTER_DATE: '2027-01-15T08:00:00Z' },
}).trim()
// Outside Projects, so the project lists the other fixtures hold don't gain them.
const reviewReal = join(place.home, 'Work', 'billing')
const reviewCopy = join(place.home, 'Work', 'billing-copy')
mkdirSync(join(reviewReal, '.hypernova'), { recursive: true })
dated(reviewReal, 'init', '-q')
dated(reviewReal, 'config', 'user.name', 't')
dated(reviewReal, 'config', 'user.email', 't@t')
writeFileSync(join(reviewReal, 'invoice.ts'), 'export const total = (a: number, b: number) => a + b\n')
writeFileSync(join(reviewReal, '.hypernova', 'protected'), 'migrations/\n')
dated(reviewReal, 'add', '-A')
dated(reviewReal, 'commit', '-qm', 'start')
dated(place.home, 'clone', '-q', '--no-hardlinks', reviewReal, reviewCopy)
dated(reviewCopy, 'remote', 'remove', 'origin')
const reviewStart = dated(reviewCopy, 'rev-parse', 'HEAD')
const sticky = JSON.parse(readFileSync(place.at('support', 'iso', 'sessions.json'), 'utf8'))
sticky[REVIEWED] = { cwd: reviewCopy, network: 'internet', madeTime: 1, folders: [{ path: reviewCopy, writable: true }], start: { head: reviewStart } }
writeFileSync(place.at('support', 'iso', 'sessions.json'), JSON.stringify(sticky))

const store = await import('../src/store.ts')
const { storePhone: addDevice, settings } = store
settings.claudeAgents = true
// The local listener off until its own test turns it on: whether it starts by itself depends on this machine's network.
settings.lanAccess = false
const hub = await import('../src/hub.ts')
const iso = await import('../src/iso/sessions.ts')
const { onHookCall: handleHook, setupIntegration: installIntegration, hookSetupStatus: integrationStatus, removeIntegration: uninstallIntegration } = await import('../src/hooks.ts')
const { openListeners: startServers, startEnrolment: startPairing, announceApp } = await import('../src/http.ts')
const { dialogOf: menuOf } = await import('../src/term-link.ts')
const { todoNow } = await import('../src/todos.ts')
const { hold, forgetRename } = await import('../src/held.ts')
const agents = await import('../src/agents.ts')
const { listWorkspaces: listProjects, createWorkspace: createProject } = await import('../src/services.ts')
const { providerToWire } = await import('../src/http/settings-wire.ts')
const { announceCodex: sendCodex } = await import('../src/codex-link.ts')
const { setLocalnetAccess: setLanAccess } = await import('../src/lan.ts')
const { getIdentity: getAccount } = await import('../src/account.ts')
const { swapClaudeProbe: useClaudeProbe, noteClaudeLlms: noteClaudeModels } = await import('../src/models.ts')
// Claude Code's own model list, as its initialize answer gives it (no Claude Code is started).
useClaudeProbe(async () =>
  noteClaudeModels([
    { value: 'default', displayName: 'Default (recommended)', description: 'Opus 5.5 · Best for everyday tasks', resolvedModel: 'claude-opus-5-5' },
    { value: 'sonnet', displayName: 'Sonnet', resolvedModel: 'claude-sonnet-5-5' },
    { value: 'sonnet[1m]', displayName: 'Sonnet (1M context)', resolvedModel: 'claude-sonnet-5-5[1m]' },
  ]),
)
const rules = await import('../src/permission-rules.ts')
// No working word is learned from the fake terminals' screens, so no other fixture gets a picked one
// (Session.verb has its own fixture, ws-session-verb).
const spinner = await import('../src/spinner-link.ts')
spinner.useLearnedFile(join(scratch, 'learned-none.json'), 0)
// No managed policy from this machine's /etc: the rules in effect are the scratch ones only.
rules.useManagedDir(join(scratch, 'managed'))

const TOKEN = 'contract-test-device-token-0123456789abcdef'
addPhone(addDevice, TOKEN, { name: 'Pixel', model: 'Pixel 9' })
const closeServers = startServers()

/** Every message the phones hear from now on. */
const feed: any[] = []
/** WIRE_TAP=<file>: every answer and message the phones get here, one JSON document a line, for the wire plan's old-name check. */
const TAP = process.env.WIRE_TAP
const tap = (v: unknown) => { if (TAP && v !== null && v !== undefined) appendFileSync(TAP, JSON.stringify(v) + '\n') }
hub.joinClient({ send: (s) => { feed.push(JSON.parse(s)); tap(JSON.parse(s)) }, phone: true })
/** The last message the phones heard with this topic (the wire's tag, kind t of mapping.tsv) that [f] picks. */
const heard = (topic: string, f: (m: any) => boolean = () => true) => feed.filter((m) => m.topic === topic && f(m)).at(-1)

const procs: ChildProcess[] = []
after(async () => {
  // Nothing waits on an answer any more (an ask's 10-minute timer would hold the run open).
  for (const s of hub.listChats()) hub.settleChatPermits(s.ref)
  await closeServers()
  setLanAccess(false)
  for (const p of procs) p.kill('SIGKILL')
  endRecorded([join(process.env.HYPERNOVA_SUPPORT!, 'terms'), registry])
})

const call = async (method: string, path: string, body?: unknown, token: string | null = TOKEN) => {
  const r = await callDaemon(API, token, method, path, body)
  // The kept routes (the checklist's, the legacy door's health) speak their own words.
  if (path.startsWith('/api/')) tap(r.json)
  return r
}
const get = (path: string) => call('GET', path)
const post = (path: string, body: unknown = {}) => call('POST', path, body)
/** A route's 200 answer (any other fails the test with the daemon's own error). */
async function ok(p: Promise<{ status: number; json: any }>): Promise<any> {
  const r = await p
  assert.equal(r.status, 200, JSON.stringify(r.json))
  return r.json
}

// ── Normalising and comparing ─────────────────────────────────────────────
/** Every time on the wire becomes this one (2027-01-15): the app reads them as numbers, never compares them with its clock here. */
const T = 1_800_000_000_000
const TIMES = new Set([
  // Under the wire's names (mapping.tsv) ...
  'madeTime', 'recentTime', 'stamp', 'moment', 'restoredTime', 'beganTime', 'seenTime', 'lapseTime', 'roundLaunchTime', 'waitingSince', 'launchTime', 'closeTime',
  'refillTime', 'verifiedTime', 'revisedTime', 'posedTime', 'wakeTime', 'perModelSeenTime', 'modifiedTime', 'endTime', 'appearTime', 'accessLapseTime', 'queuedTime',
  // ... and the ones the table keeps (a device's, the sleep keeper's), as they were.
  'lastSeenAt', 'sleepAt', 'answeredAt', 'at', 'since', 'createdAt', 'startedAt', 'endedAt', 'updatedAt', 'askedAt', 'savedAt',
])
const UUID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi
/** The session ids this file picks itself: kept as they are, so both suites can name them. */
const MAIN = 'c0ffee00-0000-4000-8000-00000000c0de'
const LIMITED = 'c0ffee00-0000-4000-8000-00000000beef'
const IN_TURN = 'c0ffee00-0000-4000-8000-00000000f00d'
/** The first session POST /v1/sessions starts (the stand-in's `claude --bg` names it). */
const STARTED = 'c0ffee00-0000-4000-8000-00000000f001'
const KEPT_IDS = new Set([MAIN, LIMITED, IN_TURN, STARTED])

/**
 * [v] with what changes from run to run made fixed: times (by key), random UUIDs (numbered in the
 * order they first appear, so the same id stays the same id within a fixture), the scratch folder
 * (its home as /home/me), and the few values this machine or the moment decides (by key).
 */
function normalise(v: unknown): unknown {
  const ids = new Map<string, string>()
  const str = (s: string) =>
    s
      .split(join(scratch, 'home')).join('/home/me')
      .split(scratch).join('/tmp/hn')
      // A time inside an id ("qn:1793476377000:9").
      .replace(/\b1[789]\d{11}\b/g, String(T))
      // A client log's name, the moment it came in and 6 random hex digits (client-logs.ts).
      .replace(/\d{4}-\d{2}-\d{2}T\d{2}-\d{2}-\d{2}-\d{3}Z-[0-9a-f]{6}\.log/g, '2027-01-15T08-00-00-000Z-0a1b2c.log')
      // An attachment's folder, 12 random hex digits (attachments.ts).
      .replace(/(\/attachments\/)[0-9a-f]{12}\//g, '$10123456789ab/')
      .replace(UUID, (u) => {
        const k = u.toLowerCase()
        if (KEPT_IDS.has(k)) return u
        if (!ids.has(k)) ids.set(k, `00000000-0000-4000-8000-${String(ids.size + 1).padStart(12, '0')}`)
        return ids.get(k)!
      })
  const walk = (x: unknown, key: string | null): unknown => {
    if (typeof x === 'string') return str(x)
    if (typeof x === 'number') return key && TIMES.has(key) ? T : x
    if (Array.isArray(x)) return x.map((y) => walk(y, null))
    if (x && typeof x === 'object') {
      const out: Record<string, unknown> = {}
      // This machine's name is [fixed]'s to replace: not counted among the UUIDs, as one on a CI runner holds one.
      const machine = 'release' in x && 'workspacesBase' in x
      for (const [k, y] of Object.entries(x)) out[k] = machine && k === 'handle' ? y : walk(y, k)
      return fixed(out)
    }
    return x
  }
  return walk(v, null)
}
/** Values set by this machine (its name, id, the daemon's version, the listener's port and key) or by chance (tokens, terminal ids). */
function fixed(o: Record<string, any>): Record<string, any> {
  if (MAC && 'os' in o && 'missingFeatures' in o) {
    // A Mac lacks none of the Mac-only features.
    assert.equal(o.os, 'darwin')
    assert.deepEqual(o.missingFeatures, {})
    Object.assign(o, { os: 'linux', missingFeatures: linuxSays.missingFeatures })
  }
  // A Mac doesn't update itself yet (server-update.ts), which comes before the reason Linux has here.
  if (MAC && 'automatic' in o && 'present' in o && /^A Mac doesn’t update itself yet/.test(o.cause ?? '')) o.cause = linuxSays.upgrade.cause
  if ('release' in o && 'workspacesBase' in o) Object.assign(o, { ref: 'mac-id', handle: 'server', release: '0.0.0' }, 'timeZone' in o ? { timeZone: 'UTC' } : {})
  if ('secret' in o && 'phoneRef' in o) Object.assign(o, { secret: 'device-token', phoneRef: 'device-id' }, o.computer ? { computer: { ref: 'mac-id', handle: 'server' } } : {})
  // The listener's: only values of the shape the app takes are replaced, so a change of shape still shows.
  if ('certHash' in o && 'ips' in o && 'listenOn' in o) {
    if (typeof o.listenOn === 'number') o.listenOn = 47323
    if (Array.isArray(o.ips) && o.ips.every((a: unknown) => typeof a === 'string')) o.ips = ['192.168.1.20']
    if (typeof o.certHash === 'string' && /^[0-9a-f]{64}$/.test(o.certHash)) o.certHash = 'ab'.repeat(32)
  }
  // A device certificate and its CA (base64 DER), and the listener's fingerprint beside them: new keys every run.
  if ('certificate' in o && 'authority' in o && 'certHash' in o) {
    if (typeof o.certificate === 'string' && /^MII[\w+/=]+$/.test(o.certificate)) o.certificate = 'MIIdevice-certificate'
    if (typeof o.authority === 'string' && /^MII[\w+/=]+$/.test(o.authority)) o.authority = 'MIIdevice-ca'
    if (typeof o.certHash === 'string' && /^[0-9a-f]{64}$/.test(o.certHash)) o.certHash = 'ab'.repeat(32)
  }
  // GET /api/health names this machine.
  if ('success' in o && 'wireVersion' in o && typeof o.handle === 'string') o.handle = 'server'
  // A start that waits in the queue has an id of chance (iso/queue.ts).
  if ('place' in o && 'queuedTime' in o && typeof o.id === 'string' && /^q-[\w-]+$/.test(o.id)) o.id = 'q-abc123'
  if ('isRemoved' in o && typeof o.id === 'string' && /^q-[\w-]+$/.test(o.id)) o.id = 'q-abc123'
  // A shared terminal's id is the holder's own.
  if ('ref' in o && 'computerCols' in o && 'handsetCols' in o && typeof o.computerCols === 'number') o.ref = 'term-id'
  if ('ttyRef' in o && 'link' in o) Object.assign(o, { ttyRef: 'term-id', link: '/api/ttys/term-id/live?pass=ticket' })
  // An agent transcript's cursor is the daemon's own token (the file it read and how far): the phone only sends it back.
  if (typeof o.pageMark === 'string' && o.pageMark && 'posts' in o) o.pageMark = 'cursor'
  return o
}

const checked = new Set<string>()
/**
 * The fixture [name] (protocol/fixtures/<name>.json) is [value], normalised. With UPDATE_FIXTURES=1
 * it's written instead.
 */
/** A tiny stdio MCP server: two tools, a prompt and a resource. */
const TINY_MCP = `
import { createInterface } from 'node:readline'
const send = (o) => process.stdout.write(JSON.stringify(o) + '\\n')
const tools = [
  { name: 'echo', description: 'Says back what it is sent. Docs: https://x.example/d?key=never-sent', annotations: { title: 'Echo', readOnlyHint: true, openWorldHint: false }, inputSchema: { type: 'object', properties: { text: { type: 'string', description: 'What to say back' }, times: { type: 'integer', default: 1 }, mode: { enum: ['plain', 'loud'] } }, required: ['text'] } },
  { name: 'wipe', description: 'Pretends to wipe something.', annotations: { destructiveHint: true, idempotentHint: true }, inputSchema: { type: 'object', properties: {} } },
]
createInterface({ input: process.stdin }).on('line', (l) => {
  const m = JSON.parse(l)
  if (m.method === 'initialize') send({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: m.params.protocolVersion, capabilities: { tools: {}, prompts: {}, resources: {} }, serverInfo: { name: 'tiny', version: '1.2.3' }, instructions: 'A tiny server.' } })
  else if (m.method === 'tools/list') send({ jsonrpc: '2.0', id: m.id, result: { tools } })
  else if (m.method === 'prompts/list') send({ jsonrpc: '2.0', id: m.id, result: { prompts: [{ name: 'hello', description: 'Greets.', arguments: [{ name: 'who' }] }] } })
  else if (m.method === 'resources/list') send({ jsonrpc: '2.0', id: m.id, result: { resources: [{ name: 'notes', uri: 'tiny://notes', description: 'Some notes.' }] } })
  else if (m.id !== undefined) send({ jsonrpc: '2.0', id: m.id, result: {} })
})
`

function contract(name: string, value: unknown): void {
  checked.add(name)
  const got = normalise(value)
  const file = join(FIXTURES, `${name}.json`)
  if (UPDATE) {
    mkdirSync(FIXTURES, { recursive: true })
    writeFileSync(file, JSON.stringify(got, null, 2) + '\n')
    return
  }
  try {
    assert.ok(existsSync(file), `protocol/fixtures/${name}.json is missing: run UPDATE_FIXTURES=1 npm test`)
    assert.deepEqual(got, JSON.parse(readFileSync(file, 'utf8')), `protocol/fixtures/${name}.json no longer matches what the daemon sends (docs/PROTOCOL.md, "Contract fixtures")`)
  } catch (e) {
    mismatched = true
    throw e
  }
}
/** A fixture didn't match: the check for left-over fixtures would only repeat it. */
let mismatched = false

// ── The world the fixtures come from ─────────────────────────────────────
const git = (cwd: string, ...a: string[]) => execFileSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@t', '-c', 'init.defaultBranch=main', ...a], { cwd, stdio: 'ignore' })
const commit = (cwd: string, file: string, text: string) => {
  writeFileSync(join(cwd, file), text)
  git(cwd, 'add', file)
  git(cwd, 'commit', '-qm', file)
}
// A project with an upstream (one commit behind it, two of its own ahead), worked on in a linked
// worktree "parser-fix" with a changed file and a new one: What changed's git line, every field.
const PROJECTS = join(HOME, 'Projects')
const bare = join(scratch, 'up.git')
const repo = join(PROJECTS, 'app')
const cwd = join(PROJECTS, 'app-parser-fix')
git(scratch, 'init', '-q', '--bare', bare)
git(PROJECTS, 'clone', '-q', bare, repo)
commit(repo, 'parser.ts', 'export const parse = (s: string) => s\n')
git(repo, 'push', '-q', '-u', 'origin', 'main')
const other = join(scratch, 'other')
git(scratch, 'clone', '-q', bare, other)
commit(other, 'README.md', '# app\n')
git(other, 'push', '-q')
git(repo, 'fetch', '-q')
git(repo, 'worktree', 'add', '-q', '-b', 'parser-fix', cwd)
git(cwd, 'branch', '-q', '--set-upstream-to', 'origin/main')
commit(cwd, 'lexer.ts', 'export const lex = 1\n')
commit(cwd, 'tokens.ts', 'export const tokens = []\n')
writeFileSync(join(cwd, 'parser.ts'), 'export const parse = (s: string) => s.trim()\n')
writeFileSync(join(cwd, 'notes.md'), 'todo\n')
// The project's own rules (the session's Rules in effect), and the user's.
mkdirSync(join(cwd, '.claude'))
writeFileSync(join(cwd, '.claude', 'settings.json'), JSON.stringify({ permissions: { allow: ['Bash(npm test *)'], deny: ['Read(./.env)'], defaultMode: 'acceptEdits' } }))
writeFileSync(join(place.claude!, 'settings.json'), JSON.stringify({ permissions: { ask: ['Bash(git push *)'], additionalDirectories: ['~/shared'] } }))

// The main session's transcript, as Claude Code writes one: a prompt, a command, thinking and a
// reply, an Edit with its patch, a Bash run, a to-do list, an agent and a workflow in the background.
const REVIEWER = 'a5e1c7d3b9f208641'
const DOCS_AGENT = 'a7d2e9f40b6c3a815'
const SWEEP = 'wf_8e2d4c6a-1b9'
// Transcript times: one second apart, from ten minutes ago, in the order the records are made.
const T0 = Math.floor(Date.now() / 1000) * 1000 - 10 * 60_000
let seconds = 0
const at = (): string => new Date(T0 + 1000 * seconds++).toISOString()
const line = (record: object): string => `${JSON.stringify(record)}\n`
const assistant = (uuid: string, blocks: object[], extra: object = {}) => {
  const message = { id: `msg-${uuid}`, role: 'assistant', model: 'claude-opus-5-5', content: blocks }
  return { type: 'assistant', uuid, timestamp: at(), sessionId: MAIN, message, ...extra }
}
const toolUse = (id: string, name: string, input: object) => ({ type: 'tool_use', name, id, input })
const result = (uuid: string, toolUseId: string, text: string, toolUseResult?: object, extra: object = {}) => {
  const content = [{ type: 'tool_result', tool_use_id: toolUseId, content: [{ type: 'text', text }] }]
  const record: Record<string, unknown> = { type: 'user', uuid, timestamp: at(), sessionId: MAIN, message: { role: 'user', content } }
  if (toolUseResult) record.toolUseResult = toolUseResult
  return { ...record, ...extra }
}
const prompt = (uuid: string, text: string, extra: object = {}) => {
  const record = { type: 'user', uuid, timestamp: at(), sessionId: MAIN, message: { role: 'user', content: text } }
  return { ...record, ...extra }
}
const SCRIPT = `export const meta = {
  name: 'docs-sweep',
  description: 'Find stale docs, then update them',
  phases: [{ title: 'Find', detail: 'List the docs' }, { title: 'Update' }],
}
phase('Find')`
const transcript = [
  prompt('u1', 'Fix the parser so it trims its input'),
  prompt('u2', '<command-name>/effort</command-name>\n<command-message>effort</command-message>\n<command-args>high</command-args>'),
  assistant('a1', [{ type: 'thinking', thinking: 'The parser should trim before it splits.', signature: 'x' }]),
  assistant('a2', [{ type: 'text', text: 'I will make the parser trim its input.' }]),
  assistant('a3', [toolUse('toolu_edit', 'Edit', { file_path: join(cwd, 'parser.ts'), old_string: '=> s\n', new_string: '=> s.trim()\n' })]),
  result('r3', 'toolu_edit', 'The file has been updated.', { filePath: join(cwd, 'parser.ts'), structuredPatch: [{ oldStart: 1, oldLines: 1, newStart: 1, newLines: 1, lines: ['-export const parse = (s: string) => s', '+export const parse = (s: string) => s.trim()'] }] }),
  assistant('a4', [toolUse('toolu_bash', 'Bash', { command: 'npm test', description: 'Run the tests' })]),
  result('r4', 'toolu_bash', '47 passing', { stdout: '47 passing', stderr: '', interrupted: false }),
  assistant('a5', [toolUse('toolu_todo', 'TodoWrite', { todos: [
    { content: 'Trim the input', activeForm: 'Trimming the input', status: 'completed' },
    { content: 'Run the tests', activeForm: 'Running the tests', status: 'in_progress' },
    { content: 'Update the docs', activeForm: 'Updating the docs', status: 'pending' },
  ] })]),
  result('r5', 'toolu_todo', 'Todos have been modified successfully.'),
  assistant('a6', [toolUse('toolu_agent', 'Agent', { description: 'Check the error messages', prompt: 'Read lexer.ts and list its error messages.', subagent_type: 'Explore' })]),
  result('r6', 'toolu_agent', `Async agent launched successfully.\nagentId: ${REVIEWER} (internal metadata, never quote)`, { isAsync: true, status: 'async_launched', agentId: REVIEWER, description: 'Check the error messages', resolvedModel: 'claude-sonnet-5-5', prompt: 'Read lexer.ts…', outputFile: '/tmp/x.output', canReadOutputFile: true }),
  assistant('a7', [toolUse('toolu_wf', 'Workflow', { script: SCRIPT })]),
  result('r7', 'toolu_wf', 'Workflow launched in the background.', { status: 'async_launched', taskId: 'w9c4e2a7f', taskType: 'local_workflow', workflowName: 'docs-sweep', runId: SWEEP, summary: 'Find stale docs, then update them', transcriptDir: '/tmp/x', scriptPath: '/tmp/x.js' }),
  // Claude Code's chart tool (Claude Code 2.1.330's easel) charting the MCP result just before it.
  assistant('a8', [toolUse('toolu_runs', 'mcp__ci__test_runs', { query: 'test runs by day' })]),
  result('r8', 'toolu_runs', '[{"day":"2026-11-20","passed":80,"failed":2},{"day":"2026-11-21","passed":82,"failed":0}]'),
  assistant('a9', [toolUse('toolu_chart', 'mcp__easel__chart', { x: 'day', y: ['passed', 'failed'], form: 'columns', title: 'Test runs' })]),
  result('r9', 'toolu_chart', 'column chart "Test runs" · 2 series · from JSON records\n- passed: 80 to 82\n- failed: 2 to 0'),
]
// Two prompts typed while Claude works, read as they come: the first goes back to the input box (a
// notice with what didn't reach Claude), the second waits in the queue.
const queueOp = (operation: string, content: string) => ({ type: 'queue-operation', operation, timestamp: at(), sessionId: MAIN, content })
const typedLater = [queueOp('enqueue', 'Run the linter too'), queueOp('enqueue', 'Check the lexer as well'), queueOp('popAll', 'Run the linter too')]
// A session Claude Code's usage limit stopped: its API error line, a notice with the block it puts on.
const limitCwd = join(PROJECTS, 'app')
const limitPath = hub.transcriptFile(limitCwd, LIMITED)
mkdirSync(dirname(limitPath), { recursive: true })
writeFileSync(limitPath, [
  { type: 'user', uuid: 'l1', parentUuid: null, timestamp: at(), isSidechain: false, sessionId: LIMITED, message: { role: 'user', content: 'Port the plugin' } },
  {
    type: 'assistant', uuid: 'l2', parentUuid: 'l1', isSidechain: false, timestamp: at(), sessionId: LIMITED,
    error: 'rate_limit', apiError: 'usage_limit_reached', apiErrorStatus: 429, isApiErrorMessage: true,
    apiErrorParams: { rate_limit_info: { status: 'rejected', resetsAt: Math.floor(Date.now() / 1000) + 3600, rateLimitType: 'five_hour', overageStatus: 'rejected', overageDisabledReason: 'org_level_disabled', isUsingOverage: false } },
    message: { id: 'm-l2', model: '<synthetic>', role: 'assistant', type: 'message', stop_reason: 'stop_sequence', content: [{ type: 'text', text: "You've hit your session limit · resets 2am" }] },
  },
].map(line).join(''))
const transcriptPath = hub.transcriptFile(cwd, MAIN)
mkdirSync(dirname(transcriptPath), { recursive: true })
writeFileSync(transcriptPath, transcript.map(line).join(''))
// The agent's own transcript and meta, and a workflow agent in its run's folder.
const sub = join(dirname(transcriptPath), MAIN, 'subagents')
mkdirSync(sub, { recursive: true })
writeFileSync(join(sub, `agent-${REVIEWER}.meta.json`), JSON.stringify({ agentType: 'Explore', description: 'Check the error messages', toolUseId: 'toolu_agent', spawnDepth: 1, requestShape: 'background', requestNonInteractive: false }))
const side = { isSidechain: true, agentId: REVIEWER }
writeFileSync(join(sub, `agent-${REVIEWER}.jsonl`), [
  prompt('s1', 'Read lexer.ts and list its error messages.', { ...side, parentUuid: null }),
  assistant('s2', [{ type: 'text', text: 'Opening lexer.ts first.' }], side),
  { ...assistant('s3', [toolUse('tu-read', 'Read', { file_path: join(cwd, 'lexer.ts') })], side), message: { id: 'msg-s3', role: 'assistant', model: 'claude-sonnet-5-5', content: [toolUse('tu-read', 'Read', { file_path: join(cwd, 'lexer.ts') })], usage: { input_tokens: 12, cache_read_input_tokens: 20000, cache_creation_input_tokens: 0, output_tokens: 88 } } },
].map(line).join(''))
const runDir = join(sub, 'workflows', SWEEP)
const FINDER = 'a3c8b1e6f9d04a72e'
mkdirSync(runDir, { recursive: true })
writeFileSync(join(runDir, `agent-${FINDER}.meta.json`), JSON.stringify({ agentType: 'workflow-subagent', description: 'find:docs', workflowPhase: 'Find', spawnDepth: 1, requestShape: 'foreground', requestNonInteractive: true }))
writeFileSync(join(runDir, `agent-${FINDER}.jsonl`), '')
writeFileSync(join(runDir, 'journal.jsonl'), [
  { type: 'launched' },
  { type: 'started', key: 'k1', agentId: FINDER, label: 'find:docs', phase: 'Find' },
  { type: 'result', key: 'k1', agentId: FINDER, result: { summary: 'Two pages name an old flag', findings: [] } },
].map(line).join(''))

const screen = (path: string) => readFileSync(join(import.meta.dirname, 'fixtures', path), 'utf8').split('\n')

/** A `claude agents` job for session [id], registered as Claude Code registers one and listed by `claude agents`. */
const listed: { id: string; sessionId: string; cwd: string; state: string; name?: string }[] = []
function job(id: string, jobId: string, status = 'idle', o: { name?: string; version?: string; state?: string } = {}): number {
  const p = spawn('sleep', ['60'], { stdio: 'ignore' })
  procs.push(p)
  writeFileSync(join(registry, `${p.pid}.json`), JSON.stringify({ pid: p.pid, sessionId: id, cwd, kind: 'bg', jobId, status, updatedAt: Date.now(), ...(o.name ? { name: o.name } : {}), ...(o.version ? { version: o.version } : {}) }))
  listed.push({ id: jobId, sessionId: id, cwd, state: o.state ?? 'working', ...(o.name ? { name: o.name } : {}) })
  hub.applyAgentList([...listed])
  return p.pid!
}

// Claude Code's own suggestion for `npm test`: a prefix rule for the project's local settings.
const NPM = [{ type: 'addRules', rules: [{ toolName: 'Bash', ruleContent: 'npm test *' }], behavior: 'allow', destination: 'localSettings' }]
/** A PermissionRequest hook from session [sid], left waiting; the approval it put up. */
function ask(sid: string, tool: string, input: object, suggestions: unknown[] = NPM) {
  const res = { on: () => {}, writableEnded: false }
  void handleHook({ session_id: sid, cwd, hook_event_name: 'PermissionRequest', tool_name: tool, tool_input: input, permission_suggestions: suggestions }, {} as never, res as never)
  return hub.pendingPermits().filter((p) => p.chatRef === sid).at(-1)!
}

// ── Snapshot ─────────────────────────────────────────────────────────────
let mainApproval: { ref: string }
let usageHeard: unknown
test('GET /v1/snapshot: sessions of every kind, approvals of every kind, usage without a five-hour window, the app offer, Claude Code and Codex', async () => {
  // The main session: in a turn, its effort and model known, its transcript read (todo, agents).
  const r = hub.upsertChat(MAIN, { workFolder: cwd, transcriptPath, startedIn: 'tty', heading: 'Fix the parser', condition: 'busy', llm: 'claude-opus-5-5', depth: 'high', askMode: 'acceptEdits', contextUsedPercent: 42.5, dollars: 1.25 })
  hub.readerFor(r)
  writeFileSync(transcriptPath, readFileSync(transcriptPath, 'utf8') + typedLater.map(line).join(''))
  hub.scanTranscripts()
  hub.upsertChat(MAIN, { todo: todoNow(r.parse!.events) })
  agents.pollWorkers()
  agents.listWorkers(MAIN)
  // An ask from its hook (Claude Code's suggestion for Always, why it asked).
  mainApproval = ask(MAIN, 'Bash', { command: 'npm test --prefix daemon', description: 'Run the daemon tests' })

  // Claude Code's own permission dialog on a terminal's screen (an ask rule over auto mode), with
  // when it came up, as the menu watch puts it on (a notification's answer names it).
  hub.upsertChat('sess-dialog', { workFolder: cwd, startedIn: 'tty', heading: 'Smoke-check the pages', condition: 'your_turn', dialog: { ...menuOf(screen('permission-screens/attach-ask-rule.txt'))!, appearTime: Date.now() } })
  // AskUserQuestion's form of two questions in the terminal: the menu's steps.
  hub.upsertChat('sess-form', { workFolder: cwd, startedIn: 'tty', heading: 'Pick a version', condition: 'your_turn', dialog: menuOf(screen('question-screens/two-questions.txt')) })
  // Claude Code's checklist of new project MCP servers: each row's tick and the submit item.
  hub.upsertChat('sess-checklist', { workFolder: cwd, startedIn: 'tty', heading: 'Look at the servers', condition: 'your_turn', dialog: menuOf(screen('checklist-screens/mcp-on-submit.txt')) })
  // A job that ended its turn on a question in words: what `claude agents` says (`question`) and Claude's own question (`questionText`).
  hub.upsertChat('sess-reply', { workFolder: cwd, startedIn: 'tty', heading: 'Ship the heading', condition: 'your_turn', inquiry: 'install it now or hold it?', busyWith: 'install it now or hold it?' })
  hub.loadPast('sess-reply', [{ id: 'reply-a1', kind: 'assistant', ts: 1, text: 'The heading change is ready.\n\n**Do you want it installed now, or held for the next batch?**', streaming: false }])
  // Stopped by a usage limit (as the parser's blocker sets it; one read from a transcript, which
  // also puts the account on the limit, comes after the snapshot).
  hub.upsertChat('sess-limit', { workFolder: cwd, startedIn: 'tty', heading: 'Port the plugin', condition: 'resting' })
  hub.setHoldUp('sess-limit', { cause: 'cap_hit', content: 'You’ve hit your session limit · resets 2am', refillTime: Date.now() + 3600_000, wakeTime: null })
  // A prompt held until Claude Code's input box is back, while a question waits (it says no by itself).
  hub.upsertChat('sess-held', { workFolder: cwd, startedIn: 'tty', heading: 'Answer the question', condition: 'resting' })
  void hub.requestPermit({ chatRef: 'sess-held', category: 'inquiry', function: 'AskUserQuestion', gist: 'Which version?', toolArgs: {}, cause: null, canRemember: false, inquiries: [{ inquiry: 'Which version comes first?', chip: 'Version', pickMany: false, alternatives: [{ caption: '1.0', about: 'The stable one' }, { caption: '2.0', about: 'The new parser' }] }], proposal: null }, 'toolu_q', undefined, 'deny')
  hold('sess-held', 'Also run the linter', 'client-held-1')
  // A plan to approve, which waits for the phone (no countdown).
  hub.upsertChat('sess-plan', { workFolder: cwd, startedIn: 'this_app', heading: 'Plan the refactor', condition: 'resting' })
  void hub.requestPermit({ chatRef: 'sess-plan', category: 'proposal', function: 'ExitPlanMode', gist: 'Plan: split the parser', toolArgs: {}, cause: null, canRemember: false, inquiries: null, proposal: '1. Split the lexer out\n2. Trim the input' }, 'toolu_plan', undefined, 'never')

  // `claude agents` jobs: one on an older Claude Code, one that died.
  job('sess-job', 'old00001', 'busy', { version: '2.1.312', name: 'Old job' })
  hub.scanRegistry()
  const dead = { id: 'died0001', sessionId: 'sess-died', cwd, state: 'working', name: 'Crashy' }
  listed.push(dead)
  hub.applyAgentList([...listed])
  const jobDir = join(process.env.CLAUDE_CONFIG_DIR!, 'jobs', 'died0001')
  mkdirSync(jobDir, { recursive: true })
  writeFileSync(join(jobDir, 'state.json'), JSON.stringify({ state: 'failed', detail: 'exit 1 — Error: the API refused the request', tempo: 'idle', updatedAt: new Date().toISOString() }))
  dead.state = 'failed'
  hub.applyAgentList([...listed])
  // A finished job whose open pull request fails a check: Claude Code's "Ready for review", sent as a count only.
  const reviewDir = join(process.env.CLAUDE_CONFIG_DIR!, 'jobs', 'review01')
  mkdirSync(reviewDir, { recursive: true })
  const pull = 'https://github.com/example/widgets/pull/41'
  writeFileSync(join(reviewDir, 'state.json'), JSON.stringify({ state: 'done', tempo: 'idle', template: 'bg', backend: 'daemon', respawnFlags: [], children: [{ id: '41', href: pull, kind: 'pr' }], updatedAt: new Date().toISOString() }))
  writeFileSync(join(process.env.CLAUDE_CONFIG_DIR!, 'gh-pr-status-cache.json'), JSON.stringify({ [pull]: { number: 41, title: 'Sort the widget list', state: 'OPEN', checks: { passed: 3, failed: 1, pending: 0 }, review: null, additions: 40, deletions: 12 } }))
  listed.push({ id: 'review01', sessionId: 'sess-review', cwd, state: 'done', name: 'Sort the widgets' })
  hub.applyAgentList([...listed])

  // Usage from the status line with the week only (no five-hour window), and a model's own week.
  hub.offerAllowance(null, { percentUsed: 62, refillTime: Date.now() + 3 * 86400_000 }, Date.now(), false, true)
  hub.offerLlmAllowance([{ caption: 'Sonnet', percentUsed: 12, refillTime: Date.now() + 3 * 86400_000 }])
  usageHeard = heard('allowance.changed')

  const snap = await ok(get('/api/overview'))
  // The order of sessions and projects is the app's own to choose (it sorts them); ties in time aren't.
  snap.chats.sort((a: { ref: string }, b: { ref: string }) => a.ref.localeCompare(b.ref))
  snap.workspaces.sort((a: { location: string }, b: { location: string }) => a.location.localeCompare(b.location))
  contract('snapshot', snap)
  // The review job is only the snapshot's: gone from the list, it leaves the later fixtures' projects as they were.
  listed.splice(listed.findIndex((j) => j.id === 'review01'), 1)
  hub.applyAgentList([...listed])
  // The health fixture names the app on offer now (before {t:"app"} below offers a newer one).
  contract('rest-health', await ok(call('GET', '/api/health', undefined, null)))
})

// ── Live messages ────────────────────────────────────────────────────────
test('{t:"session"}, {t:"session.removed"} and {t:"job.died"}', () => {
  contract('ws-session', heard('chat.changed', (m) => m.chat.ref === 'sess-died'))
  contract('ws-job-died', heard('job.died'))
  hub.upsertChat('sess-gone', { workFolder: cwd, startedIn: 'tty' })
  hub.forgetSession('sess-gone')
  contract('ws-session-removed', heard('chat.gone'))
})

test('{t:"event"} of each kind the transcript brings, a notice, and {t:"event.removed"}', () => {
  contract('ws-event-approval', heard('post.added', (m) => m.chatRef === MAIN && m.post.category === 'permit'))
  hub.notice(MAIN, 'Claude Code restarted', 'warn')
  const n = heard('post.added', (m) => m.post.category === 'heads_up')
  contract('ws-event-notice', n)
  hub.dropEvent(MAIN, n.post.ref)
  contract('ws-event-removed', heard('post.gone'))
})

test('{t:"event"} a stopped turn\'s line, who stopped it from Claude Code\'s Interrupt hook', async () => {
  hub.upsertChat('sess-stopped', { workFolder: cwd, startedIn: 'tty', condition: 'busy' })
  await handleHook(
    { session_id: 'sess-stopped', cwd, hook_event_name: 'Interrupt', source: 'user', reason: 'stop', via: 'terminal', prompt_id: '9c1dc5e9-9b49-46c4-bc7b-051d73a2166a' },
    {} as never,
    {} as never,
  )
  contract('ws-event-stopped', heard('post.added', (m) => m.chatRef === 'sess-stopped' && m.post.haltedBy !== undefined))
  hub.forgetSession('sess-stopped')
})

test('{t:"approval"} and {t:"approval.resolved"}', async () => {
  contract('ws-approval', heard('permit.opened', (m) => m.permit.ref === mainApproval.ref))
  await ok(post(`/api/permits/${mainApproval.ref}`, { verdict: 'grant' }))
  contract('ws-approval-resolved', heard('permit.settled', (m) => m.ref === mainApproval.ref))
})

test('{t:"usage"}, {t:"agent"} and {t:"workflow"}', () => {
  contract('ws-usage', usageHeard)
  contract('ws-agent', heard('worker.changed', (m) => m.worker.ref === REVIEWER))
  contract('ws-workflow', heard('pipeline.changed', (m) => m.pipeline.ref === SWEEP))
})

test('a usage limit in a transcript: its notice (GET …/events), the session it blocks, the account on the limit', async () => {
  const lim = hub.upsertChat(LIMITED, { workFolder: limitCwd, transcriptPath: limitPath, startedIn: 'tty', condition: 'resting' })
  hub.readerFor(lim)
  hub.scanTranscripts()
  contract('rest-session-events-limit', await ok(get(`/api/chats/${LIMITED}/posts?most=300&tail=4000`)))
  contract('ws-session-limited', heard('chat.changed', (m) => m.chat.ref === LIMITED))
  // The meter says the five-hour window is used up.
  contract('ws-usage-limited', heard('allowance.changed'))
})

test('{t:"projects"}, {t:"providers"}, {t:"account"}, {t:"codex"}', () => {
  createProject('demo', false)
  contract('ws-projects', heard('workspaces.changed'))
  // As every place that sends them builds them (account.ts, balance.ts, http.ts).
  contract('ws-providers', { topic: 'backends.changed', backends: store.listBackends().map(providerToWire) })
  contract('ws-account', { topic: 'identity.changed', identity: getAccount() })
  sendCodex()
  contract('ws-codex', heard('codex.changed'))
})

test('{t:"claude"} and POST /v1/claude', async () => {
  contract('rest-claude', await ok(post('/api/claude-engine', { asJobs: true })))
  contract('ws-claude', heard('claude.changed'))
  // Carrying on after signing in again (resume.ts): on unless turned off, stored here.
  contract('rest-claude-login-continue', await ok(post('/api/claude-engine', { loginContinue: false })))
  assert.equal(heard('claude.changed').claude.loginContinue, false)
  assert.equal((await post('/api/claude-engine', {})).status, 400)
  await ok(post('/api/claude-engine', { loginContinue: true }))
  // An app from before the agent's own setting was the one (v0.27.0): its row is told where it went, its one-time
  // move is taken as done so it stops trying, and neither writes anything.
  const before = (await ok(get('/api/overview'))).claude
  const moved = await post('/api/claude-engine', { startMode: 'auto' })
  assert.equal(moved.status, 400)
  contract('rest-claude-start-mode', { status: moved.status, ...moved.json })
  assert.equal((await ok(post('/api/claude-engine', { moveStartMode: 'auto' }))).claude.startMode, before.startMode)
  assert.equal((await ok(get('/api/overview'))).claude.startMode, before.startMode, 'an older app can\'t set it')
  assert.equal((await ok(post('/api/claude-engine', { startMode: 'auto', loginContinue: true }))).claude.startMode, before.startMode, 'beside a real change, it\'s ignored as any unknown field is')
  assert.equal(existsSync(join(process.env.CLAUDE_CONFIG_DIR!, 'settings.json')), true, 'the world\'s own, untouched')
  assert.equal(JSON.parse(readFileSync(join(process.env.CLAUDE_CONFIG_DIR!, 'settings.json'), 'utf8')).permissions?.defaultMode, undefined)
})

test('{t:"files"} and {t:"lan"}', async () => {
  await ok(post('/api/computer/browsing', { openBeyondWorkspaces: true }))
  contract('ws-files', heard('browsing.changed'))
  await ok(post('/api/computer/browsing', { openBeyondWorkspaces: false }))
  setLanAccess(true)
  for (let i = 0; i < 100 && !heard('local_net.changed', (m) => m.localNet); i++) await new Promise((r) => setTimeout(r, 50))
  contract('ws-lan', heard('local_net.changed', (m) => m.localNet))
  setLanAccess(false)
})

test('{t:"update"} and POST /v1/mac/update: the server updating itself', async () => {
  contract('rest-update', await ok(post('/api/computer/upgrade', { selfUpgrade: true })))
  contract('ws-update', heard('upgrade.changed', (m) => m.upgrade.automatic === true))
  await ok(post('/api/computer/upgrade', { selfUpgrade: false }))
})

test('{t:"debug"} and POST /v1/mac/debug: the server\'s debug log', async () => {
  contract('rest-debug', await ok(post('/api/computer/tracing', { engaged: true })))
  for (let i = 0; i < 100 && !heard('tracing.changed', (m) => m.tracing.engaged === true); i++) await new Promise((r) => setTimeout(r, 50))
  contract('ws-debug', heard('tracing.changed', (m) => m.tracing.engaged === true))
  contract('rest-debug-off', await ok(post('/api/computer/tracing', { engaged: false })))
  for (let i = 0; i < 100 && !heard('tracing.changed', (m) => m.tracing.engaged === false); i++) await new Promise((r) => setTimeout(r, 50))
  contract('ws-debug-off', heard('tracing.changed', (m) => m.tracing.engaged === false))
})

test('{t:"update"} with a failure: an update that failed, as the phones hear it', async () => {
  const { serverUpdater, updateWire } = await import('../src/server-update.ts')
  const stateFile = join(scratch, 'server-update-failed.json')
  writeFileSync(stateFile, JSON.stringify({ fails: { tag: 'v0.9.0', count: 1, next: T + 3600_000, why: 'the new daemon didn’t answer, so the old one is back; still 0.5.0', at: T } }))
  const u = serverUpdater({ version: '0.5.0', stateFile, dir: join(scratch, 'updates-failed'), enabled: () => true, managed: () => ({ ok: true }), watchMs: 0 })
  contract('ws-update-failed', { topic: 'upgrade.changed', upgrade: updateWire(u.view()) })
})

test('{t:"app"}: a newer app to hand out', () => {
  writeFileSync(join(apkDir, 'hypernova.json'), JSON.stringify({ versionCode: 4300, versionName: '0.43.0' }))
  announceApp()
  contract('ws-app', heard('latest_apk.changed'))
})

// ── Routes ───────────────────────────────────────────────────────────────
test('GET …/events: the transcript as the chat draws it', async () => {
  contract('rest-session-events', await ok(get(`/api/chats/${MAIN}/posts?most=300&tail=4000`)))
})

test('GET …/agents and an agent’s events, and one just started (starting)', async () => {
  contract('rest-agents', await ok(get(`/api/chats/${MAIN}/workers`)))

  // A session with background commands (Background commands): running, finished, and one nothing
  // says anything more about, in Claude Code 2.1.317's lines. Its own session, so nothing else moves.
  const SHELLS = 'sess-shells'
  const shellLines = (id: string, call: string, command: string, description: string) => [
    { ...assistant(`as-${call}`, [toolUse(call, 'Bash', { command, description, run_in_background: true })]), sessionId: SHELLS },
    { ...result(`ur-${call}`, call, `Command running in background with ID: ${id}. Output is being written to: /tmp/claude-1000/-app/${SHELLS}/tasks/${id}.output. You will be notified when it completes.`, { stdout: '', stderr: '', interrupted: false, isImage: false, noOutputExpected: false, backgroundTaskId: id }), sessionId: SHELLS },
  ]
  const shellsPath = hub.transcriptFile(cwd, SHELLS)
  writeFileSync(shellsPath, [
    ...shellLines('bserver01', 'toolu_shell1', 'API_TOKEN=sk-ant-api03-FAKEFAKEFAKEFAKEFAKEFAKE npm run dev', 'Dev server'),
    ...shellLines('bbuild002', 'toolu_shell2', './gradlew assembleDebug', 'Build the app'),
    { type: 'queue-operation', operation: 'enqueue', timestamp: at(), sessionId: SHELLS, content: '<task-notification>\n<task-id>bbuild002</task-id>\n<tool-use-id>toolu_shell2</tool-use-id>\n<status>failed</status>\n<summary>Background command "Build the app" failed with exit code 3</summary>\n</task-notification>' },
    ...shellLines('bgone0003', 'toolu_shell3', 'sleep 600', 'Sleep'),
    { type: 'queue-operation', operation: 'enqueue', timestamp: at(), sessionId: SHELLS, content: '<task-notification>\n<task-id>bgone0003</task-id>\n<tool-use-id>toolu_shell3</tool-use-id>\n<status>stopped</status>\n<summary>Background shell command didn\'t finish before the previous session ended</summary>\n</task-notification>' },
  ].map(line).join(''))
  hub.upsertChat(SHELLS, { workFolder: cwd, transcriptPath: shellsPath, startedIn: 'tty', heading: 'Run the dev server', condition: 'resting', recentTime: Date.now() })
  contract('rest-agents-shells', await ok(get(`/api/chats/${SHELLS}/workers`)))
  // Read as it comes: a message of its own.
  appendFileSync(shellsPath, shellLines('bwatch004', 'toolu_shell4', 'tail -f app.log', 'Watch the log').map(line).join(''))
  hub.scanTranscripts()
  contract('ws-shell', heard('process.changed', (m) => m.process.ref === 'bwatch004'))
  contract('ws-session-shells', heard('chat.changed', (m) => m.chat.ref === SHELLS && m.chat.shellsRunning === 1))
  // A Monitor beside it: among the shells, and said apart, so it counts as Working (Session.busy).
  appendFileSync(shellsPath, [
    { ...assistant('as-mon', [toolUse('toolu_mon5', 'Monitor', { description: 'Watch the build', command: 'tail -f build.log', timeout_ms: 900000, persistent: false })]), sessionId: SHELLS },
    { ...result('ur-mon', 'toolu_mon5', 'Monitor started (task bmon00005, expires in 15m unless the source ends first).', { taskId: 'bmon00005', timeoutMs: 900000, persistent: false }), sessionId: SHELLS },
  ].map(line).join(''))
  hub.scanTranscripts()
  contract('ws-session-monitors', heard('chat.changed', (m) => m.chat.ref === SHELLS && m.chat.monitorsRunning === 1))
  hub.forgetSession(SHELLS)
  contract('rest-agent-events', await ok(get(`/api/chats/${MAIN}/workers/${REVIEWER}/posts?most=300`)))
  // An agent launched a moment ago, its file not written yet.
  const now = new Date().toISOString()
  const launch = [
    { ...assistant('a8', [toolUse('toolu_agent2', 'Agent', { description: 'Write the docs', prompt: 'Document the parser.', subagent_type: 'general-purpose' })]), timestamp: now },
    { ...result('r8', 'toolu_agent2', `Async agent launched successfully.\nagentId: ${DOCS_AGENT} (internal metadata, never quote)`, { isAsync: true, status: 'async_launched', agentId: DOCS_AGENT, description: 'Write the docs' }), timestamp: now },
  ]
  writeFileSync(transcriptPath, readFileSync(transcriptPath, 'utf8') + launch.map(line).join(''))
  hub.scanTranscripts()
  agents.listWorkers(MAIN)
  contract('rest-agent-events-starting', await ok(get(`/api/chats/${MAIN}/workers/${DOCS_AGENT}/posts?most=300`)))
})

test('GET …/changes (with the git line) and …/changes/diff', async () => {
  contract('rest-changes', await ok(get(`/api/chats/${MAIN}/git-status`)))
  contract('rest-changes-diff', await ok(get(`/api/chats/${MAIN}/git-status/patch?location=parser.ts`)))
})

test('GET …/permissions: the rules in effect', async () => {
  contract('rest-permissions', await ok(get(`/api/chats/${MAIN}/rules-in-force`)))
})

test('GET /v1/history/search', async () => {
  contract('rest-history-search', await ok(get('/api/past/find?find=parser%20trims')))
})

test('POST …/prompt with hold while a question waits: held, and the session with it', async () => {
  contract('rest-prompt-held', await ok(post('/api/chats/sess-held/say', { content: 'Then commit it', sendRef: 'client-held-2', park: true })))
})

test('POST …/allow: several asks allowed at once', async () => {
  hub.upsertChat('sess-allow', { workFolder: cwd, startedIn: 'tty', heading: 'Run the checks', condition: 'busy' })
  const a = ask('sess-allow', 'Bash', { command: 'npm test' })
  const b = ask('sess-allow', 'Bash', { command: 'npm run lint' })
  contract('rest-allow', await ok(post('/api/chats/sess-allow/grant-all', { refs: [a.ref, b.ref] })))
})

test('POST …/effort on a claude agents job', async () => {
  job('sess-effort', 'eff00001', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-session-effort', await ok(post('/api/chats/sess-effort/depth', { depth: 'max' })))
})

test('GET /v1/models: each provider’s models for the pickers', async () => {
  // With a default the owner set in Claude Code's settings (the New session sheet's Default names it), put back after.
  const file = join(process.env.CLAUDE_CONFIG_DIR!, 'settings.json')
  const was = readFileSync(file, 'utf8')
  writeFileSync(file, JSON.stringify({ ...JSON.parse(was), model: 'sonnet' }))
  try {
    contract('rest-models', await ok(get('/api/llms')))
  } finally {
    writeFileSync(file, was)
  }
})

test('POST …/model on a claude agents job', async () => {
  job('sess-model', 'eff00002', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-session-model', await ok(post('/api/chats/sess-model/llm', { llm: 'sonnet' })))
})

test('POST …/model where Claude Code asks "Switch model?": refused with its words, then switched once confirmed', async () => {
  // fixtures/fake-claude-model.mjs draws the dialog as Claude Code 2.1.321 does, while model/ask is there.
  mkdirSync(join(process.env.FAKE_AGENTS_DIR!, 'model'), { recursive: true })
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'model', 'ask'), '')
  job('sess-model-ask', 'model001', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-session-model-confirm', await refused(post('/api/chats/sess-model-ask/llm', { llm: 'sonnet' }), 409))
  const yes = await ok(post('/api/chats/sess-model-ask/llm', { llm: 'sonnet', okToSwitch: true }))
  assert.equal(yes.chat.llm, 'claude-sonnet-5-5')
  assert.deepEqual(readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'model', 'answers'), 'utf8').trim().split('\n'), ['no sonnet', 'yes sonnet'])
})

test('POST …/effort where Claude Code asks "Change effort level?": refused with its words, then changed once confirmed', async () => {
  // The same stand-in draws Claude Code 2.1.321's effort dialog after /effort while model/ask is there.
  mkdirSync(join(process.env.FAKE_AGENTS_DIR!, 'model'), { recursive: true })
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'model', 'ask'), '')
  rmSync(join(process.env.FAKE_AGENTS_DIR!, 'model', 'answers'), { force: true })
  job('sess-effort-ask', 'model002', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-session-effort-confirm', await refused(post('/api/chats/sess-effort-ask/depth', { depth: 'low' }), 409))
  const yes = await ok(post('/api/chats/sess-effort-ask/depth', { depth: 'low', okToSwitch: true }))
  assert.equal(yes.depth, 'low')
  assert.deepEqual(readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'model', 'answers'), 'utf8').trim().split('\n'), ['no effort:low', 'yes effort:low'])
})

test('POST …/mode on a claude agents job', async () => {
  job('sess-mode', 'mode0001', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-session-mode', await ok(post('/api/chats/sess-mode/ask-mode', { askMode: 'plan' })))
})

test('POST …/rename on a claude agents job', async () => {
  job('sess-rename', 'eff00003', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-session-rename', await ok(post('/api/chats/sess-rename/retitle', { handle: 'Parser fix' })))
})

test('POST …/retitle while an approval waits: taken as pending, and the session carries the name it waits to take', async () => {
  job('sess-rename-later', 'eff00004', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  void hub.requestPermit({ chatRef: 'sess-rename-later', category: 'call', function: 'Bash', gist: 'Bash: ls', toolArgs: { command: 'ls' }, cause: null, canRemember: false, inquiries: null, proposal: null }, 'toolu_rename', undefined, 'deny')
  contract('rest-session-rename-pending', await ok(post('/api/chats/sess-rename-later/retitle', { handle: 'Parser fix, later' })))
  // Only this fixture's: the rename, the ask and the job go, so the later fixtures' projects are as they were.
  forgetRename('sess-rename-later')
  hub.settleChatPermits('sess-rename-later')
  listed.splice(listed.findIndex((j) => j.id === 'eff00004'), 1)
  hub.applyAgentList([...listed])
  hub.forgetSession('sess-rename-later')
})

test('POST and GET …/btw: a side question, asked, then answered', async () => {
  job('sess-btw', 'btw00001', 'busy', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-btw-ask', await ok(post('/api/chats/sess-btw/aside', { inquiry: 'Why does the parser wrap around?' })))
  let a: any = null
  for (const t0 = Date.now(); Date.now() - t0 < 6000; await new Promise((r) => setTimeout(r, 150))) {
    a = await ok(get('/api/chats/sess-btw/aside'))
    if (a.aside?.condition !== 'thinking_it_over') break
  }
  contract('rest-btw', a)
})

test('POST …/stop, …/respawn and /v1/jobs/respawn', async () => {
  job('sess-stop', 'stop0001', 'busy', { name: 'Mine' })
  job('sess-respawn', 'resp0001', 'idle', { name: 'Mine', version: '2.1.312' })
  job('sess-all', 'all00001', 'idle', { name: 'Mine', version: '2.1.300' })
  hub.scanRegistry()
  contract('rest-session-stop', await ok(post('/api/chats/sess-stop/end')))
  contract('rest-session-respawn', await ok(post('/api/chats/sess-respawn/relaunch')))
  contract('rest-jobs-respawn', await ok(post('/api/background-jobs/relaunch', { refs: ['sess-all'] })))
})

test('{t:"session"} for a terminal Hypernova doesn’t hold, and DELETE …, which leaves that terminal open', async () => {
  // The test's own stand-in for that claude: the route leaves it running.
  const p = spawn('sleep', ['60'], { stdio: 'ignore' })
  procs.push(p)
  const entry = join(registry, `${p.pid}.json`)
  writeFileSync(entry, JSON.stringify({ pid: p.pid, sessionId: 'sess-elsewhere', cwd, kind: 'interactive', status: 'idle', startedAt: Date.now() - 60_000, updatedAt: Date.now() }))
  hub.scanRegistry()
  contract('ws-session-elsewhere', heard('chat.changed', (m) => m.chat.ref === 'sess-elsewhere'))
  contract('rest-session-remove-elsewhere', await ok(call('DELETE', '/api/chats/sess-elsewhere')))
  assert.equal(p.exitCode, null)
  assert.equal(p.signalCode, null)
  rmSync(entry)
})

test('POST /v1/pair', async () => {
  const { code } = await startPairing(true)
  contract('rest-pair', await ok(call('POST', '/api/link-phone', { passcode: code, phoneName: 'Pixel', llm: 'Google Pixel 9', appRelease: '0.42.0', appCopyRef: 'install-0123456789abcdef' }, null)))
})

// ── Settings, the account and Statistics ─────────────────────────────────
// Before the sessions' section: rest-stats counts the transcripts up to here, and these leave the
// account signed in and no providers behind, which the sections after them expect too.
/** [v] with each of [ids] (a provider's random id, say) written as its name, so both suites can name it. */
function named(v: unknown, ids: Record<string, string>): any {
  let text = JSON.stringify(v)
  for (const [id, name] of Object.entries(ids)) text = text.split(id).join(name)
  return JSON.parse(text)
}

test('the providers: saved and checked, checked without saving, a balance, an edit that drops the key, the list, deleted, a refusal', async () => {
  const { swapCheckFetch: useCheckFetch } = await import('../src/providers-check.ts')
  const balance = await import('../src/balance.ts')
  // The providers' own servers, answered here: nothing leaves this machine.
  const answer = (status: number, body: unknown) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } }))
  useCheckFetch((url) => (url.pathname.endsWith('/v1/models') ? answer(200, { data: [{ id: 'gateway-large' }, { id: 'gateway-small' }] }) : answer(404, {})))
  balance.swapFetch(() => answer(200, { data: { label: 'never kept', limit: 10, limit_remaining: 4.2, usage_daily: 0.31, free_model_daily_requests: { used: 13, limit: 50, remaining: 37 } } }))
  try {
    const gw = await ok(post('/api/backends', { handle: 'Gateway', category: 'self_hosted', endpoint: 'https://gateway.example.com/v1', secretKey: 'gw-key-0123', llms: { main: 'gateway-large', haiku: 'gateway-small' } }))
    const or = await ok(post('/api/backends', { handle: 'OpenRouter', category: 'openrouter', secretKey: 'sk-or-0123', llms: { main: 'anthropic/claude-sonnet-5' } }))
    const ids = { [gw.backend.ref]: 'prov-gateway', [or.backend.ref]: 'prov-openrouter' }
    contract('rest-provider-save', named(gw, ids))
    contract('rest-provider-save-balance', named(or, ids))
    contract('rest-provider-check', await ok(post('/api/backends/try', { category: 'self_hosted', endpoint: 'https://gateway.example.com', secretKey: 'gw-key-0123' })))
    contract('rest-provider-balance', named(await ok(post(`/api/backends/${or.backend.ref}/try`)), ids))
    // Moved to another host without a new key: the key stays behind.
    contract('rest-provider-edit', named(await ok(call('PUT', `/api/backends/${gw.backend.ref}`, { handle: 'Gateway', category: 'self_hosted', endpoint: 'https://other.example.com', llms: { main: 'gateway-large' } })), ids))
    contract('rest-providers', named(await ok(get('/api/backends')), ids))
    contract('rest-provider-delete', await ok(call('DELETE', `/api/backends/${gw.backend.ref}`)))
    await ok(call('DELETE', `/api/backends/${or.backend.ref}`))
    // A refusal names its field's code (the editor puts it under that field).
    const refused = await post('/api/backends', { handle: 'Plain', category: 'self_hosted', endpoint: 'http://gateway.example.com', secretKey: 'k' })
    assert.equal(refused.status, 400)
    contract('rest-provider-refused', refused.json)
    // The store's own codes reach a phone in the wire's names (batch wire-last): a key with a newline, a custom one with no address.
    const badKey = await post('/api/backends', { handle: 'Keyed', category: 'self_hosted', endpoint: 'https://gateway.example.com', secretKey: 'gw-key\n0123', llms: { main: 'gateway-large' } })
    assert.deepEqual([badKey.status, badKey.json.refusal.cause], [400, 'key_shape_wrong'])
    const noAddress = await post('/api/backends', { handle: 'Nowhere', category: 'self_hosted', secretKey: 'gw-key-0123', llms: { main: 'gateway-large' } })
    assert.deepEqual([noAddress.status, noAddress.json.refusal.cause], [400, 'endpoint_missing'])
    // The check route cleans the address and the key with the store's rules too, and answers in the wire's codes.
    const tryKey = await post('/api/backends/try', { category: 'self_hosted', endpoint: 'https://gateway.example.com', secretKey: 'gw-key\n0123' })
    assert.deepEqual([tryKey.status, tryKey.json.refusal.cause], [400, 'key_shape_wrong'])
    const tryPlain = await post('/api/backends/try', { category: 'self_hosted', endpoint: 'http://gateway.example.com', secretKey: 'gw-key-0123' })
    assert.deepEqual([tryPlain.status, tryPlain.json.refusal.cause], [400, 'address_not_safe'])
  } finally {
    useCheckFetch((u, i) => fetch(u, i))
    balance.swapFetch((u, i) => fetch(u, i))
  }
})

// Signed out from here on (fake-claude.sh has no sign-in yet), so the usage refresh below needs no
// look at /usage (there's nothing to read while signed out) and answers with the usage at once.
test('POST /v1/account/check, then GET /v1/usage and POST /v1/usage/refresh', async () => {
  const checked = await ok(post('/api/identity/verify'))
  assert.equal(checked.identity.condition, 'signed_out')
  contract('rest-account-check', checked)
  contract('rest-usage', await ok(get('/api/allowance')))
  contract('rest-usage-refresh', await ok(post('/api/allowance/recheck')))
})

test('signing in from the phone: started, its page, cancelled, started again, its code, then a code with none running', async () => {
  const waiting = (not?: string) => heard('identity.changed', (m) => m.identity.signinFlow?.condition === 'code_awaited' && !!m.identity.signinFlow.link && m.identity.signinFlow.link !== not)
  contract('rest-account-login', await ok(post('/api/identity/signin', { place: 'handset' })))
  await until('the sign-in page', () => !!waiting())
  const first = waiting()
  contract('ws-account-sign-in', first)
  contract('rest-account-login-cancel', await ok(call('DELETE', '/api/identity/signin')))
  await ok(post('/api/identity/signin', { place: 'handset' }))
  await until('a new sign-in page', () => !!waiting(first.identity.signinFlow.link))
  const state = new URL(waiting(first.identity.signinFlow.link).identity.signinFlow.link).searchParams.get('state')
  contract('rest-account-login-code', await ok(post('/api/identity/signin/passcode', { passcode: `AuthCode0123456789#${state}` })))
  // Signed in: the sign-in is over and the plan known (the limit the account was on before comes back with it).
  await until('signed in', () => { const a = getAccount() as any; return a.signinFlow === null && a.condition !== 'signed_out' && a.tier === 'max' })
  // The check after it read when the stored sign-in ends (loginExpiresAt, from the fake's `auth status --json`).
  await until('the sign-in’s end', () => !!heard('identity.changed', (m) => typeof m.identity.accessLapseTime === 'number'))
  contract('ws-account-signed-in', heard('identity.changed', (m) => typeof m.identity.accessLapseTime === 'number'))
  // A code with no sign-in running.
  const noLogin = await post('/api/identity/signin/passcode', { passcode: 'AuthCode#state' })
  assert.equal(noLogin.status, 409)
  contract('rest-account-login-code-refused', noLogin.json)
})

test('GET /v2/activity: a week of the transcripts above, one period refused, and older days', async () => {
  const stable = (s: any): any => {
    // The days as dates counted back from the normalised day (2027-01-15), so a fixture keeps its shape whatever today is.
    const today = s.trailing30.at(-1).date as string
    const back = (d: string) => Math.round((Date.parse(today) - Date.parse(d)) / 86_400_000)
    const date = (d: string) => new Date(Date.UTC(2027, 0, 15 - back(d))).toISOString().slice(0, 10)
    for (const d of s.trailing30) d.date = date(d.date)
    if (s.peakDay) s.peakDay.date = date(s.peakDay.date)
    if (s.firstWorkDay) s.firstWorkDay = date(s.firstWorkDay)
    if (s.earlierVersions) s.earlierVersions.firstCountedDay = date(s.earlierVersions.firstCountedDay)
    for (const k of ['periodStart', 'periodEnd', 'computedTime', 'localCountsSince']) if (typeof s[k] === 'number') s[k] = T
    // How long the work took runs up to now (a turn still open): any time worked is ten minutes here.
    const minutes = (x: any): void => {
      if (Array.isArray(x)) return x.forEach(minutes)
      if (!x || typeof x !== 'object') return
      for (const [k, v] of Object.entries(x)) {
        if ((k === 'timeSpent' || k.endsWith('TimeSpent') || k.endsWith('Ms')) && typeof v === 'number' && v > 0) x[k] = 600_000
        else minutes(v)
      }
    }
    minutes(s)
    // Tools with the same count come in the order the files were read: by name here.
    s.toolRuns.leaders.sort((a: any, b: any) => Number(a.function === 'Other') - Number(b.function === 'Other') || b.tally - a.tally || a.function.localeCompare(b.function))
    return s
  }
  contract('rest-activity', stable(await ok(get('/api/stats?span=last7'))))
  assert.equal((await ok(get('/api/stats'))).span, 'last7', 'no period is a week')
  const bad = await get('/api/stats?span=fortnight')
  assert.equal(bad.status, 400)
  contract('rest-activity-bad-period', bad.json)
  // Older days from Claude Code's own summary: a scratch file, long before the transcripts above.
  const cache = join(process.env.CLAUDE_CONFIG_DIR!, 'stats-cache.json')
  writeFileSync(cache, JSON.stringify({
    version: 5, dailyModelTokensVersion: 5,
    dailyActivity: [{ date: '2020-03-01', sessionCount: 3, toolCallCount: 5, messageCount: 40 }],
    dailyModelTokens: [{ date: '2020-03-01', tokensByModel: { 'a-model': 7 } }],
  }))
  try {
    const all = stable(await ok(get('/api/stats?span=lifetime')))
    assert.deepEqual([all.earlierVersions.chats, all.earlierVersions.toolRuns], [3, 5])
    contract('rest-activity-older', all)
  } finally {
    rmSync(cache)
  }
})

test('the /v2/deferred routes: a waiting message, every action, the refusals and what clients hear', async () => {
  /** The next time a message could go isn't the same from run to run. */
  const timed = (v: unknown): unknown => JSON.parse(JSON.stringify(v, (k, x) => (k === 'dueTime' && typeof x === 'number' ? T : x)))
  const later = Date.now() + 3600_000
  const added = (await ok(post('/api/later', { chatRef: MAIN, content: 'Now run the tests.', schedule: { category: 'once', moment: later } }))).planned
  contract('rest-deferred-added', timed({ planned: added }))
  const repeat = (await ok(post('/api/later', { chatRef: MAIN, content: 'Morning check.', schedule: { category: 'weekly', weekPattern: [1, 2, 3, 4, 5], clock: '09:00' } }))).planned
  contract('rest-deferred', timed(await ok(get(`/api/later?chat=${MAIN}`))))
  assert.equal((await ok(get('/api/later?chat=nobody'))).scheduled.length, 0)
  assert.equal((await ok(get('/api/later'))).scheduled.length, 2, 'no session: all of them')
  const edited = await ok(call('PUT', `/api/later/${added.ref}`, { content: 'Run the whole suite.', schedule: { category: 'once', moment: later + 60_000 } }))
  contract('rest-deferred-edited', timed(edited))
  assert.equal(edited.planned.content, 'Run the whole suite.')
  contract('ws-deferred', timed(heard('later.changed', (m) => m.scheduled.length === 2 && m.scheduled[0].content === 'Run the whole suite.')))
  // Not started here, so nothing goes: send-now moves its condition to now, and copies a repeating one.
  const copy = (await ok(post(`/api/later/${repeat.ref}/deliver-now`, {}))).planned
  assert.equal(copy.schedule.category, 'once')
  assert.equal(copy.content, 'Morning check.')
  assert.notEqual(copy.ref, repeat.ref)
  assert.equal(((await ok(get('/api/later'))).scheduled as { ref: string; progress: string }[]).find((i) => i.ref === repeat.ref)!.progress, 'queued_up', 'its schedule stays')
  const now = (await ok(post(`/api/later/${added.ref}/deliver-now`, {}))).planned
  assert.equal(now.progress, 'due')
  contract('rest-deferred-send-now', timed({ planned: now }))
  contract('rest-deferred-retry', timed(await ok(post(`/api/later/${added.ref}/again`, {}))))
  contract('rest-deferred-paused', await ok(post('/api/later/hold-all', { onHold: true })))
  assert.equal((await ok(get('/api/later'))).onHold, true)
  await ok(post('/api/later/hold-all', { onHold: false }))
  const noText = await post('/api/later', { chatRef: MAIN, content: '   ', schedule: { category: 'resting' } })
  assert.equal(noText.status, 400)
  contract('rest-deferred-bad-text', noText.json)
  const missing = await post('/api/later/nope/again', {})
  assert.equal(missing.status, 404)
  contract('rest-deferred-not-found', missing.json)
  assert.equal((await post('/api/later', { content: 'x', schedule: { category: 'resting' } })).status, 400)
  assert.equal((await post('/api/later/hold-all', { onHold: 'yes' })).status, 400)
  for (const id of [added.ref, repeat.ref, copy.ref]) await ok(call('DELETE', `/api/later/${id}`))
  assert.equal((await call('DELETE', '/api/later/nope')).status, 404)
  assert.equal((await ok(get('/api/later'))).scheduled.length, 0)
})

test('the /v2/deferred routes for a new session: in every view, listed with everything, and the refusals', async () => {
  const timed = (v: unknown): unknown => JSON.parse(JSON.stringify(v, (k, x) => (k === 'dueTime' && typeof x === 'number' ? T : x)))
  const later = Date.now() + 3600_000
  const folder = join(scratch, 'later-folder')
  mkdirSync(folder, { recursive: true })
  const ns = { directory: folder, engine: 'claude', askMode: 'plan', heading: 'Weekly report' }
  const added = await ok(post('/api/later', { startChat: ns, content: 'Write the report.', schedule: { category: 'weekly', weekPattern: [1, 2, 3, 4, 5], clock: '09:00' } }))
  contract('rest-deferred-new-session', timed(added))
  const id = added.planned.ref
  assert.equal(added.planned.chatRef, null)
  assert.deepEqual(added.planned.startChat, ns)
  assert.equal(added.planned.lastChatRef, null)
  const listed = (await ok(get('/api/later'))).scheduled as { ref: string }[]
  assert.ok(listed.some((i) => i.ref === id), 'no session: new-session items too')
  assert.equal((await ok(get(`/api/later?chat=${MAIN}`))).scheduled.length, 0, 'a session’s own list leaves them out')
  // PUT may change it; `heard` waits for the store's change to reach the feed.
  const changed = (await ok(call('PUT', `/api/later/${id}`, { startChat: { ...ns, askMode: null, heading: null } }))).planned
  assert.equal(changed.startChat.askMode, null)
  contract('ws-deferred-new-session', timed(heard('later.changed', (m) => m.scheduled.some((i: { ref: string; startChat: { askMode: unknown } | null }) => i.ref === id && i.startChat?.askMode === null))))
  const refusal = (r: { status: number; json: any }) => [r.status, r.json.refusal.cause]
  const when = { category: 'once', moment: later }
  const missing = join(scratch, 'no-such-folder')
  const bypassBody = (extra: Record<string, unknown> = {}) => ({ startChat: { directory: folder, engine: 'claude', askMode: 'bypassPermissions', heading: null }, content: 'Go.', schedule: when, ...extra })
  const refused = await post('/api/later', bypassBody())
  contract('rest-deferred-bypass-refused', refused.json)
  assert.deepEqual(refusal(refused), [403, 'confirm_run'], 'Bypass needs its confirmation')
  assert.deepEqual(refusal(await call('PUT', `/api/later/${id}`, { startChat: { ...ns, askMode: 'bypassPermissions' } })), [403, 'confirm_run'], 'changing it to Bypass needs it too')
  assert.equal((await ok(get('/api/later'))).scheduled.find((i: { ref: string }) => i.ref === id).startChat.askMode, null, 'nothing changed')
  const confirmed = await ok(post('/api/later', bypassBody({ confirmRun: true })))
  assert.equal(confirmed.planned.startChat.askMode, 'bypassPermissions', 'with it, the owner chose this')
  await ok(call('DELETE', `/api/later/${confirmed.planned.ref}`))
  assert.deepEqual(refusal(await post('/api/later', { startChat: { ...ns, askMode: 'dontAsk' }, content: 'Go.', schedule: when })), [400, 'ask_mode_wrong'])
  assert.deepEqual(refusal(await post('/api/later', { startChat: { ...ns, engine: 'codex', askMode: 'danger-full-access' }, content: 'Go.', schedule: when })), [400, 'ask_mode_wrong'], 'Codex’s two modes only')
  assert.deepEqual(refusal(await post('/api/later', { startChat: { ...ns, directory: missing }, content: 'Go.', schedule: when })), [400, 'workspace_missing'], 'a folder New session would refuse')
  assert.deepEqual(refusal(await post('/api/later', { startChat: { ...ns, directory: 'relative/path' }, content: 'Go.', schedule: when })), [400, 'workspace_missing'])
  assert.deepEqual(refusal(await post('/api/later', { chatRef: MAIN, startChat: ns, content: 'Go.', schedule: when })), [400, 'destination_wrong'], 'one target, not two')
  assert.deepEqual(refusal(await post('/api/later', { startChat: ns, content: 'Go.', schedule: { category: 'resting' } })), [400, 'bad_when'], 'nothing to wait on')
  assert.deepEqual(refusal(await post('/api/later', { startChat: ns, content: '  ', schedule: when })), [400, 'words_wrong'])
  await ok(call('DELETE', `/api/later/${id}`))
})

test('a waiting message that can’t go: {t:"note"} says so, with none of its words', async () => {
  const { deferred } = await import('../src/deferred-link.ts')
  const said = () => feed.filter((m) => m.topic === 'notice.raised')
  const before = said().length
  const item = deferred().add({ sessionId: 'contract-note-gone', text: 'Never on the wire.', when: { kind: 'idle' } })
  deferred().sessionChanged('contract-note-gone')
  for (let i = 0; i < 100 && said().length === before; i++) await new Promise((r) => setTimeout(r, 20))
  const heardNote = said().at(-1)
  assert.ok(heardNote && !JSON.stringify(heardNote).includes('Never on the wire'))
  contract('ws-note', { ...heardNote, notice: { ...heardNote.notice, ref: 'no_0000000001' } })
  deferred().cancel(item.id)
})

test('the /v2/deferred routes with files: never a mention to a client, kept through an edit, removed, and the refusals', async () => {
  const timed = (v: unknown): unknown => JSON.parse(JSON.stringify(v, (k, x) => (k === 'dueTime' && typeof x === 'number' ? T : x)))
  const paths = (item: { documents: { location: string }[] }) => item.documents.map((f) => f.location)
  const when = { category: 'once', moment: Date.now() + 3600_000 }
  const one = (await ok(upload('shot.png', Buffer.from('a picture')))).upload.location as string
  const two = (await ok(upload('notes.txt', Buffer.from('some notes')))).upload.location as string
  const added = await ok(post('/api/later', { chatRef: MAIN, content: 'Read these.', uploads: [one, two], schedule: when }))
  contract('rest-deferred-files', timed(added))
  assert.equal(added.planned.content, 'Read these.')
  assert.deepEqual(paths(added.planned), [one, two])
  const id = added.planned.ref as string
  // No words, only a file: its item has blank text, and comes back with the files.
  const alone = await ok(post('/api/later', { chatRef: MAIN, content: '   ', uploads: [one], schedule: when }))
  contract('rest-deferred-files-only', timed(alone))
  assert.equal(alone.planned.content, '')
  assert.deepEqual(paths(alone.planned), [one])
  const listed = await ok(get(`/api/later?chat=${MAIN}`))
  assert.ok(!JSON.stringify(listed).includes('@"'), 'no mention in the list')
  assert.ok(!JSON.stringify(added).includes('@"') && !JSON.stringify(alone).includes('@"'), 'none in the answers')
  contract('ws-deferred-files', timed(heard('later.changed', (m) => m.scheduled.some((i: { ref: string }) => i.ref === alone.planned.ref))))
  // Words edited: the files stay.
  const reworded = (await ok(call('PUT', `/api/later/${id}`, { content: 'Read only these.' }))).planned
  assert.equal(reworded.content, 'Read only these.')
  assert.deepEqual(paths(reworded), [one, two])
  // A file removed: the words stay and a list without it is what's kept.
  const removed = await ok(call('PUT', `/api/later/${id}`, { uploads: [two] }))
  contract('rest-deferred-file-removed', timed(removed))
  assert.equal(removed.planned.content, 'Read only these.')
  assert.deepEqual(paths(removed.planned), [two])
  assert.deepEqual(paths((await ok(get('/api/later'))).scheduled.find((i: { ref: string }) => i.ref === id)), [two], 'read back')
  // A file on the message that has gone since doesn't stop the others being removed: it isn't checked again, but a new path is.
  const gone = join(process.env.HYPERNOVA_SUPPORT!, 'attachments', 'ffffffffffff', 'gone.txt')
  const old = (await ok(upload('old.txt', Buffer.from('old')))).upload.location as string
  await ok(call('PUT', `/api/later/${alone.planned.ref}`, { uploads: [one, old] }))
  rmSync(dirname(old), { recursive: true })
  assert.deepEqual(paths((await ok(call('PUT', `/api/later/${alone.planned.ref}`, { uploads: [old] }))).planned), [old], 'the other one removed')
  assert.equal((await call('PUT', `/api/later/${alone.planned.ref}`, { uploads: [gone] })).status, 410)
  await ok(call('PUT', `/api/later/${alone.planned.ref}`, { uploads: [one] }))
  // Removing every file from a message of no words: refused, so it's never empty.
  const nothing = await call('PUT', `/api/later/${alone.planned.ref}`, { uploads: [] })
  assert.equal(nothing.status, 400)
  assert.equal(nothing.json.refusal.cause, 'words_wrong')
  assert.deepEqual(paths((await ok(get('/api/later'))).scheduled.find((i: { ref: string }) => i.ref === alone.planned.ref)), [one], 'kept')
  // Removing the words from a message with files: allowed, the text goes blank.
  assert.equal((await ok(call('PUT', `/api/later/${id}`, { content: '' }))).planned.content, '')
  // The same refusals as the prompt route's.
  assert.equal((await post('/api/later', { chatRef: MAIN, content: '  ', schedule: when })).status, 400, 'no text and no files')
  const goneNew = await post('/api/later', { chatRef: MAIN, content: 'x', uploads: [gone], schedule: when })
  assert.equal(goneNew.status, 410)
  assert.equal(goneNew.json.refusal.cause, 'upload_missing')
  assert.equal((await post('/api/later', { chatRef: MAIN, content: 'x', uploads: Array(11).fill(one), schedule: when })).json.refusal.cause, 'upload_list_wrong')
  assert.equal((await post('/api/later', { chatRef: MAIN, content: 'x', uploads: 'no', schedule: when })).json.refusal.cause, 'upload_list_wrong')
  // Send-now and retry answer with the files as well.
  const now = await ok(post(`/api/later/${alone.planned.ref}/deliver-now`, {}))
  assert.equal(now.planned.content, '')
  assert.deepEqual(paths(now.planned), [one])
  for (const i of [id, alone.planned.ref]) await ok(call('DELETE', `/api/later/${i}`))
  assert.equal((await ok(get('/api/later'))).scheduled.length, 0)
})

test('GET /v1/qa: the testing checklist’s page', async () => {
  const r = await ok(get('/v1/qa'))
  assert.match(r.url, /^http:\/\/127\.0\.0\.1:\d+\/qa\?k=[0-9a-f]{32}$/)
  contract('rest-qa', { url: r.url.replace(/:\d+\//, ':47321/').replace(/k=[0-9a-f]{32}/, 'k=qa-key') })
})

// ── Sessions: starting one, its chat, its terminal ──
/** A refusal as the phone reads it: the status with the daemon's `{refusal}`. */
async function refused(p: Promise<{ status: number; json: any }>, status: number): Promise<any> {
  const r = await p
  assert.equal(r.status, status, JSON.stringify(r.json))
  return { status: r.status, ...r.json }
}
/** POST /v1/attachments?name=[name] with [bytes] as the body, as the app streams a picked file. */
function upload(name: string, bytes: Buffer): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const req = request(
      { host: '127.0.0.1', port: API, method: 'POST', path: `/api/uploads?handle=${encodeURIComponent(name)}`, headers: { host: `127.0.0.1:${API}`, authorization: `Bearer ${TOKEN}`, protocol: '2', 'content-type': 'text/plain', 'content-length': bytes.length } },
      (res) => {
        let s = ''
        res.setEncoding('utf8')
        res.on('data', (c) => (s += c))
        res.on('end', () => resolve({ status: res.statusCode ?? 0, json: s ? JSON.parse(s) : null }))
      },
    )
    req.on('error', reject)
    req.end(bytes)
  })
}
const typed = (job: string) => (existsSync(join(process.env.FAKE_AGENTS_DIR!, `typed-${job}`)) ? readFileSync(join(process.env.FAKE_AGENTS_DIR!, `typed-${job}`), 'utf8') : '')
const until = async (what: string, f: () => boolean, ms = 15_000) => {
  for (const t0 = Date.now(); !f(); await new Promise((r) => setTimeout(r, 50))) if (Date.now() - t0 > ms) assert.fail(`timed out waiting for ${what}`)
}

test('POST /v1/sessions: a new session in claude agents with the sheet’s choices, a new project folder, and a refusal', async () => {
  // Hypernova's hooks in the (scratch) Claude Code settings: sessions start in shared terminals, so in claude agents.
  installIntegration()
  // As LiveHub.start sends it (the prompt trimmed, no providerId for the subscription).
  const body = { prompt: 'Tidy the README', workspacePath: cwd, askMode: 'acceptEdits', llm: 'sonnet', depth: 'high' }
  contract('rest-sessions-start', await ok(post('/api/chats', body)))
  const args = readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'bg-args-1'), 'utf8').trim()
  assert.equal(args, '--bg --model sonnet --permission-mode acceptEdits --effort high -- Tidy the README')
  // A new project: its folder made under the projects folder (a git repository), the session in it.
  const made = await ok(post('/api/chats', { prompt: 'Sketch the app', createWorkspace: { handle: 'sketchpad', isRepo: true }, askMode: 'default' }))
  assert.equal(made.chat.workFolder, join(PROJECTS, 'sketchpad'))
  assert.ok(existsSync(join(PROJECTS, 'sketchpad', '.git')))
  // The refusals the sheet says in the daemon's words.
  contract('rest-sessions-bad-project', await refused(post('/api/chats', { prompt: 'Fix it', workspacePath: join(PROJECTS, 'gone'), askMode: 'default' }), 400))
  assert.equal((await refused(post('/api/chats', { prompt: ' ', workspacePath: cwd }), 400)).refusal.cause, 'words_missing')
  assert.equal((await refused(post('/api/chats', { prompt: 'Fix it' }), 400)).refusal.cause, 'workspace_not_given')
  assert.equal((await refused(post('/api/chats', { prompt: 'Fix it', workspacePath: cwd, engine: 'gpt' }), 400)).refusal.cause, 'unknown_engine')
  assert.equal((await refused(post('/api/chats', { prompt: 'Fix it', workspacePath: cwd, depth: 'huge' }), 400)).refusal.cause, 'depth_unknown')
  // A folder Claude Code hasn't trusted: its question, for the client to ask; Yes without the confirm is refused.
  // Outside the projects folder, so no list of folders the other fixtures hold names it.
  const untrusted = join(scratch, 'untrusted-notes')
  mkdirSync(untrusted, { recursive: true })
  contract('rest-sessions-untrusted', await refused(post('/api/chats', { prompt: 'Fix it', workspacePath: untrusted, askMode: 'default' }), 409))
  contract('rest-sessions-trust-unconfirmed', await refused(post('/api/chats', { prompt: 'Fix it', workspacePath: untrusted, askMode: 'default', trustWorkspace: untrusted }), 403))
  rmSync(untrusted, { recursive: true, force: true })
})

test('GET and POST /v1/projects, GET /v1/folders', async () => {
  const p = await ok(get('/api/workspaces'))
  p.workspaces.sort((a: { location: string }, b: { location: string }) => a.location.localeCompare(b.location))
  contract('rest-projects', p)
  contract('rest-project-new', await ok(post('/api/workspaces', { handle: 'notebook', isRepo: true })))
  assert.ok(existsSync(join(PROJECTS, 'notebook', '.git')))
  contract('rest-folders', await ok(get(`/api/directories?location=${encodeURIComponent('~/Projects')}`)))
})

let attached: string
test('POST /v1/attachments, then a prompt (without hold) that carries it, and one whose file is gone', async () => {
  const a = await ok(upload('notes "draft".txt', Buffer.from('Trim before splitting.\n')))
  contract('rest-attachment', a)
  attached = a.upload.location
  assert.equal(readFileSync(attached, 'utf8'), 'Trim before splitting.\n')
  job('sess-prompt', 'prm00001', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-prompt', await ok(post('/api/chats/sess-prompt/say', { content: 'Read my notes', sendRef: 'client-plain-1', uploads: [attached] })))
  await until('the prompt typed', () => typed('prm00001').includes('Read my notes'))
  assert.ok(typed('prm00001').startsWith(`@"${attached}" `), typed('prm00001'))
  contract('rest-prompt-attachment-gone', asServer(await refused(post('/api/chats/sess-prompt/say', { content: 'Again', uploads: [join(process.env.HYPERNOVA_SUPPORT!, 'attachments', 'ffffffffffff', 'gone.txt')] }), 410)))
})

/** POST /v1/client-logs with [text] as the body, as a client sends its debug log. */
function sendClientLog(text: string): Promise<{ status: number; json: any }> {
  const bytes = Buffer.from(text)
  return new Promise((resolve, reject) => {
    const req = request(
      { host: '127.0.0.1', port: API, method: 'POST', path: '/api/phone-logs', headers: { host: `127.0.0.1:${API}`, authorization: `Bearer ${TOKEN}`, protocol: '2', 'content-type': 'text/plain; charset=utf-8', 'content-length': bytes.length } },
      (res) => {
        let s = ''
        res.setEncoding('utf8')
        res.on('data', (c) => (s += c))
        res.on('end', () => resolve({ status: res.statusCode ?? 0, json: s ? JSON.parse(s) : null }))
      },
    )
    req.on('error', reject)
    req.end(bytes)
  })
}

test('POST /v1/client-logs: where it was kept, and the refusal past the rate limit', async () => {
  const { RATE_MAX, resetClientLogSlots } = await import('../src/client-logs.ts')
  resetClientLogSlots()
  contract('rest-client-log', await ok(sendClientLog('2026-11-02 10:00:00.000 I app  started\n')))
  for (let i = 1; i < RATE_MAX; i++) await ok(sendClientLog('again\n'))
  const r = await refused(sendClientLog('once more\n'), 429)
  r.refusal.waitSeconds = 3600
  contract('rest-client-log-too-many', r)
  resetClientLogSlots()
})

test('PUT and DELETE …/held/{id}: a held prompt’s new words, then taken back', async () => {
  const s = (await ok(get('/api/overview'))).chats.find((x: { ref: string }) => x.ref === 'sess-held')
  const [first, second] = s.parked
  // Opened to change it: nothing sends it until the owner has finished. Saving ends that.
  const opened = await ok(call('PUT', `/api/chats/sess-held/parked/${second.ref}`, { openForChange: true }))
  assert.equal(opened.chat.parked[1].openForChange, true)
  contract('rest-held-editing', opened)
  contract('rest-held-edit', await ok(call('PUT', `/api/chats/sess-held/parked/${second.ref}`, { content: 'Then commit it, with a message' })))
  contract('rest-held-remove', await ok(call('DELETE', `/api/chats/sess-held/parked/${first.ref}`)))
  assert.equal((await refused(call('DELETE', `/api/chats/sess-held/parked/${first.ref}`), 404)).refusal.cause, 'parked_missing')
})

test('POST /v1/approvals/{id}: answered, and answered again', async () => {
  hub.upsertChat('sess-answer', { workFolder: cwd, startedIn: 'tty', heading: 'Run the checks', condition: 'your_turn' })
  const a = ask('sess-answer', 'Bash', { command: 'npm run lint' })
  contract('rest-approval-answer', await ok(post(`/api/permits/${a.ref}`, { verdict: 'refuse', sentence: 'Not now' })))
  contract('rest-approval-already', await refused(post(`/api/permits/${a.ref}`, { verdict: 'grant' }), 409))
})

test('POST …/terminal and …/interrupt on a claude agents job: the ticket, then Esc in its terminal', async () => {
  job('sess-term', 'esc00001', 'busy', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-session-terminal', await ok(post('/api/chats/sess-term/tty')))
  contract('rest-session-interrupt', await ok(post('/api/chats/sess-term/halt')))
  const keys = () => (existsSync(join(process.env.FAKE_AGENTS_DIR!, 'keys-esc00001')) ? readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'keys-esc00001'), 'utf8') : '')
  await until('Esc pressed', () => /\b1b\b/.test(keys()))
  // A session with no shared terminal has no ticket to give.
  assert.equal((await refused(post('/api/chats/sess-plan/tty'), 409)).refusal.cause, 'tty_missing')
})

test('POST …/continue on a claude agents job: “I’m back” typed in', async () => {
  job('sess-back', 'bck00001', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-session-continue', await ok(post('/api/chats/sess-back/proceed', {})))
  await until('the continue typed', () => typed('bck00001').includes("I'm back. Please continue where you left off."))
})

test('DELETE …/{id}, POST …/resume: off Home into History, and back', async () => {
  const id = 'sess-history'
  hub.upsertChat(id, { workFolder: cwd, startedIn: 'tty', condition: 'resting', heading: 'Parked for now', madeTime: 1800000000000, recentTime: 1800000000000 })
  contract('rest-session-remove', await ok(call('DELETE', `/api/chats/${id}`)))
  assert.equal(hub.getChat(id)?.condition, 'over')
  assert.ok((await ok(get('/api/overview'))).chats.some((s: { ref: string }) => s.ref === id), 'still listed, for History')
  contract('rest-session-resume', await ok(post(`/api/chats/${id}/pick-up`, {})))
  assert.notEqual(hub.getChat(id)?.condition, 'over')
  assert.equal((await refused(post('/api/chats/no-such/pick-up', {}), 404)).refusal.cause, 'chat_missing')
})

test('GET …/usage and …/todos: the chat’s strip and its to-do list', async () => {
  contract('rest-session-usage', await ok(get(`/api/chats/${MAIN}/spend`)))
  contract('rest-session-todos', await ok(get(`/api/chats/${MAIN}/checklist`)))
})

test('POST …/rewind: the conversation goes on from before a message, in a new session', async () => {
  const id = 'c0ffee00-0000-4000-8000-0000000000aa'
  const path = hub.transcriptFile(cwd, id)
  const e = (uuid: string, parentUuid: string | null, type: 'user' | 'assistant', content: string) => ({
    type, uuid, parentUuid, isSidechain: false, timestamp: at(), sessionId: id, cwd, userType: 'external', version: '2.1.314',
    message: type === 'user' ? { role: 'user', content } : { id: `m-${uuid}`, role: 'assistant', model: 'claude-opus-5-5', type: 'message', content: [{ type: 'text', text: content }] },
  })
  writeFileSync(path, [
    e('11111111-0000-4000-8000-000000000001', null, 'user', 'Sketch the lexer'),
    e('11111111-0000-4000-8000-000000000002', '11111111-0000-4000-8000-000000000001', 'assistant', 'Here is a sketch.'),
    e('11111111-0000-4000-8000-000000000003', '11111111-0000-4000-8000-000000000002', 'user', 'Now make it faster'),
    e('11111111-0000-4000-8000-000000000004', '11111111-0000-4000-8000-000000000003', 'assistant', 'Done.'),
  ].map(line).join(''))
  hub.readerFor(hub.upsertChat(id, { workFolder: cwd, transcriptPath: path, startedIn: 'tty', heading: 'Lexer', condition: 'resting' }))
  const users = (await ok(get(`/api/chats/${id}/posts?most=300`))).posts.filter((x: { category: string }) => x.category === 'user')
  assert.equal(users.length, 2)
  assert.equal((await refused(post(`/api/chats/${id}/go-back`, { postRef: users[0].ref }), 409)).refusal.cause, 'needs_opening_words')
  contract('rest-session-rewind', await ok(post(`/api/chats/${id}/go-back`, { postRef: users[1].ref })))
  const rewound = heard('chat.gone', (m) => m.ref === id)
  contract('ws-session-replaced', rewound)
  // What still names the old id is about the session that replaced it; Delete never follows.
  const now = (await ok(get(`/api/chats/${id}/posts?most=300`))).posts.filter((x: { category: string }) => x.category === 'user')
  assert.equal(now.length, 1)
  assert.equal(now[0].content, 'Sketch the lexer')
  assert.equal((await refused(call('DELETE', `/api/chats/${id}`), 404)).refusal.cause, 'chat_missing')
  assert.ok(!(await ok(get('/api/overview'))).chats.some((s: { ref: string }) => s.ref === id))
  assert.equal(Object.keys((await ok(get('/api/overview'))).supersededBy)[0], id)
})

test('GET …/blocked, Allow & retry and Dismiss', async () => {
  const { noteBlocked } = await import('../src/blocked.ts')
  job('sess-blocked', 'boxblk01', 'idle', { name: 'Mine' })
  hub.scanRegistry()
  noteBlocked('sess-blocked', { tool: 'Bash', input: { command: 'git push origin main' }, reason: 'auto_mode', why: 'Pushes to the default branch', toolUseId: 'toolu_blk1' })
  noteBlocked('sess-blocked', { tool: 'WebFetch', input: { url: 'https://example.com/spec' }, reason: 'auto_mode', why: null, toolUseId: 'toolu_blk2' })
  const list = await ok(get('/api/chats/sess-blocked/stopped-calls'))
  list.stoppedCalls.sort((a: { function: string }, b: { function: string }) => a.function.localeCompare(b.function))
  contract('rest-blocked', list)
  const [bash, web] = list.stoppedCalls
  const retried = await ok(post(`/api/chats/sess-blocked/stopped-calls/${bash.ref}/again`))
  contract('rest-blocked-retry', retried)
  await until('the approval typed', () => typed('boxblk01').includes('Bash: git push origin main'))
  contract('rest-blocked-dismiss', await ok(call('DELETE', `/api/chats/sess-blocked/stopped-calls/${web.ref}`)))
})

test('GET /v1/agents/settings: the fixed list and the summaries, from scratch files', async () => {
  const claudeFile = join(process.env.CLAUDE_CONFIG_DIR!, 'settings.json')
  const codexFile = join(process.env.CODEX_HOME!, 'config.toml')
  const claudeJson = join(process.env.CLAUDE_CONFIG_DIR!, '.claude.json')
  const mcpJson = join(cwd, '.mcp.json')
  mkdirSync(process.env.CODEX_HOME!, { recursive: true })
  // The world's own user settings (for "rules in effect"): back afterwards.
  const world = readFileSync(claudeFile, 'utf8')
  writeFileSync(
    claudeFile,
    JSON.stringify({
      effortLevel: 'high',
      modelSettings: { 'claude-opus-5-5': { effortLevel: 'low' } },
      permissions: { defaultMode: 'acceptEdits', allow: ['Read', 'Bash(npm test *)'], ask: ['Bash(git push *)'], deny: [] },
      showThinkingSummaries: true,
      includeCoAuthoredBy: false,
      autoUpdatesChannel: 'not-a-channel',
      env: { SECRET: 'never-sent' },
      enabledPlugins: { 'formatter@team-tools': true, 'linter@team-tools': false },
      mcpServers: { 'home-assistant': { command: 'never-sent' } },
      hooks: { Stop: [{ hooks: [{ type: 'command', command: 'never-sent' }] }], PreToolUse: [] },
    }),
  )
  writeFileSync(
    codexFile,
    [
      'model = "gpt-6.1-sol"',
      'model_reasoning_effort = "high"',
      'approval_policy = { granular = { rules = true } }',
      'sandbox_mode = "workspace-write"',
      'web_search = "cached"',
      '[projects."/home/me/Projects/app"]',
      'trust_level = "trusted"',
      '[projects."/home/me/Projects/site"]',
      'trust_level = "untrusted"',
      '[mcp_servers.fetch]',
      'command = "never-sent"',
      '',
    ].join('\n'),
  )
  writeFileSync(
    claudeJson,
    JSON.stringify({
      userID: 'never-sent',
      oauthAccount: { emailAddress: 'never-sent@example.com' },
      mcpServers: { github: { command: 'never-sent', args: ['never-sent'] } },
      projects: { [cwd]: { history: [{ display: 'never-sent' }], mcpServers: { 'db-tools': { command: '/usr/local/bin/uvx', args: ['never-sent'], env: { TOKEN: 'never-sent' } } } } },
    }),
  )
  writeFileSync(mcpJson, JSON.stringify({ mcpServers: { docs: { type: 'http', url: 'https://user:never-sent@docs.example.com/mcp?key=never-sent', headers: { Authorization: 'never-sent' } } } }))
  try {
    const r = await ok(get('/api/engines/preferences'))
    assert.ok(!JSON.stringify(r).includes('never-sent'))
    contract('rest-agent-settings', r)
    const forFolder = await ok(get('/api/chats/sess-plan/tool-servers'))
    assert.ok(!JSON.stringify(forFolder).includes('never-sent'))
    contract('rest-session-mcp', forFolder)

    // A change: its answer, what the other phones hear, and the undo that puts it back.
    const put = (body: unknown) => call('PUT', '/api/engines/preferences', body)
    const changed = await ok(put({ engine: 'claude', field: 'permissions.defaultMode', setTo: 'plan', expected: r.claude.digest }))
    contract('rest-agent-settings-put', changed)
    contract('ws-agent-settings', heard('preferences.changed'))
    assert.equal(JSON.parse(readFileSync(claudeFile, 'utf8')).permissions.defaultMode, 'plan')
    // The one starting mode (start-modes.ts): the row's change reaches every client's next form, at once.
    assert.equal(heard('claude.changed').claude.startMode, 'plan')
    assert.equal((await ok(get('/api/overview'))).claude.startMode, 'plan')

    // Refusals, as the phone shows them. None of them writes.
    const refusedKey = await refused(put({ engine: 'claude', field: 'hooks', setTo: 'x', expected: changed.digest }), 403)
    contract('rest-agent-settings-refused-key', refusedKey)
    const refusedValue = await refused(put({ engine: 'claude', field: 'permissions.defaultMode', setTo: 'bypassPermissions', expected: changed.digest }), 403)
    contract('rest-agent-settings-refused-value', refusedValue)
    const stale = await refused(put({ engine: 'claude', field: 'permissions.defaultMode', setTo: 'default', expected: r.claude.digest }), 409)
    contract('rest-agent-settings-file-changed', stale)
    assert.equal(JSON.parse(readFileSync(claudeFile, 'utf8')).permissions.defaultMode, 'plan')

    contract('rest-agent-settings-undo', await ok(post('/api/engines/preferences/revert', { engine: 'claude', expected: changed.digest })))
    assert.equal(JSON.parse(readFileSync(claudeFile, 'utf8')).permissions.defaultMode, 'acceptEdits')
    assert.equal(heard('claude.changed').claude.startMode, 'acceptEdits')
    // Codex's file above says workspace-write with a table for approvals, which a thread from here wouldn't follow: Read only.
    assert.equal((await ok(get('/api/overview'))).codex.startMode, 'read-only')
    {
      const held = readFileSync(codexFile, 'utf8')
      writeFileSync(codexFile, held.replace(/approval_policy = .*\n/, ''))
      assert.equal((await ok(get('/api/overview'))).codex.startMode, 'workspace-write', 'asking not set is on-request')
      const seen = await ok(get('/api/engines/preferences'))
      const tighter = await ok(put({ engine: 'codex', field: 'sandbox_mode', setTo: 'read-only', expected: seen.codex.digest }))
      assert.equal(heard('codex.changed').codex.startMode, 'read-only', 'the row reaches the next form')
      await ok(post('/api/engines/preferences/revert', { engine: 'codex', expected: tighter.digest }))
      assert.equal(heard('codex.changed').codex.startMode, 'workspace-write')
      writeFileSync(codexFile, held)
    }
    // A hand edit: nothing here wrote it, and the next look finds it. Bypass is never what a form opens on.
    {
      const { sendClaudeStartMode } = await import('../src/http.ts')
      const held = readFileSync(claudeFile, 'utf8')
      writeFileSync(claudeFile, JSON.stringify({ ...JSON.parse(held), permissions: { defaultMode: 'bypassPermissions' } }))
      sendClaudeStartMode()
      assert.equal(heard('claude.changed').claude.startMode, 'default')
      assert.equal((await ok(get('/api/overview'))).claude.startMode, 'default')
      writeFileSync(claudeFile, held)
      sendClaudeStartMode()
      assert.equal(heard('claude.changed').claude.startMode, 'acceptEdits')
    }
    // An agent's MCP servers: the list, a folder's status from a stand-in process, one server's page.
    {
      const { useProbe } = await import('../src/mcp-probe.ts')
      const { folderId } = await import('../src/mcp-view.ts')
      useProbe(async (_cwd, _waiting, work) =>
        work({
          mcpServerStatus: async () => [
            { name: 'github', status: 'connected', source: 'user', serverInfo: { name: 'github-mcp', version: '2.1.0' }, config: { type: 'stdio', command: 'never-used' }, tools: [{ name: 'create_issue', annotations: { destructive: true } }, { name: 'list_issues', annotations: { readOnly: true, openWorld: true } }] },
            { name: 'plugin:context7:context7', status: 'needs-auth', source: 'plugin', config: { type: 'http', url: 'https://mcp.example.com/mcp?key=never-sent' }, tools: [] },
          ],
          // As Claude Code's writer does, on the home folder's entry.
          toggleMcpServer: async (name: string, enabled: boolean) => {
            const doc = JSON.parse(readFileSync(claudeJson, 'utf8'))
            const home = realpathSync(process.env.HOME!)
            const entry = (doc.projects[home] ??= {})
            entry.disabledMcpServers = enabled ? (entry.disabledMcpServers ?? []).filter((n: string) => n !== name) : [...(entry.disabledMcpServers ?? []), name]
            writeFileSync(claudeJson, JSON.stringify(doc))
          },
          reconnectMcpServer: async () => {},
        } as never),
      )
      const list = await ok(get('/api/engines/tool-servers?engine=claude'))
      // A row says a command's base name, as a session's list does; this scratch one happens to be called that.
      assert.ok(!JSON.stringify(list.connectors.map(({ gist: _, ...row }: any) => row)).includes('never-sent'))
      // A folder's id comes from its scratch path, and an entry's hash is keyed per run.
      const stable = (v: unknown) => {
        let t = JSON.stringify(v)
        for (const x of list.directories) if (x.ref !== 'home') t = t.replaceAll(x.ref, `folder-${x.handle}`)
        return JSON.parse(t.replace(/"digest":"[0-9a-f]{32}"/g, '"digest":"entry-hash"'))
      }
      contract('rest-mcp-list', stable(list))
      const status = await ok(get('/api/engines/tool-servers/health?engine=claude&directory=home&recheck=1'))
      assert.ok(!JSON.stringify(status).includes('never-sent'))
      contract('rest-mcp-status', stable(status))
      const page = await ok(get(`/api/engines/tool-servers/one?engine=claude&handle=docs&reach=project&directory=${folderId(cwd)}`))
      assert.ok(!JSON.stringify(page).includes('never-sent'))
      contract('rest-mcp-server', stable(page))
      // One session's own connections (mcp-session.ts): a terminal played from real /mcp screens, read back after an action, and what can't be reached.
      {
        const { playedTerm } = await import('./played-mcp-term.ts')
        const { useTermOps } = await import('../src/mcp-session.ts')
        const played = playedTerm({ answers: { '/mcp reconnect broken': '  ⎿  Failed to reconnect to broken', '/mcp reconnect many': '  ⎿  Successfully reconnected to many' } })
        useTermOps(played)
        // Each time: the daemon's scan takes a terminal it can't reach off its session.
        const inTerminal = () => hub.upsertChat('sess-mcp-term', { workFolder: cwd, startedIn: 'tty', heading: 'A terminal', condition: 'resting', tty: { ref: 'term-mcp', computerCols: 0, handsetCols: 0 } as never })
        inTerminal()
        const session = (v: unknown) => JSON.parse(JSON.stringify(stable(v)).replaceAll(folderId(cwd), 'folder-of-the-session'))
        const reply = await ok(get('/api/chats/sess-mcp-term/tool-servers/connected'))
        assert.ok(!JSON.stringify(reply).includes('never-sent'))
        contract('rest-session-mcp-live', session(reply))
        inTerminal()
        contract('rest-session-mcp-acted', session(await ok(post('/api/chats/sess-mcp-term/tool-servers/connected', { intent: 'reconnect', handle: 'many' }))))
        inTerminal()
        contract('rest-session-mcp-failed', session(await ok(post('/api/chats/sess-mcp-term/tool-servers/connected', { intent: 'reconnect', handle: 'broken' }))))
        inTerminal()
        contract('rest-session-mcp-tools', await ok(get('/api/chats/sess-mcp-term/tool-servers/connected/tool-list?handle=many')))
        inTerminal()
        played.refuse = 'busy_input'
        contract('rest-session-mcp-unread', asServer(session(await ok(get('/api/chats/sess-mcp-term/tool-servers/connected')))))
        inTerminal()
        played.refuse = 'no_input'
        contract('rest-session-mcp-refused', await refused(post('/api/chats/sess-mcp-term/tool-servers/connected', { intent: 'reconnect', handle: 'many' }), 409))
        // 2.1.329: a remote server that refused the connection, with what it said on its page ("Server message"), masked.
        useTermOps(playedTerm({ list: 'v329-list-refused', page: 'v329-page-issue', pages: { 1: 'v329-page-message-narrow' }, box: 'v327-idle' }))
        inTerminal()
        const said = await ok(get('/api/chats/sess-mcp-term/tool-servers/connected'))
        assert.ok(!JSON.stringify(said).includes('RECsecretValue'))
        contract('rest-session-mcp-message', session(said))
        useTermOps(null)
        // A session Hypernova can't reach: what a new one in the folder would get, and nothing to do.
        contract('rest-session-mcp-watched', session(await ok(get('/api/chats/sess-plan/tool-servers/connected?recheck=1'))))
        contract('rest-session-mcp-not-here', await refused(post('/api/chats/sess-plan/tool-servers/connected', { intent: 'reconnect', handle: 'github' }), 409))
      }
      // A tool's detail comes from the server itself: a tiny one, with a stray secret in a description.
      const talker = join(scratch, 'tiny-mcp.mjs')
      writeFileSync(talker, TINY_MCP)
      writeFileSync(claudeJson, JSON.stringify({ ...JSON.parse(readFileSync(claudeJson, 'utf8')), mcpServers: { github: { command: process.execPath, args: [talker] } } }))
      contract('rest-mcp-tools', await ok(get('/api/engines/tool-servers/tool-list?engine=claude&handle=github&reach=user')))
      // Changing them, against a stand-in for Claude Code's own commands that does what they do to the file.
      const { useCli, forgetLast } = await import('../src/mcp-edit.ts')
      const onDisk = () => JSON.parse(readFileSync(claudeJson, 'utf8'))
      useCli(async (args) => {
        const doc = onDisk()
        if (args[1] === 'add-json') doc.mcpServers[args.at(-2)!] = JSON.parse(args.at(-1)!)
        if (args[1] === 'remove') delete doc.mcpServers[args.at(-1)!]
        writeFileSync(claudeJson, JSON.stringify(doc))
        return { code: 0, stdout: '', stderr: '' }
      })
      const form = { engine: 'claude', reach: 'user', handle: 'tiny', connectVia: 'stdio', launcher: process.execPath, arguments: [talker, '--token', 'never-sent'], variables: [{ handle: 'API_TOKEN', setTo: 'never-sent' }] }
      contract('rest-mcp-refused-run', await refused(call('POST', '/api/engines/tool-servers', form), 403))
      const added = await ok(post('/api/engines/tool-servers', { ...form, confirmRun: true }))
      contract('rest-mcp-added', stable(added))
      contract('rest-mcp-file-changed', await refused(call('PUT', '/api/engines/tool-servers', { ...form, expected: 'old', confirmRun: true }), 409))
      await ok(call('PUT', '/api/engines/tool-servers', { ...form, arguments: [talker, '--token', '•••', 'more'], variables: [{ handle: 'API_TOKEN', retain: true }], expected: added.digest, confirmRun: true }))
      const listed = await ok(get('/api/engines/tool-servers?engine=claude'))
      assert.ok(!JSON.stringify(listed.undo).includes('never-sent'))
      contract('rest-mcp-list-undo', stable({ ...listed, undo: { ...listed.undo, launcher: 'node tiny-mcp.mjs --token •••' } }))
      contract('rest-mcp-undone', await ok(post('/api/engines/tool-servers/revert', { engine: 'claude', confirmRun: true })))
      forgetLast('claude')
      useCli(null)
      contract('rest-mcp-toggled', await ok(post('/api/engines/tool-servers/switch-on-off', { engine: 'claude', handle: 'github', directory: 'home', isOn: false })))
      contract('rest-mcp-reconnected', await ok(post('/api/engines/tool-servers/relink', { engine: 'claude', handle: 'github', directory: 'home' })))
      contract('rest-mcp-not-trusted', await refused(post('/api/engines/tool-servers/trust', { engine: 'claude', handle: 'docs', directory: folderId(cwd), approved: true, confirmRun: true }), 409))
      // Claude Code says yes and the file never shows it: said, not a success.
      {
        const { useProbe, useSaveWait } = await import('../src/mcp-probe.ts')
        useSaveWait(50)
        useProbe(async (_cwd, _waiting, work) => work({ mcpServerStatus: async () => [], toggleMcpServer: async () => {}, reconnectMcpServer: async () => {} } as never))
        contract('rest-mcp-not-saved', await refused(post('/api/engines/tool-servers/switch-on-off', { engine: 'claude', handle: 'github', directory: 'home', isOn: true }), 502))
        useSaveWait(8000)
      }
      // Codex's, from a stand-in for its CLI and its app-server.
      const { useCodex } = await import('../src/mcp-codex.ts')
      useCodex({
        cli: async () => ({
          code: 0,
          stderr: '',
          stdout: JSON.stringify([
            { name: 'fetch', enabled: false, transport: { type: 'stdio', command: '/usr/bin/fetch-mcp', args: ['--token', 'never-sent'], env: { API_KEY: 'never-sent' }, env_vars: ['INHERITED'], cwd: null }, disabled_tools: ['wipe'], startup_timeout_sec: 20, auth_status: 'unsupported' },
            { name: 'web', enabled: true, transport: { type: 'streamable_http', url: 'https://mcp.example.com/m?key=never-sent', bearer_token_env_var: 'MY_TOKEN', http_headers: { 'X-Key': 'never-sent' } }, auth_status: 'bearer_token' },
          ]),
        }),
        rpc: async (work) =>
          work(async () => ({
            data: [
              { name: 'web', authStatus: 'bearerToken', serverInfo: { name: 'web', version: '1' }, tools: { lookup: { name: 'lookup', description: 'Looks it up.', annotations: { readOnlyHint: true }, inputSchema: { type: 'object', properties: { q: { type: 'string' } }, required: ['q'] } } }, resources: [] },
              { name: 'bundled', pluginId: 'p@m', authStatus: 'unsupported', serverInfo: { name: 'b', version: '1' }, tools: {}, resources: [] },
            ],
          })),
      })
      for (const [name, value] of [
        ['rest-mcp-codex-list', await ok(get('/api/engines/tool-servers?engine=codex'))],
        ['rest-mcp-codex-server', await ok(get('/api/engines/tool-servers/one?engine=codex&handle=fetch&reach=user'))],
        ['rest-mcp-codex-web', await ok(get('/api/engines/tool-servers/one?engine=codex&handle=web&reach=user'))],
        ['rest-mcp-codex-status', await ok(get('/api/engines/tool-servers/health?engine=codex&recheck=1'))],
        ['rest-mcp-codex-tools', await ok(get('/api/engines/tool-servers/tool-list?engine=codex&handle=web&reach=user'))],
      ] as const) {
        assert.ok(!JSON.stringify(value).includes('never-sent'), name)
        contract(name, stable(value))
      }
      useCodex(null)
      // Plugins and skills, from stand-ins for the agents' own commands.
      const { useExtrasCli } = await import('../src/agent-extras.ts')
      useExtrasCli(async (agent, args) => {
        const out = (o: unknown) => ({ code: 0, stderr: '', stdout: JSON.stringify(o) })
        if (args[0] === 'edit-skill-overrides') return out({ ok: true, written: { name: 'mine', state: 'name-only' }, changed: true })
        if (args[1] === 'marketplace' && args[2] === 'list') return agent === 'claude' ? out([{ name: 'testmp', source: 'github', repo: 'acme/plugins', installLocation: '/never-sent' }]) : out({ marketplaces: [{ name: 'testmp', root: '/srv/mp', marketplaceSource: { sourceType: 'local', source: '/srv/mp' } }] })
        if (args.includes('--available')) return out({ installed: [], available: [{ pluginId: 'hello@testmp', name: 'hello', description: 'A test plugin', marketplaceName: 'testmp', version: '1.0.0', source: './plugins/hello' }] })
        if (args[1] === 'list') return agent === 'claude' ? out([{ id: 'hello@testmp', version: '1.0.0', scope: 'user', enabled: true, installPath: '/never-sent', mcpServers: { hellomcp: { command: 'never-sent', env: { T: 'never-sent' } } }, hasUserConfig: true }, { id: 'cc-plugin-privacy@builtin', version: 'unknown', scope: 'user', enabled: false }]) : out({ installed: [{ pluginId: 'hello@testmp', name: 'hello', marketplaceName: 'testmp', version: '1.0.0', enabled: true, source: { source: 'local', path: '/srv/mp/hello' } }], available: [] })
        if (args[1] === 'details') return { code: 0, stderr: '', stdout: 'hello 1.0.0\n  Description: A test plugin\n  Source: hello@testmp\n\nComponent inventory\n  Skills (2)  greet, hi\n  Agents (1)  helper\n  Hooks (1)  SessionStart  (harness-only — no model context cost)\n  MCP servers (1)  hellomcp  (tool schemas resolved at runtime; not counted)\n  LSP servers (0)\n\nProjected token cost\n  Always-on:   ~17 tok   added to every session\n' }
        if (args[1] === 'configure') return out({ pluginId: 'hello@testmp', schema: { api_token: { type: 'string', title: 'API token', sensitive: true }, region: { type: 'string', title: 'Region' } }, inputs: { api_token: '', region: 'eu' }, configured: ['api_token', 'region'], unconfigured: [] })
        if (args[1] === 'install') return out({ command: 'install', outcome: 'ok', pluginId: 'hello@testmp', message: 'Successfully installed plugin: hello@testmp' })
        return out({ outcome: 'ok' })
      })
      const pluginList = await ok(get('/api/engines/extensions?engine=claude'))
      assert.ok(!JSON.stringify(pluginList).includes('never-sent'))
      contract('rest-plugins', stable(pluginList))
      contract('rest-plugins-codex', stable(await ok(get('/api/engines/extensions?engine=codex'))))
      contract('rest-plugins-available', await ok(get('/api/engines/extensions/catalogue?engine=claude&find=hello')))
      contract('rest-plugin-detail', await ok(get('/api/engines/extensions/one?engine=claude&extension=hello@testmp')))
      contract('rest-plugin-install-refused', await refused(post('/api/engines/extensions/add', { engine: 'claude', extension: 'hello@testmp', reach: 'user' }), 403))
      contract('rest-plugin-installed', await ok(post('/api/engines/extensions/add', { engine: 'claude', extension: 'hello@testmp', reach: 'user', confirmRun: true })))
      contract('rest-plugin-update-refused', await refused(post('/api/engines/extensions/upgrade', { engine: 'claude', extension: 'hello@testmp', reach: 'user' }), 403))
      // Skills: the same stand-ins, and the process's own menu.
      useProbe(async (_cwd, _waiting, work) =>
        work({
          request: async () => ({ response: { skills: [
            { name: 'mine', display_name: 'mine', description: 'One of mine.', source: 'user', tokens: 5, state: 'on', advertised: true },
            { name: 'own', display_name: 'own', description: 'Of this folder.', source: 'project', tokens: 8, state: 'off', advertised: false },
            { name: 'hello:greet', display_name: 'greet', description: 'Says hello.', source: 'plugin', tokens: 4, state: 'on', locked_by: 'plugin', advertised: true },
          ] } }),
        } as never),
      )
      contract('rest-skills', stable(await ok(get('/api/engines/abilities?engine=claude'))))
      contract('rest-skill-set', await ok(post('/api/engines/abilities', { engine: 'claude', handle: 'mine', condition: 'name-only' })))
      contract('rest-skill-refused', await refused(post('/api/engines/abilities', { engine: 'claude', handle: 'mine', condition: 'bogus' }), 400))
      useCodex({ rpc: async (work) => work(async () => ({ data: [{ cwd: '/', skills: [{ name: 'imagegen', description: 'Makes images.', scope: 'system', enabled: true, path: '/never-sent/SKILL.md', interface: { displayName: 'Image Gen', shortDescription: 'Makes images.' } }] }] })) })
      const codexSkills = await ok(get('/api/engines/abilities?engine=codex'))
      assert.ok(!JSON.stringify(codexSkills).includes('never-sent'))
      contract('rest-skills-codex', stable(codexSkills))
      useCodex(null)
      useExtrasCli(null)
      // An agent's version: stand-ins for the program, its doctor and the file it reads the newest from. No real update.
      {
        const { forgetClaudeVersion } = await import('../src/util.ts')
        const { forgetAgentUpdates } = await import('../src/agent-update.ts')
        const dir = join(scratch, 'version')
        mkdirSync(dir, { recursive: true })
        const bin = join(dir, 'claude')
        writeFileSync(join(dir, 'version'), '2.1.316\n')
        writeFileSync(
          bin,
          `#!/bin/sh
case "$1" in
  --version) echo "$(cat "${dir}/version") (Claude Code)" ;;
  doctor) printf 'Running: native (2.1.316)\\nAuto-updates: enabled\\nAuto-update channel: latest\\n' ;;
  update) echo "Installing update..."; echo 2.1.320 > "${dir}/version"; echo "Successfully updated from 2.1.316 to version 2.1.320" ;;
esac
`,
        )
        chmodSync(bin, 0o755)
        const list = httpServer((_q, r) => r.end('2.1.320\n'))
        await new Promise<void>((r) => list.listen(0, '127.0.0.1', r))
        const claudeBin = process.env.CLAUDE_BIN
        process.env.CLAUDE_BIN = bin
        process.env.HYPERNOVA_CLAUDE_RELEASES = `http://127.0.0.1:${(list.address() as { port: number }).port}`
        const open = (v: any) => ({ ...v, inFlight: 0 })
        contract('rest-agent-version', open(await ok(get('/api/engines/release?engine=claude'))))
        assert.deepEqual(await ok(get('/api/engines/claude/follow-default')), { isOn: false }, 'off unless turned on')
        contract('rest-follow-default', await ok(call('PUT', '/api/engines/claude/follow-default', { isOn: true })))
        contract('rest-agent-version-refused', await refused(post('/api/engines/release/upgrade', { engine: 'claude' }), 403))
        contract('rest-agent-version-check-first', await refused(post('/api/engines/release/upgrade', { engine: 'claude', confirmRun: true }), 409))
        contract('rest-agent-version-checked', open(await ok(post('/api/engines/release/look', { engine: 'claude' }))))
        // A check that finds a newer one tells every client, in Claude Code's state: the snapshot's `claude.update`.
        contract('ws-claude-update', heard('claude.changed', (m) => m.claude.upgrade))
        await ok(post('/api/engines/release/upgrade', { engine: 'claude', confirmRun: true }))
        for (let i = 0; i < 200; i++) {
          const v = await ok(get('/api/engines/release?engine=claude'))
          if (v.chore?.condition !== 'running') break
          await new Promise((r) => setTimeout(r, 25))
        }
        contract('rest-agent-version-updated', open(await ok(get('/api/engines/release?engine=claude'))))
        process.env.CLAUDE_BIN = claudeBin
        // Codex's, as Claude Code's lookup goes on to the login shell's PATH when the one it's told of isn't there.
        const codexBin = process.env.HYPERNOVA_CODEX
        process.env.HYPERNOVA_CODEX = join(scratch, 'not-there')
        contract('rest-agent-version-not-installed', open(await ok(get('/api/engines/release?engine=codex'))))
        process.env.HYPERNOVA_CODEX = codexBin
        delete process.env.HYPERNOVA_CLAUDE_RELEASES
        list.close()
        forgetClaudeVersion()
        forgetAgentUpdates()
        // What these checks found is the stand-in's: later fixtures don't hear of it.
        rmSync(join(process.env.HYPERNOVA_SUPPORT!, 'agent-updates.json'), { force: true })
      }
      // Claude Code's /status: the probe over a stand-in terminal showing the screens recorded from 2.1.327 and 2.1.326.
      {
        const { useStatusProbe } = await import('../src/claude-status.ts')
        const { openStatusProbe } = await import('../src/claude-status/probe.ts')
        const { fakeClock, fakeHost, screen } = await import('./claude-status/fake-host.ts')
        const clock = fakeClock()
        const stand = fakeHost(join(scratch, 'status-probe'), {})
        useStatusProbe(openStatusProbe(stand.host, clock))
        contract('rest-agent-status', await ok(get('/api/engines/health-report?engine=claude')))
        stand.set({ status: screen('327-clean.txt') })
        clock.t += 10_000
        contract('rest-agent-status-none', await ok(post('/api/engines/health-report/refresh', { engine: 'claude' })))
        stand.set({ status: screen('326-clean.txt') })
        clock.t += 10_000
        contract('rest-agent-status-older', await ok(post('/api/engines/health-report/refresh', { engine: 'claude' })))
        stand.set({ start: 'nothing yet' })
        clock.t += 10_000
        contract('rest-agent-status-failed', await ok(post('/api/engines/health-report/refresh', { engine: 'claude' })))
        contract('rest-agent-status-refused', await refused(get('/api/engines/health-report?engine=codex'), 400))
        assert.ok(stand.seen.typed.every((t) => t === '/status'))
        useStatusProbe(null)
      }
      // Environment variables: a planted secret, a flag, a guarded one, what's refused.
      {
        const sent = (j: unknown) => assert.ok(!JSON.stringify(j).includes('never-sent'))
        const before = readFileSync(claudeFile, 'utf8')
        writeFileSync(claudeFile, JSON.stringify({ ...JSON.parse(before), env: { SECRET: 'never-sent', DISABLE_TELEMETRY: '1', BASH_MAX_OUTPUT_LENGTH: '30000', PATH: '/opt/bin:/usr/bin' } }))
        const list = await ok(get('/api/engines/env-vars?engine=claude'))
        sent(list)
        contract('rest-env', stable(list))
        const hash = list.documents.find((x: any) => x.reach === 'user').digest
        const set = (o: object) => post('/api/engines/env-vars', { engine: 'claude', reach: 'user', ...o })
        const flipped = await ok(set({ handle: 'DISABLE_TELEMETRY', flip: true, expected: hash }))
        contract('rest-env-set', stable({ ...flipped, digest: 'file-hash' }))
        contract('rest-env-stale', await refused(set({ handle: 'X', setTo: '1', expected: hash }), 409))
        contract('rest-env-confirm', await refused(set({ handle: 'LD_PRELOAD', setTo: '/tmp/x.so', expected: flipped.digest }), 403))
        contract('rest-env-refused', await refused(set({ handle: 'IS_SANDBOX', setTo: '1', expected: flipped.digest, confirmRun: true }), 403))
        const offered = (await ok(get('/api/engines/env-vars?engine=claude'))).undo
        contract('rest-env-undo-offer', offered)
        contract('rest-env-undone', stable({ ...(await ok(post('/api/engines/env-vars/revert', { engine: 'claude' }))), digest: 'file-hash' }))
        writeFileSync(claudeFile, before)
        const { useCodex: stand } = await import('../src/mcp-codex.ts')
        stand({ rpc: async (work) => work(async () => ({ config: { shell_environment_policy: { set: { HN_FLAG: 'true', API_KEY: 'never-sent' } } }, layers: [{ name: { type: 'user' }, version: 'sha256:abc', config: { shell_environment_policy: { set: { HN_FLAG: 'true', API_KEY: 'never-sent' } } } }] })) })
        const codexList = await ok(get('/api/engines/env-vars?engine=codex'))
        sent(codexList)
        contract('rest-env-codex', codexList)
        stand(null)
      }
      // JSON mode: a secret kept back, a save, each refusal.
      {
        const before = readFileSync(claudeFile, 'utf8')
        writeFileSync(claudeFile, '{\n  "theme": "dark",\n  "env": { "SECRET": "never-sent" }\n}\n')
        const raw = await ok(get('/api/engines/settings-file?engine=claude&reach=user'))
        assert.ok(!JSON.stringify(raw).includes('never-sent'))
        contract('rest-raw', stable({ ...raw, digest: 'file-hash' }))
        const save = (o: object) => post('/api/engines/settings-file', { engine: 'claude', reach: 'user', ...o })
        contract('rest-raw-bad-json', await refused(save({ content: '{\n  oops\n}', expected: raw.digest }), 400))
        contract('rest-raw-refused', await refused(save({ content: '{"permissions":{"defaultMode":"bypassPermissions"}}', expected: raw.digest, confirmRun: true }), 403))
        contract('rest-raw-confirm', await refused(save({ content: raw.content.replace('"dark"', '"dark", "statusLine": { "type": "command", "command": "echo hi" }'), expected: raw.digest }), 403))
        contract('rest-raw-stale', await refused(save({ content: '{}', expected: 'old' }), 409))
        const saved = await ok(save({ content: raw.content.replace('"dark"', '"light"'), expected: raw.digest }))
        contract('rest-raw-saved', { ...saved, digest: 'file-hash' })
        assert.equal(JSON.parse(readFileSync(claudeFile, 'utf8')).env.SECRET, 'never-sent')
        contract('rest-raw-undone', { ...(await ok(post('/api/engines/settings-file/revert', { engine: 'claude' }))), digest: 'file-hash' })
        writeFileSync(claudeFile, before)

        // The form of every setting: docs/PROTOCOL.md, "The settings form".
        writeFileSync(claudeFile, '{\n  "theme": "dark",\n  "verbose": true,\n  "cleanupPeriodDays": 30,\n  "availableModels": ["opus"],\n  "attribution": { "commit": "a" },\n  "apiKeyHelper": "/opt/never-sent",\n  "env": { "SECRET": "never-sent" },\n  "allowManagedHooksOnly": true,\n  "laterKey": 1,\n  "permissions": { "defaultMode": "bypassPermissions", "allow": ["never-sent"] }\n}\n')
        const form = await ok(get('/api/engines/preferences/all-fields?engine=claude'))
        assert.ok(!JSON.stringify(form).includes('never-sent'))
        const kept = new Set(['theme', 'verbose', 'cleanupPeriodDays', 'availableModels', 'attribution', 'apiKeyHelper', 'env', 'allowManagedHooksOnly', 'laterKey', 'permissions.defaultMode', 'permissions.allow', 'editorMode'])
        contract('rest-settings-form', stable({ ...form, digest: 'file-hash', fields: form.fields.filter((r: { field: string }) => kept.has(r.field)) }))
        const formPut = (o: object) => call('PUT', '/api/engines/preferences/all-fields', { engine: 'claude', expected: form.digest, ...o })
        contract('rest-settings-form-confirm', await refused(formPut({ field: 'hooks', setTo: {} }), 403))
        contract('rest-settings-form-refused', await refused(formPut({ field: 'permissions.defaultMode', setTo: 'delegate', sure: true }), 403))
        contract('rest-settings-form-managed', await refused(formPut({ field: 'allowManagedHooksOnly', setTo: false, sure: true }), 403))
        contract('rest-settings-form-bad-value', await refused(formPut({ field: 'cleanupPeriodDays', setTo: 0 }), 400))
        const formSaved = await ok(formPut({ field: 'verbose', setTo: false }))
        contract('rest-settings-form-saved', stable({ ...formSaved, digest: 'file-hash' }))
        contract('rest-settings-form-undone', stable({ ...(await ok(post('/api/engines/preferences/all-fields/revert', { engine: 'claude', expected: formSaved.digest }))), digest: 'file-hash' }))
        writeFileSync(claudeFile, before)
      }
      // Permission rules: the lists, a secret kept back, each answer of a change.
      {
        const before = readFileSync(claudeFile, 'utf8')
        writeFileSync(claudeFile, JSON.stringify({ permissions: { allow: ['Bash(npm run test:*)', 'Bash', 'Bash(curl -H "Authorization: Bearer never-sent" *)', 'Read', 'Bash('], ask: ['Read'], deny: ['Read(~/.ssh/**)'] } }, null, 2) + '\n')
        const rules = await ok(get('/api/engines/rule-lists?engine=claude'))
        assert.ok(!JSON.stringify(rules).includes('never-sent'))
        contract('rest-rules', stable({ ...rules, digest: 'file-hash' }))
        contract('rest-rules-codex', await ok(get('/api/engines/rule-lists?engine=codex')))
        const change = (rule: object, more: object = {}) => put({ engine: 'claude', policy: rule, expected: rules.digest, ...more })
        contract('rest-rules-confirm', await refused(change({ operation: 'insert', pile: 'grant', content: 'Bash(*)' }), 403))
        contract('rest-rules-bad', await refused(change({ operation: 'insert', pile: 'refuse', content: 'Bash(' }), 400))
        contract('rest-rules-stale', await refused(put({ engine: 'claude', policy: { operation: 'delete', pile: 'grant', position: 0 }, expected: 'old' }), 409))
        contract('rest-rules-placeholder', await refused(change({ operation: 'insert', pile: 'refuse', content: 'Bash(x <hidden on the server 1>)' }), 400))
        const done = await ok(change({ operation: 'shift', pile: 'grant', position: 0, toward: 'refuse' }))
        contract('rest-rules-changed', { ...done, digest: 'file-hash' })
        const offered = (await ok(get('/api/engines/rule-lists?engine=claude'))).undo
        contract('rest-rules-undo-offer', offered)
        contract('rest-rules-undo-confirm', await refused(post('/api/engines/preferences/revert', { engine: 'claude', expected: done.digest }), 403))
        contract('rest-rules-undone', { ...(await ok(post('/api/engines/preferences/revert', { engine: 'claude', expected: done.digest, userSure: true }))), digest: 'file-hash' })
        writeFileSync(claudeFile, before)
      }
      const usual = process.env.HYPERNOVA_CODEX
      process.env.HYPERNOVA_CODEX = fakeCodexExe(join(scratch, 'old-codex'), '0.39.0')
      contract('rest-codex-too-old', asServer(await refused(get('/api/engines/tool-servers?engine=codex'), 409)))
      process.env.HYPERNOVA_CODEX = usual
      contract('rest-mcp-no-server', await refused(get('/api/engines/tool-servers/one?engine=claude&handle=nope&reach=user'), 404))
    }
    contract('rest-agent-settings-undo-nothing', await refused(post('/api/engines/preferences/revert', { engine: 'claude', expected: r.claude.digest }), 409))
  } finally {
    writeFileSync(claudeFile, world)
    rmSync(codexFile, { force: true })
    rmSync(claudeJson, { force: true })
    rmSync(mcpJson, { force: true })
  }
})

test('POST …/auto-continue and …/provider on a session another provider’s limit stopped', async () => {
  const { classifyApiError } = await import('../src/blockers.ts')
  const id = 'c0ffee00-0000-4000-8000-0000000000ab'
  const p = store.saveBackend({ name: 'OpenRouter', kind: 'openrouter', apiKey: 'test-only-not-a-key', models: {} })
  store.storeManaged({ id, cwd, providerId: p.id, model: null, permissionMode: 'default', createdAt: Date.now(), engine: 'sdk' })
  hub.upsertChat(id, { workFolder: cwd, startedIn: 'this_app', backendRef: p.id, condition: 'resting', heading: 'Port the parser' })
  hub.stallChat(id, classifyApiError({ error: 'rate_limit', status: 429, text: 'API Error: 429 Too many requests. Please try again in 5 minutes.', builtIn: false, at: Date.now() }))
  // The provider's id is random: named for both suites.
  const named = (v: unknown) => JSON.parse(JSON.stringify(v).split(p.id).join('openrouter-1'))
  contract('rest-session-auto-continue', named(await ok(post(`/api/chats/${id}/carry-on`, { engaged: false }))))
  assert.equal((await refused(post(`/api/chats/${id}/carry-on`, { engaged: 'yes' }), 400)).refusal.cause, 'switch_value_wrong')
  assert.equal((await refused(post('/api/chats/sess-plan/carry-on', { engaged: true }), 409)).refusal.cause, 'cap_not_hit')
  contract('rest-session-provider', await ok(post(`/api/chats/${id}/backend`, { backendRef: 'anthropic' })))
})

test('GET /v1/commands: Claude Code’s commands and skills in a project', async () => {
  // With two MCP servers up (fixtures/fake-claude-sdk.mjs): a skill carries its server's name as connector; a
  // prompt, in either of Claude Code's forms, carries it too, with the prompt's own name as connectorPrompt.
  const marker = join(process.env.FAKE_AGENTS_DIR!, 'mcp-skills')
  writeFileSync(marker, '')
  try {
    contract('rest-commands', await ok(get(`/api/shortcuts?workspace=${encodeURIComponent(cwd)}`)))
  } finally {
    rmSync(marker, { force: true })
  }
})

// ── The connection, the device certificate and the Mac-only features ─────
test('GET /v1/health, and {t:"ping"} as a phone socket hears it', async () => {
  const { wsTiming } = await import('../src/http.ts')
  const { WebSocket } = await import('ws')
  const was = wsTiming.pingMs
  wsTiming.pingMs = 100
  try {
    const ping = await new Promise<any>((resolve, reject) => {
      const ws = new WebSocket(`ws://127.0.0.1:${API}/api/live`, { headers: { authorization: `Bearer ${TOKEN}`, protocol: '2' } })
      ws.on('message', (d) => {
        const m = JSON.parse(String(d))
        if (m.topic === 'beat.sent') {
          ws.close()
          resolve(m)
        }
      })
      ws.once('error', reject)
    })
    contract('ws-ping', ping)
  } finally {
    wsTiming.pingMs = was
  }
})

test('POST /v1/device/cert: the phone’s own key signed by the device CA', async () => {
  // What the phone sends (data/PhoneCredential.kt): an EC P-256 request, CN = its deviceId.
  const dir = join(scratch, 'csr')
  mkdirSync(dir, { recursive: true })
  execFileSync('/usr/bin/openssl', ['ecparam', '-genkey', '-name', 'prime256v1', '-noout', '-out', join(dir, 'key.pem')])
  execFileSync('/usr/bin/openssl', ['req', '-new', '-key', join(dir, 'key.pem'), '-subj', '/CN=phone', '-sha256', '-outform', 'DER', '-out', join(dir, 'csr.der')])
  contract('rest-device-cert', await ok(post('/api/phones/certificate', { certRequest: readFileSync(join(dir, 'csr.der')).toString('base64') })))
})

test('{t:"devices"} on a pairing, and DELETE /v1/devices/me (a phone forgetting this computer)', async () => {
  const { code } = await startPairing(true)
  const second = await ok(call('POST', '/api/link-phone', { passcode: code, phoneName: 'Second phone', llm: 'Google Pixel 8', appRelease: '0.42.0', appCopyRef: 'install-fedcba9876543210' }, null))
  contract('ws-devices', heard('phones.changed'))
  contract('rest-devices-me', await ok(call('DELETE', '/api/phones/self', undefined, second.secret)))
  // Forgotten: its token no longer opens anything; the main phone's still does.
  assert.equal((await call('GET', '/api/overview', undefined, second.secret)).status, 401)
  assert.equal((await get('/api/overview')).status, 200)
})

test('Linux: POST …/open is 501 unavailable with its feature', async (t) => {
  if (MAC) {
    // A Mac has the feature, so this refusal is Linux's alone: nothing to compare here.
    checked.add('rest-session-open-unavailable')
    t.diagnostic('a Mac has this feature: the 501 is checked on Linux only')
    return
  }
  // A session in a shared terminal: the feature is checked before the terminal itself.
  hub.upsertChat('sess-open', { workFolder: cwd, startedIn: 'tty', heading: 'Open it on the server', condition: 'resting', tty: { ref: 'f0f0f0f0f0', computerCols: 0, handsetCols: 0 } })
  const open = await post('/api/chats/sess-open/show-window')
  assert.equal(open.status, 501)
  contract('rest-session-open-unavailable', open.json)
  hub.forgetSession('sess-open')
})

test('a Mac’s {t:"battery"}, from its battery reading', async () => {
  // The battery as pmset reports it on a MacBook, through the daemon's reading (battery.ts).
  const { readPower: readBattery, notePower: noteBattery } = await import('../src/battery.ts')
  await readBattery(async () => ({ pmset: "Now drawing from 'Battery Power'\n -InternalBattery-0 (id=7209059)\t84%; discharging; 5:12 remaining present: true\n", ioreg: null }))
  contract('ws-battery', heard('power.changed', (m) => m.power))
  noteBattery(null)
})

// ── Codex, files ───────────
test('Codex: POST /v1/codex, GET /v1/codex/models, a Codex session’s model, a switch’s preview, two refusals and the switch', async () => {
  const { StandInCodex } = await import('./fake-codex/server.ts')
  const fake = new StandInCodex()
  const socket = join(scratch, 'cx.sock')
  process.env.HYPERNOVA_CODEX_SOCKET = socket
  await fake.start(socket)
  // The switch's Claude side is the SDK session that waits with the context (idle, bypass on offer),
  // not a shared terminal starting up: Hypernova's hooks, which an earlier test here installs (and
  // which turn shared terminals on), are out for this test and back after it.
  const hooked = integrationStatus().hooks.installed
  if (hooked) uninstallIntegration()
  try {
    // Whether its connection is up yet as the answer goes is the moment's: the shape is what counts.
    const on = await ok(post('/api/codex-engine', { isOn: true }))
    assert.equal(typeof on.codex.linked, 'boolean')
    contract('rest-codex', { ...on, codex: { ...on.codex, linked: false } })
    // An app from before the agent's own setting was the one (v0.27.0): told where it went, nothing changed.
    const moved = await post('/api/codex-engine', { startMode: 'workspace-write' })
    assert.equal(moved.status, 400)
    contract('rest-codex-start-mode', { status: moved.status, ...moved.json })
    assert.equal((await ok(get('/api/codex-engine'))).codex.startMode, 'read-only')
    assert.equal((await ok(get('/api/codex-engine'))).codex.isOn, true, 'the refused one changed nothing else')
    contract('rest-codex-models', await ok(get('/api/codex-engine/llms?recheck=1')))
    fake.reply = 'Made notes.txt'
    const cx = (await ok(post('/api/chats', { engine: 'codex', workspacePath: cwd, prompt: '[Hypernova test] make notes.txt', sendRef: 'client-cx' }))).chat.ref
    const idle = () => hub.listChats().find((s) => s.ref === cx)?.condition === 'resting' && hub.listChats().find((s) => s.ref === cx)?.latestWords === 'Made notes.txt'
    for (let i = 0; i < 150 && !idle(); i++) await new Promise((r) => setTimeout(r, 20))
    assert.ok(idle(), 'the Codex turn ended')
    contract('rest-codex-session-model', await ok(post(`/api/chats/${cx}/llm`, { llm: 'gpt-other', depth: 'medium' })))
    const preview = await ok(post(`/api/chats/${cx}/move-engine/dry-run`, { toward: 'claude', carryOver: 'latest' }))
    contract('rest-switch-preview', preview)
    const big = await post(`/api/chats/${cx}/move-engine`, { toward: 'claude', content: 'x'.repeat(97 * 1024) })
    assert.equal(big.status, 413)
    contract('rest-switch-too-large', big.json)
    contract('rest-switch', await ok(post(`/api/chats/${cx}/move-engine`, { toward: 'claude', content: preview.content })))
    const twice = await post(`/api/chats/${cx}/move-engine`, { toward: 'claude', content: preview.content })
    assert.equal(twice.status, 409)
    contract('rest-switch-switched', twice.json)

    // One entry of a queue: removed, then taken out to edit (Claude Code's own, with the real binary: queue-edit-e2e.test.ts).
    fake.autoTurn = false
    const line = (await ok(post('/api/chats', { engine: 'codex', workspacePath: cwd, prompt: '[Hypernova test] the turn', sendRef: 'client-cx-2' }))).chat.ref
    for (let i = 0; i < 150 && !fake.running.has(line); i++) await new Promise((r) => setTimeout(r, 20))
    for (const [text, clientId] of [['Run the tests too', 'client-cx-3'], ['And the linter', 'client-cx-4']]) await ok(post(`/api/chats/${line}/say`, { content: text, sendRef: clientId }))
    const waiting = hub.listChats().find((s) => s.ref === line)!.upcoming
    assert.equal(waiting.length, 2)
    assert.equal(hub.listChats().find((s) => s.ref === line)!.upcomingEdit, true)
    contract('rest-queue-remove', await ok(call('DELETE', `/api/chats/${line}/upcoming/${waiting[1]!.ref}`)))
    const edit = await ok(post(`/api/chats/${line}/upcoming/${waiting[0]!.ref}/reopen`, {}))
    contract('rest-queue-edit', edit)
    contract('rest-queue-gone', asServer(await refused(call('DELETE', `/api/chats/${line}/upcoming/${waiting[0]!.ref}`), 404)))
    assert.equal((await ok(call('DELETE', `/api/chats/${line}/parked/${edit.parkedRef}`))).chat.parked, undefined)
    fake.autoTurn = true
    fake.end(line, 'completed')
  } finally {
    await post('/api/codex-engine', { isOn: false })
    delete process.env.HYPERNOVA_CODEX_SOCKET
    await fake.close()
    if (hooked) installIntegration()
  }
})

test('GET /v1/files: a project folder, its folders first, a key file greyed', async () => {
  const dir = join(PROJECTS, 'files-demo')
  mkdirSync(join(dir, 'src'), { recursive: true })
  writeFileSync(join(dir, 'README.md'), '# Files demo\n')
  writeFileSync(join(dir, 'notes.txt'), 'one\ntwo\n')
  writeFileSync(join(dir, '.env'), 'API_KEY=not-a-real-key\n')
  const listing = await ok(get(`/api/listing?location=${encodeURIComponent(dir)}`))
  // A folder's own size is the file system's (40 on tmpfs, 4096 on ext4): the phone never shows it.
  for (const e of listing.listing) if (e.category === 'directory') e.byteCount = 0
  contract('rest-files', listing)
})

test('{t:"session"} in a turn: Session.turn, what its opened status bar says', () => {
  hub.upsertChat(IN_TURN, { workFolder: limitCwd, startedIn: 'tty', condition: 'busy', busyWith: 'Bash: gh run watch 123' })
  hub.readerFor(hub.getChat(IN_TURN)!)
  hub.openTool(IN_TURN, 'toolu_turn_1', 'Bash', { command: 'cd ~/Projects/app && gh run watch 123\necho done' })
  hub.openTool(IN_TURN, 'toolu_turn_2', 'Bash', { command: 'npm test' })
  hub.noteScreenTokens(IN_TURN, 2900)
  contract('ws-session-turn', heard('chat.changed', (m) => m.chat.ref === IN_TURN))
  // Stopped for the owner's answer: the clock holds (no call running here, so the step is gone too).
  for (const id of ['toolu_turn_1', 'toolu_turn_2']) {
    ;(hub.getChat(IN_TURN)!.parse!.byId.get(id) as { status: string }).status = 'done'
    hub.emitPost(IN_TURN, id)
  }
  hub.setCondition(IN_TURN, 'your_turn', 'wants to run git push')
  contract('ws-session-turn-waiting', heard('chat.changed', (m) => m.chat.ref === IN_TURN))
  hub.setCondition(IN_TURN, 'resting')
})

test('{t:"session"} with Claude Code’s own working word: Session.verb, read off its terminal’s spinner', async () => {
  const link = spinner
  link.useLearnedFile(join(scratch, 'contract-learned.json'))
  hub.upsertChat(IN_TURN, { workFolder: limitCwd, startedIn: 'tty', condition: 'busy', busyWith: 'Thinking', tty: { ref: 'term-verb', computerCols: 0, handsetCols: 0 } as never })
  link.noteScreen('term-verb', screen('spinner-screens/verb-2.1.327-time-tool.txt').join('\n'), () => false)
  contract('ws-session-verb', heard('chat.changed', (m) => m.chat.ref === IN_TURN && m.chat.verb === 'Ruminating'))
  hub.upsertChat(IN_TURN, { tty: null })
  hub.setCondition(IN_TURN, 'resting')
  // Nothing learned here reaches the contract's other sessions.
  link.useLearnedFile(join(scratch, 'learned-none.json'), 0)
})

// Next to last, so the session it adds counts in no other fixture (projects, folders).
test('POST …/btw with a dialog in the terminal: refused, naming its question and choices', async () => {
  job('sess-btw-menu', 'btwmenu1', 'waiting', { name: 'Mine' })
  hub.scanRegistry()
  contract('rest-btw-refused-menu', await refused(post('/api/chats/sess-btw-menu/aside', { inquiry: 'Why does the build take so long?' }), 409))
})

// Isolated sessions run on a Linux server only (iso/here.ts; iso/here.test.ts checks a Mac's feature_missing): elsewhere the
// two tests that make their fixtures are skipped, and the last test leaves those fixtures out of its count.
const ISOLATED_LINUX_ONLY = process.platform !== 'linux' && 'isolated sessions run on a Linux server only'
const isolatedFixture = (name: string): boolean => name.includes('isolated')

// Last, so the session it adds is in no other fixture's lists.
test('POST /v1/sessions isolated: off by default, the confirm, a folder refused; an isolated session as phones hear it', { skip: ISOLATED_LINUX_ONLY }, async () => {
  const ask = { prompt: 'Fix it', workspacePath: cwd, isIsolated: true }
  contract('rest-sessions-isolated-off', await refused(post('/api/chats', { ...ask, confirmIsolated: true }), 403))
  const s = settings as Record<string, unknown>
  s.isolated = true
  try {
    contract('rest-sessions-isolated-unconfirmed', await refused(post('/api/chats', ask), 403))
    contract('rest-sessions-isolated-folder-refused', await refused(post('/api/chats', { ...ask, confirmIsolated: true, isolatedFolders: [{ location: HOME, isWritable: false }] }), 400))
    // The local network asked for while the server's "Allow local network" is off (an older app's choice, too).
    contract('rest-sessions-isolated-network-off', await refused(post('/api/chats', { ...ask, confirmIsolated: true, isolatedNetwork: 'lan' }), 403))
  } finally {
    delete s.isolated
  }
  hub.upsertChat(ISOLATED, { workFolder: repo, startedIn: 'this_app', heading: 'Tidy the parser', condition: 'resting' })
  contract('ws-session-isolated', heard('chat.changed', (m) => m.chat.ref === ISOLATED))
  // Its time is nearly up (only a run the server's command started has a limit): what phones hear as the server's warning is typed in.
  iso.announceEnding(ISOLATED, T + 10 * 60_000)
  contract('ws-isolated-ending', heard('isolated.ending'))
})

// Isolated sessions from the apps (docs/PROTOCOL.md, "Isolated sessions", "From the apps"): the settings as data, their
// confirms, the image from a checkout, a session's end checks and Restore, and a start with no sign-in token.
test('isolated sessions from the apps: setup, its confirms, end checks, Restore, no token', { skip: ISOLATED_LINUX_ONLY }, async () => {
  const s = settings as Record<string, unknown>
  const isoDir = place.at('support', 'iso')
  contract('rest-isolated-setup', await ok(get('/api/isolated/setup')))
  contract('rest-isolated-setup-confirm', await refused(call('PUT', '/api/isolated/setup', { field: 'isolated', setTo: true }), 403))
  contract('rest-isolated-setup-wrong', await refused(call('PUT', '/api/isolated/setup', { field: 'isolatedLocalNetwork', setTo: 'yes' }), 400))
  contract('rest-isolated-setup-local-network-confirm', await refused(call('PUT', '/api/isolated/setup', { field: 'isolatedLocalNetwork', setTo: true }), 403))
  // The server's own command (iso/command.ts): turning it on asks, with the server's words.
  contract('rest-isolated-setup-command-confirm', await refused(call('PUT', '/api/isolated/setup', { field: 'isolatedCommand', setTo: true }), 403))
  // "Tell agents about it" (iso/note.ts): the same, with its own words.
  contract('rest-isolated-setup-note-confirm', await refused(call('PUT', '/api/isolated/setup', { field: 'isolatedNote', setTo: true }), 403))
  // The third choice of what agents are told: what it needs first, its own words, and the choice as it then shows.
  contract('rest-isolated-setup-note-always-needs', await refused(call('PUT', '/api/isolated/setup', { field: 'isolatedNoteMode', setTo: 'always' }), 409))
  try {
    Object.assign(s, { isolated: true, isolatedCommand: true })
    contract('rest-isolated-setup-note-always-confirm', await refused(call('PUT', '/api/isolated/setup', { field: 'isolatedNoteMode', setTo: 'always' }), 403))
    // Read with isolated sessions off, so the fixture is the same with and without Claude Code on the machine.
    delete s.isolated
    delete s.isolatedCommand
    Object.assign(s, { isolatedNote: true, isolatedNoteMode: 'always' })
    contract('rest-isolated-setup-note-always', await ok(get('/api/isolated/setup')))
  } finally {
    for (const k of ['isolated', 'isolatedCommand', 'isolatedNote', 'isolatedNoteMode']) delete s[k]
  }
  // How many `hypernova isolated run` may have running at once (iso/limit.ts): the stops, set to one of them, and refused to any other.
  try {
    contract('rest-isolated-setup-limit', await ok(call('PUT', '/api/isolated/setup', { field: 'isolatedCommandLimit', setTo: 3 })))
    contract('rest-isolated-setup-limit-wrong', await refused(call('PUT', '/api/isolated/setup', { field: 'isolatedCommandLimit', setTo: 4 }), 400))
  } finally {
    delete s.isolatedCommandLimit
  }
  // An older app's port list: there's none any more, and nothing is stored.
  contract('rest-isolated-setup-ports-gone', await refused(call('PUT', '/api/isolated/setup', { field: 'isolatedHostPorts', setTo: [1883], sure: true }), 400))
  try {
    contract('rest-isolated-setup-local-network', await ok(call('PUT', '/api/isolated/setup', { field: 'isolatedLocalNetwork', setTo: true, sure: true })))
    contract('rest-isolated-image-source', await refused(post('/api/isolated/image', { sure: true }), 409))
    // A start with the image there but no sign-in token: refused before anything runs.
    writeFileSync(join(isoDir, 'image.json'), JSON.stringify({ id: `sha256:${'a'.repeat(64)}`, builtTime: 1, from: '/opt/server' }))
    s.isolated = true
    contract('rest-sessions-isolated-token-missing', await refused(post('/api/chats', { prompt: 'Fix it', workspacePath: cwd, isIsolated: true, confirmIsolated: true }), 409))
  } finally {
    delete s.isolated
    delete s.isolatedLocalNetwork
    rmSync(join(isoDir, 'image.json'), { force: true })
  }
  // The starts that wait for a place (iso/queue.ts): the list the apps show, one taken out, and one that isn't there.
  const { enqueue, queued, unqueue } = await import('../src/iso/queue.ts')
  const waiting = enqueue({ folder: cwd, reads: [], minutes: 30, task: 'Tidy the parser\nand then the tests.' }, T)
  contract('rest-isolated-queue', await ok(get('/api/isolated/queue')))
  contract('rest-isolated-queue-remove', await ok(post(`/api/isolated/queue/${waiting.id}/remove`, {})))
  contract('rest-isolated-queue-remove-unknown', await refused(post(`/api/isolated/queue/${waiting.id}/remove`, {}), 404))
  for (const x of queued()) unqueue(x.id)
  // An end check as the server keeps it, with two files moved out.
  const app = join(place.home, 'Projects', 'app')
  const q = join(isoDir, 'quarantine', 'k3vq81xz0p', '0')
  mkdirSync(join(q, '.claude', 'skills', 'tidy'), { recursive: true })
  mkdirSync(join(app, '.claude'), { recursive: true })
  writeFileSync(join(q, '.mcp.json'), '{"mcpServers":{}}\n')
  writeFileSync(join(q, '.claude', 'skills', 'tidy', 'SKILL.md'), '---\nname: tidy\n---\n')
  writeFileSync(join(isoDir, 'checks.json'), JSON.stringify([{
    ref: 'k3vq81xz0p', sessionIds: [ISOLATED], endedTime: 1793476377000, why: 'ended',
    folders: [{ path: app, quarantine: q, quarantined: [{ path: '.mcp.json', what: 'changed' }, { path: '.claude/skills/tidy/SKILL.md', what: 'new' }],
      restored: ['.mcp.json'], stripped: ['bin/run'], outsideLinks: ['notes-link'], specials: [], watchedChanges: [{ path: 'Dockerfile', what: 'changed' }],
      claudeMdChanges: [{ path: 'CLAUDE.md', what: 'changed' }], cut: false }],
  }]))
  contract('rest-isolated-checks', await ok(get(`/api/chats/${ISOLATED}/isolated-checks`)))
  const at = `/api/chats/${ISOLATED}/isolated-checks/k3vq81xz0p/restore`
  contract('rest-isolated-restore-confirm', await refused(post(at, { directory: app, location: '.claude/skills/tidy/SKILL.md' }), 403))
  contract('rest-isolated-restore', await ok(post(at, { directory: app, location: '.claude/skills/tidy/SKILL.md', sure: true })))
  contract('rest-isolated-restore-refused', await refused(post(at, { directory: app, location: '.claude/skills/tidy/SKILL.md', sure: true }), 409))
  contract('rest-isolated-check-missing', await refused(post(`/api/chats/${ISOLATED}/isolated-checks/nothere000/restore`, { directory: app, location: '.mcp.json', sure: true }), 404))
  rmSync(join(isoDir, 'checks.json'), { force: true })
})

// Review changes and Bring back (docs/PROTOCOL.md, "Review and bring back"): the copy's commits since its start and what it hasn't committed,
// one file's diff, the patch, and the ways back with their asks and refusals.
test('isolated sessions: review a copy, its diffs and its patch, and bring its work back', { skip: ISOLATED_LINUX_ONLY }, async () => {
  mkdirSync(join(reviewCopy, 'migrations'), { recursive: true })
  writeFileSync(join(reviewCopy, 'invoice.ts'), 'export const total = (a: number, b: number, tax = 0) => a + b + tax\n')
  writeFileSync(join(reviewCopy, 'migrations', '0002.sql'), 'alter table invoice add column tax int;\n')
  dated(reviewCopy, 'add', '-A')
  dated(reviewCopy, 'commit', '-qm', 'feat: tax on an invoice')
  writeFileSync(join(reviewCopy, 'notes.md'), 'Left to do: the credit note.\n')
  const at = `/api/chats/${REVIEWED}/isolated-review`
  const review = await ok(get(at))
  contract('rest-isolated-review', review)
  contract('rest-isolated-review-diff', await ok(get(`${at}/diff?part=committed&location=invoice.ts`)))
  contract('rest-isolated-review-diff-new', await ok(get(`${at}/diff?part=uncommitted&location=notes.md`)))
  contract('rest-isolated-review-diff-unknown', await refused(get(`${at}/diff?part=uncommitted&location=invoice.ts`), 404))
  contract('rest-isolated-review-not-isolated', await refused(get('/api/chats/0c1d2e3f-4a5b-4c6d-8e7f-0a1b2c3d4e5f/isolated-review'), 404))
  const head = review.head
  contract('rest-isolated-bring-ask', await refused(post(`${at}/bring`, { how: 'apply', folder: reviewReal, head }), 403))
  // A change of their own in a file the work changes: refused, naming it.
  writeFileSync(join(reviewReal, 'invoice.ts'), '// mine\n')
  contract('rest-isolated-bring-dirty', await refused(post(`${at}/bring`, { how: 'apply', folder: reviewReal, head, sure: true }), 409))
  dated(reviewReal, 'checkout', '-q', '--', 'invoice.ts')
  contract('rest-isolated-bring-moved', await refused(post(`${at}/bring`, { how: 'apply', folder: reviewReal, head: '0123456789ab', sure: true }), 409))
  contract('rest-isolated-bring-branch', await ok(post(`${at}/bring`, { how: 'branch', folder: reviewReal, branch: 'tax', head, sure: true })))
  contract('rest-isolated-bring-branch-exists', await refused(post(`${at}/bring`, { how: 'branch', folder: reviewReal, branch: 'tax', head, sure: true }), 409))
  // The commit it makes is dated now, so a fixed date for its id to be the same each time.
  process.env.GIT_COMMITTER_DATE = '2027-01-15T08:00:00Z'
  try {
    contract('rest-isolated-bring-apply', await ok(post(`${at}/bring`, { how: 'apply', folder: reviewReal, head, sure: true })))
  } finally {
    delete process.env.GIT_COMMITTER_DATE
  }
  const patch = await ok(post(`${at}/patch`, {}))
  assert.equal(patch.files, 1)
  assert.ok(patch.path.endsWith('uncommitted.patch'))
  contract('rest-isolated-review-patch', patch)
})

// Saved accounts (docs/PROTOCOL.md, "Saved accounts"): the list, a save, the switch's ask and its answer, and two refusals. The sign-ins are fakes in this
// test's own Claude Code folder, put back after; an account's id is random, so it is named by its place in the list before it is compared.
test('saved accounts: the list, save, the switch asks first and then swaps, and the refusals', async () => {
  const credsFile = join(place.claude!, '.credentials.json')
  const configFile = join(place.claude!, '.claude.json')
  const configWas = existsSync(configFile) ? readFileSync(configFile, 'utf8') : null
  const signIn = (who: string) => {
    writeFileSync(credsFile, JSON.stringify({ claudeAiOauth: { accessToken: `sk-ant-oat01-FAKE-${who}-a`, refreshToken: `sk-ant-ort01-FAKE-${who}-r`, expiresAt: 4102444800000, scopes: ['user:inference'], subscriptionType: 'pro' } }))
    chmodSync(credsFile, 0o600)
    const config = configWas === null ? {} : JSON.parse(configWas)
    config.oauthAccount = { accountUuid: `${who}-uuid`, emailAddress: `${who}@example.com` }
    writeFileSync(configFile, JSON.stringify(config, null, 2) + '\n')
  }
  const ids = new Map<string, string>()
  // How many sessions run depends on the tests that ran before this one: the fixtures say 2.
  // Codex is listed only where it's installed, which is the machine's business: the fixtures have Claude Code's alone.
  const stable = (v: unknown): unknown => JSON.parse(JSON.stringify(v, (k, x) => (k === 'engines' && Array.isArray(x) ? x.filter((e) => e.engine !== 'codex') : x))
    .replace(/"([0-9a-f]{12})"/g, (_, id: string) => `"${ids.get(id) ?? (ids.set(id, `account${ids.size + 1}`.padEnd(12, '0')), ids.get(id))}"`)
    .replace(/"running":\d+/g, '"running":2')
    .replace(/(\d+ Claude Code sessions are running\.|1 Claude Code session is running\.|No Claude Code session is running now\.) (They change account|A session started later)[^"]*/g,
      '2 Claude Code sessions are running. They change account the next time they renew their sign-in or start again; none is stopped or restarted.'))
  try {
    signIn('home')
    contract('rest-accounts-list', stable(await ok(get('/api/accounts'))))
    contract('rest-accounts-save', stable(await ok(post('/api/accounts/claude/save', { name: 'Home' }))))
    signIn('work')
    await ok(post('/api/accounts/claude/save', { name: 'Work' }))
    contract('rest-accounts-refused-name-taken', stable(await refused(post('/api/accounts/claude/rename', { account: 'Work', name: 'home' }), 409)))
    contract('rest-accounts-refused-live', stable(await refused(post('/api/accounts/claude/remove', { account: 'Work' }), 409)))
    contract('rest-accounts-switch-ask', stable(await refused(post('/api/accounts/claude/switch', { account: 'Home' }), 403)))
    contract('rest-accounts-switch-done', stable(await ok(post('/api/accounts/claude/switch', { account: 'Home', sure: true }))))
  } finally {
    rmSync(credsFile, { force: true })
    if (configWas === null) rmSync(configFile, { force: true })
    else writeFileSync(configFile, configWas)
    rmSync(place.at('support', 'logins'), { recursive: true, force: true })
  }
})

test('every fixture is one this file checks (none left over from a message that went)', (t) => {
  if (mismatched) return t.skip('a fixture above did not match')
  if (UPDATE) {
    for (const f of readdirSync(FIXTURES)) {
      const name = f.slice(0, -5)
      if (f.endsWith('.json') && !checked.has(name) && !(ISOLATED_LINUX_ONLY && isolatedFixture(name))) rmSync(join(FIXTURES, f))
    }
    return
  }
  const files = readdirSync(FIXTURES).filter((f) => f.endsWith('.json')).map((f) => f.slice(0, -5))
    .filter((name) => !(ISOLATED_LINUX_ONLY && isolatedFixture(name))).sort()
  assert.deepEqual(files, [...checked].sort())
})
