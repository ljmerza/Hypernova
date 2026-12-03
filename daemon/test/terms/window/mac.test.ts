import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { openWindows } from '../../../src/terms/window/window.ts'
import { standIn, tempDir, type Recorded, type StandIn } from './standin.ts'

const B = {
  alacritty: '/Applications/Alacritty.app',
  terminal: '/System/Applications/Utilities/Terminal.app',
  terminal2: '/Applications/Utilities/Terminal.app',
  iterm: '/Applications/iTerm.app',
  ghostty: '/Applications/Ghostty.app',
  wezterm: '/Applications/WezTerm.app',
  kitty: '/Applications/kitty.app',
}
const ALL = Object.values(B)
const OPEN = '/usr/bin/open'
const PS = '/bin/ps'
const GETCONF = '/usr/bin/getconf'
const ID = 't1'

function setup(opts: { app?: string | null; socket?: string | null; windows?: number; installed?: string[] } = {}) {
  const t = tempDir()
  const s = standIn(path.join(t.dir, 'support'))
  for (const b of opts.installed ?? ALL) s.present.add(b)
  s.holders.set(ID, { app: opts.app ?? null, socket: opts.socket ?? null, windows: opts.windows ?? 0 })
  const w = openWindows(s.host)
  const argv = [w.hnPath, 'attach', ID]
  const runDir = path.join(s.host.supportDir, 'run')
  const cmdFile = path.join(runDir, `attach-${ID}.command`)
  return { t, s, w, argv, runDir, cmdFile }
}

const c = (file: string, args: string[], timeoutMs = 10000): Recorded => ({ file, args, timeoutMs })
const noPs = (s: StandIn) => s.calls.filter((x) => x.file !== PS)

test('mac: each app opens with its exact commands', async () => {
  const cases: [string, string, (argv: string[], cmdFile: string) => Recorded[]][] = [
    ['ghostty', 'Ghostty', (argv) => [c(OPEN, ['-na', B.ghostty, '--args', '-e', ...argv])]],
    ['kitty', 'kitty', (argv) => [c(OPEN, ['-na', B.kitty, '--args', '-e', ...argv])]],
    ['wezterm', 'WezTerm', (argv) => [c(OPEN, ['-na', B.wezterm, '--args', 'start', '--', ...argv])]],
    ['terminal', 'Terminal', (_a, f) => [c(OPEN, ['-a', B.terminal, f])]],
    ['iterm', 'iTerm', (_a, f) => [c(OPEN, ['-a', B.iterm, f])]],
    [
      'alacritty',
      'Alacritty',
      (argv) => [
        c(GETCONF, ['DARWIN_USER_TEMP_DIR'], 3000),
        c(OPEN, ['-na', B.alacritty, '--args', '-e', ...argv]),
        c(OPEN, ['-a', B.alacritty]),
      ],
    ],
  ]
  for (const [key, name, expected] of cases) {
    const { t, s, w, argv, cmdFile } = setup({ app: key })
    try {
      s.answer = (call) => (call.file === GETCONF ? new Error('no getconf') : '')
      assert.deepEqual(await w.openOnMac(ID), { app: name, already: false })
      assert.deepEqual(s.calls, expected(argv, cmdFile), key)
      assert.deepEqual(s.logs, [['opened shared terminal', ID, 'in', key]])
    } finally {
      t.cleanup()
    }
  }
})

test('mac: Terminal uses its second bundle path when only that is installed', async () => {
  const { t, s, w, cmdFile } = setup({ app: 'terminal', installed: [B.terminal2] })
  try {
    assert.deepEqual(await w.openOnMac(ID), { app: 'Terminal', already: false })
    assert.deepEqual(s.calls, [c(OPEN, ['-a', B.terminal2, cmdFile])])
  } finally {
    t.cleanup()
  }
})

