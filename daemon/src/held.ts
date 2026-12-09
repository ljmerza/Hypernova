// Fork: held prompts (docs/PROTOCOL.md, "Held prompts"). A prompt the phone sends while Claude waits
// on the owner (an approval, a question or a plan, or a dialog or menu its terminal shows instead
// of the input box) isn't refused: it waits here, per session, oldest first, and is typed in once
// Claude Code's input box is back, however the ask was answered (the phone, a notification, the
// terminal, the 10-minute auto-deny). Kept in <support>/held.json, so a daemon restart keeps them.
// What "ready" means and how a prompt is typed come from the prompt route (http.ts, useHeldOps):
// this file only keeps the line and works through it.
// A rename asked for while Claude waits on the owner waits in the same line, as `/rename <name>` (docs/PROTOCOL.md,
// "Session menu"): in the order it was asked among held prompts, only the newest name, and not a held prompt to the
// clients (`parked`) but the session's pending name.
import { join } from 'node:path'
import { randomUUID } from 'node:crypto'
import { STATE_DIR, log, loadJson, storeJson } from './util.ts'
import { splitEnclosures, withEnclosures, type Attachment } from './attachments.ts'

/**
 * One held prompt: the prompt as Claude Code gets it (attachments as @-mentions first), and the phone
 * send it came from. [editing]: the owner has it open to change: it's never sent, nor anything behind it,
 * until they save or cancel, however long that takes and whatever Claude does meanwhile.
 * [rename]: a pending rename, its [prompt] the `/rename` that gives the session this name.
 */
type HeldPrompt = { id: string; prompt: string; at: number; clientId: string | null; editing?: boolean; rename?: string }
/**
 * As a session's `parked` shows it, under the wire's names: the text without its @-mentions, the files apart,
 * as the session's `upcoming` does. [Entry] keeps its own names: it is what held.json holds.
 */
export type HeldView = { ref: string; content: string; documents?: Attachment[]; moment: number; sendRef: string | null; openForChange?: true }

/** Whether a session's input box could be back: `ready` to try, `wait` for now, `ended` (or gone): nothing will take it. */
export type HeldReady = 'ready' | 'wait' | 'ended'
/** Prompts that left the line without reaching Claude, as a notice's `unsent` names them. */
export type HeldUnsent = { reason: 'returned' | 'dropped'; text: string; prompts: { text: string; clientId: string | null }[] }
export type HeldOps = {
  /** Whether [prompt], next in line, can go: a command waits for the turn to end, and a message for a command ahead of it. */
  ready: (sessionId: string, prompt?: string) => HeldReady
  /** Type it in, as the prompt route does; throws the route's error (with its `code`) when it can't. */
  send: (sessionId: string, prompt: string, clientId: string | null) => Promise<void>
  /** The session's held prompts changed: its clients hear of it. */
  changed: (sessionId: string) => void
  /** Prompts that won't be sent: the session's notice says so, and the phone takes their text back. */
  unsent: (sessionId: string, u: HeldUnsent) => void
  /** A pending rename was typed: the session takes the name now, before Claude Code's own record of it is read. */
  renamed?: (sessionId: string, name: string) => void
}

/** A session that ended keeps its held prompts this long (it may be resumed at once), then they go. */
export const HELD_ENDED_MS = 30_000
/** How often the line is looked at besides the moments that may have brought the box back. */
export const HELD_TICK_MS = 3000
/** After a try the box didn't take, the next waits this long (a session changes many times a second while Claude works). */
export const HELD_RETRY_MS = 1500

const STORE_PATH = join(STATE_DIR, 'held.json')
let held: Record<string, HeldPrompt[]> = load()
let ops: HeldOps | null = null
/** The prompt being typed now, by session: it can't be edited or removed meanwhile. */
const sending = new Map<string, string>()
/** When each session was first seen ended while it had held prompts. */
const endedSince = new Map<string, number>()
const kicks = new Map<string, NodeJS.Timeout>()
/** When each session's last try failed. */
const failedAt = new Map<string, number>()
let ticker: NodeJS.Timeout | null = null

