// Claude Code's own charts, read into numbers the apps draw (docs/PROTOCOL.md, "Charts"). Claude Code 2.1.330's built-in
// easel mod gives Claude a tool, `mcp__easel__chart`, whose input names a table and its columns; the numbers are often not in
// the input but in the tool result just before the call, or in an earlier one named by its id. This file finds that table,
// reads it the way the tool's own description says it reads one, and puts a `chart` on the call's tool event: the form,
// the labels along it, each series' values, masked and held to sizes a phone can draw. When anything can't be read, or
// Claude Code didn't draw the chart itself, the event keeps no chart and the apps show the plain tool row. New in Hypernova.
import { hideSecrets, type Ev, type ReadState, type ToolEv } from './normalize.ts'

/** The chart tool's name in a transcript. */
export const CHART_TOOL = 'mcp__easel__chart'

export type ChartForm = 'line' | 'columns' | 'bars' | 'sparks' | 'share'
// A chart as a phone reads it (mapping.tsv's Chart rows). [ratioScale]: drawn on a log scale.
export type ChartSeries = { handle: string; readings: (number | null)[] }
export type ChartMark = { moment: number; caption: string | null }
export type Chart = {
  shape: ChartForm
  heading: string | null
  measure: string | null
  across: string
  captions: string[]
  timestamps: number[] | null
  series: ChartSeries[]
  stacked: boolean
  ratioScale: boolean
  highlights: ChartMark[]
  remainder: number | null
  leftOut: number
}
/** A series while it's worked out, in this file's own words. */
type Series = { name: string; values: (number | null)[] }

/** The sizes a chart is held to on the wire. */
export const CHART_LIMITS = {
  labels: 400,
  numbers: 8000,
  label: 80,
  title: 120,
  unit: 16,
  data: 65536,
  bars: { first: 24, most: 40, series: 3 },
  line: { most: 8 },
  columns: { stacked: 4, side: 3 },
  sparks: { first: 24, most: 40 },
  share: { most: 8 },
  marks: 12,
} as const

const FORMS = new Set<ChartForm>(['line', 'columns', 'bars', 'sparks', 'share'])
const OVER_TIME = new Set<ChartForm>(['line', 'columns', 'sparks'])

type Cell = string | number | null
type Table = { columns: string[]; rows: Cell[][]; seconds?: Set<string> }

// ---- Words from a tool: masked, on one line, cut ----

const CONTROL = new RegExp('[\\u0000-\\u001f\\u007f\\u2028\\u2029]+', 'g')

function clean(s: unknown, max: number): string {
  const one = String(s ?? '').replace(CONTROL, ' ').replace(/\s+/g, ' ').trim()
  const masked = hideSecrets(one)
  return masked.length <= max ? masked : masked.slice(0, max - 1) + '…'
}

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

// ---- Numbers ----

const NUMBER = /^(\$)?\s*([+-]?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?(?:[eE][+-]?\d+)?|[+-]?\.\d+)\s*(%|[A-Za-zµ]+(?:\/[A-Za-z]+)?)?$/
const EMPTY = new Set(['', '-', '—', 'null', 'none', 'n/a', 'na', 'nan'])
const SCALES: Record<string, Record<string, number>> = {
  time: { ns: 1e-9, us: 1e-6, 'µs': 1e-6, ms: 1e-3, s: 1, sec: 1, min: 60, h: 3600 },
  bytes: { B: 1, KB: 1e3, MB: 1e6, GB: 1e9, TB: 1e12, KiB: 1024, MiB: 1024 ** 2, GiB: 1024 ** 3, TiB: 1024 ** 4 },
}

type Num = { value: number; unit: string | null }

function isEmptyCell(c: Cell): boolean {
  return c === null || (typeof c === 'string' && EMPTY.has(c.trim().toLowerCase()))
}

function readNumber(c: Cell): Num | null {
  if (typeof c === 'number') return Number.isFinite(c) ? { value: c, unit: null } : null
  if (typeof c !== 'string') return null
  const m = NUMBER.exec(c.trim())
  if (!m) return null
  const value = Number(m[2]!.replace(/,/g, ''))
  if (!Number.isFinite(value)) return null
  return { value, unit: m[1] ? '$' : (m[3] ?? null) }
}

function familyOf(unit: string): string | null {
  for (const [name, units] of Object.entries(SCALES)) if (unit in units) return name
  return null
}

