import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as os from 'node:os'
import * as path from 'node:path'
import * as fs from 'node:fs'
import { makeHost } from './host.ts'

test('guard: the stand-in host lives entirely under the temporary folder', () => {
  const s = makeHost()
  try {
    const tmp = fs.realpathSync(os.tmpdir())
    for (const p of [s.host.home, s.host.stateDir, s.host.agentDir, s.host.attachmentsDir, s.projects]) {
      const real = fs.realpathSync(p)
      assert.ok(real.startsWith(tmp + path.sep), `${p} is not under ${tmp}`)
      assert.ok(p.startsWith(tmp + path.sep) || p.startsWith(os.tmpdir() + path.sep), `${p} as written is not under the temporary folder`)
    }
    assert.ok(s.root.startsWith(tmp + path.sep))
  } finally {
    s.cleanup()
  }
})

test('guard: the piece never reads HOME or os.homedir', () => {
  const src = ['core.ts', 'keep-back.ts', 'headers.ts', 'contract.ts']
    .map(f => fs.readFileSync(new URL('../../src/files/' + f, import.meta.url), 'utf8'))
    .join('\n')
  assert.doesNotMatch(src, /homedir|process\.env|\bHOME\b/)
})
