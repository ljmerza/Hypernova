// A stand-in for Claude Code, copied by each test into its own temporary folder and run by its full path.
// Never anything named claude. Two ways to run:
//
//   --bg among the arguments: plays `claude --bg`. Reads <dir>/bg.json ({stdout, stderr, code, registry, state,
//   delayMs}), records its argv into <dir>/bg-calls.jsonl, writes the registry entry or the job's
//   state file it is told to (under CLAUDE_CONFIG_DIR), prints and exits.
//
//   otherwise: a full-screen program. Its screen comes from a scenario file, looked for (every 40 ms) as
//   <dir>/scn/<holder id>.json, <dir>/scn/job-<job>.json (for `attach <job>`), <dir>/scn/default.json.
//   It records into <dir>/rec/<holder id>.json: argv, cwd, a few environment variables, every size it gets on
//   SIGWINCH as "<cols>x<rows>", every byte it reads (keys), lines submitted from its box, and picks made in menus.
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const DIR = path.dirname(fileURLToPath(import.meta.url))
const argv = process.argv.slice(2)

function loadJson(p, d) {
  try { return JSON.parse(fs.readFileSync(p, 'utf8')) } catch { return d }
}
function storeJson(p, v) {
  fs.mkdirSync(path.dirname(p), { recursive: true })
  fs.writeFileSync(p + '.tmp', JSON.stringify(v))
  fs.renameSync(p + '.tmp', p)
}

if (argv.includes('--bg')) {
  const cfg = loadJson(path.join(DIR, 'bg.json'), {})
  fs.appendFileSync(path.join(DIR, 'bg-calls.jsonl'), JSON.stringify({ argv, cwd: process.cwd() }) + '\n')
  const conf = process.env.CLAUDE_CONFIG_DIR
  if (cfg.registry && conf) storeJson(path.join(conf, 'sessions', `${cfg.registry.pid}.json`), cfg.registry)
  if (cfg.state && conf) storeJson(path.join(conf, 'jobs', cfg.state.job, 'state.json'), cfg.state)
  const finish = () => {
    if (cfg.stdout) process.stdout.write(cfg.stdout)
    if (cfg.stderr) process.stderr.write(cfg.stderr)
    process.exitCode = cfg.code ?? 0
  }
  if (cfg.delayMs) setTimeout(finish, cfg.delayMs)
  else finish()
} else {
  tui()
}

