// Turning the SDK's stream of messages into the server's session events and states.

import { randomUUID } from 'node:crypto'
import type { Obstacle, Managed, Parsed, Provider, RunnerHost, Bucket } from './contract.ts'

export type Turn = {
  id: string
  m: Managed
  p: Parsed
  provider: Provider
  builtIn: boolean
  started: number
  /** Whether a Stop was asked during this turn (read live from the session's state). */
  stopAsked: () => boolean
  streamingId: string | null
  scripts: Map<string, string>
  lastEmit: number | null
  ok: boolean
  refused: unknown
  askedAt: number
  blocker: Obstacle | null
}

type Obj = Record<string, unknown>

export function isObj(v: unknown): v is Obj {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}
const str = (v: unknown): string | null => (typeof v === 'string' ? v : null)
const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)
const STREAM_EMIT_MS = 120

/** "Stop by b with text": a notice, the session blocked, and (with a kind) the turn's blocker. */
export function stopBy(host: RunnerHost, t: Turn, b: Obstacle, text: string): void {
  const cleaned = host.cleanText(text, 1000)
  const ev: Record<string, unknown> & { id: string; kind: string; ts: number } = {
    id: 'e:' + randomUUID(),
    kind: 'notice',
    ts: Date.now(),
    text: cleaned || b.text,
    tone: b.tone,
  }
  if (b.kind) ev.blocker = b.kind
  host.putEvent(t.id, ev)
  host.blockSession(t.id, b)
  if (b.kind) t.blocker = b
}

function bucketOf(w: unknown): Bucket | null {
  if (!isObj(w)) return null
  const u = num(w.utilization)
  const r = num(w.resetsAt)
  if (u === null || !r) return null
  return { pct: u <= 1 ? u * 100 : u, resetsAt: r * 1000 }
}

export function handleMessage(host: RunnerHost, t: Turn, msg: unknown): void {
  if (!isObj(msg)) return
  const id = t.id
  const type = msg.type
  const subtype = str(msg.subtype)

  // 1. Background agent progress.
  if (type === 'system' && subtype !== null && subtype.startsWith('task_')) {
    host.sdkTask(id, msg)
    return
  }
  // 2. An agent's own turns.
  if (msg.parent_tool_use_id) return

  switch (type) {
    case 'system': {
      if (subtype === 'init') {
        const live = host.getSession(id)
        host.upsertSession(id, {
          model: msg.model ?? live?.model,
          permissionMode: msg.permissionMode ?? live?.permissionMode,
        })
      } else if (subtype === 'api_retry') {
        const attempt = num(msg.attempt) ?? 1
        const max = num(msg.max_retries) ?? '?'
        host.setState(id, 'working', `Retrying (${attempt} of ${max})`)
      }
      return
    }
    case 'auth_status': {
      const error = str(msg.error)
      if (error) {
        stopBy(host, t, host.classifyApiError({ error: 'authentication_failed', text: error, builtIn: t.builtIn, at: Date.now() }), error)
      }
      return
    }
    case 'stream_event':
      return streamEvent(host, t, msg.event)
    case 'assistant':
      return onReply(host, t, msg)
    case 'user':
      return userMessage(host, t, msg)
    case 'rate_limit_event':
      return rateLimit(host, t, msg.rate_limit_info)
    case 'result':
      return result(host, t, msg)
    default:
      return
  }
}

function streamEvent(host: RunnerHost, t: Turn, event: unknown): void {
  if (!isObj(event)) return
  const id = t.id
  if (event.type === 'message_start') {
    const message = event.message
    t.streamingId = isObj(message) ? str(message.id) : null
    return
  }
  if (event.type === 'content_block_delta') {
    const delta = event.delta
    if (!isObj(delta) || delta.type !== 'text_delta' || t.streamingId === null) return
    const text = str(delta.text) ?? ''
    const evId = 't:' + t.streamingId
    const now = Date.now()
    const existing = t.p.byId.get(evId)
    if (existing && existing.kind === 'assistant') {
      existing.text = (typeof existing.text === 'string' ? existing.text : '') + text
      existing.streaming = true
    } else {
      const ev = { id: evId, kind: 'assistant', ts: now, text, streaming: true }
      t.p.events.push(ev)
      t.p.byId.set(evId, ev)
    }
    if (t.lastEmit === null || now - t.lastEmit > STREAM_EMIT_MS) {
      t.lastEmit = now
      host.emitEvent(id, evId)
    }
    if (host.getSession(id)?.activity !== 'Writing') host.setState(id, 'working', 'Writing')
    return
  }
  if (event.type === 'content_block_start') {
    const block = event.content_block
    if (isObj(block) && block.type === 'thinking' && host.getSession(id)?.activity !== 'Thinking') {
      host.setState(id, 'working', 'Thinking')
    }
  }
}

