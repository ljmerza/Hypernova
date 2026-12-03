// Shared helpers for the flow tests: a scratch folder the server is pointed at, writers for Claude Code's files in
// the shapes it records, a listening client, hook calls and small board lookups.
//
// This module imports nothing from src/ at load time (only types), so loading it has no side effects; the server is
// loaded by startServer(), after the environment points it at the scratch folder.
import { appendFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, utimesSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { randomBytes, randomUUID } from 'node:crypto'
import { setTimeout as delay } from 'node:timers/promises'

export type Hub = typeof import('../../../src/hub.ts')
export type Agents = typeof import('../../../src/agents.ts')
export type Hooks = typeof import('../../../src/hooks.ts')
export type Store = typeof import('../../../src/store.ts')

export const SEC = 1000
export const MIN = 60 * SEC
export const HOUR = 60 * MIN

const CC_VERSION = '2.1.320'
const MAIN_MODEL = 'claude-opus-5-5'
const AGENT_MODEL = 'claude-sonnet-5-5'

// ---------------------------------------------------------------------------------------------------------------
// The server in a scratch folder

export type Server = {
  hub: Hub
  agents: Agents
  hooks: Hooks
  store: Store
  root: string
  support: string
  logs: string
  claude: string
  close(): void
}

/** Makes the scratch folder, points the environment at it, then (and only then) loads the server's modules. */
export async function startServer(): Promise<Server> {
  const root = mkdtempSync(join(realpathSync(tmpdir()), 'flow-agents-'))
  const support = join(root, 'support')
  const logs = join(root, 'logs')
  const claude = join(root, 'claude')
  const home = join(root, 'home')
  for (const d of [support, logs, claude, home]) mkdirSync(d, { recursive: true })
  process.env.HYPERNOVA_SUPPORT = support
  process.env.HYPERNOVA_LOGS = logs
  process.env.CLAUDE_CONFIG_DIR = claude
  process.env.HYPERNOVA_BOOTED_AT = String(Date.now() - 24 * HOUR)
  // Belt and braces: anything that falls back to the home folder lands in the scratch folder too.
  process.env.HOME = home

  const hub: Hub = await import('../../../src/hub.ts')
  const agents: Agents = await import('../../../src/agents.ts')
  const hooks: Hooks = await import('../../../src/hooks.ts')
  const store: Store = await import('../../../src/store.ts')
  return {
    hub, agents, hooks, store, root, support, logs, claude,
    close: () => rmSync(root, { recursive: true, force: true }),
  }
}

// ---------------------------------------------------------------------------------------------------------------
// Ids and time

const hex = (bytes: number) => randomBytes(bytes).toString('hex')
export const newAgentId = () => 'a' + hex(8)                 // a + 16 lowercase hex digits
export const newCallId = () => 'toolu_01' + hex(10)
export const newMsgId = () => 'msg_01' + hex(10)
export const newShellId = () => 'b' + hex(4)                  // a background command's id starts with b
export const newWorkflowTaskId = () => 'w' + hex(4)
export const newRunId = () => 'wf_' + hex(4) + '-' + hex(2)

/** A clock for lines' timestamps: starts [startAgoMs] back and moves on by [stepMs] for each line. */
export type Clock = { next(stepMs?: number): string; now(): number }
export function clock(startAgoMs: number, stepMs = 2 * SEC): Clock {
  let t = Date.now() - startAgoMs
  return {
    next: (s = stepMs) => new Date((t += s)).toISOString(),
    now: () => t,
  }
}

/** Sets a file's modification (and access) time [agoMs] back: how long it has been quiet. */
export function quiet(path: string, agoMs: number): void {
  const at = new Date(Date.now() - agoMs)
  utimesSync(path, at, at)
}

/**
 * One look (`pollAgents`) with the server's clock [aheadMs] on: `Date.now` gives the real time plus the offset for
 * that synchronous call only, and the real one is put back in `finally`. Nothing else in the tests moves the clock.
 */
export function lookAhead(srv: Server, aheadMs: number): void {
  const realNow = Date.now
  Date.now = () => realNow() + aheadMs
  try {
    srv.agents.pollWorkers()
  } finally {
    Date.now = realNow
  }
}

/** A background command ends: its output file is written ending with the line Claude Code writes when a command ends. */
export function commandExits(outputFile: string, output = ''): void {
  mkdirSync(dirname(outputFile), { recursive: true })
  writeFileSync(outputFile, output + '[exited with code 0]\n')
}

// ---------------------------------------------------------------------------------------------------------------
// Files

export type Line = Record<string, unknown>

export function appendLines(path: string, lines: Line[]): void {
  mkdirSync(dirname(path), { recursive: true })
  appendFileSync(path, lines.map((l) => JSON.stringify(l) + '\n').join(''))
}

export function storeJson(path: string, value: unknown): void {
  mkdirSync(dirname(path), { recursive: true })
  writeFileSync(path, JSON.stringify(value, null, 2))
}

/** An empty file (created if missing, left as is otherwise). */
export function touch(path: string): void {
  mkdirSync(dirname(path), { recursive: true })
  appendFileSync(path, '')
}

// ---------------------------------------------------------------------------------------------------------------
// Task notifications

export type TaskPing = {
  taskId: string
  toolUseId?: string
  outputFile?: string
  status: 'completed' | 'failed' | 'killed' | 'stopped'
  summary: string
  note?: string
  result?: string
  usage?: [string, number][]
}

/** A `<task-notification>` block, its tags in Claude Code's order. */
export function taskNote(n: TaskPing): string {
  const parts = ['<task-notification>', `<task-id>${n.taskId}</task-id>`]
  if (n.toolUseId) parts.push(`<tool-use-id>${n.toolUseId}</tool-use-id>`)
  if (n.outputFile) parts.push(`<output-file>${n.outputFile}</output-file>`)
  parts.push(`<status>${n.status}</status>`, `<summary>${n.summary}</summary>`)
  if (n.note) parts.push(`<note>${n.note}</note>`)
  if (n.result) parts.push(`<result>${n.result}</result>`)
  if (n.usage) parts.push('<usage>' + n.usage.map(([k, v]) => `<${k}>${v}</${k}>`).join('\n') + '</usage>')
  parts.push('</task-notification>')
  return parts.join('\n')
}

/** Claude Code's word that an agent ended its turn but still waits on background work of its own. */
export function waitsNote(a: Sub, toolUseId: string): string {
  return taskNote({
    taskId: a.id,
    toolUseId,
    status: 'completed',
    summary: `Agent "${a.description}" is waiting on its own background work`,
    note: 'This agent stopped with background work of its own still running. It may resume on its own when that work ' +
      'completes or reports, and the same task-id notifies again if it does; the result below may be interim.',
    result: 'This agent has not reported yet: it is waiting on its own background work and will deliver its report ' +
      'through SubagentHandback when that finishes.',
  })
}

/** Claude Code's word that an agent is over. */
export function finishedNote(a: Sub, toolUseId: string, usage?: { tokens: number; toolUses: number; ms: number }): string {
  return taskNote({
    taskId: a.id,
    toolUseId,
    status: 'completed',
    summary: `Agent "${a.description}" finished`,
    note: 'A task-notification fires each time this agent stops with no live background children of its own. The user ' +
      'can send it another message and resume it, so the same task-id may notify more than once.',
    result: "This agent's report was delivered to you as a message.",
    usage: usage && [['subagent_tokens', usage.tokens], ['tool_uses', usage.toolUses], ['duration_ms', usage.ms]],
  })
}

/** A background command's end, as Claude Code tells the agent that started it. */
export function shellEndNote(shellId: string, toolUseId: string, description: string, outputFile: string): string {
  return taskNote({
    taskId: shellId,
    toolUseId,
    outputFile,
    status: 'completed',
    summary: `Background command "${description}" completed (exit code 0)`,
  })
}

// ---------------------------------------------------------------------------------------------------------------
// A session: its main transcript and folders

export type Sess = {
  srv: Server
  id: string
  cwd: string
  transcript: string
  folder: string       // <transcript less .jsonl>/
  subagents: string    // <folder>/subagents
  clock: Clock
  main: Main
}

/** A fresh session id with its paths under the scratch folder (nothing written yet). */
export function newChat(srv: Server, name: string, clk: Clock): Sess {
  const id = randomUUID()
  const cwd = join(srv.root, 'repos', name) // never created: the server only needs the path
  const project = join(srv.claude, 'projects', cwd.replace(/[^a-zA-Z0-9]/g, '-'))
  const transcript = join(project, `${id}.jsonl`)
  const folder = join(project, id)
  const s = { srv, id, cwd, transcript, folder, subagents: join(folder, 'subagents'), clock: clk } as Sess
  s.main = mainWriter(s)
  return s
}

/** Makes the session known, as the server does when it finds one: its record, then its transcript read once. */
export function openSession(s: Sess) {
  touch(s.transcript)
  const r = s.srv.hub.upsertChat(s.id, { workFolder: s.cwd, transcriptPath: s.transcript, startedIn: 'tty', condition: 'busy' })
  s.srv.hub.readerFor(r)
  return r
}

export type Main = {
  prompt(text: string): void
  say(text: string): void
  call(name: string, input: Record<string, unknown>): string
  result(toolUseId: string, content: unknown, structured?: unknown, isError?: boolean): void
  launchAgent(a: Sub): string
  /** A task notification: its queue copy and/or its prompt-line copy. */
  notify(text: string, opts?: { queue?: boolean; prompt?: boolean; at?: string }): void
}

function mainWriter(s: Sess): Main {
  let parent: string | null = null
  const conv = (type: string, extra: Line, at?: string) => {
    const uuid = randomUUID()
    appendLines(s.transcript, [{
      parentUuid: parent, isSidechain: false, userType: 'external', cwd: s.cwd, sessionId: s.id, version: CC_VERSION,
      type, uuid, timestamp: at ?? s.clock.next(), ...extra,
    }])
    parent = uuid
  }
  const usage = { input_tokens: 6, cache_creation_input_tokens: 400, cache_read_input_tokens: 21000, output_tokens: 60 }
  const assistant = (content: unknown[], stop: string) =>
    conv('assistant', { message: { id: newMsgId(), type: 'message', role: 'assistant', model: MAIN_MODEL, content, stop_reason: stop, stop_sequence: null, usage } })

  const m: Main = {
    prompt: (text) => conv('user', { message: { role: 'user', content: text } }),
    say: (text) => assistant([{ type: 'text', text }], 'end_turn'),
    call: (name, input) => {
      const id = newCallId()
      assistant([{ type: 'tool_use', id, name, input }], 'tool_use')
      return id
    },
    result: (toolUseId, content, structured, isError) => {
      const block: Line = { type: 'tool_result', tool_use_id: toolUseId, content }
      if (isError) block.is_error = true
      const extra: Line = { message: { role: 'user', content: [block] } }
      if (structured !== undefined) extra.toolUseResult = structured
      conv('user', extra)
    },
    launchAgent: (a) => {
      const prompt = `${a.description}. Report what you find.`
      const id = m.call('Agent', { description: a.description, prompt, subagent_type: a.type, run_in_background: true })
      m.result(
        id,
        [{ type: 'text', text: `Async agent launched successfully.\nagentId: ${a.id} (internal metadata, never quote)` }],
        { isAsync: true, status: 'async_launched', agentId: a.id, description: a.description, prompt, outputFile: join(s.srv.root, 'tmp', `${a.id}.output`) },
      )
      return id
    },
    notify: (text, opts = {}) => {
      const at = opts.at ?? s.clock.next()
      if (opts.queue ?? true) {
        appendLines(s.transcript, [{ type: 'queue-operation', operation: 'enqueue', timestamp: at, sessionId: s.id, content: text }])
      }
      if (opts.prompt ?? true) {
        conv('user', { origin: { kind: 'task-notification' }, promptSource: 'system', message: { role: 'user', content: text } }, at)
      }
    },
  }
  return m
}

// ---------------------------------------------------------------------------------------------------------------
// An agent: its meta file and its own file

export type Sub = {
  sess: Sess
  id: string
  description: string
  type: string
  dir: string
  file: string
  metaPath: string
  log: AgentLog
}

/** An agent of [s] (nothing written yet). [dir] defaults to the session's subagents folder; a workflow's are in its run's folder. */
export function subagent(s: Sess, o: { description: string; type?: string; dir?: string; id?: string }): Sub {
  const id = o.id ?? newAgentId()
  const dir = o.dir ?? s.subagents
  const a = {
    sess: s, id, description: o.description, type: o.type ?? 'general-purpose', dir,
    file: join(dir, `agent-${id}.jsonl`), metaPath: join(dir, `agent-${id}.meta.json`),
  } as Sub
  a.log = agentLog(a)
  return a
}

/** The agent's meta file: agentType and description from [a], plus [extra]. */
export function storeMeta(a: Sub, extra: Record<string, unknown> = {}): void {
  storeJson(a.metaPath, { agentType: a.type, description: a.description, ...extra })
}

export type TokenUse = { input_tokens: number; cache_creation_input_tokens: number; cache_read_input_tokens: number; output_tokens: number }

export type AgentLog = {
  prompt(text: string): void
  /** One line of a reply: one content block, logged under the reply's message id. */
  block(msgId: string, block: Line, o?: { usage?: TokenUse; stop?: string | null; top?: Line }): void
  say(text: string, o?: { usage?: TokenUse; stop?: string | null }): void
  bash(command: string, o?: { description?: string; background?: boolean; usage?: TokenUse }): string
  result(toolUseId: string, content: unknown, structured?: unknown): void
  /** A background command's call and its launch result; returns the call id and the command's id. */
  backgroundBash(command: string, description: string): { callId: string; shellId: string; outputFile: string }
  handback(message: string): string
  taskNotice(text: string): void
  hookDone(event: string): void
}

function agentLog(a: Sub): AgentLog {
  let parent: string | null = null
  const s = a.sess
  const put = (type: string, extra: Line) => {
    const uuid = randomUUID()
    appendLines(a.file, [{
      parentUuid: parent, isSidechain: true, userType: 'external', cwd: s.cwd, sessionId: s.id, version: CC_VERSION,
      agentId: a.id, type, uuid, timestamp: s.clock.next(), ...extra,
    }])
    parent = uuid
  }
  const log: AgentLog = {
    prompt: (text) => put('user', { message: { role: 'user', content: text } }),
    block: (msgId, block, o = {}) => {
      const message: Line = { id: msgId, type: 'message', role: 'assistant', model: AGENT_MODEL, content: [block], stop_reason: o.stop ?? null, stop_sequence: null }
      if (o.usage) message.usage = o.usage
      put('assistant', { ...(o.top ?? {}), message })
    },
    say: (text, o = {}) => log.block(newMsgId(), { type: 'text', text }, { usage: o.usage, stop: o.stop === undefined ? 'end_turn' : o.stop }),
    bash: (command, o = {}) => {
      const id = newCallId()
      const input: Line = { command, description: o.description ?? 'Run a command' }
      if (o.background) input.run_in_background = true
      log.block(newMsgId(), { type: 'tool_use', id, name: 'Bash', input }, { usage: o.usage, stop: 'tool_use' })
      return id
    },
    result: (toolUseId, content, structured) => {
      const extra: Line = { message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: toolUseId, content, is_error: false }] } }
      if (structured !== undefined) extra.toolUseResult = structured
      put('user', extra)
    },
    backgroundBash: (command, description) => {
      const callId = log.bash(command, { description, background: true })
      const shellId = newShellId()
      const outputFile = join(s.srv.root, 'tmp', s.id, 'tasks', `${shellId}.output`)
      log.result(
        callId,
        `Command running in background with ID: ${shellId}. Output is being written to: ${outputFile}`,
        { stdout: '', stderr: '', interrupted: false, isImage: false, noOutputExpected: false, backgroundTaskId: shellId },
      )
      return { callId, shellId, outputFile }
    },
    handback: (message) => {
      const id = newCallId()
      log.block(newMsgId(), { type: 'tool_use', id, name: 'SubagentHandback', input: { message } }, { stop: 'tool_use' })
      return id
    },
    taskNotice: (text) => put('user', { origin: { kind: 'task-notification' }, isMeta: true, message: { role: 'user', content: text } }),
    hookDone: (event) => put('attachment', { attachment: { type: 'hook_success', hookEvent: event, hookName: event } }),
  }
  return log
}

