#!/usr/bin/env node
// Pinch to zoom on the phone's two terminal pages (android/app/src/main/assets/term/ with xterm.js,
// term-ghostty/ with ghostty-web; the gesture is term/zoom.js) in a headless Chromium at the phone's
// size and pixel ratio, with real two-finger touches and a stand-in for the app's bridge (window.HN)
// in place of TerminalScreen.kt: no phone, no daemon, nothing on the network. By hand, in no suite
// (it needs a Chromium, which CI doesn't install). docs/DECISIONS.md, "Pinch to zoom the terminal".
//
//   node scripts/term-zoom-check.mjs [--chrome <path>] [--shots <dir>] [--assets <dir>]
//
// Checks, on each page: a pinch changes the text size, live, within the limits and on whole cells;
// the new columns and rows go to the server once, after the fingers have settled, and before any
// typing that follows; nothing is typed, clicked or scrolled by two fingers; the size is kept for the
// next page; a two-finger double tap goes back to the default and a single one does nothing; one
// finger still scrolls the history. --shots writes pictures of each page at the smallest, the
// default and the largest size. Exits 1 when a check fails.
import { createServer } from 'node:http'
import { spawn, execFileSync } from 'node:child_process'
import { readFile, readdir, writeFile, mkdir } from 'node:fs/promises'
import { existsSync, mkdtempSync, rmSync } from 'node:fs'
import { tmpdir, homedir } from 'node:os'
import { join, extname, normalize, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const args = process.argv.slice(2)
const opt = (name, dflt) => { const i = args.indexOf(`--${name}`); return i >= 0 ? args[i + 1] : dflt }
// --assets: another copy of the pages (an older commit's, say), to see the checks fail there.
const ASSETS = opt('assets', join(dirname(fileURLToPath(import.meta.url)), '..', 'android', 'app', 'src', 'main', 'assets'))
const SHOTS = opt('shots', null)

// As scripts/term-pages.mjs: the Nothing Phone 3's terminal area, 420 × 720 CSS pixels at 3×.
const VIEW = { width: 420, height: 720, deviceScaleFactor: 3, mobile: true }

async function findChrome() {
  const given = opt('chrome', process.env.CHROME)
  if (given) return given
  const pw = join(homedir(), '.cache', 'ms-playwright')
  if (existsSync(pw)) {
    for (const d of (await readdir(pw)).filter((d) => d.startsWith('chromium_headless_shell-')).sort().reverse()) {
      const p = join(pw, d, 'chrome-headless-shell-linux64', 'chrome-headless-shell')
      if (existsSync(p)) return p
    }
  }
  for (const c of ['chromium', 'chromium-browser', 'google-chrome']) {
    try { return execFileSync('which', [c]).toString().trim() } catch {}
  }
  throw new Error('No Chromium: pass --chrome <path>')
}

function serve() {
  const types = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.ttf': 'font/ttf', '.wasm': 'application/wasm' }
  const server = createServer(async (req, res) => {
    const path = normalize(decodeURIComponent(new URL(req.url, 'http://x').pathname)).replace(/^\/+/, '')
    if (path.startsWith('..')) { res.writeHead(404); return res.end() }
    try {
      const body = await readFile(join(ASSETS, path))
      res.writeHead(200, { 'content-type': types[extname(path)] || 'application/octet-stream', 'cache-control': 'no-store' })
      res.end(body)
    } catch { res.writeHead(404); res.end() }
  })
  return new Promise((ok) => server.listen(0, '127.0.0.1', () => ok(server)))
}

async function launch(chrome) {
  const profile = mkdtempSync(join(tmpdir(), 'hn-term-zoom-'))
  const proc = spawn(chrome, ['--headless', '--no-sandbox', '--disable-gpu', '--no-first-run', '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] })
  const url = await new Promise((ok, fail) => {
    let err = ''
    proc.stderr.on('data', (d) => {
      err += d
      const m = err.match(/DevTools listening on (ws:\/\/\S+)/)
      if (m) ok(m[1])
    })
    proc.on('exit', (c) => fail(new Error(`Chromium exited (${c}): ${err}`)))
  })
  return { url, done() { proc.kill(); rmSync(profile, { recursive: true, force: true }) } }
}

/** A DevTools connection to one tab. */
async function tab(browserUrl) {
  const browser = new WebSocket(browserUrl)
  await new Promise((ok) => browser.addEventListener('open', ok, { once: true }))
  let n = 0
  const waiting = new Map()
  browser.addEventListener('message', (ev) => {
    const m = JSON.parse(ev.data)
    if (m.id && waiting.has(m.id)) {
      const { ok, fail } = waiting.get(m.id)
      waiting.delete(m.id)
      m.error ? fail(new Error(m.error.message)) : ok(m.result)
    }
  })
  const send = (method, params = {}, sessionId) => new Promise((ok, fail) => {
    const id = ++n
    waiting.set(id, { ok, fail })
    browser.send(JSON.stringify({ id, method, params, sessionId }))
  })
  const { targetId } = await send('Target.createTarget', { url: 'about:blank' })
  const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true })
  const cdp = (m, p) => send(m, p, sessionId)
  const evaluate = async (expression) => {
    const r = await cdp('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true })
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || r.exceptionDetails.text)
    return r.result.value
  }
  const close = async () => { await send('Target.closeTarget', { targetId }).catch(() => {}); browser.close() }
  return { cdp, evaluate, close }
}

// The bridge's stand-in: everything the page sends, in order ("b" bytes typed, "t" a message), and taps.
const STUB = `
  window.__hn = { ready: 0, opens: [], log: [], tapped: 0 }
  window.HN = {
    ready() { __hn.ready = performance.now() }, state() {}, closed() {}, exited() {}, tapped() { __hn.tapped++ },
    scrolled() {}, link() {}, open(c, r) { __hn.opens.push([c, r]); return 1 },
    send(id, b) { __hn.log.push(['b', atob(b)]) }, sendText(id, t) { __hn.log.push(['t', t]) }, shut() {}, took() {},
  }
`

const b64 = (s) => Buffer.from(s, 'utf8').toString('base64')
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms))
const rx = (items) => `hn.rx(1, ${JSON.stringify(items)})`
const msg = (o) => 't' + JSON.stringify(o)
async function until(p, expr, ms = 10000) {
  const end = Date.now() + ms
  for (;;) {
    const v = await p.evaluate(expr)
    if (v) return v
    if (Date.now() > end) throw new Error(`timed out waiting for ${expr}`)
    await wait(10)
  }
}

