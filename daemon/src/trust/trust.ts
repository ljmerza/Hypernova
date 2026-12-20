// A folder Claude Code hasn't trusted (docs/PROTOCOL.md, "A folder Claude Code hasn't trusted"). A `claude --bg` job
// has no screen to ask Claude Code's trust question on, so it refuses such a folder. Here: that refusal as the question
// a client shows, and, once the person has said Yes, the answer given the way they would give it: a one-off plain
// `claude` in a hidden shared terminal in that folder, its trust question read off the screen and answered Yes, then
// Ctrl+C twice. Nothing is typed into it and no turn is made, so nothing reaches a provider.
//
// The rules this file keeps (test/trust/trust.test.ts, test/folder-trust-e2e.test.ts):
//   1. Only the folder asked is trusted, never a folder above it: a folder inside a git repository whose root is above
//      it is refused (Claude Code would trust the whole repository), and so is any question but the plain one for
//      exactly that folder (the repository's, or the home folder's that lasts one session).
//   2. Hypernova never trusts the home folder or a folder above it, Claude Code's or Hypernova's own folders, or a
//      folder holding keys: `refusedWhy` says which (the folders isolated sessions refuse).
//   3. The one-off runs with every hook off, no MCP server and the user's own API key helper (or none), so nothing
//      of the folder's own runs while it asks; the session that starts afterwards runs as any session there would.
//   4. The keys pressed are Down (to reach Yes), Enter on the line that says exactly "Yes, I trust this folder", and
//      Ctrl+C; the terminal is always ended before `trust` returns.
//   5. Trusted means read back: Claude Code's own file says that folder itself is trusted.
import { randomUUID } from 'node:crypto'
import { dirname, join } from 'node:path'

export type ScreenText = { text: string }

export type TrustHost = {
  /** The Claude Code program, or null when there is none. */
  findClaude(): string | null
  /** Why Hypernova won't trust [folder] (rule 2), in words for a person; null when it may. */
  refusedWhy(folder: string): string | null
  /** Claude Code's own file says [folder] itself (not a folder above it) has had its trust question answered Yes. */
  trustedHere(folder: string): Promise<boolean>
  /** Claude Code counts [folder] trusted: it, or a folder above it. Not what decides a `claude --bg` start: that counts only the folder's own entry (`trustedHere`), 2.1.353. */
  trusted(folder: string): Promise<boolean>
  /** A file or folder is at [path] (a `.git` file counts: a worktree's). */
  exists(path: string): boolean
  /** The flags of a process that isn't a person's session (rule 3). */
  guardFlags(): string[]
  /** Variables added to the owner's environment. */
  env(): Record<string, string>
  /** "server", "Mac": what the words call this machine. */
  machine: string
  newTerminalId(): string
  /** Starts a hidden shared terminal that answers nothing itself. The process id, or null. */
  startTerminal(o: { id: string; cwd: string; file: string; args: string[]; extraEnv: Record<string, string>; cols: number; rows: number }): number | null
  linkTerminal(id: string): void
  terminalScreen(id: string): Promise<ScreenText | null>
  terminalAlive(id: string, pid: number | null): boolean
  pressKeys(id: string, keys: string): void
  endTerminal(id: string): Promise<boolean>
  killProcess(pid: number): void
  /** Claude Code's input box, if these lines show it (non-null: it's there). */
  inputBox(lines: string[]): unknown
  /** The session [id] is the one-off's: never listed as a person's session while [on]. */
  quiet(id: string, on: boolean): void
  log(...parts: unknown[]): void
}

export type TrustClock = { now(): number; sleep(ms: number): Promise<void> }

/** A refusal the routes answer as `{refusal: {cause, sentence, ...extra}}`. */
export type TrustRefusal = Error & { status: number; code: string; extra?: Record<string, unknown> }

/**
 * What Claude Code's trust question says trusting means, word for word as Claude Code 2.1.353 draws it
 * (test/fixtures/trust-screens/folder-2.1.353.txt, recorded 2026-12-20). The client shows these with the folder's path.
 */
export const TRUST_WORDS: readonly string[] = Object.freeze(['Files here can run code without asking.'])

