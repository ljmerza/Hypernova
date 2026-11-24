import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, readdirSync, utimesSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { chunks, setup } from './helpers.ts'

const DAY = 24 * 60 * 60 * 1000

function age(p: string, days: number) {
  const t = new Date(Date.now() - days * DAY)
  utimesSync(p, t, t)
}

test('old folders go, new ones and kept ones stay', async () => {
  const { a, dir, logs } = setup()
  const { reapAttachments } = a
  const old = await a.saveAttachment('old.png', chunks('1'))
  const fresh = await a.saveAttachment('new.png', chunks('2'))
  const kept = await a.saveAttachment('kept.png', chunks('3'))
  const almost = await a.saveAttachment('almost.png', chunks('4'))
  age(path.dirname(old.location), 31)
  age(path.dirname(kept.location), 45)
  age(path.dirname(almost.location), 29)
  // a stray file directly in the folder is not an upload folder
  writeFileSync(path.join(dir, 'stray'), '')
  age(path.join(dir, 'stray'), 90)
  reapAttachments([kept.location])
  assert.equal(existsSync(path.dirname(old.location)), false)
  assert.equal(existsSync(fresh.location), true)
  assert.equal(existsSync(kept.location), true)
  assert.equal(existsSync(almost.location), true)
  assert.equal(existsSync(path.join(dir, 'stray')), true)
  assert.deepEqual(logs, [['removed 1 old attachment']])
})

test('a kept path by its real path keeps its folder too; two removed are plural', async () => {
  const { a, logs } = setup()
  const ups = await Promise.all(['a', 'b', 'c'].map((n) => a.saveAttachment(n, chunks(n))))
  for (const u of ups) age(path.dirname(u.location), 40)
  const real = a.attachmentFile(ups[2]!.location)!
  a.reapAttachments([real])
  assert.equal(existsSync(ups[0]!.location), false)
  assert.equal(existsSync(ups[1]!.location), false)
  assert.equal(existsSync(ups[2]!.location), true)
  assert.deepEqual(logs, [['removed 2 old attachments']])
})

test('nothing old: nothing removed, nothing logged', async () => {
  const { a, logs } = setup()
  const up = await a.saveAttachment('x', chunks('x'))
  a.reapAttachments()
  assert.equal(existsSync(up.location), true)
  assert.deepEqual(logs, [])
})

test('a missing attachments folder: nothing', () => {
  const { a, logs } = setup()
  const { reapAttachments } = a
  assert.doesNotThrow(() => reapAttachments())
  assert.doesNotThrow(() => reapAttachments(['/nowhere/x']))
  assert.deepEqual(logs, [])
})

test('something that can\'t be removed is skipped, the rest still go', { skip: process.getuid?.() === 0 ? 'root can remove anything' : false }, async () => {
  const { a, dir, logs } = setup()
  const stuck = await a.saveAttachment('s', chunks('s'))
  const other = await a.saveAttachment('o', chunks('o'))
  const { chmodSync } = await import('node:fs')
  const stuckFolder = path.dirname(stuck.location)
  // a sub-folder that can't be emptied
  const locked = path.join(stuckFolder, 'locked')
  mkdirSync(locked)
  writeFileSync(path.join(locked, 'f'), '')
  chmodSync(locked, 0o500)
  age(stuckFolder, 40)
  age(path.dirname(other.location), 40)
  try {
    assert.doesNotThrow(() => a.reapAttachments())
    assert.equal(existsSync(path.join(locked, 'f')), true)
    assert.equal(existsSync(other.location), false)
    assert.deepEqual(logs, [['removed 1 old attachment']])
  } finally {
    chmodSync(locked, 0o700)
  }
  assert.ok(readdirSync(dir).length >= 1)
})
