import { test } from 'node:test'
import assert from 'node:assert/strict'
import { CANNED, type Scripted } from '../fake-provider/server.ts'
import { start, ctl, message, streamEvents, type SseEvent } from './helpers.ts'

function checkFraming(evs: SseEvent[]) {
  for (const e of evs) assert.equal(e.data.type, e.event, `the data type of ${e.event}`)
}

function joinedText(evs: SseEvent[]): string {
  return evs
    .filter((e) => e.event === 'content_block_delta' && e.data.delta.type === 'text_delta')
    .map((e) => e.data.delta.text)
    .join('')
}

test('the fixed reply, streamed, in Anthropic order', async () => {
  const f = await start()
  try {
    const res = await message(f, { sid: 'sess-1', body: { model: 'my-model' } })
    assert.equal(res.status, 200)
    assert.equal(res.headers.get('content-type'), 'text/event-stream')
    assert.equal(res.headers.get('cache-control'), 'no-cache')
    assert.equal(res.headers.get('connection'), 'keep-alive')
    const evs = await streamEvents(res)
    checkFraming(evs)
    const names = evs.map((e) => e.event)
    const deltas = names.filter((n) => n === 'content_block_delta').length
    assert.ok(deltas > 3, 'several text deltas')
    assert.deepEqual(names, [
      'message_start',
      'content_block_start',
      'ping',
      ...Array(deltas).fill('content_block_delta'),
      'content_block_stop',
      'message_delta',
      'message_stop',
    ])
    const start0 = evs[0]!.data.message
    assert.match(start0.id, /^msg_/)
    assert.equal(start0.type, 'message')
    assert.equal(start0.role, 'assistant')
    assert.equal(start0.model, 'my-model')
    assert.deepEqual(start0.content, [])
    assert.equal(start0.stop_reason, null)
    assert.equal(start0.stop_sequence, null)
    assert.equal(start0.usage.output_tokens, 1)
    assert.equal(typeof start0.usage.input_tokens, 'number')
    assert.equal(start0.usage.cache_creation_input_tokens, 0)
    assert.equal(start0.usage.cache_read_input_tokens, 0)
    assert.deepEqual(evs[1]!.data, { type: 'content_block_start', index: 0, content_block: { type: 'text', text: '' } })
    assert.deepEqual(evs[2]!.data, { type: 'ping' })
    for (const e of evs.filter((e) => e.event === 'content_block_delta')) {
      assert.equal(e.data.index, 0)
      assert.equal(e.data.delta.type, 'text_delta')
    }
    assert.equal(joinedText(evs), CANNED)
    const md = evs.at(-2)!.data
    assert.deepEqual(md.delta, { stop_reason: 'end_turn', stop_sequence: null })
    assert.equal(typeof md.usage.output_tokens, 'number')
    assert.deepEqual(evs.at(-1)!.data, { type: 'message_stop' })
    assert.deepEqual(evs.at(-3)!.data, { type: 'content_block_stop', index: 0 })
  } finally {
    await f.stop()
  }
})

test('events arrive one at a time, not in one piece', async () => {
  const f = await start()
  try {
    const res = await message(f)
    let chunks = 0
    for await (const _ of res.body!) chunks++
    assert.ok(chunks >= 3, `got ${chunks} chunks`)
  } finally {
    await f.stop()
  }
})

test('the fixed reply, not streamed, is one whole message; the model defaults to fake-model', async () => {
  const f = await start()
  try {
    const res = await message(f, { stream: false })
    assert.equal(res.status, 200)
    assert.equal(res.headers.get('content-type'), 'application/json')
    const m = (await res.json()) as any
    assert.match(m.id, /^msg_/)
    assert.equal(m.type, 'message')
    assert.equal(m.role, 'assistant')
    assert.equal(m.model, 'claude-test')
    assert.deepEqual(m.content, [{ type: 'text', text: CANNED }])
    assert.equal(m.stop_reason, 'end_turn')
    assert.equal(m.stop_sequence, null)
    assert.equal(typeof m.usage.input_tokens, 'number')
    assert.equal(typeof m.usage.output_tokens, 'number')
    assert.equal(m.usage.cache_creation_input_tokens, 0)
    assert.equal(m.usage.cache_read_input_tokens, 0)
    const m2 = (await (await message(f, { stream: false, body: { model: 42 } })).json()) as any
    assert.equal(m2.model, 'fake-model')
    // A body that isn't JSON counts as {}: not streamed, the default model.
    const r3 = await fetch(f.url + '/v1/messages', { method: 'POST', body: 'not json' })
    const m3 = (await r3.json()) as any
    assert.equal(m3.model, 'fake-model')
    assert.equal(m3.content[0].text, CANNED)
  } finally {
    await f.stop()
  }
})

