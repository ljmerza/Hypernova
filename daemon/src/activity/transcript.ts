// Incremental reader for one Claude Code transcript file. It keeps only small per-day numbers,
// the committed busy intervals, and the ids needed for de-duplication; never the text.

import { open } from 'node:fs/promises'
import { setImmediate as yieldToLoop } from 'node:timers/promises'
import { basename } from 'node:path'
import { dateKey, MINUTE, type Interval } from './calendar.ts'
import { lineKey, messageKey, type Claimant, type Ownership } from './copies.ts'

export const MAX_GAP = 15 * MINUTE
const READ_BLOCK = 1024 * 1024
const HUGE_LINE = 64 * 1024

export type TokenCounts = { fresh: number; written: number; cacheRead: number; cacheStored: number }
export const zeroTally = (): TokenCounts => ({ fresh: 0, written: 0, cacheRead: 0, cacheStored: 0 })
export const tallySum = (t: TokenCounts): number => t.fresh + t.written + t.cacheRead + t.cacheStored
export function addTally(into: TokenCounts, from: TokenCounts): void {
  into.fresh += from.fresh
  into.written += from.written
  into.cacheRead += from.cacheRead
  into.cacheStored += from.cacheStored
}

export type CapKind = 'short' | 'weekly' | 'model'
export type LimitEvent = { kind: CapKind; words: string; at: number }

/** Numbers one file contributes to one day (or one copied message contributes). */
export type Contribution = {
  tally: TokenCounts
  asked: number
  tools: Map<string, number>
  files: Set<string>
}
const newContribution = (): Contribution => ({ tally: zeroTally(), asked: 0, tools: new Map(), files: new Set() })

type CurrentMessage = { id: number; day: string; usage: TokenCounts; toolIds: Set<string>; target: Contribution }

/** A call this reading counted and no result has answered yet: what it added, so a skipped result can take it back. */
type OpenCall = { target: Contribution; name: string; path: string | null }

const SKIPPED_WORDS = '[Tool call skipped:'

/** True for the result Claude Code writes for a call it never ran because the turn paused on a question. */
export function isSkippedResult(item: any): boolean {
  if (!item || typeof item !== 'object' || item.type !== 'tool_result' || item.is_error !== true) return false
  const c = item.content
  let text: string
  if (typeof c === 'string') text = c
  else if (Array.isArray(c)) {
    text = c.filter((x: any) => x && x.type === 'text' && typeof x.text === 'string').map((x: any) => x.text).join('\n')
  } else return false
  return text.trimStart().startsWith(SKIPPED_WORDS)
}

const BUILTIN_COMMANDS = new Set([
  'effort', 'model', 'clear', 'compact', 'context', 'help', 'config', 'resume', 'exit', 'quit', 'login', 'logout',
  'cost', 'status', 'doctor', 'init', 'memory', 'permissions', 'hooks', 'agents', 'mcp', 'add-dir', 'bug', 'fast',
  'vim', 'theme', 'usage', 'stats', 'export', 'ide', 'terminal-setup', 'release-notes', 'upgrade', 'privacy-settings',
  'output-style', 'statusline', 'rewind', 'todos', 'plugin', 'plugins', 'feedback', 'install-github-app', 'migrate-installer',
  'sandbox', 'tasks', 'bashes', 'rename', 'allowed-tools', 'continue', 'copy',
])

const PLUMBING = ['<local-command-stdout>', '<local-command-caveat>', '<bash-input>', '<bash-stdout>', '<bash-stderr>',
  '<local-command-stderr>']

const WRITING_TOOLS = new Set(['Edit', 'Write', 'MultiEdit', 'NotebookEdit'])

export function groupTool(name: string): string {
  return name.startsWith('mcp__') ? 'MCP' : name
}

function parseTime(v: unknown): number | null {
  if (typeof v !== 'string') return null
  const t = Date.parse(v)
  return Number.isFinite(t) ? t : null
}

function num(v: unknown): number {
  return typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : 0
}