test('mac: app order — holder, setting, running, Terminal', async () => {
  // holder's app wins over the setting
  {
    const { t, s, w } = setup({ app: 'kitty' })
    try {
      s.setting.app = 'ghostty'
      assert.equal((await w.openOnMac(ID)).app, 'kitty')
      assert.ok(!s.calls.some((x) => x.file === PS), 'ps not needed')
    } finally {
      t.cleanup()
    }
  }
  // holder's app not installed → setting
  {
    const { t, s, w } = setup({ app: 'kitty', installed: ALL.filter((b) => b !== B.kitty) })
    try {
      s.setting.app = 'ghostty'
      assert.equal((await w.openOnMac(ID)).app, 'Ghostty')
    } finally {
      t.cleanup()
    }
  }
  // unknown holder key and unknown setting → running app
  {
    const { t, s, w } = setup({ app: 'xterm' })
    try {
      s.setting.app = 'hyper'
      s.answer = (call) =>
        call.file === PS ? '/sbin/launchd\n/Applications/WezTerm.app/Contents/MacOS/wezterm-gui\n/Applications/kitty.app/x\n' : ''
      assert.equal((await w.openOnMac(ID)).app, 'WezTerm')
      assert.deepEqual(s.calls[0], c(PS, ['-axo', 'comm='], 3000))
    } finally {
      t.cleanup()
    }
  }
  // running pattern order: iTerm2.app beats Terminal.app wherever it appears
  {
    const { t, s, w } = setup()
    try {
      s.answer = (call) => (call.file === PS ? 'Terminal.app/x\n/Applications/iTerm2.app/Contents/MacOS/iTerm2\n' : '')
      assert.equal((await w.openOnMac(ID)).app, 'iTerm')
    } finally {
      t.cleanup()
    }
  }
  // running app not installed → Terminal
  {
    const { t, s, w } = setup({ installed: [B.terminal] })
    try {
      s.answer = (call) => (call.file === PS ? 'Ghostty.app/x\n' : '')
      assert.equal((await w.openOnMac(ID)).app, 'Terminal')
    } finally {
      t.cleanup()
    }
  }
  // ps fails, nothing set → Terminal
  {
    const { t, s, w, cmdFile } = setup()
    try {
      s.answer = (call) => (call.file === PS ? new Error('ps failed') : '')
      assert.deepEqual(await w.openOnMac(ID), { app: 'Terminal', already: false })
      assert.deepEqual(noPs(s), [c(OPEN, ['-a', B.terminal, cmdFile])])
    } finally {
      t.cleanup()
    }
  }
  // nothing recognised running → Terminal
  {
    const { t, s, w } = setup()
    try {
      s.answer = (call) => (call.file === PS ? '/sbin/launchd\nbash\n' : '')
      assert.equal((await w.openOnMac(ID)).app, 'Terminal')
    } finally {
      t.cleanup()
    }
  }
})

test('mac: already open → only brought forward, failure ignored', async () => {
  for (const fail of [false, true]) {
    const { t, s, w, runDir } = setup({ app: 'ghostty', windows: 1 })
    try {
      s.answer = () => (fail ? new Error('nope') : '')
      assert.deepEqual(await w.openOnMac(ID), { app: 'Ghostty', already: true })
      assert.deepEqual(s.calls, [c(OPEN, ['-a', B.ghostty])])
      assert.deepEqual(s.logs, [])
      assert.ok(!fs.existsSync(runDir))
    } finally {
      t.cleanup()
    }
  }
})

test('mac: Alacritty with the holder socket', async () => {
  const sock = '/tmp/stand-in/Alacritty-1.sock'
  const { t, s, w, argv } = setup({ app: 'alacritty', socket: sock })
  try {
    s.present.add(sock)
    assert.deepEqual(await w.openOnMac(ID), { app: 'Alacritty', already: false })
    assert.deepEqual(s.calls, [
      c(B.alacritty + '/Contents/MacOS/alacritty', ['msg', '--socket', sock, 'create-window', '-e', ...argv]),
      c(OPEN, ['-a', B.alacritty]),
    ])
  } finally {
    t.cleanup()
  }
})

test('mac: Alacritty with a found socket (alive pid only); missing holder socket ignored', async () => {
  const { t, s, w, argv } = setup({ app: 'alacritty', socket: '/gone/Alacritty-5.sock' })
  try {
    const tmp = path.join(t.dir, 'darwin tmp')
    fs.mkdirSync(tmp)
    for (const n of ['Alacritty-100.sock', 'Alacritty-200.sock', 'Alacritty-x.sock', 'Other-300.sock', 'Alacritty-300.sockx'])
      fs.writeFileSync(path.join(tmp, n), '')
    s.alivePids.add(100).add(300)
    s.answer = (call) => (call.file === GETCONF ? tmp + '/\n' : '')
    assert.deepEqual(await w.openOnMac(ID), { app: 'Alacritty', already: false })
    assert.deepEqual(s.calls, [
      c(GETCONF, ['DARWIN_USER_TEMP_DIR'], 3000),
      c(B.alacritty + '/Contents/MacOS/alacritty', [
        'msg', '--socket', path.join(tmp, 'Alacritty-100.sock'), 'create-window', '-e', ...argv,
      ]),
      c(OPEN, ['-a', B.alacritty]),
    ])
  } finally {
    t.cleanup()
  }
})

