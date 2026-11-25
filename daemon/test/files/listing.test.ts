import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { FileRefusal, ROW_LIMIT, openFiles } from '../../src/files/core.ts'
import { link, makeHost, put, type StandIn } from './host.ts'

function withHost(fn: (s: StandIn) => Promise<void> | void, opts: Parameters<typeof makeHost>[0] = {}) {
  return async () => {
    const s = makeHost(opts)
    try {
      await fn(s)
    } finally {
      s.cleanup()
    }
  }
}

async function refusal(p: Promise<unknown>): Promise<FileRefusal> {
  try {
    await p
  } catch (err) {
    assert.ok(err instanceof FileRefusal, `not a refusal: ${err}`)
    return err
  }
  assert.fail('expected a refusal')
}

test('folderPage: folders first (a link to a folder among them), .DS_Store gone, rows exact', withHost(async s => {
  const f = openFiles(s.host)
  const app = path.join(s.projects, 'app')
  put(path.join(app, 'b.txt'), 'bbb')
  put(path.join(app, 'A.md'), '# a')
  put(path.join(app, '.DS_Store'), 'x')
  put(path.join(app, 'zdir', 'inner.txt'))
  put(path.join(app, 'Makefile'), 'all:\n')
  put(path.join(app, 'bin'), Buffer.from([0x7f, 0x45, 0, 1]))
  put(path.join(app, 'data.zzz'), 'zz')
  put(path.join(app, 'empty'), '')
  fs.mkdirSync(path.join(app, 'adir'))
  link(path.join(app, 'zdir'), path.join(app, 'm-link'))
  link(path.join(s.root, 'nowhere'), path.join(app, 'broken'))
  const page = await f.folderPage(app)
  assert.equal(page.location, app)
  assert.equal(page.count, 10)
  assert.equal(page.cutShort, false)
  assert.deepEqual(page.listing.map(e => [e.handle, e.category]), [
    ['adir', 'directory'], ['m-link', 'directory'], ['zdir', 'directory'],
    ['A.md', 'document'], ['b.txt', 'document'], ['bin', 'document'], ['broken', 'document'], ['data.zzz', 'document'], ['empty', 'document'], ['Makefile', 'document'],
  ])
  const by = Object.fromEntries(page.listing.map(e => [e.handle, e]))
  const st = fs.statSync(path.join(app, 'b.txt'))
  assert.deepEqual(by['b.txt'], { handle: 'b.txt', location: path.join(app, 'b.txt'), category: 'document', byteCount: 3, modifiedTime: st.mtimeMs, mediaType: 'text/plain' })
  assert.deepEqual(Object.keys(by['b.txt']!), ['handle', 'location', 'category', 'byteCount', 'modifiedTime', 'mediaType'])
  assert.equal(by['A.md']!.mediaType, 'text/markdown')
  assert.equal(by['Makefile']!.mediaType, 'text/plain') // by first bytes
  assert.equal(by['bin']!.mediaType, 'application/octet-stream') // by first bytes
  assert.equal(by['data.zzz']!.mediaType, null) // no type at all
  assert.equal(by['empty']!.mediaType, null) // size 0: not read
  assert.equal(by['adir']!.mediaType, null)
  assert.deepEqual(by['broken'], { handle: 'broken', location: path.join(app, 'broken'), category: 'document', byteCount: 0, modifiedTime: 0, mediaType: null })
  assert.equal(by['m-link']!.guardedBy, undefined)
}))

test('folderPage: the locked rows with the fields in order', withHost(async s => {
  const f = openFiles(s.host)
  const app = path.join(s.projects, 'app')
  put(path.join(app, '.env'), 'X=1')
  put(path.join(app, '.aws', 'config'), 'x')
  put(path.join(s.root, 'outside', 'o.txt'))
  link(path.join(s.root, 'outside', 'o.txt'), path.join(app, 'o.txt'))
  const page = await f.folderPage(app)
  const env = page.listing.find(e => e.handle === '.env')!
  assert.deepEqual(Object.keys(env), ['handle', 'location', 'category', 'byteCount', 'modifiedTime', 'mediaType', 'guardedBy'])
  assert.equal(env.guardedBy, 'private')
  assert.equal(page.listing.find(e => e.handle === '.aws')!.guardedBy, 'directory')
  assert.equal(page.listing.find(e => e.handle === 'o.txt')!.guardedBy, 'beyond')
}))

