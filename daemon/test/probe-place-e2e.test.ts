// Where the probes run Claude Code (probe-place.ts), with the real Claude Code in a throwaway home. Measured
// on 2.1.327: Claude Code takes the top of the
// git work tree it starts in as its project and loads that folder's `.claude/settings.local.json` (not when
// that top is the home itself). So the server's support folder here is inside a git work tree with a fixture
// settings.local.json at its top, above the folders the probes used to run in. The test reads /status there
// first, with the status probe's flags and then the usage probe's, to show the fixture is a setting source
// ("Project local settings"); then in the folders the probes use now, where it isn't.
// HN_E2E_CLAUDE names the build. Skipped where Claude Code isn't installed (CI).
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, lstatSync, mkdirSync, readdirSync, symlinkSync, writeFileSync } from 'node:fs'
import { basename, dirname, join, sep } from 'node:path'
import { CLAUDE_MISSING, locateClaude } from './helpers/e2e.ts'
import { endRecorded, stopAgentDaemon, throwaway, trustFolders, useProvider } from './helpers/kit.ts'

const found = locateClaude()
// No CLAUDE_CONFIG_DIR: Claude Code finds its folder in the (throwaway) home.
const place = await throwaway('hn-probe-place-', { clean: true, quiet: true, support: 'work/data/hypernova', claude: false, made: ['zdot', 'tmp', 'home/.claude', 'work/.claude'] })
delete process.env.CLAUDE_CONFIG_DIR
const scratch = place.dir
const realClaude = ((found) => {
  if (!found || basename(found) === 'claude') return found
  mkdirSync(join(scratch, 'bin'), { recursive: true })
  symlinkSync(found, join(scratch, 'bin', 'claude'))
  return join(scratch, 'bin', 'claude')
})(found)
if (realClaude) process.env.CLAUDE_BIN = realClaude
const home = place.home
const claudeDir = join(home, '.claude')
const work = place.at('work')
const support = place.support
execFileSync('git', ['init', '-q', work])

const { launchStub: startFake } = await import('./fake-provider/server.ts')
const prompts: string[] = []
const fake = await startFake({ dir: join(scratch, 'fake'), onMessages: (sid) => void prompts.push(sid) })
useProvider(claudeDir, fake.url)
// Trusted: since 2.1.353 Claude Code asks about a repository it doesn't know, also one in a made-up home.
trustFolders(home, [work])
// The fixture: a local settings file with a permission rule, at the top of the work tree.
const LOCAL_FILE = join(work, '.claude', 'settings.local.json')
writeFileSync(LOCAL_FILE, JSON.stringify({ permissions: { allow: ['Bash(echo hypernova-fixture-rule:*)'] } }))
const LOCAL = 'Project local settings'

const { STATUS_PROBE_HOME: STATUS_DIR, statusHost } = await import('../src/claude-status.ts')
const { PROBE_HOME: PROBE_DIR, PROBE_ARGS } = await import('../src/usage-probe.ts')
const { openStatusProbe } = await import('../src/claude-status/probe.ts')
const { concealedCwd: isHiddenCwd, transcriptFolders: transcriptDirs } = await import('../src/term/hidden.ts')
const hub = await import('../src/hub.ts')
const terms = await import('../src/terms.ts')

after(async () => {
  if (realClaude) await stopAgentDaemon(realClaude, scratch)
  endRecorded([join(support, 'terms'), join(claudeDir, 'sessions')])
  await fake.close()
})

const filesUnder = (dir: string): string[] => (existsSync(dir) ? readdirSync(dir, { recursive: true }).map(String) : [])
const under = (dir: string, root: string) => dir === root || dir.startsWith(root + sep)

/** /status read by the status probe's own code in [folder], with its flags or [flags]: the setting sources listed. */
async function sourcesIn(folder: string, flags?: readonly string[]): Promise<string[]> {
  const shown: string[] = []
  const watch = setInterval(() => {
    terms.scanTtys()
    hub.scanRegistry()
    for (const v of hub.listChats()) shown.push(v.ref)
  }, 100)
  try {
    const p = openStatusProbe({ ...statusHost, folder, ...(flags ? { guardFlags: async () => [...flags] } : {}) })
    const r = await p.read()
    assert.ok(r.ok, `read in ${folder}: ${r.ok ? '' : r.why}\n${r.text ?? ''}`)
    assert.deepEqual(shown, [], 'the hidden terminal is never listed as a session')
    assert.ok(isHiddenCwd(folder), 'the folder carries the hidden mark')
    return r.ok ? r.facts.settingSources : []
  } finally {
    clearInterval(watch)
  }
}

test('real Claude Code: the probes read outside the home and any work tree, so a settings.local.json above the old folders is no longer a setting source', { skip: realClaude ? false : CLAUDE_MISSING, timeout: 180_000 }, async () => {
  const transcriptsBefore = filesUnder(join(claudeDir, 'projects')).filter((f) => f.endsWith('.jsonl'))
  const oldStatus = join(support, 'status-probe')
  const oldUsage = join(support, 'usage-probe')
  assert.ok(under(oldStatus, work) && under(oldUsage, work), 'the fixture sits above the old folders')

  // Before: the old folders. The status probe's flags, then the usage probe's.
  const beforeStatus = await sourcesIn(oldStatus)
  assert.ok(beforeStatus.includes(LOCAL), `old status folder: ${JSON.stringify(beforeStatus)}`)
  const beforeUsage = await sourcesIn(oldUsage, PROBE_ARGS)
  assert.ok(beforeUsage.includes(LOCAL), `old usage folder: ${JSON.stringify(beforeUsage)}`)

  // After: the folders the probes use now.
  const nowStatus = await sourcesIn(STATUS_DIR)
  assert.ok(!nowStatus.includes(LOCAL), `status folder: ${JSON.stringify(nowStatus)}`)
  assert.ok(nowStatus.includes('User settings'), `the user's own settings still count: ${JSON.stringify(nowStatus)}`)
  const nowUsage = await sourcesIn(PROBE_DIR, PROBE_ARGS)
  assert.ok(!nowUsage.includes(LOCAL), `usage folder: ${JSON.stringify(nowUsage)}`)
  for (const dir of [STATUS_DIR, PROBE_DIR]) assert.ok(!under(dir, home) && !under(dir, work), `${dir} is outside the home and the work tree`)

  // Their folder is private and the user's.
  assert.equal(dirname(PROBE_DIR), dirname(STATUS_DIR))
  const root = lstatSync(dirname(STATUS_DIR))
  assert.ok(root.isDirectory() && !root.isSymbolicLink())
  assert.equal(root.mode & 0o777, 0o700)
  assert.equal(root.uid, process.getuid!())

  // No turn, and nothing left behind: no transcript, and no project folder for any of the four folders.
  assert.deepEqual(prompts, [])
  assert.deepEqual(filesUnder(join(claudeDir, 'projects')).filter((f) => f.endsWith('.jsonl')), transcriptsBefore)
  for (const dir of [oldStatus, oldUsage, STATUS_DIR, PROBE_DIR]) {
    for (const t of transcriptDirs(claudeDir, dir)) assert.ok(!existsSync(t), `${t} was removed`)
  }
})