test('/_fake/reply changes the fixed reply both ways, and empty text puts CANNED back', async () => {
  const f = await start({ script: () => ({ blocks: [{ text: 'scripted' }] }) })
  try {
    const set = await ctl(f, 'POST', '/_fake/reply', { text: 'Hello there  from the  test.' })
    assert.deepEqual(set, { status: 200, json: { reply: 'Hello there  from the  test.' } })
    // The non-streamed reply is always the fixed one, never a script's.
    const m = (await (await message(f, { stream: false })).json()) as any
    assert.equal(m.content[0].text, 'Hello there  from the  test.')
    const evs = await streamEvents(await message(f, { sid: 'x', path: '/v1/messages', body: {} }))
    assert.equal(joinedText(evs), 'scripted')
    const long = 'w '.repeat(1500)
    assert.equal((await ctl(f, 'POST', '/_fake/reply', { text: long })).json.reply, long.slice(0, 2000))
    assert.deepEqual((await ctl(f, 'POST', '/_fake/reply', { text: '' })).json, { reply: CANNED })
    assert.equal(((await (await message(f, { stream: false })).json()) as any).content[0].text, CANNED)
    await ctl(f, 'POST', '/_fake/reply', { text: 'x' })
    assert.deepEqual((await ctl(f, 'POST', '/_fake/reply', { text: 5 })).json, { reply: CANNED })
  } finally {
    await f.stop()
  }
})

test('a changed fixed reply streams word by word', async () => {
  const f = await start()
  try {
    await ctl(f, 'POST', '/_fake/reply', { text: ' lead  and trail ' })
    const evs = await streamEvents(await message(f))
    assert.equal(joinedText(evs), ' lead  and trail ')
  } finally {
    await f.stop()
  }
})

test('a scripted reply: text and tool blocks in order, ids, stop reason, tokens; script and onMessages get sid and body', async () => {
  const seen: Array<[string, any]> = []
  const heard: Array<[string, any]> = []
  const reply: Scripted = {
    blocks: [
      { text: 'First, a look.' },
      { tool: 'Bash', input: { command: 'ls -la', description: 'list' } },
      { text: 'Then an edit.' },
      { tool: 'Write', input: { file_path: '/tmp/x', content: 'a "quoted"\nline' } },
    ],
    outputTokens: 77,
  }
  const f = await start({
    script: (sid, body) => {
      seen.push([sid, body])
      return body.messages?.[0]?.content === 'text only' ? { blocks: [{ text: 'just words' }], outputTokens: 3 } : reply
    },
    onMessages: (sid, body) => heard.push([sid, body]),
  })
  try {
    const evs = await streamEvents(await message(f, { sid: 'session-abc' }))
    checkFraming(evs)
    assert.deepEqual(
      evs.map((e) => e.event),
      ['message_start', ...Array(4).fill(['content_block_start', 'content_block_delta', 'content_block_stop']).flat(), 'message_delta', 'message_stop'],
    )
    const starts = evs.filter((e) => e.event === 'content_block_start').map((e) => e.data)
    const deltas = evs.filter((e) => e.event === 'content_block_delta').map((e) => e.data)
    const stops = evs.filter((e) => e.event === 'content_block_stop').map((e) => e.data)
    assert.deepEqual(starts.map((s) => s.index), [0, 1, 2, 3])
    assert.deepEqual(deltas.map((s) => s.index), [0, 1, 2, 3])
    assert.deepEqual(stops, [0, 1, 2, 3].map((index) => ({ type: 'content_block_stop', index })))
    assert.deepEqual(starts[0].content_block, { type: 'text', text: '' })
    assert.deepEqual(deltas[0].delta, { type: 'text_delta', text: 'First, a look.' })
    assert.deepEqual(deltas[2].delta, { type: 'text_delta', text: 'Then an edit.' })
    const t1 = starts[1].content_block
    const t2 = starts[3].content_block
    for (const [t, name] of [[t1, 'Bash'], [t2, 'Write']] as const) {
      assert.equal(t.type, 'tool_use')
      assert.match(t.id, /^toolu_/)
      assert.equal(t.name, name)
      assert.deepEqual(t.input, {})
    }
    assert.notEqual(t1.id, t2.id)
    assert.equal(deltas[1].delta.type, 'input_json_delta')
    assert.deepEqual(JSON.parse(deltas[1].delta.partial_json), (reply.blocks[1] as any).input)
    assert.deepEqual(JSON.parse(deltas[3].delta.partial_json), (reply.blocks[3] as any).input)
    const md = evs.at(-2)!.data
    assert.deepEqual(md, { type: 'message_delta', delta: { stop_reason: 'tool_use', stop_sequence: null }, usage: { output_tokens: 77 } })

    assert.equal(seen.length, 1)
    assert.equal(seen[0]![0], 'session-abc')
    assert.equal(seen[0]![1].model, 'claude-test')
    assert.equal(seen[0]![1].stream, true)
    assert.deepEqual(heard, seen)

    const evs2 = await streamEvents(await message(f, { body: { messages: [{ role: 'user', content: 'text only' }] } }))
    assert.equal(seen.at(-1)![0], '', 'no session header gives an empty sid')
    assert.deepEqual(evs2.at(-2)!.data.delta, { stop_reason: 'end_turn', stop_sequence: null })
    assert.equal(evs2.at(-2)!.data.usage.output_tokens, 3)
    assert.equal(joinedText(evs2), 'just words')
    assert.ok(!evs2.some((e) => e.event === 'ping'))

    // A second tool reply gets fresh ids.
    const evs3 = await streamEvents(await message(f, { sid: 'session-abc' }))
    const ids3 = evs3.filter((e) => e.event === 'content_block_start' && e.data.content_block.type === 'tool_use').map((e) => e.data.content_block.id)
    assert.ok(!ids3.includes(t1.id) && !ids3.includes(t2.id))
  } finally {
    await f.stop()
  }
})

