// Change 3: SessionStart becomes a command hook that runs our script, and the script's answer counts.
// The script is really run here: with bash, a raw HTTP server of the test's own on 127.0.0.1, a throwaway HOME,
// and curl (the real one when one works here; else a small stand-in of ours, written in node).
import { tempDir } from '../hooks-support/home.ts'
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as net from 'node:net'
import * as path from 'node:path'
import { spawn, spawnSync } from 'node:child_process'
import { openIntegration } from '../../src/hooks/integration.ts'
import { fakeIntegration, PREFIX, type FakeIntegration } from '../hooks-support/integration-host.ts'
import type { IntegrationHost } from '../../src/hooks/contract.ts'

const SECRET = 'sek-RET-9f8e7d6c5b'
const REQUIRED = ['PermissionRequest', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'UserPromptSubmit', 'Stop', 'Notification', 'SessionStart', 'SessionEnd']
const OPTIONAL = ['StopFailure', 'SubagentStop', 'PermissionDenied']
const TOOL = new Set(['PermissionRequest', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'PermissionDenied'])
const SCRIPT_NAME = 'hypernova-session-start.sh'
const UP_TO_DATE = 'hooks: brought SessionStart up to date'
const RIGHT = '{"hookSpecificOutput":{"hookEventName":"SessionStart","additionalContext":"On the phone: \\"Ana\\" é ✓"}}'
const THEIRS_A = { type: 'command', command: 'bash ~/hooks/session-start.sh' }
const THEIRS_B = { type: 'command', command: '/usr/local/bin/session-start.sh --quiet' }

// ---- helpers: settings

function scriptOf(support: string): string {
  return path.join(support, 'bin', SCRIPT_NAME)
}

function quoted(p: string): string {
  return `"${p.replace(/["\\$`]/g, (c) => '\\' + c)}"`
}

function httpGroup(event: string, url: string) {
  const hook = { type: 'http', url, timeout: event === 'PermissionRequest' ? 660 : 10 }
  return TOOL.has(event) ? { matcher: '*', hooks: [hook] } : { hooks: [hook] }
}

/** An older install: our http entry in every event, SessionStart included. */
function olderInstall(url: string, extra: Record<string, unknown> = {}): Record<string, unknown> {
  return { ...Object.fromEntries([...REQUIRED, ...OPTIONAL].map((e) => [e, [httpGroup(e, url)]])), ...extra }
}

function hooksOf(f: FakeIntegration): Record<string, unknown[]> {
  return f.readSettings().hooks as Record<string, unknown[]>
}

type Entry = { type?: unknown; url?: unknown; command?: unknown; timeout?: unknown }
type Group = { matcher?: unknown; hooks: Entry[] }

function ourCommandEntries(groups: unknown[], support: string): { group: Group; entry: Entry }[] {
  const out: { group: Group; entry: Entry }[] = []
  for (const g of groups as Group[]) {
    for (const h of g.hooks) {
      if (h.type === 'command' && typeof h.command === 'string' && h.command.includes(`/bin/${SCRIPT_NAME}`)) out.push({ group: g, entry: h })
    }
  }
  void support
  return out
}

function backups(f: FakeIntegration): string[] {
  try {
    return fs.readdirSync(path.join(f.support, 'backups')).filter((n) => n.startsWith('settings-'))
  } catch {
    return []
  }
}

function logLines(f: FakeIntegration): string[] {
  return f.logs.map((l) => l.join(' '))
}

/** The one SessionStart group of ours, as install writes it. */
function ourSessionStart(f: FakeIntegration): Group {
  const groups = hooksOf(f).SessionStart!
  const found = ourCommandEntries(groups, f.support)
  assert.equal(found.length, 1)
  return found[0]!.group
}

/** A fake whose hook prefix points at a port (a test server's, or a dead one). */
function fakeAt(port: number, over: Partial<IntegrationHost> & { interruptIs?: boolean | null } = {}): FakeIntegration {
  return fakeIntegration({ loopbackHookPrefix: `http://127.0.0.1:${port}/hooks/`, hookSecret: SECRET, ...over })
}

// ---- helpers: curl

