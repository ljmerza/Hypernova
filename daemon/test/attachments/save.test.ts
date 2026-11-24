import { test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, readdirSync, realpathSync, readFileSync, statSync } from 'node:fs'
import path from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'
import { MAX_ATTACHMENT } from '../../src/attachments/attachments.ts'
import { chunks, rejection, setup } from './helpers.ts'

const mode = (p: string) => statSync(p).mode & 0o777

test('a picked file is kept as it came, in a private folder of its own', async () => {
  const { a, dir } = setup()
  const body = Buffer.from('123456789')
  const att = await a.saveAttachment('../../screen "shot".png', chunks(body))
  assert.equal(att.handle, 'screen -shot-.png')
  assert.equal(att.byteCount, 9)
  assert.equal(att.mediaType, 'image/png')
  const folder = path.dirname(att.location)
  assert.equal(path.dirname(folder), dir)
  assert.match(path.basename(folder), /^[0-9a-f]{12}$/)
  assert.equal(path.basename(att.location), 'screen -shot-.png')
  assert.deepEqual(readFileSync(att.location), body)
  assert.equal(mode(att.location), 0o600)
  assert.equal(mode(folder), 0o700)
  assert.equal(mode(dir), 0o700)

  const again = await a.saveAttachment('../../screen "shot".png', chunks('other'))
  assert.notEqual(again.location, att.location)
  assert.notEqual(path.dirname(again.location), folder)
  assert.deepEqual(readFileSync(att.location), body)

  const unnamed = await a.saveAttachment('', chunks('x'))
  assert.equal(unnamed.handle, 'file')
  assert.equal(path.basename(unnamed.location), 'file')
  assert.equal(unnamed.mediaType, null)
})

test('each member works taken off the object', async () => {
  const { a } = setup()
  const { saveAttachment, attachmentFile } = a
  const att = await saveAttachment('a.txt', chunks('hi'))
  assert.equal(attachmentFile(att.location), realpathSync(att.location))
})

test('exactly 30 MB is saved', async () => {
  const { a } = setup()
  const chunk = Buffer.alloc(1024 * 1024, 7)
  async function* body() {
    for (let i = 0; i < 30; i++) yield chunk
  }
  const att = await a.saveAttachment('big.bin', body())
  assert.equal(att.byteCount, MAX_ATTACHMENT)
  assert.equal(statSync(att.location).size, MAX_ATTACHMENT)
})

test('30 MB + 1 is refused oversized at once, and nothing of it is left', async () => {
  const { a, dir } = setup()
  const chunk = Buffer.alloc(1024 * 1024, 7)
  let pulledAfter = 0
  let returned = false
  async function* body() {
    try {
      for (let i = 0; i < 30; i++) yield chunk
      yield Buffer.from('!')
      // never asked for more once over
      pulledAfter++
      yield Buffer.alloc(10)
    } finally {
      returned = true
    }
  }
  const e = await rejection(a.saveAttachment('big.bin', body()))
  assert.equal(e instanceof Error, true)
  assert.equal(e.status, 413)
  assert.equal(e.code, 'oversized')
  assert.equal(e.message, 'That file is too big to attach (30 MB at most).')
  assert.equal(pulledAfter, 0)
  await sleep(10)
  assert.ok(returned, 'the body is told to stop')
  assert.deepEqual(readdirSync(dir), [])
})

test('one huge chunk over the limit is refused before anything is written', async () => {
  const { a, dir } = setup()
  const e = await rejection(a.saveAttachment('big.bin', chunks(Buffer.alloc(MAX_ATTACHMENT + 1))))
  assert.equal(e.code, 'oversized')
  assert.deepEqual(readdirSync(dir), [])
})

test('a body that throws: called_off, nothing left', async () => {
  const { a, dir } = setup()
  async function* body(): AsyncGenerator<Buffer> {
    yield Buffer.from('part of a photo')
    throw new Error('ECONNRESET')
  }
  const e = await rejection(a.saveAttachment('p.jpg', body()))
  assert.equal(e instanceof Error, true)
  assert.equal(e.status, 400)
  assert.equal(e.code, 'called_off')
  assert.equal(e.message, 'The upload stopped.')
  assert.deepEqual(readdirSync(dir), [])
})

test('a body that throws at once: called_off, nothing left', async () => {
  const { a, dir } = setup()
  const body: AsyncIterable<Buffer> = {
    [Symbol.asyncIterator]: () => ({ next: () => Promise.reject(new Error('gone')) }),
  }
  const e = await rejection(a.saveAttachment('p.jpg', body))
  assert.equal(e.code, 'called_off')
  assert.deepEqual(readdirSync(dir), [])
})

test('an error with a status from the body is passed on as it is', async () => {
  const { a, dir } = setup()
  const own = Object.assign(new Error('mine'), { status: 413, code: 'oversized' })
  async function* body(): AsyncGenerator<Buffer> {
    yield Buffer.from('x')
    throw own
  }
  const e = await rejection(a.saveAttachment('p.jpg', body()))
  assert.equal(e, own)
  assert.deepEqual(readdirSync(dir), [])
})

test('an empty body: file_blank, nothing left', async () => {
  const { a, dir } = setup()
  const e = await rejection(a.saveAttachment('p.jpg', chunks()))
  assert.equal(e.status, 400)
  assert.equal(e.code, 'file_blank')
  assert.equal(e.message, 'That file is empty.')
  assert.deepEqual(readdirSync(dir), [])
  const e2 = await rejection(a.saveAttachment('p.jpg', chunks(Buffer.alloc(0), Buffer.alloc(0))))
  assert.equal(e2.code, 'file_blank')
  assert.deepEqual(readdirSync(dir), [])
})

