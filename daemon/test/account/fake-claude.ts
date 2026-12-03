// Writes the fake `claude` into a temp folder. It stands in for the real program's public interface:
// `--version`, `auth status --json`, `auth login --claudeai|--console`. It never uses the network or a real home.
import { chmodSync, existsSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { freshDir } from './sandbox.ts'

const SCRIPT = String.raw`
'use strict'
const fs = require('fs')
const path = require('path')
const crypto = require('crypto')
const dir = process.env.FAKE_CLAUDE_STATE
if (!dir || !fs.existsSync(dir)) { process.stderr.write('fake claude: no state folder\n'); process.exit(2) }
const home = process.env.HOME || ''
const args = process.argv.slice(2)
fs.appendFileSync(path.join(dir, 'calls.log'), JSON.stringify({ args, home, config: process.env.CLAUDE_CONFIG_DIR || null }) + '\n')
const num = (name, d) => { const v = Number(process.env[name]); return Number.isFinite(v) && v >= 0 ? v : d }

if (args[0] === '--version') {
  process.stdout.write((process.env.FAKE_CLAUDE_V326 ? '2.1.326' : '9.9.9') + ' (Fake Claude Code)\n')
  process.exit(0)
}

if (args[0] === 'auth' && args[1] === 'status') {
  const done = () => {
    if (process.env.FAKE_CLAUDE_STATUS_GARBLED) { process.stdout.write('not json at all\n'); process.exit(0) }
    if (fs.existsSync(path.join(dir, 'signed-in'))) {
      const plan = process.env.FAKE_CLAUDE_NO_PLAN ? {} : { subscriptionType: 'max' }
      // 2.1.318 on: loginExpiresAt. FAKE_CLAUDE_LOGIN_EXPIRES: an ISO date, 'null', or 'absent' (an older version).
      const ex = process.env.FAKE_CLAUDE_LOGIN_EXPIRES
      const expiry = ex === 'absent' ? {} : ex === 'null' ? { loginExpiresAt: null }
        : { loginExpiresAt: ex || new Date(Date.now() + 30 * 86400000).toISOString() }
      process.stdout.write(JSON.stringify({ loggedIn: true,
        authMethod: process.env.FAKE_CLAUDE_AUTH_METHOD || 'claude.ai',
        apiProvider: process.env.FAKE_CLAUDE_API_PROVIDER || 'firstParty',
        ...expiry,
        email: 'secret.person@example.com', orgId: 'org-0000-secret', orgName: 'Secret Org Name', ...plan }) + '\n')
      process.exit(0)
    }
    process.stdout.write(JSON.stringify({ loggedIn: false, authMethod: 'none', apiProvider: 'firstParty', loginExpiresAt: null }) + '\n')
    process.exit(1)
  }
  const d = num('FAKE_CLAUDE_STATUS_DELAY_MS', 0)
  if (d > 0) setTimeout(done, d); else done()
  return
}

if (args[0] === 'auth' && args[1] === 'login') {
  const flag = args.includes('--console') ? '--console' : args.includes('--claudeai') ? '--claudeai' : 'none'
  const countFile = path.join(dir, 'logins')
  const n = (fs.existsSync(countFile) ? Number(fs.readFileSync(countFile, 'utf8')) || 0 : 0) + 1
  fs.appendFileSync(path.join(dir, 'flags.log'), flag + '\n')
  const base = flag === '--console' ? 'https://platform.claude.com/oauth/authorize' : 'https://claude.ai/oauth/authorize'
  let state = ''
  let url = ''
  const newAddress = () => {
    state = 'st' + n + 'x' + crypto.randomBytes(16).toString('hex')
    url = base + '?code=true&client_id=00000000-fake-fake-fake-000000000000&response_type=code' +
      '&redirect_uri=https%3A%2F%2Fconsole.anthropic.com%2Foauth%2Fcode%2Fcallback&scope=org%3Acreate_api_key+user%3Aprofile+user%3Ainference' +
      '&code_challenge=' + crypto.randomBytes(32).toString('base64url') + '&code_challenge_method=S256&state=' + state
    fs.writeFileSync(path.join(dir, 'login-' + n + '.json'), JSON.stringify({ n, state, url, flag, pid: process.pid }))
  }
  newAddress()
  fs.writeFileSync(countFile + '.tmp', String(n))
  fs.renameSync(countFile + '.tmp', countFile)

  const out = (s) => process.stdout.write(s)
  out('Opening the sign-in page in your browser…\n')
  if (process.env.FAKE_CLAUDE_DECOY) out('Read our terms at https://example.com/terms before you sign in.\n')
  const prompt = () => out('Paste code here if prompted > ')
  const showAddress = () => {
    let visit = "If the browser didn't open, visit: " + url
    if (process.env.FAKE_CLAUDE_TRAILING) visit += ' (opens in your browser)'
    const wrap = num('FAKE_CLAUDE_WRAP', 0)
    if (wrap > 0) {
      const parts = []
      for (let i = 0; i < visit.length; i += wrap) parts.push(visit.slice(i, i + wrap))
      out(parts.join('\n') + '\n')
    } else out(visit + '\n')
    if (!process.env.FAKE_CLAUDE_NO_PROMPT) prompt()
  }
  const urlDelay = num('FAKE_CLAUDE_URL_DELAY_MS', 0)
  if (urlDelay > 0) setTimeout(showAddress, urlDelay); else showAddress()
  // A new sign-in in the same run: the screen is cleared and a new address shown.
  const again = num('FAKE_CLAUDE_NEW_ADDRESS_MS', 0)
  if (again > 0) setTimeout(() => { newAddress(); out('\x1b[2J\x1b[H'); out('Opening the sign-in page in your browser…\n'); showAddress() }, again)

  const v326 = !!process.env.FAKE_CLAUDE_V326 // behave as version 2.1.326 at the prompt
  const delay = num('FAKE_CLAUDE_DELAY_MS', 1500)
  let busy = false
  let buf = ''
  process.stdin.setEncoding('utf8')
  process.stdin.on('data', (chunk) => {
    buf += chunk
    let i
    while ((i = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, i).replace(/\r$/, '').trim()
      buf = buf.slice(i + 1)
      if (busy) continue
      if (v326) {
        // 2.1.326: the prompt echoes (the host's echoing terminal shows the line); a line turned away gets one
        // sentence on the next line and the prompt again, empty, on the line after it.
        const hash = line.indexOf('#')
        let why = null
        if (line === '') why = ''
        else if (hash <= 0 || hash === line.length - 1) why = "That doesn't look like the full code. Copy all of it, including the # in the middle."
        else if (line.includes('https://')) why = "That's a web address, not the code. If it's a sign-in link, open it in your browser. If the last page shows a code, paste it here."
        if (why !== null) {
          if (why) out(why + '\n')
          prompt()
          continue
        }
        out('Signing in…\n')
      } else if (!line.includes('#') || line.startsWith('Bad')) {
        out('Invalid code. Please make sure the full code was copied.\n')
        // The real program, its terminal's echo off, doesn't show the prompt again: it waits on.
        if (!process.env.FAKE_CLAUDE_NO_REPROMPT) prompt()
        continue
      }
      busy = true
      if (process.env.FAKE_CLAUDE_PROGRESS) out('Exchanging the code for a token, please wait\n')
      setTimeout(() => {
        const after = line.slice(line.indexOf('#') + 1)
        if (line.startsWith('Wrong') || after !== state) {
          process.stderr.write(v326
            ? "Couldn't log in: That code wasn't accepted. It may be incomplete, expired, already used, or from an earlier sign-in attempt. Sign in again to get a new code.\n"
            : 'Login failed: Authentication failed: Invalid authorization code\n')
          process.exit(1)
        }
        if (line.startsWith('Held')) {
          process.stderr.write("Your account is on hold and can't sign in to Claude Code. View details or appeal: https://claude.ai/settings/account\n")
          process.exit(1)
        }
        fs.writeFileSync(path.join(dir, 'signed-in'), 'yes')
        out('Login successful.\n')
        process.exit(0)
      }, delay)
    }
  })
  process.stdin.on('end', () => { if (!busy) process.exit(1) })
  return
}

process.stderr.write('fake claude: unknown command\n')
process.exit(2)
`

export type Double = {
  path: string
  stateDir: string
  env: Record<string, string>
  calls(): { args: string[]; home: string; config: string | null }[]
  statusCalls(): number
  flags(): string[]
  login(n: number): { n: number; state: string; url: string; flag: string; pid: number }
  logins(): number
  signedIn(): boolean
  signIn(): void
  signOut(): void
}

/** The fake program, in a folder of its own; `env` carries its state folder and a throwaway home. */
export function makeFake(extraEnv: Record<string, string> = {}): Double {
  const bin = freshDir('bin')
  const stateDir = freshDir('fake-state')
  const home = freshDir('fake-home')
  const path = join(bin, 'claude')
  // Wrapped as a function body so `return` works at top level.
  writeFileSync(path, `#!${process.execPath}\n;(function () {${SCRIPT}\n})()\n`)
  chmodSync(path, 0o755)
  const env: Record<string, string> = {
    HOME: home,
    CLAUDE_CONFIG_DIR: join(home, '.claude-config'),
    FAKE_CLAUDE_STATE: stateDir,
    FAKE_CLAUDE_DELAY_MS: '60',
    ...extraEnv,
  }
  const read = (f: string) => (existsSync(join(stateDir, f)) ? readFileSync(join(stateDir, f), 'utf8') : '')
  const calls = () => read('calls.log').split('\n').filter(Boolean).map((l) => JSON.parse(l))
  return {
    path,
    stateDir,
    env,
    calls,
    statusCalls: () => calls().filter((c) => c.args[0] === 'auth' && c.args[1] === 'status').length,
    flags: () => read('flags.log').split('\n').filter(Boolean),
    login: (n) => JSON.parse(read(`login-${n}.json`)),
    logins: () => Number(read('logins')) || 0,
    signedIn: () => existsSync(join(stateDir, 'signed-in')),
    signIn: () => writeFileSync(join(stateDir, 'signed-in'), 'yes'),
    signOut: () => rmSync(join(stateDir, 'signed-in'), { force: true }),
  }
}