const STANDIN = `#!${process.execPath}
// A stand-in for curl, for tests only, with just the options the session start script uses.
const fs = require('node:fs')
const http = require('node:http')
const started = Date.now()
const a = process.argv.slice(2)
let maxTime = 0, method = 'GET', url = null, writeOut = '', data = null
const headers = {}
function header(h) { const i = h.indexOf(':'); const k = h.slice(0, i).trim(); const v = h.slice(i + 1).trim(); if (v === '') delete headers[k]; else headers[k] = v }
function unq(s) { s = s.trim(); if (s.startsWith('"')) { s = s.slice(1, s.lastIndexOf('"')); s = s.replace(/\\\\(.)/g, (m, c) => c === 'n' ? '\\n' : c === 't' ? '\\t' : c === 'r' ? '\\r' : c) } return s }
function config(file) {
  for (const line of fs.readFileSync(file, 'utf8').split('\\n')) {
    const m = /^\\s*([a-z-]+)\\s*[=:]?\\s*(.*)$/.exec(line)
    if (!m || m[1] === '') continue
    if (m[1] === 'url') url = unq(m[2])
    else { process.exit(2) }
  }
}
for (let i = 0; i < a.length; i++) {
  const o = a[i]
  if (o === '-q' && i === 0) continue
  if (o === '--silent' || o === '-s' || o === '--globoff' || o === '-g') continue
  if (o === '--max-time' || o === '-m') { maxTime = Number(a[++i]); continue }
  if (o === '--connect-timeout') { i++; continue }
  if (o === '--noproxy') { i++; continue }
  if (o === '--request' || o === '-X') { method = a[++i]; continue }
  if (o === '--header' || o === '-H') { header(a[++i]); continue }
  if (o === '--data-binary') { const v = a[++i]; if (v !== '@-') process.exit(2); data = fs.readFileSync(0); if (method === 'GET') method = 'POST'; continue }
  if (o === '--write-out' || o === '-w') { writeOut = a[++i]; continue }
  if (o === '--config' || o === '-K') { config(a[++i]); continue }
  process.exit(2)
}
if (!url) process.exit(3)
let status = 0
const chunks = []
function finish(code) {
  const tail = writeOut.replace(/%\\{http_code\\}/g, String(status).padStart(3, '0'))
  process.stdout.write(Buffer.concat([...chunks, Buffer.from(tail)]), () => process.exit(code))
}
if (maxTime > 0) setTimeout(() => finish(28), Math.max(0, maxTime * 1000 - (Date.now() - started))).unref()
const req = http.request(url, { method, headers: { ...headers, ...(data ? { 'Content-Length': data.length } : {}) } }, (res) => {
  status = res.statusCode
  res.on('data', (c) => chunks.push(c))
  res.on('error', () => {})
  res.on('close', () => finish(res.complete ? 0 : 18))
})
req.on('error', () => finish(status ? 18 : 7))
if (data) req.write(data)
req.end()
`

let standinDir: string | null | undefined

/** null: a real curl works here and is used. Otherwise a folder with our stand-in, first on the test's PATH. */
function curlStandin(): string | null {
  if (standinDir !== undefined) return standinDir
  const r = spawnSync('curl', ['--version'], { env: { PATH: '/usr/bin:/bin' }, encoding: 'utf8', timeout: 5000 })
  if (r.status === 0 && /^curl \d/.test(r.stdout)) {
    standinDir = null
  } else {
    const dir = tempDir('hn-curl-')
    fs.writeFileSync(path.join(dir, 'curl'), STANDIN, { mode: 0o755 })
    standinDir = dir
  }
  return standinDir
}

function basePath(): string {
  const s = curlStandin()
  return `${s ? s + ':' : ''}/usr/bin:/bin`
}

function bashPath(): string {
  for (const p of ['/bin/bash', '/usr/bin/bash', '/usr/local/bin/bash']) if (fs.existsSync(p)) return p
  throw new Error('no bash')
}

/** A folder with bash only: no curl to be found on that PATH. */
function noCurlPath(): string {
  const dir = tempDir('hn-nocurl-')
  fs.symlinkSync(bashPath(), path.join(dir, 'bash'))
  return dir
}

type Ran = { code: number | null; stdout: Buffer; stderr: string; ms: number; pid: number }

/** Runs the command as Claude Code does: `sh -c <command>`, the event's JSON on stdin. Our own child only. */
function runHook(command: string, input: string | Buffer, env: Record<string, string>, onSpawn?: (pid: number) => void): Promise<Ran> {
  return new Promise((resolve, reject) => {
    const t0 = Date.now()
    const child = spawn('/bin/sh', ['-c', command], { env, stdio: ['pipe', 'pipe', 'pipe'] })
    const out: Buffer[] = []
    let err = ''
    const guard = setTimeout(() => child.kill('SIGKILL'), 15_000)
    child.stdout.on('data', (c: Buffer) => out.push(c))
    child.stderr.on('data', (c: Buffer) => { err += c.toString('utf8') })
    child.on('error', reject)
    child.on('close', (code) => {
      clearTimeout(guard)
      resolve({ code, stdout: Buffer.concat(out), stderr: err, ms: Date.now() - t0, pid: child.pid! })
    })
    if (onSpawn) onSpawn(child.pid!)
    child.stdin.on('error', () => {})
    child.stdin.end(input)
  })
}