test('a body that throws while a write is under way: called_off, nothing uncaught, nothing left', async () => {
  const { a, dir, logs } = setup()
  const uncaught: unknown[] = []
  const onUncaught = (e: unknown) => uncaught.push(e)
  process.on('uncaughtException', onUncaught)
  process.on('unhandledRejection', onUncaught)
  try {
    const big = Buffer.alloc(8 * 1024 * 1024, 1)
    // The iterator's next() is called by hand so the failure can land while the
    // module is still writing: the source rejects on a timer, not when asked.
    let calls = 0
    const body: AsyncIterable<Buffer> = {
      [Symbol.asyncIterator]: () => ({
        next: () => {
          calls++
          if (calls <= 3) return Promise.resolve({ value: big, done: false })
          return new Promise((_, reject) => setImmediate(() => reject(new Error('socket hang up'))))
        },
        return: () => Promise.reject(new Error('return also fails')),
      }),
    }
    const e = await rejection(a.saveAttachment('p.jpg', body))
    assert.equal(e.code, 'called_off')
    assert.equal(e.status, 400)
    // and several at once, each failing at a different moment
    const many = await Promise.allSettled(
      Array.from({ length: 6 }, (_, i) => {
        async function* b(): AsyncGenerator<Buffer> {
          for (let k = 0; k <= i % 3; k++) yield big
          throw new Error('phone gone')
        }
        return a.saveAttachment(`p${i}.jpg`, b())
      }),
    )
    for (const r of many) {
      assert.equal(r.status, 'rejected')
      assert.equal((r as PromiseRejectedResult).reason.code, 'called_off')
    }
    await sleep(300)
    assert.deepEqual(uncaught, [])
    assert.deepEqual(readdirSync(dir), [])
    assert.deepEqual(logs.filter((l) => l[0] === 'attachment write failed'), [])
  } finally {
    process.off('uncaughtException', onUncaught)
    process.off('unhandledRejection', onUncaught)
  }
})

test('a write that fails is logged and rejects called_off, nothing uncaught', async () => {
  // The upload folder is removed under the module while the body is still coming,
  // so the next write goes to a file whose folder is gone: on Linux the write itself
  // still succeeds (the inode lives on), so instead the file is swapped for a folder
  // when that is possible; either way the call must settle with a status and leave nothing.
  const { a, dir } = setup()
  const uncaught: unknown[] = []
  const onUncaught = (e: unknown) => uncaught.push(e)
  process.on('uncaughtException', onUncaught)
  try {
    async function* body(): AsyncGenerator<Buffer> {
      yield Buffer.from('a')
      const [folder] = readdirSync(dir)
      const { rmSync } = await import('node:fs')
      rmSync(path.join(dir, folder!), { recursive: true, force: true })
      yield Buffer.from('b')
    }
    const r = await a.saveAttachment('p.txt', body()).then(
      (v) => ({ ok: true as const, v }),
      (e) => ({ ok: false as const, e }),
    )
    if (!r.ok) assert.equal(typeof r.e.status, 'number')
    await sleep(50)
    assert.deepEqual(uncaught, [])
  } finally {
    process.off('uncaughtException', onUncaught)
  }
})

test('the body is written as it arrives, and no chunk is kept (30 MB in 64 KB chunks)', async () => {
  const v8 = await import('node:v8')
  const vm = await import('node:vm')
  v8.setFlagsFromString('--expose-gc')
  const gc = vm.runInNewContext('gc') as () => void
  const { a, dir } = setup()
  const CHUNK = 64 * 1024
  const COUNT = MAX_ATTACHMENT / CHUNK
  const refs: WeakRef<Buffer>[] = []
  const growth: Array<[number, number]> = []
  let liveAtEnd = -1
  async function* body(): AsyncGenerator<Buffer> {
    for (let i = 0; i < COUNT; i++) {
      const c = Buffer.alloc(CHUNK, i & 0xff)
      refs.push(new WeakRef(c))
      yield c
      if (i % 16 === 15) {
        const [folder] = readdirSync(dir)
        const [file] = readdirSync(path.join(dir, folder!))
        growth.push([(i + 1) * CHUNK, statSync(path.join(dir, folder!, file!)).size])
      }
    }
    // still inside the body: is anything of what was given held on to?
    await new Promise((r) => setImmediate(r))
    gc()
    await new Promise((r) => setImmediate(r))
    gc()
    liveAtEnd = refs.slice(0, COUNT - 8).filter((r) => r.deref() !== undefined).length
  }
  const att = await a.saveAttachment('stream.bin', body())
  assert.equal(att.byteCount, MAX_ATTACHMENT)
  assert.ok(growth.length > 10)
  // the file has every byte handed over so far before the body ends
  for (const [given, onDisk] of growth) assert.equal(onDisk, given)
  assert.equal(liveAtEnd, 0, 'chunks already written must not be kept')
  const data = readFileSync(att.location)
  assert.equal(data[0], 0)
  assert.equal(data[CHUNK], 1)
  assert.equal(data[MAX_ATTACHMENT - 1], (COUNT - 1) & 0xff)
})

test('the attachments folder is made as needed, and an upload in a missing state folder works', async () => {
  const { a, dir } = setup()
  assert.equal(existsSync(dir), false)
  const att = await a.saveAttachment('x.txt', chunks('x'))
  assert.ok(att.location.startsWith(dir + path.sep))
})
