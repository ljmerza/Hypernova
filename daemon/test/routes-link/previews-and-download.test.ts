// Group 1: preview links, a project folder the server can't read, and the Android app download.
//
// One server in a throwaway world: everything it writes goes under one mkdtemp folder, which is removed at
// the end. The program it takes for Claude Code is a script of ours that prints a version line and exits.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { chmodSync, mkdirSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { join } from 'node:path'
import { addPhone, callDaemon, clearAgentEnv, phoneCalls, scratchDir, throwawayEnv, usePorts, waiter, type Got } from '../helpers/e2e.ts'

// ── The world, before any of the server's modules load ────────────────────────────────────────────────
const scratch = scratchDir('hn-routes-preview-')
const home = join(scratch, 'home')
const claudeConfig = join(home, '.claude')
const fakeBinDir = join(scratch, 'bin')
const pretendClaude = join(fakeBinDir, 'pretend-agent')
for (const dir of [home, claudeConfig, fakeBinDir, join(scratch, 'zdot'), join(scratch, 'tmp')]) mkdirSync(dir, { recursive: true })
writeFileSync(pretendClaude, '#!/bin/sh\necho "3.1.4 (Claude Code)"\nexit 0\n', { mode: 0o755 })

clearAgentEnv()
throwawayEnv(scratch, { HOME: home, CLAUDE_CONFIG_DIR: claudeConfig, CLAUDE_BIN: pretendClaude })
const ports = await usePorts()

const { settings, storePhone: addDevice } = await import('../../src/store.ts')
const { openListeners: startServers } = await import('../../src/http.ts')

const projects = join(home, 'workspaces')
mkdirSync(projects, { recursive: true })
settings.projectsRoot = projects

const phoneToken = `tok-${randomBytes(18).toString('hex')}`
addPhone(addDevice, phoneToken, { id: 'pocket-device', name: 'Pocket tester', model: 'Test handset 7' })
const call = phoneCalls(ports.api, phoneToken)
let lastHealth = 'no answer yet'
const until = waiter({ ms: 10_000, every: 50, detail: () => `last health answer: ${lastHealth}` })

// ── Files the previews are made of (anything that looks like a key is made here, at run time) ─────────
const keyLike = (label: string): string => `${label}-${randomBytes(24).toString('base64url')}`
const site = join(projects, 'tide-tables')
mkdirSync(site, { recursive: true })
const pageWords = `Harbour tide chart ${randomBytes(6).toString('hex')}`
const styleWords = `/* lighthouse palette ${randomBytes(6).toString('hex')} */`
writeFileSync(join(site, 'chart.html'), `<!doctype html><html><head><link rel="stylesheet" href="look.css"></head><body><h1>${pageWords}</h1></body></html>\n`)
writeFileSync(join(site, 'look.css'), `${styleWords}\nbody { color: navy; }\n`)

// Files beside the page that hold keys, each with words of its own.
const envWords = keyLike('envval')
const keyWords = keyLike('keyfile')
const pemWords = keyLike('pemfile')
const credsWords = keyLike('credsval')
const besideSecrets: Record<string, { body: string; words: string }> = {
  '.env': { body: `SERVICE_TOKEN=${envWords}\n`, words: envWords },
  'signing.key': { body: `${keyWords}\n`, words: keyWords },
  'gateway.pem': { body: `-----BEGIN ${'CERTIFICATE'}-----\n${pemWords}\n-----END ${'CERTIFICATE'}-----\n`, words: pemWords },
  'credentials.json': { body: `${JSON.stringify({ client_secret: credsWords })}\n`, words: credsWords },
}
for (const [name, { body }] of Object.entries(besideSecrets)) writeFileSync(join(site, name), body)
const secretWordsOf = (name: string): string => besideSecrets[name]!.words

// A private key in the home's .ssh, and an ordinary private note in the home: both outside the projects folder.
const sshDir = join(home, '.ssh')
mkdirSync(sshDir, { recursive: true, mode: 0o700 })
const sshKeyWords = keyLike('sshbody')
const sshKeyPath = join(sshDir, 'id_ed25519')
writeFileSync(sshKeyPath, `-----BEGIN ${'OPENSSH PRIVATE KEY'}-----\n${sshKeyWords}\n-----END ${'OPENSSH PRIVATE KEY'}-----\n`, { mode: 0o600 })
const noteWords = `grocery list and diary ${randomBytes(8).toString('hex')}`
const notePath = join(home, 'diary.txt')
writeFileSync(notePath, `${noteWords}\n`)

