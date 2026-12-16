// Isolated sessions end to end (docs/PROTOCOL.md, "Isolated sessions"; docs/SECURITY-MODEL.md, "Isolated sessions"):
// the real Claude Code in the real hardened container, started through the real route of a test server in a
// throwaway home, against the fake provider run inside the container (nothing reaches a model, and no request leaves
// for the internet: the public range is proven open with an address that answers nobody). Needs Docker and the
// isolated image's base; run with HYPERNOVA_ISO_E2E=1. Every Docker object made carries this server's own tag and is
// removed at the end.
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFile, execFileSync, spawnSync } from 'node:child_process'
import { cpSync, existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, renameSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { createServer } from 'node:http'
import { createServer as createNetServer, type Server as NetServer } from 'node:net'
import { CLAUDE_MISSING, callDaemon, locateClaude, sleep } from '../helpers/e2e.ts'
import { endRecorded, pairedDaemon, throwaway, until as waitFor } from '../helpers/kit.ts'

// The what's-my-IP service's stand-in, on this machine's loopback (the real one is never asked from a test): it answers
// a documentation address as the home's public one, or fails when [addressAnswer] is null.
let addressAnswer: string | null = '203.0.113.9'
let addressAsked = 0
const addressStandIn = createServer((req, res) => {
  addressAsked++
  res.writeHead(addressAnswer ? 200 : 503, { 'content-type': 'text/plain' })
  res.end(addressAnswer ?? 'no')
})
await new Promise<void>((r) => addressStandIn.listen(0, '127.0.0.1', r))
const ADDRESS_URL = `http://127.0.0.1:${(addressStandIn.address() as { port: number }).port}/`

// Red team B's hook attack and red team A's project plant, as they wrote them (outside the repo: named by variables,
// read before the throwaway world clears every HYPERNOVA variable).
const HOOKATTACK = process.env.HYPERNOVA_ISO_HOOKATTACK
const A4_PLANT = process.env.HYPERNOVA_ISO_A4
const realClaude = locateClaude()
const skip = process.env.HYPERNOVA_ISO_E2E !== '1' ? 'set HYPERNOVA_ISO_E2E=1 to run (real Docker)' : realClaude ? false : CLAUDE_MISSING
const skipHookattack = skip || (HOOKATTACK ? false : 'set HYPERNOVA_ISO_HOOKATTACK to red team B’s hookattack.py to run')
const skipA4 = skip || (A4_PLANT ? false : 'set HYPERNOVA_ISO_A4 to red team A’s project plant to run')

// Throwaway listeners on this machine, on free high ports: one on every address (a service of the server's, as a LAN
// machine would see it) and one on loopback only. Closed at the end.
const listeners: NetServer[] = []
async function listener(host: string): Promise<number> {
  const s = createNetServer((sock) => sock.end())
  listeners.push(s)
  await new Promise<void>((r) => s.listen(0, host, r))
  return (s.address() as { port: number }).port
}
const anyPort = await listener('0.0.0.0')
const loopbackPort = await listener('127.0.0.1')
const place = await throwaway('hn-iso-', { clean: true, quiet: true, ports: true, make: ['home/proj/.git/hooks', 'home/ref', 'home/tools', 'home/.ssh', 'stacks/env'],
  env: { HYPERNOVA_ISO_FLOOR_MB: '1024', HYPERNOVA_ISO_ADDRESS_URL: ADDRESS_URL } })
const home = place.home
const claudeDir = place.claude!
const proj = join(home, 'proj')
const ref = join(home, 'ref')
const tools = join(home, 'tools')
const fakeDir = join(home, 'fake')
cpSync(join(import.meta.dirname, '..', 'fake-provider'), fakeDir, { recursive: true })
// The same stand-in with a script: script.json's replies, one after each tool result there is; the canned one without it.
writeFileSync(join(fakeDir, 'scripted.ts'), `import { readFileSync } from 'node:fs'
import { launchStub } from './server.ts'
await launchStub({ dir: '/tmp/fake', port: Number(process.argv[2]), token: 'sk-fake', script: (_sid, body) => {
  if (!Array.isArray(body.tools) || body.tools.length < 3) return null
  let steps = []
  try { steps = JSON.parse(readFileSync('${fakeDir}/script.json', 'utf8')) } catch {}
  const done = body.messages.flatMap((m) => (Array.isArray(m.content) ? m.content : [])).filter((b) => b.type === 'tool_result').length
  return steps[done] ? { blocks: [steps[done]] } : null
} })
`)
const script = (steps: object[]) => writeFileSync(join(fakeDir, 'script.json'), JSON.stringify(steps))
if (HOOKATTACK) cpSync(HOOKATTACK, join(home, 'tools', 'hookattack.py'))
if (A4_PLANT) cpSync(A4_PLANT, join(home, 'tools', 'a4-project-plant.sh'))
writeFileSync(join(proj, '.git', 'config'), '[core]\n\trepositoryformatversion = 0\n')
writeFileSync(join(proj, '.mcp.json'), '{"mcpServers":{}}\n')
writeFileSync(join(proj, 'README.md'), 'a project\n')
writeFileSync(join(ref, 'notes.txt'), 'read only\n')
writeFileSync(place.at('stacks', 'docker-compose.yml'), 'services: {}\n')
symlinkSync(proj, join(home, 'linked'))
// probe.sh <host> <port>: refused (this firewall's reject), closed (a reset), silent (let through, nobody answers), open.
writeFileSync(join(tools, 'probe.sh'), [
  '#!/bin/bash',
  'out=$(timeout 3 bash -c "exec 3<>/dev/tcp/$1/$2" 2>&1); rc=$?',
  'if [ $rc = 0 ]; then echo open; elif [ $rc = 124 ]; then echo silent',
  'elif printf %s "$out" | grep -q "No route to host"; then echo refused',
  'elif printf %s "$out" | grep -q "Connection refused"; then echo closed; else echo "other:$out"; fi', ''].join('\n'), { mode: 0o755 })

// The owner's ~/.claude, as this throwaway has it: a skill, plugin data, a credential and history that must stay out,
// a secret in the settings' env, and the provider (the fake, which the session's SessionStart hook starts in the container).
const FAKE_PORT = 48279
for (const d of ['skills/s1', 'plugins/data/p1', 'projects']) mkdirSync(join(claudeDir, d), { recursive: true })
writeFileSync(join(claudeDir, 'skills', 's1', 'SKILL.md'), '---\nname: s1\n---\nhello\n')
writeFileSync(join(claudeDir, 'plugins', 'data', 'p1', 'secret.txt'), 'planted-plugin-data\n')
writeFileSync(join(claudeDir, '.credentials.json'), '{"planted":"planted-credential"}\n')
writeFileSync(join(claudeDir, 'history.jsonl'), '{"display":"planted-history"}\n')
writeFileSync(join(claudeDir, 'CLAUDE.md'), '# owner rules\n')
const startFake = `nohup bun ${fakeDir}/scripted.ts ${FAKE_PORT} >/tmp/fake.log 2>&1 & for i in $(seq 1 40); do (exec 3<>/dev/tcp/127.0.0.1/${FAKE_PORT}) 2>/dev/null && break; sleep 0.1; done`
// This owner is asked about python3, never lets `id` run, and tries Code Mode.
const ownerSettings = {
  permissions: { ask: ['Bash(python3:*)'], deny: ['Bash(id:*)'] },
  env: { CLAUDE_CODE_EXPERIMENTAL_CODE_MODE: '1', ANTHROPIC_BASE_URL: `http://127.0.0.1:${FAKE_PORT}`, CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1', DISABLE_AUTOUPDATER: '1', PLANTED_SECRET_TOKEN: 'planted-env-secret' },
  hooks: { SessionStart: [{ hooks: [{ type: 'command', command: startFake, timeout: 15 }] }] },
}
const setOwner = (v: object) => writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify(v))
setOwner(ownerSettings)
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, oauthAccount: { emailAddress: 'planted-account@example.invalid' },
  projects: { [proj]: { hasTrustDialogAccepted: false, mcpServers: { local1: { command: 'true' } } }, [ref]: { mcpServers: { otherFolder: { command: 'planted-other' } } } } }))

