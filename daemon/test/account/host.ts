// The stand-in host: a temp folder for the file, a captured log, recorded broadcasts and calls,
// and a simulated terminal that runs the fake `claude` as a child with pipes.
import { spawn, type ChildProcess } from 'node:child_process'
import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { after } from 'node:test'
import type { AccountHost, HoldUp, Method } from '../../src/account/contract.ts'
import { makeFake, type Double } from './fake-claude.ts'
import { SANDBOX, freshDir, onCleanup } from './sandbox.ts'

const REAL_CLAUDE = '/opt/claude'

/** Throws unless the path is our own fake inside the sandbox. */
export function assertFakePath(p: string): void {
  const abs = resolve(p)
  if (abs === REAL_CLAUDE || abs.startsWith(REAL_CLAUDE + '/') || !abs.startsWith(SANDBOX + '/')) {
    throw new Error(`refusing to run ${abs}: not the test's fake claude`)
  }
}

type Term = {
  id: string
  child: ChildProcess
  screen: string
  closed: boolean
  exitCode: number | null
  exitListeners: ((code: number | null, text: string | null) => void)[]
}

const allChildren = new Set<ChildProcess>()

function endChild(c: ChildProcess): void {
  if (c.exitCode === null && c.signalCode === null) c.kill('SIGKILL')
}

onCleanup(() => {
  for (const c of allChildren) endChild(c)
})
after(() => {
  for (const c of allChildren) endChild(c)
})

export type HostOptions = {
  fake?: Double
  fakeEnv?: Record<string, string>
  file?: unknown                 // initial contents of the state file (undefined: no file)
  rawFile?: string               // or raw text
  cols?: number
  noClaude?: boolean
  builtIn?: (id: string) => boolean
  removed?: (id: string) => boolean
  sdk?: (id: string) => boolean
  sessions?: { id: string; providerId: string; blocked: unknown; state: string }[]
  failStart?: (n: number) => boolean
  writeThrows?: boolean
  screenNull?: boolean
  pressFails?: boolean           // pressKeys can't reach the terminal
  echo?: boolean                 // false: typed keys never show on the screen, as at the real program's prompt (raw mode)
}

export type TestHost = ReturnType<typeof makeHost>

