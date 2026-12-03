import { scratch } from './env.ts'
import fs from 'node:fs'
import net from 'node:net'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { after } from 'node:test'
import { spawn } from 'node:child_process'
import { FRAME_BYTES, FRAME_JSON, FrameReader, packFrame, packJson, socketPathOf, metaPathOf, startKeeper, freshKeeperId } from '../../src/termkeep/wire.ts'
import type { KeeperSpec } from '../../src/termkeep/wire.ts'

export { scratch }
export const here = path.dirname(fileURLToPath(import.meta.url))
export const fixture = path.join(here, 'fixtures', 'agent.mjs')
export const workDir = path.join(here, '..', '..', 'src', 'termkeep')
export const sleep = (ms: number) => new Promise<void>(r => setTimeout(r, ms))

const started: number[] = []
after(() => {
  for (const pid of started) try { process.kill(pid, 'SIGKILL') } catch {}
})

export function alive(pid: number): boolean {
  try { process.kill(pid, 0); return true } catch { return false }
}

export async function until<T>(f: () => T | Promise<T>, ms = 5000, what = 'condition'): Promise<NonNullable<T>> {
  const t0 = Date.now()
  for (;;) {
    const v = await f()
    if (v) return v as NonNullable<T>
    if (Date.now() - t0 > ms) throw new Error(`timed out waiting for ${what}`)
    await sleep(20)
  }
}

let n = 0
export function tmpFile(name: string): string {
  return path.join(scratch, `${++n}-${name}`)
}

export function events(file: string): any[] {
  try {
    return fs.readFileSync(file, 'utf8').split('\n').filter(Boolean).map(l => JSON.parse(l))
  } catch {
    return []
  }
}

/** An executable wrapper script, so a program can have a chosen name (like `claude`). */
export function wrapper(name: string, mode: string, opts: object = {}): string {
  const dir = path.join(scratch, `bin-${++n}`)
  fs.mkdirSync(dir, { recursive: true })
  const f = path.join(dir, name)
  fs.writeFileSync(f, `#!/bin/sh\nexec "${process.execPath}" "${fixture}" ${mode} '${JSON.stringify(opts)}' "$@"\n`, { mode: 0o755 })
  return f
}

export function agentSpec(mode: string, opts: object = {}, over: Partial<KeeperSpec> = {}): KeeperSpec {
  const id = freshKeeperId()
  return {
    id, cwd: scratch, file: process.execPath, args: [fixture, mode, JSON.stringify(opts)],
    env: { PATH: process.env.PATH ?? '/usr/bin:/bin', HOME: process.env.HOME ?? '/tmp', TERM: 'xterm-256color', LANG: 'en_US.UTF-8' },
    cols: 100, rows: 30, origin: 'hypernova', sessionId: null, terminal: { app: null }, waitForTty: false, autoTrust: false,
    ...over,
  }
}

export async function launch(spec: KeeperSpec): Promise<{ id: string; pid: number; spec: KeeperSpec }> {
  const pid = startKeeper(spec)
  if (!pid) throw new Error('keeper did not start')
  started.push(pid)
  // the meta file is written once the socket is listening
  await until(() => fs.existsSync(metaPathOf(spec.id)), 5000, 'keeper socket')
  return { id: spec.id, pid, spec }
}

export class HolderPeer {
  sock: net.Socket
  messages: any[] = []
  raw = ''
  order: any[] = [] // everything in arrival order: {raw} or a message
  closed = false
  private reader: FrameReader

  constructor(sock: net.Socket) {
    this.sock = sock
    this.reader = new FrameReader((type, payload) => {
      if (type === FRAME_BYTES) {
        const s = payload.toString('utf8')
        this.raw += s
        this.order.push({ raw: s })
      } else if (type === FRAME_JSON) {
        const m = JSON.parse(payload.toString('utf8'))
        this.messages.push(m)
        this.order.push(m)
      }
    })
    sock.on('data', (c: Buffer) => this.reader.push(c))
    sock.on('error', () => {})
    sock.on('close', () => { this.closed = true })
  }

  static async connect(id: string): Promise<HolderPeer> {
    const sock = await new Promise<net.Socket>((resolve, reject) => {
      const s = net.connect(socketPathOf(id))
      s.once('connect', () => resolve(s))
      s.once('error', reject)
    })
    return new HolderPeer(sock)
  }

  static async open(id: string, hello: object): Promise<HolderPeer> {
    const c = await HolderPeer.connect(id)
    c.send({ t: 'hello', v: 1, ...hello })
    await c.next('hello')
    return c
  }

  send(o: object): void { this.sock.write(packJson(o)) }
  bytes(s: string | Buffer): void { this.sock.write(packFrame(FRAME_BYTES, s)) }