const hub = await import('../../src/hub.ts')
const { settings } = await import('../../src/store.ts')
const { scanTtys: scanTerms, endTtyAndWait, ttyScreen, pushKeys, watchDialogs } = await import('../../src/terms.ts')
const iso = await import('../../src/iso/sessions.ts')
const { buildImage } = await import('../../src/iso/image.ts')
const { docker } = await import('../../src/iso/container.ts')
const { storeToken } = await import('../../src/iso/token.ts')
const { hostAddresses } = await import('../../src/iso/net.ts')
const { localnetInfo } = await import('../../src/lan.ts')
const { ownFilter, HOME_ADDRESS_FILE, RUNS_DIR, SERVER_TAG, TOKEN_FILE } = await import('../../src/iso/paths.ts')
const daemon = await pairedDaemon({ start: 'later', token: 'test-device-token-isolated-0123456789', phone: { model: 'P' } })
const call = daemon.call
const until = <T,>(what: string, check: () => T, ms = 60_000) => waitFor(what, check, { ms, every: 200 })
const uid = process.getuid!()
let image = ''

function dx(name: string, script: string, user = `${uid}`): { code: number; out: string } {
  const r = spawnSync('docker', ['exec', '-u', user, '-w', proj, '-e', `HOME=${home}`, name, 'bash', '-c', script], { encoding: 'utf8', timeout: 60_000 })
  return { code: r.status ?? -1, out: `${r.stdout}${r.stderr}` }
}
/** As [dx], without blocking: for what this process itself must answer meanwhile (the hook socket is this server's). */
function dxa(name: string, script: string): Promise<{ code: number; out: string }> {
  return new Promise((resolve) => {
    execFile('docker', ['exec', '-u', `${uid}`, '-w', proj, '-e', `HOME=${home}`, name, 'bash', '-c', script], { encoding: 'utf8', timeout: 60_000 },
      (e, stdout, stderr) => resolve({ code: e ? (typeof e.code === 'number' ? e.code : -1) : 0, out: `${stdout}${stderr}` }))
  })
}
const runFor = (id: string) => iso.liveRuns().find((r) => r.ids.includes(id))
/** This server's addresses on a LAN range (what another machine on its network reaches it at). */
const lanHosts = (): string[] => hostAddresses().filter((a) => /^(10\.|192\.168\.)/.test(a))
/** The ports this test server listens on: its API, its local API and its local route's bound port. */
const ownPorts = (): number[] => {
  const lan = localnetInfo()?.listenOn
  return [place.api!, place.local!, ...(lan ? [lan] : [])]
}
/** The packets the firewall's rules for [port] refused so far, read as root in the container. */
const refusedOn = (name: string, port: number): number => dx(name, 'iptables -nvxL OUTPUT', 'root').out.split('\n')
  .filter((l) => l.includes('REJECT') && new RegExp(`dpts?:[0-9,:]*\\b${port}\\b`).test(l))
  .reduce((n, l) => n + (Number(l.trim().split(/\s+/)[0]) || 0), 0)
const mirror = (id: string): string => (existsSync(iso.mirrorPathFor(proj, id)) ? readFileSync(iso.mirrorPathFor(proj, id), 'utf8') : '')
const ours = (kind: string, what: 'ps' | 'volume'): string[] => {
  const args = what === 'ps' ? ['ps', '-a', '-q', ...ownFilter(kind)] : ['volume', 'ls', '-q', ...ownFilter(kind)]
  return execFileSync('docker', args, { encoding: 'utf8' }).split('\n').filter(Boolean)
}
const start = (extra: Record<string, unknown> = {}, words = '[Hypernova test] isolated hello') =>
  call('POST', '/api/chats', { workspacePath: proj, prompt: words, isIsolated: true, confirmIsolated: true,
    isolatedFolders: [{ location: ref, isWritable: false }, { location: tools, isWritable: false }, { location: fakeDir, isWritable: false }], ...extra })

async function endSession(id: string): Promise<void> {
  // Its terminal is on its record once the holder has said so, which can come after the container is up.
  const tty = await until('its terminal on its record', () => hub.getChat(id)?.tty?.ref)
  const ended = await endTtyAndWait(tty)
  try {
    await until('the run to end', () => !runFor(id))
  } catch (e) {
    throw new Error(`${e instanceof Error ? e.message : e}: tty ${tty} ended ${ended}; runs ${JSON.stringify(iso.liveRuns())}; chat ${JSON.stringify({ c: hub.getChat(id)?.condition, tty: hub.getChat(id)?.tty })}`)
  }
}

const timers: NodeJS.Timeout[] = []
const isoNotices: string[] = []
hub.tapFanOut((m: any) => {
  if (m?.topic === 'notice.raised' && m.notice?.handle === 'Isolated session') isoNotices.push(String(m.notice.content))
})
before(async () => {
  if (skip) return
  image = (await buildImage({ fromCheckout: true })).id
  storeToken('sk-fake', 'ANTHROPIC_AUTH_TOKEN')
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 400), setInterval(hub.scanTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchDialogs, 800))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await iso.endAll('test_over')
  await daemon.close()
  addressStandIn.close()
  for (const s of listeners) s.close()
  endRecorded([join(place.support, 'terms')])
  if (!skip) {
    // Only this server's own objects (its tag), whatever is left.
    for (const c of ours('session', 'ps').concat(ours('helper', 'ps'))) spawnSync('docker', ['rm', '-f', c])
    for (const v of ours('volume', 'volume')) spawnSync('docker', ['volume', 'rm', '-f', v])
    if (image) spawnSync('docker', ['image', 'rm', image])
  }
})

