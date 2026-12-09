// Claude Code's /mcp as plain text (2.1.317, real screens in test/fixtures/mcp-screens). mcp-session.ts opens it in a
// session's shared terminal, the only way to ask a running terminal session about its own connections.
//
// A server's page also prints its whole command or URL and the path of its config file, so nothing here keeps a line it
// doesn't recognise: a row gives a name, a status and a count; a page gives its status, its options' words and, from 2.1.329,
// the "Server message" a remote server sent as it refused the connection (test/fixtures/mcp-screens/v329-*), masked.
//
//   Manage MCP servers
//   7 servers
//     Project MCPs (/path/.mcp.json)
//   ❯ ✔ projsrv     1 tool
//     Local MCPs (/path/.claude.json [project: /path])
//     ✘ broken
//     … slowstart
//     ⚠ webauth     needs authentication
//     ◯ off
//     ↓ 17 more
//
// 2.1.327 (test/fixtures/mcp-screens/v327-*) titles the list "MCP servers", draws a page's options unnumbered with a Back
// entry last, says "Esc to go back", and words its typed answers anew (mcpHits). Both shapes are read.
import { maskText } from './mcp-view.ts'

export type McpRowStatus = 'connected' | 'failed' | 'needs-auth' | 'pending' | 'disabled'
export type McpScreenRow = { name: string; status: McpRowStatus; source: string; toolCount: number | null; /** The screen was too narrow for the whole name. */ cut: boolean; cursor: boolean }
export type McpListScreen = { rows: McpScreenRow[]; total: number | null; moreBelow: number; moreAbove: number }
/** [message]: the page's "Server message" (2.1.329), whole and masked; absent on a page without that row. */
export type McpPageScreen = { status: McpRowStatus | null; options: string[]; cursor: number; message?: string }
export type McpToolLine = { name: string; cut: boolean; cursor: boolean; readOnly?: boolean; destructive?: boolean; openWorld?: boolean }
export type McpToolsScreen = { tools: McpToolLine[]; total: number | null; moreBelow: number; moreAbove: number }

const GLYPHS: Record<string, McpRowStatus> = { '✔': 'connected', '✘': 'failed', '⚠': 'needs-auth', '…': 'pending', '◯': 'disabled' }
const ROW = /^\s*(❯\s+)?([✔✘⚠…◯])\s+(\S.*?)\s*$/u
const SECTION = /^\s*(Active agent|Agent|Built-in|Enterprise|Local|Managed|Project|User) MCPs\b/
const ORIGIN_KINDS: Record<string, string> = { 'Active agent': 'agent', Agent: 'agent', 'Built-in': 'builtin', Enterprise: 'managed', Local: 'local', Managed: 'managed', Project: 'project', User: 'user' }
const CUT = '…'
const moreOf = (line: string, arrow: '↓' | '↑') => {
  const m = new RegExp(`^\\s*${arrow}\\s*(\\d+) more\\s*$`).exec(line)
  return m ? Number(m[1]) : 0
}

/**
 * Where the list's title is: "Manage MCP servers" up to 2.1.326, "MCP servers" from 2.1.327, which only counts with its
 * server count under it and its keys' line below (a reconnect's progress has the same title and count, and no keys).
 * The keys' line has "↑/↓ to navigate" only with more than one server; "Enter to view" is there either way, "enter to
 * view" from 2.1.341, which writes its key hints in lower case (test/fixtures/mcp-screens/v341-*).
 * The last one on the screen, since the dialog is drawn under the conversation.
 */
function listTitle(lines: string[]): number {
  for (let i = lines.length - 1; i >= 0; i--) {
    const l = lines[i]!
    if (/^\s*Manage MCP servers\s*$/.test(l)) return i
    if (/^\s*MCP servers\s*$/.test(l) && /^\s*\d+ servers?\s*$/.test(lines[i + 1] ?? '') && lines.slice(i + 2).some((n) => /\bto navigate\b|\benter to view\b/i.test(n))) return i
  }
  return -1
}

