#!/usr/bin/env node
// A stand-in that draws a folder-trust question and records the keys it gets.
//   TRUST_KIND=codex      Codex's wording and cursor (›), else Claude Code's (❯)
//   TRUST_OPTIONS=<json>  the options, in order (the cursor starts on the first)
//   TRUST_CURSOR=<char>   the cursor mark
//   TRUST_NUMBERS=0       options without numbers
//   TRUST_LOG=<file>      the first drawing, every key, and the choice, as JSON lines (each with its time, `at`)
import fs from 'node:fs'

const codex = process.env.TRUST_KIND === 'codex'
const options = process.env.TRUST_OPTIONS
  ? JSON.parse(process.env.TRUST_OPTIONS)
  : codex ? ['Trust and continue', 'Quit'] : ['No, exit', 'Yes, I trust this folder']
const mark = process.env.TRUST_CURSOR ?? (codex ? '›' : '❯')
const logFile = process.env.TRUST_LOG
const ev = o => { if (logFile) fs.appendFileSync(logFile, JSON.stringify({ ...o, at: Date.now() }) + '\n') }
let cursor = Number(process.env.TRUST_START ?? 0)

function draw() {
  const out = ['\x1b[H\x1b[2J']
  if (codex) out.push('> You are in /some/folder\r\n\r\n  Trust this folder?\r\n\r\n')
  else out.push(' Do you trust the files in this folder?\r\n\r\n')
  const numbered = process.env.TRUST_NUMBERS !== '0'
  options.forEach((o, i) => out.push(`${i === cursor ? mark : ' '} ${numbered ? `${i + 1}. ` : ''}${o}\r\n`))
  out.push('\r\n Enter to confirm · Esc to cancel\r\n')
  process.stdout.write(out.join(''))
}

process.stdin.setRawMode(true)
process.stdin.resume()
draw()
ev({ k: 'drawn' })
process.stdin.on('data', d => {
  const s = d.toString('utf8')
  ev({ k: 'key', data: s })
  if (s === '\x1b[B') cursor = Math.min(options.length - 1, cursor + 1)
  else if (s === '\x1b[A') cursor = Math.max(0, cursor - 1)
  else if (s === '\r') {
    ev({ k: 'chose', option: options[cursor] })
    process.stdout.write(`\r\nCHOSE ${options[cursor]}\r\n`)
    return
  }
  draw()
})