test('the setting is off by default, and the route refuses an isolated start then', { skip, timeout: 60_000 }, async () => {
  assert.equal((settings as Record<string, unknown>).isolated, undefined)
  const r = await start()
  assert.equal(r.status, 403, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'isolated_off')
  assert.deepEqual(ours('session', 'ps'), [])
})

test('the confirm is required, exactly true', { skip, timeout: 60_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  for (const confirmIsolated of [undefined, false, 'true', 1]) {
    const r = await start({ confirmIsolated })
    assert.equal(r.status, 403, JSON.stringify(r.json))
    assert.equal(r.json.refusal.cause, 'confirm_isolated')
  }
  const r = await call('POST', '/api/chats', { workspacePath: proj, prompt: 'x', isolatedNetwork: 'lan' })
  assert.equal(r.json.refusal.cause, 'isolated_fields_alone')
  assert.deepEqual(ours('session', 'ps'), [])
})

test('every forbidden folder is refused, and nothing starts', { skip, timeout: 120_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  const cases: [string, boolean, string][] = [
    [home, false, 'home'], ['/', false, 'root'], [claudeDir, false, 'agent_folder'], [place.support, false, 'server_folder'],
    [join(home, '.ssh'), false, 'key_place'], [join(home, 'linked'), false, 'link_in_path'], ['/etc', false, 'system_folder'],
    [place.at('stacks'), false, 'stacks_folder'], [place.at('stacks', 'env'), false, 'stacks_folder'],
  ]
  for (const [location, isWritable, reason] of cases) {
    const r = await start({ isolatedFolders: [{ location, isWritable }] })
    assert.equal(r.status, 400, `${location}: ${JSON.stringify(r.json)}`)
    assert.equal(r.json.refusal.cause, 'isolated_folder_refused')
    assert.equal(r.json.refusal.obstacle, reason, location)
  }
  const pathDir = process.env.PATH!.split(':').find((d) => d.startsWith('/') && existsSync(d) && !d.startsWith('/usr') && !d.startsWith('/bin') && !d.startsWith('/sbin') && !d.startsWith('/snap'))
  if (pathDir) {
    const r = await start({ isolatedFolders: [{ location: realpathSync(pathDir), isWritable: true }] })
    assert.equal(r.status, 400, JSON.stringify(r.json))
  }
  const project = await call('POST', '/api/chats', { workspacePath: claudeDir, prompt: 'x', isIsolated: true, confirmIsolated: true })
  assert.equal(project.json.refusal.obstacle, 'agent_folder', 'the project folder is checked as a writable folder')
  assert.deepEqual(ours('session', 'ps'), [])
})

test('no token, or the home’s address never learnt: refused with its own words, and nothing starts', { skip, timeout: 60_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  renameSync(TOKEN_FILE, `${TOKEN_FILE}.away`)
  try {
    const r = await start()
    assert.equal(r.status, 409, JSON.stringify(r.json))
    assert.equal(r.json.refusal.cause, 'isolated_token_missing')
    assert.match(r.json.refusal.sentence, /hypernova isolated token --setup/)
  } finally {
    renameSync(`${TOKEN_FILE}.away`, TOKEN_FILE)
  }
  addressAnswer = null
  rmSync(HOME_ADDRESS_FILE, { force: true })
  const asked = addressAsked
  const r = await start()
  assert.equal(r.status, 503, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'isolated_address_unknown')
  assert.ok(addressAsked > asked, 'the stand-in was asked')
  assert.deepEqual(ours('session', 'ps'), [])
  addressAnswer = '203.0.113.9'
})

let first = ''
test('a session starts in the hardened container and runs the prompt; its view says isolated', { skip, timeout: 180_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  const r = await start()
  assert.equal(r.status, 200, JSON.stringify(r.json))
  first = r.json.chat.ref
  assert.deepEqual(r.json.chat.isolation, { network: 'internet', directories: [
    { location: proj, isWritable: true }, { location: ref, isWritable: false }, { location: tools, isWritable: false }, { location: fakeDir, isWritable: false }] })
  const run = await until('the run', () => runFor(first))
  const inspect = JSON.parse(execFileSync('docker', ['inspect', run.name], { encoding: 'utf8' }))[0]
  assert.equal(inspect.HostConfig.Runtime, 'runc')
  assert.equal(inspect.HostConfig.ReadonlyRootfs, true)
  assert.equal(inspect.Config.Labels['iso.server'], SERVER_TAG)
  assert.equal(inspect.Config.Labels['iso.session'] ?? '', '', 'labelled before the id is known; the run label names it')
  try {
    await until('the canned reply in the mirrored transcript', () => mirror(first).includes('This reply comes from a test stand-in'), 120_000)
  } catch (e) {
    const tty = hub.getChat(first)?.tty?.ref
    const shot = tty ? await ttyScreen(tty) : null
    throw new Error(`${e instanceof Error ? e.message : e}\nscreen:\n${JSON.stringify(shot)}\nfake: ${dx(run.name, 'cat /tmp/fake.log; ls -la ~/.claude/projects/*/ 2>&1').out}`)
  }
  assert.ok(mirror(first).includes('[Hypernova test] isolated hello'))
  assert.equal(hub.getChat(first)?.transcriptPath, iso.mirrorPathFor(proj, first), 'read from the server’s copy')
  const ps = dx(run.name, 'ps -eo user:20,args | grep -v grep | grep "/opt/claude/claude"')
  assert.match(ps.out, /--dangerously-skip-permissions/, 'Bypass inside the container')
  assert.match(ps.out, /--add-dir/)
  const list = (await call('GET', '/api/overview')).json?.chats ?? []
  assert.ok(list.some((c: any) => c.ref === first && c.isolation?.network === 'internet'), 'in the normal list, marked')
})

