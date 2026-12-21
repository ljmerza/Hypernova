// Where each engine keeps its live sign-in, how to tell whose it is, and how to put another in its place (docs/PROTOCOL.md,
// "Saved accounts", which says what was checked and what wasn't). A sign-in is a [Payload]: named pieces of text, kept as they are.
//
// Claude Code on Linux: the credentials file `<config dir>/.credentials.json` (checked, 2.1.353: it reads that file, in a home with
// no keychain) and, for whose they are, the `oauthAccount` key of its config file (checked: `claude auth status` reads the email and
// organization from there). Codex: `auth.json` in its home (NOT checked: no Codex here; from its documentation and memory).
// Everything this can't tell for sure it refuses (`unavailable`) or leaves unsaid (a key that is null), so a wrong guess costs a
// refusal and never a sign-in.
import { createHash } from 'node:crypto'
import { existsSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { Unreadable, dropFile, modeOf, readText, writeKeeping } from './files.ts'

export type Engine = 'claude' | 'codex'
export type Payload = Record<string, string>

/** Where things are, taken from the daemon's own environment by the caller (and from a throwaway home by a test). */
export type Places = { claudeDir: string; claudeConfig: string; codexHome: string }

/** The live sign-in: [key] says whose it is (null: the files don't say), [email] what's shown, [payload] what's kept. */
export type Live = { key: string | null; email: string | null; payload: Payload }

export type Adapter = {
  engine: Engine
  /** Why nothing here can be done for this engine on this server, or null. */
  unavailable(): string | null
  /** The live sign-in; null: signed out. Throws Unreadable when the files are there and can't be understood. */
  read(): Live | null
  /** Puts [payload] in the live place, all or nothing: what was live stays when anything fails. */
  write(payload: Payload): void
  /** Whether a renewal is under way (Claude Code's own lock is held), within the last [ms] before [now]. */
  renewing(now: number, ms: number): boolean
}

export type Context = { places: Places; platform: string; env: NodeJS.ProcessEnv }

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)
const text = (v: unknown): string | null => (typeof v === 'string' && v.trim() !== '' ? v : null)

// ─── Claude Code ─────────────────────────────────────────────────────────────────────────────────────────────

const CLAUDE_KEYCHAIN = 'On a Mac, Claude Code keeps its sign-in in the keychain, which Hypernova doesn’t swap (it isn’t checked on a real Mac). To change account there, sign in again with /login.'
const CLAUDE_OTHER_FORM = 'This Claude Code keeps its sign-in in a form Hypernova doesn’t read (a sealed or overflow file next to its credentials file), so it won’t swap it.'
const CLAUDE_TOKEN = 'Claude Code here signs in with a token from the server’s environment (CLAUDE_CODE_OAUTH_TOKEN), which a saved sign-in doesn’t replace.'
/** Claude Code's lock files in its config folder, held while it renews a sign-in (from the binary's strings; not seen held). */
const CLAUDE_LOCKS = ['.oauth_refresh.lock', '.storage-write.lock']

function claudeAccount(c: Context): { key: string; email: string | null; account: Record<string, unknown> } | null {
  const raw = readText(c.places.claudeConfig)
  if (raw === null) return null
  let v: unknown
  try {
    v = JSON.parse(raw)
  } catch {
    return null
  }
  const a = isObj(v) ? v.oauthAccount : null
  if (!isObj(a)) return null
  const id = text(a.accountUuid)
  if (id === null) return null
  return { key: `uuid:${id}`, email: text(a.emailAddress), account: a }
}

