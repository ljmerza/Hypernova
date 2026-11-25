// The "/" list against the real Claude Code and a stand-in MCP server that speaks MCP 2026-07-28 and offers
// skills (the io.modelcontextprotocol/skills extension), in a throwaway home with hooks off and the fake
// provider. No prompt is ever sent. Skipped where Claude Code isn't installed (CI).
//
// What it proves: the real binary lists the server's prompt as "<server name>:<prompt> (MCP)", the name as
// written (a space stays), and the daemon gives that prompt no connector. Claude Code 2.1.332 turns skills from
// MCP servers on only behind a remote switch and an account check a throwaway home can't pass (docs/DECISIONS.md,
// "Skills from MCP servers in the / list"), so here it doesn't ask for them; if a later version lists them, the
// test checks that each one names its server.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { clearAgentEnv, findClaude, scratchDir, throwawayEnv } from './helpers/e2e.ts'

const realClaude = findClaude()
const skip = realClaude ? false : 'Claude Code isn’t installed here'
const scratch = scratchDir('hn-mcpskills-e2e-')
clearAgentEnv()
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj', 'work']) mkdirSync(join(scratch, d), { recursive: true })
throwawayEnv(scratch, { CLAUDE_CONFIG_DIR: claudeDir, ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) })

const { startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({ dir: join(scratch, 'fake') })

// The stand-in: answers server/discover with protocol 2026-07-28 and the skills extension, then lists one tool,
// one prompt and two skills (each skill's SKILL.md is in its file list, with its digest and size).
const SERVER = join(scratch, 'work', 'skills-server.mjs')
writeFileSync(
  SERVER,
  `
import { createHash } from 'node:crypto'
import { createInterface } from 'node:readline'
const send = (o) => process.stdout.write(JSON.stringify(o) + '\\n')
const skill = (name, description) => {
  const text = '---\\nname: ' + name + '\\ndescription: ' + description + '\\n---\\n\\nA stand-in skill.\\n'
  const bytes = Buffer.from(text)
  const uri = 'standin://skills/' + name + '/SKILL.md'
  return { uri, frontmatter: { name, description }, resources: [{ uri, digest: 'sha256:' + createHash('sha256').update(bytes).digest('hex'), size: bytes.length }] }
}
const skills = [skill('file-bug', 'Files a stand-in bug'), skill('triage', 'Sorts the stand-in queue')]
const caps = { tools: {}, prompts: {}, resources: {}, extensions: { 'io.modelcontextprotocol/skills': {} } }
const done = (o) => ({ resultType: 'complete', ttlMs: 0, cacheScope: 'private', ...o })
createInterface({ input: process.stdin }).on('line', (line) => {
  let m
  try { m = JSON.parse(line) } catch { return }
  const reply = (result) => send({ jsonrpc: '2.0', id: m.id, result: done(result) })
  if (m.method === 'server/discover') reply({ supportedVersions: ['2026-07-28'], capabilities: caps, _meta: { 'io.modelcontextprotocol/serverInfo': { name: 'standin', version: '1.0.0' } } })
  else if (m.method === 'initialize') send({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: m.params.protocolVersion, capabilities: caps, serverInfo: { name: 'standin', version: '1.0.0' } } })
  else if (m.method === 'tools/list') reply({ tools: [{ name: 'ping', description: 'Answers pong.', inputSchema: { type: 'object', properties: {} } }] })
  else if (m.method === 'prompts/list') reply({ prompts: [{ name: 'summarize', description: 'A stand-in MCP prompt' }] })
  else if (m.method === 'resources/list') reply({ resources: [] })
  else if (m.method === 'skills/list') reply({ skills })
  else if (m.id !== undefined) reply({})
})
`,
)
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(
  join(claudeDir, '.claude.json'),
  JSON.stringify({
    hasCompletedOnboarding: true,
    mcpServers: { 'skills server': { type: 'stdio', command: process.execPath, args: [SERVER] } },
    projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } },
  }),
)

const { refreshCommands } = await import('../src/commands.ts')

after(async () => {
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

test('an MCP server that offers skills: its prompt has no connector, and any skill names its server', { skip, timeout: 90_000 }, async () => {
  const list = await refreshCommands(proj)
  const prompt = list.find((c) => c.handle === 'skills server:summarize (MCP)')
  assert.ok(prompt, `the server's prompt is listed: ${JSON.stringify(list.map((c) => c.handle))}`)
  assert.equal(prompt.about, 'A stand-in MCP prompt')
  assert.equal('connector' in prompt, false)
  for (const c of list) {
    if (c.handle.startsWith('skills_server:') && !c.handle.endsWith(' (MCP)')) assert.equal(c.connector, 'skills server', JSON.stringify(c))
    else assert.equal('connector' in c, false, JSON.stringify(c))
  }
  const skills = list.filter((c) => c.connector !== undefined).map((c) => c.handle)
  if (skills.length > 0) assert.deepEqual(skills.sort(), ['skills_server:file-bug', 'skills_server:triage'])
  else console.log('# skills from MCP servers are off in this throwaway home (Claude Code 2.1.332 gates them remotely)')
})