/** The list of servers on [text], or null when it isn't showing it. */
export function readMcpList(text: string): McpListScreen | null {
  const lines = text.split('\n')
  const at = listTitle(lines)
  if (at < 0) return null
  const rows: McpScreenRow[] = []
  let source = 'unknown'
  let total: number | null = null
  let moreBelow = 0
  let moreAbove = 0
  for (const line of lines.slice(at + 1)) {
    const count = /^\s*(\d+) servers?\s*$/.exec(line)
    if (count) {
      total = Number(count[1])
      continue
    }
    const section = SECTION.exec(line)
    if (section) {
      source = ORIGIN_KINDS[section[1]!] ?? 'unknown'
      continue
    }
    moreBelow = moreOf(line, '↓') || moreBelow
    moreAbove = moreOf(line, '↑') || moreAbove
    const m = ROW.exec(line)
    if (!m) continue
    const [name, trail] = m[3]!.split(/\s{2,}/)
    const tools = /^(\d+) tools?$/.exec(trail ?? '')
    rows.push({ name: name!, status: GLYPHS[m[2]!]!, source, toolCount: tools ? Number(tools[1]) : null, cut: name!.endsWith(CUT), cursor: !!m[1] })
  }
  return { rows, total, moreBelow, moreAbove }
}

/** `/mcp` with nothing to manage says so and opens nothing: "No MCP servers configured." up to 2.1.326, "No MCP servers loaded." from 2.1.327. */
const NONE = /No MCP servers (?:configured|loaded)\./g
export const noMcpServers = (text: string) => noMcpServersCount(text) > 0
/** How many times [text] says so: an older one can still be on the screen. */
export const noMcpServersCount = (text: string) => (text.match(NONE) ?? []).length

