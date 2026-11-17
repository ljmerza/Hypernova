// Stand-in ports for the tests: simple, predictable, and recording what they were asked.
import type { Attachment, ClassifiedError, LimitNotice, ReaderPorts } from '../../../src/normalize/contract.ts'
import { openTranscriptReader } from '../../../src/normalize/reader.ts'

export const KEEP_DEFAULT = 10000

export type TestPorts = ReaderPorts & { clock: { t: number }; errorFacts: any[] }

export function makePorts(): TestPorts {
  const clock = { t: 1_000_000 }
  const errorFacts: any[] = []
  return {
    clock,
    errorFacts,
    now: () => clock.t,
    keepEnd: (s: string, max = KEEP_DEFAULT) => (s.length > max ? s.slice(s.length - max) : s),
    shorten: (s, max) => (s === null || s === undefined ? null : s.length > max ? s.slice(0, max - 1) + '…' : s),
    // The daemon names saved files as `[file: /path]` on their own lines.
    splitFiles: (text: string) => {
      const files: Attachment[] = []
      const kept: string[] = []
      for (const l of text.split('\n')) {
        const m = /^\[file: (.+)\]$/.exec(l.trim())
        if (m) files.push({ path: m[1], name: m[1].slice(m[1].lastIndexOf('/') + 1), mime: null, size: 1 })
        else kept.push(l)
      }
      return { text: files.length ? kept.join('\n').trim() : text, files }
    },
    continuationKind: (text: string) => {
      const m = /^CARRY ON \((limit|manual|login|login_manual)\)$/.exec(text)
      return m ? (m[1] as 'limit') : null
    },
    classifyError: e => {
      errorFacts.push(e)
      const t = String(e.text ?? '')
      let r: ClassifiedError
      if (t.includes('usage limit')) r = { kind: 'limit', tone: 'error', text: 'You hit the limit', resetsAt: 5_000_000 }
      else if (t.includes('logged out')) r = { kind: 'logged_out', tone: 'error', text: 'Signed out', resetsAt: null }
      else if (t.includes('no subscription')) r = { kind: 'no_subscription', tone: 'error', text: 'No plan', resetsAt: null }
      else r = { kind: null, tone: 'warn', text: 'Something went wrong', resetsAt: null }
      return r
    },
    classifyLimitLine: (text: string, _at: number): LimitNotice | null => {
      if (text.startsWith('LIMIT armed')) return { kind: 'armed', autoResumeAt: text.includes('at 7') ? 7_000_000 : null, text: 'Will resume by itself' }
      if (text.startsWith('LIMIT reset')) return { kind: 'reset', text: 'Limit reset' }
      if (text.startsWith('LIMIT off')) return { kind: 'off', why: 'setting', text: 'Auto resume off' }
      if (text.startsWith('LIMIT cancelled')) return { kind: 'cancelled', text: 'Cancelled' }
      return null
    },
    cleanWords: (text: unknown, max: number) => String(text ?? '').trim().slice(0, max),
  }
}

export function makeReader() {
  const ports = makePorts()
  return { r: openTranscriptReader(ports), ports }
}

/** A JSON round trip: what phones compare. */
export const J = (v: unknown) => JSON.stringify(v)

let n = 0
export function ts(sec: number): string {
  return new Date(Date.UTC(2026, 2, 2, 10, 0, sec)).toISOString()
}
export function at(sec: number): number {
  return Date.UTC(2026, 2, 2, 10, 0, sec)
}
export function uid(): string {
  return `u${++n}`
}

export const user = (uuid: string, parent: string | null, sec: number, content: unknown, extra: Record<string, unknown> = {}) => ({
  type: 'user', uuid, parentUuid: parent, timestamp: ts(sec), message: { role: 'user', content }, ...extra,
})
export const assistant = (uuid: string, parent: string | null, sec: number, id: string, content: unknown[], extra: Record<string, unknown> = {}, msgExtra: Record<string, unknown> = {}) => ({
  type: 'assistant', uuid, parentUuid: parent, timestamp: ts(sec), message: { id, model: 'm', role: 'assistant', content, ...msgExtra }, ...extra,
})
export const qop = (operation: string, sec: number, content?: unknown, extra: Record<string, unknown> = {}) => ({
  type: 'queue-operation', operation, timestamp: ts(sec), ...(content === undefined ? {} : { content }), ...extra,
})
