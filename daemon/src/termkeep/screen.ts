import { createHash } from 'node:crypto'

export type BoxAt = { top: number; bottom: number; above: string[]; below: string[] }
export type BufferLine = { length: number; getCell(x: number): { getChars(): string; isDim(): number; isInverse(): number } | undefined }

export type DialogChoice = { label: string; detail: string | null; current: boolean }
export type Steps = { labels: string[]; answered: boolean[] }
export type Permission = { tool: string | null; command: string | null; question: string; why: unknown | null }
export type Dialog = {
  id: string; title: string | null; body: string[]; options: DialogChoice[]; cursor: number; more: boolean; cancel: boolean
  alt: { enter: string; key: string; label: string } | null
  permission: Permission | null; steps: Steps | null
}

// ---------------------------------------------------------------------------
// Shared helpers

/** Coerce anything to a string so odd array members never throw. */
function str(x: unknown): string {
  return typeof x === 'string' ? x : x == null ? '' : String(x)
}

const DIVIDER = /^ *─{8}/
const HEAVY_RULE = /^ *▔{8}/
const PROMPT_MARK = /^\s*[❯>!]/
const DASHED = /^\s*[╌┄]{8,}\s*$/
const FRAMED = /^\s*[╭╰│┌└]/

function isRule(line: string): boolean { return DIVIDER.test(line) }
function isHeavyRule(line: string): boolean { return HEAVY_RULE.test(line) }
function isBlank(line: string): boolean { return line.trim() === '' }

// ---------------------------------------------------------------------------
// findBox / boxWords

export function locateBox(lines: string[]): BoxAt | null {
  if (!Array.isArray(lines)) return null
  const L = lines.map(str)
  for (let j = L.length - 1; j >= 1; j--) {
    if (!isRule(L[j])) continue
    let i = -1
    for (let k = j - 1; k >= 0 && j - k <= 16; k--) {
      if (isRule(L[k])) { i = k; break }
    }
    if (i < 0) continue
    if (!PROMPT_MARK.test(L[i + 1])) continue
    return {
      top: i,
      bottom: j,
      above: L.slice(Math.max(0, i - 6), i),
      below: L.slice(j + 1, j + 5),
    }
  }
  return null
}

export function boxWords(lines: string[], at: { top: number; bottom: number }): string {
  if (!Array.isArray(lines) || !at) return ''
  const inside: string[] = []
  for (let i = at.top + 1; i < at.bottom && i < lines.length; i++) {
    if (i < 0) continue
    inside.push(str(lines[i]))
  }
  if (inside.length > 0) inside[0] = inside[0].replace(/^\s*[❯>!] ?/, '')
  return inside.join('\n').trim()
}

// ---------------------------------------------------------------------------
// typedFromRow

export function typedFromRow(row: BufferLine): string {
  if (!row || typeof row.getCell !== 'function') return ''
  const n = Number(row.length) || 0
  let out = ''
  for (let x = 0; x < n; x++) {
    const cell = row.getCell(x)
    if (cell === undefined || cell === null) break
    const chars = str(cell.getChars())
    let typed = true
    if (cell.isDim()) typed = false
    else if (cell.isInverse() && nextNonBlankIsDim(row, x)) typed = false
    out += typed && chars !== '' ? chars : ' '
  }
  return out
}

function nextNonBlankIsDim(row: BufferLine, x: number): boolean {
  for (let y = x + 1; ; y++) {
    const c = row.getCell(y)
    if (c === undefined || c === null) return false
    if (str(c.getChars()).trim() !== '') return !!c.isDim()
  }
}

// ---------------------------------------------------------------------------
// splitForTyping

const SLASH_WITH_WORDS = /^(\/[A-Za-z0-9][A-Za-z0-9_.:\-]*)\s+(\S[\s\S]*)$/

export function splitForTyping(text: string): string[] {
  const t = str(text)
  const m = SLASH_WITH_WORDS.exec(t)
  if (!m) return [t]
  const [, name, rest] = m
  if (rest.includes('\n') || [...t].length > 200) return [name + ' ', rest]
  return [t]
}

// ---------------------------------------------------------------------------
// looksBusy / readSpinner / readMode

