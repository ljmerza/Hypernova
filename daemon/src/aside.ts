// Side questions from the phone (docs/PROTOCOL.md, "Side questions"): Claude Code's own
// `/btw <question>` ("Ask a quick side question without interrupting the main conversation"),
// typed into the session's shared terminal (a `claude agents` job through `claude attach`), while
// Claude works too: Claude Code runs /btw at once, beside the turn, never queued behind it.
//
// Its answer never reaches the transcript: Claude Code draws it in a panel in place of the input
// box (its own `btwHistory` keeps it in memory only). So the daemon reads it off the terminal's
// screen as it reads menus (terms.ts, watchMenus), keeps the last one per session for the phone to
// ask for, and once it has it, closes the panel with Space (never Esc: with the panel gone, Esc
// would stop Claude's turn) so the box is back for the next prompt.
//
// The panel as Claude Code 2.1.314 draws it (read from its code, then seen on the owner's phone
// 2026-10-30, test/fixtures/btw-screens):
//
//   /btw <an earlier question>                    up to five, dim, "(+N earlier /btw)" above them
//   /btw <the question>
//
//     ⠋ Answering…                                then the answer (Markdown), scrolling past
//                                                 max(5, rows − 11 − earlier lines) lines
//   ↑/↓ to browse · c to copy · f to fork · x to clear history · Esc to       ← 4
//   close ·                                                                agents
//
// The footer wraps on a narrow terminal, and the status line's right side shares its rows.
import { randomUUID } from 'node:crypto'
import { agentJobOf, getSession, pendingApprovals } from './hub.ts'
import { attachAgentsTerm, attachDrifted, pressKeys, redrawAttach, termOf, termScreen, typeInto, type Typed } from './terms.ts'
import { menuOf, type Menu } from './term-link.ts'
import { isSdk, settings } from './store.ts'
import { isCodex } from './codex-link.ts'
import { log } from './util.ts'
import { maskSecrets } from './normalize.ts'
import { MACHINE } from './platform.ts'

/**
 * A side question and how it stands: `asking` until its answer is on the screen; `answered`;
 * `failed` (Claude Code's own words in [error]); `unseen`: no answer could be read off the screen
 * (the panel never showed, the terminal went or showed another session, or it took too long), so
 * the phone says to open the terminal. [clipped]: the answer filled the panel, so it may go on
 * past what the screen shows.
 */
/** A side question as it is kept here, in the server's words; [asideWire] gives a phone its names. */
type Kept = {
  id: string
  question: string
  state: 'asking' | 'answered' | 'failed' | 'unseen'
  answer: string | null
  error: string | null
  clipped: boolean
  askedAt: number
  at: number
}

/** A side question as a phone reads it (mapping.tsv's Aside rows). */
export type Aside = { ref: string; inquiry: string; condition: string; explanation: string | null; trouble: string | null; clipped: boolean; posedTime: number; moment: number }
const CONDITION: Record<Kept['state'], string> = { asking: 'thinking_it_over', answered: 'replied', failed: 'broke', unseen: 'unseen' }
const asideWire = (a: Kept): Aside => ({ ref: a.id, inquiry: a.question, condition: CONDITION[a.state], explanation: a.answer, trouble: a.error, clipped: a.clipped, posedTime: a.askedAt, moment: a.at })

/** The last side question of a session, in the wire's names. */
export function asideOf(id: string): Aside | null {
  const a = keptOf(id)
  return a ? asideWire(a) : null
}

/** Asks a side question (POST /api/chats/{chat}/aside), and answers in the wire's names. */
export async function askAside(id: string, question: string, o: { answerMs?: number; pollMs?: number } = {}): Promise<Aside> {
  return asideWire(await ask(id, question, o))
}

export class AsideError extends Error {
  status: number
  code: string
  extra?: Record<string, unknown>
  constructor(status: number, code: string, message: string, extra?: Record<string, unknown>) {
    super(message)
    this.status = status
    this.code = code
    this.extra = extra
  }
}

/** The longest question taken (a side question is short; Claude Code puts it on one line). */
export const ASIDE_MAX = 2000
const POLL_MS = 500
/** How long an answer is waited for (Claude Code itself gives a side question minutes). */
const ANSWER_MS = 4 * 60_000

/** The last side question per session. */
const asides = new Map<string, Kept>()

