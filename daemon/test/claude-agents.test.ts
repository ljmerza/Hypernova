// settings.claudeAgents: sessions live in Claude Code's own background daemon (`claude agents`).
// The registry's "bg" entries count as live sessions with their job id; the phone reaches one
// through `claude attach <job>` in a shared terminal, never a fork; a new one starts with
// `claude --bg`. A stand-in claude registers a job as Claude Code does and draws an empty input box
// when attached; a job named "gone0000" refuses to attach, as one that was removed does.
import { test, after, mock } from 'node:test'
import assert from 'node:assert/strict'
import { spawn, type ChildProcess } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { chmodSync, copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, symlinkSync, utimesSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { join } from 'node:path'
import { addPhone, scratchDir, usePorts } from './helpers/e2e.ts'

const scratch = scratchDir('hn-agents-', false)
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
// A machine that's been up for a day, whatever this one's real uptime: a real pid with a start time a minute old is only
// looked at by the code under test if the machine booted before that, and reboot.ts skips it otherwise.
process.env.HYPERNOVA_BOOTED_AT = String(Date.now() - 24 * 3600_000)
process.env.HOME = join(scratch, 'home')
process.env.ZDOTDIR = join(scratch, 'zdot')
process.env.FAKE_AGENTS_DIR = join(scratch, 'fake')
for (const d of [process.env.HOME, process.env.ZDOTDIR, process.env.FAKE_AGENTS_DIR]) mkdirSync(d, { recursive: true })
const registry = join(process.env.CLAUDE_CONFIG_DIR, 'sessions')
mkdirSync(registry, { recursive: true })
// Laid out as Claude Code's own install is: a file named for its version, `claude` a link to it.
mkdirSync(join(scratch, 'versions'))
mkdirSync(join(scratch, 'bin'))
const fake = join(scratch, 'versions', '2.1.314')
writeFileSync(
  fake,
  `#!/bin/sh
S="$FAKE_AGENTS_DIR"
case "$1" in
  --bg)
    echo "$*" > "$S/bg-args"
    if [ -e "$S/bg-refuses" ]; then echo "Couldn't start" >&2; exit 1; fi
    # bg-as: "<job> <session id>" for this one, in place of the usual pair.
    J=feedbeef; I=feedbeef-0000-4000-8000-000000000001
    if [ -e "$S/bg-as" ]; then read -r J I < "$S/bg-as"; fi
    # bg-blocked: stopped on a dialog before its first prompt, as Claude Code 2.1.323 is on new MCP servers:
    # its state file says so and names its session, and nothing is in the registry until it's answered.
    if [ -e "$S/bg-blocked" ]; then
      mkdir -p "$CLAUDE_CONFIG_DIR/jobs/$J"
      printf '{"state":"blocked","needs":"approve 3 new project MCP servers (alpha, bravo, charlie) — attach to respond","sessionId":"%s"}' "$I" > "$CLAUDE_CONFIG_DIR/jobs/$J/state.json"
      echo "backgrounded · $J · fake"
      exit 0
    fi
    sleep 30 >/dev/null 2>&1 &
    printf '{"pid":%s,"sessionId":"%s","cwd":"%s","kind":"bg","jobId":"%s","status":"idle","updatedAt":%s000}' "$!" "$I" "$PWD" "$J" "$(date +%s)" > "$CLAUDE_CONFIG_DIR/sessions/$!.json"
    echo "backgrounded · $J · fake"
    ;;
  attach)
    echo "$2" > "$S/attached"
    if [ "$2" = "gone0000" ] || [ "$2" = "dead0000" ]; then echo "No background session $2" >&2; exit 1; fi
    # btw*: Claude Code's /btw panel (fixtures/fake-claude-btw.mjs).
    case "$2" in btw*) exec "${process.execPath}" "${join(import.meta.dirname, 'fixtures', 'fake-claude-btw.mjs')}" "$2" ;; esac
    if [ "$2" = "drift000" ]; then printf '\\033]0;Some other session\\007\\n────────────────────\\n❯ \\n────────────────────\\n'; exec sleep 30; fi
    if [ "$2" = "ask00000" ]; then printf '\\n Do you want to proceed?\\n ❯ 1. Yes\\n   2. No\\n'; exec sleep 30; fi
    # Claude Code's own permission dialog (the Arc screen); keys pressed into it land in a file.
    # permdrft: the same, under another session's title (the holder drifted to another view).
    if [ "$2" = "perm0000" ] || [ "$2" = "permdrft" ] || [ "$2" = "login000" ]; then
      [ "$2" = "permdrft" ] && printf '\\033]0;Some other session\\007'
      cat "$S/perm-screen.txt"; stty -echo 2>/dev/null; exec cat > "$S/keys-$2"
    fi
    # form0000: AskUserQuestion's form of several questions (form-screen.txt); its keys, arrows
    # included, land in a file as they come.
    if [ "$2" = "form0000" ]; then
      cat "$S/form-screen.txt"; stty -echo -icanon min 1 time 0 2>/dev/null; exec cat > "$S/keys-$2"
    fi
    # decaf*: a job's MCP servers dialog before its first prompt (mcp-screen.txt); keys land in a file.
    case "$2" in decaf*) cat "$S/mcp-screen.txt"; stty -echo 2>/dev/null; exec cat > "$S/keys-$2" ;; esac
    # hb*: the dialog of an ask handed back (perm-screen.txt) until a key answers it (that key lands
    # in keys-<job>-<n>, n counting attaches), then the input box. hbdrift0's first attach shows
    # another session's title, as a holder that drifted does.
    case "$2" in hb*)
      n=$(( $(cat "$S/n-$2" 2>/dev/null || echo 0) + 1 )); echo $n > "$S/n-$2"
      [ "$2" = hbdrift0 ] && [ $n = 1 ] && printf '\\033]0;Some other session\\007'
      cat "$S/perm-screen.txt"; stty -echo -icanon min 1 time 0 2>/dev/null
      dd bs=1 count=1 2>/dev/null > "$S/keys-$2-$n"
      printf '\\033[2J\\033[H\\n────────────────────\\n❯ \\n────────────────────\\n'
      exec sleep 30 ;;
    esac
    # mode*: Claude Code's mode line under the box, Shift+Tab cycling it. Each attach is counted and
    # its Shift+Tabs land in keys-<job>-<n>. modedrft's first attach and every one of modestuk's
    # show another session (its title), as a holder that drifted does.
    case "$2" in mode*)
      n=$(( $(cat "$S/n-$2" 2>/dev/null || echo 0) + 1 )); echo $n > "$S/n-$2"
      t=Mine; [ "$2" = modestuk ] && t='Some other session'; [ "$2" = modedrft ] && [ $n = 1 ] && t='Some other session'
      m=0
      draw() {
        case $m in 0) l='manual mode on';; 1) l='accept edits on';; *) l='plan mode on';; esac
        printf '\\033[2J\\033[H\\033]0;%s\\007\\n────────────────────\\n❯ \\n────────────────────\\n  ⏵⏵ %s (shift+tab to cycle)\\n' "$t" "$l"
      }
      stty -echo -icanon min 1 time 0 2>/dev/null; draw
      while k=$(dd bs=3 count=1 2>/dev/null) && [ -n "$k" ]; do
        case "$k" in *Z*) echo shift-tab >> "$S/keys-$2-$n"; m=$(( (m + 1) % 3 )); draw ;; esac
      done
      exit 0 ;;
    esac
    # eff*: an input box that takes a typed line (echoed into it) and empties on Enter; each line
    # lands in typed-<job>. effstuk* show another session (its title) on every attach, effdrft*
    # on the first one only (attaches counted in n-<job>).
    case "$2" in eff*)
      n=$(( $(cat "$S/n-$2" 2>/dev/null || echo 0) + 1 )); echo $n > "$S/n-$2"
      t=Mine; case "$2" in effstuk*) t='Some other session' ;; effdrft*) [ $n = 1 ] && t='Some other session' ;; esac
      draw() { printf '\\033[2J\\033[H\\033]0;%s\\007\\n────────────────────\\n❯ \\n────────────────────\\n\\033[3;3H' "$t"; }
      stty echo icanon 2>/dev/null; draw
      while IFS= read -r l; do echo "$l" >> "$S/typed-$2"; draw; done
      exit 0 ;;
    esac
    printf '\\n────────────────────\\n❯ \\n────────────────────\\n'
    exec sleep 30
    ;;
  --version) echo "2.1.314 (Claude Code)" ;;
  stop|rm|respawn)
    echo "$1 $2" >> "$S/verbs"
    if [ "$2" = "dirty000" ]; then echo "Not deleted: the worktree has unpushed commits" >&2; exit 1; fi
    case "$2" in nore*) echo "Couldn't respawn $2: it isn't running" >&2; exit 1 ;; esac
    echo "Deleted $2"
    ;;
  *) exec sleep 30 ;;
esac
`,
)
chmodSync(fake, 0o755)
const claudeLink = join(scratch, 'bin', 'claude')
symlinkSync(fake, claudeLink)
process.env.CLAUDE_BIN = claudeLink
// The phone API, for the routes (POST /api/chats/<id>/ask-mode).
const { api: API } = await usePorts()

const hub = await import('../src/hub.ts')
const { addDevice, settings } = await import('../src/store.ts')
const { answerMenu, attachAgentsTerm, attachDrifted, attachWaitingJobs, createAgentsSession, createSharedSession, endTermAndWait, scanTerms, termOf, watchMenus } = await import('../src/terms.ts')
const { setDeleted } = await import('../src/deleted.ts')
const { setReplaced } = await import('../src/rewound.ts')
const { agentJobCommand, parseAgentList, ranAsJob } = await import('../src/claude-agents.ts')
const { heldReady, promptSession, startServers } = await import('../src/http.ts')
const { askAside } = await import('../src/aside.ts')
const { heldOf } = await import('../src/held.ts')
const TOKEN = 'test-device-token-agents-0123456789'
addPhone(addDevice, TOKEN, { name: 'Phone', model: 'P' })
const closeServers = startServers()

function post(path: string, body: object): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const req = request({ host: '127.0.0.1', port: API, method: 'POST', path, headers: { host: `127.0.0.1:${API}`, protocol: '2', authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' } }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, json: data ? JSON.parse(data) : null }))
    })
    req.on('error', reject)
    req.end(JSON.stringify(body))
  })
}

const procs: ChildProcess[] = []
after(async () => {
  await closeServers()
  for (const p of procs) p.kill('SIGKILL')
  // The holders the tests started, and the jobs the stand-in's --bg left running.
  const terms = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  for (const dir of [terms, registry]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  rmSync(scratch, { recursive: true, force: true })
})

/** A `claude agents` job for session [id], registered as Claude Code registers a background one. */
const listed: { id: string; sessionId: string; cwd: string; state: string }[] = []
function job(id: string, jobId: string, status = 'idle', o: { name?: string; spare?: boolean; version?: string } = {}): number {
  const p = spawn('sleep', ['30'], { stdio: 'ignore' })
  procs.push(p)
  writeFileSync(join(registry, `${p.pid}.json`), JSON.stringify({ pid: p.pid, sessionId: id, cwd: scratch, kind: 'bg', jobId, status, updatedAt: Date.now(), ...(o.name ? { name: o.name } : {}), ...(o.version ? { version: o.version } : {}) }))
  if (!o.spare && !listed.some((j) => j.sessionId === id)) listed.push({ id: jobId, sessionId: id, cwd: scratch, state: 'working' })
  if (!o.spare && settings.claudeAgents === true) hub.applyAgentList([...listed])
  return p.pid!
}

test('setting off: a claude agents entry in the registry is passed over, as before', () => {
  settings.claudeAgents = false
  job('agents-off-1', 'aaaa0001')
  hub.pollRegistry()
  assert.equal(hub.getSession('agents-off-1'), undefined)
  assert.equal(hub.agentJobOf('agents-off-1'), null)
})

test('the setting from the phone: POST /api/claude-engine {asJobs}, saved, said to every phone, taken without a restart', async () => {
  settings.claudeAgents = false
  const feed: any[] = []
  hub.addClient({ send: (s) => feed.push(JSON.parse(s)) })
  const bad = await post('/api/claude-engine', { asJobs: 'yes' })
  assert.equal(bad.status, 400)
  assert.equal(bad.json.refusal.cause, 'setting_wrong')
  assert.equal(settings.claudeAgents, false)
  const saved = () => JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'settings.json'), 'utf8')).claudeAgents
  const on = await post('/api/claude-engine', { asJobs: true })
  assert.equal(on.status, 200, JSON.stringify(on.json))
  assert.equal(on.json.claude.asJobs, true)
  assert.equal(settings.claudeAgents, true)
  assert.equal(saved(), true)
  assert.ok(feed.some((m) => m.topic === 'claude.changed' && m.claude.asJobs === true))
  // The registry's next look takes the job, no restart.
  job('agents-route-1', 'rout0001')
  hub.pollRegistry()
  assert.equal(hub.agentJobOf('agents-route-1'), 'rout0001')
  const off = await post('/api/claude-engine', { asJobs: false })
  assert.equal(off.json.claude.asJobs, false)
  assert.equal(saved(), false)
  assert.ok(feed.some((m) => m.topic === 'claude.changed' && m.claude.asJobs === false))
  settings.claudeAgents = true
})

test('setting on: a claude agents session is live, with the job id claude attach takes', () => {
  settings.claudeAgents = true
  const pid = job('agents-on-1', 'bbbb0001')
  hub.pollRegistry()
  assert.equal(hub.getSession('agents-on-1')?.pid, pid)
  assert.equal(hub.agentJobOf('agents-on-1'), 'bbbb0001')
  // Idle with its process running: the phone offers Stop.
  assert.equal(hub.listSessions().find((s) => s.ref === 'agents-on-1')?.engineBusy, true)
  assert.equal(hub.isLiveTerminal('agents-on-1'), true)
  assert.equal(hub.sessionOfAgentJob('bbbb0001'), 'agents-on-1')
  assert.equal(hub.sessionOfAgentJob('nope0000'), null)
})

test('attachAgentsTerm: `claude attach <job>` in a shared terminal of the session, ready once the box shows', async () => {
  settings.claudeAgents = true
  job('agents-attach-1', 'cccc0001')
  hub.pollRegistry()
  const tid = await attachAgentsTerm('agents-attach-1', scratch, 'cccc0001')
  assert.ok(tid, 'a holder with the input box')
  assert.equal(readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'attached'), 'utf8').trim(), 'cccc0001')
  scanTerms()
  assert.equal(termOf('agents-attach-1'), tid)
  // Asked again: the same terminal, not a second one.
  assert.equal(await attachAgentsTerm('agents-attach-1', scratch, 'cccc0001'), tid)
})

test('a job claude attach refuses (removed): null at once, not after the whole wait', async () => {
  settings.claudeAgents = true
  const t0 = Date.now()
  assert.equal(await attachAgentsTerm('agents-gone-1', scratch, 'gone0000'), null)
  assert.ok(Date.now() - t0 < 8000, `gave up after ${Date.now() - t0} ms`)
})

