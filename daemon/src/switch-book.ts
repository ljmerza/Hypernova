// The links between sessions that switched agents (codex/linkbook.ts) in <support>/switches.json,
// kept apart from codex-link.ts because the hub reads them.
import { join } from 'node:path'
import { SUPPORT, readJson, writeJson } from './util.ts'
import { openLinkBook } from './codex/linkbook.ts'

const book = openLinkBook(join(SUPPORT, 'switches.json'), readJson, (path, value) => writeJson(path, value))
export const linkOf = book.linkOf
export const addLink = book.addLink
export const chainBefore = book.chainBefore