// ---------------------------------------------------------------------------------------------------------------
// Hooks

export function hookBody(s: Sess, event: string, fields: Record<string, unknown> = {}): Record<string, unknown> {
  return { session_id: s.id, transcript_path: s.transcript, cwd: s.cwd, permission_mode: 'default', hook_event_name: event, ...fields }
}

/** Calls the server's hook handler as Claude Code would, for every hook but PermissionRequest. */
export function hook(s: Sess, event: string, fields: Record<string, unknown> = {}): Promise<object> {
  return s.srv.hooks.onHookCall(hookBody(s, event, fields), {} as never, {} as never)
}

/** A hook from agent [a] (its agent_id and agent_type set). */
export function agentHook(a: Sub, event: string, fields: Record<string, unknown> = {}): Promise<object> {
  return hook(a.sess, event, { agent_id: a.id, agent_type: a.type, ...fields })
}

// ---------------------------------------------------------------------------------------------------------------
// A listening client

export type Subscriber = { got: any[]; stop(): void }

export function listen(hub: Hub): Subscriber {
  const got: any[] = []
  const stop = hub.joinClient({ send: (text: string) => void got.push(JSON.parse(text)) })
  return { got, stop }
}

/** Waits (up to [ms]) until [check] holds; returns whether it did. */
export async function eventually(check: () => boolean, ms = 1500): Promise<boolean> {
  const end = Date.now() + ms
  for (;;) {
    if (check()) return true
    if (Date.now() > end) return false
    await delay(25)
  }
}