test('mac: Alacritty with no live socket opens a new instance', async () => {
  const { t, s, w, argv } = setup({ app: 'alacritty' })
  try {
    const tmp = path.join(t.dir, 'dt')
    fs.mkdirSync(tmp)
    fs.writeFileSync(path.join(tmp, 'Alacritty-42.sock'), '')
    s.answer = (call) => (call.file === GETCONF ? tmp : '')
    await w.openOnMac(ID)
    assert.deepEqual(s.calls, [
      c(GETCONF, ['DARWIN_USER_TEMP_DIR'], 3000),
      c(OPEN, ['-na', B.alacritty, '--args', '-e', ...argv]),
      c(OPEN, ['-a', B.alacritty]),
    ])
  } finally {
    t.cleanup()
  }
})

test('mac: Alacritty retries once after 400 ms', async () => {
  const sock = '/s/Alacritty-1.sock'
  const bin = B.alacritty + '/Contents/MacOS/alacritty'
  const { t, s, w, argv } = setup({ app: 'alacritty', socket: sock })
  try {
    s.present.add(sock)
    const times: number[] = []
    let n = 0
    s.answer = (call) => {
      if (call.file !== bin) return ''
      times.push(performance.now())
      return ++n === 1 ? new Error('first fails') : ''
    }
    assert.deepEqual(await w.openOnMac(ID), { app: 'Alacritty', already: false })
    const msg = c(bin, ['msg', '--socket', sock, 'create-window', '-e', ...argv])
    assert.deepEqual(s.calls, [msg, msg, c(OPEN, ['-a', B.alacritty])])
    assert.ok(times[1] - times[0] >= 390, `waited ${times[1] - times[0]} ms`)
    assert.deepEqual(s.logs, [['opened shared terminal', ID, 'in', 'alacritty']])
  } finally {
    t.cleanup()
  }
})

test('mac: Alacritty failing twice falls back to Terminal', async () => {
  const sock = '/s/Alacritty-1.sock'
  const bin = B.alacritty + '/Contents/MacOS/alacritty'
  const { t, s, w, argv, cmdFile } = setup({ app: 'alacritty', socket: sock })
  try {
    s.present.add(sock)
    const err = new Error('no window')
    s.answer = (call) => (call.file === bin ? err : '')
    assert.deepEqual(await w.openOnMac(ID), { app: 'Terminal', already: false })
    const msg = c(bin, ['msg', '--socket', sock, 'create-window', '-e', ...argv])
    assert.deepEqual(s.calls, [msg, msg, c(OPEN, ['-a', B.terminal, cmdFile])])
    assert.deepEqual(s.logs, [
      ['open on mac failed with', 'alacritty', err],
      ['opened shared terminal', ID, 'in', 'terminal'],
    ])
  } finally {
    t.cleanup()
  }
})

test('mac: command file content, mode, folder; old files cleaned, new ones kept', async () => {
  const { t, s, w, argv, runDir, cmdFile } = setup({ app: 'iterm' })
  try {
    fs.mkdirSync(runDir, { recursive: true, mode: 0o755 })
    const old = path.join(runDir, 'attach-old.command')
    const fresh = path.join(runDir, 'attach-fresh.command')
    fs.writeFileSync(old, '')
    fs.writeFileSync(fresh, '')
    const past = new Date(Date.now() - 61_000)
    fs.utimesSync(old, past, past)
    const recent = new Date(Date.now() - 30_000)
    fs.utimesSync(fresh, recent, recent)

    await w.openOnMac(ID)
    assert.ok(!fs.existsSync(old))
    assert.ok(fs.existsSync(fresh))
    assert.equal(
      fs.readFileSync(cmdFile, 'utf8'),
      "#!/bin/sh\nprintf '\\033[3J\\033[H\\033[2J'\nexec " + argv.map((a) => `'${a}'`).join(' ') + '\n',
    )
    assert.equal(fs.statSync(cmdFile).mode & 0o777, 0o700)
    assert.equal(fs.statSync(runDir).mode & 0o777, 0o755, 'an existing folder is left as it is')
  } finally {
    t.cleanup()
  }
})

