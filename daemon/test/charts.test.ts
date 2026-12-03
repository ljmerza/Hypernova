// Claude Code's charts (its built-in chart tool, `mcp__easel__chart`, Claude Code 2.1.330) read into the numbers the apps
// draw: a made-up session's transcript, written as Claude Code writes tool calls and results, read line by line as the hub
// reads one (docs/PROTOCOL.md, "Charts"). The numbers come from the call's input, the tool result just before it, or an
// earlier result named by its id; a chart that can't be read, or that Claude Code didn't draw, leaves the plain tool row.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { readOneLine, freshReadState, newToolPost, type ToolEv } from '../src/normalize.ts'
import { CHART_LIMITS, CHART_TOOL, chartsAfterLine, drawnByClaudeCode, fillChart, noteChartCall, readChart, type Chart, type ChartEv } from '../src/charts.ts'

const FIXTURE = join(import.meta.dirname, 'fixtures', 'charts', 'session.jsonl')

function readSession(lines = readFileSync(FIXTURE, 'utf8').split('\n').filter((l) => l.trim() !== '').map((l) => JSON.parse(l))) {
  const st = freshReadState()
  for (const line of lines) {
    readOneLine(st, line)
    chartsAfterLine(st, line)
  }
  return st
}

const st = readSession()
const chartOf = (id: string): Chart | undefined => (st.byId.get(id) as ChartEv | undefined)?.chart
const done = (id: string, name: string, output: string): ToolEv => ({ ...newToolPost(id, name, {}, 1), status: 'done', output })

test('a bar chart of the result just before the call: largest first, the label column and the title', () => {
  const c = chartOf('toolu_chart_bars')!
  assert.ok(c, 'it has a chart')
  assert.equal(c.shape, 'bars')
  assert.equal(c.heading, 'Fruit in the bowl')
  assert.equal(c.across, 'fruit')
  assert.deepEqual(c.captions, ['pear', 'apple', 'plum', 'quince'])
  assert.deepEqual(c.series, [{ handle: 'count', readings: [5, 3, 2, 1] }])
  assert.equal(c.timestamps, null)
  assert.equal(c.leftOut, 0)
  // The tool row keeps what it always had.
  const ev = st.byId.get('toolu_chart_bars') as ToolEv
  assert.equal(ev.name, CHART_TOOL)
  assert.equal(ev.status, 'done')
  assert.equal(ev.summary, 'Fruit in the bowl')
})

test('a line chart from an MCP result in JSON: times in order, values in one unit, marks inside the times only', () => {
  const c = chartOf('toolu_chart_line')!
  assert.equal(c.shape, 'line', 'times along x make it a line')
  assert.deepEqual(c.captions, ['2026-11-17', '2026-11-18', '2026-11-19', '2026-11-20', '2026-11-21'])
  assert.equal(c.timestamps?.length, 5)
  assert.equal(c.timestamps![0], Date.UTC(2026, 10, 17))
  assert.equal(c.measure, 'ms', 'seconds and milliseconds in one column become milliseconds')
  assert.deepEqual(c.series.map((s) => s.handle), ['p95', 'p50'])
  assert.deepEqual(c.series[0]!.readings, [412, 1200, 390, 455, 401])
  assert.deepEqual(c.highlights, [{ moment: 1, caption: 'cache off' }], 'the mark outside the times is left out')
})

test('stacked columns from records in the input: a series for each region, rows sharing a week summed', () => {
  const c = chartOf('toolu_chart_orders')!
  assert.equal(c.shape, 'columns')
  assert.equal(c.stacked, true)
  assert.deepEqual(c.captions, ['2026-W44', '2026-W45', '2026-W46'])
  assert.deepEqual(c.series, [{ handle: 'north', readings: [12, 15, 9] }, { handle: 'south', readings: [7, 9, 11] }])
})

test('sparklines from tab-separated output: the names column splits the rows when the times repeat', () => {
  const c = chartOf('toolu_chart_sparks')!
  assert.equal(c.shape, 'sparks')
  assert.equal(c.across, 'time')
  assert.equal(c.measure, '%')
  assert.deepEqual(c.captions, ['2026-11-22T09:00:00Z', '2026-11-22T09:05:00Z', '2026-11-22T09:10:00Z'])
  assert.deepEqual(c.series.map((s) => [s.handle, s.readings]), [['atlas', [31, 35, 40]], ['vega', [12, 10, 14]], ['lyra', [55, 61, 58]]])
})

