#!/usr/bin/env node
// A stand-in for the `docker` program (command-kit.ts puts it first on PATH and behind useDocker), so no test reaches the
// real one: containers are files in <folder>/containers, and `docker exec … claude` plays Claude Code: it writes the
// session's transcript where the container would, from <folder>/scenario.json, and takes typed prompts. Every call is
// appended to <folder>/calls.jsonl.
import { appendFileSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { randomUUID } from 'node:crypto'
import { dirname, join } from 'node:path'

const PLACE = dirname(process.argv[1])
const BOXES = join(PLACE, 'containers')
mkdirSync(BOXES, { recursive: true })
const args = process.argv.slice(2)
appendFileSync(join(PLACE, 'calls.jsonl'), `${JSON.stringify(args)}\n`)
const box = (name) => join(BOXES, `${name}.json`)
const load = (name) => JSON.parse(readFileSync(box(name), 'utf8'))
const after = (list, flag) => list.flatMap((a, i) => (a === flag ? [list[i + 1]] : []))
const end = (code, text = '') => {
  if (text) process.stdout.write(text)
  process.exit(code)
}
const mounts = (run) => after(run, '--mount').map((m) => {
  const o = Object.fromEntries(m.split(',').map((p) => (p.includes('=') ? [p.slice(0, p.indexOf('=')), p.slice(p.indexOf('=') + 1)] : [p, true])))
  return { Type: o.type, Source: o.src, Name: o.src, Destination: o.dst, RW: !o.readonly }
})

const [verb, ...rest] = args
if (verb === 'volume') end(0)
if (verb === 'run') {
  const name = after(rest, '--name')[0]
  if (!name) end(0) // the helper that removes a run's root-owned folders
  const left = join(PLACE, 'refuse-run')
  if (existsSync(left)) {
    process.stderr.write('the stand-in refuses to start\n')
    end(125)
  }
  writeFileSync(box(name), JSON.stringify({ args: rest, label: after(rest, '--label').find((l) => l.startsWith('iso.run='))?.slice(8) }))
  end(0, 'standin\n')
}
if (verb === 'rm' || verb === 'kill') {
  // <folder>/refuse-rm: how many more times Docker fails to remove one.
  const refuse = join(PLACE, 'refuse-rm')
  const left = existsSync(refuse) ? Number(readFileSync(refuse, 'utf8')) : 0
  if (left > 0) {
    writeFileSync(refuse, `${left - 1}`)
    end(1)
  }
  rmSync(box(rest.at(-1)), { force: true })
  end(0)
}
if (verb === 'ps' && rest.includes('-q')) end(0, existsSync(box(after(rest, '--filter')[0].slice('name=^/'.length, -1))) ? 'standin\n' : '')
if (verb === 'ps') end(0, readdirSync(BOXES).map((f) => `${f.slice(0, -5)}\t${load(f.slice(0, -5)).label}\n`).join(''))
if (verb === 'inspect') {
  const name = rest.at(-1)
  if (!existsSync(box(name))) end(1)
  if (rest.includes('-f')) end(0, 'true\n')
  const run = load(name).args
  end(0, JSON.stringify([{ Mounts: mounts(run), HostConfig: { Privileged: false, ReadonlyRootfs: true, Runtime: 'runc', SecurityOpt: after(run, '--security-opt'), CapAdd: after(run, '--cap-add') } }]))
}
if (verb !== 'exec') end(1)
const name = rest.find((a) => /^iso-[0-9a-f]{10}-[a-z0-9]{10}$/.test(a))
if (!name || !existsSync(box(name))) end(1)
const words = rest.slice(rest.indexOf(name) + 1)
if (words[0] === 'cat') end(0, 'ok')
if (words[0] !== '/opt/claude/claude') end(words[0] === 'git' ? 1 : 0)

// Claude Code, in the container.
const source = (dst) => mounts(load(name).args).find((m) => m.Destination.endsWith(dst)).Source
const id = after(words, '--resume')[0] ?? after(words, '--session-id')[0]
const cwd = after(rest, '-w')[0]
const dir = join(source('/.claude/projects'), cwd.replace(/[^A-Za-z0-9]/g, '-'))
const registry = join(source('/.claude/sessions'), '42.json')
mkdirSync(dir, { recursive: true })
let parent = null
const put = (line, file = `${id}.jsonl`) => {
  const uuid = randomUUID()
  const to = join(dir, file)
  mkdirSync(dirname(to), { recursive: true })
  appendFileSync(to, `${JSON.stringify({ uuid, parentUuid: parent, isSidechain: file !== `${id}.jsonl`, timestamp: new Date().toISOString(), sessionId: id, cwd, version: '9.9.9', ...line })}\n`)
  if (file === `${id}.jsonl`) parent = uuid
}
const status = (s) => writeFileSync(registry, JSON.stringify({ pid: 42, sessionId: id, cwd, status: s }))
const pause = (ms) => new Promise((r) => setTimeout(r, ms))
const said = (text, file) => put({ type: 'assistant', message: { id: `msg_${randomUUID()}`, role: 'assistant', model: 'stand-in', content: [{ type: 'text', text }] } }, file)
async function play(steps) {
  status('busy')
  for (const s of steps) {
    await pause(s.after ?? 40)
    const file = s.helper ? join(id, 'subagents', `agent-${s.helper}.jsonl`) : undefined
    if (s.raw) put(s.raw, file)
    if (s.says) said(s.says, file)
    if (s.tool) {
      const tool = `toolu_${randomUUID()}`
      put({ type: 'assistant', message: { id: `msg_${randomUUID()}`, role: 'assistant', model: 'stand-in', content: [{ type: 'tool_use', id: tool, name: s.tool, input: s.input ?? {} }] } }, file)
      put({ type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: tool, content: s.output ?? 'ok', is_error: s.fails === true }] }, toolUseResult: s.output ?? 'ok' }, file)
    }
    if (s.write) writeFileSync(s.write.to, s.write.text)
    if (s.exit) process.exit(0)
  }
  status('idle')
}
const rule = '─'.repeat(60)
let typed = ''
const draw = () => process.stdout.write(`\x1b[2J\x1b[H\x1b]0;Mine\x07\r\n${rule}\r\n❯ ${typed.slice(0, 50)}\r\n${rule}\r\n`)
if (process.stdin.isTTY) process.stdin.setRawMode(true)
process.stdin.setEncoding('utf8')
process.stdin.on('data', (d) => {
  for (const ch of d.replace(/\x1b\[20[01]~/g, '')) {
    if (ch === '\r') {
      const text = typed
      typed = ''
      put({ type: 'user', promptSource: 'typed', message: { role: 'user', content: text } })
      void play([{ says: `You said: ${text}` }])
    } else if (ch >= ' ' || ch === '\n') typed += ch
  }
  draw()
})
// The container is gone: so is everything in it.
setInterval(() => {
  if (!existsSync(box(name))) process.exit(0)
}, 50)
draw()
const split = words.indexOf('--')
if (split >= 0) {
  put({ type: 'user', promptSource: 'typed', message: { role: 'user', content: words.slice(split + 1).join(' ') } })
  const scenario = join(PLACE, 'scenario.json')
  await play(existsSync(scenario) ? JSON.parse(readFileSync(scenario, 'utf8')) : [{ says: 'Done.' }])
} else status('idle')
