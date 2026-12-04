// R24: choosing Node.js for a Mac.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { chooseNodeRelease } from '../../src/cli/core/index.ts'

const BASE = 'https://mirror.example.test/node-dist'

const INDEX = [
  { version: 'v26.13.0', files: ['linux-arm64', 'linux-x64', 'osx-arm64-tar', 'osx-x64-tar', 'osx-arm64-pkg', 'osx-x64-pkg'] },
  { version: 'v25.9.1', files: ['linux-arm64', 'linux-x64', 'osx-arm64-tar', 'osx-x64-tar'] },
  // The newest 24 has macOS's tarball for arm64 only; x64 has just the installer.
  { version: 'v24.24.1', files: ['linux-arm64', 'linux-x64', 'osx-arm64-tar', 'osx-arm64-pkg', 'osx-x64-pkg', 'win-x64-zip'] },
  { version: 'v24.23.4', files: ['linux-arm64', 'linux-x64', 'osx-arm64-tar', 'osx-x64-tar', 'osx-arm64-pkg', 'osx-x64-pkg'] },
  // Below the security floor: never chosen, even though it has everything.
  { version: 'v24.21.0', files: ['linux-arm64', 'linux-x64', 'osx-arm64-tar', 'osx-x64-tar'] },
  { version: 'v22.20.0', files: ['linux-x64', 'osx-arm64-tar', 'osx-x64-tar'] },
]

test('R24: a Mac on arm64 gets the newest serviceable 24 with an arm64 macOS tarball', () => {
  assert.deepEqual(chooseNodeRelease(INDEX, 'arm64', 24, BASE, 'darwin'), {
    version: 'v24.24.1', file: 'node-v24.24.1-darwin-arm64.tar.gz', url: `${BASE}/v24.24.1/node-v24.24.1-darwin-arm64.tar.gz`,
  })
})

test('R24: a Mac on x64 skips a release that has only the x64 installer', () => {
  assert.deepEqual(chooseNodeRelease(INDEX, 'x64', 24, BASE, 'darwin'), {
    version: 'v24.23.4', file: 'node-v24.23.4-darwin-x64.tar.gz', url: `${BASE}/v24.23.4/node-v24.23.4-darwin-x64.tar.gz`,
  })
})

test('R24: releases with only macOS installers give a Mac nothing', () => {
  const pkgOnly = [
    { version: 'v24.24.1', files: ['linux-x64', 'linux-arm64', 'osx-arm64-pkg', 'osx-x64-pkg'] },
    { version: 'v24.23.4', files: ['linux-x64', 'osx-arm64-pkg', 'osx-x64-pkg'] },
  ]
  assert.equal(chooseNodeRelease(pkgOnly, 'arm64', 24, BASE, 'darwin'), null)
  assert.equal(chooseNodeRelease(pkgOnly, 'x64', 24, BASE, 'darwin'), null)
  assert.deepEqual(chooseNodeRelease(pkgOnly, 'x64', 24, BASE), {
    version: 'v24.24.1', file: 'node-v24.24.1-linux-x64.tar.gz', url: `${BASE}/v24.24.1/node-v24.24.1-linux-x64.tar.gz`,
  })
})

test('R24: Linux, with no os given, still gets the Linux tarball', () => {
  assert.deepEqual(chooseNodeRelease(INDEX, 'x64', 24, BASE), {
    version: 'v24.24.1', file: 'node-v24.24.1-linux-x64.tar.gz', url: `${BASE}/v24.24.1/node-v24.24.1-linux-x64.tar.gz`,
  })
  assert.deepEqual(chooseNodeRelease(INDEX, 'arm64', 24, BASE), {
    version: 'v24.24.1', file: 'node-v24.24.1-linux-arm64.tar.gz', url: `${BASE}/v24.24.1/node-v24.24.1-linux-arm64.tar.gz`,
  })
})

test('R24: a Mac asking for 26 gets the 26 tarball for its cpu', () => {
  assert.deepEqual(chooseNodeRelease(INDEX, 'x64', 26, BASE, 'darwin'), {
    version: 'v26.13.0', file: 'node-v26.13.0-darwin-x64.tar.gz', url: `${BASE}/v26.13.0/node-v26.13.0-darwin-x64.tar.gz`,
  })
})