/** Session [id]'s last side question, or null. */
function keptOf(id: string): Kept | null {
  return asides.get(id) ?? null
}

/**
 * Ask session [id] `/btw <question>`: typed into its shared terminal at once, whether Claude works
 * or not (never held, never queued: that's the point of it), never a fork or a resume. Resolves
 * once it's typed, with the aside `asking`; its answer is read off the screen after that.
 * Throws [AsideError]: 400 `nothing_given`, `question_overlong`; 404 `no_session`; 409 `unsupported_for_agent`
 * (Codex), `asking` (the last one is still being answered), `needs_answer`, `no_terminal`,
 * `terminal_busy` (no `claude attach`, or a holder that shows another session), and the prompt
 * route's `waiting`, `typing` (with `pending`), `starting`, `not_sent`.
 */
async function ask(id: string, question: string, o: { answerMs?: number; pollMs?: number } = {}): Promise<Kept> {
  const q = question.replace(/\s+/g, ' ').trim()
  if (!q) throw new AsideError(400, 'nothing_given', 'Write a question first.')
  if (q.length > ASIDE_MAX) throw new AsideError(400, 'question_overlong', 'That’s too long for a side question.')
  const rec = getSession(id)
  if (!rec) throw new AsideError(404, 'chat_missing', 'That session no longer exists.')
  if (isCodex(id)) throw new AsideError(409, 'engine_cannot', 'Codex sessions can’t do this.')
  const last = asides.get(id)
  if (last?.state === 'asking') throw new AsideError(409, 'asking', 'Claude is still answering your last side question.')
  if (pendingApprovals().some((a) => a.chatRef === id)) throw new AsideError(409, 'permit_open', 'Claude is waiting for your answer above. Answer it first.')
  let tid = termOf(id)
  // A `claude agents` job: through `claude attach`, as a prompt goes (a holder that drifted is replaced).
  const job = settings.claudeAgents === true && (!tid || attachDrifted(tid, id)) ? agentJobOf(id) : null
  if (job) {
    tid = await attachAgentsTerm(id, rec.workFolder, job)
    if (!tid) throw new AsideError(409, 'tty_occupied', 'The background session didn’t open. Try again in a moment.')
  }
  if (!tid) throw new AsideError(409, 'tty_missing', isSdk(id) ? 'Side questions need a session in a terminal.' : 'This session isn’t running in a shared terminal.')
  // Still another session's view (`claude attach` that opened on the agent list): typing there would ask another job.
  if (attachDrifted(tid, id)) throw new AsideError(409, 'tty_occupied', 'The terminal shows another session. Try again in a moment.')
  let r = await typeInto(tid, `/btw ${q}`)
  // No input box: find out what's there instead (docs/DECISIONS.md, "The terminal view kept in step, and BTW naming the
  // question"), put away a /btw panel that's done, and type once more; else say what it is.
  if (!r.ok && r.reason === 'no_input') r = await clearTheWay(id, tid, q)
  if (!r.ok) {
    const why: Record<string, [string, string]> = {
      no_input: ['dialog_open', 'Claude is showing something in the terminal that Hypernova couldn’t read. Open the terminal to see it.'],
      busy_input: ['unsent_text', `There’s unsent text in this session’s terminal on the ${MACHINE}. Send or clear it there first.`],
      not_started: ['still_launching', 'The session is still starting. Try again in a moment.'],
      not_seen: ['undelivered', 'Your question is in the terminal’s input box but wasn’t sent. Open the terminal to check it.'],
      not_sent: ['undelivered', 'Your question is in the terminal’s input box but wasn’t sent. Open the terminal to send it.'],
      unreachable: ['tty_occupied', 'The terminal didn’t answer. Try again in a moment.'],
    }
    const [code, message] = why[r.reason ?? 'unreachable'] ?? why.unreachable!
    throw new AsideError(409, code, message, r.reason === 'busy_input' && r.text ? { pending: r.text } : undefined)
  }
  const now = Date.now()
  const a: Kept = { id: randomUUID(), question: q, state: 'asking', answer: null, error: null, clipped: false, askedAt: now, at: now }
  asides.set(id, a)
  void watchAside(id, tid, a, o.answerMs ?? ANSWER_MS, o.pollMs ?? POLL_MS)
  return a
}

