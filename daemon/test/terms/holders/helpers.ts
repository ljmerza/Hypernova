// Shared test scaffolding. Imports only Node's own modules statically: the environment must be set
// (by setup()) before anything from given/ or the module under test is imported.
import fs from 'node:fs'
import os from 'node:os'
import net from 'node:net'
import path from 'node:path'
import { EventEmitter } from 'node:events'
import { spawn, type ChildProcess } from 'node:child_process'

export const sleep = (ms: number) => new Promise<void>(r => setTimeout(r, ms))

export async function until(f: () => boolean | Promise<boolean>, ms = 8000, step = 25): Promise<boolean> {
  const end = Date.now() + ms
  for (;;) {
    if (await f()) return true
    if (Date.now() >= end) return false
    await sleep(step)
  }
}

/**
 * Waits until holder [id]'s screen (`holders.screen`) matches [re]. `started` only says the agent
 * process is up, not that it has drawn anything; a test that relies on what the stand-in printed
 * waits for the text itself.
 */
export async function screenShows(holders: any, id: string, re: RegExp, ms = 8000): Promise<boolean> {
  return until(async () => re.test((await holders.screen(id)) ?? ''), ms, 50)
}

export function pidAlive(pid: number | null | undefined): boolean {
  if (!pid) return false
  try {
    process.kill(pid, 0)
    return true
  } catch (e: any) {
    return e?.code === 'EPERM'
  }
}

/** Creates the test's folder, sets the variables the specification lists, then imports. */
export async function setup(name: string) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), `hn-${name}-`))
  const dirs = {
    root,
    support: path.join(root, 'support'),
    logs: path.join(root, 'logs'),
    agent: path.join(root, 'agent'),
    home: path.join(root, 'home'),
    work: path.join(root, 'work'),
  }
  for (const d of Object.values(dirs)) fs.mkdirSync(d, { recursive: true, mode: 0o700 })
  process.env.HYPERNOVA_SUPPORT = dirs.support
  process.env.HYPERNOVA_LOGS = dirs.logs
  process.env.HN_TEST_SUPPORT = dirs.support
  process.env.HN_TEST_LOGS = dirs.logs
  process.env.HN_TEST_AGENT = dirs.agent
  process.env.CLAUDE_CONFIG_DIR = dirs.agent
  process.env.HOME = dirs.home
  const wire = await import('../../../src/termkeep/wire.ts')
  const mod = await import('../../../src/terms/holders/holders.ts')
  return { dirs, wire, mod }
}

// ---------------------------------------------------------------------------
// Stand-in programs (never anything named claude or codex on PATH: always a full path to these).

/**
 * A Node stand-in for the agent. Records into <dir>/<name>.rec.json its argv, environment, size and
 * every byte it receives. Prints `READY <name>`. On "x" it prints `bye <name>` and exits with code 3.
 */
export function writeAgent(dir: string, name: string): { file: string; rec: string } {
  const file = path.join(dir, `${name}.mjs`)
  const rec = path.join(dir, `${name}.rec.json`)
  const src = `#!${process.execPath}
import fs from 'node:fs'
const rec = ${JSON.stringify(rec)}
const r = { argv: process.argv.slice(2), env: process.env, cwd: process.cwd(), sizes: [], input: '' }
const save = () => { fs.writeFileSync(rec + '.tmp', JSON.stringify(r)); fs.renameSync(rec + '.tmp', rec) }
const size = () => { r.sizes.push([process.stdout.columns, process.stdout.rows]); save() }
size()
process.stdout.on('resize', size)
if (process.stdin.isTTY) process.stdin.setRawMode(true)
process.stdout.write('\\x1b]0;Title of ${name}\\x07')
process.stdout.write('READY ${name}\\r\\n')
process.stdin.on('data', d => {
  const s = d.toString('latin1')
  r.input += s
  save()
  if (s.includes('x')) {
    process.stdout.write('bye ${name}\\r\\n')
    setTimeout(() => process.exit(3), 100)
  } else {
    process.stdout.write('got ' + JSON.stringify(s) + '\\r\\n')
  }
})
setInterval(() => {}, 1000)
`
  fs.writeFileSync(file, src, { mode: 0o755 })
  return { file, rec }
}

export function readRec(rec: string): { argv: string[]; env: Record<string, string>; cwd: string; sizes: [number, number][]; input: string } | null {
  try {
    return JSON.parse(fs.readFileSync(rec, 'utf8'))
  } catch {
    return null
  }
}

// ---------------------------------------------------------------------------
// A stand-in host.

