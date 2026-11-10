// A stand-in for `claude attach <job>` on a `claude agents` job another client drew last, at another size
// (attach-redraw.test.ts; the real screens are fixtures/suggestion-screens). Until its terminal is resized it shows
// what Claude Code 2.1.322 sends such a client: the conversation, with the input box cut off below the last row.
// Resized, it draws itself for its size: the input box holding Claude Code's dim prompt suggestion, drawn as the real
// one is (an inverse first letter, then dim ones). $FAKE_ATTACH_MODE: "menu" draws a menu there instead of the box,
// "draft" a box holding unsent words. Typed text replaces the suggestion; Enter appends it to $FAKE_ATTACH_DIR/typed.
// Each resize is a line in $FAKE_ATTACH_DIR/resized. Other keys do nothing.
import { appendFileSync } from 'node:fs'
import { join } from 'node:path'

const dir = process.env.FAKE_ATTACH_DIR ?? '.'
const mode = process.env.FAKE_ATTACH_MODE ?? 'box'
const SUGGESTION = 'check if the tests pass now'
let drawn = false
let typed = mode === 'draft' ? 'half a thought' : ''
const out = (s) => process.stdout.write(s)
const size = () => ({ cols: process.stdout.columns || 100, rows: process.stdout.rows || 34 })

function stale() {
  const { rows } = size()
  const lines = []
  for (let k = 0; lines.length < rows; k++) lines.push(`  Line ${k} of a long reply.`, '')
  out(`\x1b[2J\x1b[H${lines.slice(0, rows).join('\r\n')}`)
}

function draw() {
  const { cols, rows } = size()
  const rule = '─'.repeat(cols)
  const body = mode === 'menu'
    ? [' Select model', '', ' ❯ 1. Default (recommended)', '   2. Opus', '   3. Haiku', '', ' Enter to confirm · Esc to exit']
    : [rule, typed ? `❯ ${typed}` : `❯ \x1b[7m${SUGGESTION[0]}\x1b[27;2m${SUGGESTION.slice(1)}\x1b[22m`, rule, '  ⏵⏵ auto mode on (shift+tab to cycle)']
  const pad = Array.from({ length: Math.max(0, rows - body.length - 1) }, () => '')
  out(`\x1b[2J\x1b[H${['● All done.', ...pad, ...body].join('\r\n')}`)
}

out('\x1b[?2004h')
stale()
process.stdout.on('resize', () => {
  appendFileSync(join(dir, 'resized'), `${size().cols}x${size().rows}\n`)
  drawn = true
  draw()
})
process.stdin.setRawMode?.(true)
process.stdin.on('data', (d) => {
  if (!drawn || mode === 'menu') return
  // Keys such as Shift+Tab do nothing here.
  for (const ch of d.toString('utf8').replace(/\x1b\[[0-9;]*[A-Za-z~]/g, '')) {
    if (ch === '\r') {
      appendFileSync(join(dir, 'typed'), typed + '\n')
      typed = ''
    } else if (ch >= ' ') typed += ch
  }
  draw()
})
process.on('SIGHUP', () => process.exit(0))
process.on('SIGTERM', () => process.exit(0))
