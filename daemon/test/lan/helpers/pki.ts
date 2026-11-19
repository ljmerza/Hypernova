// Keys, certificate requests and certificates a test makes for itself, with openssl (the one outside program
// these tests run). Nothing here imports the product: the tests check the product's output against these.
import { execFileSync } from 'node:child_process'
import { createHash, X509Certificate } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

const OPENSSL = '/usr/bin/openssl'
let made = 0

function openssl(dir: string, args: string[]): void {
  execFileSync(OPENSSL, args, { cwd: dir, stdio: ['ignore', 'pipe', 'pipe'] })
}

/** A new private key under [dir]; EC on [curve] (P-256 by default), or RSA 2048. Returns its PEM. */
export type TestKey = { path: string; pem: string }

export function ecKey(dir: string, curve: 'prime256v1' | 'secp384r1' = 'prime256v1'): TestKey {
  const path = join(dir, `key-${++made}.pem`)
  openssl(dir, ['ecparam', '-name', curve, '-genkey', '-noout', '-out', path])
  return { path, pem: readFileSync(path, 'utf8') }
}

export function rsaKey(dir: string): TestKey {
  const path = join(dir, `rsa-${++made}.pem`)
  openssl(dir, ['genpkey', '-algorithm', 'RSA', '-pkeyopt', 'rsa_keygen_bits:2048', '-out', path])
  return { path, pem: readFileSync(path, 'utf8') }
}

/** A PKCS#10 request for [key] with the subject CN=[cn], signed with SHA-256: its DER. */
export function csrDer(dir: string, key: TestKey, cn: string): Buffer {
  const path = join(dir, `csr-${++made}.der`)
  openssl(dir, ['req', '-new', '-key', key.path, '-subj', `/CN=${cn}`, '-sha256', '-outform', 'DER', '-out', path])
  return readFileSync(path)
}

/** A self-signed client certificate for [key] named CN=[cn] (no CA of the server's): its PEM. */
export function selfSigned(dir: string, key: TestKey, cn: string): string {
  const path = join(dir, `self-${++made}.pem`)
  openssl(dir, [
    'req', '-x509', '-new', '-key', key.path, '-subj', `/CN=${cn}`, '-sha256', '-days', '30',
    '-addext', 'extendedKeyUsage=clientAuth', '-addext', 'basicConstraints=critical,CA:FALSE', '-out', path,
  ])
  return readFileSync(path, 'utf8')
}

/** A phone's credentials: its key and the certificate it presents (both PEM). */
export type Creds = { key: string; cert: string }

export const sha256Hex = (der: Buffer): string => createHash('sha256').update(der).digest('hex')
export const pemOf = (der: Buffer): string => new X509Certificate(der).toString()
export const derOfPem = (pem: string): Buffer => Buffer.from(new X509Certificate(pem).raw)
