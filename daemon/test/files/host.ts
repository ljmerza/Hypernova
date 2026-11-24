// A stand-in host: every folder from mkdtemp under the temporary folder, nothing from the real home.
import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import type { FilesHost, SessionRef } from '../../src/files/contract.ts'

export type StandIn = {
  host: FilesHost
  root: string
  home: string
  projects: string
  logs: unknown[][]
  broadcasts: object[]
  sessions: SessionRef[]
  setNow(ms: number): void
  advance(ms: number): void
  setProjects(p: string): void
  setOutside(on: boolean): void
  cleanup(): void
}

export type StandInOptions = {
  onMac?: boolean
  outside?: boolean
  projects?: string | null // relative to home; null for none; default 'Projects'
  attachmentLimit?: number
  makeHome?: (root: string) => string // custom home (e.g. a link)
  agentDir?: (root: string, home: string) => string // custom agent folder (default <root>/agent)
}

const TYPES: Record<string, string> = {
  '.txt': 'text/plain',
  '.md': 'text/markdown',
  '.json': 'application/json',
  '.png': 'image/png',
  '.html': 'text/html',
  '.ts': 'text/typescript',
}

export function tmpRoot(): string {
  // The real path, so that tests can compare real paths.
  return fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'files-test-')))
}

export function makeHost(options: StandInOptions = {}): StandIn {
  const root = tmpRoot()
  const home = options.makeHome ? options.makeHome(root) : path.join(root, 'home')
  fs.mkdirSync(home, { recursive: true })
  const stateDir = path.join(root, 'state')
  const agentDir = options.agentDir ? options.agentDir(root, home) : path.join(root, 'agent')
  const attachmentsDir = path.join(stateDir, 'attachments')
  fs.mkdirSync(attachmentsDir, { recursive: true })
  fs.mkdirSync(agentDir, { recursive: true })
  const projectsRel = options.projects === undefined ? 'Projects' : options.projects
  let projectsFolder = projectsRel === null ? '' : path.join(home, projectsRel)
  if (projectsFolder) fs.mkdirSync(projectsFolder, { recursive: true })
  let outside = options.outside ?? false
  let clock = 1_700_000_000_000
  const logs: unknown[][] = []
  const broadcasts: object[] = []
  const sessions: SessionRef[] = []

  const host: FilesHost = {
    home,
    stateDir,
    agentDir,
    machine: options.onMac ? 'Mac' : 'server',
    onMac: options.onMac ?? false,
    now: () => clock,
    projectsFolder: () => projectsFolder,
    setProjectsFolder: p => {
      projectsFolder = p
    },
    browseOutside: () => outside,
    saveOutsideSetting: on => {
      outside = on
    },
    sessions: () => sessions,
    sessionView: s => ({ ref: s.ref, workFolder: s.workFolder }),
    broadcast: m => {
      broadcasts.push(m)
    },
    log: (...parts) => {
      logs.push(parts)
    },
    attachmentsDir,
    attachmentLimit: options.attachmentLimit ?? 10 * 1024 * 1024,
    attachmentFile: p => {
      try {
        const real = fs.realpathSync(path.resolve(p))
        const dir = fs.realpathSync(attachmentsDir)
        if (!real.startsWith(dir + path.sep)) return null
        return fs.lstatSync(real).isFile() ? real : null
      } catch {
        return null
      }
    },
    typeByName: p => TYPES[path.extname(p).toLowerCase()] ?? null,
    needsContent: p => path.extname(p) === '',
    typeByContent: bytes => (bytes.includes(0) ? 'application/octet-stream' : 'text/plain'),
  }

  return {
    host,
    root,
    home,
    get projects() {
      return projectsFolder
    },
    logs,
    broadcasts,
    sessions,
    setNow: ms => {
      clock = ms
    },
    advance: ms => {
      clock += ms
    },
    setProjects: p => {
      projectsFolder = p
    },
    setOutside: on => {
      outside = on
    },
    cleanup: () => {
      // Make anything made unreadable readable again, then remove.
      try {
        fixModes(root)
      } catch {
        // best effort
      }
      fs.rmSync(root, { recursive: true, force: true })
    },
  }
}

function fixModes(dir: string): void {
  try {
    fs.chmodSync(dir, 0o700)
  } catch {
    return
  }
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    if (e.isDirectory()) fixModes(path.join(dir, e.name))
  }
}

/** Writes a file, making its folders. */
export function put(file: string, content: string | Buffer = 'x'): string {
  fs.mkdirSync(path.dirname(file), { recursive: true })
  fs.writeFileSync(file, content)
  return file
}

export function link(target: string, at: string): string {
  fs.mkdirSync(path.dirname(at), { recursive: true })
  fs.symlinkSync(target, at)
  return at
}

export const isRoot = typeof process.getuid === 'function' && process.getuid() === 0