const SPINNER_HEAD = /^\s*[^\p{L}\p{N}\s]\s+[\p{L}\- ]+…/u
const SPINNER_LINE = /^\s*[^\p{L}\p{N}\s]\s+[\p{L}\- ]+…\s*\((.*?)\)?$/u
const DURATION = /^(?:(\d+)d)?\s*(?:(\d+)h)?\s*(?:(\d+)m)?\s*(?:(\d+)s)?$/
const TOKENS = /^↓\s*(\d[\d,]*(?:\.\d+)?)\s*([kmb])?\s+tokens?$/i

export function looksBusy(b: { above: string[]; below: string[] }): boolean {
  if (!b) return false
  const above = Array.isArray(b.above) ? b.above.map(str) : []
  const below = Array.isArray(b.below) ? b.below.map(str) : []
  if (above.some(l => SPINNER_HEAD.test(l))) return true
  return below.some(l => /esc to interrupt/i.test(l))
}

export function readSpinner(above: string[]): { seconds: number | null; tokens: number | null } | null {
  if (!Array.isArray(above)) return null
  for (let i = above.length - 1; i >= 0; i--) {
    const m = SPINNER_LINE.exec(str(above[i]))
    if (!m) continue
    const parts = m[1].split('·').map(p => p.trim())
    let seconds: number | null = null
    let tokens: number | null = null
    for (const p of parts) {
      if (seconds === null && p !== '') {
        const d = DURATION.exec(p)
        if (d) {
          const [dd, hh, mm, ss] = [d[1], d[2], d[3], d[4]].map(v => (v ? parseInt(v, 10) : 0))
          seconds = dd * 86400 + hh * 3600 + mm * 60 + ss
        }
      }
      if (tokens === null) {
        const t = TOKENS.exec(p)
        if (t) {
          const n = parseFloat(t[1].replace(/,/g, ''))
          const unit = (t[2] || '').toLowerCase()
          const mult = unit === 'k' ? 1e3 : unit === 'm' ? 1e6 : unit === 'b' ? 1e9 : 1
          if (Number.isFinite(n)) tokens = Math.round(n * mult)
        }
      }
    }
    if (seconds === null && tokens === null) return null
    return { seconds, tokens }
  }
  return null
}

const PERMISSION_LEVELS: [string, 'default' | 'acceptEdits' | 'plan' | 'auto' | 'bypassPermissions'][] = [
  ['manual mode on', 'default'],
  ['accept edits on', 'acceptEdits'],
  ['plan mode on', 'plan'],
  ['auto mode on', 'auto'],
  ['bypass permissions on', 'bypassPermissions'],
]

export function readMode(below: string[]): 'default' | 'acceptEdits' | 'plan' | 'auto' | 'bypassPermissions' | null {
  if (!Array.isArray(below)) return null
  const text = below.map(str).join('\n').toLowerCase()
  for (const [phrase, mode] of PERMISSION_LEVELS) if (text.includes(phrase)) return mode
  return null
}

// ---------------------------------------------------------------------------
// readMenu

type MenuLine = { i: number; text: string; last: string; cont: string[] }

const CURSOR_LINE = /^(\s*)❯ +\S/
const MORE_LINE = /^\s*(?:…\s*\+\d+|[↓↑]?\s*\d+ more\b)/
const NUMBERED = /^(\d+)[.)]\s/
const FOOTER = /\b(?:enter|esc)\b[^·]*?\bto\b/i
const CANCEL = /\besc to (?:cancel|exit|close|go back|dismiss)/i
const TAB_ROW = /^\s*←\s+(.*?)\s*✔\s*Submit\s*→\s*$/
const TITLE_COUNT = /(\S) {2,}\d+ of \d+ *$/
const QUESTION = /^Do you want to\b[\s\S]*\?$/

function isMoreLine(line: string): boolean { return MORE_LINE.test(line) }

function numberOf(text: string): number | null {
  const m = NUMBERED.exec(text)
  return m ? parseInt(m[1], 10) : null
}

function firstRunLength(next: string): number {
  const m = /\S+/.exec(next)
  return m ? m[0].length : 0
}

