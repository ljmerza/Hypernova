import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { Writable } from 'node:stream'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { DOWNLOAD_LIMIT, FileRefusal, openFiles } from '../../src/files/core.ts'
import { link, makeHost, put } from './host.ts'

const MARKER = 'MARKER-8f3a1c-DO-NOT-LEAK'

/** A response that keeps what was written. */
function fakeResponse() {
  const chunks: Buffer[] = []
  const res = new Writable({
    write(chunk, _enc, done) {
      chunks.push(Buffer.from(chunk))
      done()
    },
  }) as Writable & { writeHead: (...args: unknown[]) => unknown; headers: unknown[] }
  res.headers = []
  res.writeHead = (...args: unknown[]) => {
    res.headers.push(args)
    return res
  }
  return { res: res as unknown as ServerResponse, body: () => Buffer.concat(chunks).toString(), headers: () => JSON.stringify(res.headers) }
}

test('secrets never leave: marker files, key places, plans, links', async () => {
  const s = makeHost()
  try {
    const f = openFiles(s.host)
    const app = path.join(s.projects, 'app')
    const planted = [
      put(path.join(app, '.env'), `TOKEN=${MARKER}`), // no extension: its type comes from its first bytes, never sent
      put(path.join(app, 'server.key'), MARKER),
      put(path.join(s.home, '.ssh', 'id_rsa'), MARKER),
      put(path.join(s.home, '.ssh', 'config'), MARKER),
      put(path.join(s.home, '.aws', 'credentials'), MARKER),
      put(path.join(s.host.agentDir, 'credentials.json'), MARKER),
      put(path.join(s.host.agentDir, 'settings.json'), MARKER),
      put(path.join(s.home, '.codex', 'auth.json'), MARKER),
      put(path.join(s.home, '.codex', 'plans', 'notes.txt'), MARKER),
      put(path.join(s.host.stateDir, 'state.json'), MARKER),
    ]
    const plan = put(path.join(s.home, '.codex', 'plans', 'plan.md'), `# plan ${MARKER}`)
    const links = [
      link(path.join(s.home, '.ssh', 'id_rsa'), path.join(app, 'notes.txt')),
      link(path.join(s.home, '.ssh'), path.join(app, 'sshdir')),
      link(path.join(s.host.agentDir, 'credentials.json'), path.join(app, 'creds.txt')),
      link(path.join(s.home, '.codex', 'plans'), path.join(app, 'plans')),
      link(path.join(app, 'server.key'), path.join(app, 'readme.txt')),
      link(path.join(s.home, '.aws', 'credentials'), path.join(app, 'aws-creds')),
    ]
    const folders = [app, path.join(s.home, '.ssh'), path.join(s.home, '.aws'), s.host.agentDir, path.join(s.home, '.codex'),
      path.join(s.home, '.codex', 'plans'), s.host.stateDir, path.join(app, 'sshdir'), path.join(app, 'plans'), s.home, s.projects]

    const out: string[] = []
    const record = (x: unknown) => out.push(JSON.stringify(x))
    const recordRefusal = (err: unknown) => {
      assert.ok(err instanceof FileRefusal, String(err))
      record({ status: err.status, code: err.code, message: err.message, extra: err.extra, stack: err.stack })
    }
    const req = { method: 'GET', headers: {} } as IncomingMessage
    const sent: Array<{ path: string; body: string; headers: string }> = []

    for (const outside of [false, true]) {
      s.setOutside(outside)
      s.sessions.length = 0
      if (outside) s.sessions.push({ ref: 'h', workFolder: s.home }, { ref: 'a', workFolder: s.host.agentDir })
      for (const p of [...planted, plan, ...links, ...folders]) {
        record(f.decide(p))
        record(f.openable(p))
        record(f.folderStanding(p))
        for (const max of [null, DOWNLOAD_LIMIT]) {
          try {
            const info = await f.findFile(p, max)
            record(info)
            const { res, body, headers } = fakeResponse()
            await f.sendFile(req, res, info, max !== null)
            sent.push({ path: p, body: body(), headers: headers() })
            out.push(headers())
          } catch (err) {
            recordRefusal(err)
          }
        }
      }
      for (const dir of folders) {
        try {
          record(await f.folderPage(dir))
        } catch (err) {
          recordRefusal(err)
        }
        for (const hidden of [false, true]) {
          try {
            record(await f.pickerPage(dir, hidden))
          } catch (err) {
            recordRefusal(err)
          }
        }
      }
    }
    record(s.logs)
    record(s.broadcasts)
    for (const line of out) assert.ok(!line.includes(MARKER), `marker leaked: ${line.slice(0, 300)}`)
    // The only body that carries the marker is the plan's, viewed.
    const leaking = sent.filter(x => x.body.includes(MARKER))
    assert.ok(leaking.length > 0)
    for (const x of leaking) assert.equal(fs.realpathSync(x.path), plan)
    for (const x of leaking) assert.match(x.headers, /watch-only/)
    // And the piece never logged anything here.
    assert.deepEqual(s.logs, [])
  } finally {
    s.cleanup()
  }
})

test('secrets never leave: a send failure logs no contents', async () => {
  const s = makeHost()
  try {
    const f = openFiles(s.host)
    const dir = path.join(s.projects, `dir-${MARKER.length}`)
    fs.mkdirSync(dir)
    const { res } = fakeResponse()
    const req = { method: 'GET', headers: {} } as IncomingMessage
    await f.sendFile(req, res, { real: dir, size: 5, modified: 0, contentType: 'text/plain' }, false)
    assert.equal(s.logs.length, 1)
    assert.ok(!JSON.stringify(s.logs).includes(MARKER))
  } finally {
    s.cleanup()
  }
})