export type HostCalls = {
  log: unknown[][]
  upserts: [string, Record<string, unknown>][]
  moveHeld: [string, string][]
  carry: [string, string][]
  linkCleared: [string, string][]
  setApp: string[]
  debugExit: [string, number | null][]
  debugProc: [string, readonly string[], Record<string, unknown>][]
  debugEnded: [Record<string, unknown>, number | null][]
  order: string[]
  loadPty: number
}

export function makeHost(dirs: { agent: string; home: string }, over: Record<string, any> = {}) {
  const sessions = new Map<string, any>()
  const calls: HostCalls = {
    log: [], upserts: [], moveHeld: [], carry: [], linkCleared: [], setApp: [], debugExit: [], debugProc: [],
    debugEnded: [], order: [], loadPty: 0,
  }
  const cfg: Record<string, any> = {
    claude: null as string | null,
    app: null as string | null,
    bootAt: 0,
    hidden: (cwd: string) => path.basename(cwd).startsWith('.'),
    cleared: (_a: string, _b: string) => true,
    sdk: new Set<string>(),
    codexBinary: null as string | null,
    codexSocket: null as string | null,
    threads: new Map<string, { cwd: string; started: boolean }>(),
    debug: true,
    ptyFails: false,
    providerEnv: { PROVIDER_ONLY: 'yes' } as Record<string, string>,
    ...over,
  }
  const host = {
    claudeDir: () => dirs.agent,
    homeDir: () => dirs.home,
    findClaude: () => cfg.claude,
    machineWord: () => 'server',
    terminalApp: () => cfg.app,
    setTerminalApp: (a: string) => { cfg.app = a; calls.setApp.push(a) },
    fromBeforeBoot: (ms: number) => ms < cfg.bootAt,
    isHidden: (cwd: string) => cfg.hidden(cwd),
    defaultProviderEnv: () => cfg.providerEnv,
    loadPty: async () => {
      calls.loadPty++
      if (cfg.ptyFails) throw new Error('no pty here')
      return {}
    },
    getSession: (id: string) => sessions.get(id),
    listSessions: () => [...sessions.values()],
    upsertSession: (id: string, patch: Record<string, unknown>) => {
      calls.upserts.push([id, patch])
      calls.order.push(`upsert ${id}`)
      const rec = sessions.get(id) ?? { ref: id, tty: null }
      Object.assign(rec, patch)
      sessions.set(id, rec)
      return rec
    },
    isSdk: (id: string) => cfg.sdk.has(id),
    linkCleared: (a: string, b: string) => { calls.linkCleared.push([a, b]); return cfg.cleared(a, b) },
    moveHeld: (a: string, b: string) => { calls.moveHeld.push([a, b]); calls.order.push(`moveHeld ${a} ${b}`) },
    carryClearedTitle: (a: string, b: string) => { calls.carry.push([a, b]); calls.order.push(`carry ${a} ${b}`) },
    codexBinary: () => cfg.codexBinary,
    codexSocket: () => cfg.codexSocket,
    codexReady: async () => {},
    codexThread: (id: string) => cfg.threads.get(id) ?? null,
    codexError: (status: number, code: string, message: string) => Object.assign(new Error(message), { status, code }),
    log: (...parts: unknown[]) => { calls.log.push(parts) },
    debugProc: (file: string, args: readonly string[], fields: Record<string, unknown>) => {
      if (!cfg.debug) return null
      calls.debugProc.push([file, args, fields])
      return (exit: number | null) => { calls.debugEnded.push([fields, exit]) }
    },
    debugExit: (id: string, exit: number | null) => { calls.debugExit.push([id, exit]) },
  }
  return { host, calls, cfg, sessions }
}

// ---------------------------------------------------------------------------
// A stand-in holder: a socket server at the holder's path, a meta file, and a live process of the
// test's own (a `sleep`) for its pid. It records every frame it receives.

export type Frame = { type: number; json?: any; bytes?: Buffer }

