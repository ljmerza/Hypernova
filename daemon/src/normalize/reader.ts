// Reading a Claude Code transcript a line at a time (Parts B and D to H).
// This module starts no process, writes no file and logs nothing.

import { basename, dirname } from 'node:path'
import type {
  AccountNote, AgentLink, Command, Diff, Ev, LimitNotice, QueueEntry, QueuedPrompt, ReaderPorts, ShellStart,
  TaskEnd, TranscriptReader, TranscriptState, ToolEv, Unsent, UserText, WorkflowPhase,
} from './contract.ts'
import { maskForTitle } from './masking.ts'
import { allText, stripColour, textBlocks, unescapeOutput, unwrapPasted } from './text.ts'

export type { TranscriptReader } from './contract.ts'

const SECRET_KEY = /token|passw|secret|key|auth|cookie|credential|bearer|signature|private/i
const PREFERRED = ['entity_id', 'query', 'url', 'path', 'file_path', 'name', 'id', 'title']
const FILE_TOOLS = new Set(['Read', 'Write', 'Edit', 'MultiEdit', 'NotebookEdit'])
const RECORD_TAGS = ['<command-message>', '<command-name>', '<command-args>', '<skill-format>', '<command-contents>']
const RECORD_NAMES = new Set(['command-message', 'command-name', 'command-args', 'skill-format', 'command-contents'])
const HIDDEN_PREFIXES = ['<system-reminder>', '<local-command-caveat>', '<task-notification>', 'Caveat:', '[Request interrupted']
const TASK_STATUSES = new Set(['completed', 'failed', 'killed', 'stopped'])
const CONTINUED: Record<string, string> = {
  limit: 'Continued by itself after the limit',
  manual: 'Continued after the limit',
  login: 'Continued by itself after signing in again',
  login_manual: 'Continued after signing in again',
}

function isObject(v: unknown): v is Record<string, any> {
  return typeof v === 'object' && v !== null
}

function trimmedText(v: unknown): string | null {
  return typeof v === 'string' && v.trim() ? v.trim() : null
}

function saysLaunched(r: any): boolean {
  return r?.status === 'async_launched' || r?.status === 'remote_launched'
}

// A string literal starting at i in a workflow script: its text and the position after its closing quote.
function literalAt(s: string, i: number): { text: string; end: number } | null {
  const q = s[i]
  if (q !== '"' && q !== "'" && q !== '`') return null
  let text = ''
  let j = i + 1
  while (j < s.length) {
    const c = s[j]
    if (c === '\\') {
      if (j + 1 >= s.length) return null
      text += s[j + 1]
      j += 2
      continue
    }
    if (c === q) return { text, end: j + 1 }
    text += c
    j++
  }
  return null
}

// The value of a key in a script, from `from` to `to`.
function valueOfKey(s: string, key: string, from = 0, to = s.length): string | null {
  const re = new RegExp(`\\b${key}\\s*:\\s*`, 'g')
  re.lastIndex = from
  const m = re.exec(s)
  if (!m || m.index >= to) return null
  return literalAt(s, m.index + m[0].length)?.text ?? null
}

function between(s: string, open: string, close: string): string {
  const i = s.indexOf(open)
  const j = s.lastIndexOf(close)
  if (i < 0 || j < 0 || j < i + open.length) return ''
  return s.slice(i + open.length, j)
}

function tagText(s: string, name: string): string | null {
  const open = `<${name}>`
  const i = s.indexOf(open)
  if (i < 0) return null
  const j = s.indexOf(`</${name}>`, i + open.length)
  if (j < 0) return null
  return s.slice(i + open.length, j).trim()
}

