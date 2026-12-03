import { test } from 'node:test'
import assert from 'node:assert/strict'
import { maskForCommand, maskForTitle, maskSteps } from '../../src/normalize/masking.ts'

const M = '•••'
const t = maskForTitle
const c = maskForCommand

test('step 1: known key shapes', () => {
  assert.equal(t('bot 123456:' + 'A'.repeat(15) + 'b_-'.repeat(5) + ' ok'), `bot ${M} ok`)
  assert.equal(t('12345:' + 'xq'.repeat(20)), '12345:' + 'xq'.repeat(20)) // only 5 digits
  assert.equal(t('key sk-' + 'abcDEF_-'.repeat(3)), `key ${M}`)
  assert.equal(t('sk-short'), 'sk-short')
  assert.equal(t('xsk-' + 'a'.repeat(25)), 'xsk-' + 'a'.repeat(25)) // no word boundary
  for (const k of 'pousr') assert.equal(t(`gh${k}_` + 'a1'.repeat(10)), M)
  assert.equal(t('ghx_' + 'a1'.repeat(10)), 'ghx_' + 'a1'.repeat(10))
  assert.equal(t('github_pat_' + 'A_1'.repeat(8)), M)
  for (const k of 'abeprs') assert.equal(t(`xox${k}-123-abc-def`), M)
  assert.equal(t('xoxz-123-abc-def'), 'xoxz-123-abc-def')
  assert.equal(t('id AKIAABCDEFGHIJKLMNOP.'), `id ${M}.`)
  assert.equal(t('ASIAABCDEFGHIJKLMNOP'), M)
  assert.equal(t('AKIAABCDEFGHIJKLMNOPQ'), 'AKIAABCDEFGHIJKLMNOPQ') // 17: no boundary after 16
})

test('step 2: a password in a URL', () => {
  assert.equal(t('see https://bob:hunter2@example.com/x'), `see https://${M}@example.com/x`)
  assert.equal(t('postgres://u:p@h and ftp://a:b@c'), `postgres://${M}@h and ftp://${M}@c`)
  assert.equal(t('https://example.com/a:b@c'), 'https://example.com/a:b@c') // a / in the user part
  assert.equal(t('https://bob@example.com'), 'https://bob@example.com')
  assert.equal(t('x://a:b c@d'), 'x://a:b c@d')
})

test('step 3: curl and wget flags', () => {
  assert.equal(t('curl -u admin:pw https://x'), `curl -u ${M} https://x`)
  assert.equal(t('curl -uadmin:pw x'), `curl -u${M} x`)
  assert.equal(t('curl -sSLu admin:pw x'), `curl -sSLu ${M} x`)
  assert.equal(t('curl -U proxy:pw x'), `curl -U ${M} x`)
  assert.equal(t('curl -s0123456u a:b x'), 'curl -s0123456u a:b x') // more than 6 cluster characters
  assert.equal(t('curl -xu a:b x'), 'curl -xu a:b x') // x isn't a cluster letter
  assert.equal(t('wget --user=bob x'), `wget --user=${M} x`)
  assert.equal(t('wget --user bob --proxy-user  al x'), `wget --user ${M} --proxy-user  ${M} x`)
  assert.equal(t('curl --oauth2-bearer abc x'), `curl --oauth2-bearer ${M} x`)
  // quotes in the value
  assert.equal(t('curl -u "ad min:p w" x'), `curl -u ${M} x`)
  assert.equal(t("curl -u 'ad min:p w' x"), `curl -u ${M} x`)
  assert.equal(t('curl -u "a\\"b" x'), `curl -u ${M} x`)
  assert.equal(t('curl -u ab"cd"ef x'), `curl -u ${M} x`)
  // a value that can't start there
  assert.equal(t('curl -u "unclosed x'), 'curl -u "unclosed x')
  assert.equal(t('curl -u          a x'), 'curl -u          a x') // 10 spaces: more than 8
  assert.equal(t('curl -u ;x'), 'curl -u ;x')
  // escapes and line continuations
  assert.equal(t('curl \\\n-u a:b x'), `curl \\\n-u ${M} x`)
  assert.equal(t('curl -u a\\ b x'), `curl -u ${M} x`)
  assert.equal(t('curl -u a\\\nb'), `curl -u ${M}\\\nb`) // \ + line break ends the value
  // ; & | and a line break end the command
  assert.equal(t('curl x; foo -u a:b'), 'curl x; foo -u a:b')
  assert.equal(t('curl x && y -u a:b'), 'curl x && y -u a:b')
  assert.equal(t('curl x | y -u a:b'), 'curl x | y -u a:b')
  assert.equal(t('curl x\ny -u a:b'), 'curl x\ny -u a:b')
  // but not inside quotes of the command
  assert.equal(t('curl "a;b" -u a:b'), `curl "a;b" -u ${M}`)
  assert.equal(t("curl 'a|b' -u a:b"), `curl 'a|b' -u ${M}`)
  assert.equal(t('curl a\\;b -u a:b'), `curl a\\;b -u ${M}`)
  // an unclosed quote is a plain character
  assert.equal(t('curl " -u a:b'), `curl " -u ${M}`)
  // word boundaries
  assert.equal(t('mycurl -u a:b'), 'mycurl -u a:b')
  assert.equal(t('curly -u a:b'), 'curly -u a:b')
  assert.equal(t('echo -u a:b'), 'echo -u a:b')
  // several commands
  assert.equal(t('curl -u a:b; wget --user=c d'), `curl -u ${M}; wget --user=${M} d`)
  // the command is at most 600 units long
  const far = 'curl ' + 'x '.repeat(300) + '-u a:b'
  assert.equal(t(far), far)
})

