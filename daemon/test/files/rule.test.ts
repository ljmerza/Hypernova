import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { FileRefusal, openFiles } from '../../src/files/core.ts'
import { keyPlaceList } from '../../src/files/keep-back.ts'
import { link, makeHost, put, type StandIn } from './host.ts'
import { tellsCaseApart } from './case.ts'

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

test('isKeyPlace: every listed place, itself, deeper, in capitals; not near misses', withHost(s => {
  const f = openFiles(s.host)
  for (const place of keyPlaceList) {
    const p = path.join(s.home, ...place.split('/'))
    assert.equal(f.isKeyPlace(p), true, place)
    assert.equal(f.isKeyPlace(path.join(p, 'deep', 'er.txt')), true, `${place}/deep`)
    assert.equal(f.isKeyPlace(s.home + p.slice(s.home.length).toUpperCase()), true, `${place} upper`)
  }
  assert.equal(f.isKeyPlace(path.join(s.home, 'LIBRARY', 'keychains')), true)
  assert.equal(f.isKeyPlace(path.join(s.home, '.sshd')), false)
  assert.equal(f.isKeyPlace(path.join(s.home, 'work', '.ssh-notes')), false)
  assert.equal(f.isKeyPlace(path.join(s.home, 'Library')), false)
  assert.equal(f.isKeyPlace(path.join(s.home, '.config')), false)
  assert.equal(f.isKeyPlace(path.join(s.home, '.cargo', 'registry')), false)
  assert.equal(f.isKeyPlace(s.home), false)
  assert.equal(f.isKeyPlace(s.host.stateDir), true)
  assert.equal(f.isKeyPlace(path.join(s.host.agentDir, 'x')), true)
}))

test('the setting off: only the projects folder', withHost(s => {
  const f = openFiles(s.host)
  const proj = path.join(s.projects, 'app')
  put(path.join(proj, 'a.txt'))
  put(path.join(s.home, 'notes', 'n.txt'))
  s.sessions.push({ ref: '1', workFolder: path.join(s.home, 'notes') })
  assert.deepEqual(f.decide(path.join(proj, 'a.txt')), { allowed: true, real: path.join(proj, 'a.txt') })
  assert.equal(f.openable(path.join(proj, 'a.txt')), path.join(proj, 'a.txt'))
  assert.deepEqual(f.decide(path.join(s.home, 'notes', 'n.txt')), { allowed: false, code: 'beyond_workspaces', settingWouldOpen: true })
  assert.deepEqual(f.decide('/etc'), { allowed: false, code: 'beyond_workspaces', settingWouldOpen: false })
  assert.deepEqual(f.decide(''), { allowed: false, code: 'beyond_workspaces', settingWouldOpen: false })
  assert.equal(f.openable('/etc'), null)
  assert.deepEqual(f.browseRoots(), [s.projects])
  assert.equal(f.standing(path.join(proj, 'a.txt')), 'projects')
  assert.equal(f.standing(path.join(s.home, 'notes')), 'home')
  assert.equal(f.standing('/etc'), 'none')
  assert.equal(f.standing(path.join(s.home, '.ssh', 'x')), 'none')
}))

test('beyond_workspaces refusal: with setting only when turning it on would open the path', withHost(async s => {
  const f = openFiles(s.host)
  put(path.join(s.home, 'notes', 'n.txt'))
  s.sessions.push({ ref: '1', workFolder: path.join(s.home, 'notes') })
  let r = await refusal(f.findFile(path.join(s.home, 'notes', 'n.txt'), null))
  assert.equal(r.status, 403)
  assert.equal(r.code, 'beyond_workspaces')
  assert.equal(r.message, 'That’s outside the folders the phone can open: your projects folder, and with Browse outside projects on, your sessions’ own folders.')
  assert.deepEqual(r.extra, { workspacesBase: s.projects, preference: 'openBeyondWorkspaces' })
  r = await refusal(f.findFile('/etc/hostname', null))
  assert.deepEqual(r.extra, { workspacesBase: s.projects })
  r = await refusal(f.folderPage('/etc'))
  assert.equal(r.code, 'beyond_workspaces')
  assert.deepEqual(r.extra, { workspacesBase: s.projects })
  r = await refusal(f.folderPage(path.join(s.home, 'notes')))
  assert.deepEqual(r.extra, { workspacesBase: s.projects, preference: 'openBeyondWorkspaces' })
}))

