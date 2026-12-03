// Part 1: text in content. Pure readings with no ports.
import type { TaskFinish as TaskEndT } from './contract.ts'

export function isObj(v: unknown): v is Record<string, any> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

export function isNum(v: unknown): v is number {
  return typeof v === 'number' && Number.isFinite(v)
}

/** All the text: strings, text blocks' texts and `[image]` per image block, non-empty ones joined with \n. */
export function allText(content: unknown): string {
  if (typeof content === 'string') return content
  if (!Array.isArray(content)) return ''
  const parts: string[] = []
  for (const b of content) {
    if (typeof b === 'string') {
      if (b !== '') parts.push(b)
    } else if (isObj(b)) {
      if (b.type === 'text' && typeof b.text === 'string' && b.text !== '') parts.push(b.text)
      else if (b.type === 'image') parts.push('[image]')
    }
  }
  return parts.join('\n')
}

/** The text blocks: a string is one; an array gives its strings and its text blocks' texts. */
export function textPieces(content: unknown): string[] {
  if (typeof content === 'string') return [content]
  if (!Array.isArray(content)) return []
  const out: string[] = []
  for (const b of content) {
    if (typeof b === 'string') out.push(b)
    else if (isObj(b) && b.type === 'text' && typeof b.text === 'string') out.push(b.text)
  }
  return out
}

const ANSI_CODES = /\x1b\[[0-?]*[ -/]*[@-~]|\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)?|\x1b[@A-Z\\^_]/g

/** Terminal control sequences taken out. */
export function stripColour(s: string): string {
  if (typeof s !== 'string') return ''
  return s.replace(ANSI_CODES, '')
}

const HTML_ESCAPES: Record<string, string> = { '&amp;': '&', '&lt;': '<', '&gt;': '>', '&quot;': '"', '&#39;': "'" }

