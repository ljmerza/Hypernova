import type { CheckRow, CodexFacts } from './contract.ts'
import { closeSpaces } from './output.ts'

export const CODEX_INSTALL_LINE = 'npm i -g @openai/codex'
export const CODEX_SIGNIN_LINE = 'codex login --device-auth'
export const CODEX_INSTALL_FIX = `${CODEX_INSTALL_LINE}   (needs Node.js and npm; or Codex's own build from its GitHub releases, in ~/.local/bin)\n${CODEX_SIGNIN_LINE}\nhypernova codex on`

function planLabel(plan: string): string {
  if (plan === 'prolite') return 'Pro Lite'
  return plan.charAt(0).toUpperCase() + plan.slice(1)
}

export function codexRows(c: CodexFacts | null | undefined, alone: boolean): CheckRow[] {
  if (c === null || c === undefined) {
    return [{ name: 'codex', mark: 'info', text: 'Codex isn’t installed (optional).', fix: CODEX_INSTALL_FIX }]
  }
  const version = c.release ?? ''
  if (!c.present) {
    return [{
      name: 'codex', mark: alone ? 'fail' : 'warn',
      text: closeSpaces(`Codex ${version} is too old: Hypernova needs ${c.lower} or later${c.location ? ` (${c.location})` : ''}.`),
      fix: 'codex update',
    }]
  }
  if (!c.isOn) {
    return [{
      name: 'codex', mark: alone ? 'warn' : 'info',
      text: closeSpaces(`Codex ${version}${c.location ? ` (${c.location})` : ''}, off for Hypernova.`).replace(' ,', ','),
      fix: 'hypernova codex on',
    }]
  }
  const rows: CheckRow[] = []
  if (c.issue) {
    rows.push({ name: 'codex', mark: 'warn', text: `Codex: ${c.issue}`, fix: 'hypernova logs' })
  } else {
    rows.push({
      name: 'codex', mark: c.linked ? 'ok' : 'info',
      text: closeSpaces(`Codex ${version}, on for Hypernova${c.linked ? '' : ' (connecting)'}${c.location ? ` (${c.location})` : ''}`).replace(' ,', ','),
    })
  }
  if (c.identity?.loggedIn === false) {
    rows.push({
      name: 'codex-login', mark: alone ? 'fail' : 'warn', text: 'Codex isn’t signed in.',
      fix: `${CODEX_SIGNIN_LINE}   (or: printenv OPENAI_API_KEY | codex login --with-api-key)`,
    })
  } else if (c.identity?.loggedIn === true) {
    let text = 'Codex signed in'
    if (c.identity.variety === 'apiKey') text += ' with an API key (every turn costs money)'
    else if (c.identity.tier) text += ` (ChatGPT ${planLabel(c.identity.tier)})`
    rows.push({ name: 'codex-login', mark: 'ok', text })
  }
  return rows
}