/**
 * The same as Claude Code 2.1.337 to 2.1.352 drew it (test/fixtures/trust-screens/folder.txt): an older Claude Code's
 * question is still read and answered, since a server's Claude Code and its apps update at different times. It is
 * Claude Code's plain question for the folder alone either way; only its words changed.
 */
export const TRUST_WORDS_2_1_337: readonly string[] = Object.freeze([
  'Quick safety check: Is this a project you created or one you trust? (Like your own code, a well-known open source project, or work from your team). If not, take a moment to review what\'s in this folder first.',
  'Claude Code\'ll be able to read, edit, and execute files here.',
])

/** What `claude --bg` prints for a folder it hasn't trusted (measured on 2.1.337). */
const NOT_TRUSTED = /\bWorkspace not trusted\b/
const YES_WORDS = 'Yes, I trust this folder'
const YES_LINE = /^\s*(?:❯\s+)?(?:\d+\.\s+)?Yes, I trust this folder\s*$/u
const YES_PICKED = /^\s*❯\s+(?:\d+\.\s+)?Yes, I trust this folder\s*$/u
const DOWN = '\x1b[B'
const ENTER = '\r'
const CTRL_C = '\x03'

export const TRUST_COLS = 200
export const TRUST_ROWS = 50
/** How long Claude Code may take to draw its question, or its input box when the folder is already trusted. */
const ASK_WAIT_MS = 30_000
const LOOK_MS = 250
/** After the question is drawn, before the first key: it takes keys only once it has settled. */
const SETTLE_MS = 800
const MOVES = 4
const MOVE_MS = 300
/** How long Claude Code may take to write the answer to its file. */
const SAVED_WAIT_MS = 10_000
const CTRL_C_GAP_MS = 600
const EXIT_WAIT_MS = 5_000

const realClock: TrustClock = { now: () => Date.now(), sleep: (ms) => new Promise((done) => setTimeout(done, ms)) }

function refusal(status: number, code: string, sentence: string, extra?: Record<string, unknown>): TrustRefusal {
  const e = new Error(sentence) as TrustRefusal
  e.status = status
  e.code = code
  if (extra) e.extra = extra
  return e
}

/** The git repository [folder] is inside, when its root is a folder above it; null when [folder] is a root or in none. */
export function repositoryAbove(folder: string, exists: (path: string) => boolean): string | null {
  if (exists(join(folder, '.git'))) return null
  for (let d = dirname(folder); ; d = dirname(d)) {
    if (exists(join(d, '.git'))) return d
    if (dirname(d) === d) return null
  }
}

export type TrustScreen =
  /** The plain question, for exactly the folder asked; [picked]: Yes is under the cursor. */
  | { kind: 'folder'; picked: boolean }
  /** Claude Code's question for a folder inside a repository: Yes would trust the whole repository. */
  | { kind: 'repository' }
  /** The home folder's question: Yes lasts for that session only. */
  | { kind: 'session_only' }
  /** A trust question for another folder, or one that reads differently. */
  | { kind: 'other' }
  /** No trust question on the screen. */
  | { kind: 'none' }

/** Claude Code 2.1.353's headings: the folder's own question, and the ones that trust a repository (and a home folder). */
const HEADING = /^Trust this (?:folder|repository|repository and your home folder)\?$/
const FOLDER_HEADING = 'Trust this folder?'

/**
 * Claude Code 2.1.353's question (test/fixtures/trust-screens/*-2.1.353.txt): its heading at [h], the folder on the
 * lines after it (wrapped when long), then one warning with a docs link, and No and Yes, the menu starting on No.
 */
function readTrustScreen353(lines: string[], h: number, folder: string): TrustScreen {
  if (lines[h]!.trim() !== FOLDER_HEADING) return { kind: 'repository' }
  const w = lines.findIndex((l, i) => i > h && l.trim().startsWith(TRUST_WORDS[0]!))
  if (w < 0) return { kind: 'other' }
  const path = lines.slice(h + 1, w).map((l) => l.trim()).join('')
  if (path !== folder) return { kind: 'other' }
  const yes = lines.filter((l) => YES_LINE.test(l))
  if (yes.length !== 1) return { kind: 'other' }
  const flat = lines.slice(h).join(' ').replace(/\s+/g, ' ')
  if (!TRUST_WORDS.every((words) => flat.includes(words.replace(/\s+/g, ' ')))) return { kind: 'other' }
  return { kind: 'folder', picked: YES_PICKED.test(yes[0]!) }
}