test('promptSession never forks a claude agents session: a terminal that won’t open is a 409', async () => {
  settings.claudeAgents = true
  job('agents-prompt-1', 'gone0000')
  hub.pollRegistry()
  const before = hub.listSessions().length
  await assert.rejects(promptSession('agents-prompt-1', 'hello'), (e: any) => e.status === 409 && e.code === 'tty_occupied')
  assert.equal(hub.listSessions().length, before, 'no fork, no resume')
})

test('createAgentsSession: `claude --bg` with the phone’s choices, the session id read from the registry', async () => {
  settings.claudeAgents = true
  const sid = await createAgentsSession({ cwd: scratch, model: 'sonnet', permissionMode: 'acceptEdits', prompt: 'Tidy the README' })
  assert.equal(sid, 'feedbeef-0000-4000-8000-000000000001')
  const args = readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'bg-args'), 'utf8').trim()
  assert.match(args, /^--bg --model sonnet --permission-mode acceptEdits /)
  assert.match(args, /-- Tidy the README$/)
  assert.equal(hub.getSession(sid)?.heading, 'Tidy the README')
  assert.equal(hub.getSession(sid)?.workFolder, scratch)
})

test('createAgentsSession: a job stopped on a dialog before its first prompt (nothing registered) is read from its state file, and claude attach shows the dialog at once', async () => {
  // The owner (2026-11-12): a new session in a folder with new MCP servers "kind of gets stuck and I need to send a message in
  // order to display the pop-up". Before: 15 s of waiting for the registry, then 409, and the dialog only after a message attached.
  settings.claudeAgents = true
  const S = process.env.FAKE_AGENTS_DIR!
  const id = 'agents-mcpstart-0000-4000-8000-000000000001'
  writeFileSync(join(S, 'mcp-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'checklist-screens', 'mcp-three.txt')))
  writeFileSync(join(S, 'bg-as'), `decaf001 ${id}\n`)
  writeFileSync(join(S, 'bg-blocked'), '')
  try {
    const t0 = Date.now()
    const sid = await createAgentsSession({ cwd: scratch, prompt: 'Tidy the README' })
    assert.equal(sid, id)
    assert.ok(Date.now() - t0 < 5000, `answered after ${Date.now() - t0} ms`)
    assert.equal(hub.agentJobOf(id), 'decaf001')
    // No message sent: claude attach of its own, and the dialog on the session.
    const t1 = Date.now()
    while (!termOf(id) && Date.now() - t1 < 8000) {
      scanTerms()
      await new Promise((ok) => setTimeout(ok, 100))
    }
    assert.ok(termOf(id), 'a claude attach holder')
    assert.equal(readFileSync(join(S, 'attached'), 'utf8').trim(), 'decaf001')
    await settleMenus(id, (m: any) => m?.submit != null)
    const menu = hub.getSession(id)!.dialog!
    assert.equal(menu.heading, '3 new MCP servers found in this project')
    assert.deepEqual(menu.alternatives.map((o) => o.caption), ['alpha', 'bravo', 'charlie', 'Enable selected'])
    // claude agents lists it blocked: it needs you, and the card says what, not "… — attach to respond".
    hub.applyAgentList([{ id: 'decaf001', sessionId: id, cwd: scratch, state: 'blocked' }])
    const s = hub.listSessions().find((x) => x.ref === id)!
    assert.equal(s.condition, 'your_turn')
    assert.equal(s.inquiry ?? null, null)
    assert.equal(s.busyWith ?? null, null)
    // The log says it by kind, never with the dialog's words.
    const logged = readdirSync(process.env.HYPERNOVA_LOGS!).map((f) => readFileSync(join(process.env.HYPERNOVA_LOGS!, f), 'utf8')).join('')
    assert.match(logged, /menu before the first prompt in agents-m \(checklist of 4, claude agents job, (launching|your_turn)\)/)
    assert.doesNotMatch(logged, /MCP servers found/)
  } finally {
    rmSync(join(S, 'bg-blocked'), { force: true })
    rmSync(join(S, 'bg-as'), { force: true })
  }
})

test('attachAgentsTerm: Claude asking something (no input box) is still an open terminal, so typing says why', async () => {
  settings.claudeAgents = true
  job('agents-ask-1', 'ask00000', 'waiting')
  hub.pollRegistry()
  const t0 = Date.now()
  const tid = await attachAgentsTerm('agents-ask-1', scratch, 'ask00000')
  assert.ok(tid, 'the holder, not null ("didn’t open")')
  assert.ok(Date.now() - t0 < 8000, `waited ${Date.now() - t0} ms for a box that isn’t coming`)
})

test('attachAgentsTerm: a screen with no box and no word from the registry is kept once the wait is over', async () => {
  settings.claudeAgents = true
  const tid = await attachAgentsTerm('agents-ask-2', scratch, 'ask00000', 1500)
  assert.ok(tid)
})

test('parseAgentList: the background jobs of claude agents --json --all, nothing else', () => {
  const out = JSON.stringify([
    { id: 'dddd0001', cwd: '/w', kind: 'background', sessionId: 'agents-list-1', name: 'One', state: 'done' },
    { cwd: '/w', kind: 'interactive', sessionId: 'not-a-job', status: 'idle' },
    { id: 'dddd0002', kind: 'background', sessionId: 'no-cwd' },
  ])
  assert.deepEqual(parseAgentList(out)?.map((j) => j.id), ['dddd0001'])
  assert.equal(parseAgentList('not json'), null)
  assert.equal(parseAgentList('{}'), null)
})

test('applyAgentList: every job is a session, finished and stopped ones too, with its job id; a job gone from the list ends', () => {
  settings.claudeAgents = true
  transcript('agents-done-1')
  hub.applyAgentList([
    { id: 'eeee0001', sessionId: 'agents-done-1', cwd: scratch, name: 'Finished one', state: 'done', startedAt: 1000 },
    { id: 'eeee0002', sessionId: 'agents-blocked-1', cwd: scratch, name: 'Stopped on a question', state: 'blocked', startedAt: 1000 },
  ])
  const done = hub.getSession('agents-done-1')
  assert.equal(done?.condition, 'resting', 'on Home (done), not History (ended)')
  assert.equal(done?.heading, 'Finished one')
  assert.equal(hub.agentJobOf('agents-done-1'), 'eeee0001')
  assert.equal(hub.getSession('agents-blocked-1')?.condition, 'your_turn')
  hub.applyAgentList([{ id: 'eeee0002', sessionId: 'agents-blocked-1', cwd: scratch, state: 'blocked' }])
  assert.equal(hub.getSession('agents-done-1')?.condition, 'over')
  assert.equal(hub.agentJobOf('agents-done-1'), null)
})

test('a running job claude agents shows as blocked waits on the owner, though the registry says idle', () => {
  settings.claudeAgents = true
  job('agents-blocked-2', 'eeee0003', 'idle')
  hub.applyAgentList([{ id: 'eeee0003', sessionId: 'agents-blocked-2', cwd: scratch, state: 'blocked' }])
  hub.pollRegistry()
  assert.equal(hub.getSession('agents-blocked-2')?.condition, 'your_turn')
})

test('promptSession: a finished job (no process) is typed into through claude attach, never resumed as a copy', async () => {
  settings.claudeAgents = true
  hub.applyAgentList([{ id: 'ffff0001', sessionId: 'agents-wake-1', cwd: scratch, state: 'done' }])
  const before = hub.listSessions().length
  // The stand-in's box never empties on Enter, so the send itself comes back "not sent": what
  // counts here is where it went.
  await promptSession('agents-wake-1', 'and one more thing').catch((e) => assert.ok(['undelivered', 'unnoticed'].includes(e.code), e.message))
  assert.equal(readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'attached'), 'utf8').trim(), 'ffff0001')
  assert.equal(hub.listSessions().length, before, 'no fork, no resume')
})

test('a claude agents session says its job id to the phone; one forgotten is gone from the list', () => {
  settings.claudeAgents = true
  hub.applyAgentList([{ id: 'abab0001', sessionId: 'agents-forget-1', cwd: scratch, state: 'done' }])
  assert.equal(hub.listSessions().find((s) => s.ref === 'agents-forget-1')?.runsAsJob, 'abab0001')
  // Done, no process: nothing for claude stop, so the phone doesn't offer it.
  assert.equal(hub.listSessions().find((s) => s.ref === 'agents-forget-1')?.engineBusy, false)
  hub.forgetSession('agents-forget-1')
  assert.equal(hub.getSession('agents-forget-1'), undefined)
  assert.equal(hub.agentJobOf('agents-forget-1'), null)
})

test('agentJobCommand: claude stop / rm with the job id, and Claude Code’s words when it refuses', async () => {
  assert.deepEqual(await agentJobCommand('stop', 'abab0002'), { ok: true, said: 'Deleted abab0002' })
  const r = await agentJobCommand('rm', 'dirty000')
  assert.equal(r.ok, false)
  assert.match(r.said, /unpushed commits/)
  assert.match(readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'verbs'), 'utf8'), /^stop abab0002\nrm dirty000\n$/)
})

/** A job's state file as Claude Code writes it, with what it waits for ([needs]). */
function jobState(job: string, needs: string): void {
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'jobs', job)
  mkdirSync(dir, { recursive: true })
  writeFileSync(join(dir, 'state.json'), JSON.stringify({ state: 'blocked', needs }))
}

test('a blocked job that asked in words has its question, not "waiting in the terminal"; a dialog has none', () => {
  settings.claudeAgents = true
  job('agents-q-1', 'qqqq0001', 'idle')
  jobState('qqqq0001', 'Say "go" when the bridge is awake')
  job('agents-q-2', 'qqqq0002', 'waiting')
  jobState('qqqq0002', 'approve Bash: rm -rf build')
  hub.applyAgentList([
    { id: 'qqqq0001', sessionId: 'agents-q-1', cwd: scratch, state: 'blocked' },
    { id: 'qqqq0002', sessionId: 'agents-q-2', cwd: scratch, state: 'blocked' },
    { id: 'qqqq0003', sessionId: 'agents-q-3', cwd: scratch, state: 'blocked' },
  ])
  jobState('qqqq0003', 'Complete steps 1–3, then tell me')
  hub.pollRegistry()
  const asked = hub.listSessions().find((s) => s.ref === 'agents-q-1')
  assert.equal(asked?.condition, 'your_turn')
  assert.equal(asked?.inquiry, 'Say "go" when the bridge is awake')
  assert.equal(asked?.busyWith, 'Say "go" when the bridge is awake')
  const dialog = hub.listSessions().find((s) => s.ref === 'agents-q-2')
  assert.equal(dialog?.condition, 'your_turn')
  assert.equal(dialog?.inquiry ?? null, null)
  // Stopped (no process): what it waits for is a reply, read on the next list.
  hub.applyAgentList([{ id: 'qqqq0003', sessionId: 'agents-q-3', cwd: scratch, state: 'blocked' }])
  assert.equal(hub.getSession('agents-q-3')?.inquiry, 'Complete steps 1–3, then tell me')
})

test('a spare Claude Code started ahead (registered "bg", not listed by claude agents) is no session', () => {
  settings.claudeAgents = true
  job('agents-spare-1', 'spar0001', 'idle', { spare: true })
  hub.pollRegistry()
  assert.equal(hub.getSession('agents-spare-1'), undefined)
  assert.equal(hub.agentJobOf('agents-spare-1'), null)
})