/** A column's numbers in one unit: null when a cell isn't a number or the units can't be made one. */
function numberColumn(t: Table, col: number): { values: (number | null)[]; unit: string | null } | null {
  const read: (Num | null)[] = []
  let any = false
  for (const row of t.rows) {
    const c = row[col] ?? null
    if (isEmptyCell(c)) {
      read.push(null)
      continue
    }
    const n = readNumber(c)
    if (!n) return null
    any = true
    read.push(n)
  }
  if (!any) return null
  const units = new Set(read.flatMap((n) => (n && n.unit !== null ? [n.unit] : [])))
  if (units.size <= 1) {
    const unit = units.size === 1 ? [...units][0]! : null
    return { values: read.map((n) => (n ? n.value : null)), unit }
  }
  const families = new Set([...units].map(familyOf))
  if (families.size !== 1 || families.has(null)) return null
  const scale = SCALES[[...families][0]!]!
  // In the unit most of the column is written in (the larger unit on a tie).
  const counts = new Map<string, number>()
  for (const n of read) if (n && n.unit !== null) counts.set(n.unit, (counts.get(n.unit) ?? 0) + 1)
  const target = [...counts.entries()].sort((a, b) => b[1] - a[1] || scale[b[0]]! - scale[a[0]]!)[0]![0]
  return { values: read.map((n) => (n ? (n.value * scale[n.unit ?? target]!) / scale[target]! : null)), unit: target }
}

// ---- Times ----

const JAN_TO_DEC = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec']
const ISO = /^(\d{4})-(\d{2})(?:-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d+))?)?\s*(Z|[+-]\d{2}:?\d{2})?)?)?$/
const SEVEN_DAYS = /^(\d{4})-W(\d{2})$/
const DAY_MONTH = /^(\d{1,2}) ([A-Za-z]{3,9}),? (\d{4})$/
const MONTH_DAY = /^([A-Za-z]{3,9}) (\d{1,2}),? (\d{4})$/
const EPOCH_S = [946684800, 4102444800]

function monthOf(word: string): number {
  return JAN_TO_DEC.indexOf(word.slice(0, 3).toLowerCase())
}

/** A time as epoch milliseconds, or null. Times that name no zone are read as UTC: they're shown as written. */
function readTime(c: Cell, numbersToo: boolean): number | null {
  if (typeof c === 'number') {
    if (!numbersToo || !Number.isFinite(c)) return null
    if (c >= EPOCH_S[0]! && c < EPOCH_S[1]!) return c * 1000
    if (c >= EPOCH_S[0]! * 1000 && c < EPOCH_S[1]! * 1000) return c
    return null
  }
  if (typeof c !== 'string') return null
  const s = c.trim()
  if (numbersToo && /^\d{10}(\.\d+)?$|^\d{13}$/.test(s)) return readTime(Number(s), true)
  let m = ISO.exec(s)
  if (m) {
    const [, y, mo, d, h, mi, se, frac, zone] = m
    const ms = frac ? Number(`0.${frac}`) * 1000 : 0
    let t = Date.UTC(Number(y), Number(mo) - 1, d ? Number(d) : 1, h ? Number(h) : 0, mi ? Number(mi) : 0, se ? Number(se) : 0, ms)
    if (zone && zone !== 'Z') {
      const z = /([+-])(\d{2}):?(\d{2})/.exec(zone)!
      t -= (z[1] === '-' ? -1 : 1) * (Number(z[2]) * 60 + Number(z[3])) * 60_000
    }
    return Number.isFinite(t) && Number(mo) >= 1 && Number(mo) <= 12 ? t : null
  }
  m = SEVEN_DAYS.exec(s)
  if (m) {
    const jan4 = Date.UTC(Number(m[1]), 0, 4)
    const monday = jan4 - (((new Date(jan4).getUTCDay() + 6) % 7) * 86_400_000)
    return monday + (Number(m[2]) - 1) * 7 * 86_400_000
  }
  m = DAY_MONTH.exec(s)
  if (m && monthOf(m[2]!) >= 0) return Date.UTC(Number(m[3]), monthOf(m[2]!), Number(m[1]))
  m = MONTH_DAY.exec(s)
  if (m && monthOf(m[1]!) >= 0) return Date.UTC(Number(m[3]), monthOf(m[1]!), Number(m[2]))
  return null
}

