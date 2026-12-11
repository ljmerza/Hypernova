// Which folders an isolated session may have (docs/PROTOCOL.md, "Isolated sessions", "Folders"): every refusal of
// the design, tried on real folders and real links in a scratch tree that stands in for a home.
import { test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, realpathSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { checkFolder, type FolderContext } from '../../src/iso/folders.ts'

// Isolated sessions run on a Linux server only (iso/here.ts, iso/here.test.ts): elsewhere these are skipped.
const LINUX_ONLY = process.platform !== 'linux' && 'isolated sessions run on a Linux server only'
const test = (name: string, fn: () => void | Promise<void>) => anyTest(name, { skip: LINUX_ONLY }, fn)

const top = realpathSync(mkdtempSync(join(tmpdir(), 'iso-folders-')))
const home = join(top, 'home')
const at = (...p: string[]): string => join(top, ...p)
for (const d of ['home/.claude', 'home/.ssh', 'home/.local/bin', 'home/.local/share/claude', 'home/.config/systemd/user', 'home/.config/autostart',
  'home/code/app', 'home/code/app/sub', 'support', 'logs', 'install', 'stacks/env', 'stacks/volumes/db', 'stacks/projects/p', 'image-src',
  'home/code/deep/a/.aws', 'other/w', 'extra', 'home/bin2']) mkdirSync(at(d), { recursive: true })
writeFileSync(at('stacks', 'docker-compose.media.yml'), 'services: {}\n')
symlinkSync(at('home', 'code', 'app'), at('home', 'code', 'linked'))

const ctx: FolderContext = {
  home, claudeDir: at('home', '.claude'), supportDir: at('support'), logsDir: at('logs'), installDir: at('install'),
  pathDirs: [at('home', 'bin2'), '/usr/bin', 'relative/ignored'], imageSource: at('image-src'), extraRefused: [at('extra')],
  othersWritable: [at('other', 'w')], mountinfo: '',
}
const reason = (p: string, writable: boolean, c: FolderContext = ctx): string => {
  const v = checkFolder(p, writable, c)
  return v.ok ? 'ok' : v.reason
}

test('a plain project folder and its sub-folders are allowed, as their real path', () => {
  assert.deepEqual(checkFolder(at('home', 'code', 'app'), true, ctx), { ok: true, real: at('home', 'code', 'app') })
  assert.equal(reason(at('home', 'code', 'app', 'sub'), false), 'ok')
  assert.equal(reason(at('stacks', 'projects', 'p'), true), 'ok', 'a project inside a stacks folder is its own folder')
})

test('a project’s own .claude, .docker or .codex folder is its own, not a key place', () => {
  for (const d of ['.claude', '.docker', '.codex', '.wrangler']) mkdirSync(at('home', 'code', 'app', d), { recursive: true })
  assert.equal(reason(at('home', 'code', 'app'), true), 'ok')
})

test('a link anywhere in the path is refused, not followed', () => {
  assert.equal(reason(at('home', 'code', 'linked'), false), 'link_in_path')
  assert.equal(reason(at('home', 'code', 'linked', 'sub'), true), 'link_in_path')
})

test('a relative, missing or odd path is refused', () => {
  assert.equal(reason('home/code/app', false), 'not_absolute')
  assert.equal(reason(at('nope'), false), 'missing')
  assert.equal(reason(at('stacks', 'docker-compose.media.yml'), false), 'not_folder')
  assert.equal(reason(`${at('home', 'code')}/a,b`, false), 'bad_path')
})

test('the root, the home folder and anything holding it are refused', () => {
  assert.equal(reason('/', false), 'root')
  assert.equal(reason(home, false), 'home')
  assert.equal(reason(top, false), 'home')
})

test('Claude Code’s folder, the server’s own folders and key places are refused even read-only', () => {
  assert.equal(reason(at('home', '.claude'), false), 'agent_folder')
  assert.equal(reason(at('support'), false), 'server_folder')
  assert.equal(reason(at('logs'), false), 'server_folder')
  assert.equal(reason(at('install'), false), 'server_folder')
  assert.equal(reason(at('home', '.ssh'), false), 'key_place')
  assert.equal(reason(at('home', 'code', 'deep'), false), 'key_place', 'a folder holding a key place two levels down')
})

test('system folders and the Docker socket’s folder are refused', () => {
  for (const p of ['/etc', '/usr', '/usr/lib', '/var/lib', '/run', '/proc', '/sys', '/boot']) assert.equal(reason(p, false), 'system_folder', p)
  assert.equal(reason('/tmp', false, { ...ctx, home: '/nx/h', claudeDir: '/nx/c', supportDir: '/nx/s', logsDir: '/nx/l', installDir: '/nx/i' }), 'system_folder', '/tmp itself')
  assert.notEqual(reason('/var/run', false), 'ok', '/var/run (a link to /run here) is refused')
})

test('a stacks folder, its env and volumes are refused even read-only', () => {
  assert.equal(reason(at('stacks'), false), 'stacks_folder')
  assert.equal(reason(at('stacks', 'env'), false), 'stacks_folder')
  assert.equal(reason(at('stacks', 'volumes', 'db'), false), 'stacks_folder')
})

test('folders refused as writable are fine read-only', () => {
  const pairs: [string, string][] = [
    [at('home', 'bin2'), 'on_path'], [at('home', '.local', 'bin'), 'on_path'], [at('home', '.local', 'share', 'claude'), 'agent_install'],
    [at('home', '.config', 'systemd', 'user'), 'runs_at_login'], [at('home', '.config', 'autostart'), 'runs_at_login'], [at('image-src'), 'image_source'],
  ]
  for (const [p, why] of pairs) {
    assert.equal(reason(p, true), why, p)
    assert.equal(reason(p, false), 'ok', `${p} read-only`)
  }
})

test('a folder overlapping another session’s writable folder is refused either way', () => {
  assert.equal(reason(at('other', 'w'), false), 'other_session')
  assert.equal(reason(at('other'), true), 'other_session')
})

test('the owner’s own list is refused', () => {
  assert.equal(reason(at('extra'), false), 'refused_by_setting')
})

test('a network filesystem is refused', () => {
  const mountinfo = `22 1 0:21 / / rw - ext4 /dev/sda1 rw\n90 22 0:50 / ${at('home', 'code')} rw - nfs4 nas:/x rw\n`
  assert.equal(reason(at('home', 'code', 'app'), false, { ...ctx, mountinfo }), 'network_filesystem')
  const merged = `22 1 0:21 / / rw - ext4 /dev/sda1 rw\n91 22 0:51 / ${at('home').replace(/ /g, '\\040')} rw - fuse.mergerfs pool rw\n`
  assert.equal(reason(at('home', 'code', 'app'), false, { ...ctx, mountinfo: merged }), 'network_filesystem')
})
