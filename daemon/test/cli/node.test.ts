import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import {
  NODE_LINE, NODE_SECURITY_FLOORS, checksumIn, chooseNodeRelease, fetchNode, nodeCpuWord, nodeLineOf, nodeServiceable,
  nodeVersionOf, recordNodePath, recordedNodePath, settleNode,
} from '../../src/cli/core/index.ts'
import { REAL, makeHome, startNodeSite, testMachine } from './helpers.ts'

test('the constants', () => {
  assert.equal(NODE_LINE, 24)
  assert.deepEqual(NODE_SECURITY_FLOORS, { 24: 'v24.22.1', 26: 'v26.12.1' })
})

test('nodeLineOf', () => {
  assert.equal(nodeLineOf('v24.1.0'), 24)
  assert.equal(nodeLineOf('26.0.0'), 26)
  assert.equal(nodeLineOf('v8'), 8)
  assert.equal(nodeLineOf('x24'), 0)
  assert.equal(nodeLineOf(''), 0)
})

test('nodeServiceable: floors, 25 refused, below 24 refused, later lines pass', () => {
  assert.equal(nodeServiceable('v24.22.1'), true)
  assert.equal(nodeServiceable('v24.22.2'), true)
  assert.equal(nodeServiceable('24.23.0'), true)
  assert.equal(nodeServiceable('v24.22.0'), false)
  assert.equal(nodeServiceable('v24.9.9'), false)
  assert.equal(nodeServiceable('v25.9.0'), false)
  assert.equal(nodeServiceable('v22.30.0'), false)
  assert.equal(nodeServiceable('v26.12.0'), false)
  assert.equal(nodeServiceable('v26.12.1'), true)
  assert.equal(nodeServiceable('v26.100.0'), true)
  assert.equal(nodeServiceable('v27.0.0'), true)
  assert.equal(nodeServiceable('v28.1.0'), true)
  assert.equal(nodeServiceable('nonsense'), false)
})

test('nodeCpuWord', () => {
  assert.equal(nodeCpuWord('x64'), 'x64')
  assert.equal(nodeCpuWord('arm64'), 'arm64')
  assert.equal(nodeCpuWord('ia32'), null)
  assert.equal(nodeCpuWord('arm'), null)
})

const INDEX = [
  { version: 'v24.22.0', files: ['linux-x64', 'osx-arm64-tar'] },
  { version: 'v24.30.1', files: ['linux-x64', 'linux-arm64'] },
  { version: 'v24.100.0', files: ['linux-arm64', 'osx-arm64-tar'] },
  { version: 'v25.9.0', files: ['linux-x64'] },
  { version: 'v24.29.9', files: ['linux-x64', 'osx-x64-tar'] },
  { version: 26, files: ['linux-x64'] },
  { files: ['linux-x64'] },
  { version: 'v26.12.1', files: ['linux-x64'] },
  null,
]

test('chooseNodeRelease filters and sorts newest first', () => {
  assert.deepEqual(chooseNodeRelease(INDEX, 'x64'), {
    version: 'v24.30.1', file: 'node-v24.30.1-linux-x64.tar.gz', url: 'https://nodejs.org/dist/v24.30.1/node-v24.30.1-linux-x64.tar.gz',
  })
  assert.equal(chooseNodeRelease(INDEX, 'arm64')?.version, 'v24.100.0')
  assert.deepEqual(chooseNodeRelease(INDEX, 'x64', 26, 'http://d'), { version: 'v26.12.1', file: 'node-v26.12.1-linux-x64.tar.gz', url: 'http://d/v26.12.1/node-v26.12.1-linux-x64.tar.gz' })
})

test('chooseNodeRelease on a Mac uses osx-<cpu>-tar and darwin file names', () => {
  assert.deepEqual(chooseNodeRelease(INDEX, 'arm64', 24, 'https://nodejs.org/dist', 'darwin'), {
    version: 'v24.100.0', file: 'node-v24.100.0-darwin-arm64.tar.gz', url: 'https://nodejs.org/dist/v24.100.0/node-v24.100.0-darwin-arm64.tar.gz',
  })
  assert.equal(chooseNodeRelease(INDEX, 'x64', 24, 'x', 'darwin')?.version, 'v24.29.9')
})

test('chooseNodeRelease refuses below the floor, 25, unknown cpus and non-arrays', () => {
  assert.equal(chooseNodeRelease([{ version: 'v24.22.0', files: ['linux-x64'] }], 'x64'), null)
  assert.equal(chooseNodeRelease(INDEX, 'x64', 25), null)
  assert.equal(chooseNodeRelease(INDEX, 'ia32'), null)
  assert.equal(chooseNodeRelease({ versions: INDEX }, 'x64'), null)
  assert.equal(chooseNodeRelease(null, 'x64'), null)
  assert.equal(chooseNodeRelease([], 'x64'), null)
})

