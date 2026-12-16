// Installs and removes our hooks in Claude Code's settings, the status-line tap, and the marked
// block in the person's shell startup file, reversibly.
//
// The settings file is someone else's: only `hooks` entries whose url starts with our prefix and
// `statusLine` are ever touched. Never `permissions`, `env`, `defaultMode`, or anything else.

import * as fs from 'node:fs'
import * as path from 'node:path'
import { timingSafeEqual } from 'node:crypto'
import type { HookSetup, IntegrationHost, IntegrationStatus } from './contract.ts'
import { errorWord, refusal } from './safe-log.ts'

const REQUIRED: Record<string, number> = {
  PermissionRequest: 660,
  PreToolUse: 10,
  PostToolUse: 10,
  PostToolUseFailure: 10,
  UserPromptSubmit: 10,
  Stop: 10,
  Notification: 10,
  SessionStart: 10,
  SessionEnd: 10,
}
const OPTIONAL: Record<string, number> = { StopFailure: 10, SubagentStop: 10, PermissionDenied: 10 }
/** Neither required nor optional: named only while the installed Claude Code knows it (2.1.335 and later). */
const INTERRUPT = 'Interrupt'
const INTERRUPT_TIMEOUT = 10
/** SessionStart is a command hook (Claude Code skips http hooks there): it runs our script, whose answer counts. */
const SESSION_START = 'SessionStart'
const SESSION_START_TIMEOUT = 5
const SESSION_SCRIPT_NAME = 'hypernova-session-start.sh'
const SESSION_SCRIPT_MARK = '/bin/' + SESSION_SCRIPT_NAME
const TOOL_HOOKS = new Set(['PermissionRequest', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'PermissionDenied'])

export const SETTINGS_REFUSAL =
  'Your ~/.claude/settings.json isn’t valid JSON right now, so Hypernova won’t touch it. Fix it (or ask Claude Code to) and try again.'
export function editedBlockMessage(rcName: string): string {
  return `The Hypernova block in ${rcName} was edited, so Hypernova won’t change that file. Remove the lines between “>>> hypernova” and “<<< hypernova” yourself, then try again.`
}

const TAP_START_LINE = '# >>> hypernova (shares usage with the Hypernova app; safe to delete)'
const TAP_START = '# >>> hypernova'
const TAP_END = '# <<< hypernova'

const SHELL_START = '# >>> hypernova shared terminals'
const SHELL_END = '# <<< hypernova shared terminals'
const SHELL_START_WORDS = '# >>> hypernova shared terminals (lets your phone see and type into claude sessions; safe to delete)'

type Json = Record<string, unknown>