function onReply(host: RunnerHost, t: Turn, msg: Obj): void {
  const id = t.id
  const message = isObj(msg.message) ? msg.message : {}
  const content = Array.isArray(message.content) ? (message.content as unknown[]) : []

  if (msg.error) {
    const text = content
      .filter((b): b is Obj => isObj(b) && b.type === 'text')
      .map((b) => str(b.text) ?? '')
      .join('\n')
    const b = host.classifyApiError({
      error: String(msg.error),
      text,
      rateLimitInfo: t.refused ?? null,
      builtIn: t.builtIn,
      at: Date.now(),
    })
    stopBy(host, t, b, text)
    return
  }

  const model = str(message.model)
  if (model !== null && model !== '<synthetic>' && content.length > 0) host.sessionHealthy(id, t.askedAt, model)

  const messageId = str(message.id) ?? ''
  for (const block of content) {
    if (!isObj(block)) continue
    if (block.type === 'tool_use') {
      const toolId = str(block.id) ?? ''
      const name = str(block.name) ?? ''
      const input = isObj(block.input) ? block.input : {}
      if (name === 'Workflow' && typeof input.script === 'string') t.scripts.set(toolId, input.script)
      const started = host.startTool(id, toolId, name, input)
      host.setState(id, 'working', `${name}: ${started?.summary ?? ''}`)
      continue
    }
    host.feedAssistantBlock(t.p, messageId, block, Date.now())
    if (block.type === 'text') host.emitEvent(id, 't:' + messageId)
    else if (block.type === 'thinking') host.emitEvent(id, 'th:' + messageId)
    if (block.type === 'text' && typeof block.text === 'string' && block.text.trim() !== '') {
      host.upsertSession(id, { lastText: host.trimText(block.text, 200) })
    }
  }

  if (isObj(message.usage)) {
    const u = message.usage
    const used = (num(u.input_tokens) ?? 0) + (num(u.cache_read_input_tokens) ?? 0) + (num(u.cache_creation_input_tokens) ?? 0)
    if (used > 0) {
      // The window comes from the host (the same place as the session's usage strip); its answer is used as it is.
      let pct: number | undefined
      try {
        pct = host.contextPct(id, model, used)
      } catch (err) {
        host.log('[sdk]', id, 'context figure failed:', err) // contextPct is left as it was
      }
      if (pct !== undefined) host.upsertSession(id, { contextPct: pct })
    }
  }
}

const SKIPPED_PREFIX = '[Tool call skipped:'

/** A tool_result for a call the turn paused before running: `is_error` exactly true and its text starting with the words. */
function isSkippedCall(block: Obj): boolean {
  if (block.is_error !== true) return false
  const c = block.content
  let text: string
  if (typeof c === 'string') text = c
  else if (Array.isArray(c)) {
    text = c
      .filter((b): b is Obj => isObj(b) && b.type === 'text' && typeof b.text === 'string')
      .map((b) => b.text as string)
      .join('\n')
  } else return false
  return text.trimStart().startsWith(SKIPPED_PREFIX)
}

function userMessage(host: RunnerHost, t: Turn, msg: Obj): void {
  const id = t.id
  t.askedAt = Date.now()
  const message = isObj(msg.message) ? msg.message : {}
  const content = Array.isArray(message.content) ? (message.content as unknown[]) : []
  for (const block of content) {
    if (!isObj(block) || block.type !== 'tool_result') continue
    const toolUseId = str(block.tool_use_id)
    if (toolUseId === null) continue
    const ev = t.p.byId.get(toolUseId)
    if (!ev || ev.kind !== 'tool') continue
    if (isSkippedCall(block)) {
      // A call Claude Code never ran (Change 4): it had no effects, so it leaves the chat.
      host.dropEvent(id, ev.id)
      t.scripts.delete(toolUseId)
      continue
    }
    const now = Date.now()
    host.applyToolResult(ev, block, msg.tool_use_result, now)
    host.emitEvent(id, ev.id)
    host.applyLinks(id, host.resultLinks(ev, toolUseId, msg.tool_use_result, now, t.scripts.get(toolUseId), block.content))
  }
  host.setState(id, 'working', 'Thinking')
}

function rateLimit(host: RunnerHost, t: Turn, info: unknown): void {
  if (!isObj(info)) return
  const now = Date.now()
  const windows = isObj(info.unifiedWindows) ? info.unifiedWindows : {}
  host.offerUsage(bucketOf(windows.five_hour), bucketOf(windows.seven_day), now)
  if (info.status === 'rejected' && t.builtIn) {
    t.refused = info
    host.blockSession(t.id, { ...host.classifyApiError({ error: 'rate_limit', rateLimitInfo: info, builtIn: t.builtIn, at: now }), kind: null })
  }
}

function errorsText(v: unknown): string {
  return Array.isArray(v) ? v.map((e) => String(e)).join('\n') : ''
}

const LIMIT_STATUSES = [401, 402, 403, 429]

function result(host: RunnerHost, t: Turn, msg: Obj): void {
  const id = t.id
  const ok = !msg.is_error
  t.ok = ok
  if (t.stopAsked()) return

  const status = num(msg.api_error_status)
  if (!ok && !t.blocker && (msg.terminal_reason === 'blocking_limit' || (status !== null && LIMIT_STATUSES.includes(status)))) {
    const text = str(msg.result) || errorsText(msg.errors) || ''
    const error = status === 401 || status === 403 ? 'authentication_failed' : status === 402 ? 'unknown' : 'rate_limit'
    const b = host.classifyApiError({ error, status, text, rateLimitInfo: t.refused ?? null, builtIn: t.builtIn, at: Date.now() })
    stopBy(host, t, b, text)
  }

  const cost = num(msg.total_cost_usd)
  if (cost !== null) host.upsertSession(id, { costUsd: (host.getSession(id)?.costUsd ?? 0) + cost })

  if (t.blocker) return

  const now = Date.now()
  host.putEvent(id, {
    id: 'r:' + randomUUID(),
    kind: 'result',
    ts: now,
    ok,
    durationMs: num(msg.duration_ms) ?? now - t.started,
    costUsd: cost,
    turns: num(msg.num_turns) ?? 0,
    error: ok ? null : errorsText(msg.errors) || str(msg.result) || str(msg.subtype) || 'Error',
  })
}
