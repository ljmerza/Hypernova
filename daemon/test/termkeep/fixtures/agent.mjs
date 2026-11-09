// A stand-in agent for the keeper tests. `node agent.mjs <mode> [json options] [args...]`
//   echo  : prints what it gets; SIZE prints the PTY size; EXIT<n> exits; Ctrl+Z stops itself.
//   box   : draws an input box like the agent's (two rules, a ❯ prompt line, a footer).
//   trust : a folder-trust menu.
import fs from 'node:fs'

const mode = process.argv[2] || 'echo'
let opts = {}
try { opts = JSON.parse(process.argv[3] || '{}') } catch {}
const out = s => process.stdout.write(s)
const event = e => { if (opts.events) fs.appendFileSync(opts.events, JSON.stringify(e) + '\n') }

if (opts.ignoreHup) process.on('SIGHUP', () => event({ hup: true }))
else process.on('SIGHUP', () => { event({ hup: true }); process.exit(129) })
process.on('SIGCONT', () => out('CONT\r\n'))

if (process.stdin.isTTY) process.stdin.setRawMode(true)
process.stdin.resume()

function size() {
  const [c, r] = process.stdout.getWindowSize()
  return `${c}x${r}`
}

if (mode === 'echo') {
  if (opts.title) out(`\x1b]0;${opts.title}\x07`)
  out(`ARGS:${JSON.stringify(process.argv.slice(4))}\r\n`)
  out(`READY ${size()}\r\n`)
  process.stdin.on('data', d => {
    const s = d.toString('utf8')
    event({ got: s })
    out(`GOT:${JSON.stringify(s)}\r\n`)
    if (s.includes('\x1a') || s.includes('\x1b[122;5u')) process.kill(process.pid, 'SIGSTOP')
    if (s.includes('SIZE')) out(`SIZE:${size()}\r\n`)
    if (s.includes('TITLE')) out(`\x1b]0;✳ Fancy title\x07`)
    const m = /EXIT(\d+)/.exec(s)
    if (m) {
      if (opts.longLine) out('L'.repeat(opts.longLine) + '\r\nlast words\r\n')
      setTimeout(() => process.exit(Number(m[1])), 20)
    }
    if (s.includes('SIGTERM')) process.kill(process.pid, 'SIGTERM')
    if (s.includes('BURST')) {
      let i = 0
      const tick = () => {
        for (let k = 0; k < 10 && i < 2000; k++, i++) out(`line ${i}\r\n`)
        if (i < 2000) setTimeout(tick, 1)
        else out('BURST-DONE\r\n')
      }
      tick()
    }
    if (s.includes('FLOOD')) {
      const chunk = ('y'.repeat(99) + '\n').repeat(10000) // ~1 MB
      let n = 0
      const more = () => {
        while (n < 48) {
          n++
          if (!process.stdout.write(chunk)) { process.stdout.once('drain', more); return }
        }
        out('FLOOD-DONE\r\n')
      }
      more()
    }
  })
} else if (mode === 'box') {
  const width = () => process.stdout.getWindowSize()[0]
  const modes = opts.modes || ['manual mode on', 'accept edits on', 'plan mode on']
  let modeIdx = 0
  let text = opts.text || ''
  let busy = !!opts.busy
  let queue = opts.queue ? [...opts.queue] : []
  const history = []
  let folds = 0
  let pending = ''

  const draw = () => {
    if (opts.nobox) {
      out('\x1b[H\x1b[2J  Pick something\r\n  ❯ 1. One\r\n    2. Two\r\n')
      return
    }
    const w = width()
    const lines = []
    for (const h of history.slice(-3)) lines.push(`> ${h.replace(/\n/g, ' ').slice(0, w - 3)}`)
    for (const q of queue) lines.push(`  queued: ${q.slice(0, w - 12)}`)
    lines.push(busy ? '✻ Working… (3s · esc to interrupt)' : '')
    lines.push('─'.repeat(w))
    if (text === '') lines.push('❯ \x1b[2mTry "fix the bug"\x1b[0m')
    else {
      const rows = []
      for (const para of text.split('\n')) {
        let p = para
        do { rows.push(p.slice(0, w - 4)); p = p.slice(w - 4) } while (p.length > 0)
      }
      rows.forEach((r, i) => lines.push((i === 0 ? '❯ ' : '  ') + r))
    }
    lines.push('─'.repeat(w))
    lines.push(`  ⏵⏵ ${modes[modeIdx]} (shift+tab to cycle)${busy ? ' · esc to interrupt' : ''}`)
    out('\x1b[H\x1b[2J' + lines.join('\r\n'))
  }

  const handle = () => {
    for (;;) {
      if (pending === '') return
      if (pending.startsWith('\x1b[200~')) {
        const end = pending.indexOf('\x1b[201~')
        if (end < 0) return
        const content = pending.slice(6, end)
        pending = pending.slice(end + 6)
        event({ paste: content })
        if (!opts.noEcho) {
          if (opts.fold && content.length > opts.fold) text += `[Pasted text #${++folds} +${content.split('\n').length} lines]`
          else text += content
        }
        continue
      }
      const seqs = { '\x1b[A': 'up', '\x1b[B': 'down', '\x1b[Z': 'shifttab' }
      let matched = false
      for (const [seq, name] of Object.entries(seqs)) {
        if (pending.startsWith(seq)) {
          pending = pending.slice(seq.length)
          event({ key: name })
          if (name === 'up' && queue.length) { text = queue.join('\n'); queue = [] }
          if (name === 'shifttab') modeIdx = (modeIdx + 1) % modes.length
          matched = true
        }
      }
      if (matched) continue
      if (pending.startsWith('\x1b') && pending.length < 6 && !/^\x1b\[[0-9;]*[A-Za-z~]/.test(pending)) return
      const ch = String.fromCodePoint(pending.codePointAt(0))
      pending = pending.slice(ch.length)
      if (ch === '\r') {
        event({ enter: text })
        if (!opts.ignoreEnter && text !== '') {
          if (busy) queue.push(text)
          else history.push(text)
          text = ''
        }
      } else if (ch === '\x03') { event({ key: 'ctrl-c' }); text = '' }
      else if (ch === '\x15') {
        event({ key: 'ctrl-u' })
        const nl = text.lastIndexOf('\n')
        text = nl >= 0 ? text.slice(0, nl) : ''
      } else if (ch === '\x02') busy = !busy
      else if (ch === '\x05') opts.ignoreEnter = !opts.ignoreEnter
      else if (ch === '\x7f') text = text.slice(0, -1)
      else if (ch >= ' ' && !opts.noEcho) text += ch
    }
  }

  if (opts.bracketed !== false) out('\x1b[?2004h')
  draw()
  process.stdin.on('data', d => {
    pending += d.toString('utf8')
    handle()
    setTimeout(draw, opts.drawDelay || 0)
  })
  process.stdout.on('resize', draw)
} else if (mode === 'trust') {
  const wording = opts.wording || (opts.codex ? 'Trust and continue' : 'Yes, I trust this folder')
  const options = opts.plain ? [wording, 'No, exit'] : [`1. ${wording}`, opts.codex ? '2. Quit' : '2. No, exit']
  let cursor = opts.cursor || 0
  const mark = opts.codex ? '›' : '❯'
  const draw = () => {
    const rows = options.map((o, i) => (i === cursor ? ` ${mark} ${o}` : `   ${o}`))
    const q = opts.codex ? 'Trust this folder?' : 'Do you trust the files in this folder?'
    out('\x1b[H\x1b[2J ' + q + '\r\n\r\n' + rows.join('\r\n') + '\r\n\r\n Enter to confirm · Esc to cancel')
  }
  setTimeout(draw, opts.delay || 0)
  process.stdin.on('data', d => {
    const s = d.toString('utf8')
    if (s === '\x1b[B') {
      event({ key: 'down' })
      if (!opts.stuck) cursor = (cursor + 1) % options.length
      draw()
    } else if (s === '\r') {
      event({ enter: options[cursor] })
      out('\x1b[H\x1b[2JACCEPTED ' + options[cursor] + '\r\n')
    }
  })
}