test('checksumIn', () => {
  const a = 'A'.repeat(64)
  const b = 'b'.repeat(64)
  const sums = `  ${a}  node-v24.30.1-linux-x64.tar.gz  \n${b}  node-v24.30.1-linux-x64.tar.gz.sig\nshort  node-short.tar.gz\n`
  assert.equal(checksumIn(sums, 'node-v24.30.1-linux-x64.tar.gz'), 'a'.repeat(64))
  assert.equal(checksumIn(sums, 'node-v24.30.1-linux-x64.tar.gz.sig'), b)
  assert.equal(checksumIn(sums, 'node-short.tar.gz'), null)
  assert.equal(checksumIn(sums, 'node-v24.30.1-linux'), null)
  assert.equal(checksumIn('', 'x'), null)
})

test('recordNodePath and recordedNodePath', (t) => {
  const { m, home } = testMachine(t)
  assert.equal(recordedNodePath(m), null)
  const node = path.join(home, 'fakebin', 'node')
  fs.writeFileSync(node, '')
  recordNodePath(m, node)
  assert.equal(fs.readFileSync(m.nodeRecord, 'utf8'), node + '\n')
  assert.equal(fs.statSync(m.nodeRecord).mode & 0o777, 0o600)
  assert.equal(fs.statSync(m.stateDir).mode & 0o777, 0o700)
  assert.equal(recordedNodePath(m), node)
  fs.writeFileSync(m.nodeRecord, `  ${node}  \n`)
  assert.equal(recordedNodePath(m), node)
  fs.rmSync(node)
  assert.equal(recordedNodePath(m), null)
})

test('nodeVersionOf', async (t) => {
  const { m } = testMachine(t, { answer: (c) => (c.program === '/good' ? { stdout: 'v24.30.1\n' } : c.program === '/bad' ? { code: 1, stdout: 'v1' } : undefined) })
  assert.equal(await nodeVersionOf(m, '/good'), 'v24.30.1')
  assert.equal(await nodeVersionOf(m, '/bad'), null)
})

function tarAnswers(): (c: { base: string }) => typeof REAL | undefined {
  return (c) => (c.base === 'tar' ? REAL : undefined)
}

test('fetchNode downloads, checks and unpacks Node.js from the site', async (t) => {
  const work = makeHome(t)
  const site = await startNodeSite(t, work)
  const { m, tools } = testMachine(t, { env: { HYPERNOVA_NODE_DIST: site.url + '/' }, answer: tarAnswers() })
  m.cpu = process.arch === 'arm64' ? 'arm64' : 'x64'
  const said: string[] = []
  const node = await fetchNode(m, (s) => said.push(s))
  assert.equal(node, path.join(m.nodesDir, site.version, 'bin', 'node'))
  assert.equal(fs.readFileSync(node, 'utf8'), `#!/bin/sh\necho ${site.version}\n`)
  assert.deepEqual(said, [`Downloading Node.js ${site.version} from ${new URL(site.url).host}…`])
  assert.deepEqual(fs.readdirSync(m.nodesDir), [site.version])
  const tar = tools.calls.find((c) => c.base === 'tar')!
  assert.deepEqual(tar.args.slice(0, 1), ['-xzf'])
  assert.deepEqual(tar.args.slice(2), ['-C', path.join(m.nodesDir, `.staging-${process.pid}`), '--strip-components=1', '--no-same-owner'])
  assert.deepEqual(site.requests, ['/index.json', `/${site.version}/SHASUMS256.txt`, `/${site.version}/${site.file}`])
})

test('fetchNode replaces an earlier unpack of the same version', async (t) => {
  const work = makeHome(t)
  const site = await startNodeSite(t, work)
  const { m } = testMachine(t, { env: { HYPERNOVA_NODE_DIST: site.url }, answer: tarAnswers() })
  m.cpu = process.arch === 'arm64' ? 'arm64' : 'x64'
  fs.mkdirSync(path.join(m.nodesDir, site.version, 'stale'), { recursive: true })
  await fetchNode(m)
  assert.equal(fs.existsSync(path.join(m.nodesDir, site.version, 'stale')), false)
})

test('fetchNode: a checksum mismatch leaves nothing behind', async (t) => {
  const work = makeHome(t)
  const site = await startNodeSite(t, work)
  site.corrupt = true
  const { m } = testMachine(t, { env: { HYPERNOVA_NODE_DIST: site.url }, answer: tarAnswers() })
  m.cpu = process.arch === 'arm64' ? 'arm64' : 'x64'
  await assert.rejects(fetchNode(m), { message: 'The Node.js download didn’t match nodejs.org’s checksum, so Hypernova threw it away. Try again; if it keeps happening, something on the network is changing downloads.' })
  assert.equal(fs.existsSync(m.nodesDir) ? fs.readdirSync(m.nodesDir).length : 0, 0)
})

