// The fixed words and small helpers of the session routes. Phones read these answers, so every word is exact.
import { Refusal } from './kit.ts'

export const W = {
  noSession: 'That session no longer exists.',
  unsupported: 'Codex sessions can’t do this.',
  noTerminal: 'This session isn’t running in a shared terminal.',
  terminalBusy: 'The terminal didn’t answer. Try again in a moment.',
  unauthorized: 'Only a paired phone can read these.',
  notClaude: 'Codex keeps its MCP servers elsewhere.',
  badAgent: 'That isn’t an agent of this session.',
  method: 'That isn’t how this is asked for.',
  noMessage: 'Say which message to go back to.',
  terminalSession: (machine: string) => `This session runs in a terminal on your ${machine}. Press Esc there to stop it.`,
  noAgent: (machine: string) => `That agent’s transcript isn’t on the ${machine}.`,
  badStep: 'move is -1 or 1; step is a tab’s number from 0.',
  menuGone: 'That menu isn’t in the terminal any more.',
  menuMoved: 'The terminal didn’t take that answer. Open it to check.',
  badCodexMode: 'Codex runs read-only or workspace-write.',
  badMode: 'That isn’t a permission mode.',
  jobUnopened: 'The background session didn’t open. Try again in a moment.',
  drifted: 'The terminal shows another session. Try again in a moment.',
  noBypass: 'This session wasn’t started with “bypass permissions”, so it can’t switch to it.',
  waitingMode: 'Claude is showing something in the terminal. Answer it first, then change the mode.',
  modeUnavailable: 'This session can’t switch to that mode.',
  terminalMode: 'Change the mode in the terminal: Shift+Tab cycles through them.',
  badName: 'Give it a name.',
  renameNoTerminal: 'Only a session in a terminal can be renamed.',
  notOpen: 'Only an open session can be renamed.',
  atWork: 'It’s still at work. Remove it once it has finished.',
  terminalOpen: 'Its terminal didn’t close. Try again, or close it on the server.',
  notAgents: 'Only a session in claude agents can be stopped or restarted here.',
  agentsRefused: 'claude agents didn’t do it.',
  noAgentsHere: 'Sessions don’t run in claude agents on this computer.',
  badSwitchAgent: 'Switch to claude or codex.',
  badContext: 'Carry over the latest messages, the whole conversation or nothing.',
  badOn: 'Say on: true or false.',
  noBlocked: 'That call isn’t blocked any more.',
  badDecision: 'Answer with grant, refuse, remember or chat.',
  resolved: 'This was already answered.',
  badIds: 'Name the asks to allow.',
  otherSession: 'Only this session’s commands can be allowed together.',
  empty: 'Write something first.',
  noHeld: 'That message isn’t held any more: it was sent or removed.',
  sending: 'That message is being sent right now.',
  noQueued: 'That message isn’t queued any more: Claude has it.',
  typing: (machine: string) => `There’s unsent text in this session’s terminal on the ${machine}. Send or clear it there first.`,
  waitingQueue: 'Claude is showing something in the terminal (a question or a menu). Answer it first.',
  queueUnreadable: 'Claude Code’s queue holds a message whose words it didn’t log, so it can’t be taken apart here. Open the terminal to change it.',
  unknown: 'Unknown endpoint.',
  badSession: 'Name the session it’s for.',
  badPaused: 'Say paused: true or false.',
} as const

/**
 * The scheduled-message store's refusals by the store's own code (it keeps its names): status, the wire's code
 * and words.
 */
export const STORE_WORDS: Record<string, [number, string, string]> = {
  bad_target: [400, 'destination_wrong', 'Name the session it’s for, or a folder to start one in.'],
  bad_text: [400, 'words_wrong', 'Write the message: 1 to 100,000 characters.'],
  bad_when: [400, 'bad_when', 'That isn’t a time or condition it can wait for.'],
  in_the_past: [400, 'in_the_past', 'That time has already passed.'],
  too_many: [409, 'over_count', 'Too many messages are waiting already. Cancel some first.'],
  in_flight: [409, 'in_flight', 'That message is being sent right now.'],
  not_found: [404, 'nothing_there', 'That message isn’t waiting any more.'],
}

export const refuse = (status: number, code: string, message: string, extra?: Record<string, unknown>): Refusal =>
  new Refusal(status, code, message, extra)

export const noSession = (): Refusal => refuse(404, 'chat_missing', W.noSession)
export const unsupported = (): Refusal => refuse(409, 'engine_cannot', W.unsupported)
export const noTerminal = (): Refusal => refuse(409, 'tty_missing', W.noTerminal)
export const terminalBusy = (): Refusal => refuse(409, 'tty_occupied', W.terminalBusy)

/** A JSON body as an object: anything else (null, an array, a number) reads as `{}`. */
export function obj(body: unknown): Record<string, any> {
  return body !== null && typeof body === 'object' && !Array.isArray(body) ? (body as Record<string, any>) : {}
}

/** A value "as text": a string as it is, a finite number or a boolean written out, anything else (missing included) "". */
export function asText(v: unknown): string {
  if (typeof v === 'string') return v
  if ((typeof v === 'number' && Number.isFinite(v)) || typeof v === 'boolean') return String(v)
  return ''
}

/** Entries without repeats, in first-seen order. */
export function unique<T>(list: readonly T[]): T[] {
  return [...new Set(list)]
}

/** Two `appearTime` values name the same showing: equal primitives, or equal JSON for anything else. */
export function sameShowing(a: unknown, b: unknown): boolean {
  if (a === b) return true
  if (a === null || b === null || typeof a !== 'object' || typeof b !== 'object') return false
  try {
    return JSON.stringify(a) === JSON.stringify(b)
  } catch {
    return false
  }
}