test('step 4: a key name and a value', () => {
  assert.equal(t('{"api_key": "abc123def456"}'), `{"api_key": ${M}}`)
  assert.equal(t('API-KEY=abcd1234'), `API-KEY=${M}`)
  assert.equal(t('apikey: abcd1234'), `apikey: ${M}`)
  assert.equal(t('my_secret = abcd1234'), `my_secret = ${M}`)
  assert.equal(t('DB_PASSWORD=hunter22'), `DB_PASSWORD=${M}`)
  assert.equal(t('passwd: hunter22'), `passwd: ${M}`)
  assert.equal(t('Authorization: xyz12345'), `Authorization: ${M}`)
  assert.equal(t('X_AUTH=abc12345'), `X_AUTH=${M}`)
  assert.equal(t('my-auth-header: abc12345'), `my-auth-header: ${M}`)
  assert.equal(t('auth_code=abc12345'), `auth_code=${M}`)
  assert.equal(t('AUTH=abc12345'), 'AUTH=abc12345')
  assert.equal(t('author=abc12345'), 'author=abc12345')
  assert.equal(t('tokenizer: abc12345'), `tokenizer: ${M}`)
  assert.equal(t("token'  :  'abc12345'"), `token'  :  ${M}`)
  // curly quotes
  assert.equal(t('password: “abc12345”'), `password: “${M}”`)
  assert.equal(t('password=‘abc12345’'), `password=‘${M}’`)
  // trailing punctuation stays visible
  assert.equal(t('token=abc12345).'), `token=${M}).`)
  assert.equal(t('token="abc12345."'), `token=${M}.`)
  // no closing quote: no match there
  assert.equal(t('token="abc12345'), 'token="abc12345')
  // flags
  assert.equal(t('cli --token abc12345'), `cli --token ${M}`)
  assert.equal(t('cli --api-key=abc12345'), `cli --api-key=${M}`)
  assert.equal(t('cli --http-password  abc12345'), `cli --http-password  ${M}`)
  assert.equal(t('cli --proxy-password abc12345'), `cli --proxy-password ${M}`)
  assert.equal(t('cli --secret abc12345'), `cli --secret ${M}`)
  assert.equal(t('x--token abc12345'), 'x--token abc12345')
  assert.equal(t('the --password flag is ignored'), 'the --password flag is ignored')
  // credential rule "otherwise"
  assert.equal(t('password: hunter2'), 'password: hunter2') // 7 characters
  assert.equal(t('password: correcthorse'), 'password: correcthorse') // no digit, not mixed
  assert.equal(t('password: correctHorseBattery'), `password: ${M}`) // 16+, mixed
  assert.equal(t('password: correctHorse!Battery'), 'password: correctHorse!Battery') // ! isn't a token character
  assert.equal(t('password: hunter!22'), `password: ${M}`) // 8+ with a digit
  // a scheme after a name
  for (const s of ['Bearer', 'Basic', 'Token', 'Bot', 'Digest', 'OAuth', 'ApiKey']) {
    assert.equal(t(`Authorization: ${s} abcdefgh`), `Authorization: ${s} ${M}`)
  }
  assert.equal(t('Authorization: Bearer abcdefg'), 'Authorization: Bearer abcdefg')
  assert.equal(t('Authorization: Bearer abc!defgh1'), `Authorization: Bearer ${M}`) // falls to the next rule
  assert.equal(t('Authorization: Weird abcdefgh'), 'Authorization: Weird abcdefgh')
  // a bare Bearer
  assert.equal(t('Bearer abcdefghijklmnop1'), `Bearer ${M}`)
  assert.equal(t('bearer abcdefghIjklmnop'), `bearer ${M}`)
  assert.equal(t('Bearer abcdefghijklmnop'), 'Bearer abcdefghijklmnop')
  assert.equal(t('Bearer abc123'), 'Bearer abc123')
  assert.equal(t('Bearer of bad news'), 'Bearer of bad news')
  // a count of tokens
  assert.equal(t('max_tokens: 4096'), 'max_tokens: 4096')
  assert.equal(t('total_tokens = 12,345,678.5'), 'total_tokens = 12,345,678.5')
  assert.equal(t('"output_tokens": "12_345_678"'), '"output_tokens": "12_345_678"')
  assert.equal(t('max_tokens: 4096abcd'), `max_tokens: ${M}`)
  assert.equal(t('my_token: 12345678'), `my_token: ${M}`)
  // prose stays
  for (const s of ['the auth flow', 'password reset page', 'Bearer of bad news', 'token: ok']) assert.equal(t(s), s)
})

