import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as fsp from 'node:fs/promises'
import * as path from 'node:path'
import { execFileSync } from 'node:child_process'
import { openFiles } from '../../src/files/core.ts'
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

test('setOutside: changes, broadcasts, and only the sessions whose canOpenFolder changed', withHost(s => {
  const f = openFiles(s.host)
  fs.mkdirSync(path.join(s.home, 'notes'))
  fs.mkdirSync(path.join(s.projects, 'app'))
  fs.mkdirSync(path.join(s.home, '.ssh'))
  const a = { ref: 'a', workFolder: path.join(s.home, 'notes') }
  const b = { ref: 'b', workFolder: path.join(s.projects, 'app') }
  const c = { ref: 'c', workFolder: '/etc' }
  const d = { ref: 'd', workFolder: '' }
  const e = { ref: 'e', workFolder: path.join(s.home, '.ssh') }
  const g = { ref: 'g', workFolder: path.join(s.home, 'gone') }
  s.sessions.push(a, b, c, d, e, g)
  assert.deepEqual(f.folderStanding(a.workFolder), { canOpenFolder: false, beyondWorkspaces: true })
  assert.deepEqual(f.folderStanding(b.workFolder), { canOpenFolder: true, beyondWorkspaces: false })
  assert.deepEqual(f.folderStanding(c.workFolder), { canOpenFolder: false, beyondWorkspaces: false })
  assert.deepEqual(f.folderStanding(''), { canOpenFolder: false, beyondWorkspaces: false })
  assert.deepEqual(f.folderStanding(e.workFolder), { canOpenFolder: false, beyondWorkspaces: false })
  assert.deepEqual(f.folderStanding(g.workFolder), { canOpenFolder: false, beyondWorkspaces: false })
  put(path.join(s.home, 'file.txt'))
  assert.deepEqual(f.folderStanding(path.join(s.home, 'file.txt')), { canOpenFolder: false, beyondWorkspaces: false })
  assert.equal(f.outsideOn(), false)
  assert.deepEqual(f.settingNow(), { openBeyondWorkspaces: false })

  assert.equal(f.setOutside(true), true)
  assert.equal(s.host.browseOutside(), true)
  assert.equal(f.outsideOn(), true)
  assert.deepEqual(s.broadcasts, [
    { topic: 'browsing.changed', browsing: { openBeyondWorkspaces: true } },
    { topic: 'chat.changed', chat: { ref: 'a', workFolder: a.workFolder } },
  ])
  assert.deepEqual(s.logs, [['browse outside projects:', 'on']])
  assert.deepEqual(f.folderStanding(a.workFolder), { canOpenFolder: true, beyondWorkspaces: true })

  // The same again does nothing.
  assert.equal(f.setOutside(true), true)
  assert.equal(s.broadcasts.length, 2)
  assert.equal(s.logs.length, 1)

  assert.equal(f.setOutside(false), false)
  assert.deepEqual(s.broadcasts.slice(2), [
    { topic: 'browsing.changed', browsing: { openBeyondWorkspaces: false } },
    { topic: 'chat.changed', chat: { ref: 'a', workFolder: a.workFolder } },
  ])
  assert.deepEqual(s.logs[1], ['browse outside projects:', 'off'])
  assert.deepEqual(f.folderStanding(a.workFolder), { canOpenFolder: false, beyondWorkspaces: true })
}))

test('folderStanding: on a Mac, a guarded path is not looked at and counts as there', withHost(s => {
  const f = openFiles(s.host)
  const guarded = path.join(s.home, 'Documents', 'never-made')
  assert.deepEqual(f.folderStanding(guarded), { canOpenFolder: false, beyondWorkspaces: true })
  s.setProjects(path.join(s.home, 'Documents'))
  const g = openFiles(s.host)
  assert.deepEqual(g.folderStanding(guarded), { canOpenFolder: true, beyondWorkspaces: false })
  assert.equal(fs.existsSync(path.join(s.home, 'Documents')), false)
  // As a root, a guarded projects folder is used as written.
  assert.deepEqual(g.browseRoots(), [path.join(s.home, 'Documents')])
}, { onMac: true }))

