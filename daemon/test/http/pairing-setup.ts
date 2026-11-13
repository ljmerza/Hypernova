import { openPairing } from '../../src/http/pairing.ts'
import type { Pairing } from '../../src/http/pairing.ts'
import { fakeHost } from './pairing-host.ts'
import type { FakeHost } from './pairing-host.ts'
import { serve } from './pairing-server.ts'
import type { TestServer } from './pairing-server.ts'

export type Scene = { h: FakeHost; p: Pairing; srv: TestServer; port: number; done(): Promise<void> }

/** A host, a Pairing on it, and a loopback server routing open, paired and local. */
export async function scene(prepare?: (h: FakeHost) => void): Promise<Scene> {
  const h = fakeHost()
  prepare?.(h)
  const p = openPairing(h)
  const srv = await serve([p.open, p.paired, p.local])
  return {
    h, p, srv, port: srv.port,
    done: async () => {
      await srv.close()
      h.cleanup()
      if (srv.errors.length) throw srv.errors[0]
    },
  }
}

export const LAN_ON = { port: 8443, addresses: ['192.168.1.20', 'fe80::1'], fingerprint: 'AB:CD:EF' }
