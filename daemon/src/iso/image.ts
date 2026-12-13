// The isolated sessions' image: built by `hypernova isolated image` from the installed server's own copy of
// iso/image (never from a folder a session could write: a git checkout is refused unless asked for, as in
// tests), labelled, and recorded by id. Sessions run the recorded id, never a tag.
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { cpSync, mkdtempSync, readdirSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, relative } from 'node:path'
import { loadJson, storeJson } from '../util.ts'
import { docker, type DockerRun } from './container.ts'
import { IMAGE_FILE, imageTag, labelArgs } from './paths.ts'

export const IMAGE_SOURCE: string = join(import.meta.dirname, 'image')
/** The folder the built image came from: the server's own folder (two above this one). */
export const SERVER_FOLDER: string = join(import.meta.dirname, '..', '..')

/** [recipe] is what it was built from ([recipeOf]); absent from a record kept before there was one. */
export type ImageRecord = { id: string; builtTime: number; from: string; recipe?: string }

export function recordedImage(): ImageRecord | null {
  const r = loadJson<Partial<ImageRecord> | null>(IMAGE_FILE, null)
  return r && typeof r.id === 'string' && /^sha256:[0-9a-f]{64}$/.test(r.id) ? (r as ImageRecord) : null
}

/**
 * Whether [dir], a copy of the image's folder, belongs to a git checkout: the repository tracks it. An installed copy only
 * lying under a repository is not one, as when the owner keeps their home folder's dotfiles in git.
 */
export function isCheckout(dir: string): boolean {
  try {
    execFileSync('git', ['-C', dir, 'ls-files', '--error-unmatch', '--', 'Dockerfile.iso'], { stdio: 'ignore', timeout: 5000 })
    return true
  } catch {
    return false
  }
}

/** What an image built from [dir] comes from, as one hash: every file's name and content, and the user it is built for. */
export function recipeOf(dir: string): string {
  const h = createHash('sha256').update(JSON.stringify(uidGid()))
  const files = readdirSync(dir, { recursive: true, withFileTypes: true }).filter((e) => e.isFile()).map((e) => relative(dir, join(e.parentPath, e.name))).sort()
  for (const f of files) h.update(JSON.stringify([f, readFileSync(join(dir, f)).toString('base64')]))
  return h.digest('hex')
}

const uidGid = (): { uid: number; gid: number } => ({ uid: process.getuid?.() ?? 1000, gid: process.getgid?.() ?? 1000 })

/** Whether the built image is the one this server would build now: false once an update changed its recipe, or with none built. */
export function imageIsCurrent(): boolean {
  const r = recordedImage()
  return r !== null && r.recipe === recipeOf(IMAGE_SOURCE)
}

let installed: boolean | null = null
/** Whether the image can be built from here without asking: the server runs from an installed copy, not a checkout. */
export function canBuildHere(): boolean {
  installed ??= !isCheckout(IMAGE_SOURCE)
  return installed
}

/** Builds the image; [fromCheckout] allows a git checkout as the source (tests, development). */
export async function buildImage(o: { fromCheckout?: boolean; run?: DockerRun; say?: (line: string) => void } = {}): Promise<ImageRecord> {
  const run = o.run ?? docker
  const say = o.say ?? (() => {})
  if (!o.fromCheckout && isCheckout(IMAGE_SOURCE)) throw new Error('refused: the image is built only from an installed server, not from a git checkout')
  const ctx = mkdtempSync(join(tmpdir(), 'iso-image-'))
  try {
    cpSync(IMAGE_SOURCE, ctx, { recursive: true, dereference: false })
    const { uid, gid } = uidGid()
    const recipe = recipeOf(ctx)
    say('Building the isolated sessions’ image…')
    const r = await run(['build', '-q', '-f', join(ctx, 'Dockerfile.iso'), '--build-arg', `ISO_UID=${uid}`, '--build-arg', `ISO_GID=${gid}`,
      ...labelArgs('image'), '-t', imageTag(), ctx], { timeoutMs: 30 * 60_000 })
    if (r.code !== 0) throw new Error(`docker build failed: ${r.stderr.trim().split('\n').slice(-3).join(' ')}`)
    const id = await run(['image', 'inspect', '-f', '{{.Id}}', imageTag()], { timeoutMs: 30_000 })
    const rec: ImageRecord = { id: id.stdout.trim(), builtTime: Date.now(), from: SERVER_FOLDER, recipe }
    if (!/^sha256:[0-9a-f]{64}$/.test(rec.id)) throw new Error('docker gave no image id')
    storeJson(IMAGE_FILE, rec)
    return rec
  } finally {
    rmSync(ctx, { recursive: true, force: true })
  }
}
