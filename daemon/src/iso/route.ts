// A new isolated session (docs/PROTOCOL.md, "Isolated sessions"): POST /api/chats with `isIsolated: true`. Checked
// here, before the sending piece sees it: the server setting `isolated` must be on, the confirm must be exactly
// true, the network one of two words (`lan` only while the server's "Allow local network" is on), every folder
// allowed. Then the container is prepared and the same request is handed to the sending piece, whose shared-terminal
// start becomes the container's (iso/sessions.ts, isoStart).
import type { Exchange, Route } from '../http/kit.ts'
import { Refusal } from '../http/kit.ts'
import { duringIsolatedSend, isIsolated, startNew } from './sessions.ts'
import type { Folder, Network } from './container.ts'
import { refuseIsolatedHere } from './here.ts'

const ISO_FIELDS = ['isIsolated', 'isolatedNetwork', 'isolatedFolders', 'confirmIsolated'] as const
export const FOLDERS_MAX = 8

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

/** The isolated fields of a NewSession body, checked; null when the body asks for no isolated session. */
export function isolatedAsk(b: Record<string, unknown>, on: boolean, localNetwork = false): { network: Network; folders: Folder[] } | null {
  const given = ISO_FIELDS.filter((k) => b[k] !== undefined && b[k] !== null)
  if (given.length === 0) return null
  if (b.isIsolated !== true) {
    if (b.isIsolated === false && given.length === 1) return null
    throw new Refusal(400, 'isolated_fields_alone', 'Isolated settings were sent for a session that isn’t isolated.')
  }
  if (!on) throw new Refusal(403, 'isolated_off', 'Isolated sessions are off on this server. Turn them on with hypernova isolated on.')
  if (b.confirmIsolated !== true) {
    throw new Refusal(403, 'confirm_isolated', 'An isolated session runs with every permission ask skipped inside its container. Confirm to start it.')
  }
  const network = b.isolatedNetwork === undefined || b.isolatedNetwork === null ? 'internet' : b.isolatedNetwork
  if (network !== 'internet' && network !== 'lan') throw new Refusal(400, 'isolated_network_unknown', 'The network is internet or lan.')
  if (network === 'lan' && !localNetwork) {
    throw new Refusal(403, 'isolated_network_off', 'This server keeps isolated sessions off its local network. Turn on Allow local network in Settings, under Isolated sessions, or start one with the internet only.')
  }
  const raw = b.isolatedFolders === undefined || b.isolatedFolders === null ? [] : b.isolatedFolders
  if (!Array.isArray(raw) || raw.length > FOLDERS_MAX) throw new Refusal(400, 'isolated_folders_wrong', `Extra folders are a list of at most ${FOLDERS_MAX}.`)
  const folders: Folder[] = raw.map((f) => {
    if (!isObj(f) || typeof f.location !== 'string' || (f.isWritable !== undefined && typeof f.isWritable !== 'boolean')) {
      throw new Refusal(400, 'isolated_folders_wrong', 'Each extra folder is a location and whether it’s writable.')
    }
    return { path: f.location, writable: f.isWritable === true }
  })
  if (b.engine !== undefined && b.engine !== null && b.engine !== 'claude') throw new Refusal(400, 'isolated_unsupported', 'Only Claude Code runs isolated.')
  for (const k of ['createWorkspace', 'uploads', 'trustWorkspace'] as const) {
    if (b[k] !== undefined && b[k] !== null && !(Array.isArray(b[k]) && (b[k] as unknown[]).length === 0)) {
      throw new Refusal(400, 'isolated_unsupported', 'A new folder, attachments and trusting a folder aren’t offered with an isolated session yet.')
    }
  }
  return { network, folders }
}

/** The route, in front of [next] (the sending piece's routes). */
const CHAT_PATH = /^\/api\/chats\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})(\/|$)/

/**
 * A request about an isolated session (a send, a resume, a restart): handled by the same routes, while the server
 * knows it's for one (iso/sessions.ts, duringIsolatedSend), so it goes on in a shared terminal, which becomes its
 * container, and never as a `claude agents` job or through the SDK on this machine.
 */
export function isolatedChatRoute(o: { next: Route[] }): Route {
  return async (call: Exchange) => {
    if (call.method !== 'POST') return false
    const m = CHAT_PATH.exec(call.path)
    if (!m || !isIsolated(m[1])) return false
    return duringIsolatedSend(async () => {
      for (const r of o.next) if (await r(call)) return true
      return false
    })
  }
}

/** [endBy], [startedBy]: for the server's own command (iso/command.ts), when the session is ended at the latest and which session asked; the apps' have neither. */
export function isolatedStartRoute(o: { next: Route; on: () => boolean; localNetwork: () => boolean; endBy?: number; startedBy?: string }): Route {
  return async (call: Exchange) => {
    if (call.method !== 'POST' || call.path !== '/api/chats') return false
    const body = await call.body()
    const b = isObj(body) ? body : {}
    if (b.isIsolated === true) refuseIsolatedHere()
    const ask = isolatedAsk(b, o.on(), o.localNetwork())
    if (!ask) return false
    if (typeof b.workspacePath !== 'string' || b.workspacePath === '') throw new Refusal(400, 'isolated_folders_wrong', 'An isolated session needs its project folder.')
    let handled = false
    await startNew({ cwd: b.workspacePath, network: ask.network, folders: ask.folders, endBy: o.endBy, startedBy: o.startedBy }, async () => {
      handled = await o.next(call)
    })
    return handled
  }
}
