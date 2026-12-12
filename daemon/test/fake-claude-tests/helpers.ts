// Shared helpers for the stand-ins' tests. Everything a test writes goes
// under its own mkdtemp folder; every process a test starts is stopped.
import { spawn, type ChildProcess } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import pty, { type IPty } from 'node-pty';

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

/** What a test may do to the process behind a run: read its pid, signal it. */
export interface Proc {
  readonly pid?: number | undefined;
  kill(signal?: NodeJS.Signals): unknown;
}

/** Turns a signal number (as node-pty reports it) into its name. */
function signalName(signal: number | undefined): NodeJS.Signals | null {
  if (!signal) return null;
  for (const [name, value] of Object.entries(os.constants.signals)) {
    if (value === signal) return name as NodeJS.Signals;
  }
  return null;
}

/**
 * A started process with its output collected as it comes: either a child on
 * pipes, or a command in a pseudo-terminal of our own (node-pty).
 */
export class Running {
  readonly child: Proc;
  /** The pseudo-terminal, for a run in a terminal; null on pipes. */
  readonly pty: IPty | null;
  stdout = '';
  stderr = '';
  /** stdout and stderr, in the order they arrived. A terminal has one stream: all and stdout are the same. */
  all = '';
  exitCode: number | null = null;
  signal: NodeJS.Signals | null = null;
  readonly exited: Promise<void>;
  private readonly sendInput: (text: string) => void;
  private readonly closeInput: () => void;

  constructor(source: ChildProcess | IPty) {
    if ('onData' in source) {
      const term = source;
      this.pty = term;
      this.child = { pid: term.pid, kill: (signal?: NodeJS.Signals) => term.kill(signal ?? 'SIGTERM') };
      term.onData((text: string) => {
        this.stdout += text;
        this.all += text;
      });
      this.sendInput = (text) => term.write(text);
      // A terminal's input never "ends"; the closest is the end-of-file key (^D).
      this.closeInput = () => term.write('\x04');
      this.exited = new Promise((resolve) => {
        term.onExit(({ exitCode, signal }) => {
          this.signal = signalName(signal);
          this.exitCode = this.signal === null ? exitCode : null;
          resolve();
        });
      });
      return;
    }
    const child = source;
    this.pty = null;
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
    this.sendInput = (text) => child.stdin?.write(text);
    this.closeInput = () => child.stdin?.end();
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

  /** The process id of what was started (in a terminal: the command itself, no shell between). */
  get pid(): number | undefined {
    return this.child.pid;
  }

  write(text: string): void {
    this.sendInput(text);
  }

  endInput(): void {
    this.closeInput();
  }

  /**
   * Ends the terminal, as a terminal going away does: node-pty's own kill of
   * the terminal, which hangs up the program in it (SIGHUP).
   */
  hangUp(): void {
    if (!this.pty) throw new Error('not a terminal run');
    if (this.running) this.pty.kill();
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

  /** Stops this process (one we started) if it is still running: SIGTERM, then SIGKILL after 3 s. */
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

export interface TerminalSize {
  cols: number;
  rows: number;
}

/**
 * Runs a command in a pseudo-terminal of the tests' own (node-pty), directly
 * (no shell between), 100 columns by 30 rows unless a size is given.
 */
export function startInTerminal(
  command: string[],
  env: Record<string, string | undefined>,
  cwd?: string,
  size: TerminalSize = { cols: 100, rows: 30 },
): Running {
  const [file, ...args] = command;
  if (!file) throw new Error('no command');
  const termEnv = cleanEnv({ SHELL: '/bin/sh', ...env });
  return new Running(
    pty.spawn(file, args, {
      name: termEnv.TERM ?? 'xterm',
      cols: size.cols,
      rows: size.rows,
      cwd: cwd ?? process.cwd(),
      env: termEnv as Record<string, string>,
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