test('caches: folderStanding remembered until the clock passes 10 seconds, forgotten by setOutside', withHost(s => {
  const f = openFiles(s.host)
  const notes = path.join(s.home, 'notes')
  fs.mkdirSync(notes)
  assert.deepEqual(f.folderStanding(notes), { canOpenFolder: false, beyondWorkspaces: true })
  s.setOutside(true) // behind the piece's back
  s.advance(10_000)
  assert.deepEqual(f.folderStanding(notes), { canOpenFolder: false, beyondWorkspaces: true })
  s.advance(1)
  assert.deepEqual(f.folderStanding(notes), { canOpenFolder: true, beyondWorkspaces: true })
  // A new folder in the projects folder is seen after the time passes.
  const later = path.join(s.projects, 'later')
  assert.deepEqual(f.folderStanding(later), { canOpenFolder: false, beyondWorkspaces: false })
  fs.mkdirSync(later)
  s.advance(5_000)
  assert.deepEqual(f.folderStanding(later), { canOpenFolder: false, beyondWorkspaces: false })
  // setOutside forgets at once.
  f.setOutside(false)
  assert.deepEqual(f.folderStanding(later), { canOpenFolder: true, beyondWorkspaces: false })
  assert.deepEqual(f.folderStanding(notes), { canOpenFolder: false, beyondWorkspaces: true })
}))

test('caches: a key place real path is remembered for 10 seconds, then read again', withHost(s => {
  const f = openFiles(s.host)
  const stuff = path.join(s.home, 'stuff')
  put(path.join(stuff, 'a.txt'))
  s.sessions.push({ ref: 'h', workFolder: s.home })
  s.setOutside(true)
  assert.equal(f.decide(path.join(stuff, 'a.txt')).allowed, true)
  // ~/.aws now leads to ~/stuff: ~/stuff is a key place by its real path, once the cache is read again.
  link(stuff, path.join(s.home, '.aws'))
  s.advance(9_000)
  assert.equal(f.decide(path.join(stuff, 'a.txt')).allowed, true)
  s.advance(1_001)
  assert.deepEqual(f.decide(path.join(stuff, 'a.txt')), { allowed: false, code: 'folder_shut', settingWouldOpen: false })
  // And back.
  fs.unlinkSync(path.join(s.home, '.aws'))
  assert.equal(f.decide(path.join(stuff, 'a.txt')).allowed, false)
  s.advance(10_001)
  assert.equal(f.decide(path.join(stuff, 'a.txt')).allowed, true)
}))

test('caches: a fresh object forgets everything', withHost(s => {
  const f = openFiles(s.host)
  const stuff = path.join(s.home, 'stuff')
  put(path.join(stuff, 'a.txt'))
  s.sessions.push({ ref: 'h', workFolder: s.home })
  s.setOutside(true)
  assert.equal(f.decide(path.join(stuff, 'a.txt')).allowed, true)
  link(stuff, path.join(s.home, '.aws'))
  assert.equal(openFiles(s.host).decide(path.join(stuff, 'a.txt')).allowed, false)
}))

test('caches: a projects folder changed in the host takes effect within 10 seconds', withHost(s => {
  const f = openFiles(s.host)
  const other = path.join(s.home, 'Other')
  put(path.join(other, 'a.txt'))
  assert.equal(f.decide(path.join(other, 'a.txt')).allowed, false)
  s.setProjects(other)
  assert.equal(f.decide(path.join(other, 'a.txt')).allowed, true)
}))

// ---- folderReadable ----

function timeouts(): number {
  return process.getActiveResourcesInfo().filter(r => r === 'Timeout').length
}

test('folderReadable: readable, a file, gone, mode 000', withHost(async s => {
  const f = openFiles(s.host)
  const before = timeouts()
  assert.equal(await f.folderReadable(s.projects), null)
  const file = put(path.join(s.projects, 'x.txt'))
  assert.equal(await f.folderReadable(file), null)
  assert.equal(await f.folderReadable(path.join(s.projects, 'gone')), null)
  if (!isRoot) {
    const closed = path.join(s.projects, 'closed')
    fs.mkdirSync(closed)
    fs.chmodSync(closed, 0o000)
    assert.deepEqual(await f.folderReadable(closed), { code: 'opening_refused', message: 'Hypernova isn’t allowed to open this folder on this computer.' })
  }
  assert.equal(timeouts(), before)
}))

