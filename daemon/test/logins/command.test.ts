// `hypernova accounts list | save | switch | main | rename | remove` (docs/LINUX.md) against the real routes, as the owner on the server: the
// command only asks the local API with the admin token, so its words and exit codes are what's tried here. Fake sign-in files in the test's
// own folders; no real sign-in, no network.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { chmodSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon, standInClaude, throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-logins-cmd-', { real: true, clean: true, quiet: true, ports: true, codex: 'codex' })
standInClaude(place)
const daemon = await pairedDaemon({ token: 'logins-cmd-device-token-0123456789' })
const { runAccounts } = await import('../../src/cli/accounts.ts')
const machine = { stateDir: place.support, localPort: daemon.local } as any

const creds = join(place.claude!, '.credentials.json')
const config = join(place.claude!, '.claude.json')
const credsText = (tag: string) => JSON.stringify({ claudeAiOauth: { accessToken: `sk-ant-oat01-FAKE-${tag}-a`, refreshToken: `sk-ant-ort01-FAKE-${tag}-r`, expiresAt: 4102444800000, scopes: ['user:inference'], subscriptionType: 'pro' } })
const signIn = (who: string) => {
  writeFileSync(creds, credsText(who))
  chmodSync(creds, 0o600)
  writeFileSync(config, JSON.stringify({ oauthAccount: { accountUuid: `${who}-uuid`, emailAddress: `${who}@example.invalid` } }, null, 2) + '\n')
}

async function run(words: string[], o: { yes?: boolean; answer?: boolean | null } = {}): Promise<{ code: number; out: string[]; err: string[]; asked: string[] }> {
  const out: string[] = []
  const err: string[] = []
  const asked: string[] = []
  const code = await runAccounts(machine, words, {
    out: (s) => void out.push(s),
    err: (s) => void err.push(s),
    // null: no terminal to ask on; true or false: what the person types.
    ask: o.answer === undefined || o.answer === null ? null : async (q) => (asked.push(q), o.answer as boolean),
  })
  return { code, out, err, asked }
}

test('list says the sign-in nothing has saved yet, and how to save it', async () => {
  signIn('one')
  const r = await run(['list'])
  assert.equal(r.code, 0, r.err.join('\n'))
  const text = r.out.join('\n')
  assert.match(text, /Claude Code/)
  assert.match(text, /none saved/)
  assert.match(text, /live: not saved yet \(one@example\.invalid\)/)
  assert.match(text, /hypernova accounts save <name>/)
  assert.ok(!text.includes('FAKE'))
})

test('save names the live sign-in; the first is main; list marks main and live; a second save of the same one is refused with the server’s words', async () => {
  const saved = await run(['save', 'Home'])
  assert.equal(saved.code, 0, saved.err.join('\n'))
  assert.match(saved.out.join('\n'), /Saved Claude Code’s live sign-in as “Home” \(main\)/)
  signIn('two')
  assert.equal((await run(['save', 'Work'])).code, 0)
  const listed = (await run(['list'])).out.join('\n')
  assert.match(listed, /Home .*main.*one@example\.invalid/)
  assert.match(listed, /Work .*live.*two@example\.invalid/)
  const again = await run(['save', 'Third'])
  assert.equal(again.code, 1)
  assert.match(again.err.join('\n'), /already saved as “Work”/)
})

test('switch shows the server’s ask and, with nobody to ask and no --yes, changes nothing; a yes changes it', async () => {
  const noAsk = await run(['switch', 'Home'])
  assert.equal(noAsk.code, 1)
  assert.match(noAsk.out.concat(noAsk.err).join('\n'), /from “Work” to “Home”/)
  assert.match(noAsk.err.join('\n'), /--yes/)
  assert.equal(readFileSync(creds, 'utf8'), credsText('two'))

  const no = await run(['switch', 'Home'], { answer: false })
  assert.equal(no.code, 1)
  assert.equal(no.asked.length, 1)
  assert.equal(readFileSync(creds, 'utf8'), credsText('two'))

  const yes = await run(['switch', 'Home'], { answer: true })
  assert.equal(yes.code, 0, yes.err.join('\n'))
  assert.match(yes.out.join('\n'), /Switched Claude Code to “Home”/)
  assert.equal(readFileSync(creds, 'utf8'), credsText('one'))

  const flag = await run(['switch', 'Work', '--yes'])
  assert.equal(flag.code, 0, flag.err.join('\n'))
  assert.equal(readFileSync(creds, 'utf8'), credsText('two'))
  const main = await run(['switch', '--main', '--yes'])
  assert.equal(main.code, 0, main.err.join('\n'))
  assert.equal(readFileSync(creds, 'utf8'), credsText('one'))
  assert.match((await run(['switch', 'Home', '--yes'])).out.join('\n'), /already|Home/)
})

test('main, rename and remove; the server’s refusals come out as words and exit 1', async () => {
  assert.equal((await run(['rename', 'Work', 'Office'])).code, 0)
  assert.equal((await run(['main', 'Office'])).code, 0)
  const live = await run(['remove', 'Home'])
  assert.equal(live.code, 1)
  assert.match(live.err.join('\n'), /live now/)
  assert.equal((await run(['switch', 'Office', '--yes'])).code, 0)
  const gone = await run(['remove', 'Home'])
  assert.equal(gone.code, 0, gone.err.join('\n'))
  assert.match(gone.out.join('\n'), /Removed “Home”/)
  assert.doesNotMatch((await run(['list'])).out.join('\n'), /Home/)
})

test('--json prints the list as the server gives it; the engine can be named; what doesn’t fit is a usage error (exit 2)', async () => {
  const j = await run(['list', '--json'])
  assert.equal(j.code, 0)
  assert.equal(JSON.parse(j.out.join('\n')).engines[0].engine, 'claude')
  assert.equal((await run(['list', '--engine', 'claude'])).code, 0)
  for (const bad of [[], ['nonsense'], ['save'], ['switch'], ['rename', 'a'], ['remove'], ['main'], ['list', '--engine', 'gemini'], ['save', 'a', 'b'], ['switch', 'a', '--bogus']]) {
    const r = await run(bad)
    assert.equal(r.code, 2, JSON.stringify(bad))
    assert.match(r.err.join('\n'), /usage: hypernova accounts/, JSON.stringify(bad))
  }
  // An engine this server doesn't have is the server's refusal, not a usage error.
  const codex = await run(['save', 'x', '--engine', 'codex'])
  assert.equal(codex.code, 1)
})
