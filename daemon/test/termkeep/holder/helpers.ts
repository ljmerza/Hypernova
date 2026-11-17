// Test helpers: start real holders through startKeeper, talk to them over their socket, clean up.
import { root, homeDir, binDir, cwdDir } from './env.ts' // first: sets HOME and the folders before host.ts loads
import fs from 'node:fs'
import net from 'node:net'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { after } from 'node:test'
import {
  startKeeper, freshKeeperId, socketPathOf, metaPathOf, specPathOf, codexBridgePathOf,
  packJson, packFrame, FrameReader, FRAME_BYTES, FRAME_JSON, type KeeperSpec,
} from '../../../src/termkeep/wire.ts'
import { supportDir, logDir, agentConfigDir } from '../../../src/termkeep/host.ts'

/** The folders, as the host module (the stand-in or the daemon's own) has them. */
export const logsDir: string = logDir
export const agentDir: string = agentConfigDir
export { root, homeDir, binDir, cwdDir, supportDir }
export { socketPathOf, metaPathOf, specPathOf, codexBridgePathOf }

const here = path.dirname(fileURLToPath(import.meta.url))
export const sleep = (ms: number): Promise<void> => new Promise(r => setTimeout(r, ms))

/** Installs a stand-in agent from test/agents/<src>.mjs as an executable at <binDir>/<name> (not on any PATH). */
export function agent(src: string, name: string = src): string {
  const body = fs.readFileSync(path.join(here, 'agents', `${src}.mjs`), 'utf8').replace(/^#!.*\n/, '')
  const dest = path.join(binDir, name)
  if (!fs.existsSync(dest)) {
    fs.writeFileSync(dest, `#!${process.execPath}\n${body}`, { mode: 0o755 })
  }
  return dest
}

export function agentEnvFor(extra: Record<string, string> = {}): Record<string, string> {
  return { PATH: '/usr/bin:/bin', HOME: homeDir, LANG: 'en_US.UTF-8', TERM: 'xterm-256color', ...extra }
}

export function makeSpec(over: Partial<KeeperSpec> = {}): KeeperSpec {
  return {
    id: freshKeeperId(),
    cwd: cwdDir,
    file: agent('basic'),
    args: [],
    env: agentEnvFor(),
    cols: 100,
    rows: 30,
    origin: 'hypernova',
    sessionId: null,
    terminal: { app: null },
    waitForTty: false,
    autoTrust: false,
    ...over,
  }
}

export function alive(pid: number | null | undefined): boolean {
  if (!pid) return false
  try {
    process.kill(pid, 0)
    return true
  } catch {
    return false
  }
}

export async function until<T>(f: () => T | Promise<T>, ms = 10000, what = 'condition', step = 20): Promise<NonNullable<T>> {
  const t0 = Date.now()
  for (;;) {
    const v = await f()
    if (v) return v as NonNullable<T>
    if (Date.now() - t0 > ms) throw new Error(`timed out after ${ms} ms waiting for ${what}`)
    await sleep(step)
  }
}

// Every holder and agent pid seen, so nothing outlives the test file.
const holders = new Set<number>()
const agents = new Set<number>()
export function trackAgent(pid: number | null | undefined): void {
  if (pid) agents.add(pid)
}

export type Holder = { id: string; pid: number; spec: KeeperSpec }

/** Starts a holder and waits until its socket accepts connections (unless `wait` is false). */
export async function launch(over: Partial<KeeperSpec> = {}, wait = true): Promise<Holder> {
  const spec = makeSpec(over)
  const pid = startKeeper(spec)
  if (!pid) throw new Error('startKeeper gave no pid')
  holders.add(pid)
  const h = { id: spec.id, pid, spec }
  if (wait) {
    await until(() => fs.existsSync(metaPathOf(spec.id)), 15000, 'the meta file')
  }
  return h
}

export async function gone(pid: number, ms = 15000): Promise<void> {
  await until(() => !alive(pid), ms, `pid ${pid} to end`)
}

/** Ends a holder for good: `kill`, then SIGKILL to it and its agent if needed. */
export async function stop(h: Holder): Promise<void> {
  if (!alive(h.pid)) return
  try {
    const c = await Conn.open(h.id)
    c.send({ t: 'kill' })
  } catch {}
  try {
    await gone(h.pid, 12000)
  } catch {
    try { process.kill(h.pid, 'SIGKILL') } catch {}
  }
}

after(async () => {
  for (const pid of holders) {
    if (alive(pid)) {
      try { process.kill(pid, 'SIGTERM') } catch {}
    }
  }
  const t0 = Date.now()
  while ([...holders].some(alive) && Date.now() - t0 < 6000) await sleep(50)
  for (const pid of [...holders, ...agents]) {
    if (alive(pid)) {
      try { process.kill(pid, 'SIGKILL') } catch {}
    }
  }
  fs.rmSync(root, { recursive: true, force: true })
})

// ---------------------------------------------------------------------------
// A client

export type Msg = Record<string, any>
export type Item = { kind: 'raw'; data: string } | { kind: 'json'; msg: Msg }

export class Conn {
  sock: net.Socket
  items: Item[] = []
  closed = false
  private rawText = ''
  private waiters: (() => void)[] = []

  constructor(sock: net.Socket) {
    this.sock = sock
    const reader = new FrameReader((type, payload) => {
      if (type === FRAME_BYTES) {
        const data = payload.toString('utf8')
        this.items.push({ kind: 'raw', data })
        this.rawText += data
      }
      else if (type === FRAME_JSON) {
        const msg = JSON.parse(payload.toString('utf8'))
        if (msg.t === 'state' || msg.t === 'hello') trackAgent(msg.childPid)
        this.items.push({ kind: 'json', msg })
      }
      this.wake()
    })
    sock.on('data', d => reader.push(d as Buffer))
    sock.on('error', () => {})
    sock.on('close', () => {
      this.closed = true
      this.wake()
    })
  }

  private wake(): void {
    const w = this.waiters
    this.waiters = []
    for (const f of w) f()
  }

  static open(id: string): Promise<Conn> {
    return new Promise((resolve, reject) => {
      const s = net.connect(socketPathOf(id))
      s.once('connect', () => resolve(new Conn(s)))
      s.once('error', reject)
    })
  }

  /** Connects and says hello; resolves with the holder's hello. */
  static async hello(id: string, role: string, extra: Msg = {}): Promise<Conn> {
    const c = await Conn.open(id)
    c.send({ t: 'hello', v: 1, role, ...extra })
    await c.waitMsg(m => m.t === 'hello')
    return c
  }

  send(o: object): void {
    this.sock.write(packJson(o))
  }
  type(s: string | Buffer): void {
    this.sock.write(packFrame(FRAME_BYTES, s))
  }

  get msgs(): Msg[] {
    return this.items.filter((i): i is { kind: 'json'; msg: Msg } => i.kind === 'json').map(i => i.msg)
  }
  get raw(): string {
    return this.rawText
  }

  /** Waits until `f` gives something truthy, re-checking on every frame. */
  async wait<T>(f: () => T, ms = 10000, what = 'a message'): Promise<NonNullable<T>> {
    const t0 = Date.now()
    for (;;) {
      const v = f()
      if (v) return v as NonNullable<T>
      const left = ms - (Date.now() - t0)
      if (left <= 0) throw new Error(`timed out after ${ms} ms waiting for ${what}`)
      await new Promise<void>(r => {
        const t = setTimeout(r, Math.min(left, 200))
        this.waiters.push(() => { clearTimeout(t); r() })
      })
    }
  }
  waitMsg(pred: (m: Msg) => boolean, ms = 10000, what = 'a message'): Promise<Msg> {
    return this.wait(() => this.msgs.find(pred), ms, what)
  }
  /** Waits for a message matching `pred` that arrives after the ones already here. */
  async nextMsg(pred: (m: Msg) => boolean, ms = 10000, what = 'a message'): Promise<Msg> {
    const start = this.msgs.length
    return this.wait(() => this.msgs.slice(start).find(pred), ms, what)
  }
  waitRaw(s: string | RegExp, ms = 10000): Promise<string> {
    let from = 0
    return this.wait(() => {
      const r = this.rawText
      let hit: boolean
      if (typeof s === 'string') {
        hit = r.indexOf(s, from) >= 0
        from = Math.max(0, r.length - s.length)
      } else hit = s.test(r)
      return hit ? r : ''
    }, ms, `output ${String(s)}`)
  }
  waitClosed(ms = 10000): Promise<boolean> {
    return this.wait(() => this.closed, ms, 'the connection to close')
  }
  lastState(): Msg | undefined {
    const s = this.msgs.filter(m => m.t === 'state' || m.t === 'hello')
    return s[s.length - 1]
  }
  /** Asks for the screen as plain text. */
  async screen(): Promise<Msg> {
    const n = this.msgs.length
    this.send({ t: 'screen' })
    return this.wait(() => this.msgs.slice(n).find(m => m.t === 'screen'), 10000, 'screen')
  }
  async waitScreen(pred: (text: string) => boolean, ms = 10000, what = 'the screen'): Promise<string> {
    const t0 = Date.now()
    for (;;) {
      const s = await this.screen()
      if (pred(s.text)) return s.text
      if (Date.now() - t0 > ms) throw new Error(`timed out waiting for ${what}; screen:\n${s.text}`)
      await sleep(50)
    }
  }
  close(): void {
    this.sock.destroy()
  }
}

export function readLog(): string {
  try {
    return fs.readFileSync(path.join(logsDir, 'terminals.log'), 'utf8')
  } catch {
    return ''
  }
}