test('folderReadable: a read that never answers is computer_privacy, with no timer left behind', withHost(async s => {
  const f = openFiles(s.host)
  // Make the read never answer: fill every thread of libuv's pool with an open() of a FIFO that has no writer.
  const pool = Number(process.env.UV_THREADPOOL_SIZE) || 4
  const fifos: string[] = []
  for (let i = 0; i < pool; i++) {
    const fifo = path.join(s.root, `fifo-${i}`)
    execFileSync('mkfifo', [fifo])
    fifos.push(fifo)
  }
  const readers = fifos.map(fifo => fsp.open(fifo, 'r'))
  try {
    const before = timeouts()
    const started = performance.now()
    const answer = await f.folderReadable(s.projects, 50)
    assert.deepEqual(answer, { code: 'computer_privacy', message: 'The Mac is asking whether Hypernova may open that folder. Allow it on the Mac, then try again.' })
    assert.ok(performance.now() - started < 2000)
    assert.equal(timeouts(), before)
  } finally {
    // Unblock the pool: a writer for each FIFO.
    for (const fifo of fifos) {
      for (let tries = 0; ; tries++) {
        try {
          fs.closeSync(fs.openSync(fifo, fs.constants.O_WRONLY | fs.constants.O_NONBLOCK))
          break
        } catch (err) {
          if (tries > 200) throw err
          await new Promise(resolve => setImmediate(resolve))
        }
      }
    }
    for (const r of await Promise.all(readers)) await r.close()
  }
}))

// ---- the projects folder on first run ----

function repo(dir: string, gitFile = false) {
  if (gitFile) put(path.join(dir, '.git'), 'gitdir: elsewhere')
  else fs.mkdirSync(path.join(dir, '.git'), { recursive: true })
}

test('pickProjectsFolder: the default missing, repositories present: the most, the first on a tie', withHost(s => {
  const f = openFiles(s.host)
  s.setProjects(path.join(s.home, 'Projects')) // the default, not on disk
  repo(path.join(s.home, 'code', 'one'))
  repo(path.join(s.home, 'code', 'two'))
  repo(path.join(s.home, 'src', 'a'))
  repo(path.join(s.home, 'src', 'b'), true)
  repo(path.join(s.home, 'src', 'c'))
  repo(path.join(s.home, 'repos', 'x'))
  repo(path.join(s.home, 'repos', 'y'))
  repo(path.join(s.home, 'repos', 'z'))
  fs.mkdirSync(path.join(s.home, 'src', 'not-a-repo'))
  put(path.join(s.home, 'src', 'file.txt'))
  // Links to repositories are not real folders.
  for (let i = 0; i < 5; i++) link(path.join(s.home, 'code', 'one'), path.join(s.home, 'workspace', `l${i}`))
  const pick = f.pickProjectsFolder()
  assert.equal(pick, path.join(s.home, 'src'))
  assert.equal(s.host.projectsFolder(), path.join(s.home, 'src'))
  assert.deepEqual(s.logs, [['projects folder:', path.join(s.home, 'src'), '(3 repositories)']])
  assert.equal(fs.existsSync(path.join(s.home, 'Projects')), false)
}, { projects: null }))

test('pickProjectsFolder: a .git that is a link counts when it leads somewhere', withHost(s => {
  const f = openFiles(s.host)
  s.setProjects(path.join(s.home, 'Projects'))
  // code: one repository whose .git is a link to a real folder.
  fs.mkdirSync(path.join(s.home, 'code', 'linked'), { recursive: true })
  fs.mkdirSync(path.join(s.home, 'elsewhere', 'gitdir'), { recursive: true })
  link(path.join(s.home, 'elsewhere', 'gitdir'), path.join(s.home, 'code', 'linked', '.git'))
  // src: two folders whose .git is a broken link: they don't count.
  for (const n of ['b1', 'b2']) {
    fs.mkdirSync(path.join(s.home, 'src', n), { recursive: true })
    link(path.join(s.home, 'nowhere', n), path.join(s.home, 'src', n, '.git'))
  }
  assert.equal(f.pickProjectsFolder(), path.join(s.home, 'code'))
  assert.deepEqual(s.logs, [['projects folder:', path.join(s.home, 'code'), '(1 repositories)']])
}, { projects: null }))

test('pickProjectsFolder: only broken .git links means none: <home>/Projects is made', withHost(s => {
  const f = openFiles(s.host)
  s.setProjects(path.join(s.home, 'Projects'))
  fs.mkdirSync(path.join(s.home, 'src', 'b'), { recursive: true })
  link(path.join(s.home, 'nowhere'), path.join(s.home, 'src', 'b', '.git'))
  assert.equal(f.pickProjectsFolder(), path.join(s.home, 'Projects'))
  assert.deepEqual(s.logs, [['projects folder:', path.join(s.home, 'Projects'), '(made)']])
}, { projects: null }))