function normalizeText(text: string): string {
  return text.replace(/\s+/g, ' ').trim()
}

/** Text of a user message's content, and whether it is a tool result. */
function userContent(content: unknown): { text: string; toolResult: boolean } {
  if (typeof content === 'string') return { text: content, toolResult: false }
  if (!Array.isArray(content)) return { text: '', toolResult: false }
  let toolResult = false
  const parts: string[] = []
  for (const item of content) {
    if (!item || typeof item !== 'object') continue
    if (item.type === 'tool_result') toolResult = true
    else if (item.type === 'text' && typeof item.text === 'string') parts.push(item.text)
  }
  return { text: parts.join('\n'), toolResult }
}

export type UserKind =
  | { kind: 'prompt'; text: string }
  | { kind: 'command'; asked: boolean; text: string }
  | { kind: 'notification' }
  | { kind: 'other' }

/** Classifies the text of a user entry by how it begins. */
export function userTextKind(raw: string): UserKind {
  const text = raw.trimStart()
  if (text === '') return { kind: 'other' }
  if (text.startsWith('<command-name>') || text.startsWith('<command-message>')) {
    const name = /<command-name>\s*\/?([^<\s]*)\s*<\/command-name>/.exec(text)?.[1] ?? ''
    const args = (/<command-args>([\s\S]*?)<\/command-args>/.exec(text)?.[1] ?? '').trim()
    const asked = args !== '' && name !== '' && !BUILTIN_COMMANDS.has(name.toLowerCase())
    return { kind: 'command', asked, text: name ? `/${name}${args ? ' ' + args : ''}` : args }
  }
  if (PLUMBING.some((p) => text.startsWith(p))) return { kind: 'other' }
  if (text.startsWith('<task-notification>')) return { kind: 'notification' }
  if (text.startsWith('<system-reminder>')) return { kind: 'other' }
  if (text.startsWith('[Request interrupted')) return { kind: 'other' }
  return { kind: 'prompt', text }
}

/** Recognizes a usage-limit API error. Returns null for anything else (credit, spend, login...). */
export function parseLimit(text: string): { kind: CapKind; words: string } | null {
  const old = /Claude AI usage limit reached\|(\d+)/.exec(text)
  if (old) return { kind: 'short', words: old[1] }
  const m = /hit your ([^·\n]*?)\s*limit\b/i.exec(text)
  if (!m) return null
  const what = m[1].trim().toLowerCase()
  if (/credit|spend|login|billing|budget|org|usage/.test(what) || what === '') return null
  const resets = /resets?\s+([^\n]*)/i.exec(text.slice(m.index + m[0].length))
  const words = resets ? resets[1].trim() : ''
  const rest = what.replace(/\bweekly\b/, '').trim()
  let kind: CapKind
  if (what === 'session' || /^(5|five)[- ]?hour$/.test(what)) kind = 'short'
  else if (rest === '') kind = 'weekly'
  else kind = 'model'
  return { kind, words }
}

export class TranscriptFile {
  readonly path: string
  readonly kind: 'main' | 'sub'
  readonly sessionId: string
  readonly owners: Ownership
  readonly claimant: Claimant

  size = 0
  mtimeMs = 0
  ino = 0
  birthtimeMs = 0 // with ino, the file's identity (Change 6); 0 where the system gives none
  offset = 0

  firstTs: number | null = null // first line of its own (not copied)
  firstCwd: string | null = null
  promptTitle = ''
  copyTitle = '' // first user text among copied lines: the title only if nothing of its own has one
  customTitle = ''
  aiTitle = ''

  // turn state
  private inTurn = false
  private lastTs: number | null = null
  private pending: Interval[] = []
  intervals: Interval[] = []