/** The five entities read; nothing else changes. */
export function decodeEntities(s: string): string {
  if (typeof s !== 'string') return ''
  return s.replace(/&(?:amp|lt|gt|quot|#39);/g, m => HTML_ESCAPES[m])
}

// ---- Pasted text ----

const OPEN = /<pasted_content id="([0-9a-f]{4,16})">\n/g

type Wrapper = { start: number; end: number; text: string }

function findWrappers(s: string): Wrapper[] {
  const out: Wrapper[] = []
  let from = 0
  let prevEnd = 0
  for (;;) {
    OPEN.lastIndex = from
    const m = OPEN.exec(s)
    if (!m) break
    const open = m.index
    const bodyStart = open + m[0].length
    const closeTag = `</pasted_content id="${m[1]}">`
    // An empty paste: the opening tag, one line break, the closing tag.
    let bodyEnd: number
    let closeAt: number
    if (s.startsWith(closeTag, bodyStart)) {
      bodyEnd = bodyStart
      closeAt = bodyStart
    } else {
      const c = s.indexOf('\n' + closeTag, bodyStart)
      if (c < 0) break // the first opening tag with no closing tag ends the search
      bodyEnd = c
      closeAt = c + 1
    }
    let start = open
    for (let k = 0; k < 2 && start - 1 >= prevEnd && s[start - 1] === '\n'; k++) start--
    let end = closeAt + closeTag.length
    for (let k = 0; k < 2 && s[end] === '\n'; k++) end++
    out.push({ start, end, text: s.slice(bodyStart, bodyEnd) })
    prevEnd = end
    from = end
  }
  return out
}

const CLOSING_MARKS = /^[)\]}"'`.,;:!?]*(?:\s|$)/
const WORD_CAN_START = /(?:^|\s)[(\[{"'`]*$/

/** The text as the person saw it: each paste wrapper replaced by its pasted text. */
export function unwrapPasted(s: string): string {
  if (typeof s !== 'string' || !s.includes('<pasted_content id="')) return s
  const ws = findWrappers(s)
  if (ws.length === 0) return s
  const plains: string[] = []
  let at = 0
  for (const w of ws) {
    plains.push(s.slice(at, w.start))
    at = w.end
  }
  plains.push(s.slice(at))
  const multi = (i: number) => ws[i].text.includes('\n')
  const alone = ws.map((_w, i) => {
    if (multi(i)) return true
    const after = plains[i + 1]
    if (i + 1 < ws.length && after === '') return true
    if (/^\s\s/.test(after)) return true
    return !CLOSING_MARKS.test(after)
  })
  let out = ''
  for (let i = 0; i <= ws.length; i++) {
    let p = plains[i]
    const beforeAlone = i > 0 && alone[i - 1]
    if (beforeAlone) p = p.trimStart()
    if (i < ws.length && multi(i)) p = p.trimEnd()
    if (p !== '') out += (beforeAlone && out !== '' ? '\n' : '') + p
    if (i < ws.length) {
      const t = ws[i].text
      const brk = out !== '' && (multi(i) || beforeAlone || !WORD_CAN_START.test(out))
      out += (brk ? '\n' : '') + t
    }
  }
  return out
}

// ---- Paths ----

/** Folder's name, `/`, file's name. */
export function shortPath(p: unknown): string {
  if (typeof p !== 'string') return ''
  const i = p.lastIndexOf('/')
  const file = i < 0 ? p : p.slice(i + 1)
  const folderPath = i < 0 ? '' : p.slice(0, i)
  const j = folderPath.lastIndexOf('/')
  const folder = j < 0 ? folderPath : folderPath.slice(j + 1)
  if (folder === '' || folder === '.' || folder === '/') return file
  return folder + '/' + file
}

export function topLine(s: string): string {
  const i = s.indexOf('\n')
  const l = i < 0 ? s : s.slice(0, i)
  return l.endsWith('\r') ? l.slice(0, -1) : l
}

/** A trimmed string, or null when not a string or empty. */
export function trimOrNull(v: unknown): string | null {
  if (typeof v !== 'string') return null
  const t = v.trim()
  return t === '' ? null : t
}

export function compareKey(s: string): string {
  if (typeof s !== 'string') return ''
  return s.replace(/\s/g, '').replace(/^!/, '')
}

// ---- Task notifications ----

export function tagText(src: string, name: string): string | null {
  const open = `<${name}>`
  const i = src.indexOf(open)
  if (i < 0) return null
  const j = src.indexOf(`</${name}>`, i + open.length)
  if (j < 0) return null
  return src.slice(i + open.length, j).trim()
}

export function readWaitingWords(summary: string | null, note: string | null): boolean | null {
  const s = typeof summary === 'string' ? summary : ''
  const n = typeof note === 'string' ? note : ''
  const has = (w: string) => s.includes(w) || n.includes(w)
  if (has('waiting on its own background work') || has('background work of its own still running')) return true
  if (has('no live background children') || /\bfinished\s*$/.test(s)) return false
  return null
}

const STANDINGS = ['completed', 'failed', 'killed', 'stopped']


export function readTaskEnd(text: unknown): TaskEndT | null {
  if (typeof text !== 'string' || !text.trimStart().startsWith('<task-notification>')) return null
  const taskId = tagText(text, 'task-id')
  const status = tagText(text, 'status')
  if (!taskId || status === null || !STANDINGS.includes(status)) return null
  const usage = tagText(text, 'usage')
  const num = (name: string): number | null => {
    if (usage === null) return null
    const v = tagText(usage, name)
    return v !== null && /^\d+$/.test(v) ? Number(v) : null
  }
  const summary = tagText(text, 'summary')
  const tokens = usage !== null && tagText(usage, 'subagent_tokens') !== null ? num('subagent_tokens') : num('total_tokens')
  return {
    taskId,
    toolUseId: tagText(text, 'tool-use-id') || null,
    status: status as TaskEndT['status'],
    summary,
    result: tagText(text, 'result'),
    tokens,
    toolUses: num('tool_uses'),
    durationMs: num('duration_ms'),
    agentCount: num('agent_count'),
    agentsError: num('agents_error'),
    waiting: readWaitingWords(summary, tagText(text, 'note')),
  }
}

// ---- The model a /model command set ----

const GROUP_ID = /\(([^\s()\[\]{}]*)\)/g

function fits(s: string): string | null {
  return s === '' || s.length > 80 ? null : s
}

export function modelNamedIn(text: string): string | null {
  if (typeof text !== 'string') return null
  const line = text
    .trim()
    .split('\n')
    .map(l => (l.endsWith('\r') ? l.slice(0, -1) : l))
    .find(l => l.startsWith('Set model to '))
  if (line === undefined) return null
  let said = line.slice('Set model to '.length).trim()
  let name: string | null = null
  if (said.startsWith('`') && said.indexOf('`', 1) > 0) name = said.slice(1, said.indexOf('`', 1)).trim()
  else if (said.startsWith('**') && said.indexOf('**', 2) >= 2) name = said.slice(2, said.indexOf('**', 2)).trim()
  if (name !== null) {
    const g = /\(([^\s()\[\]{}]*)\)$/.exec(name)
    if (g && /[-/]/.test(g[1])) return fits(g[1])
    return fits(name)
  }
  const cut = said.toLowerCase().indexOf(' and saved as your default')
  if (cut >= 0) said = said.slice(0, cut).trim()
  let last: string | null = null
  for (const m of said.matchAll(GROUP_ID)) if (/[-/]/.test(m[1])) last = m[1]
  if (last !== null) return fits(last)
  return fits(said.replace(/\([^()\[\]{}]*\)$/, '').trim())
}