test('step 4 in command mode', () => {
  assert.equal(c('password: hunter2'), `password: ${M}`)
  assert.equal(c('export API_KEY=hello'), `export API_KEY=${M}`)
  assert.equal(c('export API_KEY=$API_KEY'), 'export API_KEY=$API_KEY')
  assert.equal(c('TOKEN="${X}"'), 'TOKEN="${X}"')
  assert.equal(c('Bearer abc'), 'Bearer abc')
  assert.equal(c('token=...'), 'token=...') // empty core
  assert.equal(c('max_tokens=4096'), 'max_tokens=4096')
  assert.equal(c('the --password flag'), `the --password ${M}`)
  assert.equal(t('export API_KEY=hello'), 'export API_KEY=hello')
})

test('step 5: long random-looking runs', () => {
  assert.equal(t('sha ' + 'deadbeef'.repeat(5)), `sha ${M}`)
  assert.equal(t('a'.repeat(40)), M) // all hex digits
  assert.equal(t('blob aB3dE5gH7jK9mN1pQ3sT5vX7zA9cE1gI3+/=='), `blob ${M}`)
  const ident = 'some_identifier_with_a_long_name_here_2'
  assert.equal(t(ident), ident) // a digit, but few switches
  assert.equal(t('x'.repeat(40)), 'x'.repeat(40)) // no digit, not hex
  assert.equal(t('aB3dE5gH7jK9mN1pQ3sT5vX7zA9cE1g'), 'aB3dE5gH7jK9mN1pQ3sT5vX7zA9cE1g') // 31 characters
  assert.equal(maskSteps.longRuns('ab1-'.repeat(8)), M) // separators don't reset the kind
})

function toMillis(f: () => void): number {
  const t0 = performance.now()
  f()
  return performance.now() - t0
}

test('each step is linear on crafted long lines', () => {
  const units = ['TOKEN-', 'Bearer ', '-u ', 'curl -u ', 'curl "', "curl '", 'a-', '://a:', 'token="', '--token ', 'curl \\\n-u ', ' -u "\\', 'api_key: ', 'aB1']
  for (const u of units) {
    const make = (n: number) => u.repeat(Math.ceil(n / u.length))
    const small = make(100_000)
    const big = make(400_000)
    toMillis(() => maskForCommand(small)) // warm up
    let a = Infinity
    let b = Infinity
    for (let i = 0; i < 3; i++) {
      a = Math.min(a, toMillis(() => { maskForTitle(small); maskForCommand(small) }))
      b = Math.min(b, toMillis(() => { maskForTitle(big); maskForCommand(big) }))
    }
    assert.ok(a < 1000, `${JSON.stringify(u)}: ${a}ms`)
    assert.ok(b < Math.max(12 * a, 60), `${JSON.stringify(u)}: ${a}ms then ${b}ms`)
  }
})