test('the setting on: sessions in the home folder open; /, /etc, ~/.ssh never; no cwd skipped', withHost(s => {
  const f = openFiles(s.host)
  fs.mkdirSync(path.join(s.home, 'notes'))
  fs.mkdirSync(path.join(s.home, '.ssh'))
  put(path.join(s.home, 'other', 'o.txt'))
  s.sessions.push(
    { ref: '1', workFolder: path.join(s.home, 'notes') },
    { ref: '2', workFolder: '/etc' },
    { ref: '3', workFolder: '/' },
    { ref: '4', workFolder: path.join(s.home, '.ssh') },
    { ref: '5', workFolder: '' },
    { ref: '6', workFolder: s.host.stateDir },
  )
  assert.deepEqual(f.browseRoots(true), [s.projects, path.join(s.home, 'notes')])
  assert.deepEqual(f.browseRoots(false), [s.projects])
  assert.deepEqual(f.browseRoots(), [s.projects])
  s.setOutside(true)
  assert.deepEqual(f.browseRoots(), [s.projects, path.join(s.home, 'notes')])
  assert.equal(f.decide(path.join(s.home, 'notes', 'x')).allowed, true)
  assert.deepEqual(f.decide('/etc/hostname'), { allowed: false, code: 'beyond_workspaces', settingWouldOpen: false })
  assert.deepEqual(f.decide('/'), { allowed: false, code: 'beyond_workspaces', settingWouldOpen: false })
  assert.deepEqual(f.decide(path.join(s.home, '.ssh', 'id_rsa')), { allowed: false, code: 'folder_shut', settingWouldOpen: false })
  assert.equal(f.decide(path.join(s.home, 'other', 'o.txt')).allowed, false)
  // The home folder itself as a session's folder.
  s.sessions.push({ ref: '7', workFolder: s.home })
  assert.deepEqual(f.decide(path.join(s.home, 'other', 'o.txt')), { allowed: true, real: path.join(s.home, 'other', 'o.txt') })
  assert.equal(f.decide(s.home).allowed, true)
  assert.equal(f.decide(path.join(s.home, '.ssh')).allowed, false)
  assert.equal(f.decide(path.join(s.home, '.aws', 'credentials')).allowed, false)
}))

test('the state folder and the agent folder are folder_shut', withHost(async s => {
  const f = openFiles(s.host)
  s.sessions.push({ ref: '1', workFolder: s.host.stateDir }, { ref: '2', workFolder: s.host.agentDir })
  s.setOutside(true)
  put(path.join(s.host.agentDir, 'settings.json'))
  put(path.join(s.host.stateDir, 'state.json'))
  for (const p of [s.host.stateDir, s.host.agentDir, path.join(s.host.agentDir, 'settings.json'), path.join(s.host.stateDir, 'state.json')]) {
    assert.deepEqual(f.decide(p), { allowed: false, code: 'folder_shut', settingWouldOpen: false }, p)
    assert.equal(f.standing(p), 'none')
  }
  const r = await refusal(f.findFile(path.join(s.host.agentDir, 'settings.json'), null))
  assert.equal(r.status, 403)
  assert.equal(r.code, 'folder_shut')
  assert.equal(r.message, 'Keys, passwords and private data live there, so it stays on the server.')
  assert.equal(r.extra, undefined)
}))

test('a projects folder too wide to offer does not count', () => {
  const cases: Array<(s: StandIn) => string> = [
    s => s.home,
    s => s.root, // holds the home folder and the state folder
    s => path.dirname(s.root),
    s => path.join(s.host.stateDir, 'projects'),
    s => path.join(s.host.agentDir, 'projects'),
    s => s.host.stateDir,
    s => s.host.agentDir,
  ]
  for (const pick of cases) {
    const s = makeHost()
    try {
      const f = openFiles(s.host)
      const chosen = pick(s)
      fs.mkdirSync(chosen, { recursive: true })
      put(path.join(s.home, 'a.txt'))
      s.setProjects(chosen)
      assert.equal(f.tooWideToOffer(chosen), true, chosen)
      assert.deepEqual(f.browseRoots(), [], chosen)
      assert.equal(f.decide(path.join(s.home, 'a.txt')).allowed, false)
      assert.equal(f.standing(path.join(s.home, 'a.txt')), 'home')
    } finally {
      s.cleanup()
    }
  }
  const s = makeHost()
  try {
    const f = openFiles(s.host)
    assert.equal(f.tooWideToOffer(s.projects), false)
    s.setProjects('')
    assert.deepEqual(f.browseRoots(), [])
    assert.equal(f.standing(path.join(s.home, 'Projects')), 'home')
  } finally {
    s.cleanup()
  }
})