  private ids = new Set<number>() // message ids counted in this file
  /** Hashed ids of lines this file holds that an older file holds too. */
  foreign = new Map<number, Claimant>()
  private cur: CurrentMessage | null = null
  days = new Map<string, Contribution>()
  limits: LimitEvent[] = []
  private queued = new Map<string, number>()
  /** Calls counted in this reading and not yet answered by any result, by tool_use id. */
  private openCalls = new Map<string, OpenCall>()
  /** For each path an open call added, that call's id, until another counted call names the path. */
  private pathAdders = new Map<string, string>()
  private lastSeenTs: number | null = null

  constructor(path: string, kind: 'main' | 'sub', sessionId: string, owners: Ownership) {
    this.path = path
    this.kind = kind
    this.sessionId = sessionId
    this.owners = owners
    this.claimant = owners.claimant(path, basename(path))
  }

  title(): string {
    return this.customTitle || this.aiTitle || this.promptTitle || this.copyTitle
  }

  /**
   * Decides whether a line is a copy of one held by an older file (by its uuid, or an assistant message's id),
   * and otherwise claims its ids for this file. The first timestamped line fixes the file's age.
   */
  private isCopy(ts: number | null, marked: boolean, uuid: unknown, messageId: unknown): boolean {
    if (ts !== null && !this.headSeen) {
      this.headSeen = true
      const was = this.owners.setHead(this.claimant, ts, marked)
      // lines judged before the file's age was known may have been judged wrongly
      if (was === 'first' && this.foreign.size > 0) this.owners.stale.add(this.path)
    }
    const keys: number[] = []
    if (typeof uuid === 'string' && uuid !== '') keys.push(lineKey(uuid))
    if (typeof messageId === 'string' && messageId !== '') keys.push(messageKey(messageId))
    let holder: Claimant | undefined
    for (const k of keys) holder ??= this.owners.olderHolder(this.claimant, k)
    if (holder) for (const k of keys) this.foreign.set(k, this.owners.olderHolder(this.claimant, k) ?? holder)
    else for (const k of keys) this.owners.claim(this.claimant, k)
    return holder !== undefined
  }
  private headSeen = false

  private day(key: string): Contribution {
    let d = this.days.get(key)
    if (!d) this.days.set(key, (d = newContribution()))
    return d
  }

  private addInterval(s: number, e: number): void {
    if (e <= s) return
    const last = this.intervals[this.intervals.length - 1]
    if (last && s >= last[0] && s <= last[1]) {
      if (e > last[1]) last[1] = e
    } else {
      this.intervals.push([s, e])
    }
  }

  /**
   * Feeds one time-bearing line to the busy-time tracker. A copied line (`own` false) still moves the turn
   * along (it can start a turn, and it is where the next step begins), but a step ending at it adds nothing,
   * and it ends nothing: the time it covers is the older file's.
   */
  private timeLine(ts: number, start: boolean, endEligible: boolean, own: boolean): void {
    if (this.kind === 'sub') {
      if (own && this.lastTs !== null && ts > this.lastTs && ts - this.lastTs <= MAX_GAP) this.addInterval(this.lastTs, ts)
      if (this.lastTs === null || ts > this.lastTs) this.lastTs = ts
      return
    }
    if (start) {
      this.inTurn = true
      this.pending = []
      this.lastTs = ts
      return
    }
    if (!this.inTurn || this.lastTs === null) return
    if (ts > this.lastTs) {
      if (own && ts - this.lastTs <= MAX_GAP) this.pending.push([this.lastTs, ts])
      this.lastTs = ts
    }
    if (endEligible && own) {
      for (const [s, e] of this.pending) this.addInterval(s, e)
      this.pending = []
    }
  }

  /** A line over 64 KB that is a tool result: only its timestamp (and uuid) is used. */
  hugeToolResult(ts: number | null, marked: boolean, uuid: string | null): void {
    const copy = this.isCopy(ts, marked, uuid, undefined) || marked
    if (ts === null) return
    if (!copy) this.noteOwnTime(ts, null)
    this.timeLine(ts, false, true, !copy)
  }

  private noteOwnTime(ts: number, cwd: unknown): void {
    if (this.firstTs === null) this.firstTs = ts
    if (this.firstCwd === null && typeof cwd === 'string' && cwd !== '') this.firstCwd = cwd
    this.lastSeenTs = ts
  }

