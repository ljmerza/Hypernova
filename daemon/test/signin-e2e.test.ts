// Signing in from the phone with the real Claude Code (docs/PROTOCOL.md, "Signing in again"): the phone's
// route starts `claude auth login` in a holder of its own, and the daemon must read the sign-in page's
// address off its screen and find its code prompt. A throwaway home where Claude Code isn't signed in, no
// browser (every opener on PATH is /bin/true), and never a real code: the address is never opened, and the
// only code typed is a made-up one, to see the refusal. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-signin-')))
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_E2E)/.test(k)) delete process.env[k]
for (const k of ['DISPLAY', 'WAYLAND_DISPLAY', 'SSH_CONNECTION']) delete process.env[k]
const claudeDir = join(scratch, 'claude')
const noBrowser = join(scratch, 'no-browser')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'no-browser']) mkdirSync(join(scratch, d), { recursive: true })
// Nothing may open the sign-in page: every program Claude Code could open it with does nothing.
for (const opener of ['xdg-open', 'sensible-browser', 'x-www-browser', 'www-browser', 'gnome-open', 'kde-open', 'wslview', 'open', 'gio']) {
  symlinkSync('/bin/true', join(noBrowser, opener))
}
Object.assign(process.env, {
  HYPERNOVA_SUPPORT: join(scratch, 'support'),
  HYPERNOVA_LOGS: join(scratch, 'logs'),
  CLAUDE_CONFIG_DIR: claudeDir,
  HOME: join(scratch, 'home'),
  ZDOTDIR: join(scratch, 'zdot'),
  TMPDIR: join(scratch, 'tmp'),
  PATH: `${noBrowser}:${process.env.PATH}`,
  BROWSER: join(noBrowser, 'xdg-open'),
  DISABLE_AUTOUPDATER: '1',
  CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
  ...(realClaude ? { CLAUDE_BIN: realClaude } : {}),
})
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

const account = await import('../src/account.ts')
const { countNotAccepted } = await import('../src/account/signin-reading.ts')
const { addDevice } = await import('../src/store.ts')
const { pressKeys, scanTerms, termScreen } = await import('../src/terms.ts')
const { TERMS } = await import('../src/term-link.ts')
const { startServers } = await import('../src/http.ts')
const TOKEN = 'test-device-token-signin-e2e-0123456789'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms))
function call(method: string, path: string, body?: object): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const req = request({ host: '127.0.0.1', port: API, method, path, headers: { host: `127.0.0.1:${API}`, authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' } }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, json: data ? JSON.parse(data) : null }))
    })
    req.on('error', reject)
    req.end(body ? JSON.stringify(body) : undefined)
  })
}
/** The sign-in holders this test started, by their files: id and pid. */
function signInTerms(): { id: string; pid: number }[] {
  const dir = TERMS
  return (existsSync(dir) ? readdirSync(dir) : [])
    .filter((f) => f.endsWith('.json'))
    .map((f) => JSON.parse(readFileSync(join(dir, f), 'utf8')))
    .filter((m) => m?.args?.[0] === 'auth' && m?.args?.[1] === 'login')
    .map((m) => ({ id: m.id, pid: m.pid }))
}
/** HN_SIGNIN_DUMP=<folder> records the screens, to refresh test/fixtures/login-screens/auth-login-*.txt. */
const dump = process.env.HN_SIGNIN_DUMP

let closeServers: (() => Promise<void>) | null = null
const timers: NodeJS.Timeout[] = []
const skip = realClaude ? false : 'Claude Code isn’t installed here'
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(scanTerms, 500))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  account.cancelLogin()
  await sleep(300)
  // Only what this test started: its sign-in holders, by the pids their own files name.
  for (const t of signInTerms()) {
    try {
      process.kill(t.pid, 'SIGKILL')
    } catch {}
  }
  await closeServers?.()
  rmSync(scratch, { recursive: true, force: true })
})