const wait = (ms: number) => new Promise((ok) => setTimeout(ok, ms))
/** How long the panel may stay out of sight before the terminal is drawn again for its own size, and how often. */
const UNREAD_MS = 3000
const REDRAW_EVERY_MS = 5000
/** How long a panel put away is given to go. */
const PUT_AWAY_MS = 3000

/** What a side question's reading made of a screen: settled from [p] (an answer, or Claude Code's words). */
function settledFrom(p: AsideScreen, cols: number): Partial<Kept> {
  // The answer wraps a few columns short of its indent's room: 75 to 77 of 84 on the owner's phone.
  return p.state === 'answered' ? { state: 'answered', answer: reflow(p.text, cols - 7), clipped: p.clipped } : { state: 'failed', error: p.text.replace(/\s+/g, ' ').trim() }
}

/**
 * Put away the /btw panel showing [question] in holder [tid] with Space (never Esc: with the panel already gone, Esc would
 * stop Claude's turn), only while it's still on the screen and the terminal is still session [id]'s, then wait for it to
 * go. True once it's gone (or was never there).
 */
async function putAway(id: string, tid: string, question: string): Promise<boolean> {
  const showing = async () => {
    const s = await termScreen(tid)
    return !!s && readAside(s.text, question) !== null
  }
  for (let round = 0; round < 2; round++) {
    if (!(await showing())) return true
    if (termOf(id) !== tid || attachDrifted(tid, id)) return false
    pressKeys(tid, ' ')
    for (const t0 = Date.now(); Date.now() - t0 < PUT_AWAY_MS; ) {
      await wait(200)
      if (!(await showing())) return true
    }
    // Still there: perhaps drawn for another client's size, so the key went to a panel this terminal can't see.
    await redrawAttach(tid)
  }
  return !(await showing())
}

/**
 * Read [a]'s answer off holder [tid]'s screen until it's there, then put the panel away. A panel out of sight for a while
 * (a `claude attach` drawn for another client's size scrambles it) gets the terminal drawn again for its own size. Every
 * way out puts the panel away when it's still there and the terminal still this session's, so it never stays open.
 */
async function watchAside(id: string, tid: string, a: Kept, answerMs: number, pollMs: number): Promise<void> {
  const mine = () => asides.get(id)?.id === a.id
  const settle = (p: Partial<Kept>) => {
    if (mine()) asides.set(id, { ...a, ...p, at: Date.now() })
  }
  const ours = () => termOf(id) === tid && !attachDrifted(tid, id)
  const t0 = Date.now()
  let seenAt = t0
  let redrawnAt = 0
  try {
    while (mine() && Date.now() - t0 < answerMs) {
      await wait(pollMs)
      // The terminal went, or shows another session now: nothing more of it is this session's.
      if (!ours()) {
        log('side question: its terminal went or shows another session; not read')
        break
      }
      const s = await termScreen(tid)
      const p = s && readAside(s.text, a.question)
      const now = Date.now()
      if (p) seenAt = now
      else if (now - seenAt >= UNREAD_MS && now - redrawnAt >= REDRAW_EVERY_MS) {
        redrawnAt = now
        if (await redrawAttach(tid)) log('side question: its panel was out of sight; drew the terminal for its own size')
      }
      if (!p || p.state === 'asking') continue
      settle(settledFrom(p, s.cols))
      if (!(await putAway(id, tid, a.question))) log('side question: its panel didn’t go')
      return
    }
  } catch (e) {
    log('side question: reading the answer failed', e)
  }
  if (!mine() || asides.get(id)?.state !== 'asking') return
  // Out of time, or the terminal stopped being this session's: one last look, then the panel goes either way.
  try {
    if (ours()) {
      await redrawAttach(tid)
      const s = await termScreen(tid)
      const p = s && readAside(s.text, a.question)
      if (s && p && p.state !== 'asking') settle(settledFrom(p, s.cols))
      if (p && !(await putAway(id, tid, a.question))) log('side question: its panel didn’t go')
    }
  } catch (e) {
    log('side question: putting the panel away failed', e)
  }
  if (mine() && asides.get(id)?.state === 'asking') settle({ state: 'unseen' })
}