function envFor(f: FakeIntegration, extra: Record<string, string> = {}): Record<string, string> {
  return { PATH: basePath(), HOME: f.home, ...extra }
}

// ---- helpers: a raw HTTP server on 127.0.0.1

type Got = { method: string; path: string; headers: Record<string, string>; body: Buffer }
type Respond = (sock: net.Socket, got: Got) => void

const servers: net.Server[] = []
const sockets = new Set<net.Socket>()
after(() => {
  for (const s of sockets) s.destroy()
  for (const s of servers) s.close()
})

function serve(respond: Respond): Promise<{ port: number; got: Got[] }> {
  const got: Got[] = []
  const server = net.createServer((sock) => {
    sockets.add(sock)
    sock.on('close', () => sockets.delete(sock))
    sock.on('error', () => {})
    let buf = Buffer.alloc(0)
    let done = false
    sock.on('data', (c: Buffer) => {
      if (done) return
      buf = Buffer.concat([buf, c])
      const end = buf.indexOf('\r\n\r\n')
      if (end < 0) return
      const head = buf.subarray(0, end).toString('latin1').split('\r\n')
      const [method, p] = head[0]!.split(' ')
      const headers: Record<string, string> = {}
      for (const l of head.slice(1)) {
        const i = l.indexOf(':')
        headers[l.slice(0, i).trim().toLowerCase()] = l.slice(i + 1).trim()
      }
      const len = Number(headers['content-length'] ?? 0)
      if (buf.length - end - 4 < len) return
      done = true
      const g = { method: method!, path: p!, headers, body: buf.subarray(end + 4, end + 4 + len) }
      got.push(g)
      respond(sock, g)
    })
  })
  servers.push(server)
  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => resolve({ port: (server.address() as net.AddressInfo).port, got }))
  })
}

function answer(status: number, body: string, opts: { length?: number; type?: string } = {}): Respond {
  return (sock) => {
    const b = Buffer.from(body, 'utf8')
    const reason = status === 200 ? 'OK' : status === 404 ? 'Not Found' : status === 500 ? 'Internal Server Error' : 'Status'
    sock.write(`HTTP/1.1 ${status} ${reason}\r\nContent-Type: ${opts.type ?? 'application/json'}\r\nContent-Length: ${opts.length ?? b.length}\r\nConnection: close\r\n\r\n`)
    sock.write(b)
    sock.end()
  }
}

/** A port nothing listens on. */
async function deadPort(): Promise<number> {
  const s = net.createServer()
  await new Promise<void>((r) => s.listen(0, '127.0.0.1', () => r()))
  const port = (s.address() as net.AddressInfo).port
  await new Promise<void>((r) => s.close(() => r()))
  return port
}

/** Install against a server; the SessionStart command to run. */
function installedAt(port: number, over: Partial<IntegrationHost> = {}): { f: FakeIntegration; command: string } {
  const f = fakeAt(port, over)
  openIntegration(f.host).install()
  const g = ourSessionStart(f)
  return { f, command: g.hooks[0]!.command as string }
}

function assertSilent(r: Ran, what: string): void {
  assert.equal(r.stdout.toString('utf8'), '', what + ': stdout')
  assert.equal(r.stderr, '', what + ': stderr')
  assert.equal(r.code, 0, what + ': exit code')
}

// ============================================================ install

test('install: SessionStart gets one command entry (no http one, no matcher, timeout 5); the script is there with mode 0700', () => {
  const f = fakeAt(47322)
  const st = openIntegration(f.host).install()
  assert.equal(st.hooks.installed, true)
  const groups = hooksOf(f).SessionStart!
  assert.equal(groups.length, 1)
  const g = groups[0] as Group
  assert.equal('matcher' in g, false)
  assert.equal(g.hooks.length, 1)
  const h = g.hooks[0]!
  assert.deepEqual(Object.keys(h).sort(), ['command', 'timeout', 'type'])
  assert.equal(h.type, 'command')
  assert.equal(h.timeout, 5)
  assert.ok((h.command as string).includes(`bash ${quoted(scriptOf(f.support))}`))
  assert.equal(JSON.stringify(groups).includes('"http"'), false)
  const script = scriptOf(f.support)
  assert.equal(fs.statSync(script).mode & 0o777, 0o700)
  const text = fs.readFileSync(script, 'utf8')
  assert.ok(text.startsWith('#!/bin/bash\n# '))
  assert.ok(/hypernova/i.test(text.split('\n').slice(1, 4).join('\n')))
  assert.ok(text.includes(SECRET))
  // the other events keep their http entries
  for (const e of [...REQUIRED, ...OPTIONAL].filter((x) => x !== 'SessionStart')) {
    assert.deepEqual(hooksOf(f)[e], [httpGroup(e, f.host.loopbackHookPrefix + SECRET)], e)
  }
})

