// Saved sign-ins (docs/PROTOCOL.md, "Saved accounts"; docs/SECURITY-MODEL.md, risk 31): for each engine (Claude Code, Codex) as many
// accounts as the owner saves, one marked main, and a switch that makes the chosen one the engine's live sign-in on this server.
//
// The live sign-in is told by whose it is (the account in its own files), never by what was last switched to. A switch first keeps
// the live sign-in back in its own slot (it may have been renewed since: a copy never refreshed goes stale), then writes the chosen
// one's, each file whole by a temporary file and a rename, with the file's own permissions. If anything fails the live sign-in is
// left as it was. A live sign-in that isn't saved, or that can't be told apart, is never replaced: it would be lost.
//
// Nothing here logs a name, an email or a word of a sign-in; a token is never in what a view says.
import { randomBytes } from 'node:crypto'
import { Refusal } from '../http/kit.ts'
import { openBook, type Book, type Slot } from './book.ts'
import { adapterFor, type Adapter, type Engine, type Live, type Places } from './engines.ts'
import { Unreadable } from './files.ts'

export type { Engine, Places } from './engines.ts'

export type LoginsHost = {
  /** Where the saved sign-ins are kept (made 0700). */
  dir: string
  places: Places
  platform: string
  env: NodeJS.ProcessEnv
  installed: (engine: Engine) => boolean
  /** How many sessions of [engine] run now, which a switch changes the account of at their next renewal or start. */
  running: (engine: Engine) => number
  now: () => number
  log: (...parts: unknown[]) => void
  /** How long a switch waits for a renewal under way (default 3 seconds). */
  lockWaitMs?: number
}

export type AccountWire = { id: string; name: string; email: string | null; main: boolean; live: boolean; savedAt: number }
export type LiveWire = { state: 'none' | 'saved' | 'unsaved' | 'unknown' | 'unreadable'; id: string | null; email: string | null }
export type EngineWire = { engine: Engine; available: boolean; why: string | null; running: number; live: LiveWire; accounts: AccountWire[] }
export type View = { engines: EngineWire[] }
export type Done = View & { did: 'saved' | 'switched' | 'already' | 'renamed' | 'main' | 'removed' }
export type Pick = { account?: string; main?: boolean }

export type Logins = {
  view(): Promise<View>
  save(engine: Engine, name: string): Promise<Done>
  switchTo(engine: Engine, pick: Pick, sure: boolean): Promise<Done>
  rename(engine: Engine, account: string, name: string): Promise<Done>
  makeMain(engine: Engine, account: string): Promise<Done>
  remove(engine: Engine, account: string): Promise<Done>
}

const ENGINES: Engine[] = ['claude', 'codex']
const WORD: Record<Engine, string> = { claude: 'Claude Code', codex: 'Codex' }
const NAME_MAX = 40
/** How recent Claude Code's lock must be to count as a renewal under way. */
const RENEWING_MS = 30_000
const CONTROL = /[\u0000-\u001f\u007f-\u009f]/

const quoted = (s: string): string => `“${s}”`