/** Any /btw panel on [screen]: the question it shows (as drawn: it may be cut short) and how it stands. */
export function panelOf(screen: string): { question: string; read: AsideScreen } | null {
  const lines = screen.split('\n')
  const footer = footerOf(lines)
  if (!footer) return null
  for (let i = footer.at - 1; i >= 0; i--) {
    const m = QUESTION.exec(lines[i]!)
    if (!m) continue
    const question = m[1]!.trim().replace(/…$/, '')
    const read = question ? readAside(screen, question) : null
    return read ? { question, read } : null
  }
  return null
}

/**
 * A menu's question and its choices, as read off the screen, in a few words each: its title, with the line that asks
 * after it when there is one ("Bash command: Do you want to proceed?"); else its first line. Each masked for secrets before
 * it's cut, as it goes to the phone (docs/DECISIONS.md, "Terminal menus never carry a secret to the phone").
 */
export function menuWords(m: Pick<Menu, 'heading' | 'mainText' | 'alternatives'>): { title: string; options: string[] } {
  const one = (s: string) => maskSecrets(s.replace(/\s+/g, ' ').trim())
  const cut = (s: string, n: number) => (s.length > n ? `${s.slice(0, n - 1)}…` : s)
  const title = one(m.heading ?? '')
  const asks = [...m.mainText].reverse().map(one).find((l) => l.endsWith('?') && l !== title)
  const first = title && asks ? `${title}: ${asks}` : title || asks || one(m.mainText.find((l) => l.trim()) ?? '')
  return { title: cut(first, 160), options: m.alternatives.slice(0, 6).map((o) => cut(one(o.caption), 48)) }
}

/**
 * Holder [tid] showed no input box for session [id]'s side question [q]: drawn again for its own size first (a `claude
 * attach` another client drew last shows that client's screen), then what it shows decides. A /btw panel that's done
 * (an answer, or Claude Code's words) is put away and the question typed once more; when it's this session's last side
 * question, still unread, its answer is taken from it. A panel still answering, or a menu, is refused naming it. Anything
 * else: typed once more, as the box may be back.
 */
async function clearTheWay(id: string, tid: string, q: string): Promise<Typed> {
  await redrawAttach(tid)
  const s = await termScreen(tid)
  if (!s) return { ok: false, reason: 'unreachable' }
  const panel = panelOf(s.text)
  if (panel && panel.read.state === 'asking') {
    throw new AsideError(409, 'dialog_open', `A side question is still being answered in the terminal: “${panel.question}”. Ask again once it’s answered.`, { onScreen: { category: 'btw', inquiry: panel.question } })
  }
  if (panel) {
    const last = asides.get(id)
    if (last && last.state !== 'answered' && last.state !== 'asking' && squash(last.question).startsWith(squash(panel.question))) {
      asides.set(id, { ...last, ...settledFrom(panel.read, s.cols), at: Date.now() })
    }
    log('side question: a /btw panel was left open in the terminal; putting it away')
    if (!(await putAway(id, tid, panel.question))) return { ok: false, reason: 'no_input' }
    return typeInto(tid, `/btw ${q}`)
  }
  const menu = menuOf(s.text.split('\n'))
  if (menu) {
    const { title, options } = menuWords(menu)
    const choices = options.length ? ` (${options.map((o, i) => `${i + 1}. ${o}`).join(' · ')})` : ''
    throw new AsideError(409, 'dialog_open', `Claude is asking in the terminal: “${title}”${choices}. Answer it first, in the chat or in the terminal.`, { onScreen: { category: 'dialog', heading: title, alternatives: options } })
  }
  return typeInto(tid, `/btw ${q}`)
}

/** What the /btw panel on a screen says for [question], or null when it isn't showing it. */
export type AsideScreen = { state: 'asking' | 'answered' | 'failed'; text: string; clipped: boolean }

const squash = (s: string) => s.replace(/\s+/g, '')
const FOOTER = /\besc to close\b/i
const ANSWERED = /\bc to copy\b|copied to clipboard/i
const PENDING = /Answering…|retrying in \d+s/
// The panel's own lines sit two columns in, its answer four; on the owner's phone (a session in
// claude agents, attached) four and six. Up to eight are taken.
const QUESTION = /^ {0,8}\/btw\s+(.*)$/
const EARLIER = /^ {0,8}\(\+\d+ earlier \/btw\)\s*$/
// A row of the footer's hints ("↑/↓ to browse · c to copy · … · Esc to"), as far in as the panel.
const HINTS = /^ {0,8}\S/
const HINT = /(?:^|·)\s*\S+ to(?:\s|$)/
/** A row without what Claude Code's status line draws at its right ("← 4 agents"), trimmed. */
// Its "← 4" can sit one space after the hints ("Esc to ← 4" / "close ·        agents").
const left = (l: string) => (l.trim().split(/\s{3,}/)[0] ?? '').replace(/\s*←\s*\d+\s*$/, '')

