import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as path from 'node:path'
import { holdsKeys, isReadablePlan, keyPlaceList, keyPlacePathsUnder } from '../../src/files/keep-back.ts'

const cases = (name: string) => [name, name.toUpperCase(), name.charAt(0) + name.slice(1, 3).toUpperCase() + name.slice(3)]

test('holdsKeys: every listed name, in different cases', () => {
  const names = [
    '.env', '.env.local', '.env.production', '.env.x',
    '.envrc', '.npmrc', '.pypirc', '.netrc', '.git-credentials', '.pgpass', '.my.cnf', '.s3cfg', '.boto', '.dockercfg',
    'credentials', 'credentials.json',
    'id_rsa', 'id_dsa', 'id_ecdsa', 'id_ed25519', 'id_rsa.pub', 'id_dsa.pub', 'id_ecdsa.pub', 'id_ed25519.pub',
  ]
  for (const tool of ['zsh', 'bash', 'sh', 'python', 'node_repl', 'psql', 'mysql', 'sqlite', 'irb', 'lesshst']) {
    names.push(`.${tool}_history`, `.${tool}history`)
  }
  for (const ending of ['pem', 'key', 'p12', 'pfx', 'jks', 'keystore', 'kdbx', 'ovpn', 'ppk']) {
    names.push(`x.${ending}`, `server.${ending}`, `a.b.${ending}`)
  }
  for (const name of names) {
    for (const n of cases(name)) assert.equal(holdsKeys(`/p/app/${n}`), true, n)
    assert.equal(holdsKeys(name), true, `bare ${name}`)
  }
})

test('holdsKeys: templates are never keys, even in a folder of keys', () => {
  for (const t of ['.env.example', '.env.sample', '.env.template', '.env.dist', '.env.defaults']) {
    for (const n of cases(t)) {
      assert.equal(holdsKeys(`/p/app/${n}`), false, n)
      assert.equal(holdsKeys(`/Users/me/.ssh/${n}`), false, `.ssh/${n}`)
      assert.equal(holdsKeys(`/Users/me/.config/gcloud/${n}`), false)
    }
  }
})

test('holdsKeys: near misses are not keys', () => {
  for (const n of ['.pem', '.KEY', 'history', '.history', '.zsh__history', '.zshhistory.bak', '.fish_history',
    'id_rsa.bak', 'id_rsa.pub.old', 'credentials.txt', 'my-credentials', '.envx', 'env', '.env_local', 'pem', 'key']) {
    assert.equal(holdsKeys(`/p/app/${n}`), false, n)
  }
})

test('change 10: .lesshst and lesshst hold keys, in any case, bare and in a folder', () => {
  for (const name of ['.lesshst', 'lesshst']) {
    for (const n of [name, name.toUpperCase(), name.replace('less', 'Less'), name.replace('hst', 'HST')]) {
      assert.equal(holdsKeys(n), true, `bare ${n}`)
      assert.equal(holdsKeys(`/home/me/${n}`), true, n)
      assert.equal(holdsKeys(`/p/app/state/less/${n}`), true, n)
      assert.equal(holdsKeys(`/p/app/${n}/`), true, `${n}/`)
    }
  }
  // Those the rule already caught stay caught.
  for (const n of ['.lesshst_history', '.lesshsthistory', '.LESSHST_HISTORY']) assert.equal(holdsKeys(`/p/app/${n}`), true, n)
})

test('change 10: the near misses of lesshst stay near misses', () => {
  for (const n of ['.lesshst.bak', 'lesshst.txt', 'my-lesshst', '.lesskey', '.LESSKEY', 'lesshst_', '.lesshst.']) {
    assert.equal(holdsKeys(`/p/app/${n}`), false, n)
    assert.equal(holdsKeys(n), false, `bare ${n}`)
  }
})

test('holdsKeys: a line break before .pem is still keys', () => {
  assert.equal(holdsKeys('/p/app/a\n.pem'), true)
  assert.equal(holdsKeys('/p/app/\n.pem'), true)
  assert.equal(holdsKeys('/p/app/.env.\n'), true)
  assert.equal(holdsKeys('/p/app/.env\n'), false)
})

test('holdsKeys: key folders anywhere in a path, any case', () => {
  for (const p of ['/x/.ssh/config', '/x/.SSH/config', '/a/b/.Ssh/c/d.txt', '/x/.aws/config', '/x/.Aws/config',
    '/x/.gnupg/a', '/x/.kube/config', '/x/.docker/config.json', '/x/.DOCKER/a', '/x/.config/gcloud/a',
    '/x/.CONFIG/GCloud/deep/a.txt', '.ssh/x', 'rel/.aws/x']) {
    assert.equal(holdsKeys(p), true, p)
  }
  for (const p of ['/x/.sshd/config', '/x/work/.ssh-notes/a', '/x/.config/a/gcloud/x', '/x/gcloud/.config/x', '/x/ssh/a']) {
    assert.equal(holdsKeys(p), false, p)
  }
})