test('a claude attach holder that drifted to another session is replaced, never typed into', async () => {
  settings.claudeAgents = true
  job('agents-drift-1', 'drift000', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  const first = await attachAgentsTerm('agents-drift-1', scratch, 'drift000')
  assert.ok(first)
  scanTerms()
  const t0 = Date.now()
  while (!attachDrifted(first!, 'agents-drift-1') && Date.now() - t0 < 5000) await new Promise((ok) => setTimeout(ok, 100))
  assert.equal(attachDrifted(first!, 'agents-drift-1'), true, 'its title is another session’s')
  const second = await attachAgentsTerm('agents-drift-1', scratch, 'drift000')
  assert.ok(second)
  assert.notEqual(second, first, 'a fresh claude attach, not the drifted one')
})

test('attachDrifted: a holder showing its own session (title = its registry name) has not drifted', async () => {
  settings.claudeAgents = true
  job('agents-own-1', 'cccc0002', 'idle', { name: 'Own name' })
  hub.pollRegistry()
  const tid = await attachAgentsTerm('agents-own-1', scratch, 'cccc0002')
  assert.ok(tid)
  assert.equal(attachDrifted(tid!, 'agents-own-1'), false)
})

/** Look at the terminals until session [id]'s menu (or its absence) holds, as the daemon does every 0.8 s. */
async function settleMenus(id: string, want: (m: unknown) => boolean): Promise<void> {
  const t0 = Date.now()
  while (Date.now() - t0 < 6000) {
    await watchMenus()
    if (want(hub.getSession(id)?.dialog ?? null)) return
    await new Promise((ok) => setTimeout(ok, 200))
  }
}

test('Claude Code’s own permission dialog through claude attach: a menu with permission, needs you though the registry says busy, Allow presses Enter there', async () => {
  settings.claudeAgents = true
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'perm-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'permission-screens', 'attach-ask-rule.txt')))
  // The Arc session as it was: a job at work, its registry "busy", no approval open.
  job('agents-perm-1', 'perm0000', 'busy')
  hub.pollRegistry()
  assert.equal(hub.getSession('agents-perm-1')?.condition, 'busy')
  const tid = await attachAgentsTerm('agents-perm-1', scratch, 'perm0000', 1500)
  assert.ok(tid)
  scanTerms()
  assert.equal(termOf('agents-perm-1'), tid)
  await settleMenus('agents-perm-1', (m) => m !== null)
  const s = hub.getSession('agents-perm-1')!
  assert.equal(s.dialog?.permission?.function, 'Bash command')
  assert.match(s.dialog?.permission?.invocation ?? '', /check\.py http:\/\/192\.168\.1\.76:8108 \/healthz/)
  assert.equal(s.condition, 'your_turn')
  assert.match(s.busyWith ?? '', /^Bash command: \/media\/cubxi\/docker\/projects\/arc\/\.venv\/bin\/python/)
  // The registry still says busy, and a tool call elsewhere says working: it still needs you.
  hub.pollRegistry()
  hub.setState('agents-perm-1', 'busy', 'Read: x')
  assert.equal(hub.getSession('agents-perm-1')?.condition, 'your_turn')
  // Held prompts wait for it (http.ts, heldReady).
  assert.equal(heldReady('agents-perm-1'), 'wait')
  // Allow: option 0, where the cursor already is, so Enter goes in.
  assert.deepEqual(await answerMenu(tid!, s.dialog!.ref, { choice: 0 }), { ok: true })
  const keys = join(process.env.FAKE_AGENTS_DIR!, 'keys-perm0000')
  const t0 = Date.now()
  while (!(existsSync(keys) && readFileSync(keys, 'utf8').includes('\n')) && Date.now() - t0 < 3000) await new Promise((ok) => setTimeout(ok, 50))
  assert.equal(readFileSync(keys, 'utf8'), '\n', 'Enter, nothing else')
  assert.equal(hub.getSession('agents-perm-1')?.dialog, null)
})

test('a question form of several questions: its steps on the menu, Back/Next and a jump press ← and → there', async () => {
  settings.claudeAgents = true
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'form-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'question-screens', 'two-questions.txt')))
  job('agents-form-1', 'form0000', 'busy')
  hub.pollRegistry()
  const tid = await attachAgentsTerm('agents-form-1', scratch, 'form0000', 1500)
  assert.ok(tid)
  scanTerms()
  await settleMenus('agents-form-1', (m) => m !== null)
  const menu = hub.getSession('agents-form-1')!.dialog!
  assert.deepEqual(menu.pages, { captions: ['Versioning', 'First version'], repliedTo: [false, false] })
  const keys = join(process.env.FAKE_AGENTS_DIR!, 'keys-form0000')
  const pressed = async (n: number) => {
    const t0 = Date.now()
    while (!(existsSync(keys) && readFileSync(keys, 'utf8').length >= n) && Date.now() - t0 < 3000) await new Promise((ok) => setTimeout(ok, 50))
    return readFileSync(keys, 'utf8')
  }
  // Next: one →.
  assert.deepEqual(await answerMenu(tid!, menu.ref, { move: 1 }), { ok: true })
  assert.equal(await pressed(3), '\x1b[C')
  assert.equal(hub.getSession('agents-form-1')?.dialog, null, 'off the session until the next look')
  await settleMenus('agents-form-1', (m) => m !== null)
  // Back: one ←.
  assert.deepEqual(await answerMenu(tid!, menu.ref, { move: -1 }), { ok: true })
  assert.equal(await pressed(6), '\x1b[C\x1b[D')
  await settleMenus('agents-form-1', (m) => m !== null)
  // Straight to Submit (step 2 of two questions): ← twice (to the first, wherever it was), → twice.
  assert.deepEqual(await answerMenu(tid!, menu.ref, { step: 2 }), { ok: true })
  assert.equal(await pressed(18), '\x1b[C\x1b[D' + '\x1b[D\x1b[D\x1b[C\x1b[C')
  await settleMenus('agents-form-1', (m) => m !== null)
  // Past Submit, or on a menu with no steps: refused, nothing pressed.
  assert.deepEqual(await answerMenu(tid!, menu.ref, { step: 3 }), { ok: false, reason: 'menu_moved' })
  assert.equal(readFileSync(keys, 'utf8').length, 18)
})

test('Claude Code’s own sign-in in a terminal: the session says so while it shows, and carries no address', async () => {
  settings.claudeAgents = true
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'perm-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'login-screens', 'code-prompt.txt')))
  job('agents-login-1', 'login000', 'busy')
  hub.pollRegistry()
  const tid = await attachAgentsTerm('agents-login-1', scratch, 'login000', 1500)
  assert.ok(tid)
  scanTerms()
  const t0 = Date.now()
  while (!hub.getSession('agents-login-1')?.loginScreen && Date.now() - t0 < 6000) {
    await watchMenus()
    await new Promise((ok) => setTimeout(ok, 200))
  }
  const s = hub.listSessions().find((x) => x.ref === 'agents-login-1')!
  assert.equal(s.loginScreen, true)
  assert.equal(s.dialog, null)
  assert.ok(!JSON.stringify(s).includes('oauth/authorize'))
  assert.ok(await endTermAndWait(tid!))
  await watchMenus()
  assert.equal(hub.getSession('agents-login-1')?.loginScreen, false)
})

test('a claude attach holder that drifted: its dialog is not the session’s menu', async () => {
  settings.claudeAgents = true
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'perm-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'permission-screens', 'attach-ask-rule.txt')))
  job('agents-perm-2', 'permdrft', 'busy', { name: 'Mine' })
  hub.pollRegistry()
  const tid = await attachAgentsTerm('agents-perm-2', scratch, 'permdrft', 1500)
  assert.ok(tid)
  scanTerms()
  const t0 = Date.now()
  while (!attachDrifted(tid!, 'agents-perm-2') && Date.now() - t0 < 5000) await new Promise((ok) => setTimeout(ok, 100))
  assert.equal(attachDrifted(tid!, 'agents-perm-2'), true)
  for (let i = 0; i < 3; i++) await watchMenus()
  assert.equal(hub.getSession('agents-perm-2')?.dialog, null)
  assert.equal(hub.getSession('agents-perm-2')?.condition, 'busy')
})

/** The Shift+Tabs the stand-in took on job [jobId]'s [n]th attach (0 when it had none or wasn't attached). */
function shiftTabs(jobId: string, n: number): number {
  const f = join(process.env.FAKE_AGENTS_DIR!, `keys-${jobId}-${n}`)
  return existsSync(f) ? readFileSync(f, 'utf8').split('\n').filter(Boolean).length : 0
}
const attaches = (jobId: string): number => {
  const f = join(process.env.FAKE_AGENTS_DIR!, `n-${jobId}`)
  return existsSync(f) ? Number(readFileSync(f, 'utf8').trim()) : 0
}

const hooks = await import('../src/hooks.ts')
/**
 * Session [sid] asks to run [command] (a subagent of it when [agent] is given) and nobody answers
 * on the phone for 10 minutes: its PermissionRequest hook hands the ask back to Claude Code.
 */
async function handedBack(sid: string, command: string, agent?: string): Promise<void> {
  const res = { on() {}, writableEnded: false }
  let out: Promise<object>
  mock.timers.enable({ apis: ['setTimeout'] })
  try {
    out = hooks.handleHook({ session_id: sid, cwd: scratch, hook_event_name: 'PermissionRequest', tool_name: 'Bash', tool_input: { command }, ...(agent ? { agent_id: agent } : {}) }, {} as never, res as never)
    mock.timers.tick(hub.AWAY_MS)
  } finally {
    mock.timers.reset()
  }
  assert.deepEqual(await out, {}, 'no decision: Claude Code asks in its own dialog')
}
const handBackNotices = (sid: string) => hub.eventsFor(sid).filter((e) => e.kind === 'notice' && Object.values(hub.HANDED_BACK).includes(e.text))
const until = async (ok: () => boolean, ms = 6000): Promise<void> => {
  const t0 = Date.now()
  while (!ok() && Date.now() - t0 < ms) await new Promise((r) => setTimeout(r, 100))
}

test('an ask handed back on a claude agents job with no terminal: claude attach at once, its dialog a card, one notice for every ask, gone once answered', async () => {
  settings.claudeAgents = true
  // A subagent's ask, as Claude Code shows it in its session's terminal.
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'perm-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'permission-screens', 'subagent-ask.txt')))
  job('agents-hb-1', 'hb000001', 'busy')
  hub.pollRegistry()
  assert.equal(termOf('agents-hb-1'), null, 'nothing attached: nobody reads its dialogs')
  const feed: any[] = []
  hub.addClient({ send: (s: string) => feed.push(JSON.parse(s)) })
  await handedBack('agents-hb-1', 'ls /media/cubxi/docker/projects/hypernova/daemon/test', 'agent-1')
  await settleMenus('agents-hb-1', (m: any) => !!m?.permission)
  const s = hub.getSession('agents-hb-1')!
  assert.ok(termOf('agents-hb-1'), 'a claude attach holder')
  assert.equal(attaches('hb000001'), 1)
  assert.equal(s.dialog?.permission?.function, 'Bash command · from the general-purpose agent')
  assert.equal(s.dialog?.permission?.invocation, 'ls /media/cubxi/docker/projects/hypernova/daemon/test')
  assert.equal(s.condition, 'your_turn')
  // One notice, and with the card up it says the answer is below, not "open the terminal".
  let notes = handBackNotices('agents-hb-1')
  assert.equal(notes.length, 1)
  assert.equal(notes[0]!.kind === 'notice' && notes[0]!.text, hub.HANDED_BACK.card)
  const noticeId = notes[0]!.id
  // Two more asks go back (the main agent's, another agent's): the same holder, still one notice.
  await handedBack('agents-hb-1', 'npm test')
  await handedBack('agents-hb-1', 'git status', 'agent-2')
  await settleMenus('agents-hb-1', (m: any) => !!m?.permission)
  assert.equal(attaches('hb000001'), 1, 'one attach for every ask')
  notes = handBackNotices('agents-hb-1')
  assert.deepEqual(notes.map((e) => e.id), [noticeId])
  assert.equal(notes[0]!.kind === 'notice' && notes[0]!.text, hub.HANDED_BACK.card)
  // Allow on the card: Enter in the dialog, which closes; then the notice goes.
  const menuId = hub.getSession('agents-hb-1')!.dialog!.ref
  const r = await post('/api/chats/agents-hb-1/dialog', { dialogRef: menuId, selection: 0 })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const keys = join(process.env.FAKE_AGENTS_DIR!, 'keys-hb000001-1')
  await until(() => existsSync(keys) && readFileSync(keys, 'utf8') === '\n', 3000)
  assert.equal(readFileSync(keys, 'utf8'), '\n', 'Enter, nothing else')
  const t0 = Date.now()
  while (handBackNotices('agents-hb-1').length && Date.now() - t0 < 6000) {
    await watchMenus()
    await new Promise((ok) => setTimeout(ok, 200))
  }
  assert.equal(handBackNotices('agents-hb-1').length, 0)
  assert.ok(feed.some((m) => m.topic === 'post.gone' && m.chatRef === 'agents-hb-1' && m.ref === noticeId), 'clients told it went')
})

test('a menu says when it came up (shownAt): an answer naming another showing is refused as menu_gone with nothing pressed, its own goes in', async () => {
  settings.claudeAgents = true
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'perm-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'permission-screens', 'subagent-ask.txt')))
  job('agents-shown-1', 'hbshown1', 'busy')
  hub.pollRegistry()
  await handedBack('agents-shown-1', 'ls /media/cubxi/docker/projects/hypernova/daemon/test', 'agent-1')
  await settleMenus('agents-shown-1', (m: any) => !!m?.permission)
  const menu = hub.getSession('agents-shown-1')!.dialog!
  assert.equal(typeof menu.appearTime, 'number')
  await watchMenus()
  assert.equal(hub.getSession('agents-shown-1')!.dialog!.appearTime, menu.appearTime, 'the same showing while it stays')
  // A notification from an earlier showing of the same words: refused, and no key goes in.
  const stale = await post('/api/chats/agents-shown-1/dialog', { dialogRef: menu.ref, selection: 0, appearTime: menu.appearTime! - 1 })
  assert.equal(stale.status, 409, JSON.stringify(stale.json))
  assert.equal(stale.json.refusal.cause, 'dialog_closed')
  const keys = join(process.env.FAKE_AGENTS_DIR!, 'keys-hbshown1-1')
  await new Promise((ok) => setTimeout(ok, 300))
  assert.equal(existsSync(keys) ? readFileSync(keys, 'utf8') : '', '', 'nothing pressed')
  const ok = await post('/api/chats/agents-shown-1/dialog', { dialogRef: menu.ref, selection: 0, appearTime: menu.appearTime })
  assert.equal(ok.status, 200, JSON.stringify(ok.json))
  await until(() => existsSync(keys) && readFileSync(keys, 'utf8') === '\n', 3000)
  assert.equal(readFileSync(keys, 'utf8'), '\n', 'Enter, nothing else')
})

test('a restart handed a held ask back: a job waiting with no ask held gets claude attach, its dialog a card; not one still held, nor one at work', async () => {
  settings.claudeAgents = true
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'perm-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'permission-screens', 'subagent-ask.txt')))
  // Claude Code's own words after the hook's connection dropped (2.1.316, seen against a restarted daemon).
  job('agents-rs-1', 'hbrs0001', 'waiting')
  jobState('hbrs0001', 'PermissionRequest hook failed: socket hang up · approve Bash: npm test')
  job('agents-rs-2', 'hbrs0002', 'busy')
  job('agents-rs-3', 'hbrs0003', 'waiting')
  jobState('hbrs0003', 'approve Bash: git status')
  hub.applyAgentList([...listed.filter((j) => !j.sessionId.startsWith('agents-rs')), { id: 'hbrs0001', sessionId: 'agents-rs-1', cwd: scratch, state: 'blocked' }, { id: 'hbrs0002', sessionId: 'agents-rs-2', cwd: scratch, state: 'working' }, { id: 'hbrs0003', sessionId: 'agents-rs-3', cwd: scratch, state: 'blocked' }])
  hub.pollRegistry()
  // What it waits for, in the job's words, not a question typed in words because of the hook's failure.
  const waiting = hub.listSessions().find((s) => s.ref === 'agents-rs-1')!
  assert.equal(waiting.inquiry ?? null, null)
  assert.equal(waiting.condition, 'your_turn')
  assert.ok(!String(waiting.busyWith).includes('hook failed'), String(waiting.busyWith))
  // Its ask is still held by this daemon's hook: the card is there already.
  const held = hub.requestApproval({ chatRef: 'agents-rs-3', category: 'call', function: 'Bash', gist: 'Bash: git status', toolArgs: { command: 'git status' }, cause: null, canRemember: false, inquiries: null, proposal: null }, null)
  attachWaitingJobs()
  await settleMenus('agents-rs-1', (m: any) => !!m?.permission)
  assert.ok(termOf('agents-rs-1'), 'a claude attach holder')
  assert.equal(attaches('hbrs0001'), 1)
  assert.ok(hub.getSession('agents-rs-1')?.dialog?.permission)
  assert.equal(hub.getSession('agents-rs-1')?.condition, 'your_turn')
  assert.equal(attaches('hbrs0002'), 0, 'at work: nothing to hand back')
  assert.equal(attaches('hbrs0003'), 0, 'an ask still held has its card')
  // Twice is once (a second look at start).
  attachWaitingJobs()
  await new Promise((ok) => setTimeout(ok, 300))
  assert.equal(attaches('hbrs0001'), 1)
  hub.answerApproval(hub.pendingApprovals().find((a) => a.chatRef === 'agents-rs-3')!.ref, { verdict: 'allow' }, 'phone')
  await held
})

test('an ask handed back while the job’s claude attach shows another session: that holder is never read or answered, a fresh attach is', async () => {
  settings.claudeAgents = true
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'perm-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'permission-screens', 'attach-ask-rule.txt')))
  job('agents-hb-2', 'hbdrift0', 'busy', { name: 'Mine' })
  hub.pollRegistry()
  const first = await attachAgentsTerm('agents-hb-2', scratch, 'hbdrift0', 1500)
  assert.ok(first)
  scanTerms()
  await until(() => attachDrifted(first!, 'agents-hb-2'), 5000)
  assert.equal(attachDrifted(first!, 'agents-hb-2'), true)
  for (let i = 0; i < 3; i++) await watchMenus()
  assert.equal(hub.getSession('agents-hb-2')?.dialog, null, 'the drifted holder’s dialog isn’t the session’s')
  await handedBack('agents-hb-2', 'python check.py')
  await until(() => !!termOf('agents-hb-2') && termOf('agents-hb-2') !== first)
  await settleMenus('agents-hb-2', (m: any) => !!m?.permission)
  assert.notEqual(termOf('agents-hb-2'), first, 'a fresh claude attach')
  assert.equal(attaches('hbdrift0'), 2)
  assert.equal(hub.getSession('agents-hb-2')?.dialog?.permission?.function, 'Bash command')
  assert.equal(readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'keys-hbdrift0-1'), 'utf8'), '', 'nothing pressed in the drifted one')
  const notes = handBackNotices('agents-hb-2')
  assert.equal(notes.length, 1)
  assert.equal(notes[0]!.kind === 'notice' && notes[0]!.text, hub.HANDED_BACK.card)
})

