// Getting a continuation typed into a session or sent to it (Part D).
import type { DeliveryOutcome, SessionFacts, TypeOutcome } from './contract.ts'

export type DeliveryPorts = {
  terminalOf(sessionId: string): string | null
  claudeAgentsOn(): boolean
  agentJobOf(sessionId: string): string | null
  attachDrifted(terminalId: string, sessionId: string): boolean
  attachAgentsTerminal(sessionId: string, cwd: string, job: string): Promise<string | null>
  typeInto(terminalId: string, text: string): Promise<TypeOutcome>
  isSdkSession(sessionId: string): boolean
  sendToSdk(sessionId: string, text: string): void
  sharedTerminalsAvailable(): Promise<boolean>
  startNewTerminal(options: { cwd: string; providerId: string; prompt: string; resume: string }): void
}

const LATER_REASONS = new Set(['no_input', 'not_started', 'unreachable'])

export function makeDelivery(ports: DeliveryPorts): (session: SessionFacts, text: string) => Promise<DeliveryOutcome> {
  return async (s, text) => {
    const ended = s.state === 'ended'
    let term: string | null = s.term?.id || ports.terminalOf(s.id) || null

    if (ports.claudeAgentsOn() && !ended && (!term || ports.attachDrifted(term, s.id))) {
      const job = ports.agentJobOf(s.id)
      if (job) {
        const attached = await ports.attachAgentsTerminal(s.id, s.cwd, job)
        if (attached === null) return 'later'
        term = attached
      }
    }

    if (term && !ended) {
      const out = await ports.typeInto(term, text)
      if (out.ok) return 'sent'
      if (out.reason === 'busy_input') return 'owner_text'
      if (out.reason !== undefined && LATER_REASONS.has(out.reason)) return 'later'
      return 'nowhere'
    }

    if (ports.isSdkSession(s.id)) {
      ports.sendToSdk(s.id, text)
      return 'sent'
    }

    if (ended && (await ports.sharedTerminalsAvailable())) {
      ports.startNewTerminal({ cwd: s.cwd, providerId: s.providerId, prompt: text, resume: s.id })
      return 'sent'
    }

    return 'nowhere'
  }
}
