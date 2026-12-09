// A stand-in for `claude setup-token` (daemon/test/iso/token-setup.test.ts). It replays the opening screen Claude Code
// 2.1.340 drew in a throwaway home with no network (setup-token-screens/opening-2.1.340.raw), then waits for a code.
// What follows the code is FAKE_SETUP's:
//   ok    the token screen, built from the binary's own strings (never recorded: that takes a real sign-in), with the
//         token read from FAKE_TOKEN_FILE, cut into rows as wide as the terminal as Ink cuts a long word; then it
//         stays FAKE_HOLD_MS and exits 0
//   fail  the recorded screen of a sign-in that couldn't reach the service; it stays until Ctrl+C twice (exit 130)
//   odd   a token-like line that isn't Claude Code's token, under the same headings; exits 0
// Ctrl+C twice exits 130 at any time, as 2.1.340 does. Words go out with cursor moves between them, as Claude Code's
// renderer draws them.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { onKeys, quitOnHangup } from '../helpers/tty-standin.ts'

const here = import.meta.dirname
const mode = process.env.FAKE_SETUP ?? 'ok'
const out = (s) => process.stdout.write(s)
const cols = process.stdout.columns || 80

/** One row at the cursor's line: words at their columns, the spaces between them skipped with CSI G. */
function row(text) {
  let s = ''
  for (const m of text.matchAll(/\S+/g)) s += `\x1b[${m.index + 1}G${m[0]}`
  return `${s}\r\n`
}

function tokenScreen(token, kind) {
  const width = cols - 1
  const pieces = []
  for (let i = 0; i < token.length; i += width) pieces.push(token.slice(i, i + width))
  let s = '\x1b[2J\x1b[H'
  s += row(' ✓ Long-lived authentication token created') + '\r\n'
  s += row(' Your OAuth token (valid for 1 year):') + '\r\n'
  for (const p of pieces) s += row(` ${p}`)
  s += '\r\n' + row(" Store this token securely. You won't be able to see it again.") + '\r\n'
  s += row(' Use this token by setting: export CLAUDE_CODE_OAUTH_TOKEN=<token>')
  if (kind === 'odd') s = s.replace('created', 'created (another kind)')
  return s
}

out(readFileSync(join(here, 'setup-token-screens', 'opening-2.1.340.raw'), 'utf8'))
let typed = ''
let interrupts = 0
let answered = false
quitOnHangup()
onKeys((keys) => {
  for (const ch of keys) {
    if (ch === '\x03') {
      if (++interrupts >= 2) process.exit(130)
      continue
    }
    interrupts = 0
    if (answered) continue
    if (ch !== '\r') {
      typed += ch
      continue
    }
    answered = true
    if (mode === 'fail') {
      out('\x1b[2J\x1b[H' + readFileSync(join(here, 'setup-token-screens', 'oauth-offline-2.1.340.txt'), 'utf8').replace(/\n/g, '\r\n'))
    } else {
      const token = readFileSync(process.env.FAKE_TOKEN_FILE ?? '', 'utf8').trim()
      out(tokenScreen(mode === 'odd' ? token.replace('sk-ant-oat01-', 'sk-ant-api03-') : token, mode))
      setTimeout(() => process.exit(0), Number(process.env.FAKE_HOLD_MS ?? 1500))
    }
  }
})
