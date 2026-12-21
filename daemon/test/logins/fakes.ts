// A throwaway world for the saved sign-ins' tests: a home with fake credential files of Claude Code and Codex, in the
// shapes docs/LOGINS notes (docs/PROTOCOL.md, "Accounts"). Every token here is a made-up word; nothing is a real sign-in,
// and no real folder is read or written: the places are passed to the module, never taken from the environment.
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { after } from 'node:test'
import { openLogins, type Engine, type LoginsHost, type Logins } from '../../src/logins/core.ts'

export type World = {
  root: string
  home: string
  claudeDir: string
  claudeConfig: string
  codexHome: string
  saved: string
  host: LoginsHost
  logins: Logins
  /** Re-opens the module over the same folders, with changes to the host. */
  reopen: (more?: Partial<LoginsHost>) => Logins
  lines: string[]
}

const PEOPLE = {
  one: { uuid: '11111111-1111-4111-8111-111111111111', email: 'one@example.invalid', org: 'One’s Organization' },
  two: { uuid: '22222222-2222-4222-8222-222222222222', email: 'two@example.invalid', org: 'Two’s Organization' },
  three: { uuid: '33333333-3333-4333-8333-333333333333', email: 'three@example.invalid', org: 'Three’s Organization' },
} as const
export type Person = keyof typeof PEOPLE

export function world(more: Partial<LoginsHost> = {}): World {
  const root = mkdtempSync(join(tmpdir(), 'hn-logins-'))
  after(() => rmSync(root, { recursive: true, force: true }))
  const home = join(root, 'home')
  const claudeDir = join(home, '.claude')
  const codexHome = join(home, '.codex')
  const saved = join(root, 'support', 'logins')
  mkdirSync(claudeDir, { recursive: true })
  mkdirSync(codexHome, { recursive: true })
  mkdirSync(join(root, 'support'), { recursive: true, mode: 0o700 })
  const lines: string[] = []
  const w = { root, home, claudeDir, claudeConfig: join(home, '.claude.json'), codexHome, saved, lines } as World
  const hostOf = (extra: Partial<LoginsHost>): LoginsHost => ({
    dir: saved,
    places: { claudeDir, claudeConfig: w.claudeConfig, codexHome },
    platform: 'linux',
    env: {},
    installed: () => true,
    running: () => 0,
    now: () => 1_800_000_000_000,
    log: (...p: unknown[]) => void lines.push(p.join(' ')),
    lockWaitMs: 40,
    ...more,
    ...extra,
  })
  w.host = hostOf({})
  w.logins = openLogins(w.host)
  w.reopen = (extra = {}) => {
    w.host = hostOf(extra)
    w.logins = openLogins(w.host)
    return w.logins
  }
  return w
}

/** Claude Code's `.credentials.json` as 2.1.353 reads it (checked in a throwaway home): the OAuth part, with made-up tokens. */
export const claudeCreds = (tag: string, expiresAt = 4102444800000): string =>
  JSON.stringify({ claudeAiOauth: { accessToken: `sk-ant-oat01-FAKE-${tag}-access`, refreshToken: `sk-ant-ort01-FAKE-${tag}-refresh`, expiresAt, scopes: ['user:inference', 'user:profile'], subscriptionType: 'pro' } })

/**
 * Signs Claude Code in as [who] in the throwaway home: its credentials file (mode [mode]) and the account part of its config
 * file, whose other keys stay as they were (Claude Code keeps its MCP servers and projects there).
 */
export function signInClaude(w: World, who: Person, tag: string = who, mode = 0o600): void {
  const p = PEOPLE[who]
  writeFileSync(join(w.claudeDir, '.credentials.json'), claudeCreds(tag))
  chmodSync(join(w.claudeDir, '.credentials.json'), mode)
  const was = existsSync(w.claudeConfig) ? JSON.parse(readFileSync(w.claudeConfig, 'utf8')) : { numStartups: 3, mcpServers: { notes: { command: 'notes-server' } }, projects: {} }
  was.oauthAccount = { accountUuid: p.uuid, emailAddress: p.email, organizationUuid: '99999999-9999-4999-8999-999999999999', displayName: who, organizationName: p.org }
  const had = existsSync(w.claudeConfig)
  writeFileSync(w.claudeConfig, JSON.stringify(was, null, 2) + '\n')
  if (!had) chmodSync(w.claudeConfig, 0o644)
}

/** A renewal as Claude Code does it: the credentials file is written again with new tokens, the account staying the same. */
export function renewClaude(w: World, tag: string): void {
  const file = join(w.claudeDir, '.credentials.json')
  const mode = statSync(file).mode & 0o777
  writeFileSync(file, claudeCreds(tag))
  chmodSync(file, mode)
}

export const claudeCredsNow = (w: World): string | null => (existsSync(join(w.claudeDir, '.credentials.json')) ? readFileSync(join(w.claudeDir, '.credentials.json'), 'utf8') : null)
export const claudeConfigNow = (w: World): any => JSON.parse(readFileSync(w.claudeConfig, 'utf8'))
export const modeOfFile = (path: string): number => statSync(path).mode & 0o777

const b64 = (o: object): string => Buffer.from(JSON.stringify(o)).toString('base64url')

/** Codex's `auth.json` for a ChatGPT sign-in, with an id token whose claims name [email], [user] and [account] (not signed: only read). */
export function codexAuth(tag: string, o: { email?: string; user?: string; account?: string } = {}): string {
  const claims = { email: o.email, 'https://api.openai.com/auth': { chatgpt_user_id: o.user, chatgpt_account_id: o.account }, sub: o.user }
  return JSON.stringify({
    OPENAI_API_KEY: null,
    tokens: { id_token: `${b64({ alg: 'none' })}.${b64(claims)}.sig`, access_token: `FAKE-${tag}-access`, refresh_token: `FAKE-${tag}-refresh`, account_id: o.account },
    last_refresh: '2026-12-20T00:00:00Z',
  }, null, 2)
}

export function signInCodex(w: World, who: Person, tag: string = who, mode = 0o600): void {
  const p = PEOPLE[who]
  const file = join(w.codexHome, 'auth.json')
  writeFileSync(file, codexAuth(tag, { email: p.email, user: `user-${who}`, account: `acct-${who}` }))
  chmodSync(file, mode)
}

export const codexAuthNow = (w: World): string | null => (existsSync(join(w.codexHome, 'auth.json')) ? readFileSync(join(w.codexHome, 'auth.json'), 'utf8') : null)

/** Every file under [dir], relative, sorted: for "nothing else was left behind". */
export function filesUnder(dir: string, base = dir): string[] {
  if (!existsSync(dir)) return []
  return readdirSync(dir, { withFileTypes: true }).flatMap((e) => (e.isDirectory() ? filesUnder(join(dir, e.name), base) : [join(dir, e.name).slice(base.length + 1)])).sort()
}

export const ENGINES: Engine[] = ['claude', 'codex']
export { PEOPLE }
