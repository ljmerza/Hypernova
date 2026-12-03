// Sessions in shared terminals: typing into a session's terminal, watching it for menus and dialogs,
// answering them the way a person would, `claude agents` jobs and starting sessions in new holders.
// Everything that touches a holder goes through the given holders piece (host.holders).
import fs from 'node:fs'
import net from 'node:net'
import { randomUUID } from 'node:crypto'
import { socketPathOf, metaPathOf, packJson } from '../../termkeep/wire.ts'
import { locateBox, boxWords, looksBusy, readSpinner, readMode, signingIn } from '../../termkeep/screen.ts'
import type {
  SessionsHost, Sessions, LiveSession, Dialog, Managed, KeysSent, MenuPick, CreateAgentsOptions, CreateSharedOptions,
} from './contract.ts'

export type * from './contract.ts'

// ---------------------------------------------------------------------------
// Timings and limits (required values).

const STILL_MS = 700              // an older holder: the screen above the box held still this long
const AFTER_CTRL_C_MS = 700       // an older holder: after Ctrl+C, before typing again
const KEEP_TYPED_MS = 20_000      // a plain prompt that started a turn
const KEEP_QUEUED_MS = 5_000      // a queued one
const BUSY_TEXT_MAX = 500
const REDRAW_MS = 3000            // the whole redraw connection
const REDRAW_STEP_MS = 200        // between its steps
const REDRAW_LOOKS = 15           // then looking for a box
const REDRAW_LOOK_MS = 200
const MODE_LOOKS = 6
const MODE_PRESS_MS = 400
const ARROW_MS = 35
const ROW_MS = 150
const ANSWER_ROUNDS = 12
const TICK_LOOKS = 10
const TICK_LOOK_MS = 120
const ACTIVITY_MAX = 120
const ATTACH_MS = 15_000
const ATTACH_STEP_MS = 250
const AGENTS_MS = 15_000
const AGENTS_STEP_MS = 250
const TITLE_MAX = 80
/** The modes a session that comes back may take from its source session (change 4). */
const COMEBACK_MODES = new Set(['default', 'manual', 'acceptEdits', 'auto', 'plan', 'dontAsk'])
const BG_OUTPUT_MAX = 300
const DEFAULT_COLS = 100
const DEFAULT_ROWS = 34
const ATTACH_WAIT_FOR_MS = 4000

const KEY = {
  up: '\x1b[A', down: '\x1b[B', right: '\x1b[C', left: '\x1b[D', enter: '\r', esc: '\x1b', ctrlC: '\x03', shiftTab: '\x1b[Z',
} as const

const NOT_INSTALLED = 'Claude Code isn’t installed on this computer.'

// ---------------------------------------------------------------------------
// Small helpers.

const sleep = (ms: number) => new Promise<void>(r => setTimeout(r, ms))

/** [s] cut to [max] characters: longer, the first max-1 and an ellipsis. */
function cut(s: string, max: number): string {
  return s.length > max ? s.slice(0, max - 1) + '…' : s
}

const first8 = (id: string | null | undefined) => String(id ?? '').slice(0, 8)

/** The form texts are compared in: all whitespace and a leading `!` ignored. */
const cmp = (s: string) => s.replace(/\s+/g, '').replace(/^!/, '')

const nonEmpty = (v: unknown): v is string => typeof v === 'string' && v !== ''
const hasWords = (v: unknown): v is string => typeof v === 'string' && v.trim() !== ''

function statusError(message: string, status: number): Error {
  return Object.assign(new Error(message), { status })
}

/**
 * A text ending in an `@`-mention: an `@` at the start or after whitespace, then either no whitespace
 * to the end, or (Change 3) a quoted path: `"`, one or more characters that are neither `"` nor a
 * line break, and `"` as the very last character.
 */
const ENDS_IN_MENTION = /(^|\s)@(\S*|"[^"\r\n]+")$/

function fileExists(p: unknown): boolean {
  if (typeof p !== 'string' || p === '') return false
  try {
    return fs.existsSync(p)
  } catch {
    return false
  }
}

/** A permission dialog's activity line. */
function activityOf(menu: Dialog): string {
  const p = menu.permission
  if (!p) return ''
  let text: string
  if (typeof p.invocation === 'string' && p.invocation !== '') {
    const line = p.invocation.split('\n')[0].trim()
    text = menu.heading ? `${menu.heading}: ${line}` : line
  } else {
    text = p.inquiry
  }
  return cut(text, ACTIVITY_MAX)
}

const sameJson = (a: unknown, b: unknown) => {
  try {
    return JSON.stringify(a) === JSON.stringify(b)
  } catch {
    return false
  }
}

// ---------------------------------------------------------------------------

