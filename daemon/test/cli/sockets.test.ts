import { test } from 'node:test'
import assert from 'node:assert/strict'
import { isLoopback, listenersOnPort, listeningSockets } from '../../src/cli/core/index.ts'

const TCP = `  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 0100007F:B8B1 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 1 1 0 100 0 0 10 0
   1: 00000000:B8B2 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 2 1 0 100 0 0 10 0
   2: 0100007F:B8B1 0100007F:D431 01 00000000:00000000 00:00000000 00000000  1000        0 3 1 0 20 4 30 10 -1
   3: 0101A8C0:0016 00000000:0000 0A 00000000:00000000 00:00000000 00000000     0        0 4 1 0 100 0 0 10 0
   4: garbage
   5: 0100007G:0016 00000000:0000 0A 00000000:00000000 00:00000000 00000000     0        0 4 1 0 100 0 0 10 0
`

const TCP6 = `  sl  local_address                         remote_address                        st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 00000000000000000000000000000000:B8B1 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 5 1 0 100 0 0 10 0
   1: 00000000000000000000000001000000:B8B2 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 6 1 0 100 0 0 10 0
   2: 0000000000000000FFFF00000100007F:B8B1 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 7 1 0 100 0 0 10 0
   3: B80D0120000000000000000001000000:B8B1 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 8 1 0 100 0 0 10 0
   4: 00000000000000000000000001000000:B8B1 00000000000000000000000000000000:0000 06 00000000:00000000 00:00000000 00000000  1000        0 9 1 0 100 0 0 10 0
`

test('listeningSockets reads /proc/net/tcp', () => {
  assert.deepEqual(listeningSockets(TCP), [
    { address: '127.0.0.1', port: 47281 },
    { address: '0.0.0.0', port: 47282 },
    { address: '192.168.1.1', port: 22 },
  ])
})

test('listeningSockets reads /proc/net/tcp6', () => {
  assert.deepEqual(listeningSockets(TCP6), [
    { address: '::', port: 47281 },
    { address: '::1', port: 47282 },
    { address: '::ffff:127.0.0.1', port: 47281 },
    { address: '2001:db8:0:0:0:0:0:1', port: 47281 },
  ])
})

test('listeningSockets: empty and header-only text', () => {
  assert.deepEqual(listeningSockets(''), [])
  assert.deepEqual(listeningSockets(TCP.split('\n')[0]), [])
})

test('listenersOnPort: both files in order, one file, none', () => {
  const both = (f: string) => (f === '/proc/net/tcp' ? TCP : TCP6)
  assert.deepEqual(listenersOnPort(47281, both), ['127.0.0.1', '::', '::ffff:127.0.0.1', '2001:db8:0:0:0:0:0:1'])
  assert.deepEqual(listenersOnPort(47282, both), ['0.0.0.0', '::1'])
  assert.deepEqual(listenersOnPort(9, both), [])
  const v4only = (f: string) => { if (f === '/proc/net/tcp') return TCP; throw new Error('ENOENT') }
  assert.deepEqual(listenersOnPort(47282, v4only), ['0.0.0.0'])
  assert.equal(listenersOnPort(47282, () => { throw new Error('ENOENT') }), null)
})

test('isLoopback', () => {
  for (const a of ['127.0.0.1', '127.1.2.3', '::1', '::ffff:127.0.0.1']) assert.equal(isLoopback(a), true, a)
  for (const a of ['0.0.0.0', '::', '192.168.1.1', '::ffff:10.0.0.1', '2001:db8::1']) assert.equal(isLoopback(a), false, a)
})