function tui() {
  const id = process.env.HYPERNOVA_TERM || 'none'
  const job = argv[0] === 'attach' ? argv[1] ?? null : null
  const recFile = path.join(DIR, 'rec', `${id}.json`)
  const rec = {
    argv, cwd: process.cwd(), env: { PROVIDER_ONLY: process.env.PROVIDER_ONLY ?? null }, sizes: [], keys: '',
    lines: [], picks: [], drawn: 0,
  }
  const save = () => storeJson(recFile, rec)
  save()

  let raw = null      // the scenario file's text, as last applied
  let scn = {}        // the scenario
  let st = {}         // what keys changed since
  let winched = false

  const cols = () => process.stdout.columns || 100
  const rows = () => process.stdout.rows || 34
  const rule = () => '─'.repeat(cols())

  function scenarioText() {
    const names = [`${id}.json`]
    if (job) names.push(`job-${job}.json`)
    names.push('default.json')
    for (const n of names) {
      try { return fs.readFileSync(path.join(DIR, 'scn', n), 'utf8') } catch {}
    }
    return null
  }

  function apply(text) {
    raw = text
    scn = readJson0(text) ?? {}
    if (scn.exit) {
      process.stdout.write((scn.exit.text ?? '') + '\r\n')
      setTimeout(() => process.exit(scn.exit.code ?? 1), 50)
      return
    }
    st = {
      screen: scn.screen ?? 'box',
      text: scn.box?.text ?? '',
      mode: scn.box?.mode ?? 'default',
      cursor: scn.menu?.cursor ?? scn.checklist?.cursor ?? scn.form?.cursor ?? 0,
      checks: (scn.checklist?.rows ?? []).map(r => !!r.checked),
      top: 0,
    }
    if (scn.title !== undefined) process.stdout.write(`\x1b]0;${scn.title}\x07`)
    draw()
  }
  function readJson0(t) { try { return JSON.parse(t) } catch { return null } }

  const MODE_WORDS = { default: '⏸ manual mode on', acceptEdits: '⏵⏵ accept edits on (shift+tab to cycle)', plan: '⏸ plan mode on (shift+tab to cycle)', auto: '⏵⏵ auto mode on (shift+tab to cycle)' }

  function boxLines() {
    const b = scn.box ?? {}
    const out = [...(b.above ?? ['● Ready when you are.'])]
    out.push('')
    out.push(b.busy ? '✢ Moonwalking… (8m 16s · ↓ 2.9k tokens)' : '')
    out.push(rule())
    out.push('❯ ' + st.text)
    out.push(rule())
    out.push('  ' + (MODE_WORDS[st.mode] ?? ''))
    return out
  }

  function menuLines() {
    const m = scn.menu ?? {}
    const opts = m.options ?? []
    const out = [rule()]
    if (m.title) out.push(' ' + m.title)
    for (const b of m.body ?? []) out.push(' ' + b)
    if (m.command !== undefined) {
      out.push(' ' + '╌'.repeat(cols() - 2))
      for (const l of String(m.command).split('\n')) out.push('   ' + l)
      out.push(' ' + '╌'.repeat(cols() - 2))
      out.push('')
      out.push(' ' + (m.question ?? 'Do you want to proceed?'))
    } else {
      out.push('')
    }
    const k = m.visible ?? opts.length
    if (m.center) st.top = Math.max(0, Math.min(opts.length - k, st.cursor - Math.floor(k / 2)))
    if (st.cursor < st.top) st.top = st.cursor
    if (st.cursor >= st.top + k) st.top = st.cursor - k + 1
    for (let i = st.top; i < Math.min(opts.length, st.top + k); i++) {
      let mark = i === st.cursor ? '❯' : ' '
      if (mark === ' ' && i === st.top && st.top > 0) mark = '↑'
      if (mark === ' ' && i === st.top + k - 1 && i < opts.length - 1) mark = '↓'
      out.push(` ${mark} ${i + 1}. ${opts[i].label}`)
      if (opts[i].detail) out.push(`      ${opts[i].detail}`)
    }
    out.push('')
    out.push(' ' + (m.footer ?? 'Enter to select · Esc to cancel'))
    return out
  }

  function checklistLines() {
    const c = scn.checklist ?? {}
    const r = c.rows ?? []
    const out = [rule(), '  ' + (c.title ?? 'Pick some'), '  ' + (c.subtitle ?? 'Select any you wish to enable.'), '']
    r.forEach((row, i) => out.push(`  ${i === st.cursor ? '❯' : ' '} [${st.checks[i] ? '✔' : ' '}] ${row.label}`))
    out.push(st.cursor === r.length ? `  ❯    ${c.submit ?? 'Enable selected'}` : `       ${c.submit ?? 'Enable selected'}`)
    out.push(' Space to select · Esc to reject all')
    return out
  }

  function formLines() {
    const f = scn.form ?? {}
    const opts = f.options ?? []
    const tabs = (f.tabs ?? ['First', 'Second']).map(t => `☐ ${t}`).join('  ')
    const out = [rule(), ` ←  ${tabs}  ✔ Submit  →`, '', f.question ?? 'Which one?', '']
    opts.forEach((o, i) => out.push(`${i === st.cursor ? '❯' : ' '} ${i + 1}. ${o}`))
    out.push(rule())
    out.push(`  ${opts.length + 1}. Chat about this`)
    out.push('')
    out.push('Enter to select · Tab/Arrow keys to navigate · Esc to cancel')
    return out
  }

  function screenLines() {
    if (scn.attach === 'needs-winch' && !winched) {
      return scn.beforeWinch ?? ['  Line 77 of a long reply.', '', '  Line 78 of a long reply.', '', '✻ Brewed for 0s · done 3:14 PM', '  ◯ general-purpos']
    }
    switch (st.screen) {
      case 'lines': return scn.lines ?? []
      case 'blank': return []
      case 'menu': return menuLines()
      case 'checklist': return checklistLines()
      case 'form': return formLines()
      default: return boxLines()
    }
  }

  function draw() {
    let L = screenLines()
    const n = rows()
    if (L.length > n) L = L.slice(L.length - n)
    let out = '\x1b[2J\x1b[H'
    L.forEach((l, i) => { out += `\x1b[${i + 1};1H` + [...String(l)].slice(0, cols()).join('') })
    process.stdout.write(out)
    rec.drawn++
    save()
  }

  function after(what) {
    rec.picks.push(what)
    st.screen = scn.after ?? 'box'
    st.text = ''
    draw()
  }

  function key(k) {
    const s = st.screen
    if (scn.attach === 'needs-winch' && !winched) return
    if (s === 'box') {
      const b = scn.box ?? {}
      if (k === '\r') { if (st.text) { rec.lines.push(st.text); st.text = '' } }
      else if (k === '\x03') st.text = ''
      else if (k === '\x15') st.text = ''
      else if (k === '\x7f') st.text = st.text.slice(0, -1)
      else if (k === '\x1b[Z') {
        const modes = b.modes ?? ['default', 'acceptEdits', 'plan']
        const i = modes.indexOf(st.mode)
        st.mode = modes[(i + 1) % modes.length]
      } else if (k === '\x1b[A') { if (b.queue) st.text = b.queue }
      else if (k.length === 1 && k >= ' ') st.text += k
      else if (k.length > 1 && !k.startsWith('\x1b')) st.text += k
      draw()
      return
    }
    if (s === 'menu') {
      const opts = scn.menu?.options ?? []
      if (k === '\x1b[A') st.cursor = Math.max(0, st.cursor - 1)
      else if (k === '\x1b[B') st.cursor = Math.min(opts.length - 1, st.cursor + 1)
      else if (k === '\r') return after(`pick ${st.cursor}`)
      else if (k === '\x1b') return after('esc')
      else if (k.length === 1 && /[a-z0-9]/i.test(k)) return after(`key ${k}`)
      draw()
      return
    }
    if (s === 'checklist') {
      const n = (scn.checklist?.rows ?? []).length
      if (k === '\x1b[A') st.cursor = Math.max(0, st.cursor - 1)
      else if (k === '\x1b[B') st.cursor = Math.min(n, st.cursor + 1)
      else if (k === '\r' || k === ' ') {
        if (st.cursor === n) return after('submit')
        st.checks[st.cursor] = !st.checks[st.cursor]
      } else if (k === '\x1b') return after('esc')
      draw()
      return
    }
    if (s === 'form') {
      const n = (scn.form?.options ?? []).length
      if (k === '\x1b[A') st.cursor = Math.max(0, st.cursor - 1)
      else if (k === '\x1b[B') st.cursor = Math.min(n - 1, st.cursor + 1)
      else if (k === '\r') return after(`pick ${st.cursor}`)
      else if (k === '\x1b') return after('esc')
      draw()
    }
  }

  process.stdout.on('resize', () => {
    rec.sizes.push(`${cols()}x${rows()}`)
    winched = true
    save()
    draw()
  })
  if (process.stdin.isTTY) process.stdin.setRawMode(true)
  process.stdin.on('data', d => {
    const s = d.toString('utf8')
    rec.keys += s
    save()
    const parts = s.match(/\x1b\[[0-9;]*[A-Za-z~]|\x1b|[\s\S]/gu) ?? []
    // Text typed in one go (a paste) goes into the box as one piece.
    if (st.screen === 'box' && parts.every(p => p.length === 1 && p >= ' ' && p !== '\x7f') && parts.length > 1) {
      key(s)
      return
    }
    for (const p of parts) key(p)
  })
  const poll = () => {
    const t = scenarioText()
    if (t !== null && t !== raw) apply(t)
  }
  poll()
  if (raw === null) apply('{}')
  setInterval(poll, 40)
}