test('folderPage: over ROW_LIMIT entries, a folder sorting last still first', withHost(async s => {
  const f = openFiles(s.host)
  const big = path.join(s.projects, 'big')
  fs.mkdirSync(big)
  for (let i = 0; i < 2100; i++) fs.writeFileSync(path.join(big, `f${String(i).padStart(5, '0')}.txt`), '')
  fs.mkdirSync(path.join(big, 'zzzz-folder'))
  fs.writeFileSync(path.join(big, '.DS_Store'), '')
  const page = await f.folderPage(big)
  assert.equal(page.count, 2101)
  assert.equal(page.cutShort, true)
  assert.equal(page.listing.length, ROW_LIMIT)
  assert.equal(page.listing[0]!.handle, 'zzzz-folder')
  assert.equal(page.listing[0]!.category, 'directory')
  assert.equal(page.listing[1]!.handle, 'f00000.txt')
  assert.equal(page.listing[ROW_LIMIT - 1]!.handle, 'f01998.txt')
}))

test('folderPage: exactly ROW_LIMIT is not truncated', withHost(async s => {
  const f = openFiles(s.host)
  const dir = path.join(s.projects, 'exact')
  fs.mkdirSync(dir)
  for (let i = 0; i < ROW_LIMIT; i++) fs.writeFileSync(path.join(dir, `f${i}.txt`), '')
  const page = await f.folderPage(dir)
  assert.equal(page.cutShort, false)
  assert.equal(page.count, ROW_LIMIT)
  assert.equal(page.listing.length, ROW_LIMIT)
}))

test('folderPage: 3,000 files do not hold up the event loop', withHost(async s => {
  const f = openFiles(s.host)
  const dir = path.join(s.projects, 'many')
  fs.mkdirSync(dir)
  for (let i = 0; i < 3000; i++) fs.writeFileSync(path.join(dir, i % 3 === 0 ? `n${i}` : `f${i}.txt`), 'some text')
  let last = performance.now()
  let worst = 0
  const timer = setInterval(() => {
    const now = performance.now()
    worst = Math.max(worst, now - last)
    last = now
  }, 5)
  try {
    const page = await f.folderPage(dir)
    assert.equal(page.count, 3000)
  } finally {
    clearInterval(timer)
  }
  // About a quarter of a second, with generous tolerance for a busy machine.
  assert.ok(worst < 750, `the event loop was held for ${worst.toFixed(0)} ms`)
}))

test('pickerPage: only folders, ~, ~/work, none, home and parent', withHost(async s => {
  const f = openFiles(s.host)
  s.setOutside(true)
  fs.mkdirSync(path.join(s.home, 'work', 'b'), { recursive: true })
  fs.mkdirSync(path.join(s.home, 'work', 'A'))
  fs.mkdirSync(path.join(s.home, 'work', '.hidden'))
  put(path.join(s.home, 'work', 'file.txt'))
  put(path.join(s.home, 'work', 'zfile'))
  fs.mkdirSync(path.join(s.home, '.ssh'))
  fs.mkdirSync(path.join(s.home, '.config', 'gcloud'), { recursive: true })
  fs.mkdirSync(path.join(s.home, 'Library', 'Keychains'), { recursive: true })
  for (const asked of [null, '', '~']) {
    const page = await f.pickerPage(asked)
    assert.equal(page.location, s.home)
    assert.equal(page.userDir, s.home)
    assert.equal(page.spawnedBy, path.dirname(s.home))
    assert.deepEqual(page.directories.map(x => x.handle), ['Library', 'Projects', 'work'])
    assert.deepEqual(Object.keys(page), ['location', 'spawnedBy', 'userDir', 'directories', 'cutShort', 'count'])
  }
  const hidden = await f.pickerPage('~', true)
  assert.deepEqual(hidden.directories.map(x => x.handle), ['.config', 'Library', 'Projects', 'work'])
  const work = await f.pickerPage('~/work')
  assert.equal(work.location, path.join(s.home, 'work'))
  assert.deepEqual(work.directories, [{ handle: 'A', location: path.join(s.home, 'work', 'A') }, { handle: 'b', location: path.join(s.home, 'work', 'b') }])
  assert.equal(work.count, 2)
  assert.equal(work.cutShort, false)
  const withHidden = await f.pickerPage(path.join(s.home, 'work'), true)
  assert.deepEqual(withHidden.directories.map(x => x.handle), ['.hidden', 'A', 'b'])
  for (const row of withHidden.directories) assert.deepEqual(Object.keys(row), ['handle', 'location'])
  const top = await f.pickerPage('/')
  assert.equal(top.spawnedBy, null)
  assert.equal(top.location, '/')
  // Key places are never rows, asked for or as rows.
  const lib = await f.pickerPage('~/Library', true)
  assert.deepEqual(lib.directories, [])
  for (const asked of ['~/.ssh', '~/.config/gcloud', '~/Library/Keychains', s.host.stateDir, s.host.agentDir, '~/LIBRARY/keychains'.replace('~', s.home)]) {
    if (!fs.existsSync(asked.replace('~', s.home))) continue
    const r = await refusal(f.pickerPage(asked, true))
    assert.equal(r.code, 'folder_shut', asked)
  }
}))

