import { test } from 'node:test'
import assert from 'node:assert/strict'
import { lstatSync, readlinkSync } from 'node:fs'
import { hostname } from 'node:os'
import { createHash } from 'node:crypto'
import { withSandbox } from './helpers.ts'

test('randomToken: length for 18 and 32 bytes, URL-safe alphabet, two differ', () =>
  withSandbox((s) => {
    const r = s.run<string[]>(`return [u.freshToken(), u.freshToken(), u.freshToken(18), u.freshToken(32)]`)
    assert.equal(r[0]!.length, 43) // 32 bytes, base64url without padding
    assert.equal(r[2]!.length, 24)
    assert.equal(r[3]!.length, 43)
    for (const t of r) assert.match(t, /^[A-Za-z0-9_-]+$/)
    assert.notEqual(r[0], r[1])
  }))

test('sha256: known vectors', () =>
  withSandbox((s) => {
    const r = s.run<string[]>(`return [u.contentHash('abc'), u.contentHash(''), u.contentHash('é')]`)
    assert.equal(r[0], 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad')
    assert.equal(r[1], 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855')
    assert.equal(r[2], createHash('sha256').update(Buffer.from('é', 'utf8')).digest('hex'), 'UTF-8 bytes')
  }))

test('safeEqual: equal, unequal, different lengths, non-ASCII', () =>
  withSandbox((s) => {
    const r = s.run<boolean[]>(`return [
      u.sameSecret('secret', 'secret'),
      u.sameSecret('secret', 'secreT'),
      u.sameSecret('secret', 'secrets'),
      u.sameSecret('', ''),
      u.sameSecret('héllo', 'héllo'),
      u.sameSecret('é', 'e\\u0301'),
      u.sameSecret('é', 'ab'),
      u.sameSecret('ü', 'ö'),
    ]`)
    assert.deepEqual(r, [true, false, false, true, true, false, false, false])
  }))

test('trimText: null, at, below and over the limit', () =>
  withSandbox((s) => {
    const r = s.run<unknown[]>(`return [
      u.clipText(null, 5), u.clipText(undefined, 5), u.clipText('abcde', 5), u.clipText('abc', 5),
      u.clipText('abcdef', 5), u.clipText('', 0),
    ]`)
    assert.deepEqual(r, [null, null, 'abcde', 'abc', 'abcd…', ''])
    assert.equal((r[4] as string).length, 5)
  }))

test('tail: at, below and over the limit, default 65536', () =>
  withSandbox((s) => {
    const r = s.run<unknown[]>(`
      const big = 'a'.repeat(70000) + 'END'
      const t = u.tail(big)
      const exact = 'b'.repeat(65536)
      return [u.tail('abcde', 5), u.tail('abc', 5), u.tail('abcdef', 3), t.length, t.slice(0, 2), t.endsWith('END'), u.tail(exact) === exact]
    `)
    assert.deepEqual(r, ['abcde', 'abc', '…\ndef', 65538, '…\n', true, true])
  }))

test('projectSlug: everything but ASCII letters and digits becomes -', () =>
  withSandbox((s) => {
    const r = s.run<string[]>(`return [u.workspaceSlug('/home/ada/my.app'), u.workspaceSlug('/Users/x/Proj_1 é'), u.workspaceSlug('')]`)
    assert.deepEqual(r, ['-home-ada-my-app', '-Users-x-Proj-1--', ''])
  }))

test('projectNameOf: Home, trailing slashes on either side, /, a sibling sharing the prefix, default home from HOME', () =>
  withSandbox((s) => {
    const r = s.run<string[]>(`return [
      u.workspaceNameOf('/Users/you', '/Users/you'),
      u.workspaceNameOf('/Users/you/', '/Users/you'),
      u.workspaceNameOf('/Users/you', '/Users/you//'),
      u.workspaceNameOf('/Users/you/code/app', '/Users/you'),
      u.workspaceNameOf('/Users/you/code/app/', '/Users/you'),
      u.workspaceNameOf('/', '/Users/you'),
      u.workspaceNameOf('/Users/you-old', '/Users/you'),
      u.workspaceNameOf('/Users/you', ''),
      u.workspaceNameOf(process.env.HOME),
      u.workspaceNameOf(process.env.HOME + '/proj'),
      (() => { const h = process.env.HOME; process.env.HOME = '/elsewhere'; const a = [u.workspaceNameOf('/elsewhere/'), u.workspaceNameOf(h)]; process.env.HOME = h; return a })(),
    ]`)
    assert.deepEqual(r, ['Home', 'Home', 'Home', 'app', 'app', '', 'you-old', 'you', 'Home', 'proj', ['Home', 'home']])
  }))

test('sleep: resolves after about the time asked', () =>
  withSandbox((s) => {
    const ms = s.run<number>(`const t = Date.now(); await u.sleep(120); return Date.now() - t`)
    assert.ok(ms >= 100 && ms < 2000, String(ms))
  }))

const localtimeZone = (): string | null => {
  try {
    if (!lstatSync('/etc/localtime').isSymbolicLink()) return null
    return /zoneinfo\/(.+)$/.exec(readlinkSync('/etc/localtime'))?.[1] ?? null
  } catch {
    return null
  }
}

test('systemZone: a name Intl accepts', () =>
  withSandbox((s) => {
    const r = s.run<{ zone: string; ok: boolean }>(`
      const zone = u.localZone()
      let ok = true
      try { new Intl.DateTimeFormat('en-US', { timeZone: zone }) } catch { ok = false }
      return { zone, ok }
    `)
    assert.equal(typeof r.zone, 'string')
    assert.ok(r.zone.length > 0)
    assert.ok(r.ok, r.zone)
  }))

test('systemZone: the starting zone when /etc/localtime names none', { skip: localtimeZone() !== null ? `this machine's /etc/localtime names ${localtimeZone()}, which wins` : false }, () =>
  withSandbox((s) => {
    assert.equal(s.run(`return u.localZone()`, { env: { TZ: 'Not/AZone' } }), 'UTC', 'a bogus TZ gives UTC')
    assert.equal(s.run(`return u.localZone()`, { env: { TZ: 'Asia/Tokyo' } }), 'Asia/Tokyo', 'a real TZ is kept')
  }))

test('macName: the host name on Linux, and the same within a minute', { skip: process.platform === 'darwin' ? 'Linux behaviour' : false }, () =>
  withSandbox((s) => {
    const r = s.run<string[]>(`
      const os2 = await import('node:os')
      const first = u.computerName()
      const again = u.computerName()
      return [first, again, os2.hostname()]
    `)
    assert.equal(r[0], hostname())
    assert.equal(r[0], r[2])
    assert.equal(r[1], r[0])
  }))