test('install: the secret is in neither the settings file\'s SessionStart nor the command; twice leaves one', () => {
  const f = fakeAt(47322)
  const i = openIntegration(f.host)
  i.install()
  assert.equal(JSON.stringify(hooksOf(f).SessionStart).includes(SECRET), false)
  i.install()
  assert.equal(hooksOf(f).SessionStart!.length, 1)
  assert.equal(ourCommandEntries(hooksOf(f).SessionStart!, f.support).length, 1)
  assert.equal(JSON.stringify(hooksOf(f).SessionStart).includes(SECRET), false)
})

test('install: someone else\'s SessionStart groups stay first and whole; an older http entry of ours goes', () => {
  const f = fakeAt(47322)
  const theirs = [{ matcher: 'startup', hooks: [THEIRS_A] }, { hooks: [THEIRS_B, { type: 'http', url: f.host.loopbackHookPrefix + 'old', timeout: 10 }] }]
  f.writeSettings({ hooks: { SessionStart: theirs } })
  openIntegration(f.host).install()
  const groups = hooksOf(f).SessionStart!
  assert.equal(groups.length, 3)
  assert.deepEqual(groups[0], theirs[0])
  assert.deepEqual(groups[1], { hooks: [THEIRS_B] })
  assert.equal(ourCommandEntries(groups, f.support).length, 1)
  assert.equal((groups[2] as Group).hooks[0]!.type, 'command')
})

test('install: a refused install writes no script (invalid JSON, an edited shell block)', () => {
  const f = fakeAt(47322)
  const text = f.writeSettings('{ "hooks": ')
  assert.throws(() => openIntegration(f.host).install())
  assert.equal(fs.existsSync(scriptOf(f.support)), false)
  assert.equal(f.readSettingsText(), text)
  const g = fakeAt(47322)
  g.writeSettings({ a: 1 })
  fs.writeFileSync(g.rcPath, '# >>> hypernova shared terminals\nedited\n')
  assert.throws(() => openIntegration(g.host).install())
  assert.equal(fs.existsSync(scriptOf(g.support)), false)
})

test('install then uninstall gives the settings file back, and the script is gone', () => {
  const f = fakeAt(47322)
  const original = f.writeSettings({ model: 'opus', hooks: { SessionStart: [{ hooks: [THEIRS_A] }] }, env: { A: '1' } })
  const i = openIntegration(f.host)
  i.install()
  assert.ok(fs.existsSync(scriptOf(f.support)))
  i.uninstall()
  assert.equal(f.readSettingsText(), original)
  assert.equal(fs.existsSync(scriptOf(f.support)), false)
  // uninstall with no script there is fine too
  i.uninstall()
  assert.equal(f.readSettingsText(), original)
})

test('uninstall: failing to delete the script does not fail it, and is logged with a fixed word', () => {
  const f = fakeAt(47322)
  const i = openIntegration(f.host)
  i.install()
  const script = scriptOf(f.support)
  fs.rmSync(script)
  fs.mkdirSync(path.join(script, 'x'), { recursive: true }) // a folder where the file was: can't unlink it
  assert.doesNotThrow(() => i.uninstall())
  assert.equal(i.status().hooks.installed, false)
  const line = f.logs.find((l) => l.some((p) => typeof p === 'string' && /^E[A-Z]+$/.test(p)))
  assert.ok(line, JSON.stringify(f.logs))
  assert.equal(JSON.stringify(f.logs).includes(SECRET), false)
  assert.equal(JSON.stringify(f.logs).includes(f.support), false)
  assert.deepEqual(f.logs.at(-1), ['integration removed'])
})

// ============================================================ an older install

test('an older install (http in every event): status() says installed', () => {
  const f = fakeAt(47322)
  f.writeSettings({ hooks: olderInstall(f.host.loopbackHookPrefix + SECRET) })
  assert.equal(openIntegration(f.host).status().hooks.installed, true)
})