// Subfolders whose index.html is a link: to the ssh key, to the home's note, and to the stylesheet beside the page.
mkdirSync(join(site, 'keyhole'))
symlinkSync(sshKeyPath, join(site, 'keyhole', 'index.html'))
mkdirSync(join(site, 'peephole'))
symlinkSync(notePath, join(site, 'peephole', 'index.html'))
mkdirSync(join(site, 'mirror'))
symlinkSync(join('..', 'look.css'), join(site, 'mirror', 'index.html'))

// An HTML page directly in the home, outside the projects folder.
const homePage = join(home, 'loose.html')
writeFileSync(homePage, '<!doctype html><p>not in a project</p>\n')

// A project folder nobody may read (its mode is put back before the scratch folder goes).
const locked = join(projects, 'vault-room')
mkdirSync(locked)

// The app the download serves.
const apkBytes = randomBytes(5000)
mkdirSync(join(scratch, 'support', 'android'), { recursive: true })
writeFileSync(join(scratch, 'support', 'android', 'hypernova.apk'), apkBytes)

// ── The server ─────────────────────────────────────────────────────────────────────────────────────────
let close: (() => Promise<void>) | undefined

before(async () => {
  close = startServers()
  await until('GET /v1/health to answer 200 on the API port', async () => {
    try {
      const res = await call('GET', '/v1/health')
      lastHealth = `status ${res.status}`
      return res.status === 200
    } catch (e) {
      lastHealth = String(e)
      return false
    }
  })
})

after(async () => {
  try {
    if (close) await close()
  } finally {
    chmodSync(locked, 0o755)
    rmSync(scratch, { recursive: true, force: true })
  }
})

/** Asks for a preview of [path] and returns the link's path (and query) with the page's name taken off. */
async function previewBase(path: string): Promise<{ base: string; page: string; query: string }> {
  const res = await call('POST', '/api/share-link', { location: path })
  assert.equal(res.status, 200, `preview of ${path}: ${res.text}`)
  assert.equal(typeof res.json?.link, 'string', `preview answer carries a link: ${res.text}`)
  const link = new URL(res.json.link as string, `http://127.0.0.1:${ports.api}`)
  const cut = link.pathname.lastIndexOf('/')
  return { base: link.pathname.slice(0, cut + 1), page: link.pathname.slice(cut + 1), query: link.search }
}

/** A GET on the API port with no authorization at all, as a phone's browser opens a preview link. */
const open = (path: string): Promise<Got> => callDaemon(ports.api, null, 'GET', path)

// ── R1 ─────────────────────────────────────────────────────────────────────────────────────────────────

test('a preview link opens the page and its stylesheet without any password', async () => {
  const { base, page, query } = await previewBase(join(site, 'chart.html'))
  assert.equal(page, 'chart.html', 'the page is at the end of the link')
  const shown = await open(`${base}${page}${query}`)
  assert.equal(shown.status, 200, `the page: ${shown.text}`)
  assert.ok(shown.text.includes(pageWords), 'the page comes back as written')
  const style = await open(`${base}look.css${query}`)
  assert.equal(style.status, 200, `the stylesheet: ${style.text}`)
  assert.ok(style.text.includes(styleWords), 'the stylesheet comes back as written')
})

test('files holding keys and dotfiles beside a previewed page are not found through its link', async () => {
  const { base, query } = await previewBase(join(site, 'chart.html'))
  for (const name of Object.keys(besideSecrets)) {
    const res = await open(`${base}${encodeURIComponent(name)}${query}`)
    assert.equal(res.status, 404, `${name} through the preview link: status ${res.status}`)
    assert.ok(!res.text.includes(secretWordsOf(name)), `${name}'s contents stay out of the answer`)
  }
})

