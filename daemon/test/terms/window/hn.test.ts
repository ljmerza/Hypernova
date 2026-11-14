import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import { spawnSync } from 'node:child_process'
import { openWindows, shQuote } from '../../../src/terms/window/window.ts'
import { standIn, tempDir } from './standin.ts'

const NASTY = `it's "quoted" $HOME \`echo hi\` $(touch PWNED) \\ ; | & * ? ~ \n new line '' end'`

/** A stand-in "Node": a sh script that records its arguments (NUL-separated) and the variables it sees. */
function fakeNode(dir: string): { node: string; out: string } {
  const out = path.join(dir, 'out')
  const node = path.join(dir, 'fake node')
  fs.writeFileSync(
    node,
    [
      '#!/bin/sh',
      `o=${shQuote(out)}`,
      `printf '%s\\0' "$@" > "$o.args"`,
      `printf '%s' "\${HYPERNOVA_SUPPORT-<unset>}" > "$o.support"`,
      `printf '%s' "\${HYPERNOVA_LOGS-<unset>}" > "$o.logs"`,
      'exit 0',
      '',
    ].join('\n'),
    { mode: 0o755 },
  )
  fs.chmodSync(node, 0o755)
  return { node, out }
}

function setup(env: Record<string, string | undefined>) {
  const t = tempDir()
  const support = path.join(t.dir, 'support dir')
  const s = standIn(support, { env })
  const { node, out } = fakeNode(t.dir)
  const script = path.join(t.dir, "hn's script.ts")
  fs.writeFileSync(script, '// not run\n')
  s.host.nodePath = node
  s.host.hnScript = script
  const w = openWindows(s.host)
  return { t, s, w, node, out, script }
}

function runHn(hn: string, args: string[], cwd: string) {
  // A minimal environment so nothing from this process leaks in; run by its path with /bin/sh.
  return spawnSync('/bin/sh', [hn, ...args], { cwd, env: { PATH: '/usr/bin:/bin' }, encoding: 'utf8' })
}

test('hn: exact first two lines, mode 0755, under <supportDir>/bin', () => {
  const { t, s, w } = setup({})
  try {
    assert.equal(w.hnPath, path.join(s.host.supportDir, 'bin', 'hn'))
    w.writeHnBin()
    const text = fs.readFileSync(w.hnPath, 'utf8')
    const lines = text.split('\n')
    assert.equal(lines[0], '#!/bin/sh')
    assert.equal(lines[1], "# Hypernova's shared terminals (written by the Hypernova daemon; `hn` for help).")
    assert.equal(fs.statSync(w.hnPath).mode & 0o777, 0o755)
    assert.ok(!text.includes('HYPERNOVA_'), 'no exports when nothing is set')
  } finally {
    t.cleanup()
  }
})

test('hn: replaces what is there, mode reset to 0755', () => {
  const { t, w } = setup({})
  try {
    fs.mkdirSync(path.dirname(w.hnPath), { recursive: true })
    fs.writeFileSync(w.hnPath, 'old', { mode: 0o600 })
    w.writeHnBin()
    assert.ok(fs.readFileSync(w.hnPath, 'utf8').startsWith('#!/bin/sh\n'))
    assert.equal(fs.statSync(w.hnPath).mode & 0o777, 0o755)
    assert.deepEqual(fs.readdirSync(path.dirname(w.hnPath)), ['hn'])
  } finally {
    t.cleanup()
  }
})

test('hn: exports only the set, non-empty variables, in order, quoted', () => {
  for (const [env, expected] of [
    [{ HYPERNOVA_LOGS: '/l', HYPERNOVA_SUPPORT: '/s' }, ["export HYPERNOVA_SUPPORT='/s'", "export HYPERNOVA_LOGS='/l'"]],
    [{ HYPERNOVA_SUPPORT: '', HYPERNOVA_LOGS: '/l' }, ["export HYPERNOVA_LOGS='/l'"]],
    [{ HYPERNOVA_SUPPORT: '/s', HYPERNOVA_LOGS: undefined }, ["export HYPERNOVA_SUPPORT='/s'"]],
    [{ OTHER: 'x' }, []],
  ] as [Record<string, string | undefined>, string[]][]) {
    const { t, w } = setup(env)
    try {
      w.writeHnBin()
      const lines = fs.readFileSync(w.hnPath, 'utf8').split('\n')
      assert.deepEqual(lines.filter((l) => l.startsWith('export ')), expected)
      assert.deepEqual(lines.slice(2, 2 + expected.length), expected, 'right after the comment')
    } finally {
      t.cleanup()
    }
  }
})

