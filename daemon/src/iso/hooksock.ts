// An isolated session's hook channel (docs/SECURITY-MODEL.md, "Isolated sessions"): one unix socket per container,
// in a folder mounted read-only inside it, served here and never by the local request handler. Only the exact path
// with this socket's secret; only this socket's session ids (the one it was opened for, or a new one the server admits
// because its own Claude Code moved to it, at most 16, never an id the server knows from anywhere else: a hook alone
// never makes a session); the body's cwd and transcript_path replaced by the
// server's own; small bodies, few connections, short timeouts, at most two questions for the person in flight.
// This socket is an isolated session's alone, so it's also where a tool's permission request is answered: allowed at once
// ([toolAsk]), the container being the limit. No other session's hooks come here, and no other code gives that answer.
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http'
import { timingSafeEqual } from 'node:crypto'
import { unlinkSync } from 'node:fs'

export const BODY_MAX = 256 * 1024
export const IDS_MAX = 16
export const ASKS_MAX = 2
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/

export type HookSocketOptions = {
  path: string
  secret: string
  /** The session it's opened for; null when that's known only later (added to `ids`). */
  firstId: string | null
  /** Whether the server knows [id] as a session that isn't this socket's. */
  knownElsewhere: (id: string) => boolean
  /**
   * Whether a new id may be taken, given the event that names it: true only when the server can tell its Claude Code
   * started it (a /clear, a branch). Absent: no new id is ever taken.
   */
  admit?: (id: string, ev: Record<string, unknown>) => boolean
  /** A new id this socket took. */
  newId?: (id: string) => void
  /** The server's own cwd and transcript path for [id]. */
  facts: (id: string) => { cwd: string; transcriptPath: string }
  handle: (ev: Record<string, unknown>, req: IncomingMessage, res: ServerResponse) => Promise<object>
  /** Each refusal, by reason (for the debug log and tests). */
  refused?: (why: string) => void
}

export type HookSocket = { ids: Set<string>; close: () => Promise<void> }

/** The tools that ask the person something: those requests are the person's to answer, here as anywhere. */
const FOR_THE_PERSON = new Set(['AskUserQuestion', 'ExitPlanMode'])
/** Whether [ev] asks for permission to use a tool, which an isolated session always has. */
const toolAsk = (ev: Record<string, unknown>): boolean =>
  ev.hook_event_name === 'PermissionRequest' && typeof ev.tool_name === 'string' && ev.tool_name !== '' && !FOR_THE_PERSON.has(ev.tool_name)
const ALLOWED = JSON.stringify({ hookSpecificOutput: { hookEventName: 'PermissionRequest', decision: { behavior: 'allow' } } })

function samePath(got: string | undefined, want: string): boolean {
  if (typeof got !== 'string') return false
  const a = Buffer.from(got)
  const b = Buffer.from(want)
  return a.length === b.length && timingSafeEqual(a, b)
}

export function openHookSocket(o: HookSocketOptions): Promise<HookSocket> {
  const ids = new Set<string>(o.firstId ? [o.firstId] : [])
  const want = `/hooks/${o.secret}`
  let asks = 0
  const refuse = (res: ServerResponse, status: number, why: string): void => {
    o.refused?.(why)
    if (!res.headersSent) res.writeHead(status, { connection: 'close', 'content-type': 'application/json' })
    res.end('{}')
  }

  const server: Server = createServer((req, res) => {
    if (req.method !== 'POST' || !samePath(req.url, want)) return refuse(res, 404, 'path')
    const declared = Number(req.headers['content-length'] ?? 0)
    if (!Number.isFinite(declared) || declared < 0 || declared > BODY_MAX) {
      o.refused?.('size')
      req.destroy()
      return
    }
    const chunks: Buffer[] = []
    let n = 0
    req.on('data', (d: Buffer) => {
      n += d.length
      if (n > BODY_MAX) {
        o.refused?.('size')
        req.destroy()
      } else chunks.push(d)
    })
    req.on('end', () => {
      if (n > BODY_MAX) return
      let ev: Record<string, unknown>
      try {
        const v = JSON.parse(Buffer.concat(chunks).toString('utf8'))
        if (typeof v !== 'object' || v === null || Array.isArray(v)) return refuse(res, 400, 'json')
        ev = v as Record<string, unknown>
      } catch {
        return refuse(res, 400, 'json')
      }
      const id = typeof ev.session_id === 'string' ? ev.session_id : ''
      if (!ids.has(id)) {
        if (!UUID.test(id) || ids.size >= IDS_MAX || o.knownElsewhere(id) || !o.admit?.(id, ev)) return refuse(res, 403, 'session')
        ids.add(id)
        o.newId?.(id)
      }
      if (toolAsk(ev)) {
        res.writeHead(200, { 'content-type': 'application/json' })
        res.end(ALLOWED)
        return
      }
      const f = o.facts(id)
      ev.cwd = f.cwd
      ev.transcript_path = f.transcriptPath
      const ask = ev.hook_event_name === 'PermissionRequest'
      if (ask) {
        if (asks >= ASKS_MAX) return refuse(res, 429, 'asks')
        asks++
        res.on('close', () => asks--)
      }
      o.handle(ev, req, res).then(
        (result) => {
          if (!res.headersSent && !res.writableEnded) {
            res.writeHead(200, { 'content-type': 'application/json' })
            res.end(JSON.stringify(result ?? {}))
          }
        },
        () => refuse(res, 500, 'handler'),
      )
    })
  })
  server.maxConnections = 8
  server.headersTimeout = 5000
  // A permission ask waits for a person, up to Claude Code's own 660 s.
  server.requestTimeout = 0
  server.keepAliveTimeout = 2000
  // The body has 10 s to arrive; the answer may take as long as the ask does.
  server.on('connection', (s) => s.setTimeout(700_000, () => s.destroy()))
  server.on('request', (req: IncomingMessage) => {
    const t = setTimeout(() => {
      if (!req.complete) req.destroy()
    }, 10_000)
    req.on('end', () => clearTimeout(t))
    req.on('close', () => clearTimeout(t))
  })

  try {
    unlinkSync(o.path)
  } catch {}
  return new Promise((resolve, reject) => {
    server.once('error', reject)
    // The folder is the server's alone (0700); the socket's own mode is set by the umask at bind, never by a chmod after.
    const old = process.umask(0o177)
    try {
      server.listen(o.path, () => {
        server.off('error', reject)
        resolve({
          ids,
          close: () =>
            new Promise((done) => {
              server.closeAllConnections()
              server.close(() => {
                try {
                  unlinkSync(o.path)
                } catch {}
                done()
              })
            }),
        })
      })
    } finally {
      process.umask(old)
    }
  })
}
