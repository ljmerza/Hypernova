import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import type { CheckRow, Machine, Tick } from './contract.ts'

const SYMBOLS: Record<Tick, string> = { ok: '✓', warn: '!', fail: '✗', info: '·', doing: '→' }
const COLOURS: Record<Tick, string> = { ok: '\x1b[32m', warn: '\x1b[33m', fail: '\x1b[31m', info: '\x1b[2m', doing: '\x1b[36m' }
const ANSI_PLAIN = '\x1b[0m'

export function printRow(m: Pick<Machine, 'terminal' | 'tools'>, mark: Tick, text: string, fix?: string): void {
  const sym = m.terminal ? `${COLOURS[mark]}${SYMBOLS[mark]}${ANSI_PLAIN}` : SYMBOLS[mark]
  m.tools.print(`  ${sym} ${text}`)
  if (fix !== undefined) {
    for (const line of fix.split('\n')) {
      m.tools.print(m.terminal ? `      \x1b[2m${line}${ANSI_PLAIN}` : `      ${line}`)
    }
  }
}

export function printCheckRow(m: Pick<Machine, 'terminal' | 'tools'>, row: CheckRow): void {
  printRow(m, row.mark, row.text, row.fix)
}

export function boldText(m: Pick<Machine, 'terminal'>, s: string): string {
  return m.terminal ? `\x1b[1m${s}${ANSI_PLAIN}` : s
}

export function tildePath(m: Pick<Machine, 'home'>, p: string): string {
  const home = m.home.replace(/\/+$/, '')
  if (!home) return p
  if (p === home) return '~'
  if (p.startsWith(home + '/')) return '~/' + p.slice(home.length + 1)
  return p
}

export function machineDisplayName(): string {
  try {
    const text = fs.readFileSync('/etc/hostname', 'utf8')
    const line = text.split('\n').map((l) => l.trim()).find((l) => l.length > 0)
    if (line) return line
  } catch { /* fall through */ }
  try {
    const h = os.hostname()
    if (h) return h
  } catch { /* fall through */ }
  return 'this server'
}

/** Close up the doubled spaces left by a missing part of a sentence. */
export function closeSpaces(s: string): string {
  return s.replace(/ {2,}/g, ' ')
}

/** The last `n` non-empty lines of a program's output, trimmed. */
export function lastLines(text: string, n: number): string[] {
  return text.split('\n').map((l) => l.trim()).filter((l) => l.length > 0).slice(-n)
}

export function basename(p: string): string {
  return path.basename(p)
}