test('an ask handed back on a job whose terminal is attached already: no second attach', async () => {
  settings.claudeAgents = true
  writeFileSync(join(process.env.FAKE_AGENTS_DIR!, 'perm-screen.txt'), readFileSync(join(import.meta.dirname, 'fixtures', 'permission-screens', 'attach-ask-rule.txt')))
  job('agents-hb-3', 'hb000003', 'busy')
  hub.pollRegistry()
  const tid = await attachAgentsTerm('agents-hb-3', scratch, 'hb000003', 1500)
  assert.ok(tid)
  scanTerms()
  await handedBack('agents-hb-3', 'python check.py')
  await settleMenus('agents-hb-3', (m: any) => !!m?.permission)
  assert.equal(termOf('agents-hb-3'), tid)
  assert.equal(attaches('hb000003'), 1)
})


test('the mode route on a claude agents job with no terminal: claude attach, then Shift+Tab until the mode shows', async () => {
  settings.claudeAgents = true
  job('agents-mode-1', 'mode0000', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  assert.equal(termOf('agents-mode-1'), null)
  const r = await post('/api/chats/agents-mode-1/ask-mode', { askMode: 'plan' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.askMode, 'plan')
  assert.equal(attaches('mode0000'), 1)
  assert.equal(shiftTabs('mode0000', 1), 2, 'manual → accept edits → plan')
  // Bypass: the job wasn't started with it allowed, so nothing is pressed.
  const by = await post('/api/chats/agents-mode-1/ask-mode', { askMode: 'bypassPermissions' })
  assert.equal(by.status, 409)
  assert.equal(by.json.refusal.cause, 'ask_mode_not_offered')
  assert.equal(attaches('mode0000'), 1, 'the same holder, not a second attach')
  assert.equal(shiftTabs('mode0000', 1), 2)
})

test('the mode route on a finished claude agents job (no process) attaches to it too', async () => {
  settings.claudeAgents = true
  hub.applyAgentList([...listed, { id: 'modedone', sessionId: 'agents-mode-2', cwd: scratch, state: 'done' }])
  const r = await post('/api/chats/agents-mode-2/ask-mode', { askMode: 'acceptEdits' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.askMode, 'acceptEdits')
  assert.equal(shiftTabs('modedone', 1), 1)
})

test('the mode route never presses Shift+Tab in a claude attach holder that drifted: a fresh attach takes it', async () => {
  settings.claudeAgents = true
  job('agents-mode-3', 'modedrft', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  const first = await attachAgentsTerm('agents-mode-3', scratch, 'modedrft')
  assert.ok(first)
  scanTerms()
  const t0 = Date.now()
  while (!attachDrifted(first!, 'agents-mode-3') && Date.now() - t0 < 5000) await new Promise((ok) => setTimeout(ok, 100))
  assert.equal(attachDrifted(first!, 'agents-mode-3'), true)
  const r = await post('/api/chats/agents-mode-3/ask-mode', { askMode: 'plan' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(shiftTabs('modedrft', 1), 0, 'nothing pressed in the drifted one')
  assert.equal(shiftTabs('modedrft', 2), 2)
  assert.notEqual(termOf('agents-mode-3'), first)
})

function get(path: string): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const req = request({ host: '127.0.0.1', port: API, method: 'GET', path, headers: { host: `127.0.0.1:${API}`, protocol: '2', authorization: `Bearer ${TOKEN}` } }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, json: data ? JSON.parse(data) : null }))
    })
    req.on('error', reject)
    req.end()
  })
}
/** The keys the /btw stand-in got on job [jobId] ('' when none). */
const btwKeys = (jobId: string): string => {
  const f = join(process.env.FAKE_AGENTS_DIR!, `btw-keys-${jobId}`)
  return existsSync(f) ? readFileSync(f, 'utf8') : ''
}
/** Session [id]'s side question once it's no longer `asking` (6 s at most). */
async function settledAside(id: string): Promise<any> {
  const t0 = Date.now()
  for (;;) {
    const r = await get(`/api/chats/${id}/aside`)
    assert.equal(r.status, 200)
    if (r.json.aside?.condition !== 'thinking_it_over' || Date.now() - t0 > 6000) return r.json.aside
    await new Promise((ok) => setTimeout(ok, 150))
  }
}

test('/btw to a claude agents job at work: typed through claude attach at once, never held or queued; its answer read off the panel, which Space closes', async () => {
  settings.claudeAgents = true
  job('agents-btw-1', 'btw00001', 'busy', { name: 'Mine' })
  hub.pollRegistry()
  assert.equal(hub.getSession('agents-btw-1')?.condition, 'busy')
  assert.equal(termOf('agents-btw-1'), null)
  const r = await post('/api/chats/agents-btw-1/aside', { inquiry: 'Why does the parser\n  wrap around?' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.aside.condition, 'thinking_it_over')
  assert.equal(r.json.aside.inquiry, 'Why does the parser wrap around?')
  assert.equal(r.json.addedToUpcoming, undefined)
  assert.equal(heldOf('agents-btw-1').length, 0, 'not held for later')
  assert.match(btwKeys('btw00001'), /\/btw Why does the parser wrap around\?(\x1b\[201~)?\r/, 'typed and entered while Claude works')
  // One at a time: the last one is still being answered.
  const twice = await post('/api/chats/agents-btw-1/aside', { inquiry: 'And the lexer?' })
  assert.equal(twice.status, 409)
  assert.equal(twice.json.refusal.cause, 'asking')
  const a = await settledAside('agents-btw-1')
  assert.equal(a.condition, 'replied')
  assert.equal(
    a.explanation,
    'The parser keeps its tokens in a ring buffer of 64 entries, so a lookahead past that many tokens wraps around and reads stale ones. That only happens in the generated fixtures.\n\n- src/parser.ts: the buffer\n- src/lexer.ts: where tokens are made',
  )
  assert.equal(a.clipped, false)
  // Space closes the panel, never Esc (which, the panel gone, would stop Claude's turn).
  const t0 = Date.now()
  while (!btwKeys('btw00001').endsWith(' ') && Date.now() - t0 < 3000) await new Promise((ok) => setTimeout(ok, 50))
  assert.ok(btwKeys('btw00001').endsWith('\r '), JSON.stringify(btwKeys('btw00001')))
  assert.doesNotMatch(btwKeys('btw00001').replace(/\x1b\[20[01]~/g, ''), /\x1b/)
})

test('/btw: Claude Code’s error in the panel comes back as failed, in its words', async () => {
  settings.claudeAgents = true
  job('agents-btw-2', 'btwfail1', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  const r = await post('/api/chats/agents-btw-2/aside', { inquiry: 'Is the build green?' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const a = await settledAside('agents-btw-2')
  assert.equal(a.condition, 'broke')
  assert.equal(a.trouble, 'Rate limited')
  assert.equal(a.explanation, null)
})

test('/btw never types into a claude attach holder that shows another session', async () => {
  settings.claudeAgents = true
  job('agents-btw-3', 'btwdrft1', 'busy', { name: 'Mine' })
  hub.pollRegistry()
  const r = await post('/api/chats/agents-btw-3/aside', { inquiry: 'Which file?' })
  assert.equal(r.status, 409)
  assert.equal(r.json.refusal.cause, 'tty_occupied')
  assert.doesNotMatch(btwKeys('btwdrft1'), /btw/)
  assert.equal((await get('/api/chats/agents-btw-3/aside')).json.aside, null)
})

test('/btw: an empty question is a 400, a session without a terminal Hypernova holds a 409, never a fork', async () => {
  settings.claudeAgents = true
  job('agents-btw-4', 'btw00004', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  const empty = await post('/api/chats/agents-btw-4/aside', { inquiry: '  \n ' })
  assert.equal(empty.status, 400)
  assert.equal(empty.json.refusal.cause, 'nothing_given')
  settings.claudeAgents = false
  hub.upsertSession('agents-btw-5', { workFolder: scratch, startedIn: 'tty', condition: 'resting', heading: 'Plain', recentTime: Date.now() })
  const before = hub.listSessions().length
  await assert.rejects(askAside('agents-btw-5', 'Where is it?'), (e: any) => e.status === 409 && e.code === 'tty_missing')
  assert.equal(hub.listSessions().length, before)
  settings.claudeAgents = true
})

test('the mode route refuses a claude attach that shows another session from the start, pressing nothing', async () => {
  settings.claudeAgents = true
  job('agents-mode-4', 'modestuk', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  const r = await post('/api/chats/agents-mode-4/ask-mode', { askMode: 'plan' })
  assert.equal(r.status, 409)
  assert.equal(r.json.refusal.cause, 'tty_occupied')
  assert.ok(attaches('modestuk') >= 1)
  for (let n = 1; n <= attaches('modestuk'); n++) assert.equal(shiftTabs('modestuk', n), 0)
})

// AG4: a job keeps the Claude Code it started on until `claude respawn`.
const { installedClaudeVersion, outdatedClaude } = await import('../src/util.ts')
const { termAlive } = await import('../src/terms.ts')

/** Claude Code updating itself: `claude` now links to versions/[v] (the same stand-in). */
function installClaude(v: string): void {
  const file = join(scratch, 'versions', v)
  if (!existsSync(file)) copyFileSync(fake, file)
  chmodSync(file, 0o755)
  const tmp = `${claudeLink}.new`
  rmSync(tmp, { force: true })
  symlinkSync(file, tmp)
  renameSync(tmp, claudeLink)
}

test('outdatedClaude: older than the installed one, by each number, never newer or unknown', () => {
  assert.deepEqual(outdatedClaude('2.1.312', '2.1.314'), { runs: '2.1.312', installed: '2.1.314' })
  assert.deepEqual(outdatedClaude('2.1.99', '2.1.314'), { runs: '2.1.99', installed: '2.1.314' }, 'by number, not text')
  assert.deepEqual(outdatedClaude('1.9.400', '2.0.0'), { runs: '1.9.400', installed: '2.0.0' })
  assert.equal(outdatedClaude('2.1.314', '2.1.314'), undefined)
  assert.equal(outdatedClaude('2.1.315', '2.1.314'), undefined, 'newer than installed: nothing to restart onto')
  assert.equal(outdatedClaude('2.10.0', '2.9.9'), undefined)
  assert.equal(outdatedClaude(undefined, '2.1.314'), undefined)
  assert.equal(outdatedClaude(42, '2.1.314'), undefined)
  assert.equal(outdatedClaude('next', '2.1.314'), undefined)
  assert.equal(outdatedClaude('2.1.312', null), undefined)
})

test('installedClaudeVersion: the version file claude links to, followed when Claude Code updates itself', () => {
  assert.equal(installedClaudeVersion(), '2.1.314')
  installClaude('2.1.320')
  assert.equal(installedClaudeVersion(), '2.1.320')
  installClaude('2.1.314')
  assert.equal(installedClaudeVersion(), '2.1.314')
})

test('a job on an older Claude Code says so, with both versions; one on the installed one, or with no version, doesn’t', async () => {
  settings.claudeAgents = true
  const oldPid = job('agents-old-1', 'old00001', 'busy', { version: '2.1.312' })
  job('agents-new-1', 'new00001', 'idle', { version: '2.1.314' })
  job('agents-nov-1', 'nov00001', 'idle')
  hub.pollRegistry()
  const view = (id: string) => hub.listSessions().find((s) => s.ref === id)
  assert.deepEqual(view('agents-old-1')?.engineOutdated, { tally: '2.1.312', present: '2.1.314' })
  assert.equal(view('agents-new-1')?.engineOutdated, undefined)
  assert.equal(view('agents-nov-1')?.engineOutdated, undefined)
  assert.ok(!('agentOutdated' in JSON.parse(JSON.stringify(view('agents-new-1')))), 'absent on the wire')
  // Claude Code updated itself: the job that was current is now behind too.
  installClaude('2.1.320')
  try {
    hub.pollRegistry()
    assert.deepEqual(view('agents-new-1')?.engineOutdated, { tally: '2.1.314', present: '2.1.320' })
    assert.deepEqual(view('agents-old-1')?.engineOutdated, { tally: '2.1.312', present: '2.1.320' })
  } finally {
    installClaude('2.1.314')
  }
  hub.pollRegistry()
  assert.equal(view('agents-new-1')?.engineOutdated, undefined)
  // Its process gone (stopped): no process runs an old Claude Code, so nothing to restart.
  const p = procs.find((c) => c.pid === oldPid)!
  await new Promise((ok) => {
    p.once('exit', ok)
    p.kill('SIGKILL')
  })
  hub.pollRegistry()
  assert.equal(view('agents-old-1')?.condition, 'over')
  assert.equal(view('agents-old-1')?.engineOutdated, undefined)
})

test('the respawn route: the attach holder ends first, then claude respawn <job>; the session without its notice', async () => {
  settings.claudeAgents = true
  job('agents-respawn-1', 'resp0001', 'idle', { version: '2.1.312' })
  hub.pollRegistry()
  assert.ok(hub.getSession('agents-respawn-1')?.engineOutdated)
  const tid = await attachAgentsTerm('agents-respawn-1', scratch, 'resp0001')
  assert.ok(tid)
  scanTerms()
  assert.equal(termOf('agents-respawn-1'), tid)
  const r = await post('/api/chats/agents-respawn-1/relaunch', {})
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.ref, 'agents-respawn-1')
  assert.equal(r.json.chat.engineOutdated, undefined)
  assert.equal(termAlive(tid!, null), false, 'its claude attach holder went first')
  assert.match(readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'verbs'), 'utf8'), /\nrespawn resp0001\n$/)
})

test('the respawn route: Claude Code’s words when it refuses; a session that is no claude agents job is a 409', async () => {
  settings.claudeAgents = true
  job('agents-respawn-2', 'nore0000', 'idle', { version: '2.1.312' })
  hub.pollRegistry()
  const r = await post('/api/chats/agents-respawn-2/relaunch', {})
  assert.equal(r.status, 409)
  assert.equal(r.json.refusal.cause, 'jobs_refused')
  assert.match(r.json.refusal.sentence, /isn't running/)
  assert.ok(hub.getSession('agents-respawn-2')?.engineOutdated, 'still on the old one')
  hub.upsertSession('agents-plain-1', { workFolder: scratch, startedIn: 'tty' })
  const plain = await post('/api/chats/agents-plain-1/relaunch', {})
  assert.equal(plain.status, 409)
  assert.equal(plain.json.refusal.cause, 'not_job_mode')
})

/** The `claude stop|rm|respawn` lines the stand-in took since [from] of them. */
const verbsSince = (from: number): string[] => {
  const f = join(process.env.FAKE_AGENTS_DIR!, 'verbs')
  return (existsSync(f) ? readFileSync(f, 'utf8').split('\n').filter(Boolean) : []).slice(from)
}

test('the respawn-all route: claude respawn <job> for each job on an older Claude Code only, holders first; each one’s result, a refusal in Claude Code’s words', async () => {
  settings.claudeAgents = true
  job('agents-all-1', 'all00001', 'idle', { version: '2.1.312' })
  job('agents-all-2', 'all00002', 'busy', { version: '2.1.300' })
  job('agents-all-3', 'all00003', 'idle', { version: '2.1.314' })
  job('agents-all-4', 'nore0001', 'idle', { version: '2.1.312' })
  hub.pollRegistry()
  assert.equal(hub.getSession('agents-all-3')?.engineOutdated, undefined, 'on the installed one')
  const tid = await attachAgentsTerm('agents-all-1', scratch, 'all00001')
  assert.ok(tid)
  scanTerms()
  assert.equal(termOf('agents-all-1'), tid)
  const from = verbsSince(0).length
  const r = await post('/api/background-jobs/relaunch', {})
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const mine = (r.json.hits as { ref: string; chore: string; success: boolean; spokenText: string }[]).filter((x) => x.ref.startsWith('agents-all-'))
  assert.deepEqual(mine.map((x) => [x.ref, x.chore, x.success]).sort(), [['agents-all-1', 'all00001', true], ['agents-all-2', 'all00002', true], ['agents-all-4', 'nore0001', false]])
  assert.match(mine.find((x) => x.ref === 'agents-all-4')!.spokenText, /isn't running/)
  const verbs = verbsSince(from)
  for (const j of ['all00001', 'all00002', 'nore0001']) assert.ok(verbs.includes(`respawn ${j}`), JSON.stringify(verbs))
  assert.ok(!verbs.some((v) => v.includes('all00003') || v.includes('--all')), 'never the current one, never --all')
  assert.equal(termAlive(tid!, null), false, 'its claude attach holder went first')
  assert.equal(hub.getSession('agents-all-1')?.engineOutdated, undefined)
  assert.equal(hub.getSession('agents-all-2')?.engineOutdated, undefined)
  assert.ok(hub.getSession('agents-all-4')?.engineOutdated, 'refused: still on the old one')
  // `ids`: only those of them; one on the installed Claude Code is passed over all the same.
  const from2 = verbsSince(0).length
  const only = await post('/api/background-jobs/relaunch', { refs: ['agents-all-3', 'agents-all-4'] })
  assert.equal(only.status, 200)
  assert.deepEqual(only.json.hits.map((x: { ref: string }) => x.ref), ['agents-all-4'])
  assert.deepEqual(verbsSince(from2), ['respawn nore0001'])
  // Sessions not run in claude agents: nothing to restart.
  settings.claudeAgents = false
  try {
    const off = await post('/api/background-jobs/relaunch', {})
    assert.equal(off.status, 409)
    assert.equal(off.json.refusal.cause, 'not_job_mode')
  } finally {
    settings.claudeAgents = true
  }
})

// ── Effort (docs/PROTOCOL.md, "A session's effort") ──────────────────────

/** The lines the stand-in took in job [jobId]'s input box. */
const typed = (jobId: string): string[] => {
  const f = join(process.env.FAKE_AGENTS_DIR!, `typed-${jobId}`)
  return existsSync(f) ? readFileSync(f, 'utf8').split('\n').filter(Boolean) : []
}

test('createAgentsSession with an effort: `claude --bg --effort`, and the session says it; without one, none (Claude Code’s default)', async () => {
  settings.claudeAgents = true
  const bgArgs = () => readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'bg-args'), 'utf8').trim()
  const sid = await createAgentsSession({ cwd: scratch, model: 'opus', effort: 'xhigh', prompt: 'Think hard about the parser' })
  assert.match(bgArgs(), /^--bg --model opus --effort xhigh -- Think hard about the parser$/)
  assert.equal(hub.listSessions().find((s) => s.ref === sid)?.depth, 'xhigh')
  await createAgentsSession({ cwd: scratch, prompt: 'Plain one' })
  assert.equal(bgArgs(), '--bg -- Plain one')
})

test('a new session with an effort Claude Code doesn’t have is refused before anything starts', async () => {
  settings.claudeAgents = true
  const before = hub.listSessions().length
  const bad = await post('/api/chats', { workspacePath: scratch, prompt: 'Too much', depth: 'ultracode' })
  assert.equal(bad.status, 400)
  assert.equal(bad.json.refusal.cause, 'depth_unknown')
  assert.equal(hub.listSessions().length, before)
})

test('createSharedSession: --effort among a shared terminal’s arguments, kept with the session', async () => {
  const id = createSharedSession({ cwd: scratch, effort: 'low', prompt: 'Quick one' })
  const dir = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  let args = null as string[] | null
  const t0 = Date.now()
  while (!args && Date.now() - t0 < 5000) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        const meta = JSON.parse(readFileSync(join(dir, f), 'utf8'))
        if (meta.sessionId === id) args = meta.args
      } catch {}
    }
    if (!args) await new Promise((ok) => setTimeout(ok, 100))
  }
  assert.ok(args, 'its holder')
  const at = args!.indexOf('--effort')
  assert.ok(at > 0 && args![at + 1] === 'low', JSON.stringify(args))
  assert.ok(at < args!.indexOf('--'), 'before the prompt')
  assert.equal(hub.getSession(id)?.depth, 'low')
})

/** The arguments of session [id]'s shared terminal holder, once it has one. */
async function holderArgs(id: string): Promise<string[] | null> {
  const dir = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  const t0 = Date.now()
  while (Date.now() - t0 < 5000) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        const meta = JSON.parse(readFileSync(join(dir, f), 'utf8'))
        if (meta.sessionId === id) return meta.args
      } catch {}
    }
    await new Promise((ok) => setTimeout(ok, 100))
  }
  return null
}
const effortArg = (args: string[] | null): string | null => {
  const at = args?.indexOf('--effort') ?? -1
  return at >= 0 ? args![at + 1]! : null
}

