import { test } from 'node:test'
import assert from 'node:assert/strict'
import { factsFromText, LineScanner } from '../../../src/usage/session/scanner.ts'

function scan(text: string, piece = 7): ReturnType<LineScanner['finish']> {
  const s = new LineScanner()
  const b = Buffer.from(text)
  for (let i = 0; i < b.length; i += piece) s.feed(b, i, Math.min(b.length, i + piece))
  return s.finish()
}

const LINES = [
  '{"parentUuid":"p1","isSidechain":false,"type":"assistant","message":{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5","content":[{"type":"text","text":"Looking."}],"usage":{"input_tokens":10,"output_tokens":50,"cache_read_input_tokens":20000,"cache_creation_input_tokens":5000}},"uuid":"a1"}',
  '{"type":"assistant","isSidechain":true,"message":{"id":"m\\u00e9\\"x\\\\","model":"<synthetic>","usage":{"input_tokens":0,"cache_creation":{"ephemeral_1h_input_tokens":3},"server_tool_use":{"web_search_requests":2}}}}',
  '{"type":"system","subtype":"compact_boundary","isSidechain":false,"content":"Conversation compacted"}',
  '{"type":"assistant","forkedFrom":{"sessionId":"x","messageUuid":"y"},"message":{"id":"msg_old","model":"claude-opus-5-5","usage":{"input_tokens":100}}}',
  '{"type":"assistant","forkedFrom":null,"message":{"id":5,"model":["a"],"usage":[]}}',
  '{"type":"assistant","message":null}',
  '{"type":"assistant","message":[{"id":"a","usage":{}}]}',
  '{"type":"assistant","message":{"id":"a","usage":{"input_tokens":1}},"message":{"id":"b"}}',
  '{"type":"assistant","type":7,"isSidechain":true,"isSidechain":1}',
  '{"nested":{"type":"assistant","message":{"id":"no"}},"type":"user","message":{"content":[{"usage":{"input_tokens":5}}],"usage":{"output_tokens":2.5e3,"x":-0.5,"t":true,"n":null}}}',
  ' { "type" : "assistant" , "message" : { "usage" : { "input_tokens" : 1 } , "id" : "q" } } \r',
  '{}',
  // Not JSON objects, or not JSON:
  '[]', '"x"', '12', 'null', '{', '{"a":}', '{"a":1,}', '{"a" 1}', '{"a":1}}', '{"a":tru}', '{"a":01}', '{"a":"\t"}', '{"a":1} x', '{"a":[1,]}', '{"a":[1}', '',
]

test('the scanner agrees with JSON.parse, whatever the pieces it is fed in', () => {
  for (const line of LINES) {
    const want = factsFromText(line)
    for (const piece of [1, 3, 64, 100000]) assert.deepEqual(scan(line, piece), want, `${line} (pieces of ${piece})`)
  }
})

test('the scanner keeps little, whatever the size of a string', () => {
  const s = new LineScanner()
  s.feed(Buffer.from('{"type":"assistant","message":{"id":"m","model":"claude-opus-5-5","content":[{"type":"text","text":"'))
  const chunk = Buffer.from('abc\\"def'.repeat(100000))
  for (let i = 0; i < 20; i++) {
    s.feed(chunk)
    assert.ok(s.heldBytes() < 4096)
  }
  s.feed(Buffer.from('"}],"usage":{"input_tokens":9}}}'))
  assert.deepEqual(s.finish(), { type: 'assistant', subtype: null, isSidechain: false, forked: false, msgId: 'm', model: 'claude-opus-5-5', usage: { input_tokens: 9 } })
})

test('the scanner: an oversized usage object or model string is not trusted', () => {
  const bigUsage = '{"type":"assistant","message":{"id":"m","usage":{"input_tokens":1,"pad":"' + 'x'.repeat(100_000) + '"}}}'
  assert.equal(scan(bigUsage, 4096)?.usage, null)
  const bigModel = '{"type":"assistant","message":{"id":"m","model":"' + 'x'.repeat(10_000) + '"}}'
  assert.equal(scan(bigModel, 4096)?.model, null)
  assert.equal(scan(bigModel, 4096)?.msgId, 'm')
})