function timeColumn(t: Table, col: number, numbersToo: boolean): number[] | null {
  const out: number[] = []
  for (const row of t.rows) {
    const v = readTime(row[col] ?? null, numbersToo)
    if (v === null) return null
    out.push(v)
  }
  return out.length > 0 ? out : null
}

/** A time from epoch numbers, written out: the day alone when every one is at midnight. */
function writeTime(ms: number, local: boolean, dayOnly: boolean): string {
  const d = new Date(local ? ms - new Date(ms).getTimezoneOffset() * 60_000 : ms)
  const iso = d.toISOString()
  return dayOnly ? iso.slice(0, 10) : `${iso.slice(0, 10)} ${iso.slice(11, 16)}`
}

// ---- Tables from records and text ----

function cellOf(v: unknown): Cell {
  if (v === null || v === undefined) return null
  if (typeof v === 'number') return v
  if (typeof v === 'string') return v
  if (typeof v === 'boolean') return String(v)
  return JSON.stringify(v) ?? null
}

function fromRecords(records: unknown[]): Table | null {
  const rows = records.filter(isObj)
  if (rows.length === 0 || rows.length !== records.length) return null
  const columns: string[] = []
  const seen = new Set<string>()
  for (const r of rows) for (const k of Object.keys(r)) if (!seen.has(k)) (seen.add(k), columns.push(k))
  return { columns, rows: rows.map((r) => columns.map((k) => cellOf(r[k]))) }
}

/** Prometheus' answers: a range ("matrix") gives times, series and values; an instant ("vector") names and values. */
function fromPrometheus(v: unknown): Table | null {
  const result = isObj(v) && isObj(v.data) && Array.isArray(v.data.result) ? v.data.result : Array.isArray(v) ? v : null
  if (!result || result.length === 0 || !result.every((r) => isObj(r) && isObj(r.metric) && (Array.isArray(r.values) || Array.isArray(r.value)))) return null
  const name = (metric: Record<string, unknown>): string => {
    const labels = Object.entries(metric).filter(([k]) => k !== '__name__').map(([k, val]) => `${k}=${String(val)}`)
    const base = typeof metric.__name__ === 'string' ? metric.__name__ : ''
    return labels.length === 0 ? base || 'value' : `${base}{${labels.join(', ')}}`
  }
  const rows: Cell[][] = []
  const matrix = result.every((r) => Array.isArray((r as Record<string, unknown>).values))
  for (const r of result as Record<string, any>[]) {
    if (matrix) for (const p of r.values) if (Array.isArray(p)) rows.push([Number(p[0]), name(r.metric), cellOf(p[1])])
    if (!matrix && Array.isArray(r.value)) rows.push([name(r.metric), cellOf(r.value[1])])
  }
  return matrix ? { columns: ['time', 'series', 'value'], rows, seconds: new Set(['time']) } : { columns: ['series', 'value'], rows }
}

/** Every list of records inside [v], a few levels down. */
function recordLists(v: unknown, depth = 0, out: unknown[][] = []): unknown[][] {
  if (Array.isArray(v)) {
    if (v.length > 0 && v.every(isObj)) out.push(v)
  } else if (isObj(v) && depth < 4) {
    for (const k of Object.keys(v)) recordLists(v[k], depth + 1, out)
  }
  return out
}

function fromJson(v: unknown, want: string[]): Table | null {
  const prom = fromPrometheus(v)
  if (prom) return prom
  const lists = recordLists(v)
  const tables = lists.map(fromRecords).filter((t): t is Table => t !== null)
  if (tables.length === 1) return tables[0]!
  if (want.length > 0) return tables.find((t) => want.every((c) => t.columns.includes(c))) ?? null
  return null
}

const DIVIDER = /^[\s|│┃+\-=─━┼┬┴├┤╋:]+$/

function splitCsv(line: string, sep: string): string[] {
  const out: string[] = []
  let cur = ''
  let quoted = false
  for (let i = 0; i < line.length; i++) {
    const ch = line[i]!
    if (quoted) {
      if (ch === '"' && line[i + 1] === '"') (cur += '"', i++)
      else if (ch === '"') quoted = false
      else cur += ch
    } else if (ch === '"' && cur.trim() === '') {
      quoted = true
      cur = ''
    } else if (ch === sep) {
      out.push(cur.trim())
      cur = ''
    } else cur += ch
  }
  out.push(cur.trim())
  return out
}