test('a state folder outside the home folder that the projects folder holds', () => {
  const s = makeHost({ projects: null })
  try {
    const f = openFiles(s.host)
    const wide = path.join(s.root, 'wide')
    const narrow = path.join(s.root, 'narrow')
    fs.mkdirSync(narrow)
    fs.mkdirSync(wide)
    assert.equal(f.tooWideToOffer(narrow), false)
    assert.equal(f.tooWideToOffer(s.root), true)
    assert.equal(f.tooWideToOffer('/'), true)
  } finally {
    s.cleanup()
  }
})

test('escapes: .. in the middle and at the end, absolute paths', withHost(async s => {
  const f = openFiles(s.host)
  put(path.join(s.projects, 'app', 'a.txt'))
  put(path.join(s.home, 'private', 'p.txt'))
  put(path.join(s.home, '.ssh', 'id_rsa'))
  s.sessions.push({ ref: '1', workFolder: path.join(s.projects, 'app') })
  for (const outside of [false, true]) {
    s.setOutside(outside)
    assert.deepEqual(f.decide(path.join(s.projects, 'app', '..', 'app', 'a.txt')), { allowed: true, real: path.join(s.projects, 'app', 'a.txt') })
    assert.equal(f.decide(`${s.projects}/app/../../private/p.txt`).allowed, false)
    assert.equal(f.decide(`${s.projects}/..`).allowed, false)
    assert.equal(f.decide(`${s.projects}/app/../..`).allowed, false)
    assert.deepEqual(f.decide(`${s.projects}/../.ssh/id_rsa`), { allowed: false, code: 'folder_shut', settingWouldOpen: false })
    assert.equal(f.decide('/etc/passwd').allowed, false)
    assert.equal(f.decide(`${s.projects}/../../../../../../../../etc/passwd`).allowed, false)
    const r = await refusal(f.findFile(`${s.projects}/app/../../private/p.txt`, null))
    assert.equal(r.code, 'beyond_workspaces')
  }
}))

