// A stand-in HookHost that records every call in order.

import type { ApprovalAnswer, Ask, HookHost, SessionInfo, ToolCallState } from '../../src/hooks/contract.ts'
import type { ErrorReading } from '../../src/blockers/types.ts'

export type Recorded = [string, ...unknown[]]

export type FakeHookHost = {
  host: HookHost
  calls: Recorded[]
  logs: unknown[][]
  traces: unknown[]
  sessions: Map<string, SessionInfo & Record<string, unknown>>
  asks: { ask: Ask; toolUseId: string | null; signal: AbortSignal }[]
  names(): string[]
  callsOf(name: string): Recorded[]
  opts: HostOptions
  /** Every ignoredSession question, as [id, hook] (kept apart from `calls` so names() is unchanged). */
  ignoredAsked: unknown[][]
}

export type HostOptions = {
  ignored?: Set<string>
  restarting?: boolean
  toolRunning?: boolean
  paired?: boolean
  answer?: (ask: Ask, signal: AbortSignal) => Promise<ApprovalAnswer> | ApprovalAnswer
  attachment?: boolean
  attachmentInput?: Record<string, unknown> | null
  launchTool?: string
  whyAsked?: (id: string, tool: string, input: Record<string, unknown>, s: unknown) => unknown
  alwaysUpdates?: unknown[]
  sessionUpdates?: unknown[]
  builtIn?: boolean
  handBack?: () => unknown
  rules?: string[]
  scope?: unknown
}

export function fakeHookHost(opts: HostOptions = {}): FakeHookHost {
  const calls: Recorded[] = []
  const logs: unknown[][] = []
  const traces: unknown[] = []
  const sessions = new Map<string, SessionInfo & Record<string, unknown>>()
  const asks: FakeHookHost['asks'] = []
  const ignoredAsked: unknown[][] = []
  const rec = (name: string, ...args: unknown[]) => { calls.push([name, ...args]) }

  const host: HookHost = {
    log: (...parts) => { logs.push(parts) },
    trace: (fields) => { traces.push(fields); rec('trace', fields) },
    ignoredSession: (...args: unknown[]) => {
      ignoredAsked.push(args)
      return opts.ignored?.has(args[0] as string) ?? false
    },
    findSession: (id) => sessions.get(id) ?? null,
    changeSession: (id, fields) => {
      rec('changeSession', id, fields)
      const s = sessions.get(id) ?? { state: 'idle', cwd: '', transcriptPath: null, permissionMode: null, providerId: 'claude' }
      sessions.set(id, { ...s, ...fields })
    },
    loadSession: (id) => rec('loadSession', id),
    readFinalLines: (id) => rec('readFinalLines', id),
    setSessionState: (id, state, words) => {
      rec('setSessionState', id, state, words)
      const s = sessions.get(id)
      if (s) s.state = state
    },
    restartingNow: (id) => { rec('restartingNow', id); return opts.restarting ?? false },
    blockAndKeep: (id: string, reading: ErrorReading, at: number) => rec('blockAndKeep', id, reading, at),
    mainBusy: (id) => rec('mainBusy', id),
    mainEndedTurn: (id) => rec('mainEndedTurn', id),
    mainGone: (id) => rec('mainGone', id),
    endBackground: (id) => rec('endBackground', id),
    turnEnded: (id, bg) => rec('turnEnded', id, bg),
    clearedNote: (id) => rec('clearedNote', id),
    turnInterrupted: (id, source) => rec('turnInterrupted', id, source),
    startToolRow: (id, toolUseId, tool, input): ToolCallState => {
      rec('startToolRow', id, toolUseId, tool, input)
      return { summary: `summary of ${tool}` }
    },
    toolIsRunning: (id) => { rec('toolIsRunning', id); return opts.toolRunning ?? false },
    finishToolRow: (id, toolUseId, failed, errorText, response) => rec('finishToolRow', id, toolUseId, failed, errorText, response),
    resolveAsksForTool: (toolUseId) => rec('resolveAsksForTool', toolUseId),
    toolWords: (tool, input) => {
      rec('toolWords', tool, input)
      const c = input.command
      return typeof c === 'string' ? c.slice(0, 40) : `words for ${tool}`
    },
    isLaunchTool: (name) => name === (opts.launchTool ?? 'Task'),
    launched: (id, toolUseId, response) => rec('launched', id, toolUseId, response),
    isAttachmentRead: (tool, input) => { rec('isAttachmentRead', tool, input); return opts.attachment ?? false },
    attachmentInput: (id, input) => {
      rec('attachmentInput', id, input)
      return opts.attachmentInput === undefined ? null : opts.attachmentInput
    },
    agentActivity: (id, agentId, agentType, tool, summary) => rec('agentActivity', id, agentId, agentType, tool, summary),
    agentToolDone: (id, agentId) => rec('agentToolDone', id, agentId),
    agentEnded: (id, agentId, last, bg) => rec('agentEnded', id, agentId, last, bg),
    agentName: (id, agentId) => `Agent ${agentId}`,
    settleHandedBack: (id, match) => rec('settleHandedBack', id, match),
    settleAsks: (id, mainAgentOnly) => rec('settleAsks', id, mainAgentOnly),
    forgetAllowedTools: (id) => rec('forgetAllowedTools', id),
    noteRefused: (id, r) => rec('noteRefused', id, r),
    anyPairedDevice: () => opts.paired ?? true,
    askClients: async (ask, toolUseId, signal) => {
      asks.push({ ask, toolUseId, signal })
      rec('askClients', ask, toolUseId)
      if (!opts.answer) return { decision: 'timeout' }
      return opts.answer(ask, signal)
    },
    handBackWatch: (id) => {
      rec('handBackWatch', id)
      return opts.handBack?.() as void
    },
    rulesInSuggestions: (s) => { rec('rulesInSuggestions', s); return opts.rules ?? ['Bash(npm test:*)'] },
    scopeOfSuggestions: (s) => { rec('scopeOfSuggestions', s); return opts.scope ?? 'localSettings' },
    alwaysPermissionUpdates: (s, choice) => {
      rec('alwaysPermissionUpdates', s, choice)
      return opts.alwaysUpdates ?? [{ type: 'addRules', rules: [{ toolName: 'Bash' }], behavior: 'allow', destination: 'localSettings' }]
    },
    sessionUpdates: (tool) => {
      rec('sessionUpdates', tool)
      return opts.sessionUpdates ?? [{ type: 'addRules', rules: [{ toolName: tool }], behavior: 'allow', destination: 'session' }]
    },
    whyAsked: (id, tool, input, s) => {
      rec('whyAsked', id, tool, input, s)
      return opts.whyAsked ? opts.whyAsked(id, tool, input, s) : { rule: 'none' }
    },
    isBuiltInProvider: (providerId) => providerId === 'claude' && (opts.builtIn ?? true),
  }

  return {
    host, calls, logs, traces, sessions, asks, opts, ignoredAsked,
    names: () => calls.map((c) => c[0]).filter((n) => n !== 'trace'),
    callsOf: (name) => calls.filter((c) => c[0] === name),
  }
}

/** A known session with an id, so events past the session checks run. */
export function withSession(f: FakeHookHost, id = 's1', extra: Partial<SessionInfo> = {}): void {
  f.sessions.set(id, { state: 'idle', cwd: '/work/start', transcriptPath: '/t/s1.jsonl', permissionMode: 'default', providerId: 'claude', ...extra })
}

export const noDrop = (_f: () => void): void => {}