test('holdsKeys: the plain cases', () => {
  for (const p of ['/p/app/history.md', '/p/app/src/history.ts', '/p/app/.zshrc', '/p/app/.env.example', '/p/app/README.md',
    '/p/app/src/env.ts', '/p/app/keys.ts', '/p/app/docs/ssh.md', '/p/app/environment.yml']) {
    assert.equal(holdsKeys(p), false, p)
  }
  for (const p of ['/p/app/.env', '/p/app/.env.local', '/p/app/certs/server.key', '/p/app/cert.pem', '/Users/me/.ssh/config',
    '/p/app/id_ed25519', '/p/app/.npmrc', '/Users/me/.aws/credentials', '/p/app/release.keystore', '/Users/me/.SSH/config',
    '/Users/me/.Aws/config', '/p/app/.GIT-CREDENTIALS']) {
    assert.equal(holdsKeys(p), true, p)
  }
})

test('holdsKeys: a folder is asked about as a file named _ inside it', () => {
  assert.equal(holdsKeys(path.join('/p/app/.ssh', '_')), true)
  assert.equal(holdsKeys(path.join('/p/app/src', '_')), false)
  assert.equal(holdsKeys(path.join('/p/.config/gcloud', '_')), true)
})

test('holdsKeys and isReadablePlan: separators at the end of a path are ignored', () => {
  for (const p of ['/p/app/.env/', '/p/app/.env//', '/p/app/.env', '/p/app/server.key/', '/p/app/credentials.json//']) {
    assert.equal(holdsKeys(p), true, p)
  }
  assert.equal(holdsKeys('/p/app/README.md/'), false)
  assert.equal(holdsKeys('/p/app/.env.example/'), false)
  const agents = ['/home/me/.codex']
  assert.equal(isReadablePlan('/home/me/.codex/plans/x.md/', agents), true)
  assert.equal(isReadablePlan('/home/me/.codex/plans/x.md//', agents), true)
  assert.equal(isReadablePlan('/home/me/.codex/plans/.env.md/', agents), false)
  assert.equal(isReadablePlan('/home/me/.codex/plans/ok.txt/', agents), false)
})

test('keyPlaceList: exactly the listed places', () => {
  const expected = [
    '.ssh', '.gnupg', '.aws', '.azure', '.config/gcloud', '.config/gh', '.kube', '.docker', '.password-store', '.config/op',
    '.terraform.d', '.vault-token', '.oci', '.fly', '.config/doctl', '.wrangler', '.cargo/credentials',
    '.cargo/credentials.toml', '.gem/credentials', '.claude.json',
    '.codex', '.gemini', '.config/github-copilot', '.config/configstore', '.config/rclone', '.config/hub',
    'Library/Keychains', 'Library/Cookies', 'Library/Mail', 'Library/Messages', 'Library/Safari', 'Library/Accounts',
    'Library/Calendars', 'Library/IdentityServices', 'Library/HTTPStorages', 'Library/WebKit', 'Library/Containers',
    'Library/Group Containers', 'Library/Application Support',
    '.mozilla', '.thunderbird', '.config/google-chrome', '.config/chromium', '.config/BraveSoftware',
    '.config/microsoft-edge', '.config/vivaldi', '.config/opera', '.local/share/keyrings', '.config/Bitwarden',
  ]
  assert.deepEqual([...keyPlaceList].sort(), [...expected].sort())
  assert.equal(new Set(keyPlaceList).size, keyPlaceList.length)
})

test('keyPlacePathsUnder: joined with the platform separator', () => {
  const paths = keyPlacePathsUnder('/h/me')
  assert.equal(paths.length, keyPlaceList.length)
  assert.ok(paths.includes(path.join('/h/me', '.config', 'gcloud')))
  assert.ok(paths.includes(path.join('/h/me', 'Library', 'Group Containers')))
  assert.ok(paths.includes(path.join('/h/me', '.ssh')))
})

test('isReadablePlan: the allowed and refused examples', () => {
  const agents = ['/home/me/.codex', '/home/me/.agent']
  for (const p of ['/home/me/.codex/plans/credentials.md', '/home/me/.codex/plans/x.md', '/home/me/.codex/plans/X.MD',
    '/home/me/.codex/plans/a/b/c/deep.Md', '/home/me/.agent/plans/p.md', '/home/me/.codex/plans/history.md']) {
    assert.equal(isReadablePlan(p, agents), true, p)
  }
  for (const p of ['/home/me/.codex/plans/.env.md', '/home/me/.codex/plans/.ssh/x.md', '/home/me/.codex/plans/x.md.bak',
    '/home/me/.codex/plans/.md', '/home/me/.codex/plans/x.markdown', '/home/me/.codex/plans.md',
    '/home/me/.codex/PLANS/x.md', '/home/me/.gemini/plans/x.md', '/elsewhere/.codex/plans/x.md',
    '/home/me/.codex/x.md', '/home/me/.codex/plans/', '/home/me/.codex/plans/../x.md', '/home/me/.CODEX/plans/x.md',
    '/home/me/.codex/plans/cert.pem.md'.replace('.md', '.pem')]) {
    assert.equal(isReadablePlan(p, agents), false, p)
  }
  assert.equal(isReadablePlan('/home/me/.codex/plans/x.md', []), false)
})
