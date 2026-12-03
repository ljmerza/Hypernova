// Pastes: which phone send a queued prompt came from.

import type { Claim } from './contract.ts'

export const PASTE_LIFE_MS = 60_000

type Pasted = {
  clientId: string
  text: string          // squashed: the key prompts compare by
  raw: string           // as sent, trimmed
  bash: boolean
  at: number
  until: number | null  // claimable by a queue entry (or, when typed, a rewritten prompt) only until then
  typed: boolean        // typed and started a turn: no queue entry may claim it
}

export type Pastes = {
  notePaste(termId: string, clientId: string, text: string): void
  forgetPaste(termId: string, clientId: string, afterMs?: number): void
  keepTyped(termId: string, clientId: string, ms: number): void
  claimPaste(termId: string | null | undefined, content: string | null, ts?: number): Claim | null
  claimRewritten(termId: string | null | undefined, ts: number): Claim | null
}

export function openPastes(squash: (text: string) => string): Pastes {
  const byTerm = new Map<string, Pasted[]>()

  const young = (n: Pasted, now: number): boolean => now - n.at < PASTE_LIFE_MS

  function take(termId: string, list: Pasted[], n: Pasted): Claim {
    list.splice(list.indexOf(n), 1)
    if (!list.length) byTerm.delete(termId)
    return { clientId: n.clientId, bash: n.bash, text: n.raw }
  }

  function notePaste(termId: string, clientId: string, text: string): void {
    const now = Date.now()
    const s = String(text ?? '')
    const list = (byTerm.get(termId) ?? []).filter((n) => young(n, now))
    list.push({ clientId, text: squash(s), raw: s.trim(), bash: s.trimStart().startsWith('!'), at: now, until: null, typed: false })
    byTerm.set(termId, list)
  }

  function forgetPaste(termId: string, clientId: string, afterMs = 0): void {
    const list = byTerm.get(termId)
    if (!list) return
    if (afterMs > 0) {
      const until = Date.now() + afterMs
      for (const n of list) if (n.clientId === clientId) n.until = until
      return
    }
    const kept = list.filter((n) => n.clientId !== clientId)
    if (kept.length) byTerm.set(termId, kept)
    else byTerm.delete(termId)
  }

  function keepTyped(termId: string, clientId: string, ms: number): void {
    const list = byTerm.get(termId)
    if (!list) return
    const until = Date.now() + ms
    for (const n of list) {
      if (n.clientId !== clientId) continue
      n.typed = true
      n.until = until
    }
  }

  function claimPaste(termId: string | null | undefined, content: string | null, ts?: number): Claim | null {
    if (!termId) return null
    const list = byTerm.get(termId)
    if (!list) return null
    const now = Date.now()
    const at = ts ?? now
    const key = content === null ? null : squash(content)
    for (const n of list) {
      if (!young(n, now) || n.typed || (n.until !== null && now > n.until)) continue
      if (key === null ? n.at <= at : n.text === key) return take(termId, list, n)
    }
    return null
  }

  function claimRewritten(termId: string | null | undefined, ts: number): Claim | null {
    if (!termId) return null
    const list = byTerm.get(termId)
    if (!list) return null
    const now = Date.now()
    for (const n of list) {
      if (!young(n, now) || n.at > ts) continue
      if ((n.typed && n.until !== null && now <= n.until) || n.until === null) return take(termId, list, n)
    }
    return null
  }

  return { notePaste, forgetPaste, keepTyped, claimPaste, claimRewritten }
}
