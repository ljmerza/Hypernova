// What's left to spend on an OpenRouter key, read at sensible times, kept in memory.
import type { BalanceHost, Balances, ProviderBalance, ProviderRecord } from './contract.ts'
import { discard, errorName, getInit, readJson } from './http.ts'
import { parseKey } from './keys.ts'

export type { BalanceHost, Balances } from './contract.ts'

export const GAP_MS = 60_000
export const ASKED_GAP_MS = 10_000
export const SWEEP_MS = 60_000
export const SWEEP_AGE_MS = 5 * 60_000
export const START_DELAY_MS = 5_000
export const WATCH_FAST_MS = 2 * 60_000
export const WATCH_SLOW_MS = 15 * 60_000
export const WATCH_FAST_FOR_MS = 30 * 60_000
export const WATCH_FOR_MS = 24 * 60 * 60_000
export const CREDIT_BACK_ABOVE = 0.01

type Watch = { startedAt: number; timer: ReturnType<typeof setTimeout> | null }

function sameReading(a: ProviderBalance | null, b: ProviderBalance): boolean {
  return a !== null && a.leftOver === b.leftOver && a.spentToday === b.spentToday &&
    a.freeRemaining === b.freeRemaining && a.freeCap === b.freeCap && a.trouble === b.trouble
}

function unref(t: ReturnType<typeof setTimeout> | ReturnType<typeof setInterval>): void {
  const u = (t as { unref?: () => unknown }).unref
  if (typeof u === 'function') u.call(t)
}

