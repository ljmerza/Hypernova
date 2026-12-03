// Asking the person before a tool runs: the SDK's canUseTool callback.
// An allow comes only from the person's answer (or an attachment read of the server's own files).

import type { Ruling, Ask, AskOptions, Managed, PermissionResult, RunnerHost } from './contract.ts'

const DENIED = 'The user denied this from Hypernova.'
/** Decisions that mean "yes" from the person. Anything else is never an allow. */
const YES = new Set(['allow', 'always', 'session'])

function nonEmptyString(v: unknown): v is string {
  return typeof v === 'string' && v.length > 0
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

export function makeCanUseTool(
  host: RunnerHost,
  id: string,
  m: Managed,
  setMode: (id: string, mode: string) => Promise<unknown>,
): (name: string, input: Record<string, unknown>, opts: AskOptions) => Promise<PermissionResult> {
  return async function canUseTool(name, input, opts) {
    const o: AskOptions = isRecord(opts) ? opts : {}
    const inp: Record<string, unknown> = isRecord(input) ? input : {}

    if (host.readsAttachment(name, inp)) {
      return { behavior: 'allow', updatedInput: host.attachmentReadInput(id, inp) ?? inp }
    }

    const kind: Ask['kind'] = name === 'AskUserQuestion' ? 'question' : name === 'ExitPlanMode' ? 'plan' : 'tool'
    const agentId = nonEmptyString(o.agentID) ? o.agentID : null

    let why: unknown = null
    if (kind === 'tool') {
      try {
        why = host.whyFromSdk(o) ?? host.whyFromSuggestions(o.suggestions) ?? null
        if (why == null) {
          const mode = host.getSession(id)?.permissionMode ?? m.permissionMode ?? null
          const allow = [...new Set([...host.sessionAllowedTools(id), ...host.sessionAlwaysRules(id)])]
          why = host.whyFromRules(name, inp, mode, m.cwd, host.rulesInEffect(m.cwd, { allow })) ?? null
        }
      } catch (err) {
        host.log('[sdk]', id.slice(0, 8), 'could not tell why Claude Code asked:', err)
        why = null
      }
    }

    const ask: Ask = {
      sessionId: id,
      kind,
      toolName: name,
      summary: kind === 'tool' ? `${name}: ${host.toolSummary(name, inp)}` : host.toolSummary(name, inp),
      input: inp,
      reason: o.title ?? o.decisionReason ?? null,
      canAlways: Array.isArray(o.suggestions) && o.suggestions.length > 0,
      alwaysRules: host.suggestedRules(o.suggestions),
      alwaysScope: host.suggestedScope(o.suggestions),
      why,
      questions: kind === 'question' ? ((inp.questions as unknown[] | undefined) ?? null) : null,
      plan: kind === 'plan' ? String(inp.plan ?? '') : null,
      agentId,
      agentLabel: agentId ? host.agentLabel(id, agentId) : null,
    }

    const answer: unknown = await host.requestApproval(ask, o.toolUseID ?? null, o.signal, 'never')
    return decide(host, id, kind, name, inp, o, answer, setMode)
  }
}

function decide(
  host: RunnerHost,
  id: string,
  kind: Ask['kind'],
  name: string,
  input: Record<string, unknown>,
  o: AskOptions,
  raw: unknown,
  setMode: (id: string, mode: string) => Promise<unknown>,
): PermissionResult {
  const a: Partial<Ruling> = isRecord(raw) ? (raw as Partial<Ruling>) : {}
  const decision = typeof a.decision === 'string' ? a.decision : null
  const message = nonEmptyString(a.message) ? a.message : null

  if (decision === 'timeout') return { behavior: 'deny', message: host.awayMessage }
  if (decision === 'terminal') return { behavior: 'deny', message: 'Cancelled.' }

  if (kind === 'question') {
    if (decision !== null && YES.has(decision) && isRecord(a.answers)) {
      return { behavior: 'allow', updatedInput: { ...input, answers: a.answers } }
    }
    return { behavior: 'deny', message: message ?? 'The user chose not to answer.' }
  }

  if (kind === 'plan') {
    if (decision !== null && YES.has(decision)) {
      setMode(id, 'default').catch((err) => host.log('[sdk]', id.slice(0, 8), 'could not leave plan mode:', err))
      return { behavior: 'allow', updatedInput: input }
    }
    if (decision === 'deny') {
      return {
        behavior: 'deny',
        message: message ? `The user wants to keep planning: ${message}` : 'The user wants to keep planning. Ask what to change.',
      }
    }
    return { behavior: 'deny', message: DENIED }
  }

  if (decision === 'deny') return { behavior: 'deny', message: message ?? DENIED }
  if (decision === 'always') {
    return { behavior: 'allow', updatedInput: input, updatedPermissions: host.alwaysUpdates(o.suggestions, a.always) }
  }
  if (decision === 'session') {
    return { behavior: 'allow', updatedInput: input, updatedPermissions: host.sessionRule(name) }
  }
  if (decision === 'allow') return { behavior: 'allow', updatedInput: input }
  return { behavior: 'deny', message: DENIED }
}
