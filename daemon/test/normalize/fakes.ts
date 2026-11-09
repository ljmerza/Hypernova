// Fake ports for the tests. Everything here is built by the tests themselves.
import type { Attachment, ClassifiedError, LimitNotice, ReaderPorts } from '../../src/normalize/contract.ts'
import { openTranscriptReader } from '../../src/normalize/reader.ts'

export const CONTINUE_LIMIT = 'Please carry on (limit fake).'
export const CONTINUE_LOGIN = 'Please carry on (login fake).'

export type Fake = {
  ports: ReaderPorts
  clock: { now: number }
  errors: unknown[]
  limitLines: { text: string; at: number }[]
  classify: { error: ClassifiedError; limit: (text: string, at: number) => LimitNotice | null }
}

export function fakePorts(): Fake {
  const clock = { now: 1000 }
  const errors: unknown[] = []
  const limitLines: { text: string; at: number }[] = []
  const classify: Fake['classify'] = {
    error: { kind: null, tone: 'error', text: 'Something failed', resetsAt: null },
    limit: () => null,
  }
  const ports: ReaderPorts = {
    now: () => clock.now,
    keepEnd: (s, max = 65536) => (s.length <= max ? s : '…\n' + s.slice(s.length - max)),
    shorten: (s, max) => (s === null || s === undefined ? null : s.length > max ? s.slice(0, max - 1) + '…' : s),
    splitFiles: (text) => {
      const lines = text.split('\n')
      const files: Attachment[] = []
      let i = 0
      for (; i < lines.length; i++) {
        const m = /^@"(\/attach\/[^"]+)"$/.exec(lines[i])
        if (!m) break
        files.push({ path: m[1], name: m[1].slice(m[1].lastIndexOf('/') + 1), mime: null, size: 0 })
      }
      return files.length ? { text: lines.slice(i).join('\n').trim(), files } : { text, files }
    },
    continuationKind: (t) => (t === CONTINUE_LIMIT ? 'limit' : t === CONTINUE_LOGIN ? 'login' : null),
    classifyError: (e) => {
      errors.push(e)
      return classify.error
    },
    classifyLimitLine: (text, at) => {
      limitLines.push({ text, at })
      return classify.limit(text, at)
    },
    cleanWords: (t, max) => String(t ?? '').slice(0, max),
  }
  return { ports, clock, errors, limitLines, classify }
}

export function newReader() {
  const fake = fakePorts()
  return { r: openTranscriptReader(fake.ports), ...fake }
}

export const T0 = Date.parse('2026-01-01T00:00:00.000Z')
export function iso(offsetMs: number): string {
  return new Date(T0 + offsetMs).toISOString()
}

// Plain JSON of a value, for byte-for-byte comparisons.
export function json(v: unknown): unknown {
  return JSON.parse(JSON.stringify(v))
}
