// Pure translation of Codex's server requests into approval cards, and of answers back.
import type { WireMessage } from './appserver.ts'
import type { AskHelpers, Card, OwnerAnswer } from './contract.ts'

const PERMISSIONS = 'item/permissions/requestApproval'
const QUESTIONS = 'item/tool/requestUserInput'

export function cardOf(m: WireMessage, sessionId: string, changedPathsOf: (itemId: string) => string[], h: AskHelpers): Card | null {
  const p = m.params ?? {}
  const base = { sessionId, canAlways: false as const, questions: null, plan: null, reason: typeof p.reason === 'string' ? p.reason : null }
  switch (m.method) {
    case 'item/commandExecution/requestApproval': {
      const actions: any[] | null = Array.isArray(p.commandActions) ? p.commandActions : null
      const short = actions && actions.length === 1
        ? h.maskSecrets(String(actions[0]?.command ?? ''))
        : h.maskSecrets(String(p.command ?? ''))
      const command = p.command !== undefined && p.command !== null ? h.maskSecrets(String(p.command)) : short
      return {
        ...base, kind: 'tool', toolName: 'Bash',
        summary: 'Bash: ' + h.toolLine('Bash', { command: short }),
        input: { command, ...(p.cwd ? { cwd: p.cwd } : {}) },
      }
    }
    case 'item/fileChange/requestApproval': {
      const paths = changedPathsOf(String(p.itemId ?? ''))
      const first = paths[0] ?? p.grantRoot ?? ''
      return {
        ...base, kind: 'tool', toolName: 'Edit',
        summary: 'Edit: ' + h.toolLine('Edit', { file_path: first }) + (paths.length > 1 ? ` and ${paths.length - 1} more` : ''),
        input: { file_path: first, ...(paths.length > 1 ? { files: paths } : {}) },
      }
    }
    case PERMISSIONS: {
      const wanted: string[] = []
      if (p.permissions?.network) wanted.push('the network')
      if (p.permissions?.fileSystem) wanted.push('more folders')
      const words = wanted.length ? wanted.join(' and ') : 'more access'
      return {
        ...base, kind: 'tool', toolName: 'Permissions',
        summary: `More access: ${words}, for this turn`,
        input: { permissions: p.permissions ?? {} },
      }
    }
    case QUESTIONS: {
      const qs: any[] = Array.isArray(p.questions) ? p.questions : []
      if (qs.length === 0 || qs.some((q) => q?.isSecret)) return null
      const questions = qs.map((q) => ({
        question: String(q?.question ?? ''),
        header: String(q?.header ?? ''),
        options: (Array.isArray(q?.options) ? q.options : []).map((o: any) => ({ label: String(o?.label ?? ''), description: String(o?.description ?? '') })),
        multiSelect: false,
      }))
      return { ...base, questions, kind: 'question', toolName: 'AskUserQuestion', summary: 'A question for you', input: { questions } }
    }
    default:
      return null
  }
}

export function replyTo(m: WireMessage, answer: OwnerAnswer): unknown {
  const p = m.params ?? {}
  const yes = answer.decision === 'allow' || answer.decision === 'always' || answer.decision === 'session'
  if (m.method === PERMISSIONS) {
    const granted: Record<string, unknown> = {}
    if (yes && p.permissions && typeof p.permissions === 'object') {
      for (const [k, v] of Object.entries(p.permissions)) if (v !== null && v !== undefined) granted[k] = v
    }
    return { permissions: granted, scope: 'turn' }
  }
  if (m.method === QUESTIONS) {
    const answers: Record<string, { answers: string[] }> = {}
    for (const q of Array.isArray(p.questions) ? p.questions : []) {
      const given = yes && answer.answers
        ? [answer.answers[q?.question] ?? answer.answers[q?.id] ?? ''].filter((s) => s !== '')
        : []
      answers[q?.id] = { answers: given }
    }
    return { answers }
  }
  return { decision: yes ? 'accept' : answer.decision === 'timeout' ? 'cancel' : 'decline' }
}
