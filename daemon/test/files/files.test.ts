import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { execFileSync } from 'node:child_process'
import { DOWNLOAD_LIMIT, FileRefusal, ROW_LIMIT, VIEWER_LIMIT, diskFailure, openFiles } from '../../src/files/core.ts'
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

function sized(file: string, size: number): string {
  fs.mkdirSync(path.dirname(file), { recursive: true })
  fs.writeFileSync(file, '')
  fs.truncateSync(file, size) // sparse
  return file
}

test('limits are the given numbers', () => {
  assert.equal(VIEWER_LIMIT, 20 * 1024 * 1024)
  assert.equal(DOWNLOAD_LIMIT, 500 * 1024 * 1024)
  assert.equal(ROW_LIMIT, 2000)
})

test('findFile: a file in a project opens, with its type', withHost(async s => {
  const f = openFiles(s.host)
  const file = put(path.join(s.projects, 'app', 'a.txt'), 'hello')
  const info = await f.findFile(file, null)
  const st = fs.statSync(file)
  assert.deepEqual(info, { real: file, size: 5, modified: st.mtimeMs, contentType: 'text/plain', ownAttachment: false, viewOnly: false })
  assert.deepEqual(Object.keys(info), ['real', 'size', 'modified', 'contentType', 'ownAttachment', 'viewOnly'])
  // By first bytes, when the name has no extension.
  put(path.join(s.projects, 'app', 'README'), 'plain words')
  assert.equal((await f.findFile(path.join(s.projects, 'app', 'README'), null)).contentType, 'text/plain')
  put(path.join(s.projects, 'app', 'blob'), Buffer.from([1, 0, 2]))
  assert.equal((await f.findFile(path.join(s.projects, 'app', 'blob'), null)).contentType, 'application/octet-stream')
  // Neither by name nor by content: the default.
  put(path.join(s.projects, 'app', 'x.zzz'), 'words')
  assert.equal((await f.findFile(path.join(s.projects, 'app', 'x.zzz'), DOWNLOAD_LIMIT)).contentType, 'application/octet-stream')
}))

test('findFile: refusals with exact words', withHost(async s => {
  const f = openFiles(s.host)
  fs.mkdirSync(path.join(s.projects, 'app', 'dir'), { recursive: true })
  let r = await refusal(f.findFile(path.join(s.projects, 'app', 'dir'), null))
  assert.deepEqual([r.status, r.code, r.message], [400, 'folder_not_file', 'That’s a folder, not a file.'])
  r = await refusal(f.findFile(path.join(s.projects, 'app', 'gone.txt'), null))
  assert.deepEqual([r.status, r.code, r.message], [404, 'nothing_there', 'That file isn’t on the server any more.'])
  put(path.join(s.projects, 'app', 'f.txt'))
  r = await refusal(f.findFile(path.join(s.projects, 'app', 'f.txt', 'below'), null))
  assert.deepEqual([r.status, r.code, r.message], [400, 'file_not_folder', 'That’s a file, not a folder.'])
  r = await refusal(f.findFile('', null))
  assert.deepEqual([r.status, r.code], [403, 'beyond_workspaces'])
  assert.deepEqual(r.extra, { workspacesBase: s.projects })
}))

test('folderPage: refusals with exact words', withHost(async s => {
  const f = openFiles(s.host)
  const file = put(path.join(s.projects, 'f.txt'))
  let r = await refusal(f.folderPage(file))
  assert.deepEqual([r.status, r.code, r.message], [400, 'file_not_folder', 'That’s a file, not a folder.'])
  r = await refusal(f.folderPage(path.join(s.projects, 'gone')))
  assert.deepEqual([r.status, r.code, r.message], [404, 'nothing_there', 'That folder isn’t on the server any more.'])
}))

