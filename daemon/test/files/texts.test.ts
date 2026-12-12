// Change 3: a session's own text files, for viewing only.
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

const MARKER = 'MARKER-text-3c9a-DO-NOT-LEAK'
const PNG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52])

/** Types a host might give, some with parameters. */
const TYPES: Record<string, string> = {
  '.py': 'text/x-python; charset=utf-8',
  '.sql': 'text/x-sql',
  '.ddl': 'application/sql',
  '.md': 'text/markdown; charset=UTF-8',
  '.json': 'application/json; charset=utf-8',
  '.log': 'text/plain',
  '.txt': 'text/plain; charset=utf-8',
  '.html': 'text/html; charset=utf-8',
  '.xml': 'application/xml',
  '.csv': 'text/csv',
  '.zip': 'application/zip',
  '.pdf': 'application/pdf',
  '.png': 'image/png',
  '.bin': 'application/octet-stream',
  '.pem': 'application/x-pem-file',
  '.key': 'text/plain',
}

/** The agent folder at `<home>/.claude`, and a host whose types are the table above. */
const inHome: StandInOptions = { agentDir: (_root, home) => path.join(home, '.claude') }

function withHost(fn: (s: StandIn) => Promise<void> | void, opts: StandInOptions = inHome) {
  return async () => {
    const s = makeHost(opts)
    s.host.typeByName = p => TYPES[path.extname(p).toLowerCase()] ?? null
    s.host.typeByContent = bytes => (bytes.includes(0) ? 'application/octet-stream' : 'text/plain; charset=us-ascii')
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

const tmpOf = (s: StandIn, id = 'x') => path.join(s.host.agentDir, 'jobs', id, 'tmp')

test('texts: a session\'s text files view, with the type the host gives', withHost(async s => {
  const f = openFiles(s.host)
  const tmp = tmpOf(s)
  const cases: Array<[string, string, string]> = [
    ['explain.py', 'print("hello")\n', 'text/x-python; charset=utf-8'],
    [path.join('a', 'b', 'q.sql'), 'select 1;\n', 'text/x-sql'],
    ['notes.md', '# notes\n', 'text/markdown; charset=UTF-8'],
    ['out.json', '{"a":1}\n', 'application/json; charset=utf-8'],
    ['run.log', 'line one\nline two\n', 'text/plain'],
    ['Makefile', 'all:\n\techo hi\n', 'text/plain; charset=us-ascii'],
    ['e.txt', '', 'text/plain; charset=utf-8'],
    ['data.xml', '<a/>', 'application/xml'],
    ['t.csv', 'a,b\n1,2\n', 'text/csv'],
    ['ü n i.txt', 'ünïcödé text\n', 'text/plain; charset=utf-8'],
  ]
  for (const [name, content, type] of cases) {
    const file = put(path.join(tmp, name), content)
    const st = fs.statSync(file)
    const info = await f.findFile(file, null)
    assert.deepEqual(info, {
      real: file, size: Buffer.byteLength(content), modified: st.mtimeMs, contentType: type, ownAttachment: false, viewOnly: true,
    }, name)
    assert.deepEqual(Object.keys(info), ['real', 'size', 'modified', 'contentType', 'ownAttachment', 'viewOnly'])
  }
  assert.deepEqual(s.logs, [])
}))

test('texts: through ~/ and through a link to another session\'s text file', withHost(async s => {
  const f = openFiles(s.host)
  const file = put(path.join(tmpOf(s), 'explain.py'), 'print(1)\n')
  const info = await f.findFile('~/.claude/jobs/x/tmp/explain.py', null)
  assert.equal(info.real, file)
  assert.equal(info.viewOnly, true)
  assert.equal(info.contentType, 'text/x-python; charset=utf-8')
  const empty = put(path.join(tmpOf(s), 'e.txt'), '')
  assert.equal((await f.findFile('~/.claude/jobs/x/tmp/e.txt', null)).real, empty)
  // A link in tmp to a text file in another session's tmp: judged where it leads, so it opens as that file.
  const other = put(path.join(tmpOf(s, 'y'), 'deep', 'notes.md'), '# other\n')
  const l = link(other, path.join(tmpOf(s), 'to-y.md'))
  const viaLink = await f.findFile(l, null)
  assert.equal(viaLink.real, other)
  assert.equal(viaLink.viewOnly, true)
  assert.equal(viaLink.contentType, 'text/markdown; charset=UTF-8')
  // A link with a binary name leading to a text file: the real path's name decides.
  const l2 = link(other, path.join(tmpOf(s), 'looks.zip'))
  assert.equal((await f.findFile(l2, null)).real, other)
  // Whatever the setting.
  s.setOutside(true)
  assert.equal((await f.findFile(file, null)).real, file)
  assert.deepEqual(s.logs, [])
}))

test('texts: not text, or not where they are viewed, are folder_shut', withHost(async s => {
  const f = openFiles(s.host)
  const agent = s.host.agentDir
  const tmp = tmpOf(s)
  // Where case isn't told apart, JOBS/x/tmp and jobs/x/Tmp are the real jobs/x/tmp: left out there.
  const caseApart = tellsCaseApart(s.root)
  const refused = [
    put(path.join(tmp, '.env'), `SECRET=${MARKER}\n`),
    put(path.join(tmp, '.env.local'), `SECRET=${MARKER}\n`),
    put(path.join(tmp, 'server.pem'), `-----BEGIN ${MARKER}-----\n`),
    put(path.join(tmp, 'a.key'), `${MARKER}\n`),
    put(path.join(tmp, 'id_rsa'), `${MARKER}\n`),
    put(path.join(tmp, 'credentials.json'), `{"t":"${MARKER}"}`),
    put(path.join(tmp, '.bash_history'), `${MARKER}\n`),
    put(path.join(tmp, 'page.html'), '<html>hi</html>'),
    put(path.join(tmp, 'a.py'), Buffer.from('print(1)\0\n', 'latin1')),
    put(path.join(tmp, 'blob'), Buffer.from('abc\0def', 'latin1')),
    put(path.join(tmp, 'a.zip'), 'PK not really a zip, but the name says zip'),
    put(path.join(tmp, 'a.pdf'), 'words'),
    put(path.join(tmp, 'a.bin'), 'words'),
    put(path.join(tmp, 'schema.ddl'), 'create table t (a int);'),
    put(path.join(tmp, 'a.weird'), 'words, but no type by name and a name with an extension'),
    put(path.join(tmp, 'words.png'), 'words in a picture name'),
    put(path.join(tmp, 'late.txt'), Buffer.concat([Buffer.alloc(8191, 0x61), Buffer.from([0])])),
    put(path.join(agent, 'jobs', 'x', 'a.py'), 'print(1)\n'),
    put(path.join(agent, 'jobs', 'x', 'y', 'tmp', 'a.py'), 'print(1)\n'),
    put(path.join(agent, 'jobs', 'tmp', 'a.py'), 'print(1)\n'),
    ...(caseApart
      ? [put(path.join(agent, 'JOBS', 'x', 'tmp', 'a.py'), 'print(1)\n'), put(path.join(agent, 'jobs', 'x', 'Tmp', 'a.py'), 'print(1)\n')]
      : []),
    put(path.join(agent, 'projects', 'p', 'a.py'), 'print(1)\n'),
    put(path.join(agent, 'notes.txt'), 'words\n'),
    put(path.join(agent, 'settings.json'), `{"m":"${MARKER}"}`),
    put(path.join(agent, '.credentials.json'), `{"token":"${MARKER}"}`),
  ]
  for (const p of refused) await assertLocked(f.findFile(p, null), p)
  // A folder named like a text file, a pipe (nothing blocks), tmp itself.
  fs.mkdirSync(path.join(tmp, 'dir.txt'))
  execFileSync('mkfifo', [path.join(tmp, 'p.txt')])
  await assertLocked(f.findFile(path.join(tmp, 'dir.txt'), null), 'folder dir.txt')
  await assertLocked(f.findFile(path.join(tmp, 'p.txt'), null), 'pipe p.txt')
  await assertLocked(f.findFile(tmp, null), 'tmp itself')
  // Links into the rest of the agent folder, and `..`.
  await assertLocked(f.findFile(link(path.join(agent, 'settings.json'), path.join(tmp, 'settings.txt')), null), 'link to settings')
  await assertLocked(f.findFile(link(path.join(agent, '.credentials.json'), path.join(tmp, 'c.json')), null), 'link to creds')
  await assertLocked(f.findFile(`${tmp}/../../../settings.json`, null), '.. settings')
  await assertLocked(f.findFile(`${tmp}/../../../.credentials.json`, null), '.. credentials')
  await assertLocked(f.findFile('~/.claude/settings.json', null), '~/ settings')
  // A broken link in tmp: lstat sees a link, not a file.
  await assertLocked(f.findFile(link(path.join(s.root, 'nowhere.txt'), path.join(tmp, 'broken.txt')), null), 'broken link')
  assert.deepEqual(s.logs, [])
}))

test('texts: a link in tmp to a text file outside the home folder is beyond_workspaces', withHost(async s => {
  const f = openFiles(s.host)
  const away = put(path.join(s.root, 'away', 'a.py'), 'print(1)\n')
  const r = await refusal(f.findFile(link(away, path.join(tmpOf(s), 'out.py')), null))
  assert.deepEqual([r.status, r.code], [403, 'beyond_workspaces'])
}))

test('texts: a download is refused as today; decide and standing are unchanged', withHost(async s => {
  const f = openFiles(s.host)
  const file = put(path.join(tmpOf(s), 'explain.py'), 'print(1)\n')
  assert.equal((await f.findFile(file, null)).viewOnly, true)
  await assertLocked(f.findFile(file, DOWNLOAD_LIMIT), 'download')
  await assertLocked(f.findFile('~/.claude/jobs/x/tmp/explain.py', DOWNLOAD_LIMIT), 'download by ~/')
  await assertLocked(f.findFile(file, 1000), 'another limit')
  assert.deepEqual(f.decide(file), { allowed: false, code: 'folder_shut', settingWouldOpen: false })
  assert.equal(f.openable(file), null)
  assert.equal(f.standing(file), 'none')
  assert.equal(f.isKeyPlace(file), true)
}))

test('texts: too large for the viewer, and gone', withHost(async s => {
  const f = openFiles(s.host)
  const tmp = tmpOf(s)
  const big = put(path.join(tmp, 'big.log'), Buffer.alloc(8192, 0x61))
  fs.truncateSync(big, VIEWER_LIMIT + 1) // sparse: the first 8,192 bytes are words, the rest NULs
  // Words then NULs within the first 8,192 bytes: not text, so just locked.
  const nulSoon = put(path.join(tmp, 'nulsoon.log'), 'a log line\n')
  fs.truncateSync(nulSoon, VIEWER_LIMIT + 1)
  await assertLocked(f.findFile(nulSoon, null), 'NULs soon')
  let r = await refusal(f.findFile(big, null))
  assert.deepEqual([r.status, r.code, r.message], [413, 'oversized', 'That file is 20 MB; the phone opens files up to 20 MB.'])
  assert.deepEqual(r.extra, { byteCount: VIEWER_LIMIT + 1, upper: VIEWER_LIMIT, viewOnly: true })
  const edge = put(path.join(tmp, 'edge.log'), Buffer.alloc(8192, 0x61))
  fs.truncateSync(edge, VIEWER_LIMIT)
  assert.equal((await f.findFile(edge, null)).size, VIEWER_LIMIT)
  // A large file that isn't text is just locked.
  const bigZip = put(path.join(tmp, 'big.zip'), 'zip')
  fs.truncateSync(bigZip, VIEWER_LIMIT + 1)
  await assertLocked(f.findFile(bigZip, null), 'big zip')
  // Gone.
  r = await refusal(f.findFile(path.join(tmp, 'gone.py'), null))
  assert.deepEqual([r.status, r.code, r.message], [404, 'nothing_there', 'That file isn’t on the server any more.'])
}))

test('texts: never listed, never offered by the picker, with the setting off and on', withHost(async s => {
  const f = openFiles(s.host)
  const tmp = tmpOf(s)
  put(path.join(tmp, 'a', 'explain.py'), 'print(1)\n')
  const places = [tmp, path.join(tmp, 'a'), path.join(s.host.agentDir, 'jobs', 'x'), path.join(s.host.agentDir, 'jobs')]
  for (const outside of [false, true]) {
    s.setOutside(outside)
    for (const p of places) {
      await assertLocked(f.folderPage(p), `folderPage ${p} ${outside}`)
      await assertLocked(f.pickerPage(p), `pickerPage ${p} ${outside}`)
      await assertLocked(f.pickerPage(p, true), `pickerPage hidden ${p} ${outside}`)
    }
  }
}))

test('texts: pictures still win first; a picture name holding text is not a text file', withHost(async s => {
  const f = openFiles(s.host)
  const tmp = tmpOf(s)
  const pic = put(path.join(tmp, 'a.png'), PNG)
  assert.equal((await f.findFile(pic, null)).contentType, 'image/png')
  // A .txt holding PNG's bytes (NULs among them) is neither.
  await assertLocked(f.findFile(put(path.join(tmp, 'a.txt'), PNG), null), 'png bytes in txt')
}))

test('texts: with the agent folder moved, its own tmp works and <home>/.claude is just home', withHost(async s => {
  const f = openFiles(s.host)
  assert.ok(!s.host.agentDir.startsWith(s.home + path.sep))
  const own = put(path.join(tmpOf(s), 'a.py'), 'print(1)\n')
  assert.equal((await f.findFile(own, null)).viewOnly, true)
  put(path.join(s.home, '.claude', 'jobs', 'x', 'tmp', 'a.py'), 'print(1)\n')
  const r = await refusal(f.findFile('~/.claude/jobs/x/tmp/a.py', null))
  assert.equal(r.code, 'beyond_workspaces')
}, {}))

test('texts: sendFile sends the text whole, view only, without following a link', withHost(async s => {
  const f = openFiles(s.host)
  const text = 'def explain():\n    return 42\n'.repeat(2000)
  const file = put(path.join(tmpOf(s), 'explain.py'), text)
  const info = await f.findFile('~/.claude/jobs/x/tmp/explain.py', null)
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
    assert.equal(res.status, 200)
    assert.equal(await res.text(), text)
    assert.equal(res.headers.get('watch-only'), '1')
    assert.equal(res.headers.get('content-type'), 'text/x-python; charset=utf-8')
    fs.rmSync(file)
    put(path.join(s.host.agentDir, '.credentials.json'), MARKER)
    fs.symlinkSync(path.join(s.host.agentDir, '.credentials.json'), file)
    const again = await fetch(`http://127.0.0.1:${port}/`)
    assert.equal(again.status, 404)
    assert.ok(!(await again.text()).includes(MARKER))
    assert.deepEqual(refusals.map(r => r.code), ['nothing_there'])
  } finally {
    await new Promise<void>(resolve => server.close(() => resolve()))
  }
}))

test('texts: secrets never leave', withHost(async s => {
  const f = openFiles(s.host)
  const tmp = tmpOf(s)
  const env = put(path.join(tmp, '.env'), `TOKEN=${MARKER}`)
  const nul = put(path.join(tmp, 'n.py'), `${MARKER}\0`)
  const cred = put(path.join(s.host.agentDir, '.credentials.json'), `{"t":"${MARKER}"}`)
  const settings = put(path.join(s.host.agentDir, 'settings.json'), `{"t":"${MARKER}"}`)
  const asks = [env, nul, cred, settings, '~/.claude/settings.json', `${tmp}/../../../settings.json`,
    link(settings, path.join(tmp, 's.txt')), link(cred, path.join(tmp, 'c.json'))]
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
