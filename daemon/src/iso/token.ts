// The isolated sessions' sign-in: a token from `claude setup-token`, kept 0600 in the server's folder and handed to
// `docker exec` by its variable's name only. It's stored by `hypernova isolated token`, read from stdin, never echoed,
// or by `hypernova isolated token --setup`, read off `claude setup-token`'s screen (token-setup.ts).
import { readFileSync } from 'node:fs'
import { storeJson } from '../util.ts'
import { TOKEN_FILE } from './paths.ts'

export type Token = { name: string; value: string }
const NAMES = new Set(['CLAUDE_CODE_OAUTH_TOKEN', 'ANTHROPIC_AUTH_TOKEN', 'ANTHROPIC_API_KEY'])

export function readToken(file: string = TOKEN_FILE): Token | null {
  try {
    const t = JSON.parse(readFileSync(file, 'utf8'))
    return t && NAMES.has(t.name) && typeof t.value === 'string' && t.value !== '' ? { name: t.name, value: t.value } : null
  } catch {
    return null
  }
}

/** Stores [value] under [name] (Claude Code's OAuth token variable unless told otherwise). */
export function storeToken(value: string, name = 'CLAUDE_CODE_OAUTH_TOKEN'): void {
  const v = value.trim()
  if (!NAMES.has(name)) throw new Error('not a sign-in variable')
  if (v === '' || v.length > 4096 || /[\s\u0000-\u001f]/.test(v)) throw new Error('that doesn’t look like a token')
  storeJson(TOKEN_FILE, { name, value: v }, 0o600)
}

export const hasToken = (): boolean => readToken() !== null
