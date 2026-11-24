import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rmSync } from 'node:fs'
import path from 'node:path'
import { chunks, setup } from './helpers.ts'

test('withAttachments rows', () => {
  const { withAttachments } = setup().a
  assert.equal(withAttachments('Look', ['/a/1.png']), '@"/a/1.png"\n\nLook')
  assert.equal(withAttachments('Look', ['/a/1.png', '/a/2.pdf']), '@"/a/1.png" @"/a/2.pdf"\n\nLook')
  assert.equal(withAttachments('', ['/a/1.png']), '@"/a/1.png" ')
  assert.equal(withAttachments('  ', ['/a/1.png']), '@"/a/1.png" ')
  assert.equal(withAttachments('\n\t', ['/a/1.png']), '@"/a/1.png" ')
  assert.equal(withAttachments('Look', []), 'Look')
  assert.equal(withAttachments('  Look ', ['/a/1.png']), '@"/a/1.png"\n\n  Look ')
})

test('splitAttachments: ours split out, with sizes now', async () => {
  const { a, dir } = setup()
  const { splitAttachments } = a
  const one = await a.saveAttachment('1.png', chunks('12345'))
  const two = await a.saveAttachment('doc.pdf', chunks('%PDF-1'))
  const gone = path.join(dir, 'abcdefabcdef', 'gone.txt')
  const r = splitAttachments(`@"${one.location}" @"${two.location}"\t@"${gone}"\n\n  Look at these  \n`)
  assert.equal(r.text, 'Look at these')
  assert.deepEqual(r.files, [
    { location: one.location, handle: '1.png', mediaType: 'image/png', byteCount: 5 },
    { location: two.location, handle: 'doc.pdf', mediaType: 'application/pdf', byteCount: 6 },
    { location: gone, handle: 'gone.txt', mediaType: 'text/plain', byteCount: 0 },
  ])
  // a file removed later reports 0
  rmSync(path.dirname(one.location), { recursive: true })
  assert.equal(splitAttachments(`@"${one.location}"\n\nhi`).files[0]!.byteCount, 0)
})

test('splitAttachments: someone else\'s mention is left in the text, and ends the split', async () => {
  const { a, dir } = setup()
  const { splitAttachments } = a
  const one = await a.saveAttachment('1.png', chunks('12345'))
  const theirs = '@"/etc/hosts" what is this'
  assert.deepEqual(splitAttachments(theirs), { text: theirs, files: [] })
  // the folder's name as a prefix of another is not ours
  const sibling = `@"${dir}-other/x.png" hi`
  assert.deepEqual(splitAttachments(sibling), { text: sibling, files: [] })
  // `..` leading out of the folder is not ours
  const escape = `@"${dir}/../../x.png" hi`
  assert.deepEqual(splitAttachments(escape), { text: escape, files: [] })
  const r = splitAttachments(`@"${one.location}" @"/etc/hosts" @"${one.location}"\n\nhi`)
  assert.equal(r.files.length, 1)
  assert.equal(r.files[0]!.location, one.location)
  assert.equal(r.text, `@"/etc/hosts" @"${one.location}"\n\nhi`)
})

test('splitAttachments: no mention, unchanged; mentions later in the text stay', async () => {
  const { a } = setup()
  const { splitAttachments } = a
  assert.deepEqual(splitAttachments('  just text  '), { text: '  just text  ', files: [] })
  assert.deepEqual(splitAttachments(''), { text: '', files: [] })
  const one = await a.saveAttachment('1.png', chunks('1'))
  const later = `see @"${one.location}"`
  assert.deepEqual(splitAttachments(later), { text: later, files: [] })
  // at most two newlines after a mention; the third starts the text (then trimmed)
  const r = splitAttachments(`@"${one.location}"\n\n\nbody`)
  assert.equal(r.text, 'body')
  // a quote or newline can't sit in a path
  const broken = `@"${path.dirname(one.location)}/a\nb.png" x`
  assert.deepEqual(splitAttachments(broken), { text: broken, files: [] })
})

test('splitAttachments(withAttachments(t, files)) gives back t trimmed and the files', async () => {
  const { a } = setup()
  const { splitAttachments, withAttachments } = a
  const f1 = await a.saveAttachment('../../screen "shot".png', chunks('123456789'))
  const f2 = await a.saveAttachment('notes.txt', chunks('ab'))
  for (const t of ['Look', '  Look\n\nhere  ', '', '   ', 'line one\nline two', '@"/etc/hosts" theirs']) {
    for (const files of [[f1], [f1, f2]]) {
      const r = splitAttachments(withAttachments(t, files.map((f) => f.location)))
      assert.equal(r.text, t.trim())
      assert.deepEqual(r.files, files)
    }
  }
})

test('change 1: a saved attachment and the files splitAttachments reads back have exactly the new keys', async () => {
  const { a } = setup()
  const keys = ['byteCount', 'handle', 'location', 'mediaType']
  const saved = await a.saveAttachment('notes "draft".txt', chunks('hello'))
  assert.deepEqual(Object.keys(saved).sort(), keys)
  assert.equal(saved.handle, 'notes -draft-.txt')
  assert.equal(saved.mediaType, 'text/plain')
  assert.equal(saved.byteCount, 5)
  const r = a.splitAttachments(a.withAttachments('hi', [saved.location, path.join(path.dirname(saved.location), 'gone.png')]))
  assert.equal(r.files.length, 2)
  for (const f of r.files) assert.deepEqual(Object.keys(f).sort(), keys)
  assert.deepEqual(r.files[0], saved)
  for (const f of r.files) for (const old of ['path', 'name', 'mime', 'size']) assert.equal(old in f, false)
})