export function makeHost(opts: HostOptions = {}) {
  const dir = freshDir('host')
  const stateFile = join(dir, 'state.json')
  if (opts.rawFile !== undefined) writeFileSync(stateFile, opts.rawFile)
  else if (opts.file !== undefined) writeFileSync(stateFile, JSON.stringify(opts.file))
  const fake = opts.fake ?? makeFake(opts.fakeEnv)
  if (opts.fake && opts.fakeEnv) Object.assign(fake.env, opts.fakeEnv)
  const cols = opts.cols ?? 500

  const logs: unknown[][] = []
  const broadcasts: any[] = []
  const calls: { name: string; args: unknown[] }[] = []
  const writes: unknown[] = []
  const terms = new Map<string, Term>()
  let termCount = 0
  const rec = (name: string, ...args: unknown[]) => calls.push({ name, args })

  const host: AccountHost = {
    stateFile,
    readJson<T>(path: string, fallback: T): T {
      try {
        return JSON.parse(readFileSync(path, 'utf8')) as T
      } catch {
        return fallback
      }
    },
    writeJson(path: string, value: unknown): void {
      if (opts.writeThrows) throw Object.assign(new Error('disk full'), { code: 'ENOSPC' })
      writes.push(JSON.parse(JSON.stringify(value)))
      const tmp = path + '.tmp'
      writeFileSync(tmp, JSON.stringify(value, null, 2), { mode: 0o600 })
      renameSync(tmp, path)
    },
    log(...parts: unknown[]) {
      logs.push(parts)
    },
    machine: 'server',
    cleanText(text: string, max: number) {
      return text.replace(/\s+/g, ' ').trim().slice(0, max)
    },
    broadcast(message: object) {
      broadcasts.push(JSON.parse(JSON.stringify(message)))
    },
    pushUsage: () => rec('pushUsage'),
    fillWindow: (w, r, o) => rec('fillWindow', w, r, o),
    reviewBlocks: () => rec('reviewBlocks'),
    sessions: () => opts.sessions ?? [],
    blockSession: (id: string, b: HoldUp, at: number) => rec('blockSession', id, b, at),
    isBuiltIn: (id) => (opts.builtIn ? opts.builtIn(id) : id === 'anthropic'),
    isRemoved: (id) => (opts.removed ? opts.removed(id) : false),
    removedText: 'This provider was removed.',
    isSdkSession: (id) => (opts.sdk ? opts.sdk(id) : false),
    listProviders: () => ['provider-list'],
    noteNoCredit: (id, budget) => rec('noteNoCredit', id, budget),
    claudePath() {
      if (opts.noClaude) return null
      assertFakePath(fake.path)
      return fake.path
    },
    claudeEnv: () => ({ ...fake.env }),
    traceProcess(file: string, args: string[]) {
      assertFakePath(file)
      rec('traceProcess', file, args)
      return (error: unknown) => rec('traceDone', error === null ? null : 'error')
    },

    startSignInTerminal(method: Method) {
      rec('startSignInTerminal', method)
      const n = ++termCount
      if (opts.failStart?.(n)) throw Object.assign(new Error('Claude Code is not installed.'), { status: 409, code: 'no_claude' })
      assertFakePath(fake.path)
      const child = spawn(fake.path, ['auth', 'login', method === 'console' ? '--console' : '--claudeai'], {
        env: { ...fake.env },
        stdio: ['pipe', 'pipe', 'pipe'],
      })
      allChildren.add(child)
      const t: Term = { id: `term-${n}`, child, screen: '', closed: false, exitCode: null, exitListeners: [] }
      child.stdout!.setEncoding('utf8')
      child.stderr!.setEncoding('utf8')
      const CLEAR = '\x1b[2J\x1b[H' // a cleared screen starts again
      child.stdout!.on('data', (d: string) => {
        const at = d.lastIndexOf(CLEAR)
        t.screen = at >= 0 ? d.slice(at + CLEAR.length) : t.screen + d
      })
      child.stderr!.on('data', (d: string) => (t.screen += d))
      child.stdin!.on('error', () => {})
      child.on('error', () => {})
      child.on('close', (code, signal) => {
        // A terminal holder reports a program ended by a signal as exit 0.
        t.exitCode = signal ? 0 : code
        t.closed = true
        allChildren.delete(child)
        for (const f of t.exitListeners) f(t.exitCode, t.screen)
      })
      terms.set(t.id, t)
      return { id: t.id, pid: child.pid ?? null }
    },
    onTerminalExit(id, f) {
      terms.get(id)?.exitListeners.push(f)
    },
    ensureTerminal: (id) => rec('ensureTerminal', id),
    terminalAlive(id) {
      const t = terms.get(id)
      return !!t && !t.closed
    },
    stopTerminal(id, pid) {
      rec('stopTerminal', id, pid)
      const t = terms.get(id)
      if (t && !t.closed && t.child.exitCode === null && t.child.signalCode === null) t.child.kill('SIGTERM')
    },
    async readScreen(id) {
      if (opts.screenNull) return null
      const t = terms.get(id)
      return t ? { text: t.screen, cols } : null
    },
    pressKeys(id, data) {
      const t = terms.get(id)
      if (opts.pressFails || !t || t.closed || !t.child.stdin || t.child.stdin.destroyed) return false
      const keys = data.replace(/\r/g, '\n')
      if (opts.echo !== false) t.screen += keys // an echoing terminal shows what's typed; the real prompt doesn't
      t.child.stdin.write(keys)
      return true
    },
    openWindow: async (id) => {
      rec('openWindow', id)
      return true
    },
    endLeftoverSignIns: () => rec('endLeftoverSignIns'),
  }

  return {
    host,
    fake,
    stateFile,
    logs,
    broadcasts,
    calls,
    writes,
    terms,
    count: (name: string) => calls.filter((c) => c.name === name).length,
    callsOf: (name: string) => calls.filter((c) => c.name === name).map((c) => c.args),
    accountBroadcasts: () => broadcasts.filter((b) => b.topic === 'identity.changed'),
    providerBroadcasts: () => broadcasts.filter((b) => b.topic === 'backends.changed'),
    file: () => (existsSync(stateFile) ? JSON.parse(readFileSync(stateFile, 'utf8')) : undefined),
    logText: () => logs.map((l) => l.map((p) => (typeof p === 'string' ? p : JSON.stringify(p))).join(' ')).join('\n'),
    term: (n: number) => terms.get(`term-${n}`)!,
  }
}

export async function waitFor(cond: () => boolean, ms = 5000, what = 'condition'): Promise<void> {
  const until = Date.now() + ms
  while (!cond()) {
    if (Date.now() > until) throw new Error(`timed out waiting for ${what}`)
    await new Promise((r) => setTimeout(r, 10))
  }
}