export function openSessions(host: SessionsHost): Sessions {
  const H = () => host.holders
  /** What this module last typed into each terminal (compared form), for the older holders' rule. */
  const lastTyped = new Map<string, string>()
  /** Per session: the menu id the last look saw (null: none). */
  const lastLook = new Map<string, string | null>()
  /** Sessions a `claude attach` is on its way for. */
  const attaching = new Set<string>()
  /** Per session: the holder the last createSharedSession went into. */
  const started = new Map<string, string>()
  const menusQuiet = new Set<string>()
  let watching = false

  // -------------------------------------------------------------------------
  // Holders, as this module sees them.

  function argsOf(termId: string): string[] | null {
    const a = H().info(termId)?.meta?.args
    return Array.isArray(a) ? a : null
  }

  /** A `claude attach` holder: its agent's arguments start with `attach`. */
  function isAttach(termId: string): boolean {
    return argsOf(termId)?.[0] === 'attach'
  }

  function isCodexHolder(termId: string): boolean {
    return H().info(termId)?.meta?.agent === 'codex'
  }

  function regOfSession(s: LiveSession | undefined | null) {
    if (!s) return null
    try {
      return H().registry(typeof s.pid === 'number' ? s.pid : null)
    } catch {
      return null
    }
  }

  /** The session a holder shows: the session whose term it is, else what the holders piece says. */
  function sessionOfTerm(termId: string): string | null {
    for (const s of host.listSessions()) if (s.tty?.ref === termId) return s.ref
    return H().sessionOf(termId)
  }

  /** A `claude attach` holder showing something other than the session it is for (learned rule 5). */
  function termDrifted(termId: string): boolean {
    if (!isAttach(termId)) return false
    const sid = sessionOfTerm(termId)
    if (sid) return attachDrifted(termId, sid)
    return /·\s*claude agents$/.test(H().title(termId))
  }

  /** Busy by the registry: the holder's own agent's entry and nothing else (a `claude attach` has none: false). */
  function registryBusy(termId: string): boolean {
    return H().registry(H().childPid(termId))?.status === 'busy'
  }

  async function lines(termId: string): Promise<string[] | null> {
    const text = await H().screen(termId)
    return text === null ? null : text.split('\n')
  }

  // -------------------------------------------------------------------------
  // Drawn for another size (learned rule 1).

  /** Opens a viewer connection of its own, one row shorter and back, then looks for a box. */
  async function redraw(termId: string): Promise<boolean> {
    const info = H().info(termId)
    if (!info || !isAttach(termId) || isCodexHolder(termId)) return false
    // No drift check here (change 2): the redraw is part of typing, and typing doesn't check for drift.
    const sid = H().sessionOf(termId)
    if (sid && regOfSession(host.getSession(sid))?.status === 'waiting') return false
    const cols = info.state && info.state.cols > 0 ? info.state.cols : DEFAULT_COLS
    const rows = info.state && info.state.rows > 0 ? info.state.rows : DEFAULT_ROWS
    const other = rows <= 6 ? rows + 1 : rows - 1
    const ok = await new Promise<boolean>(resolve => {
      let done = false
      const timers: NodeJS.Timeout[] = []
      let sock: net.Socket
      const finish = (v: boolean) => {
        if (done) return
        done = true
        for (const t of timers) clearTimeout(t)
        try { sock.destroy() } catch {}
        resolve(v)
      }
      try {
        sock = net.createConnection(socketPathOf(termId))
      } catch {
        resolve(false)
        return
      }
      timers.push(setTimeout(() => finish(false), REDRAW_MS))
      sock.on('error', () => finish(false))
      sock.on('close', () => finish(false))
      sock.on('data', () => {})
      sock.on('connect', () => {
        try {
          sock.write(packJson({ t: 'hello', v: 1, role: 'phone', cols, rows: other }))
          sock.write(packJson({ t: 'resize', cols, rows: other }))
        } catch {
          finish(false)
          return
        }
        timers.push(setTimeout(() => {
          try { sock.write(packJson({ t: 'resize', cols, rows })) } catch { finish(false); return }
          timers.push(setTimeout(() => {
            if (done) return
            done = true
            for (const t of timers) clearTimeout(t)
            sock.end()
            resolve(true)
          }, REDRAW_STEP_MS))
        }, REDRAW_STEP_MS))
      })
    })
    if (!ok) return false
    for (let i = 0; i < REDRAW_LOOKS; i++) {
      await sleep(REDRAW_LOOK_MS)
      const L = await lines(termId)
      if (L && locateBox(L)) return true
    }
    return false
  }

  /** A holder's own request; answered `no_input`, redrawn for its own size and sent once more. */
  async function requestWithRedraw(termId: string, msg: Record<string, unknown>): Promise<KeysSent> {
    const r = await H().request(termId, msg)
    if (r.reason !== 'no_input') return r
    if (!(await redraw(termId))) return r
    host.log('drew', termId, 'for its own size, then typed again')
    return H().request(termId, msg)
  }

  // -------------------------------------------------------------------------
  // Typing

  /** Idle, for an older holder: a box, not busy on screen or by the registry, and the screen above it still. */
  async function idleForClear(termId: string): Promise<boolean> {
    const a = await lines(termId)
    const boxA = a && locateBox(a)
    if (!a || !boxA || looksBusy(boxA) || registryBusy(termId)) return false
    await sleep(STILL_MS)
    const b = await lines(termId)
    const boxB = b && locateBox(b)
    if (!b || !boxB || looksBusy(boxB) || registryBusy(termId)) return false
    return sameJson(a.slice(0, boxA.top), b.slice(0, boxB.top))
  }

  async function typeInto(termId: string, text: string, replace: boolean = false, clientId?: string): Promise<KeysSent> {
    const claim = typeof clientId === 'string' && clientId !== ''
    if (claim) host.notePaste(termId, clientId, text)
    const command = host.typedCommand(text)
    const r = await typeOnce(termId, text, replace)
    if (r.ok) {
      lastTyped.set(termId, cmp(r.typed ?? text))
      r.queued = command && command.kind !== 'bash' ? false : (typeof r.queued === 'boolean' ? r.queued : r.busyBefore)
    }
    const out: KeysSent = { ok: r.ok }
    if (r.reason !== undefined) out.reason = r.reason
    if (r.text !== undefined) out.text = r.text
    if (r.mode !== undefined) out.mode = r.mode
    if (r.ok) out.queued = r.queued === true
    if (claim) {
      if (r.ok && !command && !out.queued) host.keepTyped(termId, clientId, KEEP_TYPED_MS)
      else host.forgetPaste(termId, clientId, r.ok && out.queued ? KEEP_QUEUED_MS : 0)
    }
    return out
  }

  type Attempt = KeysSent & { busyBefore: boolean; typed?: string }

  async function typeOnce(termId: string, text: string, replace: boolean): Promise<Attempt> {
    // No drift check here (change 1): the callers check it and replace a drifted holder first.
    const info = H().info(termId)
    const busyBefore = registryBusy(termId)
    const older = !(info?.caps ?? []).includes('replace')
    let typed = text
    if (older && ENDS_IN_MENTION.test(typed)) typed += ' '
    let r = await requestWithRedraw(termId, { t: 'paste', text: typed, replace })
    if (older && r.reason === 'busy_input') {
      const L = await lines(termId)
      const box = L && locateBox(L)
      const words = L && box ? boxWords(L, box) : ''
      if (L && box && words) {
        const mine = lastTyped.get(termId)
        const own = mine !== undefined && mine === cmp(words)
        if ((replace || own) && (await idleForClear(termId))) {
          H().pressKeys(termId, KEY.ctrlC)
          await sleep(AFTER_CTRL_C_MS)
          r = await requestWithRedraw(termId, { t: 'paste', text: typed })
        } else {
          r = { ok: false, reason: 'busy_input', text: words.slice(0, BUSY_TEXT_MAX) }
        }
      }
    }
    return { ...r, busyBefore, typed }
  }

  async function unqueue(termId: string): Promise<KeysSent> {
    if (!(H().info(termId)?.caps ?? []).includes('unqueue')) return { ok: false, reason: 'unreachable' }
    return requestWithRedraw(termId, { t: 'unqueue' })
  }

  async function switchTermMode(termId: string, mode: string): Promise<KeysSent> {
    if ((H().info(termId)?.caps ?? []).includes('mode')) return requestWithRedraw(termId, { t: 'mode', mode })

    // An older holder: Shift+Tab until the mode line shows it.
    let L = await lines(termId)
    let box = L && locateBox(L)
    if (!box) {
      if (await redraw(termId)) {
        L = await lines(termId)
        box = L && locateBox(L)
      }
      if (!box) return { ok: false, reason: 'no_input' }
    }
    const startMode = readMode(box.below)
    const cycleTo = async (target: string, firstLook: string | null | undefined): Promise<boolean> => {
      let shown = firstLook
      for (let look = 0; look < MODE_LOOKS; look++) {
        if (look > 0 || shown === undefined) {
          const l = await lines(termId)
          const b = l && locateBox(l)
          if (!b) return false
          shown = readMode(b.below)
        }
        if (shown === target) return true
        if (look === MODE_LOOKS - 1) break
        H().pressKeys(termId, KEY.shiftTab)
        await sleep(MODE_PRESS_MS)
      }
      return false
    }
    if (await cycleTo(mode, startMode)) return { ok: true, mode }
    if (startMode) await cycleTo(startMode, undefined)
    const l = await lines(termId)
    const b = l && locateBox(l)
    return { ok: false, reason: 'unavailable', mode: b ? readMode(b.below) : null }
  }

  async function drawnForTyping(termId: string): Promise<void> {
    if (!isAttach(termId) || isCodexHolder(termId)) return
    const L = await lines(termId)
    if (!L || locateBox(L)) return
    await redraw(termId)
  }

  // -------------------------------------------------------------------------
  // Putting a menu on a session

  /** One string through the host's masking rule (Change 5); anything that isn't a string as it is. */
  function mask<T>(v: T): T {
    return (typeof v === 'string' ? host.maskText(v) : v) as T
  }

  /** A permission dialog's `why` as it goes on the session: a string masked; an object's `text` and `rule` masked. */
  function maskWhy(why: unknown): unknown {
    if (why === null || why === undefined) return null
    if (typeof why === 'string') return host.maskText(why)
    if (typeof why === 'object' && !Array.isArray(why)) {
      const o: Record<string, unknown> = { ...(why as Record<string, unknown>) }
      if (typeof o.text === 'string') o.text = host.maskText(o.text)
      if (typeof o.rule === 'string') o.rule = host.maskText(o.rule)
      return o
    }
    return why
  }

  /** A menu's words through the host's masking rule, all but a permission dialog's command and its why (Change 5). */
  function maskMenu(menu: Dialog): Dialog {
    const out: Dialog = {
      ...menu,
      heading: mask(menu.heading),
      mainText: Array.isArray(menu.mainText) ? menu.mainText.map(l => mask(l)) : menu.mainText,
      alternatives: Array.isArray(menu.alternatives) ? menu.alternatives.map(o => ({ ...o, caption: mask(o.caption), subline: mask(o.subline) })) : menu.alternatives,
      alternate: menu.alternate ? { ...menu.alternate, caption: mask(menu.alternate.caption), submitKey: mask(menu.alternate.submitKey) } : menu.alternate,
      pages: menu.pages ? { ...menu.pages, captions: Array.isArray(menu.pages.captions) ? menu.pages.captions.map(l => mask(l)) : menu.pages.captions } : menu.pages,
    }
    if (menu.permission) {
      out.permission = { ...menu.permission, function: mask(menu.permission.function), inquiry: mask(menu.permission.inquiry) }
    }
    return out
  }

  /**
   * The menu as it goes on the session: its why worked out once per showing (on the menu as read), its shownAt kept
   * while it stays, and its words masked (Change 5), a permission dialog's command excepted.
   */
  function showing(s: LiveSession, menu: Dialog, now: number): Dialog {
    const had = s.dialog && s.dialog.ref === menu.ref ? s.dialog : null
    const out: Dialog = maskMenu(menu)
    if (menu.permission && out.permission) {
      let why: unknown = null
      if ((menu.permission.because ?? null) !== null) {
        why = maskWhy(menu.permission.because)
      } else if (had) {
        // Kept from the same showing: already masked.
        why = had.permission?.because ?? null
      } else if (/^bash/i.test(menu.permission.function ?? '') && nonEmpty(menu.permission.invocation)) {
        try {
          why = maskWhy(host.whyOfCommand(s, menu.permission.invocation) ?? null)
        } catch {
          why = null
        }
      }
      out.permission = { ...out.permission, because: why }
    }
    out.appearTime = had && typeof had.appearTime === 'number' ? had.appearTime : now
    return out
  }

  function logFirstPrompt(s: LiveSession, menu: Dialog): void {
    if (s.dialog && s.dialog.ref === menu.ref) return
    if (fileExists(s.transcriptPath)) return
    const kind = menu.submit !== null && menu.submit !== undefined ? 'checklist' : menu.permission ? 'permission' : 'menu'
    const terminal = host.agentJobOf(s.ref) ? 'claude agents job' : 'shared terminal'
    host.log('menu before the first prompt in', first8(s.ref), `(${kind} of ${menu.alternatives.length}, ${terminal}, ${s.condition})`)
  }

  // -------------------------------------------------------------------------
  // Watching menus

  async function watchMenus(): Promise<void> {
    if (watching) return
    watching = true
    try {
      await Promise.all(host.listSessions().map(s => lookAt(s).catch(() => {})))
    } finally {
      watching = false
    }
  }

  async function lookAt(s: LiveSession): Promise<void> {
    const termId = s.tty?.ref ?? null
    if (termId && menusQuiet.has(termId)) return
    if (!termId || s.condition === 'over' || host.isCodex(s)) {
      lastLook.delete(s.ref)
      if (s.dialog || s.loginScreen) host.upsertSession(s.ref, { dialog: null, loginScreen: false })
      return
    }
    // A `claude attach` that drifted is read as a blank screen (learned rule 3).
    const drifted = isAttach(termId) && attachDrifted(termId, s.ref)
    let L: string[]
    if (drifted) {
      L = []
    } else {
      const got = await lines(termId)
      if (got === null) return
      L = got
    }
    const id = s.ref
    const now = Date.now()

    // 1. Tokens.
    if (!drifted && s.condition === 'busy') {
      const box = locateBox(L)
      const sp = box ? readSpinner(box.above) : null
      if (sp && typeof sp.tokens === 'number') host.noteScreenTokens(id, sp.tokens, sp.seconds)
    }
    // 2. The menu.
    const read = drifted ? null : host.readMenu(L)
    // 3. Dialogs on screen.
    if (!drifted) host.noteDialogOnScreen(id, read?.permission ? { command: read.permission.invocation } : null)
    // 4. Sign-in.
    const login = drifted ? false : signingIn(L)
    if (login !== !!s.loginScreen) host.upsertSession(id, { loginScreen: login })
    // 5. Trial ended.
    if (read && host.trialEnded(read.heading) && host.isSubscription(s.backendRef)) host.noteTrialEnded(now, id)
    const sawPermission = !!read?.permission
    // 6. An open approval wins.
    const menu = read && host.pendingApprovals(s) > 0 ? null : read

    if (!menu) {
      // 7. No menu.
      if (s.dialog) {
        const wasPermission = !!s.dialog.permission
        const patch: Record<string, unknown> = { dialog: null }
        if (wasPermission && s.condition === 'your_turn' && host.pendingApprovals(s) === 0) {
          patch.condition = 'busy'
          patch.busyWith = null
        }
        host.upsertSession(id, patch)
      }
    } else if (menu.ref === lastLook.get(id) || menu.ref === s.dialog?.ref) {
      // 8. It held still: it goes on.
      const shown = showing(s, menu, now)
      logFirstPrompt(s, menu)
      const patch: Record<string, unknown> = {}
      if (!sameJson(s.dialog, shown)) patch.dialog = shown
      if (menu.permission && s.condition !== 'your_turn') {
        patch.condition = 'your_turn'
        patch.busyWith = host.maskText(activityOf(shown))
        patch.recentTime = now
      }
      if (Object.keys(patch).length > 0) host.upsertSession(id, patch)
    }
    // 9. This look's menu, for the next.
    lastLook.set(id, read ? read.ref : null)
    // 10. The dialog and its card.
    if (!drifted) {
      const after = host.getSession(id) ?? s
      host.noteTermDialog(id, sawPermission, !!after.dialog?.permission)
    }
  }

  // -------------------------------------------------------------------------
  // Answering a menu

  async function answerMenu(termId: string, menuId: string, pick: MenuPick): Promise<KeysSent> {
    const gone: KeysSent = { ok: false, reason: 'menu_gone' }
    const moved: KeysSent = { ok: false, reason: 'menu_moved' }
    // Never in a terminal that shows another session (learned rule 1).
    if (termDrifted(termId)) return gone
    const readAny = async (): Promise<Dialog | null> => {
      const L = await lines(termId)
      return L ? host.readMenu(L) : null
    }
    const readNow = async (): Promise<Dialog | null> => {
      const m = await readAny()
      return m && m.ref === menuId ? m : null
    }
    const press = (k: string) => H().pressKeys(termId, k)
    const arrow = async (k: string) => {
      press(k)
      await sleep(ARROW_MS)
    }

    let menu = await readNow()
    if (!menu) return gone
    const sid = sessionOfTerm(termId)

    if (pick.move !== undefined || pick.step !== undefined) {
      if (!menu.pages) return moved
      const n = menu.pages.captions.length
      const step = pick.step
      if (step !== undefined && (!Number.isInteger(step) || step < 0 || step > n)) return moved
      if (pick.move !== undefined && pick.move !== -1 && pick.move !== 1) return moved
      if (/^type something/i.test(menu.alternatives[menu.caret]?.caption ?? '')) await arrow(KEY.up)
      if (step === undefined) {
        await arrow(pick.move === -1 ? KEY.left : KEY.right)
      } else {
        for (let i = 0; i < n; i++) await arrow(KEY.left)
        for (let i = 0; i < step; i++) await arrow(KEY.right)
      }
      takeOff(sid)
      return { ok: true }
    }

    if (pick.backOut) {
      press(KEY.esc)
      takeOff(sid)
      return { ok: true }
    }

    if (typeof pick.selection !== 'number' || !Number.isInteger(pick.selection) || !menu.alternatives[pick.selection]) return moved
    const label = menu.alternatives[pick.selection].caption
    const scrolls = menu.beyondShown
    const title = menu.heading
    let target = pick.selection
    let rounds = 0
    while (menu.caret !== target) {
      if (rounds++ >= ANSWER_ROUNDS) return moved
      if (termDrifted(termId)) return gone
      const delta = target - menu.caret
      for (let i = 0; i < Math.abs(delta); i++) await arrow(delta > 0 ? KEY.down : KEY.up)
      await sleep(ROW_MS)
      // A list that scrolls shows other rows, and so reads with another id: the same list is the one
      // with its title still there and the option found by its label. Any other menu: gone.
      const again: Dialog | null = scrolls ? await readAny() : await readNow()
      if (!again || (again.ref !== menuId && (!again.beyondShown || again.heading !== title))) return gone
      menu = again
      if (menu.beyondShown) {
        target = menu.alternatives.findIndex(o => o.caption === label)
        if (target < 0) return moved
      } else if (!menu.alternatives[target]) {
        return moved
      }
    }
    if (termDrifted(termId)) return gone
    press(pick.alternate && menu.alternate ? menu.alternate.field : KEY.enter)

    // A checklist's row stays with its tick changed.
    const row = menu.alternatives[menu.caret]
    if (menu.submit !== null && menu.submit !== undefined && row && row.ticked !== undefined) {
      const was = row.ticked
      const at = menu.caret
      const shownId = menu.ref
      let last: Dialog | null = menu
      for (let i = 0; i < TICK_LOOKS; i++) {
        await sleep(TICK_LOOK_MS)
        const m = await readAny()
        last = m && m.ref === shownId ? m : null
        if (!last) break
        if (last.alternatives[at]?.ticked !== was) break
      }
      if (last && sid) {
        const s = host.getSession(sid)
        if (s) {
          host.upsertSession(sid, { dialog: showing(s, last, Date.now()) })
          lastLook.set(sid, last.ref)
        }
        return { ok: true }
      }
    }
    takeOff(sid)
    return { ok: true }
  }

  /** The menu goes off the session until the next look. */
  function takeOff(sid: string | null): void {
    if (!sid) return
    lastLook.delete(sid)
    const s = host.getSession(sid)
    if (s && s.dialog) host.upsertSession(sid, { dialog: null })
  }

  // -------------------------------------------------------------------------
  // `claude agents` jobs

  function attachDrifted(termId: string, sessionId: string): boolean {
    const info = H().info(termId)
    if (!info) return false
    if (!Array.isArray(info.meta?.args) || info.meta.args[0] !== 'attach') return false
    const title = H().title(termId)
    if (!title) return false
    if (/·\s*claude agents$/.test(title)) return true
    const reg = regOfSession(host.getSession(sessionId))
    const name = typeof reg?.name === 'string' ? reg.name.trim() : ''
    if (!name) return false
    return title !== name
  }

  async function attachAgentsTerm(sessionId: string, cwd: string, job: string, ms: number = ATTACH_MS): Promise<string | null> {
    // 1. A holder it already has.
    const have = H().termOf(sessionId)
    if (have && H().has(have)) {
      if (!attachDrifted(have, sessionId)) return have
      host.log('claude attach holder', have, 'drifted off', first8(sessionId), '(shows', JSON.stringify(H().title(have)) + '): attaching afresh')
      await H().endTermAndWait(have)
    }
    // 2.
    const claude = host.findClaude()
    if (!claude) throw statusError(NOT_INSTALLED, 409)
    // 3.
    const { id } = H().startHolder({
      file: claude, cwd, args: ['attach', job], env: {}, cols: DEFAULT_COLS, rows: DEFAULT_ROWS,
      origin: 'terminal', sessionId, autoTrust: false,
    })
    host.log('attached shared terminal', id, 'to claude agents job', job, 'for', first8(sessionId))
    // 4.
    if (!(await H().waitFor(id, ATTACH_WAIT_FOR_MS))) return null
    H().link()
    // 5.
    const from = Date.now()
    let shown = false
    for (;;) {
      if (!fs.existsSync(metaPathOf(id))) return null
      const L = await lines(id)
      if (L) {
        if (L.some(l => l.trim() !== '')) shown = true
        if (locateBox(L)) return id
      }
      if (shown && regOfSession(host.getSession(sessionId))?.status === 'waiting') return id
      if (Date.now() - from >= ms) break
      await sleep(Math.min(ATTACH_STEP_MS, Math.max(1, ms - (Date.now() - from))))
    }
    // 6.
    return shown && fs.existsSync(metaPathOf(id)) ? id : null
  }

  async function watchHandedBack(sessionId: string): Promise<void> {
    try {
      if (!host.claudeAgentsOn()) return
      const s = host.getSession(sessionId)
      if (!s || s.condition === 'over') return
      const job = host.agentJobOf(sessionId)
      if (!job) return
      if (attaching.has(sessionId)) return
      const have = H().termOf(sessionId)
      if (have && H().has(have) && !attachDrifted(have, sessionId)) return
      attaching.add(sessionId)
      try {
        const id = await attachAgentsTerm(sessionId, s.workFolder, job)
        if (id === null) host.log('claude attach for a handed-back ask of', first8(sessionId), 'didn’t open')
      } catch (e) {
        host.log('claude attach for a handed-back ask failed', e)
      } finally {
        attaching.delete(sessionId)
      }
    } catch (e) {
      try { host.log('claude attach for a handed-back ask failed', e) } catch {}
    }
  }

  function attachWaitingJobs(): void {
    for (const s of host.listSessions()) {
      if (s.condition === 'over') continue
      if (host.pendingApprovals(s) > 0) continue
      if (regOfSession(s)?.status !== 'waiting') continue
      void watchHandedBack(s.ref)
    }
  }

  /**
   * The mode a session comes back in (change 4): the caller's when non-empty; else the source
   * session's (its session record's when a string, else its managed record's) when it's one of
   * COMEBACK_MODES; else `default`. Bypass is never carried over: it must be chosen afresh.
   */
  function comebackMode(given: string | null | undefined, source: string): string {
    if (nonEmpty(given)) return given
    const s = host.getSession(source)?.askMode
    const mode = typeof s === 'string' ? s : host.getManaged(source)?.permissionMode
    return typeof mode === 'string' && COMEBACK_MODES.has(mode) ? mode : 'default'
  }

  async function createAgentsSession(o: CreateAgentsOptions): Promise<string> {
    // 1.
    const claude = host.findClaude()
    if (!claude) throw statusError(NOT_INSTALLED, 409)
    // 2.
    const resumeMode = nonEmpty(o.resume) ? comebackMode(o.permissionMode, o.resume) : null
    const args: string[] = ['--bg']
    if (nonEmpty(o.resume)) args.push('--resume', o.resume)
    if (nonEmpty(o.resume) && nonEmpty(o.name)) args.push('--name', o.name)
    if (nonEmpty(o.model)) args.push('--model', o.model)
    if (resumeMode) args.push('--permission-mode', resumeMode)
    else if (nonEmpty(o.permissionMode)) args.push('--permission-mode', o.permissionMode)
    if (nonEmpty(o.effort)) args.push('--effort', o.effort)
    if (Array.isArray(o.extraArgs)) args.push(...o.extraArgs)
    if (hasWords(o.prompt)) args.push('--', o.prompt)
    const out = String(await host.runClaude(claude, args, o.cwd))
    // 3.
    const m = /backgrounded\s*·\s*([0-9a-f]{8})(?![0-9A-Za-z])/.exec(out)
    if (!m) {
      host.log('claude --bg started nothing:', cut(out.trim(), BG_OUTPUT_MAX))
      throw statusError('Claude Code didn’t start the session in the background.', 409)
    }
    const job = m[1]
    // 4. Its session (learned rule 4).
    let sid: string | null = null
    let blocked = false
    const from = Date.now()
    for (;;) {
      sid = host.sessionOfAgentJob(job)
      if (!sid) {
        const st = host.agentJobState(job)
        if (st && st.state === 'blocked' && nonEmpty(st.sessionId)) {
          sid = st.sessionId
          blocked = true
        }
      }
      if (sid) break
      if (Date.now() - from >= AGENTS_MS) break
      await sleep(AGENTS_STEP_MS)
    }
    if (!sid) throw statusError('The background session didn’t start. Look in claude agents.', 409)
    // 5.
    host.noteAgentJob(sid, job)
    const now = Date.now()
    const base = { workFolder: o.cwd, startedIn: 'tty', condition: 'launching', busyWith: null, pausedAway: false, recentTime: now }
    let rec: LiveSession
    if (nonEmpty(o.resume) && sid === o.resume) {
      rec = host.upsertSession(sid, { ...base, pid: null, askMode: resumeMode })
    } else {
      const fromPrompt = hasWords(o.prompt) ? host.promptTitle(o.prompt) : null
      const patch: Record<string, unknown> = {
        ...base,
        heading: nonEmpty(fromPrompt) ? cut(fromPrompt, TITLE_MAX) : 'New session',
        llm: nonEmpty(o.model) ? o.model : null,
        askMode: resumeMode ?? (nonEmpty(o.permissionMode) ? o.permissionMode : 'default'),
        madeTime: now,
      }
      if (nonEmpty(o.effort)) patch.depth = o.effort
      rec = host.upsertSession(sid, patch)
    }
    host.ensureParsed(rec)
    // 6.
    host.log('started claude agents job', job, 'for', first8(sid), 'in', o.cwd)
    // 7. Blocked on a dialog before its first prompt: attach straight away (the prompt is never typed).
    if (blocked && !attaching.has(sid)) {
      const session = sid
      attaching.add(session)
      host.log('claude agents job', job, 'waits on a dialog before its first prompt: claude attach')
      void (async () => {
        try {
          const id = await attachAgentsTerm(session, o.cwd, job)
          if (id === null) host.log('claude attach for job', job, 'before its first prompt didn’t open')
        } catch (e) {
          host.log('claude attach before a first prompt failed', e)
        } finally {
          attaching.delete(session)
        }
      })()
    }
    // 8.
    return sid
  }

  // -------------------------------------------------------------------------
  // A session in a new shared terminal

  function createSharedSession(o: CreateSharedOptions): string {
    const resume = nonEmpty(o.resume) ? o.resume : null
    const fork = !resume && nonEmpty(o.forkFrom) ? o.forkFrom : null
    // 1.
    if (resume) host.undelete(resume)
    const existing = resume ? host.getSession(resume) : undefined
    const managed = resume ? host.getManaged(resume) : undefined
    // 2. The provider (a deleted one throws).
    const providerId = o.providerId !== undefined ? o.providerId
      : resume ? (managed?.providerId ?? existing?.backendRef ?? undefined) : undefined
    const provider = host.useProvider(providerId)
    const id = resume ?? randomUUID()
    const oldProvider = managed?.providerId ?? existing?.backendRef ?? 'anthropic'
    // A provider given when resuming is a move, even to the same one (change 1).
    const moving = !!resume && o.providerId !== undefined
    // A session that comes back always gets a mode (change 4); a new one only the one given.
    const permissionMode = resume ? comebackMode(o.permissionMode, resume)
      : fork ? comebackMode(o.permissionMode, fork)
      : nonEmpty(o.permissionMode) ? o.permissionMode : null

    // 3. Claude Code's arguments.
    const args: string[] = []
    if (resume) {
      // --resume only when there is a transcript file to resume from (change 1).
      if (fileExists(existing?.transcriptPath)) args.push('--resume', resume)
      else args.push('--session-id', resume)
    } else if (fork) {
      args.push('--resume', fork, '--fork-session', '--session-id', id)
    } else {
      args.push('--session-id', id)
    }
    if (nonEmpty(o.model)) args.push('--model', o.model)
    if (permissionMode) args.push('--permission-mode', permissionMode)
    if (nonEmpty(o.effort)) {
      args.push('--effort', o.effort)
    } else if ((o.effort === undefined || o.effort === null) && resume) {
      const last = existing?.depth ?? managed?.effort
      if (provider.builtIn && host.isClaudeEffort(last)) args.push('--effort', last)
    }
    const context = nonEmpty(o.context) ? o.context : resume && nonEmpty(managed?.context) ? managed.context : null
    if (context) args.push('--append-system-prompt', context)
    if (Array.isArray(o.extraArgs)) args.push(...o.extraArgs)
    if (hasWords(o.prompt)) args.push('--', o.prompt)

    // 4. Its title.
    const fromPrompt = hasWords(o.prompt) ? host.promptTitle(o.prompt) : null
    const title = cut(nonEmpty(o.title) ? o.title : nonEmpty(fromPrompt) ? fromPrompt : 'New session', TITLE_MAX)

    // 5. The managed record.
    const now = Date.now()
    if (!resume) {
      const m: Managed = {
        id, cwd: o.cwd, providerId: provider.id, model: nonEmpty(o.model) ? o.model : null,
        permissionMode: permissionMode ?? 'default', createdAt: now, title, engine: 'term',
      }
      if (nonEmpty(o.effort)) m.effort = o.effort
      if (nonEmpty(o.context)) m.context = o.context
      host.saveManaged(m)
    } else if (moving) {
      if (managed) {
        host.saveManaged({ ...managed, providerId: provider.id, model: null, engine: 'term', providerAt: now, providerFrom: oldProvider })
      } else {
        const m: Managed = {
          id, cwd: o.cwd, providerId: provider.id, model: null, permissionMode: 'default',
          createdAt: typeof existing?.madeTime === 'number' ? existing.madeTime : now,
          engine: 'term', providerAt: now, providerFrom: oldProvider,
        }
        if (typeof existing?.heading === 'string') m.title = existing.heading
        host.saveManaged(m)
      }
    }

    // 6. Start it.
    // The session's own word (`startedIn`) on the session; the holders' own word (`origin`) for the holder.
    const startedIn = existing?.startedIn === 'tty' || existing?.startedIn === 'this_app' ? existing.startedIn : 'this_app'
    const origin = startedIn === 'tty' ? 'terminal' : 'hypernova'
    const termId = H().startTermSession({ sessionId: id, cwd: o.cwd, args, env: host.providerEnv(provider), origin })
    started.set(id, termId)

    // 7. The session.
    const patch: Record<string, unknown> = {
      workFolder: o.cwd, startedIn, condition: 'launching', busyWith: null, pausedAway: false, recentTime: now,
    }
    if (resume) {
      patch.pid = null
      patch.askMode = permissionMode
      if (moving) {
        patch.backendRef = provider.id
        patch.llm = null
        patch.heldUp = null
      }
    } else {
      patch.heading = title
      patch.backendRef = provider.id
      patch.llm = nonEmpty(o.model) ? o.model : null
      patch.askMode = permissionMode ?? 'default'
      patch.madeTime = now
      if (nonEmpty(o.effort)) patch.depth = o.effort
    }
    const rec = host.upsertSession(id, patch)
    host.ensureParsed(rec)
    return id
  }

  return {
    typeInto,
    unqueue,
    switchTermMode,
    drawnForTyping,
    watchMenus,
    menusQuiet,
    answerMenu,
    attachDrifted,
    attachAgentsTerm,
    watchHandedBack,
    attachWaitingJobs,
    createAgentsSession,
    createSharedSession,
    startedTerm: (sessionId: string) => started.get(sessionId) ?? null,
  }
}
