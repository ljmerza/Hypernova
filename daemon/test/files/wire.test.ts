// Change 4: what the apps see takes the wire's new names (wire/mapping.tsv, wire/after/*.json).
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { DOWNLOAD_LIMIT, FileRefusal, VIEWER_LIMIT, diskFailure, openFiles } from '../../src/files/core.ts'
import { isRoot, link, makeHost, put, type StandIn } from './host.ts'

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

/** Every key anywhere in a JSON value. */
function keysIn(value: unknown, out = new Set<string>()): Set<string> {
  if (Array.isArray(value)) for (const v of value) keysIn(v, out)
  else if (value && typeof value === 'object') {
    for (const [k, v] of Object.entries(value)) {
      out.add(k)
      keysIn(v, out)
    }
  }
  return out
}

const OLD_LISTING_KEYS = ['path', 'entries', 'truncated', 'total', 'name', 'kind', 'size', 'mtime', 'mime', 'locked']
const OLD_PICKER_KEYS = ['path', 'parent', 'home', 'folders', 'truncated', 'total', 'name']

test('change 4: a folder page has exactly the new keys and kind words', withHost(async s => {
  const f = openFiles(s.host)
  const app = path.join(s.projects, 'files-demo')
  fs.mkdirSync(path.join(app, 'src'), { recursive: true })
  put(path.join(app, '.env'), 'X=1')
  put(path.join(app, 'notes.txt'), 'notes')
  put(path.join(app, '.aws', 'config'), 'x')
  put(path.join(s.root, 'outside', 'o.txt'))
  link(path.join(s.root, 'outside', 'o.txt'), path.join(app, 'o.txt'))
  const page = await f.folderPage(app)
  // The shape of wire/after/rest-files.json.
  assert.deepEqual(Object.keys(page), ['location', 'listing', 'cutShort', 'count'])
  assert.equal(page.location, app)
  assert.equal(page.cutShort, false)
  assert.equal(page.count, 5)
  const by = Object.fromEntries(page.listing.map(e => [e.handle, e]))
  const src = by['src']!
  assert.deepEqual(Object.keys(src), ['handle', 'location', 'category', 'byteCount', 'modifiedTime', 'mediaType'])
  assert.equal(src.location, path.join(app, 'src'))
  assert.equal(src.category, 'directory')
  assert.equal(src.mediaType, null)
  const notes = by['notes.txt']!
  assert.deepEqual(notes, {
    handle: 'notes.txt',
    location: path.join(app, 'notes.txt'),
    category: 'document',
    byteCount: 5,
    modifiedTime: fs.statSync(path.join(app, 'notes.txt')).mtimeMs,
    mediaType: 'text/plain',
  })
  const env = by['.env']!
  assert.deepEqual(Object.keys(env), ['handle', 'location', 'category', 'byteCount', 'modifiedTime', 'mediaType', 'guardedBy'])
  assert.equal(env.guardedBy, 'private')
  assert.equal(by['.aws']!.guardedBy, 'directory')
  assert.equal(by['o.txt']!.guardedBy, 'beyond')
  assert.deepEqual(new Set(page.listing.map(e => e.category)), new Set(['directory', 'document']))
  for (const old of OLD_LISTING_KEYS) assert.ok(!keysIn(page).has(old), `old key ${old}`)
  const words = JSON.stringify(page.listing.map(e => [e.category, e.guardedBy ?? null]))
  for (const old of ['"dir"', '"file"', '"secret"', '"outside"', '"folder"']) assert.ok(!words.includes(old), old)
}))

test('change 4: a picker page has exactly the new keys', withHost(async s => {
  const f = openFiles(s.host)
  fs.mkdirSync(path.join(s.projects, 'app'), { recursive: true })
  fs.mkdirSync(path.join(s.projects, 'demo'))
  put(path.join(s.projects, 'file.txt'))
  const page = await f.pickerPage(s.projects)
  // The shape of wire/after/rest-folders.json.
  assert.deepEqual(page, {
    location: s.projects,
    spawnedBy: s.home,
    userDir: s.home,
    directories: [
      { handle: 'app', location: path.join(s.projects, 'app') },
      { handle: 'demo', location: path.join(s.projects, 'demo') },
    ],
    cutShort: false,
    count: 2,
  })
  assert.deepEqual(Object.keys(page), ['location', 'spawnedBy', 'userDir', 'directories', 'cutShort', 'count'])
  for (const row of page.directories) assert.deepEqual(Object.keys(row), ['handle', 'location'])
  for (const old of OLD_PICKER_KEYS) assert.ok(!keysIn(page).has(old), `old key ${old}`)
}))