/** Reads Claude Code's trust question off [lines] (test/fixtures/trust-screens/) for [folder]: 2.1.353's, else 2.1.337's. */
export function readTrustScreen(lines: string[], folder: string): TrustScreen {
  const h = lines.findIndex((l) => HEADING.test(l.trim()))
  if (h >= 0) return readTrustScreen353(lines, h, folder)
  const at = lines.findIndex((l) => l.trim() === 'Accessing workspace:')
  if (at < 0) return { kind: 'none' }
  const flat = lines.slice(at).join(' ').replace(/\s+/g, ' ')
  if (/\bpart of the repository at\b/.test(flat) || /\band its repository\b/.test(flat)) return { kind: 'repository' }
  if (/\blasts for this session only\b/.test(flat)) return { kind: 'session_only' }
  const q = lines.findIndex((l, i) => i > at && l.trim().startsWith('Quick safety check:'))
  if (q < 0) return { kind: 'other' }
  // A long path wraps: its lines, put back together, must be the folder exactly.
  const path = lines.slice(at + 1, q).map((l) => l.trim()).join('')
  if (path !== folder) return { kind: 'other' }
  const yes = lines.filter((l) => YES_LINE.test(l))
  if (yes.length !== 1) return { kind: 'other' }
  // The words the client showed the person: a question that reads differently isn't the one they said Yes to.
  if (!TRUST_WORDS_2_1_337.every((w) => flat.includes(w.replace(/\s+/g, ' ')))) return { kind: 'other' }
  return { kind: 'folder', picked: YES_PICKED.test(yes[0]!) }
}

export type FolderTrust = {
  /**
   * The refusal for a `claude --bg` in [cwd] that printed [output], when it says the folder isn't trusted; else null.
   * [shown] is the folder as the client named it (its `directory`), [cwd] by default.
   */
  refusalOf(output: string, cwd: string, shown?: string): TrustRefusal | null
  /** Why Hypernova won't trust [folder] as a refusal, or null when it may (rules 1 and 2). */
  blocked(folder: string): TrustRefusal | null
  /** Trusts [folder] as the person's Yes to Claude Code's question would; throws a refusal when it can't. */
  trust(folder: string): Promise<void>
}

