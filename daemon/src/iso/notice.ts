// Claude Code's own one-time notices in an isolated session (docs/PROTOCOL.md, "Claude Code's own one-time questions"; docs/SECURITY-MODEL.md,
// risk 28). The known ones are settled before it starts (home.ts, [SETTLED]), the way a person's answer would have left them. For one the server
// doesn't know, this reads a menu as a possible notice or as something that is never answered for anyone, says which choice keeps things as they are,
// and, in a run nobody reads along with, presses that choice once the question has waited [NOTICE_WAIT_MS]. Only that choice, only on the screen that was
// read, never a permission ask, the trust question or a question of the task: those are never anyone's but the person's.
import { TRUST_WORDS, TRUST_WORDS_2_1_337 } from '../trust/trust.ts'

/** How long a notice waits for an answer before the server gives the one that changes nothing. */
export const NOTICE_WAIT_MS = 120_000
let waitMs = NOTICE_WAIT_MS
/** Tests: how long a notice waits (nothing at all for the default). */
export function useNoticeWait(ms: number = NOTICE_WAIT_MS): void {
  waitMs = ms
}
/** A press that found the screen changed is tried again after this long. */
const RETRY_MS = 10_000

/** A menu as the server's records have it (term-link.ts, Dialog), as far as this needs it. */
export type NoticeMenu = {
  ref: string
  heading: string | null
  mainText: string[]
  alternatives: { caption: string }[]
  permission: unknown | null
  pages?: unknown | null
  submit?: number | null
  alternate?: unknown | null
  beyondShown?: boolean
}

/** What the server knows of the session besides its screen. */
export type NoticeContext = { condition: string | null; hasAsk: boolean }

/**
 * `notice`: it may be a one-time notice of Claude Code's; [keep] is the place (from 0) of the one choice that keeps things as they are, or null when
 * there is none or more than one (then it's never answered). `not`: it never is, and [why] says what it is instead.
 */
export type Reading = { kind: 'notice'; keep: number | null } | { kind: 'not'; why: 'trust' | 'permission' | 'task' | 'working' }

