// `hypernova isolated token --setup` (docs/LINUX.md, "The commands"; docs/SECURITY-MODEL.md, risk 28): `claude
// setup-token` in a pseudo-terminal of this process's own, relayed to the person's terminal both ways, so they see its
// sign-in link and answer its prompts as usual. A headless terminal (the one the shared terminals' holder keeps) mirrors
// what it draws; the token is read off the mirror and stored as `hypernova isolated token` stores it (token.ts).
//
// The token lives only in this process: the child's output, the mirror and a string. It is never put in a file but its
// own, a log, an argument list or another process's environment. From the moment the mirror shows the token screen
// (its heading or the token's prefix), the child's bytes stop reaching the person's terminal; its screen is redrawn
// from the mirror instead, the token cut to its first SHOWN characters and `…`. A screen this doesn't recognise as the
// token screen is shown as it is at the end, so the person can still take the two-step way.
//
// The token's shape is Claude Code's own rule for its OAuth tokens (a secret-scanning pattern in the binary):
// `sk-ant-oat` and two digits, `-`, then 20 or more of A-Z a-z 0-9 _ -. Its screen's headings are the binary's strings
// ("Your OAuth token (valid for", "Store this token securely"). The screen itself takes a real sign-in to see, so
// where the token sits between the headings is unproven: the reader wants it alone between them, in one row or in
// rows of its own one after another, and stores nothing otherwise.
import { createRequire } from 'node:module'
import { locateClaude } from '../util.ts'
import { storeToken } from './token.ts'

/** Claude Code's OAuth token. */
export const TOKEN_SHAPE = /^sk-ant-oat\d{2}-[A-Za-z0-9_-]{20,}$/
/** How much of the token the relayed screen still shows: `sk-ant-oat01-` and four more. */
export const SHOWN = 17
// The terminal modes setup-token may have turned on, back off: keys, paste, focus, the mouse, the cursor, colours. (hn.ts
// has the same list, but importing it here would wait on itself when this runs inside `hn isolated`.)
const RESET_MODES = '\x1b[<u\x1b[>4;0m\x1b[?2004l\x1b[?1004l\x1b[?1000l\x1b[?1002l\x1b[?1003l\x1b[?1006l\x1b[?2031l\x1b[?25h\x1b[0m'
const HEADING = 'Your OAuth token'
const FOOTING = 'Store this token securely'
const PIECE = /^[A-Za-z0-9_-]+$/
const PREFIX = /sk-ant-[A-Za-z0-9_-]*/g
/** A box's sides, which a row may have round what it holds. */
const EDGES = /^[\s│┃║]+|[\s│┃║]+$/g

export const TWO_STEP =
  'The two-step way: run claude setup-token, then hypernova isolated token, and paste the token it printed.'

const bare = (row: string): string => row.replace(EDGES, '')

/** The token on setup-token's last screen, as [rows] of text: the one alone between its two headings; else null. */
export function readSetupToken(rows: string[]): string | null {
  let head = -1
  for (let i = rows.length - 1; i >= 0 && head < 0; i--) if (rows[i].includes(HEADING)) head = i
  if (head < 0) return null
  let foot = -1
  for (let i = head + 1; i < rows.length && foot < 0; i++) if (rows[i].includes(FOOTING)) foot = i
  if (foot < 0) return null
  const pieces: string[] = []
  const after = rows[head].slice(rows[head].indexOf(HEADING) + HEADING.length)
  const colon = after.indexOf(':')
  const onHeading = colon < 0 ? '' : bare(after.slice(colon + 1))
  if (onHeading !== '') pieces.push(onHeading)
  // Rows of it one after another, blank rows only before and after.
  let state: 'before' | 'in' | 'after' = onHeading === '' ? 'before' : 'in'
  for (let i = head + 1; i < foot; i++) {
    const r = bare(rows[i])
    if (r === '') {
      if (state === 'in') state = 'after'
      continue
    }
    if (state === 'after' || !PIECE.test(r)) return null
    pieces.push(r)
    state = 'in'
  }
  const token = pieces.join('')
  return token.length <= 4096 && TOKEN_SHAPE.test(token) ? token : null
}

/**
 * [rows] with every `sk-ant-` run cut to its first SHOWN characters and `…`, and the rows that carry on from one (each
 * nothing but token characters, straight after it) blanked. Each row keeps its width, so the screen keeps its shape.
 */
export function maskRows(rows: string[]): string[] {
  const out = rows.slice()
  for (let i = 0; i < out.length; i++) {
    let carries = false
    let dotsDue = false
    out[i] = out[i].replace(PREFIX, (m, at: number) => {
      carries = bare(out[i].slice(at + m.length)) === ''
      dotsDue = m.length <= SHOWN
      return m.length <= SHOWN ? m : `${m.slice(0, SHOWN)}…`.padEnd(m.length)
    })
    if (!carries) continue
    for (let j = i + 1; j < out.length; j++) {
      const r = bare(out[j])
      if (r === '' || !PIECE.test(r)) break
      const at = out[j].indexOf(r)
      out[j] = out[j].slice(0, at) + (dotsDue ? '…'.padEnd(r.length) : ' '.repeat(r.length)) + out[j].slice(at + r.length)
      dotsDue = false
      i = j
    }
  }
  return out
}