function wraps(line: string, next: string, width: number): boolean {
  return line.trimEnd().length + 1 + firstRunLength(next) > width - 4
}

function paragraphsOf(region: string[], width: number): string[] {
  const out: string[] = []
  let prev: string | null = null
  for (const raw of region) {
    if (isBlank(raw) || DASHED.test(raw) || FRAMED.test(raw)) { prev = null; continue }
    const text = raw.trim().replace(/\s{2,}/g, ' ')
    if (prev !== null && out.length > 0 && wraps(prev, raw, width)) out[out.length - 1] += ' ' + text
    else out.push(text)
    prev = raw
  }
  return out
}

function readSteps(line: string): Steps | null {
  const m = TAB_ROW.exec(line)
  if (!m) return null
  const pieces = m[1].split(/(?=[☐☒])/).filter(p => p.trim() !== '')
  if (pieces.length === 0) return null
  const labels: string[] = []
  const answered: boolean[] = []
  for (const p of pieces) {
    const mark = p[0]
    if (mark !== '☐' && mark !== '☒') return null
    labels.push(p.slice(1).trim())
    answered.push(mark === '☒')
  }
  return { labels, answered }
}

// Claude Code 2.1.339's form: a tab row `Ask  Q1 ✔   Q2   Submit`, or for one question `Ask · Q1`.
const ASK_TABS = /^\s*Ask {2,}(\S.*?)\s*$/
const ASK_ONE = /^\s*Ask · \S/

function readAskSteps(line: string): Steps | null {
  const m = ASK_TABS.exec(line)
  if (!m) return null
  const tabs = m[1].split(/\s{2,}/)
  if (tabs.length < 2 || tabs[tabs.length - 1] !== 'Submit') return null
  const labels: string[] = []
  const answered: boolean[] = []
  for (const tab of tabs.slice(0, -1)) {
    const done = / ✔$/.test(tab)
    const label = done ? tab.slice(0, -2).trim() : tab.trim()
    if (label === '' || label.includes('✔')) return null
    labels.push(label)
    answered.push(done)
  }
  return { labels, answered }
}

function commandBlock(region: string[], width: number): { text: string; first: number; last: number } | null {
  const dashed: number[] = []
  region.forEach((l, k) => { if (DASHED.test(l)) dashed.push(k) })
  if (dashed.length < 2) return null
  const first = dashed[0]
  const last = dashed[dashed.length - 1]
  const raw: string[] = []
  for (let k = first + 1; k < last; k++) {
    const l = region[k]
    if (DASHED.test(l) || isBlank(l)) continue
    raw.push(l)
  }
  if (raw.length === 0) return null
  const barred = raw.every(l => /^\s*│/.test(l))
  const body = raw.map(l => (barred ? l.replace(/^\s*│ ?/, '') : l).trimEnd())
  const margin = Math.min(...body.map(l => (/^ */.exec(l) as RegExpExecArray)[0].length))
  let text = body[0].slice(margin)
  for (let k = 1; k < body.length; k++) {
    if (wraps(raw[k - 1], body[k], width)) text += ' ' + body[k].trim()
    else text += '\n' + body[k].slice(margin)
  }
  if (text.length > 4000) text = text.slice(0, 3999) + '…'
  return { text, first, last }
}

function readAlt(footer: string): { enter: string; key: string; label: string } | null {
  const pieces: { key: string; label: string }[] = []
  for (const piece of footer.split('·')) {
    const m = /^(\S+)\s+to\s+(.+)$/.exec(piece.trim())
    if (m) pieces.push({ key: m[1], label: m[2].trim() })
  }
  const enter = pieces.find(p => p.key.toLowerCase() === 'enter')
  const other = pieces.find(p => p !== enter && /^[A-Za-z0-9]$/.test(p.key))
  if (!enter || !other) return null
  return { enter: enter.label, key: other.key, label: other.label }
}