test('escapes by links: out of home, into key places, broken, other case, deep', withHost(async s => {
  const f = openFiles(s.host)
  const app = path.join(s.projects, 'app')
  const outsideDir = path.join(s.root, 'elsewhere')
  // Where case isn't told apart, LIBRARY/keychains is the real Library/Keychains: keychains-case is left out there.
  const caseApart = tellsCaseApart(s.root)
  put(path.join(outsideDir, 'o.txt'), 'outside')
  put(path.join(s.home, '.ssh', 'id_rsa'), 'secret')
  put(path.join(s.home, '.ssh', 'config'), 'secret')
  put(path.join(s.home, '.aws', 'credentials'), 'secret')
  put(path.join(s.home, '.aws', 'config.txt'), 'secret')
  put(path.join(s.home, '.mozilla', 'firefox', 'profile', 'cookies.sqlite'), 'secret')
  put(path.join(s.home, 'Library', 'Keychains', 'login.keychain'), 'secret')
  put(path.join(s.home, 'keys', 'server.key'), 'secret')
  put(path.join(app, 'inside.txt'), 'fine')

  link(outsideDir, path.join(app, 'out-dir'))
  link(path.join(outsideDir, 'o.txt'), path.join(app, 'out-file.txt'))
  link('/etc', path.join(app, 'etc'))
  link(path.join(s.home, '.ssh'), path.join(app, 'ssh-dir'))
  link(path.join(s.home, '.ssh', 'config'), path.join(app, 'ssh-config.txt'))
  link(path.join(s.home, '.aws'), path.join(app, 'aws'))
  link(path.join(s.home, '.aws', 'config.txt'), path.join(app, 'aws.txt'))
  link(path.join(s.home, '.mozilla', 'firefox', 'profile'), path.join(app, 'profile'))
  link(path.join(s.home, 'keys', 'server.key'), path.join(app, 'notes.txt'))
  if (caseApart) link(path.join(s.home, 'LIBRARY', 'keychains'), path.join(app, 'keychains-case'))
  link(path.join(s.home, '.gnupg', 'missing'), path.join(app, 'gnupg-broken.txt'))
  link(path.join(app, 'inside.txt'), path.join(app, 'same-root.txt'))
  link(path.join(s.root, 'kube-nowhere'), path.join(s.home, '.kube'))
  link(path.join(s.home, '.kube'), path.join(app, 'kube-link'))

  for (const outside of [false, true]) {
    s.setOutside(outside)
    s.sessions.length = 0
    if (outside) s.sessions.push({ ref: 'h', workFolder: s.home })

    assert.equal(f.decide(path.join(app, 'out-dir')).allowed, false)
    assert.equal((f.decide(path.join(app, 'out-dir', 'o.txt')) as { code: string }).code, 'beyond_workspaces')
    assert.equal((f.decide(path.join(app, 'out-file.txt')) as { code: string }).code, 'beyond_workspaces')
    assert.equal((f.decide(path.join(app, 'etc', 'passwd')) as { code: string }).code, 'beyond_workspaces')
    let r = await refusal(f.findFile(path.join(app, 'out-file.txt'), null))
    assert.equal(r.code, 'beyond_workspaces')
    r = await refusal(f.folderPage(path.join(app, 'out-dir')))
    assert.equal(r.code, 'beyond_workspaces')

    for (const p of ['ssh-dir', 'ssh-dir/config', 'ssh-config.txt', 'aws', 'aws/credentials', 'aws.txt', 'profile', 'profile/cookies.sqlite']) {
      assert.deepEqual(f.decide(path.join(app, p)), { allowed: false, code: 'folder_shut', settingWouldOpen: false }, p)
    }
    // A broken link has no real path: it stays at its own place, and nothing opens through it.
    for (const p of caseApart ? ['keychains-case', 'gnupg-broken.txt'] : ['gnupg-broken.txt']) {
      assert.deepEqual(f.decide(path.join(app, p)), { allowed: true, real: path.join(app, p) }, p)
      const gone = await refusal(f.findFile(path.join(app, p), null))
      assert.equal(gone.status, 404)
      assert.equal(gone.code, 'nothing_there')
    }
    // A key place that is itself a broken link, reached through a project link.
    r = await refusal(f.findFile(path.join(app, 'kube-link', 'config'), null))
    assert.equal(r.code, 'nothing_there')
    r = await refusal(f.findFile(path.join(s.home, '.kube', 'config'), null))
    assert.equal(r.code, 'folder_shut')
    r = await refusal(f.findFile(path.join(app, 'aws.txt'), null))
    assert.equal(r.code, 'folder_shut')
    r = await refusal(f.folderPage(path.join(app, 'profile')))
    assert.equal(r.code, 'folder_shut')
    r = await refusal(f.findFile(path.join(app, 'notes.txt'), null))
    assert.equal(r.code, outside ? 'private_file' : 'beyond_workspaces')
    // Deep inside a key place, directly.
    assert.equal((f.decide(path.join(s.home, '.mozilla', 'firefox', 'profile', 'cookies.sqlite')) as { code: string }).code, 'folder_shut')
    assert.equal((f.decide(path.join(s.home, 'LIBRARY', 'KEYCHAINS', 'login.keychain')) as { code: string }).code, 'folder_shut')

    assert.deepEqual(f.decide(path.join(app, 'same-root.txt')), { allowed: true, real: path.join(app, 'inside.txt') })
    const info = await f.findFile(path.join(app, 'same-root.txt'), null)
    assert.equal(info.real, path.join(app, 'inside.txt'))
  }

  // The rows.
  s.setOutside(false)
  s.sessions.length = 0
  const page = await f.folderPage(app)
  const locked = Object.fromEntries(page.listing.map(e => [e.handle, e.guardedBy ?? null]))
  const expected: Record<string, string | null> = {
    aws: 'directory',
    etc: 'beyond',
    'keychains-case': null, // a broken link: judged at its own place
    'kube-link': null, // broken too: its target is a broken link
    'out-dir': 'beyond',
    profile: 'directory',
    'ssh-dir': 'directory',
    'aws.txt': 'private',
    'gnupg-broken.txt': null,
    'inside.txt': null,
    'notes.txt': 'beyond',
    'out-file.txt': 'beyond',
    'same-root.txt': null,
    'ssh-config.txt': 'private',
  }
  if (!caseApart) delete expected['keychains-case']
  assert.deepEqual(locked, expected)
  // With the home folder open, a link to a key file inside it is 'private'.
  s.setOutside(true)
  s.sessions.push({ ref: 'h', workFolder: s.home })
  const page2 = await f.folderPage(app)
  assert.equal(page2.listing.find(e => e.handle === 'notes.txt')!.guardedBy, 'private')
  assert.equal(page2.listing.find(e => e.handle === 'out-dir')!.guardedBy, 'beyond')
}))