  find(t: string, pred: (m: any) => boolean = () => true): any {
    return this.messages.find(m => m.t === t && pred(m))
  }

  async next(t: string, pred: (m: any) => boolean = () => true, ms = 5000): Promise<any> {
    return until(() => this.find(t, pred), ms, `message ${t}`)
  }

  /** Wait for a message of type t that arrives after now. */
  async fresh(t: string, pred: (m: any) => boolean = () => true, ms = 5000): Promise<any> {
    const skip = new Set(this.messages)
    return until(() => this.messages.find(m => !skip.has(m) && m.t === t && pred(m)), ms, `fresh ${t}`)
  }

  async output(re: RegExp | string, ms = 5000): Promise<string> {
    const test = (s: string) => (typeof re === 'string' ? s.includes(re) : re.test(s))
    await until(() => test(this.seen()), ms, `output ${re}`)
    return this.seen()
  }

  /** Snapshot data and live output so far. */
  seen(): string {
    return this.messages.filter(m => m.t === 'snapshot').map(m => m.data).join('') + this.raw
  }

  lastState(): any {
    for (let i = this.messages.length - 1; i >= 0; i--) {
      const m = this.messages[i]
      if (m.t === 'state' || m.t === 'hello') return m
    }
    return null
  }

  async request(o: any, answer: string, ms = 20000): Promise<any> {
    const rid = o.id ?? Math.random().toString(36).slice(2)
    this.send({ ...o, id: rid })
    return this.next(answer, m => m.id === rid, ms)
  }

  async screen(): Promise<string> {
    const skip = new Set(this.messages)
    this.send({ t: 'screen' })
    const m = await until(() => this.messages.find(x => !skip.has(x) && x.t === 'screen'), 5000, 'screen')
    return m.text
  }

  close(): void { this.sock.destroy() }
}

export async function waitGone(pid: number, ms = 8000): Promise<void> {
  await until(() => !alive(pid), ms, `pid ${pid} to exit`)
}

// ---------------------------------------------------------------------------
// Running hn

export const hnScript = path.join(workDir, 'hn.ts')

const ptys: PtyRun[] = []
after(() => { for (const r of ptys) r.kill() })

export class PtyRun {
  private rawOut = ''
  /** Output with the terminal's own LF -> CRLF translation undone. */
  get out(): string { return this.rawOut.replace(/\r\r\n/g, '\r\n') }
  code: number | null = null
  signal: number | null = null
  p: any
  constructor(p: any) {
    this.p = p
    ptys.push(this)
    p.onData((d: string) => { this.rawOut += d })
    p.onExit((e: any) => { this.code = e.exitCode; this.signal = e.signal })
  }
  write(s: string): void { this.p.write(s) }
  async waitFor(re: RegExp | string, ms = 8000): Promise<string> {
    const test = (s: string) => (typeof re === 'string' ? s.includes(re) : re.test(s))
    await until(() => test(this.out), ms, `hn output ${re}; got ${JSON.stringify(this.out.slice(-300))}`)
    return this.out
  }
  async exited(ms = 8000): Promise<number> {
    await until(() => this.code !== null, ms, `hn to exit; output ${JSON.stringify(this.out.slice(-300))}`)
    return this.code as number
  }
  kill(): void { try { this.p.kill('SIGKILL') } catch {} }
}

export async function hnPty(args: string[], opts: { env?: Record<string, string | undefined>; cwd?: string; cols?: number; rows?: number } = {}): Promise<PtyRun> {
  const pty: any = await import('node-pty')
  const env: Record<string, string> = {}
  for (const [k, v] of Object.entries({ ...process.env, ...opts.env })) if (v !== undefined) env[k] = v
  const p = pty.spawn(process.execPath, ['--disable-warning=ExperimentalWarning', hnScript, ...args], {
    name: 'xterm-256color', cols: opts.cols ?? 100, rows: opts.rows ?? 30, cwd: opts.cwd ?? scratch, env,
  })
  return new PtyRun(p)
}

export function hnPlain(args: string[], opts: { env?: Record<string, string | undefined>; cwd?: string } = {}): Promise<{ code: number | null; stdout: string; stderr: string }> {
  return new Promise(resolve => {
    const env: Record<string, string> = {}
    for (const [k, v] of Object.entries({ ...process.env, ...opts.env })) if (v !== undefined) env[k] = v
    const child = spawn(process.execPath, ['--disable-warning=ExperimentalWarning', hnScript, ...args], {
      cwd: opts.cwd ?? scratch, env, stdio: ['ignore', 'pipe', 'pipe'],
    })
    let stdout = ''
    let stderr = ''
    child.stdout.on('data', d => { stdout += d })
    child.stderr.on('data', d => { stderr += d })
    child.on('close', code => resolve({ code, stdout, stderr }))
  })
}