export function openFolderTrust(host: TrustHost, clock: TrustClock = realClock): FolderTrust {
  const running = new Map<string, Promise<void>>()
  const runClaudeHere = (folder: string) =>
    `Run claude in ${folder} on the ${host.machine} once and answer its question there, then start the session again.`

  function blocked(folder: string): TrustRefusal | null {
    const why = host.refusedWhy(folder)
    if (why) return refusal(409, 'trust_refused', `Hypernova won’t trust this folder for you: ${why} ${runClaudeHere(folder)}`)
    const root = repositoryAbove(folder, host.exists)
    if (root) {
      return refusal(409, 'trust_refused',
        `Hypernova won’t trust this folder for you: it’s part of the repository at ${root}, and Claude Code would trust the whole repository. ${runClaudeHere(folder)}`)
    }
    return null
  }

  function refusalOf(output: string, cwd: string, shown: string = cwd): TrustRefusal | null {
    if (!NOT_TRUSTED.test(output)) return null
    return blocked(cwd) ?? refusal(409, 'folder_untrusted', 'Claude Code hasn’t been told to trust this folder yet, so it won’t start a session in it in the background.', {
      directory: shown,
      caution: [...TRUST_WORDS],
    })
  }

  async function oneOff(folder: string): Promise<void> {
    const file = host.findClaude()
    if (!file) throw refusal(409, 'claude_missing', `Claude Code isn’t installed on this ${host.machine}.`)
    const id = host.newTerminalId()
    const sessionId = randomUUID()
    host.quiet(sessionId, true)
    let pid: number | null = null
    let answered = false
    try {
      pid = host.startTerminal({
        id, cwd: folder, file, args: [...host.guardFlags(), '--session-id', sessionId], extraEnv: host.env(), cols: TRUST_COLS, rows: TRUST_ROWS,
      })
      host.log('trust: asking Claude Code in', folder, 'in hidden terminal', id)
      const asked = await waitForQuestion(id, pid, folder)
      if (asked === 'trusted') {
        host.log('trust: Claude Code already trusts', folder)
        return
      }
      await clock.sleep(SETTLE_MS)
      answered = await answerYes(id, pid, folder)
      if (!answered) throw refusal(409, 'trust_failed', 'Claude Code’s question changed before it could be answered, so nothing was trusted or started.')
      const from = clock.now()
      while (!(await host.trustedHere(folder)) && clock.now() - from < SAVED_WAIT_MS) await clock.sleep(LOOK_MS)
      if (!(await host.trustedHere(folder))) throw refusal(409, 'trust_failed', 'Claude Code didn’t save the answer, so nothing was started. Try again in a moment.')
      host.log('trust: Claude Code now trusts', folder)
    } finally {
      await end(id, pid)
      host.quiet(sessionId, false)
    }
  }

  /** 'asked' once the plain question for [folder] is on the screen, 'trusted' when the input box came first; else throws. */
  async function waitForQuestion(id: string, pid: number | null, folder: string): Promise<'asked' | 'trusted'> {
    const deadline = clock.now() + ASK_WAIT_MS
    for (;;) {
      host.linkTerminal(id)
      const shot = await host.terminalScreen(id)
      if (shot === null) {
        if (!host.terminalAlive(id, pid)) throw refusal(409, 'trust_failed', 'Claude Code ended before it asked, so nothing was trusted or started.')
      } else {
        const lines = shot.text.split('\n')
        const seen = readTrustScreen(lines, folder)
        if (seen.kind === 'folder') return 'asked'
        if (seen.kind !== 'none') {
          host.log('trust: Claude Code asked something else in', folder, `(${seen.kind}); left it unanswered`)
          throw refusal(409, 'trust_refused', 'Claude Code’s question wasn’t the one for this folder alone, so Hypernova didn’t answer it. Nothing was trusted or started.')
        }
        if (host.inputBox(lines) != null && (await host.trustedHere(folder))) return 'trusted'
      }
      if (clock.now() >= deadline) throw refusal(409, 'trust_failed', 'Claude Code didn’t ask whether to trust this folder in time, so nothing was trusted or started.')
      await clock.sleep(LOOK_MS)
    }
  }

  /** Moves to Yes and presses Enter on it, reading the screen before each key; false when it isn't there to press. */
  async function answerYes(id: string, pid: number | null, folder: string): Promise<boolean> {
    for (let i = 0; i <= MOVES; i++) {
      const shot = await host.terminalScreen(id)
      if (shot === null) return false
      const seen = readTrustScreen(shot.text.split('\n'), folder)
      if (seen.kind !== 'folder') return false
      if (seen.picked) {
        host.pressKeys(id, ENTER)
        host.log('trust: answered', JSON.stringify(YES_WORDS), 'in', folder)
        return true
      }
      if (i === MOVES || !host.terminalAlive(id, pid)) return false
      host.pressKeys(id, DOWN)
      await clock.sleep(MOVE_MS)
    }
    return false
  }

  async function end(id: string, pid: number | null): Promise<void> {
    try {
      host.pressKeys(id, CTRL_C)
      await clock.sleep(CTRL_C_GAP_MS)
      host.pressKeys(id, CTRL_C)
    } catch (e) {
      host.log('trust: Ctrl+C failed', e)
    }
    const from = clock.now()
    while (host.terminalAlive(id, pid) && clock.now() - from < EXIT_WAIT_MS) await clock.sleep(LOOK_MS)
    if (!host.terminalAlive(id, pid)) return
    let ended = false
    try {
      ended = await host.endTerminal(id)
    } catch (e) {
      host.log('trust: ending the terminal failed', e)
    }
    if (!ended && pid !== null) host.killProcess(pid)
  }

  function trust(folder: string): Promise<void> {
    const no = blocked(folder)
    if (no) return Promise.reject(no)
    const was = running.get(folder)
    if (was) return was
    const p = (async () => {
      if (await host.trustedHere(folder)) return
      await oneOff(folder)
    })().finally(() => running.delete(folder))
    running.set(folder, p)
    return p
  }

  return { refusalOf, blocked, trust }
}