  line(obj: any): void {
    if (!obj || typeof obj !== 'object') return
    const type = obj.type
    if (type === 'custom-title') {
      if (typeof obj.customTitle === 'string' && obj.customTitle.trim()) this.customTitle = normalizeText(obj.customTitle)
      return
    }
    if (type === 'ai-title') {
      if (typeof obj.aiTitle === 'string' && obj.aiTitle.trim()) this.aiTitle = normalizeText(obj.aiTitle)
      return
    }
    const marked = obj.forkedFrom !== undefined && obj.forkedFrom !== null && obj.forkedFrom !== false
    const parsedTs = parseTime(obj.timestamp)
    const messageId = type === 'assistant' && obj.message && typeof obj.message === 'object' ? obj.message.id : undefined
    // foreign: an older file holds this line or message. Such a line adds nothing here.
    const foreign = this.isCopy(parsedTs, marked, obj.uuid, messageId)
    // copied: foreign, or marked by a fork. A marked line no older file holds still counts its message once
    // (its tokens, tools and files), but never as a prompt, busy time, or the session's start.
    const copied = foreign || marked
    if (!copied && parsedTs !== null) this.noteOwnTime(parsedTs, obj.cwd)
    else if (!copied && this.firstCwd === null && typeof obj.cwd === 'string' && obj.cwd) this.firstCwd = obj.cwd
    const ts = parsedTs ?? (copied ? null : this.lastSeenTs)

    if (type === 'assistant') {
      if (!foreign) this.assistant(obj, ts, copied)
      if (parsedTs !== null) this.timeLine(parsedTs, false, true, !copied)
      return
    }
    if (type === 'user') {
      this.answerCalls(obj.message?.content)
      const { text, toolResult } = userContent(obj.message?.content)
      const isToolResult = toolResult || obj.toolUseResult !== undefined
      let start = false
      if (!isToolResult && this.kind === 'main' && obj.isSidechain !== true) {
        const c = userTextKind(text)
        if (c.kind === 'command') {
          start = true
          if (c.asked && ts !== null) this.ask(ts, c.text, !copied)
        } else if (c.kind === 'notification') {
          start = true
        } else if (c.kind === 'prompt' && obj.isCompactSummary !== true && obj.isMeta !== true) {
          start = true
          if (obj.promptSource !== 'system' && ts !== null) this.ask(ts, c.text, !copied)
        }
      }
      if (parsedTs !== null) this.timeLine(parsedTs, start, isToolResult, !copied)
      return
    }
    if (type === 'attachment') {
      const a = obj.attachment
      let start = false
      if (this.kind === 'main' && a && typeof a === 'object' && a.type === 'queued_command') {
        if (a.commandMode === 'task-notification') {
          start = true
        } else if (a.commandMode === undefined || a.commandMode === 'prompt') {
          const promptText = typeof a.prompt === 'string' ? a.prompt : userContent(a.prompt).text
          const at = parseTime(a.timestamp) ?? ts
          const c = userTextKind(promptText)
          if (at !== null && (c.kind === 'prompt' || (c.kind === 'command' && c.asked))) {
            this.queue(at, c.text, !copied)
          }
        }
      }
      if (parsedTs !== null) this.timeLine(parsedTs, start, false, !copied)
      return
    }
    if (parsedTs !== null) this.timeLine(parsedTs, false, false, !copied)
  }

  /** A queued message. A copied one isn't counted, but its delivery is still recognised as a delivery. */
  private queue(at: number, text: string, count: boolean): void {
    const key = normalizeText(text)
    this.queued.set(key, (this.queued.get(key) ?? 0) + 1)
    if (!count) {
      if (!this.copyTitle) this.copyTitle = key.slice(0, 200)
      return
    }
    this.day(dateKey(at)).asked++
    if (!this.promptTitle) this.promptTitle = key.slice(0, 200)
  }

