// A stand-in for `git`, answering with the shapes recorded in data/git-outputs.md for the scenario a
// test wrote to scenario.json next to the launcher (process.argv[1]). Every run is logged to log.jsonl.
// It never touches anything outside its scenario's folders.
import fs from 'node:fs'
import path from 'node:path'

const bin = path.dirname(process.argv[1])
const sc = JSON.parse(fs.readFileSync(path.join(bin, 'scenario.json'), 'utf8'))
const argv = process.argv.slice(2)
const BLANK_TREE = '4b825dc642cb6eb9a060e54bf8d69288fbee4904'
const GLOBALS = ['--no-optional-locks', '-c', 'core.quotepath=off', '-c', 'core.fsmonitor=false']

let stdin
try { stdin = fs.readlinkSync('/proc/self/fd/0') } catch { stdin = 'closed' }
const ENV_KEYS = ['GIT_TERMINAL_PROMPT', 'GIT_PAGER', 'PAGER', 'GIT_EXTERNAL_DIFF', 'LC_ALL', 'GIT_OPTIONAL_LOCKS', 'GIT_LITERAL_PATHSPECS', 'PATH']
const env = {}
for (const k of ENV_KEYS) env[k] = process.env[k] ?? null
const cwd = process.cwd()
fs.appendFileSync(path.join(bin, 'log.jsonl'), JSON.stringify({ argv, cwd, env, stdin, pid: process.pid }) + '\n')

function fail(code, msg) {
  if (msg) process.stderr.write(msg + '\n')
  process.exitCode = code
}
function say(text, code = 0) {
  process.stdout.write(text)
  process.exitCode = code
}

