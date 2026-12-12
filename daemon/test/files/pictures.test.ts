// Change 2: a session's own pictures, for viewing only; and `~/` in a file's path.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as http from 'node:http'
import type { AddressInfo } from 'node:net'
import * as path from 'node:path'
import { execFileSync } from 'node:child_process'
import { DOWNLOAD_LIMIT, FileRefusal, VIEWER_LIMIT, openFiles } from '../../src/files/core.ts'
import { link, makeHost, put, type StandIn, type StandInOptions } from './host.ts'
import { tellsCaseApart } from './case.ts'

const MARKER = 'MARKER-pic-77e1-DO-NOT-LEAK'

const PNG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 1, 2, 3])
const JPEG = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0, 16, 0x4a, 0x46, 0x49, 0x46, 0, 1, 9, 9])
const GIF87 = Buffer.concat([Buffer.from('GIF87a', 'latin1'), Buffer.from([1, 0, 1, 0, 0, 0, 0])])
const GIF89 = Buffer.concat([Buffer.from('GIF89a', 'latin1'), Buffer.from([1, 0, 1, 0, 0, 0, 0])])
const WEBP = Buffer.concat([Buffer.from('RIFF', 'latin1'), Buffer.from([0x24, 0, 0, 0]), Buffer.from('WEBPVP8 ', 'latin1')])

/** The agent folder at `<home>/.claude`, as Claude Code keeps it. */
const inHome: StandInOptions = { agentDir: (_root, home) => path.join(home, '.claude') }

