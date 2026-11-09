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
  assert.equal(page.path, app)
  assert.equal(page.total, 10)
  assert.equal(page.truncated, false)
  assert.deepEqual(page.entries.map(e => [e.name, e.kind]), [
    ['adir', 'dir'], ['m-link', 'dir'], ['zdir', 'dir'],
    ['A.md', 'file'], ['b.txt', 'file'], ['bin', 'file'], ['broken', 'file'], ['data.zzz', 'file'], ['empty', 'file'], ['Makefile', 'file'],
  ])
  const by = Object.fromEntries(page.entries.map(e => [e.name, e]))
  const st = fs.statSync(path.join(app, 'b.txt'))
  assert.deepEqual(by['b.txt'], { name: 'b.txt', path: path.join(app, 'b.txt'), kind: 'file', size: 3, mtime: st.mtimeMs, mime: 'text/plain' })
  assert.deepEqual(Object.keys(by['b.txt']!), ['name', 'path', 'kind', 'size', 'mtime', 'mime'])
  assert.equal(by['A.md']!.mime, 'text/markdown')
  assert.equal(by['Makefile']!.mime, 'text/plain') // by first bytes
  assert.equal(by['bin']!.mime, 'application/octet-stream') // by first bytes
  assert.equal(by['data.zzz']!.mime, null) // no type at all
  assert.equal(by['empty']!.mime, null) // size 0: not read
  assert.equal(by['adir']!.mime, null)
  assert.deepEqual(by['broken'], { name: 'broken', path: path.join(app, 'broken'), kind: 'file', size: 0, mtime: 0, mime: null })
  assert.equal(by['m-link']!.locked, undefined)
}))

test('folderPage: the locked rows with the fields in order', withHost(async s => {
  const f = openFiles(s.host)
  const app = path.join(s.projects, 'app')
  put(path.join(app, '.env'), 'X=1')
  put(path.join(app, '.aws', 'config'), 'x')
  put(path.join(s.root, 'outside', 'o.txt'))
  link(path.join(s.root, 'outside', 'o.txt'), path.join(app, 'o.txt'))
  const page = await f.folderPage(app)
  const env = page.entries.find(e => e.name === '.env')!
  assert.deepEqual(Object.keys(env), ['name', 'path', 'kind', 'size', 'mtime', 'mime', 'locked'])
  assert.equal(env.locked, 'secret')
  assert.equal(page.entries.find(e => e.name === '.aws')!.locked, 'folder')
  assert.equal(page.entries.find(e => e.name === 'o.txt')!.locked, 'outside')
}))

test('folderPage: over ROW_LIMIT entries, a folder sorting last still first', withHost(async s => {
  const f = openFiles(s.host)
  const big = path.join(s.projects, 'big')
  fs.mkdirSync(big)
  for (let i = 0; i < 2100; i++) fs.writeFileSync(path.join(big, `f${String(i).padStart(5, '0')}.txt`), '')
  fs.mkdirSync(path.join(big, 'zzzz-folder'))
  fs.writeFileSync(path.join(big, '.DS_Store'), '')
  const page = await f.folderPage(big)
  assert.equal(page.total, 2101)
  assert.equal(page.truncated, true)
  assert.equal(page.entries.length, ROW_LIMIT)
  assert.equal(page.entries[0]!.name, 'zzzz-folder')
  assert.equal(page.entries[0]!.kind, 'dir')
  assert.equal(page.entries[1]!.name, 'f00000.txt')
  assert.equal(page.entries[ROW_LIMIT - 1]!.name, 'f01998.txt')
}))

