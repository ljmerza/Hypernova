import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as http from 'node:http'
import type { AddressInfo } from 'node:net'
import * as path from 'node:path'
import { execFileSync } from 'node:child_process'
import { DOWNLOAD_LIMIT, FileRefusal, openFiles, type Files } from '../../src/files/core.ts'
import type { SendInfo } from '../../src/files/contract.ts'
import { link, makeHost, put, type StandIn } from './host.ts'

type Job = { info: SendInfo; download: boolean; name?: string }

/** A small server: each request sends the job the test set, and reports a refusal as JSON. */
async function serve(f: Files) {
  let job: Job | null = null
  const refusals: FileRefusal[] = []
  const server = http.createServer(async (req, res) => {
    try {
      await f.sendFile(req, res, job!.info, job!.download, job!.name)
    } catch (err) {
      const r = err as FileRefusal
      refusals.push(r)
      assert.equal(res.headersSent, false, 'a refusal after headers went out')
      res.writeHead(r.status, { 'content-type': 'application/json', 'cache-control': 'no-store' })
      res.end(JSON.stringify({ code: r.code, message: r.message }))
    }
  })
  await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve))
  const port = (server.address() as AddressInfo).port
  return {
    port,
    refusals,
    set(next: Job) {
      job = next
    },
    async get(headers: Record<string, string> = {}, method = 'GET') {
      const res = await fetch(`http://127.0.0.1:${port}/`, { method, headers })
      const body = Buffer.from(await res.arrayBuffer())
      return { status: res.status, headers: res.headers, body }
    },
    close: () => new Promise<void>(resolve => server.close(() => resolve())),
  }
}

function withServer(fn: (s: StandIn, f: Files, srv: Awaited<ReturnType<typeof serve>>) => Promise<void>) {
  return async () => {
    const s = makeHost()
    const f = openFiles(s.host)
    const srv = await serve(f)
    try {
      await fn(s, f, srv)
    } finally {
      await srv.close()
      s.cleanup()
    }
  }
}

const CONTENT = 'abcdefghijklmnopqrstuvwxyz'

test('sendFile: a whole file, with the headers', withServer(async (s, f, srv) => {
  const file = put(path.join(s.projects, 'a.txt'), CONTENT)
  const info = await f.findFile(file, null)
  srv.set({ info, download: false })
  const r = await srv.get()
  assert.equal(r.status, 200)
  assert.equal(r.body.toString(), CONTENT)
  assert.equal(r.headers.get('content-type'), 'text/plain')
  assert.equal(r.headers.get('cache-control'), 'no-store')
  assert.equal(r.headers.get('accept-ranges'), 'bytes')
  assert.equal(r.headers.get('content-length'), '26')
  assert.equal(r.headers.get('etag'), `"1a-${Math.floor(info.modified).toString(16)}"`)
  assert.equal(r.headers.get('last-modified'), new Date(info.modified).toUTCString())
  assert.equal(r.headers.get('content-disposition'), `inline; filename="a.txt"; filename*=UTF-8''a.txt`)
  assert.equal(r.headers.get('x-hypernova-view-only'), null)
  assert.equal(r.headers.get('content-range'), null)
  // As a download, with a given name.
  srv.set({ info: await f.findFile(file, DOWNLOAD_LIMIT), download: true, name: 'résumé "1".txt' })
  const d = await srv.get()
  assert.equal(d.headers.get('content-disposition'), `attachment; filename="r_sum_ _1_.txt"; filename*=UTF-8''r%C3%A9sum%C3%A9%20%221%22.txt`)
  assert.equal(d.body.toString(), CONTENT)
}))

test('sendFile: HEAD has the headers and no body', withServer(async (s, f, srv) => {
  const file = put(path.join(s.projects, 'a.txt'), CONTENT)
  srv.set({ info: await f.findFile(file, null), download: false })
  const r = await srv.get({}, 'HEAD')
  assert.equal(r.status, 200)
  assert.equal(r.body.length, 0)
  assert.equal(r.headers.get('content-length'), '26')
  assert.equal(r.headers.get('cache-control'), 'no-store')
  const ranged = await srv.get({ range: 'bytes=2-4' }, 'HEAD')
  assert.equal(ranged.status, 206)
  assert.equal(ranged.headers.get('content-length'), '3')
  assert.equal(ranged.body.length, 0)
}))

test('sendFile: HEAD reads nothing (a FIFO in its place would fail any read)', withServer(async (s, f, srv) => {
  const fifo = path.join(s.projects, 'pipe.txt')
  execFileSync('mkfifo', [fifo])
  srv.set({ info: { real: fifo, size: 10, modified: 0, contentType: 'text/plain', ownAttachment: false }, download: false })
  const r = await srv.get({}, 'HEAD')
  assert.equal(r.status, 200)
  assert.equal(r.body.length, 0)
  assert.equal(r.headers.get('content-length'), '10')
  assert.equal(s.logs.length, 0)
}))