function splitPipes(line: string): string[] {
  const t = line.trim().replace(/^[|│]/, '').replace(/[|│]$/, '')
  return t.split(/[|│]/).map((c) => c.trim())
}

/** A table written as text: tab- or pipe-separated, CSV, semicolon-separated, or columns aligned with spaces. */
function fromText(text: string): Table | null {
  const lines = text.split(/\r?\n/).filter((l) => l.trim() !== '' && !DIVIDER.test(l))
  if (lines.length < 2) return null
  const head = lines[0]!
  let split: (l: string) => string[]
  if (head.includes('\t')) split = (l) => l.split('\t').map((c) => c.trim())
  else if (/[|│]/.test(head)) split = splitPipes
  else if (head.includes(',')) split = (l) => splitCsv(l, ',')
  else if (head.includes(';')) split = (l) => splitCsv(l, ';')
  else if (/\S\s{2,}\S/.test(head)) split = (l) => l.trim().split(/\s{2,}/)
  else split = (l) => l.trim().split(/\s+/)
  const columns = split(head)
  if (columns.length < 2 || columns.some((c) => c === '') || new Set(columns).size !== columns.length) return null
  const body = lines.slice(1).map(split)
  const rows = body.filter((r) => r.length === columns.length)
  if (rows.length === 0 || rows.length * 2 < body.length) return null
  return { columns, rows: rows.map((r) => r.map((c) => c as Cell)) }
}

function readData(data: unknown, want: string[]): Table | null {
  if (Array.isArray(data)) return fromRecords(data)
  if (typeof data !== 'string') return null
  const text = data.trim()
  if (text === '' || text.length > CHART_LIMITS.data) return null
  if (text.startsWith('[') || text.startsWith('{')) {
    try {
      return fromJson(JSON.parse(text), want)
    } catch {
      return null
    }
  }
  return fromText(text)
}

// ---- The chart ----

type Input = {
  data?: unknown
  x?: unknown
  y?: unknown
  by?: unknown
  form?: unknown
  combine?: unknown
  top?: unknown
  unit?: unknown
  zone?: unknown
  log?: unknown
  marks?: unknown
  title?: unknown
}

const strings = (v: unknown): string[] | null => (v === undefined ? [] : Array.isArray(v) && v.every((s) => typeof s === 'string') ? (v as string[]) : typeof v === 'string' ? [v] : null)

function combineAll(how: string | null, values: number[]): number {
  if (how === 'mean') return values.reduce((a, b) => a + b, 0) / values.length
  if (how === 'max') return Math.max(...values)
  if (how === 'min') return Math.min(...values)
  if (how === 'sum') return values.reduce((a, b) => a + b, 0)
  return values[values.length - 1]!
}

const peakOf = (s: Series): number => s.values.reduce<number>((m, v) => (v === null ? m : Math.max(m, Math.abs(v))), 0)

/** Evenly spaced indexes of [n], the first and the last among them, at most [most]. */
function thinned(n: number, most: number): number[] {
  if (n <= most) return [...Array(n).keys()]
  return [...Array(most).keys()].map((i) => Math.round((i * (n - 1)) / (most - 1)))
}

/**
 * The chart Claude asked for with [input], from the table it names: in the input, or [earlier]'s tool results (the newest
 * last; the one just before the call is the last with an output). Null when it can't be read.
 */
