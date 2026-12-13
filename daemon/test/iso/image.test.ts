// The isolated sessions' image (docs/PROTOCOL.md, "Isolated sessions"): which copies of the server it may be built from,
// and the recipe a build records, so a server whose update changed it knows to build again. No Docker: `docker` is a stand-in.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { cpSync, mkdirSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { throwaway } from '../helpers/kit.ts'

const place = await throwaway('hn-iso-image-', { real: true, make: ['home'] })
const { IMAGE_SOURCE, buildImage, imageIsCurrent, isCheckout, recipeOf, recordedImage } = await import('../../src/iso/image.ts')
const { IMAGE_FILE } = await import('../../src/iso/paths.ts')

const git = (dir: string, ...a: string[]) => execFileSync('git', ['-C', dir, '-c', 'user.name=t', '-c', 'user.email=t@example.com', ...a], { stdio: 'ignore' })
/** A folder under [repo] holding a copy of the image's folder. */
function copyIn(repo: string): string {
  const to = join(repo, 'app', 'image')
  mkdirSync(join(repo, 'app'), { recursive: true })
  cpSync(IMAGE_SOURCE, to, { recursive: true })
  return to
}

test('an installed copy under a home folder that is a git repository (dotfiles) is not a checkout', () => {
  const home = join(place.home, 'dotfiles')
  const at = copyIn(home)
  assert.equal(isCheckout(at), false, 'no repository')
  git(home, 'init', '-q')
  assert.equal(isCheckout(at), false, 'in one, not tracked by it')
  writeFileSync(join(home, '.gitignore'), '*\n')
  assert.equal(isCheckout(at), false, 'in one, ignored by it')
})

test('a copy the repository tracks is a checkout', () => {
  const repo = join(place.home, 'repo')
  const at = copyIn(repo)
  git(repo, 'init', '-q')
  git(repo, 'add', '.')
  assert.equal(isCheckout(at), true, 'staged')
  git(repo, '-c', 'commit.gpgsign=false', 'commit', '-q', '--no-verify', '-m', 'x')
  assert.equal(isCheckout(at), true, 'committed')
})

test('the recipe is the same for a copy, and another one once a file in it changes', () => {
  const a = copyIn(join(place.home, 'a'))
  assert.equal(recipeOf(a), recipeOf(IMAGE_SOURCE))
  writeFileSync(join(a, 'entry.sh'), '#!/bin/sh\n')
  assert.notEqual(recipeOf(a), recipeOf(IMAGE_SOURCE))
})

test('a build records its recipe; an image of another recipe, or from before they were kept, is not current', async () => {
  assert.equal(imageIsCurrent(), false, 'none built')
  const id = `sha256:${'b'.repeat(64)}`
  await buildImage({ fromCheckout: true, run: async (a) => ({ code: 0, stdout: a[0] === 'image' ? `${id}\n` : '', stderr: '' }) })
  assert.equal(recordedImage()?.id, id)
  assert.equal(imageIsCurrent(), true)
  const rec = recordedImage()!
  writeFileSync(IMAGE_FILE, JSON.stringify({ ...rec, recipe: 'another' }))
  assert.equal(imageIsCurrent(), false)
  const { recipe: _, ...old } = rec as Record<string, unknown>
  writeFileSync(IMAGE_FILE, JSON.stringify(old))
  assert.equal(imageIsCurrent(), false)
})
