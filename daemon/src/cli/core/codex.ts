import type { CheckRow, CodexFacts } from './contract.ts'
import { closeSpaces } from './output.ts'

export const CODEX_INSTALL_LINE = 'npm i -g @openai/codex'
export const CODEX_SIGNIN_LINE = 'codex login --device-auth'
export const CODEX_INSTALL_FIX = `${CODEX_INSTALL_LINE}   (needs Node.js and npm; or Codex's own build from its GitHub releases, in ~/.local/bin)\n${CODEX_SIGNIN_LINE}\nhypernova codex on`

function planWord(plan: string): string {
  if (plan === 'prolite') return 'Pro Lite'
  return plan.charAt(0).toUpperCase() + plan.slice(1)
}

export function codexRows(c: CodexFacts | null | undefined, alone: boolean): CheckRow[] {
  if (c === null || c === undefined) {
    return [{ name: 'codex', mark: 'info', text: 'Codex isn’t installed (optional).', fix: CODEX_INSTALL_FIX }]
  }
  const version = c.version ?? ''
  if (!c.available) {
    return [{
      name: 'codex', mark: alone ? 'fail' : 'warn',
      text: closeSpaces(`Codex ${version} is too old: Hypernova needs ${c.min} or later${c.path ? ` (${c.path})` : ''}.`),
      fix: 'codex update',
    }]
  }
  if (!c.enabled) {
    return [{
      name: 'codex', mark: alone ? 'warn' : 'info',
      text: closeSpaces(`Codex ${version}${c.path ? ` (${c.path})` : ''}, off for Hypernova.`).replace(' ,', ','),
      fix: 'hypernova codex on',
    }]
  }
  const rows: CheckRow[] = []
  if (c.problem) {
    rows.push({ name: 'codex', mark: 'warn', text: `Codex: ${c.problem}`, fix: 'hypernova logs' })
  } else {
    rows.push({
      name: 'codex', mark: c.connected ? 'ok' : 'info',
      text: closeSpaces(`Codex ${version}, on for Hypernova${c.connected ? '' : ' (connecting)'}${c.path ? ` (${c.path})` : ''}`).replace(' ,', ','),
    })
  }
  if (c.account?.signedIn === false) {
    rows.push({
      name: 'codex-login', mark: alone ? 'fail' : 'warn', text: 'Codex isn’t signed in.',
      fix: `${CODEX_SIGNIN_LINE}   (or: printenv OPENAI_API_KEY | codex login --with-api-key)`,
    })
  } else if (c.account?.signedIn === true) {
    let text = 'Codex signed in'
    if (c.account.type === 'apiKey') text += ' with an API key (every turn costs money)'
    else if (c.account.planType) text += ` (ChatGPT ${planWord(c.account.planType)})`
    rows.push({ name: 'codex-login', mark: 'ok', text })
  }
  return rows
}