const TRUST = /\btrust this folder\b|\bquick safety check\b|\baccessing workspace\b|\bfiles here can run code\b|\bto read, edit, and execute files\b/i
/** The choice words of a question's own way to answer in words: only a question of the task has them. */
const TYPES = /^(type something|chat about this|other\b)/i
/** What a choice that keeps things as they are begins with. */
const KEEP = /^(keep|not now|skip|dismiss|maybe later|remind me later|no,? thanks|don['’]t change|leave)\b/i
const CHOICES_MAX = 6

const flat = (m: NoticeMenu): string => [m.heading ?? '', ...m.mainText, ...m.alternatives.map((a) => a.caption)].join(' ').replace(/\s+/g, ' ')

export function readNotice(m: NoticeMenu, c: NoticeContext): Reading {
  const words = flat(m)
  if (TRUST.test(words) || [...TRUST_WORDS, ...TRUST_WORDS_2_1_337].some((w) => words.includes(w.replace(/\s+/g, ' ')))) return { kind: 'not', why: 'trust' }
  if (m.permission) return { kind: 'not', why: 'permission' }
  // A form, its review, a list that goes on, a way to type an answer, or a question the server knows is waiting: the task's.
  const isForm = !!m.pages || (m.submit !== null && m.submit !== undefined) || !!m.alternate
  if (isForm || m.beyondShown || c.hasAsk || m.alternatives.length < 2 || m.alternatives.length > CHOICES_MAX || m.alternatives.some((a) => TYPES.test(a.caption.trim()))) return { kind: 'not', why: 'task' }
  // At work, what asks is the task's or a tool's, whatever its words say.
  if (c.condition === 'busy') return { kind: 'not', why: 'working' }
  const keeps = m.alternatives.flatMap((a, i) => (KEEP.test(a.caption.trim()) ? [i] : []))
  return { kind: 'notice', keep: keeps.length === 1 ? keeps[0] : null }
}

/** What the server says of a notice up now (steps' `menu`): that it is one, and when and with which choice it answers, if it will. */
export type NoticeSaid = { isOneTime: true; answersAt?: number; answer?: { number: number; caption: string } }
/** What was answered: when, the question's heading, the choice. */
export type Settled = { time: number; heading: string; caption: string; number: number }

export type KeeperHost = {
  /** The menu up in session [id] now, or null. */
  menu(id: string): Promise<NoticeMenu | null>
  /** Presses [choice] (from 0) in that terminal if [menu] is still the one up; false, and nothing pressed, when it isn't. */
  pick(id: string, menu: string, choice: number): Promise<boolean>
  condition(id: string): string | null
  /** Whether a question or ask of the session's is waiting on a person. */
  hasPending(id: string): boolean
  log(...parts: unknown[]): void
  now(): number
}

type Up = { ref: string; since: number; keep: number | null; caption: string; retry: number; isSending: boolean }

export class NoticeKeeper {
  readonly #host: KeeperHost
  readonly #up = new Map<string, Up>()

  constructor(host: KeeperHost) {
    this.#host = host
  }

  /** Reads [menu], up in run [run]'s session [id], and keeps when it was first seen. Null when it can't be a notice. */
  #read(run: string, id: string, menu: NoticeMenu): { up: Up; reading: Reading } | null {
    const reading = readNotice(menu, { condition: this.#host.condition(id), hasAsk: this.#host.hasPending(id) })
    if (reading.kind !== 'notice') {
      this.#up.delete(run)
      return null
    }
    let up = this.#up.get(run)
    if (!up || up.ref !== menu.ref) {
      up = { ref: menu.ref, since: this.#host.now(), keep: reading.keep, caption: reading.keep === null ? '' : menu.alternatives[reading.keep].caption, retry: 0, isSending: false }
      this.#up.set(run, up)
    }
    return { up, reading }
  }

  /** What `watch` says of [menu]: null when it can't be a notice. [canAnswer]: a run nobody reads along with (the server's own command's). */
  see(run: string, id: string, menu: NoticeMenu, canAnswer: boolean): NoticeSaid | null {
    const got = this.#read(run, id, menu)
    if (!got) return null
    const { up } = got
    return { isOneTime: true, ...(canAnswer && up.keep !== null ? { answersAt: up.since + waitMs, answer: { number: up.keep + 1, caption: up.caption } } : {}) }
  }

  /** One look at run [run]'s session [id]: the answer once the notice up has waited, if it's one that may be answered here. */
  async look(run: string, id: string, canAnswer: boolean): Promise<Settled | null> {
    const menu = await this.#host.menu(id)
    if (!menu) {
      this.#up.delete(run)
      return null
    }
    const got = this.#read(run, id, menu)
    const keep = got?.up.keep ?? null
    if (!got || !canAnswer || keep === null) return null
    const { up } = got
    const now = this.#host.now()
    if (now - up.since < waitMs || now < up.retry || up.isSending) return null
    up.isSending = true
    try {
      // The press itself reads the screen again and presses nothing unless this very menu is still up.
      if (!(await this.#host.pick(id, menu.ref, keep))) {
        up.retry = now + RETRY_MS
        this.#host.log('isolated command: a one-time question changed before its answer, left alone', run)
        return null
      }
    } finally {
      up.isSending = false
    }
    this.#up.delete(run)
    this.#host.log('isolated command: answered a one-time question that waited', `${NOTICE_WAIT_MS / 1000}s,`, run, 'choice', `${keep + 1}`)
    return { time: this.#host.now(), heading: menu.heading ?? '', caption: up.caption, number: keep + 1 }
  }

  /** Run [run] is over. */
  forget(run: string): void {
    this.#up.delete(run)
  }
}
