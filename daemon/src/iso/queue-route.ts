// The queue for the apps (docs/PROTOCOL.md, "From the server's command", "The queue"): `GET /api/isolated/queue` lists the starts that wait
// for a place, and `POST /api/isolated/queue/{id}/remove` takes one out. For a paired device (or the admin token), as the rest of the
// isolated settings; the command's own routes for the same are in iso/command.ts. A task is told only by its first line.
import { Refusal, answer, type Exchange, type Route } from '../http/kit.ts'
import { refuseIsolatedHere } from './here.ts'
import { queueWire, unqueue } from './queue.ts'
import { readToken } from './token.ts'

const ONE = /^\/api\/isolated\/queue\/([^/]+)\/remove$/

export const isolatedQueueRoute: Route = async (call: Exchange) => {
  if (call.path === '/api/isolated/queue') {
    if (call.method !== 'GET') return false
    refuseIsolatedHere()
    answer(call.res, 200, { queue: queueWire([readToken()?.value ?? ''].filter(Boolean)) })
    return true
  }
  const m = ONE.exec(call.path)
  if (!m || call.method !== 'POST') return false
  refuseIsolatedHere()
  const done = unqueue(m[1])
  if (done === 'unknown') throw new Refusal(404, 'isolated_queue_unknown', 'That start isn’t waiting in the queue any more.')
  if (done === 'starting') throw new Refusal(409, 'isolated_run_starting', 'It is starting just now, so it can’t be taken out. Try again in a moment.')
  answer(call.res, 200, { id: m[1], isRemoved: true })
  return true
}