test('pickerPage: links lead to folders, judged by where they lead', withHost(async s => {
  const f = openFiles(s.host)
  const app = path.join(s.projects, 'app')
  fs.mkdirSync(path.join(app, 'real'), { recursive: true })
  put(path.join(app, 'file.txt'))
  put(path.join(s.home, '.ssh', 'id_rsa'))
  fs.mkdirSync(path.join(s.home, '.aws'))
  fs.mkdirSync(path.join(s.root, 'outside'))
  link(path.join(app, 'real'), path.join(app, 'to-real'))
  link(path.join(app, 'file.txt'), path.join(app, 'to-file'))
  link(path.join(s.root, 'nowhere'), path.join(app, 'to-nowhere'))
  link(path.join(s.home, '.ssh'), path.join(app, 'to-ssh'))
  link(path.join(s.home, '.aws'), path.join(app, 'plain-name'))
  link(path.join(s.root, 'outside'), path.join(app, 'to-outside'))
  link(s.host.stateDir, path.join(app, 'to-state'))
  fs.mkdirSync(path.join(app, '.gnupg'))
  const page = await f.pickerPage(app, true)
  assert.deepEqual(page.directories, [
    { handle: 'real', location: path.join(app, 'real') },
    { handle: 'to-outside', location: path.join(app, 'to-outside') },
    { handle: 'to-real', location: path.join(app, 'to-real') },
  ])
}))

test('pickerPage: with the setting off, outside the projects folder is beyond_workspaces with setting', withHost(async s => {
  const f = openFiles(s.host)
  fs.mkdirSync(path.join(s.home, 'work'))
  fs.mkdirSync(path.join(s.projects, 'app'))
  for (const asked of [null, '~', '~/work', '/', '/etc', s.root]) {
    const r = await refusal(f.pickerPage(asked))
    assert.deepEqual([r.status, r.code, r.message], [403, 'beyond_workspaces', 'Folders outside your projects folder show once Browse outside projects is on in Settings.'])
    assert.deepEqual(r.extra, { workspacesBase: s.projects, preference: 'browseOutsideProjects' })
  }
  const inside = await f.pickerPage(s.projects)
  assert.deepEqual(inside.directories.map(x => x.handle), ['app'])
  assert.equal((await f.pickerPage(path.join(s.projects, 'app'))).directories.length, 0)
  // Key places still come first.
  fs.mkdirSync(path.join(s.home, '.ssh'))
  assert.equal((await refusal(f.pickerPage('~/.ssh'))).code, 'folder_shut')
}))

test('pickerPage: location_wrong, nothing_there, file_not_folder', withHost(async s => {
  const f = openFiles(s.host)
  s.setOutside(true)
  put(path.join(s.home, 'file.txt'))
  for (const asked of ['relative', 'work/x', '~user', '.', '~x']) {
    const r = await refusal(f.pickerPage(asked))
    assert.deepEqual([r.status, r.code, r.message], [400, 'location_wrong', 'Type a full path, starting with / or ~.'], asked)
  }
  let r = await refusal(f.pickerPage('~/gone'))
  assert.deepEqual([r.status, r.code, r.message], [404, 'nothing_there', 'There’s no folder there.'])
  r = await refusal(f.pickerPage('~/file.txt'))
  assert.deepEqual([r.status, r.code, r.message], [400, 'file_not_folder', 'That’s a file, not a folder.'])
  r = await refusal(f.pickerPage('~/file.txt/below'))
  assert.equal(r.code, 'file_not_folder')
}))

test('pickerPage: over ROW_LIMIT folders', withHost(async s => {
  const f = openFiles(s.host)
  const dir = path.join(s.projects, 'many')
  for (let i = 0; i < 2050; i++) fs.mkdirSync(path.join(dir, `d${String(i).padStart(5, '0')}`), { recursive: true })
  put(path.join(dir, 'a-file.txt'))
  const page = await f.pickerPage(dir)
  assert.equal(page.count, 2050)
  assert.equal(page.cutShort, true)
  assert.equal(page.directories.length, ROW_LIMIT)
  assert.equal(page.directories[0]!.handle, 'd00000')
  assert.equal(page.spawnedBy, s.projects)
}))