// A screen like Claude Code's at [cols]: a reply, the input box in box drawing as wide as the
// terminal, the mode line.
const SCREEN = (cols = 40) => [
  '\x1b[38;5;174m✻\x1b[0m Welcome to \x1b[1mClaude Code\x1b[22m',
  '',
  '\x1b[2m> \x1b[0mfix the failing test in src/parser.ts',
  '',
  '\x1b[38;5;174m⏺\x1b[0m Read(\x1b[1msrc/parser.ts\x1b[22m)',
  '  ⎿  Read 212 lines',
  '\x1b[38;5;174m⏺\x1b[0m The test expects a trailing newline; the parser drops it. Fixed in line 88.',
  '',
  '╭' + '─'.repeat(cols - 2) + '╮',
  '│ \x1b[1m❯\x1b[22m run the tests again' + ' '.repeat(Math.max(0, cols - 24)) + '│',
  '╰' + '─'.repeat(cols - 2) + '╯',
  '  \x1b[2m⏵⏵ accept edits on (shift+tab to cycle)\x1b[22m',
].join('\r\n')

/** Opens [dir]'s page as the app does, connected, the daemon's hello at its size, and the screen on it. */
async function open(p, base, dir) {
  await p.evaluate('__hn && (__hn.ready = 0)').catch(() => {})
  await p.cdp('Page.navigate', { url: `${base}/${dir}/index.html` })
  await until(p, 'window.__hn && __hn.ready && window.hn')
  await p.evaluate('hn.connect(null)')
  const [cols, rows] = await until(p, '__hn.opens[0]')
  await p.evaluate(rx(['o', msg({ t: 'hello', v: 1, cols, rows, tty: 0, phone: 1 }), msg({ t: 'snapshot', data: SCREEN(cols) })]))
  await until(p, 'hn.peek() && hn.peek().lines.some((l) => l.includes("Claude Code"))')
  return { cols, rows }
}

const resizes = (log) => log.filter(([k, d]) => k === 't' && JSON.parse(d).t === 'resize').map(([, d]) => JSON.parse(d))

/** As the holder does: it takes a resize and says the new size back. */
async function ack(p) {
  for (const r of resizes(await p.evaluate('__hn.log'))) await p.evaluate(rx([msg({ t: 'state', cols: r.cols, rows: r.rows, tty: 0, phone: 1 })]))
  await p.evaluate('__hn.log.length = 0')
}