test('folderPage and findFile: opening_refused on a mode-000 folder', { skip: isRoot && 'running as root' }, withHost(async s => {
  const f = openFiles(s.host)
  const dir = path.join(s.projects, 'closed')
  put(path.join(dir, 'x.txt'), 'inside')
  fs.chmodSync(dir, 0o000)
  let r = await refusal(f.folderPage(dir))
  assert.deepEqual([r.status, r.code, r.message], [403, 'opening_refused', 'Hypernova isn’t allowed to open this folder on this computer.'])
  r = await refusal(f.findFile(path.join(dir, 'x.txt'), null))
  assert.deepEqual([r.status, r.code, r.message], [403, 'opening_refused', 'Hypernova isn’t allowed to open this file on this computer.'])
  assert.doesNotMatch(JSON.stringify([r.message, r.extra]), /EACCES|permission|closed/i)
}))

test('the failure table, the Mac words by a fake EPERM, and no system text', () => {
  const sys = (code: string) => Object.assign(new Error(`${code}: system words, open '/secret/path'`), { code })
  const table: Array<[string, boolean, 'folder' | 'file', number, string, string]> = [
    ['ENOENT', false, 'file', 404, 'nothing_there', 'That file isn’t on the server any more.'],
    ['ELOOP', false, 'folder', 404, 'nothing_there', 'That folder isn’t on the server any more.'],
    ['ENOTDIR', false, 'folder', 400, 'file_not_folder', 'That’s a file, not a folder.'],
    ['EISDIR', false, 'file', 400, 'folder_not_file', 'That’s a folder, not a file.'],
    ['EPERM', true, 'folder', 403, 'computer_privacy', 'macOS doesn’t let Hypernova open this folder. Allow it on the Mac: System Settings → Privacy & Security → Files and Folders (or Full Disk Access) → node.'],
    ['EPERM', true, 'file', 403, 'computer_privacy', 'macOS doesn’t let Hypernova open this file. Allow it on the Mac: System Settings → Privacy & Security → Files and Folders (or Full Disk Access) → node.'],
    ['EPERM', false, 'file', 403, 'opening_refused', 'Hypernova isn’t allowed to open this file on this computer.'],
    ['EACCES', true, 'folder', 403, 'opening_refused', 'Hypernova isn’t allowed to open this folder on this computer.'],
    ['EIO', false, 'file', 500, 'failure_inside', 'Couldn’t open that file.'],
  ]
  for (const [code, onMac, what, status, wire, message] of table) {
    const machine = onMac ? 'Mac' : 'server'
    const r = diskFailure(sys(code), what, machine, onMac)
    assert.ok(r instanceof FileRefusal)
    assert.deepEqual([r.status, r.code, r.message], [status, wire, message.replace('server', machine)], code)
    assert.doesNotMatch(r.message, /system words|secret/)
    assert.equal(r.extra, undefined)
  }
  assert.equal(diskFailure('weird', 'file', 'server', false).code, 'failure_inside')
  assert.equal(diskFailure(new Error('no code'), 'file', 'server', false).message, 'Couldn’t open that file.')
})

test('a Mac host says Mac in its words', withHost(async s => {
  const f = openFiles(s.host)
  const r = await refusal(f.findFile(path.join(s.projects, 'gone.txt'), null))
  assert.equal(r.message, 'That file isn’t on the Mac any more.')
  const k = await refusal(f.findFile(path.join(s.home, '.ssh', 'x'), null))
  assert.equal(k.message, 'Keys, passwords and private data live there, so it stays on the Mac.')
}, { onMac: true }))

