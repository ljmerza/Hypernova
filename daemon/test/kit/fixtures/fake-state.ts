// What the recording fakes of the server's modules saw (daemon-hooks.test.ts swaps them in for the real ones).
import type { IncomingHttpHeaders } from 'node:http'
import type { PhoneRecord as PhoneEntry } from '../../../src/store.ts'

/** How the fake listeners on one API port behave: when they start listening, and the health answer's status. */
export type Plan = { listenAfter?: number; health?: (asked: number) => number }

export const fake = {
  httpLoads: 0,
  storeLoads: 0,
  opens: [] as number[],
  stops: [] as number[],
  health: [] as { port: number; method: string; headers: IncomingHttpHeaders }[],
  phones: [] as { phone: PhoneEntry; token: string }[],
  plans: new Map<number, Plan>(),
  /** Stops of the listeners still open, so the test file can end even when the kit forgot one. */
  open: new Set<() => Promise<void>>(),
}

export const count = (list: number[], port: number): number => list.filter((p) => p === port).length