test('a share bar from a Markdown table in the input: parts largest first, thousands separators read', () => {
  const c = chartOf('toolu_chart_share')!
  assert.equal(c.shape, 'share')
  assert.deepEqual(c.captions, ['Kotlin', 'TypeScript', 'Shell', 'Python'])
  assert.deepEqual(c.series, [{ handle: 'lines', readings: [52400, 31900, 2100, 900] }])
  assert.equal(c.remainder, null)
})

test('an earlier result named by its id, from an earlier turn; top keeps the largest parts and sums the rest', () => {
  const c = chartOf('toolu_chart_byid')!
  assert.equal(c.shape, 'share')
  assert.deepEqual(c.captions, ['pear', 'apple'])
  assert.deepEqual(c.series[0]!.readings, [5, 3])
  assert.equal(c.remainder, 3)
  assert.equal(c.leftOut, 2)
})

test('Prometheus range results: a series for each metric, times from epoch seconds written out', () => {
  const c = chartOf('toolu_chart_prom')!
  assert.equal(c.shape, 'line')
  assert.equal(c.measure, 'req/s', 'the unit Claude named')
  assert.deepEqual(c.series.map((s) => s.handle), ['http_requests{route=/api}', 'http_requests{route=/health}'])
  assert.deepEqual(c.series[0]!.readings, [3.5, 4, 2.25])
  assert.equal(c.timestamps![0], 1795683600 * 1000)
  assert.equal(c.captions[0], new Date(1795683600 * 1000).toISOString().slice(0, 16).replace('T', ' '))
})

test('secrets in labels and titles are masked as titles are', () => {
  const c = chartOf('toolu_chart_secret')!
  assert.ok(c)
  const words = JSON.stringify(c)
  assert.ok(!words.includes('hunter2'), words)
  assert.ok(!words.includes('sk-ant-api03'), words)
  assert.ok(!words.includes('ghp_'), words)
  assert.equal(c.measure, 'MB', 'megabytes and gigabytes in one column: the unit most of it is in')
  assert.deepEqual(c.series[0]!.readings, [1500, 512, 64])
  assert.deepEqual(c.captions.slice(0, 2), ['worker', 'web'])
})

test('no chart: Claude Code refused it, the call failed, or its table can not be read', () => {
  assert.equal(chartOf('toolu_chart_refused'), undefined, 'Not drawn.')
  assert.equal(chartOf('toolu_chart_failed'), undefined, 'a tool error')
  assert.equal(chartOf('toolu_chart_unread'), undefined, 'units that can not be one unit')
  assert.equal(drawnByClaudeCode(st.byId.get('toolu_chart_refused') as ToolEv), false)
  assert.equal(drawnByClaudeCode(st.byId.get('toolu_chart_bars') as ToolEv), true)
  // Other tools never get one.
  assert.equal((st.byId.get('toolu_fruit') as ChartEv).chart, undefined)
})

test('the chart travels on the event as clients receive it', () => {
  const ev = JSON.parse(JSON.stringify(st.byId.get('toolu_chart_bars')))
  assert.equal(ev.kind, 'tool')
  assert.deepEqual(Object.keys(ev.chart).sort(), ['across', 'captions', 'heading', 'highlights', 'leftOut', 'measure', 'ratioScale', 'remainder', 'series', 'shape', 'stacked', 'timestamps'])
})

test('readChart: what it refuses', () => {
  const csv = done('t1', 'Bash', 'name,n\na,1\nb,2')
  assert.ok(readChart({ x: 'name' }, [csv]))
  assert.equal(readChart({ x: 'nope' }, [csv]), null, 'a column that is not there')
  assert.equal(readChart({ x: 'name', y: ['name'] }, [csv]), null, 'a y that is the x')
  assert.equal(readChart({ x: 'name', form: 'pie' }, [csv]), null, 'a form that is not one of five')
  assert.equal(readChart({ x: 'name', combine: 'median' }, [csv]), null, 'a combine that is not one of four')
  assert.equal(readChart({}, []), null, 'no result before it')
  assert.equal(readChart({}, [done('t2', 'Read', '57 lines')]), null, 'a Read shows only its line count')
  assert.equal(readChart({ x: 'name' }, [done('t3', 'Bash', '…\nname,n\na,1\nb,2')]), null, 'a result the daemon cut')
  assert.equal(readChart({ data: 'x'.repeat(CHART_LIMITS.data + 1) }, []), null, 'data over 64 KiB')
  assert.equal(readChart({ data: [{ a: 'x' }, { a: 'y' }] }, []), null, 'no numbers')
  assert.equal(readChart('not an object', []), null)
})