export function readChart(input: unknown, earlier: ToolEv[]): Chart | null {
  if (!isObj(input)) return null
  const i = input as Input
  const ys = strings(i.y)
  const by = strings(i.by)
  if (ys === null || by === null) return null
  const xName = typeof i.x === 'string' ? i.x : null
  const want = [...(xName ? [xName] : []), ...ys, ...by]

  // The table.
  let source: unknown = i.data
  const id = typeof i.data === 'string' ? i.data.trim() : null
  if (source === undefined || (id !== null && earlier.some((e) => e.toolUseId === id))) {
    const named = id !== null ? earlier.find((e) => e.toolUseId === id) : undefined
    const last = named ?? [...earlier].reverse().find((e) => e.status === 'done' && typeof e.output === 'string' && e.output !== '' && e.name !== CHART_TOOL)
    if (!last || typeof last.output !== 'string' || last.output.startsWith('…\n')) return null
    source = last.output
  }
  const table = readData(source, want)
  if (!table || table.rows.length === 0) return null
  const col = (name: string): number => {
    const exact = table.columns.indexOf(name)
    if (exact >= 0) return exact
    const lower = name.toLowerCase()
    return table.columns.findIndex((c) => c.toLowerCase() === lower)
  }

  // Which column runs along the chart.
  const numeric = table.columns.map((_, c) => numberColumn(table, c))
  const textTimes = table.columns.map((name, c) => (numeric[c] && !table.seconds?.has(name) ? null : timeColumn(table, c, table.seconds?.has(name) ?? false)))
  let x: number
  if (xName !== null) {
    x = col(xName)
    if (x < 0) return null
  } else {
    const timeCols = textTimes.flatMap((t, c) => (t ? [c] : []))
    const nameCols = table.columns.flatMap((_, c) => (!numeric[c] && !textTimes[c] ? [c] : []))
    if (timeCols.length === 1) x = timeCols[0]!
    else if (timeCols.length === 0 && nameCols.length === 1) x = nameCols[0]!
    else return null
  }
  const times = textTimes[x] ?? (xName !== null ? timeColumn(table, x, true) : null)

  // The columns that split the rows, and the values.
  const byCols = by.map(col)
  if (byCols.some((c) => c < 0 || c === x)) return null
  if (byCols.length === 0 && times && i.combine === undefined) {
    const repeats = new Set(times).size < times.length
    const others = table.columns.flatMap((_, c) => (c !== x && !numeric[c] && !textTimes[c] ? [c] : []))
    if (repeats && others.length === 1) byCols.push(others[0]!)
  }
  const yCols = ys.length > 0 ? ys.map(col) : table.columns.flatMap((_, c) => (c !== x && !byCols.includes(c) && numeric[c] ? [c] : []))
  if (yCols.length === 0 || yCols.some((c) => c < 0 || c === x || byCols.includes(c) || !numeric[c])) return null
  const units = new Set(yCols.map((c) => numeric[c]!.unit).filter((u): u is string => u !== null))
  const unit = typeof i.unit === 'string' && i.unit.trim() !== '' ? i.unit : units.size === 1 ? [...units][0]! : null

  // The form.
  let form: ChartForm = typeof i.form === 'string' && FORMS.has(i.form as ChartForm) ? (i.form as ChartForm) : times ? 'line' : 'bars'
  if (i.form !== undefined && !FORMS.has(i.form as ChartForm)) return null
  if (OVER_TIME.has(form) && !times) form = 'bars'
  const how = typeof i.combine === 'string' && ['sum', 'mean', 'max', 'min'].includes(i.combine) ? i.combine : null
  if (i.combine !== undefined && how === null) return null

  // Rows into points: one per label along the chart and series, rows sharing both combined.
  const keyOf = (r: number): string => (times ? String(times[r]) : String(table.rows[r]![x] ?? ''))
  const order: string[] = []
  const labelOf = new Map<string, string>()
  const timeOf = new Map<string, number>()
  const seriesNames: string[] = []
  const cells = new Map<string, Map<string, number[]>>()
  const dayOnly = times ? times.every((t) => t % 86_400_000 === 0) : false
  const local = i.zone === 'local'
  const writtenAsNumbers = times !== null && table.rows.every((row) => typeof row[x] === 'number' || /^\d+(\.\d+)?$/.test(String(row[x] ?? '')))
  table.rows.forEach((row, r) => {
    const k = keyOf(r)
    if (!labelOf.has(k)) {
      order.push(k)
      labelOf.set(k, writtenAsNumbers ? writeTime(times![r]!, local, dayOnly) : String(row[x] ?? ''))
      if (times) timeOf.set(k, times[r]!)
    }
    const group = byCols.map((c) => String(row[c] ?? '')).join(' · ')
    for (const yc of yCols) {
      const v = numeric[yc]!.values[r]
      const name = byCols.length === 0 ? table.columns[yc]! : yCols.length > 1 ? `${group} · ${table.columns[yc]}` : group
      if (!cells.has(name)) (cells.set(name, new Map()), seriesNames.push(name))
      if (v === null || v === undefined) continue
      const at = cells.get(name)!
      at.set(k, [...(at.get(k) ?? []), v])
    }
  })
  if (times) order.sort((a, b) => timeOf.get(a)! - timeOf.get(b)!)
  let labels = order
  let series: Series[] = seriesNames.map((name) => ({
    name,
    values: labels.map((k) => {
      const vs = cells.get(name)!.get(k)
      return vs && vs.length > 0 ? combineAll(how, vs) : null
    }),
  }))
  if (series.every((s) => s.values.every((v) => v === null))) return null

  // What's kept: the largest, largest first, and the rest counted.
  const topAsked = typeof i.top === 'number' && Number.isInteger(i.top) && i.top >= 1 ? i.top : null
  const keep = (first: number, most: number) => Math.min(topAsked ?? first, most)
  let leftOut = 0
  let rest: number | null = null
  const stacked = form === 'columns' && how === 'sum' && series.length > 1
  if (form === 'bars') {
    if (series.length > CHART_LIMITS.bars.series) {
      leftOut += series.length - CHART_LIMITS.bars.series
      series = [...series].sort((a, b) => peakOf(b) - peakOf(a)).slice(0, CHART_LIMITS.bars.series)
    }
    const n = keep(CHART_LIMITS.bars.first, CHART_LIMITS.bars.most)
    const lead = series[0]!.values
    const idx = labels.map((_, j) => j)
    if (!times) idx.sort((a, b) => (lead[b] ?? -Infinity) - (lead[a] ?? -Infinity))
    const kept = times ? idx.slice(Math.max(0, idx.length - n)) : idx.slice(0, n)
    leftOut += labels.length - kept.length
    labels = kept.map((j) => labels[j]!)
    series = series.map((s) => ({ name: s.name, values: kept.map((j) => s.values[j]!) }))
  } else if (form === 'share') {
    // The parts of a whole: the labels' totals for one series, else each series' total.
    let parts: { name: string; value: number }[]
    if (series.length === 1) parts = labels.map((k, j) => ({ name: labelOf.get(k) ?? k, value: series[0]!.values[j] ?? 0 }))
    else parts = series.map((s) => ({ name: s.name, value: s.values.reduce<number>((a, v) => a + (v ?? 0), 0) }))
    if (parts.some((p) => p.value < 0)) return null
    parts.sort((a, b) => b.value - a.value)
    const n = keep(CHART_LIMITS.share.most, CHART_LIMITS.share.most)
    if (parts.length > n) {
      rest = parts.slice(n).reduce((a, p) => a + p.value, 0)
      leftOut = parts.length - n
      parts = parts.slice(0, n)
    }
    labels = parts.map((p) => p.name)
    const named = series.length === 1 ? series[0]!.name : (unit ?? 'total')
    series = [{ name: named, values: parts.map((p) => p.value) }]
  } else {
    const most =
      form === 'line' ? keep(CHART_LIMITS.line.most, CHART_LIMITS.line.most)
      : form === 'sparks' ? keep(CHART_LIMITS.sparks.first, CHART_LIMITS.sparks.most)
      : keep(stacked ? CHART_LIMITS.columns.stacked : CHART_LIMITS.columns.side, stacked ? CHART_LIMITS.columns.stacked : CHART_LIMITS.columns.side)
    if (series.length > most) {
      leftOut = series.length - most
      series = [...series].sort((a, b) => peakOf(b) - peakOf(a)).slice(0, most)
    }
  }

  // A log scale leaves out what it can't draw.
  const log = form === 'line' && i.log === true
  if (log) series = series.map((s) => ({ name: s.name, values: s.values.map((v) => (v !== null && v > 0 ? v : null)) }))

  // Held to the wire's size: points thinned evenly, never the first or the last.
  const mostPoints = Math.max(2, Math.min(CHART_LIMITS.labels, Math.floor(CHART_LIMITS.numbers / Math.max(1, series.length))))
  const pick = thinned(labels.length, mostPoints)
  const keys = pick.map((j) => labels[j]!)
  const chartTimes = times && form !== 'bars' && form !== 'share' ? keys.map((k) => timeOf.get(k)!) : null

  // Events marked along a chart over time.
  const marks: ChartMark[] = []
  if (chartTimes && Array.isArray(i.marks)) {
    for (const m of i.marks.slice(0, CHART_LIMITS.marks)) {
      if (!isObj(m) || typeof m.at !== 'string') continue
      const at = readTime(m.at, true)
      if (at === null || at < chartTimes[0]! || at > chartTimes[chartTimes.length - 1]!) continue
      let near = 0
      chartTimes.forEach((t, j) => {
        if (Math.abs(t - at) < Math.abs(chartTimes[near]! - at)) near = j
      })
      marks.push({ moment: near, caption: typeof m.label === 'string' && m.label.trim() !== '' ? clean(m.label, CHART_LIMITS.label) : null })
    }
  }

  return {
    shape: form,
    heading: typeof i.title === 'string' && i.title.trim() !== '' ? clean(i.title, CHART_LIMITS.title) : null,
    measure: unit === null ? null : clean(unit, CHART_LIMITS.unit) || null,
    across: clean(table.columns[x], CHART_LIMITS.label),
    captions: keys.map((k) => clean(form === 'share' ? k : labelOf.get(k) ?? k, CHART_LIMITS.label)),
    timestamps: chartTimes,
    series: series.map((s) => ({ handle: clean(s.name, CHART_LIMITS.label), readings: pick.map((j) => s.values[j] ?? null) })),
    stacked,
    ratioScale: log,
    highlights: marks,
    remainder: rest,
    leftOut,
  }
}