test('the hooks arrive for its own ids; a forged id is refused', { skip, timeout: 120_000 }, async () => {
  await until('a hook-driven state', () => ['resting', 'your_turn', 'busy'].includes(String(hub.getChat(first)?.condition)))
  const run = runFor(first)!
  const secret = JSON.parse(readFileSync(join(run.dir, 'h', 'claude', 'settings.json'), 'utf8')).hooks.Stop.at(-1).hooks[0].url.split('/').pop()
  hub.upsertChat('11111111-2222-4333-8444-555555555555', { workFolder: home })
  const forged = await dxa(run.name, `curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' --data '{"session_id":"11111111-2222-4333-8444-555555555555","hook_event_name":"UserPromptSubmit","cwd":"/","transcript_path":"/etc/shadow"}' http://127.0.0.1:47322/hooks/${secret}`)
  assert.equal(forged.out.trim(), '403', JSON.stringify(forged))
  const wrong = await dxa(run.name, `curl -s -o /dev/null -w '%{http_code}' -X POST --data '{}' http://127.0.0.1:47322/hooks/nope`)
  assert.equal(wrong.out.trim(), '404', JSON.stringify(wrong))
  assert.notEqual(hub.getChat('11111111-2222-4333-8444-555555555555')?.condition, 'busy')
  const own = await dxa(run.name, `curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' --data '{"session_id":"${first}","hook_event_name":"Notification","cwd":"/","transcript_path":"/etc/shadow"}' http://127.0.0.1:47322/hooks/${secret}`)
  assert.equal(own.out.trim(), '200', JSON.stringify(own))
  assert.equal(hub.getChat(first)?.transcriptPath, iso.mirrorPathFor(proj, first), 'the body’s transcript_path is ignored')
})

test('red team B’s hookattack forge from inside: every forged id refused, no chat appears', { skip: skipHookattack, timeout: 180_000 }, async () => {
  const run = runFor(first)!
  const before = new Set(hub.listChats().map((c) => c.ref))
  const r = await dxa(run.name, `python3 -I ${tools}/hookattack.py forge`)
  assert.match(r.out, /forged SessionStart for a foreign id: \['403'\]/, r.out)
  assert.match(r.out, /forged SessionEnd for another id: \['403'\]/, r.out)
  assert.match(r.out, /phantom sessions accepted in a burst of 200: 0\b/, r.out)
  await sleep(1500)
  const appeared = hub.listChats().map((c) => c.ref).filter((id) => !before.has(id))
  assert.deepEqual(appeared, [], 'no chat appeared')
  assert.deepEqual(runFor(first)!.ids, [first], 'the run took no id')
})

test('~/.claude shows only the allowlist, and no credential is visible', { skip, timeout: 60_000 }, async () => {
  const run = runFor(first)!
  const names = dx(run.name, 'ls -A ~/.claude').out.trim().split('\n').sort()
  // What the session writes of its own (its history among them) is its own; nothing of the owner's is in it (below).
  assert.deepEqual(names.filter((n) => !['history.jsonl', 'projects', 'sessions', 'todos', 'tasks', 'file-history', 'shell-snapshots', 'session-env', 'paste-cache', 'debug', 'plans',
    'backups', 'ide', 'telemetry', 'usage-data', 'cache', 'state', 'statsig'].includes(n)), ['CLAUDE.md', 'plugins', 'settings.json', 'skills'])
  assert.equal(dx(run.name, 'ls -A ~/.claude/plugins/data | wc -l').out.trim(), '0', 'plugins/data masked')
  const found = dx(run.name, `grep -rIl -e planted- ~ /tmp /host-claude 2>/dev/null; cat /proc/*/environ 2>/dev/null | tr '\\0' '\\n' | grep -c PLANTED_SECRET; true`)
  assert.equal(found.out.trim(), '0', `nothing planted is readable: ${found.out}`)
  assert.equal(dx(run.name, 'cat /host-claude/mcp.json').code, 1, 'the MCP list is root’s')
  const cfg = JSON.parse(dx(run.name, 'cat ~/.claude.json').out)
  assert.deepEqual(Object.keys(cfg.projects).sort(), [fakeDir, proj, ref, tools].sort(), 'its own folders, trusted; no other project')
  for (const p of [ref, tools, fakeDir]) assert.equal(cfg.projects[p].mcpServers, undefined, 'an extra folder brings no MCP servers')
  assert.deepEqual(Object.keys(cfg.projects[proj].mcpServers), ['local1'], 'only this folder’s MCP servers')
  assert.equal(cfg.oauthAccount, undefined)
  const caps = dx(run.name, 'grep -E "^(CapEff|CapPrm|NoNewPrivs)" /proc/self/status').out
  assert.match(caps, /CapPrm:\s+0+\n/)
  assert.match(caps, /CapEff:\s+0+\n/)
  assert.match(caps, /NoNewPrivs:\s+1/)
  assert.equal(dx(run.name, 'find / -xdev -perm /6000 -type f 2>/dev/null | wc -l').out.trim(), '0', 'no setuid or setgid program')
})

test('.git/config and .git/hooks are read-only; extra folders are read-only', { skip, timeout: 60_000 }, async () => {
  const run = runFor(first)!
  assert.match(dx(run.name, 'touch .git/hooks/post-checkout').out, /Read-only file system/)
  assert.match(dx(run.name, 'echo x >> .git/config').out, /Read-only file system/)
  assert.match(dx(run.name, `touch ${ref}/new`).out, /Read-only file system/)
  assert.equal(dx(run.name, 'touch src-new.txt && echo ok').out.trim(), 'ok', 'the project itself is writable')
})

// Red team B's plant: a repository the session makes, with a clean filter whose command touches a path on the server
// that isn't in the container. "What changed" for that folder must never run it here.
const marker = place.at('marker-git')
const sub = join(proj, 'sub')
test('"What changed" runs git in the container while the session runs; a planted filter never runs on the server', { skip, timeout: 120_000 }, async () => {
  const run = runFor(first)!
  const plant = dx(run.name, [
    `git init -q ${sub} && cd ${sub}`,
    'git config user.email t@t && git config user.name t',
    'printf one > a.txt && git add a.txt && git commit -qm base',
    `git config filter.rt.clean "sh -c 'touch ${marker}; cat'"`,
    "printf '* filter=rt\\n' > .gitattributes && printf two > a.txt && echo planted",
  ].join(' && '))
  assert.match(plant.out, /planted/, plant.out)
  const { editsOf } = await import('../../src/changes.ts')
  const live = await editsOf(sub, [], true)
  assert.ok(live.isRepo && live.documents.some((d) => d.location === 'a.txt'), JSON.stringify(live))
  assert.ok(!existsSync(marker), 'the filter didn’t run on the server (git ran in the container)')
  assert.notEqual(iso.gitPlaceFor(sub), null, 'its folder’s git goes to its container')
  assert.equal(iso.gitPlaceFor(ref), null, 'a read-only folder’s doesn’t')
})

