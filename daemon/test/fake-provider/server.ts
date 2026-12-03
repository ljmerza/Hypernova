// A stand-in model provider for tests. It speaks Anthropic's Messages API (and an
// OpenRouter-dressed copy of it under /or/), streams scripted or fixed replies, and
// answers with providers' errors when a fault tells it to. It never forwards anything
// and listens on loopback only.
import http from 'node:http'
import { mkdir, writeFile, chmod } from 'node:fs/promises'
import { join } from 'node:path'
import { randomBytes, timingSafeEqual, createHash } from 'node:crypto'

export type Scripted = {
  blocks: Array<{ text: string } | { tool: string; input: Record<string, unknown> }>
  outputTokens?: number
  waitMs?: number
  verdict?: 'not_flagged' | 'flagged'
  verdictWaitMs?: number
}
export type Double = { server: import('node:http').Server; port: number; token: string; url: string; close: () => Promise<void> }

export const CANNED = 'This reply comes from a test stand-in, and no model was used to write it'

export const KINDS = [
  'credits', 'budget', 'in_flight', 'rate', 'rate_short', 'rate_bare', 'key',
  'forbidden', 'overloaded', 'limit_sub', 'slow', 'cut', 'error_event',
] as const
export type Kind = (typeof KINDS)[number]
const PLAIN_KINDS: ReadonlySet<string> = new Set([
  'credits', 'budget', 'in_flight', 'rate', 'rate_short', 'rate_bare', 'key', 'forbidden', 'overloaded', 'limit_sub',
])

export type Mishap = {
  id: string
  kind: Kind
  sid: string | null
  times: number | null
  until: number | null
  retryAfter: number | null
  ms: number | null
  bytes: number | null
  window: 'min' | 'day'
  used: number
}

export type Credit =
  | { status: number }
  | { remaining: number | null; usedToday: number; freeLeft: number; freeLimit: number }

export type HitLog = { at: number; sid: string; method: string; path: string; status: number; ms: number; fault: string | null }

const LOOPBACK = new Set(['127.0.0.1', '::1', 'localhost'])
const MAX_BODY = 8 * 1024 * 1024
const MAX_LOG = 200
const MAX_REPLY = 2000
const FREE_DAILY = 50
const INPUT_TOKENS = 12
const DEFAULT_SCRIPTED_TOKENS = 10
const EVENT_PAUSE_MS = 5
const SLOW_DEFAULT_MS = 40_000
const CUT_DEFAULT_BYTES = 600
const SESSION_HEADER = 'x-claude-code-session-id'

// ---- small helpers -------------------------------------------------------------

/** A number field counts only when it is a finite number >= 0. */
function num(v: unknown): number | null {
  return typeof v === 'number' && Number.isFinite(v) && v >= 0 ? v : null
}

function finite(v: unknown): number | null {
  return typeof v === 'number' && Number.isFinite(v) ? v : null
}

function asObject(v: unknown): Record<string, any> {
  return v !== null && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, any>) : {}
}

function parseObject(raw: Buffer | null): Record<string, any> {
  if (!raw || raw.length === 0) return {}
  try {
    return asObject(JSON.parse(raw.toString('utf8')))
  } catch {
    return {}
  }
}

function sameSecret(a: string, b: string): boolean {
  const da = createHash('sha256').update(a).digest()
  const db = createHash('sha256').update(b).digest()
  return timingSafeEqual(da, db) && a.length === b.length
}

/** Reads a request body; null when it fails or passes the limit (the rest is drained and dropped). */
function collectBody(req: http.IncomingMessage, limit = MAX_BODY): Promise<Buffer | null> {
  return new Promise((resolve) => {
    const chunks: Buffer[] = []
    let size = 0
    let settled = false
    const settle = (v: Buffer | null) => {
      if (!settled) {
        settled = true
        resolve(v)
      }
    }
    req.on('data', (c: Buffer) => {
      if (settled) return
      size += c.length
      if (size > limit) {
        chunks.length = 0
        settle(null)
      } else chunks.push(c)
    })
    req.on('end', () => settle(Buffer.concat(chunks)))
    req.on('error', () => settle(null))
    req.on('close', () => settle(settled ? null : Buffer.concat(chunks)))
  })
}