export async function fakeHolder(wire: any, opts: {
  id?: string
  meta?: Record<string, unknown>
  hello?: Record<string, unknown> | null  // null: send no hello at all
  answer?: boolean                        // answer screen/paste requests (default false: an older, silent holder)
}) {
  const id: string = opts.id ?? wire.freshKeeperId()
  const sleeper: ChildProcess = spawn('/bin/sleep', ['600'], { stdio: 'ignore' })
  await new Promise(r => sleeper.once('spawn', r))
  const frames: Frame[] = []
  const socks = new Set<net.Socket>()
  const events = new EventEmitter()
  const server = net.createServer(sock => {
    socks.add(sock)
    sock.on('error', () => {})
    sock.on('close', () => socks.delete(sock))
    const reader = new wire.FrameReader((type: number, payload: Buffer) => {
      const f: Frame = type === wire.FRAME_JSON ? { type, json: JSON.parse(payload.toString('utf8')) } : { type, bytes: payload }
      frames.push(f)
      events.emit('frame', f, sock)
      if (f.json?.t === 'hello' && opts.hello !== null) {
        sock.write(wire.packJson({ t: 'hello', v: 1, ...(opts.hello ?? {}) }))
      }
      if (opts.answer && f.json?.t === 'screen') sock.write(wire.packJson({ t: 'screen', text: `screen of ${id}`, title: '' }))
    })
    sock.on('data', (c: Buffer) => reader.push(c))
  })
  const sockPath = wire.socketPathOf(id)
  try { fs.unlinkSync(sockPath) } catch {}
  await new Promise<void>(r => server.listen(sockPath, () => r()))
  const meta = {
    v: 1, id, pid: sleeper.pid, childPid: null, cwd: '/tmp/somewhere', args: [], origin: 'hypernova', sessionId: null,
    createdAt: Date.now(), terminal: { app: null }, title: '', tty: 0, phone: 0, ...(opts.meta ?? {}),
  }
  const writeMeta = (m: Record<string, unknown>) => fs.writeFileSync(wire.metaPathOf(id), JSON.stringify(m))
  writeMeta(meta)
  return {
    id, pid: sleeper.pid!, frames, events, socks, meta, sockPath,
    writeMeta,
    /** Sends a JSON message to every connected client. */
    say(m: object) { for (const s of socks) s.write(wire.packJson(m)) },
    sayRaw(b: Buffer) { for (const s of socks) s.write(b) },
    async stop() {
      for (const s of socks) s.destroy()
      await new Promise<void>(r => server.close(() => r()))
      try { fs.unlinkSync(sockPath) } catch {}
      try { fs.unlinkSync(wire.metaPathOf(id)) } catch {}
      if (sleeper.exitCode === null && sleeper.signalCode === null) {
        sleeper.kill('SIGKILL')
        await new Promise(r => sleeper.once('exit', r))
      }
    },
    /** Its process goes away (the sleep this test started). */
    async killProcess() {
      if (sleeper.exitCode === null && sleeper.signalCode === null) {
        sleeper.kill('SIGKILL')
        await new Promise(r => sleeper.once('exit', r))
      }
    },
  }
}

// ---------------------------------------------------------------------------
// A stand-in phone socket.

export class FakePhone extends EventEmitter {
  readonly OPEN = 1
  readyState = 1
  bufferedAmount = 0
  sent: { data: string | Buffer; binary: boolean }[] = []
  closed: { code?: number; reason?: string } | null = null
  send(data: string | Buffer, opts?: { binary?: boolean }): void {
    if (this.readyState !== 1) throw new Error('sent to a phone that is not open')
    this.sent.push({ data, binary: !!opts?.binary })
  }
  close(code?: number, reason?: string): void {
    if (this.readyState !== 1) return
    this.closed = { code, reason }
    this.readyState = 3
    setImmediate(() => this.emit('close', code, reason))
  }
  /** The phone sends something. */
  type(data: string | Buffer, isBinary: boolean) {
    this.emit('message', typeof data === 'string' ? Buffer.from(data) : data, isBinary)
  }
  json(): any[] {
    return this.sent.filter(s => !s.binary).map(s => JSON.parse(String(s.data)))
  }
  bytes(): string {
    return Buffer.concat(this.sent.filter(s => s.binary).map(s => s.data as Buffer)).toString('utf8')
  }
}

/** Ends every holder a test started: through endTermAndWait, else by its pid. */
export async function endAll(holders: any, started: { id: string; pid: number | null }[]) {
  for (const s of started) {
    let ok = false
    try { ok = await holders.endTermAndWait(s.id, 6000) } catch {}
    if (s.pid && pidAlive(s.pid)) {
      await until(() => !pidAlive(s.pid), ok ? 3000 : 500)
      if (pidAlive(s.pid)) try { process.kill(s.pid, 'SIGKILL') } catch {}
    }
  }
}

/** Waits without timers (for while setTimeout is mocked): a few turns of the event loop at a time. */
export async function turns(f: () => boolean = () => true, max = 20000): Promise<boolean> {
  for (let i = 0; i < max; i++) {
    if (f()) return true
    await new Promise(r => setImmediate(r))
  }
  return f()
}