test('fetchNode: no build for this machine', async (t) => {
  const work = makeHome(t)
  const site = await startNodeSite(t, work)
  const { m } = testMachine(t, { env: { HYPERNOVA_NODE_DIST: site.url } })
  m.cpu = 'ia32'
  await assert.rejects(fetchNode(m), { message: 'nodejs.org has no Node.js 24 for Linux on ia32.' })
  m.cpu = 'x64'
  m.os = 'darwin'
  site.index = [{ version: 'v24.30.0', files: ['linux-x64'] }]
  await assert.rejects(fetchNode(m), { message: 'nodejs.org has no Node.js 24 for macOS on x64.' })
})

test('fetchNode: the release list unreadable, a 404 and a missing checksum', async (t) => {
  const work = makeHome(t)
  const site = await startNodeSite(t, work)
  const { m } = testMachine(t, { env: { HYPERNOVA_NODE_DIST: 'http://127.0.0.1:1/dist' } })
  await assert.rejects(fetchNode(m), (e: Error) => e.message.startsWith('Couldn’t read Node.js’s release list (') && e.message.endsWith('). Check this server’s internet connection.'))

  m.env.HYPERNOVA_NODE_DIST = site.url + '/nowhere'
  await assert.rejects(fetchNode(m), { message: `${new URL(site.url).host} answered 404 for index.json.` })

  m.env.HYPERNOVA_NODE_DIST = site.url
  m.cpu = process.arch === 'arm64' ? 'arm64' : 'x64'
  site.index = [{ version: 'v24.99.0', files: [`linux-${m.cpu}`] }]
  await assert.rejects(fetchNode(m), { message: `${new URL(site.url).host} answered 404 for SHASUMS256.txt.` })
})

test('fetchNode: a tar failure', async (t) => {
  const work = makeHome(t)
  const site = await startNodeSite(t, work)
  const { m } = testMachine(t, { env: { HYPERNOVA_NODE_DIST: site.url }, answer: (c) => (c.base === 'tar' ? { code: 2, stderr: 'tar: broken\n' } : undefined) })
  m.cpu = process.arch === 'arm64' ? 'arm64' : 'x64'
  await assert.rejects(fetchNode(m), { message: 'Couldn’t unpack Node.js: tar: broken' })
  assert.deepEqual(fs.readdirSync(m.nodesDir), [])
  const silent = testMachine(t, { env: { HYPERNOVA_NODE_DIST: site.url }, answer: (c) => (c.base === 'tar' ? { code: 2 } : undefined) })
  silent.m.cpu = m.cpu
  await assert.rejects(fetchNode(silent.m), { message: 'Couldn’t unpack Node.js: tar exited 2' })
})

test('settleNode reuses a serviceable recorded node', async (t) => {
  const { m, home } = testMachine(t, { answer: (c) => (c.args[0] === '--version' ? { stdout: c.program === process.execPath ? 'v24.22.2\n' : 'v24.30.0\n' } : undefined) })
  const node = path.join(home, 'nodes', 'bin', 'node')
  fs.mkdirSync(path.dirname(node), { recursive: true })
  fs.writeFileSync(node, '')
  recordNodePath(m, node)
  assert.deepEqual(await settleNode(m), { node, version: 'v24.30.0', downloaded: false })
})

test('settleNode falls back to the running node when the recorded one is too old', async (t) => {
  const { m, home } = testMachine(t, { answer: (c) => (c.args[0] === '--version' ? { stdout: c.program === process.execPath ? 'v24.22.2\n' : 'v24.1.0\n' } : undefined) })
  const node = path.join(home, 'old-node')
  fs.writeFileSync(node, '')
  recordNodePath(m, node)
  assert.deepEqual(await settleNode(m), { node: process.execPath, version: 'v24.22.2', downloaded: false })
  assert.equal(recordedNodePath(m), process.execPath)
})

test('settleNode downloads when nothing serviceable is here', async (t) => {
  const work = makeHome(t)
  const site = await startNodeSite(t, work)
  const { m } = testMachine(t, {
    env: { HYPERNOVA_NODE_DIST: site.url },
    answer: (c) => {
      if (c.base === 'tar') return REAL
      if (c.args[0] === '--version') return c.program === process.execPath ? { stdout: 'v22.1.0\n' } : { stdout: `${site.version}\n` }
      return undefined
    },
  })
  m.cpu = process.arch === 'arm64' ? 'arm64' : 'x64'
  const r = await settleNode(m)
  assert.deepEqual(r, { node: path.join(m.nodesDir, site.version, 'bin', 'node'), version: site.version, downloaded: true })
  assert.equal(recordedNodePath(m), r.node)
})
