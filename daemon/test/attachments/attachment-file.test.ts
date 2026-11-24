import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, realpathSync, symlinkSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { chunks, setup } from './helpers.ts'

test('attachmentFile: only regular files really inside the folder', async () => {
  const { a, dir, root } = setup()
  const { attachmentFile } = a
  // the folder missing
  assert.equal(attachmentFile(path.join(dir, 'abc', 'x.png')), null)
  const att = await a.saveAttachment('x.png', chunks('png'))
  const real = realpathSync(att.location)
  assert.equal(attachmentFile(att.location), real)
  // a folder
  assert.equal(attachmentFile(path.dirname(att.location)), null)
  assert.equal(attachmentFile(dir), null)
  // a missing file
  assert.equal(attachmentFile(path.join(path.dirname(att.location), 'nope.png')), null)
  // a file outside
  const outside = path.join(root, 'secret.txt')
  writeFileSync(outside, 'secret')
  assert.equal(attachmentFile(outside), null)
  // `..` that leads out
  assert.equal(attachmentFile(path.join(dir, '..', '..', 'secret.txt')), null)
  assert.equal(attachmentFile(dir + '/../attachments-not/x'), null)
  // a link inside the folder pointing outside
  const linkFolder = path.join(dir, 'aaaaaaaaaaaa')
  mkdirSync(linkFolder)
  symlinkSync(outside, path.join(linkFolder, 'link.txt'))
  assert.equal(attachmentFile(path.join(linkFolder, 'link.txt')), null)
  // a linked folder inside pointing outside
  symlinkSync(root, path.join(dir, 'bbbbbbbbbbbb'))
  assert.equal(attachmentFile(path.join(dir, 'bbbbbbbbbbbb', 'secret.txt')), null)
  // a link inside pointing to another file inside counts, as its real path
  symlinkSync(att.location, path.join(linkFolder, 'inner.png'))
  assert.equal(attachmentFile(path.join(linkFolder, 'inner.png')), real)
  // a relative path, resolved from the current folder
  const rel = path.relative(process.cwd(), att.location)
  assert.ok(!path.isAbsolute(rel))
  assert.equal(attachmentFile(rel), real)
  // anything odd
  assert.equal(attachmentFile(''), null)
  assert.equal(attachmentFile('x\0y'), null)
  assert.equal(attachmentFile(undefined as unknown as string), null)
})

test('attachmentFile: the folder given through a link still works, by real paths', async () => {
  const { root, host } = setup()
  const realState = path.join(root, 'real-state')
  mkdirSync(path.join(realState, 'attachments'), { recursive: true })
  symlinkSync(realState, path.join(root, 'linked-state'))
  const { openAttachments } = await import('../../src/attachments/attachments.ts')
  const a = openAttachments({ ...host, dir: path.join(root, 'linked-state', 'attachments') })
  const att = await a.saveAttachment('x.txt', chunks('x'))
  const real = path.join(realpathSync(realState), 'attachments', path.basename(path.dirname(att.location)), 'x.txt')
  assert.equal(a.attachmentFile(att.location), real)
  assert.equal(a.attachmentFile(real), real)
})

test('readsAttachment: Read of a file inside only', async () => {
  const { a, root } = setup()
  const { readsAttachment } = a
  const att = await a.saveAttachment('doc.pdf', chunks('%PDF'))
  const outside = path.join(root, 'o.pdf')
  writeFileSync(outside, '%PDF')
  assert.equal(readsAttachment('Read', { file_path: att.location }), true)
  assert.equal(readsAttachment('Read', { file_path: outside }), false)
  assert.equal(readsAttachment('Write', { file_path: att.location }), false)
  assert.equal(readsAttachment('Bash', { command: `cat ${att.location}` }), false)
  assert.equal(readsAttachment('Read', {}), false)
  assert.equal(readsAttachment('Read', { file_path: 42 }), false)
  assert.equal(readsAttachment('Read', null), false)
  assert.equal(readsAttachment('Read', undefined), false)
  assert.equal(readsAttachment({ toString: () => 'Read' }, { file_path: att.location }), false)
})
