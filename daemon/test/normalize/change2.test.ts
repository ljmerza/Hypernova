import { test } from 'node:test'
import assert from 'node:assert/strict'
import type { Claim } from '../../src/normalize/contract.ts'
import { iso, json, newReader, T0 } from './fakes.ts'

const user = (uuid: string, at: number, content: unknown, extra: Record<string, unknown> = {}) =>
  ({ type: 'user', uuid, parentUuid: null, timestamp: iso(at), isSidechain: false, message: { role: 'user', content }, ...extra })
const picture = { type: 'image', source: { type: 'base64', media_type: 'image/png', data: 'AAAA' } }

test('a borrowed entry has its keys in the order id, content, at, clientId, lent, bash', () => {
  const { r } = newReader()
  const st = r.openState()
  const lend: Claim = { clientId: 'phone', bash: true, text: 'npm test' }
  st.claim = (content) => (content === null ? lend : null)
  r.readLine(st, { type: 'queue-operation', operation: 'enqueue', timestamp: iso(10) })
  assert.equal(JSON.stringify(st.queue[0]), '{"id":"q:1","content":"npm test","at":' + (T0 + 10) + ',"clientId":"phone","lent":true,"bash":true}')
  // other entries keep the declared order (bash, no lent)
  st.claim = () => ({ clientId: 'desk', bash: true, text: 'ls' })
  r.readLine(st, { type: 'queue-operation', operation: 'enqueue', timestamp: iso(11), content: 'ls' })
  assert.equal(JSON.stringify(st.queue[1]), '{"id":"q:2","content":"ls","at":' + (T0 + 11) + ',"clientId":"desk","bash":true}')
})

test('a command typed together with pasted pictures', () => {
  const { r } = newReader()
  const st = r.openState()
  // pictures before a skill record's text block
  r.readLine(st, user('k1', 1, [picture, picture, { type: 'text', text: '<command-message>review</command-message>\n<command-name>/review</command-name>\n<command-args>this screen</command-args>' }]))
  r.readLine(st, user('k2', 2, [{ type: 'text', text: 'Base directory for this skill: /skills/review\n\nReview it.' }], { isMeta: true, parentUuid: 'k1' }))
  // pictures before a built-in command record's text block
  r.readLine(st, user('k3', 3, [picture, { type: 'text', text: '<command-name>/model</command-name>\n<command-message>model</command-message>\n<command-args>opus</command-args>' }]))
  // a command record's text block followed by a picture block
  r.readLine(st, user('k4', 4, [{ type: 'text', text: '<command-name>/cost</command-name><command-message>cost</command-message><command-args></command-args>' }, picture]))
  // a plain prompt with a picture before its text
  r.readLine(st, user('k5', 5, [picture, { type: 'text', text: 'what is this?' }]))
  assert.deepEqual(json(st.events), [
    { id: 'k1', kind: 'user', ts: T0 + 1, text: '/review this screen', command: { name: '/review', args: 'this screen', kind: 'skill' } },
    { id: 'k3', kind: 'user', ts: T0 + 3, text: '/model opus', command: { name: '/model', args: 'opus', kind: 'local' } },
    { id: 'k4', kind: 'user', ts: T0 + 4, text: '/cost', command: { name: '/cost', args: '', kind: 'local' } },
    { id: 'k5', kind: 'user', ts: T0 + 5, text: '[image]\nwhat is this?' },
  ])
  for (const e of st.events) if ('command' in e) assert.equal((e as any).text.includes('[image]'), false)
  assert.equal(st.firstPrompt, '/review this screen')
  assert.equal(r.derivedTitle(st), '/review this screen')
})

test('a skill given several lines of words', () => {
  const { r } = newReader()
  const st = r.openState()
  const words = 'Look at the login page first.\nThen check the sign-up form.\n\nKeep the changes small.'
  r.readLine(st, user('s1', 1, `<command-message>tidy</command-message>\n<command-name>/tidy</command-name>\n<command-args>${words}</command-args>`))
  r.readLine(st, user('s2', 2, [{ type: 'text', text: 'Base directory for this skill: /skills/tidy\n\nTidy things.' }], { isMeta: true, parentUuid: 's1' }))
  const text = '/tidy ' + words
  assert.deepEqual(json(st.events), [
    { id: 's1', kind: 'user', ts: T0 + 1, text, command: { name: '/tidy', args: words, kind: 'skill' } },
  ])
  assert.deepEqual([...st.changed], ['s1'])
  assert.equal(r.derivedTitle(st), text)
})
