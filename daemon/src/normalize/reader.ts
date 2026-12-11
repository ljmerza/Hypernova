// The transcript reader: one object for every transcript, each state's memory kept beside it.
import type {
  IdentityNote, WorkerLink, OwnedText, Shortcut, Patch, Post, CapAlert, UpcomingEntry, UpcomingPrompt, ReaderPorts,
  ShellStart, TaskFinish, ToolPost, TranscriptReader, TranscriptState, Returned, TypedByUser,
} from './contract.ts'
import { maskForTitle } from './masking.ts'
import {
  allText, compareKey, decodeEntities, topLine, isNum, isObj, modelNamedIn, readTaskEnd, readWaitingWords,
  shortPath, stripColour, textPieces, trimOrNull, unwrapPasted,
} from './text.ts'
import { nameOfWorkflow, phasesOfWorkflow } from './workflow.ts'

export type { TranscriptReader } from './contract.ts'

// ---- Constants: words, ids and limits ----

const FILE_TOOLS = new Set(['Read', 'Write', 'Edit', 'MultiEdit', 'NotebookEdit'])
const PREFERRED_KEYS = ['entity_id', 'query', 'url', 'path', 'file_path', 'name', 'id', 'title']
const SECRET_KEY = /token|passw|secret|key|auth|cookie|credential|bearer|signature|private/i
const BIG_STRING_KEYS = new Set(['content', 'new_string', 'old_string'])
const LAUNCHED = new Set(['async_launched', 'remote_launched'])
const TASK_OUTPUT = /\/tasks\/[A-Za-z0-9_-]+\.output$/
const MARKUP_TAGS = ['command-message', 'command-name', 'command-args', 'skill-format', 'command-contents']
const HIDDEN_STARTS = ['<system-reminder>', '<local-command-caveat>', '<task-notification>', 'Caveat:', '[Request interrupted']
const CARRY_ON_WORDS: Record<string, string> = {
  limit: 'Continued by itself after the limit',
  manual: 'Continued after the limit',
  login: 'Continued by itself after signing in again',
  login_manual: 'Continued after signing in again',
}
const LIMIT_BLOCKERS = new Set(['limit', 'model', 'no_credit'])
const MAX_ACCOUNT = 200
const MAX_ENDS = 2000
const MAX_SCRIPTS = 50
const SCRIPT_CHARS = 20000
const EMPTY_FALLBACK_REASONS = new Set(['absorbed_mid_turn', 'cleared_on_cancel', 'dropped_by_hook'])

// ---- What the reader remembers for each state ----

type Mem = {
  agentFile: boolean
  latest: number // the latest time seen
  askedAt: number | null // when the person last asked
  firstCommandTitle: string | null
  queueCounter: number
  dequeues: number
  tok: { turnAt: number | null; total: number; replyId: string | null; replyCount: number }
  ends: { taskId: string; status: string; waiting: boolean | null; durationMs: number | null }[]
  scripts: Map<string, string>
  inherited: boolean
  latestUuid: string | null
  parents: Map<string, string | null>
  own: WeakSet<object>
}

function freshMem(agentFile: boolean): Mem {
  return {
    agentFile, latest: 0, askedAt: null, firstCommandTitle: null, queueCounter: 0, dequeues: 0,
    tok: { turnAt: null, total: 0, replyId: null, replyCount: 0 },
    ends: [], scripts: new Map(), inherited: false, latestUuid: null, parents: new Map(), own: new WeakSet(),
  }
}

function str(v: unknown): string {
  return v === undefined || v === null ? '' : String(v)
}

function present(v: unknown): boolean {
  return v !== undefined && v !== null
}

function maybeStr(v: unknown): string | null {
  return typeof v === 'string' ? v : null
}