test('change 4: turning the browsing setting sends topic messages in the new shapes', withHost(s => {
  const f = openFiles(s.host)
  fs.mkdirSync(path.join(s.home, 'notes'))
  fs.mkdirSync(path.join(s.projects, 'app'))
  const a = { ref: 'a', workFolder: path.join(s.home, 'notes') }
  const b = { ref: 'b', workFolder: path.join(s.projects, 'app') }
  s.sessions.push(a, b)
  // The setting as the overview's computer.browsing (wire/after/snapshot.json).
  assert.deepEqual(f.settingNow(), { openBeyondWorkspaces: false })
  // What a session carries for its folder, by the Session rows.
  assert.deepEqual(f.folderStanding(a.workFolder), { canOpenFolder: false, beyondWorkspaces: true })
  assert.deepEqual(f.folderStanding(b.workFolder), { canOpenFolder: true, beyondWorkspaces: false })

  f.setOutside(true)
  // wire/after/ws-files.json, then one chat.changed for the session whose standing changed.
  assert.deepEqual(s.broadcasts, [
    { topic: 'browsing.changed', browsing: { openBeyondWorkspaces: true } },
    { topic: 'chat.changed', chat: { ref: 'a', workFolder: a.workFolder } },
  ])
  for (const m of s.broadcasts) {
    assert.ok(!('t' in m))
    assert.deepEqual(Object.keys(m).slice(0, 1), ['topic'])
  }
  assert.deepEqual(f.folderStanding(a.workFolder), { canOpenFolder: true, beyondWorkspaces: true })
  // The log line is not the wire: unchanged.
  assert.deepEqual(s.logs, [['browse outside projects:', 'on']])
}))

test('change 4: a refused path gives the new error code and fields', withHost(async s => {
  const f = openFiles(s.host)
  put(path.join(s.home, 'notes', 'n.txt'))
  s.sessions.push({ ref: 'n', workFolder: path.join(s.home, 'notes') })
  put(path.join(s.home, '.ssh', 'id_rsa'), 'k')
  put(path.join(s.projects, 'app', '.env'), 'X=1')
  put(path.join(s.projects, 'app', 'big.bin'))
  fs.truncateSync(path.join(s.projects, 'app', 'big.bin'), VIEWER_LIMIT + 1)

  // Outside the projects folder, the setting would open it.
  let r = await refusal(f.findFile(path.join(s.home, 'notes', 'n.txt'), null))
  assert.deepEqual([r.status, r.code], [403, 'beyond_workspaces'])
  assert.deepEqual(r.extra, { workspacesBase: s.projects, preference: 'openBeyondWorkspaces' })
  assert.deepEqual(f.decide(path.join(s.home, 'notes', 'n.txt')), { allowed: false, code: 'beyond_workspaces', settingWouldOpen: true })
  // A key place.
  r = await refusal(f.findFile(path.join(s.home, '.ssh', 'id_rsa'), null))
  assert.deepEqual([r.status, r.code], [403, 'folder_shut'])
  assert.deepEqual(f.decide(path.join(s.home, '.ssh', 'id_rsa')), { allowed: false, code: 'folder_shut', settingWouldOpen: false })
  // A file with keys.
  r = await refusal(f.findFile(path.join(s.projects, 'app', '.env'), DOWNLOAD_LIMIT))
  assert.deepEqual([r.status, r.code], [403, 'private_file'])
  // Gone.
  r = await refusal(f.findFile(path.join(s.projects, 'app', 'gone.txt'), null))
  assert.deepEqual([r.status, r.code], [404, 'nothing_there'])
  // Too large.
  r = await refusal(f.findFile(path.join(s.projects, 'app', 'big.bin'), null))
  assert.deepEqual([r.status, r.code], [413, 'oversized'])
  assert.deepEqual(r.extra, { byteCount: VIEWER_LIMIT + 1, upper: VIEWER_LIMIT })
  // An attachment gone.
  r = await refusal(f.findFile(path.join(s.host.attachmentsDir, 'old.png'), null))
  assert.deepEqual([r.status, r.code], [404, 'upload_missing'])
  // The picker's own refusals.
  r = await refusal(f.pickerPage('relative'))
  assert.deepEqual([r.status, r.code], [400, 'location_wrong'])
  r = await refusal(f.pickerPage('~/nowhere'))
  assert.deepEqual([r.status, r.code], [404, 'nothing_there'])
  // Sentences are unchanged.
  assert.equal(r.message, 'There’s no folder there.')
}))

