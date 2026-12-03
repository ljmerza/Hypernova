// The models each provider offers, for the new-session sheet (docs/PROTOCOL.md, "Models"), under the
// names its callers use. Claude Code's list, OpenRouter's catalogue and the providers' own settings are
// providers/models.ts, written from a description and kept as it came; this file gives it the daemon's parts.
import { CLAUDE_DIR, HOME, log } from './util.ts'
import { claudeSettings } from './agent-settings.ts'
import { listBackends, providerUrl } from './store.ts'
import { modelInfo } from './session-usage.ts'
import { whenClaudeReady, refreshShortcuts } from './commands.ts'
import { openModels } from './providers/models.ts'
import type { HttpGet, LlmChoice } from './providers/contract.ts'

export { CLAUDE_BUILTIN, joinLists as mergeLists, catalogueChoices as parseCatalogue, readableBlurb as plainDescription, settingsLlms as settingsModels } from './providers/models.ts'
export type { LlmList as ModelList, LlmChoice as ModelOption, SetDefault } from './providers/contract.ts'

let fetcher: HttpGet = (url, init) => fetch(url, init)
/** Tests read catalogues from a stand-in instead of the network. */
export function swapFetch(f: HttpGet): void {
  fetcher = f
}

let ask: () => Promise<unknown> = () => refreshShortcuts(HOME)
/** Tests ask a stand-in instead of starting Claude Code. */
export function swapClaudeProbe(p: () => Promise<unknown>): void {
  ask = p
}

const models = openModels({
  // The lists never need a key (the catalogue is read without one), so none is handed over.
  listProviders: () => listBackends().map((p) => ({ ...p, apiKey: null })),
  providerUrl: (base, path) => providerUrl(base, path),
  modelInfo: (m) => modelInfo(m),
  askClaude: () => ask(),
  savedClaudeModel: () => {
    const saved = claudeSettings(CLAUDE_DIR).readings.find((v) => v.field === 'model')
    return saved?.condition === 'applied' ? saved.setTo : undefined
  },
  fetch: (url, init) => fetcher(url, init),
  log,
})
// Every SDK process Claude Code answers (the "/" list's too) brings its model list along.
whenClaudeReady((init) => models.noteClaudeModels(init?.models))

export const listLlms = models.listModels
export const noteClaudeLlms = models.noteClaudeModels
export const claudeModelsNow = models.claudeModelsNow
export const claudeChoicesNow = models.claudeChoicesNow
export const claudeSetDefault = (list: readonly LlmChoice[]) => models.claudeSetDefault(list)
export const catalogueAddress = models.catalogueUrl
export const forgetLlmLists = models.forgetModelLists
export const claudeOffered = models.fromClaude