test('folderPage: exactly ROW_LIMIT is not truncated', withHost(async s => {
  const f = openFiles(s.host)
  const dir = path.join(s.projects, 'exact')
  fs.mkdirSync(dir)
  for (let i = 0; i < ROW_LIMIT; i++) fs.writeFileSync(path.join(dir, `f${i}.txt`), '')
  const page = await f.folderPage(dir)
  assert.equal(page.truncated, false)
  assert.equal(page.total, ROW_LIMIT)
  assert.equal(page.entries.length, ROW_LIMIT)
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
    assert.equal(page.total, 3000)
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
    assert.equal(page.path, s.home)
    assert.equal(page.home, s.home)
    assert.equal(page.parent, path.dirname(s.home))
    assert.deepEqual(page.folders.map(x => x.name), ['Library', 'Projects', 'work'])
    assert.deepEqual(Object.keys(page), ['path', 'parent', 'home', 'folders', 'truncated', 'total'])
  }
  const hidden = await f.pickerPage('~', true)
  assert.deepEqual(hidden.folders.map(x => x.name), ['.config', 'Library', 'Projects', 'work'])
  const work = await f.pickerPage('~/work')
  assert.equal(work.path, path.join(s.home, 'work'))
  assert.deepEqual(work.folders, [{ name: 'A', path: path.join(s.home, 'work', 'A') }, { name: 'b', path: path.join(s.home, 'work', 'b') }])
  assert.equal(work.total, 2)
  assert.equal(work.truncated, false)
  const withHidden = await f.pickerPage(path.join(s.home, 'work'), true)
  assert.deepEqual(withHidden.folders.map(x => x.name), ['.hidden', 'A', 'b'])
  for (const row of withHidden.folders) assert.deepEqual(Object.keys(row), ['name', 'path'])
  const top = await f.pickerPage('/')
  assert.equal(top.parent, null)
  assert.equal(top.path, '/')
  // Key places are never rows, asked for or as rows.
  const lib = await f.pickerPage('~/Library', true)
  assert.deepEqual(lib.folders, [])
  for (const asked of ['~/.ssh', '~/.config/gcloud', '~/Library/Keychains', s.host.stateDir, s.host.agentDir, '~/LIBRARY/keychains'.replace('~', s.home)]) {
    if (!fs.existsSync(asked.replace('~', s.home))) continue
    const r = await refusal(f.pickerPage(asked, true))
    assert.equal(r.code, 'locked_folder', asked)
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
  assert.deepEqual(page.folders, [
    { name: 'real', path: path.join(app, 'real') },
    { name: 'to-outside', path: path.join(app, 'to-outside') },
    { name: 'to-real', path: path.join(app, 'to-real') },
  ])
}))

test('pickerPage: with the setting off, outside the projects folder is outside_projects with setting', withHost(async s => {
  const f = openFiles(s.host)
  fs.mkdirSync(path.join(s.home, 'work'))
  fs.mkdirSync(path.join(s.projects, 'app'))
  for (const asked of [null, '~', '~/work', '/', '/etc', s.root]) {
    const r = await refusal(f.pickerPage(asked))
    assert.deepEqual([r.status, r.code, r.message], [403, 'outside_projects', 'Folders outside your projects folder show once Browse outside projects is on in Settings.'])
    assert.deepEqual(r.extra, { projectsRoot: s.projects, setting: 'browseOutsideProjects' })
  }
  const inside = await f.pickerPage(s.projects)
  assert.deepEqual(inside.folders.map(x => x.name), ['app'])
  assert.equal((await f.pickerPage(path.join(s.projects, 'app'))).folders.length, 0)
  // Key places still come first.
  fs.mkdirSync(path.join(s.home, '.ssh'))
  assert.equal((await refusal(f.pickerPage('~/.ssh'))).code, 'locked_folder')
}))

test('pickerPage: bad_path, not_found, not_a_dir', withHost(async s => {
  const f = openFiles(s.host)
  s.setOutside(true)
  put(path.join(s.home, 'file.txt'))
  for (const asked of ['relative', 'work/x', '~user', '.', '~x']) {
    const r = await refusal(f.pickerPage(asked))
    assert.deepEqual([r.status, r.code, r.message], [400, 'bad_path', 'Type a full path, starting with / or ~.'], asked)
  }
  let r = await refusal(f.pickerPage('~/gone'))
  assert.deepEqual([r.status, r.code, r.message], [404, 'not_found', 'There’s no folder there.'])
  r = await refusal(f.pickerPage('~/file.txt'))
  assert.deepEqual([r.status, r.code, r.message], [400, 'not_a_dir', 'That’s a file, not a folder.'])
  r = await refusal(f.pickerPage('~/file.txt/below'))
  assert.equal(r.code, 'not_a_dir')
}))

test('pickerPage: over ROW_LIMIT folders', withHost(async s => {
  const f = openFiles(s.host)
  const dir = path.join(s.projects, 'many')
  for (let i = 0; i < 2050; i++) fs.mkdirSync(path.join(dir, `d${String(i).padStart(5, '0')}`), { recursive: true })
  put(path.join(dir, 'a-file.txt'))
  const page = await f.pickerPage(dir)
  assert.equal(page.total, 2050)
  assert.equal(page.truncated, true)
  assert.equal(page.folders.length, ROW_LIMIT)
  assert.equal(page.folders[0]!.name, 'd00000')
  assert.equal(page.parent, s.projects)
}))
