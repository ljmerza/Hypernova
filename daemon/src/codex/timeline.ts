// Pure translation of Codex's thread items into chat events. No state, no I/O.
import type { ChatEvent, Patch, Hunk, TimelineHelpers } from './contract.ts'

const HUNK = /^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@/

export function parseUnifiedDiff(path: string, patch: string): Patch | null {
  const hunks: Hunk[] = []
  let current: Hunk | null = null
  let added = 0
  let removed = 0
  for (const line of patch.split('\n')) {
    const h = HUNK.exec(line)
    if (h) {
      current = {
        oldStart: Number(h[1]), oldLines: h[2] === undefined ? 1 : Number(h[2]),
        newStart: Number(h[3]), newLines: h[4] === undefined ? 1 : Number(h[4]),
        lines: [],
      }
      hunks.push(current)
      continue
    }
    if (!current) continue
    const c = line[0]
    if (c !== ' ' && c !== '+' && c !== '-' && c !== '\\') continue
    current.lines.push(line)
    if (c === '+') added++
    else if (c === '-') removed++
  }
  if (hunks.length === 0) return null
  return { path, added, removed, hunks }
}

type ToolStatus = 'running' | 'done' | 'error'

function mapped(status: unknown): ToolStatus {
  if (status === 'inProgress') return 'running'
  if (status === 'failed' || status === 'declined') return 'error'
  return 'done'
}

const num = (v: unknown): number | null => (typeof v === 'number' ? v : null)
const isPlainObject = (v: unknown): v is Record<string, unknown> =>
  !!v && typeof v === 'object' && !Array.isArray(v) && (Object.getPrototypeOf(v) === Object.prototype || Object.getPrototypeOf(v) === null)

export function rowsOfItem(item: any, ts: number, h: TimelineHelpers, live: boolean = false): ChatEvent[] {
  if (!item || typeof item !== 'object' || typeof item.id !== 'string') return []
  const id: string = item.id
  switch (item.type) {
    case 'userMessage': {
      const parts: any[] = Array.isArray(item.content) ? item.content : []
      const text = parts.filter((p) => p?.type === 'text' && typeof p.text === 'string').map((p) => p.text).join('\n')
      const files = parts
        .filter((p) => (p?.type === 'mention' || p?.type === 'localImage') && typeof p.path === 'string')
        .map((p) => p.path as string)
      const ev = h.userRow('u:' + (item.clientId ?? id), ts, h.joinFiles(text, files))
      if (ev.kind === 'user' && typeof item.clientId === 'string') ev.clientId = item.clientId
      return [ev]
    }
    case 'agentMessage':
      return [{ id: 't:' + id, kind: 'assistant', ts, text: String(item.text ?? ''), streaming: live }]
    case 'reasoning': {
      const join = (v: unknown) => (Array.isArray(v) ? v.join('') : '')
      const chars = (join(item.summary) + join(item.content)).length
      if (chars <= 0 && !live) return []
      return [{ id: 'th:' + id, kind: 'thinking', ts, chars }]
    }
    case 'commandExecution': {
      const actions: any[] | null = Array.isArray(item.commandActions) ? item.commandActions : null
      const a = actions && actions.length === 1 ? actions[0] : null
      let name: string
      let input: Record<string, unknown>
      if (a && a.type === 'read' && a.path) {
        name = 'Read'
        input = { file_path: a.path }
      } else if (a && a.type === 'search') {
        name = 'Grep'
        input = { pattern: a.query ?? a.command }
        if (a.path) input.path = a.path
      } else {
        name = 'Bash'
        input = { command: h.maskSecrets(String(a?.command ?? item.command ?? '')) }
      }
      const row = h.toolRow(id, name, input, ts)
      row.status = live && item.status === 'inProgress' ? 'running' : mapped(item.status)
      if (typeof item.aggregatedOutput === 'string' && item.aggregatedOutput !== '') {
        row.output = h.keepTail(h.maskSecrets(item.aggregatedOutput))
      }
      row.exitCode = num(item.exitCode)
      row.durationMs = num(item.durationMs)
      return [row]
    }
    case 'fileChange': {
      const changes: any[] = Array.isArray(item.changes) ? item.changes : []
      return changes.map((c, i) => {
        const path = String(c?.path ?? '')
        const row = h.toolRow(i === 0 ? id : `${id}#${i}`, c?.kind?.type === 'add' ? 'Write' : 'Edit', { file_path: path }, ts)
        row.status = mapped(item.status)
        row.diff = typeof c?.diff === 'string' ? parseUnifiedDiff(path, h.maskSecrets(c.diff)) : null
        return row
      })
    }
    case 'mcpToolCall': {
      const input = isPlainObject(item.arguments) ? item.arguments : {}
      const row = h.toolRow(id, `mcp__${item.server}__${item.tool}`, input, ts)
      row.status = mapped(item.status)
      let text = ''
      if (item.error?.message) text = String(item.error.message)
      else if (Array.isArray(item.result?.content)) {
        text = item.result.content.filter((c: any) => c?.type === 'text' && typeof c.text === 'string').map((c: any) => c.text).join('\n')
      }
      row.output = text ? h.keepTail(h.maskSecrets(text)) : null
      row.durationMs = num(item.durationMs)
      return [row]
    }
    case 'webSearch': {
      const row = h.toolRow(id, 'WebSearch', { query: String(item.query ?? '') }, ts)
      row.status = live ? 'running' : 'done'
      return [row]
    }
    case 'imageView': {
      const row = h.toolRow(id, 'Read', { file_path: String(item.path ?? '') }, ts)
      row.status = 'done'
      return [row]
    }
    case 'plan':
      if (live || !item.text) return []
      return [{ id: 'p:' + id, kind: 'notice', ts, text: String(item.text), tone: 'info' }]
    case 'contextCompaction':
      if (live) return []
      return [{ id: 'c:' + id, kind: 'notice', ts, text: 'Codex compacted the conversation to fit its context.', tone: 'info' }]
    default:
      return []
  }
}

export function rowOfTurnEnd(turn: any, ts: number): ChatEvent | null {
  if (!turn || turn.status === 'inProgress') return null
  if (turn.status === 'interrupted') return { id: 'r:' + turn.id, kind: 'notice', ts, text: 'Stopped.', tone: 'info' }
  const ok = turn.status === 'completed'
  return {
    id: 'r:' + turn.id, kind: 'result', ts, ok,
    durationMs: typeof turn.durationMs === 'number' ? turn.durationMs : 0,
    costUsd: null, turns: 1,
    error: ok ? null : String(turn.error?.message ?? 'Codex stopped with an error.'),
  }
}

export function rowsOfHistory(thread: any, h: TimelineHelpers): ChatEvent[] {
  const out: ChatEvent[] = []
  const turns: any[] = Array.isArray(thread?.turns) ? thread.turns : []
  for (const turn of turns) {
    const start = typeof turn?.startedAt === 'number' ? turn.startedAt * 1000 : 0
    const items: any[] = Array.isArray(turn?.items) ? turn.items : []
    items.forEach((item, i) => { out.push(...rowsOfItem(item, start + i, h, false)) })
    const end = rowOfTurnEnd(turn, typeof turn?.completedAt === 'number' ? turn.completedAt * 1000 : start + items.length)
    if (end) out.push(end)
  }
  return out
}
