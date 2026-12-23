import { test } from 'node:test'
import assert from 'node:assert/strict'
import { call, LAN } from './pairing-server.ts'
import { LAN_ON, scene } from './pairing-setup.ts'

const enc = encodeURIComponent
const NOT_FOUND = { error: { code: 'not_found', message: 'Unknown endpoint.' } }

/** The links in the page: the app's own, the button's, and the one it follows by itself (null when it follows none). */
function scriptLinks(html: string): { app: string; intent: string; auto: string | null } {
  const script = html.slice(html.indexOf('<script>'), html.indexOf('</script>'))
  const app = /var app = ("(?:[^"\\]|\\.)*");/.exec(script)
  const auto = /var auto = (null|"(?:[^"\\]|\\.)*");/.exec(script)
  const button = /<a id="open" class="btn primary" href="([^"]*)">/.exec(html)
  assert.ok(app && auto && button, 'the links are in the page')
  return { app: JSON.parse(app[1]!), intent: button[1]!.replaceAll('&amp;', '&'), auto: JSON.parse(auto[1]!) }
}

test('rule 6: on the local network the pairing page needs a live code (404 otherwise, also with no code)', async () => {
  const s = await scene(h => { h.lan = LAN_ON })
  try {
    const none = await call(s.port, 'GET', '/pair', { headers: LAN })
    assert.equal(none.status, 404)
    assert.deepEqual(none.json, NOT_FOUND)
    const wrong = await call(s.port, 'GET', '/pair?c=nope', { headers: LAN })
    assert.deepEqual(wrong.json, NOT_FOUND)
    const { code } = await s.p.startPairing()
    const ok = await call(s.port, 'GET', `/pair?c=${code}`, { headers: LAN })
    assert.equal(ok.status, 200)
    s.p.cancelPairing(code)
    const gone = await call(s.port, 'GET', `/pair?c=${code}`, { headers: LAN })
    assert.deepEqual(gone.json, NOT_FOUND)
    const { code: c2 } = await s.p.startPairing()
    s.h.clock += 10 * 60 * 1000
    const expired = await call(s.port, 'GET', `/pair?c=${c2}`, { headers: LAN })
    assert.deepEqual(expired.json, NOT_FOUND)
  } finally { await s.done() }
})

test('rule 6: the local page base is the socket local address (or advertised), never a request header; no listener port is 404', async () => {
  const s = await scene(h => { h.lan = LAN_ON })
  try {
    const { code } = await s.p.startPairing()
    const evil = { ...LAN, host: 'evil.example', 'x-forwarded-host': 'evil2.example', 'x-forwarded-proto': 'http', forwarded: 'host=evil3.example' }
    const r = await call(s.port, 'GET', `/pair?c=${code}&n=Box`, { headers: evil })
    assert.equal(r.status, 200)
    assert.ok(!r.text.includes('evil'), 'nothing from request headers reaches the page')
    const base = 'https://127.0.0.1:8443'
    const { app, intent } = scriptLinks(r.text)
    assert.ok(app.startsWith(`nebrio://pair?v=1&u=${enc(base)}&c=${code}&n=Box`))
    assert.ok(intent.includes(`S.browser_fallback_url=${enc(base + '/download/android')};end`))
    assert.ok(r.text.includes(`href="${base}/download/android"`))

    s.h.advertisedAddr = { address: '203.0.113.7', port: 443 }
    const a = await call(s.port, 'GET', `/pair?c=${code}`, { headers: evil })
    assert.ok(scriptLinks(a.text).app.startsWith(`nebrio://pair?v=1&u=${enc('https://203.0.113.7:8443')}&`))

    s.h.lan = null
    const off = await call(s.port, 'GET', `/pair?c=${code}`, { headers: LAN })
    assert.equal(off.status, 404)
    assert.deepEqual(off.json, NOT_FOUND)
  } finally { await s.done() }
})