/** Each sub-screen's way back: "Esc to back" up to 2.1.326, "Esc to go back" from 2.1.327, "esc to go back" from 2.1.341. */
const BACK = /\besc to (?:go )?back\b/i
/** An option's words: never a path, an address, a setting or a token's punctuation. */
const OPTION = /^[A-Za-z][A-Za-z0-9 '’()-]{0,59}$/

/**
 * 2.1.327's options: no numbers, so they're the run of lines at the cursor's own indent, above and below it. The
 * page's labelled lines sit further left and what wraps from them further right, so neither joins the run.
 */
function unnumbered(lines: string[]): { options: string[]; cursor: number } {
  const c = lines.findIndex((l) => /^\s*❯\s+\S/u.test(l))
  if (c < 0) return { options: [], cursor: -1 }
  const m = /^(\s*❯\s+)(\S.*?)\s*$/u.exec(lines[c]!)!
  const indent = [...m[1]!].length
  const at = (l: string | undefined) => {
    const o = l === undefined ? null : new RegExp(`^ {${indent}}(\\S.*?)\\s*$`).exec(l)
    return o && OPTION.test(o[1]!) ? o[1]! : null
  }
  if (!OPTION.test(m[2]!)) return { options: [], cursor: -1 }
  const above: string[] = []
  for (let i = c - 1, o = at(lines[i]); o !== null; o = at(lines[--i])) above.unshift(o)
  const below: string[] = []
  for (let i = c + 1, o = at(lines[i]); o !== null; o = at(lines[++i])) below.push(o)
  return { options: [...above, m[2]!, ...below], cursor: above.length }
}

/** At most this much of a server's message leaves: Claude Code already cuts it at about 500 characters with "…". */
const MESSAGE_MAX = 600

/**
 * The "Server message" row under a page's status (2.1.329: a remote server that refused the connection, on a page that needs
 * sign-in), its wrapped lines put back together. Claude Code wraps the value at the screen's right edge, two columns in, by
 * words, and breaks only a word longer than the whole column, filling the line first. So a line that reaches that edge and
 * whose last word, with the next line's first, is longer than the column, was one word: it's joined with no space, which
 * keeps a token or an address whole for the mask. Every other line break was a space. The screen's width is its widest line
 * (the dialog's top rule spans it). Masked, as Claude Code redacts only some of it.
 */
function serverMessage(lines: string[], status: number): string | undefined {
  const at = lines.findIndex((l, i) => i > status && /^\s*Server message:\s+\S/.test(l))
  if (at < 0) return undefined
  const head = /^(\s*Server message:\s+)(\S.*?)\s*$/.exec(lines[at]!)!
  const start = [...head[1]!].length
  const cols = Math.max(...lines.map((l) => [...l].length))
  const column = cols - 2 - start
  const reachesEdge = (l: string) => [...l.trimEnd()].length >= cols - 2
  const more = new RegExp(`^ {${start}}(\\S.*?)\\s*$`)
  let words = head[2]!
  let last = lines[at]!
  for (let i = at + 1; i < lines.length; i++) {
    const m = more.exec(lines[i]!)
    if (!m) break
    const tail = /\S*$/.exec(words)![0]
    const first = /^\S*/.exec(m[1]!)![0]
    words += reachesEdge(last) && [...tail].length + [...first].length > column ? m[1]! : ` ${m[1]!}`
    last = lines[i]!
  }
  const masked = maskText(words)
  return masked.length > MESSAGE_MAX ? `${masked.slice(0, MESSAGE_MAX - 1)}…` : masked
}

/** A server's page, or null. Its status, its options, and the server's own message where there is one; its command, URL and file aren't read. */
export function readMcpPage(text: string): McpPageScreen | null {
  const lines = text.split('\n')
  const at = lines.findLastIndex((l) => /^\s*Status:\s+\S/.test(l))
  if (at < 0 || !BACK.test(text)) return null
  const glyph = /^\s*Status:\s+(\S)/u.exec(lines[at]!)?.[1] ?? ''
  const message = serverMessage(lines, at)
  const said = message ? { message } : {}
  const options: string[] = []
  let cursor = -1
  for (const line of lines.slice(at + 1)) {
    const m = /^\s*(❯\s+)?\d+\.\s+(\S.*?)\s*$/u.exec(line)
    if (!m) continue
    if (m[1]) cursor = options.length
    options.push(m[2]!)
  }
  if (!options.length) return { status: GLYPHS[glyph] ?? null, ...unnumbered(lines.slice(at + 1)), ...said }
  return { status: GLYPHS[glyph] ?? null, options, cursor, ...said }
}

/** A server's tools, or null. Each with the hints the screen gives. */
export function readMcpTools(text: string): McpToolsScreen | null {
  const lines = text.split('\n')
  const at = lines.findLastIndex((l) => /^\s*Tools for \S/.test(l))
  if (at < 0 || !BACK.test(text)) return null
  const tools: McpToolLine[] = []
  let total: number | null = null
  let moreBelow = 0
  let moreAbove = 0
  for (const line of lines.slice(at + 1)) {
    const count = /^\s*(\d+) tools?\s*$/.exec(line)
    if (count) {
      total = Number(count[1])
      continue
    }
    moreBelow = moreOf(line, '↓') || moreBelow
    moreAbove = moreOf(line, '↑') || moreAbove
    if (/\bto navigate\b/.test(line)) break
    const m = /^\s*(❯\s+)?(\S.*?)\s*$/u.exec(line)
    if (!m || moreOf(line, '↓') || moreOf(line, '↑')) continue
    const [name, trail] = m[2]!.split(/\s{2,}/)
    if (!name || /\s/.test(name)) continue
    tools.push({
      name,
      cut: name.endsWith(CUT),
      cursor: !!m[1],
      ...(/read-only/.test(trail ?? '') ? { readOnly: true } : {}),
      ...(/destructive/.test(trail ?? '') ? { destructive: true } : {}),
      ...(/open.?world/i.test(trail ?? '') ? { openWorld: true } : {}),
    })
  }
  return { tools, total, moreBelow, moreAbove }
}

/** 2.1.327's page for one tool (its full name, its behaviour), reached by Enter on a tool. */
const toolDetail = (text: string) => {
  const lines = text.split('\n').filter((l) => l.trim() !== '')
  const at = lines.findLastIndex((l) => /^\s*Full name:\s+mcp__\S/.test(l))
  return at >= 0 && lines.slice(at + 1).some((l) => /^\s*esc to go back\s*$/i.test(l))
}

/** Whether [text] shows one of /mcp's dialogs, which Esc closes without touching a turn. */
export const showsMcpDialog = (text: string) => !!readMcpList(text) || !!readMcpPage(text) || !!readMcpTools(text) || toolDetail(text)

/** A page's labelled rows that print where a server runs: its status sits with them. */
const PAGE_ROW = /^(?:Status|Command|URL|Config location):\s/

/**
 * Whether [menu] has the shape of one of /mcp's own dialogs by its words alone, with no help from the key hints: a server's
 * page (its name, then "MCP server", then a labelled row such as "Command:"), its tools ("Tools for x" over "2 tools") or its
 * list ("MCP servers" over "3 servers"). mcpOwnMenu's net: a key hint reworded again (2.1.341 lower-cased them) leaves the
 * readers blind and the MCP tab says so, but the page's command line still never goes to the phones.
 */
function mcpShaped(menu: { heading: string | null; mainText: string[] }): boolean {
  const heading = menu.heading?.trim() ?? ''
  const first = menu.mainText[0]?.trim() ?? ''
  if (first === 'MCP server' && menu.mainText.some((l) => PAGE_ROW.test(l.trim()))) return true
  if (/^Tools for \S/.test(heading) && /^\d+ tools?$/.test(first)) return true
  return heading === 'MCP servers' && /^\d+ servers?$/.test(first)
}

/**
 * Whether [menu], read off [lines] (term-link.ts, menuOf), is `/mcp`'s own list, page or tools, which a person opened at that
 * terminal. It isn't a question Claude asks, and a page prints a server's whole command line, so it never goes to the phones:
 * known by the readers above, or failing them by its shape alone (mcpShaped). A permission dialog or a checklist is never one,
 * whatever `/mcp` left on the screen above it.
 */
export const mcpOwnMenu = (menu: { permission: unknown; submit: number | null; heading: string | null; mainText: string[] } | null, lines: string[]): boolean =>
  !!menu && !menu.permission && menu.submit === null && (showsMcpDialog(lines.join('\n')) || mcpShaped(menu))

export type McpSaid = 'ok' | 'failed' | 'needs_auth' | 'not_found' | 'already' | 'turned_off' | 'other_session'
export type McpHit = { said: McpSaid; words: string }

const esc = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

/**
 * Every answer of /mcp to [action] on [name] that's on [text], oldest first: under the command as it's echoed, or
 * while Claude works, a moment in the row above the box, right-aligned. A count, since an older answer can still be
 * on the screen. A long one wraps, so it's looked for across lines. What it quotes comes through the mask.
 */
export function mcpHits(text: string, action: 'reconnect' | 'enable' | 'disable', name: string): McpHit[] {
  const n = esc(name)
  const q = `"${n}"`
  const flat = text
    .split('\n')
    .map((l) => l.replace(/^\s*⎿\s*/, '').trim())
    .join(' ')
    .replace(/\s+/g, ' ')
  // Up to 2.1.326 "Successfully reconnected to x", "MCP server "x" enabled", "… is already enabled", "x requires
  // authentication."; from 2.1.327 "Reconnected to x", "Turned on MCP server "x"", "… is already on", "x needs sign-in.".
  // A failed reconnect was "Failed to reconnect to x" on 2.1.317 and is "Couldn't reconnect to x" since (2.1.326 too).
  const on = action === 'enable' ? 'on' : 'off'
  const kinds: [RegExp, McpSaid][] =
    action === 'reconnect'
      ? [
          [new RegExp(`(?:Successfully reconnected|(?<![\\w-])Reconnected) to ${n}(?![\\w-])(?!, but)`, 'g'), 'ok'],
          [new RegExp(`(?:Failed to|Couldn['’]t) reconnect to ${n}(?![\\w-])(?: \\(detail withheld on this connection\\))?(?:: [A-Za-z0-9_ .:'-]{0,200})?`, 'g'), 'failed'],
          [new RegExp(`(?<![\\w-])${n} (?:requires authentication|needs sign-in)\\.`, 'g'), 'needs_auth'],
          [new RegExp(`MCP server ${q} not found`, 'g'), 'not_found'],
          [new RegExp(`${q} is disabled — enable it in /mcp first`, 'g'), 'turned_off'],
          [new RegExp(`(?:${q}|(?<![\\w"-])${n}) was disabled in another session — disable and re-enable it in /mcp, or restart, to reconnect`, 'g'), 'other_session'],
        ]
      : [
          [new RegExp(`MCP server ${q} ${action}d|Turned ${on} MCP server ${q}`, 'g'), 'ok'],
          [new RegExp(`MCP server ${q} is already (?:${action}d|${on})(?![\\w-])`, 'g'), 'already'],
          [new RegExp(`MCP server ${q} not found`, 'g'), 'not_found'],
          [new RegExp(`${q} is still available in this session, but another session disabled it — it keeps working here and won't reconnect after the next launch\\.`, 'g'), 'other_session'],
        ]
  const hits: { at: number; hit: McpHit }[] = []
  for (const [re, said] of kinds) for (const m of flat.matchAll(re)) hits.push({ at: m.index, hit: { said, words: maskText(m[0]).slice(0, 300) } })
  return hits.sort((a, b) => a.at - b.at).map((h) => h.hit)
}

/** The full name of a row the screen cut: the one name [known] it can be, else null. */
export function wholeName(cut: string, known: Iterable<string>): string | null {
  const start = cut.endsWith(CUT) ? cut.slice(0, -CUT.length) : cut
  const fits = [...new Set(known)].filter((k) => k.startsWith(start))
  return fits.length === 1 ? fits[0]! : null
}
