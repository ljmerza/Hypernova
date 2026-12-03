/** Test helpers: throwaway folders, transcript lines, a fake host. Writes only under mkdtemp folders. */
import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import type { UsageHost, Bucket, SessionRef } from '../../../src/usage/session/contract.ts'

export function tempDir(t: { after(fn: () => void): void }): string {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'usage-test-'))
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }))
  return dir
}

export type TokenUse = Record<string, unknown>

export function replyLine(id: string, model: string | null, usage: TokenUse | null, extra: Record<string, unknown> = {}): string {
  const message: Record<string, unknown> = { id, type: 'message', role: 'assistant' }
  if (model !== null) message.model = model
  message.content = [{ type: 'text', text: 'Reply.' }]
  if (usage !== null) message.usage = usage
  return JSON.stringify({ parentUuid: null, isSidechain: false, type: 'assistant', ...extra, message, uuid: 'u-' + id }) + '\n'
}

export function prompt(text = 'Fix the bug'): string {
  return JSON.stringify({ parentUuid: null, isSidechain: false, type: 'user', message: { role: 'user', content: text }, uuid: 'p' }) + '\n'
}

export function compaction(extra: Record<string, unknown> = {}): string {
  return JSON.stringify({ parentUuid: 'a', isSidechain: false, type: 'system', subtype: 'compact_boundary', content: 'Conversation compacted', uuid: 'c1', ...extra }) + '\n'
}

export const FIVE: Bucket = { percentUsed: 23, refillTime: 1_800_000_000_000 }
export const SEVEN: Bucket = { percentUsed: 41, refillTime: 1_800_500_000_000 }

/** A fake host. Its learned-windows file defaults to `learned-windows.json` next to the status line folder (inside the test's mkdtemp folder). */
export function fakeHost(statusLineFolder: string, subscription = true, windowsFile = path.join(path.dirname(statusLineFolder), 'learned-windows.json')): UsageHost & { usageCalls: number } {
  const host = {
    statusLineFolder,
    windowsFile,
    usageCalls: 0,
    /** As the server now gives it: the new names, and fields the module doesn't use. */
    usage() {
      host.usageCalls++
      return { shortWindow: FIVE, weeklyWindow: SEVEN, perLlm: [], perModelSeenTime: null, perModelOld: false, sampler: { success: true, beganTime: null }, comesFrom: 'from_anthropic' as const, seenTime: 1_800_000_000_000 }
    },
    isSubscription(providerId: string) { return subscription && providerId === 'anthropic' },
  }
  return host
}

/** A session laid out like Claude Code's: `<root>/projects/-work-repo/<id>.jsonl` and a status line folder. */
export function layout(t: { after(fn: () => void): void }, id = 'S') {
  const root = tempDir(t)
  const project = path.join(root, 'projects', '-work-repo')
  const statusFolder = path.join(root, 'status')
  fs.mkdirSync(project, { recursive: true })
  fs.mkdirSync(statusFolder, { recursive: true })
  const transcript = path.join(project, id + '.jsonl')
  const subagents = path.join(project, id, 'subagents')
  const rec: SessionRef = { id, transcriptPath: transcript, providerId: 'anthropic', model: null }
  return { root, project, statusFolder, transcript, subagents, rec }
}

export function append(file: string, text: string): void {
  fs.mkdirSync(path.dirname(file), { recursive: true })
  fs.appendFileSync(file, text)
}

export function writeStatus(folder: string, id: string, body: unknown, mtimeMs?: number): string {
  const file = path.join(folder, id + '.json')
  fs.writeFileSync(file, JSON.stringify(body))
  if (mtimeMs !== undefined) fs.utimesSync(file, mtimeMs / 1000, mtimeMs / 1000)
  return file
}

export function setMtime(file: string, ms: number): void {
  fs.utimesSync(file, ms / 1000, ms / 1000)
}

/** Change 3: a strip's keys, in order, at every level. */
export const STRIP_KEYS = ['llm', 'modelCaption', 'windowTokens', 'units', 'workerUnits', 'dollars', 'preciseCost', 'shortWindow', 'weeklyWindow', 'allowanceFrom', 'revisedTime']
export const WINDOW_TOKENS_KEYS = ['consumed', 'bucket', 'percentUsed', 'precise']
export const UNITS_KEYS = ['promptUnits', 'replyUnits', 'reusedUnits', 'storedUnits']
export const WINDOW_KEYS = ['percentUsed', 'refillTime']