test('createSharedSession resuming: the effort it last ran at again, not the default; none known, none; not on another provider', async () => {
  const { editProvider, saveManaged } = await import('../src/store.ts')
  // What the status line last said (or the phone set) wins over what it started with.
  saveManaged({ id: 'resume-effort-1', cwd: scratch, providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: Date.now(), engine: 'term', effort: 'low' })
  hub.upsertSession('resume-effort-1', { workFolder: scratch, startedIn: 'this_app', condition: 'over', depth: 'max' })
  createSharedSession({ cwd: scratch, resume: 'resume-effort-1', prompt: 'Go on' })
  const a1 = await holderArgs('resume-effort-1')
  assert.equal(effortArg(a1), 'max', JSON.stringify(a1))
  assert.ok(a1!.indexOf('--effort') < a1!.indexOf('--'), 'before the prompt')
  // Only what it was started with: that one.
  saveManaged({ id: 'resume-effort-2', cwd: scratch, providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: Date.now(), engine: 'term', effort: 'medium' })
  hub.upsertSession('resume-effort-2', { workFolder: scratch, startedIn: 'this_app', condition: 'over' })
  createSharedSession({ cwd: scratch, resume: 'resume-effort-2', prompt: 'Go on' })
  assert.equal(effortArg(await holderArgs('resume-effort-2')), 'medium')
  // None known: nothing passed, Claude Code's own default.
  hub.upsertSession('resume-effort-3', { workFolder: scratch, startedIn: 'tty', condition: 'over' })
  createSharedSession({ cwd: scratch, resume: 'resume-effort-3', prompt: 'Go on' })
  const a3 = await holderArgs('resume-effort-3')
  assert.ok(a3, 'its holder')
  assert.equal(effortArg(a3), null)
  // On another provider (the phone offers no effort there): none either.
  const other = editProvider({ name: 'Gateway test', kind: 'custom', baseUrl: 'https://llm.example' }).provider
  saveManaged({ id: 'resume-effort-4', cwd: scratch, providerId: other.id, model: null, permissionMode: 'default', createdAt: Date.now(), engine: 'term' })
  hub.upsertSession('resume-effort-4', { workFolder: scratch, startedIn: 'this_app', condition: 'over', backendRef: other.id, depth: 'high' })
  createSharedSession({ cwd: scratch, resume: 'resume-effort-4', prompt: 'Go on' })
  const a4 = await holderArgs('resume-effort-4')
  assert.ok(a4, 'its holder')
  assert.equal(effortArg(a4), null)
})

