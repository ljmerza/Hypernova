// Scheduled ("deferred") messages: every path that is /api/later or under it.
// The store (host.deferred()) keeps its own names and words (it saves its items to disk as they are), so this
// piece is the edge: bodies are read in the wire's names and handed to the store in the store's; items go out
// through host.deferredView, which gives the wire's shape.
import { answer, Refusal, type Exchange } from './kit.ts'
import type { Deferred, SessionsHost } from './sessions.ts'
import { obj, refuse, STORE_WORDS, W } from './sessions-words.ts'

const BASE = '/api/later'
const ITEM = /^\/api\/later\/([A-Za-z0-9_-]+)$/
const ACTION = /^\/api\/later\/([A-Za-z0-9_-]+)\/(again|deliver-now)$/

/** Answers every /api/later call; what no row answers is 404 nothing_there "Unknown endpoint.". */
export async function deferredRoute(host: SessionsHost, call: Exchange): Promise<void> {
  try {
    await route(host, call)
  } catch (e) {
    if (e instanceof Refusal) throw e // our own refusals, as they are
    const r = host.deferredRefusal(e)
    if (r === null) throw e // the sending piece's refusals and anything else pass through
    const known = STORE_WORDS[r.code]
    if (known) throw refuse(known[0], known[1], known[2])
    throw refuse(400, r.code, r.message)
  }
}

export const isDeferredPath = (path: string): boolean => path === BASE || path.startsWith(BASE + '/')

const notFound = (): Refusal => refuse(404, 'nothing_there', STORE_WORDS['not_found']![2])
const unknown = (): Refusal => refuse(404, 'nothing_there', W.unknown)
const given = (v: unknown): boolean => v !== undefined && v !== null

/** Wire key → the store's key, for a new session's fields (`startChat` on the wire, `newSession` in the store). */
const NEW_SESSION_KEYS: Record<string, string> = { directory: 'folder', engine: 'agent', askMode: 'permissionMode', heading: 'title' }
/** Wire key → the store's key, for `schedule` (`when` in the store). */
const WHEN_KEYS: Record<string, string> = { category: 'kind', moment: 'at', weekPattern: 'days', clock: 'time' }
/** Wire word → the store's word, for the schedule's kind (`DeferredItem.when.kind` rows). Other words go as they are. */
const WHEN_KINDS: Record<string, string> = { once: 'at', weekly: 'repeat', resting: 'idle', cap_hit: 'limit' }
/**
 * The store's own words `idle` and `limit`, renamed on the wire in Change 5: from a phone they are a condition the
 * store doesn't know, refused as the store refuses one (`bad_when`) before anything reaches it.
 */
const STORE_ONLY_KINDS: ReadonlySet<string> = new Set(['idle', 'limit'])

const isPlain = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === 'object' && !Array.isArray(v)

function rekey(v: Record<string, unknown>, keys: Record<string, string>): Record<string, unknown> {
  const out: Record<string, unknown> = {}
  for (const [k, x] of Object.entries(v)) out[Object.hasOwn(keys, k) ? keys[k]! : k] = x
  return out
}

/** A new session as the store names it. Anything that isn't an object goes as it is (the checks refuse it). */
export function storeNewSession(v: unknown): unknown {
  return isPlain(v) ? rekey(v, NEW_SESSION_KEYS) : v
}

/** A schedule as the store names it. Anything that isn't an object goes as it is (the store refuses what it can't take). */
export function storeWhen(v: unknown): unknown {
  if (!isPlain(v)) return v
  const out = rekey(v, WHEN_KEYS)
  if (typeof out['kind'] === 'string' && STORE_ONLY_KINDS.has(out['kind'])) {
    const [status, code, words] = STORE_WORDS['bad_when']!
    throw refuse(status, code, words)
  }
  if (typeof out['kind'] === 'string' && Object.hasOwn(WHEN_KINDS, out['kind'])) out['kind'] = WHEN_KINDS[out['kind']]
  return out
}

async function route(host: SessionsHost, call: Exchange): Promise<void> {
  const { path, method } = call
  const store = host.deferred()
  const v = (x: Deferred) => host.deferredView(x)

  if (path === BASE) {
    if (method === 'GET') {
      const session = call.url.searchParams.get('chat') ?? undefined
      answer(call.res, 200, { scheduled: store.list(session).map(v), onHold: store.paused() })
      return
    }
    if (method === 'POST') {
      const body = obj(await call.body())
      const hasNew = given(body.startChat)
      if (!hasNew && (typeof body.chatRef !== 'string' || body.chatRef === '')) {
        throw refuse(400, 'chat_unusable', W.badSession)
      }
      // A new session (in Bypass, say) is checked by the sending piece; a run is confirmed only by an explicit true.
      const newSession = hasNew ? host.checkScheduledStart(storeNewSession(body.startChat), body.confirmRun === true) : undefined
      const files = host.attachedFiles(body)
      let text: unknown = body.content
      if (files.length > 0 && (body.content === undefined || typeof body.content === 'string')) {
        text = host.withAttachments(typeof body.content === 'string' ? body.content.trim() : '', files)
      }
      const o: { sessionId?: unknown; newSession?: unknown; text: unknown; when: unknown } = { text, when: storeWhen(body.schedule) }
      if (body.chatRef !== undefined) o.sessionId = body.chatRef
      if (hasNew) o.newSession = newSession
      const item = store.add(o)
      answer(call.res, 200, { planned: v(item) })
      return
    }
    throw unknown()
  }

  if (path === `${BASE}/hold-all` && method === 'POST') {
    const body = obj(await call.body())
    if (typeof body.onHold !== 'boolean') throw refuse(400, 'setting_wrong', W.badPaused)
    store.pauseAll(body.onHold)
    answer(call.res, 200, { onHold: store.paused() })
    return
  }

  let m = ITEM.exec(path)
  if (m) {
    const id = m[1]!
    if (method === 'PUT') {
      const item = store.list().find(i => i.id === id)
      if (!item) throw notFound()
      const body = obj(await call.body())
      const edit: { text?: unknown; when?: unknown; newSession?: unknown } = {}
      if (given(body.startChat)) edit.newSession = host.checkScheduledStart(storeNewSession(body.startChat), body.confirmRun === true)
      let files: string[] | undefined
      if (body.uploads !== undefined) {
        const had = v(item).documents.map(f => f.location)
        files = host.attachedFiles(body, had)
      }
      if (body.content !== undefined || files !== undefined) edit.text = host.editedText(item, body.content, files)
      if (body.schedule !== undefined) edit.when = storeWhen(body.schedule)
      const out = store.edit(id, edit)
      answer(call.res, 200, { planned: v(out) })
      return
    }
    if (method === 'DELETE') {
      if (!store.cancel(id)) throw notFound()
      answer(call.res, 200, { success: true })
      return
    }
    throw unknown()
  }

  m = ACTION.exec(path)
  if (m && method === 'POST') {
    const id = m[1]!
    const out = m[2] === 'again' ? store.retry(id) : host.sendNow(id)
    answer(call.res, 200, { planned: v(out) })
    return
  }
  throw unknown()
}
