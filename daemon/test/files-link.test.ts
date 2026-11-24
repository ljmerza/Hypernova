// The new files piece (files/) connected to the real daemon (files.ts, secretfiles.ts): the routes a
// phone uses, over HTTP, with real folders and links in a throwaway home. What the piece decides is
// proven in test/files/; this proves the daemon hands it the right settings, sessions and attachments,
// and that its answers reach the wire as docs/PROTOCOL.md, "Files", says.
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, closeSync, existsSync, ftruncateSync, mkdirSync, mkdtempSync, openSync, readFileSync, readdirSync, realpathSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const box = mkdtempSync(join(tmpdir(), 'hn-files-link-'))
const home = join(box, 'home')
process.env.HOME = home
process.env.HYPERNOVA_SUPPORT = join(home, '.local', 'share', 'hypernova')
process.env.HYPERNOVA_LOGS = join(box, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(home, '.claude')
process.env.ZDOTDIR = join(box, 'zdot')
const notClaude = join(box, 'not-claude')
writeFileSync(notClaude, '#!/bin/sh\necho "0.0.1 (Claude Code)"\n')
chmodSync(notClaude, 0o755)
process.env.CLAUDE_BIN = notClaude
for (const d of [home, process.env.HYPERNOVA_SUPPORT, process.env.CLAUDE_CONFIG_DIR, process.env.ZDOTDIR]) mkdirSync(d, { recursive: true })

const port = () =>
  new Promise<number>((done) => {
    const s = createServer().listen(0, '127.0.0.1', () => {
      const p = (s.address() as { port: number }).port
      s.close(() => done(p))
    })
  })
const API = await port()
const LOCAL = await port()
process.env.HYPERNOVA_API_PORT = String(API)
process.env.HYPERNOVA_LOCAL_PORT = String(LOCAL)
process.env.HYPERNOVA_LAN_PORT = '0'

// What must never leave: in a project's .env, a key in ~/.ssh, Claude Code's own folder and through links.
const MARKER = 'SECRET-MARKER-7f3a'
const CODE = join(box, 'code')
const APP = join(CODE, 'app')
mkdirSync(join(APP, 'lib'), { recursive: true })
writeFileSync(join(APP, 'README.md'), '# app\n')
writeFileSync(join(APP, 'notes.txt'), '0123456789')
writeFileSync(join(APP, '.env'), `TOKEN=${MARKER}\n`)
writeFileSync(join(APP, 'server.key'), MARKER)
mkdirSync(join(home, '.ssh'))
writeFileSync(join(home, '.ssh', 'id_ed25519'), MARKER)
writeFileSync(join(process.env.CLAUDE_CONFIG_DIR, '.credentials.json'), MARKER)
writeFileSync(join(home, 'diary.txt'), 'plain words')
symlinkSync(join(home, '.ssh'), join(APP, 'keys'))
symlinkSync(join(home, '.ssh', 'id_ed25519'), join(APP, 'harmless.txt'))
symlinkSync('/etc', join(APP, 'system'))
mkdirSync(join(process.env.CLAUDE_CONFIG_DIR, 'plans'))
writeFileSync(join(process.env.CLAUDE_CONFIG_DIR, 'plans', 'next.md'), '# Next\n')

const store = await import('../src/store.ts')
store.settings.projectsRoot = CODE
store.settings.browseOutsideProjects = false
const { startServers } = await import('../src/http.ts')
const hub = await import('../src/hub.ts')
const files = await import('../src/files.ts')
const secretfiles = await import('../src/secretfiles.ts')
const TOKEN = 'files-link-device-token-0123456789abcdef'
store.addDevice({ id: 'phone', name: 'Phone', model: 'Test', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const bodies: string[] = []
type Answer = { status: number; headers: import('node:http').IncomingHttpHeaders; text: string; json: any }
function call(method: string, path: string, headers: Record<string, string> = {}, body?: string | Buffer, to = API): Promise<Answer> {
  return new Promise((done, fail) => {
    const auth = to === API ? `Bearer ${TOKEN}` : `Bearer ${store.adminToken}`
    const req = request({ host: '127.0.0.1', port: to, method, path, headers: { host: `127.0.0.1:${to}`, authorization: auth, ...headers } }, (res) => {
      const parts: Buffer[] = []
      res.on('data', (c) => parts.push(c))
      res.on('end', () => {
        const text = Buffer.concat(parts).toString('utf8')
        bodies.push(text)
        let json: any = null
        try {
          json = JSON.parse(text)
        } catch {}
        done({ status: res.statusCode ?? 0, headers: res.headers, text, json })
      })
    })
    req.on('error', fail)
    req.end(body)
  })
}
const q = encodeURIComponent
const refusal = async (route: string, p: string, extra = '') => (await call('GET', `/v1/${route}?path=${q(p)}${extra}`)).json?.error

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

test('a listing over the wire: rows in order, each lock by where it leads, a key file still typed', async () => {
  const r = await call('GET', `/api/listing?location=${q(APP)}`)
  assert.equal(r.status, 200)
  assert.equal(r.json.path, realpathSync(APP))
  const row = (name: string) => r.json.entries.find((e: any) => e.name === name)
  assert.deepEqual(Object.keys(row('README.md')), ['name', 'path', 'kind', 'size', 'mtime', 'mime'])
  assert.deepEqual(r.json.entries.slice(0, 3).map((e: any) => e.name), ['keys', 'lib', 'system'])
  assert.equal(row('keys').locked, 'folder')
  assert.equal(row('system').locked, 'outside')
  assert.equal(row('harmless.txt').locked, 'secret')
  assert.equal(row('server.key').locked, 'secret')
  assert.equal(row('.env').locked, 'secret')
  assert.equal(row('.env').mime, 'text/plain; charset=utf-8')
  assert.equal(row('README.md').mime, 'text/markdown; charset=utf-8')
  assert.equal(row('notes.txt').locked, undefined)
  assert.equal(r.json.truncated, false)
  assert.equal(r.json.total, r.json.entries.length)
  // No path is the projects folder.
  assert.equal((await call('GET', '/api/listing')).json.path, realpathSync(CODE))
})

test('every way out of the allowed folders is refused over the wire, in the shape a phone reads', async () => {
  const out = await refusal('file', join(home, 'diary.txt'))
  assert.equal(out.code, 'outside_projects')
  assert.equal(out.projectsRoot, CODE)
  assert.equal(out.setting, undefined, 'no session in the home folder yet')
  // Into a key place: by `..`, through a folder link, through a file link, in another case.
  for (const p of [join(APP, '..', '..', 'home', '.ssh', 'id_ed25519'), join(APP, 'keys', 'id_ed25519'), join(APP, 'harmless.txt'), join(home, '.SSH', 'id_ed25519')]) {
    assert.equal((await refusal('file', p)).code, 'locked_folder', p)
    assert.equal((await refusal('file', p, '&download=1')).code, 'locked_folder', p)
  }
  for (const p of [join(APP, 'keys'), process.env.CLAUDE_CONFIG_DIR!, process.env.HYPERNOVA_SUPPORT!]) assert.equal((await refusal('files', p)).code, 'locked_folder', p)
  // Out of every allowed folder: through a link, by an absolute path, by `..`.
  for (const p of [join(APP, 'system', 'hostname'), '/etc/hostname']) assert.equal((await refusal('file', p)).code, 'outside_projects', p)
  for (const p of [join(APP, 'system'), join(APP, '..', '..', '..')]) assert.equal((await refusal('files', p)).code, 'outside_projects', p)
  assert.equal((await refusal('file', join(APP, '.env'))).code, 'secret_file')
  assert.equal((await refusal('file', join(APP, 'server.key'), '&download=1')).code, 'secret_file')
  const gone = await refusal('file', join(APP, 'gone.txt'))
  assert.equal(gone.code, 'not_found')
  assert.doesNotMatch(gone.message, /ENOENT/)
  assert.equal((await refusal('files', join(APP, 'README.md'))).code, 'not_a_dir')
  assert.equal((await refusal('file', join(APP, 'lib'))).code, 'is_dir')
  const att = await refusal('file', join(process.env.HYPERNOVA_SUPPORT!, 'attachments', '0123456789ab', 'x.png'))
  assert.equal(att.code, 'attachment_gone')
})

test('a file to view and to download: ranges, names, sizes and limits through the routes', async () => {
  const whole = await call('GET', `/api/document?location=${q(join(APP, 'notes.txt'))}`)
  assert.equal(whole.status, 200)
  assert.equal(whole.text, '0123456789')
  assert.match(String(whole.headers['content-disposition']), /^inline; filename="notes\.txt"/)
  assert.equal(whole.headers['cache-control'], 'no-store')
  const part = await call('GET', `/api/document?location=${q(join(APP, 'notes.txt'))}&download=1`, { range: 'bytes=4-' })
  assert.equal(part.status, 206)
  assert.equal(part.text, '456789')
  assert.equal(part.headers['content-range'], 'bytes 4-9/10')
  assert.match(String(part.headers['content-disposition']), /^attachment;/)
  assert.equal((await call('GET', `/api/document?location=${q(join(APP, 'notes.txt'))}`, { range: 'bytes=10-' })).status, 416)
  const big = join(APP, 'big.bin')
  const fd = openSync(big, 'w')
  ftruncateSync(fd, files.VIEW_MAX + 1)
  closeSync(fd)
  const tooBig = await refusal('file', big)
  assert.equal(tooBig.code, 'too_large')
  assert.deepEqual([tooBig.size, tooBig.max], [files.VIEW_MAX + 1, files.VIEW_MAX])
  const head = await call('HEAD', `/api/document?location=${q(big)}&download=1`)
  assert.equal(head.status, 200)
  assert.equal(head.headers['content-length'], String(files.VIEW_MAX + 1))
  assert.equal(head.text, '')
  rmSync(big)
})

test('an agent’s plan reads, view only, and downloads nothing; an attachment of the phone’s own opens', async () => {
  const plan = join(process.env.CLAUDE_CONFIG_DIR!, 'plans', 'next.md')
  const r = await call('GET', `/api/document?location=${q(plan)}`)
  assert.equal(r.status, 200)
  assert.equal(r.text, '# Next\n')
  assert.equal(r.headers['x-hypernova-view-only'], '1')
  assert.equal((await refusal('file', plan, '&download=1')).code, 'locked_folder')
  assert.equal((await refusal('files', join(process.env.CLAUDE_CONFIG_DIR!, 'plans'))).code, 'locked_folder')
  const up = await call('POST', `/api/uploads?handle=${q('photo.txt')}`, { 'content-type': 'text/plain' }, 'uploaded words')
  assert.equal(up.status, 200)
  const got = await call('GET', `/api/document?location=${q(up.json.attachment.path)}`)
  assert.equal(got.status, 200)
  assert.equal(got.text, 'uploaded words')
})

test('Browse outside projects: the setting, its messages, the sessions and the folder picker, on the daemon’s own state', async () => {
  const seen: any[] = []
  hub.tapBroadcast((m) => seen.push(m))
  const WORK = join(home, 'work')
  mkdirSync(join(WORK, 'site'), { recursive: true })
  const id = 'f1e5f1e5-0000-4000-8000-000000000001'
  hub.upsertSession(id, { workFolder: WORK, startedIn: 'tty' })
  const session = async () => ((await call('GET', '/api/overview')).json.sessions as any[]).find((s) => s.id === id)
  assert.deepEqual([(await session()).browsable, (await session()).outsideProjects], [false, true])
  assert.equal((await refusal('files', WORK)).setting, 'browseOutsideProjects')
  const picker = await refusal('folders', '~')
  assert.deepEqual([picker.code, picker.setting], ['outside_projects', 'browseOutsideProjects'])
  assert.equal((await call('POST', '/api/computer/browsing', { 'content-type': 'application/json' }, JSON.stringify({ browseOutsideProjects: 1 }))).json.error.code, 'bad_value')
  const on = await call('POST', '/api/computer/browsing', { 'content-type': 'application/json' }, JSON.stringify({ browseOutsideProjects: true }))
  try {
    assert.deepEqual(on.json, { files: { browseOutsideProjects: true } })
    assert.equal(store.settings.browseOutsideProjects, true)
    const filesAt = seen.findIndex((m) => m.topic === 'browsing.changed' && m.browsing.browseOutsideProjects === true)
    const sessionAt = seen.findIndex((m) => m.topic === 'chat.changed' && m.chat.ref === id && m.chat.canOpenFolder === true)
    assert.ok(filesAt >= 0 && sessionAt > filesAt, 'the setting first, then the session it opened')
    assert.equal((await session()).browsable, true)
    assert.equal((await call('GET', `/api/listing?location=${q(WORK)}`)).status, 200)
    assert.equal((await refusal('file', join(home, 'diary.txt'))).code, 'outside_projects', 'only the session’s own folder, not the whole home folder')
    const folders = await call('GET', `/api/directories?location=${q('~/work')}`)
    assert.deepEqual(folders.json.folders, [{ name: 'site', path: join(realpathSync(WORK), 'site') }])
    assert.equal(folders.json.home, realpathSync(home))
    assert.equal((await refusal('folders', '~/.ssh')).code, 'locked_folder')
    assert.equal((await call('GET', '/api/computer/browsing')).json.files.browseOutsideProjects, true)
  } finally {
    await call('POST', '/api/computer/browsing', { 'content-type': 'application/json' }, JSON.stringify({ browseOutsideProjects: false }))
  }
  assert.equal((await session()).browsable, false)
  // The admin's route changes the same setting.
  await call('POST', '/local/settings', { 'content-type': 'application/json' }, JSON.stringify({ browseOutsideProjects: true }), LOCAL)
  assert.equal((await call('GET', '/local/status', {}, undefined, LOCAL)).json.files.browseOutsideProjects, true)
  assert.equal((await session()).browsable, true)
  await call('POST', '/local/settings', { 'content-type': 'application/json' }, JSON.stringify({ browseOutsideProjects: false }), LOCAL)
  hub.upsertSession(id, { workFolder: APP })
})

test('the old names still answer for the rest of the daemon', () => {
  assert.equal(secretfiles.isSecretFile('/p/.env'), true)
  assert.equal(secretfiles.isSecretFile('/p/.env.example'), false)
  assert.ok(secretfiles.KEY_PLACES.includes('.ssh'))
  assert.deepEqual(secretfiles.keyPlacesIn('/h').slice(0, 1), ['/h/.ssh'])
  assert.equal(secretfiles.isAgentPlan('/h/.codex/plans/a.md', ['/h/.codex']), true)
  assert.equal(files.allowedPath(join(APP, 'notes.txt')), join(realpathSync(APP), 'notes.txt'))
  assert.equal(files.keyPlace(join(realpathSync(home), '.ssh')), true)
  assert.equal(files.tooBroad(realpathSync(home)), true)
  assert.equal(files.browsable(APP), true)
  const c = files.checkPath(join(home, '.ssh'))
  assert.deepEqual(c, { ok: false, code: 'locked_folder', setting: false })
  assert.ok(new files.FileError(403, 'x', 'y', { a: 1 }) instanceof Error)
  assert.equal(files.MAX_ENTRIES, 2000)
  assert.equal(files.DOWNLOAD_MAX, 500 * 1024 * 1024)
})

test('no secret reached a reply or the daemon’s log', () => {
  for (const b of bodies) assert.ok(!b.includes(MARKER), b.slice(0, 120))
  const logs = process.env.HYPERNOVA_LOGS!
  for (const f of existsSync(logs) ? readdirSync(logs) : []) assert.ok(!readFileSync(join(logs, f), 'utf8').includes(MARKER), f)
})
