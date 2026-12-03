// Tests of the sign-in stand-in, fixtures/fake-claude.sh.
import { test, describe, beforeEach, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {
  SIGN_IN,
  makeTemp,
  removeTemp,
  runSignIn,
  startSignIn,
  startInTerminal,
  waitUntil,
  isAlive,
  type Running,
} from './helpers.ts';

const PROMPT = 'Paste code here if prompted > ';
const OPENING = 'Opening browser to sign in…';
const VISIT = "If the browser didn't open, visit: ";
const INVALID_OLD = 'Invalid code. Please make sure the full code was copied.';
const FAILED_OLD = 'Login failed: Authentication failed: Invalid authorization code';
const ON_HOLD =
  "Your account is on hold and can't sign in to Claude Code. View details or appeal: https://claude.ai/settings/account";
const WEB_ADDRESS =
  "That's a web address, not the code. If it's a sign-in link, open it in your browser. If the last page shows a code, paste it here.";
const NOT_FULL = "That doesn't look like the full code. Copy all of it, including the # in the middle.";
const FAILED_NEW =
  "Couldn't log in: That code wasn't accepted. It may be incomplete, expired, already used, or from an earlier sign-in attempt. Sign in again to get a new code.";
const SIGNING_IN = 'Signing in…';
const SUCCESS = 'Login successful.';

let dir = '';
let started: Running[] = [];

beforeEach(() => {
  dir = makeTemp();
  started = [];
});

afterEach(async () => {
  for (const run of started) await run.stop();
  removeTemp(dir);
});

function env(extra: Record<string, string | undefined> = {}): Record<string, string | undefined> {
  return { FAKE_CLAUDE_STATE: dir, ...extra };
}

function track(run: Running): Running {
  started.push(run);
  return run;
}

/** The address printed by a sign-in, parsed. */
function addressOf(output: string): URL {
  const line = output.split('\n').find((l) => l.startsWith(VISIT));
  assert.ok(line, `no address line in ${JSON.stringify(output)}`);
  return new URL(line.slice(VISIT.length).trim());
}

/** Starts a sign-in on pipes and waits for its prompt; returns it and its state. */
async function startSignin(
  extraEnv: Record<string, string | undefined> = {},
  args: string[] = [],
): Promise<{ run: Running; state: string }> {
  const run = track(startSignIn(['auth', 'login', ...args], env(extraEnv)));
  await run.waitForOutput(PROMPT);
  const state = addressOf(run.stdout).searchParams.get('state');
  assert.ok(state);
  return { run, state };
}

describe('fake-claude.sh: plain commands', () => {
  test('the script is POSIX sh and executable as a copy', async () => {
    const copy = path.join(dir, 'claude-copy');
    fs.copyFileSync(SIGN_IN, copy);
    fs.chmodSync(copy, 0o755);
    const { spawnSync } = await import('node:child_process');
    const result = spawnSync(copy, ['--version'], { env: { PATH: process.env.PATH, FAKE_CLAUDE_STATE: dir } });
    assert.equal(result.status, 0);
    assert.equal(result.stdout.toString(), '9.9.9 (Claude Code)\n');
    assert.equal(fs.readFileSync(SIGN_IN, 'utf8').split('\n')[0], '#!/bin/sh');
  });

  test('--version', async () => {
    const r = await runSignIn(['--version'], env());
    assert.equal(r.code, 0);
    assert.equal(r.stdout, '9.9.9 (Claude Code)\n');
    assert.equal(r.stderr, '');
  });

  test('--help lists the auth command', async () => {
    const r = await runSignIn(['--help'], env());
    assert.equal(r.code, 0);
    assert.ok(r.stdout.startsWith('Usage: claude [options] [command] [prompt]\n'));
    const commands = r.stdout.split('Commands:\n')[1];
    assert.ok(commands, 'a Commands: section');
    assert.match(commands, /^\s+auth\s+Manage authentication$/m);
    assert.equal(r.stderr, '');
  });

  test('auth status, not signed in', async () => {
    const r = await runSignIn(['auth', 'status', '--json'], env());
    assert.equal(r.code, 1);
    assert.equal(r.stdout.split('\n').length, 2, 'one line');
    assert.deepEqual(JSON.parse(r.stdout), {
      loggedIn: false,
      authMethod: 'none',
      apiProvider: 'firstParty',
      loginExpiresAt: null,
    });
    assert.equal(r.stderr, '');
  });

  test('auth status, signed in, default expiry', async () => {
    fs.writeFileSync(path.join(dir, 'signed-in'), '');
    const r = await runSignIn(['auth', 'status'], env());
    assert.equal(r.code, 0);
    assert.equal(r.stdout.split('\n').length, 2, 'one line');
    const status = JSON.parse(r.stdout);
    assert.deepEqual(Object.keys(status).sort(), [
      'apiProvider',
      'authMethod',
      'email',
      'loggedIn',
      'loginExpiresAt',
      'orgId',
      'orgName',
      'subscriptionType',
    ]);
    assert.equal(status.loggedIn, true);
    assert.equal(status.authMethod, 'claude.ai');
    assert.equal(status.apiProvider, 'firstParty');
    assert.equal(status.subscriptionType, 'max');
    assert.match(status.email, /^[^@\s]+@example\.com$/);
    assert.equal(typeof status.orgId, 'string');
    assert.ok(status.orgId.length > 0);
    assert.equal(typeof status.orgName, 'string');
    assert.ok(status.orgName.length > 0);
    assert.match(status.loginExpiresAt, /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/);
    assert.equal(new Date(status.loginExpiresAt).toISOString(), status.loginExpiresAt);
    assert.ok(Date.parse(status.loginExpiresAt) >= Date.parse('2027-12-01T00:00:00.000Z'), 'a year after 2026-12-01');
  });

  test('auth status, signed in, FAKE_CLAUDE_LOGIN_EXPIRES as a date and as null', async () => {
    fs.writeFileSync(path.join(dir, 'signed-in'), '');
    const dated = await runSignIn(['auth', 'status', '--json'], env({ FAKE_CLAUDE_LOGIN_EXPIRES: '2027-03-01T12:00:00.000Z' }));
    assert.equal(dated.code, 0);
    assert.equal(JSON.parse(dated.stdout).loginExpiresAt, '2027-03-01T12:00:00.000Z');
    const none = await runSignIn(['auth', 'status', '--json'], env({ FAKE_CLAUDE_LOGIN_EXPIRES: 'null' }));
    assert.equal(none.code, 0);
    const status = JSON.parse(none.stdout);
    assert.equal(status.loginExpiresAt, null);
    assert.equal(status.loggedIn, true);
    assert.match(none.stdout, /"loginExpiresAt":null/);
  });

  test('deleting signed-in signs out', async () => {
    const marker = path.join(dir, 'signed-in');
    fs.writeFileSync(marker, '');
    assert.equal((await runSignIn(['auth', 'status'], env())).code, 0);
    fs.rmSync(marker);
    assert.equal((await runSignIn(['auth', 'status'], env())).code, 1);
  });
});

describe('fake-claude.sh: auth login, the address', () => {
  test('the two lines, every query parameter, the state, counting', async () => {
    const r = await runSignIn(['auth', 'login'], env());
    assert.equal(r.code, 1, 'input ended');
    const lines = r.stdout.split('\n');
    assert.equal(lines[0], OPENING);
    assert.ok(lines[1].startsWith(VISIT));
    assert.equal(lines[2], PROMPT);
    assert.equal(lines.length, 3);
    const raw = lines[1].slice(VISIT.length);
    assert.match(
      raw,
      /^https:\/\/claude\.ai\/oauth\/authorize\?code=true&client_id=[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}&response_type=code&redirect_uri=https%3A%2F%2Fplatform\.claude\.com%2Foauth%2Fcode%2Fcallback&scope=user%3Ainference\+user%3Aprofile\+user%3Asessions%3Aclaude_code&code_challenge=[A-Za-z0-9]+&code_challenge_method=S256&state=[A-Za-z0-9]+$/,
    );
    const url = new URL(raw);
    assert.equal(url.host, 'claude.ai');
    assert.equal(url.pathname, '/oauth/authorize');
    assert.deepEqual([...url.searchParams.keys()], [
      'code',
      'client_id',
      'response_type',
      'redirect_uri',
      'scope',
      'code_challenge',
      'code_challenge_method',
      'state',
    ]);
    assert.equal(url.searchParams.get('code'), 'true');
    assert.equal(url.searchParams.get('response_type'), 'code');
    assert.equal(url.searchParams.get('redirect_uri'), 'https://platform.claude.com/oauth/code/callback');
    assert.equal(url.searchParams.get('scope'), 'user:inference user:profile user:sessions:claude_code');
    assert.equal(url.searchParams.get('code_challenge_method'), 'S256');
    const state = url.searchParams.get('state') ?? '';
    assert.match(state, /^FakeState[A-Za-z0-9]+$/);
    assert.ok(state.length >= 40);
    assert.ok(state.includes('1'), 'contains the count');
    assert.equal(fs.readFileSync(path.join(dir, 'logins'), 'utf8'), '1\n');
    assert.equal(fs.readFileSync(path.join(dir, 'login-args'), 'utf8'), '\n');
  });

  test('--console uses platform.claude.com; each run is new; logins and login-args', async () => {
    const first = await runSignIn(['auth', 'login'], env());
    const second = await runSignIn(['auth', 'login', '--console'], env());
    const third = await runSignIn(['auth', 'login', '--claudeai', '--email', 'a@example.com'], env());
    const urls = [first, second, third].map((r) => addressOf(r.stdout));
    assert.equal(urls[0].host, 'claude.ai');
    assert.equal(urls[1].host, 'platform.claude.com');
    assert.equal(urls[1].searchParams.get('redirect_uri'), 'https://platform.claude.com/oauth/code/callback');
    assert.equal(urls[2].host, 'claude.ai');
    const states = urls.map((u) => u.searchParams.get('state') ?? '');
    const challenges = urls.map((u) => u.searchParams.get('code_challenge') ?? '');
    assert.equal(new Set(states).size, 3, 'a new state each run');
    assert.equal(new Set(challenges).size, 3, 'a new challenge each run');
    states.forEach((state, i) => {
      assert.match(state, /^FakeState[A-Za-z0-9]{31,}$/);
      assert.ok(state.includes(String(i + 1)));
    });
    for (const c of challenges) assert.match(c, /^[A-Za-z0-9]+$/);
    assert.equal(fs.readFileSync(path.join(dir, 'logins'), 'utf8'), '3\n');
    assert.equal(
      fs.readFileSync(path.join(dir, 'login-args'), 'utf8'),
      '\n--console\n--claudeai --email a@example.com\n',
    );
  });

  test('logins keeps counting from an existing count', async () => {
    fs.writeFileSync(path.join(dir, 'logins'), '41\n');
    const r = await runSignIn(['auth', 'login'], env());
    assert.equal(fs.readFileSync(path.join(dir, 'logins'), 'utf8'), '42\n');
    assert.ok((addressOf(r.stdout).searchParams.get('state') ?? '').includes('42'));
  });
});

describe('fake-claude.sh: auth login, the address depends only on the run number', () => {
  /** A fresh state folder inside this test's own temporary folder. */
  function stateFolder(name: string): string {
    const folder = path.join(dir, name);
    fs.mkdirSync(folder);
    return folder;
  }

  async function addressLine(folder: string, args: string[] = []): Promise<string> {
    const r = await runSignIn(['auth', 'login', ...args], env({ FAKE_CLAUDE_STATE: folder }));
    const line = r.stdout.split('\n').find((l) => l.startsWith(VISIT));
    assert.ok(line);
    return line;
  }

  test('two state folders, one run each: identical addresses', async () => {
    const a = await addressLine(stateFolder('a'));
    const b = await addressLine(stateFolder('b'));
    assert.equal(a, b);
    const ca = await addressLine(stateFolder('ca'), ['--console']);
    const cb = await addressLine(stateFolder('cb'), ['--console']);
    assert.equal(ca, cb);
    assert.notEqual(a, ca, 'only the host differs with --console');
    assert.equal(a.replace('https://claude.ai/', 'https://platform.claude.com/'), ca);
  });

  test('runs 1 and 2 differ; another folder\'s run 2 repeats run 2', async () => {
    const one = stateFolder('one');
    const first = new URL((await addressLine(one)).slice(VISIT.length));
    const second = new URL((await addressLine(one)).slice(VISIT.length));
    const other = stateFolder('other');
    await addressLine(other);
    const again = new URL((await addressLine(other)).slice(VISIT.length));
    const st = (u: URL) => u.searchParams.get('state') ?? '';
    const ch = (u: URL) => u.searchParams.get('code_challenge') ?? '';
    assert.notEqual(st(first), st(second));
    assert.notEqual(ch(first), ch(second));
    assert.equal(st(again), st(second));
    assert.equal(ch(again), ch(second));
    for (const u of [first, second]) {
      assert.match(st(u), /^FakeState[A-Za-z0-9]+$/);
      assert.ok(st(u).length >= 40);
      assert.match(ch(u), /^[A-Za-z0-9]+$/);
    }
    assert.ok(st(first).includes('1'));
    assert.ok(st(second).includes('2'));
  });

  test('run 1 gives the recorded state and challenge (the same on every machine)', async () => {
    const u = new URL((await addressLine(stateFolder('pinned'))).slice(VISIT.length));
    assert.equal(u.searchParams.get('state'), 'FakeState1x45531b801bc3e5b9287d5dfe2078995f');
    assert.equal(u.searchParams.get('code_challenge'), '038ccd1359214b5027ffa14932721a4e64ed276f69d');
  });

  test('the same run number from a preset count gives the same address', async () => {
    const x = stateFolder('x');
    const y = stateFolder('y');
    fs.writeFileSync(path.join(x, 'logins'), '41\n');
    fs.writeFileSync(path.join(y, 'logins'), '41\n');
    assert.equal(await addressLine(x), await addressLine(y));
  });
});

describe('fake-claude.sh: auth login, the older style on pipes', () => {
  test('an incomplete line gets the invalid-code line and it keeps reading; the right code signs in', async () => {
    const { run, state } = await startSignin();
    run.write('not-a-code\n');
    await run.waitForOutput(INVALID_OLD);
    assert.ok(run.running, 'still reading');
    run.write('\n');
    await waitUntil('a second invalid line', () => run.stderr.split(INVALID_OLD).length === 3);
    run.write(`AbCdEf123#${state}\n`);
    assert.equal(await run.waitForExit(5000), 0);
    assert.equal(run.stdout, run.stdout.split(PROMPT)[0] + PROMPT + SUCCESS + '\n');
    assert.equal(run.stdout.split(PROMPT).length, 2, 'the prompt once');
    assert.equal(run.stderr, `${INVALID_OLD}\n${INVALID_OLD}\n`);
    assert.ok(fs.existsSync(path.join(dir, 'signed-in')));
  });

  test('it waits about a second before answering a code', async () => {
    const { run, state } = await startSignin();
    const t0 = Date.now();
    run.write(`code#${state}\n`);
    await run.waitForExit(5000);
    const took = Date.now() - t0;
    assert.ok(took >= 800 && took < 3000, `took ${took} ms`);
    assert.equal(run.exitCode, 0);
  });

  test("another sign-in's code is refused", async () => {
    const first = await runSignIn(['auth', 'login'], env());
    const oldState = addressOf(first.stdout).searchParams.get('state');
    const { run } = await startSignin();
    run.write(`code#${oldState}\n`);
    assert.equal(await run.waitForExit(5000), 1);
    assert.equal(run.stderr, `${FAILED_OLD}\n`);
    assert.ok(!run.stdout.includes(SUCCESS));
    assert.ok(!fs.existsSync(path.join(dir, 'signed-in')));
  });

  test('a Wrong code is refused even with this state', async () => {
    const { run, state } = await startSignin();
    run.write(`Wrong-code#${state}\n`);
    assert.equal(await run.waitForExit(5000), 1);
    assert.equal(run.stderr, `${FAILED_OLD}\n`);
    assert.ok(!fs.existsSync(path.join(dir, 'signed-in')));
  });

  test('a Held code gets the on-hold line', async () => {
    const { run, state } = await startSignin();
    run.write(`Held-code#${state}\n`);
    assert.equal(await run.waitForExit(5000), 1);
    assert.equal(run.stderr, `${ON_HOLD}\n`);
    assert.equal(run.stdout.endsWith(PROMPT), true, 'nothing on stdout after the prompt');
    assert.ok(!fs.existsSync(path.join(dir, 'signed-in')));
  });

  test('input ending exits 1', async () => {
    const r = await runSignIn(['auth', 'login'], env(), 'just text\n');
    assert.equal(r.code, 1);
    assert.equal(r.stderr, `${INVALID_OLD}\n`);
    assert.ok(!fs.existsSync(path.join(dir, 'signed-in')));
  });

  test('stdout and stderr carry exactly their lines', async () => {
    const { run, state } = await startSignin();
    run.write(`x\ncode#${state}\n`);
    await run.waitForExit(5000);
    const url = addressOf(run.stdout).href;
    assert.equal(run.stdout, `${OPENING}\n${VISIT}${url}\n${PROMPT}${SUCCESS}\n`);
    assert.equal(run.stderr, `${INVALID_OLD}\n`);
  });
});

describe('fake-claude.sh: auth login, the older style in a terminal', () => {
  test('nothing typed is echoed', async () => {
    const run = track(startInTerminal(['/bin/sh', SIGN_IN, 'auth', 'login'], env()));
    await run.waitForOutput(PROMPT);
    const state = addressOf(run.stdout.replace(/\r/g, '')).searchParams.get('state');
    const mark = run.all.length;
    run.write('SECRETTYPING\r');
    await run.waitForOutput(INVALID_OLD, 5000, mark);
    run.write(`EchoCheck#${state}\r`);
    await run.waitForOutput(SUCCESS, 5000, mark);
    assert.equal(await run.waitForExit(5000), 0);
    const after = run.all.slice(mark);
    assert.ok(!after.includes('SECRETTYPING'), `echoed: ${JSON.stringify(after)}`);
    assert.ok(!after.includes('EchoCheck'), `echoed: ${JSON.stringify(after)}`);
    assert.ok(fs.existsSync(path.join(dir, 'signed-in')));
  });

  test('2.1.326 style in a terminal echoes what is typed', async () => {
    const run = track(startInTerminal(['/bin/sh', SIGN_IN, 'auth', 'login'], env({ FAKE_CLAUDE_STYLE: '2.1.326' })));
    await run.waitForOutput(PROMPT);
    const mark = run.all.length;
    run.write('VISIBLETYPING\r');
    await run.waitForOutput(NOT_FULL, 5000, mark);
    assert.ok(run.all.slice(mark).includes('VISIBLETYPING'));
    await run.stop();
  });
});

describe('fake-claude.sh: auth login, the 2.1.326 style', () => {
  const style = { FAKE_CLAUDE_STYLE: '2.1.326' };

  test('web addresses, an empty line and an incomplete line each get their answer and the prompt again', async () => {
    const { run, state } = await startSignin(style);
    const prompts = () => run.stdout.split(PROMPT).length - 1;
    assert.equal(prompts(), 1);
    run.write('https://claude.ai/oauth/authorize?code=true\n');
    await waitUntil('prompt 2', () => prompts() === 2);
    assert.equal(run.stderr, `${WEB_ADDRESS}\n`);
    run.write(`http://example.com/callback?code=abc#${state}\n`);
    await waitUntil('prompt 3', () => prompts() === 3);
    assert.equal(run.stderr, `${WEB_ADDRESS}\n${WEB_ADDRESS}\n`);
    run.write('\n');
    await waitUntil('prompt 4', () => prompts() === 4);
    assert.equal(run.stderr, `${WEB_ADDRESS}\n${WEB_ADDRESS}\n`, 'nothing said about an empty line');
    run.write('abcdef\n');
    await waitUntil('prompt 5', () => prompts() === 5);
    assert.equal(run.stderr, `${WEB_ADDRESS}\n${WEB_ADDRESS}\n${NOT_FULL}\n`);
    assert.ok(run.running);
    assert.ok(!fs.existsSync(path.join(dir, 'signed-in')));
    run.write(`Good#${state}\n`);
    assert.equal(await run.waitForExit(5000), 0);
    assert.ok(run.stdout.endsWith(`${PROMPT}${SIGNING_IN}\n${SUCCESS}\n`));
    assert.ok(fs.existsSync(path.join(dir, 'signed-in')));
  });

  test('Signing in… comes at once, the answer about a second later', async () => {
    const { run, state } = await startSignin(style);
    const t0 = Date.now();
    run.write(`Good#${state}\n`);
    await run.waitForOutput(SIGNING_IN);
    const early = Date.now() - t0;
    assert.ok(!run.stdout.includes(SUCCESS));
    await run.waitForExit(5000);
    const late = Date.now() - t0;
    assert.ok(early < 700, `Signing in after ${early} ms`);
    assert.ok(late >= 800, `answer after ${late} ms`);
    assert.equal(run.exitCode, 0);
  });

  test('a refused code', async () => {
    const { run } = await startSignin(style);
    run.write('Good#FakeState999notthisone0000000000000000000\n');
    assert.equal(await run.waitForExit(5000), 1);
    assert.ok(run.stdout.endsWith(`${PROMPT}${SIGNING_IN}\n`));
    assert.equal(run.stderr, `${FAILED_NEW}\n`);
    assert.ok(!fs.existsSync(path.join(dir, 'signed-in')));
  });

  test('a Wrong code with this state is refused', async () => {
    const { run, state } = await startSignin(style);
    run.write(`Wrong#${state}\n`);
    assert.equal(await run.waitForExit(5000), 1);
    assert.ok(run.stdout.endsWith(`${SIGNING_IN}\n`));
    assert.equal(run.stderr, `${FAILED_NEW}\n`);
  });

  test('a Held code gets the on-hold line', async () => {
    const { run, state } = await startSignin(style);
    run.write(`Held#${state}\n`);
    assert.equal(await run.waitForExit(5000), 1);
    assert.ok(run.stdout.endsWith(`${SIGNING_IN}\n`));
    assert.equal(run.stderr, `${ON_HOLD}\n`);
    assert.ok(!fs.existsSync(path.join(dir, 'signed-in')));
  });

  test('input ending exits 1', async () => {
    const r = await runSignIn(['auth', 'login'], env(style), '\n');
    assert.equal(r.code, 1);
    assert.equal(r.stdout.split(PROMPT).length - 1, 2);
    assert.equal(r.stderr, '');
  });

  test('any other style value is the older style', async () => {
    const r = await runSignIn(['auth', 'login'], env({ FAKE_CLAUDE_STYLE: '2.1.325' }), 'https://x\n');
    assert.equal(r.code, 1);
    assert.equal(r.stderr, `${INVALID_OLD}\n`);
  });
});

describe('fake-claude.sh: the interactive case', () => {
  test('logs how it was started, never the key, and waits until ended', async () => {
    const secret = 'sk-test-SECRET-value-123';
    const run = track(
      startSignIn(['--model', 'opus', 'hello'], env({ ANTHROPIC_BASE_URL: 'http://127.0.0.1:9999/api', ANTHROPIC_AUTH_TOKEN: secret })),
    );
    await run.waitForOutput('\n');
    const log = fs.readFileSync(path.join(dir, 'runs.log'), 'utf8');
    const lines = log.split('\n');
    assert.equal(lines.length, 2, 'one line');
    assert.ok(lines[0].includes(`pid=${run.child.pid}`), lines[0]);
    assert.ok(lines[0].includes('--model opus hello'), lines[0]);
    assert.ok(lines[0].includes('ANTHROPIC_BASE_URL=http://127.0.0.1:9999/api'), lines[0]);
    assert.ok(lines[0].includes('ANTHROPIC_AUTH_TOKEN=set'), lines[0]);
    assert.ok(!log.includes(secret));
    assert.ok(!run.stdout.includes(secret));
    assert.equal(run.stdout.split('\n').length, 2, 'one line on stdout');
    assert.match(run.stdout, /stand-in/);
    assert.match(run.stdout, /waiting/);
    await new Promise((r) => setTimeout(r, 300));
    assert.ok(run.running, 'keeps running');
    const pid = run.child.pid ?? 0;
    await run.stop();
    assert.equal(run.signal, 'SIGTERM');
    assert.ok(!isAlive(pid));
  });

  test('without base URL or key; even a key that turns up in the arguments is not logged', async () => {
    const plain = track(startSignIn([], env()));
    await plain.waitForOutput('\n');
    await plain.stop();
    const secret = 'tok-XYZ-987';
    const leaky = track(startSignIn(['--print', secret], env({ ANTHROPIC_AUTH_TOKEN: secret })));
    await leaky.waitForOutput('\n');
    await leaky.stop();
    const lines = fs.readFileSync(path.join(dir, 'runs.log'), 'utf8').split('\n');
    assert.equal(lines.length, 3);
    assert.ok(lines[0].includes('ANTHROPIC_BASE_URL=none'), lines[0]);
    assert.ok(lines[0].includes('ANTHROPIC_AUTH_TOKEN=unset'), lines[0]);
    assert.ok(!lines[1].includes(secret), lines[1]);
    assert.ok(lines[1].includes('ANTHROPIC_AUTH_TOKEN=set'), lines[1]);
  });

  test('auth with another subcommand is an interactive run too', async () => {
    const run = track(startSignIn(['auth', 'logout'], env()));
    await run.waitForOutput('\n');
    await run.stop();
    assert.match(fs.readFileSync(path.join(dir, 'runs.log'), 'utf8'), /args=\[auth logout\]/);
    assert.ok(!fs.existsSync(path.join(dir, 'logins')));
  });
});

test('a signal during a sign-in ends it at once and leaves nothing behind', async () => {
  const run = track(startSignIn(['auth', 'login'], { FAKE_CLAUDE_STATE: dir }));
  await run.waitForOutput(PROMPT);
  const state = addressOf(run.stdout).searchParams.get('state');
  run.write(`c#${state}\n`);
  await new Promise((r) => setTimeout(r, 200));
  const t0 = Date.now();
  run.child.kill('SIGTERM');
  await run.waitForExit(2000);
  assert.ok(Date.now() - t0 < 900, 'ended before the answer');
  assert.ok(!fs.existsSync(path.join(dir, 'signed-in')));
  assert.equal(run.exitCode, 143);
});