function isObj(v: unknown): v is Json {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

function exists(p: string): boolean {
  try {
    fs.statSync(p)
    return true
  } catch {
    return false
  }
}

/** The file a path really names: a symlink resolved; a path that doesn't exist yet is itself. */
function realTarget(p: string): string {
  try {
    return fs.realpathSync(p)
  } catch {
    try {
      const link = fs.readlinkSync(p)
      return path.resolve(path.dirname(p), link)
    } catch {
      return p
    }
  }
}

function permBits(p: string, fallback: number): number {
  try {
    return fs.statSync(p).mode & 0o7777
  } catch {
    return fallback
  }
}

function countOf(text: string, needle: string): number {
  let n = 0
  let i = text.indexOf(needle)
  while (i >= 0) {
    n++
    i = text.indexOf(needle, i + needle.length)
  }
  return n
}

/** A path for a shell line: under home as "$HOME/...", else single-quoted. */
export function shellQuote(p: string, home: string): string {
  if (home !== '' && p.startsWith(home + '/')) {
    const rest = p.slice(home.length).replace(/["\\$`]/g, (c) => '\\' + c)
    return `"$HOME${rest}"`
  }
  return `'${p.replace(/'/g, `'\\''`)}'`
}

/** Takes the status-line tap's block out of a script's text. */
export function withoutTapBlock(text: string): string {
  const at = text.indexOf(TAP_START)
  if (at < 0) return text
  const lineStart = text.lastIndexOf('\n', at - 1) + 1
  const endAt = text.indexOf(TAP_END, at + TAP_START.length)
  let cut: number
  if (endAt < 0) {
    // No end marker: the start marker's line and the one line after it.
    const first = text.indexOf('\n', at)
    const second = first < 0 ? -1 : text.indexOf('\n', first + 1)
    cut = first < 0 ? text.length : second < 0 ? text.length : second + 1
  } else {
    const nl = text.indexOf('\n', endAt)
    cut = nl < 0 ? text.length : nl + 1
  }
  return text.slice(0, lineStart) + text.slice(cut)
}

const INPUT_LINE = /^input=\$\(cat\)[ \t]*$/m

/** A path inside double quotes for a shell line: `" \ $` and backtick escaped. */
function dq(p: string): string {
  return `"${p.replace(/["\\$`]/g, (c) => '\\' + c)}"`
}

/** A bash single-quoted word. */
function sq(s: string): string {
  return `'${s.replace(/'/g, `'\\''`)}'`
}

/**
 * Our SessionStart script. Fixed text but for the URL, which reaches curl through a config file on a
 * pipe (never its arguments), so standard input stays free for the body.
 */
export function sessionStartScript(url: string): string {
  const conf = 'url = "' + url.replace(/[\\"]/g, (c) => '\\' + c).replace(/\n/g, '\\n').replace(/\r/g, '\\r').replace(/\t/g, '\\t') + '"'
  return [
    '#!/bin/bash',
    '# Hypernova: Claude Code runs this at the start of each session. It hands the session\'s details to the',
    '# Hypernova server on this computer and prints the few words it answers for the session\'s context.',
    'exec 2>/dev/null',
    'LC_ALL=C',
    `conf=${sq(conf)}`,
    `start=${sq('{"hookSpecificOutput":{"hookEventName":"SessionStart","additionalContext":"')}`,
    `end=${sq('"}}')}`,
    "out=$(curl -q --silent --globoff --noproxy '*' --connect-timeout 1 --max-time 1 --request POST " +
      "--header 'Content-Type: application/json' --header 'Expect:' --data-binary @- --write-out '%{http_code}' " +
      '--config <(printf \'%s\\n\' "$conf"))',
    '[ $? -eq 0 ] || exit 0',
    'n=${#out}',
    '[ "$n" -ge 3 ] || exit 0',
    'code=${out:$((n - 3))}',
    'body=${out:0:$((n - 3))}',
    'case "$code" in 2[0-9][0-9]) ;; *) exit 0 ;; esac',
    "case \"$body\" in *$'\\n'*|*$'\\r'*) exit 0 ;; esac",
    'case "$body" in "$start"*"$end") printf \'%s\' "$body" ;; esac',
    'exit 0',
    '',
  ].join('\n')
}

type ShellBlock = { start: number; end: number; sep: number; created: boolean }

export function openIntegration(host: IntegrationHost): HookSetup {
  const url = host.loopbackHookPrefix + host.hookSecret
  const statusDir = path.join(host.supportDir, 'statusline')
  const scriptPath = path.join(host.supportDir, 'bin', 'statusline.sh')
  const ownCommand = `bash "${scriptPath.replace(/["\\$`]/g, (c) => '\\' + c)}"`
  const sessionScript = path.join(host.supportDir, 'bin', SESSION_SCRIPT_NAME)
  // Missing script: nothing printed, success. Plain sh.
  const sessionCommand = `[ -f ${dq(sessionScript)} ] && bash ${dq(sessionScript)} || :`

  fs.mkdirSync(statusDir, { recursive: true, mode: 0o700 })

  // ---- logging: fixed words only (see safe-log.ts)

  function logFailure(where: string, e: unknown): void {
    host.log(where, errorWord(e))
  }

  // ---- backups

  function backup(file: string, name: string): void {
    if (!exists(file)) return
    const dir = path.join(host.supportDir, 'backups')
    fs.mkdirSync(dir, { recursive: true, mode: 0o700 })
    let target = path.join(dir, `${name}-${Date.now()}${name === 'settings' ? '.json' : ''}`)
    // Two backups in one millisecond: keep both.
    for (let i = 1; exists(target); i++) target = path.join(dir, `${name}-${Date.now() + i}${name === 'settings' ? '.json' : ''}`)
    fs.copyFileSync(file, target)
    try {
      fs.chmodSync(target, 0o600)
    } catch {
      // the folder is 0700 anyway
    }
  }

  // ---- the settings file

  function readSettingsStrict(): Json {
    let text: string
    try {
      text = fs.readFileSync(host.settingsFile, 'utf8')
    } catch (e) {
      if ((e as { code?: unknown }).code === 'ENOENT') return {}
      throw e
    }
    let parsed: unknown
    try {
      parsed = JSON.parse(text)
    } catch {
      throw refusal(SETTINGS_REFUSAL)
    }
    if (!isObj(parsed)) throw refusal(SETTINGS_REFUSAL)
    return parsed
  }

  function readSettingsTolerant(): Json {
    const v = host.readJsonOr<unknown>(host.settingsFile, {})
    return isObj(v) ? v : {}
  }

  function writeSettings(settings: Json): void {
    const target = realTarget(host.settingsFile)
    const mode = permBits(target, 0o600)
    fs.mkdirSync(path.dirname(target), { recursive: true })
    host.writeJsonAtomic(target, settings, mode)
  }

  /** Backs up and writes the settings, unless they are what was read (then the file is left as it is, formatting and all). */
  function writeSettingsIfChanged(settings: Json, before: string): void {
    if (JSON.stringify(settings) === before) return
    backup(host.settingsFile, 'settings')
    writeSettings(settings)
  }

  /** The hooks object for a change: refuses a hooks or event value of the wrong shape. */
  function hooksForChange(settings: Json): Json | null {
    const hooks = settings.hooks
    if (hooks === undefined) return null
    if (!isObj(hooks)) throw refusal(SETTINGS_REFUSAL)
    for (const value of Object.values(hooks)) if (!Array.isArray(value)) throw refusal(SETTINGS_REFUSAL)
    return hooks
  }

  function isOurs(entry: unknown): boolean {
    if (!isObj(entry)) return false
    if (typeof entry.url === 'string' && entry.url.startsWith(host.loopbackHookPrefix)) return true
    return entry.type === 'command' && typeof entry.command === 'string' &&
      (entry.command.includes(sessionScript) || entry.command.includes(SESSION_SCRIPT_MARK))
  }

  function isOurCommandEntry(entry: unknown): boolean {
    return isOurs(entry) && (entry as Json).type === 'command'
  }

  function writeSessionScript(): void {
    fs.mkdirSync(path.dirname(sessionScript), { recursive: true, mode: 0o755 })
    host.writeTextAtomic(sessionScript, sessionStartScript(url), 0o700)
  }

  /** Our part of SessionStart is exactly the one current entry, once, in a plain group. */
  function sessionStartRight(value: unknown): boolean {
    if (!Array.isArray(value)) return false
    let ours = 0
    let right = false
    for (const g of value) {
      if (!isObj(g) || !Array.isArray(g.hooks)) continue
      for (const h of g.hooks) {
        if (!isOurs(h)) continue
        ours++
        const e = h as Json
        right = !('matcher' in g) && Object.keys(e).length === 3 &&
          e.type === 'command' && e.command === sessionCommand && e.timeout === SESSION_START_TIMEOUT
      }
    }
    return ours === 1 && right
  }

  function eventHasOurs(value: unknown): boolean {
    return Array.isArray(value) && value.some((g) => isObj(g) && Array.isArray(g.hooks) && g.hooks.some(isOurs))
  }

  function groupFor(event: string, timeout: number): Json {
    if (event === SESSION_START) return { hooks: [{ type: 'command', command: sessionCommand, timeout: SESSION_START_TIMEOUT }] }
    const hook = { type: 'http', url, timeout }
    return TOOL_HOOKS.has(event) ? { matcher: '*', hooks: [hook] } : { hooks: [hook] }
  }

  /** Removes our entries from an event's groups; groups we emptied go. Returns whether anything changed. */
  function stripOurs(groups: unknown[]): { groups: unknown[]; changed: boolean } {
    let changed = false
    const out: unknown[] = []
    for (const g of groups) {
      if (isObj(g) && Array.isArray(g.hooks) && g.hooks.some(isOurs)) {
        changed = true
        const left = g.hooks.filter((h) => !isOurs(h))
        if (left.length > 0) out.push({ ...g, hooks: left })
      } else {
        out.push(g)
      }
    }
    return { groups: out, changed }
  }

  // ---- the status line

  function writeOwnScript(): void {
    fs.mkdirSync(path.dirname(scriptPath), { recursive: true, mode: 0o755 })
    host.writeTextAtomic(scriptPath, ownScript(), 0o755)
  }

  function tapBlock(): string {
    const d = host.onMac ? '"$HOME/Library/Application Support/Hypernova/statusline"' : shellQuote(statusDir, host.home)
    const sed = host.onMac ? '/usr/bin/sed' : 'sed'
    const head = host.onMac ? '/usr/bin/head' : 'head'
    const mv = host.onMac ? '/bin/mv' : 'mv'
    // The id: only letters, digits and hyphens, so it can never name a path; else "unknown".
    const line =
      `{ d=${d}; if [ -d "$d" ]; then ` +
      `id=$(printf '%s' "$input" | ${sed} -n 's/.*"session_id"[[:space:]]*:[[:space:]]*"\\([A-Za-z0-9-]\\{1,\\}\\)".*/\\1/p' | ${head} -n 1); ` +
      `case "$id" in ''|*[!A-Za-z0-9-]*) id=unknown;; esac; ` +
      `f="$d/$id.json"; printf '%s' "$input" > "$f.$$" && ${mv} -f "$f.$$" "$f" || :; ` +
      `fi; } 2>/dev/null`
    return `${TAP_START_LINE}\n${line}\n${TAP_END}`
  }

  function ownScript(): string {
    return [
      '#!/bin/bash',
      '# Hypernova: passes Claude Code\'s status (usage limits) to the Hypernova app. Prints nothing itself;',
      '# with --then, runs your own status line after (its command is the base64 that follows).',
      'input=$(cat)',
      tapBlock(),
      'if [ "$1" = "--then" ] && [ -n "$2" ]; then',
      '  cmd=$(printf \'%s\' "$2" | base64 -d 2>/dev/null || printf \'%s\' "$2" | base64 -D 2>/dev/null)',
      '  [ -n "$cmd" ] && printf \'%s\' "$input" | /bin/sh -c "$cmd"',
      'fi',
      '',
    ].join('\n')
  }

  function isOurCommand(cmd: string): boolean {
    return /hypernova\/bin\/statusline\.sh/i.test(cmd) || cmd.includes(scriptPath)
  }

  /** The person's own command inside a wrapped one, or null when it isn't wrapped. */
  function unwrap(cmd: string): string | null {
    if (!isOurCommand(cmd)) return null
    const m = /"?\s{1,20}--then\s{1,20}([A-Za-z0-9+/=]{1,100000})$/.exec(cmd.trim())
    if (!m) return null
    const before = cmd.trim().slice(0, m.index)
    if (!/hypernova\/bin\/statusline\.sh$/i.test(before) && !before.endsWith(scriptPath)) return null
    return Buffer.from(m[1]!, 'base64').toString('utf8')
  }

  /** The script a status line command runs, when it is `[bash|sh] path.sh` and that file exists. */
  function scriptOf(cmd: unknown): string | null {
    if (typeof cmd !== 'string') return null
    const m = /^(?:(?:bash|sh|\/bin\/bash|\/bin\/sh)\s+)?(?:"([^"]*\.sh)"|([^"]*\.sh))$/.exec(cmd.trim())
    if (!m) return null
    let p = (m[1] ?? m[2])!
    if (p.startsWith('~/')) p = path.join(host.home, p.slice(2))
    if (p === '') return null
    try {
      return fs.statSync(p).isFile() ? p : null
    } catch {
      return null
    }
  }

  function writeScriptBack(p: string, text: string): void {
    const target = realTarget(p)
    host.writeTextAtomic(target, text, permBits(target, 0o755))
  }

  function installStatusLine(settings: Json): void {
    const sl = settings.statusLine
    const cmd = isObj(sl) ? sl.command : undefined
    if (typeof cmd === 'string' && isOurCommand(cmd)) {
      writeOwnScript()
      return
    }
    const script = scriptOf(cmd)
    if (script !== null) {
      const original = fs.readFileSync(script, 'utf8')
      const base = withoutTapBlock(original)
      const m = INPUT_LINE.exec(base)
      if (m) {
        const lineEnd = m.index + m[0].length
        const text = base.slice(0, lineEnd) + '\n' + tapBlock() + base.slice(lineEnd)
        if (text !== original) writeScriptBack(script, text)
        return
      }
    }
    writeOwnScript()
    if (typeof cmd !== 'string' || cmd.trim() === '') {
      settings.statusLine = { ...(isObj(sl) ? sl : {}), type: 'command', command: ownCommand }
      return
    }
    const encoded = Buffer.from(cmd, 'utf8').toString('base64')
    settings.statusLine = { ...(sl as Json), command: `${ownCommand} --then ${encoded}` }
  }

  function uninstallStatusLine(settings: Json): void {
    const sl = settings.statusLine
    if (!isObj(sl)) return
    const cmd = sl.command
    const script = scriptOf(cmd)
    if (script !== null) {
      const text = fs.readFileSync(script, 'utf8')
      if (text.includes(TAP_START)) writeScriptBack(script, withoutTapBlock(text))
    }
    if (typeof cmd !== 'string') return
    const theirs = unwrap(cmd)
    if (theirs !== null) settings.statusLine = { ...sl, command: theirs }
    else if (isOurCommand(cmd)) delete settings.statusLine
  }

  function statusLineInstalled(settings: Json): boolean {
    const sl = settings.statusLine
    if (!isObj(sl)) return false
    const cmd = sl.command
    if (typeof cmd === 'string' && isOurCommand(cmd)) return true
    const script = scriptOf(cmd)
    if (script === null) return false
    try {
      return fs.readFileSync(script, 'utf8').includes(TAP_START)
    } catch {
      return false
    }
  }

  // ---- the shell block

  function shellBlockText(sep: number, created: boolean): string {
    const hn = shellQuote(host.hnPath, host.home)
    const bash = host.shellKind === 'bash'
    const fn = (name: string, envName: string, sub: string) => [
      `function ${name} {`,
      `  if [[ -t 0 && -t 1 && -z "$HYPERNOVA_TERM" && -z "$HYPERNOVA_OFF" && -x ${hn} ]]; then`,
      `    ${envName}="${bash ? `$(type -P ${name})` : `\${commands[${name}]}`}" ${hn} ${sub} "$@"`,
      '    local rc=$?',
      '    (( rc != 97 )) && return $rc',
      '  fi',
      `  command ${name} "$@"`,
      '}',
    ]
    const lines = [`${SHELL_START_WORDS} hn:sep=${sep}${created ? ',new' : ''}`]
    if (host.onMac) lines.push(host.macPathLine)
    lines.push(...fn('claude', 'HYPERNOVA_CLAUDE', 'run'))
    if (host.codexOn()) lines.push(...fn('codex', 'HYPERNOVA_CODEX', 'run-codex'))
    lines.push(`function hn { ${hn} "$@"; }`)
    lines.push(SHELL_END)
    return lines.join('\n') + '\n'
  }

  /** Where our block is in the rc text; null when it isn't there; throws when it was edited. */
  function findShellBlock(text: string): ShellBlock | null {
    const starts = countOf(text, SHELL_START)
    const ends = countOf(text, SHELL_END)
    if (starts === 0 && ends === 0) return null
    const startAt = text.indexOf(SHELL_START)
    const endAt = text.indexOf(SHELL_END)
    if (starts !== 1 || ends !== 1 || endAt < startAt) throw refusal(editedBlockMessage(host.rcName))
    const lineEnd = text.indexOf('\n', startAt)
    const startLine = text.slice(startAt, lineEnd < 0 ? text.length : lineEnd)
    const marker = /hn:sep=(\d)(,new)?/.exec(startLine)
    let sep: number
    let created: boolean
    if (marker) {
      sep = Number(marker[1])
      created = marker[2] !== undefined
    } else {
      sep = startAt >= 2 && text.slice(startAt - 2, startAt) === '\n\n' ? 1 : 0
      created = false
    }
    const start = Math.max(0, startAt - sep)
    let end = endAt + SHELL_END.length
    if (text[end] === '\n') end++
    return { start, end, sep, created }
  }

  function readRc(): string | null {
    try {
      return fs.readFileSync(host.rcPath, 'utf8')
    } catch (e) {
      if ((e as { code?: unknown }).code === 'ENOENT') return null
      throw e
    }
  }

  /** Writes the rc file in place through its real path: a dotfiles symlink stays a symlink. */
  function writeRc(text: string): void {
    fs.writeFileSync(realTarget(host.rcPath), text, { mode: 0o644 })
  }

  /** Throws the edited-block refusal when the shell is supported and the rc file's markers were edited. */
  function checkShellBlock(): void {
    if (host.shellKind === null) return
    const text = readRc()
    if (text !== null) findShellBlock(text)
  }

  function installShellBlock(): void {
    if (host.shellKind === null) return
    const old = readRc()
    const text = old ?? ''
    const block = findShellBlock(text)
    const created = block ? block.created : old === null
    const base = block ? text.slice(0, block.start) + text.slice(block.end) : text
    const sep = base === '' ? 0 : base.endsWith('\n') ? 1 : 2
    const next = base + '\n'.repeat(sep) + shellBlockText(sep, created)
    if (old !== null && next === old) return
    if (old !== null) backup(host.rcPath, 'zshrc')
    writeRc(next)
  }

  function removeShellBlock(): void {
    const text = readRc()
    if (text === null) return
    const block = findShellBlock(text)
    if (!block) return
    backup(host.rcPath, 'zshrc')
    const rest = text.slice(0, block.start) + text.slice(block.end)
    if (block.created && rest === '') fs.unlinkSync(realTarget(host.rcPath))
    else writeRc(rest)
  }

  // ---- the parts

  function status(): IntegrationStatus {
    let settings: Json = {}
    try {
      settings = readSettingsTolerant()
    } catch {
      settings = {}
    }
    const hooks = isObj(settings.hooks) ? settings.hooks : {}
    let rcHasBlock = false
    try {
      rcHasBlock = (readRc() ?? '').includes(SHELL_START)
    } catch {
      rcHasBlock = false
    }
    let statusLine = false
    try {
      statusLine = statusLineInstalled(settings)
    } catch {
      statusLine = false
    }
    return {
      hooks: { installed: Object.keys(REQUIRED).every((ev) => eventHasOurs(hooks[ev])) },
      statusLine: { installed: statusLine, supported: true },
      shell: { installed: rcHasBlock, supported: host.shellKind !== null },
    }
  }

  function allRequiredOurs(hooks: Json): boolean {
    return Object.keys(REQUIRED).every((ev) => eventHasOurs(hooks[ev]))
  }

  /** Install's part for Interrupt, by what interruptKnown() says (asked once). */
  function installInterrupt(hooks: Json): void {
    const known = host.interruptKnown()
    if (known === null) return // left exactly as it is
    const current = (hooks[INTERRUPT] as unknown[] | undefined) ?? []
    const { groups, changed } = stripOurs(current)
    if (known) {
      groups.push(groupFor(INTERRUPT, INTERRUPT_TIMEOUT))
      hooks[INTERRUPT] = groups
    } else if (changed) {
      if (groups.length > 0) hooks[INTERRUPT] = groups
      else delete hooks[INTERRUPT]
    }
  }

  function install(): IntegrationStatus {
    const settings = readSettingsStrict()
    const existing = hooksForChange(settings)
    checkShellBlock()
    const before = JSON.stringify(settings)
    const hooks: Json = existing ?? {}
    for (const [event, timeout] of Object.entries({ ...REQUIRED, ...OPTIONAL })) {
      const current = (hooks[event] as unknown[] | undefined) ?? []
      const { groups } = stripOurs(current)
      groups.push(groupFor(event, timeout))
      hooks[event] = groups
    }
    if (!existing) settings.hooks = hooks
    installInterrupt(hooks)
    writeSessionScript()
    installStatusLine(settings)
    writeSettingsIfChanged(settings, before)
    installShellBlock()
    host.log('integration installed')
    return status()
  }

  function uninstall(): IntegrationStatus {
    const settings = readSettingsStrict()
    const hooks = hooksForChange(settings)
    const before = JSON.stringify(settings)
    if (hooks) {
      let changedAny = false
      for (const event of Object.keys(hooks)) {
        const { groups, changed } = stripOurs(hooks[event] as unknown[])
        if (!changed) continue
        changedAny = true
        if (groups.length > 0) hooks[event] = groups
        else delete hooks[event]
      }
      if (changedAny && Object.keys(hooks).length === 0) delete settings.hooks
    }
    uninstallStatusLine(settings)
    writeSettingsIfChanged(settings, before)
    try {
      fs.unlinkSync(sessionScript)
    } catch (e) {
      if ((e as { code?: unknown }).code !== 'ENOENT') logFailure('left the session start script alone:', e)
    }
    try {
      removeShellBlock()
    } catch (e) {
      logFailure('left the rc file alone:', e)
    }
    host.log('integration removed')
    return status()
  }

  function addMissingHooks(): boolean {
    const settings = readSettingsStrict()
    const hooks = settings.hooks
    if (!isObj(hooks)) return false
    if (!allRequiredOurs(hooks)) return false
    const missing = Object.keys(OPTIONAL).filter((ev) => !eventHasOurs(hooks[ev]) && (hooks[ev] === undefined || Array.isArray(hooks[ev])))
    // allRequiredOurs: SessionStart is an array holding one of ours.
    const fixStart = !sessionStartRight(hooks[SESSION_START])
    if (missing.length === 0 && !fixStart) return false
    if (fixStart) writeSessionScript()
    backup(host.settingsFile, 'settings')
    for (const ev of missing) {
      const groups = (hooks[ev] as unknown[] | undefined) ?? []
      groups.push(groupFor(ev, OPTIONAL[ev]!))
      hooks[ev] = groups
    }
    if (fixStart) {
      const { groups } = stripOurs(hooks[SESSION_START] as unknown[])
      groups.push(groupFor(SESSION_START, SESSION_START_TIMEOUT))
      hooks[SESSION_START] = groups
    }
    writeSettings(settings)
    if (missing.length > 0) host.log('hooks: added ' + missing.join(', '))
    if (fixStart) host.log('hooks: brought SessionStart up to date')
    return true
  }

  function healStaleSecret(): boolean {
    const settings = readSettingsStrict()
    const hooks = settings.hooks
    if (!isObj(hooks)) return false
    let changed = false
    for (const groups of Object.values(hooks)) {
      if (!Array.isArray(groups)) continue
      for (const g of groups) {
        if (!isObj(g) || !Array.isArray(g.hooks)) continue
        for (const h of g.hooks) {
          if (isObj(h) && typeof h.url === 'string' && h.url.startsWith(host.loopbackHookPrefix) && h.url !== url) {
            h.url = url
            changed = true
          }
        }
      }
    }
    if (!changed) return false
    backup(host.settingsFile, 'settings')
    writeSettings(settings)
    host.log('hooks: the secret brought up to date')
    return true
  }

  function syncInterrupt(): boolean {
    if (host.devCopy) return false
    try {
      const settings = readSettingsStrict()
      const hooks = settings.hooks
      if (!isObj(hooks) || !allRequiredOurs(hooks)) return false
      const known = host.interruptKnown()
      const current = hooks[INTERRUPT]
      if (known === true && (current === undefined || (Array.isArray(current) && !eventHasOurs(current)))) {
        backup(host.settingsFile, 'settings')
        hooks[INTERRUPT] = [...((current as unknown[] | undefined) ?? []), groupFor(INTERRUPT, INTERRUPT_TIMEOUT)]
        writeSettings(settings)
        host.log('hooks: added Interrupt')
        return true
      }
      if (known === false && Array.isArray(current) && eventHasOurs(current)) {
        backup(host.settingsFile, 'settings')
        const { groups } = stripOurs(current)
        if (groups.length > 0) hooks[INTERRUPT] = groups
        else delete hooks[INTERRUPT]
        if (Object.keys(hooks).length === 0) delete settings.hooks
        writeSettings(settings)
        host.log('hooks: took out Interrupt, which this Claude Code doesn\'t know')
        return true
      }
      return false
    } catch (e) {
      logFailure('left the hooks alone:', e)
      return false
    }
  }

  function atStart(): void {
    if (host.devCopy) return
    try {
      healStaleSecret()
      addMissingHooks()
      syncInterrupt()
      const now = readSettingsTolerant()
      const start = isObj(now.hooks) ? now.hooks[SESSION_START] : undefined
      if (Array.isArray(start) && start.some((g) => isObj(g) && Array.isArray(g.hooks) && g.hooks.some(isOurCommandEntry))) writeSessionScript()
      const sl = now.statusLine
      if (isObj(sl) && typeof sl.command === 'string' && isOurCommand(sl.command)) writeOwnScript()
    } catch (e) {
      logFailure('left the hooks alone:', e)
    }
  }

  function refreshShellBlock(): void {
    if (host.devCopy) return
    try {
      const text = readRc()
      if (text !== null && text.includes(SHELL_START)) installShellBlock()
    } catch (e) {
      logFailure('left the rc file alone:', e)
    }
  }

  function codexTurnedOn(): void {
    if (host.devCopy || host.shellKind === null) return
    try {
      if (host.claudeFound() || status().hooks.installed) return
      const text = readRc()
      if (text === null || !text.includes(SHELL_START)) installShellBlock()
    } catch (e) {
      logFailure('left the rc file alone:', e)
    }
  }

  function secretPathMatches(p: string): boolean {
    if (typeof p !== 'string') return false
    const a = Buffer.from(p, 'utf8')
    const b = Buffer.from('/hooks/' + host.hookSecret, 'utf8')
    if (a.length !== b.length) return false
    return timingSafeEqual(a, b)
  }

  return { status, install, uninstall, addMissingHooks, healStaleSecret, syncInterrupt, atStart, refreshShellBlock, codexTurnedOn, secretPathMatches }
}