test('the effort route on a claude agents job: claude attach, then /effort typed into its box', async () => {
  settings.claudeAgents = true
  job('agents-effort-1', 'eff00000', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  assert.equal(termOf('agents-effort-1'), null)
  const r = await post('/api/chats/agents-effort-1/depth', { depth: 'max' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.depth, 'max')
  assert.equal(r.json.chat.depth, 'max')
  assert.equal(r.json.takesEffect, 'immediately')
  assert.deepEqual(typed('eff00000'), ['/effort max'])
  // A level Claude Code doesn't have: nothing typed.
  const bad = await post('/api/chats/agents-effort-1/depth', { depth: 'extreme' })
  assert.equal(bad.status, 400)
  assert.equal(bad.json.refusal.cause, 'depth_unknown')
  assert.deepEqual(typed('eff00000'), ['/effort max'])
})

test('the effort route never types into a claude attach that shows another session', async () => {
  settings.claudeAgents = true
  job('agents-effort-2', 'effstuk0', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  const r = await post('/api/chats/agents-effort-2/depth', { depth: 'high' })
  assert.equal(r.status, 409, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'occupied')
  assert.equal(r.json.refusal.obstacle, 'tty_occupied')
  assert.deepEqual(typed('effstuk0'), [])
  assert.equal(hub.getSession('agents-effort-2')?.depth ?? null, null)
})

test('the status line’s effort is the session’s, unless the phone set one after it was written', () => {
  settings.claudeAgents = true
  job('agents-effort-3', 'eff00003', 'idle')
  hub.pollRegistry()
  hub.noteStatusEffort('agents-effort-3', 'high', Date.now())
  assert.equal(hub.getSession('agents-effort-3')?.depth, 'high')
  // Set from the phone just now: an older line doesn't take it back, a newer one has the last word.
  hub.upsertSession('agents-effort-3', { depth: 'low' })
  hub.noteEffortSet('agents-effort-3', 2000)
  hub.noteStatusEffort('agents-effort-3', 'high', 1000)
  assert.equal(hub.getSession('agents-effort-3')?.depth, 'low')
  hub.noteStatusEffort('agents-effort-3', 'medium', 3000)
  assert.equal(hub.getSession('agents-effort-3')?.depth, 'medium')
  // Not an effort: nothing.
  hub.noteStatusEffort('agents-effort-3', { level: 'max' }, 4000)
  assert.equal(hub.getSession('agents-effort-3')?.depth, 'medium')
})

// ── Model (docs/PROTOCOL.md, "A session's model") ────────────────────────

const { useClaudeProbe, noteClaudeModels } = await import('../src/models.ts')
// Claude Code's own list, as its initialize answer gives it (no Claude Code is started).
useClaudeProbe(async () =>
  noteClaudeModels([
    { value: 'default', displayName: 'Default (recommended)', description: 'Opus 5.5', resolvedModel: 'claude-opus-5-5' },
    { value: 'sonnet', displayName: 'Sonnet', resolvedModel: 'claude-sonnet-5-5' },
  ]),
)

test('the model route on a claude agents job with no terminal: claude attach, then /model typed into its box', async () => {
  settings.claudeAgents = true
  job('agents-model-1', 'effmod00', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  assert.equal(termOf('agents-model-1'), null)
  const r = await post('/api/chats/agents-model-1/llm', { llm: 'sonnet' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.deepEqual([r.json.llm, r.json.takesEffect, r.json.chat.llm], ['claude-sonnet-5-5', 'immediately', 'claude-sonnet-5-5'])
  assert.deepEqual(typed('effmod00'), ['/model sonnet'])
  assert.equal(attaches('effmod00'), 1)
  // Again: the same holder.
  const d = await post('/api/chats/agents-model-1/llm', { llm: null })
  assert.equal(d.status, 200, JSON.stringify(d.json))
  assert.deepEqual(typed('effmod00'), ['/model sonnet', '/model default'])
  assert.equal(attaches('effmod00'), 1)
})

test('the model route on a finished claude agents job attaches to it, never keeps a model for a resume that won’t use it', async () => {
  settings.claudeAgents = true
  hub.applyAgentList([...listed, { id: 'effmodd0', sessionId: 'agents-model-2', cwd: scratch, state: 'done' }])
  const r = await post('/api/chats/agents-model-2/llm', { llm: 'sonnet' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.deepEqual(typed('effmodd0'), ['/model sonnet'])
  assert.equal(r.json.chat.llm, 'claude-sonnet-5-5')
})

test('the model route never types into a claude attach that shows another session', async () => {
  settings.claudeAgents = true
  job('agents-model-3', 'effstuk1', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  const before = hub.getSession('agents-model-3')?.llm ?? null
  const r = await post('/api/chats/agents-model-3/llm', { llm: 'sonnet' })
  assert.equal(r.status, 409, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'occupied')
  assert.equal(r.json.refusal.obstacle, 'tty_occupied')
  assert.deepEqual(typed('effstuk1'), [])
  assert.equal(hub.getSession('agents-model-3')?.llm ?? null, before, 'no model shown that wasn’t applied')
})

test('the model route replaces a claude attach holder that drifted, typing only into the fresh one', async () => {
  settings.claudeAgents = true
  job('agents-model-4', 'effdrft0', 'idle', { name: 'Mine' })
  hub.pollRegistry()
  const first = await attachAgentsTerm('agents-model-4', scratch, 'effdrft0')
  assert.ok(first)
  scanTerms()
  const t0 = Date.now()
  while (!attachDrifted(first!, 'agents-model-4') && Date.now() - t0 < 5000) await new Promise((ok) => setTimeout(ok, 100))
  assert.equal(attachDrifted(first!, 'agents-model-4'), true)
  const r = await post('/api/chats/agents-model-4/llm', { llm: 'sonnet' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(attaches('effdrft0'), 2, 'a fresh claude attach')
  assert.notEqual(termOf('agents-model-4'), first)
  assert.deepEqual(typed('effdrft0'), ['/model sonnet'])
})

// ── A job that died (job-deaths.ts, IDEAS NT4) ───────────────────────────────
/** A job's state file as Claude Code leaves it when the job ends: its state and its detail. */
function jobEnded(job: string, state: string, detail: string): void {
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'jobs', job)
  mkdirSync(dir, { recursive: true })
  writeFileSync(join(dir, 'state.json'), JSON.stringify({ state, detail, tempo: 'idle', updatedAt: new Date().toISOString() }))
}
function del(path: string): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const req = request({ host: '127.0.0.1', port: API, method: 'DELETE', path, headers: { host: `127.0.0.1:${API}`, protocol: '2', authorization: `Bearer ${TOKEN}` } }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, json: data ? JSON.parse(data) : null }))
    })
    req.on('error', reject)
    req.end()
  })
}
/** The `{topic:"job.died"}` messages every phone hears from now on. */
function deathFeed(): any[] {
  const feed: any[] = []
  hub.addClient({ send: (s) => void (JSON.parse(s).topic === 'job.died' && feed.push(JSON.parse(s))) })
  return feed
}

test('a job that crashes mid-turn: one job.died with Claude Code’s reason, its session says died; later reads say nothing more', async () => {
  settings.claudeAgents = true
  const feed = deathFeed()
  const pid = job('agents-died-1', 'died0001', 'busy', { name: 'Crashy' })
  const list = [{ id: 'died0001', sessionId: 'agents-died-1', cwd: scratch, name: 'Crashy', state: 'working' }]
  hub.applyAgentList(list)
  hub.pollRegistry()
  assert.equal(hub.getSession('agents-died-1')?.condition, 'busy')
  // The process dies mid-turn: gone from the registry, and Claude Code marks the job failed.
  process.kill(pid, 'SIGKILL')
  await new Promise((ok) => setTimeout(ok, 100))
  rmSync(join(registry, `${pid}.json`), { force: true })
  hub.pollRegistry()
  jobEnded('died0001', 'failed', 'exit 1 — Error: ANTHROPIC_API_KEY=sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123456789 rejected')
  hub.applyAgentList([{ ...list[0]!, state: 'failed' }])
  assert.equal(feed.length, 1, JSON.stringify(feed))
  assert.equal(feed[0].chatRef, 'agents-died-1')
  assert.equal(feed[0].chore, 'died0001')
  assert.match(feed[0].cause, /^exit 1 — Error: /)
  assert.doesNotMatch(feed[0].cause, /sk-ant-api03/, 'secrets masked')
  const s = hub.listSessions().find((x) => x.ref === 'agents-died-1')
  assert.equal(s?.condition, 'resting', 'on Home with the finished ones')
  assert.equal(s?.died?.cause, feed[0].cause)
  hub.applyAgentList([{ ...list[0]!, state: 'failed' }])
  hub.applyAgentList([{ ...list[0]!, state: 'failed' }])
  assert.equal(feed.length, 1, 'never twice for one death')
  // At work again (a prompt woke it): no longer died; dying once more is a new death.
  hub.applyAgentList([{ ...list[0]!, state: 'working' }])
  assert.equal(hub.listSessions().find((x) => x.ref === 'agents-died-1')?.died, undefined)
  jobEnded('died0001', 'failed', 'SIGKILL (137)')
  hub.applyAgentList([{ ...list[0]!, state: 'failed' }])
  assert.equal(feed.length, 2)
  assert.equal(feed[1].cause, 'SIGKILL (137)')
})

test('a job that dies with the list still saying done: its state file’s failed counts', () => {
  settings.claudeAgents = true
  const feed = deathFeed()
  const j = { id: 'died0002', sessionId: 'agents-died-2', cwd: scratch, state: 'working' }
  hub.applyAgentList([j])
  jobEnded('died0002', 'failed', 'API error')
  hub.applyAgentList([{ ...j, state: 'done' }])
  assert.equal(feed.length, 1)
  assert.equal(feed[0].cause, 'API error')
})

test('a job that finishes normally: no job.died, and its session has no died', () => {
  settings.claudeAgents = true
  const feed = deathFeed()
  const j = { id: 'fine0001', sessionId: 'agents-fine-1', cwd: scratch, state: 'working' }
  hub.applyAgentList([j])
  jobEnded('fine0001', 'done', 'Pushed the fix')
  hub.applyAgentList([{ ...j, state: 'done' }])
  assert.deepEqual(feed, [])
  assert.equal(hub.listSessions().find((x) => x.ref === 'agents-fine-1')?.died, undefined)
})

test('the owner’s Stop and Delete from the phone: no job.died, whatever the job ends as', async () => {
  settings.claudeAgents = true
  const feed = deathFeed()
  const a = { id: 'stop0001', sessionId: 'agents-stop-1', cwd: scratch, state: 'working' }
  const b = { id: 'dele0001', sessionId: 'agents-dele-1', cwd: scratch, state: 'working' }
  const c = { id: 'kill0001', sessionId: 'agents-kill-1', cwd: scratch, state: 'working' }
  hub.applyAgentList([a, b, c])
  // Stop: Claude Code says stopped.
  assert.equal((await post('/api/chats/agents-stop-1/end', {})).status, 200)
  jobEnded('stop0001', 'stopped', 'stopped')
  // Stopped from the phone, though Claude Code calls the end of it failed: still his doing.
  assert.equal((await post('/api/chats/agents-kill-1/end', {})).status, 200)
  jobEnded('kill0001', 'failed', 'SIGTERM (143)')
  // Delete: gone from the list.
  assert.equal((await del('/api/chats/agents-dele-1')).status, 200)
  hub.applyAgentList([{ ...a, state: 'stopped' }, { ...c, state: 'failed' }])
  hub.applyAgentList([{ ...a, state: 'stopped' }, { ...c, state: 'failed' }])
  assert.deepEqual(feed, [])
})

// ── Off Home, back from History (docs/PROTOCOL.md, "Session menu", "History") ──────

/** A transcript on disk for session [id], as Claude Code leaves it. */
function transcript(id: string): void {
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', 'delete-tests')
  mkdirSync(dir, { recursive: true })
  writeFileSync(join(dir, `${id}.jsonl`), JSON.stringify({ type: 'user', cwd: scratch, sessionId: id, timestamp: new Date().toISOString(), message: { role: 'user', content: 'hello' } }) + '\n')
}

test('Remove: a finished session that is no job goes to History, its transcript left, and stays there through a restart’s look', async () => {
  const removed: string[] = []
  const heard: any[] = []
  hub.addClient({ send: (s) => { const m = JSON.parse(s); if (m.topic === 'chat.gone') removed.push(m.ref); if (m.topic === 'chat.changed' && m.chat.ref === 'delete-plain-1') heard.push(m.chat) } })
  for (const id of ['delete-plain-1', 'delete-kept-1']) transcript(id)
  hub.discover()
  // An SDK-less idle one at rest on Home: it leaves Home by this, not by already being ended.
  hub.upsertSession('delete-plain-1', { condition: 'resting' })
  const r = await del('/api/chats/delete-plain-1')
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.success, true)
  assert.equal(r.json.chat.condition, 'over', 'the answer says where it is now')
  assert.equal(hub.getSession('delete-plain-1')?.condition, 'over')
  assert.ok(!removed.includes('delete-plain-1'), 'no client is told it has gone')
  assert.equal(heard.at(-1).condition, 'over', 'every client hears it ended')
  assert.ok(existsSync(join(process.env.CLAUDE_CONFIG_DIR!, 'projects', 'delete-tests', 'delete-plain-1.jsonl')), 'the transcript stays')
  hub.discover()
  assert.equal(hub.getSession('delete-plain-1')?.condition, 'over', 'still in History after a restart’s look')
  assert.ok(hub.getSession('delete-kept-1'), 'another one is untouched')
  assert.ok(hub.listSessions().some((s) => s.ref === 'delete-plain-1'))
  // Nothing late about it puts it back on Home.
  hub.upsertSession('delete-plain-1', { condition: 'resting' })
  hub.setState('delete-plain-1', 'busy', 'Thinking')
  assert.equal(hub.getSession('delete-plain-1')?.condition, 'over')
  assert.equal((await del('/api/chats/delete-plain-1')).status, 200, 'asked again it stays put')
})

test('Delete: an idle session with a shared terminal closes the terminal first', async () => {
  const id = createSharedSession({ cwd: scratch, prompt: 'Quick one' })
  let tid: string | null = null
  const t0 = Date.now()
  while (!tid && Date.now() - t0 < 5000) {
    scanTerms()
    tid = termOf(id)
    if (!tid) await new Promise((ok) => setTimeout(ok, 100))
  }
  assert.ok(tid, 'its holder runs')
  hub.upsertSession(id, { condition: 'resting' })
  const r = await del(`/api/chats/${id}`)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(termAlive(tid!, null), false, 'the terminal closed')
  assert.equal(hub.getSession(id)?.condition, 'over')
})

test('Delete: refused with the reason for a terminal Hypernova doesn’t hold that’s at work; nothing is forgotten', async () => {
  const p = spawn('sleep', ['30'], { stdio: 'ignore' })
  procs.push(p)
  const entry = join(registry, `${p.pid}.json`)
  writeFileSync(entry, JSON.stringify({ pid: p.pid, sessionId: 'delete-open-1', cwd: scratch, kind: 'interactive', status: 'busy', startedAt: Date.now(), updatedAt: Date.now() }))
  hub.pollRegistry()
  const working = await del('/api/chats/delete-open-1')
  assert.equal(working.status, 409)
  assert.equal(working.json.refusal.cause, 'mid_round')
  assert.ok(hub.getSession('delete-open-1'))
  // A Monitor running with its main agent at rest: at work too. A plain shell isn't.
  writeFileSync(entry, JSON.stringify({ pid: p.pid, sessionId: 'delete-open-1', cwd: scratch, kind: 'interactive', status: 'idle', startedAt: Date.now(), updatedAt: Date.now() }))
  hub.pollRegistry()
  hub.upsertSession('delete-open-1', { shellsRunning: 1, monitorsRunning: 1 })
  assert.equal((await del('/api/chats/delete-open-1')).json.refusal.cause, 'mid_round')
  assert.equal(hub.getSession('delete-open-1')?.condition, 'resting')
  rmSync(entry)
  // Stop and Restart stay a job's own.
  hub.upsertSession('delete-plain-2', { workFolder: scratch, startedIn: 'tty' })
  assert.equal((await post('/api/chats/delete-plain-2/end', {})).json.refusal.cause, 'not_job_mode')
  assert.ok(hub.getSession('delete-plain-2'))
})

test('Remove: a terminal Hypernova doesn’t hold goes to History with its claude left running; a new prompt there brings it back', async () => {
  const sid = 'remove-open-1'
  // The test's own stand-in for that claude: nothing here may signal it.
  const p = spawn('sleep', ['30'], { stdio: 'ignore' })
  procs.push(p)
  const entry = join(registry, `${p.pid}.json`)
  const startedAt = Date.now() - 60_000
  const reg = (status: string) => writeFileSync(entry, JSON.stringify({ pid: p.pid, sessionId: sid, cwd: scratch, kind: 'interactive', status, startedAt, updatedAt: Date.now() }))
  const alive = () => { try { process.kill(p.pid!, 0); return p.exitCode === null && p.signalCode === null } catch { return false } }
  const res = { on() {}, writableEnded: false }
  reg('idle')
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)?.condition, 'resting')
  assert.equal(hub.view(hub.getSession(sid)!).removeLeavesOpen, true, 'the clients can tell this server leaves it open')
  const r = await del(`/api/chats/${sid}`)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.condition, 'over')
  assert.equal(r.json.chat.removeLeavesOpen, undefined)
  assert.ok(alive(), 'its claude runs on, untouched')
  // Still at its prompt there: the registry's looks, and a late hook, leave it in History.
  hub.pollRegistry()
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)?.condition, 'over')
  await hooks.handleHook({ session_id: sid, cwd: scratch, hook_event_name: 'Stop' }, {} as never, res as never)
  assert.equal(hub.getSession(sid)?.condition, 'over')
  hub.upsertSession(sid, { latestWords: 'late words' })
  assert.equal(hub.getSession(sid)?.condition, 'over')
  // A new prompt typed into that terminal: back on Home, and its claude still the same one.
  await hooks.handleHook({ session_id: sid, cwd: scratch, hook_event_name: 'UserPromptSubmit', prompt: 'carry on' }, {} as never, res as never)
  assert.equal(hub.getSession(sid)?.condition, 'busy')
  reg('busy')
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)?.condition, 'busy')
  assert.ok(alive())
  // Removed again at rest; this time the registry is first to see it at work (a task's own turn, say).
  reg('idle')
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)?.condition, 'resting')
  assert.equal((await del(`/api/chats/${sid}`)).status, 200)
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)?.condition, 'over')
  reg('busy')
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)?.condition, 'busy', 'at work again: back on Home')
  reg('idle')
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)?.condition, 'resting')
  // A daemon restart in between keeps it off Home (the line is in deleted-sessions.json, with its claude's pid).
  assert.equal((await del(`/api/chats/${sid}`)).status, 200)
  const kept = JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'deleted-sessions.json'), 'utf8'))[sid]
  assert.equal(kept.pid, p.pid)
  assert.equal(kept.open, true)
  assert.ok(alive())
  rmSync(entry)
})

test('Remove: what its stopped claude says on the way out doesn’t bring it back; `claude --resume` does', async () => {
  const sid = 'delete-resume-1'
  hub.upsertSession(sid, { workFolder: scratch, startedIn: 'tty', condition: 'over' })
  assert.equal((await del(`/api/chats/${sid}`)).status, 200)
  hub.upsertSession(sid, { workFolder: scratch })
  assert.equal(hub.getSession(sid)?.condition, 'over', 'a late word about it leaves it in History')
  const p = spawn('sleep', ['30'], { stdio: 'ignore' })
  procs.push(p)
  const entry = join(registry, `${p.pid}.json`)
  // A claude started before the delete: on its way out.
  writeFileSync(entry, JSON.stringify({ pid: p.pid, sessionId: sid, cwd: scratch, kind: 'interactive', status: 'idle', startedAt: Date.now() - 60_000, updatedAt: Date.now() }))
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)?.condition, 'over')
  // Started since: resumed by hand, an ordinary session again.
  writeFileSync(entry, JSON.stringify({ pid: p.pid, sessionId: sid, cwd: scratch, kind: 'interactive', status: 'idle', startedAt: Date.now() + 1000, updatedAt: Date.now() }))
  hub.pollRegistry()
  assert.equal(hub.getSession(sid)?.condition, 'resting')
  rmSync(entry)
})

