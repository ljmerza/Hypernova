// The whole daemon without the SDK: proves, against the real daemon, the rules a phone relies on while
// the Agent SDK isn't installed, and that it is picked up without a restart once it appears.
//
// It runs only where the daemon's sources are: the daemon's folder is two folders up from this file's
// own folder, and it is there when that folder holds src/main.ts. Anywhere else every test is skipped
// and NOTHING is made or started: all the work is inside hooks and tests that return at once when
// skipped. The Claude Code it meets is a /bin/sh stand-in written into the scratch folder; the only
// process ever signalled is the daemon this file started.

import assert from 'node:assert/strict'
import { spawn, type ChildProcess } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import {
  chmodSync,
  cpSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  realpathSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from 'node:fs'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { after, before, test } from 'node:test'
import { fileURLToPath } from 'node:url'

const DAEMON = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
const RUNS = existsSync(join(DAEMON, 'src', 'main.ts'))
const SKIP = RUNS ? false : `no daemon sources here (${join(DAEMON, 'src', 'main.ts')} is missing)`
const OPTS = { skip: SKIP, timeout: 60_000 }

const SDK = '@anthropic-ai/claude-agent-sdk'
const SDK_MISSING_WORDS = 'Claude Code’s SDK isn’t installed'
/** The protocol version every request to a route under /api/ carries (header `Protocol`). */
const PROTOCOL = '2'

type Scene = {
  scratch: string
  copy: string
  realModules: string
  pinned: string
  standin: string
  project: string
  sessionId: string
  laterMessageId: string
  apiPort: number
  localPort: number
  support: string
  logs: string
  token: string
  daemon: ChildProcess
  output: string[]
}

let world: Scene | undefined
let scratchToRemove: string | undefined
let started: ChildProcess | undefined

function unusedPort(): Promise<number> {
  return new Promise((resolvePort, reject) => {
    const server = createServer()
    server.once('error', reject)
    server.listen(0, '127.0.0.1', () => {
      const address = server.address()
      const port = typeof address === 'object' && address !== null ? address.port : 0
      server.close(() => resolvePort(port))
    })
  })
}

const pause = (ms: number) => new Promise((done) => setTimeout(done, ms))
const exited = (child: ChildProcess) => child.exitCode !== null || child.signalCode !== null

function shown(w: Scene): string {
  return `\n--- daemon output ---\n${w.output.join('')}\n---`
}

/** A copy of the daemon whose node_modules links every installed package except the SDK. */
function copyWithoutSdk(scratch: string): { copy: string; realModules: string } {
  const copy = join(scratch, 'daemon')
  mkdirSync(copy)
  cpSync(join(DAEMON, 'src'), join(copy, 'src'), { recursive: true })
  for (const file of ['package.json', 'package-lock.json']) cpSync(join(DAEMON, file), join(copy, file))

  const realModules = realpathSync(join(DAEMON, 'node_modules'))
  const modules = join(copy, 'node_modules')
  mkdirSync(modules)
  for (const name of readdirSync(realModules)) {
    if (name.startsWith('.')) continue
    if (name.startsWith('@')) {
      mkdirSync(join(modules, name))
      for (const inner of readdirSync(join(realModules, name))) {
        if (inner.startsWith('.')) continue
        if (`${name}/${inner}`.startsWith(SDK)) continue // the SDK and its builds for each system
        symlinkSync(join(realModules, name, inner), join(modules, name, inner), 'dir')
      }
    } else {
      symlinkSync(join(realModules, name), join(modules, name), 'dir')
    }
  }
  assert.equal(existsSync(join(modules, ...SDK.split('/'))), false, 'the copy has no SDK')
  return { copy, realModules }
}

function writeStandin(scratch: string): string {
  const standin = join(scratch, 'cc-standin')
  writeFileSync(
    standin,
    [
      '#!/bin/sh',
      '# A stand-in for Claude Code written by the no-SDK test. It runs nothing else.',
      'if [ "$1" = "--version" ]; then',
      '  echo "9.9.9 (Claude Code)"',
      '  exit 0',
      'fi',
      'if [ "$1" = "auth" ] && [ "$2" = "status" ] && [ "$3" = "--json" ]; then',
      `  echo '{"loggedIn":false,"authMethod":"none","apiProvider":"firstParty"}'`,
      '  exit 1',
      'fi',
      'exit 0',
      '',
    ].join('\n'),
  )
  chmodSync(standin, 0o755)
  return standin
}

/** A conversation the daemon finds at start: a person's message, Claude's answer, a second message. */
function writeConversation(home: string, claude: string): { project: string; sessionId: string; laterMessageId: string } {
  mkdirSync(join(home, 'Programming', 'lexer'), { recursive: true })
  const project = join(realpathSync(join(home, 'Programming')), 'lexer')
  const sessionId = randomUUID()
  const folder = join(claude, 'projects', 'lexer-folder')
  mkdirSync(folder, { recursive: true })

  const base = () => ({
    uuid: randomUUID(),
    timestamp: new Date().toISOString(),
    sessionId,
    cwd: project,
    isSidechain: false,
    userType: 'external',
    version: '2.1.330',
  })
  const first = { ...base(), type: 'user', message: { role: 'user', content: 'Why does the lexer drop the last token?' } }
  const answer = {
    ...base(),
    type: 'assistant',
    message: {
      id: `msg_${randomUUID().replaceAll('-', '')}`,
      type: 'message',
      role: 'assistant',
      model: 'claude-opus-5-5',
      content: [{ type: 'text', text: 'The loop stops one character early.' }],
      usage: { input_tokens: 1, output_tokens: 1 },
    },
  }
  const second = { ...base(), type: 'user', message: { role: 'user', content: 'Then fix the loop bound, please.' } }
  const entries = [
    { ...first, parentUuid: null },
    { ...answer, parentUuid: first.uuid },
    { ...second, parentUuid: answer.uuid },
  ]
  writeFileSync(join(folder, `${sessionId}.jsonl`), entries.map((e) => JSON.stringify(e)).join('\n') + '\n')
  return { project, sessionId, laterMessageId: second.uuid }
}

async function waitReady(w: Scene): Promise<void> {
  const deadline = Date.now() + 15_000
  while (Date.now() < deadline) {
    if (exited(w.daemon)) assert.fail(`the daemon exited before it was ready${shown(w)}`)
    try {
      const response = await fetch(`http://127.0.0.1:${w.apiPort}/v1/health`, { signal: AbortSignal.timeout(1_000) })
      await response.body?.cancel()
      if (response.status === 200 && existsSync(join(w.support, 'admin-token'))) return
    } catch {
      // Not listening yet.
    }
    await pause(150)
  }
  assert.fail(`the daemon wasn’t ready within 15 s${shown(w)}`)
}

async function call(w: Scene, method: string, path: string, body?: unknown): Promise<{ status: number; json: any }> {
  const headers: Record<string, string> = { authorization: `Bearer ${w.token}` }
  if (body !== undefined) headers['content-type'] = 'application/json'
  if (path.startsWith('/api/')) headers['protocol'] = PROTOCOL
  const response = await fetch(`http://127.0.0.1:${w.localPort}${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(20_000),
  })
  const text = await response.text()
  let json: any = null
  try {
    json = text === '' ? null : JSON.parse(text)
  } catch {
    json = { unparsed: text }
  }
  return { status: response.status, json }
}

/** True when `needle` appears as a string anywhere inside `value`. */
function mentions(value: unknown, needle: string): boolean {
  if (typeof value === 'string') return value === needle
  if (Array.isArray(value)) return value.some((v) => mentions(v, needle))
  if (typeof value === 'object' && value !== null) return Object.values(value).some((v) => mentions(v, needle))
  return false
}

/** The overview's chats (`chats`), as a list. */
function chatsOf(overview: any): any[] {
  const chats = overview?.chats
  if (Array.isArray(chats)) return chats
  if (typeof chats === 'object' && chats !== null) return Object.values(chats)
  return []
}

function assertSdkMissing(w: Scene, what: string, answer: { status: number; json: any }): void {
  const detail = `${what}: ${JSON.stringify(answer.json)}${shown(w)}`
  assert.equal(answer.status, 409, detail)
  assert.equal(answer.json?.refusal?.cause, 'agent_kit_absent', detail)
  assert.ok(String(answer.json?.refusal?.sentence).includes(SDK_MISSING_WORDS), detail)
}

function need(): Scene {
  assert.ok(world, 'the daemon was started')
  return world
}

before(async () => {
  if (!RUNS) return
  const scratch = mkdtempSync(join(realpathSync(tmpdir()), 'hn-no-sdk-e2e-'))
  scratchToRemove = scratch
  const { copy, realModules } = copyWithoutSdk(scratch)

  const lock = JSON.parse(readFileSync(join(copy, 'package-lock.json'), 'utf8'))
  const pinned = lock?.packages?.[`node_modules/${SDK}`]?.version
  assert.equal(typeof pinned, 'string', 'the lockfile pins the SDK')
  writeFileSync(join(copy, 'sdk-version'), `${pinned}\n`)

  const standin = writeStandin(scratch)
  const home = join(scratch, 'home')
  const claude = join(scratch, 'claude')
  const support = join(scratch, 'support')
  const logs = join(scratch, 'logs')
  for (const dir of [home, claude, support, logs]) mkdirSync(dir, { recursive: true })
  const conversation = writeConversation(home, claude)

  const apiPort = await unusedPort()
  let localPort = await unusedPort()
  while (localPort === apiPort) localPort = await unusedPort()

  const output: string[] = []
  const daemon = spawn(process.execPath, [join(copy, 'src', 'main.ts')], {
    cwd: copy,
    stdio: ['ignore', 'pipe', 'pipe'],
    env: {
      PATH: '/usr/bin:/bin',
      HOME: home,
      ZDOTDIR: home,
      TMPDIR: process.env.TMPDIR ?? '/tmp',
      LANG: 'en_US.UTF-8',
      CLAUDE_CONFIG_DIR: claude,
      CLAUDE_BIN: standin,
      HYPERNOVA_SUPPORT: support,
      HYPERNOVA_LOGS: logs,
      HYPERNOVA_API_PORT: String(apiPort),
      HYPERNOVA_LOCAL_PORT: String(localPort),
      HYPERNOVA_LAN_PORT: '0',
      HYPERNOVA_NO_DEV_APK: '1',
    },
  })
  started = daemon
  daemon.stdout?.on('data', (chunk: Buffer) => output.push(chunk.toString()))
  daemon.stderr?.on('data', (chunk: Buffer) => output.push(chunk.toString()))

  const w: Scene = {
    scratch,
    copy,
    realModules,
    pinned,
    standin,
    ...conversation,
    apiPort,
    localPort,
    support,
    logs,
    token: '',
    daemon,
    output,
  }
  await waitReady(w)
  w.token = readFileSync(join(support, 'admin-token'), 'utf8').trim()
  world = w
})

after(async () => {
  const child = started
  if (child && !exited(child)) {
    const gone = new Promise<void>((done) => child.once('exit', () => done()))
    child.kill('SIGTERM') // only the daemon this file started
    const inTime = await Promise.race([gone.then(() => true), pause(5_000).then(() => false)])
    if (!inTime && !exited(child)) {
      child.kill('SIGKILL')
      await Promise.race([gone, pause(2_000)])
    }
  }
  if (scratchToRemove) rmSync(scratchToRemove, { recursive: true, force: true })
})

test('the daemon starts and serves without the SDK', OPTS, async () => {
  const w = need()
  const response = await fetch(`http://127.0.0.1:${w.apiPort}/v1/health`, { signal: AbortSignal.timeout(5_000) })
  await response.body?.cancel()
  assert.equal(response.status, 200, shown(w))
})

test('it says the SDK isn’t there', OPTS, async () => {
  const w = need()
  const status = await call(w, 'GET', '/local/status')
  assert.equal(status.status, 200, shown(w))
  assert.deepEqual(status.json?.claude?.sdk, { installed: false, version: null, wanted: w.pinned }, shown(w))
  assert.equal(status.json?.claude?.path, w.standin, shown(w))

  const overview = await call(w, 'GET', '/api/overview')
  assert.equal(overview.status, 200, shown(w))
  assert.equal(overview.json?.claude?.present, true, shown(w))
  assert.equal(overview.json?.claude?.hasAgentKit, false, shown(w))
})

test('what runs through the SDK is refused with 409 agent_kit_absent, and nothing is made', OPTS, async () => {
  const w = need()

  // The conversation found at start (the daemon may still be reading transcripts: wait a little).
  let original: any
  for (let i = 0; i < 50 && original === undefined; i++) {
    const overview = await call(w, 'GET', '/api/overview')
    original = chatsOf(overview.json).find((s) => mentions(s, w.sessionId))
    if (original === undefined) await pause(200)
  }
  assert.ok(original, `the conversation was found at start${shown(w)}`)
  const chatRef: string = typeof original.ref === 'string' ? original.ref : w.sessionId

  const shortcuts = await call(w, 'GET', `/api/shortcuts?workspace=${encodeURIComponent(w.project)}`)
  assertSdkMissing(w, 'the "/" list', shortcuts)

  const chat = await call(w, 'POST', '/api/chats', {
    workspacePath: w.project,
    prompt: '[Hypernova test] this must be refused before anything starts',
  })
  assertSdkMissing(w, 'a new session', chat)

  const rewind = await call(w, 'POST', `/api/chats/${encodeURIComponent(chatRef)}/go-back`, {
    postRef: w.laterMessageId,
  })
  assertSdkMissing(w, 'Rewind', rewind)

  // Nothing was made: the only session in the folder is the conversation that was there.
  const after = await call(w, 'GET', '/api/overview')
  const inFolder = chatsOf(after.json).filter((s) => mentions(s, w.project))
  assert.equal(inFolder.length, 1, `${JSON.stringify(inFolder)}${shown(w)}`)
  assert.ok(mentions(inFolder[0], w.sessionId), shown(w))

  const health = await fetch(`http://127.0.0.1:${w.apiPort}/v1/health`, { signal: AbortSignal.timeout(5_000) })
  await health.body?.cancel()
  assert.equal(health.status, 200, shown(w))

  const logFile = join(w.logs, 'daemon.log')
  const log = existsSync(logFile) ? readFileSync(logFile, 'utf8').toLowerCase() : ''
  assert.ok(!log.includes('uncaught'), `the log has "uncaught"${shown(w)}`)
  assert.ok(!log.includes('unhandled rejection'), `the log has "unhandled rejection"${shown(w)}`)
})

test('once the SDK appears it is picked up within 8 s, with no restart', OPTS, async () => {
  const w = need()
  const real = join(w.realModules, ...SDK.split('/'))
  assert.ok(existsSync(real), 'the daemon’s own node_modules has the SDK')
  const scope = join(w.copy, 'node_modules', SDK.split('/')[0]!)
  mkdirSync(scope, { recursive: true })
  symlinkSync(real, join(w.copy, 'node_modules', ...SDK.split('/')), 'dir')

  const pid = w.daemon.pid
  const deadline = Date.now() + 8_000
  let last: unknown
  for (;;) {
    const status = await call(w, 'GET', '/local/status')
    last = status.json?.claude?.sdk
    if (
      typeof last === 'object' &&
      last !== null &&
      (last as any).installed === true &&
      (last as any).version === w.pinned &&
      (last as any).wanted === w.pinned
    ) {
      break
    }
    if (Date.now() >= deadline) assert.fail(`still ${JSON.stringify(last)} after 8 s${shown(w)}`)
    await pause(250)
  }
  assert.deepEqual(last, { installed: true, version: w.pinned, wanted: w.pinned })
  assert.equal(exited(w.daemon), false, 'no restart')
  assert.equal(w.daemon.pid, pid)

  const overview = await call(w, 'GET', '/api/overview')
  assert.equal(overview.json?.claude?.hasAgentKit, true, shown(w))
})
