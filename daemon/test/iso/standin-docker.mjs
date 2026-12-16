#!/usr/bin/env node
// A stand-in for the `docker` program (command-kit.ts puts it first on PATH and behind useDocker), so no test reaches the
// real one: containers are files in <folder>/containers, and `docker exec … claude` plays Claude Code: it writes the
// session's transcript where the container would, from <folder>/scenario.json, and takes typed prompts. Every call is
// appended to <folder>/calls.jsonl. With a file <folder>/hold-<what> (`volume`, `run`, `ready`, `firewall`) that call waits
// until the file is gone, saying so with <folder>/held-<what>: a test keeps the order of things in its own hands.
import { appendFileSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { randomUUID } from 'node:crypto'
import { request } from 'node:http'
import { dirname, join } from 'node:path'

const PLACE = dirname(process.argv[1])
const BOXES = join(PLACE, 'containers')
const VOLUMES = join(PLACE, 'volumes')
mkdirSync(BOXES, { recursive: true })
mkdirSync(VOLUMES, { recursive: true })
const args = process.argv.slice(2)
appendFileSync(join(PLACE, 'calls.jsonl'), `${JSON.stringify(args)}\n`)
const box = (name) => join(BOXES, `${name}.json`)
const load = (name) => JSON.parse(readFileSync(box(name), 'utf8'))
const after = (list, flag) => list.flatMap((a, i) => (a === flag ? [list[i + 1]] : []))
const end = (code, text = '') => {
  if (text) process.stdout.write(text)
  process.exit(code)
}
const held = async (what) => {
  if (!existsSync(join(PLACE, `hold-${what}`))) return
  writeFileSync(join(PLACE, `held-${what}`), '')
  while (existsSync(join(PLACE, `hold-${what}`))) await new Promise((r) => setTimeout(r, 10))
}
const mounts = (run) => after(run, '--mount').map((m) => {
  const o = Object.fromEntries(m.split(',').map((p) => (p.includes('=') ? [p.slice(0, p.indexOf('=')), p.slice(p.indexOf('=') + 1)] : [p, true])))
  return { Type: o.type, Source: o.src, Name: o.src, Destination: o.dst, RW: !o.readonly }
})

const [verb, ...rest] = args
if (verb === 'volume') {
  if (rest[0] === 'ls') end(0, readdirSync(VOLUMES).map((v) => `${v}\n`).join(''))
  if (rest[0] === 'rm') rmSync(join(VOLUMES, rest.at(-1)), { force: true })
  if (rest[0] === 'create') {
    await held('volume')
    writeFileSync(join(VOLUMES, rest.at(-1)), '')
  }
  end(0)
}
if (verb === 'run') {
  const name = after(rest, '--name')[0]
  if (!name) end(0) // the helper that removes a run's root-owned folders
  const left = join(PLACE, 'refuse-run')
  if (existsSync(left)) {
    process.stderr.write('the stand-in refuses to start\n')
    end(125)
  }
  await held('run')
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
if (words[0] === 'cat') {
  await held('ready')
  end(existsSync(box(name)) ? 0 : 1, 'ok')
}
if (words[0] === '/iso-image/firewall.sh') {
  await held('firewall')
  end(existsSync(join(PLACE, 'refuse-firewall')) || !existsSync(box(name)) ? 1 : 0)
}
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
// A hook as Claude Code sends it, over this container's own socket; what came back goes to <folder>/replies.jsonl.
const { hooks } = JSON.parse(readFileSync(join(source('/.claude'), 'settings.json'), 'utf8'))
const hook = (body) => {
  const url = new URL(hooks.PermissionRequest.at(-1).hooks[0].url)
  const data = JSON.stringify({ session_id: id, cwd, permission_mode: 'bypassPermissions', ...body })
  const began = Date.now()
  let done = false
  const req = request({ socketPath: join(source('/run/hn'), 'hooks.sock'), path: url.pathname, method: 'POST', headers: { 'content-length': Buffer.byteLength(data) } }, (res) => {
    let text = ''
    res.on('data', (d) => (text += d)).on('end', () => {
      done = true
      appendFileSync(join(PLACE, 'replies.jsonl'), `${JSON.stringify({ tool: body.tool_name, status: res.statusCode, text, ms: Date.now() - began })}\n`)
    })
  })
  req.on('error', () => {})
  req.end(data)
  return () => done || req.destroy()
}
let menu = null
// A dialog drawn as Claude Code draws its own, until one is picked with the arrows and Enter.
const picked = (m) => new Promise((r) => {
  menu = { ...m, at: 0, done: r }
  draw()
})
/** As Claude Code writes it at the very end of a turn; a step with `noEnd` leaves it out. */
const turnEnd = () => put({ type: 'system', subtype: 'turn_duration', durationMs: 1, isMeta: false })
async function play(steps) {
  status('busy')
  for (const s of steps) {
    await pause(s.after ?? 40)
    // The real order of a turn's end: its Stop hook, its word that it's idle, and only then (here `late` ms later) its last words in the file.
    if (s.late) {
      hook({ hook_event_name: 'Stop', last_assistant_message: s.says })
      await pause(50)
      status('idle')
      await pause(s.late)
    }
    // A compaction in the middle of a turn starts the session again, while its registry goes on saying busy.
    if (s.compacts) hook({ hook_event_name: 'SessionStart', source: 'compact' })
    const file = s.helper ? join(id, 'subagents', `agent-${s.helper}.jsonl`) : undefined
    if (s.raw) put(s.raw, file)
    const hangUp = s.ask ? hook({ hook_event_name: 'PermissionRequest', tool_name: s.ask.tool, tool_input: s.ask.input ?? {} }) : null
    if (s.menu && !s.atStart) {
      said(`Chosen: ${await picked(s.menu)}`)
      hangUp?.() // answered in the terminal
    }
    if (s.says) said(s.says, file)
    if (s.tool) {
      const tool = `toolu_${randomUUID()}`
      put({ type: 'assistant', message: { id: `msg_${randomUUID()}`, role: 'assistant', model: 'stand-in', content: [{ type: 'tool_use', id: tool, name: s.tool, input: s.input ?? {} }] } }, file)
      put({ type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: tool, content: s.output ?? 'ok', is_error: s.fails === true }] }, toolUseResult: s.output ?? 'ok' }, file)
    }
    if (s.write) writeFileSync(s.write.to, s.write.text)
    if (s.exit) process.exit(0)
  }
  if (!steps.at(-1)?.noEnd) turnEnd()
  status('idle')
}
const rule = '─'.repeat(60)
let typed = ''
const draw = () => process.stdout.write(menu
  ? `\x1b[2J\x1b[H${[rule, `  ${menu.title}`, '', ...(menu.body ?? []).flatMap((l) => [`  ${l}`, '']), ...menu.options.map((o, i) => `  ${i === menu.at ? '❯' : ' '} ${o}`), '', '  enter to confirm · esc to cancel'].join('\r\n')}`
  :`\x1b[2J\x1b[H\x1b]0;Mine\x07\r\n${rule}\r\n❯ ${typed.slice(0, 50)}\r\n${rule}\r\n`)
if (process.stdin.isTTY) process.stdin.setRawMode(true)
process.stdin.setEncoding('utf8')
process.stdin.on('data', (d) => {
  if (menu) {
    for (const [key] of d.matchAll(/\x1b\[[AB]|\r/g)) {
      if (!menu) break
      if (key !== '\r') menu.at = (menu.at + (key.endsWith('A') ? menu.options.length - 1 : 1)) % menu.options.length
      else {
        const { done, options, at } = menu
        menu = null
        done(options[at])
      }
    }
    return draw()
  }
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
const scenario = join(PLACE, 'scenario.json')
const steps = existsSync(scenario) ? JSON.parse(readFileSync(scenario, 'utf8')) : [{ says: 'Done.' }]
// One that comes before the first prompt is looked at: nothing is in the transcript yet.
const early = split >= 0 && steps[0]?.atStart ? await picked(steps[0].menu) : null
if (split >= 0) {
  put({ type: 'user', promptSource: 'typed', message: { role: 'user', content: words.slice(split + 1).join(' ') } })
  if (early) said(`Chosen: ${early}`)
  await play(steps)
} else status('idle')
