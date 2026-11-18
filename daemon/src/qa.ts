// Modified by Leonardo Merza, 2026. See NOTICE.
// The testing checklist: saved results and screenshots under <SUPPORT>/qa/, and the page the owner tests with.
// The HTTP layer (not here) serves the page, checks the key and calls these functions.
import { lstatSync, mkdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { CHECKLIST } from './qa-checklist.ts'
import { MACHINE } from './platform.ts'
import { SUPPORT, randomToken, readJson, writeJson } from './util.ts'
import { QA_CSS, QA_SCRIPT, QA_TEMPLATES } from './qa-page.ts'

export type ItemResult = { status: 'pass' | 'fail' | 'skip' | null; note: string; shots: string[]; updatedAt: number }
export type Observation = { id: string; text: string; shots: string[]; createdAt: number }
export type Results = { items: Record<string, ItemResult>; observations: Observation[] }

const QA_DIR = join(SUPPORT, 'qa')
const SHOTS_DIR = join(QA_DIR, 'shots')
const RESULTS_FILE = join(QA_DIR, 'results.json')

const MAX_TEXT = 20_000
const MAX_ITEM_ID = 200
const MAX_OBSERVATION_ID = 64

mkdirSync(SHOTS_DIR, { recursive: true, mode: 0o700 })

// ---------------------------------------------------------------------------------------------------------------
// The results file

type Json = Record<string, unknown>

const isObject = (v: unknown): v is Json => typeof v === 'object' && v !== null && !Array.isArray(v)

/** The saved results; a missing or damaged file, or a damaged part of one, reads as empty. */
function load(): Results {
  const raw = readJson<unknown>(RESULTS_FILE, null)
  const file = isObject(raw) ? raw : {}
  return {
    items: (isObject(file.items) ? file.items : {}) as Record<string, ItemResult>,
    observations: (Array.isArray(file.observations) ? file.observations : []) as Observation[],
  }
}

function store(results: Results): void {
  writeJson(RESULTS_FILE, results)
}

/** Sets an own key, so ids like `__proto__` stay plain keys and never touch a prototype. */
function setOwn<T>(obj: Record<string, T>, key: string, value: T): void {
  Object.defineProperty(obj, key, { value, enumerable: true, writable: true, configurable: true })
}

const STATUSES: readonly unknown[] = ['pass', 'fail', 'skip', null]

/** The item's result, created when missing; a damaged one from disk is mended keeping what's valid. */
function itemOf(results: Results, id: string): ItemResult {
  const had: unknown = Object.hasOwn(results.items, id) ? results.items[id] : undefined
  const old: Json = isObject(had) ? had : {}
  const item: ItemResult = {
    status: STATUSES.includes(old.status) ? (old.status as ItemResult['status']) : null,
    note: typeof old.note === 'string' ? old.note : '',
    shots: Array.isArray(old.shots) ? old.shots.filter((s): s is string => typeof s === 'string') : [],
    updatedAt: typeof old.updatedAt === 'number' ? old.updatedAt : 0,
  }
  if (isObject(had)) {
    // Keep the same object (and any extra fields an older build wrote); only mend its parts.
    Object.assign(had, item)
    return had as ItemResult
  }
  setOwn(results.items, id, item)
  return item
}

function observationOf(results: Results, id: unknown): Observation | undefined {
  return results.observations.find((o) => isObject(o) && o.id === id)
}

/** Text from a posted value: null/missing is '', anything else as a string, cut to 20 000 characters. */
const textOf = (v: unknown): string => (v === null || v === undefined ? '' : String(v)).slice(0, MAX_TEXT)

const validItemId = (v: unknown): v is string => typeof v === 'string' && v.length > 0 && v.length <= MAX_ITEM_ID

// ---------------------------------------------------------------------------------------------------------------
// Public API

export function qaState(): { checklist: typeof CHECKLIST; results: Results } {
  return { checklist: CHECKLIST, results: load() }
}

export function qaSave(body: unknown): Results {
  const results = load()
  if (!isObject(body)) return results
  const now = Date.now()

  if (validItemId(body.item)) {
    const item = itemOf(results, body.item)
    if (Object.hasOwn(body, 'status') && STATUSES.includes(body.status)) item.status = body.status as ItemResult['status']
    if (Object.hasOwn(body, 'note')) item.note = textOf(body.note)
    if (typeof body.removeShot === 'string') {
      const gone = body.removeShot
      item.shots = item.shots.filter((s) => s !== gone)
    }
    item.updatedAt = now
  }

  const obs = body.observation
  if (isObject(obs)) {
    if (obs.delete === true) {
      results.observations = results.observations.filter((o) => !(isObject(o) && o.id === obs.id))
    } else {
      const existing = observationOf(results, obs.id)
      if (existing) {
        existing.text = textOf(obs.text)
      } else {
        const id = typeof obs.id === 'string' && obs.id.length > 0 && obs.id.length <= MAX_OBSERVATION_ID ? obs.id : randomToken(6)
        results.observations.push({ id, text: textOf(obs.text), shots: [], createdAt: now })
      }
    }
  }

  store(results)
  return results
}

/** The file extension for an uploaded image's content type. */
function extensionOf(mime: string): string {
  const m = mime.toLowerCase()
  for (const ext of ['png', 'webp', 'gif']) if (m.includes(ext)) return ext
  return 'jpg'
}

export function qaShot(target: string, bytes: Buffer, mime: string): string {
  const name = `${Date.now()}-${randomToken(4)}.${extensionOf(String(mime ?? ''))}`
  writeFileSync(join(SHOTS_DIR, name), bytes, { mode: 0o600, flag: 'wx' })
  const results = load()
  if (target.startsWith('obs:')) {
    observationOf(results, target.slice(4))?.shots.push(name)
  } else {
    const item = itemOf(results, target)
    item.shots.push(name)
    item.updatedAt = Date.now()
  }
  store(results)
  return name
}

const SHOT_NAME = /^[A-Za-z0-9_.-]+$/

export function qaShotPath(name: string): string | null {
  if (typeof name !== 'string' || !SHOT_NAME.test(name) || name.startsWith('.')) return null
  const path = join(SHOTS_DIR, name)
  try {
    // lstat: a symlink is not a regular file of the shots folder, wherever it points.
    return lstatSync(path).isFile() ? path : null
  } catch {
    return null
  }
}

// ---------------------------------------------------------------------------------------------------------------
// The page

const escapeHtml = (s: string): string =>
  s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!)