test('pickProjectsFolder: Documents/GitHub off a Mac counts', withHost(s => {
  const f = openFiles(s.host)
  repo(path.join(s.home, 'Documents', 'GitHub', 'r'))
  assert.equal(f.pickProjectsFolder(), path.join(s.home, 'Documents', 'GitHub'))
  assert.deepEqual(s.logs, [['projects folder:', path.join(s.home, 'Documents', 'GitHub'), '(1 repositories)']])
}, { projects: null }))

test('pickProjectsFolder: Documents/GitHub on a Mac does not count', withHost(s => {
  const f = openFiles(s.host)
  repo(path.join(s.home, 'Documents', 'GitHub', 'r'))
  assert.equal(f.pickProjectsFolder(), path.join(s.home, 'Projects'))
  assert.deepEqual(s.logs, [['projects folder:', path.join(s.home, 'Projects'), '(made)']])
}, { projects: null, onMac: true }))

test('pickProjectsFolder: one the person chose that exists stays', withHost(s => {
  const f = openFiles(s.host)
  repo(path.join(s.home, 'code', 'one'))
  const chosen = path.join(s.home, 'Mine')
  fs.mkdirSync(chosen)
  s.setProjects(chosen)
  assert.equal(f.pickProjectsFolder(), chosen)
  assert.equal(s.host.projectsFolder(), chosen)
  assert.deepEqual(s.logs, [])
  // The default, existing, stays too.
  s.setProjects(path.join(s.home, 'Projects'))
  fs.mkdirSync(path.join(s.home, 'Projects'))
  assert.equal(f.pickProjectsFolder(), path.join(s.home, 'Projects'))
  assert.deepEqual(s.logs, [])
}, { projects: null }))

test('pickProjectsFolder: none anywhere makes <home>/Projects', withHost(s => {
  const f = openFiles(s.host)
  fs.mkdirSync(path.join(s.home, 'code', 'empty'), { recursive: true })
  put(path.join(s.home, 'src'), 'a file, not a folder')
  assert.equal(f.pickProjectsFolder(), path.join(s.home, 'Projects'))
  assert.ok(fs.statSync(path.join(s.home, 'Projects')).isDirectory())
  assert.equal(s.host.projectsFolder(), path.join(s.home, 'Projects'))
  assert.deepEqual(s.logs, [['projects folder:', path.join(s.home, 'Projects'), '(made)']])
}, { projects: null }))

test('pickProjectsFolder: the default as current, missing, and nothing found: made, not set again', withHost(s => {
  const f = openFiles(s.host)
  let sets = 0
  const host = { ...s.host, setProjectsFolder: (p: string) => { sets++; s.setProjects(p) } }
  s.setProjects(path.join(s.home, 'Projects'))
  assert.equal(openFiles(host).pickProjectsFolder(), path.join(s.home, 'Projects'))
  assert.equal(sets, 0)
  assert.deepEqual(s.logs, [['projects folder:', path.join(s.home, 'Projects'), '(made)']])
  void f
}, { projects: null }))

test('pickProjectsFolder: a current set elsewhere, even missing, stays', withHost(s => {
  const f = openFiles(s.host)
  repo(path.join(s.home, 'code', 'one'))
  const elsewhere = path.join(s.root, 'missing', 'projects')
  s.setProjects(elsewhere)
  assert.equal(f.pickProjectsFolder(), elsewhere)
  assert.equal(s.host.projectsFolder(), elsewhere)
  assert.equal(fs.existsSync(elsewhere), false)
  assert.deepEqual(s.logs, [])
}, { projects: null }))

test('pickProjectsFolder: a guarded one on a Mac stays with nothing looked at', withHost(s => {
  const f = openFiles(s.host)
  repo(path.join(s.home, 'code', 'one'))
  const guarded = path.join(s.home, 'Documents', 'Projects')
  s.setProjects(guarded)
  assert.equal(f.pickProjectsFolder(), guarded)
  assert.equal(s.host.projectsFolder(), guarded)
  assert.equal(fs.existsSync(path.join(s.home, 'Documents')), false)
  assert.deepEqual(s.logs, [])
}, { projects: null, onMac: true }))