/** Two fingers, side by side across the middle, from [d0] apart to [d1] apart. Leaves them down when [lift] is false. */
async function pinch(p, d0, d1, { steps = 10, lift = true } = {}) {
  const cx = VIEW.width / 2, cy = 300
  const at = (d) => [{ x: cx - d / 2, y: cy, id: 1 }, { x: cx + d / 2, y: cy, id: 2 }]
  await p.cdp('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: at(d0) })
  for (let i = 1; i <= steps; i++) {
    await p.cdp('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: at(d0 + ((d1 - d0) * i) / steps) })
    await wait(16)
  }
  if (lift) await p.cdp('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
}

/** A two-finger tap: both down, both up, no movement. */
async function twoFingerTap(p) {
  const pts = [{ x: 150, y: 300, id: 1 }, { x: 270, y: 300, id: 2 }]
  await p.cdp('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: pts })
  await wait(60)
  await p.cdp('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
}

async function drag(p, x, y0, y1, steps = 12) {
  await p.cdp('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y: y0 }] })
  for (let i = 1; i <= steps; i++) {
    await p.cdp('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x, y: y0 + ((y1 - y0) * i) / steps }] })
    await wait(16)
  }
  await wait(120)
  await p.cdp('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
}

/** A picture, with the screen drawn again at the new size as Claude Code would, and the size bubble gone. */
async function shot(p, name) {
  if (!SHOTS) return
  const { cols } = await p.evaluate('hn.peek()')
  await p.evaluate(rx(['b' + b64('\x1b[2J\x1b[3J\x1b[H' + SCREEN(cols))]))
  await wait(1100)
  const { data } = await p.cdp('Page.captureScreenshot', { format: 'png' })
  await mkdir(SHOTS, { recursive: true })
  await writeFile(join(SHOTS, `${name}.png`), Buffer.from(data, 'base64'))
}

const failures = []
function check(name, ok, detail = '') {
  console.log(`${ok ? 'ok  ' : 'FAIL'} ${name}${detail ? ` (${detail})` : ''}`)
  if (!ok) failures.push(name)
}

const SETTLE = 300
const whole = (x) => typeof x === 'number' && Math.abs(x - Math.round(x)) < 0.01

async function checks(browserUrl, base, dir) {
  console.log(`\n${dir}/index.html`)
  const p = await tab(browserUrl)
  await p.cdp('Page.enable')
  await p.cdp('Runtime.enable')
  await p.cdp('Emulation.setDeviceMetricsOverride', VIEW)
  await p.cdp('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 })
  await p.cdp('Network.enable')
  await p.cdp('Network.setCacheDisabled', { cacheDisabled: true })
  await p.cdp('Page.addScriptToEvaluateOnNewDocument', { source: STUB })
  await p.cdp('Page.navigate', { url: `${base}/${dir}/index.html` })
  await until(p, 'window.__hn && __hn.ready')
  // Nothing kept from the other page (they share the origin, so the size, as on the phone).
  await p.evaluate('localStorage.clear()')
  const first = await open(p, base, dir)
  const peek = () => p.evaluate('hn.peek()')
  let s = await peek()
  check('opens at the default size, 11.5', s.font === 11.5, `${s.font}, ${first.cols}×${first.rows}`)
  await shot(p, `${dir}-default`)

  // A pinch out, the fingers held: the text is bigger at once, nothing has gone to the server yet.
  await p.evaluate('__hn.log.length = 0; __hn.tapped = 0')
  await pinch(p, 100, 160, { lift: false })
  s = await peek()
  let log = await p.evaluate('__hn.log')
  check('a pinch makes the text bigger, live', s.font > 11.5 && s.cols < first.cols, `${s.font}, ${s.cols}×${s.rows}`)
  check('the columns stay here while the fingers are down', resizes(log).length === 0 && s.zooming, JSON.stringify(log))
  await p.cdp('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
  await wait(SETTLE / 3)
  log = await p.evaluate('__hn.log')
  check('and for a moment after they lift', resizes(log).length === 0, JSON.stringify(log))
  await until(p, '!hn.peek().zooming', 3000)
  log = await p.evaluate('__hn.log')
  const r = resizes(log)
  s = await peek()
  check('then the new size goes once, as a resize', r.length === 1 && r[0].cols === s.cols && r[0].rows === s.rows, JSON.stringify(r))
  check('nothing typed, clicked or scrolled', log.every(([k, d]) => k === 't' && JSON.parse(d).t === 'resize') && (await p.evaluate('__hn.tapped')) === 0, JSON.stringify(log))
  check('a cell is a whole number of pixels', whole(s.cellPx), `${s.cellPx} device px at ${s.font}`)
  check('the size is kept on the phone', Number(await p.evaluate('localStorage.getItem("fontSize")')) === s.font)
  await ack(p)

  // Claude Code's fullscreen view with the mouse on: two fingers still send no mouse reports.
  await p.evaluate(rx(['b' + b64('\x1b[?1049h\x1b[?1000h\x1b[?1006h\x1b[Hfullscreen')]))
  await pinch(p, 160, 120)
  await until(p, '!hn.peek().zooming', 3000)
  log = await p.evaluate('__hn.log')
  check('in the fullscreen view with the mouse on, a pinch sends only its resize', log.length === 1 && resizes(log).length === 1, JSON.stringify(log))
  await ack(p)
  await p.evaluate(rx(['b' + b64('\x1b[?1000l\x1b[?1006l\x1b[?1049l')]))

  // Limits: far out and far in.
  await pinch(p, 40, 400, { steps: 20 })
  await until(p, '!hn.peek().zooming', 3000)
  s = await peek()
  check('the largest size is about 24', s.font <= 24 && s.font >= 23 && whole(s.cellPx), `${s.font}, ${s.cols}×${s.rows}, cell ${s.cellPx}px`)
  await shot(p, `${dir}-largest`)
  await pinch(p, 120, 200)
  await until(p, '!hn.peek().zooming', 3000)
  check('and holds there', (await peek()).font === s.font)
  await ack(p)
  await pinch(p, 400, 40, { steps: 20 })
  await until(p, '!hn.peek().zooming', 3000)
  s = await peek()
  check('the smallest size is about 7', s.font >= 6.5 && s.font <= 7.5 && whole(s.cellPx), `${s.font}, ${s.cols}×${s.rows}, cell ${s.cellPx}px`)
  await shot(p, `${dir}-smallest`)
  await ack(p)

  // Typing straight after a pinch: the size goes first.
  await pinch(p, 100, 150)
  await p.evaluate('hn.text("x")')
  log = await p.evaluate('__hn.log')
  check('typing during the settle sends the size first, then the letter', log.length === 2 && JSON.parse(log[0][1]).t === 'resize' && log[1][0] === 'b' && log[1][1] === 'x', JSON.stringify(log))
  await ack(p)
  const kept = (await peek()).font

  // Kept for the next terminal opened.
  const again = await open(p, base, dir)
  s = await peek()
  check('the next page opens at the kept size', s.font === kept && again.cols === s.cols, `${s.font}, opened at ${again.cols}×${again.rows}`)

  // A single two-finger tap does nothing; a double one goes back to the default, with one resize.
  await p.evaluate('__hn.log.length = 0')
  await twoFingerTap(p)
  await wait(SETTLE + 200)
  check('a two-finger tap changes nothing', (await peek()).font === kept && (await p.evaluate('__hn.log.length')) === 0)
  await wait(500)
  await twoFingerTap(p)
  await wait(120)
  await twoFingerTap(p)
  await until(p, '!hn.peek().zooming', 3000)
  s = await peek()
  log = await p.evaluate('__hn.log')
  check('a two-finger double tap goes back to 11.5', s.font === 11.5 && s.cols === first.cols && s.rows === first.rows, `${s.font}, ${s.cols}×${s.rows}`)
  check('with one resize, and nothing typed or clicked', log.length === 1 && resizes(log).length === 1 && (await p.evaluate('__hn.tapped')) === 0, JSON.stringify(log))
  check('the default is kept', Number(await p.evaluate('localStorage.getItem("fontSize")')) === 11.5)
  await ack(p)

  // One finger still scrolls the history here, and sends nothing.
  await p.evaluate(rx(['b' + b64('\r\n' + Array.from({ length: 300 }, (_, i) => `line ${i}`).join('\r\n'))]))
  await p.evaluate('__hn.log.length = 0')
  await drag(p, 200, 200, 600)
  s = await peek()
  const back = dir === 'term' ? s.viewportY < s.baseY : s.viewportY > 0
  check('one finger still scrolls the history', back && (await p.evaluate('__hn.log.length')) === 0, `viewport ${s.viewportY}`)
  await p.close()
}

const chrome = await findChrome()
const server = await serve()
const base = `http://127.0.0.1:${server.address().port}`
const browser = await launch(chrome)
try {
  console.log(`Chromium: ${chrome}`)
  for (const dir of ['term', 'term-ghostty']) await checks(browser.url, base, dir)
  if (SHOTS) console.log(`\nPictures in ${SHOTS}`)
} finally {
  browser.done()
  server.close()
}
if (failures.length) {
  console.log(`\n${failures.length} check(s) failed`)
  process.exit(1)
}
