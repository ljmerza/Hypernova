// Review and bring back for the apps (docs/PROTOCOL.md, "Review and bring back"): an isolated session's copy as a list of files with their diffs,
// the uncommitted changes as a patch the server keeps, and its commits brought into the real folder. For a paired device (or the admin token),
// as the other isolated routes. The git work is iso/review.ts; this reads the request and answers.
import { Refusal, answer, type Exchange, type Route } from '../http/kit.ts'
import { refuseIsolatedHere } from './here.ts'
import { bringBack, diffCopy, patchCopy, projectOf, reviewCopy, type Copy, type Part } from './review.ts'
import { folderContext, stickyOf } from './sessions.ts'

const PATH = /^\/api\/chats\/([0-9a-f-]{36})\/isolated-review(?:\/(diff|patch|bring))?$/
const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

export type ReviewHost = {
  /** Whether a running container has session [id]. */
  running: (id: string) => boolean
  /** The git place for a folder a running isolated session can write (iso/sessions.ts, gitPlaceFor). */
  placeFor: (folder: string) => { program: string; args: string[] } | null
  /** The folder session [id] runs in, if the server knows that session. */
  folderOf: (id: string) => string | null
  log: (...parts: unknown[]) => void
}

export const isolatedReviewRoute = (o: ReviewHost): Route => async (call: Exchange) => {
  const m = PATH.exec(call.path)
  if (!m) return false
  const id = m[1]
  const what = m[2]
  const wantsGet = what === undefined || what === 'diff'
  if (call.method !== (wantsGet ? 'GET' : 'POST')) return false
  refuseIsolatedHere()
  const e = stickyOf(id)
  if (!e) throw new Refusal(404, 'not_isolated', 'That isn’t an isolated session.')
  const running = o.running(id)
  const copy = (read: boolean): Copy => ({
    folder: e.cwd, start: e.start, place: read && running ? o.placeFor(e.cwd) : null,
    suggest: async (start) => {
      const there = e.startedBy ? o.folderOf(e.startedBy) : null
      return there ? projectOf(there, start) : null
    },
  })
  if (what === undefined) {
    answer(call.res, 200, await reviewCopy(copy(true)))
    return true
  }
  if (what === 'diff') {
    const part = call.url.searchParams.get('part')
    const location = call.url.searchParams.get('location')
    if ((part !== 'committed' && part !== 'uncommitted') || typeof location !== 'string' || location === '') {
      throw new Refusal(400, 'location_wrong', 'A diff is asked for a part (committed or uncommitted) and a file.')
    }
    answer(call.res, 200, await diffCopy(copy(true), part as Part, location))
    return true
  }
  // What writes (a patch file here, git in the real folder) waits for the session to end: its copy is changing until then.
  if (running) throw new Refusal(409, 'isolated_running', 'The session is still running. Do this once it has ended.')
  const body = await call.body()
  const b = isObj(body) ? body : {}
  if (what === 'patch') {
    answer(call.res, 200, await patchCopy(copy(false), id))
    return true
  }
  const out = await bringBack(copy(false), folderContext(), {
    how: b.how as 'apply' | 'branch', folder: b.folder as string, branch: typeof b.branch === 'string' ? b.branch : '', head: b.head as string, isSure: b.sure === true,
  })
  o.log('isolated bring back', id.slice(0, 8), out.how, out.count)
  answer(call.res, 200, out)
  return true
}
