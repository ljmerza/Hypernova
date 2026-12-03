// The links between sessions that switched agents (codex/linkbook.ts) in <support>/switches.json,
// kept apart from codex-link.ts because the hub reads them.
import { join } from 'node:path'
import { STATE_DIR, loadJson, storeJson } from './util.ts'
import { openLinkBook } from './codex/linkbook.ts'

const book = openLinkBook(join(STATE_DIR, 'switches.json'), loadJson, (path, value) => storeJson(path, value))
export const hopOf = book.linkOf
export const addHop = book.addLink
export const hopsBefore = book.chainBefore