function withHost(fn: (s: StandIn) => Promise<void> | void, opts: StandInOptions = inHome) {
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

const LOCKED = 'Keys, passwords and private data live there, so it stays on the server.'

async function assertLocked(p: Promise<unknown>, what: string) {
  const r = await refusal(p)
  assert.deepEqual([r.status, r.code, r.message, r.extra], [403, 'folder_shut', LOCKED, undefined], what)
}

async function assertOutside(p: Promise<unknown>, what: string) {
  const r = await refusal(p)
  assert.deepEqual([r.status, r.code], [403, 'beyond_workspaces'], what)
}

const tmpOf = (s: StandIn, id = 'x') => path.join(s.host.agentDir, 'jobs', id, 'tmp')

test('pictures: a real PNG below a session tmp opens for viewing, also as ~/', withHost(async s => {
  const f = openFiles(s.host)
  const file = put(path.join(tmpOf(s), 'a', 'b.png'), PNG)
  const st = fs.statSync(file)
  const want = { real: file, size: PNG.length, modified: st.mtimeMs, contentType: 'image/png', ownAttachment: false, viewOnly: true }
  const info = await f.findFile(file, null)
  assert.deepEqual(info, want)
  assert.deepEqual(Object.keys(info), ['real', 'size', 'modified', 'contentType', 'ownAttachment', 'viewOnly'])
  assert.deepEqual(await f.findFile('~/.claude/jobs/x/tmp/a/b.png', null), want)
  // Whatever the setting.
  s.setOutside(true)
  assert.deepEqual(await f.findFile(file, null), want)
  // Straight in tmp, and deep below it.
  const flat = put(path.join(tmpOf(s, 'job-42'), 'shot.png'), PNG)
  assert.equal((await f.findFile(flat, null)).contentType, 'image/png')
  const deep = put(path.join(tmpOf(s), 'a', 'b', 'c', 'd', 'e', 'f.png'), PNG)
  assert.equal((await f.findFile(deep, null)).real, deep)
  assert.deepEqual(s.logs, [])
}))

test('pictures: the type comes from the bytes, any name case', withHost(async s => {
  const f = openFiles(s.host)
  const cases: Array<[string, Buffer, string]> = [
    ['B.JPG', JPEG, 'image/jpeg'],
    ['c.jpeg', JPEG, 'image/jpeg'],
    ['old.gif', GIF87, 'image/gif'],
    ['new.GIF', GIF89, 'image/gif'],
    ['w.webp', WEBP, 'image/webp'],
    ['looks.png', JPEG, 'image/jpeg'],
    ['really.webp', PNG, 'image/png'],
    ['tiny.png', Buffer.from([0xff, 0xd8, 0xff]), 'image/jpeg'],
  ]
  for (const [name, bytes, type] of cases) {
    const file = put(path.join(tmpOf(s), name), bytes)
    const info = await f.findFile(file, null)
    assert.equal(info.contentType, type, name)
    assert.equal(info.viewOnly, true, name)
    assert.equal(info.ownAttachment, false, name)
    assert.equal(info.size, bytes.length, name)
  }
}))

test('pictures: not pictures, or not where pictures are, are folder_shut', withHost(async s => {
  const f = openFiles(s.host)
  const agent = s.host.agentDir
  const tmp = tmpOf(s)
  // Where case isn't told apart, JOBS/x/tmp and jobs/x/Tmp are the real jobs/x/tmp: left out there.
  const caseApart = tellsCaseApart(s.root)
  const refused = [
    put(path.join(tmp, 'words.png'), 'just plain words, not a picture'),
    put(path.join(tmp, 'empty.png'), ''),
    put(path.join(tmp, 'short.png'), Buffer.from([0x89, 0x50, 0x4e])),
    put(path.join(tmp, 'riff.webp'), Buffer.concat([Buffer.from('RIFF', 'latin1'), Buffer.from([0, 0, 0, 0]), Buffer.from('WAVE', 'latin1')])),
    put(path.join(tmp, 'GIF88.gif'), Buffer.from('GIF88a......', 'latin1')),
    put(path.join(tmp, 'a.txt'), PNG),
    put(path.join(tmp, 'a.png.bak'), PNG),
    put(path.join(tmp, '.png'), PNG),
    put(path.join(tmp, '.env.png'), PNG),
    put(path.join(tmp, 'server.key'), PNG),
    put(path.join(agent, 'a.png'), PNG),
    put(path.join(agent, 'jobs', 'x', 'a.png'), PNG),
    put(path.join(agent, 'jobs', 'x', 'y', 'tmp', 'a.png'), PNG),
    put(path.join(agent, 'jobs', 'tmp', 'a.png'), PNG),
    ...(caseApart
      ? [put(path.join(agent, 'JOBS', 'x', 'tmp', 'a.png'), PNG), put(path.join(agent, 'jobs', 'x', 'Tmp', 'a.png'), PNG)]
      : []),
    put(path.join(agent, 'projects', 'p', 'a.png'), PNG),
    put(path.join(agent, '.credentials.json'), `{"token":"${MARKER}"}`),
  ]
  fs.mkdirSync(path.join(tmp, 'x.png'))
  execFileSync('mkfifo', [path.join(tmp, 'p.png')])
  for (const p of refused) await assertLocked(f.findFile(p, null), p)
  // A folder named x.png, a pipe named p.png (lstat says neither is a regular file: nothing blocks), tmp itself.
  await assertLocked(f.findFile(path.join(tmp, 'x.png'), null), 'folder x.png')
  await assertLocked(f.findFile(path.join(tmp, 'p.png'), null), 'pipe p.png')
  await assertLocked(f.findFile(tmp, null), 'tmp itself')
  // The credentials file by every road.
  await assertLocked(f.findFile('~/.claude/.credentials.json', null), '~/ credentials')
  await assertLocked(f.findFile(`${tmp}/../../../.credentials.json`, null), '.. credentials')
  await assertLocked(f.findFile(link(path.join(agent, '.credentials.json'), path.join(tmp, 'cred.png')), null), 'cred.png link')
  // A link in tmp to a picture elsewhere in the agent folder.
  await assertLocked(f.findFile(link(path.join(agent, 'a.png'), path.join(tmp, 'elsewhere.png')), null), 'link into agent')
  // A real PNG asked for as a download never takes the picture step.
  const good = put(path.join(tmp, 'good.png'), PNG)
  assert.equal((await f.findFile(good, null)).viewOnly, true)
  await assertLocked(f.findFile(good, DOWNLOAD_LIMIT), 'download')
  await assertLocked(f.findFile(good, 1000), 'another limit')
  // decide and standing are unchanged.
  assert.deepEqual(f.decide(good), { allowed: false, code: 'folder_shut', settingWouldOpen: false })
  assert.equal(f.openable(good), null)
  assert.equal(f.standing(good), 'none')
  assert.equal(f.isKeyPlace(good), true)
  assert.deepEqual(s.logs, [])
}))

test('pictures: links are judged by where they lead', withHost(async s => {
  const f = openFiles(s.host)
  const tmp = tmpOf(s)
  // To a real PNG outside the home folder.
  const away = put(path.join(s.root, 'away', 'a.png'), PNG)
  await assertOutside(f.findFile(link(away, path.join(tmp, 'out.png')), null), 'link out')
  // To a picture in another session's tmp: it opens, as that picture.
  const other = put(path.join(tmpOf(s, 'y'), 'z.png'), PNG)
  const info = await f.findFile(link(other, path.join(tmp, 'to-y.png')), null)
  assert.equal(info.real, other)
  assert.equal(info.viewOnly, true)
  // A tmp folder that is itself a link to a folder outside.
  put(path.join(s.root, 'outside-tmp', 'a.png'), PNG)
  link(path.join(s.root, 'outside-tmp'), path.join(tmpOf(s, 'linked')))
  await assertOutside(f.findFile(path.join(tmpOf(s, 'linked'), 'a.png'), null), 'tmp as a link')
  // A jobs/<id> that is a link to another session's folder: judged where it leads (a tmp there), so it opens.
  link(path.join(s.host.agentDir, 'jobs', 'y'), path.join(s.host.agentDir, 'jobs', 'alias'))
  assert.equal((await f.findFile(path.join(tmpOf(s, 'alias'), 'z.png'), null)).real, other)
  // A broken link named like a picture: no real path, so lstat sees a link, not a file: folder_shut.
  await assertLocked(f.findFile(link(path.join(s.root, 'nowhere.png'), path.join(tmp, 'broken.png')), null), 'broken link')
}))

test('pictures: too large for the viewer, and gone', withHost(async s => {
  const f = openFiles(s.host)
  const tmp = tmpOf(s)
  const big = put(path.join(tmp, 'big.png'), PNG)
  fs.truncateSync(big, VIEWER_LIMIT + 1) // sparse, starting with PNG's bytes
  let r = await refusal(f.findFile(big, null))
  assert.deepEqual([r.status, r.code, r.message], [413, 'oversized', 'That file is 20 MB; the phone opens files up to 20 MB.'])
  assert.deepEqual(r.extra, { byteCount: VIEWER_LIMIT + 1, upper: VIEWER_LIMIT, viewOnly: true })
  const edge = put(path.join(tmp, 'edge.png'), PNG)
  fs.truncateSync(edge, VIEWER_LIMIT)
  assert.equal((await f.findFile(edge, null)).size, VIEWER_LIMIT)
  // A large file that isn't a picture is just locked.
  const bigWords = put(path.join(tmp, 'bigwords.png'), 'words')
  fs.truncateSync(bigWords, VIEWER_LIMIT + 1)
  await assertLocked(f.findFile(bigWords, null), 'big words')
  // Gone.
  r = await refusal(f.findFile(path.join(tmp, 'gone.png'), null))
  assert.deepEqual([r.status, r.code, r.message], [404, 'nothing_there', 'That file isn’t on the server any more.'])
  r = await refusal(f.findFile(path.join(tmpOf(s, 'nosuchjob'), 'gone.png'), null))
  assert.deepEqual([r.status, r.code], [404, 'nothing_there'])
}))

test('pictures: never listed, never offered by the picker, with the setting off and on', withHost(async s => {
  const f = openFiles(s.host)
  const tmp = tmpOf(s)
  put(path.join(tmp, 'a', 'b.png'), PNG)
  const places = [tmp, path.join(tmp, 'a'), path.join(s.host.agentDir, 'jobs', 'x'), path.join(s.host.agentDir, 'jobs')]
  for (const outside of [false, true]) {
    s.setOutside(outside)
    for (const p of places) {
      await assertLocked(f.folderPage(p), `folderPage ${p} ${outside}`)
      await assertLocked(f.pickerPage(p), `pickerPage ${p} ${outside}`)
      await assertLocked(f.pickerPage(p, true), `pickerPage hidden ${p} ${outside}`)
    }
    // The home folder's picker (shown once the setting is on) never offers .claude.
    if (outside) {
      const page = await f.pickerPage('~', true)
      assert.ok(!page.directories.some(r => r.handle === '.claude'))
    }
  }
}))

test('pictures: with the agent folder moved, its own tmp works and <home>/.claude is just home', withHost(async s => {
  const f = openFiles(s.host)
  assert.ok(!s.host.agentDir.startsWith(s.home + path.sep))
  const own = put(path.join(tmpOf(s), 'a.png'), PNG)
  assert.equal((await f.findFile(own, null)).viewOnly, true)
  const old = put(path.join(s.home, '.claude', 'jobs', 'x', 'tmp', 'a.png'), PNG)
  await assertOutside(f.findFile(old, null), 'old place')
  await assertOutside(f.findFile('~/.claude/jobs/x/tmp/a.png', null), 'old place by ~/')
}, {}))

test('pictures: sendFile sends the bytes whole, view only, over a real server', withHost(async s => {
  const f = openFiles(s.host)
  const bytes = Buffer.concat([PNG, Buffer.alloc(100_000, 7)])
  const file = put(path.join(tmpOf(s), 'shot.png'), bytes)
  const info = await f.findFile('~/.claude/jobs/x/tmp/shot.png', null)
  const refusals: FileRefusal[] = []
  const server = http.createServer((req, res) => {
    f.sendFile(req, res, info, false).catch((err: FileRefusal) => {
      refusals.push(err)
      res.writeHead(err.status)
      res.end()
    })
  })
  await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve))
  try {
    const port = (server.address() as AddressInfo).port
    const res = await fetch(`http://127.0.0.1:${port}/`)
    const body = Buffer.from(await res.arrayBuffer())
    assert.equal(res.status, 200)
    assert.ok(body.equals(bytes))
    assert.equal(res.headers.get('watch-only'), '1')
    assert.equal(res.headers.get('content-type'), 'image/png')
    assert.equal(res.headers.get('content-disposition'), `inline; filename="shot.png"; filename*=UTF-8''shot.png`)
    // A link swapped in after the check is not followed.
    fs.rmSync(file)
    fs.symlinkSync(path.join(s.host.agentDir, '.credentials.json'), file)
    put(path.join(s.host.agentDir, '.credentials.json'), MARKER)
    const again = await fetch(`http://127.0.0.1:${port}/`)
    assert.equal(again.status, 404)
    assert.ok(!(await again.text()).includes(MARKER))
    assert.deepEqual(refusals.map(r => r.code), ['nothing_there'])
  } finally {
    await new Promise<void>(resolve => server.close(() => resolve()))
  }
}))