test('hn: runs Node with the flag, the script and every argument exactly; sees the exports; nothing in values runs', () => {
  const env = { HYPERNOVA_SUPPORT: `/sup port/${NASTY}`, HYPERNOVA_LOGS: "/logs/it's" }
  const { t, w, out, script } = setup(env)
  try {
    w.writeHnBin()
    const args = ['attach', 'two words', '', `"dq"`, "'sq'", NASTY, '$(touch PWNED2)', '-x', '*', '']
    const r = runHn(w.hnPath, args, t.dir)
    assert.equal(r.status, 0, r.stderr)
    const got = fs.readFileSync(out + '.args', 'utf8').split('\0')
    assert.equal(got.pop(), '')
    assert.deepEqual(got, ['--disable-warning=ExperimentalWarning', script, ...args])
    assert.equal(fs.readFileSync(out + '.support', 'utf8'), env.HYPERNOVA_SUPPORT)
    assert.equal(fs.readFileSync(out + '.logs', 'utf8'), env.HYPERNOVA_LOGS)
    assert.ok(!fs.existsSync(path.join(t.dir, 'PWNED')))
    assert.ok(!fs.existsSync(path.join(t.dir, 'PWNED2')))
  } finally {
    t.cleanup()
  }
})

test('hn: no arguments passes none; unset variables stay unset', () => {
  const { t, w, out, script } = setup({})
  try {
    w.writeHnBin()
    const r = runHn(w.hnPath, [], t.dir)
    assert.equal(r.status, 0, r.stderr)
    assert.equal(fs.readFileSync(out + '.args', 'utf8'), `--disable-warning=ExperimentalWarning\0${script}\0`)
    assert.equal(fs.readFileSync(out + '.support', 'utf8'), '<unset>')
    assert.equal(fs.readFileSync(out + '.logs', 'utf8'), '<unset>')
  } finally {
    t.cleanup()
  }
})

test('hn: paths with quotes and $ are quoted', () => {
  const t = tempDir()
  try {
    const odd = path.join(t.dir, `o'dd $(touch PWNED) dir`)
    fs.mkdirSync(odd)
    const { node, out } = fakeNode(odd)
    const script = path.join(odd, 'hn `x`.ts')
    fs.writeFileSync(script, '')
    const s = standIn(path.join(t.dir, 'support'))
    s.host.nodePath = node
    s.host.hnScript = script
    const w = openWindows(s.host)
    w.writeHnBin()
    const r = runHn(w.hnPath, ['a b'], t.dir)
    assert.equal(r.status, 0, r.stderr)
    assert.equal(fs.readFileSync(out + '.args', 'utf8'), `--disable-warning=ExperimentalWarning\0${script}\0a b\0`)
    assert.ok(!fs.existsSync(path.join(t.dir, 'PWNED')))
  } finally {
    t.cleanup()
  }
})

test('hn: exit 97 and nothing run when Node is missing or not executable', () => {
  for (const breakIt of [
    (node: string) => fs.rmSync(node),
    (node: string) => fs.chmodSync(node, 0o644),
  ]) {
    const { t, w, node, out } = setup({})
    try {
      w.writeHnBin()
      breakIt(node)
      const r = runHn(w.hnPath, ['x'], t.dir)
      assert.equal(r.status, 97)
      assert.ok(!fs.existsSync(out + '.args'))
    } finally {
      t.cleanup()
    }
  }
})

test('hn: exit 97 and nothing run when the script is missing or not a file', () => {
  for (const breakIt of [
    (script: string) => fs.rmSync(script),
    (script: string) => {
      fs.rmSync(script)
      fs.mkdirSync(script)
    },
  ]) {
    const { t, w, script, out } = setup({})
    try {
      w.writeHnBin()
      breakIt(script)
      const r = runHn(w.hnPath, ['x'], t.dir)
      assert.equal(r.status, 97)
      assert.ok(!fs.existsSync(out + '.args'))
    } finally {
      t.cleanup()
    }
  }
})

test('shQuote round-trips through sh', () => {
  const t = tempDir()
  try {
    for (const v of ['', "'", "''", NASTY, 'a\nb', '\\\'']) {
      const r = spawnSync('/bin/sh', ['-c', `printf '%s' ${shQuote(v)}`], { cwd: t.dir, encoding: 'utf8', env: {} })
      assert.equal(r.stdout, v)
    }
    assert.ok(!fs.existsSync(path.join(t.dir, 'PWNED')))
  } finally {
    t.cleanup()
  }
})
