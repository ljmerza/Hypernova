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
const { openListeners: startServers } = await import('../src/http.ts')
const hub = await import('../src/hub.ts')
const files = await import('../src/files.ts')
const secretfiles = await import('../src/secretfiles.ts')
const TOKEN = 'files-link-device-token-0123456789abcdef'
store.storePhone({ id: 'phone', name: 'Phone', model: 'Test', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const bodies: string[] = []
type Got = { status: number; headers: import('node:http').IncomingHttpHeaders; text: string; json: any }
function call(method: string, path: string, headers: Record<string, string> = {}, body?: string | Buffer, to = API): Promise<Got> {
  return new Promise((done, fail) => {
    const auth = to === API ? `Bearer ${TOKEN}` : `Bearer ${store.ownerToken}`
    const req = request({ host: '127.0.0.1', port: to, method, path, headers: { host: `127.0.0.1:${to}`, protocol: '2', authorization: auth, ...headers } }, (res) => {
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
const ROUTE: Record<string, string> = { file: 'document', files: 'listing', folders: 'directories' }
const refusal = async (route: string, p: string, extra = '') => {
  const r = (await call('GET', `/api/${ROUTE[route]}?location=${q(p)}${extra}`)).json?.refusal
  return r && { ...r, code: r.cause, setting: r.preference }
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

test('a listing over the wire: rows in order, each lock by where it leads, a key file still typed', async () => {
  const r = await call('GET', `/api/listing?location=${q(APP)}`)
  assert.equal(r.status, 200)
  assert.equal(r.json.location, realpathSync(APP))
  const row = (name: string) => r.json.listing.find((e: any) => e.handle === name)
  assert.deepEqual(Object.keys(row('README.md')), ['handle', 'location', 'category', 'byteCount', 'modifiedTime', 'mediaType'])
  assert.deepEqual(r.json.listing.slice(0, 3).map((e: any) => e.handle), ['keys', 'lib', 'system'])
  assert.equal(row('keys').guardedBy, 'directory')
  assert.equal(row('system').guardedBy, 'beyond')
  assert.equal(row('harmless.txt').guardedBy, 'private')
  assert.equal(row('server.key').guardedBy, 'private')
  assert.equal(row('.env').guardedBy, 'private')
  assert.equal(row('.env').mediaType, 'text/plain; charset=utf-8')
  assert.equal(row('README.md').mediaType, 'text/markdown; charset=utf-8')
  assert.equal(row('notes.txt').guardedBy, undefined)
  assert.equal(r.json.cutShort, false)
  assert.equal(r.json.count, r.json.listing.length)
  // No path is the projects folder.
  assert.equal((await call('GET', '/api/listing')).json.location, realpathSync(CODE))
})

test('every way out of the allowed folders is refused over the wire, in the shape a phone reads', async () => {
  const out = await refusal('file', join(home, 'diary.txt'))
  assert.equal(out.code, 'beyond_workspaces')
  assert.equal(out.workspacesBase, CODE)
  assert.equal(out.setting, undefined, 'no session in the home folder yet')
  // Into a key place: by `..`, through a folder link, through a file link, in another case.
  for (const p of [join(APP, '..', '..', 'home', '.ssh', 'id_ed25519'), join(APP, 'keys', 'id_ed25519'), join(APP, 'harmless.txt'), join(home, '.SSH', 'id_ed25519')]) {
    assert.equal((await refusal('file', p)).code, 'folder_shut', p)
    assert.equal((await refusal('file', p, '&asFile=1')).code, 'folder_shut', p)
  }
  for (const p of [join(APP, 'keys'), process.env.CLAUDE_CONFIG_DIR!, process.env.HYPERNOVA_SUPPORT!]) assert.equal((await refusal('files', p)).code, 'folder_shut', p)
  // Out of every allowed folder: through a link, by an absolute path, by `..`.
  for (const p of [join(APP, 'system', 'hostname'), '/etc/hostname']) assert.equal((await refusal('file', p)).code, 'beyond_workspaces', p)
  for (const p of [join(APP, 'system'), join(APP, '..', '..', '..')]) assert.equal((await refusal('files', p)).code, 'beyond_workspaces', p)
  assert.equal((await refusal('file', join(APP, '.env'))).code, 'private_file')
  assert.equal((await refusal('file', join(APP, 'server.key'), '&asFile=1')).code, 'private_file')
  const gone = await refusal('file', join(APP, 'gone.txt'))
  assert.equal(gone.code, 'nothing_there')
  assert.doesNotMatch(gone.sentence, /ENOENT/)
  assert.equal((await refusal('files', join(APP, 'README.md'))).code, 'file_not_folder')
  assert.equal((await refusal('file', join(APP, 'lib'))).code, 'folder_not_file')
  const att = await refusal('file', join(process.env.HYPERNOVA_SUPPORT!, 'attachments', '0123456789ab', 'x.png'))
  assert.equal(att.code, 'upload_missing')
})

test('a file to view and to download: ranges, names, sizes and limits through the routes', async () => {
  const whole = await call('GET', `/api/document?location=${q(join(APP, 'notes.txt'))}`)
  assert.equal(whole.status, 200)
  assert.equal(whole.text, '0123456789')
  assert.match(String(whole.headers['content-disposition']), /^inline; filename="notes\.txt"/)
  assert.equal(whole.headers['cache-control'], 'no-store')
  const part = await call('GET', `/api/document?location=${q(join(APP, 'notes.txt'))}&asFile=1`, { range: 'bytes=4-' })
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
  assert.equal(tooBig.code, 'oversized')
  assert.deepEqual([tooBig.byteCount, tooBig.upper], [files.VIEW_MAX + 1, files.VIEW_MAX])
  const head = await call('HEAD', `/api/document?location=${q(big)}&asFile=1`)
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
  assert.equal(r.headers['watch-only'], '1')
  assert.equal((await refusal('file', plan, '&asFile=1')).code, 'folder_shut')
  assert.equal((await refusal('files', join(process.env.CLAUDE_CONFIG_DIR!, 'plans'))).code, 'folder_shut')
  const up = await call('POST', `/api/uploads?handle=${q('photo.txt')}`, { 'content-type': 'text/plain' }, 'uploaded words')
  assert.equal(up.status, 200)
  const got = await call('GET', `/api/document?location=${q(up.json.upload.location)}`)
  assert.equal(got.status, 200)
  assert.equal(got.text, 'uploaded words')
})

test('Browse outside projects: the setting, its messages, the sessions and the folder picker, on the daemon’s own state', async () => {
  const seen: any[] = []
  hub.tapFanOut((m) => seen.push(m))
  const WORK = join(home, 'work')
  mkdirSync(join(WORK, 'site'), { recursive: true })
  const id = 'f1e5f1e5-0000-4000-8000-000000000001'
  hub.upsertChat(id, { workFolder: WORK, startedIn: 'tty' })
  const session = async () => ((await call('GET', '/api/overview')).json.chats as any[]).find((s) => s.ref === id)
  assert.deepEqual([(await session()).canOpenFolder, (await session()).beyondWorkspaces], [false, true])
  assert.equal((await refusal('files', WORK)).setting, 'openBeyondWorkspaces')
  const picker = await refusal('folders', '~')
  assert.deepEqual([picker.code, picker.setting], ['beyond_workspaces', 'openBeyondWorkspaces'])
  assert.equal((await call('POST', '/api/computer/browsing', { 'content-type': 'application/json' }, JSON.stringify({ openBeyondWorkspaces: 1 }))).json.refusal.cause, 'setting_wrong')
  const on = await call('POST', '/api/computer/browsing', { 'content-type': 'application/json' }, JSON.stringify({ openBeyondWorkspaces: true }))
  try {
    assert.deepEqual(on.json, { browsing: { openBeyondWorkspaces: true } })
    assert.equal(store.settings.browseOutsideProjects, true)
    const filesAt = seen.findIndex((m) => m.topic === 'browsing.changed' && m.browsing.openBeyondWorkspaces === true)
    const sessionAt = seen.findIndex((m) => m.topic === 'chat.changed' && m.chat.ref === id && m.chat.canOpenFolder === true)
    assert.ok(filesAt >= 0 && sessionAt > filesAt, 'the setting first, then the session it opened')
    assert.equal((await session()).canOpenFolder, true)
    assert.equal((await call('GET', `/api/listing?location=${q(WORK)}`)).status, 200)
    assert.equal((await refusal('file', join(home, 'diary.txt'))).code, 'beyond_workspaces', 'only the session’s own folder, not the whole home folder')
    const folders = await call('GET', `/api/directories?location=${q('~/work')}`)
    assert.deepEqual(folders.json.directories, [{ handle: 'site', location: join(realpathSync(WORK), 'site') }])
    assert.equal(folders.json.userDir, realpathSync(home))
    assert.equal((await refusal('folders', '~/.ssh')).code, 'folder_shut')
    assert.equal((await call('GET', '/api/computer/browsing')).json.browsing.openBeyondWorkspaces, true)
  } finally {
    await call('POST', '/api/computer/browsing', { 'content-type': 'application/json' }, JSON.stringify({ openBeyondWorkspaces: false }))
  }
  assert.equal((await session()).canOpenFolder, false)
  // The admin's route changes the same setting.
  await call('POST', '/local/settings', { 'content-type': 'application/json' }, JSON.stringify({ browseOutsideProjects: true }), LOCAL)
  assert.equal((await call('GET', '/local/status', {}, undefined, LOCAL)).json.files.openBeyondWorkspaces, true)
  assert.equal((await session()).canOpenFolder, true)
  await call('POST', '/local/settings', { 'content-type': 'application/json' }, JSON.stringify({ browseOutsideProjects: false }), LOCAL)
  hub.upsertChat(id, { workFolder: APP })
})

test('the old names still answer for the rest of the daemon', () => {
  assert.equal(secretfiles.isSecretFile('/p/.env'), true)
  assert.equal(secretfiles.isSecretFile('/p/.env.example'), false)
  assert.ok(secretfiles.KEY_PLACES.includes('.ssh'))
  assert.deepEqual(secretfiles.keyPlacesIn('/h').slice(0, 1), ['/h/.ssh'])
  assert.equal(secretfiles.isAgentPlan('/h/.codex/plans/a.md', ['/h/.codex']), true)
  assert.equal(files.openablePath(join(APP, 'notes.txt')), join(realpathSync(APP), 'notes.txt'))
  assert.equal(files.isSecretPlace(join(realpathSync(home), '.ssh')), true)
  assert.equal(files.tooWide(realpathSync(home)), true)
  assert.equal(files.folderPickable(APP), true)
  const c = files.vetPath(join(home, '.ssh'))
  assert.deepEqual(c, { ok: false, code: 'folder_shut', setting: false })
  assert.ok(new files.FileError(403, 'x', 'y', { a: 1 }) instanceof Error)
  assert.equal(files.MAX_ENTRIES, 2000)
  assert.equal(files.DOWNLOAD_MAX, 500 * 1024 * 1024)
})

test('no secret reached a reply or the daemon’s log', () => {
  for (const b of bodies) assert.ok(!b.includes(MARKER), b.slice(0, 120))
  const logs = process.env.HYPERNOVA_LOGS!
  for (const f of existsSync(logs) ? readdirSync(logs) : []) assert.ok(!readFileSync(join(logs, f), 'utf8').includes(MARKER), f)
})
