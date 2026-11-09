import { test } from 'node:test'
import assert from 'node:assert/strict'
import { cmdPair, makeQrCode, qrTextLines } from '../../src/cli/core/index.ts'
import { kit } from './setup-kit.ts'

const CODE = 'tt_TESTONLYCODE0000'
const LINK = `hypernova://pair?v=1&u=http%3A%2F%2F127.0.0.1%3A47321&c=${CODE}&n=box`

function pairAnswer(o: { lan?: boolean; link?: string; download?: string; inMs?: number } = {}) {
  return {
    link: o.link ?? LINK,
    appLink: `https://example.invalid/pair?c=${CODE}${o.lan === false ? '' : '&lan=192.168.1.20%3A47323'}`,
    ...(o.download ? { download: o.download } : {}),
    expiresAt: Date.now() + (o.inMs ?? 10 * 60 * 1000),
  }
}

function hhmm(ms: number): string {
  const d = new Date(ms)
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

test('pair: the daemon isn’t running', async (t) => {
  const k = await kit(t, { daemon: false })
  assert.equal(await cmdPair(k.m, k.host, {}, []), 1)
  assert.deepEqual(k.tools.lines, ['  ✗ The daemon isn’t running.', '      systemctl --user start hypernova   (or hypernova run), then hypernova pair'])
  const mac = await kit(t, { daemon: false, os: 'darwin' })
  await cmdPair(mac.m, mac.host, {}, [])
  assert.equal(mac.tools.lines[1], '      launchctl kickstart gui/501/dev.hypernova.daemon   (or hypernova run), then hypernova pair')
})

test('pair: the daemon can’t make a code', async (t) => {
  const k = await kit(t)
  k.d!.fail.set('POST /local/pair/start', { status: 429, body: { error: { code: 'busy', message: 'Too many codes at once.' } } })
  assert.equal(await cmdPair(k.m, k.host, {}, []), 1)
  assert.deepEqual(k.tools.lines, ['  ✗ The daemon couldn’t make a pairing code.', '      Too many codes at once.'])
})

test('pair --no-wait: the code, the link and the expiry', async (t) => {
  const k = await kit(t)
  const answer = pairAnswer()
  k.d!.pairAnswer = answer
  assert.equal(await cmdPair(k.m, k.host, { 'no-wait': true }, []), 0)
  const qr = qrTextLines(makeQrCode(LINK, 'M'), { quiet: 2, ansi: false }).map((l) => `  ${l}`)
  assert.deepEqual(k.tools.lines, [
    '',
    ...qr,
    '',
    'On the phone, open Hypernova and tap Scan, on this network or over your VPN into it.',
    'To paste instead, in Hypernova (Paste pairing link) or on a computer:',
    `  ${LINK}`,
    `It works once, for 10 minutes (until ${hhmm(answer.expiresAt)}).`,
  ])
  assert.deepEqual(k.d!.requests.filter((r) => r.port === 'local').map((r) => `${r.method} ${r.url}`), ['GET /v1/health', 'GET /local/devices', 'POST /local/pair/start'])
  assert.deepEqual(k.d!.requests.find((r) => r.url === '/local/pair/start')!.body, {})
})

test('pair: the link appears only on its own line, never elsewhere', async (t) => {
  const k = await kit(t)
  k.d!.pairAnswer = pairAnswer()
  await cmdPair(k.m, k.host, { 'no-wait': true, 'no-qr': true }, [])
  const withCode = k.tools.lines.filter((l) => l.includes(CODE))
  assert.deepEqual(withCode, [`  ${LINK}`])
  assert.ok(!k.tools.lines.includes(LINK))
})

test('pair: an https link adds the camera line; --no-qr draws nothing', async (t) => {
  const k = await kit(t)
  const link = `https://box.example.invalid:47323/p#${CODE}`
  k.d!.pairAnswer = pairAnswer({ link })
  await cmdPair(k.m, k.host, { 'no-wait': true }, [])
  assert.ok(k.tools.lines.includes('Or use the phone’s own camera: the browser warns once about this server’s certificate (Advanced, then Proceed), and the page opens Hypernova, which asks first.'))

  const n = await kit(t)
  n.d!.pairAnswer = pairAnswer({ link })
  await cmdPair(n.m, n.host, { 'no-wait': true, 'no-qr': true }, [])
  assert.deepEqual(n.tools.lines.slice(0, 2), ['', 'To paste instead, in Hypernova (Paste pairing link) or on a computer:'])
  assert.ok(!n.text().includes('tap Scan'))
})

test('pair: a terminal too narrow for the code', async (t) => {
  const k = await kit(t, { columns: 40, given: { terminal: true } })
  k.d!.pairAnswer = pairAnswer()
  await cmdPair(k.m, k.host, { 'no-wait': true }, [])
  const need = makeQrCode(LINK, 'M').size + 6
  assert.deepEqual(k.tools.lines.slice(0, 4), [
    '',
    `This window is 40 columns wide; the code needs ${need}. Widen it (or zoom out) to scan it, or paste the link below.`,
    '',
    'To paste instead, in Hypernova (Paste pairing link) or on a computer:',
  ])
})

test('pair: a wide terminal draws the code in colour', async (t) => {
  const k = await kit(t, { columns: 200, given: { terminal: true } })
  k.d!.pairAnswer = pairAnswer()
  await cmdPair(k.m, k.host, { 'no-wait': true }, [])
  assert.ok(k.tools.lines[1].startsWith('  \x1b[38;5;16;48;5;231m'))
})

test('pair: the local route off', async (t) => {
  const k = await kit(t)
  k.d!.pairAnswer = pairAnswer({ lan: false })
  await cmdPair(k.m, k.host, { 'no-wait': true, 'no-qr': true }, [])
  assert.deepEqual(k.tools.lines.slice(0, 4), [
    '',
    '  ! The local network route is off, so a phone has no way in yet.',
    '      hypernova lan on   (only on a network you trust)',
    '',
  ])
})

test('pair under WSL: the NAT warning, and the mirrored note', async (t) => {
  const wsl = { version: 2 as const, systemdRunning: true, container: false, distroName: 'Ubuntu' }
  const k = await kit(t, { given: { wsl }, env: { HYPERNOVA_WSL_NETWORKING: 'nat' } })
  k.d!.pairAnswer = pairAnswer()
  await cmdPair(k.m, k.host, { 'no-wait': true, 'no-qr': true }, [])
  assert.deepEqual(k.tools.lines.slice(0, 4), [
    '',
    '  ! WSL on Windows: WSL’s NAT network keeps this PC off the phone’s Wi‑Fi, so this code has no way in.',
    '      Mirrored networking on Windows 11 (docs/INSTALL.md, “Windows (experimental)”)',
    '',
  ])

  const mir = await kit(t, { given: { wsl }, env: { HYPERNOVA_WSL_NETWORKING: 'mirrored' } })
  mir.d!.pairAnswer = pairAnswer()
  await cmdPair(mir.m, mir.host, { 'no-wait': true, 'no-qr': true }, [])
  assert.deepEqual(mir.tools.lines.slice(0, 3), [
    '',
    '  · WSL’s mirrored networking: a phone on the same Wi‑Fi can pair directly once Windows’ Hyper-V firewall lets port 47323 in (hypernova doctor has the command).',
    '',
  ])

  const mirNoLan = await kit(t, { given: { wsl }, env: { HYPERNOVA_WSL_NETWORKING: 'mirrored' } })
  mirNoLan.d!.pairAnswer = pairAnswer({ lan: false })
  await cmdPair(mirNoLan.m, mirNoLan.host, { 'no-wait': true, 'no-qr': true }, [])
  assert.equal(mirNoLan.tools.lines[1], '  ! The local network route is off, so a phone has no way in yet.')
})

test('pair: the app download line', async (t) => {
  const noApk = await kit(t, { status: { apk: null } })
  noApk.d!.pairAnswer = pairAnswer({ download: 'http://192.168.1.20:47323/app.apk' })
  await cmdPair(noApk.m, noApk.host, { 'no-wait': true, 'no-qr': true }, [])
  assert.deepEqual(noApk.tools.lines.slice(1, 3), ['The app, if the phone doesn’t have it yet: hypernova-client-<tag>-android.apk from https://example.invalid/releases', ''])
  assert.ok(noApk.tools.lines[1].includes('hypernova-client-<tag>-android.apk'))
  assert.ok(!noApk.tools.lines[1].includes(noApk.host.version), 'the host’s own version is not in the file name')

  const apk = await kit(t, { status: { apk: { version: '1' } } })
  apk.d!.pairAnswer = pairAnswer({ download: 'http://192.168.1.20:47323/app.apk' })
  await cmdPair(apk.m, apk.host, { 'no-wait': true, 'no-qr': true }, [])
  assert.deepEqual(apk.tools.lines.slice(1, 3), ['The app, if the phone doesn’t have it yet: http://192.168.1.20:47323/app.apk', ''])

  const emu = await kit(t, { status: {} })
  emu.d!.pairAnswer = pairAnswer({ download: 'http://10.0.2.2:47323/app.apk' })
  await cmdPair(emu.m, emu.host, { 'no-wait': true, 'no-qr': true }, [])
  assert.ok(!emu.text().includes('The app, if'))
})

test('pair: waits for the phone and names it', async (t) => {
  const k = await kit(t)
  k.d!.devices = [{ id: 'old', name: 'Old phone' }]
  k.d!.pairAnswer = pairAnswer({ inMs: 5000 })
  let polls = 0
  const original = k.d!.devices
  k.d!.fail.clear()
  const timer = setInterval(() => {
    polls++
    if (polls === 3) k.d!.devices = [...original, { id: 'new', name: 'Pixel', model: 'Pixel 9' }]
  }, 30)
  t.after(() => clearInterval(timer))
  assert.equal(await cmdPair(k.m, k.host, { 'no-qr': true }, []), 0)
  const out = k.tools.lines
  assert.deepEqual(out.slice(-3), ['', 'Waiting for the phone… (Ctrl+C to stop; the code stays good until it runs out)', '  ✓ Paired with Pixel (Pixel 9).'])
})

test('pair: a device without a model, and errors while polling are ignored', async (t) => {
  const k = await kit(t)
  k.d!.pairAnswer = pairAnswer({ inMs: 5000 })
  let n = 0
  const timer = setInterval(() => {
    n++
    if (n === 2) k.d!.fail.set('GET /local/devices', { status: 500 })
    if (n === 5) { k.d!.fail.delete('GET /local/devices'); k.d!.devices = [{ id: 'p2', name: 'Tablet' }] }
  }, 30)
  t.after(() => clearInterval(timer))
  assert.equal(await cmdPair(k.m, k.host, { 'no-qr': true }, []), 0)
  assert.equal(k.tools.lines.at(-1), '  ✓ Paired with Tablet.')
})

test('pair: the code runs out', async (t) => {
  const k = await kit(t)
  k.d!.pairAnswer = pairAnswer({ inMs: 150 })
  assert.equal(await cmdPair(k.m, k.host, { 'no-qr': true }, []), 1)
  assert.ok(k.tools.lines.includes(`It works once, for 1 minutes (until ${hhmm(k.d!.pairAnswer.expiresAt)}).`), k.text())
  assert.deepEqual(k.tools.lines.slice(-2), ['  ! The code ran out before a phone used it.', '      hypernova pair makes a new one.'])
  assert.ok(k.d!.requests.filter((r) => r.url === '/local/devices').length >= 2)
})
