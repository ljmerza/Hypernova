// WSL 2's networking mode (SPEC.md, Part 2). Type-checks here; runs where ../src/platform.ts is real.

import assert from 'node:assert/strict'
import { describe, test } from 'node:test'
import { windowsNetMode } from '../src/platform.ts'

/** An `ask` that answers `answer` (or throws it, when it's an Error) and counts its calls. */
function asker(answer: string | null | Error): { ask: () => string | null; calls: () => number } {
  let calls = 0
  return {
    ask: () => {
      calls++
      if (answer instanceof Error) throw answer
      return answer
    },
    calls: () => calls,
  }
}

/** An `ask` that must not be called. */
const mustNotAsk = (): string | null => {
  throw new Error('ask was called although HYPERNOVA_WSL_NETWORKING was set')
}

describe('wslNetworking', () => {
  test('HYPERNOVA_WSL_NETWORKING, when set and not empty, is the answer and ask is not called', () => {
    assert.equal(windowsNetMode({ HYPERNOVA_WSL_NETWORKING: 'mirrored' }, mustNotAsk), 'mirrored')
    assert.equal(windowsNetMode({ HYPERNOVA_WSL_NETWORKING: 'nat' }, mustNotAsk), 'nat')
    const a = asker('nat')
    assert.equal(windowsNetMode({ HYPERNOVA_WSL_NETWORKING: 'mirrored' }, a.ask), 'mirrored')
    assert.equal(a.calls(), 0, 'ask was called although HYPERNOVA_WSL_NETWORKING was set')
  })

  test('HYPERNOVA_WSL_NETWORKING is trimmed and lower-cased like any answer', () => {
    assert.equal(windowsNetMode({ HYPERNOVA_WSL_NETWORKING: '  Mirrored\n' }, mustNotAsk), 'mirrored')
    assert.equal(windowsNetMode({ HYPERNOVA_WSL_NETWORKING: 'NAT' }, mustNotAsk), 'nat')
  })

  test('HYPERNOVA_WSL_NETWORKING that is not one word gives null, not ask\'s answer', () => {
    const a = asker('nat')
    assert.equal(windowsNetMode({ HYPERNOVA_WSL_NETWORKING: 'not a mode' }, a.ask), null)
    assert.equal(windowsNetMode({ HYPERNOVA_WSL_NETWORKING: 'nat2' }, a.ask), null)
  })

  test('HYPERNOVA_WSL_NETWORKING empty or unset: ask gives the answer', () => {
    const empty = asker('mirrored')
    assert.equal(windowsNetMode({ HYPERNOVA_WSL_NETWORKING: '' }, empty.ask), 'mirrored')
    assert.equal(empty.calls(), 1)
    const unset = asker('nat')
    assert.equal(windowsNetMode({}, unset.ask), 'nat')
    assert.equal(unset.calls(), 1)
    const other = asker('nat')
    assert.equal(windowsNetMode({ WSL_DISTRO_NAME: 'Ubuntu', PATH: '/usr/bin:/bin' }, other.ask), 'nat')
    assert.equal(other.calls(), 1)
  })

  test('a mode name with a line ending is trimmed', () => {
    assert.equal(windowsNetMode({}, asker('nat\n').ask), 'nat')
    assert.equal(windowsNetMode({}, asker('mirrored\r\n').ask), 'mirrored')
    assert.equal(windowsNetMode({}, asker('  \tmirrored  \n\n').ask), 'mirrored')
  })

  test('a mode name in capitals is lower-cased', () => {
    assert.equal(windowsNetMode({}, asker('NAT').ask), 'nat')
    assert.equal(windowsNetMode({}, asker('Mirrored\n').ask), 'mirrored')
    assert.equal(windowsNetMode({}, asker('MiRrOrEd').ask), 'mirrored')
  })

  test('a mode name the server does not know passes through, lower-cased', () => {
    assert.equal(windowsNetMode({}, asker('virtioproxy\n').ask), 'virtioproxy')
    assert.equal(windowsNetMode({}, asker('VirtioProxy').ask), 'virtioproxy')
    assert.equal(windowsNetMode({}, asker('bridged').ask), 'bridged')
    assert.equal(windowsNetMode({}, asker('none').ask), 'none')
    assert.equal(windowsNetMode({ HYPERNOVA_WSL_NETWORKING: 'Futuremode' }, mustNotAsk), 'futuremode')
  })

  test('a sentence (an older wslinfo\'s error message) is null', () => {
    assert.equal(windowsNetMode({}, asker('Invalid command line argument: --networking-mode\n').ask), null)
    assert.equal(windowsNetMode({}, asker('wslinfo: unknown option\n').ask), null)
    assert.equal(windowsNetMode({}, asker('nat mirrored').ask), null)
    assert.equal(windowsNetMode({}, asker('Error code: Wsl/Service/E_UNEXPECTED').ask), null)
  })

  test('a word with digits or punctuation is null', () => {
    for (const text of ['nat2', 'v2', 'mirrored.', 'nat!', 'virtio-proxy', 'virtio_proxy', 'nat:', '"nat"', '123']) {
      assert.equal(windowsNetMode({}, asker(text).ask), null, `for ${JSON.stringify(text)}`)
    }
  })

  test('no answer (null), an empty one, or only white space is null', () => {
    assert.equal(windowsNetMode({}, asker(null).ask), null)
    assert.equal(windowsNetMode({}, asker('').ask), null)
    assert.equal(windowsNetMode({}, asker('\n').ask), null)
    assert.equal(windowsNetMode({}, asker('  \r\n\t').ask), null)
  })

  test('ask throwing counts as no answer: null, not an exception', () => {
    const a = asker(new Error('spawnSync wslinfo ENOENT'))
    assert.equal(windowsNetMode({}, a.ask), null)
    assert.equal(a.calls(), 1)
    assert.equal(
      windowsNetMode({ HYPERNOVA_WSL_NETWORKING: '' }, () => {
        throw new TypeError('not a string')
      }),
      null,
    )
  })
})