test('~/ in a file path: the home folder joined to the rest; ~ and ~other are not', withHost(async s => {
  const f = openFiles(s.host)
  const file = put(path.join(s.projects, 'app', 'a.txt'), 'hello')
  const info = await f.findFile('~/Projects/app/a.txt', null)
  assert.equal(info.real, file)
  assert.equal((await f.findFile('~/Projects/app/a.txt', DOWNLOAD_LIMIT)).real, file)
  // `~` alone and `~other/x.png` are judged as written: relative paths, not in the home folder.
  // (Relative to the working folder, which is outside this home: beyond_workspaces without the setting.)
  put(path.join(s.home, 'other', 'x.png'), PNG)
  for (const p of ['~', '~other/x.png', '~other']) {
    const r = await refusal(f.findFile(p, null))
    assert.deepEqual([r.code, r.extra], ['beyond_workspaces', { workspacesBase: s.projects }], p)
  }
  assert.equal(f.decide('~other/x.png').allowed, false)
}))

test('~/ reaches an attachment, as the attachment step sees the joined path', withHost(async s => {
  const f = openFiles(s.host)
  const att = put(path.join(s.host.attachmentsDir, 'pic.png'), PNG)
  assert.ok(att.startsWith(s.home + path.sep))
  const info = await f.findFile('~/state/attachments/pic.png', null)
  assert.equal(info.real, att)
  assert.equal(info.ownAttachment, true)
  const r = await refusal(f.findFile('~/state/attachments/gone.png', null))
  assert.equal(r.code, 'upload_missing')
}, { makeHome: root => root, agentDir: (_root, home) => path.join(home, '.claude') }))

test('pictures: secrets never leave', withHost(async s => {
  const f = openFiles(s.host)
  const tmp = tmpOf(s)
  const words = put(path.join(tmp, 'words.png'), `secret ${MARKER}`)
  const cred = put(path.join(s.host.agentDir, '.credentials.json'), `{"t":"${MARKER}"}`)
  const asks = [words, cred, '~/.claude/.credentials.json', `${tmp}/../../../.credentials.json`,
    link(cred, path.join(tmp, 'cred.png')), link(words, path.join(tmp, 'w2.png'))]
  const out: string[] = []
  for (const outside of [false, true]) {
    s.setOutside(outside)
    for (const p of asks) {
      for (const max of [null, DOWNLOAD_LIMIT]) {
        const r = await refusal(f.findFile(p, max))
        out.push(JSON.stringify({ message: r.message, extra: r.extra, code: r.code, stack: r.stack }))
      }
      out.push(JSON.stringify(f.decide(p)))
    }
  }
  out.push(JSON.stringify(s.logs))
  for (const line of out) assert.ok(!line.includes(MARKER), line)
}))
