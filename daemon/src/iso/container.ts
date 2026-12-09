// An isolated session's container (docs/SECURITY-MODEL.md, "Isolated sessions"): the fixed `docker run` and
// `docker exec` argument lists, the overlay volumes, the wait for the entry's ready mark and the check of what
// Docker really mounted. Every object carries our labels and a name with this server's tag.
import { execFile } from 'node:child_process'
import { labelArgs } from './paths.ts'
import type { HomeMount, Overlay } from './home.ts'

export type Network = 'internet' | 'lan'
export type Folder = { path: string; writable: boolean }

export type RunSpec = {
  name: string
  image: string
  run: string
  session: string
  home: string
  cwd: string
  uid: number
  gid: number
  network: Network
  hostAddrs: string[]
  /** The ports this server listens on, closed to the session on every one of its addresses. */
  ownPorts: number[]
  homePublic: string[]
  claudeBin: string
  codexBin: string | null
  homeMounts: HomeMount[]
  volumes: { name: string; dst: string }[]
  /** The project folder first, then the extra folders; real paths, already checked. */
  folders: Folder[]
  /** Each writable folder's .git/config, hooks and info that exist as real files or folders. */
  gitGuards: string[]
}

/** Docker's --mount value; a comma or a control character in a path would split it, so it's refused. */
export function mountArg(kind: 'bind' | 'volume', src: string, dst: string, readonly: boolean): string {
  for (const p of [src, dst]) if (/[,\u0000-\u001f\u007f]/.test(p)) throw new Error('a mount path has a comma or a control character')
  return `type=${kind},src=${src},dst=${dst}${readonly ? ',readonly' : ''}`
}

export const CAPS = ['NET_ADMIN', 'NET_RAW', 'CHOWN', 'DAC_OVERRIDE', 'FOWNER', 'SETUID', 'SETGID', 'SETPCAP']
export const CLAUDE_IN = '/opt/claude/claude'
export const CODEX_IN = '/opt/codex/codex'

/** `docker run -d …` for [s]: every hardening flag, always the same order. */
export function runArgs(s: RunSpec): string[] {
  const a = ['run', '-d', '--name', s.name, '--hostname', 'iso', '--init', '--runtime', 'runc', '--network', 'bridge']
  a.push('--cap-drop', 'ALL')
  for (const c of CAPS) a.push('--cap-add', c)
  a.push('--security-opt', 'no-new-privileges', '--security-opt', 'apparmor=docker-default')
  a.push('--read-only',
    '--tmpfs', '/tmp:rw,nosuid,nodev,size=2g,mode=1777',
    '--tmpfs', '/var/tmp:rw,nosuid,nodev,size=256m,mode=1777',
    '--tmpfs', `${s.home}:rw,nosuid,nodev,size=512m,mode=0755`)
  a.push('--memory', '8g', '--memory-swap', '8g', '--pids-limit', '1024', '--cpus', '4',
    '--ulimit', 'core=0', '--ulimit', 'nofile=1024:1024', '--log-driver', 'none')
  a.push('--sysctl', 'net.ipv4.ip_unprivileged_port_start=1024', '--sysctl', 'net.ipv6.conf.all.disable_ipv6=1')
  a.push('--dns', '1.1.1.1', '--dns', '9.9.9.9', '--dns-search', '.')
  a.push(...labelArgs('session', s.run, s.session))
  a.push('--entrypoint', '/iso-image/entry.sh')
  const env: Record<string, string> = {
    ISO_HOME: s.home, ISO_CWD: s.cwd, ISO_UID: `${s.uid}`, ISO_GID: `${s.gid}`, ISO_NETWORK: s.network,
    ISO_HOST_ADDRS: s.hostAddrs.join(','), ISO_OWN_PORTS: s.ownPorts.join(','), ISO_HOME_PUBLIC: s.homePublic.join(','),
    // Every folder the session gets, trusted in its ~/.claude.json (setup.py), so --add-dir asks nothing.
    ISO_FOLDERS: JSON.stringify(s.folders.map((f) => f.path)),
  }
  for (const [k, v] of Object.entries(env)) a.push('-e', `${k}=${v}`)
  a.push('--mount', mountArg('bind', s.claudeBin, CLAUDE_IN, true))
  if (s.codexBin) a.push('--mount', mountArg('bind', s.codexBin, CODEX_IN, true))
  for (const m of s.homeMounts) a.push('--mount', mountArg(m.kind, m.src, m.dst, m.readonly))
  for (const v of s.volumes) a.push('--mount', mountArg('volume', v.name, v.dst, false))
  for (const f of s.folders) a.push('--mount', mountArg('bind', f.path, f.path, !f.writable))
  for (const g of s.gitGuards) a.push('--mount', mountArg('bind', g, g, true))
  a.push('-w', s.cwd, s.image)
  return a
}

/** What Docker should report mounted, by destination. */
export function expectedMounts(s: RunSpec): Map<string, { type: string; source: string; rw: boolean }> {
  const m = new Map<string, { type: string; source: string; rw: boolean }>()
  m.set(CLAUDE_IN, { type: 'bind', source: s.claudeBin, rw: false })
  if (s.codexBin) m.set(CODEX_IN, { type: 'bind', source: s.codexBin, rw: false })
  for (const h of s.homeMounts) m.set(h.dst, { type: h.kind, source: h.src, rw: !h.readonly })
  for (const v of s.volumes) m.set(v.dst, { type: 'volume', source: v.name, rw: true })
  for (const f of s.folders) m.set(f.path, { type: 'bind', source: f.path, rw: f.writable })
  for (const g of s.gitGuards) m.set(g, { type: 'bind', source: g, rw: false })
  return m
}