test('addMissingHooks() brings an older SessionStart up to date: theirs kept in the same group and in others; one backup; the log line; again: nothing', () => {
  const f = fakeAt(47322)
  const url = f.host.loopbackHookPrefix + SECRET
  f.writeSettings({ model: 'opus', hooks: olderInstall(url, { SessionStart: [{ hooks: [THEIRS_A] }, { hooks: [THEIRS_B, { type: 'http', url, timeout: 10 }] }] }) })
  const i = openIntegration(f.host)
  assert.equal(i.addMissingHooks(), true)
  const groups = hooksOf(f).SessionStart!
  assert.deepEqual(groups.slice(0, 2), [{ hooks: [THEIRS_A] }, { hooks: [THEIRS_B] }])
  assert.equal(groups.length, 3)
  const ours = groups[2] as Group
  assert.equal('matcher' in ours, false)
  assert.equal(ours.hooks.length, 1)
  assert.equal(ours.hooks[0]!.type, 'command')
  assert.equal(ours.hooks[0]!.timeout, 5)
  assert.ok(fs.existsSync(scriptOf(f.support)))
  assert.equal(fs.statSync(scriptOf(f.support)).mode & 0o777, 0o700)
  assert.equal(backups(f).length, 1)
  assert.deepEqual(logLines(f), [UP_TO_DATE])
  assert.equal(f.readSettings().model, 'opus')
  // other events untouched
  assert.deepEqual(hooksOf(f).Stop, [httpGroup('Stop', url)])
  const text = f.readSettingsText()
  assert.equal(i.addMissingHooks(), false)
  assert.equal(f.readSettingsText(), text)
  assert.equal(backups(f).length, 1)
  assert.deepEqual(logLines(f), [UP_TO_DATE])
})

test('addMissingHooks(): missing optional events and SessionStart in one backup and one write, both lines logged', () => {
  const f = fakeAt(47322)
  const url = f.host.loopbackHookPrefix + SECRET
  f.writeSettings({ hooks: olderInstall(url, { StopFailure: undefined }) })
  let writes = 0
  const write = f.host.writeJsonAtomic
  f.host.writeJsonAtomic = (p, v, m) => { writes++; write(p, v, m) }
  assert.equal(openIntegration(f.host).addMissingHooks(), true)
  assert.equal(writes, 1)
  assert.equal(backups(f).length, 1)
  assert.deepEqual(logLines(f).sort(), ['hooks: added StopFailure', UP_TO_DATE].sort())
  assert.deepEqual(hooksOf(f).StopFailure, [httpGroup('StopFailure', url)])
})

test('atStart() brings an older SessionStart up to date, keeping theirs; again: nothing', () => {
  const f = fakeAt(47322)
  const url = f.host.loopbackHookPrefix + SECRET
  f.writeSettings({ hooks: olderInstall(url, { SessionStart: [{ hooks: [{ type: 'http', url, timeout: 10 }, THEIRS_A] }, { matcher: 'resume', hooks: [THEIRS_B] }] }) })
  const i = openIntegration(f.host)
  i.atStart()
  const groups = hooksOf(f).SessionStart!
  assert.deepEqual(groups.slice(0, 2), [{ hooks: [THEIRS_A] }, { matcher: 'resume', hooks: [THEIRS_B] }])
  assert.equal(ourCommandEntries(groups, f.support).length, 1)
  assert.deepEqual(ourCommandEntries(groups, f.support)[0]!.group, groups[2])
  assert.ok(fs.readFileSync(scriptOf(f.support), 'utf8').includes(SECRET))
  assert.equal(backups(f).length, 1)
  assert.deepEqual(logLines(f), [UP_TO_DATE])
  const text = f.readSettingsText()
  i.atStart()
  assert.equal(f.readSettingsText(), text)
  assert.equal(backups(f).length, 1)
  assert.deepEqual(logLines(f), [UP_TO_DATE])
})

