// Claude Code's hook events: each one updates the server's records, and a PermissionRequest is
// answered with what a person decided on a paired client.
//
// The rules this file keeps (see NOTES.md, "Security"):
// - The only source of an allow is an answer from host.askClients, and only for the exact decision
//   values below. Anything else (unknown value, missing answer, nobody there, timeout, terminal,
//   hang-up, malformed event) is `{}`: no opinion, so Claude Code's own dialog decides.
// - The ask carries the tool's whole input, never shortened; a tool's allow never rewrites it.
// - An Always never carries a permission mode other than the safe ones.
// - Tool input, prompts, and error texts never go to log or trace.

import type { ApprovalAnswer, ApprovalKind, Ask, HookEvents, HookHost } from './contract.ts'
import { readApiError } from '../blockers/api-error.ts'
import { errorWord } from './safe-log.ts'

const PAIRING_LIMIT = 500

/** The modes an Always may carry in a setMode entry. Everything else is refused. */
const SAFE_MODES: ReadonlySet<string> = new Set(['plan', 'default', 'manual', 'dontAsk', 'acceptEdits', 'auto'])

type HookBody = Record<string, unknown>

function nonEmpty(v: unknown): string | null {
  return typeof v === 'string' && v !== '' ? v : null
}

function asObject(v: unknown): Record<string, unknown> | null {
  return typeof v === 'object' && v !== null && !Array.isArray(v) ? (v as Record<string, unknown>) : null
}

function pairingKey(sessionId: string, toolName: unknown, toolInput: unknown): string {
  let json: string
  try {
    json = String(JSON.stringify(toolInput))
  } catch {
    json = ''
  }
  return `${sessionId}|${typeof toolName === 'string' ? toolName : String(toolName)}|${json}`
}

/**
 * Removes every setMode entry whose mode isn't one of the safe ones (bypassPermissions, delegate,
 * unknown words, non-strings), whatever its destination. Other entries pass as given.
 */
export function withoutUnsafeModes(updates: unknown): { kept: unknown[]; removed: boolean } {
  const list = Array.isArray(updates) ? updates : []
  const kept: unknown[] = []
  let removed = false
  for (const entry of list) {
    const o = asObject(entry)
    if (o && o.type === 'setMode' && !(typeof o.mode === 'string' && SAFE_MODES.has(o.mode))) {
      removed = true
      continue
    }
    kept.push(entry)
  }
  return { kept, removed }
}