test('Remove: a job goes with claude rm to History, and a list read before the rm doesn’t put it back on Home', async () => {
  settings.claudeAgents = true
  transcript('delete-job-1')
  const job = { id: 'dele0001', sessionId: 'delete-job-1', cwd: scratch, state: 'done', startedAt: Date.now() - 60_000 }
  hub.applyAgentList([job])
  assert.equal(hub.getSession('delete-job-1')?.condition, 'resting', 'a finished job is on Home')
  const from = verbsSince(0).length
  const r = await del('/api/chats/delete-job-1')
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.deepEqual(verbsSince(from), ['rm dele0001'])
  assert.equal(hub.getSession('delete-job-1')?.condition, 'over')
  assert.equal(hub.view(hub.getSession('delete-job-1')!).runsAsJob, undefined)
  hub.applyAgentList([job])
  assert.equal(hub.getSession('delete-job-1')?.condition, 'over', 'that list was read before the rm')
  hub.discover()
  assert.equal(hub.getSession('delete-job-1')?.condition, 'over')
  // Started since (`claude --resume <id> --bg`, /resume in the agent view): on Home again.
  hub.applyAgentList([{ ...job, state: 'working', startedAt: Date.now() + 1000 }])
  assert.equal(hub.getSession('delete-job-1')?.condition, 'launching')
  hub.applyAgentList([])
  assert.equal(hub.getSession('delete-job-1')?.condition, 'over', 'a `claude rm` in a terminal: to History too')
})

test('Home mirrors `claude agents`: every job it lists, a stopped one included, even one whose SessionEnd came before its process went', async () => {
  settings.claudeAgents = true
  transcript('mirror-job-1')
  const p = spawn('sleep', ['30'], { stdio: 'ignore' })
  procs.push(p)
  const entry = join(registry, `${p.pid}.json`)
  writeFileSync(entry, JSON.stringify({ pid: p.pid, sessionId: 'mirror-job-1', cwd: scratch, kind: 'bg', jobId: 'mirr0001', status: 'idle', startedAt: Date.now(), updatedAt: Date.now() }))
  const job = { id: 'mirr0001', sessionId: 'mirror-job-1', cwd: scratch, state: 'working', startedAt: Date.now() }
  hub.applyAgentList([job])
  hub.pollRegistry()
  assert.equal(hub.getSession('mirror-job-1')?.condition, 'resting')
  // `claude stop`: its SessionEnd hook, then its process and registry entry go.
  hub.setState('mirror-job-1', 'over')
  rmSync(entry)
  await new Promise<void>((ok) => { p.once('exit', () => ok()); p.kill() })
  hub.pollRegistry()
  hub.applyAgentList([{ ...job, state: 'stopped' }])
  assert.equal(hub.getSession('mirror-job-1')?.condition, 'resting', 'still listed, so still on Home')
  hub.applyAgentList([])
})

test('Home mirrors `claude agents`: a job resumed with no prompt waits on nothing; a shell job that leaves the list leaves no History row', async () => {
  settings.claudeAgents = true
  transcript('mirror-job-2')
  const jobDir = join(process.env.CLAUDE_CONFIG_DIR!, 'jobs', 'mirr0002')
  mkdirSync(jobDir, { recursive: true })
  writeFileSync(join(jobDir, 'state.json'), JSON.stringify({ state: 'working', tempo: 'blocked', needs: 'send a prompt to start' }))
  hub.applyAgentList([{ id: 'mirr0002', sessionId: 'mirror-job-2', cwd: scratch, state: 'blocked', startedAt: Date.now() }])
  assert.equal(hub.getSession('mirror-job-2')?.condition, 'resting')
  assert.equal(hub.getSession('mirror-job-2')?.inquiry ?? null, null)
  hub.applyAgentList([])
  // `claude --bg --exec`: a row with no conversation behind it, which Claude Code drops by itself.
  hub.applyAgentList([{ id: 'mirr0003', sessionId: 'mirror-shell-1', cwd: scratch, state: 'done', startedAt: Date.now() }])
  assert.equal(hub.getSession('mirror-shell-1')?.condition, 'resting')
  hub.applyAgentList([])
  assert.equal(hub.getSession('mirror-shell-1'), undefined)
  assert.equal(hub.getSession('mirror-job-2')?.condition, 'over')
})

test('Resume from History: a removed session that ran as a job goes on as a job under its own id with no prompt, its line gone from the file', async () => {
  settings.claudeAgents = true
  hooks.installIntegration()
  const sid = 'feedbeef-0000-4000-8000-000000000001'
  // Since 2026-11-16 ("Resume from History, idle") only one Claude Code stamped as a job's comes back as a job.
  transcriptOf(sid, jobLine(sid))
  hub.discover()
  hub.upsertSession(sid, { condition: 'resting', heading: 'A conversation' })
  assert.equal((await del(`/api/chats/${sid}`)).status, 200)
  assert.ok(Object.hasOwn(JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'deleted-sessions.json'), 'utf8')), sid))
  assert.equal(hub.getSession(sid)?.condition, 'over')
  const r = await post(`/api/chats/${sid}/pick-up`, {})
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.ref, sid)
  assert.equal(r.json.branchedOff, false)
  assert.notEqual(r.json.chat.condition, 'over')
  assert.equal(r.json.chat.heading, 'A conversation', 'it keeps its name')
  assert.equal(r.json.chat.runsAsJob, 'feedbeef', 'a prompt typed now goes through claude attach')
  const args = readFileSync(join(process.env.FAKE_AGENTS_DIR!, 'bg-args'), 'utf8').trim()
  assert.match(args, new RegExp(`^--bg --resume ${sid} --name A conversation`))
  assert.ok(!args.split(' ').includes('--'), 'no prompt')
  assert.ok(!Object.hasOwn(JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'deleted-sessions.json'), 'utf8')), sid))
  // The list hasn't caught up yet: the job isn't taken for gone.
  hub.applyAgentList([])
  assert.notEqual(hub.getSession(sid)?.condition, 'over')
  hooks.uninstallIntegration()
})

test('Resume from History: a removed session that never ran as a job comes back in a shared terminal, in its mode, with the setting on', async () => {
  settings.claudeAgents = true
  hooks.installIntegration()
  const sid = randomUUID()
  transcriptOf(sid, plainLine(sid))
  hub.discover()
  hub.upsertSession(sid, { condition: 'resting', heading: 'A plain one', askMode: 'plan' })
  assert.equal((await del(`/api/chats/${sid}`)).status, 200)
  rmSync(join(fakeDir(), 'bg-args'), { force: true })
  const r = await post(`/api/chats/${sid}/pick-up`, {})
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.ref, sid)
  assert.equal(r.json.chat.runsAsJob ?? null, null, 'not a job')
  assert.ok(!existsSync(join(fakeDir(), 'bg-args')), 'no claude --bg')
  const { args } = await restartHolderArgs(sid)
  assert.ok(args.includes('--resume') && args.includes(sid), args.join(' '))
  assert.equal(args[args.indexOf('--permission-mode') + 1], 'plan', args.join(' '))
  assert.ok(!args.includes('--'), 'no prompt')
  hooks.uninstallIntegration()
  const tid = await new Promise<string | null>((ok) => { scanTerms(); ok(termOf(sid)) })
  if (tid) await endTermAndWait(tid)
})

test('Resume from History: refused while its folder is gone, and it stays in History; a session that went on elsewhere or runs just answers', async () => {
  transcript('delete-gone-1')
  hub.upsertSession('delete-gone-1', { workFolder: join(scratch, 'worktree-gone'), condition: 'over' })
  assert.equal((await del('/api/chats/delete-gone-1')).status, 200)
  const gone = await post('/api/chats/delete-gone-1/pick-up', {})
  assert.equal(gone.status, 409)
  assert.equal(gone.json.refusal.cause, 'folder_gone')
  assert.equal(hub.getSession('delete-gone-1')?.condition, 'over')
  assert.equal((await post('/api/chats/no-such-one/pick-up', {})).json.refusal.cause, 'chat_missing')
  hub.upsertSession('delete-live-1', { workFolder: scratch, condition: 'resting' })
  const live = await post('/api/chats/delete-live-1/pick-up', {})
  assert.equal(live.status, 200)
  assert.equal(live.json.chat.condition, 'resting')
})

test('Opening one from History starts nothing; writing in it is what resumes it, and says so when its folder has gone', async () => {
  settings.claudeAgents = false
  hooks.installIntegration()
  const sid = randomUUID()
  transcript(sid)
  hub.discover()
  assert.equal((await del(`/api/chats/${sid}`)).status, 200)
  const events = await get(`/api/chats/${sid}/posts?most=50`)
  assert.equal(events.status, 200)
  assert.equal(hub.getSession(sid)?.condition, 'over', 'still in History')
  scanTerms()
  assert.equal(termOf(sid), null, 'no terminal')
  assert.ok(Object.hasOwn(JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'deleted-sessions.json'), 'utf8')), sid), 'still removed')
  // Its folder gone: refused as it's written, in the words the route has, and still removed.
  const gone = randomUUID()
  transcript(gone)
  hub.discover()
  hub.upsertSession(gone, { workFolder: join(scratch, 'worktree-gone-2'), condition: 'over' })
  assert.equal((await del(`/api/chats/${gone}`)).status, 200)
  const refused = await post(`/api/chats/${gone}/say`, { content: 'carry on' })
  assert.equal(refused.status, 409)
  assert.equal(refused.json.refusal.cause, 'folder_gone')
  assert.match(refused.json.refusal.sentence, /worktree-gone-2/)
  assert.equal(hub.getSession(gone)?.condition, 'over')
  assert.ok(Object.hasOwn(JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'deleted-sessions.json'), 'utf8')), gone))
  // Written to: it runs again under its own id, off the removed list.
  const r = await post(`/api/chats/${sid}/say`, { content: 'carry on' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.ref, sid)
  assert.equal(r.json.chat.condition, 'launching')
  assert.ok(!Object.hasOwn(JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'deleted-sessions.json'), 'utf8')), sid))
  const { args } = await restartHolderArgs(sid)
  assert.ok(args.includes('--resume') && args.includes(sid), args.join(' '))
  settings.claudeAgents = true
  hooks.uninstallIntegration()
  scanTerms()
  const tid = termOf(sid)
  if (tid) await endTermAndWait(tid)
})

test('Resume from History: not a job on another provider, nor with the setting off: a shared terminal on the same id, off the removed list too', async () => {
  settings.claudeAgents = false
  hooks.installIntegration()
  const sid = randomUUID()
  transcript(sid)
  hub.discover()
  assert.equal((await del(`/api/chats/${sid}`)).status, 200)
  const r = await post(`/api/chats/${sid}/pick-up`, {})
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.condition, 'launching')
  const { args } = await restartHolderArgs(sid)
  assert.ok(args.includes('--resume') && args.includes(sid), args.join(' '))
  settings.claudeAgents = true
  hooks.uninstallIntegration()
  const tid = await new Promise<string | null>((ok) => { scanTerms(); ok(termOf(sid)) })
  if (tid) await endTermAndWait(tid)
})

// ── Writing in an ended session that was a job (docs/PROTOCOL.md, "History") ─
// The real Claude Code doing this: resume-job-e2e.test.ts.

/** A transcript with [lines] (written as they are), for session [id]; its path. */
function transcriptOf(id: string, ...lines: string[]): string {
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', 'delete-tests')
  mkdirSync(dir, { recursive: true })
  const path = join(dir, `${id}.jsonl`)
  writeFileSync(path, lines.map((l) => l + '\n').join(''))
  return path
}
/** A message as a job writes it. */
const jobLine = (id: string) => JSON.stringify({ type: 'user', sessionKind: 'bg', cwd: scratch, sessionId: id, timestamp: new Date().toISOString(), message: { role: 'user', content: 'hello' } })
/** A message as a plain terminal writes it, saying [content]. */
const plainLine = (id: string, content: unknown = 'hello') => JSON.stringify({ type: 'user', cwd: scratch, sessionId: id, timestamp: new Date().toISOString(), message: { role: 'user', content } })
const fakeDir = () => process.env.FAKE_AGENTS_DIR!
const removedLines = () => JSON.parse(readFileSync(join(process.env.HYPERNOVA_SUPPORT!, 'deleted-sessions.json'), 'utf8'))
/** The next `--bg` of the stand-in is job [job] of session [id]. */
const nextBg = (job: string, id: string) => {
  rmSync(join(fakeDir(), 'bg-args'), { force: true })
  writeFileSync(join(fakeDir(), 'bg-as'), `${job} ${id}\n`)
}
const bgArgs = () => (existsSync(join(fakeDir(), 'bg-args')) ? readFileSync(join(fakeDir(), 'bg-args'), 'utf8').trim() : null)
/** Taken off Home as a job goes (its `claude rm` having run), in History with its line in the file. */
async function removedSession(id: string, ...lines: string[]): Promise<void> {
  transcriptOf(id, ...lines)
  hub.discover()
  hub.upsertSession(id, { condition: 'resting', heading: 'A conversation' })
  assert.equal((await del(`/api/chats/${id}`)).status, 200)
  assert.equal(hub.getSession(id)?.condition, 'over')
  assert.ok(Object.hasOwn(removedLines(), id))
}
async function endHolderOf(id: string): Promise<void> {
  scanTerms()
  const tid = termOf(id)
  if (tid) await endTermAndWait(tid)
}

test('ranAsJob: Claude Code’s stamp on a message, anywhere in the file; never the same words inside one, a line that won’t parse, or no file', async () => {
  assert.equal(await ranAsJob(transcriptOf('stamp-only', jobLine('stamp-only'))), true)
  // A plain terminal's lines around a job's: it was one, whatever came after.
  const big = 'x'.repeat(2 * 1024 * 1024)
  assert.equal(await ranAsJob(transcriptOf('stamp-middle', plainLine('stamp-middle', big), jobLine('stamp-middle'), plainLine('stamp-middle'))), true)
  assert.equal(await ranAsJob(transcriptOf('stamp-none', plainLine('stamp-none'))), false)
  // In words the owner wrote, and as a tool's input: JSON all the same, and not the session's own.
  assert.equal(await ranAsJob(transcriptOf('stamp-words', plainLine('stamp-words', 'what is "sessionKind":"bg" for?'))), false)
  assert.equal(await ranAsJob(transcriptOf('stamp-input', plainLine('stamp-input', [{ type: 'tool_use', name: 'x', input: { sessionKind: 'bg' } }]))), false)
  assert.equal(await ranAsJob(transcriptOf('stamp-other', JSON.stringify({ type: 'user', sessionKind: 'daemon' }))), false)
  assert.equal(await ranAsJob(transcriptOf('stamp-cut', '{"type":"user","sessionKind":"bg"')), false)
  assert.equal(await ranAsJob(join(scratch, 'no-such-file.jsonl')), false)
})

