// Modified by Leonardo Merza, 2026. See NOTICE.
// The models each provider offers, for the new-session sheet (docs/PROTOCOL.md, "Models"), under the
// names its callers use. Claude Code's list, OpenRouter's catalogue and the providers' own settings are
// providers/models.ts, written from a description and kept as it came; this file gives it the daemon's parts.
import { CLAUDE_DIR, HOME, log } from './util.ts'
import { claudeSettings } from './agent-settings.ts'
import { listProviders, providerUrl } from './store.ts'
import { modelInfo } from './session-usage.ts'
import { onClaudeInit, refreshCommands } from './commands.ts'
import { openModels } from './providers/models.ts'
import type { Fetch, ModelOption } from './providers/contract.ts'

export { CLAUDE_BUILTIN, mergeLists, parseCatalogue, plainDescription, settingsModels } from './providers/models.ts'
export type { ModelList, ModelOption, SetDefault } from './providers/contract.ts'

let fetcher: Fetch = (url, init) => fetch(url, init)
/** Tests read catalogues from a stand-in instead of the network. */
export function useFetch(f: Fetch): void {
  fetcher = f
}

let ask: () => Promise<unknown> = () => refreshCommands(HOME)
/** Tests ask a stand-in instead of starting Claude Code. */
export function useClaudeProbe(p: () => Promise<unknown>): void {
  ask = p
}

const models = openModels({
  // The lists never need a key (the catalogue is read without one), so none is handed over.
  listProviders: () => listProviders().map((p) => ({ ...p, apiKey: null })),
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
onClaudeInit((init) => models.noteClaudeModels(init?.models))

export const listModels = models.listModels
export const noteClaudeModels = models.noteClaudeModels
export const claudeModelsNow = models.claudeModelsNow
export const claudeChoicesNow = models.claudeChoicesNow
export const claudeSetDefault = (list: readonly ModelOption[]) => models.claudeSetDefault(list)
export const catalogueUrl = models.catalogueUrl
export const forgetModelLists = models.forgetModelLists
export const fromClaude = models.fromClaude