test("rule 6: the query's own fp, lan, lp never reach the page; the server's extras only for a live code", async () => {
  const s = await scene(h => { h.lan = LAN_ON })
  try {
    const { code } = await s.p.startPairing()
    const q = `&fp=EVILFP&lan=6.6.6.6&lp=1&u=https%3A%2F%2Fevil.example`
    const ours = '&fp=AB:CD:EF&lan=192.168.1.20,fe80%3A%3A1&lp=8443'
    for (const headers of [LAN, {}]) {
      const r = await call(s.port, 'GET', `/pair?c=${code}&n=Box${q}`, { headers })
      assert.equal(r.status, 200)
      assert.ok(!r.text.includes('EVILFP') && !r.text.includes('6.6.6.6') && !r.text.includes('evil.example'))
      const { app, intent } = scriptLinks(r.text)
      assert.ok(app.endsWith(`&n=Box${ours}`), app)
      assert.ok(intent.includes(`&n=Box${ours}#Intent;scheme=nebrio;package=io.github.ljmerza.nebrio;`))
    }
    // loopback API: any code shows a page, but without the server's extras
    const r = await call(s.port, 'GET', `/pair?c=notlive&n=Box${q}`)
    assert.equal(r.status, 200)
    const { app } = scriptLinks(r.text)
    assert.equal(app, `nebrio://pair?v=1&u=${enc(`http://127.0.0.1:${s.port}`)}&c=notlive&n=Box`)
    assert.ok(!r.text.includes('AB:CD:EF'))
  } finally { await s.done() }
})

test('pairing page: loopback base is publicBase, name falls back to machineName, headers and texts', async () => {
  const s = await scene()
  try {
    const r = await call(s.port, 'GET', '/pair')
    assert.equal(r.status, 200)
    assert.equal(r.headers['content-type'], 'text/html; charset=utf-8')
    assert.equal(r.headers['cache-control'], 'no-store')
    const base = `http://127.0.0.1:${s.port}`
    const { app, intent } = scriptLinks(r.text)
    assert.equal(app, `nebrio://pair?v=1&u=${enc(base)}&c=&n=Studio`)
    assert.equal(intent, `intent://pair?v=1&u=${enc(base)}&c=&n=Studio#Intent;scheme=nebrio;package=io.github.ljmerza.nebrio;S.browser_fallback_url=${enc(base + '/download/android')};end`)
    assert.ok(r.text.includes(`var app = ${JSON.stringify(app)};`))
    assert.ok(r.text.includes('<title>Pair with Nebrio</title>'))
    assert.ok(r.text.includes('<h1>Pair with Studio.</h1>'))
    const order = ['nebrio<span>/</span>', 'Pair with Studio.', 'Open Nebrio on this phone to finish pairing.', '>Open Nebrio</a>', '>Get the app first</a>', 'If nothing happens, install the app with the second button, then scan the code again.']
    let at = -1
    for (const piece of order) {
      const i = r.text.indexOf(piece)
      assert.ok(i > at, piece)
      at = i
    }
    assert.ok(r.text.includes('#14110E') && r.text.includes('#7FFFA0') && r.text.includes('max-width: 420px'))
    const fwd = await call(s.port, 'GET', '/pair', { headers: { 'x-forwarded-host': 'relay.example', 'x-forwarded-proto': 'https' } })
    assert.ok(scriptLinks(fwd.text).app.includes(`u=${enc('https://relay.example')}`))
    const post = await call(s.port, 'POST', '/pair')
    assert.equal(post.status, 404)
  } finally { await s.done() }
})

test('rule 7: everything in the HTML outside the script is escaped; the script links are JSON literals with no raw <', async () => {
  const s = await scene()
  try {
    const name = `<script>"'&`
    const code = `"><img src=x onerror=alert(1)>`
    const r = await call(s.port, 'GET', `/pair?c=${enc(code)}&n=${enc(name)}`, { headers: { host: `x"><b>y:1` } })
    assert.equal(r.status, 200)
    assert.ok(r.text.includes('<h1>Pair with &lt;script&gt;&quot;&#39;&amp;.</h1>'))
    const script = r.text.slice(r.text.indexOf('<script>') + 8, r.text.indexOf('</script>'))
    assert.ok(!script.includes('<'), 'no raw < inside the script')
    assert.equal(r.text.split('<script>').length, 2, 'exactly one script element')
    const outside = r.text.slice(0, r.text.indexOf('<script>'))
    assert.ok(!outside.includes('<img') && !outside.includes('"><b>') && !outside.includes(`"'&`))
    const { app } = scriptLinks(r.text)
    assert.ok(app.includes(`&n=${enc(name)}`) && app.includes(`&c=${enc(code)}`))
    // the attribute links are the escaped forms
    const open = /<a id="open" class="btn primary" href="([^"]*)">/.exec(r.text)
    assert.ok(open)
    assert.ok(!open[1]!.includes('<') && !open[1]!.includes('>'))
    const get = /<a class="btn outline" href="([^"]*)">/.exec(r.text)
    assert.ok(get)
    assert.equal(get[1], 'http://x&quot;&gt;&lt;b&gt;y:1/download/android')
  } finally { await s.done() }
})

// Chrome opens no app by itself from a page reached through its certificate warning, and goes to the link's fallback: with the
// download there, whoever had the app was sent to get it (seen on Chrome 133, 2026-12-22).
test('what the page follows by itself falls back to the page, which then waits for a tap; the button falls back to the download', async () => {
  const s = await scene(h => { h.lan = LAN_ON })
  try {
    const { code } = await s.p.startPairing()
    const base = 'https://127.0.0.1:8443'
    const first = scriptLinks((await call(s.port, 'GET', `/pair?c=${code}&n=Box`, { headers: LAN })).text)
    assert.ok(first.intent.endsWith(`;S.browser_fallback_url=${enc(base + '/download/android')};end`))
    assert.ok(first.auto!.endsWith(`;S.browser_fallback_url=${enc(`${base}/pair?c=${code}&n=Box&stay=1`)};end`), first.auto!)
    assert.equal(first.auto!.split('#')[0], first.intent.split('#')[0])

    const again = await call(s.port, 'GET', `/pair?c=${code}&n=Box&stay=1`, { headers: LAN })
    assert.equal(again.status, 200)
    const held = scriptLinks(again.text)
    assert.equal(held.auto, null)
    assert.equal(held.intent, first.intent)
    assert.ok(again.text.includes('Tap <b>Open Nebrio</b> to finish pairing.'))
  } finally { await s.done() }
})