export function readMenu(lines: string[], explain?: (paragraphs: string[]) => unknown): Dialog | null {
  if (!Array.isArray(lines)) return null
  const L = lines.map(str)
  if (locateBox(L)) return null

  // 1. The cursor line.
  let c = -1
  let cm: RegExpExecArray | null = null
  for (let i = L.length - 1; i >= 0; i--) {
    cm = CURSOR_LINE.exec(L[i])
    if (cm) { c = i; break }
  }
  if (c < 0 || !cm) return null
  const m = cm[1].length
  const t = m + 1 + (/^ */.exec(L[c].slice(m + 1)) as RegExpExecArray)[0].length

  // 2. Wrap width.
  let width = 80
  for (const l of L) if (isRule(l)) width = Math.max(width, l.trimEnd().length)

  // 3-5. Line shapes.
  const isOption = (line: string): boolean => {
    if (line.length <= t) return false
    if (!isBlank(line.slice(0, m))) return false
    if (!' ❯›↓↑'.includes(line[m])) return false
    if (!isBlank(line.slice(m + 1, t))) return false
    return line[t] !== ' '
  }
  const isCont = (line: string): boolean =>
    !isBlank(line) && isBlank(line.slice(0, t + 1)) && !isMoreLine(line)
  const optNumber = (line: string): number | null => numberOf(line.slice(t))

  // 7. First option.
  let a = c
  while (a - 1 >= 0 && (isOption(L[a - 1]) || isCont(L[a - 1]))) a--
  while (a < c && !isOption(L[a])) a++
  const firstNum = optNumber(L[a])
  if (firstNum !== null && firstNum > 1) {
    for (let k = a - 1; k >= 0 && k >= a - 40; k--) {
      if (isOption(L[k]) && optNumber(L[k]) === 1) { a = k; break }
    }
  }

  // Reading the options.
  const entries: MenuLine[] = []
  let end = a
  let more = false
  let i = a
  while (i < L.length) {
    const line = L[i]
    if (isOption(line)) {
      const rest = line.slice(t)
      if (isMoreLine(rest) || isMoreLine(line)) more = true
      else entries.push({ i, text: rest.trimEnd(), last: line, cont: [] })
      if (line[m] === '↓' || line[m] === '↑') more = true
      end = i; i++; continue
    }
    if (isCont(line) && entries.length > 0) {
      const e = entries[entries.length - 1]
      const trimmed = line.trim()
      if (wraps(e.last, line, width)) {
        if (e.cont.length === 0) e.text += ' ' + trimmed
        else e.cont[e.cont.length - 1] += ' ' + trimmed
      } else e.cont.push(trimmed)
      e.last = line
      end = i; i++; continue
    }
    if (isMoreLine(line)) { more = true; end = i; i++; continue }
    const lastNum = entries.length > 0 ? numberOf(entries[entries.length - 1].text) : null
    let j = i
    while (j < i + 2 && j < L.length && (isBlank(L[j]) || isRule(L[j]))) j++
    if (lastNum !== null && j > i && j < L.length && isOption(L[j]) && optNumber(L[j]) === lastNum + 1) {
      i = j; continue
    }
    break
  }

  const cursor = entries.findIndex(e => e.i === c)
  if (entries.length < 2 || cursor < 0) return null

  // The footer.
  let footer = ''
  for (let k = end + 1; k <= end + 6 && k < L.length; k++) {
    if (FOOTER.test(L[k])) { footer = L[k]; break }
  }
  if (footer === '') {
    const inOrder = entries.every((e, k) => numberOf(e.text) === k + 1)
    let ruleAbove = false
    for (let k = Math.max(0, a - 30); k < a; k++) if (isRule(L[k])) { ruleAbove = true; break }
    let ruleBelow = false
    for (let k = a; k < L.length; k++) if (isRule(L[k])) { ruleBelow = true; break }
    if (!(inOrder && ruleAbove && !ruleBelow)) return null
  }

  // The title and body.
  let top = a - 1
  while (top >= 0 && a - top <= 30 && !isRule(L[top]) && !isHeavyRule(L[top])) top--
  const region = L.slice(top + 1, a)
  let steps: Steps | null = null
  let askRow = -1
  for (let k = 0; k < region.length; k++) {
    const s = readSteps(region[k])
    if (s) { steps = s; region[k] = ''; break }
    const ask = readAskSteps(region[k])
    if (ask) { steps = ask; askRow = k; region[k] = ''; break }
    if (ASK_ONE.test(region[k])) { region[k] = ''; break }
  }

  // 2.1.339's review: under its tab row only `<header>:  <answer>` lines, and no title.
  let review: string[] | null = null
  if (askRow >= 0 && steps) {
    const words = region.slice(askRow + 1).filter(l => !isBlank(l))
    const labels = steps.labels
    if (words.length > 0 && words.every(l => labels.some(h => l.trim().startsWith(h + ':')))) {
      review = words.map(l => l.trim().replace(/\s{2,}/g, ' '))
    }
  }

  let paragraphs: string[]
  let title: string | null = null
  if (review) {
    paragraphs = review
  } else {
    const titleRow = region.findIndex(l => !isBlank(l))
    if (titleRow >= 0) region[titleRow] = region[titleRow].replace(TITLE_COUNT, '$1')
    paragraphs = paragraphsOf(region, width)
    if (paragraphs.length > 0 && paragraphs[0].length <= 80) {
      title = paragraphs[0]
      paragraphs = paragraphs.slice(1)
    }
  }

  // Options as data.
  const options: DialogChoice[] = entries.map(e => {
    let text = e.text.replace(/^\d+[.)]\s+/, '')
    let current = false
    const cur = /(^|\s+)[✔✓](?=\s|$)/
    if (cur.test(text)) { current = true; text = text.replace(cur, '') }
    const parts = text.split(/\s{2,}/).map(p => p.trim()).filter(p => p !== '')
    const label = parts.length > 0 ? parts[0] : text.trim()
    const detailParts = [...parts.slice(1), ...e.cont]
    return { label, detail: detailParts.length > 0 ? detailParts.join(' · ') : null, current }
  })

  // A permission dialog.
  let permission: Permission | null = null
  const question = paragraphs.length > 0 ? paragraphs[paragraphs.length - 1] : title
  // The first choice is Yes, or (Claude Code 2.1.346, auto mode's fallback) No; both appear.
  const isYes = (o: DialogChoice): boolean => /^yes\b/i.test(o.label)
  const isNo = (o: DialogChoice): boolean => /^no\b/i.test(o.label)
  const isPermission =
    question !== null && QUESTION.test(question) &&
    (isYes(options[0]) || isNo(options[0])) && options.some(isYes) && options.some(isNo)
  if (isPermission && question !== null) {
    const block = commandBlock(region, width)
    let why: unknown = null
    if (block) {
      const outside = [...region.slice(0, block.first), ...region.slice(block.last + 1)]
      paragraphs = paragraphsOf(outside, width)
      if (title !== null && paragraphs[0] === title) paragraphs = paragraphs.slice(1)
      if (explain) why = explain(paragraphsOf(region.slice(block.last + 1), width))
    } else if (explain) {
      why = explain(paragraphs.slice())
    }
    permission = { tool: title === question ? null : title, command: block ? block.text : null, question, why }
  }

  const body = paragraphs.slice(0, 12).map(p => (p.length > 400 ? p.slice(0, 399) + '…' : p))
  const command = permission?.command ?? null
  const id = createHash('sha1')
    .update(JSON.stringify([title, options.map(o => o.label), ...(command ? [command] : [])]))
    .digest('hex')
    .slice(0, 12)

  return {
    id,
    title,
    body,
    options,
    cursor,
    more,
    cancel: CANCEL.test(footer),
    alt: footer ? readAlt(footer) : null,
    permission,
    steps,
  }
}

// ---------------------------------------------------------------------------
// signingIn

export function signingIn(lines: string[]): boolean {
  if (!Array.isArray(lines)) return false
  const L = lines.map(str)
  if (locateBox(L)) return false
  const menu = readMenu(L)
  if (menu && menu.permission) return false
  for (let i = L.length - 1; i >= 0; i--) {
    if (!isHeavyRule(L[i])) continue
    let k = i + 1
    while (k < L.length && isBlank(L[k])) k++
    if (k < L.length && L[k].trim() === 'Login') return true
    break
  }
  return L.some(l => /^\s*(?:Select login method:|Paste code here if prompted\b)/.test(l))
}