export function openBalances(host: BalanceHost): Balances {
  const readings = new Map<string, ProviderBalance>()
  const lastStart = new Map<string, number>()
  const running = new Map<string, Promise<ProviderBalance | null>>()
  const fresh = new Map<string, Promise<ProviderBalance | null>>()
  const watches = new Map<string, Watch>()
  let started = false

  function safeLog(line: string): void {
    try { host.log(line) } catch { /* a failing log never breaks a read */ }
  }

  function hasBalance(p: ProviderRecord | null | undefined): boolean {
    return !!p && p.kind === 'openrouter' &&
      typeof p.apiKey === 'string' && p.apiKey !== '' &&
      typeof p.baseUrl === 'string' && p.baseUrl !== ''
  }

  function keyUrl(baseUrl: string): URL | null {
    return host.providerUrl(baseUrl, 'key')
  }

  function balanceOf(id: string): ProviderBalance | null {
    return readings.get(id) ?? null
  }

  function find(id: string): ProviderRecord | null {
    try { return host.findProvider(id) } catch { return null }
  }

  /** One read at `{baseUrl}/v1/key`: the reading, or a failure with what kind. */
  async function fetchReading(p: ProviderRecord): Promise<ProviderBalance | 'key_refused' | 'no_route'> {
    const url = keyUrl(p.baseUrl as string)
    if (!url) return 'no_route'
    let res: Response
    try {
      res = await host.fetch(url, getInit({ accept: 'application/json', authorization: `Bearer ${p.apiKey}` }))
    } catch (e) {
      safeLog(`balance check: provider ${p.id} unreachable ${errorName(e)}`)
      return 'no_route'
    }
    if (res.status === 401) {
      discard(res)
      const name = typeof p.name === 'string' && p.name.trim() !== '' ? p.name.trim() : 'The provider'
      host.providerKeyRefused(p.id, `${name} refused the key`, Date.now())
      return 'key_refused'
    }
    if (res.status < 200 || res.status > 299) {
      discard(res)
      safeLog(`balance check: provider ${p.id} answered ${res.status}`)
      return 'no_route'
    }
    return parseKey(await readJson(res)) ?? 'no_route'
  }

  async function read(id: string, p: ProviderRecord, now: number): Promise<ProviderBalance | null> {
    const got = await fetchReading(p)
    const last = readings.get(id) ?? null
    const reading: ProviderBalance = typeof got === 'string'
      ? {
          leftOver: last?.leftOver ?? null, spentToday: last?.spentToday ?? null,
          freeRemaining: last?.freeRemaining ?? null, freeCap: last?.freeCap ?? null,
          verifiedTime: last?.verifiedTime ?? Date.now(), trouble: got,
        }
      : got

    // Deleted (or no longer one with a balance) meanwhile: nothing kept.
    if (!hasBalance(find(id))) return null
    readings.set(id, reading)

    const st = host.providerStatus(id)
    const setBefore = st !== null && st.since <= now
    if (reading.trouble === null && st && setBefore && st.state === 'bad_key') {
      host.clearProviderStatus(id)
    } else if (reading.trouble === null && st && setBefore && st.state === 'no_credit' && st.budget === true &&
      reading.leftOver !== null && reading.leftOver > CREDIT_BACK_ABOVE) {
      safeLog(`provider ${id} has credit again`)
      host.clearProviderStatus(id)
    } else if (!sameReading(last, reading)) {
      host.publishProviders()
    }
    return reading
  }

  function startRead(id: string, p: ProviderRecord, now: number): Promise<ProviderBalance | null> {
    lastStart.set(id, now)
    const promise = read(id, p, now).catch((e: unknown) => {
      safeLog(`balance check: provider ${id} failed ${errorName(e)}`)
      return readings.get(id) ?? null
    }).finally(() => {
      if (running.get(id) === promise) running.delete(id)
    })
    running.set(id, promise)
    return promise
  }

  function checkBalance(id: string, asked: boolean = false, now: number = Date.now()): Promise<ProviderBalance | null> {
    const p = find(id)
    if (!hasBalance(p)) return Promise.resolve(null)
    const under = running.get(id)
    if (under) return under
    const last = lastStart.get(id)
    if (last !== undefined && now - last < (asked ? ASKED_GAP_MS : GAP_MS)) return Promise.resolve(balanceOf(id))
    return startRead(id, p as ProviderRecord, now)
  }

  /** A read that starts after this call (the gap ignored): one under way now is waited out first, then a new one. */
  function readFresh(id: string): Promise<ProviderBalance | null> {
    const queued = fresh.get(id)
    if (queued) return queued
    const under = running.get(id)
    if (!under) {
      const p = find(id)
      return hasBalance(p) ? startRead(id, p as ProviderRecord, Date.now()) : Promise.resolve(null)
    }
    const promise: Promise<ProviderBalance | null> = under.catch(() => null).then(() => {
      if (fresh.get(id) === promise) fresh.delete(id)
      const again = running.get(id)
      if (again) return again          // started after this call: fresh enough
      const p = find(id)
      return hasBalance(p) ? startRead(id, p as ProviderRecord, Date.now()) : null
    })
    fresh.set(id, promise)
    return promise
  }

  function watchGoesOn(id: string, w: Watch): boolean {
    if (watches.get(id) !== w) return false
    try {
      const st = host.providerStatus(id)
      return hasBalance(find(id)) && st !== null && st.state === 'no_credit' && Date.now() - w.startedAt < WATCH_FOR_MS
    } catch {
      return false
    }
  }

  function planNext(id: string, w: Watch): void {
    if (!watchGoesOn(id, w)) {
      if (watches.get(id) === w) watches.delete(id)
      return
    }
    const gap = Date.now() - w.startedAt < WATCH_FAST_FOR_MS ? WATCH_FAST_MS : WATCH_SLOW_MS
    w.timer = setTimeout(() => {
      w.timer = null
      if (!watchGoesOn(id, w)) {
        if (watches.get(id) === w) watches.delete(id)
        return
      }
      readNow(id).catch(() => null).finally(() => planNext(id, w))
    }, gap)
    unref(w.timer)
  }

  /** Read now whatever the last read was (the gap ignored); a read under way is joined. */
  function readNow(id: string): Promise<ProviderBalance | null> {
    const under = running.get(id)
    if (under) return under
    const p = find(id)
    return hasBalance(p) ? startRead(id, p as ProviderRecord, Date.now()) : Promise.resolve(null)
  }

  function noteNoCredit(id: string, budget: boolean = false): void {
    if (!hasBalance(find(id))) return
    const first = readNow(id).catch(() => null)
    if (budget && !watches.has(id)) {
      const w: Watch = { startedAt: Date.now(), timer: null }
      watches.set(id, w)
      first.finally(() => planNext(id, w))
    }
  }

  function forget(id: string): void {
    readings.delete(id)
    lastStart.delete(id)
    const w = watches.get(id)
    if (w) {
      if (w.timer) clearTimeout(w.timer)
      watches.delete(id)
    }
  }

  async function providerSaved(id: string, newKey: boolean): Promise<void> {
    const p = find(id)
    if (!hasBalance(p)) {
      forget(id)
      return
    }
    if (newKey) {
      // A read with the old key may be under way: let it end, then drop what belonged to the old key
      // (none of its numbers stand for the new one) and read the new key at once.
      const under = running.get(id)
      if (under) await under.catch(() => null)
      if (!running.has(id)) {
        readings.delete(id)
        lastStart.delete(id)
      }
      await readFresh(id)
    }
  }

  function sweep(): void {
    let sessions: { state: string; providerId: string }[]
    try { sessions = host.listSessions() } catch { return }
    const ids = new Set<string>()
    for (const s of sessions) if (s && s.state === 'working' && typeof s.providerId === 'string') ids.add(s.providerId)
    for (const id of ids) {
      if (!hasBalance(find(id))) continue
      const kept = readings.get(id)
      if (!kept || Date.now() - kept.verifiedTime >= SWEEP_AGE_MS) checkBalance(id).catch(() => null)
    }
  }

  function firstReads(): void {
    let all: { id: string }[]
    try { all = host.listProviders() } catch { return }
    for (const { id } of all) {
      if (!hasBalance(find(id))) continue
      const st = host.providerStatus(id)
      if (st && st.state === 'no_credit') noteNoCredit(id, st.budget === true)
      else checkBalance(id).catch(() => null)
    }
  }

  function start(): void {
    if (started) return
    started = true
    unref(setInterval(sweep, SWEEP_MS))
    unref(setTimeout(firstReads, START_DELAY_MS))
  }

  return { hasBalance, keyUrl, checkBalance, noteNoCredit, providerSaved, balanceOf, start }
}