test('findFile: limits exactly at the edge', withHost(async s => {
  const f = openFiles(s.host)
  const edge = sized(path.join(s.projects, 'edge.bin'), VIEWER_LIMIT)
  const over = sized(path.join(s.projects, 'over.bin'), VIEWER_LIMIT + 1)
  assert.equal((await f.findFile(edge, null)).size, VIEWER_LIMIT)
  let r = await refusal(f.findFile(over, null))
  assert.deepEqual([r.status, r.code, r.message], [413, 'oversized', 'That file is 20 MB; the phone opens files up to 20 MB.'])
  assert.deepEqual(r.extra, { byteCount: VIEWER_LIMIT + 1, upper: VIEWER_LIMIT })
  // A download.
  assert.equal((await f.findFile(over, DOWNLOAD_LIMIT)).size, VIEWER_LIMIT + 1)
  const huge = sized(path.join(s.projects, 'huge.bin'), DOWNLOAD_LIMIT + 1)
  const atDownload = sized(path.join(s.projects, 'at.bin'), DOWNLOAD_LIMIT)
  assert.equal((await f.findFile(atDownload, DOWNLOAD_LIMIT)).size, DOWNLOAD_LIMIT)
  r = await refusal(f.findFile(huge, DOWNLOAD_LIMIT))
  assert.equal(r.message, 'That file is 500 MB; the phone downloads files up to 500 MB.')
  assert.deepEqual(r.extra, { byteCount: DOWNLOAD_LIMIT + 1, upper: DOWNLOAD_LIMIT })
  // Another limit is "opens", and small sizes are in KB.
  const small = put(path.join(s.projects, 'small.txt'), 'x'.repeat(1001))
  r = await refusal(f.findFile(small, 1000))
  assert.equal(r.message, 'That file is 1 KB; the phone opens files up to 1 KB.')
  assert.deepEqual(r.extra, { byteCount: 1001, upper: 1000 })
  const tiny = put(path.join(s.projects, 'tiny.txt'), 'xx')
  r = await refusal(f.findFile(tiny, 1))
  assert.equal(r.message, 'That file is 1 KB; the phone opens files up to 1 KB.')
  const mid = put(path.join(s.projects, 'mid.txt'), 'x'.repeat(1024 * 1024 + 600 * 1024))
  r = await refusal(f.findFile(mid, 700 * 1024))
  assert.equal(r.message, 'That file is 2 MB; the phone opens files up to 700 KB.')
}))

test('findFile: attachments, their limit, and upload_missing', withHost(async s => {
  const f = openFiles(s.host)
  const dir = s.host.attachmentsDir
  const edge = sized(path.join(dir, 'a1', 'photo.png'), 1000)
  const over = sized(path.join(dir, 'a2', 'big.png'), 1001)
  const info = await f.findFile(edge, null)
  assert.equal(info.ownAttachment, true)
  assert.equal(info.viewOnly, false)
  assert.equal(info.contentType, 'image/png')
  const r = await refusal(f.findFile(over, null))
  assert.deepEqual([r.status, r.code, r.message], [413, 'oversized', 'That file is 1 KB; the phone opens files up to 1 KB.'])
  assert.deepEqual(r.extra, { byteCount: 1001, upper: 1000 })
  // A download of an attachment uses the download's limit.
  assert.equal((await f.findFile(over, DOWNLOAD_LIMIT)).size, 1001)
  // An attachment is never judged by its name.
  const key = put(path.join(dir, 'a3', 'server.key'), 'k')
  assert.equal((await f.findFile(key, null)).ownAttachment, true)
  const gone = await refusal(f.findFile(path.join(dir, 'a9', 'gone.png'), null))
  assert.deepEqual([gone.status, gone.code, gone.message], [404, 'upload_missing', 'This attachment is no longer on the server (they’re kept for 30 days).'])
  const gone2 = await refusal(f.findFile(path.join(dir, 'a1', '..', 'a9', 'x.png'), DOWNLOAD_LIMIT))
  assert.equal(gone2.code, 'upload_missing')
  // The folder itself is not "inside" it.
  const self = await refusal(f.findFile(dir, null))
  assert.equal(self.code, 'folder_shut')
}, { attachmentLimit: 1000 }))