test('sendFile: ranges, suffix, past the end, If-Range', withServer(async (s, f, srv) => {
  const file = put(path.join(s.projects, 'a.txt'), CONTENT)
  const info = await f.findFile(file, null)
  srv.set({ info, download: false })
  let r = await srv.get({ range: 'bytes=2-5' })
  assert.equal(r.status, 206)
  assert.equal(r.body.toString(), 'cdef')
  assert.equal(r.headers.get('content-range'), 'bytes 2-5/26')
  assert.equal(r.headers.get('content-length'), '4')
  assert.equal(r.headers.get('cache-control'), 'no-store')
  r = await srv.get({ range: 'bytes=-3' })
  assert.equal(r.status, 206)
  assert.equal(r.body.toString(), 'xyz')
  assert.equal(r.headers.get('content-range'), 'bytes 23-25/26')
  r = await srv.get({ range: 'bytes=20-' })
  assert.equal(r.body.toString(), 'uvwxyz')
  r = await srv.get({ range: 'bytes=26-' })
  assert.equal(r.status, 416)
  assert.equal(r.headers.get('content-range'), 'bytes */26')
  assert.equal(r.headers.get('cache-control'), 'no-store')
  assert.equal(r.body.length, 0)
  r = await srv.get({ range: 'bytes=0-1,4-5' })
  assert.equal(r.status, 200)
  assert.equal(r.body.toString(), CONTENT)
  // If-Range.
  const etag = `"1a-${Math.floor(info.modified).toString(16)}"`
  r = await srv.get({ range: 'bytes=0-1', 'if-range': '"stale"' })
  assert.equal(r.status, 200)
  assert.equal(r.body.toString(), CONTENT)
  r = await srv.get({ range: 'bytes=0-1', 'if-range': etag })
  assert.equal(r.status, 206)
  assert.equal(r.body.toString(), 'ab')
  r = await srv.get({ range: 'bytes=0-1', 'if-range': new Date(info.modified).toUTCString() })
  assert.equal(r.status, 206)
  r = await srv.get({ range: 'bytes=99-', 'if-range': '"stale"' })
  assert.equal(r.status, 200)
}))

test('sendFile: an empty If-Range is no If-Range', withServer(async (s, f, srv) => {
  const file = put(path.join(s.projects, 'a.txt'), CONTENT)
  srv.set({ info: await f.findFile(file, null), download: false })
  // Through a raw request, so the empty header surely reaches the server.
  const raw = (headers: Record<string, string>) => new Promise<{ status: number; body: string; contentRange: unknown }>((resolve, reject) => {
    const req = http.request(`http://127.0.0.1:${srv.port}/`, { headers }, res => {
      const chunks: Buffer[] = []
      res.on('data', c => chunks.push(c))
      res.on('end', () => resolve({ status: res.statusCode!, body: Buffer.concat(chunks).toString(), contentRange: res.headers['content-range'] }))
      res.on('error', reject)
    })
    req.on('error', reject)
    req.end()
  })
  let r = await raw({ range: 'bytes=2-5', 'if-range': '' })
  assert.equal(r.status, 206)
  assert.equal(r.body, 'cdef')
  assert.equal(r.contentRange, 'bytes 2-5/26')
  r = await raw({ range: 'bytes=26-', 'if-range': '' })
  assert.equal(r.status, 416)
  r = await raw({ 'if-range': '' })
  assert.equal(r.status, 200)
  assert.equal(r.body, CONTENT)
}))

test('sendFile: an empty file', withServer(async (s, f, srv) => {
  const file = put(path.join(s.projects, 'empty.txt'), '')
  srv.set({ info: await f.findFile(file, null), download: false })
  let r = await srv.get()
  assert.equal(r.status, 200)
  assert.equal(r.headers.get('content-length'), '0')
  assert.equal(r.body.length, 0)
  r = await srv.get({ range: 'bytes=0-' })
  assert.equal(r.status, 416)
  assert.equal(r.headers.get('content-range'), 'bytes */0')
}))

test('sendFile: x-hypernova-view-only for a plan, and a plan text may be sent', withServer(async (s, f, srv) => {
  const plan = put(path.join(s.home, '.codex', 'plans', 'p.md'), '# the plan')
  const info = await f.findFile(plan, null)
  assert.equal(info.viewOnly, true)
  srv.set({ info, download: false })
  const r = await srv.get()
  assert.equal(r.headers.get('x-hypernova-view-only'), '1')
  assert.equal(r.body.toString(), '# the plan')
  assert.equal(r.headers.get('content-type'), 'text/markdown')
  assert.equal(s.logs.length, 0)
}))