  private ask(ts: number, text: string, count: boolean): void {
    const key = normalizeText(text)
    const waiting = this.queued.get(key) ?? 0
    if (waiting > 0) {
      // the delivery of a message already counted when it was queued
      if (waiting === 1) this.queued.delete(key)
      else this.queued.set(key, waiting - 1)
      return
    }
    if (!count) {
      if (!this.copyTitle) this.copyTitle = key.slice(0, 200)
      return
    }
    this.day(dateKey(ts)).asked++
    if (!this.promptTitle) this.promptTitle = key.slice(0, 200)
  }

  private assistant(obj: any, ts: number | null, copied: boolean): void {
    const msg = obj.message
    if (!msg || typeof msg !== 'object') return
    if (obj.isApiErrorMessage === true && !copied && ts !== null) {
      const text = Array.isArray(msg.content)
        ? msg.content.map((c: any) => (typeof c?.text === 'string' ? c.text : '')).join('\n')
        : typeof msg.content === 'string' ? msg.content : ''
      const lim = parseLimit(text)
      if (lim) this.limits.push({ ...lim, at: ts })
    }
    const raw: string | undefined = typeof msg.id === 'string' ? msg.id : typeof obj.uuid === 'string' ? obj.uuid : undefined
    if (!raw || ts === null) return
    const id = messageKey(raw)
    let cur: CurrentMessage
    if (this.cur && this.cur.id === id) {
      cur = this.cur
    } else {
      if (this.ids.has(id)) return // a non-consecutive repeat of a message already counted
      this.ids.add(id)
      const day = dateKey(ts)
      cur = { id, day, usage: zeroTally(), toolIds: new Set(), target: this.day(day) }
      this.cur = cur
    }
    this.applyMessage(cur, msg)
  }

  private applyMessage(cur: CurrentMessage, msg: any): void {
    const u = msg.usage
    if (u && typeof u === 'object') {
      const next: TokenCounts = {
        fresh: Math.max(cur.usage.fresh, num(u.input_tokens)),
        written: Math.max(cur.usage.written, num(u.output_tokens)),
        cacheRead: Math.max(cur.usage.cacheRead, num(u.cache_read_input_tokens)),
        cacheStored: Math.max(cur.usage.cacheStored, num(u.cache_creation_input_tokens)),
      }
      const t = cur.target.tally
      t.fresh += next.fresh - cur.usage.fresh
      t.written += next.written - cur.usage.written
      t.cacheRead += next.cacheRead - cur.usage.cacheRead
      t.cacheStored += next.cacheStored - cur.usage.cacheStored
      cur.usage = next
    }
    if (!Array.isArray(msg.content)) return
    msg.content.forEach((item: any, i: number) => {
      if (!item || item.type !== 'tool_use' || typeof item.name !== 'string') return
      const tid = typeof item.id === 'string' ? item.id : `${i}:${item.name}`
      if (cur.toolIds.has(tid)) return
      cur.toolIds.add(tid)
      const name = groupTool(item.name)
      cur.target.tools.set(name, (cur.target.tools.get(name) ?? 0) + 1)
      let added: string | null = null
      if (WRITING_TOOLS.has(item.name) && item.input && typeof item.input === 'object') {
        const p = item.name === 'NotebookEdit' ? (item.input.notebook_path ?? item.input.file_path) : item.input.file_path
        if (typeof p === 'string' && p !== '') {
          // another counted call names the path: the open call that added it can no longer take it back
          const adder = this.pathAdders.get(p)
          if (adder !== undefined) {
            const call = this.openCalls.get(adder)
            if (call) call.path = null
            this.pathAdders.delete(p)
          }
          if (!cur.target.files.has(p)) {
            cur.target.files.add(p)
            added = p
          }
        }
      }
      if (typeof item.id === 'string' && item.id !== '') {
        const old = this.openCalls.get(item.id)
        if (old) this.forget(item.id, old)
        this.openCalls.set(item.id, { target: cur.target, name, path: added })
        if (added !== null) this.pathAdders.set(added, item.id)
      }
    })
  }