test('a file with keys: listed but never opened; a link named notes.txt to a key; .env leading to plain', withHost(async s => {
  const f = openFiles(s.host)
  const app = path.join(s.projects, 'app')
  put(path.join(app, '.env'), 'TOKEN=1')
  put(path.join(app, 'server.key'), 'k')
  put(path.join(app, 'id_rsa'), 'k')
  put(path.join(app, 'plain.txt'), 'plain')
  put(path.join(app, 'keys', 'cert.pem'), 'k')
  link(path.join(app, 'keys', 'cert.pem'), path.join(app, 'notes.txt'))
  link(path.join(app, 'plain.txt'), path.join(app, 'linked-env', '.env'))
  for (const name of ['.env', 'server.key', 'id_rsa', 'notes.txt']) {
    for (const max of [null, DOWNLOAD_LIMIT, 10]) {
      const r = await refusal(f.findFile(path.join(app, name), max))
      assert.deepEqual([r.status, r.code, r.message], [403, 'private_file', 'Files with keys and passwords stay on the server.'], name)
      assert.equal(r.extra, undefined)
    }
  }
  const info = await f.findFile(path.join(app, 'linked-env', '.env'), null)
  assert.equal(info.real, path.join(app, 'plain.txt'))
  const page = await f.folderPage(app)
  const env = page.listing.find(e => e.handle === '.env')!
  assert.equal(env.guardedBy, 'private')
  assert.equal(env.mediaType, 'text/plain') // by first bytes: .env has no extension
  assert.equal(page.listing.find(e => e.handle === 'server.key')!.guardedBy, 'private')
  assert.equal(page.listing.find(e => e.handle === 'notes.txt')!.guardedBy, 'private')
  assert.equal(page.listing.find(e => e.handle === 'notes.txt')!.mediaType, 'text/plain')
  assert.equal(page.listing.find(e => e.handle === 'plain.txt')!.guardedBy, undefined)
  assert.ok(!('guardedBy' in page.listing.find(e => e.handle === 'plain.txt')!))
}))

test('change 10: .lesshst and lesshst are listed as private and never opened, as .bash_history', withHost(async s => {
  const f = openFiles(s.host)
  const app = path.join(s.projects, 'app')
  const names = ['.bash_history', '.lesshst', 'lesshst', '.LessHst', 'LESSHST']
  for (const name of names) put(path.join(app, name), 'search words')
  put(path.join(app, 'state', 'lesshst'), 'search words')
  for (const near of ['.lesshst.bak', 'lesshst.txt', 'my-lesshst', '.lesskey']) put(path.join(app, near), 'plain')
  const shut = [...names.map(n => path.join(app, n)), path.join(app, 'state', 'lesshst')]
  for (const p of shut) {
    for (const max of [null, DOWNLOAD_LIMIT]) {
      const r = await refusal(f.findFile(p, max))
      assert.deepEqual([r.status, r.code, r.message], [403, 'private_file', 'Files with keys and passwords stay on the server.'], p)
    }
  }
  const page = await f.folderPage(app)
  for (const name of names) assert.equal(page.listing.find(e => e.handle === name)!.guardedBy, 'private', name)
  const inner = await f.folderPage(path.join(app, 'state'))
  assert.equal(inner.listing.find(e => e.handle === 'lesshst')!.guardedBy, 'private')
  for (const near of ['.lesshst.bak', 'lesshst.txt', 'my-lesshst', '.lesskey']) {
    assert.equal(page.listing.find(e => e.handle === near)!.guardedBy, undefined, near)
    assert.equal((await f.findFile(path.join(app, near), null)).real, path.join(app, near))
  }
}))

