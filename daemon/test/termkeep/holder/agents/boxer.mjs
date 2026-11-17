#!/usr/bin/env node
// A stand-in agent that draws an input box the way screen.ts reads Claude Code's:
//
//   ack:<n> sent:<n> queued:<n>
//   [✻ Working… (esc to interrupt)]      while "busy"
//   ────────────────────────────────
//   ❯ <the box's text>
//   ────────────────────────────────
//     ⏵⏵ accept edits on (shift+tab to cycle)
//
// It echoes what it is typed, folds long bracketed pastes into "[Pasted text #N +L lines]", turns
// bracketed-paste mode on or off as told, empties its box on Enter (queueing the prompt while busy),
// brings the queue back on Up, clears on Ctrl+C, deletes a line on Ctrl+U and cycles modes on Shift+Tab.
// The test steers it with `ESC ] 777 ; <json> BEL` (sent through `keys`); every one bumps `ack`.
// Every event is appended to the JSON-lines file in $BOXER_LOG.
import fs from 'node:fs'

const logFile = process.env.BOXER_LOG
const ev = o => { if (logFile) fs.appendFileSync(logFile, JSON.stringify(o) + '\n') }

const cfg = {
  busy: false, // a spinner line above the box
  bp: true, // bracketed-paste mode
  fold: 300, // pastes longer than this fold
  foldDelay: 0, // ms before a long paste folds (it shows raw first)
  sticky: false, // Ctrl+C and Ctrl+U do nothing
  noecho: false, // typed text never shows
  nosend: false, // Enter does nothing
  nobox: false, // a menu instead of the box
  modes: ['default', 'acceptEdits', 'plan'],
  stuck: false, // Shift+Tab does nothing
  vanishAfter: -1, // the box goes after this many Shift+Tabs
  upDelay: 0, // ms before Up brings the queue back
  ctrlcDelay: 0, // ms before Ctrl+C clears
}
const MODE_LINE = {
  default: '  ? for shortcuts · manual mode on',
  acceptEdits: '  ⏵⏵ accept edits on (shift+tab to cycle)',
  plan: '  ⏸ plan mode on (shift+tab to cycle)',
  auto: '  ⏵⏵ auto mode on (shift+tab to cycle)',
  bypassPermissions: '  ⏵⏵ bypass permissions on (shift+tab to cycle)',
}

let acks = 0
let segs = [] // { shown, real }
let queue = []
let sent = 0
let modeIdx = 0
let tabs = 0
let pasteN = 0
let other = null // someone else's text, shown as is

const shown = () => segs.map(s => s.shown).join('')
const real = () => segs.map(s => s.real).join('')

function draw() {
  const out = ['\x1b[H\x1b[2J', `ack:${acks} sent:${sent} queued:${queue.length}\r\n`]
  out.push(cfg.busy ? '✻ Working… (12s · esc to interrupt)\r\n' : '\r\n')
  if (cfg.nobox) {
    out.push(' Pick one\r\n ❯ 1. Yes\r\n   2. No\r\n\r\n Enter to select · Esc to cancel\r\n')
  } else {
    const rule = '─'.repeat(50)
    out.push(rule + '\r\n')
    const text = cfg.noecho ? '' : shown()
    const rows = text.split('\n')
    rows.forEach((r, i) => out.push((i === 0 ? '❯ ' : '  ') + r + '\r\n'))
    out.push(rule + '\r\n')
    out.push((MODE_LINE[cfg.modes[modeIdx]] ?? '  ? for shortcuts') + '\r\n')
  }
  process.stdout.write(out.join(''))
}

if (process.argv.includes('--no-bp')) cfg.bp = false
process.stdout.write(cfg.bp ? '\x1b[?2004h' : '\x1b[?2004l')
process.stdin.setRawMode(true)
process.stdin.resume()
draw()

let buf = ''
process.stdin.on('data', d => {
  buf += d.toString('utf8')
  ev({ k: 'input', data: d.toString('utf8') })
  parse()
})