export function claudeAdapter(c: Context): Adapter {
  const creds = join(c.places.claudeDir, '.credentials.json')
  return {
    engine: 'claude',
    unavailable: () => {
      if (c.platform === 'darwin') return CLAUDE_KEYCHAIN
      if (text(c.env.CLAUDE_CODE_OAUTH_TOKEN) !== null) return CLAUDE_TOKEN
      if (existsSync(`${creds}.sealed`) || existsSync(`${creds}.overflow`)) return CLAUDE_OTHER_FORM
      return null
    },
    read: () => {
      const raw = readText(creds)
      if (raw === null) return null
      let v: unknown
      try {
        v = JSON.parse(raw)
      } catch {
        throw new Unreadable('The credentials file isn’t JSON')
      }
      const o = isObj(v) ? v.claudeAiOauth : null
      if (!isObj(o) || (text(o.accessToken) === null && text(o.refreshToken) === null)) return null
      let who: ReturnType<typeof claudeAccount> = null
      try {
        who = claudeAccount(c)
      } catch {
        who = null
      }
      return { key: who?.key ?? null, email: who?.email ?? null, payload: { credentials: raw, account: who ? JSON.stringify(who.account) : '' } }
    },
    write: (payload) => {
      const credentials = payload.credentials
      if (typeof credentials !== 'string' || credentials === '') throw new Error('nothing to write')
      const account = payload.account ? (JSON.parse(payload.account) as unknown) : null
      if (!isObj(account)) throw new Error('no account to write')
      // Everything that can be checked is, before a byte is written.
      const before = readText(creds)
      const configBefore = readText(c.places.claudeConfig)
      if (configBefore !== null && !isObj(JSON.parse(configBefore))) throw new Unreadable('The config file isn’t an object')
      writeKeeping(creds, credentials)
      try {
        // Only the account key of Claude Code's config file changes, by a read and a whole rewrite. Claude Code writes that file
        // often: when what's read back isn't what was written, a write of its own came between, and the change is made again.
        const wanted = JSON.stringify(account)
        for (let tries = 0; ; tries++) {
          if (tries >= 3) throw new Error('The config file keeps changing')
          const now = readText(c.places.claudeConfig)
          const config: unknown = now === null ? {} : JSON.parse(now)
          if (!isObj(config)) throw new Unreadable('The config file isn’t an object')
          config.oauthAccount = account
          writeKeeping(c.places.claudeConfig, JSON.stringify(config, null, 2) + (now === null || now.endsWith('\n') ? '\n' : ''), 0o600)
          const back: unknown = JSON.parse(readText(c.places.claudeConfig) ?? '{}')
          if (isObj(back) && JSON.stringify(back.oauthAccount) === wanted) return
        }
      } catch (e) {
        // The credentials go back as they were, so the live sign-in is whole: the old tokens with the old account.
        try {
          if (before === null) dropFile(creds)
          else writeKeeping(creds, before)
        } catch {
          // The files stay as the failure left them; the caller reports it.
        }
        throw e
      }
    },
    renewing: (now, ms) =>
      CLAUDE_LOCKS.some((name) => {
        try {
          return now - statSync(join(c.places.claudeDir, name)).mtimeMs < ms
        } catch {
          return false
        }
      }),
  }
}

// ─── Codex ───────────────────────────────────────────────────────────────────────────────────────────────────

const CODEX_KEYRING = 'Codex here keeps its sign-in in the system’s keyring (its cli_auth_credentials_store setting), not in a file, so Hypernova doesn’t swap it.'

/** The top-level `cli_auth_credentials_store` of Codex's config: what's before the first table only. */
function codexStore(raw: string | null): string | null {
  if (raw === null) return null
  for (const line of raw.split('\n')) {
    const t = line.trim()
    if (t.startsWith('[')) return null
    const m = /^cli_auth_credentials_store\s*=\s*["']([^"']*)["']/.exec(t)
    if (m) return m[1]!
  }
  return null
}

function claimsOf(jwt: unknown): Record<string, unknown> | null {
  if (typeof jwt !== 'string') return null
  const part = jwt.split('.')[1]
  if (!part) return null
  try {
    const v: unknown = JSON.parse(Buffer.from(part, 'base64url').toString('utf8'))
    return isObj(v) ? v : null
  } catch {
    return null
  }
}

export function codexAdapter(c: Context): Adapter {
  const file = join(c.places.codexHome, 'auth.json')
  return {
    engine: 'codex',
    unavailable: () => {
      let store: string | null = null
      try {
        store = codexStore(readText(join(c.places.codexHome, 'config.toml')))
      } catch {
        return null
      }
      return store === 'keyring' || store === 'auto' ? CODEX_KEYRING : null
    },
    read: () => {
      const raw = readText(file)
      if (raw === null) return null
      let v: unknown
      try {
        v = JSON.parse(raw)
      } catch {
        throw new Unreadable('auth.json isn’t JSON')
      }
      if (!isObj(v)) throw new Unreadable('auth.json isn’t an object')
      const tokens = isObj(v.tokens) ? v.tokens : null
      const apiKey = text(v.OPENAI_API_KEY)
      if (tokens === null || (text(tokens.access_token) === null && text(tokens.refresh_token) === null && text(tokens.id_token) === null)) {
        if (apiKey === null) return null
        return { key: `apikey:${createHash('sha256').update(apiKey).digest('hex').slice(0, 24)}`, email: null, payload: { auth: raw } }
      }
      const claims = claimsOf(tokens.id_token)
      const auth = claims && isObj(claims['https://api.openai.com/auth']) ? claims['https://api.openai.com/auth'] as Record<string, unknown> : {}
      const account = text(tokens.account_id) ?? text(auth.chatgpt_account_id)
      const user = text(auth.chatgpt_user_id) ?? text(claims?.sub)
      const email = text(claims?.email)
      const who = user ?? email
      const key = account !== null || who !== null ? `acct:${account ?? ''}/user:${who ?? ''}` : null
      return { key, email, payload: { auth: raw } }
    },
    write: (payload) => {
      const auth = payload.auth
      if (typeof auth !== 'string' || auth === '') throw new Error('nothing to write')
      writeKeeping(file, auth)
    },
    renewing: () => false,
  }
}

export function adapterFor(engine: Engine, c: Context): Adapter {
  return engine === 'claude' ? claudeAdapter(c) : codexAdapter(c)
}

export { modeOf }
