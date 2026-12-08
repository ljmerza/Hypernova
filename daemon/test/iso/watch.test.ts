// The disk watch (docs/SECURITY-MODEL.md, "Isolated sessions", "Disk watch"): bytes, inodes and the free-space floor.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { limitsFromEnv, overLimit, startWatch } from '../../src/iso/watch.ts'

const roomy = { bytes: 64 * 1024 * 1024, inodes: 1000, floorBytes: 0, floorInodes: 0 }

test('limits: defaults, and the environment’s when set', () => {
  assert.deepEqual(limitsFromEnv({}), { bytes: 4096 * 1048576, inodes: 200_000, floorBytes: 50 * 1024 * 1048576, floorInodes: 100_000 })
  assert.equal(limitsFromEnv({ HYPERNOVA_ISO_DISK_MB: '1' }).bytes, 1048576)
  assert.equal(limitsFromEnv({ HYPERNOVA_ISO_DISK_MB: '-1' }).bytes, 4096 * 1048576, 'nonsense ignored')
})

test('bytes, inodes and the floor each stop a session', () => {
  const d = mkdtempSync(join(tmpdir(), 'iso-watch-'))
  assert.equal(overLimit(d, [], roomy), null)
  writeFileSync(join(d, 'big'), Buffer.alloc(2 * 1024 * 1024))
  assert.equal(overLimit(d, [], { ...roomy, bytes: 1024 * 1024 }), 'too_much_disk')
  for (let i = 0; i < 20; i++) mkdirSync(join(d, `f${i}`))
  assert.equal(overLimit(d, [], { ...roomy, inodes: 10 }), 'too_many_files')
  assert.equal(overLimit(d, [d], { ...roomy, floorBytes: Number.MAX_SAFE_INTEGER }), 'disk_nearly_full')
})

test('the watch calls stop once, within a poll or two', async () => {
  const d = mkdtempSync(join(tmpdir(), 'iso-watch-'))
  const why: string[] = []
  const end = startWatch({ runDir: d, writable: [], limits: { ...roomy, bytes: 1024 * 1024 }, every: 50, stop: (w) => why.push(w) })
  writeFileSync(join(d, 'fill'), Buffer.alloc(3 * 1024 * 1024))
  await new Promise((r) => setTimeout(r, 300))
  end()
  assert.deepEqual(why, ['too_much_disk'])
})
