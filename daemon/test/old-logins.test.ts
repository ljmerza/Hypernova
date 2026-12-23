// The copies of sign-ins that versions 1.12 to 2.0.1 kept go at the start, and nothing else does (src/old-logins.ts).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { dropKeptLogins } from '../src/old-logins.ts'

function place(): string {
  const dir = mkdtempSync(join(tmpdir(), 'nb-oldlogins-'))
  mkdirSync(join(dir, 'claude'))
  writeFileSync(join(dir, 'claude', '.credentials.json'), 'IN USE')
  return dir
}

test('the folder of copies is removed whole, once, and no word of a sign-in is logged', () => {
  const dir = place()
  try {
    mkdirSync(join(dir, 'logins', 'claude'), { recursive: true })
    writeFileSync(join(dir, 'logins', 'claude', 'a1.json'), 'SECRET-COPY')
    const said: unknown[] = []
    assert.equal(dropKeptLogins(join(dir, 'logins'), (...p) => said.push(...p)), true)
    assert.equal(existsSync(join(dir, 'logins')), false)
    assert.equal(readFileSync(join(dir, 'claude', '.credentials.json'), 'utf8'), 'IN USE')
    assert.equal(said.length, 1)
    assert.ok(!String(said[0]).includes('SECRET-COPY'))
    assert.equal(dropKeptLogins(join(dir, 'logins'), (...p) => said.push(...p)), false)
    assert.equal(said.length, 1, 'nothing there: nothing said')
  } finally { rmSync(dir, { recursive: true, force: true }) }
})

test('a link in its place goes, and what it leads to stays', () => {
  const dir = place()
  try {
    symlinkSync(join(dir, 'claude'), join(dir, 'logins'))
    assert.equal(dropKeptLogins(join(dir, 'logins'), () => {}), true)
    assert.equal(existsSync(join(dir, 'logins')), false)
    assert.equal(readFileSync(join(dir, 'claude', '.credentials.json'), 'utf8'), 'IN USE')
  } finally { rmSync(dir, { recursive: true, force: true }) }
})
