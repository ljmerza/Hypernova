// unusedPort() hands out loopback ports below the system's range for outgoing connections, so another test's
// outgoing connection can't be given the same port before a server listens on it.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { test } from 'node:test'
import { unusedPort } from './e2e.ts'

const REAL_DAEMON_PORTS = [47321, 47322, 47323]
const HOW_MANY = 20

/** The first port the system gives outgoing connections, or null when this system doesn't say. */
function firstOutgoingPort(): number | null {
  try {
    const first = Number(readFileSync('/proc/sys/net/ipv4/ip_local_port_range', 'utf8').trim().split(/\s+/)[0])
    return Number.isInteger(first) && first > 0 ? first : null
  } catch {
    return null
  }
}

function listenOnce(port: number): Promise<void> {
  return new Promise((done, fail) => {
    const server = createServer()
    server.once('error', fail)
    server.listen({ port, host: '127.0.0.1' }, () => server.close(() => done()))
  })
}

async function askMany(): Promise<number[]> {
  const ports: number[] = []
  for (let i = 0; i < HOW_MANY; i++) ports.push(await unusedPort())
  return ports
}

const outgoingFirst = firstOutgoingPort()

test(
  'handed-out ports sit between 20000 and the start of the outgoing-connection range',
  { skip: outgoingFirst === null ? 'this system does not say its outgoing port range (/proc/sys/net/ipv4/ip_local_port_range unreadable)' : false },
  async () => {
    const top = outgoingFirst as number
    for (const port of await askMany()) {
      assert.ok(Number.isInteger(port), `${port} is a whole number`)
      assert.ok(port >= 20000, `${port} is 20000 or above`)
      assert.ok(port < top, `${port} is below ${top}, where outgoing connections start`)
    }
  },
)

test('no handed-out port is one a real daemon listens on', async () => {
  for (const port of await askMany()) {
    assert.ok(!REAL_DAEMON_PORTS.includes(port), `${port} is not one of ${REAL_DAEMON_PORTS.join(', ')}`)
  }
})

test('a server can listen on loopback at each handed-out port right away', async () => {
  for (let i = 0; i < HOW_MANY; i++) {
    const port = await unusedPort()
    assert.ok(port > 0 && port < 65536, `${port} is a real port number`)
    await listenOnce(port)
  }
})