test('a folder of keys: folderPage private_file, pickerPage folder_shut, no picker row', withHost(async s => {
  const f = openFiles(s.host)
  const app = path.join(s.projects, 'app')
  put(path.join(app, '.ssh', 'id_rsa'), 'k')
  put(path.join(app, '.config', 'gcloud', 'x.json'), 'k')
  fs.mkdirSync(path.join(app, 'src'))
  let r = await refusal(f.folderPage(path.join(app, '.ssh')))
  assert.deepEqual([r.status, r.code, r.message], [403, 'private_file', 'Folders with keys stay on the server.'])
  r = await refusal(f.folderPage(path.join(app, '.config', 'gcloud')))
  assert.equal(r.code, 'private_file')
  r = await refusal(f.pickerPage(path.join(app, '.ssh')))
  assert.deepEqual([r.status, r.code, r.message], [403, 'folder_shut', 'Keys, passwords and private data live there, so it stays on the server.'])
  const picker = await f.pickerPage(app, true)
  assert.deepEqual(picker.directories.map(x => x.handle), ['.config', 'src'])
  const page = await f.folderPage(app)
  assert.equal(page.listing.find(e => e.handle === '.ssh')!.guardedBy, 'directory')
  assert.equal(page.listing.find(e => e.handle === 'src')!.guardedBy, undefined)
}))

// ---- plans ----

function planHost(s: StandIn) {
  const codexPlans = path.join(s.home, '.codex', 'plans')
  const agentPlans = path.join(s.host.agentDir, 'plans')
  put(path.join(codexPlans, 'a.md'), '# plan A')
  put(path.join(codexPlans, 'deep', 'er', 'B.MD'), '# plan B')
  put(path.join(agentPlans, 'c.Md'), '# plan C')
  put(path.join(agentPlans, 'x', 'y', 'd.md'), '# plan D')
  return { codexPlans, agentPlans }
}

test('plans: open by findFile with max null, whatever the setting, view only', withHost(async s => {
  const f = openFiles(s.host)
  const { codexPlans, agentPlans } = planHost(s)
  for (const outside of [false, true]) {
    s.setOutside(outside)
    for (const p of [path.join(codexPlans, 'a.md'), path.join(codexPlans, 'deep', 'er', 'B.MD'), path.join(agentPlans, 'c.Md'), path.join(agentPlans, 'x', 'y', 'd.md')]) {
      const info = await f.findFile(p, null)
      assert.equal(info.viewOnly, true, p)
      assert.equal(info.ownAttachment, false)
      assert.equal(info.real, p)
      assert.equal(info.contentType, 'text/markdown')
      // Never as a download, and never listed.
      const r = await refusal(f.findFile(p, DOWNLOAD_LIMIT))
      assert.equal(r.code, 'folder_shut')
      assert.deepEqual(f.decide(p), { allowed: false, code: 'folder_shut', settingWouldOpen: false })
      assert.equal(f.standing(p), 'none')
    }
    for (const dir of [codexPlans, path.join(codexPlans, 'deep'), path.join(s.home, '.codex'), agentPlans, s.host.agentDir]) {
      assert.equal((await refusal(f.folderPage(dir))).code, 'folder_shut', dir)
    }
    s.setOutside(true)
    for (const dir of [codexPlans, path.join(codexPlans, 'deep'), path.join(s.home, '.codex'), agentPlans, s.host.agentDir]) {
      assert.equal((await refusal(f.pickerPage(dir, true))).code, 'folder_shut', dir)
    }
    assert.ok(!(await f.pickerPage(s.home, true)).directories.some(x => x.handle === '.codex'))
  }
}))