/** Whether Claude Code drew the call's chart: it answered, and not with its "Not drawn." refusal. */
export function drawnByClaudeCode(ev: ToolEv): boolean {
  return ev.status === 'done' && typeof ev.output === 'string' && !/^\s*(…\n)?\s*Not drawn\b/.test(ev.output) && !ev.output.includes('<tool_use_error>')
}

// ---- Connecting it to the events ----

export type ChartEv = ToolEv & { chart?: Chart }
const callInputs = new WeakMap<object, { state: ReadState | null; input: unknown }>()

/** The tool events of [state] before [ev] in its turn (since the owner's last message), oldest first; all of them for ids. */
function earlierTools(state: ReadState | null, ev: ToolEv): { turn: ToolEv[]; all: ToolEv[] } {
  const events: Ev[] = state?.events ?? []
  const at = events.indexOf(ev)
  const upTo = at >= 0 ? events.slice(0, at) : events.filter((e) => e !== ev)
  const all = upTo.filter((e): e is ToolEv => e.kind === 'tool')
  let start = 0
  for (let j = upTo.length - 1; j >= 0; j--) {
    if (upTo[j]!.kind === 'user') {
      start = j + 1
      break
    }
  }
  return { turn: upTo.slice(start).filter((e): e is ToolEv => e.kind === 'tool'), all }
}

