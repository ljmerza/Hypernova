// A session's own pictures (docs/PROTOCOL.md, "A session's pictures"; docs/DECISIONS.md, "Image paths in
// the chat open the viewer"): a real picture in `~/.claude/jobs/<id>/tmp/` opens for viewing through the
// real route, and nothing else under `~/.claude` does. Real files and links in a throwaway home; the rule
// itself is proven in test/files/, this proves it reaches the wire.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, mkdirSync, mkdtempSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const box = mkdtempSync(join(tmpdir(), 'hn-files-pictures-'))
const home = join(box, 'home')
process.env.HOME = home
process.env.HYPERNOVA_SUPPORT = join(home, '.local', 'share', 'hypernova')
process.env.HYPERNOVA_LOGS = join(box, 'logs')
const AGENT = join(home, '.claude')
process.env.CLAUDE_CONFIG_DIR = AGENT
process.env.ZDOTDIR = join(box, 'zdot')
const notClaude = join(box, 'not-claude')
writeFileSync(notClaude, '#!/bin/sh\necho "0.0.1 (Claude Code)"\n')
chmodSync(notClaude, 0o755)
process.env.CLAUDE_BIN = notClaude
for (const d of [home, process.env.HYPERNOVA_SUPPORT, AGENT, process.env.ZDOTDIR]) mkdirSync(d, { recursive: true })

const port = () =>
  new Promise<number>((done) => {
    const s = createServer().listen(0, '127.0.0.1', () => {
      const p = (s.address() as { port: number }).port
      s.close(() => done(p))
    })
  })
const API = await port()
process.env.HYPERNOVA_API_PORT = String(API)
process.env.HYPERNOVA_LOCAL_PORT = String(await port())
process.env.HYPERNOVA_LAN_PORT = '0'

// A real 1×1 PNG.
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64')
const MARKER = 'SECRET-MARKER-91c2'
const CODE = join(box, 'code')
mkdirSync(CODE, { recursive: true })
const TMP = join(AGENT, 'jobs', 'x', 'tmp')
mkdirSync(join(TMP, 'a'), { recursive: true })
writeFileSync(join(TMP, 'a', 'b.png'), PNG)
// Named as a picture, holding words.
writeFileSync(join(TMP, 'a', 'words.png'), `not a picture ${MARKER}\n`)
writeFileSync(join(AGENT, '.credentials.json'), `{"token":"${MARKER}"}`)
// Real pictures elsewhere under ~/.claude.
writeFileSync(join(AGENT, 'a.png'), PNG)
writeFileSync(join(AGENT, 'jobs', 'x', 'a.png'), PNG)
mkdirSync(join(AGENT, 'projects', 'p'), { recursive: true })
writeFileSync(join(AGENT, 'projects', 'p', 'a.png'), PNG)
// Links from the tmp folder: to a picture outside the home folder, and to the credentials.
const ELSEWHERE = join(box, 'elsewhere')
mkdirSync(ELSEWHERE)
writeFileSync(join(ELSEWHERE, 'real.png'), PNG)
symlinkSync(join(ELSEWHERE, 'real.png'), join(TMP, 'out.png'))
symlinkSync(join(AGENT, '.credentials.json'), join(TMP, 'cred.png'))

const store = await import('../src/store.ts')
store.settings.projectsRoot = CODE
store.settings.browseOutsideProjects = false
const { startServers } = await import('../src/http.ts')
const TOKEN = 'files-pictures-device-token-0123456789ab'
store.addDevice({ id: 'phone', name: 'Phone', model: 'Test', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const bodies: string[] = []
type Answer = { status: number; headers: import('node:http').IncomingHttpHeaders; body: Buffer; json: any }
function call(method: string, path: string): Promise<Answer> {
  return new Promise((done, fail) => {
    const req = request({ host: '127.0.0.1', port: API, method, path, headers: { host: `127.0.0.1:${API}`, protocol: '2', authorization: `Bearer ${TOKEN}` } }, (res) => {
      const parts: Buffer[] = []
      res.on('data', (c) => parts.push(c))
      res.on('end', () => {
        const body = Buffer.concat(parts)
        bodies.push(body.toString('utf8'))
        let json: any = null
        try {
          json = JSON.parse(body.toString('utf8'))
        } catch {}
        done({ status: res.statusCode ?? 0, headers: res.headers, body, json })
      })
    })
    req.on('error', fail)
    req.end()
  })
}
const q = encodeURIComponent
const ROUTE: Record<string, string> = { file: 'document', files: 'listing', folders: 'directories' }
const refusal = async (route: string, p: string, extra = '') => {
  const r = (await call('GET', `/api/${ROUTE[route]}?location=${q(p)}${extra}`)).json?.refusal
  return r && { ...r, code: r.cause }
}

let stop: () => Promise<void>
before(async () => {
  stop = startServers()
  for (let i = 0; i < 100; i++) {
    try {
      if ((await call('GET', '/v1/health')).status === 200) return
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  await stop?.()
  rmSync(box, { recursive: true, force: true })
})

test('a real picture in a session’s tmp folder opens for viewing, by its full path and by ~/', async () => {
  for (const p of [join(TMP, 'a', 'b.png'), '~/.claude/jobs/x/tmp/a/b.png']) {
    const r = await call('GET', `/api/document?location=${q(p)}`)
    assert.equal(r.status, 200, p)
    assert.equal(r.headers['content-type'], 'image/png', p)
    assert.equal(r.headers['watch-only'], '1', p)
    assert.deepEqual(r.body, PNG, p)
  }
  // For viewing only: it doesn't download.
  assert.equal((await refusal('file', join(TMP, 'a', 'b.png'), '&asFile=1')).code, 'folder_shut')
})

test('a .png that isn’t a picture stays closed', async () => {
  assert.equal((await refusal('file', join(TMP, 'a', 'words.png'))).code, 'folder_shut')
})

test('~/.claude/.credentials.json stays closed, however it’s asked for', async () => {
  for (const p of [join(AGENT, '.credentials.json'), '~/.claude/.credentials.json', join(TMP, '..', '..', '..', '.credentials.json'), join(TMP, 'cred.png')]) {
    assert.equal((await refusal('file', p)).code, 'folder_shut', p)
  }
})

test('a real picture anywhere else under ~/.claude stays closed', async () => {
  for (const p of [join(AGENT, 'a.png'), join(AGENT, 'jobs', 'x', 'a.png'), join(AGENT, 'projects', 'p', 'a.png'), join(TMP, '..', 'a.png')]) {
    assert.equal((await refusal('file', p)).code, 'folder_shut', p)
  }
})

test('a link from the tmp folder to a picture outside it is judged where it leads', async () => {
  assert.equal((await refusal('file', join(TMP, 'out.png'))).code, 'beyond_workspaces')
})

test('the tmp folder is never listed', async () => {
  for (const p of [TMP, join(TMP, 'a'), join(AGENT, 'jobs', 'x'), join(AGENT, 'jobs')]) {
    assert.equal((await refusal('files', p)).code, 'folder_shut', p)
    assert.equal((await refusal('folders', p)).code, 'folder_shut', p)
  }
})

test('the planted secret is in no answer', () => {
  assert.ok(bodies.length > 10)
  for (const b of bodies) assert.doesNotMatch(b, new RegExp(MARKER))
})