function sendJson(res: http.ServerResponse, status: number, body: unknown, headers: Record<string, string> = {}): void {
  const text = JSON.stringify(body)
  res.writeHead(status, { ...headers, 'content-type': 'application/json', 'content-length': Buffer.byteLength(text) })
  res.end(text)
}

/** Waits ms, or less if the response closes first. Resolves true when the response is still open. */
function pause(ms: number, res: http.ServerResponse): Promise<boolean> {
  if (res.destroyed || res.writableEnded) return Promise.resolve(false)
  return new Promise((resolve) => {
    const onClose = () => {
      clearTimeout(t)
      resolve(false)
    }
    const t = setTimeout(() => {
      res.off('close', onClose)
      resolve(!res.destroyed)
    }, ms)
    res.once('close', onClose)
  })
}

function newId(prefix: string): string {
  return prefix + randomBytes(12).toString('base64url').replace(/[-_]/g, 'x')
}

// ---- the stream ------------------------------------------------------------------

type StreamFrame = { name: string; data: Record<string, unknown> }

function messageObject(model: string, content: unknown[], stopReason: string | null, outputTokens: number) {
  return {
    id: newId('msg_'),
    type: 'message',
    role: 'assistant',
    model,
    content,
    stop_reason: stopReason,
    stop_sequence: null,
    usage: { input_tokens: INPUT_TOKENS, output_tokens: outputTokens, cache_creation_input_tokens: 0, cache_read_input_tokens: 0 },
  }
}

/** Splits text into words, each with the whitespace after it, so the pieces joined are the text. */
export function words(text: string): string[] {
  return text.match(/\s+|\S+\s*/g) ?? [text]
}

function fixedTokens(text: string): number {
  return Math.max(1, text.split(/\s+/).filter(Boolean).length)
}

function fixedEvents(model: string, text: string): StreamFrame[] {
  const evs: StreamFrame[] = [
    { name: 'message_start', data: { type: 'message_start', message: messageObject(model, [], null, 1) } },
    { name: 'content_block_start', data: { type: 'content_block_start', index: 0, content_block: { type: 'text', text: '' } } },
    { name: 'ping', data: { type: 'ping' } },
  ]
  for (const w of words(text)) {
    evs.push({ name: 'content_block_delta', data: { type: 'content_block_delta', index: 0, delta: { type: 'text_delta', text: w } } })
  }
  evs.push({ name: 'content_block_stop', data: { type: 'content_block_stop', index: 0 } })
  evs.push({
    name: 'message_delta',
    data: { type: 'message_delta', delta: { stop_reason: 'end_turn', stop_sequence: null }, usage: { output_tokens: fixedTokens(text) } },
  })
  evs.push({ name: 'message_stop', data: { type: 'message_stop' } })
  return evs
}

function scriptedEvents(model: string, s: Scripted): StreamFrame[] {
  const evs: StreamFrame[] = [{ name: 'message_start', data: { type: 'message_start', message: messageObject(model, [], null, 1) } }]
  const toolIds: string[] = []
  const blocks = Array.isArray(s.blocks) ? s.blocks : []
  blocks.forEach((b, index) => {
    if ('tool' in b) {
      const id = newId('toolu_')
      toolIds.push(id)
      evs.push({ name: 'content_block_start', data: { type: 'content_block_start', index, content_block: { type: 'tool_use', id, name: b.tool, input: {} } } })
      evs.push({
        name: 'content_block_delta',
        data: { type: 'content_block_delta', index, delta: { type: 'input_json_delta', partial_json: JSON.stringify(b.input ?? {}) } },
      })
    } else {
      evs.push({ name: 'content_block_start', data: { type: 'content_block_start', index, content_block: { type: 'text', text: '' } } })
      evs.push({ name: 'content_block_delta', data: { type: 'content_block_delta', index, delta: { type: 'text_delta', text: String(b.text) } } })
    }
    evs.push({ name: 'content_block_stop', data: { type: 'content_block_stop', index } })
  })
  const delta: Record<string, unknown> = { stop_reason: toolIds.length > 0 ? 'tool_use' : 'end_turn', stop_sequence: null }
  if (s.verdict !== undefined) {
    const toolUses: Record<string, unknown> = {}
    for (const id of toolIds) toolUses[id] = { type: 'evaluated', outcome: s.verdict }
    delta.safeguard_results = [{ type: 'dangerous_tool_use', status: { type: 'available', tool_uses: toolUses } }]
  }
  const outputTokens = num(s.outputTokens) ?? DEFAULT_SCRIPTED_TOKENS
  evs.push({ name: 'message_delta', data: { type: 'message_delta', delta, usage: { output_tokens: outputTokens } } })
  evs.push({ name: 'message_stop', data: { type: 'message_stop' } })
  return evs
}