export function openTranscriptReader(ports: ReaderPorts): TranscriptReader {
  // One reader serves every transcript, so everything the specification says "the reader keeps"
  // is kept per state, in a WeakMap keyed by the state (the state's JSON stays exactly Part A).
  type Book = {
    agentFile: boolean
    queueSeq: number
    latest: number
    askedAt: number
    firstCommand: string | null
    pendingDequeues: number
    tokens: { turnAt: number; total: number; counting: boolean; reply: unknown; replyTokens: number }
    seen: Set<string>
    scripts: Map<string, string>
    inheritedLine: boolean
    // Change 3: what this state remembers for following Claude Code's own rewind.
    own: WeakSet<Ev>
    parents: Map<string, string | null>
    latestLine: string | null
  }
  const books = new WeakMap<TranscriptState, Book>()
  const freshBook = (agentFile: boolean): Book => ({
    agentFile, queueSeq: 0, latest: 0, askedAt: 0, firstCommand: null, pendingDequeues: 0,
    tokens: { turnAt: 0, total: 0, counting: false, reply: undefined, replyTokens: 0 },
    seen: new Set(), scripts: new Map(), inheritedLine: false,
    own: new WeakSet(), parents: new Map(), latestLine: null,
  })
  // A state not made by openState gets its own fresh book the first time it's seen.
  function bookOf(st: TranscriptState): Book {
    let b = books.get(st)
    if (!b) {
      b = freshBook(false)
      books.set(st, b)
    }
    return b
  }

  const agentStarters = new Set(['Agent', 'Task'])
  const startsAgents = (name: string): boolean => agentStarters.has(name) || name === 'Workflow'

  // ---- Part D: tool calls ----

  function short(p: unknown): string {
    if (typeof p !== 'string') return ''
    const parent = basename(dirname(p))
    const file = basename(p)
    return parent === '' || parent === '.' || parent === '/' ? file : `${parent}/${file}`
  }

  function callSummary(name: string, input: Record<string, unknown>): string {
    const i: Record<string, any> = input ?? {}
    switch (name) {
      case 'Bash':
        return String(i.command ?? '').split('\n')[0]
      case 'Read': case 'Write': case 'Edit': case 'MultiEdit': case 'NotebookEdit':
        return short(i.file_path ?? i.notebook_path)
      case 'Grep':
        return `“${String(i.pattern ?? '')}”` + (i.path ? ` in ${short(i.path)}` : '')
      case 'Glob':
        return String(i.pattern ?? '')
      case 'WebFetch':
        return String(i.url ?? '')
      case 'WebSearch':
        return String(i.query ?? '')
      case 'Task': case 'Agent':
        return String(i.description ?? i.subagent_type ?? 'subagent')
      case 'Workflow':
        return nameOfWorkflow(i)
      case 'TodoWrite':
        return 'Update the to-do list'
      case 'AskUserQuestion':
        return 'A question for you'
      case 'ExitPlanMode':
        return 'Plan ready for review'
    }
    if (typeof name === 'string' && name.startsWith('mcp__')) return name.split('__').slice(1).join(' · ')
    return name
  }

  function valueCheck(v: unknown, preferred: boolean): string | null {
    if (preferred && typeof v === 'number' && Number.isFinite(v)) return String(v)
    if (preferred && Array.isArray(v)) {
      const r = valueCheck(v[0], true)
      return r !== null && v.length > 1 ? `${r} +${v.length - 1}` : r
    }
    if (typeof v !== 'string') return null
    if (!preferred && (v.length > 120 || v.includes('\n'))) return null
    let line: string | undefined
    for (const l of v.split('\n')) {
      const t = l.replace(/\s+/g, ' ').trim()
      if (t) {
        line = t
        break
      }
    }
    if (line === undefined || line.startsWith('data:')) return null
    if (line.length >= 40 && /^[A-Za-z0-9+/=_-]+$/.test(line) && /[0-9]/.test(line) && !line.startsWith('/')) return null
    const m = maskForTitle(line)
    if (/^(?:•••| )*$/.test(m)) return null
    return m.length > 80 ? m.slice(0, 79) + '…' : m
  }

  function mcpHint(input: Record<string, unknown>): string | null {
    const i: Record<string, unknown> = isObject(input) ? input : {}
    for (const k of PREFERRED) {
      if (k in i) {
        const r = valueCheck(i[k], true)
        if (r !== null) return r
      }
    }
    for (const k of Object.keys(i)) {
      if (SECRET_KEY.test(k) || PREFERRED.includes(k)) continue
      const r = valueCheck(i[k], false)
      if (r !== null) return r
    }
    return null
  }

  function rowSummary(name: string, input: Record<string, unknown>): string {
    if (typeof name !== 'string' || !name.startsWith('mcp__')) return callSummary(name, input)
    return mcpHint(input) ?? (name.split('__')[1] || name)
  }

  function nameOfWorkflow(input: Record<string, unknown>): string {
    const i: Record<string, any> = input ?? {}
    if (typeof i.script === 'string') {
      const v = valueOfKey(i.script.slice(0, 8000), 'name')?.trim()
      if (v) return v.slice(0, 80)
    }
    if (typeof i.name === 'string' && i.name.trim()) return i.name.trim()
    if (typeof i.scriptPath === 'string' && i.scriptPath) {
      // remove the last '.' and everything after it, when that part has no other '.' and isn't empty
      const b = basename(i.scriptPath)
      return /^([\s\S]*)\.[^.]+$/.exec(b)?.[1] ?? b
    }
    return 'workflow'
  }

  function phasesOfWorkflow(script: unknown): WorkflowPhase[] {
    if (typeof script !== 'string') return []
    const s = script.slice(0, 20000)
    const m = /\bphases\s*:\s*\[/.exec(s)
    if (!m) return []
    const open = m.index + m[0].length - 1
    let depth = 0
    let close = -1
    for (let i = open; i < s.length;) {
      const lit = literalAt(s, i)
      if (lit) {
        i = lit.end
        continue
      }
      if (s[i] === '[') depth++
      else if (s[i] === ']') {
        depth--
        if (depth === 0) {
          close = i
          break
        }
      }
      i++
    }
    if (close < 0) return []
    const body = s.slice(open + 1, close)
    const phases: WorkflowPhase[] = []
    const re = /\btitle\s*:\s*/g
    let t: RegExpExecArray | null
    while (phases.length < 20 && (t = re.exec(body))) {
      const lit = literalAt(body, t.index + t[0].length)
      const title = lit?.text.trim()
      if (!lit || !title) continue
      const brace = body.lastIndexOf('{', t.index)
      const objStart = brace < 0 ? 0 : brace
      let objEnd = body.length
      for (let i = lit.end; i < body.length;) {
        const inner = literalAt(body, i)
        if (inner) {
          i = inner.end
          continue
        }
        if (body[i] === '}') {
          objEnd = i
          break
        }
        i++
      }
      const detail = valueOfKey(body, 'detail', objStart, objEnd)?.trim().slice(0, 200)
      phases.push({ title: title.slice(0, 60), detail: detail ? detail : null })
    }
    return phases
  }

  function pathOfCall(name: string, input: Record<string, unknown>): string | null {
    if (!FILE_TOOLS.has(name)) return null
    const p = input?.file_path ?? input?.notebook_path
    return typeof p === 'string' ? p : null
  }

  function shrinkInput(input: Record<string, unknown>): Record<string, unknown> {
    const out: Record<string, unknown> = {}
    const i = input ?? {}
    for (const k of Object.keys(i)) {
      const v = i[k]
      if (typeof v === 'string') {
        out[k] = ports.shorten(v, k === 'content' || k === 'new_string' || k === 'old_string' ? 4000 : 2000)
      } else if (isObject(v)) {
        out[k] = JSON.stringify(v).length <= 8000 ? v : Array.isArray(v) ? `[${v.length} items]` : '{…}'
      } else {
        out[k] = v
      }
    }
    return out
  }

  function makeToolEvent(id: string, name: string, input: Record<string, unknown>, ts: number): ToolEv {
    let shrunk: Record<string, unknown>
    try {
      shrunk = shrinkInput(input)
    } catch {
      shrunk = {}
    }
    return {
      id, kind: 'tool', ts, toolUseId: id, name, summary: rowSummary(name, input), input: shrunk,
      status: 'running', output: null, exitCode: null, durationMs: null, diff: null, path: pathOfCall(name, input),
    }
  }

  function diffOf(r: any, p: string | null): Diff | null {
    const patch = r.structuredPatch
    if (!Array.isArray(patch) || patch.length === 0) {
      if (r.type === 'create' && typeof r.content === 'string') {
        const lines = r.content.split('\n').slice(0, 400).map((l: string) => '+' + l)
        const n = lines.length
        return { path: r.filePath ?? p ?? '', added: n, removed: 0, hunks: [{ oldStart: 0, oldLines: 0, newStart: 1, newLines: n, lines }] }
      }
      return null
    }
    let added = 0
    let removed = 0
    const hunks = patch.slice(0, 40).map((h: any) => {
      const lines: string[] = Array.isArray(h?.lines) ? h.lines.slice(0, 400) : []
      for (const l of lines) {
        if (typeof l !== 'string') continue
        if (l.startsWith('+')) added++
        else if (l.startsWith('-')) removed++
      }
      return { oldStart: h?.oldStart, oldLines: h?.oldLines, newStart: h?.newStart, newLines: h?.newLines, lines }
    })
    return { path: r.filePath ?? p ?? '', added, removed, hunks }
  }

  function recordResult(ev: ToolEv, block: any, structured: any, ts: number): void {
    const isError = !!block?.is_error
    if (startsAgents(ev.name) && !isError && saysLaunched(structured)) {
      ev.status = 'running'
      ev.output = null
      if (ev.name === 'Workflow' && typeof structured.workflowName === 'string' && structured.workflowName) ev.summary = structured.workflowName
      return
    }
    let output = allText(block?.content)
    let at = ts
    if (agentStarters.has(ev.name) && structured?.status === 'completed' && Array.isArray(structured.content)) {
      output = allText(structured.content)
      if (typeof structured.totalDurationMs === 'number') at = ev.ts + structured.totalDurationMs
    }
    if (isObject(structured) && !Array.isArray(structured)) {
      if (typeof structured.stdout === 'string') {
        const said = output
        output = structured.stdout
        if (structured.stderr) output += (structured.stdout ? '\n' : '') + structured.stderr
        if (typeof structured.backgroundTaskId === 'string') {
          const id = structured.backgroundTaskId
          const note = said.split('\n').find((l) => l.includes(id)) ?? `Command running in background with ID: ${id}.`
          if (!output.includes(note)) output = output ? `${output}\n${note}` : note
        }
      }
      const d = diffOf(structured, ev.path)
      if (d) ev.diff = d
    }
    if (ev.name === 'Read' && output) {
      if (/\/tasks\/[A-Za-z0-9_-]+\.output$/.test(ev.path ?? '')) output = ports.keepEnd(output, 4096)
      else output = `${output.split('\n').length} lines`
    }
    let exit: number | null = null
    const m = isError ? /Exit code (\d+)/.exec(output) : null
    if (m) exit = Number(m[1])
    else if (ev.name === 'Bash') exit = isError ? 1 : 0
    ev.status = isError ? 'error' : 'done'
    ev.output = ports.keepEnd(output)
    ev.exitCode = exit
    ev.durationMs = Math.max(0, at - ev.ts)
  }

  function readWaitingWords(summary: string | null, note: string | null): boolean | null {
    const both = `${summary ?? ''}\n${note ?? ''}`
    if (both.includes('waiting on its own background work') || both.includes('background work of its own still running')) return true
    if (both.includes('no live background children') || /\bfinished\s*$/.test(summary ?? '')) return false
    return null
  }

  function readTaskEnd(text: unknown): TaskEnd | null {
    if (typeof text !== 'string') return null
    const t = text.trimStart()
    if (!t.startsWith('<task-notification>')) return null
    const taskId = tagText(t, 'task-id')
    const status = tagText(t, 'status')
    if (!taskId || !status || !TASK_STATUSES.has(status)) return null
    const usage = tagText(t, 'usage') ?? ''
    const num = (name: string): number | null => {
      const v = tagText(usage, name)
      return v && /^[0-9]+$/.test(v) ? Number(v) : null
    }
    const summary = tagText(t, 'summary')
    return {
      taskId,
      toolUseId: tagText(t, 'tool-use-id') || null,
      status: status as TaskEnd['status'],
      summary,
      result: tagText(t, 'result'),
      // a <subagent_tokens> tag, when its text is found at all, is the only one read
      tokens: tagText(usage, 'subagent_tokens') !== null ? num('subagent_tokens') : num('total_tokens'),
      toolUses: num('tool_uses'),
      durationMs: num('duration_ms'),
      agentCount: num('agent_count'),
      agentsError: num('agents_error'),
      waiting: readWaitingWords(summary, tagText(t, 'note')),
    }
  }

  function finishLauncher(ev: ToolEv, end: Pick<TaskEnd, 'status' | 'summary' | 'durationMs'>, ts: number): boolean {
    if (ev.status !== 'running') return false
    ev.status = end.status === 'failed' ? 'error' : 'done'
    ev.output = end.status === 'completed' ? null : end.summary ?? (end.status === 'failed' ? 'Failed' : 'Stopped')
    ev.durationMs = end.durationMs ?? Math.max(0, ts - ev.ts)
    return true
  }

  function backgroundStart(name: string, input: Record<string, unknown> | undefined, toolUseId: string | null, structured: any, content: unknown, ts: number): ShellStart | null {
    if (!isObject(structured)) return null
    const monitor = name === 'Monitor'
    const taskId = monitor ? structured.taskId : name === 'Bash' ? structured.backgroundTaskId : undefined
    if (typeof taskId !== 'string' || !taskId) return null
    let until = 0
    if (monitor) {
      if (structured.persistent === true) until = Infinity
      else if (typeof structured.timeoutMs === 'number' && structured.timeoutMs > 0) until = ts + structured.timeoutMs
    }
    const m = /Output is being written to: (\S+\.output)/.exec(allText(content))
    return {
      taskId,
      toolUseId,
      monitor,
      command: typeof input?.command === 'string' ? callSummary('Bash', input) : null,
      description: trimmedText(input?.description),
      until,
      output: m ? m[1] : null,
    }
  }

  function linksFromResult(ev: ToolEv | undefined, toolUseId: string, structured: any, ts: number, script?: unknown, content?: unknown): AgentLink[] {
    if (ev && agentStarters.has(ev.name) && ev.status === 'error') return [{ kind: 'failed', ts, toolUseId }]
    // Each of steps 3 to 7 that applies is the whole answer; the stop rule comes last.
    const r = structured
    if (r && typeof r === 'object' && !Array.isArray(r)) {
      const name = ev?.name || ''
      const input: Record<string, any> | undefined = ev?.input
      const shell = backgroundStart(name, input, toolUseId, r, content, ts)
      if (shell) return [{ kind: 'shell', ts, ...shell }]
      if (typeof r.agentId === 'string' && (agentStarters.has(name) || (!ev && (saysLaunched(r) || r.status === 'completed') && typeof r.prompt === 'string'))) {
        return [{
          kind: 'agent', ts, toolUseId, agentId: r.agentId,
          label: trimmedText(r.description) ?? trimmedText(input?.description),
          type: trimmedText(r.agentType) ?? trimmedText(input?.subagent_type),
          model: trimmedText(r.resolvedModel),
          background: r.isAsync === true || saysLaunched(r) || input?.run_in_background === true,
          report: r.status === 'completed'
            ? {
                result: allText(r.content) || null,
                tokens: typeof r.totalTokens === 'number' ? r.totalTokens : null,
                toolUses: typeof r.totalToolUseCount === 'number' ? r.totalToolUseCount : null,
                durationMs: typeof r.totalDurationMs === 'number' ? r.totalDurationMs : null,
              }
            : null,
        }]
      }
      if (name === 'Workflow' && (typeof r.runId === 'string' || typeof r.taskId === 'string')) {
        return [{
          kind: 'workflow', ts, toolUseId,
          runId: typeof r.runId === 'string' ? r.runId : null,
          taskId: typeof r.taskId === 'string' ? r.taskId : null,
          name: trimmedText(r.workflowName) ?? (ev ? ev.summary : null),
          summary: trimmedText(r.summary),
          phases: phasesOfWorkflow(script),
        }]
      }
      if (typeof r.resumedAgentId === 'string') return [{ kind: 'resume', ts, agentId: r.resumedAgentId }]
      if (typeof r.task_id === 'string' && (r.task_type === 'local_workflow' || r.task_type === 'local_agent' || name === 'TaskStop')) {
        return [{ kind: 'stop', ts, taskId: r.task_id }]
      }
    }
    if (ev?.name === 'TaskStop' && ev.status !== 'error') {
      const id = ev.input?.task_id ?? ev.input?.shell_id
      if (typeof id === 'string' && id) return [{ kind: 'stop', ts, taskId: id }]
    }
    return []
  }

  function structuredAsText(v: unknown): string | null {
    if (v === null || v === undefined) return null
    if (typeof v === 'string') return v
    if (isObject(v) && !Array.isArray(v) && typeof v.summary === 'string') return v.summary
    try {
      return JSON.stringify(v, null, 2) ?? null
    } catch {
      return null
    }
  }

  function reportFromCall(name: string, input: any): string | null {
    if (name === 'SubagentHandback') return typeof input?.message === 'string' ? input.message : null
    if (name === 'StructuredOutput') return structuredAsText(input)
    return null
  }

  // ---- Part F: what the person typed ----

  function readRecord(t: string): UserText | null | undefined {
    const bodies = new Map<string, string>()
    let pos = 0
    const skip = () => {
      while (pos < t.length && /\s/.test(t[pos])) pos++
    }
    skip()
    while (pos < t.length) {
      const rest = t.slice(pos)
      let name: string
      let body: string
      const whole = /^<command-args>([\s\S]*)<\/command-args>\s*$/.exec(rest)
      if (whole) {
        name = 'command-args'
        body = whole[1]
        pos = t.length
      } else {
        const m = /^<([a-z-]+)>([\s\S]*?)<\/\1>/.exec(rest)
        if (!m) return undefined
        name = m[1]
        body = m[2]
        pos += m[0].length
      }
      if (!RECORD_NAMES.has(name) || bodies.has(name)) return undefined
      bodies.set(name, body)
      skip()
    }
    const name = bodies.get('command-name')?.trim()
    if (!name) return undefined
    if (bodies.has('skill-format') && bodies.get('skill-format') !== 'true') return undefined
    const args = bodies.get('command-args')?.trim() ?? ''
    if (!name.startsWith('/')) return null
    return { kind: 'command', command: { name, args, kind: t.startsWith('<command-name>') ? 'local' : 'prompt' } }
  }

  function localOutput(last: string): UserText | null {
    const out = stripColour(between(last, '<local-command-stdout>', '</local-command-stdout>')).trim()
    const err = stripColour(between(last, '<local-command-stderr>', '</local-command-stderr>')).trim()
    const text = [out, err].filter((x) => x).join('\n')
    if (!text) return null
    return { kind: 'output', text: ports.keepEnd(text, 8000), tone: err || out.startsWith('Command failed') ? 'error' : 'info' }
  }

  function bashOutput(last: string): UserText | null {
    const part = (name: string): string => {
      let b = between(last, `<${name}>`, `</${name}>`)
      if (b.startsWith('<persisted-output>')) b = b.replaceAll('<persisted-output>', '').replaceAll('</persisted-output>', '')
      else b = unescapeOutput(b)
      return stripColour(b).trim()
    }
    const out = part('bash-stdout')
    const err = part('bash-stderr')
    const m = /<bash-exit-code>\s*(-?[0-9]+)\s*<\/bash-exit-code>/.exec(last)
    const code = m ? Number(m[1]) : 0
    const text = [out, err, code !== 0 ? `exit ${code}` : ''].filter((x) => x).join('\n')
    if (!text) return null
    return { kind: 'output', text: ports.keepEnd(text, 4000), tone: code !== 0 || err.startsWith('Command failed') ? 'error' : 'info' }
  }

  function readUserContent(content: unknown): UserText | null {
    const blocks = textBlocks(content)
    const last = blocks.length ? blocks[blocks.length - 1].trim() : ''
    for (let i = blocks.length - 1; i >= 0; i--) {
      const t = blocks[i].trim()
      if (RECORD_TAGS.some((p) => t.startsWith(p))) {
        const r = readRecord(t)
        if (r !== undefined) return r
      }
    }
    if (last.startsWith('<local-command-stdout>') || last.startsWith('<local-command-stderr>')) return localOutput(last)
    if (last.startsWith('<bash-input>') && last.endsWith('</bash-input>')) {
      const args = unwrapPasted(last.slice('<bash-input>'.length, last.length - '</bash-input>'.length)).trim()
      return args ? { kind: 'command', command: { name: '!', args, kind: 'bash' } } : null
    }
    if (last.startsWith('<bash-stdout>') || last.startsWith('<bash-stderr>')) return bashOutput(last)
    const raw = allText(content).trim()
    if (!raw || HIDDEN_PREFIXES.some((p) => raw.startsWith(p))) return null
    const text = unwrapPasted(raw).trim()
    return text ? { kind: 'prompt', text } : null
  }

  function commandAsTyped(c: Command): string {
    return c.kind === 'bash' ? `!${c.args}` : `${c.name} ${c.args}`.trim()
  }

  function commandInPrompt(text: string, builtin: (name: string) => boolean | null): Command | null {
    const t = text.trim()
    if (t.startsWith('!')) {
      const args = t.slice(1).trim()
      return args ? { name: '!', args, kind: 'bash' } : null
    }
    const m = /^\/([^\s/]+)(?:\s([\s\S]*))?$/.exec(t)
    if (!m) return null
    return { name: `/${m[1]}`, args: (m[2] ?? '').trim(), kind: builtin(m[1]) ? 'local' : 'prompt' }
  }

  function promptEvent(id: string, ts: number, prompt: string): Ev {
    const k = ports.continuationKind(prompt)
    if (k !== null && k !== undefined) return { id, kind: 'notice', ts, text: CONTINUED[k], tone: 'info' }
    const { text, files } = ports.splitFiles(unwrapPasted(prompt))
    const ev: Ev = { id, kind: 'user', ts, text }
    if (files.length) ev.files = files
    return ev
  }

  function titleOfPrompt(prompt: string): string {
    const plain = unwrapPasted(prompt)
    const { text, files } = ports.splitFiles(plain)
    return maskForTitle(text || files[0]?.name || plain)
  }

  function modelNamedIn(text: string): string | null {
    const m = /^Set model to (.*)$/m.exec(text.trim())
    if (!m) return null
    let said = m[1].trim()
    for (const mark of ['`', '**']) {
      if (!said.startsWith(mark)) continue
      const close = said.indexOf(mark, mark.length)
      if (close < 0) continue
      const name = said.slice(mark.length, close).trim()
      const group = /\(([^\s()]*)\)$/.exec(name)
      if (group && (group[1].includes('-') || group[1].includes('/'))) return group[1]
      return name && name.length <= 80 ? name : null
    }
    const clause = said.toLowerCase().indexOf(' and saved as your default')
    if (clause >= 0) said = said.slice(0, clause).trim()
    let found: string | null = null
    for (const g of said.matchAll(/\(([^\s()]*)\)/g)) {
      if (g[1].includes('-') || g[1].includes('/')) found = g[1]
    }
    if (found !== null) return found
    const rest = said.replace(/\([^()]*\)\s*$/, '').trim()
    return rest && rest.length <= 80 ? rest : null
  }

  function compareKey(s: string): string {
    return s.replace(/\s+/g, '').replace(/^!/, '')
  }

  // ---- State ----

  function openState(agentFile = false): TranscriptState {
    const st: TranscriptState = {
      events: [], byId: new Map(), changed: new Set(), dropped: [], title: null, firstPrompt: null, lastText: null,
      model: null, modelAt: 0, queue: [], queueChanged: false, absorbed: new Map(), claim: null, claimRewritten: null,
      links: [], turnAt: 0, builtIn: true, movedAt: 0, builtInBefore: true, blocker: null, account: [],
    }
    books.set(st, freshBook(agentFile))
    return st
  }

  function add(st: TranscriptState, ev: Ev): void {
    if (!st.byId.has(ev.id)) {
      st.events.push(ev)
      bookOf(st).own.add(ev)
    }
    st.byId.set(ev.id, ev)
  }

  function tell(st: TranscriptState, note: AccountNote): void {
    if (bookOf(st).inheritedLine) return
    const a = st.account
    const last = a[a.length - 1]
    if (note.kind === 'healthy' && last?.kind === 'healthy') {
      if (note.at >= last.at) a[a.length - 1] = note
      return
    }
    a.push(note)
    if (a.length > 200) a.splice(0, a.length - 200)
  }

  function applyLimitNotice(st: TranscriptState, n: LimitNotice, ts: number): void {
    tell(st, { kind: 'notice', at: ts, notice: n })
    const b = st.blocker
    if (b && (b.blocked.kind === 'limit' || b.blocked.kind === 'model' || b.blocked.kind === 'no_credit')) {
      if (n.kind === 'reset') st.blocker = null
      else {
        const autoResumeAt = n.kind === 'armed' ? n.autoResumeAt ?? b.blocked.resetsAt : null
        st.blocker = { ...b, blocked: { ...b.blocked, autoResumeAt } }
      }
    }
  }

  function applyUserText(st: TranscriptState, id: string, parent: unknown, ts: number, u: UserText, clientId: string | null): void {
    if (st.byId.has(id)) return
    if (u.kind === 'prompt') {
      const k = ports.continuationKind(u.text)
      if (k !== null && k !== undefined) {
        add(st, promptEvent(id, ts, u.text))
        return
      }
      const ev = promptEvent(id, ts, u.text)
      if (clientId && ev.kind === 'user') ev.clientId = clientId
      add(st, ev)
      if (st.firstPrompt === null) st.firstPrompt = titleOfPrompt(u.text)
    } else if (u.kind === 'command') {
      const c = u.command
      const text = commandAsTyped(c)
      const ev: Ev = { id, kind: 'user', ts, text, command: c }
      if (clientId) ev.clientId = clientId
      add(st, ev)
      if (c.kind === 'bash') {
        if (st.firstPrompt === null) st.firstPrompt = `! ${c.args}`
      } else if (c.kind === 'prompt' && c.args) {
        if (st.firstPrompt === null) st.firstPrompt = text
      } else if (bookOf(st).firstCommand === null) {
        bookOf(st).firstCommand = text
      }
    } else {
      const ev: Ev = { id, kind: 'notice', ts, text: u.text, tone: u.tone }
      if (typeof parent === 'string') ev.command = parent
      add(st, ev)
      const model = modelNamedIn(u.text)
      if (model !== null && ts >= st.modelAt) {
        st.model = model
        st.modelAt = ts
      }
      if (/^Login successful\b/.test(u.text)) {
        tell(st, { kind: 'login', at: ts })
        if (st.blocker && (st.blocker.blocked.kind === 'logged_out' || st.blocker.blocked.kind === 'no_subscription')) st.blocker = null
      }
    }
  }

  // ---- Part G: the queue ----

  function ownerText(c: unknown): string | null {
    if (typeof c !== 'string') return null
    const text = unwrapPasted(c)
    if (!text.trim()) return null
    if (!c.trimStart().startsWith('<')) return text
    if (/^\s*<pasted_content id="[0-9a-f]{4,16}">\n/.test(c) && text !== c) return text
    return null
  }

  function findByText(st: TranscriptState, text: string): number {
    const k = compareKey(text)
    return st.queue.findIndex((e) => !!e.content && compareKey(e.content) === k)
  }

  function takeAt(st: TranscriptState, i: number): QueueEntry {
    const e = st.queue[i]
    st.queue = st.queue.filter((_, j) => j !== i)
    st.queueChanged = true
    return e
  }

  function takeFromQueue(st: TranscriptState, text: string, source?: unknown, drained?: boolean): QueueEntry | null {
    if (!st.queue.length) return null
    let i = findByText(st, text)
    if (i < 0 && text.includes('[image]')) i = findByText(st, text.replaceAll('[image]', ''))
    if (i < 0 && (drained || source === 'queued' || source === 'sdk')) i = st.queue.findIndex((e) => !e.content)
    if (i < 0) return null
    return takeAt(st, i)
  }

  function useDequeue(st: TranscriptState): boolean {
    const book = bookOf(st)
    if (book.pendingDequeues > 0) {
      book.pendingDequeues--
      return true
    }
    return false
  }

  function reclaim(st: TranscriptState, t: string): { clientId: string; bash: boolean; text: string } | null {
    const k = compareKey(t)
    const e = st.queue.find((x) => x.lent && compareKey(x.content) === k)
    if (!e || !e.clientId) return null
    const claim = { clientId: e.clientId, bash: !!e.bash, text: e.content }
    e.content = ''
    e.clientId = null
    delete e.bash
    delete e.lent
    return claim
  }

  function showText(e: QueueEntry): { text: string; files: QueuedPrompt['files'] & {} } {
    const { text, files } = ports.splitFiles(e.content)
    return { text: e.bash && !text.startsWith('!') ? `!${text}` : text, files }
  }

  function queueForClients(entries: QueueEntry[]): QueuedPrompt[] {
    const out: QueuedPrompt[] = []
    for (const e of entries) {
      if (!e.content) continue
      const { text, files } = showText(e)
      const q: QueuedPrompt = { id: e.id, text: ports.shorten(text, 300) ?? '' } as QueuedPrompt
      if (files.length) q.files = files
      q.at = e.at
      q.clientId = e.clientId
      out.push(q)
    }
    return out
  }

  function unsentList(entries: QueueEntry[]): Unsent['prompts'] {
    return entries.map((e) => ({ text: showText(e).text, clientId: e.clientId }))
  }

  function unsentWords(reason: Unsent['reason'], n: number): string {
    if (reason === 'returned') return n === 1 ? 'A queued message went back to the terminal’s input box.' : `${n} queued messages went back to the terminal’s input box.`
    return n === 1 ? 'A queued message wasn’t sent.' : `${n} queued messages weren’t sent.`
  }

  function addUnsent(st: TranscriptState, reason: Unsent['reason'], entries: QueueEntry[], ts: number): void {
    if (!entries.length) return
    add(st, {
      id: `qn:${ts}:${st.events.length}`, kind: 'notice', ts, text: unsentWords(reason, entries.length),
      tone: reason === 'dropped' ? 'warn' : 'info',
      unsent: { reason, prompts: unsentList(entries.filter((e) => e.content)) },
    })
  }

  function visibleQueue(st: TranscriptState): QueueEntry[] {
    const held: QueueEntry[] = []
    for (const a of st.absorbed.values()) if (a.entry) held.push(a.entry)
    return held.length ? [...held, ...st.queue] : st.queue
  }

  function readQueueLine(st: TranscriptState, line: any, ts: number): void {
    switch (line.operation) {
      case 'dequeue':
        bookOf(st).pendingDequeues++
        return
      case 'enqueue': {
        noteTaskEnd(st, readTaskEnd(line.content), ts)
        const content = ownerText(line.content)
        if (content !== null) {
          const claim = st.claim?.(content, ts) || reclaim(st, content)
          const e: QueueEntry = { id: `q:${++bookOf(st).queueSeq}`, content, at: ts, clientId: claim ? claim.clientId : null }
          if (claim && claim.bash) e.bash = true
          st.queue = [...st.queue, e]
          st.queueChanged = true
        } else if (line.content !== null && line.content !== undefined && line.content !== '') {
          // someone else's tagged content
        } else {
          const claim = st.claim?.(null, ts) || null
          const e: QueueEntry = { id: `q:${++bookOf(st).queueSeq}`, content: claim ? claim.text : '', at: ts, clientId: claim ? claim.clientId : null }
          // Change 2: this entry's keys are id, content, at, clientId, lent, bash.
          if (claim) e.lent = true
          if (claim && claim.bash) e.bash = true
          st.queue = [...st.queue, e]
          if (claim) st.queueChanged = true
        }
        return
      }
      case 'remove': {
        const content = ownerText(line.content)
        if (content === null) return
        const reason = line.reason
        const leaves = reason === 'absorbed_mid_turn' || reason === 'cleared_on_cancel' || reason === 'dropped_by_hook'
        let i = findByText(st, content)
        if (i < 0 && leaves) i = st.queue.findIndex((e) => !e.content)
        let entry: QueueEntry | null = null
        if (i >= 0) {
          entry = takeAt(st, i)
          if (!entry.content) entry.content = content
        }
        if (reason === 'absorbed_mid_turn') {
          const cu = line.commandUuid
          if (typeof cu === 'string' && !st.byId.has(cu)) {
            st.absorbed.set(cu, { clientId: entry ? entry.clientId : null, content, entry, ts, seenAt: ports.now() })
          }
        } else if (entry && (reason === 'cleared_on_cancel' || reason === 'dropped_by_hook')) {
          addUnsent(st, 'dropped', [entry], ts)
        }
        return
      }
      case 'popAll': {
        if (!st.queue.length) return
        const content = ownerText(line.content)
        const ck = content !== null ? compareKey(content) : null
        const held = (e: QueueEntry): boolean => ck !== null && !!e.content && ck.includes(compareKey(e.content))
        let back: QueueEntry[]
        const i = content !== null ? findByText(st, content) : -1
        if (i >= 0) {
          back = [takeAt(st, i)]
        } else {
          back = content === null ? [...st.queue] : st.queue.filter((e) => !e.content || held(e))
          if (!back.every(held)) {
            const hs = back.filter(held)
            if (hs.map((e) => compareKey(e.content)).join('') === ck) back = hs
          }
          if (back.length) {
            const gone = new Set(back)
            st.queue = st.queue.filter((e) => !gone.has(e))
            st.queueChanged = true
          }
        }
        if (content !== null && back.length === 1 && !back[0].content) back[0].content = content
        if (Array.isArray(st.popCatch)) st.popCatch.push(...back)
        else addUnsent(st, 'returned', back, ts)
        return
      }
    }
  }

  function releaseHeld(st: TranscriptState, before: number): string[] {
    const out: string[] = []
    for (const [id, a] of [...st.absorbed]) {
      if (a.seenAt > before) continue
      st.absorbed.delete(id)
      if (a.entry) st.queueChanged = true
      const u = readUserContent(a.content)
      if (u?.kind === 'prompt' && !st.byId.has(id)) {
        applyUserText(st, id, null, a.ts, u, a.clientId)
        out.push(id)
      }
    }
    return out
  }

  // ---- Part E: a line at a time ----

  function noteTaskEnd(st: TranscriptState, end: TaskEnd | null, ts: number): void {
    if (!end) return
    const usage = end.tokens !== null || end.durationMs !== null
    const any = `${end.taskId}:${end.status}` + (end.waiting ? ':waiting' : '')
    const key = usage ? `${any}:${end.durationMs}` : any
    const seen = bookOf(st).seen
    if (seen.has(key) || (seen.has(any) && !usage)) return
    seen.add(key)
    seen.add(any)
    while (seen.size > 2000) seen.delete(seen.values().next().value as string)
    st.links.push({ kind: 'end', ts, ...end })
    if (!end.taskId.startsWith('a') && !end.taskId.startsWith('w')) return
    if (end.waiting) return
    const ev = end.toolUseId ? st.byId.get(end.toolUseId) : undefined
    if (ev?.kind === 'tool' && startsAgents(ev.name) && finishLauncher(ev, end, ts)) st.changed.add(ev.id)
  }

  function countTokens(st: TranscriptState, n: unknown, replyId: unknown): void {
    // Only a positive number does anything at all (Change 1, item 3).
    if (typeof n !== 'number' || !(n > 0)) return
    const t = n
    const book = bookOf(st)
    if (book.tokens.turnAt !== st.turnAt) book.tokens = { turnAt: st.turnAt, total: 0, counting: false, reply: undefined, replyTokens: 0 }
    const tokens = book.tokens
    if (tokens.counting && tokens.reply === replyId) {
      tokens.replyTokens = Math.max(tokens.replyTokens, t)
    } else {
      tokens.total += tokens.replyTokens
      tokens.counting = true
      tokens.reply = replyId
      tokens.replyTokens = t
    }
  }

  function tokensThisTurn(st: TranscriptState): number {
    const tokens = bookOf(st).tokens
    return tokens.turnAt === st.turnAt ? tokens.total + tokens.replyTokens : 0
  }

  function readReplyBlock(st: TranscriptState, msgId: string, b: any, ts: number, streaming: boolean): void {
    if (!b) return
    if (b.type === 'text' && typeof b.text === 'string') {
      const id = `t:${msgId}`
      const ev = st.byId.get(id)
      if (ev && ev.kind === 'assistant') {
        if (!ev.text.includes(b.text)) ev.text = ev.text ? `${ev.text}\n\n${b.text}` : b.text
        ev.streaming = streaming
      } else {
        add(st, { id, kind: 'assistant', ts, text: b.text, streaming })
      }
      if (b.text.trim()) st.lastText = b.text
    } else if (b.type === 'thinking') {
      const id = `th:${msgId}`
      const chars = typeof b.thinking === 'string' ? b.thinking.length : 0
      const ev = st.byId.get(id)
      if (ev && ev.kind === 'thinking') ev.chars += chars
      else add(st, { id, kind: 'thinking', ts, chars })
    } else if (b.type === 'tool_use' && b.id) {
      if (bookOf(st).agentFile) {
        const report = reportFromCall(b.name, b.input)
        if (report !== null) {
          const id = `t:${b.id}`
          if (!st.byId.has(id)) add(st, { id, kind: 'assistant', ts, text: report, streaming: false })
          if (report.trim()) st.lastText = report
          return
        }
      }
      if (!st.byId.has(b.id)) add(st, makeToolEvent(b.id, b.name, b.input ?? {}, ts))
      if (b.name === 'Workflow' && typeof b.input?.script === 'string') {
        bookOf(st).scripts.set(b.id, b.input.script.slice(0, 20000))
        while (bookOf(st).scripts.size > 50) bookOf(st).scripts.delete(bookOf(st).scripts.keys().next().value as string)
      }
    }
  }

  function readSystem(st: TranscriptState, line: any, ts: number, agentFile: boolean): void {
    if (line.isSidechain && !agentFile) return
    if (line.subtype === 'compact_boundary') {
      add(st, { id: line.uuid ?? `c:${ts}`, kind: 'notice', ts, text: 'Conversation compacted', tone: 'info' })
      return
    }
    if (line.isMeta || typeof line.content !== 'string') return
    if (line.subtype === 'local_command') {
      const u = readUserContent(line.content)
      if (u && (u.kind === 'command' || u.kind === 'output')) applyUserText(st, line.uuid ?? `u:${ts}`, line.parentUuid, ts, u, null)
      return
    }
    if (line.subtype !== 'informational') return
    const id = line.uuid ?? `i:${ts}`
    if (line.level === 'warning' || line.level === 'error') {
      const words = stripColour(line.content).trim()
      const tone = line.level === 'error' ? 'error' : 'warn'
      if (!words) return
      const n = ports.classifyLimitLine(words, ts)
      if (n) {
        add(st, { id, kind: 'notice', ts, text: n.text, tone })
        applyLimitNotice(st, n, ts)
      } else {
        add(st, { id, kind: 'notice', ts, text: words, tone })
      }
    } else if (line.level === 'notice') {
      const n = ports.classifyLimitLine(stripColour(line.content), ts)
      if (n) {
        add(st, { id, kind: 'notice', ts, text: n.text, tone: 'info' })
        applyLimitNotice(st, n, ts)
      }
    }
  }

  function readAssistant(st: TranscriptState, line: any, ts: number, agentFile: boolean, inherited: boolean): void {
    const msg = line.message
    if (line.isApiErrorMessage) {
      const text = allText(msg?.content)
      const c = ports.classifyError({
        error: line.error, apiError: line.apiError, status: line.apiErrorStatus, text,
        rateLimitInfo: line.apiErrorParams?.rate_limit_info, transient: line.apiErrorIsTransient,
        builtIn: ts < st.movedAt ? st.builtInBefore : st.builtIn, at: ts,
      })
      tell(st, { kind: 'blocker', at: ts, blocker: c })
      if (line.isSidechain && !agentFile) return
      const id: string = line.uuid ?? `t:${msg?.id ?? ts}`
      const ev: Ev = { id, kind: 'notice', ts, text: ports.cleanWords(text, 1000) || c.text, tone: c.tone }
      if (c.kind) ev.blocker = c.kind
      add(st, ev)
      if (c.kind && !inherited) st.blocker = { id, at: ts, blocked: { kind: c.kind, text: c.text, resetsAt: c.resetsAt, autoResumeAt: null } }
      return
    }
    if (line.isSidechain && !agentFile) return
    const blocks: any[] = Array.isArray(msg?.content) ? msg.content : []
    const model = msg?.model
    if (model && model !== '<synthetic>') {
      st.model = model
      st.modelAt = Math.max(st.modelAt, ts)
      if (blocks.length) {
        st.blocker = null
        tell(st, { kind: 'healthy', at: bookOf(st).askedAt === 0 ? ts : bookOf(st).askedAt, model })
      }
    }
    const replyId = msg?.id ?? line.uuid
    countTokens(st, msg?.usage?.output_tokens, replyId)
    for (const b of blocks) readReplyBlock(st, replyId, b, ts, false)
  }

  function readUser(st: TranscriptState, line: any, ts: number, agentFile: boolean): void {
    if (line.isSidechain && !agentFile) return
    if (ts) bookOf(st).askedAt = Math.max(bookOf(st).askedAt, ts)
    const c = line.message?.content
    if (Array.isArray(c)) {
      const results = c.filter((b: any) => b?.type === 'tool_result')
      for (const block of results) {
        const found = st.byId.get(block.tool_use_id)
        const ev = found?.kind === 'tool' ? found : undefined
        if (ev) recordResult(ev, block, line.toolUseResult, ts)
        if (results.length === 1 || (ev && (startsAgents(ev.name) || ev.name === 'TaskStop'))) {
          const links = linksFromResult(ev, block.tool_use_id, line.toolUseResult, ts, bookOf(st).scripts.get(block.tool_use_id), block.content)
          for (const l of links) {
            st.links.push(l)
            if (l.kind === 'resume') {
              const prefix = `${l.agentId}:`
              { const seen = bookOf(st).seen; for (const k of [...seen]) if (k.startsWith(prefix)) seen.delete(k) }
            }
          }
          bookOf(st).scripts.delete(block.tool_use_id)
        }
      }
      if (results.length) return
    }
    if (line.isMeta) {
      const texts = textBlocks(c)
      if (!line.sourceToolUseID && typeof line.parentUuid === 'string' && texts.length && texts[0].startsWith('Base directory for this skill:')) {
        const e = st.byId.get(line.parentUuid)
        if (e?.kind === 'user' && e.command && e.command.kind !== 'bash' && e.command.kind !== 'skill') {
          e.command.kind = 'skill'
          st.changed.add(e.id)
          if (e.command.args && st.firstPrompt === null) st.firstPrompt = e.text
        }
        return
      }
      if (line.promptSource) {
        useDequeue(st)
        st.turnAt = Math.max(st.turnAt, ts)
      }
      takeFromQueue(st, unwrapPasted(texts.join('\n')))
      return
    }
    if (line.isCompactSummary || line.isVisibleInTranscriptOnly || line.repeatsCompactSummary) return
    const head = typeof c === 'string' ? c : Array.isArray(c) && c[0]?.type === 'text' ? String(c[0].text ?? '') : ''
    if (head.trimStart().startsWith('<task-notification>')) noteTaskEnd(st, readTaskEnd(head), ts)
    const u = readUserContent(c)
    if (!u) {
      if (line.promptSource) {
        useDequeue(st)
        st.turnAt = Math.max(st.turnAt, ts)
      }
      return
    }
    if (u.kind !== 'output') st.turnAt = Math.max(st.turnAt, ts)
    const id: string = line.uuid ?? `u:${ts}`
    const taken = st.absorbed.get(id)
    if (taken) {
      st.absorbed.delete(id)
      if (taken.entry) st.queueChanged = true
    }
    const fresh = !taken && u.kind !== 'output' && !st.byId.has(id)
    let q: QueueEntry | null = null
    let rewritten: { clientId: string } | null = null
    if (fresh) {
      const drained = useDequeue(st)
      q = takeFromQueue(st, u.kind === 'prompt' ? u.text : commandAsTyped(u.command), line.promptSource, drained)
      if (!q && u.kind === 'prompt' && line.promptRewritten === true) rewritten = st.claimRewritten?.(ts) ?? null
    }
    const clientId = taken?.clientId ?? q?.clientId ?? rewritten?.clientId ?? null
    applyUserText(st, id, line.parentUuid, ts, u, clientId)
  }

  function readAttachment(st: TranscriptState, line: any, ts: number, agentFile: boolean): void {
    const a = line.attachment
    if ((line.isSidechain && !agentFile) || a?.type !== 'queued_command') return
    if (a.commandMode === 'task-notification') {
      const end = readTaskEnd(typeof a.prompt === 'string' ? a.prompt : allText(a.prompt))
      if (end && isObject(a.usage)) {
        if (typeof a.usage.totalTokens === 'number') end.tokens = a.usage.totalTokens
        if (typeof a.usage.toolUses === 'number') end.toolUses = a.usage.toolUses
        if (typeof a.usage.durationMs === 'number') end.durationMs = a.usage.durationMs
      }
      noteTaskEnd(st, end, ts)
    }
    const id: string = typeof a.source_uuid === 'string' ? a.source_uuid : line.uuid ?? `q:${ts}`
    const taken = st.absorbed.get(id)
    if (taken) {
      st.absorbed.delete(id)
      if (taken.entry) st.queueChanged = true
    }
    if (a.isMeta || (a.origin?.kind ?? 'human') !== 'human' || (a.commandMode ?? 'prompt') !== 'prompt') return
    const u = readUserContent(a.prompt)
    if (u?.kind !== 'prompt' || st.byId.has(id)) return
    const clientId = taken ? taken.clientId : takeFromQueue(st, u.text)?.clientId ?? null
    applyUserText(st, id, line.parentUuid, ts, u, clientId)
  }

  // ---- Change 3: following the conversation after Claude Code's own rewind ----

  // The id of the last event in events that this state's own reading added, or null.
  function markOf(st: TranscriptState, book: Book): string | null {
    for (let i = st.events.length - 1; i >= 0; i--) if (book.own.has(st.events[i])) return st.events[i].id
    return null
  }

  function rewindTo(st: TranscriptState, book: Book, parent: string, mark: string | null): void {
    let from = 0
    if (mark !== null) {
      const i = st.events.findLastIndex((e) => e.id === mark)
      if (i < 0) return
      from = i + 1
    }
    if (!st.events.slice(from).some((e) => e.kind === 'user')) return
    const gone = st.events.splice(from)
    for (const e of gone) {
      st.byId.delete(e.id)
      st.changed.delete(e.id)
      st.dropped.push(e.id)
    }
    let after = false
    for (const k of [...book.parents.keys()]) {
      if (after) book.parents.delete(k)
      else if (k === parent) after = true
    }
    let text: string | null = null
    for (let i = st.events.length - 1; i >= 0; i--) {
      const e = st.events[i]
      if (e.kind === 'assistant' && /\S/.test(e.text)) {
        text = e.text
        break
      }
    }
    st.lastText = text
  }

  // Before a conversation line is read: a rewind, and the message parent it brings.
  function followConversation(st: TranscriptState, book: Book, line: any): void {
    if (line.type !== 'user') return
    const parent = line.parentUuid
    if (typeof parent !== 'string') return
    if (parent !== book.latestLine && book.parents.has(parent)) rewindTo(st, book, parent, book.parents.get(parent) ?? null)
    const c = line.message?.content
    const hasResult = Array.isArray(c) && c.some((b: any) => b?.type === 'tool_result')
    if (!hasResult && !book.parents.has(parent)) book.parents.set(parent, markOf(st, book))
  }

  function readLine(st: TranscriptState, line: any): void {
    if (!line || typeof line !== 'object') return
    const book = bookOf(st)
    const conversation = !book.agentFile && typeof line.uuid === 'string' && !line.isSidechain
    if (conversation) {
      followConversation(st, book, line)
      book.latestLine = line.uuid
    }
    const ts: number = line.timestamp ? Date.parse(line.timestamp) : book.latest
    if (ts) book.latest = Math.max(book.latest, ts)
    const inherited = !!line.forkedFrom || (ts > 0 && ts < st.movedAt)
    const agentFile = book.agentFile
    const wasInherited = book.inheritedLine
    book.inheritedLine = inherited
    try {
      switch (line.type) {
        case 'custom-title':
          if (line.customTitle) st.title = line.customTitle
          return
        case 'ai-title':
          if (line.aiTitle && !st.title) st.title = line.aiTitle
          return
        case 'system':
          return readSystem(st, line, ts, agentFile)
        case 'assistant':
          return readAssistant(st, line, ts, agentFile, inherited)
        case 'user':
          return readUser(st, line, ts, agentFile)
        case 'attachment':
          return readAttachment(st, line, ts, agentFile)
        case 'queue-operation':
          return readQueueLine(st, line, ts)
      }
    } finally {
      book.inheritedLine = wasInherited
    }
  }

  function readWhole(text: string, agentFile = false): TranscriptState {
    const st = openState(agentFile)
    for (const raw of text.split('\n')) {
      if (!raw) continue
      try {
        readLine(st, JSON.parse(raw))
      } catch {
        // a line that doesn't parse, or throws while being read, is skipped
      }
    }
    return st
  }

  function derivedTitle(st: TranscriptState): string | null {
    const t = st.firstPrompt || bookOf(st).firstCommand
    return t ? maskForTitle(t) : null
  }

  return {
    callSummary, mcpHint, rowSummary, nameOfWorkflow, phasesOfWorkflow, pathOfCall, shrinkInput, makeToolEvent,
    agentStarters, startsAgents, recordResult, readWaitingWords, readTaskEnd, linksFromResult, backgroundStart,
    finishLauncher, unwrapPasted, readUserContent, commandAsTyped, commandInPrompt, promptEvent, titleOfPrompt,
    openState, reportFromCall, structuredAsText, derivedTitle, modelNamedIn, compareKey, visibleQueue,
    queueForClients, unsentList, unsentWords, releaseHeld, readLine, tokensThisTurn, readReplyBlock, readWhole,
  }
}
