// Shared helpers for the stand-ins' tests. Everything a test writes goes
// under its own mkdtemp folder; every process a test starts is stopped.
import { spawn, type ChildProcess } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
export const FIXTURES = path.resolve(here, '..', 'fixtures');
export const SIGN_IN = path.join(FIXTURES, 'fake-claude.sh');
export const USAGE = path.join(FIXTURES, 'fake-claude-usage.mjs');

export function makeTemp(): string {
  return fs.mkdtempSync(path.join(os.tmpdir(), 'fake-claude-test-'));
}

export function removeTemp(dir: string): void {
  fs.rmSync(dir, { recursive: true, force: true });
}

/** An environment without anything that could point at a real account. */
export function cleanEnv(extra: Record<string, string | undefined>): NodeJS.ProcessEnv {
  const env: NodeJS.ProcessEnv = {};
  for (const key of ['PATH', 'TMPDIR', 'TERM']) {
    const value = process.env[key];
    if (value !== undefined) env[key] = value;
  }
  for (const [key, value] of Object.entries(extra)) {
    if (value !== undefined) env[key] = value;
  }
  return env;
}

export function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export async function waitUntil<T>(
  what: string,
  check: () => T | undefined | null | false,
  timeoutMs = 5000,
): Promise<T> {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    const value = check();
    if (value) return value;
    if (Date.now() > deadline) throw new Error(`timed out waiting for ${what}`);
    await sleep(20);
  }
}

/** A started process with its output collected as it comes. */
export class Running {
  readonly child: ChildProcess;
  stdout = '';
  stderr = '';
  /** stdout and stderr, in the order they arrived. */
  all = '';
  exitCode: number | null = null;
  signal: NodeJS.Signals | null = null;
  readonly exited: Promise<void>;

  constructor(child: ChildProcess) {
    this.child = child;
    child.stdout?.setEncoding('utf8');
    child.stderr?.setEncoding('utf8');
    child.stdout?.on('data', (text: string) => {
      this.stdout += text;
      this.all += text;
    });
    child.stderr?.on('data', (text: string) => {
      this.stderr += text;
      this.all += text;
    });
    child.stdin?.on('error', () => {});
    this.exited = new Promise((resolve) => {
      child.on('close', (code, signal) => {
        this.exitCode = code;
        this.signal = signal;
        resolve();
      });
    });
  }

  get running(): boolean {
    return this.exitCode === null && this.signal === null;
  }

  write(text: string): void {
    this.child.stdin?.write(text);
  }

  endInput(): void {
    this.child.stdin?.end();
  }

  async waitForOutput(text: string | RegExp, timeoutMs = 5000, from = 0): Promise<void> {
    await waitUntil(
      `output ${String(text)} (have ${JSON.stringify(this.all.slice(from))})`,
      () => (typeof text === 'string' ? this.all.indexOf(text, from) >= 0 : text.test(this.all.slice(from))),
      timeoutMs,
    );
  }

  async waitForExit(timeoutMs = 5000): Promise<number | null> {
    let timer: NodeJS.Timeout | undefined;
    await Promise.race([
      this.exited,
      new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error('timed out waiting for exit')), timeoutMs);
      }),
    ]).finally(() => clearTimeout(timer));
    return this.exitCode;
  }

  /** Stops this process (one we started) if it is still running. */
  async stop(): Promise<void> {
    if (!this.running) return;
    this.child.kill('SIGTERM');
    try {
      await this.waitForExit(3000);
    } catch {
      this.child.kill('SIGKILL');
      await this.exited;
    }
  }
}

/** Runs the sign-in stand-in with /bin/sh, its streams on pipes. */
export function startSignIn(args: string[], env: Record<string, string | undefined>): Running {
  return new Running(spawn('/bin/sh', [SIGN_IN, ...args], { env: cleanEnv(env), stdio: 'pipe' }));
}

/** Runs the sign-in stand-in to its end, feeding it `input`. */
export async function runSignIn(
  args: string[],
  env: Record<string, string | undefined>,
  input = '',
  timeoutMs = 10000,
): Promise<{ code: number | null; stdout: string; stderr: string; all: string }> {
  const run = startSignIn(args, env);
  run.write(input);
  run.endInput();
  try {
    await run.waitForExit(timeoutMs);
  } finally {
    await run.stop();
  }
  return { code: run.exitCode, stdout: run.stdout, stderr: run.stderr, all: run.all };
}

function shellQuote(word: string): string {
  return `'${word.replace(/'/g, `'\\''`)}'`;
}

/** Runs a command in a pseudo-terminal through util-linux `script`. */
export function startInTerminal(command: string[], env: Record<string, string | undefined>, cwd?: string): Running {
  const line = command.map(shellQuote).join(' ');
  return new Running(
    spawn('/usr/bin/script', ['-q', '-e', '-c', line, '/dev/null'], {
      env: cleanEnv({ SHELL: '/bin/sh', ...env }),
      stdio: 'pipe',
      cwd,
    }),
  );
}

export function isAlive(pid: number): boolean {
  try {
    process.kill(pid, 0);
    return true;
  } catch {
    return false;
  }
}

export function loadJson(file: string): unknown {
  return JSON.parse(fs.readFileSync(file, 'utf8'));
}