function load(): Record<string, HeldPrompt[]> {
  const o = loadJson<Record<string, unknown> | null>(STORE_PATH, null)
  const out: Record<string, HeldPrompt[]> = {}
  if (!o || typeof o !== 'object' || Array.isArray(o)) return out
  for (const [sid, list] of Object.entries(o)) {
    if (!Array.isArray(list)) continue
    const ok = list.filter((e): e is HeldPrompt => !!e && typeof e.id === 'string' && typeof e.prompt === 'string').map((e) => ({ id: e.id, prompt: e.prompt, at: Number(e.at) || Date.now(), clientId: typeof e.clientId === 'string' ? e.clientId : null, ...(e.editing === true ? { editing: true } : {}), ...(typeof e.rename === 'string' ? { rename: e.rename } : {}) }))
    if (ok.length) out[sid] = ok
  }
  return out
}

function save(): void {
  try {
    storeJson(STORE_PATH, held)
  } catch (e) {
    log('held prompts not saved', e)
  }
}

/** The prompts held for a session, oldest first. */
export const heldOf = (sessionId: string): readonly HeldPrompt[] => held[sessionId] ?? []

/** A session's `parked`, only when something is held: a session with none looks as it did before. */
export function heldView(sessionId: string): { held?: HeldView[] } {
  const list = held[sessionId]?.filter((e) => e.rename === undefined)
  if (!list?.length) return {}
  return {
    held: list.map((e) => {
      const { text, files } = splitEnclosures(e.prompt)
      return { ref: e.id, content: text, ...(files.length ? { documents: files } : {}), moment: e.at, sendRef: e.clientId, ...(e.editing ? { openForChange: true as const } : {}) }
    }),
  }
}

/** The way the line is worked through (the prompt route's, http.ts). Starts looking if anything is held from before a restart. */
export function useHeldOps(o: HeldOps): void {
  ops = o
  if (Object.keys(held).length) tickSoon()
}

/** Hold [prompt] for session [sessionId], behind any held before it. */
export function hold(sessionId: string, prompt: string, clientId: string | null): HeldPrompt {
  const e: HeldPrompt = { id: randomUUID(), prompt, at: Date.now(), clientId }
  held[sessionId] = [...(held[sessionId] ?? []), e]
  save()
  ops?.changed(sessionId)
  tickSoon()
  return e
}

/**
 * Rename session [sessionId] to [name] once it's ready: behind anything held before it, in place of a rename
 * still pending (only the newest name is typed). One being typed right now can't be called back, so this goes after it.
 */
export function holdRename(sessionId: string, name: string): void {
  const typing = sending.get(sessionId)
  const others = (held[sessionId] ?? []).filter((e) => e.rename === undefined || e.id === typing)
  held[sessionId] = [...others, { id: randomUUID(), prompt: `/rename ${name}`, at: Date.now(), clientId: null, rename: name }]
  save()
  ops?.changed(sessionId)
  tickSoon()
  kickHeld(sessionId)
}

/** The name session [sessionId] takes once it's ready; null when no rename is pending. */
export function pendingName(sessionId: string): string | null {
  const list = held[sessionId] ?? []
  for (let i = list.length - 1; i >= 0; i--) if (list[i]!.rename !== undefined && list[i]!.id !== sending.get(sessionId)) return list[i]!.rename!
  return null
}

/** The session took a name at once: a rename still pending from before would undo it, so it goes, unsent. */
export function forgetRename(sessionId: string): void {
  const stale = (held[sessionId] ?? []).filter((e) => e.rename !== undefined && e.id !== sending.get(sessionId)).map((e) => e.id)
  if (!stale.length) return
  take(sessionId, stale)
  ops?.changed(sessionId)
}

/**
 * Prompts taken out of a queue ahead of anything held (they were sent first): [editing] on the one the
 * owner opened. In the order given.
 */