type InspectMount = { Type?: string; Source?: string; Destination?: string; Name?: string; RW?: boolean }

/** The differences between what Docker mounted and what was asked, and the hardening Docker reports; empty when all is as asked. */
export function mountProblems(s: RunSpec, inspected: { Mounts?: InspectMount[]; HostConfig?: Record<string, unknown> }): string[] {
  const want = expectedMounts(s)
  const out: string[] = []
  const seen = new Set<string>()
  for (const m of inspected.Mounts ?? []) {
    const dst = m.Destination ?? ''
    const w = want.get(dst)
    seen.add(dst)
    if (!w) {
      out.push(`unexpected mount at ${dst}`)
      continue
    }
    const source = w.type === 'volume' ? m.Name : m.Source
    if (m.Type !== w.type || source !== w.source || m.RW !== w.rw) out.push(`mount at ${dst} isn't as asked`)
  }
  for (const dst of want.keys()) if (!seen.has(dst)) out.push(`missing mount at ${dst}`)
  const hc = inspected.HostConfig ?? {}
  if (hc.Privileged !== false) out.push('privileged')
  if (hc.ReadonlyRootfs !== true) out.push('root file system writable')
  if (hc.Runtime !== 'runc') out.push('not runc')
  const opts = Array.isArray(hc.SecurityOpt) ? (hc.SecurityOpt as string[]) : []
  if (!opts.some((o) => o.startsWith('no-new-privileges'))) out.push('no-new-privileges missing')
  const add = Array.isArray(hc.CapAdd) ? (hc.CapAdd as string[]).map((c) => c.replace(/^CAP_/, '')).sort() : []
  if (JSON.stringify(add) !== JSON.stringify([...CAPS].sort())) out.push('capabilities aren’t as asked')
  if (Array.isArray(hc.DeviceRequests) && hc.DeviceRequests.length > 0) out.push('a device request (GPU) is set')
  return out
}

/** `docker exec` for Claude Code in the session's container, as the session's user. Variables are passed by name only. */
export function execArgs(o: { name: string; uid: number; gid: number; cwd: string; home: string; envNames: string[]; program: string; args: string[] }): string[] {
  const a = ['exec', '-i', '-t', '-u', `${o.uid}:${o.gid}`, '--detach-keys', 'ctrl-@', '-w', o.cwd,
    '-e', `HOME=${o.home}`, '-e', 'PATH=/opt/claude:/opt/codex:/usr/local/bin:/usr/bin:/bin', '-e', 'DISABLE_AUTOUPDATER=1',
    '-e', 'LANG=C.UTF-8', '-e', 'USER=iso', '-e', 'SHELL=/bin/bash']
  for (const n of o.envNames) a.push('-e', n)
  a.push(o.name, o.program, ...o.args)
  return a
}

/** What a terminal typed, less NUL: the detach key `execArgs` sets, so nothing typed can detach Claude Code. */
export function withoutDetach(d: Buffer): Buffer {
  return d.includes(0) ? Buffer.from(d.filter((b) => b !== 0)) : d
}

/** `docker volume create` for one overlay of ~/.claude. */
export function overlayVolumeArgs(name: string, run: string, session: string, o: Overlay): string[] {
  for (const p of [o.lower, o.upper, o.work]) if (/[,:\u0000-\u001f]/.test(p)) throw new Error('an overlay path has a comma, a colon or a control character')
  return ['volume', 'create', ...labelArgs('volume', run, session), '--driver', 'local', '--opt', 'type=overlay', '--opt', 'device=overlay',
    '--opt', `o=lowerdir=${o.lower},upperdir=${o.upper},workdir=${o.work}`, name]
}

export type DockerResult = { code: number; stdout: string; stderr: string }
export type DockerRun = (args: string[], o?: { timeoutMs?: number; env?: NodeJS.ProcessEnv }) => Promise<DockerResult>

/** Runs the docker command; never through a shell. */
export const docker: DockerRun = (args, o = {}) =>
  new Promise((resolve) => {
    execFile('docker', args, { timeout: o.timeoutMs ?? 60_000, maxBuffer: 16 * 1024 * 1024, env: o.env ?? process.env }, (err, stdout, stderr) => {
      const code = err ? (typeof (err as { code?: unknown }).code === 'number' ? ((err as { code: number }).code) : 1) : 0
      resolve({ code, stdout: String(stdout), stderr: String(stderr) })
    })
  })

/** Waits for the entry's mark: 'ok', or why it failed, or null if the container stopped or [ms] passed. */
export async function waitReady(run: DockerRun, name: string, uid: number, ms = 30_000): Promise<{ ok: true } | { ok: false; why: string }> {
  const until = Date.now() + ms
  while (Date.now() < until) {
    const r = await run(['exec', '-u', `${uid}`, name, 'cat', '/tmp/.iso-ready'], { timeoutMs: 5000 })
    const said = r.stdout.trim()
    if (r.code === 0 && said === 'ok') return { ok: true }
    if (r.code === 0 && said.startsWith('fail')) return { ok: false, why: said }
    const st = await run(['inspect', '-f', '{{.State.Running}}', name], { timeoutMs: 5000 })
    if (st.code !== 0 || st.stdout.trim() === 'false') return { ok: false, why: 'the container stopped' }
    await new Promise((r2) => setTimeout(r2, 100))
  }
  return { ok: false, why: 'timed out' }
}