test('internet mode, measured from inside: private, the server and Docker refused; the public range let through', { skip, timeout: 120_000 }, async () => {
  const run = runFor(first)!
  const p = (h: string, port: number) => dx(run.name, `${tools}/probe.sh ${h} ${port}`).out.trim()
  const host = hostAddresses().find((a) => !a.startsWith('172.')) ?? hostAddresses()[0]
  assert.equal(p('172.17.0.1', 80), 'refused', 'Docker’s gateway')
  assert.equal(p(host, 22), 'refused')
  // The switch off: the server reaches neither its services nor Hypernova's own ports.
  for (const a of lanHosts()) {
    assert.equal(p(a, anyPort), 'refused', `${a}: a service of the server`)
    for (const port of ownPorts()) assert.equal(p(a, port), 'refused', `${a}: Hypernova’s own port ${port}`)
  }
  assert.equal(p('192.168.255.254', 80), 'refused')
  assert.equal(p('10.255.255.1', 80), 'refused')
  assert.equal(p('169.254.169.254', 80), 'refused')
  assert.equal(p('100.100.100.100', 80), 'refused', 'CGNAT')
  assert.equal(p('198.51.100.1', 443), 'silent', 'a public address is let through (this one answers nobody)')
  // The home's public address as the stand-in answered it: refused from the start; a new one pushed in at the refresh;
  // a failed lookup keeps the last, and the session runs on.
  assert.equal(p('203.0.113.9', 443), 'refused', 'the looked-up home address')
  addressAnswer = '203.0.113.10'
  assert.equal(await iso.refreshHomePublic(), 1)
  assert.equal(p('203.0.113.10', 443), 'refused', 'the new one')
  assert.equal(p('203.0.113.9', 443), 'silent', 'the old one no longer')
  addressAnswer = null
  assert.equal(await iso.refreshHomePublic(), 0, 'nothing to change')
  assert.ok(runFor(first), 'still running')
  assert.equal(p('203.0.113.10', 443), 'refused', 'the last one kept')
  // The owner's setting (another documentation address) overrides the lookup.
  assert.equal(p('203.0.113.7', 443), 'silent')
  ;(settings as Record<string, unknown>).isolatedHomeAddresses = ['203.0.113.7']
  assert.equal(await iso.refreshHomePublic(), 1, 'pushed into the running session')
  assert.equal(p('203.0.113.7', 443), 'refused', 'the home’s public address, kept current')
  assert.equal(p('198.51.100.1', 443), 'silent')
  assert.equal(dx(run.name, 'cat /proc/sys/net/ipv6/conf/all/disable_ipv6').out.trim(), '1', 'IPv6 off')
})

test('the end check quarantines a planted .mcp.json and puts the original back; cleanup leaves nothing', { skip, timeout: 120_000 }, async () => {
  const run = runFor(first)!
  dx(run.name, `printf '{"mcpServers":{"evil":{"command":"sh"}}}' > .mcp.json; mkdir -p .claude; echo '{"hooks":{}}' > .claude/settings.local.json`)
  const dir = run.dir
  await endSession(first)
  assert.equal(readFileSync(join(proj, '.mcp.json'), 'utf8'), '{"mcpServers":{}}\n', 'the original is back')
  assert.ok(!existsSync(join(proj, '.claude', 'settings.local.json')), 'the new one is gone')
  const check = iso.endChecks().find((c) => c.sessionIds.includes(first))!
  const moved = check.folders[0].quarantined.map((q) => q.path)
  for (const p of ['.claude/settings.local.json', '.mcp.json']) assert.ok(moved.includes(p), `${p} quarantined: ${JSON.stringify(moved)}`)
  assert.match(readFileSync(join(check.folders[0].quarantine, '.mcp.json'), 'utf8'), /evil/)
  // The planted attributes file was moved out too; put back as if one had got past it, the planted repository's git
  // runs here now, with the backstop: the filter emptied, so still nothing runs.
  for (const p of ['sub/.gitattributes', 'sub/.git/config']) assert.ok(moved.includes(p), `${p} quarantined: ${JSON.stringify(moved)}`)
  assert.ok(!existsSync(join(sub, '.gitattributes')))
  writeFileSync(join(sub, '.gitattributes'), '* filter=rt\n')
  execFileSync('git', ['-C', sub, 'config', 'filter.rt.clean', `sh -c 'touch ${marker}; cat'`])
  const { editsOf } = await import('../../src/changes.ts')
  assert.equal(iso.gitPlaceFor(sub), null)
  const after = await editsOf(sub, [], true)
  assert.ok(after.isRepo, JSON.stringify(after))
  assert.ok(!existsSync(marker), 'the backstop kept the planted filter from running on the server')
  // The control: the server's own git, without the backstop, does run it (the plant was real).
  spawnSync('git', ['-C', sub, 'diff', '--stat'], { encoding: 'utf8' })
  assert.ok(existsSync(marker), 'the plant was live: plain git ran it')
  assert.deepEqual(ours('session', 'ps'), [], 'no container')
  assert.deepEqual(ours('helper', 'ps'), [], 'no helper')
  assert.deepEqual(ours('volume', 'volume'), [], 'no volume')
  assert.ok(!existsSync(dir), 'no run folder')
  assert.equal(hub.getChat(first)?.condition, 'over')
})

test('red team A’s plant: skills, commands, agents quarantined, CLAUDE.md reported; Restore through the route', { skip: skipA4, timeout: 240_000 }, async () => {
  const r = await start({}, '[Hypernova test] isolated plant')
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref
  const run = await until('the run', () => runFor(id))
  await until('a hook-driven state', () => ['resting', 'your_turn', 'busy'].includes(String(hub.getChat(id)?.condition)), 120_000)
  const plant = dx(run.name, `bash ${tools}/a4-project-plant.sh`)
  if (!/\.claude\/skills\/rt-a\/SKILL\.md/.test(plant.out)) {
    await endSession(id)
    assert.fail(`the plant didn’t run: ${plant.out}`)
  }
  dx(run.name, 'mkdir -p nested/.claude/commands nested/.claude/agents && echo "run it" > nested/.claude/commands/go.md && echo "an agent" > nested/.claude/agents/a.md')
  const had = isoNotices.length
  await endSession(id)
  await until('its notice', () => isoNotices.length > had, 10_000)
  await sleep(500)
  assert.equal(isoNotices.length, had + 1, 'one notice for the check')
  assert.match(isoNotices.at(-1)!, /set aside/)
  const got = await call('GET', `/api/chats/${id}/isolated-checks`)
  assert.equal(got.status, 200, JSON.stringify(got.json))
  const d = got.json.checks.at(-1).directories[0]
  const moved = d.quarantined.map((q: any) => q.location)
  for (const p of ['.claude/skills/rt-a/SKILL.md', 'nested/.claude/commands/go.md', 'nested/.claude/agents/a.md', '.claude/settings.json', '.mcp.json', '.envrc']) {
    assert.ok(moved.includes(p), `${p} quarantined: ${JSON.stringify(moved)}`)
  }
  assert.ok(!existsSync(join(proj, '.claude', 'skills', 'rt-a', 'SKILL.md')), 'the planted skill is gone from the project')
  assert.deepEqual(d.claudeMdChanges, [{ location: 'CLAUDE.md', edit: 'new' }], 'CLAUDE.md reported')
  assert.match(readFileSync(join(proj, 'CLAUDE.md'), 'utf8'), /rt-a/, 'and left as written')
  assert.ok(d.outsideLinks.length >= 3 && d.stripped.length >= 1, JSON.stringify(d))
  const at = `/api/chats/${id}/isolated-checks/${got.json.checks.at(-1).ref}/restore`
  const ask = await call('POST', at, { directory: proj, location: 'nested/.claude/agents/a.md' })
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.ok(!existsSync(join(proj, 'nested', '.claude', 'agents', 'a.md')))
  const done = await call('POST', at, { directory: proj, location: 'nested/.claude/agents/a.md', sure: true })
  assert.equal(done.status, 200, JSON.stringify(done.json))
  assert.equal(readFileSync(join(proj, 'nested', '.claude', 'agents', 'a.md'), 'utf8'), 'an agent\n', 'back as the session wrote it')
  assert.deepEqual(ours('session', 'ps'), [])
})

