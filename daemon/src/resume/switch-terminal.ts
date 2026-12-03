// Operating Claude Code's own "continue automatically" switch in its terminal, as a person would (Part C).
import type { ScreenReaders, TerminalPort, TypeOutcome } from './contract.ts'
import { readLimitLines } from './limit-lines.ts'

export type SwitchResult =
  | { ok: true; time?: string }
  | { ok: false; code: 'waiting' | 'working' | 'typing' | 'not_available' | 'not_confirmed' | 'terminal_busy'; pending?: string }

const ESC = '\x1b'
const BACKSPACE = '\x7f'
const LIMIT_MENU_TITLE = 'What do you want to do?'
const ARM_CHOICE = 'Wait here, then continue automatically'
const CANCEL_CHOICE = /^Don.t continue automatically$/su
const PREFILL = 'continue'
const LOOKS = 10
const LOOK_MS = 400
const WIPE_MS = 200

type Dialog = { id: string; title: string | null; options: { label: string }[] }
type ScreenLook = { armed: boolean; time: string | null; count: number }

export function isCapDialog(menu: Dialog | null): boolean {
  return !!menu && typeof menu.title === 'string' && menu.title.trim().startsWith(LIMIT_MENU_TITLE)
}
export function armOptionIndex(menu: Dialog): number {
  return menu.options.findIndex((o) => o.label.trim().startsWith(ARM_CHOICE))
}
export function cancelOptionIndex(menu: Dialog): number {
  return menu.options.findIndex((o) => CANCEL_CHOICE.test(o.label.trim()))
}

async function look(term: TerminalPort): Promise<string[] | null> {
  const s = await term.screen()
  return s === null ? null : s.split('\n')
}

export async function operateClaudeSwitch(
  term: TerminalPort,
  readers: ScreenReaders,
  on: boolean,
  confirmed: () => boolean,
): Promise<SwitchResult> {
  const lines = await look(term)
  if (!lines) return { ok: false, code: 'terminal_busy' }
  const start = readLimitLines(lines, readers)

  const isDone = (ls: string[]): boolean => {
    const r = readLimitLines(ls, readers)
    if (on) return r.armed && (!start.armed || r.count > start.count)
    return !r.armed
  }

  const waitForConfirmation = async (): Promise<SwitchResult> => {
    let done: string[] | null = null
    for (let i = 0; i < LOOKS; i++) {
      await term.sleep(LOOK_MS)
      const ls = await look(term)
      if (ls && isDone(ls)) {
        done = ls
        break
      }
      if (confirmed()) break
    }
    if (done) {
      if (on) {
        const r = readLimitLines(done, readers)
        if (r.time) return { ok: true, time: r.time }
      }
      return { ok: true }
    }
    if (confirmed()) return { ok: true }
    return { ok: false, code: 'not_confirmed' }
  }

  const answerMenu = async (menu: Dialog): Promise<SwitchResult> => {
    const want = on ? armOptionIndex(menu) : cancelOptionIndex(menu)
    if (want >= 0) {
      const picked = await term.choose(menu.id, want)
      if (!picked) return { ok: false, code: 'not_confirmed' }
      return waitForConfirmation()
    }
    term.press(ESC)
    const other = on ? cancelOptionIndex(menu) : armOptionIndex(menu)
    if (other >= 0) {
      if (on && start.time) return { ok: true, time: start.time }
      return { ok: true }
    }
    return { ok: false, code: 'not_available' }
  }

  const menu = readers.findMenu(lines)
  if (menu) {
    if (isCapDialog(menu)) return answerMenu(menu)
    return { ok: false, code: 'waiting' }
  }

  const box = readers.findBox(lines)
  if (!box) return { ok: false, code: 'waiting' }
  if (readers.looksBusy(box) || term.agentBusy?.() === true) return { ok: false, code: 'working' }

  const text = readers.boxWords(lines, box).trim()
  if (text !== '' && text !== PREFILL) return { ok: false, code: 'typing', pending: text.slice(0, 500) }

  if (!on && start.armed) {
    term.press(ESC)
    const r = await waitForConfirmation()
    if (r.ok) return r
  }

  if (text === PREFILL) {
    term.press(BACKSPACE.repeat(PREFILL.length))
    await term.sleep(WIPE_MS)
  }

  const typed = await term.type('/rate-limit-options')
  if (!typed.ok) {
    if (typed.reason === 'busy_input') {
      const r: SwitchResult = { ok: false, code: 'typing' }
      if (typed.text !== undefined) r.pending = typed.text.slice(0, 500)
      return r
    }
    return { ok: false, code: 'waiting' }
  }

  for (let i = 0; i < LOOKS; i++) {
    await term.sleep(LOOK_MS)
    const ls = await look(term)
    if (!ls) continue
    const m = readers.findMenu(ls)
    if (isCapDialog(m)) return answerMenu(m as Dialog)
  }
  return { ok: false, code: 'not_confirmed' }
}

export async function typeOverPrefill(
  io: { type(text: string): Promise<TypeOutcome>; press(data: string): void; sleep(ms: number): Promise<void> },
  text: string,
): Promise<TypeOutcome> {
  const first = await io.type(text)
  if (first.ok || first.reason !== 'busy_input' || (first.text ?? '').trim() !== PREFILL) return first
  io.press(BACKSPACE.repeat((first.text ?? '').length))
  await io.sleep(WIPE_MS)
  return io.type(text)
}
