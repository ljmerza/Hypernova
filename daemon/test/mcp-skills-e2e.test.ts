// The "/" list against the real Claude Code and two stand-in MCP servers, in a throwaway home with hooks off and the
// fake provider. "skills server" speaks MCP 2026-07-28 and offers skills (the io.modelcontextprotocol/skills
// extension); "notebook" is a plain server. Each offers one prompt. Skipped where Claude Code isn't installed (CI).
//
// What it proves:
// - how the real binary lists each server's prompt: "<server name>:<prompt> (MCP)", the name as written, except that
//   from 2.1.334 a server whose name has a space gives "mcp__<prefix>__<prompt>" (2.1.333 and older: the first form);
// - the daemon gives both prompts their server as connector and the prompt's own name as connectorPrompt;
// - sending "/" and the listed handle, as a client does when the prompt is picked, really runs it: the stand-in gets
//   prompts/get. It's sent through the SDK, as an SDK chat sends it; a shared terminal's typing isn't driven here.
//   Claude Code 2.1.333 and older can't run the spaced server's handle as they list it; the test checks that too.
// Claude Code 2.1.332 turns skills from MCP servers on only behind a remote switch and an account check a throwaway
// home can't pass, so here it doesn't ask for them; if a later version lists them, the test checks that each one
// names its server.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { clearAgentEnv, locateClaude, scratchDir, throwawayEnv } from './helpers/e2e.ts'

const realClaude = locateClaude()
const skip = realClaude ? false : 'Claude Code isn’t installed here'
const scratch = scratchDir('hn-mcpskills-e2e-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'work']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) })

const { launchStub: startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake'), token: 'sk-fake' })

// The stand-in, started once per server with that server's own word: with "skills" it answers server/discover with
// protocol 2026-07-28 and the skills extension and lists two skills (each skill's SKILL.md is in its file list, with
// its digest and size); either way it lists one tool and one prompt, answers prompts/get with words that name it, and
// notes every method it's asked in [GOT].
const SERVER = join(scratch, 'work', 'stand-in-server.mjs')
const GOT = join(scratch, 'work', 'got.log')
writeFileSync(
  SERVER,
  `
import { appendFileSync } from 'node:fs'
import { createHash } from 'node:crypto'
import { createInterface } from 'node:readline'
const who = process.argv[2]
const modern = who === 'skills'
const send = (o) => process.stdout.write(JSON.stringify(o) + '\\n')
const skill = (name, description) => {
  const text = '---\\nname: ' + name + '\\ndescription: ' + description + '\\n---\\n\\nA stand-in skill.\\n'
  const bytes = Buffer.from(text)
  const uri = 'standin://skills/' + name + '/SKILL.md'
  return { uri, frontmatter: { name, description }, resources: [{ uri, digest: 'sha256:' + createHash('sha256').update(bytes).digest('hex'), size: bytes.length }] }
}
const skills = [skill('file-bug', 'Files a stand-in bug'), skill('triage', 'Sorts the stand-in queue')]
const caps = modern ? { tools: {}, prompts: {}, resources: {}, extensions: { 'io.modelcontextprotocol/skills': {} } } : { tools: {}, prompts: {} }
const done = (o) => (modern ? { resultType: 'complete', ttlMs: 0, cacheScope: 'private', ...o } : o)
createInterface({ input: process.stdin }).on('line', (line) => {
  let m
  try { m = JSON.parse(line) } catch { return }
  if (typeof m.method === 'string') appendFileSync(${JSON.stringify(GOT)}, JSON.stringify({ who, method: m.method, name: m.params?.name ?? null }) + '\\n')
  const reply = (result) => send({ jsonrpc: '2.0', id: m.id, result: done(result) })
  if (m.method === 'server/discover' && modern) reply({ supportedVersions: ['2026-07-28'], capabilities: caps, _meta: { 'io.modelcontextprotocol/serverInfo': { name: 'standin', version: '1.0.0' } } })
  else if (m.method === 'initialize') send({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: m.params.protocolVersion, capabilities: caps, serverInfo: { name: 'standin', version: '1.0.0' } } })
  else if (m.method === 'tools/list') reply({ tools: [{ name: 'ping', description: 'Answers pong.', inputSchema: { type: 'object', properties: {} } }] })
  else if (m.method === 'prompts/list') reply({ prompts: [{ name: 'summarize', description: 'A stand-in MCP prompt' }] })
  else if (m.method === 'prompts/get') reply({ messages: [{ role: 'user', content: { type: 'text', text: 'Stand-in prompt from ' + who + ' [Hypernova test]' } }] })
  else if (m.method === 'resources/list') reply({ resources: [] })
  else if (m.method === 'skills/list' && modern) reply({ skills })
  else if (m.id !== undefined) reply({})
})
`,
)
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(
  join(claudeDir, '.claude.json'),
  JSON.stringify({
    hasCompletedOnboarding: true,
    mcpServers: {
      'skills server': { type: 'stdio', command: process.execPath, args: [SERVER, 'skills'] },
      notebook: { type: 'stdio', command: process.execPath, args: [SERVER, 'notebook'] },
    },
    projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } },
  }),
)