export function openLogins(host: LoginsHost): Logins {
  const books = new Map<Engine, Book>()
  const bookOf = (e: Engine): Book => {
    let b = books.get(e)
    if (!b) books.set(e, (b = openBook(host.dir, e)))
    return b
  }
  const adapterOf = (e: Engine): Adapter => adapterFor(e, { places: host.places, platform: host.platform, env: host.env })

  // One thing at a time: two switches, or a switch and a save, must never interleave their writes.
  let turn: Promise<unknown> = Promise.resolve()
  const alone = <T>(work: () => Promise<T> | T): Promise<T> => {
    const mine = turn.then(work, work)
    turn = mine.catch(() => undefined)
    return mine
  }

  const known = (engine: unknown): Engine => {
    if ((engine !== 'claude' && engine !== 'codex') || !host.installed(engine)) {
      throw new Refusal(404, 'no_engine', 'This server doesn’t have that agent.')
    }
    return engine
  }
  /** Engine [e], and its adapter: refused when saved sign-ins can't be swapped for it here. */
  const usable = (engine: unknown): { e: Engine; a: Adapter; book: Book } => {
    const e = known(engine)
    const a = adapterOf(e)
    const why = a.unavailable()
    if (why !== null) throw new Refusal(409, 'unavailable', why)
    return { e, a, book: bookOf(e) }
  }
  const readLive = (a: Adapter): Live | null => {
    try {
      return a.read()
    } catch (e) {
      if (e instanceof Unreadable) throw new Refusal(409, 'unreadable', `${WORD[a.engine]}’s sign-in file can’t be read here, so nothing was changed.`)
      throw e
    }
  }
  const name = (raw: unknown): string => {
    const s = typeof raw === 'string' ? raw.trim() : ''
    if (s === '' || [...s].length > NAME_MAX || CONTROL.test(s)) {
      throw new Refusal(400, 'name_wrong', `A name is 1 to ${NAME_MAX} characters, on one line.`)
    }
    return s
  }
  const sameName = (a: string, b: string): boolean => a.toLowerCase() === b.toLowerCase()
  const taken = (slots: Slot[], s: string, except?: string): void => {
    if (slots.some((x) => x.id !== except && sameName(x.name, s))) throw new Refusal(409, 'name_taken', `There is an account called ${quoted(s)} already.`)
  }
  const find = (slots: Slot[], ref: unknown): Slot => {
    const r = typeof ref === 'string' ? ref.trim() : ''
    const hit = slots.find((s) => s.id === r) ?? slots.find((s) => sameName(s.name, r))
    if (!hit || r === '') throw new Refusal(404, 'no_account', 'There is no such saved account.')
    return hit
  }
  const liveWire = (live: Live | null, slots: Slot[]): LiveWire => {
    if (live === null) return { state: 'none', id: null, email: null }
    if (live.key === null) return { state: 'unknown', id: null, email: live.email }
    const mine = slots.find((s) => s.key === live.key)
    return mine ? { state: 'saved', id: mine.id, email: live.email ?? mine.email } : { state: 'unsaved', id: null, email: live.email }
  }

  async function view(): Promise<View> {
    const engines: EngineWire[] = []
    for (const e of ENGINES) {
      if (!host.installed(e)) continue
      const a = adapterOf(e)
      const slots = bookOf(e).list()
      const main = bookOf(e).main()
      const why = a.unavailable()
      let live: LiveWire = { state: 'none', id: null, email: null }
      if (why === null) {
        try {
          live = liveWire(a.read(), slots)
        } catch {
          live = { state: 'unreadable', id: null, email: null }
        }
      }
      engines.push({
        engine: e, available: why === null, why, running: host.running(e), live,
        accounts: slots.map((s) => ({ id: s.id, name: s.name, email: s.email, main: s.id === main, live: live.id === s.id, savedAt: s.savedAt })),
      })
    }
    return { engines }
  }
  const done = async (did: Done['did'], e: Engine, slot: Slot | null): Promise<Done> => {
    host.log('accounts:', did, e, slot ? slot.id : '')
    return { did, ...(await view()) }
  }

  async function save(engine: Engine, raw: string): Promise<Done> {
    const { e, a, book } = usable(engine)
    const s = name(raw)
    const live = readLive(a)
    if (live === null) throw new Refusal(409, 'no_live', `${WORD[e]} isn’t signed in on this server, so there is nothing to save. Sign in first.`)
    if (live.key === null) {
      throw new Refusal(409, 'no_identity', `${WORD[e]}’s sign-in here doesn’t say which account it is, so it can’t be saved safely.`)
    }
    const slots = book.list()
    const same = slots.find((x) => x.key === live.key)
    if (same) throw new Refusal(409, 'already_saved', `That sign-in is already saved as ${quoted(same.name)}.`)
    taken(slots, s)
    const slot: Slot = {
      v: 1, id: randomBytes(6).toString('hex'), n: book.nextN(), name: s, key: live.key, email: live.email, savedAt: host.now(), payload: live.payload,
    }
    book.put(slot)
    if (slots.length === 0 || book.main() === null) book.setMain(slot.id)
    return done('saved', e, slot)
  }

  const confirmWords = (e: Engine, from: Slot | null, to: Slot, running: number): string => {
    const who = WORD[e]
    const head = from ? `Switches ${who} on this server from ${quoted(from.name)} to ${quoted(to.name)}.` : `Signs ${who} in on this server as ${quoted(to.name)}.`
    const now =
      running === 0 ? `No ${who} session is running now.`
      : running === 1 ? `1 ${who} session is running.`
      : `${running} ${who} sessions are running.`
    const tail = running === 0 ? 'A session started later uses it.' : 'They change account the next time they renew their sign-in or start again; none is stopped or restarted.'
    return `${head} ${now} ${tail}`
  }

  async function wait(ms: number): Promise<void> {
    await new Promise((r) => setTimeout(r, ms))
  }

  async function switchTo(engine: Engine, pick: Pick, sure: boolean): Promise<Done> {
    const { e, a, book } = usable(engine)
    const slots = book.list()
    let target: Slot
    if (pick.main === true) {
      const m = slots.find((s) => s.id === book.main())
      if (!m) throw new Refusal(404, 'no_main', 'No account is marked main yet.')
      target = m
    } else target = find(slots, pick.account)

    const owner = (live: Live | null): Slot | null => {
      if (live === null) return null
      if (live.key === null) throw new Refusal(409, 'live_unknown', `${WORD[e]}’s sign-in here doesn’t say which account it is, so it isn’t replaced: it could be lost.`)
      const mine = slots.find((s) => s.key === live.key)
      if (!mine) throw new Refusal(409, 'live_unsaved', `The sign-in that is live now isn’t saved yet. Save it first, or switching would lose it.`)
      return mine
    }
    const keepBack = (mine: Slot, live: Live): void => {
      try {
        book.put({ ...mine, email: live.email ?? mine.email, savedAt: host.now(), payload: live.payload })
      } catch {
        throw new Refusal(500, 'save_failed', 'The live sign-in couldn’t be saved back, so nothing was changed.')
      }
    }

    let live = readLive(a)
    const mine = owner(live)
    if (mine !== null && live !== null && mine.id === target.id) {
      keepBack(mine, live)
      return done('already', e, target)
    }
    if (!sure) {
      throw new Refusal(403, 'confirm_needed', confirmWords(e, mine, target, host.running(e)), { engine: e, from: mine?.name ?? null, to: target.name, running: host.running(e) })
    }

    // The live sign-in goes back into its slot; if it changed while that was done, again. Then a renewal under way is waited for.
    const limit = Date.now() + (host.lockWaitMs ?? 3000)
    for (let changed = 0; ; ) {
      live = readLive(a)
      const m = owner(live)
      if (m !== null && live !== null) keepBack(m, live)
      if (a.renewing(host.now(), RENEWING_MS)) {
        if (Date.now() >= limit) throw new Refusal(409, 'renewing', `${WORD[e]} is renewing its sign-in. Try again in a moment.`)
        await wait(10)
        continue
      }
      const again = readLive(a)
      if (JSON.stringify(again?.payload ?? null) === JSON.stringify(live?.payload ?? null)) break
      if (++changed >= 5) throw new Refusal(409, 'renewing', `${WORD[e]} keeps renewing its sign-in. Try again in a moment.`)
    }

    try {
      a.write(target.payload)
    } catch (err) {
      host.log('accounts: a switch failed and left the sign-in as it was:', e, err instanceof Error ? err.message.slice(0, 80) : '')
      throw new Refusal(500, 'switch_failed', `${WORD[e]}’s sign-in couldn’t be changed, and is as it was.`)
    }
    // Read back: the live sign-in must now be the chosen account's. If it isn't, what was live is put back.
    let now: Live | null = null
    try {
      now = a.read()
    } catch {
      now = null
    }
    if (now === null || now.key !== target.key) {
      if (live !== null) {
        try {
          a.write(live.payload)
        } catch {
          // Left as the failure left it; the answer says so.
        }
      }
      throw new Refusal(500, 'not_verified', `${WORD[e]}’s sign-in was changed, but it doesn’t read back as ${quoted(target.name)}, so it was put back.`)
    }
    return done('switched', e, target)
  }

  async function rename(engine: Engine, ref: string, to: string): Promise<Done> {
    const e = known(engine)
    const book = bookOf(e)
    const slots = book.list()
    const slot = find(slots, ref)
    const s = name(to)
    taken(slots, s, slot.id)
    book.put({ ...slot, name: s })
    return done('renamed', e, slot)
  }

  async function makeMain(engine: Engine, ref: string): Promise<Done> {
    const e = known(engine)
    const book = bookOf(e)
    const slot = find(book.list(), ref)
    book.setMain(slot.id)
    return done('main', e, slot)
  }

  async function remove(engine: Engine, ref: string): Promise<Done> {
    const e = known(engine)
    const a = adapterOf(e)
    const book = bookOf(e)
    const slots = book.list()
    const slot = find(slots, ref)
    let live: Live | null = null
    if (a.unavailable() === null) {
      try {
        live = a.read()
      } catch {
        live = null
      }
    }
    if (live !== null && live.key === slot.key) throw new Refusal(409, 'live_account', `${quoted(slot.name)} is the sign-in that is live now. Switch to another account first.`)
    if (book.main() === slot.id && slots.length > 1) throw new Refusal(409, 'main_account', `${quoted(slot.name)} is the main account. Make another account the main one first.`)
    book.drop(slot.id)
    if (book.main() === slot.id || slots.length === 1) book.setMain(null)
    return done('removed', e, slot)
  }

  return {
    view: () => alone(view),
    save: (engine, n) => alone(() => save(engine, n)),
    switchTo: (engine, pick, sure) => alone(() => switchTo(engine, pick, sure)),
    rename: (engine, ref, n) => alone(() => rename(engine, ref, n)),
    makeMain: (engine, ref) => alone(() => makeMain(engine, ref)),
    remove: (engine, ref) => alone(() => remove(engine, ref)),
  }
}