type Pty = {
  onData(cb: (d: string) => void): unknown
  onExit(cb: (e: { exitCode: number; signal?: number }) => void): unknown
  write(d: string): void
  resize(cols: number, rows: number): void
  kill(signal?: string): void
}
type Line = { translateToString(trimRight?: boolean): string }
type Mirror = {
  buffer: { active: { length: number; viewportY: number; cursorX: number; cursorY: number; getLine(y: number): Line | undefined } }
  write(d: string, cb?: () => void): void
  resize(cols: number, rows: number): void
  dispose(): void
}

function lines(m: Mirror, from: number, to: number): string[] {
  const out: string[] = []
  for (let y = from; y < to; y++) out.push(m.buffer.active.getLine(y)?.translateToString(true) ?? '')
  return out
}
const allRows = (m: Mirror): string[] => lines(m, 0, m.buffer.active.length)
const shown = (m: Mirror, height: number): string[] => lines(m, m.buffer.active.viewportY, m.buffer.active.viewportY + height)

/** Whether the mirror shows the token screen, or what may be the start of a token. */
const tokenScreen = (m: Mirror): boolean => allRows(m).some((r) => r.includes(HEADING) || r.includes('sk-ant'))

/** The screen as the mirror has it, in plain text, masked unless [plain]; the cursor where the mirror has it. */
function redraw(m: Mirror, height: number, plain: boolean): string {
  const rows = plain ? shown(m, height) : maskRows(shown(m, height))
  let s = '\x1b[?25l\x1b[0m'
  rows.forEach((r, y) => (s += `\x1b[${y + 1};1H\x1b[2K${r}`))
  return s + `\x1b[${m.buffer.active.cursorY + 1};${m.buffer.active.cursorX + 1}H`
}

export type SetupIo = { stdin: NodeJS.ReadStream; stdout: NodeJS.WriteStream; stderr: NodeJS.WriteStream }

/** Runs `claude setup-token` here and stores the token it prints; the exit code. */
export async function setupToken(io: SetupIo = { stdin: process.stdin, stdout: process.stdout, stderr: process.stderr }): Promise<number> {
  const { stdin, stdout, stderr } = io
  if (!stdin.isTTY || !stdout.isTTY) {
    stderr.write(`--setup needs a terminal: it runs claude setup-token, which asks you to sign in.\n${TWO_STEP}\n`)
    return 2
  }
  const claude = locateClaude()
  if (!claude) {
    stderr.write('Claude Code isn’t installed here, so there’s no claude setup-token to run.\n')
    return 1
  }
  const require = createRequire(import.meta.url)
  const pty = require('node-pty') as { spawn(file: string, args: string[], o: Record<string, unknown>): Pty }
  const { Terminal } = require('@xterm/headless') as { Terminal: new (o: Record<string, unknown>) => Mirror }
  let cols = stdout.columns || 80
  let height = stdout.rows || 24
  const mirror = new Terminal({ cols, rows: height, scrollback: 1000, allowProposedApi: true })
  const child = pty.spawn(claude, ['setup-token'], {
    name: process.env.TERM || 'xterm-256color', cols, rows: height, cwd: process.cwd(), env: process.env,
  })

  let holding = false
  let timer: NodeJS.Timeout | null = null
  const later = () => {
    if (timer) clearTimeout(timer)
    timer = setTimeout(() => stdout.write(redraw(mirror, height, false)), 60)
  }
  child.onData((d) => mirror.write(d, () => {
    if (!holding && tokenScreen(mirror)) holding = true
    if (holding) later()
    else stdout.write(d)
  }))

  const keys = (k: string) => child.write(k)
  const resized = () => {
    cols = stdout.columns || cols
    height = stdout.rows || height
    try { child.resize(cols, height) } catch {}
    mirror.resize(cols, height)
    if (holding) later()
  }
  const hangUp = () => { try { child.kill('SIGHUP') } catch {} }
  stdin.setRawMode(true)
  stdin.setEncoding('utf8')
  stdin.on('data', keys)
  stdin.resume()
  stdout.on('resize', resized)
  process.on('SIGHUP', hangUp)
  process.on('SIGTERM', hangUp)

  await new Promise<void>((done) => child.onExit(() => mirror.write('', () => done())))
  if (timer) clearTimeout(timer)
  stdin.off('data', keys)
  stdout.off('resize', resized)
  process.off('SIGHUP', hangUp)
  process.off('SIGTERM', hangUp)
  try { stdin.setRawMode(false) } catch {}
  stdin.pause()

  const token = readSetupToken(allRows(mirror))
  // Recognised, the screen keeps the mask; not, it's shown as it is, so the token can still be pasted by hand.
  if (holding) stdout.write(redraw(mirror, height, token === null))
  mirror.dispose()
  stdout.write(`${RESET_MODES}\r\n`)
  if (token === null) {
    stderr.write(`No token was seen, so none was stored.\n${TWO_STEP}\n`)
    return 1
  }
  storeToken(token)
  stdout.write('Stored. Isolated sessions will use it.\n')
  return 0
}