function parse() {
  for (;;) {
    if (buf === '') return
    if (buf.startsWith('\x1b[200~')) {
      const end = buf.indexOf('\x1b[201~')
      if (end < 0) return
      const content = buf.slice(6, end)
      buf = buf.slice(end + 6)
      onPaste(content)
      continue
    }
    if (buf.startsWith('\x1b]777;')) {
      const end = buf.indexOf('\x07')
      if (end < 0) return
      const json = buf.slice(6, end)
      buf = buf.slice(end + 1)
      onCommand(JSON.parse(json))
      continue
    }
    if (buf.startsWith('\x1b')) {
      const m = /^\x1b\[[0-9;?]*[ -/]*[@-~]/.exec(buf)
      if (!m) {
        if (buf.length < 8) return
        buf = buf.slice(1)
        continue
      }
      buf = buf.slice(m[0].length)
      onKey(m[0])
      continue
    }
    const ch = String.fromCodePoint(buf.codePointAt(0))
    buf = buf.slice(ch.length)
    onKey(ch)
  }
}

function onPaste(content) {
  ev({ k: 'paste', data: content })
  if (cfg.noecho) return
  other = null
  if ([...content].length > cfg.fold) {
    const n = ++pasteN
    const lines = content.split('\n').length - 1
    const seg = { shown: content.replace(/\n/g, ' '), real: content }
    segs.push(seg)
    const fold = () => { seg.shown = `[Pasted text #${n} +${lines} lines]`; draw() }
    if (cfg.foldDelay > 0) setTimeout(fold, cfg.foldDelay)
    else fold()
  } else {
    segs.push({ shown: content, real: content })
  }
  draw()
}

function onKey(k) {
  switch (k) {
    case '\r': {
      ev({ k: 'enter', text: real(), busy: cfg.busy })
      if (cfg.nosend) break
      const t = real()
      if (t === '') break
      if (cfg.busy) queue.push(t)
      else {
        sent++
        ev({ k: 'sent', text: t })
      }
      segs = []
      break
    }
    case '\x03': {
      ev({ k: 'ctrl-c' })
      if (cfg.sticky) break
      const clear = () => { segs = []; draw() }
      if (cfg.ctrlcDelay > 0) setTimeout(clear, cfg.ctrlcDelay)
      else clear()
      break
    }
    case '\x15': {
      ev({ k: 'ctrl-u' })
      if (cfg.sticky) break
      const t = shown()
      const at = t.lastIndexOf('\n')
      segs = at < 0 ? [] : [{ shown: t.slice(0, at), real: t.slice(0, at) }]
      break
    }
    case '\x1b[A': {
      ev({ k: 'up' })
      if (shown() === '' && queue.length > 0) {
        const back = () => {
          const t = queue.join('\n')
          queue = []
          segs = [{ shown: t, real: t }]
          draw()
        }
        if (cfg.upDelay > 0) setTimeout(back, cfg.upDelay)
        else back()
      }
      break
    }
    case '\x1b[Z': {
      ev({ k: 'shift-tab' })
      if (cfg.stuck) break
      tabs++
      if (cfg.vanishAfter >= 0 && tabs >= cfg.vanishAfter) cfg.nobox = true
      modeIdx = (modeIdx + 1) % cfg.modes.length
      break
    }
    case '\x7f': {
      const t = shown()
      segs = [{ shown: t.slice(0, -1), real: t.slice(0, -1) }]
      break
    }
    default: {
      if (k.startsWith('\x1b')) { ev({ k: 'esc', data: k }); break }
      if (cfg.noecho) break
      if (k < ' ' && k !== '\n') break
      segs.push({ shown: k, real: k })
    }
  }
  draw()
}

function onCommand(o) {
  if ('set' in o) {
    // Someone else's text in the box.
    segs = [{ shown: o.set, real: o.set }]
    delete o.set
  }
  if ('bp' in o) process.stdout.write(o.bp ? '\x1b[?2004h' : '\x1b[?2004l')
  if ('mode' in o) {
    modeIdx = Math.max(0, (o.modes ?? cfg.modes).indexOf(o.mode))
    delete o.mode
  }
  Object.assign(cfg, o)
  if ('modes' in o && modeIdx >= cfg.modes.length) modeIdx = 0
  acks++
  ev({ k: 'cmd', ack: acks })
  draw()
}