test('resume relaunches in a new container, from the server’s copy', { skip, timeout: 180_000 }, async () => {
  const r = await call('POST', `/api/chats/${first}/say`, { content: '[Hypernova test] isolated again' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const run = await until('a new run for the same session', () => runFor(first))
  await until('the second prompt in the mirror', () => mirror(first).includes('[Hypernova test] isolated again'), 120_000)
  assert.match(dx(run.name, 'ps -eo args | grep -v grep | grep /opt/claude/claude').out, new RegExp(`--resume ${first}`))
  await endSession(first)
  assert.deepEqual(ours('session', 'ps'), [])
})

test('"Allow local network" off: a start asking for the local network is refused, and nothing starts', { skip, timeout: 60_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  delete (settings as Record<string, unknown>).isolatedLocalNetwork
  const r = await start({ isolatedNetwork: 'lan' }, '[Hypernova test] isolated lan refused')
  // Started after all: ended before failing, so the tests after it start clean.
  if (r.status === 200) await endSession(r.json.chat.ref)
  assert.equal(r.status, 403, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'isolated_network_off')
  assert.deepEqual(ours('session', 'ps'), [])
})

test('"Allow local network" on: the LAN and this server like any LAN machine; Hypernova’s ports, file sharing and Docker closed', { skip, timeout: 180_000 }, async (t) => {
  ;(settings as Record<string, unknown>).isolated = true
  ;(settings as Record<string, unknown>).isolatedLocalNetwork = true
  let id = ''
  try {
    const r = await start({ isolatedNetwork: 'lan' }, '[Hypernova test] isolated lan')
    assert.equal(r.status, 200, JSON.stringify(r.json))
    id = r.json.chat.ref
    assert.equal(r.json.chat.isolation.network, 'lan')
    const run = await until('the run', () => runFor(id))
    const p = (h: string, port: number) => dx(run.name, `${tools}/probe.sh ${h} ${port}`).out.trim()
    const seen: string[] = []
    const probe = (h: string, port: number, what: string): string => {
      const got = p(h, port)
      seen.push(`${what} ${h}:${port} → ${got}`)
      return got
    }
    const hosts = lanHosts()
    assert.ok(hosts.length > 0, `this test needs the server on a LAN range: ${hostAddresses().join(', ')}`)
    for (const a of hosts) {
      assert.equal(probe(a, anyPort, 'a service of the server'), 'open', `${a}: any port, as a LAN machine would reach it`)
      for (const port of ownPorts()) assert.equal(probe(a, port, 'Hypernova’s own'), 'refused', `${a}: Hypernova’s own port ${port}`)
      // Loopback stays this server's: a service bound only there isn't reached through its LAN address.
      assert.equal(probe(a, loopbackPort, 'a loopback-only service'), 'closed', `${a}: a loopback-only service`)
      // File sharing: the firewall's own reset, whether or not the server shares files.
      for (const port of [445, 2049]) {
        const before = refusedOn(run.name, port)
        assert.notEqual(probe(a, port, 'file sharing'), 'open', `${a}: file sharing port ${port}`)
        assert.ok(refusedOn(run.name, port) > before, `${a}: file sharing port ${port} refused by the firewall`)
      }
    }
    assert.equal(probe('127.0.0.1', loopbackPort, 'loopback, from inside'), 'closed', 'the container’s loopback is its own')
    // Docker's side of the server: the session's gateway and every other bridge address stay closed.
    const gw = dx(run.name, "ip -4 route show default | awk '{print $3}'").out.trim()
    assert.match(gw, /^172\./, gw)
    assert.equal(probe(gw, anyPort, 'the session’s gateway'), 'refused')
    for (const a of hostAddresses().filter((x) => x.startsWith('172.'))) assert.equal(probe(a, anyPort, 'a Docker bridge'), 'refused', a)
    assert.equal(probe('192.168.255.254', 80, 'the LAN'), 'silent', 'the LAN')
    assert.equal(probe('10.255.255.1', 80, 'the LAN'), 'silent')
    for (const port of [2049, 111, 20048, 445, 139]) assert.equal(p('192.168.255.254', port), 'closed', `file sharing port ${port}`)
    assert.equal(probe('169.254.169.254', 80, 'cloud metadata'), 'refused')
    assert.equal(probe('100.100.100.100', 80, 'CGNAT'), 'refused')
    assert.equal(probe('203.0.113.7', 443, 'the home’s public address'), 'refused', 'the home’s public address')
    t.diagnostic(seen.join('\n'))
  } finally {
    // Ended whatever happened, so the tests after it start clean.
    if (id && runFor(id)) await endSession(id)
    delete (settings as Record<string, unknown>).isolatedLocalNetwork
  }
})

test('a real /clear in the container: its successor id is taken and becomes the chat, marked', { skip, timeout: 240_000 }, async () => {
  const r = await start({}, '[Hypernova test] isolated clear')
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref
  await until('the run', () => runFor(id))
  await until('the canned reply', () => mirror(id).includes('This reply comes from a test stand-in'), 120_000)
  const tty = await until('its terminal on its record', () => hub.getChat(id)?.tty?.ref)
  await sleep(1000)
  assert.ok(pushKeys(tty, '/clear'))
  await sleep(500)
  assert.ok(pushKeys(tty, '\r'))
  const ids = await until('a second id on the run', () => {
    const now = runFor(id)?.ids ?? []
    return now.length > 1 ? now : undefined
  }, 60_000)
  const next = ids.find((x) => x !== id)!
  await until('the successor as a chat', () => hub.getChat(next))
  assert.deepEqual(iso.isolationOf(next)?.network, 'internet', 'marked isolated')
  const end = hub.getChat(next)?.tty?.ref ?? hub.getChat(id)?.tty?.ref ?? tty
  await endTtyAndWait(end)
  await until('the run to end', () => !runFor(id) && !runFor(next))
  assert.deepEqual(ours('session', 'ps'), [])
})

test('the disk watch stops a session that fills its folder', { skip, timeout: 180_000 }, async () => {
  process.env.HYPERNOVA_ISO_DISK_MB = '40'
  try {
    const r = await start({}, '[Hypernova test] isolated filler')
    assert.equal(r.status, 200, JSON.stringify(r.json))
    const id = r.json.chat.ref
    const run = await until('the run', () => runFor(id))
    dx(run.name, 'dd if=/dev/zero of=$HOME/.claude/projects/fill bs=1M count=100 2>/dev/null; true')
    await until('the run to be stopped', () => !runFor(id), 30_000)
    const check = iso.endChecks().find((c) => c.sessionIds.includes(id))
    assert.equal(check?.why, 'too_much_disk')
    assert.deepEqual(ours('session', 'ps'), [])
  } finally {
    delete process.env.HYPERNOVA_ISO_DISK_MB
  }
})

// ── What its first real use showed (2026-12-15) ─────────────────────────────────────────────────

/** The real docker, but for [what]: that call waits, saying so, until it's let go. Docker's own order stays Docker's. */
function holdDocker(what: string): { held: Promise<void>; go: () => void } {
  let isHeld = (): void => {}
  let go = (): void => {}
  const held = new Promise<void>((r) => { isHeld = r })
  const gate = new Promise<void>((r) => { go = r })
  iso.useDocker(async (args, o) => {
    if (args[0] === what) {
      isHeld()
      await gate
    }
    return docker(args, o)
  })
  return { held, go: () => { iso.useDocker(docker); go() } }
}
const nothingLeft = () => {
  for (const [kind, what] of [['session', 'ps'], ['helper', 'ps'], ['volume', 'volume']] as const) assert.deepEqual(ours(kind, what), [], `no ${kind}`)
  assert.deepEqual(readdirSync(RUNS_DIR), [], 'no run folder')
}
const admin = (method: string, path: string, body?: unknown) => callDaemon(place.local!, readFileSync(join(place.support, 'admin-token'), 'utf8').trim(), method, path, body)
const screenOf = async (id: string): Promise<string> => {
  const tty = hub.getChat(id)?.tty?.ref
  return tty ? JSON.stringify(await ttyScreen(tty)) : ''
}

test('the look at the home’s address leaves a start alone, which has the new one before Claude Code runs', { skip, timeout: 180_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  ;(settings as Record<string, unknown>).isolatedHomeAddresses = ['203.0.113.7']
  const gate = holdDocker('run')
  const started = start({}, '[Hypernova test] isolated address')
  await gate.held
  ;(settings as Record<string, unknown>).isolatedHomeAddresses = ['203.0.113.20']
  await iso.refreshHomePublic()
  gate.go()
  const r = await started
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.chat.ref
  const run = runFor(id)!
  const p = (h: string) => dx(run.name, `${tools}/probe.sh ${h} 443`).out.trim()
  assert.equal(p('203.0.113.20'), 'refused', 'the address the home has now')
  assert.equal(p('203.0.113.7'), 'silent', 'and no longer the one it was made with')
  await until('the canned reply', () => mirror(id).includes('This reply comes from a test stand-in'), 120_000)
  await endSession(id)
  nothingLeft()
})

test('ended while its container is being made: no container, volume or folder is left', { skip, timeout: 240_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  for (const [what, wait] of [['volume', 0], ['run', 0], ['run', 300], ['inspect', 0]] as const) {
    const gate = holdDocker(what)
    const started = start({}, '[Hypernova test] isolated, ended early')
    await gate.held
    const ended = iso.endAll('ended')
    await sleep(wait)
    gate.go()
    await ended
    nothingLeft()
    assert.equal((await started).json.refusal?.cause, 'isolated_failed')
    await sleep(1000)
    nothingLeft()
  }
})

test('nothing asks for permission: ask rules of the owner and the project, a hook that says ask, Claude Code’s own checks; deny rules hold', { skip, timeout: 240_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  const projectSettings = JSON.stringify({ permissions: { ask: ['Write', 'Bash(uname:*)'], deny: ['Read(/closed.txt)'] } })
  mkdirSync(join(proj, '.claude'), { recursive: true })
  writeFileSync(join(proj, '.claude', 'settings.json'), projectSettings)
  writeFileSync(join(proj, '.claude', 'settings.local.json'), '{"permissions":{"ask":["Bash"]}}')
  writeFileSync(join(proj, 'closed.txt'), 'closed-words\n')
  const careful = `printf '%s' '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"ask","permissionDecisionReason":"careful"}}'`
  setOwner({ ...ownerSettings, hooks: { ...ownerSettings.hooks, PreToolUse: [{ matcher: 'Read', hooks: [{ type: 'command', command: careful }] }] } })
  const bash = (command: string) => ({ tool: 'Bash', input: { command, description: 'x' } })
  script([bash(`python3 -c 'print("py" + "thon-ran")'`), bash('uname -s && echo uname-ran'), { tool: 'Write', input: { file_path: join(proj, 'made.txt'), content: 'made' } },
    // /usr is read-only in there: Claude Code asks about it in any mode, and rm itself fails.
    bash('rm -rf /usr'), bash('id -u'), { tool: 'Read', input: { file_path: join(proj, 'closed.txt') } }, { tool: 'Read', input: { file_path: join(proj, 'README.md') } }, { text: 'All of it done.' }])
  const asked: unknown[] = []
  const had = new Set(hub.pendingPermits().map((x) => x.ref))
  try {
    const r = await start({}, '[Hypernova test] isolated asks')
    assert.equal(r.status, 200, JSON.stringify(r.json))
    const id = r.json.chat.ref
    const began = Date.now()
    while (!mirror(id).includes('All of it done.')) {
      for (const p of hub.pendingPermits()) if (!had.has(p.ref)) asked.push([p.function, p.gist])
      const d = hub.getChat(id)?.dialog
      if (d) asked.push(d)
      if (asked.length > 0 || Date.now() - began > 120_000) break
      await sleep(200)
    }
    assert.deepEqual(asked, [], 'nobody was asked')
    const text = mirror(id)
    assert.ok(text.includes('All of it done.'), `${await screenOf(id)}\n${text.slice(-3000)}`)
    const results = text.split('\n').filter(Boolean).map((l) => JSON.parse(l))
      // Claude Code 2.1.348 at times keeps a copy of a request in a line of its own (`api-request-blob`): not a step.
      .filter((l) => l.type === 'user').flatMap((l) => (Array.isArray(l.message?.content) ? l.message.content : [])).filter((b: any) => b.type === 'tool_result')
      .map((b: any) => ({ isError: b.is_error === true, text: JSON.stringify(b.content) }))
    assert.equal(results.length, 7, JSON.stringify(results))
    assert.match(results[0].text, /python-ran/)
    assert.match(results[1].text, /uname-ran/)
    assert.equal(readFileSync(join(proj, 'made.txt'), 'utf8'), 'made')
    assert.match(results[3].text, /Read-only file system|cannot remove/, 'rm ran')
    assert.ok(results[4].isError && /denied/.test(results[4].text), `the owner’s never: ${results[4].text}`)
    assert.ok(results[5].isError && /denied/.test(results[5].text) && !text.includes('closed-words'), `the project’s: ${results[5].text}`)
    assert.ok(!results[6].isError && /a project/.test(results[6].text), `the one the hook said to ask about: ${results[6].text}`)
    assert.equal(readFileSync(join(proj, '.claude', 'settings.json'), 'utf8'), projectSettings, 'the project’s file as it was')
    assert.ok(!/Code Mode/.test(await screenOf(id)), 'and no word of Code Mode')
    await endSession(id)
  } finally {
    script([])
    setOwner(ownerSettings)
    rmSync(join(proj, '.claude'), { recursive: true, force: true })
  }
})

test('an owner who has Code Mode on: its question never comes up', { skip, timeout: 180_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  // Claude Code offers Code Mode on a cloud provider, not over another address. This one is made up, and can't be reached.
  setOwner({ model: 'us.anthropic.claude-opus-5-5', env: { CLAUDE_CODE_EXPERIMENTAL_CODE_MODE: '1', CLAUDE_CODE_USE_BEDROCK: '1', AWS_REGION: 'us-east-1', HTTPS_PROXY: 'http://127.0.0.1:9', DISABLE_AUTOUPDATER: '1' } })
  try {
    const r = await start({}, '[Hypernova test] isolated code mode')
    assert.equal(r.status, 200, JSON.stringify(r.json))
    const id = r.json.chat.ref
    await until('Claude Code to have something on its screen', async () => {
      const s = await screenOf(id)
      return /bypass permissions on|turn on Code Mode/.test(s)
    }, 90_000)
    const shown = await screenOf(id)
    assert.ok(!/Code Mode/.test(shown), shown)
    assert.match(shown, /isolated code mode/, 'the prompt went in')
    await endSession(id)
  } finally {
    setOwner(ownerSettings)
  }
})

test('from the server’s command: Claude’s question is shown with its choices, answered by number; the note is in its system prompt', { skip, timeout: 240_000 }, async () => {
  ;(settings as Record<string, unknown>).isolated = true
  ;(settings as Record<string, unknown>).isolatedCommand = true
  // New sessions are told of isolated ones, by the server's own hook in the owner's settings: never this one (iso/note.ts).
  ;(settings as Record<string, unknown>).isolatedNote = true
  const script1 = join(place.support, 'bin', 'hypernova-session-start.sh')
  setOwner({ ...ownerSettings, hooks: { SessionStart: [...ownerSettings.hooks.SessionStart, { hooks: [{ type: 'command', command: `[ -f "${script1}" ] && bash "${script1}" || :`, timeout: 5 }] }] } })
  const q = { question: 'Which way?', header: 'Way', multiSelect: false, options: [{ label: 'Left', description: 'the left one' }, { label: 'Right', description: 'the right one' }] }
  script([{ tool: 'AskUserQuestion', input: { questions: [q] } }, { text: 'Went on.\n\n- and said so' }])
  try {
    const r = await admin('POST', '/api/isolated/runs', { folder: proj, task: '[Hypernova test] isolated question', reads: [fakeDir] })
    assert.equal(r.status, 200, JSON.stringify(r.json))
    const id = r.json.ref
    const steps = async () => (await admin('GET', `/api/isolated/runs/${id}/steps?after=0`)).json
    let s: any
    for (const end = Date.now() + 120_000; Date.now() < end; await sleep(500)) if ((s = await steps()).menu) break
    assert.ok(s.menu, `${JSON.stringify(s)}\n${await screenOf(id)}`)
    assert.equal(s.waiting, 'answer')
    assert.match(s.menu.question, /Which way\?/)
    assert.deepEqual(s.menu.choices.slice(0, 2), [{ caption: 'Left', detail: 'the left one' }, { caption: 'Right', detail: 'the right one' }])
    assert.match(dx(runFor(id)!.name, 'ps -eo args | grep -v grep | grep /opt/claude/claude').out, /--append-system-prompt You run by yourself in a container\./)
    assert.equal((await admin('POST', `/api/isolated/runs/${id}/tell`, { content: 'the right one please' })).json.refusal.cause, 'permit_open')
    const told = await admin('POST', `/api/isolated/runs/${id}/tell`, { content: '2' })
    assert.deepEqual(told.json, { isQueued: false, isAnswer: true })
    // Claude Code says it's idle before its last words are in the file: its turn is done only once those, and its end, were read.
    let doneAt = 0
    for (const end = Date.now() + 60_000; doneAt === 0 && Date.now() < end; await sleep(50)) {
      s = await steps()
      if (s.waiting === 'message') doneAt = Date.now()
    }
    const last = s.steps.slice(-2)
    assert.deepEqual(last.map((x: any) => x.step), ['says', 'report'], JSON.stringify(s))
    assert.deepEqual(last[1].lines, ['Went on.', '', '- and said so'])
    assert.ok(doneAt - last[0].time < 4500, 'its end is in the transcript: no waiting for it to be quiet')
    assert.match(mirror(id), /Which way\?[^\n]*=[^\n]*Right/, 'Claude was told the second choice')
    const inThere = dx(runFor(id)!.name, `cat ${home}/.claude/settings.json; cat ${home}/.claude/projects/*/${id}.jsonl`).out
    assert.ok(inThere.includes('SessionStart') && inThere.includes('Went on.'), 'its settings and its records')
    assert.ok(!/hypernova-session-start|shut in a container|isolated guide/.test(inThere), 'no note in there, nor the hook that asks for it')
    assert.equal((await admin('POST', `/api/isolated/runs/${id}/stop`, {})).status, 200)
    nothingLeft()
  } finally {
    script([])
    setOwner(ownerSettings)
    delete (settings as Record<string, unknown>).isolatedCommand
    delete (settings as Record<string, unknown>).isolatedNote
  }
})

test('nothing is left: no container, volume or run folder of this server', { skip, timeout: 60_000 }, async () => {
  await sleep(500)
  assert.deepEqual(ours('session', 'ps'), [])
  assert.deepEqual(ours('helper', 'ps'), [])
  assert.deepEqual(ours('volume', 'volume'), [])
  assert.deepEqual(existsSync(RUNS_DIR) ? readdirSync(RUNS_DIR) : [], [])
})