export function openHookEvents(host: HookHost): HookEvents {
  // (session id, tool name, tool input) -> the last tool_use_id seen for it in a PreToolUse.
  const pairing = new Map<string, string>()

  function remember(key: string, toolUseId: string): void {
    pairing.delete(key)
    pairing.set(key, toolUseId)
    while (pairing.size > PAIRING_LIMIT) {
      const oldest = pairing.keys().next().value
      if (oldest === undefined) break
      pairing.delete(oldest)
    }
  }

  function safeUpdates(updates: unknown): unknown[] {
    const { kept, removed } = withoutUnsafeModes(updates)
    if (removed) host.log('hooks: an Always kept a mode out')
    return kept
  }

  async function permissionRequest(id: string, ev: HookBody, dropped: (f: () => void) => void): Promise<object> {
    const tool = nonEmpty(ev.tool_name)
    if (tool === null) return {}
    const input = asObject(ev.tool_input) ?? {}
    if (!host.anyPairedDevice()) return {}

    const kind: ApprovalKind = tool === 'AskUserQuestion' ? 'question' : tool === 'ExitPlanMode' ? 'plan' : 'tool'
    const suggestions = ev.permission_suggestions
    let why: unknown = null
    if (kind === 'tool') {
      try {
        why = host.whyAsked(id, tool, input, suggestions)
      } catch (e) {
        host.log('why it asked: unavailable', errorWord(e))
        why = null
      }
    }
    const agentId = nonEmpty(ev.agent_id)
    const words = host.toolWords(tool, input)
    const ask: Ask = {
      sessionId: id,
      kind,
      toolName: tool,
      summary: kind === 'tool' ? `${tool}: ${words}` : words,
      input, // the whole input, exactly as it will run
      reason: null,
      canAlways: Array.isArray(suggestions) && suggestions.length > 0,
      alwaysRules: host.rulesInSuggestions(suggestions),
      alwaysScope: host.scopeOfSuggestions(suggestions),
      why: why ?? null,
      questions: kind === 'question' ? input.questions ?? null : null,
      plan: kind === 'plan' ? String(input.plan ?? '') : null,
      agentId,
      agentLabel: agentId !== null ? host.agentName(id, agentId) : null,
    }
    const toolUseId = pairing.get(pairingKey(id, ev.tool_name, ev.tool_input)) ?? null

    const controller = new AbortController()
    dropped(() => controller.abort())
    // A rejection here rejects handle: the route fails and Claude Code's own dialog follows.
    const answer: ApprovalAnswer | null | undefined = await host.askClients(ask, toolUseId, controller.signal)
    return replyFor(id, tool, kind, input, suggestions, answer)
  }

  function replyFor(
    id: string, tool: string, kind: ApprovalKind, input: Record<string, unknown>, suggestions: unknown,
    answer: ApprovalAnswer | null | undefined,
  ): object {
    const a = asObject(answer)
    if (!a) return {}
    const decide = (decision: Record<string, unknown>) =>
      ({ hookSpecificOutput: { hookEventName: 'PermissionRequest', decision } })
    switch (a.decision) {
      case 'terminal':
        return {}
      case 'timeout': {
        // Nobody answered in time: no decision, Claude Code's dialog asks. Never a yes, never a no.
        try {
          const r = host.handBackWatch(id) as unknown
          if (r && typeof (r as Promise<unknown>).then === 'function') (r as Promise<unknown>).then(undefined, () => {})
        } catch {
          // ignored: the watch is a nicety
        }
        return {}
      }
      case 'deny': {
        const fallback = kind === 'plan'
          ? 'The user wants to keep planning. Ask what to change.'
          : 'The user denied this from Hypernova.'
        const message = typeof a.message === 'string' && a.message !== '' ? a.message : fallback
        return decide({ behavior: 'deny', message })
      }
      case 'always':
        return decide({ behavior: 'allow', updatedPermissions: safeUpdates(host.alwaysPermissionUpdates(suggestions, a.always)) })
      case 'session':
        return decide({ behavior: 'allow', updatedPermissions: safeUpdates(host.sessionUpdates(tool)) })
      case 'allow':
        if (kind === 'question' && a.answers) return decide({ behavior: 'allow', updatedInput: { ...input, answers: a.answers } })
        if (kind === 'plan') return decide({ behavior: 'allow', updatedInput: input })
        return decide({ behavior: 'allow' })
      default:
        return {} // no default allows
    }
  }

  async function handle(event: unknown, dropped: (f: () => void) => void): Promise<object> {
    const ev: HookBody = asObject(event) ?? {}
    const sessionField = ev.session_id
    host.trace({ hook: ev.hook_event_name, session: typeof sessionField === 'string' ? sessionField : undefined, tool: ev.tool_name })

    const id = nonEmpty(sessionField)
    if (id === null) return {}
    if (host.ignoredSession(id, ev.hook_event_name)) return {}

    const known = host.findSession(id)
    if (!known) {
      if (typeof ev.cwd !== 'string') return {}
      // The session keeps the folder it started in: cwd is written here, once.
      const fields: Record<string, unknown> = { cwd: ev.cwd, origin: 'terminal' }
      if (typeof ev.transcript_path === 'string') fields.transcriptPath = ev.transcript_path
      host.changeSession(id, fields)
    } else if (typeof ev.transcript_path === 'string' && ev.transcript_path !== known.transcriptPath) {
      host.changeSession(id, { transcriptPath: ev.transcript_path })
    }
    host.loadSession(id)

    // Only recorded on the session: what its terminal says it runs in. Never a default anywhere.
    if (typeof ev.permission_mode === 'string' && ev.permission_mode !== host.findSession(id)?.permissionMode) {
      host.changeSession(id, { permissionMode: ev.permission_mode })
    }

    const agentId = nonEmpty(ev.agent_id)
    const toolName = typeof ev.tool_name === 'string' ? ev.tool_name : null
    const toolInput = asObject(ev.tool_input) ?? {}
    const toolUseId = nonEmpty(ev.tool_use_id)

    switch (ev.hook_event_name) {
      case 'Interrupt':
        // Only the main agent's turn goes on the chat's line; reason, via and prompt_id go nowhere.
        if (agentId === null) host.turnInterrupted(id, nonEmpty(ev.source))
        return {}

      case 'SessionStart':
        host.setSessionState(id, 'idle')
        return {}

      case 'SessionEnd': {
        if (host.restartingNow(id)) return {}
        host.forgetAllowedTools(id)
        host.settleAsks(id)
        host.readFinalLines(id)
        host.setSessionState(id, 'ended')
        host.mainGone(id)
        if (ev.reason !== 'clear' && ev.reason !== 'resume') host.endBackground(id)
        if (ev.reason === 'clear') host.clearedNote(id)
        return {}
      }

      case 'UserPromptSubmit': {
        host.changeSession(id, { stoppedForAway: false })
        host.mainBusy(id)
        // A prompt typed during work is queued: the running tool and its ask carry on.
        if (host.findSession(id)?.state === 'working' && host.toolIsRunning(id)) return {}
        host.settleAsks(id, true)
        host.setSessionState(id, 'working', 'Thinking')
        return {}
      }

      case 'PreToolUse': {
        if (agentId !== null) {
          host.agentActivity(id, agentId, ev.agent_type, toolName ?? 'Tool', host.toolWords(toolName ?? '', toolInput))
        }
        if (host.isAttachmentRead(ev.tool_name, ev.tool_input)) {
          // The one allow a PreToolUse gives: a Read of a file the person attached.
          if (toolUseId !== null && !ev.agent_id) host.startToolRow(id, toolUseId, toolName ?? '', toolInput)
          const updated = host.attachmentInput(id, ev.tool_input)
          const out: Record<string, unknown> = {
            hookEventName: 'PreToolUse',
            permissionDecision: 'allow',
            permissionDecisionReason: 'A file you attached in Hypernova',
          }
          if (updated !== null && updated !== undefined) out.updatedInput = updated
          return { hookSpecificOutput: out }
        }
        if (ev.agent_id) return {}
        host.mainBusy(id)
        if (toolUseId !== null) {
          remember(pairingKey(id, ev.tool_name, ev.tool_input), toolUseId)
          const state = host.startToolRow(id, toolUseId, toolName ?? '', toolInput)
          host.setSessionState(id, 'working', `${toolName ?? ''}: ${state?.summary ?? ''}`)
        }
        return {}
      }

      case 'PostToolUse':
      case 'PostToolUseFailure': {
        if (agentId !== null) host.agentToolDone(id, agentId)
        if (toolUseId !== null && !ev.agent_id) {
          host.resolveAsksForTool(toolUseId)
          if (host.isLaunchTool(toolName ?? '')) host.launched(id, toolUseId, ev.tool_response)
          const failed = ev.hook_event_name === 'PostToolUseFailure'
          host.finishToolRow(id, toolUseId, failed, failed ? String(ev.error ?? 'Failed') : '', ev.tool_response)
        }
        return {}
      }

      case 'Stop': {
        if (agentId !== null) return {}
        host.mainEndedTurn(id)
        host.turnEnded(id, ev.background_tasks)
        host.settleAsks(id, true)
        const last = nonEmpty(ev.last_assistant_message)
        if (last !== null) host.changeSession(id, { lastText: last.length > 200 ? last.slice(0, 199) + '…' : last })
        host.setSessionState(id, 'idle')
        return {}
      }

      case 'SubagentStop':
        if (agentId !== null) {
          host.agentEnded(id, agentId, ev.last_assistant_message, ev.background_tasks)
          host.settleHandedBack(id, (a) => a.agentId === agentId)
        }
        return {}

      case 'StopFailure': {
        if (agentId !== null) return {}
        host.mainEndedTurn(id)
        host.settleAsks(id, true)
        // last_assistant_message is Claude Code's error here, not Claude's words: lastText stays.
        const details = typeof ev.error_details === 'string' ? ev.error_details : ''
        const text = nonEmpty(ev.last_assistant_message) ?? details
        const at = Date.now()
        const session = host.findSession(id)
        const builtIn = host.isBuiltInProvider(session?.providerId ?? '')
        host.blockAndKeep(id, readApiError({ error: ev.error, text, builtIn, at }), at)
        host.setSessionState(id, 'idle')
        return {}
      }

      case 'Notification':
        if (ev.notification_type === 'idle_prompt') host.setSessionState(id, 'idle')
        return {}

      case 'PermissionDenied':
        host.noteRefused(id, {
          tool: toolName ?? '',
          input: ev.tool_input || {},
          reason: 'auto_mode',
          why: typeof ev.reason === 'string' ? ev.reason : null,
          toolUseId: typeof ev.tool_use_id === 'string' ? ev.tool_use_id : null,
        })
        return {}

      case 'PermissionRequest':
        return permissionRequest(id, ev, dropped)

      default:
        return {}
    }
  }

  return { handle }
}