test('plans: everything else there is folder_shut', withHost(async s => {
  const f = openFiles(s.host)
  const { codexPlans, agentPlans } = planHost(s)
  put(path.join(codexPlans, 'notes.txt'), 'n')
  put(path.join(codexPlans, 'x.md.bak'), 'n')
  put(path.join(codexPlans, '.env.md'), 'n')
  put(path.join(codexPlans, '.ssh', 'hidden.md'), 'n')
  put(path.join(codexPlans, '.md'), 'n')
  put(path.join(s.home, '.codex', 'config.toml'), 'n')
  put(path.join(s.home, '.codex', 'notes.md'), 'n')
  put(path.join(s.host.agentDir, 'credentials.json'), 'n')
  put(path.join(s.host.agentDir, 'other.md'), 'n')
  put(path.join(s.home, '.ssh', 'id_rsa'), 'k')
  put(path.join(s.home, '.ssh', 'notes.md'), 'k')
  link(path.join(s.home, '.ssh', 'id_rsa'), path.join(codexPlans, 'link.md'))
  link(path.join(s.home, '.ssh', 'notes.md'), path.join(agentPlans, 'link2.md'))
  link(path.join(s.home, '.ssh', 'notes.md'), path.join(s.projects, 'x.md'))
  fs.mkdirSync(path.join(codexPlans, 'folder.md'))
  link(path.join(s.root, 'nowhere.md'), path.join(codexPlans, 'broken.md'))
  execFileSync('mkfifo', [path.join(codexPlans, 'pipe.md')])
  const refused = [
    path.join(codexPlans, 'notes.txt'),
    path.join(codexPlans, 'x.md.bak'),
    path.join(codexPlans, '.env.md'),
    path.join(codexPlans, '.ssh', 'hidden.md'),
    path.join(codexPlans, '.md'),
    path.join(s.home, '.codex', 'config.toml'),
    path.join(s.home, '.codex', 'notes.md'),
    path.join(s.host.agentDir, 'credentials.json'),
    path.join(s.host.agentDir, 'other.md'),
    path.join(codexPlans, 'link.md'),
    path.join(agentPlans, 'link2.md'),
    path.join(s.projects, 'x.md'),
    path.join(codexPlans, 'folder.md'),
    path.join(codexPlans, 'broken.md'),
    path.join(codexPlans, 'pipe.md'),
    `${codexPlans}/../notes.md`,
    `${codexPlans}/../plans/../config.toml`,
    `${agentPlans}/../other.md`,
    `${agentPlans}/x/../../credentials.json`,
  ]
  for (const outside of [false, true]) {
    s.setOutside(outside)
    s.sessions.length = 0
    if (outside) s.sessions.push({ ref: 'h', workFolder: s.home })
    for (const p of refused) {
      const r = await refusal(f.findFile(p, null))
      assert.equal(r.code, 'folder_shut', p)
      assert.equal(r.status, 403)
    }
  }
  // A plan reached by `..` that stays inside plans is still a plan.
  assert.equal((await f.findFile(`${codexPlans}/deep/../a.md`, null)).viewOnly, true)
}))

test('plans: gone since is nothing_there; too large is 413 with viewOnly', withHost(async s => {
  const f = openFiles(s.host)
  const { codexPlans } = planHost(s)
  let r = await refusal(f.findFile(path.join(codexPlans, 'gone.md'), null))
  assert.deepEqual([r.status, r.code, r.message], [404, 'nothing_there', 'That file isn’t on the server any more.'])
  r = await refusal(f.findFile(path.join(codexPlans, 'gone.md'), DOWNLOAD_LIMIT))
  assert.equal(r.code, 'folder_shut')
  sized(path.join(codexPlans, 'big.md'), VIEWER_LIMIT + 1)
  sized(path.join(codexPlans, 'edge.md'), VIEWER_LIMIT)
  assert.equal((await f.findFile(path.join(codexPlans, 'edge.md'), null)).viewOnly, true)
  r = await refusal(f.findFile(path.join(codexPlans, 'big.md'), null))
  assert.deepEqual([r.status, r.code], [413, 'oversized'])
  assert.deepEqual(r.extra, { byteCount: VIEWER_LIMIT + 1, upper: VIEWER_LIMIT, viewOnly: true })
}))

