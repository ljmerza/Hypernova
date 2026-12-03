// Masking of secrets in titles and summaries (Part C).
// Every step is linear in the length of the text: regular expressions are used only
// where their repeats are bounded or cannot backtrack far, and the rest is hand-scanned.

const MASK = '•••'

export function maskForTitle(s: string): string {
  return mask(s, false)
}

export function maskForCommand(s: string): string {
  return mask(s, true)
}

function mask(s: string, command: boolean): string {
  let t = knownShapes(s)
  t = urlPasswords(t)
  t = fetchInvocations(t)
  t = keyValues(t, command)
  t = longRuns(t)
  return t
}

// ---- Step 1: known key shapes ----

const SHAPES: RegExp[] = [
  /\b\d{6,}:[A-Za-z0-9_-]{30,}/g,
  /\bsk-[A-Za-z0-9_-]{20,}/g,
  /\bgh[pousr]_[A-Za-z0-9]{20,}|\bgithub_pat_[A-Za-z0-9_]{20,}/g,
  /\bxox[abeprs]-[A-Za-z0-9-]{10,}/g,
  /\b(?:AKIA|ASIA)[0-9A-Z]{16}\b/g,
]

function knownShapes(s: string): string {
  let t = s
  for (const re of SHAPES) t = t.replace(re, MASK)
  return t
}

// ---- Step 2: a password in a URL ----