test('readChart: line, columns and sparks over names are bars; a log scale drops what is not above zero', () => {
  const names = done('t1', 'Bash', 'name,n\na,1\nb,2')
  assert.equal(readChart({ form: 'line' }, [names])!.shape, 'bars')
  assert.equal(readChart({ form: 'sparks' }, [names])!.shape, 'bars')
  const times = done('t2', 'Bash', 'day,n\n2026-11-01,0\n2026-11-02,10\n2026-11-03,100')
  const c = readChart({ log: true }, [times])!
  assert.equal(c.ratioScale, true)
  assert.deepEqual(c.series[0]!.readings, [null, 10, 100])
  assert.equal(readChart({ log: true, form: 'columns' }, [times])!.ratioScale, false, 'only lines take a log scale')
})

test('readChart: held to the wire\'s sizes', () => {
  // 50 bars: 24 kept unless top asks for more, 40 at most, the rest counted.
  const many = Array.from({ length: 50 }, (_, i) => ({ name: `n${i}`, v: i }))
  const bars = readChart({ data: many, x: 'name' }, [])!
  assert.equal(bars.captions.length, CHART_LIMITS.bars.first)
  assert.equal(bars.captions[0], 'n49', 'largest first')
  assert.equal(bars.leftOut, 26)
  assert.equal(readChart({ data: many, x: 'name', top: 99 }, [])!.captions.length, CHART_LIMITS.bars.most)
  // 1,000 points along a line: thinned evenly to 400, keeping the first and the last.
  const points = Array.from({ length: 1000 }, (_, i) => ({ t: new Date(Date.UTC(2026, 0, 1) + i * 60_000).toISOString(), v: i }))
  const line = readChart({ data: points, x: 't' }, [])!
  assert.equal(line.captions.length, CHART_LIMITS.labels)
  assert.equal(line.series[0]!.readings[0], 0)
  assert.equal(line.series[0]!.readings.at(-1), 999)
  assert.equal(line.timestamps!.length, CHART_LIMITS.labels)
  // Ten series of a line: eight kept, the largest.
  const wide = Array.from({ length: 3 }, (_, i) => Object.fromEntries([['day', `2026-11-0${i + 1}`], ...Array.from({ length: 10 }, (_, s) => [`s${s}`, s * 10 + i])]))
  const lines = readChart({ data: wide, x: 'day' }, [])!
  assert.equal(lines.series.length, CHART_LIMITS.line.most)
  assert.equal(lines.leftOut, 2)
  assert.ok(!lines.series.some((s) => s.handle === 's0' || s.handle === 's1'), 'the smallest are left out')
  // A long label is cut.
  const long = readChart({ data: [{ name: 'x'.repeat(200), v: 1 }, { name: 'b', v: 2 }] }, [])!
  assert.ok(long.captions.every((l) => l.length <= CHART_LIMITS.label))
})

test('readChart: aligned columns, semicolons, quoted CSV, money and empty cells', () => {
  const aligned = readChart({}, [done('t1', 'Bash', 'NAME    CPU%\nweb     12.5\ndb      40')])!
  assert.deepEqual(aligned.captions, ['db', 'web'])
  const semi = readChart({}, [done('t2', 'Bash', 'name;cost\na;$4.50\nb;$12')])!
  assert.equal(semi.measure, '$')
  assert.deepEqual(semi.series[0]!.readings, [12, 4.5])
  const quoted = readChart({}, [done('t3', 'Bash', 'city,people\n"Paris, FR","2,100,000"\nLyon,500000')])!
  assert.deepEqual(quoted.captions, ['Paris, FR', 'Lyon'])
  assert.deepEqual(quoted.series[0]!.readings, [2100000, 500000])
  const gaps = readChart({}, [done('t4', 'Bash', 'day,n\n2026-11-01,1\n2026-11-02,-\n2026-11-03,3')])!
  assert.deepEqual(gaps.series[0]!.readings, [1, null, 3])
})

test('the SDK path: a call started through startTool keeps its whole input for its result', () => {
  const s = freshReadState()
  const before = done('toolu_b', 'Bash', 'k,v\na,1\nb,2')
  s.events.push(before)
  s.byId.set(before.id, before)
  const input = { data: 'k,v\n' + Array.from({ length: 300 }, (_, i) => `row${i},${i}`).join('\n'), x: 'k' }
  const ev = newToolPost('toolu_c', CHART_TOOL, input, 2)
  s.events.push(ev)
  s.byId.set(ev.id, ev)
  assert.ok(String(ev.input.data).endsWith('…'), 'the event keeps a trimmed copy')
  noteChartCall(s, ev, input)
  ev.status = 'done'
  ev.output = 'bar chart · 24 bars and 276 more · from CSV'
  fillChart(ev)
  const c = (ev as ChartEv).chart!
  assert.equal(c.captions[0], 'row299', 'read from the whole input')
  assert.equal(c.leftOut, 276)
})