test('plans: a plans folder that is itself a link elsewhere opens nothing', withHost(async s => {
  const f = openFiles(s.host)
  put(path.join(s.root, 'elsewhere', 'a.md'), 'elsewhere')
  put(path.join(s.projects, 'p', 'a.md'), 'project')
  link(path.join(s.root, 'elsewhere'), path.join(s.home, '.codex', 'plans'))
  link(path.join(s.projects, 'p'), path.join(s.host.agentDir, 'plans'))
  let r = await refusal(f.findFile(path.join(s.home, '.codex', 'plans', 'a.md'), null))
  assert.equal(r.code, 'beyond_workspaces')
  // Through the agent folder's plans link, it is just the project's file, never a plan.
  const info = await f.findFile(path.join(s.host.agentDir, 'plans', 'a.md'), null)
  assert.equal(info.viewOnly, false)
  assert.equal(info.real, path.join(s.projects, 'p', 'a.md'))
  r = await refusal(f.findFile(path.join(s.root, 'elsewhere', 'a.md'), null))
  assert.equal(r.code, 'beyond_workspaces')
}))

test('plans: a plan folder moved by a link still works, read fresh each time', withHost(async s => {
  const f = openFiles(s.host)
  put(path.join(s.root, 'codex-real', 'plans', 'a.md'), '# moved')
  link(path.join(s.root, 'codex-real'), path.join(s.home, '.codex'))
  let info = await f.findFile(path.join(s.home, '.codex', 'plans', 'a.md'), null)
  assert.equal(info.real, path.join(s.root, 'codex-real', 'plans', 'a.md'))
  assert.equal(info.viewOnly, true)
  // Replace the link with another target; no clock change: still works, because plans read their folders fresh.
  put(path.join(s.root, 'codex-new', 'plans', 'b.md'), '# new')
  fs.unlinkSync(path.join(s.home, '.codex'))
  link(path.join(s.root, 'codex-new'), path.join(s.home, '.codex'))
  info = await f.findFile(path.join(s.home, '.codex', 'plans', 'b.md'), null)
  assert.equal(info.real, path.join(s.root, 'codex-new', 'plans', 'b.md'))
  assert.equal(info.viewOnly, true)
  // The old place is no plan any more.
  const r = await refusal(f.findFile(path.join(s.root, 'codex-real', 'plans', 'a.md'), null))
  assert.equal(r.code, 'beyond_workspaces')
}))

test('plans: a home whose .codex was replaced by a link after a first check', withHost(async s => {
  const f = openFiles(s.host)
  put(path.join(s.home, '.codex', 'plans', 'a.md'), '# first')
  assert.equal((await f.findFile(path.join(s.home, '.codex', 'plans', 'a.md'), null)).viewOnly, true)
  fs.rmSync(path.join(s.home, '.codex'), { recursive: true })
  put(path.join(s.root, 'moved', 'plans', 'a.md'), '# moved')
  link(path.join(s.root, 'moved'), path.join(s.home, '.codex'))
  const info = await f.findFile(path.join(s.home, '.codex', 'plans', 'a.md'), null)
  assert.equal(info.viewOnly, true)
  assert.equal(info.real, path.join(s.root, 'moved', 'plans', 'a.md'))
}))

test('plans: an agent folder reached through a link', () => {
  const s = makeHost()
  try {
    const realAgent = path.join(s.root, 'agent-real')
    put(path.join(realAgent, 'plans', 'p.md'), '# p')
    const linked = path.join(s.root, 'agent-link')
    fs.symlinkSync(realAgent, linked)
    const f = openFiles({ ...s.host, agentDir: linked })
    return f.findFile(path.join(linked, 'plans', 'p.md'), null).then(info => {
      assert.equal(info.viewOnly, true)
      assert.equal(info.real, path.join(realAgent, 'plans', 'p.md'))
      assert.equal(f.isKeyPlace(path.join(realAgent, 'plans')), true)
    }).finally(() => s.cleanup())
  } catch (err) {
    s.cleanup()
    throw err
  }
})
