// Claude Code's own working words (docs/PROTOCOL.md, "Working words"; docs/DECISIONS.md, "Claude Code's own
// working words"): the word its spinner shows for the turn, read off a shared terminal's screen; the words seen
// there, kept in a small file; and the owner's `spinnerVerbs`, read from Claude Code's settings files.
//
// No word list of Claude Code's own is written here: the fallback list is only what this server has seen on its
// terminals' screens, plus the owner's own words. With neither, a session has no word and the clients say
// "Thinking" as before.
//
// Settings files can hold secrets (`env`, `apiKeyHelper`, hooks, MCP servers): each is parsed in memory and only
// `spinnerVerbs` is kept. Nothing of a settings file is logged, not even a parse error.
import { mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { findBox } from './termkeep/screen.ts'
import { readSettings } from './permission-rules.ts'

/** A word longer than this isn't one (Claude Code's own are one word; the owner's may be a few). */
export const VERB_MAX = 60
/** Words kept in the learned file at most; the oldest goes first. */
export const LEARNED_MAX = 200
/** The owner's words taken from all settings files together at most. */
export const OWN_MAX = 200

/**
 * The spinner line as Claude Code 2.1.326 and 2.1.327 draw it, just above the input box (measured in a throwaway
 * home, `test/fixtures/spinner-screens/*-2.1.32[67]*.txt`): one of its six glyphs, a space, the word, `…`, then
 * nothing or ` (…)` with a hook, the time and the tokens. The glyphs are listed so a tool row such as
 * "● Running…" or an indented "Running 1 shell command…" never reads as one.
 */
const SPINNER = /^\s*[·✢*✶✻✽] (.+?)…(?:\s*$|\s+\()/u
// Control characters, U+0000 to U+001F and U+007F.
// eslint-disable-next-line no-control-regex
const CONTROL = /[\u0000-\u001f\u007f]/

/** A word as Claude Code would draw it: trimmed, 1 to [VERB_MAX] characters, a letter in it, no line breaks or "…". */
export function cleanVerb(v: unknown): string | null {
  if (typeof v !== 'string') return null
  const t = v.trim()
  if (t === '' || [...t].length > VERB_MAX || CONTROL.test(t) || t.includes('…') || !/\p{L}/u.test(t)) return null
  return t
}

/** The word the spinner above the input box shows now, or null when there's none to read. Nothing else is taken. */
export function verbOnScreen(lines: string[]): string | null {
  const box = findBox(lines)
  if (!box) return null
  for (let i = box.above.length - 1; i >= 0; i--) {
    const m = SPINNER.exec(String(box.above[i] ?? ''))
    if (m) return cleanVerb(m[1])
  }
  return null
}

/**
 * Whether a word seen on a screen looks like one of Claude Code's own and may be learned: one word, a capital
 * first, then small letters, hyphens or apostrophes ("Flambéing", "Topsy-turvying"), 3 to 32 characters.
 */
export function learnable(word: string): boolean {
  return /^\p{Lu}[\p{Ll}\p{M}'’-]{2,31}$/u.test(word)
}

/** The learned words: kept in [file], at most [max], each once (letter case aside), the oldest dropped first. */
export type Learned = { words(): string[]; learn(word: string): boolean }

export function openLearned(file: string, max = LEARNED_MAX): Learned {
  let list: string[] | null = null
  const load = (): string[] => {
    if (list) return list
    list = []
    try {
      const v = JSON.parse(readFileSync(file, 'utf8')) as { words?: unknown }
      const seen = new Set<string>()
      for (const w of Array.isArray(v?.words) ? v.words : []) {
        const c = cleanVerb(w)
        if (c && learnable(c) && !seen.has(c.toLowerCase())) {
          seen.add(c.toLowerCase())
          list.push(c)
        }
      }
      list = list.slice(-max)
    } catch {
      // No file yet, or one that isn't ours: start empty.
    }
    return list
  }
  return {
    words: () => [...load()],
    learn(word) {
      const w = cleanVerb(word)
      if (!w || !learnable(w)) return false
      const l = load()
      if (l.some((x) => x.toLowerCase() === w.toLowerCase())) return false
      l.push(w)
      while (l.length > max) l.shift()
      try {
        mkdirSync(dirname(file), { recursive: true, mode: 0o700 })
        const tmp = `${file}.${process.pid}.tmp`
        writeFileSync(tmp, JSON.stringify({ words: l }) + '\n', { mode: 0o600 })
        renameSync(tmp, file)
      } catch {
        // Kept in memory for now; the next new word tries again.
      }
      return true
    },
  }
}

/** The owner's `spinnerVerbs` in effect: how they combine with Claude Code's own, and the words. */
export type OwnVerbs = { mode: 'append' | 'replace'; verbs: string[] }

/**
 * One settings file's `spinnerVerbs`, from its parsed JSON, or null when it has none Claude Code would take.
 * Measured on 2.1.327: `mode` is required (`append` or `replace`) and `verbs` a list of one or more non-empty
 * texts, with no other key; otherwise Claude Code refuses the whole file. Only this key is looked at.
 */
export function ownVerbsIn(settings: unknown): { mode: 'append' | 'replace'; verbs: string[] } | null {
  if (typeof settings !== 'object' || settings === null || Array.isArray(settings)) return null
  const sv = (settings as Record<string, unknown>).spinnerVerbs
  if (typeof sv !== 'object' || sv === null || Array.isArray(sv)) return null
  const o = sv as Record<string, unknown>
  if (Object.keys(o).some((k) => k !== 'mode' && k !== 'verbs')) return null
  if (o.mode !== 'append' && o.mode !== 'replace') return null
  if (!Array.isArray(o.verbs) || o.verbs.length === 0 || o.verbs.some((v) => typeof v !== 'string' || v === '')) return null
  const verbs = o.verbs.map(cleanVerb).filter((v): v is string => v !== null)
  return { mode: o.mode, verbs }
}

/**
 * The `spinnerVerbs` in effect from several files' parsed JSON, lowest precedence first (user, project, local),
 * as Claude Code 2.1.327 merges them (measured): the mode of the highest file that has one, and the words of every
 * file together, each once. Null when none has one.
 */
export function ownVerbsInEffect(files: unknown[]): OwnVerbs | null {
  let mode: OwnVerbs['mode'] | null = null
  const verbs: string[] = []
  for (const f of files) {
    const one = ownVerbsIn(f)
    if (!one) continue
    mode = one.mode
    for (const v of one.verbs) if (!verbs.includes(v) && verbs.length < OWN_MAX) verbs.push(v)
  }
  return mode ? { mode, verbs } : null
}

/**
 * The owner's `spinnerVerbs` for a session in [cwd]: the user's `settings.json` in [claudeDir], then the
 * project's `.claude/settings.json` and `.claude/settings.local.json`. Read fresh each time (they're small).
 */
export function ownVerbsFor(cwd: string | null, claudeDir: string): OwnVerbs | null {
  const paths = [join(claudeDir, 'settings.json')]
  if (cwd) paths.push(join(cwd, '.claude', 'settings.json'), join(cwd, '.claude', 'settings.local.json'))
  const parsed: unknown[] = []
  for (const p of paths) {
    const r = readSettings(p)
    // Only the one key leaves this loop; the rest of the parsed file is dropped here.
    if (r.state === 'ok') parsed.push({ spinnerVerbs: (r.value as Record<string, unknown> | null)?.spinnerVerbs })
  }
  return ownVerbsInEffect(parsed)
}

/** The words a session with nothing on screen picks from: the learned ones and the owner's, as the mode says. */
export function fallbackWords(learned: string[], own: OwnVerbs | null): string[] {
  if (own?.mode === 'replace') return [...own.verbs]
  const out = [...learned]
  for (const v of own?.verbs ?? []) if (!out.includes(v)) out.push(v)
  return out
}

/** One of [words] for [seed] (a session and its turn): the same seed gives the same word from the same list. */
export function pickWord(words: string[], seed: string): string | null {
  if (words.length === 0) return null
  let h = 0x811c9dc5
  for (let i = 0; i < seed.length; i++) {
    h ^= seed.charCodeAt(i)
    h = Math.imul(h, 0x01000193) >>> 0
  }
  return words[h % words.length] ?? null
}