for (const method of ['subscription', 'console'] as const) {
  test(`${method}: the phone's sign-in reaches the address and the code prompt`, { skip, timeout: 90_000 }, async () => {
    // A case that failed before its own cancel leaves its sign-in running; the next one starts its own.
    account.cancelLogin()
    const r0 = await call('POST', '/v1/account/check')
    assert.equal(r0.json.account.state, 'logged_out', 'the throwaway home is signed out')
    const earlier = new Set(signInTerms().map((t) => t.id))
    const r = await call('POST', '/v1/account/login', { method })
    assert.equal(r.status, 200, JSON.stringify(r.json))
    const states: string[] = []
    const t0 = Date.now()
    let id: string | null = null
    let screen: { text: string; cols: number } | null = null
    while (Date.now() - t0 < 20_000) {
      await sleep(400)
      const a = account.getAccount()
      states.push(`${Date.now() - t0}ms ${a.login?.state ?? 'none'} ${a.login?.error ?? ''}`)
      id ??= signInTerms().find((t) => !earlier.has(t.id))?.id ?? null
      if (id) screen = (await termScreen(id)) ?? screen
      if (a.login?.state !== 'starting') break
    }
    const a = account.getAccount()
    assert.equal(a.login?.state, 'waiting_code', `${states.join('\n')}\n${screen?.text ?? 'no screen'}`)
    assert.ok(id && screen)
    if (dump) {
      mkdirSync(dump, { recursive: true })
      writeFileSync(join(dump, `auth-login-${method}.txt`), screen.text)
    }
    // The whole address, with its state, on the page each method has (the real command's, 500 columns wide).
    assert.match(a.login!.url!, method === 'console' ? /^https:\/\/platform\.claude\.com\/oauth\/authorize\?/ : /^https:\/\/claude\.(?:com|ai)\/[\w/]*oauth\/authorize\?/)
    assert.ok(account.signInState(a.login!.url), 'the address carries its state')
    assert.equal(account.readSignIn(screen.text, screen.cols)?.url, a.login!.url)
    assert.match(screen.text, /Paste code here if prompted > *$/m)

    // A line with no "#" is turned away by Claude Code itself (no request leaves the machine). Typed straight
    // into the holder, not through the route, which would refuse it first. Up to 2.1.325 Claude Code doesn't
    // echo at its prompt (it puts the terminal in raw mode) and what it answers lands on the prompt's own line;
    // 2.1.326 echoes, answers on the next line and writes its prompt again, empty.
    const typed = 'NoHashHereSoNotACode'
    assert.ok(pressKeys(id, typed + '\r'))
    const turnedAway = /Invalid code|That doesn't look like the full code/
    for (const t1 = Date.now(); !turnedAway.test(screen.text) && Date.now() - t1 < 10_000; ) {
      await sleep(250)
      screen = (await termScreen(id)) ?? screen
    }
    if (dump) writeFileSync(join(dump, `auth-login-${method}-invalid.txt`), screen.text)
    const prompts = screen.text.split('\n').filter((l) => l.includes('Paste code here'))
    if (screen.text.includes(typed)) {
      assert.deepEqual(prompts, [`Paste code here if prompted > ${typed}`, 'Paste code here if prompted > '])
      const below = screen.text.split('\n')[screen.text.split('\n').indexOf(prompts[0]) + 1]
      assert.equal(below, "That doesn't look like the full code. Copy all of it, including the # in the middle.")
    } else {
      assert.deepEqual(prompts, ['Paste code here if prompted > Invalid code. Please make sure the full code was copied.'])
    }
    // The daemon reads either as the prompt turning a line away and waiting for another, with no answer.
    assert.equal(countNotAccepted(screen.text), 1)
    assert.equal(account.afterCode(screen.text), null)
    assert.deepEqual([account.getAccount().login?.state, account.getAccount().login?.url], ['waiting_code', a.login!.url])
    account.cancelLogin()
    await sleep(500)
  })
}