function eventText(e: StreamFrame): string {
  return `event: ${e.name}\ndata: ${JSON.stringify(e.data)}\n\n`
}

// ---- fault answers -----------------------------------------------------------------

type Canned = { status: number; headers: Record<string, string>; body: string }

function orError(status: number, message: string, metadata: Record<string, unknown>): Canned {
  return { status, headers: { 'content-type': 'application/json' }, body: JSON.stringify({ error: { code: status, message, metadata } }) }
}

function apiFailBody(status: number, type: string, message: string, headers: Record<string, string> = {}): Canned {
  return { status, headers: { ...headers, 'content-type': 'application/json' }, body: JSON.stringify({ type: 'error', error: { type, message } }) }
}

/** The plain error answer of a fault, as of `now` (epoch ms). */
export function faultAnswer(f: Mishap, now: number): Canned {
  switch (f.kind) {
    case 'credits':
      return orError(402, 'Insufficient credits. Add more credits to this account in its settings, then try again.', { provider_name: null })
    case 'budget':
      return orError(403, 'Key limit exceeded', { provider_name: null })
    case 'in_flight': {
      const a = orError(
        402,
        "This request would go over the key's in-flight budget. Retry once the requests in flight finish.",
        { provider_name: null },
      )
      a.headers['retry-after'] = String(Math.ceil(f.retryAfter ?? 20))
      return a
    }
    case 'rate': {
      const resetMs = f.until !== null ? Math.round(f.until * 1000) : now + 3600_000
      const limit = f.window === 'day' ? '50' : '20'
      const retry = f.retryAfter ?? Math.max(1, Math.min(3600, Math.ceil((resetMs - now) / 1000)))
      const a = orError(429, `Rate limit exceeded: free-models-per-${f.window}.`, {
        headers: { 'X-RateLimit-Limit': limit, 'X-RateLimit-Remaining': '0', 'X-RateLimit-Reset': String(resetMs) },
        provider_name: null,
      })
      a.headers['retry-after'] = String(Math.ceil(retry))
      a.headers['x-ratelimit-limit'] = limit
      a.headers['x-ratelimit-remaining'] = '0'
      a.headers['x-ratelimit-reset'] = String(resetMs)
      return a
    }
    case 'rate_short':
      return apiFailBody(429, 'rate_limit_error', 'Too many requests right now. Please retry shortly.', {
        'retry-after': String(Math.ceil(f.retryAfter ?? 3)),
      })
    case 'rate_bare':
      return { status: 429, headers: { 'content-type': 'text/plain' }, body: 'Too Many Requests' }
    case 'key':
      return apiFailBody(401, 'authentication_error', 'invalid x-api-key')
    case 'forbidden':
      return apiFailBody(403, 'permission_error', 'Your API key does not have permission to use the specified resource.')
    case 'overloaded':
      return apiFailBody(529, 'overloaded_error', 'Overloaded')
    case 'limit_sub': {
      const resetS = String(f.until !== null ? Math.ceil(f.until) : Math.floor(now / 1000) + 3600)
      return apiFailBody(429, 'rate_limit_error', "This request would exceed your account's rate limit. Please try again later.", {
        'anthropic-ratelimit-unified-status': 'rejected',
        'anthropic-ratelimit-unified-reset': resetS,
        'anthropic-ratelimit-unified-representative-claim': 'five_hour',
        'anthropic-ratelimit-unified-5h-status': 'rejected',
        'anthropic-ratelimit-unified-5h-reset': resetS,
        'anthropic-ratelimit-unified-5h-utilization': '1.0',
      })
    }
    default:
      throw new Error(`no plain answer for ${f.kind}`)
  }
}

