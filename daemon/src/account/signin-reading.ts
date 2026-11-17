// Pure functions over text: the status command's output and the sign-in program's screen.
// No state, no I/O. Nothing here logs.

import type { StatusResult } from './contract.ts'

const PROMPT = 'Paste code here'
// Sentences meaning the line wasn't accepted and the prompt waits for another. The last four are 2.1.326's,
// recognised by their beginnings; either apostrophe is accepted.
const NOT_ACCEPTED_SRC =
  "invalid code|not from this sign-in|that doesn['\u2019]t look like the full code|that['\u2019]s a web address, not the code" +
  '|that address only works in a browser on this machine|that looks like a verification code'
const NOT_ACCEPTED = new RegExp(NOT_ACCEPTED_SRC, 'i')
// 2.1.326's progress line while it tries a code: not an answer.
const PROGRESS = /^Signing in(?:\u2026|\.\.\.)$/
const LINK = /https:\/\/\S+/
const OUR_DOMAINS = /^https:\/\/(?:[a-z0-9-]+\.)*(?:claude\.ai|claude\.com|anthropic\.com)(?:[/?#]|$)/i

function text(v: unknown): string | null {
  return typeof v === 'string' && v.length > 0 ? v : null
}

export function parseStatusOutput(out: string): StatusResult | null {
  let v: unknown
  try {
    v = JSON.parse(out)
  } catch {
    return null
  }
  if (typeof v !== 'object' || v === null || Array.isArray(v)) return null
  const o = v as Record<string, unknown>
  if (typeof o.loggedIn !== 'boolean') return null
  // Only these four fields are ever read; email and organization are left behind with `o`.
  return {
    loggedIn: o.loggedIn,
    authMethod: text(o.authMethod),
    apiProvider: text(o.apiProvider),
    subscriptionType: text(o.subscriptionType),
  }
}

function screenLines(screen: string): string[] {
  return screen.split('\n').map((l) => (l.endsWith('\r') ? l.slice(0, -1) : l))
}

export function findSignInPage(screen: string, cols: number): { url: string; atLineEnd: boolean } | null {
  const lines = screenLines(screen)
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i]
    const m = LINK.exec(line)
    if (!m) continue
    const atLineEnd = m.index + m[0].length === line.trimEnd().length
    let url = m[0]
    if (atLineEnd) {
      let used = line.trimEnd()
      let j = i
      while (used.length >= cols && j + 1 < lines.length) {
        const next = lines[j + 1].trimEnd()
        if (!/^\S+$/.test(next)) break
        url += next
        used = next
        j++
      }
    }
    if (OUR_DOMAINS.test(url)) return { url, atLineEnd }
  }
  return null
}

export function pageAddress(screen: string, cols: number): string | null {
  return findSignInPage(screen, cols)?.url ?? null
}

export function pageState(url: string | null): string | null {
  if (url == null) return null
  const m = /[?&]state=([^&#\s]*)/.exec(url)
  if (!m || m[1] === '') return null
  try {
    return decodeURIComponent(m[1])
  } catch {
    return m[1]
  }
}

// Both have a state and neither state is the start of the other.
export function isNewSignIn(a: string | null, b: string | null): boolean {
  const sa = pageState(a)
  const sb = pageState(b)
  if (sa == null || sb == null) return false
  return !sa.startsWith(sb) && !sb.startsWith(sa)
}

export function betterAddress(cur: string | null, read: string | null, atLineEnd: boolean = true): string | null {
  if (!read || read === cur) return cur
  if (!cur || pageState(cur) == null || read.startsWith(cur)) return read
  if (cur.startsWith(read)) return cur
  return atLineEnd && isNewSignIn(cur, read) ? read : cur
}

export function countNotAccepted(screen: string): number {
  const m = screen.match(new RegExp(NOT_ACCEPTED_SRC, 'gi'))
  return m ? m.length : 0
}

// The answer to a typed code. The real program turns its terminal's echo off at the prompt, so its answer
// lands on the prompt's own line, after `> `; where a terminal echoes, that place holds the typed code
// (no whitespace) and the answer is on the lines below. Both are read.
export function answerBelowPrompt(screen: string, live: boolean = false): string | null {
  const at = screen.lastIndexOf(PROMPT)
  if (at < 0) return null
  const nl = screen.indexOf('\n', at)
  const promptLine = screenLines(nl < 0 ? screen.slice(at) : screen.slice(at, nl))[0]
  const lines: string[] = []
  const gt = promptLine.indexOf('>', PROMPT.length)
  if (gt >= 0) {
    const own = promptLine.slice(gt + 1).trim()
    if (/\s/.test(own)) lines.push(own) // a code has no whitespace; an answer is a sentence
  }
  if (nl >= 0) lines.push(...screenLines(screen.slice(nl + 1)).map((l) => l.trim()))
  const kept = lines.filter((l) => l !== '' && !NOT_ACCEPTED.test(l) && !PROGRESS.test(l) && (!live || /\s/.test(l)))
  return kept.length ? kept.join('\n') : null
}

// A code the server refused: `Login failed` (up to 2.1.325) or `Couldn't log in` (2.1.326 on).
export function isRefusedAnswer(answer: string): boolean {
  return answer.includes('Login failed') || /Couldn['\u2019]t log in/.test(answer)
}
