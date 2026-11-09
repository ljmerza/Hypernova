// Modified by Leonardo Merza, 2026. See NOTICE.
// Around the phone's files: previews that never serve keys, a session refused a folder it can't open,
// and the APK's download. The files rules themselves are proven in test/files/ and files-link.test.ts.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, mkdirSync, mkdtempSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hypernova-test-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'home', 'Library', 'Application Support', 'Hypernova')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'home', '.claude')
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
mkdirSync(process.env.HOME, { recursive: true })
const fakeClaude = join(scratch, 'claude-bin')
writeFileSync(fakeClaude, '#!/bin/sh\necho "9.9.9 (Claude Code)"\n')
chmodSync(fakeClaude, 0o755)
process.env.CLAUDE_BIN = fakeClaude

const freePort = () =>
  new Promise<number>((resolve) => {
    const s = createServer()
    s.listen(0, '127.0.0.1', () => {
      const port = (s.address() as { port: number }).port
      s.close(() => resolve(port))
    })
  })
const API = await freePort()
process.env.HYPERNOVA_API_PORT = String(API)
process.env.HYPERNOVA_LOCAL_PORT = String(await freePort())
process.env.HYPERNOVA_LAN_PORT = '0'

const HOME = process.env.HOME
const PROJECTS = join(HOME, 'Programming')
const APP = join(PROJECTS, 'app')
mkdirSync(join(APP, 'src'), { recursive: true })
const store = await import('../src/store.ts')
store.settings.projectsRoot = PROJECTS
const { startServers } = await import('../src/http.ts')
const TOKEN = 'test-device-token-files-0123456789ab'
store.addDevice({ id: 'phone', name: 'Phone', model: 'Test', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

let close: () => Promise<void>
before(async () => {
  close = startServers()
  for (let i = 0; i < 50; i++) {
    try {
      if ((await get('/v1/health')).status === 200) return
    } catch {}
    await new Promise((r) => setTimeout(r, 20))
  }
})
after(async () => {
  await close?.()
  try {
    chmodSync(join(APP, 'locked'), 0o755)
  } catch {}
  rmSync(scratch, { recursive: true, force: true })
})

type Reply = { status: number; headers: import('node:http').IncomingHttpHeaders; body: Buffer; json: any }
function send(method: string, path: string, headers: Record<string, string> = {}, body?: string): Promise<Reply> {
  return new Promise((resolve, reject) => {
    const req = request({ host: '127.0.0.1', port: API, method, path, headers: { host: `127.0.0.1:${API}`, authorization: `Bearer ${TOKEN}`, ...headers } }, (res) => {
      const chunks: Buffer[] = []
      res.on('data', (c) => chunks.push(c))
      res.on('end', () => {
        const body = Buffer.concat(chunks)
        let json: any = null
        try {
          json = JSON.parse(body.toString('utf8'))
        } catch {}
        resolve({ status: res.statusCode ?? 0, headers: res.headers, body, json })
      })
    })
    req.on('error', reject)
    req.end(body)
  })
}
const get = (path: string, headers: Record<string, string> = {}) => send('GET', path, headers)
const q = (p: string) => encodeURIComponent(p)

test('previews never serve keys or dotfiles, and a preview of a key file is refused', async () => {
  const site = join(APP, 'site')
  mkdirSync(site)
  writeFileSync(join(site, 'index.html'), '<h1>hi</h1>')
  writeFileSync(join(site, 'style.css'), 'h1{}')
  writeFileSync(join(site, 'credentials.json'), '{"secret":1}')
  writeFileSync(join(site, 'server.key'), 'k')
  writeFileSync(join(site, 'cert.pem'), 'p')
  writeFileSync(join(site, '.env'), 'K=1')
  const r = await send('POST', '/v1/preview', { 'content-type': 'application/json' }, JSON.stringify({ path: join(site, 'index.html') }))
  assert.equal(r.status, 200)
  const base = new URL(r.json.url).pathname.replace(/index\.html$/, '')
  const at = (f: string) => send('GET', base + f, { authorization: '' })
  assert.equal((await at('index.html')).status, 200)
  assert.equal((await at('style.css')).status, 200)
  for (const f of ['credentials.json', 'server.key', 'cert.pem', '.env']) assert.equal((await at(f)).status, 404, f)
  const key = await send('POST', '/v1/preview', { 'content-type': 'application/json' }, JSON.stringify({ path: join(site, 'server.key') }))
  assert.equal(key.status, 403)
  assert.equal(key.json.error.code, 'secret_file')
  const out = await send('POST', '/v1/preview', { 'content-type': 'application/json' }, JSON.stringify({ path: join(HOME, 'x.html') }))
  assert.equal(out.json.error.code, 'outside_projects')
  // A folder's index.html is checked as itself: a link there (a cloned repository can carry one)
  // leading to a key or out of the folder isn't served, though the folder is inside it.
  mkdirSync(join(HOME, '.ssh'), { recursive: true })
  writeFileSync(join(HOME, '.ssh', 'id_ed25519'), 'PRIVATE KEY')
  writeFileSync(join(HOME, 'diary.txt'), 'private')
  mkdirSync(join(site, 'docs'))
  symlinkSync(join(HOME, '.ssh', 'id_ed25519'), join(site, 'docs', 'index.html'))
  mkdirSync(join(site, 'away'))
  symlinkSync(join(HOME, 'diary.txt'), join(site, 'away', 'index.html'))
  mkdirSync(join(site, 'fine'))
  symlinkSync(join(site, 'style.css'), join(site, 'fine', 'index.html'))
  for (const f of ['docs/', 'docs', 'away/', 'away/index.html']) {
    const r2 = await at(f)
    assert.equal(r2.status, 404, f)
    assert.ok(!r2.body.toString().includes('PRIVATE') && !r2.body.toString().includes('private'), f)
  }
  assert.equal((await at('fine/')).body.toString(), 'h1{}', 'a link that stays inside is fine')
})

test('a session isn’t started in a folder Hypernova can’t open: said at once, with a code', async () => {
  mkdirSync(join(APP, 'locked'))
  chmodSync(join(APP, 'locked'), 0o000)
  const r = await send('POST', '/v1/sessions', { 'content-type': 'application/json' }, JSON.stringify({ prompt: 'hi', projectPath: join(APP, 'locked') }))
  assert.equal(r.status, 409)
  assert.equal(r.json.error.code, 'unreadable')
})

test('a session isn’t started in a folder that isn’t there, inside the projects folder too (a typed path, one deleted since)', async () => {
  for (const projectPath of [join(APP, 'no-such-folder'), join(APP, 'README'), join(HOME, 'elsewhere', 'gone')]) {
    const r = await send('POST', '/v1/sessions', { 'content-type': 'application/json' }, JSON.stringify({ prompt: 'hi', projectPath }))
    assert.equal(r.status, 400, projectPath)
    assert.equal(r.json.error.code, 'bad_project', projectPath)
  }
})

test('the APK download carries on from where it stopped, under its own name', async () => {
  mkdirSync(join(process.env.HYPERNOVA_SUPPORT!, 'android'), { recursive: true })
  writeFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'android', 'hypernova.apk'), 'PK0123456789')
  const r = await send('GET', '/download/android/Hypernova.apk', { authorization: '', range: 'bytes=2-' })
  assert.equal(r.status, 206)
  assert.equal(r.body.toString(), '0123456789')
  assert.equal(r.headers['content-type'], 'application/vnd.android.package-archive')
  assert.match(String(r.headers['content-disposition']), /^attachment; filename="Hypernova\.apk"/)
})
