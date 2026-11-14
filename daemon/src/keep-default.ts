// A switch from Hypernova keeps the default model (docs/DECISIONS.md, "A switch from Hypernova keeps the default model").
// Claude Code's interactive `/model <name>` always saves the pick as the user settings' `model` ("Set model to … and saved
// as your default for new sessions"), and the daemon switches a terminal session's model by typing just that. So around
// each `/model` the daemon types (model-confirm.ts's typeAsking, from the session's model route), this notes the `model`
// in the user settings first, present or absent, and once Claude Code has saved the pick, puts the noted value back
// exactly. Measured on 2.1.325: the running session stays on its pick, and a new session starts on the noted value.
//
// Only what it can tell is Claude Code's save of one of the daemon's own picks is put back. Anything else found there is
// left: a `/model` typed at the computer to another model, and any change of `model` through the Settings screens in
// between (their writer's last-change record says so, even when it's the same value as the pick). A `/model` typed at the
// computer is Claude Code's own business and is never touched.
//
// The write: the bytes of that one value, by agent-settings-edit.ts's position edit with its checks (no link, not
// read-only, valid JSON, nothing else moved, the file looked at again last thing). No backup and no Undo record: what it
// replaces is Claude Code's write of the session's pick, and a backup of that would push the owner's own out of the 20 kept.

import { jsonEditPath, openForEdit, readCurrent, readLast, textOf, parseJson, fileOf, writeAtomic, EditRefused } from './agent-settings-edit.ts'
import type { AskTyped } from './model-confirm.ts'
import { log } from './util.ts'

/** The settings' `model`: the word saved, or null when there's no such key. */
export type Saved = string | null

/** What's in the file now: its `model` and its hash (null: no file), or why it can't be said. */
export type Look = { ok: true; model: Saved; hash: string | null } | { ok: false; why: string }

/** Putting [to] back over the file whose hash is [hash]: done, the file moved since (look again), or the refusal's code. */
export type Restored = 'ok' | 'changed' | string

/** The Settings screens' last change, from their writer's own record. */
export type LastWrite = { key: string; wrote: string } | null

export type KeeperDeps = {
  look(): Look
  restore(to: Saved, hash: string | null): Restored
  lastWrite(): LastWrite
  sleep(ms: number): Promise<void>
  now(): number
  log(...parts: unknown[]): void
}

/** The pick a typed command makes: `/model <value>` its value, `/model default` no key; anything else isn't a pick. */
export function pickOf(command: string): Saved | undefined {
  const m = /^\/model (\S+)$/.exec(command.trim())
  if (!m) return undefined
  return m[1] === 'default' ? null : m[1]!
}

/** Whether the typed `/model` may have saved: not when it wasn't typed, nor when Claude Code's question was answered No. */
export function mayHaveSaved(t: AskTyped): boolean {
  if (!t?.typed?.ok) return false
  return !(t.asked && t.answered === 'no')
}

const same = (a: Saved, b: Saved) => (a === null || b === null ? a === b : a.trim().toLowerCase() === b.trim().toLowerCase())

/**
 * What to do with the file's `model` [now], given the [noted] value and the [picks] in flight: still the noted value is
 * waiting (Claude Code hasn't saved yet, or won't); a pick in flight is put back; anything else is someone else's.
 */
export function verdict(now: Saved, noted: Saved, picks: readonly Saved[]): 'wait' | 'restore' | 'leave' {
  if (same(now, noted)) return 'wait'
  return picks.some((p) => same(p, now)) ? 'restore' : 'leave'
}

/** One noted value and the switches that share it: two switches close together keep the first one's. */
type Hold = { noted: Saved; picks: Saved[]; pending: number; mark: string; over: boolean }
const markOf = (l: LastWrite) => (l ? `${l.key}\u0000${l.wrote}` : '')

/** How often the file is looked at, and for how long after a switch (Claude Code checks a model for up to 15 s first). */
const POLL_MS = 100
const WAIT_MS = 20_000