test('sendFile: a non-ASCII name', withServer(async (s, f, srv) => {
  const file = put(path.join(s.projects, '日本 ü.txt'), 'x')
  srv.set({ info: await f.findFile(file, null), download: true })
  const r = await srv.get()
  assert.equal(r.headers.get('content-disposition'), `attachment; filename="__ _.txt"; filename*=UTF-8''%E6%97%A5%E6%9C%AC%20%C3%BC.txt`)
}))

test('sendFile: a link swapped in after the check is not_found and writes nothing', withServer(async (s, f, srv) => {
  const MARKER = 'PLANTED-SECRET-7731'
  put(path.join(s.home, '.ssh', 'id_rsa'), MARKER)
  const file = put(path.join(s.projects, 'notes.txt'), 'plain notes')
  const info = await f.findFile(file, null)
  fs.unlinkSync(file)
  link(path.join(s.home, '.ssh', 'id_rsa'), file)
  srv.set({ info, download: false })
  const r = await srv.get()
  assert.equal(r.status, 404)
  assert.equal(srv.refusals.at(-1)!.code, 'not_found')
  assert.equal(srv.refusals.at(-1)!.message, 'That file isn’t on the server any more.')
  assert.doesNotMatch(r.body.toString(), new RegExp(MARKER))
  // Directly too: it rejects before anything is written.
  const req = { method: 'GET', headers: {} } as http.IncomingMessage
  let wrote = false
  const res = new Proxy({}, { get: () => () => { wrote = true } }) as unknown as http.ServerResponse
  await assert.rejects(f.sendFile(req, res, info, false), (err: unknown) => err instanceof FileRefusal && err.code === 'not_found' && err.status === 404)
  assert.equal(wrote, false)
}))

test('sendFile: ownAttachment true, or the field absent, opens through a link', withServer(async (s, f, srv) => {
  const target = put(path.join(s.host.attachmentsDir, 'a1', 'photo.png'), 'PNGDATA')
  const via = link(target, path.join(s.projects, 'via.png'))
  const st = fs.statSync(target)
  const base = { real: via, size: st.size, modified: st.mtimeMs, contentType: 'image/png' }
  srv.set({ info: { ...base, ownAttachment: true }, download: false })
  assert.equal((await srv.get()).body.toString(), 'PNGDATA')
  srv.set({ info: base, download: false })
  assert.equal((await srv.get()).body.toString(), 'PNGDATA')
  srv.set({ info: { ...base, ownAttachment: false }, download: false })
  assert.equal((await srv.get()).status, 404)
}))

test('sendFile: a file that cannot be opened gets its code', withServer(async (s, f, srv) => {
  const file = put(path.join(s.projects, 'a.txt'), 'x')
  const info = await f.findFile(file, null)
  fs.unlinkSync(file)
  srv.set({ info, download: false })
  const r = await srv.get()
  assert.equal(r.status, 404)
  assert.equal(JSON.parse(r.body.toString()).code, 'not_found')
}))

test('sendFile: a read failure while streaming logs one line and destroys the response', withServer(async (s, f, srv) => {
  // A folder opened read-only reads with EISDIR.
  const dir = path.join(s.projects, 'adir')
  fs.mkdirSync(dir)
  srv.set({ info: { real: dir, size: 10, modified: 0, contentType: 'text/plain', ownAttachment: false }, download: false })
  await assert.rejects(srv.get())
  assert.equal(s.logs.length, 1)
  assert.equal(s.logs[0]![0], 'file send failed')
  assert.equal(s.logs[0]![1], dir)
  assert.equal(typeof s.logs[0]![2], 'string')
}))

test('sendFile: the client going away stops the stream', withServer(async (s, f) => {
  const file = path.join(s.projects, 'big.bin')
  fs.writeFileSync(file, Buffer.alloc(8 * 1024 * 1024, 1))
  const info = await f.findFile(file, DOWNLOAD_LIMIT)
  let finished: Promise<void> | null = null
  const server = http.createServer((req, res) => {
    finished = f.sendFile(req, res, info, true)
  })
  await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve))
  try {
    const port = (server.address() as AddressInfo).port
    await new Promise<void>(resolve => {
      const req = http.get(`http://127.0.0.1:${port}/`, res => {
        res.once('data', () => {
          req.destroy()
          resolve()
        })
      })
      req.on('error', () => resolve())
    })
    await finished
    assert.equal(s.logs.length, 0)
  } finally {
    server.closeAllConnections()
    await new Promise<void>(resolve => server.close(() => resolve()))
  }
}))
