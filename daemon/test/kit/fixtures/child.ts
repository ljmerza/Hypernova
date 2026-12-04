// Starting the tests' own small programs: always the running Node, never anything found on PATH.
import { execFile } from 'node:child_process'

/** The environment for a child, without the test runner's own channel (a child test file reports by itself). */
export function childEnv(more: Record<string, string> = {}): NodeJS.ProcessEnv {
  const env: NodeJS.ProcessEnv = { ...process.env, ...more }
  delete env.NODE_TEST_CONTEXT
  return env
}

export type Ran = { code: number | null; signal: NodeJS.Signals | null; stdout: string; stderr: string }

/** Runs [file] (a program, or a script the kit wrote) to its end and collects what it printed. */
export function run(file: string, args: string[], o: { node?: boolean; cwd?: string; env?: NodeJS.ProcessEnv } = {}): Promise<Ran> {
  const [command, argv] = o.node === false ? [file, args] : [process.execPath, [file, ...args]]
  return new Promise((done) => {
    const child = execFile(command, argv, { cwd: o.cwd, env: o.env ?? childEnv(), timeout: 20_000 }, (error, stdout, stderr) => {
      done({ code: child.exitCode, signal: child.signalCode, stdout, stderr })
      void error
    })
  })
}

export const fixture = (name: string): string => new URL(`./${name}`, import.meta.url).pathname