test('two entries of ours in SessionStart become one; one with another support folder\'s path becomes ours; a wrong timeout is put right', () => {
  const f = fakeAt(47322)
  const url = f.host.loopbackHookPrefix + SECRET
  const elsewhere = { type: 'command', command: 'bash "/opt/old place/hypernova/bin/hypernova-session-start.sh"', timeout: 5 }
  for (const ss of [
    [{ hooks: [{ type: 'http', url, timeout: 10 }] }, { hooks: [{ type: 'http', url, timeout: 10 }] }],
    [{ hooks: [{ type: 'http', url, timeout: 10 }, elsewhere] }],
    [{ hooks: [elsewhere] }],
    [{ hooks: [elsewhere, THEIRS_A] }, { hooks: [{ type: 'http', url: f.host.loopbackHookPrefix + 'stale', timeout: 10 }] }],
  ]) {
    f.writeSettings({ hooks: olderInstall(url, { SessionStart: ss }) })
    f.logs.length = 0
    const i = openIntegration(f.host)
    assert.equal(i.addMissingHooks(), true, JSON.stringify(ss))
    const groups = hooksOf(f).SessionStart!
    const found = ourCommandEntries(groups, f.support)
    assert.equal(found.length, 1)
    assert.ok((found[0]!.entry.command as string).includes(quoted(scriptOf(f.support))))
    assert.equal(JSON.stringify(groups).includes('"http"'), false)
    assert.equal(JSON.stringify(groups).includes('/opt/old place'), false)
    assert.equal(i.addMissingHooks(), false)
  }
  // timeout changed by hand
  openIntegration(f.host).install()
  const s = f.readSettings() as { hooks: Record<string, Group[]> }
  s.hooks.SessionStart!.at(-1)!.hooks[0]!.timeout = 30
  f.writeSettings(s)
  assert.equal(openIntegration(f.host).addMissingHooks(), true)
  assert.equal(ourSessionStart(f).hooks[0]!.timeout, 5)
})

test('someone who took out SessionStart, another required event, or all of ours: addMissingHooks() and atStart() add nothing and write no script', () => {
  const url = PREFIX + SECRET
  for (const hooks of [
    olderInstall(url, { SessionStart: undefined }),
    olderInstall(url, { SessionStart: [{ hooks: [THEIRS_A] }] }),
    olderInstall(url, { Stop: undefined }),
    olderInstall(url, { Notification: [{ hooks: [THEIRS_B] }] }),
    { SessionStart: [{ hooks: [THEIRS_A] }], Stop: [{ hooks: [THEIRS_B] }] },
  ]) {
    for (const op of ['add', 'start'] as const) {
      const f = fakeAt(47322)
      const text = f.writeSettings({ hooks })
      const i = openIntegration(f.host)
      if (op === 'add') assert.equal(i.addMissingHooks(), false)
      else i.atStart()
      assert.equal(f.readSettingsText(), text, op)
      assert.equal(fs.existsSync(scriptOf(f.support)), false, op)
      assert.equal(backups(f).length, 0)
    }
  }
})

test('a hook of someone else\'s named session-start.sh is never touched, also by uninstall', () => {
  const f = fakeAt(47322)
  const mine = [{ hooks: [THEIRS_A] }, { matcher: 'startup', hooks: [THEIRS_B, { type: 'command', command: '/x/bin/my-hypernova-session-start.sh' }] }]
  const original = f.writeSettings({ hooks: { SessionStart: mine } })
  const i = openIntegration(f.host)
  i.install()
  assert.deepEqual(hooksOf(f).SessionStart!.slice(0, 2), mine)
  i.atStart()
  i.addMissingHooks()
  assert.deepEqual(hooksOf(f).SessionStart!.slice(0, 2), mine)
  i.uninstall()
  assert.equal(f.readSettingsText(), original)
  // theirs alone never counts as installed
  assert.equal(i.status().hooks.installed, false)
})

test('atStart() after the secret changed: the script has the new one; devCopy: nothing written', () => {
  const f = fakeAt(47322)
  openIntegration(f.host).install()
  assert.ok(fs.readFileSync(scriptOf(f.support), 'utf8').includes(SECRET))
  const NEW = 'brand-NEW-secret-77'
  openIntegration({ ...f.host, hookSecret: NEW }).atStart()
  const text = fs.readFileSync(scriptOf(f.support), 'utf8')
  assert.ok(text.includes(NEW))
  assert.equal(text.includes(SECRET), false)
  assert.equal(fs.statSync(scriptOf(f.support)).mode & 0o777, 0o700)
  assert.equal(JSON.stringify(f.logs).includes(NEW), false)
  // with no entry of ours there, no script is written
  fs.rmSync(scriptOf(f.support))
  const g = fakeAt(47322)
  g.writeSettings({ hooks: { SessionStart: [{ hooks: [THEIRS_A] }] } })
  openIntegration(g.host).atStart()
  assert.equal(fs.existsSync(scriptOf(g.support)), false)
  // devCopy
  const d = fakeAt(47322)
  openIntegration(d.host).install()
  fs.rmSync(scriptOf(d.support))
  const text2 = d.readSettingsText()
  openIntegration({ ...d.host, devCopy: true, hookSecret: NEW }).atStart()
  assert.equal(fs.existsSync(scriptOf(d.support)), false)
  assert.equal(d.readSettingsText(), text2)
})