/** Remembers a chart call's whole input (the event keeps a trimmed copy), for when its result comes. */
export function noteChartCall(state: ReadState | null, ev: ToolEv | undefined, input: unknown): void {
  if (!ev || ev.kind !== 'tool' || ev.name !== CHART_TOOL) return
  callInputs.set(ev, { state, input })
}

/** Puts the chart on a chart call's event once its result is in; takes it off when it can't be read or wasn't drawn. */
export function fillChart(ev: ToolEv | undefined, state?: ReadState | null): void {
  if (!ev || ev.kind !== 'tool' || ev.name !== CHART_TOOL) return
  const noted = callInputs.get(ev)
  const home = state ?? noted?.state ?? null
  const c = ev as ChartEv
  let chart: Chart | null = null
  if (drawnByClaudeCode(ev)) {
    const input = noted?.input ?? ev.input
    const { turn, all } = earlierTools(home, ev)
    const named = isObj(input) && typeof input.data === 'string' ? all.find((e) => e.toolUseId === (input.data as string).trim()) : undefined
    try {
      chart = readChart(input, named ? [named] : turn)
    } catch {
      chart = null
    }
  }
  if (chart) c.chart = chart
  else delete c.chart
}

/** After the reader took a transcript [line]: notes chart calls in it and fills those its tool results answer. */
export function chartsAfterLine(state: ReadState, line: unknown): void {
  const content = isObj(line) && isObj(line.message) && Array.isArray(line.message.content) ? line.message.content : null
  if (!content) return
  for (const b of content) {
    if (!isObj(b)) continue
    if (b.type === 'tool_use' && b.name === CHART_TOOL && typeof b.id === 'string') {
      noteChartCall(state, state.byId.get(b.id) as ToolEv | undefined, b.input)
    } else if (b.type === 'tool_result' && typeof b.tool_use_id === 'string') {
      const ev = state.byId.get(b.tool_use_id)
      if (ev?.kind === 'tool' && ev.name === CHART_TOOL) fillChart(ev, state)
    }
  }
}