export function makeKeeper(deps: KeeperDeps, o: { pollMs?: number; waitMs?: number } = {}) {
  const pollMs = o.pollMs ?? POLL_MS
  const waitMs = o.waitMs ?? WAIT_MS
  let hold: Hold | null = null
  const running = new Set<Promise<void>>()
  /** A test's way in, between the note and the typing. */
  const testHooks: { afterNote?: () => void | Promise<void> } = {}

  function begin(pick: Saved): Hold | null {
    // One given up on (a change of someone else's was found) is no use to a new switch: it notes afresh.
    if (hold && !hold.over) {
      hold.picks.push(pick)
      hold.pending++
      return hold
    }
    const l = deps.look()
    if (!l.ok) {
      deps.log('model default not noted', l.why)
      return null
    }
    // The same as saved: Claude Code's save changes nothing.
    if (same(l.model, pick)) return null
    hold = { noted: l.model, picks: [pick], pending: 1, mark: markOf(deps.lastWrite()), over: false }
    return hold
  }

  function end(h: Hold): void {
    h.pending--
    if (h.pending <= 0 && hold === h) hold = null
  }

  /** One look: 'wait' to look again, 'done' when there's nothing more for this switch to do. */
  function step(h: Hold): 'wait' | 'done' {
    if (h.over) return 'done'
    const last = deps.lastWrite()
    if (markOf(last) !== h.mark && last?.key === 'model') {
      h.over = true
      deps.log('model default left as changed')
      return 'done'
    }
    const l = deps.look()
    if (!l.ok) {
      h.over = true
      deps.log('model default not kept', l.why)
      return 'done'
    }
    const v = verdict(l.model, h.noted, h.picks)
    if (v === 'wait') return 'wait'
    if (v === 'leave') {
      h.over = true
      deps.log('model default left as changed')
      return 'done'
    }
    const r = deps.restore(h.noted, l.hash)
    if (r === 'changed') return 'wait'
    if (r === 'ok') {
      deps.log('model default kept after switch')
      return 'done'
    }
    h.over = true
    deps.log('model default not kept', r)
    return 'done'
  }

  async function watch(h: Hold): Promise<void> {
    try {
      for (const until = deps.now() + waitMs; deps.now() < until; ) {
        await deps.sleep(pollMs)
        if (step(h) === 'done') return
      }
    } finally {
      end(h)
    }
  }

  /**
   * Run [switching], the typing of [command], keeping the default model around it when it's a `/model`. Its answer goes
   * back as it came, once a save already made has been put back; a save still to come is waited for after.
   */
  async function around<T extends AskTyped>(command: string, switching: () => Promise<T>): Promise<T> {
    const pick = pickOf(command)
    const h = pick === undefined ? null : begin(pick)
    if (!h) return switching()
    let result: T
    try {
      await testHooks.afterNote?.()
      result = await switching()
    } catch (e) {
      // It may have been typed: watch as if it was.
      const w = watch(h)
      running.add(w)
      void w.finally(() => running.delete(w))
      throw e
    }
    if (!mayHaveSaved(result)) {
      end(h)
      return result
    }
    if (step(h) === 'done') end(h)
    else {
      const w = watch(h)
      running.add(w)
      void w.finally(() => running.delete(w))
    }
    return result
  }

  /** Resolves once no switch is waiting for Claude Code's save (for tests). */
  async function idle(): Promise<void> {
    while (running.size) await Promise.all([...running])
  }

  return { around, idle, testHooks }
}

/** The real file at [file]: read without following a link, written by the settings writer's own position edit. */
export function fileDeps(file: string): KeeperDeps {
  return {
    look(): Look {
      try {
        const cur = readCurrent(file)
        if (!cur) return { ok: true, model: null, hash: null }
        const text = textOf(cur.bytes)
        const doc = text === null ? null : parseJson(text)
        if (!doc) return { ok: false, why: 'file_malformed' }
        if (!Object.hasOwn(doc, 'model')) return { ok: true, model: null, hash: cur.hash }
        return typeof doc.model === 'string' ? { ok: true, model: doc.model, hash: cur.hash } : { ok: false, why: 'unusual_value' }
      } catch (e) {
        return { ok: false, why: e instanceof EditRefused ? e.code : 'file_unreadable' }
      }
    },
    restore(to: Saved, hash: string | null): Restored {
      try {
        const { cur, text } = openForEdit('claude', file, hash)
        if (!cur || text === null) return 'changed'
        const next = Buffer.from(jsonEditPath(text, ['model'], to), 'utf8')
        writeAtomic(file, next, cur.stat, () => {
          if ((readCurrent(file)?.hash ?? null) !== hash) throw new EditRefused(409, 'file_changed', '')
        })
        return 'ok'
      } catch (e) {
        if (e instanceof EditRefused) return e.code === 'file_changed' ? 'changed' : e.code
        return (e as NodeJS.ErrnoException)?.code ?? 'write_failed'
      }
    },
    lastWrite(): LastWrite {
      const l = readLast('claude')
      return l ? { key: l.key, wrote: l.wrote } : null
    },
    sleep: (ms) => new Promise((r) => setTimeout(r, ms)),
    now: () => Date.now(),
    log: (...parts) => log(...parts),
  }
}

/** The daemon's one keeper, on Claude Code's user settings. */
export const defaultKeeper = makeKeeper(fileDeps(fileOf('claude', {})))

/** [switching] (typing [command] into a session's terminal), keeping the default model around it. */
export function keepDefaultAround<T extends AskTyped>(command: string, switching: () => Promise<T>): Promise<T> {
  return defaultKeeper.around(command, switching)
}