test('syncInterrupt() works on an install of either kind', () => {
  for (const kind of ['http', 'command'] as const) {
    const f = fakeAt(47322, { interruptIs: true })
    if (kind === 'http') f.writeSettings({ hooks: olderInstall(f.host.loopbackHookPrefix + SECRET) })
    else openIntegration({ ...f.host, interruptKnown: () => null }).install()
    assert.equal(openIntegration(f.host).syncInterrupt(), true, kind)
    assert.deepEqual(hooksOf(f).Interrupt, [{ hooks: [{ type: 'http', url: f.host.loopbackHookPrefix + SECRET, timeout: 10 }] }])
  }
})

test('healStaleSecret() leaves our command entry alone', () => {
  const f = fakeAt(47322)
  const i = openIntegration(f.host)
  i.install()
  const before = JSON.stringify(hooksOf(f).SessionStart)
  assert.equal(i.healStaleSecret(), false)
  assert.equal(JSON.stringify(hooksOf(f).SessionStart), before)
})

// ============================================================ the command, run as Claude Code runs it

test('the command: the body arrives unchanged at the right path; a right answer is printed as it is', async () => {
  const srv = await serve(answer(200, RIGHT))
  const { f, command } = installedAt(srv.port)
  assert.equal(command.includes(SECRET), false)
  const body = '@{"session_id":"s-1","q":"say \\"hi\\"","t":"line one\\nline two","e":"é"}\n\nsecond line \'x\' $HOME `id`\n'
  const r = await runHook(command, body, envFor(f))
  assert.equal(r.stderr, '')
  assert.equal(r.code, 0)
  assert.equal(r.stdout.toString('utf8'), RIGHT)
  assert.equal(srv.got.length, 1)
  const g = srv.got[0]!
  assert.equal(g.method, 'POST')
  assert.equal(g.path, '/hooks/' + SECRET)
  assert.equal(g.headers['content-type'], 'application/json')
  assert.ok(g.body.equals(Buffer.from(body, 'utf8')))
})

test('the command prints nothing for any other answer, exits 0, nothing on stderr', async () => {
  const cases: [string, Respond][] = [
    ['{}', answer(200, '{}')],
    ['404 with a body', answer(404, RIGHT)],
    ['500', answer(500, RIGHT)],
    ['302', answer(302, RIGHT)],
    ['another event', answer(200, '{"hookSpecificOutput":{"hookEventName":"UserPromptSubmit","additionalContext":"x"}}')],
    ['two lines', answer(200, RIGHT + '\n' + RIGHT)],
    ['a trailing newline', answer(200, RIGHT + '\n')],
    ['cut off before the declared length', answer(200, RIGHT, { length: Buffer.byteLength(RIGHT) + 50 })],
    ['HTML', answer(200, '<html><body>{"hookSpecificOutput":{"hookEventName":"SessionStart","additionalContext":"x"}}</body></html>', { type: 'text/html' })],
    ['empty', answer(200, '')],
    ['the beginning only', answer(200, '{"hookSpecificOutput":{"hookEventName":"SessionStart","additionalContext":"')],
  ]
  for (const [what, respond] of cases) {
    const srv = await serve(respond)
    const { f, command } = installedAt(srv.port)
    const r = await runHook(command, '{"session_id":"s"}', envFor(f))
    assertSilent(r, what)
    assert.equal(srv.got.length, 1, what)
  }
})

test('a server that never answers, answers after 3 s, trickles bytes, or isn\'t there: nothing, exit 0, within two seconds', async () => {
  const timers: NodeJS.Timeout[] = []
  const cases: [string, number][] = [
    ['never answers', (await serve(() => {})).port],
    ['after three seconds', (await serve((sock, g) => { timers.push(setTimeout(() => answer(200, RIGHT)(sock, g), 3000)) })).port],
    ['a byte now and then', (await serve((sock) => {
      sock.write(`HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${Buffer.byteLength(RIGHT)}\r\n\r\n`)
      let i = 0
      const t = setInterval(() => { if (sock.destroyed || i >= RIGHT.length) clearInterval(t); else sock.write(RIGHT[i++]!) }, 150)
      timers.push(t)
    })).port],
    ['no server', await deadPort()],
  ]
  try {
    const runs = cases.map(async ([what, port]) => {
      const { f, command } = installedAt(port)
      const r = await runHook(command, '{"session_id":"s"}', envFor(f))
      assertSilent(r, what)
      assert.ok(r.ms < 2000, `${what}: ${r.ms} ms`)
    })
    await Promise.all(runs)
  } finally {
    for (const t of timers) { clearTimeout(t); clearInterval(t) }
  }
})

