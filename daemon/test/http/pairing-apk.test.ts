import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { mkdirSync, rmSync, utimesSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { groupedHex, openPairing } from '../../src/http/pairing.ts'
import { fakeHost } from './pairing-host.ts'
import type { FakeHost } from './pairing-host.ts'
import { call } from './pairing-server.ts'
import { scene } from './pairing-setup.ts'

function put(full: string, content: string, mtimeSec?: number): void {
  mkdirSync(dirname(full), { recursive: true })
  writeFileSync(full, content)
  if (mtimeSec !== undefined) utimesSync(full, mtimeSec, mtimeSec)
}
const sha = (s: string) => createHash('sha256').update(s).digest('hex')
const devApk = (h: FakeHost, name: string) => join(h.apkPlaces.devDir, name)

test('rule 12: the APK is found in order: own, bundled, then the newest dev build; HYPERNOVA_NO_DEV_APK skips dev', () => {
  const h = fakeHost()
  try {
    const p = openPairing(h)
    assert.equal(p.apkInfo(), null, 'a missing dev folder is none')
    put(devApk(h, 'old.apk'), 'old', 1_700_000_000)
    put(devApk(h, 'new.apk'), 'new', 1_700_000_500)
    put(devApk(h, 'newest.txt'), 'not an apk', 1_700_009_999)
    assert.equal(p.apkInfo()!.sha256, sha('new'))
    h.envVars.HYPERNOVA_NO_DEV_APK = '1'
    assert.equal(p.apkInfo(), null)
    delete h.envVars.HYPERNOVA_NO_DEV_APK
    put(h.apkPlaces.bundled, 'bundled')
    assert.equal(p.apkInfo()!.sha256, sha('bundled'))
    put(h.apkPlaces.own, 'own')
    assert.equal(p.apkInfo()!.sha256, sha('own'))
    rmSync(h.apkPlaces.own)
    assert.equal(p.apkInfo()!.sha256, sha('bundled'))
  } finally { h.cleanup() }
})

test('rule 12: appInfo comes from the .json beside the APK', () => {
  const h = fakeHost()
  try {
    const p = openPairing(h)
    assert.equal(p.appInfo(), null, 'no APK')
    put(devApk(h, 'app-release.apk'), 'apk')
    assert.equal(p.appInfo(), null, 'no json')
    const json = devApk(h, 'app-release.json')
    put(json, '{bad')
    assert.equal(p.appInfo(), null, 'bad json')
    put(json, JSON.stringify({ versionCode: '12', versionName: '1.2' }))
    assert.equal(p.appInfo(), null, 'versionCode not a number')
    put(json, JSON.stringify({ versionCode: 12 }))
    assert.deepEqual(p.appInfo(), { versionCode: 12, versionName: '' })
    put(json, JSON.stringify({ versionCode: 13, versionName: '1.3.0' }))
    assert.deepEqual(p.appInfo(), { versionCode: 13, versionName: '1.3.0' })
    assert.deepEqual(p.apkInfo(), { sha256: sha('apk'), size: 3, versionCode: 13, versionName: '1.3.0' })
    rmSync(json)
    assert.deepEqual(p.apkInfo(), { sha256: sha('apk'), size: 3, versionCode: null, versionName: null })
  } finally { h.cleanup() }
})

test("rule 12: apkInfo's hash is computed once while the file is unchanged, and again after it changes", () => {
  const h = fakeHost()
  try {
    const p = openPairing(h)
    put(h.apkPlaces.own, 'AAAA', 1_700_000_000)
    assert.equal(p.apkInfo()!.sha256, sha('AAAA'))
    // Same path, size and mtime but other bytes: the kept hash is used (proves it isn't recomputed).
    put(h.apkPlaces.own, 'BBBB', 1_700_000_000)
    assert.equal(p.apkInfo()!.sha256, sha('AAAA'))
    // A new mtime: hashed again.
    utimesSync(h.apkPlaces.own, 1_700_000_100, 1_700_000_100)
    assert.equal(p.apkInfo()!.sha256, sha('BBBB'))
    // A new size: hashed again.
    put(h.apkPlaces.own, 'CCCCC', 1_700_000_100)
    assert.equal(p.apkInfo()!.sha256, sha('CCCCC'))
    assert.equal(p.apkInfo()!.size, 5)
  } finally { h.cleanup() }
})

test('rule 12: without an APK the file route is 404 JSON no_apk and the page is a 404 HTML page', async () => {
  const s = await scene()
  try {
    const f = await call(s.port, 'GET', '/download/android/Hypernova.apk')
    assert.equal(f.status, 404)
    assert.deepEqual(f.json, { error: { code: 'no_apk', message: 'The Android app isn’t on this computer: get hypernova-client-<tag>-android.apk from https://example.invalid/releases/latest' } })
    assert.deepEqual(s.h.sent, [])
    const pg = await call(s.port, 'GET', '/download/android')
    assert.equal(pg.status, 404)
    assert.equal(pg.headers['content-type'], 'text/html; charset=utf-8')
    assert.equal(pg.headers['cache-control'], 'no-store')
    assert.ok(pg.text.includes('The Android app isn’t on this computer. Get the APK (<b>hypernova-client-v…-android.apk</b>) from <a href="https://example.invalid/releases/latest">Hypernova’s latest release</a>.'))
    assert.ok(pg.text.includes('<title>Get Hypernova</title>'))
  } finally { await s.done() }
})

test('rule 12: sendFile is given the right file, mime and name, for any method', async () => {
  const s = await scene()
  try {
    put(s.h.apkPlaces.bundled, 'bundled-bytes', 1_700_000_000)
    put(devApk(s.h, 'x.apk'), 'dev')
    for (const m of ['GET', 'HEAD']) {
      const r = await call(s.port, m, '/download/android/Hypernova.apk')
      assert.equal(r.status, 200)
    }
    assert.equal(s.h.sent.length, 2)
    assert.deepEqual(s.h.sent[0], { full: s.h.apkPlaces.bundled, size: 13, mtime: 1_700_000_000_000, mime: 'application/vnd.android.package-archive', download: true, name: 'Hypernova.apk' })
  } finally { await s.done() }
})

test('download page with an APK: version line, button, grouped checksum, warning and steps', async () => {
  const s = await scene()
  try {
    const bytes = 'x'.repeat(1572864) // 1.5 MB
    const mtime = new Date(2026, 10, 13, 14, 5).getTime() / 1000
    put(s.h.apkPlaces.own, bytes, mtime)
    let r = await call(s.port, 'POST', '/download/android')
    assert.equal(r.status, 200)
    assert.equal(r.headers['content-type'], 'text/html; charset=utf-8')
    assert.equal(r.headers['cache-control'], 'no-store')
    assert.ok(r.text.includes('Version 9.9.9 · 13 Nov, 14:05 · 1.5 MB'), 'server version without app info')
    put(join(dirname(s.h.apkPlaces.own), 'Hypernova.json'), JSON.stringify({ versionCode: 41, versionName: '2.0.1' }))
    r = await call(s.port, 'GET', '/download/android')
    assert.ok(r.text.includes('Version 2.0.1 (41) · 13 Nov, 14:05 · 1.5 MB'))
    assert.ok(r.text.includes('<title>Get Hypernova</title>'))
    assert.ok(r.text.includes('<h1>Get Hypernova for Android.</h1>'))
    assert.ok(r.text.includes('href="/download/android/Hypernova.apk" download="Hypernova.apk">Download the app</a>'))
    assert.ok(r.text.includes(`SHA-256 of the file<br>`))
    assert.ok(r.text.includes(groupedHex(sha(bytes))))
    assert.ok(r.text.includes('Opened over your own Wi‑Fi, your browser can\'t vouch for this page (the computer\'s certificate is its own), so the checksum above must be the one shown next to the code on your computer. If it isn\'t, don\'t install.'))
    assert.ok(r.text.includes('#E8B341') && r.text.includes('max-width: 440px'))
    assert.ok(r.text.includes('<li>Tap <b>Download the app</b>. If your browser asks whether to keep the file, keep it.</li>'))
    assert.ok(r.text.includes('<li>Open it from the notification, or from Files → Downloads.</li>'))
    assert.ok(r.text.includes('<li>Tap <b>Install</b>, or <b>Update</b> if Hypernova is already on this phone. The first time, Android asks to let your browser install apps: allow it, then go back.</li>'))
    assert.ok(r.text.includes('Updating keeps your pairing and settings.'))
  } finally { await s.done() }
})

test('rule 13: watchApp says nothing at start; announceApp broadcasts only a change, including to null; the stop stops the timer', async (t) => {
  t.mock.timers.enable({ apis: ['setInterval'] })
  const h = fakeHost()
  try {
    const p = openPairing(h)
    put(devApk(h, 'a.apk'), 'a')
    put(devApk(h, 'a.json'), JSON.stringify({ versionCode: 1, versionName: '1.0' }))
    const stop = p.watchApp()
    assert.deepEqual(h.broadcasts, [])
    p.announceApp()
    assert.deepEqual(h.broadcasts, [], 'unchanged: nothing')
    t.mock.timers.tick(5000)
    assert.deepEqual(h.broadcasts, [])
    put(devApk(h, 'a.json'), JSON.stringify({ versionCode: 2, versionName: '2.0' }))
    t.mock.timers.tick(4999)
    assert.deepEqual(h.broadcasts, [], 'not before 5 s')
    t.mock.timers.tick(1)
    assert.deepEqual(h.broadcasts, [{ topic: 'latest_apk.changed', latestApk: { build: 2, release: '2.0' } }])
    t.mock.timers.tick(5000)
    assert.equal(h.broadcasts.length, 1)
    rmSync(devApk(h, 'a.apk'))
    t.mock.timers.tick(5000)
    assert.deepEqual(h.broadcasts.at(-1), { topic: 'latest_apk.changed', latestApk: null })
    assert.equal(h.broadcasts.length, 2)
    stop()
    put(devApk(h, 'a.apk'), 'a')
    t.mock.timers.tick(20000)
    assert.equal(h.broadcasts.length, 2, 'stopped')
    p.announceApp()
    assert.deepEqual(h.broadcasts.at(-1), { topic: 'latest_apk.changed', latestApk: { build: 2, release: '2.0' } })
    p.announceApp()
    assert.equal(h.broadcasts.length, 3)
  } finally { h.cleanup() }
})

test("rule 13: watchApp's timer doesn't keep the process alive", () => {
  const h = fakeHost()
  const real = globalThis.setInterval
  let unrefd = false
  globalThis.setInterval = ((fn: () => void, ms: number) => {
    const t = real(fn, ms)
    const orig = t.unref.bind(t)
    t.unref = () => { unrefd = true; return orig() }
    return t
  }) as typeof setInterval
  try {
    const stop = openPairing(h).watchApp()
    assert.ok(unrefd)
    stop()
  } finally {
    globalThis.setInterval = real
    h.cleanup()
  }
})
