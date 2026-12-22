// scripts/from-hypernova.sh on its own: when it moves a Hypernova install's data to Nebrio, and when it leaves it alone.
// The whole move, with the real old release and systemd, is scripts/test-from-hypernova.sh.
import { test, type TestContext } from 'node:test'
import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { existsSync, lstatSync, mkdirSync, mkdtempSync, readFileSync, readlinkSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const SCRIPT = join(import.meta.dirname, '..', '..', 'scripts', 'from-hypernova.sh')

/** A home whose path has a space, as a Mac's Application Support does. [docker]: what `docker ps -q` prints. */
function home(t: TestContext, o: { data?: boolean; uninstall?: string; docker?: string } = {}) {
  const root = mkdtempSync(join(tmpdir(), 'nb move-'))
  t.after(() => rmSync(root, { recursive: true, force: true }))
  const at = (...p: string[]) => join(root, ...p)
  mkdirSync(at('bin'))
  mkdirSync(at('state', 'hypernova', 'logs'), { recursive: true })
  if (o.data !== false) {
    mkdirSync(at('data', 'hypernova', 'terms'), { recursive: true })
    writeFileSync(at('data', 'hypernova', 'devices.json'), '["a phone"]')
  }
  const tool = (name: string, text: string) => writeFileSync(at('bin', name), `#!/bin/sh\n${text}\n`, { mode: 0o755 })
  tool('hypernova', o.uninstall ?? `echo "uninstall $*" >> "${at('calls')}"`)
  tool('docker', `echo "$*" >> "${at('docker-calls')}"\nprintf '%b' '${o.docker ?? ''}'`)
  tool('systemctl', 'exit 3')
  const move = () => spawnSync('bash', ['-euo', 'pipefail', '-c', '. "$0"; from_hypernova "$@"; echo went on', SCRIPT, at('data', 'hypernova'), at('data', 'nebrio'), at('state', 'hypernova'), at('state', 'nebrio'), at('bin', 'hypernova')], {
    encoding: 'utf8', env: { PATH: `${at('bin')}:/usr/bin:/bin`, HOME: root },
  })
  return { at, move }
}

test('its data is moved whole, with a link in its place, after its own uninstall', (t) => {
  const h = home(t)
  const r = h.move()
  assert.equal(r.status, 0, r.stderr)
  assert.equal(readFileSync(h.at('calls'), 'utf8'), 'uninstall uninstall --yes\n')
  assert.equal(readFileSync(h.at('data', 'nebrio', 'devices.json'), 'utf8'), '["a phone"]')
  assert.equal(readlinkSync(h.at('data', 'hypernova')), h.at('data', 'nebrio'))
  assert.ok(existsSync(h.at('data', 'hypernova', 'terms')), 'the old name still leads there')
  assert.equal(readlinkSync(h.at('state', 'hypernova')), h.at('state', 'nebrio'))
  const again = h.move()
  assert.equal(again.stdout, 'went on\n', 'a second run finds nothing to do')
})

test('no Hypernova here, or a folder that isn’t its data: nothing happens', (t) => {
  assert.equal(home(t, { data: false }).move().stdout, 'went on\n')
  const h = home(t)
  rmSync(h.at('data', 'hypernova', 'devices.json'))
  assert.equal(h.move().stdout, 'went on\n')
  assert.ok(lstatSync(h.at('data', 'hypernova')).isDirectory())
})

test('Nebrio has data of its own, also a link that leads nowhere: both are left as they are', (t) => {
  for (const make of [(p: string) => mkdirSync(p), (p: string) => symlinkSync('/nowhere', p)]) {
    const h = home(t)
    make(h.at('data', 'nebrio'))
    const r = h.move()
    assert.match(r.stdout, /left as they are[^]*went on/)
    assert.ok(!existsSync(h.at('calls')), 'Hypernova wasn’t removed')
    assert.ok(existsSync(h.at('data', 'hypernova', 'devices.json')))
  }
})

test('an isolated session of its own still running: it says so, stops the install and changes nothing', (t) => {
  const h = home(t, { docker: 'abc123\\n' })
  const r = h.move()
  assert.equal(r.status, 1)
  assert.match(r.stderr, /Isolated sessions of Hypernova's are still running \(1\).*Nothing was changed/)
  assert.doesNotMatch(r.stdout, /went on/)
  assert.ok(!existsSync(h.at('calls')))
  assert.ok(existsSync(h.at('data', 'hypernova', 'devices.json')))
  // Only its own server's: the label is made from its folder's path (iso/paths.ts, SERVER_TAG).
  const tag = createHash('sha256').update(h.at('data', 'hypernova')).digest('hex').slice(0, 10)
  assert.ok(readFileSync(h.at('docker-calls'), 'utf8').includes(`label=iso.server=${tag} `))
})

test('its uninstall fails: the install stops, and the data is where it was', (t) => {
  const h = home(t, { uninstall: 'echo no >&2; exit 1' })
  const r = h.move()
  assert.equal(r.status, 1)
  assert.match(r.stderr, /couldn't be stopped and removed/)
  assert.ok(lstatSync(h.at('data', 'hypernova')).isDirectory())
  assert.ok(!existsSync(h.at('data', 'nebrio')))
})