function main() {
  // Leading options: the required ones, then any extra `-c key=value`.
  let i = 0
  const opts = []
  while (i < argv.length && argv[i].startsWith('-')) {
    if (argv[i] === '-c') { opts.push(argv[i], argv[i + 1]); i += 2 } else { opts.push(argv[i]); i += 1 }
  }
  for (let k = 0; k < GLOBALS.length; k++) {
    if (opts[k] !== GLOBALS[k]) return fail(129, 'stand-in: missing required global options')
  }
  const a = argv.slice(i)
  const line = a.join(' ')

  for (const h of sc.hang ?? []) {
    if (line.includes(h)) {
      fs.writeFileSync(path.join(bin, 'hang.pid'), String(process.pid))
      setInterval(() => {}, 60_000)
      return
    }
  }
  if (sc.flood && line.includes(sc.flood)) {
    fs.writeFileSync(path.join(bin, 'flood.pid'), String(process.pid))
    const chunk = Buffer.from(('+' + 'x'.repeat(99) + '\n').repeat(655))
    const pump = () => { while (process.stdout.write(chunk)) { /* fill */ } process.stdout.once('drain', pump) }
    pump()
    setInterval(() => {}, 60_000)
    return
  }

  // Change 5: the driver lookup. Read outside a repository too (as git reads the user's own configuration).
  if (a[0] === 'config') {
    if (line !== 'config --includes -z --name-only --get-regexp ^(filter|diff|merge)\\.') return fail(129, 'stand-in: unexpected config')
    const keys = sc.config ?? []
    return keys.length ? say(keys.map((k) => k + '\0').join('')) : fail(1)
  }

  const top = sc.top
  const inRepo = top && (cwd === top || cwd.startsWith(top + '/'))
  if (!inRepo) return fail(128, 'fatal: not a git repository (or any of the parent directories): .git')
  const prefix = cwd === top ? '' : cwd.slice(top.length + 1)
  const under = (p) => prefix === '' || p === prefix || p.startsWith(prefix + '/')

  if (line === 'rev-parse --show-toplevel') return say(top + '\n')
  if (line === 'rev-parse --verify -q HEAD') return sc.head ? say(sc.head + '\n') : fail(1)
  if (line === 'symbolic-ref --short -q HEAD') return sc.branch ? say(sc.branch + '\n') : fail(1)
  if (line === 'rev-parse --abbrev-ref HEAD') return say((sc.branch ?? 'HEAD') + '\n')
  if (line === 'rev-parse --git-dir --git-common-dir') {
    const gitDir = sc.gitDir ?? path.join(top, '.git')
    const commonDir = sc.commonDir ?? gitDir
    if (gitDir === commonDir) {
      if (cwd === top) return say(`${path.relative(cwd, gitDir)}\n${path.relative(cwd, commonDir)}\n`)
      return say(`${gitDir}\n${path.relative(cwd, commonDir)}\n`)
    }
    return say(`${gitDir}\n${commonDir}\n`)
  }
  if (line === 'status --porcelain=v1 -z -uall --no-renames -- .') {
    const out = (sc.status ?? []).filter(([, p]) => under(p.replace(/\/$/, ''))).map(([xy, p]) => `${xy} ${p}\0`).join('')
    return say(out)
  }
  if (a[0] === 'for-each-ref') {
    if (a[1] !== '--format=%(upstream:short)%00%(upstream:track)' || !a[2]?.startsWith('refs/heads/') || a.length !== 3) {
      return fail(129, 'stand-in: unexpected for-each-ref')
    }
    const b = a[2].slice('refs/heads/'.length)
    return say((sc.refs ?? {})[b] ?? '')
  }
  if (a[0] === 'diff' && a[1] === '--no-index') {
    for (const f of ['--no-color', '--no-ext-diff', '--no-textconv', '-U3']) if (!a.includes(f)) return fail(129, 'stand-in: missing ' + f)
    const dd = a.indexOf('--')
    const [from, to] = a.slice(dd + 1)
    if (from !== '/dev/null' || !to) return fail(129, 'stand-in: unexpected no-index')
    const data = fs.readFileSync(path.resolve(cwd, to))
    let out = `diff --git a/${to} b/${to}\nnew file mode 100644\nindex 0000000..1234567\n`
    if (data.subarray(0, 8000).includes(0)) {
      out += `Binary files /dev/null and b/${to} differ\n`
    } else {
      const text = data.toString('utf8')
      const lines = text.split('\n')
      if (lines.at(-1) === '') lines.pop()
      out += `--- /dev/null\n+++ b/${to}\n@@ -0,0 +1${lines.length === 1 ? '' : ',' + lines.length} @@\n`
      out += lines.map((l) => '+' + l + '\n').join('')
      if (!text.endsWith('\n') && text !== '') out += '\\ No newline at end of file\n'
    }
    return say(out, 1)
  }
  if (a[0] === 'diff') {
    const base = a[1]
    if (base !== (sc.head ?? BLANK_TREE)) return fail(128, `fatal: bad revision '${base}'`)
    const dd = a.indexOf('--')
    const specs = a.slice(dd + 1)
    if (a.includes('--numstat')) {
      if (!a.includes('-z') || !a.includes('--no-renames') || specs.join(' ') !== '.') return fail(129, 'stand-in: unexpected numstat')
      const out = (sc.numstat ?? []).filter(([, , p]) => under(p)).map(([ad, de, p]) => `${ad}\t${de}\t${p}\0`).join('')
      return say(out)
    }
    for (const f of ['--no-color', '--no-ext-diff', '--no-textconv', '--no-renames', '-U3']) if (!a.includes(f)) return fail(129, 'stand-in: missing ' + f)
    if (specs.length !== 1) return fail(129, 'stand-in: one path expected')
    const p = path.posix.join(prefix, specs[0])
    const d = (sc.diffs ?? {})[p]
    if (d && typeof d === 'object' && d.repeat) return say(d.head + d.line.repeat(d.repeat))
    return say(d ?? '')
  }
  return fail(129, `stand-in: unknown command: ${line}`)
}

main()