test('a null from script gives the fixed reply; outputTokens summed across turns', async () => {
  let n = 0
  const f = await start({ script: () => (n++ % 2 === 0 ? null : { blocks: [{ text: 'turn' }], outputTokens: 5 }) })
  try {
    const a = await streamEvents(await message(f))
    assert.equal(joinedText(a), CANNED)
    assert.ok(a.some((e) => e.event === 'ping'))
    const b = await streamEvents(await message(f))
    assert.equal(joinedText(b), 'turn')
    assert.equal(b.at(-2)!.data.usage.output_tokens, 5)
  } finally {
    await f.stop()
  }
})

test('waitMs delays the first event; verdictWaitMs delays message_delta', async () => {
  const f = await start({
    script: (sid) => (sid === 'wait' ? { blocks: [{ text: 'a' }], waitMs: 900 } : { blocks: [{ text: 'b' }], verdictWaitMs: 900 }),
  })
  try {
    const t0 = Date.now()
    const res = await message(f, { sid: 'wait' })
    const tHeaders = Date.now() - t0
    assert.ok(tHeaders < 600, `headers at once (${tHeaders} ms)`)
    const reader = res.body!.getReader()
    await reader.read()
    const tFirst = Date.now() - t0
    assert.ok(tFirst >= 880, `first event after waitMs (${tFirst} ms)`)
    while (!(await reader.read()).done) {}

    const t1 = Date.now()
    const res2 = await message(f, { sid: 'verdict' })
    const dec = new TextDecoder()
    const r2 = res2.body!.getReader()
    let text = ''
    let beforeDelta = 0
    let atDelta = 0
    for (;;) {
      const { done, value } = await r2.read()
      if (done) break
      text += dec.decode(value, { stream: true })
      if (!text.includes('message_delta')) beforeDelta = Date.now() - t1
      else if (!atDelta) atDelta = Date.now() - t1
    }
    assert.ok(beforeDelta < 600, `blocks came early (${beforeDelta} ms)`)
    assert.ok(atDelta >= 880, `message_delta after verdictWaitMs (${atDelta} ms)`)
  } finally {
    await f.stop()
  }
})

test('a verdict: safeguard_results in exactly the given shape; none without verdict', async () => {
  const f = await start({
    script: (sid) => {
      const blocks: Scripted['blocks'] = [
        { text: 'running two' },
        { tool: 'Bash', input: { command: 'rm -rf /tmp/x' } },
        { tool: 'Read', input: { file_path: '/etc/hosts' } },
      ]
      if (sid === 'flag') return { blocks, verdict: 'flagged' }
      if (sid === 'ok') return { blocks, verdict: 'not_flagged' }
      return { blocks }
    },
  })
  try {
    for (const [sid, outcome] of [['flag', 'flagged'], ['ok', 'not_flagged']] as const) {
      const evs = await streamEvents(await message(f, { sid }))
      const ids = evs.filter((e) => e.event === 'content_block_start' && e.data.content_block.type === 'tool_use').map((e) => e.data.content_block.id)
      assert.equal(ids.length, 2)
      const md = evs.find((e) => e.event === 'message_delta')!
      assert.deepEqual(md.data.delta, {
        stop_reason: 'tool_use',
        stop_sequence: null,
        safeguard_results: [
          {
            type: 'dangerous_tool_use',
            status: {
              type: 'available',
              tool_uses: { [ids[0]]: { type: 'evaluated', outcome }, [ids[1]]: { type: 'evaluated', outcome } },
            },
          },
        ],
      })
      assert.ok(md.raw.includes(`"safeguard_results":[{"type":"dangerous_tool_use","status":{"type":"available","tool_uses":{"${ids[0]}":{"type":"evaluated","outcome":"${outcome}"},"${ids[1]}":{"type":"evaluated","outcome":"${outcome}"}}}}]`))
    }
    const plain = await streamEvents(await message(f, { sid: 'none' }))
    const md = plain.find((e) => e.event === 'message_delta')!
    assert.ok(!('safeguard_results' in md.data.delta))
    assert.ok(!md.raw.includes('safeguard'))
  } finally {
    await f.stop()
  }
})