// ---- the catalogue -----------------------------------------------------------------

const OR_MODELS = [
  {
    id: 'fake/coder-large',
    name: 'Fake: Coder Large',
    context_length: 200000,
    pricing: { prompt: '0.000003', completion: '0.000015' },
    supported_parameters: ['max_tokens', 'temperature', 'tools', 'tool_choice', 'stop'],
  },
  {
    id: 'fake/chat-small',
    name: 'Fake: Chat Small',
    context_length: 32000,
    pricing: { prompt: '0.0000002', completion: '0.0000006' },
    supported_parameters: ['max_tokens', 'temperature', 'top_p', 'stop'],
  },
  {
    id: 'fake/coder-mini:free',
    name: 'Fake: Coder Mini (free)',
    context_length: 64000,
    pricing: { prompt: '0', completion: '0' },
    supported_parameters: ['max_tokens', 'temperature', 'tools', 'tool_choice'],
  },
]

// ---- the server --------------------------------------------------------------------

export async function launchStub(o: {
  dir: string
  port?: number
  host?: string
  token?: string
  onMessages?: (sid: string, body: Record<string, any>) => void
  script?: (sid: string, body: Record<string, any>) => Scripted | null
}): Promise<Double> {
  const host = o.host ?? '127.0.0.1'
  if (!LOOPBACK.has(host)) throw new Error(`the fake provider only listens on loopback (127.0.0.1, ::1 or localhost), not ${host}`)
  const port = o.port ?? 0
  const token = typeof o.token === 'string' && o.token !== '' ? o.token : randomBytes(24).toString('base64url')

  await mkdir(o.dir, { recursive: true, mode: 0o700 })
  const tokenPath = join(o.dir, 'token')
  await writeFile(tokenPath, token + '\n', { mode: 0o600 })
  await chmod(tokenPath, 0o600)

  const faults: Mishap[] = []
  let nextFault = 1
  const log: HitLog[] = []
  let balance: Credit = { remaining: 25, usedToday: 1.25, freeLeft: FREE_DAILY, freeLimit: FREE_DAILY }
  let reply = CANNED

  const pushLog = (l: HitLog) => {
    log.push(l)
    if (log.length > MAX_LOG) log.splice(0, log.length - MAX_LOG)
  }

  const matching = (sid: string, now: number): Mishap | undefined =>
    faults.find(
      (f) =>
        (f.times === null || f.used < f.times) &&
        (f.until === null || now < f.until * 1000) &&
        (f.sid === null || sid.startsWith(f.sid)),
    )

  // ---- the control API ----
  const control = async (req: http.IncomingMessage, res: http.ServerResponse, path: string) => {
    const given = req.headers['x-fake-token']
    if (typeof given !== 'string' || !sameSecret(given, token)) return sendJson(res, 401, { error: 'token' })
    const method = req.method ?? 'GET'
    if (path === '/_fake/faults') {
      if (method === 'GET') return sendJson(res, 200, { faults, log })
      if (method === 'DELETE') {
        faults.length = 0
        return sendJson(res, 200, { ok: true })
      }
      if (method === 'POST') {
        const b = parseObject(await collectBody(req))
        if (typeof b.kind !== 'string' || !(KINDS as readonly string[]).includes(b.kind)) return sendJson(res, 400, { error: 'bad_fault' })
        const forS = num(b.for)
        let until = num(b.until)
        if (until === null && forS !== null) until = Math.ceil(Date.now() / 1000 + forS)
        const f: Mishap = {
          id: `f${nextFault++}`,
          kind: b.kind as Kind,
          sid: typeof b.sid === 'string' && b.sid !== '' ? b.sid : null,
          times: num(b.times),
          until,
          retryAfter: num(b.retryAfter),
          ms: num(b.ms),
          bytes: num(b.bytes),
          window: b.window === 'day' ? 'day' : 'min',
          used: 0,
        }
        faults.push(f)
        return sendJson(res, 200, { fault: f })
      }
    } else if (path.startsWith('/_fake/faults/') && method === 'DELETE') {
      let id = path.slice('/_fake/faults/'.length)
      try {
        id = decodeURIComponent(id)
      } catch {}
      const i = faults.findIndex((f) => f.id === id)
      if (i >= 0) faults.splice(i, 1)
      return sendJson(res, 200, { ok: true })
    } else if (path === '/_fake/balance' && method === 'POST') {
      const b = parseObject(await collectBody(req))
      const status = b.status
      if (typeof status === 'number' && Number.isInteger(status) && status >= 100 && status <= 999) {
        balance = { status }
      } else {
        balance = {
          remaining: finite(b.remaining),
          usedToday: finite(b.usedToday) ?? 0,
          freeLeft: finite(b.freeLeft) ?? FREE_DAILY,
          freeLimit: finite(b.freeLimit) ?? FREE_DAILY,
        }
      }
      return sendJson(res, 200, { balance })
    } else if (path === '/_fake/reply' && method === 'POST') {
      const b = parseObject(await collectBody(req))
      reply = typeof b.text === 'string' && b.text !== '' ? b.text.slice(0, MAX_REPLY) : CANNED
      return sendJson(res, 200, { reply })
    }
    return sendJson(res, 404, { error: 'no_route' })
  }

  // ---- the balance ----
  const key = (req: http.IncomingMessage, res: http.ServerResponse) => {
    const auth = req.headers['authorization']
    if (typeof auth !== 'string' || !auth.startsWith('Bearer ')) {
      return sendJson(res, 401, { error: { code: 401, message: 'No auth credentials found' } })
    }
    if ('status' in balance) {
      return sendJson(res, balance.status, { error: { code: balance.status, message: 'The key could not be looked up' } })
    }
    const b = balance
    const limit = b.remaining === null ? null : Math.max(b.remaining, b.remaining + b.usedToday)
    const used = Math.max(0, b.usedToday)
    return sendJson(res, 200, {
      data: {
        label: 'fake-or-key',
        limit,
        limit_remaining: b.remaining,
        limit_reset: null,
        usage: used,
        usage_daily: b.usedToday,
        usage_weekly: used,
        usage_monthly: used,
        is_free_tier: false,
        free_model_daily_requests: { used: b.freeLimit - b.freeLeft, limit: b.freeLimit, remaining: b.freeLeft },
        budgets: [],
        effective_budget: null,
      },
    })
  }

  // ---- messages ----
  const messages = async (req: http.IncomingMessage, res: http.ServerResponse, sid: string, entry: HitLog) => {
    const body = parseObject(await collectBody(req))
    o.onMessages?.(sid, body)
    const fault = matching(sid, Date.now())
    if (fault) {
      fault.used++
      entry.fault = fault.id
    }
    if (fault && PLAIN_KINDS.has(fault.kind)) {
      const a = faultAnswer(fault, Date.now())
      res.writeHead(a.status, { ...a.headers, 'content-length': Buffer.byteLength(a.body) })
      res.end(a.body)
      return
    }
    if (fault?.kind === 'slow') {
      if (!(await pause(fault.ms ?? SLOW_DEFAULT_MS, res))) return
    }
    const model = typeof body.model === 'string' ? body.model : 'fake-model'
    const text = reply

    if (body.stream !== true) {
      const whole = messageObject(model, [{ type: 'text', text }], 'end_turn', fixedTokens(text))
      if (fault?.kind === 'error_event') {
        const a = apiFailBody(529, 'overloaded_error', 'Overloaded')
        res.writeHead(a.status, { ...a.headers, 'content-length': Buffer.byteLength(a.body) })
        res.end(a.body)
        return
      }
      if (fault?.kind === 'cut') {
        const all = Buffer.from(JSON.stringify(whole))
        res.writeHead(200, { 'content-type': 'application/json' })
        res.write(all.subarray(0, Math.min(fault.bytes ?? CUT_DEFAULT_BYTES, all.length - 1)))
        await pause(100, res)
        res.destroy()
        return
      }
      return sendJson(res, 200, whole)
    }

    const scripted = o.script && !fault ? o.script(sid, body) : null
    const evs = scripted ? scriptedEvents(model, scripted) : fixedEvents(model, text)

    res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control': 'no-cache', connection: 'keep-alive' })
    res.flushHeaders()

    if (fault?.kind === 'cut') {
      const all = Buffer.from(evs.map(eventText).join(''))
      const n = Math.min(Math.floor(fault.bytes ?? CUT_DEFAULT_BYTES), all.length - 1)
      if (n > 0) res.write(all.subarray(0, n))
      await pause(100, res)
      res.destroy()
      return
    }
    if (fault?.kind === 'error_event') {
      res.write(eventText(evs[0]!))
      if (!(await pause(EVENT_PAUSE_MS, res))) return
      res.end(eventText({ name: 'error', data: { type: 'error', error: { type: 'overloaded_error', message: 'Overloaded' } } }))
      return
    }

    const waitMs = scripted ? num(scripted.waitMs) : null
    if (waitMs) {
      if (!(await pause(waitMs, res))) return
    }
    const verdictWait = scripted ? num(scripted.verdictWaitMs) : null
    for (let i = 0; i < evs.length; i++) {
      const e = evs[i]!
      if (i > 0) {
        if (!(await pause(e.name === 'message_delta' && verdictWait ? verdictWait : EVENT_PAUSE_MS, res))) return
      }
      res.write(eventText(e))
    }
    res.end()
  }

  // ---- the provider's routes ----
  const provider = async (req: http.IncomingMessage, res: http.ServerResponse, path: string, sid: string, entry: HitLog) => {
    const method = req.method ?? 'GET'
    const or = path.startsWith('/or/')
    const p = or ? path.slice(3) : path
    if (p === '/' || p === '/api/hello') return sendJson(res, 200, { ok: true })
    if (p === '/v1/models' && method === 'GET') {
      if (or) return sendJson(res, 200, { data: OR_MODELS })
      return sendJson(res, 200, { data: [{ id: 'fake-model', type: 'model', display_name: 'Fake Model (stand-in)' }] })
    }
    if (p === '/v1/key' && method === 'GET') return key(req, res)
    if (p === '/v1/messages/count_tokens' && method === 'POST') {
      await collectBody(req)
      return sendJson(res, 200, { input_tokens: INPUT_TOKENS })
    }
    if (p === '/v1/messages' && method === 'POST') return messages(req, res, sid, entry)
    return sendJson(res, 404, { type: 'error', error: { type: 'not_found_error', message: 'Not found' } })
  }

  const handle = async (req: http.IncomingMessage, res: http.ServerResponse) => {
    const raw = req.url ?? '/'
    const q = raw.indexOf('?')
    const path = q >= 0 ? raw.slice(0, q) : raw
    if (path === '/_fake' || path.startsWith('/_fake/')) return control(req, res, path)

    const h = req.headers[SESSION_HEADER]
    const sid = typeof h === 'string' ? h : ''
    const at = Date.now()
    // Only the fields below ever reach the log: never a header value (but the sid's
    // first 8 characters, as asked), a body, or any part of a reply.
    const entry: HitLog = { at, sid: sid.slice(0, 8), method: req.method ?? 'GET', path, status: 0, ms: 0, fault: null }
    let logged = false
    const done = () => {
      if (logged) return
      logged = true
      entry.status = res.statusCode
      entry.ms = Date.now() - at
      pushLog(entry)
    }
    res.once('finish', done)
    res.once('close', done)
    return provider(req, res, path, sid, entry)
  }

  const server = http.createServer((req, res) => {
    handle(req, res).catch(() => {
      if (!res.headersSent && !res.destroyed) {
        try {
          sendJson(res, 500, { error: 'fake_failed' })
          return
        } catch {}
      }
      res.destroy()
    })
  })

  await new Promise<void>((resolve, reject) => {
    const onError = (e: Error) => reject(e)
    server.once('error', onError)
    server.listen(port, host, () => {
      server.off('error', onError)
      resolve()
    })
  })
  const addr = server.address()
  const gotPort = typeof addr === 'object' && addr ? addr.port : port
  const urlHost = host.includes(':') ? `[${host}]` : host
  return {
    server,
    port: gotPort,
    token,
    url: `http://${urlHost}:${gotPort}`,
    close: () => new Promise<void>((resolve) => server.close(() => resolve())),
  }
}
