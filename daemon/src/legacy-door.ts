// The legacy door: what this server says to the apps of protocol 1 (the old /v1 and /v2 names), so an app
// that hasn't been updated yet learns why nothing works and how to update, instead of failing to read
// everything. It speaks the old names on purpose and nothing else in the daemon does. It goes in the next
// release, except GET /v1/health, which stays while any server might update from an older version
// (docs/DECISIONS.md, "The wire's new names, the daemon's side").
import type { IncomingMessage, ServerResponse } from 'node:http'

/** What the door needs from the server. */
export type DoorHost = {
  serverId(): string
  machineName(): string
  /** The word for this computer in messages: "Mac" or "server". */
  machine: string
  version: string
  platform: string
  /** The Android app this server offers, as its release note says it, or null. */
  appInfo(): { versionCode: number; versionName: string } | null
  /** How often an old live feed hears a ping, in ms; read when each socket opens. */
  pingMs(): number
  now?(): number
}

/** A request as the server hands it over: the device and admin facts made as for any other route. */
export type DoorCall = { req: IncomingMessage; res: ServerResponse; url: URL; method: string; deviceId: string | null; admin: boolean }

/** The part of a WebSocket the door uses. */
export type DoorSocket = { readonly OPEN: number; readyState: number; send(text: string): void }

export const PLACEHOLDER_ID = 'update-the-app'
const SAY_UPDATE = 'This server speaks a newer protocol. Update the app to use it.'
const SAY_PAIR = 'This server speaks a newer protocol. Update the app, then pair again.'

export type Door = {
  legacy(call: DoorCall): Promise<void>
  legacyFeed(ws: DoorSocket, device: string | null, admin: boolean): () => void
  legacyRefusal(): object
}

export function openDoor(host: DoorHost): Door {
  const now = () => (host.now ? host.now() : Date.now())

  const send = (res: ServerResponse, status: number, body: unknown, req?: IncomingMessage): void => {
    const text = JSON.stringify(body)
    const headers: Record<string, string | number> = { 'content-type': 'application/json; charset=utf-8', 'content-length': Buffer.byteLength(text) }
    // A body the door never reads: the connection isn't kept for another request.
    if (req && !req.complete) headers.connection = 'close'
    res.writeHead(status, headers)
    res.end(text)
  }

  const refusal = (message: string): object => ({ error: { code: 'app_too_old', message } })

  /** The one session an old app is shown: a note to update it. */
  function placeholder(): object {
    const at = now()
    return {
      id: PLACEHOLDER_ID,
      title: 'Update the app: this server speaks a newer protocol',
      cwd: '',
      projectName: 'Hypernova',
      origin: 'hypernova',
      state: 'ended',
      createdAt: at,
      lastActivityAt: at,
      lastText: 'This server was updated to a newer protocol. Update this app to keep using it: on a phone, from the Update banner; on a computer, with get-client.sh.',
    }
  }

  /** The least an old app needs to show the server, its Update banner and the note. */
  function snapshot(): object {
    return {
      mac: {
        id: host.serverId(),
        name: host.machineName(),
        daemonVersion: host.version,
        platform: host.platform,
        app: host.appInfo(),
      },
      sessions: [placeholder()],
      approvals: [],
      projects: [],
      providers: [],
    }
  }

  async function legacy(call: DoorCall): Promise<void> {
    const { req, res, method } = call
    const path = call.url.pathname
    if (method === 'GET' && path === '/v1/health') {
      send(res, 200, { ok: true, protocol: 1, name: host.machineName() })
      return
    }
    if (method === 'GET' && path === '/v1/snapshot') {
      if (!call.admin && call.deviceId === null) {
        send(res, 401, { error: { code: 'unauthorized', message: `This phone is not paired with this ${host.machine}.` } })
        return
      }
      send(res, 200, snapshot())
      return
    }
    // A 503 with a message, not a 426: the old pairing screens show a 5xx's message, but call any other 4xx
    // "that code has expired". Nothing is paired and the code isn't used up.
    if (method === 'POST' && path === '/v1/pair') {
      send(res, 503, refusal(SAY_PAIR), req)
      return
    }
    send(res, 426, refusal(SAY_UPDATE), req)
  }

  function legacyFeed(ws: DoorSocket, _device: string | null, _admin: boolean): () => void {
    const say = (msg: object) => {
      if (ws.readyState !== ws.OPEN) return
      try {
        ws.send(JSON.stringify(msg))
      } catch {
        // The socket went; its close stops the timer.
      }
    }
    say({ t: 'snapshot', snapshot: snapshot() })
    let offered = JSON.stringify(host.appInfo())
    const timer = setInterval(() => {
      say({ t: 'ping' })
      const app = host.appInfo()
      const text = JSON.stringify(app)
      if (text !== offered) {
        offered = text
        say({ t: 'app', app })
      }
    }, host.pingMs())
    return () => clearInterval(timer)
  }

  return { legacy, legacyFeed, legacyRefusal: () => refusal(SAY_UPDATE) }
}