/** Lets the server's once-a-second broadcasts go out, before checking that a message never came. */
export const settle = () => delay(1300)

export { delay }

// ---------------------------------------------------------------------------------------------------------------
// Board and record lookups

export function agentOn(s: Sess, agentId: string) {
  return s.srv.agents.listWorkers(s.id).workers.find((x) => x.ref === agentId)
}

export function workflowOn(s: Sess, runId: string) {
  return s.srv.agents.listWorkers(s.id).pipelines.find((x) => x.ref === runId)
}

/** A background command on the session's board (`processes`), by its task id or, failing that, its call id. */
export function processOn(s: Sess, shellId: string, callId?: string) {
  const all = s.srv.agents.listWorkers(s.id).processes
  return all.find((x) => x.ref === shellId) ?? (callId ? all.find((x) => x.callRef === callId) : undefined)
}

/** The session's count of running agents, as its record says. */
export function count(s: Sess): number {
  return s.srv.hub.getChat(s.id)!.busyWorkerCount
}

/** The main transcript's chat row for a tool call, if it is one. */
export function row(s: Sess, toolUseId: string) {
  const ev = s.srv.hub.getChat(s.id)?.parse?.byId.get(toolUseId)
  return ev && ev.kind === 'tool' ? ev : undefined
}

export function rawRow(s: Sess, id: string) {
  return s.srv.hub.getChat(s.id)?.parse?.byId.get(id)
}

/** The lines of daemon.log that hold every one of [parts]. */
export function logLines(srv: Server, ...parts: string[]): string[] {
  const path = join(srv.logs, 'daemon.log')
  if (!existsSync(path)) return []
  return readFileSync(path, 'utf8').split('\n').filter((l) => parts.every((p) => l.includes(p)))
}