test('asking for a preview of a key file is refused as a secret', async () => {
  for (const name of ['signing.key', 'gateway.pem', 'credentials.json']) {
    const res = await call('POST', '/api/share-link', { location: join(site, name) })
    assert.equal(res.status, 403, `preview of ${name}: ${res.text}`)
    assert.equal(res.json?.refusal?.cause, 'private_file', `preview of ${name}: ${res.text}`)
    assert.ok(!res.text.includes(secretWordsOf(name)), `${name}'s contents stay out of the refusal`)
  }
})

test('asking for a preview of a page outside the projects folder is refused', async () => {
  const res = await call('POST', '/api/share-link', { location: homePage })
  assert.ok(res.status >= 400, `preview of a page in the home answers an error, not ${res.status}: ${res.text}`)
  assert.equal(res.json?.refusal?.cause, 'beyond_workspaces', res.text)
  assert.equal(res.json?.link, undefined, 'no link is given')
})

test('a subfolder index linked to a private ssh key is never served', async () => {
  const { base, query } = await previewBase(join(site, 'chart.html'))
  for (const tail of ['keyhole/', 'keyhole', 'keyhole/index.html']) {
    const res = await open(`${base}${tail}${query}`)
    assert.equal(res.status, 404, `${tail}: status ${res.status}`)
    assert.ok(!res.text.includes(sshKeyWords), `${tail}: the key's words are not in the answer`)
    assert.ok(!res.text.includes('PRIVATE KEY'), `${tail}: no key armour in the answer`)
  }
})

test('a subfolder index linked to an ordinary file outside the projects folder is not served', async () => {
  const { base, query } = await previewBase(join(site, 'chart.html'))
  const res = await open(`${base}peephole/index.html${query}`)
  assert.equal(res.status, 404, `status ${res.status}`)
  assert.ok(!res.text.includes(noteWords), "the home file's words are not in the answer")
})

test('a subfolder index linked to the stylesheet inside the same folder is served', async () => {
  const { base, query } = await previewBase(join(site, 'chart.html'))
  const res = await open(`${base}mirror/index.html${query}`)
  assert.equal(res.status, 200, `status ${res.status}: ${res.text}`)
  assert.ok(res.text.includes(styleWords), "the answer is the stylesheet's words")
})

// ── R2 ─────────────────────────────────────────────────────────────────────────────────────────────────

test('a session is not started in a project folder the server cannot read', { skip: process.getuid?.() === 0 ? 'running as root: folder modes do not stop reads' : false }, async () => {
  chmodSync(locked, 0o000)
  try {
    const res = await call('POST', '/api/chats', { prompt: 'list what is in here', workspacePath: locked })
    assert.equal(res.status, 409, res.text)
    assert.equal(res.json?.refusal?.cause, 'opening_refused', res.text)
  } finally {
    chmodSync(locked, 0o755)
  }
})

// ── R3 ─────────────────────────────────────────────────────────────────────────────────────────────────

/** GET with only a Range header (no authorization), keeping the body as bytes. */
function rangedGet(path: string, range: string): Promise<{ status: number; headers: Record<string, unknown>; body: Buffer }> {
  return new Promise((done, fail) => {
    const req = request({ host: '127.0.0.1', port: ports.api, method: 'GET', path, headers: { host: `127.0.0.1:${ports.api}`, range } }, (res) => {
      const parts: Buffer[] = []
      res.on('data', (part: Buffer) => parts.push(part))
      res.on('end', () => done({ status: res.statusCode ?? 0, headers: res.headers, body: Buffer.concat(parts) }))
    })
    req.on('error', fail)
    req.end()
  })
}

test('the app download carries on from a byte offset', async () => {
  const from = 1234
  const res = await rangedGet('/download/android/Hypernova.apk', `bytes=${from}-`)
  assert.equal(res.status, 206, `status: ${res.body.toString('utf8').slice(0, 200)}`)
  assert.equal(res.body.length, apkBytes.length - from, 'the rest of the file, no more and no less')
  assert.ok(res.body.equals(apkBytes.subarray(from)), 'the bytes from the offset on')
  assert.equal(res.headers['content-type'], 'application/vnd.android.package-archive')
  const disposition = String(res.headers['content-disposition'] ?? '')
  assert.ok(disposition.startsWith('attachment; filename="Hypernova.apk"'), `content-disposition: ${disposition}`)
})
