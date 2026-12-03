// Signing in from the phone with the real Claude Code (docs/PROTOCOL.md, "Signing in again"): the phone's
// route starts `claude auth login` in a holder of its own, and the daemon must read the sign-in page's
// address off its screen and find its code prompt. A throwaway home where Claude Code isn't signed in, no
// browser (every opener on PATH is /bin/true), and never a real code: the address is never opened, and the
// only code typed is a made-up one, to see the refusal. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { join } from 'node:path'
import { addPhone, CLAUDE_MISSING, locateClaude, phoneCalls, scratchDir, sleep, throwawayEnv, usePorts } from './helpers/e2e.ts'

const realClaude = locateClaude()
const scratch = scratchDir('hn-signin-')
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_E2E)/.test(k)) delete process.env[k]
for (const k of ['DISPLAY', 'WAYLAND_DISPLAY', 'SSH_CONNECTION']) delete process.env[k]
const claudeDir = join(scratch, 'claude')
const noBrowser = join(scratch, 'no-browser')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'no-browser']) mkdirSync(join(scratch, d), { recursive: true })
// Nothing may open the sign-in page: every program Claude Code could open it with does nothing.
for (const opener of ['xdg-open', 'sensible-browser', 'x-www-browser', 'www-browser', 'gnome-open', 'kde-open', 'wslview', 'open', 'gio']) {
  symlinkSync('/bin/true', join(noBrowser, opener))
}
throwawayEnv(scratch, {
  CLAUDE_CONFIG_DIR: claudeDir,
  PATH: `${noBrowser}:${process.env.PATH}`,
  BROWSER: join(noBrowser, 'xdg-open'),
  ...(realClaude ? { CLAUDE_BIN: realClaude } : {}),
})
const { api: API } = await usePorts()

const account = await import('../src/account.ts')
const { countNotAccepted } = await import('../src/account/signin-reading.ts')
const { storePhone: addDevice } = await import('../src/store.ts')
const { pushKeys: pressKeys, scanTtys: scanTerms, ttyScreen: termScreen } = await import('../src/terms.ts')
const { TERMS } = await import('../src/term-link.ts')
const { openListeners: startServers } = await import('../src/http.ts')
const TOKEN = 'test-device-token-signin-e2e-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })

const call = phoneCalls(API, TOKEN)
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
const skip = realClaude ? false : CLAUDE_MISSING
before(() => {
  if (skip) return
  closeServers = startServers()
  timers.push(setInterval(scanTerms, 500))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  account.cancelSignin()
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
    account.cancelSignin()
    const r0 = await call('POST', '/api/identity/verify')
    assert.equal(r0.json.identity.condition, 'signed_out', 'the throwaway home is signed out')
    const earlier = new Set(signInTerms().map((t) => t.id))
    const r = await call('POST', '/api/identity/signin', { signinWay: method === 'subscription' ? 'plan_signin' : 'console' })
    assert.equal(r.status, 200, JSON.stringify(r.json))
    const states: string[] = []
    const t0 = Date.now()
    let id: string | null = null
    let screen: { text: string; cols: number } | null = null
    while (Date.now() - t0 < 20_000) {
      await sleep(400)
      const a = account.getIdentity()
      states.push(`${Date.now() - t0}ms ${a.signinFlow?.condition ?? 'none'} ${a.signinFlow?.trouble ?? ''}`)
      id ??= signInTerms().find((t) => !earlier.has(t.id))?.id ?? null
      if (id) screen = (await termScreen(id)) ?? screen
      if (a.signinFlow?.condition !== 'launching') break
    }
    const a = account.getIdentity()
    assert.equal(a.signinFlow?.condition, 'code_awaited', `${states.join('\n')}\n${screen?.text ?? 'no screen'}`)
    assert.ok(id && screen)
    if (dump) {
      mkdirSync(dump, { recursive: true })
      writeFileSync(join(dump, `auth-login-${method}.txt`), screen.text)
    }
    // The whole address on the page each method has (the real command's, 500 columns wide). Up to 2.1.329 both carry
    // their state; the subscription's is a short link with none from 2.1.330 (`authorize?<id>`), the console's from
    // 2.1.331. Then the daemon's early "a code from another sign-in" check has nothing to compare with: Claude Code
    // itself turns such a code away.
    const page = method === 'console' ? /^https:\/\/platform\.claude\.com\/oauth\/authorize\?/ : /^https:\/\/claude\.(?:com|ai)\/[\w/]*oauth\/authorize\?/
    assert.match(a.signinFlow!.link!, page)
    const shortLink = !/[?&]state=/.test(a.signinFlow!.link!)
    if (shortLink) {
      assert.match(a.signinFlow!.link!, new RegExp(page.source + /[\w-]{16,}$/.source), 'the short link, whole')
      assert.equal(account.signInState(a.signinFlow!.link), null)
    } else {
      assert.ok(account.signInState(a.signinFlow!.link), 'the address carries its state')
    }
    assert.equal(account.readSignIn(screen.text, screen.cols)?.url, a.signinFlow!.link)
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
    assert.deepEqual([account.getIdentity().signinFlow?.condition, account.getIdentity().signinFlow?.link], ['code_awaited', a.signinFlow!.link])
    account.cancelSignin()
    await sleep(500)
  })
}