const { refreshShortcuts: refreshCommands } = await import('../src/commands.ts')
const { loadSdk: claudeSdk } = await import('../src/sdk.ts')

after(async () => {
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

/** The binary's version as [major, minor, patch], asked in the throwaway home. */
function semverOf(program: string): number[] {
  const said = execFileSync(program, ['--version'], { encoding: 'utf8', timeout: 30_000, env: process.env })
  const m = /(\d+)\.(\d+)\.(\d+)/.exec(said)
  assert.ok(m, `a version in ${JSON.stringify(said)}`)
  return [Number(m[1]), Number(m[2]), Number(m[3])]
}
const atLeast = (v: number[], w: number[]): boolean => v[0] !== w[0] ? v[0] > w[0] : v[1] !== w[1] ? v[1] > w[1] : v[2] >= w[2]

/** Sends [text] as a chat's first message through the SDK, in the project, and answers which stand-ins got prompts/get. */
async function send(text: string): Promise<string[]> {
  writeFileSync(GOT, '')
  const { query } = await claudeSdk()
  const q = query({
    prompt: text,
    options: {
      cwd: proj,
      settingSources: ['user', 'project', 'local'],
      persistSession: false,
      pathToClaudeCodeExecutable: realpathSync(realClaude!),
      model: 'claude-opus-5-5',
      extraArgs: { settings: '{"disableAllHooks":true}' },
    },
  })
  try {
    for await (const m of q) if (m.type === 'result') break
  } finally {
    q.close?.()
  }
  if (!existsSync(GOT)) return []
  return readFileSync(GOT, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)).filter((e) => e.method === 'prompts/get').map((e) => `${e.who}:${e.name}`)
}

test('MCP servers’ prompts: listed as the real Claude Code lists them, named for their server, and run when sent as picked', { skip, timeout: 180_000 }, async () => {
  const newForm = atLeast(semverOf(realClaude!), [2, 1, 334])
  const list = await refreshCommands(proj)
  const handles = JSON.stringify(list.map((c) => c.handle))

  const spacedHandle = newForm ? 'mcp__skills_server__summarize' : 'skills server:summarize (MCP)'
  const spaced = list.find((c) => c.handle === spacedHandle)
  assert.ok(spaced, `the spaced server's prompt is listed as ${spacedHandle}: ${handles}`)
  assert.equal(spaced.about, 'A stand-in MCP prompt')
  assert.equal(spaced.connector, 'skills server')
  assert.equal(spaced.connectorPrompt, 'summarize')

  const plain = list.find((c) => c.handle === 'notebook:summarize (MCP)')
  assert.ok(plain, `the plain server's prompt keeps its old form: ${handles}`)
  assert.equal(plain.connector, 'notebook')
  assert.equal(plain.connectorPrompt, 'summarize')

  // Every other entry: a skill names its server and has no connectorPrompt; the rest have neither key.
  for (const c of list) {
    if (c === spaced || c === plain) continue
    assert.equal('connectorPrompt' in c, false, JSON.stringify(c))
    if (c.handle.startsWith('skills_server:')) assert.equal(c.connector, 'skills server', JSON.stringify(c))
    else assert.equal('connector' in c, false, JSON.stringify(c))
  }
  const skills = list.filter((c) => c.connector !== undefined && c.connectorPrompt === undefined).map((c) => c.handle)
  if (skills.length > 0) assert.deepEqual(skills.sort(), ['skills_server:file-bug', 'skills_server:triage'])
  else console.log('# skills from MCP servers are off in this throwaway home (Claude Code gates them remotely)')

  // Picking a prompt puts "/" and its handle in the box; sending that runs it.
  assert.deepEqual(await send(`/${plain.handle}`), ['notebook:summarize'], 'the plain server’s prompt ran')
  if (newForm) {
    assert.deepEqual(await send(`/${spaced.handle}`), ['skills:summarize'], 'the spaced server’s prompt ran')
  } else {
    // Claude Code 2.1.333 and older read "/skills server:…" as a command named "skills"; their own internal name runs.
    assert.deepEqual(await send(`/${spaced.handle}`), [], 'an older Claude Code can’t run the handle it lists')
    assert.deepEqual(await send('/mcp__skills_server__summarize'), ['skills:summarize'], 'its internal name runs')
    console.log('# this Claude Code lists a spaced server’s prompt under a name it can’t run (fixed in 2.1.334)')
  }
})
