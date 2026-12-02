// A stand-in for Claude Code as the Agent SDK drives it (`--input-format stream-json`): it answers
// the SDK's `initialize` control request with a fixed list of commands and models, and every other
// control request with an empty success, then waits for its input to close. No model is reached and
// nothing is written anywhere. For the routes that only ask Claude Code what it offers (GET
// /v1/commands, commands.ts).
import { existsSync } from 'node:fs'
import { join } from 'node:path'
import { createInterface } from 'node:readline'

const commands = [
  { name: 'review', description: 'Review a pull request', argumentHint: '[pr-number]', builtin: false },
  { name: 'compact', description: 'Clear the conversation history but keep a summary in context', argumentHint: '<optional custom summarization instructions>', builtin: true },
  { name: 'config', description: 'Open the config panel', argumentHint: '', aliases: ['settings'], builtin: true },
  // Left out by the daemon: bound to a terminal on the computer, or removed.
  { name: 'vim', description: 'Toggle between Vim and Normal editing modes', argumentHint: '', builtin: true },
  { name: 'old-thing', description: '(removed) Use /new-thing', argumentHint: '', builtin: true },
]
const models = [
  { value: 'default', displayName: 'Default (recommended)', description: 'Opus 5.5 · Best for everyday tasks', resolvedModel: 'claude-opus-5-5' },
  { value: 'sonnet', displayName: 'Sonnet', resolvedModel: 'claude-sonnet-5-5' },
  { value: 'sonnet[1m]', displayName: 'Sonnet (1M context)', resolvedModel: 'claude-sonnet-5-5[1m]' },
]
// While `$FAKE_AGENTS_DIR/mcp-skills` exists: two connected MCP servers, "issue tracker" and "notebook", whose
// skill and prompts come as Claude Code 2.1.334 lists them once the servers are up (a commands_changed message after
// the start). A skill is "<prefix>:<skill>", the prefix the name with a space made "_", with no marker of its server.
// A prompt is "<server name>:<prompt> (MCP)", the name as written, unless that name has a space: then it is
// "mcp__<prefix>__<prompt>" (up to 2.1.333 it was always the first form).
const withMcp = !!process.env.FAKE_AGENTS_DIR && existsSync(join(process.env.FAKE_AGENTS_DIR, 'mcp-skills'))
const mcpServers = [
  { name: 'issue tracker', status: 'connected', scope: 'user', source: 'user', tools: [] },
  { name: 'notebook', status: 'connected', scope: 'user', source: 'user', tools: [] },
]
const mcpCommands = [
  { name: 'issue_tracker:triage', description: 'Sorts the open issues by how urgent they are', argumentHint: '' },
  { name: 'mcp__issue_tracker__digest', description: 'A summary of this week’s issues', argumentHint: '' },
  { name: 'notebook:outline (MCP)', description: 'Outlines the open notebook', argumentHint: '' },
]
// Whatever the SDK does with its end of the pipe once it has its answer, this ends: nothing waits on it.
setTimeout(() => process.exit(0), 10_000)
const say = (o) => process.stdout.write(JSON.stringify(o) + '\n')

for await (const line of createInterface({ input: process.stdin })) {
  let m
  try {
    m = JSON.parse(line)
  } catch {
    continue
  }
  if (m?.type !== 'control_request') continue
  const subtype = m.request?.subtype
  const response =
    subtype === 'initialize'
      ? { commands, models, agents: [], account: { subscriptionType: 'max' }, output_style: 'default', available_output_styles: ['default'] }
      : subtype === 'mcp_status' && withMcp
        ? { mcpServers }
        : {}
  say({ type: 'control_response', response: { subtype: 'success', request_id: m.request_id, response } })
  if (subtype === 'initialize' && withMcp) say({ type: 'system', subtype: 'commands_changed', commands: [...commands, ...mcpCommands] })
}
