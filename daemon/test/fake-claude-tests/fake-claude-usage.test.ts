// Tests of the usage-screen stand-in, fixtures/fake-claude-usage.mjs, run in
// a pseudo-terminal of the tests' own (node-pty).
import { test, beforeEach, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { randomUUID } from 'node:crypto';
import {
  USAGE,
  makeTemp,
  removeTemp,
  startInTerminal,
  waitUntil,
  isAlive,
  loadJson,
  sleep,
  type Running,
} from './helpers.ts';

const CLEAR = '\x1b[2J\x1b[H';
const RULE = '─'.repeat(100);
const TRUST_LINES = (cwd: string) => [
  'Do you trust the files in this folder?',
  '',
  cwd,
  '',
  '❯ Yes, I trust this folder',
  '  No, exit',
  '',
  'Enter to confirm · Esc to cancel',
];
const SCREEN_TEXT = 'Current session\r\n  ███▌ 7% used\nResets 5pm (UTC)\n\nCurrent week (all models)\n  12% used\n\n';
const SCREEN_LINES = ['Current session', '  ███▌ 7% used', 'Resets 5pm (UTC)', '', 'Current week (all models)', '  12% used', ''];

let dir = '';
let run: Running | null = null;
let standInPid = 0;

interface Paths {
  state: string;
  config: string;
  screen: string;
  cwd: string;
}
let paths: Paths;

interface RunJson {
  args: string[];
  cwd: string;
  pid: number;
  env: Record<string, string | null>;
  keys: string;
}

interface Registry {
  pid: number;
  sessionId: string;
  cwd: string;
  startedAt: number;
  kind: string;
  status: string;
}

beforeEach(() => {
  dir = makeTemp();
  paths = {
    state: path.join(dir, 'state'),
    config: path.join(dir, 'config'),
    screen: path.join(dir, 'usage-screen.txt'),
    cwd: path.join(dir, 'probe-folder'),
  };
  fs.mkdirSync(paths.state);
  fs.mkdirSync(paths.config);
  fs.mkdirSync(paths.cwd);
  paths.cwd = fs.realpathSync(paths.cwd);
  fs.writeFileSync(paths.screen, SCREEN_TEXT);
  run = null;
  standInPid = 0;
});

afterEach(async () => {
  // Stop the stand-in we started: it runs directly in our terminal, so the
  // terminal's process is the stand-in (its pid is also in its run.json).
  if (run) await run.stop();
  if (standInPid && isAlive(standInPid)) process.kill(standInPid, 'SIGTERM');
  if (standInPid) await waitUntil('the stand-in to end', () => !isAlive(standInPid), 3000);
  removeTemp(dir);
});

function runJson(): RunJson {
  return loadJson(path.join(paths.state, 'run.json')) as RunJson;
}

function registryFile(pid: number): string {
  return path.join(paths.config, 'sessions', `${pid}.json`);
}

function registry(pid: number): Registry {
  return loadJson(registryFile(pid)) as Registry;
}

/** The screen as last drawn: what follows the last clear-and-home. */
function currentScreen(output: string): string[] {
  const at = output.lastIndexOf(CLEAR);
  if (at < 0) return [];
  // The terminal turns each \n into \r\n (ONLCR), so a line end is any \r run then \n.
  return output.slice(at + CLEAR.length).split(/\r*\n/);
}

async function waitForScreen(what: string, check: (lines: string[]) => boolean, timeoutMs = 5000): Promise<string[]> {
  const r = run;
  assert.ok(r);
  return waitUntil(
    `${what} (screen ${JSON.stringify(currentScreen(r.all))})`,
    () => {
      const lines = currentScreen(r.all);
      return check(lines) ? lines : undefined;
    },
    timeoutMs,
  );
}

function boxRows(typed: string): string[] {
  const lines = currentScreen(run?.all ?? '');
  return lines.slice(4).length === 4 && lines[5] === `❯ ${typed}` ? lines : [];
}

async function start(sessionId: string, env: Record<string, string | undefined> = {}): Promise<void> {
  run = startInTerminal(
    [process.execPath, USAGE, '--settings', '{"disableAllHooks":true}', '--strict-mcp-config', '--session-id', sessionId],
    {
      FAKE_USAGE_STATE: paths.state,
      FAKE_USAGE_SCREEN: paths.screen,
      CLAUDE_CONFIG_DIR: paths.config,
      ...env,
    },
    paths.cwd,
  );
  await run.waitForOutput('Enter to confirm · Esc to cancel');
  standInPid = (await waitUntil('run.json', () => {
    try {
      return runJson();
    } catch {
      return undefined;
    }
  })).pid;
  assert.equal(run.pid, standInPid, 'the stand-in runs directly in the terminal');
}

async function trustAndWaitForBox(): Promise<void> {
  assert.ok(run);
  const t0 = Date.now();
  run.write('\r');
  await waitForScreen('the input box', (lines) => lines.includes(RULE));
  const took = Date.now() - t0;
  assert.ok(took >= 250, `box after ${took} ms`);
}

test('trust question, input box, typing and run.json', async () => {
  const sessionId = randomUUID();
  await start(sessionId, { DISABLE_TELEMETRY: '1', LANG: 'en_US.UTF-8', LC_ALL: 'C.UTF-8' });
  assert.ok(run);
  assert.ok(run.all.includes('\x1b[?2004h'), 'bracketed paste on');
  assert.deepEqual(currentScreen(run.all), TRUST_LINES(paths.cwd));

  const first = runJson();
  assert.deepEqual(first, {
    args: ['--settings', '{"disableAllHooks":true}', '--strict-mcp-config', '--session-id', sessionId],
    cwd: paths.cwd,
    pid: standInPid,
    env: {
      DISABLE_AUTOUPDATER: null,
      DISABLE_TELEMETRY: '1',
      DISABLE_ERROR_REPORTING: null,
      LANG: 'en_US.UTF-8',
      LC_ALL: 'C.UTF-8',
    },
    keys: '',
  });
  assert.deepEqual(Object.keys(first.env), [
    'DISABLE_AUTOUPDATER',
    'DISABLE_TELEMETRY',
    'DISABLE_ERROR_REPORTING',
    'LANG',
    'LC_ALL',
  ]);

  const reg = registry(standInPid);
  assert.deepEqual(Object.keys(reg).sort(), ['cwd', 'kind', 'pid', 'sessionId', 'startedAt', 'status']);
  assert.equal(reg.pid, standInPid);
  assert.equal(reg.sessionId, sessionId);
  assert.equal(reg.cwd, paths.cwd);
  assert.equal(reg.kind, 'interactive');
  assert.equal(reg.status, 'idle');
  assert.ok(Math.abs(Date.now() - reg.startedAt) < 60_000);

  await trustAndWaitForBox();
  assert.equal(runJson().keys, '\r');
  const box = currentScreen(run.all);
  assert.equal(box.length, 8);
  assert.match(box[0], /^╭─+╮$/);
  assert.match(box[1], /^│.*Claude Code v9\.9\.9.*│$/);
  assert.match(box[2], /^╰─+╯$/);
  assert.equal(box[3], '');
  assert.equal(box[4], RULE);
  assert.equal(box[5], '❯ ');
  assert.equal(box[6], RULE);
  assert.equal(box[7], '  ? for shortcuts');
  assert.equal([...box[4]].length, 100);

  run.write('hel');
  await waitForScreen('typed text', () => boxRows('hel').length > 0);
  run.write('lo');
  await waitForScreen('more typed text', () => boxRows('hello').length > 0);
  run.write('\x1b[200~ world\x1b[201~');
  await waitForScreen('pasted text', () => boxRows('hello world').length > 0);
  const before = run.all.length;
  run.write('\r');
  await waitUntil('a redraw', () => run !== null && run.all.length > before);
  await waitForScreen('the empty box', () => boxRows('').length > 0);
  assert.equal(registry(standInPid).status, 'idle');
  assert.equal(runJson().keys, '\rhello\x1b[200~ world\x1b[201~\r');
  assert.ok(!fs.existsSync(path.join(paths.config, 'projects')), 'no transcript for other input');
});

test('/usage plainly and pasted, Esc closes, an arrow key does not; transcript and keys', async () => {
  const sessionId = randomUUID();
  await start(sessionId);
  assert.ok(run);
  await trustAndWaitForBox();
  const sent: string[] = ['\r'];
  const send = (text: string) => {
    sent.push(text);
    run?.write(text);
  };

  // Plainly.
  send('/usage');
  await waitForScreen('/usage typed', () => boxRows('/usage').length > 0);
  const t0 = Date.now();
  send('\r');
  await waitForScreen('loading', (lines) => lines.length === 1 && lines[0] === 'Loading usage data…');
  assert.equal(registry(standInPid).status, 'busy');
  const transcriptDir = path.join(paths.config, 'projects', paths.cwd.replace(/[^A-Za-z0-9]/g, '-'));
  const transcript = path.join(transcriptDir, `${sessionId}.jsonl`);
  const firstText = fs.readFileSync(transcript, 'utf8');
  assert.ok(firstText.endsWith('\n'));
  assert.equal(firstText.split('\n').length, 2, 'one line');
  const entry = JSON.parse(firstText);
  assert.deepEqual(Object.keys(entry).sort(), ['cwd', 'message', 'sessionId', 'timestamp', 'type']);
  assert.equal(entry.type, 'user');
  assert.equal(entry.cwd, paths.cwd);
  assert.equal(entry.sessionId, sessionId);
  assert.equal(new Date(entry.timestamp).toISOString(), entry.timestamp);
  assert.deepEqual(entry.message, { role: 'user', content: '<command-name>/usage</command-name>' });
  assert.ok(path.basename(transcriptDir).startsWith('-'));
  assert.match(path.basename(transcriptDir), /^[A-Za-z0-9-]+$/);

  await waitForScreen('the usage screen', (lines) => lines[0] === SCREEN_LINES[0]);
  const took = Date.now() - t0;
  assert.ok(took >= 450, `screen after ${took} ms`);
  assert.deepEqual(currentScreen(run.all), SCREEN_LINES);
  assert.equal(registry(standInPid).status, 'busy');

  // An arrow key does not close it.
  send('\x1b[A');
  await waitUntil('keys recorded', () => runJson().keys.endsWith('\x1b[A'));
  await sleep(200);
  assert.deepEqual(currentScreen(run.all), SCREEN_LINES);
  assert.equal(registry(standInPid).status, 'busy');
  // Nor does other typing.
  send('q');
  await waitUntil('keys recorded', () => runJson().keys.endsWith('q'));
  await sleep(100);
  assert.deepEqual(currentScreen(run.all), SCREEN_LINES);

  // Esc does.
  send('\x1b');
  await waitForScreen('the box again', () => boxRows('').length > 0);
  assert.equal(registry(standInPid).status, 'idle');

  // Pasted.
  send('\x1b[200~/usage\x1b[201~');
  await waitForScreen('/usage pasted', () => boxRows('/usage').length > 0);
  send('\r');
  await waitForScreen('loading again', (lines) => lines.length === 1 && lines[0] === 'Loading usage data…');
  assert.equal(registry(standInPid).status, 'busy');
  await waitForScreen('the usage screen again', (lines) => lines[0] === SCREEN_LINES[0]);
  assert.deepEqual(currentScreen(run.all), SCREEN_LINES);
  const lines = fs.readFileSync(transcript, 'utf8').split('\n');
  assert.equal(lines.length, 3, 'one more line');
  assert.equal(JSON.parse(lines[1]).message.content, '<command-name>/usage</command-name>');

  // Pasted together with Enter in one input.
  send('\x1b');
  await waitForScreen('the box once more', () => boxRows('').length > 0);
  send('\x1b[200~/usage\x1b[201~\r');
  await waitForScreen('loading once more', (l) => l.length === 1 && l[0] === 'Loading usage data…');
  send('\x1b');
  await waitForScreen('closed during loading', () => boxRows('').length > 0);
  assert.equal(registry(standInPid).status, 'idle');
  await sleep(800);
  assert.ok(boxRows('').length > 0, 'the screen does not come back after closing');

  await waitUntil('all keys recorded', () => runJson().keys === sent.join(''));
  assert.equal(runJson().keys, sent.join(''));
});

test('SIGTERM deletes the registry file and it exits', async () => {
  await start(randomUUID());
  assert.ok(run);
  const pid = standInPid;
  assert.ok(fs.existsSync(registryFile(pid)));
  process.kill(pid, 'SIGTERM');
  await waitUntil('exit', () => !isAlive(pid));
  assert.ok(!fs.existsSync(registryFile(pid)));
  assert.equal(await run.waitForExit(5000), 0, 'exit 0, as the terminal reports it');
});

test('SIGHUP deletes the registry file and it exits', async () => {
  await start(randomUUID());
  const pid = standInPid;
  process.kill(pid, 'SIGHUP');
  await waitUntil('exit', () => !isAlive(pid));
  assert.ok(!fs.existsSync(registryFile(pid)));
});

test('ending the terminal ends the stand-in and deletes the registry file', async () => {
  await start(randomUUID());
  assert.ok(run);
  const pid = standInPid;
  run.hangUp();
  assert.equal(await run.waitForExit(3000), 0, 'the hang-up ends it cleanly');
  await waitUntil('exit', () => !isAlive(pid), 3000);
  assert.ok(!fs.existsSync(registryFile(pid)));
});

test('on pipes: the exact bytes drawn, \\r\\n between lines, and it ends when its input ends', async () => {
  const { spawn } = await import('node:child_process');
  const { Running, cleanEnv } = await import('./helpers.ts');
  const child = new Running(
    spawn(process.execPath, [USAGE, '--session-id', 'pipe-session'], {
      cwd: paths.cwd,
      env: cleanEnv({ FAKE_USAGE_STATE: paths.state, FAKE_USAGE_SCREEN: paths.screen, CLAUDE_CONFIG_DIR: paths.config }),
      stdio: 'pipe',
    }),
  );
  try {
    await child.waitForOutput('Esc to cancel');
    assert.equal(child.stdout, `\x1b[?2004h${CLEAR}${TRUST_LINES(paths.cwd).join('\r\n')}`);
    child.write('\r');
    await child.waitForOutput('? for shortcuts');
    const at = child.stdout.lastIndexOf(CLEAR);
    assert.match(child.stdout.slice(at), new RegExp(`\\r\\n${RULE}\\r\\n❯ \\r\\n${RULE}\\r\\n  \\? for shortcuts$`));
    child.write('/usage\r');
    await child.waitForOutput('12% used');
    assert.ok(child.stdout.endsWith(`${CLEAR}${SCREEN_LINES.join('\r\n')}`));
    assert.ok(child.stdout.includes(`${CLEAR}Loading usage data…${CLEAR}`));
    assert.equal(registry(child.child.pid ?? 0).sessionId, 'pipe-session');
    assert.equal(child.stderr, '');
    child.endInput();
    assert.equal(await child.waitForExit(3000), 0);
    assert.ok(!fs.existsSync(registryFile(child.child.pid ?? 0)));
  } finally {
    await child.stop();
  }
});

test('without its switches it writes nowhere else (not even under HOME) and shows an empty usage screen', async () => {
  const { spawn } = await import('node:child_process');
  const { Running, cleanEnv } = await import('./helpers.ts');
  const home = path.join(dir, 'home');
  fs.mkdirSync(home);
  const child = new Running(
    spawn(process.execPath, [USAGE], { cwd: paths.cwd, env: cleanEnv({ HOME: home }), stdio: 'pipe' }),
  );
  try {
    await child.waitForOutput('Esc to cancel');
    child.write('\r');
    await child.waitForOutput('? for shortcuts');
    child.write('/usage\r');
    await child.waitForOutput('Loading usage data…');
    await sleep(800);
    assert.ok(child.stdout.endsWith(CLEAR), 'an empty screen');
    child.endInput();
    assert.equal(await child.waitForExit(3000), 0);
    assert.deepEqual(fs.readdirSync(home), []);
    assert.deepEqual(fs.readdirSync(paths.cwd), []);
    assert.deepEqual(fs.readdirSync(paths.state), []);
  } finally {
    await child.stop();
  }
});
