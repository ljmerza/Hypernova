// The install script's WSL notes (SPEC.md, Part 1). The script itself is never run: these tests take
// `say`'s and `wsl_hint`'s definitions out of it and run them in a bash of their own.

import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { after, before, describe, test } from 'node:test'
import { commandPart, functionDefinition, HintRunner, linesOutsideHeredocs } from './wsl-helpers/script.ts'
import type { HintCase, HintResult } from './wsl-helpers/script.ts'

const SCRIPT = join(import.meta.dirname, '..', '..', 'scripts', 'install-linux.sh')
const scriptText = readFileSync(SCRIPT, 'utf8')

// Version lines (the release is the word after "Linux version ").
const versionLine = (release: string, builtBy = 'root@buildhost') =>
  `Linux version ${release} (${builtBy}) (gcc (GCC) 11.2.0, GNU ld (GNU Binutils) 2.37) #1 SMP Tue Nov 5 00:21:55 UTC 2024\n`
const WSL2_OLD = versionLine('5.10.16.3-microsoft-standard')
const WSL2_NEW = versionLine('5.15.167.4-microsoft-standard-WSL2')
const WSL2_PLUS = versionLine('6.6.36.6-microsoft-standard-WSL2+')
const WSL2_KERNELS: [string, string][] = [
  ['microsoft-standard', WSL2_OLD],
  ['microsoft-standard-WSL2', WSL2_NEW],
  ['microsoft-standard-WSL2+', WSL2_PLUS],
]
const WSL1 =
  'Linux version 4.4.0-19041-Microsoft (Microsoft@Microsoft.com) (gcc version 5.4.0 (GCC) ) #1237-Microsoft Sat Sep 11 14:32:00 PST 2021\n'
const OWN_KERNEL = versionLine('6.10.14-own-build', 'me@desktop')
const ORDINARY: [string, string][] = [
  ['Ubuntu generic', versionLine('6.8.0-45-generic', 'buildd@lcy02-amd64-115')],
  ['Debian cloud', versionLine('6.1.0-25-cloud-amd64', 'debian-kernel@lists.debian.org')],
  ['AWS', versionLine('6.8.0-1016-aws', 'buildd@lcy02-amd64-046')],
  ['Raspberry Pi', versionLine('6.6.31+rpt-rpi-v8', 'serge@raspberrypi.com')],
]
const MICROSOFT_OUTSIDE_RELEASE = versionLine('6.8.0-45-generic', 'builder@microsoft.com')

// The script's own words.
const EXPERIMENTAL =
  '  This is WSL on Windows. Hypernova\'s support for it is experimental: see docs/INSTALL.md, "Windows (experimental)".'
const NAT = "  WSL's default network (NAT) keeps this PC off your phone's Wi-Fi."
const MIRRORED =
  '  Mirrored networking lets the phone in; that, and keeping WSL running with no window open, are in the guide.'
const BOOT = '      [boot]'
const SYSTEMD_TRUE = '      systemd=true'

let runner: HintRunner
const results: { name: string; result: HintResult }[] = []

before(() => {
  runner = new HintRunner(scriptText)
})
after(() => {
  runner?.cleanup()
})

/** Runs wsl_hint and checks it finished by itself with status 0 (it asks nothing). */
function hint(name: string, c: HintCase): string[] {
  const result = runner.run(c)
  results.push({ name, result })
  assert.equal(result.error, undefined, `${name}: bash didn't run or timed out: ${result.error}`)
  assert.equal(result.signal, null, `${name}: wsl_hint was killed (it hung waiting?)`)
  assert.equal(result.status, 0, `${name}: exit status ${result.status}; stderr: ${result.stderr}`)
  assert.equal(result.stderr, '', `${name}: wrote to stderr`)
  return result.stdout.split('\n')
}

function assertSilent(name: string, c: HintCase): void {
  const lines = hint(name, c)
  assert.deepEqual(lines, [''], `${name}: expected no output at all, got:\n${lines.join('\n')}`)
}

function assertWsl2Notes(name: string, lines: string[]): void {
  assert.ok(lines.includes(EXPERIMENTAL), `${name}: no "This is WSL on Windows ... experimental" note`)
  assert.ok(lines.includes(NAT), `${name}: no note that NAT keeps the PC off the phone's Wi-Fi`)
  assert.ok(lines.includes(MIRRORED), `${name}: no note about mirrored networking`)
  assert.ok(!lines.some((l) => /WSL 1\b/.test(l)), `${name}: talks about WSL 1`)
  assert.ok(!lines.some((l) => l.includes('--set-version')), `${name}: tells a WSL 2 user to convert`)
  // Ends with an empty line: the last note, then a line of its own with nothing on it.
  assert.ok(lines.length >= 3, `${name}: too little output`)
  assert.deepEqual(lines.slice(-3), [MIRRORED, '', ''], `${name}: output doesn't end with an empty line`)
}

