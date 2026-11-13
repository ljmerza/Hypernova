// Scheduled ("deferred") messages: every path that is /v2/deferred or under it.
import { answer, Refusal, type Call } from './kit.ts'
import type { Deferred, SessionsHost } from './sessions.ts'
import { obj, refuse, STORE_WORDS, W } from './sessions-words.ts'

const ITEM = /^\/v2\/deferred\/([A-Za-z0-9_-]+)$/
const ACTION = /^\/v2\/deferred\/([A-Za-z0-9_-]+)\/(retry|send-now)$/

/** Answers every /v2/deferred call; what no row answers is 404 not_found "Unknown endpoint.". */
export async function deferredRoute(host: SessionsHost, call: Call): Promise<void> {
  try {
    await route(host, call)
  } catch (e) {
    if (e instanceof Refusal) throw e // our own refusals, as they are
    const r = host.deferredRefusal(e)
    if (r === null) throw e // the sending piece's refusals and anything else pass through
    const known = STORE_WORDS[r.code]
    if (known) throw refuse(known[0], r.code, known[1])
    throw refuse(400, r.code, r.message)
  }
}

const notFound = (): Refusal => refuse(404, 'not_found', STORE_WORDS['not_found']![1])
const given = (v: unknown): boolean => v !== undefined && v !== null

async function route(host: SessionsHost, call: Call): Promise<void> {
  const { path, method } = call
  const store = host.deferred()
  const v = (x: Deferred) => host.deferredView(x)

  if (path === '/v2/deferred') {
    if (method === 'GET') {
      const session = call.url.searchParams.get('session') ?? undefined
      answer(call.res, 200, { items: store.list(session).map(v), paused: store.paused() })
      return
    }
    if (method === 'POST') {
      const body = obj(await call.body())
      const hasNew = given(body.newSession)
      if (!hasNew && (typeof body.sessionId !== 'string' || body.sessionId === '')) {
        throw refuse(400, 'bad_session', W.badSession)
      }
      // A new session (in Bypass, say) is checked by the sending piece; a run is confirmed only by an explicit true.
      const newSession = hasNew ? host.checkScheduledStart(body.newSession, body.confirmRun === true) : undefined
      const files = host.attachedFiles(body)
      let text: unknown = body.text
      if (files.length > 0 && (body.text === undefined || typeof body.text === 'string')) {
        text = host.withAttachments(typeof body.text === 'string' ? body.text.trim() : '', files)
      }
      const o: { sessionId?: unknown; newSession?: unknown; text: unknown; when: unknown } = { text, when: body.when }
      if (body.sessionId !== undefined) o.sessionId = body.sessionId
      if (hasNew) o.newSession = newSession
      const item = store.add(o)
      answer(call.res, 200, { item: v(item) })
      return
    }
    throw refuse(404, 'not_found', W.unknown)
  }

  if (path === '/v2/deferred/paused' && method === 'POST') {
    const body = obj(await call.body())
    if (typeof body.paused !== 'boolean') throw refuse(400, 'bad_value', W.badPaused)
    store.pauseAll(body.paused)
    answer(call.res, 200, { paused: store.paused() })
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
      if (given(body.newSession)) edit.newSession = host.checkScheduledStart(body.newSession, body.confirmRun === true)
      let files: string[] | undefined
      if (body.attachments !== undefined) {
        const had = v(item).files.map(f => f.path)
        files = host.attachedFiles(body, had)
      }
      if (body.text !== undefined || files !== undefined) edit.text = host.editedText(item, body.text, files)
      if (body.when !== undefined) edit.when = body.when
      const out = store.edit(id, edit)
      answer(call.res, 200, { item: v(out) })
      return
    }
    if (method === 'DELETE') {
      if (!store.cancel(id)) throw notFound()
      answer(call.res, 200, { ok: true })
      return
    }
    throw refuse(404, 'not_found', W.unknown)
  }

  m = ACTION.exec(path)
  if (m && method === 'POST') {
    const id = m[1]!
    const out = m[2] === 'retry' ? store.retry(id) : host.sendNow(id)
    answer(call.res, 200, { item: v(out) })
    return
  }
  throw refuse(404, 'not_found', W.unknown)
}