export function holdFirst(sessionId: string, list: { prompt: string; at: number; clientId: string | null; editing?: boolean }[]): HeldPrompt[] {
  const made: HeldPrompt[] = list.map((e) => ({ id: randomUUID(), prompt: e.prompt, at: e.at, clientId: e.clientId, ...(e.editing ? { editing: true } : {}) }))
  if (!made.length) return made
  held[sessionId] = [...made, ...(held[sessionId] ?? [])]
  save()
  ops?.changed(sessionId)
  tickSoon()
  return made
}

/** The line goes on under the session its conversation moved to (/clear): ahead of anything held there. */
export function moveHeld(from: string, to: string): void {
  const list = held[from]
  if (!list?.length || from === to) return
  delete held[from]
  endedSince.delete(from)
  failedAt.delete(from)
  held[to] = [...list, ...(held[to] ?? [])]
  save()
  ops?.changed(from)
  ops?.changed(to)
  kickHeld(to)
}

/** The session holding held prompt [heldId], the one asked about or the one it moved on to. */
export const holdsIt = (sessionId: string, heldId: string): boolean => !!held[sessionId]?.some((x) => x.id === heldId)

/** New words for a held prompt, its files kept, and no longer being edited. `gone`: no such prompt (sent, or removed); `sending`: being typed now. */
export function editHeld(sessionId: string, heldId: string, text: string): 'ok' | 'gone' | 'sending' {
  const e = held[sessionId]?.find((x) => x.id === heldId)
  if (!e || e.rename !== undefined) return 'gone'
  if (sending.get(sessionId) === heldId) return 'sending'
  e.prompt = withEnclosures(text, splitEnclosures(e.prompt).files.map((f) => f.location))
  delete e.editing
  save()
  ops?.changed(sessionId)
  kickHeld(sessionId)
  return 'ok'
}

/**
 * The owner opened a held prompt to change it, or stopped without changing it. Being typed right
 * now, it can't be held back: `sending`. [drain] is what obeys this, so it holds whatever the screen does.
 */
export function setHeldEditing(sessionId: string, heldId: string, on: boolean): 'ok' | 'gone' | 'sending' {
  const e = held[sessionId]?.find((x) => x.id === heldId)
  if (!e || e.rename !== undefined) return 'gone'
  if (sending.get(sessionId) === heldId) return on ? 'sending' : 'gone'
  if (on) e.editing = true
  else delete e.editing
  save()
  ops?.changed(sessionId)
  if (!on) kickHeld(sessionId)
  return 'ok'
}

/** Take a held prompt back: it's never sent. The same answers as [editHeld]. */
export function removeHeld(sessionId: string, heldId: string): 'ok' | 'gone' | 'sending' {
  if (!held[sessionId]?.some((x) => x.id === heldId)) return 'gone'
  if (sending.get(sessionId) === heldId) return 'sending'
  take(sessionId, [heldId])
  ops?.changed(sessionId)
  return 'ok'
}

function take(sessionId: string, ids: string[]): void {
  const left = (held[sessionId] ?? []).filter((e) => !ids.includes(e.id))
  if (left.length) held[sessionId] = left
  else {
    delete held[sessionId]
    endedSince.delete(sessionId)
    failedAt.delete(sessionId)
  }
  save()
}

/**
 * Something that may have brought session [sessionId]'s input box back (an ask answered, its state
 * or its menu changed): look at its line in a moment, once the burst of changes has settled.
 */
export function kickHeld(sessionId: string | null | undefined): void {
  if (!sessionId || !held[sessionId] || kicks.has(sessionId)) return
  kicks.set(
    sessionId,
    setTimeout(() => {
      kicks.delete(sessionId)
      void drain(sessionId)
    }, 300),
  )
}

function tickSoon(): void {
  if (ticker) return
  ticker = setInterval(tick, HELD_TICK_MS)
  ticker.unref?.()
}