export function openTranscriptReader(ports: ReaderPorts): TranscriptReader {
  const memory = new WeakMap<object, Mem>()
  const mem = (st: TranscriptState): Mem => {
    let m = memory.get(st)
    if (!m) {
      m = freshMem(false)
      memory.set(st, m)
    }
    return m
  }

  // ---- Part 2: summaries ----

  function callSummary(name: string, input: Record<string, unknown>): string {
    const n = typeof name === 'string' ? name : ''
    const i: Record<string, unknown> = isObj(input) ? input : {}
    switch (n) {
      case 'Bash':
        return topLine(str(i.command))
      case 'Read': case 'Write': case 'Edit': case 'MultiEdit': case 'NotebookEdit':
        return shortPath(present(i.file_path) ? i.file_path : i.notebook_path)
      case 'Grep':
        return `“${str(i.pattern)}”` + (present(i.path) ? ` in ${shortPath(i.path)}` : '')
      case 'Glob':
        return str(i.pattern)
      case 'WebFetch':
        return str(i.url)
      case 'WebSearch':
        return str(i.query)
      case 'Task': case 'Agent':
        return str(present(i.description) ? i.description : present(i.subagent_type) ? i.subagent_type : 'subagent')
      case 'Workflow':
        return nameOfWorkflow(i)
      case 'TodoWrite':
        return 'Update the to-do list'
      case 'AskUserQuestion':
        return 'A question for you'
      case 'ExitPlanMode':
        return 'Plan ready for review'
    }
    if (n.startsWith('mcp__')) return n.split('__').slice(1).join(' · ')
    return n
  }

  function hintOfString(s: string): string | null {
    const line = s.split(/\r\n|\r|\n/).find(l => /\S/.test(l))
    if (line === undefined) return null
    const t = line.replace(/\s+/g, ' ').trim()
    if (t === '' || t.startsWith('data:')) return null
    if (t.length >= 40 && /^[A-Za-z0-9+/=_-]+$/.test(t) && /\d/.test(t) && !t.startsWith('/')) return null
    const m = maskForTitle(t)
    if (m.replace(/•••/g, '').trim() === '') return null
    return m.length > 80 ? m.slice(0, 79) + '…' : m
  }

  function hintOf(v: unknown, preferred: boolean): string | null {
    if (typeof v === 'string') {
      if (!preferred && (v.length > 120 || /[\r\n]/.test(v))) return null
      return hintOfString(v)
    }
    if (!preferred) return null
    if (isNum(v)) return String(v)
    if (Array.isArray(v)) {
      if (v.length === 0) return null
      const h = hintOf(v[0], true)
      if (h === null) return null
      return v.length > 1 ? `${h} +${v.length - 1}` : h
    }
    return null
  }

  function mcpHint(input: Record<string, unknown>): string | null {
    if (!isObj(input)) return null
    for (const k of PREFERRED_KEYS) {
      if (!Object.hasOwn(input, k)) continue
      const h = hintOf(input[k], true)
      if (h !== null) return h
    }
    for (const k of Object.keys(input)) {
      if (PREFERRED_KEYS.includes(k) || SECRET_KEY.test(k)) continue
      const h = hintOf(input[k], false)
      if (h !== null) return h
    }
    return null
  }

  function rowSummary(name: string, input: Record<string, unknown>): string {
    if (typeof name === 'string' && name.startsWith('mcp__')) {
      const h = mcpHint(input)
      if (h !== null) return h
      const server = name.split('__')[1]
      return server ? server : name
    }
    return callSummary(name, input)
  }

  // ---- The tool event ----

  function pathOfCall(name: string, input: Record<string, unknown>): string | null {
    if (!FILE_TOOLS.has(name) || !isObj(input)) return null
    if (typeof input.file_path === 'string') return input.file_path
    if (typeof input.notebook_path === 'string') return input.notebook_path
    return null
  }

  function shrinkInput(input: Record<string, unknown>): Record<string, unknown> {
    const out: Record<string, unknown> = {}
    if (!isObj(input)) return out
    for (const k of Object.keys(input)) {
      const v = input[k]
      if (typeof v === 'string') {
        out[k] = ports.shorten(v, BIG_STRING_KEYS.has(k) ? 4000 : 2000)
      } else if (typeof v === 'object' && v !== null) {
        let len = Infinity
        const j = JSON.stringify(v)
        if (typeof j === 'string') len = j.length
        out[k] = len <= 8000 ? v : Array.isArray(v) ? `[${v.length} items]` : '{…}'
      } else {
        out[k] = v
      }
    }
    return out
  }

  function makeToolEvent(id: string, name: string, input: Record<string, unknown>, ts: number): ToolPost {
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

  const agentStarters = new Set(['Agent', 'Task'])
  const startsAgents = (name: string): boolean => agentStarters.has(name) || name === 'Workflow'

  // ---- A result ----

  function linesOf(s: string): string[] {
    if (s === '') return []
    const l = s.split('\n')
    if (s.endsWith('\n')) l.pop()
    return l
  }

  function diffOf(ev: ToolPost, s: Record<string, any>): Patch | null {
    const path = typeof s.filePath === 'string' && s.filePath !== '' ? s.filePath : ev.path ?? ''
    if (Array.isArray(s.structuredPatch) && s.structuredPatch.length > 0) {
      let added = 0
      let removed = 0
      const hunks = s.structuredPatch.slice(0, 40).map((h: unknown) => {
        const o: Record<string, any> = isObj(h) ? h : {}
        const lines: string[] = Array.isArray(o.lines) ? o.lines.slice(0, 400) : []
        for (const l of lines) {
          if (typeof l !== 'string') continue
          if (l.startsWith('+')) added++
          else if (l.startsWith('-')) removed++
        }
        return { oldStart: o.oldStart, oldLines: o.oldLines, newStart: o.newStart, newLines: o.newLines, lines }
      })
      return { path, added, removed, hunks }
    }
    if (s.type === 'create' && typeof s.content === 'string') {
      const lines = linesOf(s.content).slice(0, 400).map(l => '+' + l)
      const n = lines.length
      return { path, added: n, removed: 0, hunks: [{ oldStart: 0, oldLines: 0, newStart: 1, newLines: n, lines }] }
    }
    return null
  }

  function recordResult(ev: ToolPost, block: any, structured: any, ts: number): void {
    if (!isObj(ev)) return
    const name = typeof ev.name === 'string' ? ev.name : ''
    const b: Record<string, any> = isObj(block) ? block : {}
    const s = isObj(structured) ? structured : null
    const isErr = !!b.is_error
    if (startsAgents(name) && !isErr && s && LAUNCHED.has(s.status)) {
      ev.status = 'running'
      ev.output = null
      if (name === 'Workflow' && typeof s.workflowName === 'string' && s.workflowName !== '') ev.summary = s.workflowName
      return
    }
    ev.status = isErr ? 'error' : 'done'
    const blockText = allText(b.content)
    let output = blockText
    let end = ts
    if (agentStarters.has(name) && s && s.status === 'completed' && Array.isArray(s.content)) {
      output = allText(s.content)
      if (isNum(s.totalDurationMs)) end = ev.ts + s.totalDurationMs
    }
    if (s && typeof s.stdout === 'string') {
      output = s.stdout
      if (s.stderr) output += (output !== '' ? '\n' : '') + str(s.stderr)
      const id = s.backgroundTaskId
      if (typeof id === 'string' && id !== '') {
        const note = blockText.split('\n').find(l => l.includes(id)) ?? `Command running in background with ID: ${id}.`
        if (!output.includes(note)) output = output === '' ? note : output + '\n' + note
      }
    }
    if (name === 'Read' && output !== '') {
      const path = ev.path ?? ''
      output = TASK_OUTPUT.test(path) ? ports.keepEnd(output, 4096) : `${linesOf(output).length} lines`
    } else {
      output = ports.keepEnd(output)
    }
    ev.output = output
    if (s) {
      const d = diffOf(ev, s)
      if (d) ev.diff = d
    }
    const code = isErr && typeof output === 'string' ? /Exit code (-?\d+)/.exec(output) : null
    ev.exitCode = code ? Number(code[1]) : name === 'Bash' ? (isErr ? 1 : 0) : null
    ev.durationMs = Math.max(0, end - ev.ts)
  }

  // ---- Helpers, workflows and background commands ----

  function finishLauncher(ev: ToolPost, end: Pick<TaskFinish, 'status' | 'summary' | 'durationMs'>, ts: number): boolean {
    if (!isObj(ev) || ev.status !== 'running') return false
    const e: Record<string, any> = isObj(end) ? end : {}
    const failed = e.status === 'failed'
    ev.status = failed ? 'error' : 'done'
    ev.output = e.status === 'completed' ? null : (typeof e.summary === 'string' && e.summary !== '' ? e.summary : failed ? 'Failed' : 'Stopped')
    ev.durationMs = isNum(e.durationMs) ? e.durationMs : Math.max(0, ts - ev.ts)
    return true
  }

  function backgroundStart(
    name: string, input: Record<string, unknown> | undefined, toolUseId: string | null, structured: any, content: unknown, ts: number,
  ): ShellStart | null {
    if (!isObj(structured)) return null
    const monitor = name === 'Monitor'
    const taskId = monitor ? structured.taskId : name === 'Bash' ? structured.backgroundTaskId : null
    if (typeof taskId !== 'string' || taskId === '') return null
    const i: Record<string, unknown> = isObj(input) ? input : {}
    let until = 0
    if (monitor) {
      if (structured.persistent === true) until = Infinity
      else if (isNum(structured.timeoutMs) && structured.timeoutMs > 0) until = ts + structured.timeoutMs
    }
    let output: string | null = null
    const text = allText(content)
    const phrase = 'Output is being written to: '
    for (let at = text.indexOf(phrase); at >= 0 && output === null; at = text.indexOf(phrase, at + phrase.length)) {
      const run = /^\S*/.exec(text.slice(at + phrase.length))![0]
      const k = run.lastIndexOf('.output')
      if (k > 0) output = run.slice(0, k + '.output'.length)
    }
    return {
      taskId, toolUseId: toolUseId ?? null, monitor,
      command: typeof i.command === 'string' ? topLine(i.command) : null,
      description: trimOrNull(i.description),
      until, output,
    }
  }

  function linksFromResult(ev: ToolPost | undefined, toolUseId: string, structured: any, ts: number, script?: unknown, content?: unknown): WorkerLink[] {
    const e = isObj(ev) ? ev : undefined
    const name = e && typeof e.name === 'string' ? e.name : ''
    const input: Record<string, any> = e && isObj(e.input) ? e.input : {}
    const s = isObj(structured) ? structured : null
    const isAgentCall = !!e && agentStarters.has(name)
    if (isAgentCall && e!.status === 'error') return [{ kind: 'failed', ts, toolUseId }]
    const fromS = s ? fromStructured(s) : []
    if (fromS.length > 0) return fromS
    if (name === 'TaskStop' && e!.status !== 'error') {
      const id = input.task_id !== null && input.task_id !== undefined ? input.task_id : input.shell_id
      if (typeof id === 'string' && id !== '') return [{ kind: 'stop', ts, taskId: id }]
    }
    return []

    function fromStructured(s: Record<string, any>): WorkerLink[] {
    const start = backgroundStart(name, e ? input : undefined, toolUseId, s, content, ts)
    if (start) return [{ kind: 'shell', ts, ...start }]
    const launched = LAUNCHED.has(s.status)
    if (typeof s.agentId === 'string' && (isAgentCall || (!e && typeof s.prompt === 'string' && (launched || s.status === 'completed')))) {
      const completed = s.status === 'completed'
      const n = (v: unknown) => (isNum(v) ? v : null)
      return [{
        kind: 'agent', ts, toolUseId, agentId: s.agentId,
        label: trimOrNull(s.description) ?? trimOrNull(input.description),
        type: trimOrNull(s.agentType) ?? trimOrNull(input.subagent_type),
        model: trimOrNull(s.resolvedModel),
        background: s.isAsync === true || launched || input.run_in_background === true,
        report: completed
          ? { result: allText(s.content) || null, tokens: n(s.totalTokens), toolUses: n(s.totalToolUseCount), durationMs: n(s.totalDurationMs) }
          : null,
      }]
    }
    if (name === 'Workflow' && (typeof s.runId === 'string' || typeof s.taskId === 'string')) {
      return [{
        kind: 'workflow', ts, toolUseId, runId: maybeStr(s.runId), taskId: maybeStr(s.taskId),
        name: trimOrNull(s.workflowName) ?? (e ? e.summary : null),
        summary: trimOrNull(s.summary),
        phases: phasesOfWorkflow(script),
      }]
    }
    if (typeof s.resumedAgentId === 'string') return [{ kind: 'resume', ts, agentId: s.resumedAgentId }]
    if (typeof s.task_id === 'string' && (s.task_type === 'local_workflow' || s.task_type === 'local_agent' || name === 'TaskStop')) {
      return [{ kind: 'stop', ts, taskId: s.task_id }]
    }
    return []
    }
  }

  function structuredAsText(v: unknown): string | null {
    if (v === null || v === undefined) return null
    if (typeof v === 'string') return v
    if (isObj(v) && typeof v.summary === 'string') return v.summary
    try {
      const j = JSON.stringify(v, null, 2)
      return typeof j === 'string' ? j : null
    } catch {
      return null
    }
  }

  function reportFromCall(name: string, input: any): string | null {
    if (name === 'SubagentHandback') return isObj(input) && typeof input.message === 'string' ? input.message : null
    if (name === 'StructuredOutput') return structuredAsText(input)
    return null
  }

  // ---- Part 3: what the person typed ----

  function readRecord(t: string): Record<string, string> | null {
    const seen: Record<string, string> = {}
    let pos = 0
    for (;;) {
      while (pos < t.length && /\s/.test(t[pos])) pos++
      if (pos >= t.length) break
      const tag = MARKUP_TAGS.find(g => t.startsWith(`<${g}>`, pos))
      if (tag === undefined || Object.hasOwn(seen, tag)) return null
      const open = pos + tag.length + 2
      const close = `</${tag}>`
      if (tag === 'command-args' && t.endsWith(close) && t.length - close.length >= open) {
        seen[tag] = t.slice(open, t.length - close.length)
        break
      }
      const c = t.indexOf(close, open)
      if (c < 0) return null
      seen[tag] = t.slice(open, c)
      pos = c + close.length
    }
    return seen
  }

  function between(src: string, open: string, close: string): string {
    const i = src.indexOf(open)
    const j = src.lastIndexOf(close)
    if (i < 0 || j < 0 || j < i + open.length) return ''
    return src.slice(i + open.length, j)
  }

  function readUserContent(content: unknown): TypedByUser | null {
    const blocks = textPieces(content)
    for (let i = blocks.length - 1; i >= 0; i--) {
      const t = blocks[i].trim()
      if (!MARKUP_TAGS.some(g => t.startsWith(`<${g}>`))) continue
      const rec = readRecord(t)
      if (!rec) continue
      const name = (rec['command-name'] ?? '').trim()
      if (name === '') continue
      if (Object.hasOwn(rec, 'skill-format') && rec['skill-format'] !== 'true') continue
      if (!name.startsWith('/')) return null
      return {
        kind: 'command',
        command: { name, args: (rec['command-args'] ?? '').trim(), kind: t.startsWith('<command-name>') ? 'local' : 'prompt' },
      }
    }
    const last = blocks.length > 0 ? blocks[blocks.length - 1].trim() : ''
    if (last.startsWith('<local-command-stdout>') || last.startsWith('<local-command-stderr>')) {
      const out = stripColour(between(last, '<local-command-stdout>', '</local-command-stdout>')).trim()
      const err = stripColour(between(last, '<local-command-stderr>', '</local-command-stderr>')).trim()
      const text = [out, err].filter(x => x !== '').join('\n')
      if (text === '') return null
      return { kind: 'output', text: ports.keepEnd(text, 8000), tone: err !== '' || out.startsWith('Command failed') ? 'error' : 'info' }
    }
    if (last.startsWith('<bash-input>') && last.endsWith('</bash-input>') && last.length >= '<bash-input></bash-input>'.length) {
      const args = unwrapPasted(last.slice('<bash-input>'.length, last.length - '</bash-input>'.length)).trim()
      if (args === '') return null
      return { kind: 'command', command: { name: '!', args, kind: 'bash' } }
    }
    if (last.startsWith('<bash-stdout>') || last.startsWith('<bash-stderr>')) {
      const part = (tag: string): string => {
        let raw = between(last, `<${tag}>`, `</${tag}>`)
        if (raw.trimStart().startsWith('<persisted-output>')) raw = raw.replace(/<\/?persisted-output>/g, '')
        else raw = decodeEntities(raw)
        return stripColour(raw).trim()
      }
      const out = part('bash-stdout')
      const err = part('bash-stderr')
      const m = /<bash-exit-code>\s*(-?\d+)\s*<\/bash-exit-code>/.exec(last)
      const code = m ? Number(m[1]) : 0
      const text = [out, err, code !== 0 ? `exit ${code}` : ''].filter(x => x !== '').join('\n')
      if (text === '') return null
      return { kind: 'output', text: ports.keepEnd(text, 4000), tone: code !== 0 || err.startsWith('Command failed') ? 'error' : 'info' }
    }
    const all = allText(content).trim()
    if (all === '' || HIDDEN_STARTS.some(h => all.startsWith(h))) return null
    const text = unwrapPasted(all).trim()
    return text === '' ? null : { kind: 'prompt', text }
  }

  function commandAsTyped(c: Shortcut): string {
    if (!isObj(c)) return ''
    if (c.kind === 'bash') return `!${str(c.args)}`
    return `${str(c.name)} ${str(c.args)}`.trim()
  }

  function commandInPrompt(text: string, builtin: (name: string) => boolean | null): Shortcut | null {
    if (typeof text !== 'string') return null
    const t = text.trim()
    if (t.startsWith('!')) {
      const args = t.slice(1).trim()
      return args === '' ? null : { name: '!', args, kind: 'bash' }
    }
    const m = /^\/([^\s/]+)(?:\s([\s\S]*))?$/.exec(t)
    if (!m) return null
    let local = false
    try {
      local = typeof builtin === 'function' && !!builtin(m[1])
    } catch {
      local = false
    }
    return { name: '/' + m[1], args: (m[2] ?? '').trim(), kind: local ? 'local' : 'prompt' }
  }

  function carryOn(text: string): string | null {
    const k = ports.continuationKind(text)
    return k && Object.hasOwn(CARRY_ON_WORDS, k) ? CARRY_ON_WORDS[k] : null
  }

  function promptEvent(id: string, ts: number, prompt: string): Post {
    const p = typeof prompt === 'string' ? prompt : ''
    const words = carryOn(p)
    if (words !== null) return { id, kind: 'notice', ts, text: words, tone: 'info' }
    const { text, files } = ports.splitFiles(unwrapPasted(p))
    const ev: Post = { id, kind: 'user', ts, text }
    if (Array.isArray(files) && files.length > 0) ev.files = files
    return ev
  }

  function titleOfPrompt(prompt: string): string {
    const u = unwrapPasted(typeof prompt === 'string' ? prompt : '')
    const { text, files } = ports.splitFiles(u)
    const words = typeof text === 'string' ? text.trim() : ''
    const t = words !== '' ? words : Array.isArray(files) && files.length > 0 && typeof files[0]?.name === 'string' ? files[0].name : u
    return maskForTitle(t)
  }

  // ---- Part 4: the state ----

  function openState(agentFile = false): TranscriptState {
    const st: TranscriptState = {
      events: [], byId: new Map(), changed: new Set(), dropped: [], title: null, firstPrompt: null, lastText: null,
      model: null, modelAt: 0, queue: [], queueChanged: false, absorbed: new Map(), claim: null, claimRewritten: null,
      links: [], turnAt: 0, builtIn: true, movedAt: 0, builtInBefore: true, blocker: null, account: [],
    }
    memory.set(st, freshMem(agentFile === true))
    return st
  }

  function addEvent(st: TranscriptState, ev: Post): void {
    if (!st.byId.has(ev.id)) st.events.push(ev)
    st.byId.set(ev.id, ev)
    mem(st).own.add(ev)
  }

  function addNote(st: TranscriptState, note: IdentityNote): void {
    if (mem(st).inherited) return
    if (!Array.isArray(st.account)) st.account = []
    const last = st.account[st.account.length - 1]
    if (note.kind === 'healthy' && last && last.kind === 'healthy') {
      if (note.at >= last.at) st.account[st.account.length - 1] = note
      return
    }
    st.account.push(note)
    if (st.account.length > MAX_ACCOUNT) st.account.splice(0, st.account.length - MAX_ACCOUNT)
  }

  function setQueue(st: TranscriptState, q: UpcomingEntry[], changed = true): void {
    st.queue = q
    if (changed) st.queueChanged = true
  }

  function useDequeue(m: Mem): boolean {
    if (m.dequeues > 0) {
      m.dequeues--
      return true
    }
    return false
  }

  function raiseTurn(st: TranscriptState, time: number): void {
    if (!(st.turnAt >= time)) st.turnAt = time
  }

  // ---- Queue ----

  function personsText(content: unknown): string | null {
    if (typeof content !== 'string') return null
    const u = unwrapPasted(content)
    if (!/\S/.test(u)) return null
    const lead = content.trimStart()
    if (lead.startsWith('<')) {
      if (!/^<pasted_content id="[0-9a-f]{4,16}">\n/.test(lead) || u === content) return null
    }
    return u
  }

  const matches = (e: UpcomingEntry, text: string) =>
    isObj(e) && typeof e.content === 'string' && e.content !== '' && compareKey(e.content) === compareKey(text)
  const isEmpty = (e: UpcomingEntry) => !isObj(e) || !e.content

  type TakeMode = 'full' | 'noEmpty' | 'plain'

  function takeEntry(st: TranscriptState, text: string, mode: TakeMode, dequeued = false, promptSource?: unknown): UpcomingEntry | null {
    const q = Array.isArray(st.queue) ? st.queue : []
    if (q.length === 0) return null
    let i = q.findIndex(e => matches(e, text))
    if (i < 0 && mode !== 'plain' && text.includes('[image]')) {
      const bare = text.split('[image]').join('')
      i = q.findIndex(e => matches(e, bare))
    }
    if (i < 0 && mode === 'full' && (dequeued || promptSource === 'queued' || promptSource === 'sdk')) i = q.findIndex(isEmpty)
    if (i < 0) return null
    const e = q[i]
    setQueue(st, q.filter((_x, k) => k !== i))
    return e
  }

  function unsentWords(reason: Returned['reason'], n: number): string {
    if (reason === 'dropped') return n === 1 ? 'A queued message wasn’t sent.' : `${n} queued messages weren’t sent.`
    return n === 1 ? 'A queued message went back to the terminal’s input box.' : `${n} queued messages went back to the terminal’s input box.`
  }

  function entryText(e: UpcomingEntry): { text: string; files: any[] } {
    const sp = ports.splitFiles(typeof e.content === 'string' ? e.content : '')
    let text = typeof sp.text === 'string' ? sp.text : ''
    if (e.bash && !text.startsWith('!')) text = '!' + text
    return { text, files: Array.isArray(sp.files) ? sp.files : [] }
  }

  function unsentList(entries: UpcomingEntry[]): Returned['prompts'] {
    if (!Array.isArray(entries)) return []
    return entries.filter(isObj).map(e => ({ text: entryText(e).text, clientId: e.clientId ?? null }))
  }

  function queueForClients(entries: UpcomingEntry[]): UpcomingPrompt[] {
    if (!Array.isArray(entries)) return []
    return entries.filter(e => isObj(e) && e.content).map(e => {
      const { text, files } = entryText(e)
      const t = ports.shorten(text, 300) ?? ''
      const out: UpcomingPrompt = files.length > 0
        ? { id: e.id, text: t, files, at: e.at, clientId: e.clientId ?? null }
        : { id: e.id, text: t, at: e.at, clientId: e.clientId ?? null }
      return out
    })
  }

  function visibleQueue(st: TranscriptState): UpcomingEntry[] {
    const held: UpcomingEntry[] = []
    for (const a of st.absorbed.values()) if (isObj(a) && a.entry) held.push(a.entry)
    return held.length === 0 ? st.queue : [...held, ...st.queue]
  }

  function unsentNotice(st: TranscriptState, reason: Returned['reason'], entries: UpcomingEntry[], time: number): void {
    if (entries.length === 0) return
    addEvent(st, {
      id: `qn:${time}:${st.events.length}`, kind: 'notice', ts: time, text: unsentWords(reason, entries.length),
      tone: reason === 'dropped' ? 'warn' : 'info',
      unsent: { reason, prompts: unsentList(entries.filter(e => e.content)) },
    })
  }

  function reclaim(st: TranscriptState, text: string): OwnedText | null {
    const i = st.queue.findIndex(e => e.lent && e.clientId && matches(e, text))
    if (i < 0) return null
    const e = st.queue[i]
    const c: OwnedText = { clientId: e.clientId!, bash: !!e.bash, text: e.content }
    const q = st.queue.slice()
    q[i] = { id: e.id, content: '', at: e.at, clientId: null }
    setQueue(st, q)
    return c
  }

  function askClaim(st: TranscriptState, content: string | null, time: number): OwnedText | null {
    if (typeof st.claim !== 'function') return null
    const c = st.claim(content, time)
    return isObj(c) ? c : null
  }

  function readQueueOperation(st: TranscriptState, m: Mem, line: Record<string, any>, time: number): void {
    const op = line.operation
    const content = line.content
    if (op === 'dequeue') {
      m.dequeues++
      return
    }
    if (op === 'enqueue') {
      if (content === undefined || content === null || content === '') {
        const c = askClaim(st, null, time)
        const e: UpcomingEntry = { id: `q:${++m.queueCounter}`, content: c && typeof c.text === 'string' ? c.text : '', at: time, clientId: c?.clientId ?? null }
        if (c) e.lent = true
        if (c?.bash) e.bash = true
        setQueue(st, [...st.queue, e], !!c)
        return
      }
      if (typeof content === 'string') noteEnd(st, readTaskEnd(content), time)
      const t = personsText(content)
      if (t === null) return
      const c = askClaim(st, t, time) ?? reclaim(st, t)
      const e: UpcomingEntry = { id: `q:${++m.queueCounter}`, content: t, at: time, clientId: c?.clientId ?? null }
      if (c?.bash) e.bash = true
      setQueue(st, [...st.queue, e])
      return
    }
    if (op === 'remove') {
      const t = personsText(content)
      if (t === null) return
      const reason = line.reason
      let i = st.queue.findIndex(e => matches(e, t))
      if (i < 0 && EMPTY_FALLBACK_REASONS.has(reason)) i = st.queue.findIndex(isEmpty)
      let entry: UpcomingEntry | null = null
      if (i >= 0) {
        entry = st.queue[i]
        if (isEmpty(entry)) entry = { ...entry, content: t }
        setQueue(st, st.queue.filter((_x, k) => k !== i))
      }
      const cu = line.commandUuid
      if (reason === 'absorbed_mid_turn' && typeof cu === 'string' && !st.byId.has(cu)) {
        st.absorbed.set(cu, { clientId: entry?.clientId ?? null, content: t, entry, ts: time, seenAt: ports.now() })
      }
      if ((reason === 'cleared_on_cancel' || reason === 'dropped_by_hook') && entry) unsentNotice(st, 'dropped', [entry], time)
      return
    }
    if (op === 'popAll') {
      if (st.queue.length === 0) return
      const c = personsText(content)
      let back: UpcomingEntry[]
      const one = c !== null ? st.queue.find(e => matches(e, c)) : undefined
      if (one) back = [one]
      else if (c === null) back = st.queue.slice()
      else {
        const ck = compareKey(c)
        const contained = (e: UpcomingEntry) => !isEmpty(e) && ck.includes(compareKey(e.content))
        back = st.queue.filter(e => isEmpty(e) || contained(e))
        const inside = back.filter(contained)
        if (inside.length > 0 && inside.length < back.length && inside.map(e => compareKey(e.content)).join('') === ck) back = inside
      }
      if (back.length > 0) setQueue(st, st.queue.filter(e => !back.includes(e)))
      if (back.length === 1 && isEmpty(back[0]) && c !== null) back = [{ ...back[0], content: c }]
      if (Array.isArray(st.popCatch)) st.popCatch.push(...back)
      else unsentNotice(st, 'returned', back, time)
    }
  }

  function releaseHeld(st: TranscriptState, before: number): string[] {
    const ids: string[] = []
    for (const [id, a] of [...st.absorbed]) {
      if (!isObj(a) || !(a.seenAt <= before)) continue
      st.absorbed.delete(id)
      if (a.entry) st.queueChanged = true
      const r = readUserContent(a.content)
      if (r && r.kind === 'prompt' && !st.byId.has(id)) {
        applyPerson(st, id, null, a.ts, r, a.clientId ?? null)
        ids.push(id)
      }
    }
    return ids
  }

  // ---- Notifications ----

  function noteEnd(st: TranscriptState, end: TaskFinish | null, time: number): void {
    if (!end) return
    const m = mem(st)
    const nums = end.tokens !== null || end.durationMs !== null
    const same = m.ends.some(n =>
      n.taskId === end.taskId && n.status === end.status && n.waiting === end.waiting && (!nums || n.durationMs === end.durationMs))
    if (same) return
    m.ends.push({ taskId: end.taskId, status: end.status, waiting: end.waiting, durationMs: end.durationMs })
    if (m.ends.length > MAX_ENDS) m.ends.splice(0, m.ends.length - MAX_ENDS)
    st.links.push({ kind: 'end', ts: time, ...end })
    if (/^[aw]/.test(end.taskId) && end.waiting !== true && end.toolUseId) {
      const ev = st.byId.get(end.toolUseId)
      if (ev && ev.kind === 'tool' && startsAgents(ev.name) && finishLauncher(ev, end, time)) st.changed.add(ev.id)
    }
  }

  // ---- Applying what the person typed ----

  function applyPerson(st: TranscriptState, id: string, parent: unknown, time: number, r: TypedByUser, sender: string | null): void {
    if (st.byId.has(id)) return
    const m = mem(st)
    if (r.kind === 'prompt') {
      if (carryOn(r.text) !== null) {
        addEvent(st, promptEvent(id, time, r.text))
        return
      }
      const ev = promptEvent(id, time, r.text)
      if (sender !== null && ev.kind === 'user') ev.clientId = sender
      addEvent(st, ev)
      if (st.firstPrompt === null || st.firstPrompt === undefined) st.firstPrompt = titleOfPrompt(r.text)
      return
    }
    if (r.kind === 'command') {
      const c = r.command
      const text = commandAsTyped(c)
      const ev: Post = { id, kind: 'user', ts: time, text, command: c }
      if (sender !== null) ev.clientId = sender
      addEvent(st, ev)
      if (st.firstPrompt === null || st.firstPrompt === undefined) {
        if (c.kind === 'bash') st.firstPrompt = `! ${c.args}`
        else if (c.kind === 'prompt' && c.args !== '') st.firstPrompt = text
        else if (m.firstCommandTitle === null) m.firstCommandTitle = text
      }
      return
    }
    const ev: Post = { id, kind: 'notice', ts: time, text: r.text, tone: r.tone }
    if (typeof parent === 'string') ev.command = parent
    addEvent(st, ev)
    const model = modelNamedIn(r.text)
    if (model !== null && time >= st.modelAt) {
      st.model = model
      st.modelAt = time
    }
    if (/^Login successful\b/.test(r.text)) {
      addNote(st, { kind: 'login', at: time })
      if (st.blocker && (st.blocker.blocked?.kind === 'logged_out' || st.blocker.blocked?.kind === 'no_subscription')) st.blocker = null
    }
  }

  // ---- Part 5: lines ----

  function applyLimit(st: TranscriptState, notice: CapAlert, at: number): void {
    addNote(st, { kind: 'notice', at, notice })
    const b = st.blocker
    if (!b || !isObj(b.blocked) || !LIMIT_BLOCKERS.has(b.blocked.kind)) return
    if (notice.kind === 'reset') {
      st.blocker = null
      return
    }
    const autoResumeAt = notice.kind === 'armed' ? (notice.autoResumeAt ?? b.blocked.resetsAt) : null
    st.blocker = { ...b, blocked: { ...b.blocked, autoResumeAt } }
  }

  function readSystem(st: TranscriptState, line: Record<string, any>, time: number): void {
    const uuid = maybeStr(line.uuid)
    if (line.subtype === 'compact_boundary') {
      addEvent(st, { id: uuid ?? `c:${time}`, kind: 'notice', ts: time, text: 'Conversation compacted', tone: 'info' })
      return
    }
    if (line.isMeta || typeof line.content !== 'string') return
    if (line.subtype === 'local_command') {
      const r = readUserContent(line.content)
      if (r && (r.kind === 'command' || r.kind === 'output')) applyPerson(st, uuid ?? `u:${time}`, line.parentUuid, time, r, null)
      return
    }
    if (line.subtype !== 'informational') return
    if (line.level === 'warning' || line.level === 'error') {
      const words = stripColour(line.content).trim()
      if (words === '') return
      const tone = line.level === 'error' ? 'error' : 'warn'
      const id = uuid ?? `i:${time}`
      const ln = ports.classifyLimitLine(words, time)
      if (ln) {
        addEvent(st, { id, kind: 'notice', ts: time, text: ln.text, tone })
        applyLimit(st, ln, time)
      } else {
        addEvent(st, { id, kind: 'notice', ts: time, text: words, tone })
      }
    } else if (line.level === 'notice') {
      const words = stripColour(line.content).trim()
      if (words === '') return
      const ln = ports.classifyLimitLine(words, time)
      if (!ln) return
      addEvent(st, { id: uuid ?? `i:${time}`, kind: 'notice', ts: time, text: ln.text, tone: 'info' })
      applyLimit(st, ln, time)
    }
  }

  function countTokens(st: TranscriptState, m: Mem, replyId: string, n: unknown): void {
    if (!isNum(n) || n <= 0) return
    const t = m.tok
    if (t.turnAt !== st.turnAt) {
      t.turnAt = st.turnAt
      t.total = 0
      t.replyId = null
      t.replyCount = 0
    }
    if (t.replyId === replyId) {
      if (n > t.replyCount) {
        t.total += n - t.replyCount
        t.replyCount = n
      }
    } else {
      t.replyId = replyId
      t.replyCount = n
      t.total += n
    }
  }

  function tokensThisTurn(st: TranscriptState): number {
    if (!isObj(st)) return 0
    const t = mem(st).tok
    return t.turnAt === st.turnAt ? t.total : 0
  }

  function readAssistant(st: TranscriptState, m: Mem, line: Record<string, any>, time: number, helper: boolean): void {
    const msg: Record<string, any> = isObj(line.message) ? line.message : {}
    const uuid = maybeStr(line.uuid)
    if (line.isApiErrorMessage) {
      const words = allText(msg.content)
      const builtIn = time < st.movedAt ? st.builtInBefore : st.builtIn
      const c = ports.classifyError({
        error: line.error, apiError: line.apiError, status: line.apiErrorStatus, text: words,
        rateLimitInfo: isObj(line.apiErrorParams) ? line.apiErrorParams.rate_limit_info : undefined,
        transient: line.apiErrorIsTransient, builtIn, at: time,
      })
      addNote(st, { kind: 'blocker', at: time, blocker: c })
      if (helper && !m.agentFile) return
      const id = uuid ?? (typeof msg.id === 'string' && msg.id !== '' ? `t:${msg.id}` : `t:${time}`)
      const ev: Post = { id, kind: 'notice', ts: time, text: ports.cleanWords(words, 1000) || c.text, tone: c.tone }
      if (c.kind) ev.blocker = c.kind
      addEvent(st, ev)
      if (c.kind && !m.inherited) st.blocker = { id, at: time, blocked: { kind: c.kind, text: c.text, resetsAt: c.resetsAt, autoResumeAt: null } }
      return
    }
    if (helper && !m.agentFile) return
    const model = msg.model
    if (typeof model === 'string' && model !== '' && model !== '<synthetic>') {
      st.model = model
      st.modelAt = Math.max(st.modelAt, time)
      if (Array.isArray(msg.content) && msg.content.length > 0) {
        st.blocker = null
        addNote(st, { kind: 'healthy', at: m.askedAt ?? time, model })
      }
    }
    const replyId = typeof msg.id === 'string' && msg.id !== '' ? msg.id : uuid ?? String(time)
    countTokens(st, m, replyId, isObj(msg.usage) ? msg.usage.output_tokens : undefined)
    if (Array.isArray(msg.content)) for (const b of msg.content) readReplyBlock(st, replyId, b, time, false)
  }

  function readReplyBlock(st: TranscriptState, msgId: string, block: any, ts: number, streaming: boolean): void {
    if (!isObj(st) || !isObj(block)) return
    const m = mem(st)
    if (block.type === 'text' && typeof block.text === 'string') {
      const id = `t:${msgId}`
      const ex = st.byId.get(id)
      if (ex && ex.kind === 'assistant') {
        const before = ex.text
        if (!ex.text.includes(block.text)) ex.text = ex.text === '' ? block.text : ex.text + '\n\n' + block.text
        const was = ex.streaming
        ex.streaming = streaming
        if (ex.text !== before || was !== streaming) st.changed.add(id)
      } else {
        addEvent(st, { id, kind: 'assistant', ts, text: block.text, streaming })
      }
      if (/\S/.test(block.text)) st.lastText = block.text
      return
    }
    if (block.type === 'thinking') {
      const id = `th:${msgId}`
      const chars = typeof block.thinking === 'string' ? block.thinking.length : 0
      const ex = st.byId.get(id)
      if (ex && ex.kind === 'thinking') {
        if (chars > 0) {
          ex.chars += chars
          st.changed.add(id)
        }
      } else {
        addEvent(st, { id, kind: 'thinking', ts, chars })
      }
      return
    }
    if (block.type === 'tool_use' && typeof block.id === 'string' && block.id !== '') {
      const name = typeof block.name === 'string' ? block.name : ''
      const input: Record<string, any> = isObj(block.input) ? block.input : {}
      if (m.agentFile) {
        const report = reportFromCall(name, input)
        if (report !== null) {
          const id = `t:${block.id}`
          if (!st.byId.has(id)) {
            addEvent(st, { id, kind: 'assistant', ts, text: report, streaming: false })
            if (/\S/.test(report)) st.lastText = report
          }
          return
        }
      }
      if (!st.byId.has(block.id)) addEvent(st, makeToolEvent(block.id, name, input, ts))
      if (name === 'Workflow' && typeof input.script === 'string') {
        m.scripts.delete(block.id)
        m.scripts.set(block.id, input.script.slice(0, SCRIPT_CHARS))
        while (m.scripts.size > MAX_SCRIPTS) m.scripts.delete(m.scripts.keys().next().value!)
      }
    }
  }

  /** Change 3: a stopped turn's one quiet line, unless the turn already has one. */
  function addStopLine(st: TranscriptState, m: Mem, line: Record<string, any>, content: unknown, time: number): void {
    if (m.agentFile) return
    if (!textPieces(content).join('\n').trim().startsWith('[Request interrupted')) return
    const id = maybeStr(line.uuid) ?? `stop:${time}`
    if (st.byId.has(id)) return
    for (let i = st.events.length - 1; i >= 0; i--) {
      const e = st.events[i]
      if (e.kind === 'user') break
      if (isObj(e) && 'haltedBy' in e) return
    }
    addEvent(st, { id, kind: 'notice', ts: time, text: 'Stopped.', tone: 'info', haltedBy: 'unclear' })
    st.changed.add(id)
  }

  /** Change 6: a result Claude Code wrote for a call that never ran (the turn paused on a question). */
  function isSkippedCall(b: Record<string, any>): boolean {
    return b.is_error === true && allText(b.content).trimStart().startsWith('[Tool call skipped:')
  }

  /** Takes a skipped call's event out, as a rewind does. */
  function takeOut(st: TranscriptState, ev: ToolPost, id: string): void {
    const i = st.events.indexOf(ev)
    if (i >= 0) st.events.splice(i, 1)
    st.byId.delete(id)
    st.changed.delete(id)
    st.dropped.push(id)
  }

  function readUser(st: TranscriptState, m: Mem, line: Record<string, any>, time: number): void {
    const msg: Record<string, any> = isObj(line.message) ? line.message : {}
    const content = msg.content
    if (Array.isArray(content) && content.some(b => isObj(b) && b.type === 'tool_result')) {
      const results = content.filter(b => isObj(b) && b.type === 'tool_result')
      for (const b of results) {
        const tuid = typeof b.tool_use_id === 'string' ? b.tool_use_id : ''
        const found = st.byId.get(tuid)
        const ev = found && found.kind === 'tool' ? found : undefined
        if (isSkippedCall(b)) {
          if (ev) {
            takeOut(st, ev, tuid)
            m.scripts.delete(tuid)
          }
          continue
        }
        if (ev) {
          recordResult(ev, b, line.toolUseResult, time)
          st.changed.add(ev.id)
        }
        if (results.length === 1 || (ev && (startsAgents(ev.name) || ev.name === 'TaskStop'))) {
          const links = linksFromResult(ev, tuid, line.toolUseResult, time, m.scripts.get(tuid), b.content)
          m.scripts.delete(tuid)
          for (const l of links) {
            st.links.push(l)
            if (l.kind === 'resume') m.ends = m.ends.filter(n => n.taskId !== l.agentId)
          }
        }
      }
      return
    }
    if (line.isMeta) {
      const first = textPieces(content)[0]
      if (!line.sourceToolUseID && typeof line.parentUuid === 'string' && typeof first === 'string' && first.startsWith('Base directory for this skill:')) {
        const p = st.byId.get(line.parentUuid)
        if (p && p.kind === 'user' && isObj(p.command) && p.command.kind !== 'bash' && p.command.kind !== 'skill') {
          p.command = { name: p.command.name, args: p.command.args, kind: 'skill' }
          st.changed.add(p.id)
          if (p.command.args && (st.firstPrompt === null || st.firstPrompt === undefined)) st.firstPrompt = p.text
        }
        return
      }
      if (line.promptSource) {
        useDequeue(m)
        raiseTurn(st, time)
      }
      takeEntry(st, unwrapPasted(textPieces(content).join('\n')), 'noEmpty')
      return
    }
    if (line.isCompactSummary || line.isVisibleInTranscriptOnly || line.repeatsCompactSummary) return
    const head = typeof content === 'string' ? content
      : Array.isArray(content) && isObj(content[0]) && content[0].type === 'text' && typeof content[0].text === 'string' ? content[0].text : null
    if (head !== null && head.trimStart().startsWith('<task-notification>')) noteEnd(st, readTaskEnd(head), time)
    const r = readUserContent(content)
    if (!r) {
      addStopLine(st, m, line, content, time)
      if (line.promptSource) {
        useDequeue(m)
        raiseTurn(st, time)
      }
      return
    }
    if (r.kind !== 'output') raiseTurn(st, time)
    const id = maybeStr(line.uuid) ?? `u:${time}`
    let sender: string | null = null
    const held = st.absorbed.get(id)
    if (held !== undefined) {
      st.absorbed.delete(id)
      if (isObj(held) && held.entry) st.queueChanged = true
      sender = isObj(held) ? held.clientId ?? null : null
    } else if (r.kind !== 'output' && !st.byId.has(id)) {
      const used = useDequeue(m)
      const text = r.kind === 'prompt' ? r.text : commandAsTyped(r.command)
      const e = takeEntry(st, text, 'full', used, line.promptSource)
      if (e) sender = e.clientId ?? null
      else if (r.kind === 'prompt' && line.promptRewritten === true && typeof st.claimRewritten === 'function') {
        const c = st.claimRewritten(time)
        sender = isObj(c) && typeof c.clientId === 'string' ? c.clientId : null
      }
    }
    applyPerson(st, id, line.parentUuid, time, r, sender)
  }

  function readAttachment(st: TranscriptState, line: Record<string, any>, time: number): void {
    const a = line.attachment
    if (!isObj(a) || a.type !== 'queued_command') return
    if (a.commandMode === 'task-notification') {
      const end = readTaskEnd(typeof a.prompt === 'string' ? a.prompt : allText(a.prompt))
      if (end && isObj(a.usage)) {
        if (isNum(a.usage.totalTokens)) end.tokens = a.usage.totalTokens
        if (isNum(a.usage.toolUses)) end.toolUses = a.usage.toolUses
        if (isNum(a.usage.durationMs)) end.durationMs = a.usage.durationMs
      }
      noteEnd(st, end, time)
    }
    const id = typeof a.source_uuid === 'string' ? a.source_uuid : maybeStr(line.uuid) ?? `q:${time}`
    let absorbed = false
    let sender: string | null = null
    const held = st.absorbed.get(id)
    if (held !== undefined) {
      absorbed = true
      st.absorbed.delete(id)
      if (isObj(held) && held.entry) st.queueChanged = true
      sender = isObj(held) ? held.clientId ?? null : null
    }
    if (a.isMeta || line.isMeta) return
    const origin = isObj(a.origin) && a.origin.kind !== undefined ? a.origin.kind : 'human'
    const mode = a.commandMode === undefined ? 'prompt' : a.commandMode
    if (origin !== 'human' || mode !== 'prompt') return
    const r = readUserContent(a.prompt)
    if (!r || r.kind !== 'prompt' || st.byId.has(id)) return
    if (!absorbed) sender = takeEntry(st, r.text, 'plain')?.clientId ?? null
    applyPerson(st, id, line.parentUuid, time, r, sender)
  }

  // ---- Part 7: rewinds ----

  function lastOwnMark(st: TranscriptState, m: Mem): string | null {
    for (let i = st.events.length - 1; i >= 0; i--) {
      const e = st.events[i]
      if (isObj(e) && m.own.has(e)) return e.id
    }
    return null
  }

  function followRewind(st: TranscriptState, m: Mem, line: Record<string, any>): void {
    const parent = line.parentUuid
    const msg = isObj(line.message) ? line.message : {}
    const hasResult = Array.isArray(msg.content) && msg.content.some((b: unknown) => isObj(b) && b.type === 'tool_result')
    if (hasResult || typeof parent !== 'string') return
    if (parent !== m.latestUuid && m.parents.has(parent)) rewind(st, m, parent)
    if (!m.parents.has(parent)) m.parents.set(parent, lastOwnMark(st, m))
  }

  function rewind(st: TranscriptState, m: Mem, parent: string): void {
    const mark = m.parents.get(parent) ?? null
    let start = 0
    if (mark !== null) {
      const i = st.events.findIndex(e => isObj(e) && e.id === mark)
      if (i < 0) return
      start = i + 1
    }
    if (!st.events.slice(start).some(e => isObj(e) && e.kind === 'user')) return
    const gone = st.events.splice(start)
    for (const e of gone) {
      const id = isObj(e) ? e.id : undefined
      if (typeof id !== 'string') continue
      st.byId.delete(id)
      st.changed.delete(id)
      st.dropped.push(id)
    }
    let after = false
    for (const k of [...m.parents.keys()]) {
      if (after) m.parents.delete(k)
      if (k === parent) after = true
    }
    st.lastText = null
    for (let i = st.events.length - 1; i >= 0; i--) {
      const e = st.events[i]
      if (isObj(e) && e.kind === 'assistant' && typeof e.text === 'string' && /\S/.test(e.text)) {
        st.lastText = e.text
        break
      }
    }
  }

  // ---- readLine ----

  function timeOf(v: unknown): number | null {
    if (!v) return null
    if (isNum(v)) return v
    if (typeof v === 'string') {
      const t = Date.parse(v)
      return Number.isFinite(t) ? t : NaN
    }
    return NaN
  }

  function readLine(st: TranscriptState, line: any): void {
    if (!isObj(st) || !isObj(line)) return
    const m = mem(st)
    const own = timeOf(line.timestamp)
    if (own !== null && own > m.latest) m.latest = own
    const time = own ?? m.latest
    const helper = !!line.isSidechain
    m.inherited = !!line.forkedFrom || (time > 0 && time < st.movedAt)
    try {
      const conversation = typeof line.uuid === 'string' && !helper
      if (conversation && !m.agentFile && line.type === 'user') followRewind(st, m, line)
      if (conversation) m.latestUuid = line.uuid
      switch (line.type) {
        case 'custom-title':
          if (line.customTitle && typeof line.customTitle === 'string') st.title = line.customTitle
          break
        case 'ai-title':
          if (line.aiTitle && typeof line.aiTitle === 'string' && !st.title) st.title = line.aiTitle
          break
        case 'system':
          if (!helper || m.agentFile) readSystem(st, line, time)
          break
        case 'assistant':
          readAssistant(st, m, line, time, helper)
          break
        case 'user':
          if (helper && !m.agentFile) break
          if (own !== null && (m.askedAt === null || own > m.askedAt)) m.askedAt = own
          readUser(st, m, line, time)
          break
        case 'attachment':
          if (!helper || m.agentFile) readAttachment(st, line, time)
          break
        case 'queue-operation':
          readQueueOperation(st, m, line, time)
          break
      }
    } catch {
      // odd input answers as if absent; nothing escapes
    } finally {
      m.inherited = false
    }
  }

  // ---- Part 8 ----

  function readWhole(text: string, agentFile = false): TranscriptState {
    const st = openState(agentFile)
    if (typeof text !== 'string') return st
    for (const raw of text.split('\n')) {
      if (raw.trim() === '') continue
      let line: unknown
      try {
        line = JSON.parse(raw)
      } catch {
        continue
      }
      try {
        readLine(st, line)
      } catch {
        // skipped
      }
    }
    return st
  }

  function derivedTitle(st: TranscriptState): string | null {
    if (!isObj(st)) return null
    const t = st.firstPrompt || mem(st).firstCommandTitle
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