  private forget(id: string, call: OpenCall): void {
    this.openCalls.delete(id)
    if (call.path !== null && this.pathAdders.get(call.path) === id) this.pathAdders.delete(call.path)
  }

  /**
   * Any result answers the open call with its id. A skipped call's result also takes back what that call added:
   * its tool run, and the path it added if no other counted call has named that path since.
   */
  private answerCalls(content: unknown): void {
    if (!Array.isArray(content) || this.openCalls.size === 0) return
    for (const item of content) {
      if (!item || typeof item !== 'object' || item.type !== 'tool_result' || typeof item.tool_use_id !== 'string') continue
      const call = this.openCalls.get(item.tool_use_id)
      if (!call) continue
      this.forget(item.tool_use_id, call)
      if (!isSkippedResult(item)) continue
      const left = (call.target.tools.get(call.name) ?? 0) - 1
      if (left > 0) call.target.tools.set(call.name, left)
      else call.target.tools.delete(call.name)
      if (call.path !== null) call.target.files.delete(call.path)
    }
  }
}

/** Cheap scan of a huge line: is it a tool result, and when was it written? */
function scanHugeLine(buf: Buffer): { toolResult: boolean; ts: number | null; copied: boolean; uuid: string | null } {
  const s = buf.toString('latin1')
  const toolResult = s.includes('"type":"user"') && (s.includes('"toolUseResult"') || s.includes('"tool_result"'))
  if (!toolResult) return { toolResult, ts: null, copied: false, uuid: null }
  let ts: number | null = null
  let uuid: string | null = null
  const preferred = /"uuid":"([^"]*)","timestamp":"([^"]+)"/.exec(s)
  if (preferred) {
    uuid = preferred[1]
    ts = parseTime(preferred[2])
  } else {
    const any = /"timestamp":"(\d{4}-\d{2}-\d{2}T[^"]+)"/.exec(s)
    if (any) ts = parseTime(any[1])
    uuid = /"uuid":"([^"]+)"/.exec(s)?.[1] ?? null
  }
  return { toolResult, ts, copied: s.includes('"forkedFrom":') && !s.includes('"forkedFrom":null'), uuid }
}

/** Reads what was appended to `f` since its offset, up to `size`, in ~1 MB pieces. */
export async function readAppended(f: TranscriptFile, size: number): Promise<void> {
  const fh = await open(f.path, 'r')
  try {
    const buf = Buffer.allocUnsafe(READ_BLOCK)
    let pos = f.offset
    let carry: Buffer[] = []
    let carryLen = 0
    while (pos < size) {
      const { bytesRead } = await fh.read(buf, 0, Math.min(READ_BLOCK, size - pos), pos)
      if (bytesRead <= 0) break
      const chunk = buf.subarray(0, bytesRead)
      let from = 0
      let nl = chunk.indexOf(10, from)
      while (nl !== -1) {
        const piece = chunk.subarray(from, nl)
        const line = carryLen > 0 ? Buffer.concat([...carry, piece], carryLen + piece.length) : piece
        carry = []
        carryLen = 0
        handleLine(f, line)
        f.offset = pos + nl + 1
        from = nl + 1
        nl = chunk.indexOf(10, from)
      }
      if (from < bytesRead) {
        carry.push(Buffer.from(chunk.subarray(from)))
        carryLen += bytesRead - from
      }
      pos += bytesRead
      await yieldToLoop()
    }
  } finally {
    await fh.close()
  }
}

function handleLine(f: TranscriptFile, line: Buffer): void {
  if (line.length > HUGE_LINE) {
    const scan = scanHugeLine(line)
    if (scan.toolResult) {
      f.hugeToolResult(scan.ts, scan.copied, scan.uuid)
      return
    }
  }
  const text = line.toString('utf8').trim()
  if (text === '') return
  let obj: unknown
  try {
    obj = JSON.parse(text)
  } catch {
    return // damaged line
  }
  f.line(obj)
}