const FONTS = 'https://fonts.googleapis.com/css2?family=Plus+Jakarta+Sans:wght@200;500;600;700&family=JetBrains+Mono:wght@400;500&display=swap'

const LEAD =
  'Go through these in order. Mark each one, write what you saw, and paste screenshots (copy an image, click into a card, then paste) ' +
  `or pick them from your gallery. Everything saves on your ${MACHINE} as you go.`

const PAGE = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="color-scheme" content="dark">
<meta name="theme-color" content="#14110E">
<meta name="referrer" content="no-referrer">
<title>Hypernova testing checklist</title>
<link rel="preconnect" href="https://fonts.googleapis.com">
<link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
<link rel="stylesheet" href="${escapeHtml(FONTS)}">
<style>
${QA_CSS}
</style>
</head>
<body>
<div class="page">
<header>
<div class="wordmark">hypernova<span class="slash">/</span></div>
<h1>Testing checklist.</h1>
<p class="lead">${escapeHtml(LEAD)}</p>
</header>
<main id="list" aria-live="polite"></main>
</div>
${QA_TEMPLATES}
<input id="picker" type="file" accept="image/*" multiple hidden>
<footer id="bar">
<span id="count-pass" class="pass">0 pass</span>
<span id="count-fail" class="fail">0 fail</span>
<span id="count-left" class="left">0 left</span>
<span id="saved" class="saved" aria-live="polite"></span>
</footer>
<script>
${QA_SCRIPT}
</script>
</body>
</html>
`

export function qaPage(): string {
  return PAGE
}