test('a path that does not exist is judged as written', withHost(s => {
  const f = openFiles(s.host)
  assert.deepEqual(f.decide(path.join(s.projects, 'nope', 'deeper', 'x.txt')), { allowed: true, real: path.join(s.projects, 'nope', 'deeper', 'x.txt') })
  assert.deepEqual(f.decide(path.join(s.home, '.ssh', 'nope')), { allowed: false, code: 'folder_shut', settingWouldOpen: false })
  assert.equal(f.realPath(path.join(s.projects, 'a', '..', 'b')), path.join(s.projects, 'b'))
  // A broken link stays where it is.
  link(path.join(s.root, 'gone'), path.join(s.projects, 'broken'))
  assert.equal(f.realPath(path.join(s.projects, 'broken')), path.join(s.projects, 'broken'))
  assert.equal(f.realPath(path.join(s.projects, 'broken', 'x')), path.join(s.projects, 'broken', 'x'))
}))

test('a home folder reached by a link: written and real both count', () => {
  const s = makeHost({
    makeHome: root => {
      fs.mkdirSync(path.join(root, 'real-home'))
      fs.symlinkSync(path.join(root, 'real-home'), path.join(root, 'home'))
      return path.join(root, 'home')
    },
  })
  try {
    const f = openFiles(s.host)
    const realHome = path.join(s.root, 'real-home')
    put(path.join(realHome, '.ssh', 'id_rsa'))
    put(path.join(realHome, 'notes', 'a.txt'))
    assert.equal(f.isKeyPlace(path.join(realHome, '.ssh')), true)
    assert.equal(f.isKeyPlace(path.join(s.home, '.ssh')), true)
    assert.equal(f.standing(path.join(realHome, 'notes')), 'home')
    assert.equal(f.standing(path.join(s.home, 'notes')), 'home')
    assert.equal(f.standing(path.join(realHome, 'Projects', 'x')), 'projects')
    assert.deepEqual(f.decide(path.join(s.home, 'Projects', 'x.txt')), { allowed: true, real: path.join(realHome, 'Projects', 'x.txt') })
  } finally {
    s.cleanup()
  }
})

test('macWouldAsk: on a Mac only', () => {
  const mac = makeHost({ onMac: true })
  const linux = makeHost()
  try {
    const fm = openFiles(mac.host)
    const fl = openFiles(linux.host)
    for (const p of ['Desktop', 'Documents/x', 'Downloads', 'Pictures', 'Movies', 'Music/a', 'Library/Mobile Documents/x', 'Library/CloudStorage']) {
      assert.equal(fm.macWouldAsk(path.join(mac.home, p)), true, p)
      assert.equal(fl.macWouldAsk(path.join(linux.home, p)), false, p)
    }
    assert.equal(fm.macWouldAsk('/Volumes'), true)
    assert.equal(fm.macWouldAsk('/Volumes/Disk/x'), true)
    assert.equal(fm.macWouldAsk('/VolumesX'), false)
    assert.equal(fm.macWouldAsk(path.join(mac.home, 'DesktopX')), false)
    assert.equal(fm.macWouldAsk(path.join(mac.home, 'Library')), false)
    assert.equal(fm.macWouldAsk(path.join(mac.home, 'x', '..', 'Desktop')), true)
    assert.equal(fm.macWouldAsk(mac.home), false)
  } finally {
    mac.cleanup()
    linux.cleanup()
  }
})