test('change 5: the outside-the-folders refusal carries workspacesBase and preference', withHost(async s => {
  const f = openFiles(s.host)
  put(path.join(s.home, 'notes', 'n.txt'))
  s.sessions.push({ ref: 'n', workFolder: path.join(s.home, 'notes') })

  // The setting would open it: workspacesBase and preference, in that order, and no old key.
  for (const r of [
    await refusal(f.findFile(path.join(s.home, 'notes', 'n.txt'), null)),
    await refusal(f.folderPage(path.join(s.home, 'notes'))),
    await refusal(f.pickerPage(path.join(s.home, 'notes'))),
  ]) {
    assert.deepEqual([r.status, r.code], [403, 'beyond_workspaces'])
    assert.deepEqual(r.extra, { workspacesBase: s.projects, preference: 'openBeyondWorkspaces' })
    assert.deepEqual(Object.keys(r.extra ?? {}), ['workspacesBase', 'preference'])
    assert.ok(!('projectsRoot' in (r.extra ?? {})) && !('setting' in (r.extra ?? {})))
  }
  // Outside the home folder: workspacesBase alone.
  const r = await refusal(f.findFile('/etc/hostname', null))
  assert.deepEqual([r.status, r.code, r.extra], [403, 'beyond_workspaces', { workspacesBase: s.projects }])
  // Too large: byteCount and upper.
  put(path.join(s.projects, 'big.bin'))
  fs.truncateSync(path.join(s.projects, 'big.bin'), VIEWER_LIMIT + 1)
  const big = await refusal(f.findFile(path.join(s.projects, 'big.bin'), null))
  assert.deepEqual(Object.keys(big.extra ?? {}), ['byteCount', 'upper'])
}))

test('change 6: a file for a folder, a folder for a file, and opening refused come with their new codes', withHost(async s => {
  const f = openFiles(s.host)
  const old = /^(not_a_dir|is_dir|unreadable)$/
  const file = put(path.join(s.projects, 'f.txt'))
  const dir = path.join(s.projects, 'dir')
  fs.mkdirSync(dir)

  // A folder asked for, but it is a file: folderPage, pickerPage, findFile below a file, the disk-failure table.
  for (const r of [
    await refusal(f.folderPage(file)),
    await refusal(f.pickerPage(file)),
    await refusal(f.findFile(path.join(file, 'below'), null)),
    diskFailure(Object.assign(new Error('x'), { code: 'ENOTDIR' }), 'folder', 'server', false),
  ]) {
    assert.deepEqual([r.status, r.code, r.message], [400, 'file_not_folder', 'That’s a file, not a folder.'])
  }

  // A file asked for, but it is a folder: findFile, the disk-failure table.
  for (const r of [
    await refusal(f.findFile(dir, null)),
    await refusal(f.findFile(dir, DOWNLOAD_LIMIT)),
    diskFailure(Object.assign(new Error('x'), { code: 'EISDIR' }), 'file', 'server', false),
  ]) {
    assert.deepEqual([r.status, r.code, r.message], [400, 'folder_not_file', 'That’s a folder, not a file.'])
  }

  // The computer won't let the server open it: EACCES anywhere, EPERM off a Mac. The Mac's own refusal keeps its code.
  for (const [code, onMac, what] of [['EACCES', false, 'file'], ['EACCES', true, 'folder'], ['EPERM', false, 'folder']] as const) {
    const r = diskFailure(Object.assign(new Error('x'), { code }), what, onMac ? 'Mac' : 'server', onMac)
    assert.deepEqual([r.status, r.code, r.message], [403, 'opening_refused', `Hypernova isn’t allowed to open this ${what} on this computer.`], code)
  }
  assert.equal(diskFailure(Object.assign(new Error('x'), { code: 'EPERM' }), 'file', 'Mac', true).code, 'computer_privacy')
  if (!isRoot) {
    const closed = path.join(s.projects, 'closed')
    put(path.join(closed, 'x.txt'), 'inside')
    fs.chmodSync(closed, 0o000)
    for (const r of [await refusal(f.folderPage(closed)), await refusal(f.findFile(path.join(closed, 'x.txt'), null))]) {
      assert.deepEqual([r.status, r.code], [403, 'opening_refused'])
      assert.doesNotMatch(r.code, old)
    }
    assert.deepEqual(await f.folderReadable(closed), { code: 'opening_refused', message: 'Hypernova isn’t allowed to open this folder on this computer.' })
  }
}))

test('change 7: a refusal outside the allowed folders with the setting off names the setting openBeyondWorkspaces', withHost(async s => {
  const f = openFiles(s.host)
  put(path.join(s.home, 'notes', 'n.txt'))
  s.sessions.push({ ref: 'n', workFolder: path.join(s.home, 'notes') })
  assert.equal(f.outsideOn(), false)

  for (const r of [
    await refusal(f.findFile(path.join(s.home, 'notes', 'n.txt'), null)),
    await refusal(f.findFile(path.join(s.home, 'notes', 'n.txt'), DOWNLOAD_LIMIT)),
    await refusal(f.folderPage(path.join(s.home, 'notes'))),
    await refusal(f.pickerPage(path.join(s.home, 'notes'))),
    await refusal(f.pickerPage('/etc')),
  ]) {
    assert.deepEqual([r.status, r.code], [403, 'beyond_workspaces'])
    assert.equal(r.extra?.preference, 'openBeyondWorkspaces')
    assert.ok(!JSON.stringify(r.extra).includes('browseOutsideProjects'))
  }
  // The setting's own word elsewhere is unchanged: the wire state uses the same name.
  assert.deepEqual(f.settingNow(), { openBeyondWorkspaces: false })
}))