/** Every few seconds while anything is held: each session's line, and the ones whose session ended for good. */
export function tick(now = Date.now()): void {
  const ids = Object.keys(held)
  if (!ids.length && ticker) {
    clearInterval(ticker)
    ticker = null
  }
  for (const sid of ids) {
    if (ops?.ready(sid) === 'ended') {
      const since = endedSince.get(sid) ?? now
      endedSince.set(sid, since)
      if (now - since >= HELD_ENDED_MS && !sending.has(sid)) drop(sid, 'The session ended')
      continue
    }
    endedSince.delete(sid)
    void drain(sid)
  }
}

/** Every prompt held for [sessionId] goes, unsent: the notice names them so the phone takes their text back. */
function drop(sessionId: string, why: string): void {
  const all = held[sessionId] ?? []
  if (!all.length) return
  take(sessionId, all.map((e) => e.id))
  ops?.changed(sessionId)
  const list = all.filter((e) => e.rename === undefined)
  const n = list.length
  log('held prompts dropped:', why, sessionId.slice(0, 8), n)
  if (n) {
    ops?.unsent(sessionId, {
      reason: 'dropped',
      text: `${why}, so ${n === 1 ? 'a held message wasn’t' : `${n} held messages weren’t`} sent.`,
      prompts: list.map((e) => ({ text: splitEnclosures(e.prompt).text, clientId: e.clientId })),
    })
  }
  // A rename gives no text back: "/rename …" is no message for anyone's box.
  const name = [...all].reverse().find((e) => e.rename !== undefined)?.rename
  if (name !== undefined) ops?.unsent(sessionId, { reason: 'dropped', text: `${why}, so it wasn’t renamed “${name}”.`, prompts: [] })
}

/**
 * Type session [sessionId]'s held prompts in, oldest first, one at a time, while its box takes
 * them (Claude Code queues the ones after the first while Claude works). One the box doesn't take
 * stays first in line for the next look, except: it went into the box but Enter didn't send it
 * (the route's `unnoticed`, `undelivered`), so it's in the terminal's box now ("returned"); or the conversation
 * went on in another session, or the session is gone, so none of them will go ("dropped").
 */
export async function drain(sessionId: string, now = Date.now): Promise<void> {
  if (!ops || sending.has(sessionId) || now() - (failedAt.get(sessionId) ?? 0) < HELD_RETRY_MS) return
  for (;;) {
    const e = held[sessionId]?.[0]
    // Being edited: it stays, and so does everything behind it. Nothing else lets it go.
    if (!e || e.editing || ops.ready(sessionId, e.prompt) !== 'ready') return
    sending.set(sessionId, e.id)
    let code: string | null = null
    try {
      await ops.send(sessionId, e.prompt, e.clientId)
    } catch (err: any) {
      code = String(err?.code ?? 'failed')
    } finally {
      sending.delete(sessionId)
    }
    if (code !== null) failedAt.set(sessionId, now())
    if (code === null) {
      take(sessionId, [e.id])
      if (e.rename !== undefined) ops.renamed?.(sessionId, e.rename)
      ops.changed(sessionId)
      continue
    }
    if (code === 'unnoticed' || code === 'undelivered') {
      take(sessionId, [e.id])
      ops.changed(sessionId)
      if (e.rename !== undefined) ops.unsent(sessionId, { reason: 'returned', text: `The rename to “${e.rename}” is in the terminal’s input box but wasn’t sent. Open the terminal to send it.`, prompts: [] })
      else ops.unsent(sessionId, { reason: 'returned', text: 'A held message is in the terminal’s input box but wasn’t sent. Open the terminal to send it.', prompts: [{ text: splitEnclosures(e.prompt).text, clientId: e.clientId }] })
      return
    }
    if (code === 'moved_on') return drop(sessionId, 'This conversation went on in another session')
    if (code === 'chat_missing') {
      // Nowhere left to say so.
      take(sessionId, (held[sessionId] ?? []).map((x) => x.id))
      return
    }
    // Claude asks again, unsent text in the box, the terminal busy or starting: next time.
    return
  }
}
