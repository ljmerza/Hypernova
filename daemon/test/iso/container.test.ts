// The fixed docker argument lists of an isolated session (docs/SECURITY-MODEL.md, "Isolated sessions").
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { execArgs, expectedMounts, mountArg, mountProblems, overlayVolumeArgs, runArgs, type RunSpec } from '../../src/iso/container.ts'

const spec: RunSpec = {
  name: 'iso-t-r1', image: 'sha256:abc', run: 'r1', session: '0f1e2d3c-4b5a-4968-8778-695a4b3c2d1e', home: '/home/u', cwd: '/home/u/p',
  uid: 1000, gid: 1000, network: 'internet', hostAddrs: ['192.168.1.5'], ownPorts: [47321, 47322, 47323], homePublic: ['203.0.113.9'],
  claudeBin: '/home/u/.local/share/claude/versions/2.1.339', codexBin: null,
  homeMounts: [{ kind: 'bind', src: '/s/run/claude', dst: '/home/u/.claude', readonly: false }, { kind: 'bind', src: '/s/run/run', dst: '/run/hn', readonly: true }],
  volumes: [{ name: 'iso-t-r1-skills', dst: '/home/u/.claude/skills' }],
  folders: [{ path: '/home/u/p', writable: true }, { path: '/home/u/ref', writable: false }],
  gitGuards: ['/home/u/p/.git/config', '/home/u/p/.git/hooks'],
}

const pairs = (a: string[], flag: string): string[] => a.flatMap((v, i) => (a[i - 1] === flag ? [v] : []))

test('docker run carries every hardening flag', () => {
  const a = runArgs(spec)
  assert.deepEqual(a.slice(0, 2), ['run', '-d'])
  assert.equal(pairs(a, '--runtime')[0], 'runc', 'never the default (nvidia) runtime')
  assert.ok(!a.includes('--gpus') && !a.includes('--privileged'))
  assert.deepEqual(pairs(a, '--cap-drop'), ['ALL'])
  assert.deepEqual(pairs(a, '--cap-add'), ['NET_ADMIN', 'NET_RAW', 'CHOWN', 'DAC_OVERRIDE', 'FOWNER', 'SETUID', 'SETGID', 'SETPCAP'])
  assert.deepEqual(pairs(a, '--security-opt'), ['no-new-privileges', 'apparmor=docker-default'])
  assert.ok(a.includes('--read-only') && a.includes('--init'))
  assert.deepEqual(pairs(a, '--tmpfs'), ['/tmp:rw,nosuid,nodev,size=2g,mode=1777', '/var/tmp:rw,nosuid,nodev,size=256m,mode=1777', '/home/u:rw,nosuid,nodev,size=512m,mode=0755'])
  assert.deepEqual([pairs(a, '--memory')[0], pairs(a, '--memory-swap')[0], pairs(a, '--pids-limit')[0], pairs(a, '--cpus')[0]], ['8g', '8g', '1024', '4'])
  assert.deepEqual(pairs(a, '--ulimit'), ['core=0', 'nofile=1024:1024'])
  assert.deepEqual(pairs(a, '--log-driver'), ['none'])
  assert.deepEqual(pairs(a, '--sysctl'), ['net.ipv4.ip_unprivileged_port_start=1024', 'net.ipv6.conf.all.disable_ipv6=1'])
  assert.deepEqual(pairs(a, '--dns'), ['1.1.1.1', '9.9.9.9'])
  assert.deepEqual(pairs(a, '--dns-search'), ['.'])
  const labels = pairs(a, '--label')
  assert.ok(labels.includes('iso=1') && labels.some((l) => l.startsWith('iso.server=')) && labels.includes('iso.run=r1') && labels.includes(`iso.session=${spec.session}`))
  assert.equal(a.at(-1), 'sha256:abc', 'the image by id, last')
  const mounts = pairs(a, '--mount')
  assert.ok(mounts.includes('type=bind,src=/home/u/.local/share/claude/versions/2.1.339,dst=/opt/claude/claude,readonly'))
  assert.ok(mounts.includes('type=bind,src=/home/u/p,dst=/home/u/p'), 'the project writable, at its own path')
  assert.ok(mounts.includes('type=bind,src=/home/u/ref,dst=/home/u/ref,readonly'), 'an extra folder read-only')
  assert.ok(mounts.includes('type=bind,src=/home/u/p/.git/hooks,dst=/home/u/p/.git/hooks,readonly'), '.git/hooks read-only')
  assert.ok(!a.some((x) => /TOKEN|sk-/.test(x)), 'no credential on the command line')
  const env = pairs(a, '-e')
  assert.ok(env.includes('ISO_OWN_PORTS=47321,47322,47323'), 'the server’s own ports, for its firewall to keep closed')
  assert.ok(env.includes('ISO_HOST_ADDRS=192.168.1.5'))
  assert.ok(!env.some((e) => e.startsWith('ISO_HOST_PORTS=')), 'no list of opened ports')
})

test('a comma in a path is refused rather than passed to --mount', () => {
  assert.throws(() => mountArg('bind', '/a,b', '/x', false))
  assert.throws(() => overlayVolumeArgs('v', 'r', 's', { folder: 'skills', lower: '/a:b', upper: '/u', work: '/w' }))
})

test('docker exec runs as the session’s user, passes variables by name, and sets the detach key to one byte', () => {
  const a = execArgs({ name: 'iso-t-r1', uid: 1000, gid: 1000, cwd: '/home/u/p', home: '/home/u', envNames: ['CLAUDE_CODE_OAUTH_TOKEN'], program: '/opt/claude/claude', args: ['--resume', 'x'] })
  assert.equal(pairs(a, '-u')[0], '1000:1000')
  assert.equal(pairs(a, '--detach-keys')[0], 'ctrl-@')
  assert.ok(pairs(a, '-e').includes('CLAUDE_CODE_OAUTH_TOKEN'), 'by name, no value')
  assert.deepEqual(a.slice(-4), ['iso-t-r1', '/opt/claude/claude', '--resume', 'x'])
})

test('the mount check: exactly what was asked, and the hardening Docker reports', () => {
  const want = expectedMounts(spec)
  const Mounts = [...want.entries()].map(([dst, w]) => ({ Type: w.type, Destination: dst, RW: w.rw, ...(w.type === 'volume' ? { Name: w.source, Source: '/var/lib/docker/x' } : { Source: w.source }) }))
  const HostConfig = { Privileged: false, ReadonlyRootfs: true, Runtime: 'runc', SecurityOpt: ['no-new-privileges', 'apparmor=docker-default'],
    CapAdd: ['CAP_NET_ADMIN', 'CAP_NET_RAW', 'CAP_CHOWN', 'CAP_DAC_OVERRIDE', 'CAP_FOWNER', 'CAP_SETUID', 'CAP_SETGID', 'CAP_SETPCAP'], DeviceRequests: null }
  assert.deepEqual(mountProblems(spec, { Mounts, HostConfig }), [])
  const swapped = Mounts.map((m) => (m.Destination === '/home/u/p' ? { ...m, Source: '/home/u' } : m))
  assert.deepEqual(mountProblems(spec, { Mounts: swapped, HostConfig }), ['mount at /home/u/p isn\'t as asked'])
  assert.deepEqual(mountProblems(spec, { Mounts: [...Mounts, { Type: 'bind', Source: '/', Destination: '/host', RW: true }], HostConfig }), ['unexpected mount at /host'])
  assert.deepEqual(mountProblems(spec, { Mounts, HostConfig: { ...HostConfig, Runtime: 'nvidia' } }), ['not runc'])
})