/**
 * The footer under the panel: its first row and its words, the rows it wrapped onto joined (on a
 * narrow terminal "Esc to" / "close ·", beside the status line's own words). Null without one.
 */
function footerOf(lines: string[]): { at: number; rows: number; text: string } | null {
  const hints = (i: number) => HINTS.test(lines[i]!) && !QUESTION.test(lines[i]!) && !EARLIER.test(lines[i]!) && HINT.test(left(lines[i]!))
  for (let i = lines.length - 1; i >= 0; i--) {
    if (!hints(i)) continue
    let at = i
    while (at > 0 && hints(at - 1)) at--
    // The rows it wrapped onto, up to two, until a blank one.
    let end = i
    while (end + 1 < lines.length && end < i + 2 && lines[end + 1]!.trim()) end++
    const text = lines.slice(at, end + 1).map(left).join(' ').replace(/\s+/g, ' ')
    if (FOOTER.test(text)) return { at, rows: end - at + 1, text }
  }
  return null
}

/**
 * The /btw panel on [screen] (plain lines, as a holder sends them) for [question]: the lowest
 * "/btw …" line above the footer must be that question (its line may be cut short with "…"),
 * else it's another question's panel. Its answer once the footer offers to copy it; Claude Code's
 * error words when it has neither an answer nor "Answering…"; `asking` before.
 */
export function readAside(screen: string, question: string): AsideScreen | null {
  const lines = screen.split('\n')
  const footer = footerOf(lines)
  if (!footer) return null
  const foot = footer.at
  let at = -1
  for (let i = foot - 1; i >= 0 && at < 0; i--) if (QUESTION.test(lines[i]!)) at = i
  if (at < 0) return null
  const shown = squash(QUESTION.exec(lines[at]!)![1]!).replace(/…$/, '')
  if (!shown || !squash(question).startsWith(shown)) return null
  let body = lines.slice(at + 1, foot).map((l) => l.trimEnd())
  while (body.length && !body[0]) body.shift()
  while (body.length && !body[body.length - 1]) body.pop()
  const indent = Math.min(...body.filter(Boolean).map((l) => /^ */.exec(l)![0].length))
  body = body.map((l) => l.slice(Number.isFinite(indent) ? indent : 0))
  const text = body.join('\n')
  if (ANSWERED.test(footer.text)) {
    let earlier = 0
    for (let i = at - 1; i >= 0 && (QUESTION.test(lines[i]!) || EARLIER.test(lines[i]!)); i--) earlier++
    // A footer that wrapped takes its extra rows from the answer's (a guess: Claude Code sizes the
    // answer by rows alone), so it counts as clipped sooner rather than later.
    return { state: 'answered', text, clipped: body.length >= Math.max(5, lines.length - 11 - earlier - (footer.rows - 1)) }
  }
  if (!text.trim() || PENDING.test(text)) return { state: 'asking', text: '', clipped: false }
  return { state: 'failed', text, clipped: false }
}

/**
 * [text] as written rather than as drawn [width] columns wide: a line the terminal broke because
 * the next word didn't fit is joined back to the one before. Lists, headings, quotes, code fences
 * and blank lines start lines of their own.
 */
export function reflow(text: string, width: number): string {
  const own = /^\s*([-*•+]\s|\d+[.)]\s|#|>|```|\|)/
  const out: string[] = []
  // The length of the last line as drawn, which the next word didn't fit after.
  let drawn = 0
  for (const line of text.split('\n')) {
    const word = line.trim().split(/\s/)[0] ?? ''
    const last = out.length ? out[out.length - 1]! : ''
    if (last.trim() && line.trim() && !own.test(line) && drawn + 1 + word.length > width - 2) out[out.length - 1] = `${last.trimEnd()} ${line.trim()}`
    else out.push(line.trimEnd())
    drawn = line.trimEnd().length
  }
  return out.join('\n')
}
