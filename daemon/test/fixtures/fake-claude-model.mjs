// A stand-in for Claude Code's input box and its "Switch model?" and "Change effort level?" dialogs (model-confirm.test.ts),
// drawn as Claude Code 2.1.321 draws them (fixtures/model-screens/switch-model.txt, change-effort.txt). Typed
// `/model <name>` or `/effort <level>` and Enter: while $FAKE_MODEL_DIR/ask exists, the dialog shows, and its answer (↑ ↓
// and Enter, 1 or 2, Esc) is appended to $FAKE_MODEL_DIR/answers as "yes <name>" or "no <name>" (an effort as
// "effort:<level>"); without it, it's set at once ("set <name>"). Nothing else.
import { appendFileSync, existsSync } from 'node:fs'
import { join } from 'node:path'

const dir = process.env.FAKE_MODEL_DIR ?? '.'
const rule = '─'.repeat(60)
const names = { opus: 'Opus 5.5', sonnet: 'Sonnet 5.5', haiku: 'Haiku 5.5' }
let typed = ''
let said = []
let ask = null
let cursor = 0
let effort = 'high'
const draw = () => {
  const head = ['', ' ▐▛███▛█   Claude Code v9.9.9', '', ...said]
  const what = ask?.effort ? 'effort level' : 'model'
  const foot = ask
    ? [
        '',
        '▔'.repeat(60),
        ask.effort ? '   Change effort level?' : '   Switch model?',
        '   Your next response will be slower and use more tokens',
        '',
        `   This conversation is cached for the current ${what}. Switching to ${ask.shown} means the full`,
        '   history gets re-read.',
        '',
        `   ${cursor === 0 ? '❯' : ' '} 1. Yes, switch to ${ask.shown}`,
        `   ${cursor === 1 ? '❯' : ' '} 2. No, go back`,
      ]
    : ['', rule, `❯ ${typed.slice(0, 50)}`, rule, '  ⏸ manual mode on · ? for shortcuts']
  process.stdout.write(`\x1b[2J\x1b[H${[...head, ...foot].join('\r\n')}\r\n`)
}
const done = (yes) => {
  appendFileSync(join(dir, 'answers'), `${yes ? 'yes' : 'no'} ${ask.name}\n`)
  if (ask.effort) {
    said.push(yes ? `  ⎿  Set effort level to ${ask.shown} (saved as your default for new sessions)` : `  ⎿  Kept effort level as ${effort}`)
    if (yes) effort = ask.shown
  } else said.push(yes ? `  ⎿  Set model to ${ask.shown}` : '  ⎿  Kept model as Sonnet 5.5')
  ask = null
  cursor = 0
}
draw()
process.stdin.setRawMode?.(true)
process.stdin.on('data', (d) => {
  let s = d.toString('utf8').replace(/\x1b\[20[01]~/g, '')
  while (s) {
    if (ask) {
      if (s.startsWith('\x1b[A')) (cursor = 0), (s = s.slice(3))
      else if (s.startsWith('\x1b[B')) (cursor = 1), (s = s.slice(3))
      else {
        const ch = s[0]
        s = s.slice(1)
        if (ch === '\r') done(cursor === 0)
        else if (ch === '1') done(true)
        else if (ch === '2' || ch === '\x1b') done(false)
      }
      continue
    }
    const ch = s[0]
    s = s.slice(1)
    if (ch === '\r') {
      const m = /^\/model\s+(\S+)/.exec(typed.trim())
      const e = /^\/effort\s+(\S+)/.exec(typed.trim())
      said.push(`❯ ${typed}`)
      typed = ''
      const next = m ? { name: m[1], shown: names[m[1]] ?? m[1] } : e ? { name: `effort:${e[1]}`, shown: e[1], effort: true } : null
      if (next) {
        if (existsSync(join(dir, 'ask'))) ask = next
        else {
          appendFileSync(join(dir, 'answers'), `set ${next.name}\n`)
          said.push(next.effort ? `  ⎿  Set effort level to ${next.shown}` : `  ⎿  Set model to ${next.shown}`)
          if (next.effort) effort = next.shown
        }
      }
    } else if (ch >= ' ') typed += ch
  }
  draw()
})
process.on('SIGHUP', () => process.exit(0))
process.on('SIGTERM', () => process.exit(0))
