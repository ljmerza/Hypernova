// The test's own request and upgrade handlers for the listener: each answers with the device id lanDevice gives
// for the connection (or null), and records what it saw. lanDevice is passed in, so nothing here imports the product.
import type { IncomingMessage, ServerResponse } from 'node:http'
import type { Duplex } from 'node:stream'
import { WebSocketServer } from 'ws'

export type Observed = { device: string | null; path: string; body: string; remotePort: number | null; upgrade: boolean }

export type Recording = {
  handler: (req: IncomingMessage, res: ServerResponse) => void
  upgrade: (req: IncomingMessage, socket: Duplex, head: Buffer) => void
  seen: Observed[]
  close(): void
}

export function recordingHandlers(lanDevice: (socket: Duplex) => { id: string } | null): Recording {
  const seen: Observed[] = []
  const wss = new WebSocketServer({ noServer: true })
  const handler = (req: IncomingMessage, res: ServerResponse): void => {
    // decided when the request arrives, as the server's own handler does
    const device = lanDevice(req.socket)?.id ?? null
    const parts: Buffer[] = []
    req.on('data', (p: Buffer) => parts.push(p))
    req.on('end', () => {
      const s: Observed = {
        device,
        path: req.url ?? '',
        body: Buffer.concat(parts).toString('utf8'),
        remotePort: req.socket.remotePort ?? null,
        upgrade: false,
      }
      seen.push(s)
      const text = JSON.stringify(s)
      res.writeHead(200, { 'content-type': 'application/json', 'content-length': Buffer.byteLength(text) })
      res.end(text)
    })
  }
  const upgrade = (req: IncomingMessage, socket: Duplex, head: Buffer): void => {
    const device = lanDevice(socket)?.id ?? null
    seen.push({ device, path: req.url ?? '', body: '', remotePort: null, upgrade: true })
    wss.handleUpgrade(req, socket, head, (ws) => ws.send(JSON.stringify({ device })))
  }
  return {
    handler,
    upgrade,
    seen,
    close: () => {
      for (const c of wss.clients) c.terminate()
      wss.close()
    },
  }
}