describe('install-linux.sh WSL notes', () => {
  test('where it runs: wsl_hint /proc/version /run/systemd/system is called once, before packages, apt-get and sudo', () => {
    const lines = linesOutsideHeredocs(scriptText)
    const calls = lines.flatMap((l, i) => (l === 'wsl_hint /proc/version /run/systemd/system' ? [i] : []))
    assert.equal(calls.length, 1, `expected exactly one line "wsl_hint /proc/version /run/systemd/system", found ${calls.length}`)
    const call = calls[0]

    const packages = lines.findIndex((l) => l.startsWith('# ── 1. System packages'))
    assert.ok(packages >= 0, 'no "# ── 1. System packages" line in the script')
    assert.ok(call < packages, `wsl_hint is called on line ${call + 1}, after the packages step starts (line ${packages + 1})`)

    // A line that runs (or prepares to run) apt-get or sudo: the word outside quotes and comments.
    const runsPrivileged = lines.flatMap((l, i) => (/(^|[^\w-])(apt-get|sudo)(?![\w-])/.test(commandPart(l)) ? [i] : []))
    assert.ok(runsPrivileged.length > 0, 'found no line running apt-get or sudo (is the check broken?)')
    assert.ok(
      call < runsPrivileged[0],
      `wsl_hint is called on line ${call + 1}, after line ${runsPrivileged[0] + 1} which runs apt-get or sudo: ${lines[runsPrivileged[0]]}`,
    )
  })

  test('it asks nothing: wsl_hint never reads input', () => {
    const definition = functionDefinition(scriptText, 'wsl_hint')
    const code = definition.split('\n').map(commandPart).join('\n')
    assert.ok(!/(^|[^\w-])read(?![\w-])/.test(code), 'wsl_hint uses read')
    // Nor does it read stdin some other way (cat with no file, or of /dev/stdin or /dev/tty).
    assert.ok(!/\/dev\/(stdin|tty)/.test(definition), 'wsl_hint reads /dev/stdin or /dev/tty')
  })

  test('WSL 2 with systemd running: experimental note, NAT and mirrored networking; no systemd, no WSL 1', () => {
    for (const [kind, version] of WSL2_KERNELS) {
      for (const env of [{}, { WSL_DISTRO_NAME: 'Ubuntu-24.04' }] as Record<string, string>[]) {
        const name = `WSL 2 (${kind}) with systemd, env ${JSON.stringify(env)}`
        const lines = hint(name, { version, systemd: true, env })
        assertWsl2Notes(name, lines)
        assert.ok(!lines.some((l) => /systemd/i.test(l)), `${name}: talks about systemd`)
        assert.deepEqual(lines, [EXPERIMENTAL, NAT, MIRRORED, '', ''], `${name}: unexpected output`)
      }
    }
  })

  test('WSL 2 without systemd: also how to turn systemd on, and that it installs anyway', () => {
    for (const [kind, version] of WSL2_KERNELS) {
      for (const [env, distro] of [
        [{}, 'Ubuntu'],
        [{ WSL_DISTRO_NAME: 'Debian' }, 'Debian'],
        [{ WSL_DISTRO_NAME: 'Ubuntu-22.04' }, 'Ubuntu-22.04'],
      ] as [Record<string, string>, string][]) {
        const name = `WSL 2 (${kind}) without systemd, env ${JSON.stringify(env)}`
        const lines = hint(name, { version, systemd: false, env })
        assertWsl2Notes(name, lines)

        const at = (what: string, find: (l: string) => boolean) => {
          const i = lines.findIndex(find)
          assert.ok(i >= 0, `${name}: no ${what}`)
          return i
        }
        const boot = at('line "[boot]" on its own', (l) => l === BOOT)
        const systemdTrue = at('line "systemd=true" on its own', (l) => l === SYSTEMD_TRUE)
        const wslConf = at('mention of /etc/wsl.conf', (l) => l.includes('/etc/wsl.conf'))
        const shutdown = at('"wsl --shutdown" in PowerShell', (l) => /wsl --shutdown\b.*PowerShell/.test(l))
        const reopen = at(`opening ${distro} again`, (l) => l.includes(`open ${distro} again`))
        const anyway = at('"installing anyway" note', (l) => /Installing anyway/.test(l))
        at('"hypernova run" to start the server until then', (l) => /\bhypernova run\b/.test(l))
        assert.ok(
          lines.slice(0, boot).some((l) => /systemd/.test(l)),
          `${name}: no note, before the steps, that systemd isn't running`,
        )
        assert.ok(boot < systemdTrue, `${name}: "[boot]" doesn't come before "systemd=true"`)
        assert.ok(systemdTrue <= wslConf, `${name}: the two lines aren't said to go in /etc/wsl.conf`)
        assert.ok(systemdTrue < shutdown, `${name}: "wsl --shutdown" doesn't come after the two lines`)
        assert.ok(shutdown <= reopen, `${name}: opening ${distro} again doesn't come after "wsl --shutdown"`)
        assert.ok(reopen < anyway, `${name}: "installing anyway" doesn't come after the steps`)
        if (distro !== 'Ubuntu') {
          assert.ok(!lines.some((l) => l.includes('Ubuntu ')), `${name}: names Ubuntu instead of ${distro}`)
        }
      }
    }
  })

  test('WSL 1: experimental note, and that it is meant for WSL 2 with wsl --set-version <distribution> 2', () => {
    for (const [env, distro] of [
      [{ WSL_DISTRO_NAME: 'Ubuntu-20.04' }, 'Ubuntu-20.04'],
      [{ WSL_DISTRO_NAME: 'kali-linux' }, 'kali-linux'],
      [{}, 'Ubuntu'],
    ] as [Record<string, string>, string][]) {
      for (const systemd of [true, false]) {
        const name = `WSL 1, systemd ${systemd}, env ${JSON.stringify(env)}`
        const lines = hint(name, { version: WSL1, systemd, env })
        assert.ok(lines.includes(EXPERIMENTAL), `${name}: no experimental note`)
        const wsl1 = lines.find((l) => /WSL 1\b/.test(l) && /meant for WSL 2/.test(l))
        assert.ok(wsl1, `${name}: no note that Hypernova is meant for WSL 2`)
        assert.match(wsl1, /PowerShell/, `${name}: the command isn't said to be for PowerShell`)
        assert.ok(
          wsl1.endsWith(`wsl --set-version ${distro} 2`),
          `${name}: expected "wsl --set-version ${distro} 2" in: ${wsl1}`,
        )
      }
    }
  })

  test("WSL with the owner's own kernel: WSL all the same when WSL_DISTRO_NAME is set or HYPERNOVA_WSL=1", () => {
    for (const env of [{ WSL_DISTRO_NAME: 'Ubuntu' }, { WSL_DISTRO_NAME: 'Arch' }, { HYPERNOVA_WSL: '1' }] as Record<string, string>[]) {
      const name = `own kernel, env ${JSON.stringify(env)}`
      const lines = hint(name, { version: OWN_KERNEL, systemd: true, env })
      assert.ok(lines.includes(EXPERIMENTAL), `${name}: not taken for WSL`)
      assert.ok(lines.includes(NAT), `${name}: no NAT note`)
      assert.ok(lines.includes(MIRRORED), `${name}: no mirrored networking note`)
    }
    // ...and without either, the same kernel is just Linux (see also the silent cases).
    assertSilent('own kernel, no WSL variables', { version: OWN_KERNEL, systemd: true })
  })

  test('silent for ordinary Linux, Microsoft outside the release, no or empty version file, containers, HYPERNOVA_WSL=0', () => {
    for (const [kind, version] of ORDINARY) {
      for (const systemd of [true, false]) assertSilent(`${kind} kernel, systemd ${systemd}`, { version, systemd })
    }
    assertSilent('Microsoft only in who built it', { version: MICROSOFT_OUTSIDE_RELEASE, systemd: false })
    assertSilent('empty version file', { version: '', systemd: false })
    assertSilent('no version file', { version: null, systemd: false })
    for (const [kind, version] of WSL2_KERNELS) {
      assertSilent(`HYPERNOVA_CONTAINER=1 on ${kind}`, { version, systemd: false, env: { HYPERNOVA_CONTAINER: '1' } })
      assertSilent(`HYPERNOVA_WSL=0 on ${kind}`, { version, systemd: false, env: { HYPERNOVA_WSL: '0' } })
      assertSilent(`HYPERNOVA_WSL=0 and WSL_DISTRO_NAME on ${kind}`, {
        version,
        systemd: false,
        env: { HYPERNOVA_WSL: '0', WSL_DISTRO_NAME: 'Ubuntu' },
      })
    }
  })

  test('it asks nothing: with no terminal, every case above finished with status 0', () => {
    // The cases above each checked their own status; this one checks they all ran, and once more as a whole.
    assert.ok(results.length >= 40, `only ${results.length} cases ran`)
    const bad = results.filter(({ result }) => result.status !== 0 || result.signal !== null || result.error)
    assert.deepEqual(bad.map(({ name }) => name), [], 'cases that didn\'t finish with status 0')
  })
})
