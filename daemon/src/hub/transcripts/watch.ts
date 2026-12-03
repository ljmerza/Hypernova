// Watching a running command's output file: <tasksDir>/<any folder>/<sessionId>/tasks/b<letters and digits>.output

import { closeSync, lstatSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { StringDecoder } from 'node:string_decoder'
import { MB, openRegular, bytesAt } from './files.ts'

export const WATCH_EVERY_MS = 300
export const WATCH_MAX_LOOKS = 6000
export const EMIT_EVERY_MS = 250
export const BORN_BEFORE_MS = 3000
const LOOK_MAX = 1 * MB

const OUTPUT_NAME = /^b[a-z0-9]+\.output$/

export type WatchPorts = {
  tasksDir(): string
  running(): boolean                  // the event is still running
  setOutput(text: string): void       // the event's output becomes text, and it's emitted
  keepEnd(s: string): string
}

// Files taken by a watch, so that no two watches follow one file.
export type Taken = Set<string>

// Candidate output files for a session, oldest born first, not yet taken, born no earlier than `since`.
function possibleFiles(tasksDir: string, sessionId: string, since: number, taken: Taken): string[] {
  const found: { path: string; birth: number }[] = []
  let folders: string[]
  try {
    folders = readdirSync(tasksDir)
  } catch {
    return []
  }
  for (const folder of folders) {
    const dir = join(tasksDir, folder, sessionId, 'tasks')
    let names: string[]
    try {
      names = readdirSync(dir)
    } catch {
      continue
    }
    for (const name of names) {
      if (!OUTPUT_NAME.test(name)) continue
      const path = join(dir, name)
      if (taken.has(path)) continue
      try {
        const s = lstatSync(path)
        if (!s.isFile()) continue // links and anything else are never taken
        const birth = s.birthtimeMs || s.ctimeMs
        if (birth < since) continue
        found.push({ path, birth })
      } catch {
        continue
      }
    }
  }
  return found.sort((a, b) => a.birth - b.birth).map((f) => f.path)
}

export function watchOutput(sessionId: string, ports: WatchPorts, taken: Taken, onStop: () => void): void {
  const startedAt = Date.now()
  let looks = 0
  let path: string | null = null
  let fd: number | null = null
  let pos = 0
  let text = ''
  let shown = ''
  let lastEmit = -Infinity
  const decoder = new StringDecoder('utf8')
  let stopped = false

  const stop = (): void => {
    if (stopped) return
    stopped = true
    clearInterval(timer)
    if (fd !== null) {
      try {
        closeSync(fd)
      } catch {
        // already gone
      }
      fd = null
    }
    if (path !== null) taken.delete(path)
    path = null
    onStop()
  }

  const look = (): void => {
    looks++
    try {
      if (!ports.running() || looks > WATCH_MAX_LOOKS) return stop()
      if (fd === null) {
        for (const p of possibleFiles(ports.tasksDir(), sessionId, startedAt - BORN_BEFORE_MS, taken)) {
          let file: ReturnType<typeof openRegular> = null
          try {
            file = openRegular(p, true)
          } catch {
            file = null
          }
          if (!file) continue
          taken.add(p)
          path = p
          fd = file.fd
          pos = 0
          break
        }
      }
      if (fd !== null) {
        const chunk = bytesAt(fd, pos, LOOK_MAX)
        if (chunk.length) {
          pos += chunk.length
          text = ports.keepEnd(text + decoder.write(chunk))
        }
        const now = Date.now()
        if (text !== shown && now - lastEmit >= EMIT_EVERY_MS && ports.running()) {
          lastEmit = now
          shown = text
          ports.setOutput(text)
        }
      }
    } catch {
      // errors are swallowed
    }
  }

  const timer = setInterval(look, WATCH_EVERY_MS)
  timer.unref?.()
}