function urlPasswords(s: string): string {
  if (!s.includes('://')) return s
  return s.replace(/:\/\/[^/\s:@'"]{1,200}:[^@\s'"]{1,200}@/g, '://' + MASK + '@')
}

// ---- Step 3: curl and wget ----

const FETCH_START = /\b(?:curl|wget)\b/g

// A flag with a value inside a fetch command's text.
const CURL_AUTH_FLAG = /(\s|\\\r?\n)(-[sSfLkvigGIjJlnNOpqRaBZM0-9#]{0,6}[uU]\s{0,8}|--(?:user|proxy-user|oauth2-bearer)(?:\s{1,8}|=))((?:"(?:[^"\\]|\\[\s\S]){0,200}"|'[^']{0,200}'|\\[^\n\r\u2028\u2029]|[^\s"';&|\\]){1,100})/g

// End (exclusive) of a double-quoted string starting at j, with at most max inner units; -1 if none.
function doubleQuoted(s: string, j: number, max: number): number {
  let k = j + 1
  let units = 0
  while (units < max && k < s.length) {
    const c = s[k]
    if (c === '"') return k + 1
    if (c === '\\') {
      if (k + 1 >= s.length) return -1
      k += 2
    } else {
      k++
    }
    units++
  }
  return k < s.length && s[k] === '"' ? k + 1 : -1
}

// End (exclusive) of a single-quoted string starting at j, with at most max inner characters; -1 if none.
function singleQuoted(s: string, j: number, max: number): number {
  const limit = Math.min(s.length, j + 1 + max + 1)
  for (let k = j + 1; k < limit; k++) if (s[k] === "'") return k + 1
  return -1
}

// End (exclusive) of the fetch command whose name starts at `start`.
function fetchEnd(s: string, start: number): number {
  let j = start + 4
  let units = 0
  while (units < 600 && j < s.length) {
    const c = s[j]
    if (c === '"') {
      const e = doubleQuoted(s, j, 600)
      j = e >= 0 ? e : j + 1
    } else if (c === "'") {
      const e = singleQuoted(s, j, 600)
      j = e >= 0 ? e : j + 1
    } else if (c === '\\') {
      if (j + 1 >= s.length) break
      j += 2
    } else if (c === ';' || c === '&' || c === '|' || c === '\n') {
      break
    } else {
      j++
    }
    units++
  }
  return j
}

function fetchInvocations(s: string): string {
  if (!/curl|wget/.test(s)) return s
  let out = ''
  let last = 0
  FETCH_START.lastIndex = 0
  for (;;) {
    const m = FETCH_START.exec(s)
    if (!m) break
    const start = m.index
    const end = fetchEnd(s, start)
    const text = s.slice(start, end)
    const masked = text.replace(CURL_AUTH_FLAG, (_all, sep: string, flag: string) => sep + flag + MASK)
    out += s.slice(last, start) + masked
    last = end
    FETCH_START.lastIndex = end
  }
  return out + s.slice(last)
}

// ---- Step 4: a value after a key's name, or a bare Bearer token ----

const NAME_TAIL = /["']?\s{0,8}[=:]\s{0,8}[“‘]?(?:(bearer|basic|token|bot|digest|oauth|apikey)\s{1,8})?(["']?)([^\s"'“”‘’]{1,400})\2/iy
const FLAG_OPEN = /--(?:token|password|api-key|secret|http-password|proxy-password)(?:=|\s{1,8})(?:(bearer|basic|token|bot|digest|oauth|apikey)\s{1,8})?(["']?)([^\s"'“”‘’]{1,400})\2/iy
const BARE_BEARER = /bearer\s{1,8}()(["']?)([^\s"'“”‘’]{1,400})\2/iy

const KEYWORDS = ['token', 'secret', 'password', 'passwd', 'authorization', 'apikey', 'api-key', 'api_key']
const COUNT_OPENING = /tokens["']?\s{0,8}[=:]\s{0,8}[“‘]?$/i
const COUNT_CORE = /^\d[\d,._]*$/
const KEYLIKE_CHARS = /^[A-Za-z0-9._~+/=-]+$/
const TRAILING = '.,;:!?)]}>'

function isWordCode(c: number): boolean {
  return (c >= 48 && c <= 57) || (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || c === 95
}
function isNameCode(c: number): boolean {
  return isWordCode(c) || c === 45
}
function isSep(c: string | undefined): boolean {
  return c === '_' || c === '-'
}

// Whether a whole run of name characters (lowercased) is a key's name under rule (a).
// The name always runs to the end of the run, since what follows it can't be a name character.
function nameOk(name: string): boolean {
  const L = name.length
  for (const kw of KEYWORDS) {
    let i = name.indexOf(kw)
    while (i >= 0 && i <= 40) {
      if (L - i - kw.length <= 40) return true
      i = name.indexOf(kw, i + 1)
    }
  }
  let i = name.indexOf('auth')
  while (i >= 0) {
    if (i >= 1 && i - 1 <= 40 && isSep(name[i - 1])) {
      if (i + 4 === L) return true
      if (isSep(name[i + 4]) && L - (i + 5) <= 40) return true
    }
    i = name.indexOf('auth', i + 1)
  }
  return name.startsWith('auth') && isSep(name[4]) && L - 5 <= 40
}

type KeyMatch = { end: number; opening: string; scheme: boolean; bare: boolean; chars: string }

function fromTail(s: string, p: number, at: number, m: RegExpExecArray, bare: boolean): KeyMatch {
  const end = at + m[0].length
  const valueLen = m[3].length + 2 * m[2].length
  return { end, opening: s.slice(p, end - valueLen), scheme: m[1] !== undefined && m[1] !== '', bare, chars: m[3] }
}

function isCredential(c: string, scheme: boolean, bare: boolean): boolean {
  const tok = c.length > 0 && KEYLIKE_CHARS.test(c)
  const mixed = /[a-z]/.test(c) && /[A-Z]/.test(c)
  const digit = /[0-9]/.test(c)
  if (bare) return c.length >= 16 && tok && (digit || mixed)
  if (scheme && c.length >= 8 && tok) return true
  return (c.length >= 8 && digit) || (c.length >= 16 && tok && mixed)
}

function keyValues(s: string, command: boolean): string {
  const n = s.length
  if (n === 0) return s
  // End of the run of name characters starting at each index.
  const runEnd = new Int32Array(n + 1)
  runEnd[n] = n
  for (let i = n - 1; i >= 0; i--) runEnd[i] = isNameCode(s.charCodeAt(i)) ? runEnd[i + 1] : i
  let tailFor = -1
  let tail: RegExpExecArray | null = null

  const matchAt = (p: number): KeyMatch | null => {
    const c = s.charCodeAt(p)
    const prevWord = p > 0 && isWordCode(s.charCodeAt(p - 1))
    const boundary = prevWord !== isWordCode(c)
    if (boundary && isNameCode(c)) {
      const e = runEnd[p]
      if (e - p <= 93 && nameOk(s.slice(p, e).toLowerCase())) {
        if (tailFor !== e) {
          tailFor = e
          NAME_TAIL.lastIndex = e
          tail = NAME_TAIL.exec(s)
        }
        if (tail) return fromTail(s, p, e, tail, false)
      }
    }
    if (c === 45 && s.charCodeAt(p + 1) === 45 && !(p > 0 && isNameCode(s.charCodeAt(p - 1)))) {
      FLAG_OPEN.lastIndex = p
      const m = FLAG_OPEN.exec(s)
      if (m) return fromTail(s, p, p, m, false)
    }
    if (boundary && (c === 98 || c === 66)) {
      BARE_BEARER.lastIndex = p
      const m = BARE_BEARER.exec(s)
      if (m) return fromTail(s, p, p, m, true)
    }
    return null
  }

  let out = ''
  let last = 0
  let p = 0
  while (p < n) {
    const m = matchAt(p)
    if (!m) {
      p++
      continue
    }
    let k = m.chars.length
    while (k > 0 && TRAILING.includes(m.chars[k - 1])) k--
    const core = m.chars.slice(0, k)
    const removed = m.chars.slice(k)
    const counted = !m.scheme && !m.bare && COUNT_OPENING.test(m.opening) && COUNT_CORE.test(core)
    if (!counted) {
      const hidden = isCredential(core, m.scheme, m.bare) || (command && !m.bare && core !== '' && !core.startsWith('$'))
      if (hidden) {
        out += s.slice(last, p) + m.opening + MASK + removed
        last = m.end
      }
    }
    p = m.end
  }
  return out + s.slice(last)
}

// ---- Step 5: a long random-looking run ----

function isRunCode(c: number): boolean {
  return isWordCode(c) || c === 43 || c === 47 || c === 61 || c === 45
}

function kindOf(c: number): number {
  if (c >= 48 && c <= 57) return 1
  if (c >= 97 && c <= 122) return 2
  if (c >= 65 && c <= 90) return 3
  return 0
}

function seemsSecret(r: string): boolean {
  if (/^[0-9a-fA-F]+$/.test(r)) return true
  if (!/[0-9]/.test(r)) return false
  let switches = 0
  let kind = 0
  for (let i = 0; i < r.length; i++) {
    const k = kindOf(r.charCodeAt(i))
    if (k === 0) continue
    if (kind !== 0 && k !== kind) switches++
    kind = k
  }
  return switches * 3 >= r.length
}

function longRuns(s: string): string {
  let out = ''
  let last = 0
  let i = 0
  const n = s.length
  while (i < n) {
    if (!isRunCode(s.charCodeAt(i))) {
      i++
      continue
    }
    let j = i
    while (j < n && isRunCode(s.charCodeAt(j))) j++
    if (j - i >= 32 && seemsSecret(s.slice(i, j))) {
      out += s.slice(last, i) + MASK
      last = j
    }
    i = j
  }
  return last === 0 ? s : out + s.slice(last)
}

// The individual steps, for tests that check one step against a plain regular expression.
export const maskSteps = { knownShapes, urlPasswords, fetchCommands: fetchInvocations, keyValues, longRuns }
