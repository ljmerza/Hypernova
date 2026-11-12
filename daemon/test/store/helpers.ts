// Assertions that never put a secret into test output.

import assert from 'node:assert/strict'
import type { TestContext } from 'node:test'
import { makeHost, type TestHost } from './host.ts'
import { ProviderError } from '../../src/store/core.ts'

export function setup(t: TestContext, opts: { machine?: string; programming?: boolean } = {}): TestHost {
  const h = makeHost(opts)
  t.after(() => h.cleanup())
  return h
}

/** Equal secrets, compared without printing either. */
export function sameSecret(a: unknown, b: unknown, what: string): void {
  assert.ok(typeof a === 'string' && a === b, `${what}: secrets differ`)
}

/** A secret that must not appear inside some text. */
export function notInside(text: string, secret: string, what: string): void {
  assert.ok(secret.length > 0, `${what}: empty secret`)
  assert.ok(!text.includes(secret), `${what}: a secret was found where it must not be`)
}

export function refuses(f: () => unknown, status: number, code: string, message: string): void {
  let caught: unknown = null
  try {
    f()
  } catch (err) {
    caught = err
  }
  assert.ok(caught instanceof ProviderError, `expected a ProviderError ${code}, got ${caught === null ? 'no error' : String((caught as Error).name)}`)
  assert.equal(caught.status, status)
  assert.equal(caught.code, code)
  assert.equal(caught.message, message)
}