test('mac: run folder made 0700 when missing; the command file quotes and runs ARGV exactly', async () => {
  const t = tempDir()
  try {
    const support = path.join(t.dir, `sup'port $(touch PWNED)`)
    const s = standIn(support)
    s.present.add(B.terminal)
    const id = "id 'x' $(touch PWNED)"
    s.holders.set(id, { app: 'terminal', socket: null, windows: 0 })
    const w = openWindows(s.host)
    // A stand-in hn that records its arguments, at the hn path.
    fs.mkdirSync(path.dirname(w.hnPath), { recursive: true })
    const out = path.join(t.dir, 'args')
    fs.writeFileSync(w.hnPath, `#!/bin/sh\nprintf '%s\\0' "$@" > '${out}'\n`, { mode: 0o755 })
    fs.chmodSync(w.hnPath, 0o755)

    await w.openOnMac(id)
    const runDir = path.join(support, 'run')
    assert.equal(fs.statSync(runDir).mode & 0o777, 0o700)
    const files = fs.readdirSync(runDir)
    assert.equal(files.length, 1)
    assert.match(files[0], /^attach-.*\.command$/)
    const file = path.join(runDir, files[0])
    assert.deepEqual(s.calls, [c(OPEN, ['-a', B.terminal, file])])

    const { spawnSync } = await import('node:child_process')
    const r = spawnSync('/bin/sh', [file], { cwd: t.dir, env: { PATH: '/usr/bin:/bin', TERM: 'dumb' } })
    assert.equal(r.status, 0)
    assert.equal(fs.readFileSync(out, 'utf8'), `attach\0${id}\0`)
    assert.ok(!fs.existsSync(path.join(t.dir, 'PWNED')))
  } finally {
    t.cleanup()
  }
})

test('mac: a failure falls back to Terminal with its log line', async () => {
  const { t, s, w, argv, cmdFile } = setup({ app: 'wezterm' })
  try {
    const err = new Error('wezterm broke')
    s.answer = (call) => (call.args.includes(B.wezterm) ? err : '')
    assert.deepEqual(await w.openOnMac(ID), { app: 'Terminal', already: false })
    assert.deepEqual(s.calls, [
      c(OPEN, ['-na', B.wezterm, '--args', 'start', '--', ...argv]),
      c(OPEN, ['-a', B.terminal, cmdFile]),
    ])
    assert.deepEqual(s.logs, [
      ['open on mac failed with', 'wezterm', err],
      ['opened shared terminal', ID, 'in', 'terminal'],
    ])
  } finally {
    t.cleanup()
  }
})

test('mac: iTerm failing falls back to Terminal; fallback failure propagates', async () => {
  const { t, s, w } = setup({ app: 'iterm' })
  try {
    const err = new Error('all broken')
    s.answer = () => err
    await assert.rejects(w.openOnMac(ID), (e) => e === err)
    assert.equal(s.calls.length, 2)
    assert.deepEqual(s.logs, [['open on mac failed with', 'iterm', err]])
  } finally {
    t.cleanup()
  }
})

test('mac: Terminal failing → the 500 error', async () => {
  const { t, s, w, cmdFile } = setup({ app: 'terminal' })
  try {
    const err = new Error('terminal broke')
    s.answer = () => err
    await assert.rejects(w.openOnMac(ID), (e: Error & { status?: number }) => {
      assert.equal(e.message, 'Couldn’t open a terminal window on the Mac.')
      assert.equal(e.status, 500)
      return true
    })
    assert.deepEqual(s.calls, [c(OPEN, ['-a', B.terminal, cmdFile])])
    assert.deepEqual(s.logs, [['open on mac failed with', 'terminal', err]])
  } finally {
    t.cleanup()
  }
})

test('mac: unknown holder → 404, nothing run', async () => {
  const { t, s, w } = setup()
  try {
    await assert.rejects(w.openOnMac('nope'), (e: Error & { status?: number }) => {
      assert.equal(e.message, 'That session isn’t running in a shared terminal any more.')
      assert.equal(e.status, 404)
      return true
    })
    assert.deepEqual(s.calls, [])
    assert.deepEqual(s.logs, [])
  } finally {
    t.cleanup()
  }
})

test('mac: not a Mac → host.unavailable(), nothing run', async () => {
  const t = tempDir()
  try {
    const s = standIn(t.dir, { canOpen: false })
    s.holders.set(ID, { app: 'terminal', socket: null, windows: 0 })
    const w = openWindows(s.host)
    await assert.rejects(w.openOnMac(ID), (e) => e === s.unavailableError)
    assert.deepEqual(s.calls, [])
    assert.deepEqual(s.logs, [])
    assert.deepEqual(fs.readdirSync(t.dir), [])
  } finally {
    t.cleanup()
  }
})

test('mac: log calls in the source start with their fixed words as literals', () => {
  const src = fs.readFileSync(new URL('../../../src/terms/window/window.ts', import.meta.url), 'utf8')
  const calls = src.match(/\bhost\.log\([^\n]*/g) ?? []
  assert.deepEqual(calls.sort(), [
    "host.log('open on mac failed with', key, err)",
    "host.log('opened shared terminal', termId, 'in', used)",
  ])
})