test('Writing in an ended session that was a job: a job again under its own id, as …/resume starts one, the words through claude attach, its line gone from the file', async () => {
  settings.claudeAgents = true
  hooks.installIntegration()
  const sid = randomUUID()
  await removedSession(sid, jobLine(sid))
  assert.equal(hub.agentJobOf(sid), null, '`claude rm` took its job id')
  nextBg('effa0001', sid)
  const r = await post(`/api/chats/${sid}/say`, { content: 'carry on' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.ref, sid)
  assert.equal(r.json.branchedOff, undefined, 'the same conversation')
  assert.equal(r.json.chat.runsAsJob, 'effa0001')
  assert.equal(r.json.chat.heading, 'A conversation', 'it keeps its name')
  const args = bgArgs()!
  assert.match(args, new RegExp(`^--bg --resume ${sid} --name A conversation`))
  assert.ok(!args.split(' ').includes('--') && !args.includes('carry on'), 'the words aren’t on its command line')
  assert.equal(readFileSync(join(fakeDir(), 'typed-effa0001'), 'utf8').trim(), 'carry on', 'typed into claude attach')
  assert.ok(!Object.hasOwn(removedLines(), sid))
  scanTerms()
  const holder = await restartHolderArgs(sid)
  assert.deepEqual(holder.args, ['attach', 'effa0001'], 'no shared terminal running a claude of its own')
  // Written to again: the job it is now, no second one.
  rmSync(join(fakeDir(), 'bg-args'))
  assert.equal((await post(`/api/chats/${sid}/say`, { content: 'and more' })).status, 200)
  assert.equal(bgArgs(), null)
  assert.match(readFileSync(join(fakeDir(), 'typed-effa0001'), 'utf8'), /and more/)
  await endHolderOf(sid)
  hooks.uninstallIntegration()
})

test('Writing in an ended session that was a job: its own mode and effort again, and a copy when Claude Code says it runs somewhere already', async () => {
  settings.claudeAgents = true
  hooks.installIntegration()
  const sid = randomUUID()
  await removedSession(sid, jobLine(sid))
  hub.upsertSession(sid, { askMode: 'plan', depth: 'high' })
  const copy = randomUUID()
  nextBg('effa0002', copy)
  const r = await post(`/api/chats/${sid}/say`, { content: 'carry on' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.ref, copy)
  assert.equal(r.json.branchedOff, true)
  const args = bgArgs()!
  assert.match(args, /--permission-mode plan/)
  assert.match(args, /--effort high/)
  assert.equal(readFileSync(join(fakeDir(), 'typed-effa0002'), 'utf8').trim(), 'carry on')
  assert.equal(hub.getSession(sid)?.condition, 'over')
  await endHolderOf(copy)
  hooks.uninstallIntegration()
})

test('Writing in an ended session that was no job: a shared terminal as ever, though the words mention the stamp; a job with the setting off too', async () => {
  settings.claudeAgents = true
  hooks.installIntegration()
  const plain = randomUUID()
  await removedSession(plain, plainLine(plain, 'what is "sessionKind":"bg" for?'))
  nextBg('effa0003', plain)
  const r = await post(`/api/chats/${plain}/say`, { content: 'carry on' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.ref, plain)
  assert.equal(r.json.chat.runsAsJob, undefined)
  assert.equal(bgArgs(), null, 'no job')
  assert.ok((await restartHolderArgs(plain)).args.includes('--resume'))
  assert.ok(!Object.hasOwn(removedLines(), plain))
  await endHolderOf(plain)
  // With the setting off, jobs aren't this computer's way: what was one goes in a terminal.
  const off = randomUUID()
  await removedSession(off, jobLine(off))
  settings.claudeAgents = false
  nextBg('effa0004', off)
  const o = await post(`/api/chats/${off}/say`, { content: 'carry on' })
  assert.equal(o.status, 200, JSON.stringify(o.json))
  assert.equal(bgArgs(), null, 'no job')
  assert.ok((await restartHolderArgs(off)).args.includes('--resume'))
  assert.ok(!Object.hasOwn(removedLines(), off))
  settings.claudeAgents = true
  await endHolderOf(off)
  hooks.uninstallIntegration()
})

test('Writing in an ended job: not as a job on another provider or with a switch’s context; a held prompt never resumes', async () => {
  settings.claudeAgents = true
  hooks.installIntegration()
  const { saveManaged } = await import('../src/store.ts')
  const other = randomUUID()
  await removedSession(other, jobLine(other))
  saveManaged({ id: other, cwd: scratch, providerId: 'some-provider', model: null, permissionMode: 'default', createdAt: Date.now(), engine: 'term' })
  nextBg('effa0005', other)
  await promptSession(other, 'carry on').catch(() => {})
  assert.equal(bgArgs(), null, 'no job on another provider')
  await endHolderOf(other)
  const held = randomUUID()
  await removedSession(held, jobLine(held))
  nextBg('effa0006', held)
  await assert.rejects(promptSession(held, 'carry on', { typeOnly: true }), (e: any) => e.code === 'tty_missing')
  assert.equal(bgArgs(), null, 'no job for a held prompt')
  assert.equal(hub.getSession(held)?.condition, 'over')
  hooks.uninstallIntegration()
})

test('Writing in an ended job whose folder has gone: folder_gone, no job started, still removed; a job that won’t start or open says so, and a second try doesn’t start another', async () => {
  settings.claudeAgents = true
  hooks.installIntegration()
  const gone = randomUUID()
  await removedSession(gone, jobLine(gone))
  hub.upsertSession(gone, { workFolder: join(scratch, 'worktree-gone-3') })
  nextBg('effa0007', gone)
  const refused = await post(`/api/chats/${gone}/say`, { content: 'carry on' })
  assert.equal(refused.status, 409)
  assert.equal(refused.json.refusal.cause, 'folder_gone')
  assert.match(refused.json.refusal.sentence, /worktree-gone-3/)
  assert.equal(bgArgs(), null)
  assert.equal(hub.getSession(gone)?.condition, 'over')
  assert.ok(Object.hasOwn(removedLines(), gone))
  // `claude --bg` refuses: a refusal the phone shows, the words back in its box, and it's still in History.
  const refuses = randomUUID()
  await removedSession(refuses, jobLine(refuses))
  writeFileSync(join(fakeDir(), 'bg-refuses'), '')
  const no = await post(`/api/chats/${refuses}/say`, { content: 'carry on' })
  rmSync(join(fakeDir(), 'bg-refuses'))
  assert.equal(no.status, 409)
  assert.match(no.json.refusal.sentence, /didn’t start the session/)
  assert.equal(hub.getSession(refuses)?.condition, 'over')
  // It started, and `claude attach` won't open: a refusal too, and it's a job now, so no second one.
  const shut = randomUUID()
  await removedSession(shut, jobLine(shut))
  nextBg('dead0000', shut)
  const closed = await post(`/api/chats/${shut}/say`, { content: 'carry on' })
  assert.equal(closed.status, 409)
  assert.equal(closed.json.refusal.cause, 'tty_occupied')
  assert.equal(hub.agentJobOf(shut), 'dead0000')
  rmSync(join(fakeDir(), 'bg-args'))
  assert.equal((await post(`/api/chats/${shut}/say`, { content: 'carry on' })).json.refusal.cause, 'tty_occupied')
  assert.equal(bgArgs(), null)
  rmSync(join(fakeDir(), 'bg-as'))
  hooks.uninstallIntegration()
})

test('History reaches what /resume would offer: older than the start’s look, from any project, removed ones whatever /resume makes of them; never a rewind’s, nor -p runs; search finds them', async () => {
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', 'older-tests')
  mkdirSync(dir, { recursive: true })
  const line = (id: string, extra: object = {}) => JSON.stringify({ parentUuid: null, type: 'user', cwd: scratch, sessionId: id, entrypoint: 'cli', uuid: randomUUID(), timestamp: '2026-01-01T00:00:00.000Z', message: { role: 'user', content: `needleword from ${id}` }, ...extra }) + '\n'
  const old = (id: string, text: string) => {
    const p = join(dir, `${id}.jsonl`)
    writeFileSync(p, text)
    const t = new Date(Date.now() - 200 * 24 * 3600_000)
    utimesSync(p, t, t)
  }
  old('older-plain-1', line('older-plain-1'))
  old('older-print-1', line('older-print-1', { entrypoint: 'sdk-cli' }))
  old('older-side-1', line('older-side-1', { isSidechain: true }))
  old('older-removed-1', line('older-removed-1', { entrypoint: 'sdk-cli' }))
  old('older-rewound-1', line('older-rewound-1'))
  setDeleted('older-removed-1', null)
  setReplaced('older-rewound-1', 'older-plain-1', null)
  const resynced: number[] = []
  const stop = hub.addClient({ send: () => {}, resync: () => resynced.push(hub.listSessions().length) })
  const heard: string[] = []
  const stop2 = hub.addClient({ send: (s) => { const m = JSON.parse(s); if (m.topic === 'chat.changed') heard.push(m.chat.ref) } })
  hub.discover()
  assert.equal(hub.getSession('older-plain-1'), undefined, 'not in the start’s look: 200 days old')
  assert.ok((await hub.discoverOlder()) >= 2)
  assert.equal(hub.getSession('older-plain-1')?.condition, 'over')
  assert.equal(hub.getSession('older-plain-1')?.heading, 'needleword from older-plain-1')
  assert.equal(hub.getSession('older-removed-1')?.condition, 'over', 'removed: always in History')
  assert.equal(hub.getSession('older-print-1'), undefined, '/resume doesn’t offer a -p run')
  assert.equal(hub.getSession('older-side-1'), undefined, 'nor an agent’s transcript')
  assert.equal(hub.getSession('older-rewound-1'), undefined, 'a rewind’s stays hidden')
  assert.equal(resynced.length, 1, 'one snapshot for the lot')
  assert.ok(!heard.includes('older-plain-1'), 'no message for each')
  assert.equal(await hub.discoverOlder(), 0, 'read once')
  stop()
  stop2()
  const found = await get('/api/past/find?find=needleword')
  assert.deepEqual(found.json.hits.map((x: { ref: string }) => x.ref).sort(), ['older-plain-1', 'older-removed-1'])
})

// ── Restart session (docs/PROTOCOL.md, "Session menu") ───────────────────────

/** The arguments the holder of session [id] started claude with, once it has them. */
async function restartHolderArgs(id: string, not?: string): Promise<{ term: string; args: string[] }> {
  const dir = join(process.env.HYPERNOVA_SUPPORT!, 'terms')
  const t0 = Date.now()
  while (Date.now() - t0 < 5000) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json') || f === `${not}.json`) continue
      try {
        const meta = JSON.parse(readFileSync(join(dir, f), 'utf8'))
        if (meta.sessionId === id) return { term: f.slice(0, -'.json'.length), args: meta.args }
      } catch {}
    }
    await new Promise((ok) => setTimeout(ok, 50))
  }
  throw new Error('no holder for ' + id)
}

test('Restart: a shared terminal closes and the same conversation resumes in a new one, same id, one session', async () => {
  const id = createSharedSession({ cwd: scratch, prompt: 'Quick one', permissionMode: 'plan', model: 'sonnet', effort: 'low' })
  const first = await restartHolderArgs(id)
  const t0 = Date.now()
  while (!termOf(id) && Date.now() - t0 < 5000) {
    scanTerms()
    await new Promise((ok) => setTimeout(ok, 50))
  }
  assert.equal(termOf(id), first.term)
  // Claude Code has written the conversation down: --resume, not a new one.
  const transcriptFile = join(process.env.CLAUDE_CONFIG_DIR!, 'projects', 'restart-tests', `${id}.jsonl`)
  mkdirSync(join(process.env.CLAUDE_CONFIG_DIR!, 'projects', 'restart-tests'), { recursive: true })
  writeFileSync(transcriptFile, JSON.stringify({ type: 'user', cwd: scratch, sessionId: id, timestamp: new Date().toISOString(), message: { role: 'user', content: 'Quick one' } }) + '\n')
  hub.upsertSession(id, { condition: 'resting', transcriptPath: transcriptFile, askMode: 'plan' })
  const before = hub.listSessions().length
  const removed: string[] = []
  hub.addClient({ send: (s) => { const m = JSON.parse(s); if (m.topic === 'chat.gone') removed.push(m.ref) } })
  const r = await post(`/api/chats/${id}/reboot`, {})
  assert.equal(r.status, 200, JSON.stringify(r.json))
  assert.equal(r.json.chat.ref, id, 'the same id')
  assert.equal(r.json.chat.condition, 'launching')
  assert.equal(hub.listSessions().length, before, 'one card')
  assert.deepEqual(removed, [])
  assert.equal(termAlive(first.term, null), false, 'the old terminal closed')
  assert.ok(existsSync(transcriptFile), 'the conversation stays')
  const second = await restartHolderArgs(id, first.term)
  assert.notEqual(second.term, first.term)
  const a = second.args
  assert.equal(a[a.indexOf('--resume') + 1], id)
  assert.ok(!a.includes('--fork-session'))
  // It runs as it did: mode, model and effort.
  assert.equal(a[a.indexOf('--permission-mode') + 1], 'plan')
  assert.equal(a[a.indexOf('--model') + 1], 'sonnet')
  assert.equal(a[a.indexOf('--effort') + 1], 'low')
  // The old claude's last word isn't the session ending.
  assert.equal(hub.isRestarting(id), true)
  // One at a time: a second would close the terminal this one just opened.
  const again = await post(`/api/chats/${id}/reboot`, {})
  assert.equal(again.status, 409)
  assert.equal(again.json.refusal.cause, 'occupied')
  hub.clearRestarting(id)
})

test('Restart: at work it still goes (the phone asked), never a bypass; a job is claude respawn; what can’t says why', async () => {
  const id = createSharedSession({ cwd: scratch, prompt: 'Quick one' })
  const first = await restartHolderArgs(id)
  const t0 = Date.now()
  while (!termOf(id) && Date.now() - t0 < 5000) {
    scanTerms()
    await new Promise((ok) => setTimeout(ok, 50))
  }
  hub.upsertSession(id, { condition: 'busy', askMode: 'bypassPermissions' })
  const r = await post(`/api/chats/${id}/reboot`, {})
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const second = await restartHolderArgs(id, first.term)
  assert.ok(!second.args.includes('bypassPermissions'), JSON.stringify(second.args))
  hub.clearRestarting(id)
  // A job: the same route as respawn.
  settings.claudeAgents = true
  job('restart-job-1', 'rest0001', 'idle', { version: '2.1.312' })
  hub.pollRegistry()
  const from = verbsSince(0).length
  const j = await post('/api/chats/restart-job-1/reboot', {})
  assert.equal(j.status, 200, JSON.stringify(j.json))
  assert.deepEqual(verbsSince(from), ['respawn rest0001'])
  // A terminal it doesn't hold.
  const p = spawn('sleep', ['30'], { stdio: 'ignore' })
  procs.push(p)
  const entry = join(registry, `${p.pid}.json`)
  writeFileSync(entry, JSON.stringify({ pid: p.pid, sessionId: 'restart-open-1', cwd: scratch, kind: 'interactive', status: 'idle', startedAt: Date.now(), updatedAt: Date.now() }))
  hub.pollRegistry()
  const open = await post('/api/chats/restart-open-1/reboot', {})
  assert.equal(open.status, 409)
  assert.equal(open.json.refusal.cause, 'tty_showing')
  assert.ok(hub.getSession('restart-open-1'), 'nothing forgotten')
  rmSync(entry)
  // Nothing running.
  hub.upsertSession('restart-ended-1', { workFolder: scratch, startedIn: 'tty', condition: 'over' })
  const ended = await post('/api/chats/restart-ended-1/reboot', {})
  assert.equal(ended.status, 409)
  assert.equal(ended.json.refusal.cause, 'not_open')
})