test('proxies in the environment and a .curlrc in HOME change nothing', async () => {
  const srv = await serve(answer(200, RIGHT))
  const dead = await deadPort()
  const { f, command } = installedAt(srv.port)
  const proxy = `http://127.0.0.1:${dead}`
  fs.writeFileSync(path.join(f.home, '.curlrc'), `proxy = "${proxy}"\noutput = "/dev/null"\nheader = "Content-Type: text/plain"\nmax-time = 0.01\n`)
  const env = envFor(f, { http_proxy: proxy, https_proxy: proxy, HTTP_PROXY: proxy, HTTPS_PROXY: proxy, ALL_PROXY: proxy, all_proxy: proxy, CURL_HOME: f.home })
  const r = await runHook(command, '{"x":1}', env)
  assert.equal(r.stderr, '')
  assert.equal(r.code, 0)
  assert.equal(r.stdout.toString('utf8'), RIGHT)
  assert.equal(srv.got[0]!.headers['content-type'], 'application/json')
})

test('no curl on PATH: nothing printed, nothing on stderr, exit 0; with the script deleted: the same', async () => {
  const srv = await serve(answer(200, RIGHT))
  const { f, command } = installedAt(srv.port)
  const r = await runHook(command, '{"x":1}', { PATH: noCurlPath(), HOME: f.home })
  assertSilent(r, 'no curl')
  assert.equal(srv.got.length, 0)
  fs.rmSync(scriptOf(f.support))
  const r2 = await runHook(command, '{"x":1}', envFor(f))
  assertSilent(r2, 'script deleted')
  assert.equal(srv.got.length, 0)
})

function descendants(root: number): number[] {
  const parent = new Map<number, number>()
  for (const name of fs.readdirSync('/proc')) {
    if (!/^\d+$/.test(name)) continue
    try {
      const stat = fs.readFileSync(`/proc/${name}/stat`, 'utf8')
      const rest = stat.slice(stat.lastIndexOf(')') + 2).split(' ')
      parent.set(Number(name), Number(rest[1]))
    } catch {
      // gone already
    }
  }
  const out: number[] = []
  const want = new Set([root])
  let grew = true
  while (grew) {
    grew = false
    for (const [pid, ppid] of parent) {
      if (want.has(ppid) && !want.has(pid)) {
        want.add(pid)
        out.push(pid)
        grew = true
      }
    }
  }
  return out
}

test('while the server holds the request, no process\'s arguments contain the secret', { skip: !fs.existsSync('/proc/self/cmdline') }, async () => {
  let seen: string[] = []
  let child = 0
  const srv = await serve((sock, g) => {
    seen = descendants(process.pid).map((pid) => {
      try {
        return fs.readFileSync(`/proc/${pid}/cmdline`, 'utf8').split('\0').join(' ')
      } catch {
        return ''
      }
    })
    answer(200, RIGHT)(sock, g)
  })
  const { f, command } = installedAt(srv.port)
  const r = await runHook(command, '{"x":1}', envFor(f), (pid) => { child = pid })
  assert.ok(child > 0)
  assert.equal(r.stdout.toString('utf8'), RIGHT)
  assert.ok(seen.length >= 2, JSON.stringify(seen))
  assert.ok(seen.some((c) => /curl/.test(c)), JSON.stringify(seen))
  for (const c of seen) assert.equal(c.includes(SECRET), false, c)
})

test('a support folder with a space, a quote, a $ and a backtick in its path works', async () => {
  const srv = await serve(answer(200, RIGHT))
  const odd = path.join(tempDir('hn-odd-'), `my "sup$port" \`x\` 'q'`, 'hypernova')
  const { f, command } = installedAt(srv.port, { supportDir: odd })
  assert.ok(fs.existsSync(path.join(odd, 'bin', SCRIPT_NAME)))
  const r = await runHook(command, '{"x":1}', envFor(f))
  assert.equal(r.stderr, '')
  assert.equal(r.stdout.toString('utf8'), RIGHT)
  assert.equal(r.code, 0)
  // and it still counts as ours
  const i = openIntegration(f.host)
  assert.equal(i.addMissingHooks(), false)
  i.uninstall()
  assert.equal(fs.existsSync(path.join(odd, 'bin', SCRIPT_NAME)), false)
  assert.equal(JSON.stringify(f.readSettings()).includes(SCRIPT_NAME), false)
  // with the script gone, the command is silent too
  const r2 = await runHook(command, '{"x":1}', envFor(f))
  assertSilent(r2, 'odd path, deleted')
})
