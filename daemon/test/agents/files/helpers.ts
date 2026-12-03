// A stand-in reader and host, and throwaway folders, for the tests.
import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import type { Post, TranscriptSlice, ViewHost } from '../../../src/agents/files/contract.ts'

/** A fresh folder under the temporary folder; removed by the returned function. */
export function tmp(): { dir: string; done: () => void } {
  const dir = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'agents-piece-')))
  return {
    dir,
    done: () => {
      // Make anything a test locked readable again so it can be removed.
      try { chmodTree(dir) } catch { /* ignore */ }
      fs.rmSync(dir, { recursive: true, force: true })
    },
  }
}

function chmodTree(p: string): void {
  const st = fs.lstatSync(p)
  if (st.isSymbolicLink()) return
  fs.chmodSync(p, st.isDirectory() ? 0o700 : 0o600)
  if (st.isDirectory()) for (const e of fs.readdirSync(p)) chmodTree(path.join(p, e))
}

/** Writes a file, making its folders. */
export function put(file: string, content: string | Buffer = ''): string {
  fs.mkdirSync(path.dirname(file), { recursive: true })
  fs.writeFileSync(file, content)
  return file
}

export const A1 = 'a0123456789abcdef'
export const A2 = 'a1111111111111111'
export const RUN = 'wf_0a1b2c3d-4e5'

function isObj(v: unknown): v is Record<string, any> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

/**
 * The stand-in reader, simple and predictable:
 * - `user` with string content: appends {id: uuid, kind: 'user', ts, text}
 * - `user` with `tool_result` blocks: sets that tool event's status to `done` in place
 * - `assistant` `text` block: appends `t:<message.id>`, or adds to its text in place (and marks it changed)
 * - `assistant` `thinking` block: the same with `th:<message.id>`
 * - `assistant` `tool_use` block: appends {id: block.id, kind: 'tool', status: 'running'}
 * - `link`: pushes the line onto `links`
 * - `touch`: changes the events named in `ids` in place (and marks them changed)
 * - `boom`: throws
 */
export function openReader(): TranscriptSlice {
  return { events: [], byId: new Map(), changed: new Set(), links: [] }
}

export function readLine(r: TranscriptSlice, line: unknown): void {
  if (!isObj(line)) return
  const ts = typeof line.timestamp === 'string' ? Date.parse(line.timestamp) || 0 : 0
  const add = (ev: Post) => { r.events.push(ev); r.byId.set(ev.id, ev) }
  const msg = isObj(line.message) ? line.message : {}
  const mid = typeof msg.id === 'string' ? msg.id : line.uuid
  if (line.type === 'user') {
    if (typeof msg.content === 'string') add({ id: String(line.uuid), kind: 'user', ts, text: msg.content })
    else if (Array.isArray(msg.content)) {
      for (const b of msg.content) {
        if (isObj(b) && b.type === 'tool_result') {
          const ev = r.byId.get(b.tool_use_id)
          if (ev) ev.status = 'done' // in place, not marked changed: the content rule stamps it
        }
      }
    }
  } else if (line.type === 'assistant' && Array.isArray(msg.content)) {
    for (const b of msg.content) {
      if (!isObj(b)) continue
      if (b.type === 'text' || b.type === 'thinking') {
        const id = `${b.type === 'text' ? 't' : 'th'}:${mid}`
        const piece = b.type === 'text' ? b.text : b.thinking
        const ev = r.byId.get(id)
        if (ev) { ev.text = String(ev.text) + piece; r.changed.add(id) }
        else add({ id, kind: b.type === 'text' ? 'assistant' : 'thinking', ts, text: piece })
      } else if (b.type === 'tool_use') {
        add({ id: b.id, kind: 'tool', ts, name: b.name, status: 'running' })
      }
    }
  } else if (line.type === 'link') {
    r.links.push(line)
  } else if (line.type === 'touch' && Array.isArray(line.ids)) {
    for (const id of line.ids) {
      const ev = r.byId.get(id)
      if (ev) { ev.touched = true; r.changed.add(id) }
      else r.changed.add(id) // an id not in byId: must never be stamped
    }
  } else if (line.type === 'boom') {
    throw new Error('reader exploded')
  }
}

// Lines in Claude Code's shape.
export const L = {
  task: (uuid: string, text: string) => ({ type: 'user', uuid, timestamp: '2026-11-03T21:12:40.000Z', message: { role: 'user', content: text } }),
  text: (uuid: string, mid: string, text: string) => ({ type: 'assistant', uuid, message: { id: mid, role: 'assistant', content: [{ type: 'text', text }] } }),
  thinking: (uuid: string, mid: string, thinking: string) => ({ type: 'assistant', uuid, message: { id: mid, role: 'assistant', content: [{ type: 'thinking', thinking }] } }),
  toolUse: (uuid: string, mid: string, id: string) => ({ type: 'assistant', uuid, message: { id: mid, role: 'assistant', content: [{ type: 'tool_use', id, name: 'Read', input: { file_path: '/p/x.ts' } }] } }),
  toolResult: (uuid: string, id: string) => ({ type: 'user', uuid, message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: id, content: [{ type: 'text', text: 'ok' }] }] } }),
  link: () => ({ type: 'link', to: 'elsewhere' }),
  touch: (...ids: string[]) => ({ type: 'touch', ids }),
}

export function jsonl(...lines: unknown[]): string {
  return lines.map((l) => (typeof l === 'string' ? l : JSON.stringify(l)) + '\n').join('')
}

export type Roster = Map<string, { workflowId: string | null; status: string; startedAt: number }>

export type TestHost = ViewHost & {
  sessions: Map<string, string>
  board: Roster
  logs: unknown[][]
  lines: number
  readers: number
  clock: number
  calls: string[]
}

/** The stand-in host: sessions and a board the test controls, and a clock it can move. */
export function makeHost(): TestHost {
  const h: TestHost = {
    sessions: new Map(),
    board: new Map(),
    logs: [],
    lines: 0,
    readers: 0,
    clock: 1_800_000_000_000,
    calls: [],
    transcriptPath(sessionId) {
      h.calls.push('transcriptPath')
      return h.sessions.get(sessionId) ?? null
    },
    agentOnBoard(sessionId, agentId) {
      h.calls.push('agentOnBoard')
      return h.board.get(`${sessionId}/${agentId}`) ?? null
    },
    openReader() {
      h.readers++
      return openReader()
    },
    readLine(r, line) {
      h.lines++
      readLine(r, line)
    },
    log(...parts) {
      h.logs.push(parts)
    },
    now() {
      return h.clock
    },
  }
  return h
}

/** A session whose transcript lives in a throwaway project folder. */
export function session(root: string, host: TestHost, id = 'S1'): { sub: string; transcript: string } {
  const transcript = put(path.join(root, 'proj', `${id}.jsonl`), '')
  const sub = path.join(root, 'proj', id, 'subagents')
  fs.mkdirSync(sub, { recursive: true })
  host.sessions.set(id, transcript)
  return { sub, transcript }
}
