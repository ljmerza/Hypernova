import { Refusal } from './kit.ts'

/** The words this piece answers with, exactly as the specification gives them. */

export const W = {
  noSession: 'That session no longer exists.',
  unsupported: 'Codex sessions can’t do this.',
  needsAnswer: 'Claude is waiting for your answer above. Answer it first.',
  heldNoTerminal: 'This session isn’t running in a shared terminal.',
  liveNoTerminal: 'This session runs in a terminal Hypernova doesn’t hold.',
  switched: 'This conversation went on in another session. Write there.',
  bgDidntOpen: 'The background session didn’t open. Try again in a moment.',
  termShowsOther: 'The terminal shows another session. Try again in a moment.',
  termDidntAnswer: 'The terminal didn’t answer. Try again in a moment.',
  waiting: 'Claude is showing something in the terminal (a question or a menu). Open the terminal to answer it.',
  starting: 'The session is still starting. Try again in a moment.',
  notSeen: 'Your message is in the terminal’s input box but wasn’t sent. Open the terminal to check it.',
  notSent: 'Your message is in the terminal’s input box but wasn’t sent. Open the terminal to send it.',
  badAgent: 'Pick Claude or Codex.',
  noProject: 'Pick a project for the session.',
  badProject: 'That project folder doesn’t exist.',
  badCodexMode: 'Codex runs read-only or workspace-write.',
  bypassRoot: 'Claude Code won’t skip permissions as root. Run Hypernova as a normal user (see docs/LINUX.md), or pick another mode.',
  unknownEffort: 'Claude Code’s effort is low, medium, high, xhigh or max.',
  empty: 'Write something first.',
  unknownModel: 'Say which model: one from the list, or null for the default.',
  codexNoModel: 'Codex doesn’t offer that model here.',
  sameProvider: 'This session already runs on that provider.',
  moving: 'This session is moving to another provider right now. Try again in a moment.',
  stillWorking: 'Claude is still at work in this session. Try again once it stops.',
  termDidntClose: 'The session’s terminal didn’t close. Try again in a moment.',
  notAgents: 'A Codex session can’t be restarted here.',
  restarting: 'This session is restarting right now. Try again in a moment.',
  termOpen: 'It’s open in a terminal Hypernova doesn’t hold. Restart it there.',
  notOpenRestart: 'Nothing is running for this session: it loads its MCP servers with its next prompt.',
  notOpenEffort: 'Only an open session’s effort can be changed.',
  badMode: 'That isn’t a permission mode this can start in.',
  trustCodex: 'Only Claude Code asks whether to trust a folder.',
  trustConfirm: 'Trusting a folder lets its own settings, hooks and MCP servers run under your Claude Code. Confirm it first.',
  trustElsewhere: 'Only the session’s own folder can be trusted when it starts.',
  confirmRun: 'Starting this on its own in Bypass, with nobody watching, needs your confirmation. Confirm it first.',
  badAttachments: 'Attach up to 10 files.',
  tooLate: 'That message had already gone to Claude, so it wasn’t changed.',
  continueText: "I'm back. Please continue where you left off.",
} as const

export const folderGone = (machine: string, cwd: string) => `The folder it ran in is gone from the ${machine}: ${cwd}`
export const noProvider = (machine: string) => `That provider isn’t set up on this ${machine}.`
export const typingWords = (machine: string) => `There’s unsent text in this session’s terminal on the ${machine}. Send or clear it there first.`
export const attachmentGone = (machine: string) => `An attached file is no longer on the ${machine}. Attach it again.`
export const noPrompt = (codex: boolean) => `Write what you want ${codex ? 'Codex' : 'Claude'} to do.`
export const providerNoModel = (name: string) => `${name} doesn’t offer that model here.`
export const codexNoEffort = (name: string) => `${name} doesn’t offer that reasoning effort.`
export const confirmPaid = (name: string) => `This session runs on ${name}, which costs money. Confirm to switch its model.`
export const changeWaiting = (thing: string) => `Claude is showing something in the terminal (a question or a menu). Answer it first, then change the ${thing}.`
export const changeNeedsAnswer = (thing: string) => `Claude is waiting for your answer. Answer it first, then change the ${thing}.`
export const notHeldTerminal = (cmd: string, machine: string) => `This session runs in a terminal Hypernova doesn’t hold. Type ${cmd} there on the ${machine}.`
export const methodWords: Record<string, string> = {
  model: 'Change the model with POST.',
  effort: 'Change the effort with POST.',
  provider: 'Switch providers with POST.',
}

export function refuse(status: number, code: string, message: string, extra?: Record<string, unknown>): Refusal {
  return new Refusal(status, code, message, extra)
}

/** Anything thrown with a numeric `status` and a string `code`. */
export function isRefusal(e: unknown): e is { status: number; code: string; message?: string } {
  return typeof e === 'object' && e !== null && typeof (e as { status?: unknown }).status === 'number' && typeof (e as { code?: unknown }).code === 'string'
}

/** Warning parts joined by single spaces, each ending in a full stop unless it already ends in . ! ? or …. */
export function joinWarning(parts: readonly unknown[]): string {
  const out: string[] = []
  for (const p of parts) {
    if (typeof p !== 'string') continue
    const t = p.trim()
    if (t === '') continue
    out.push(/[.!?…]$/.test(t) ? t : t + '.')
  }
  return out.join(' ')
}
