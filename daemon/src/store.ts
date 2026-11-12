// Modified by Leonardo Merza, 2026. See NOTICE.
// The daemon's saved state in <support> (store/core.ts) opened once, at import, under the names its
// callers use: identity, the admin token and hook secret, paired devices, providers, settings and the
// sessions the daemon started. The piece was written from a description and is kept as it came; this
// file only hands it the daemon's folders and file writers.
import { existsSync, readFileSync } from 'node:fs'
import { HOME, SUPPORT, readJson, writeJson, writeText } from './util.ts'
import { MACHINE } from './platform.ts'
import { openStore } from './store/core.ts'

export type { Device, ManagedSession, ProviderBalance, ProviderInput, ProviderKind, ProviderModels, ProviderRecord, ProviderSaved, ProviderStatus, ProviderView, Settings } from './store/core.ts'
export { CLAUDE_EFFORTS, NAME_MAX, OPENROUTER_URL, ProviderError, REMOVED_TEXT, cleanBaseUrl, cleanKey, isClaudeEffort, localHost, providerEnv, providerUrl } from './store/core.ts'

const store = openStore({
  dir: SUPPORT,
  home: HOME,
  machine: MACHINE,
  readJson: (path, fallback) => readJson(path, fallback),
  writeJson: (path, value) => writeJson(path, value),
  readText: (path) => {
    try {
      return readFileSync(path, 'utf8')
    } catch {
      return null
    }
  },
  writeText: (path, text) => writeText(path, text),
  exists: (path) => existsSync(path),
})

export const {
  identity,
  adminToken,
  hookSecret,
  listDevices,
  addDevice,
  deviceForToken,
  getDevice,
  deviceForCert,
  setDeviceCert,
  hasDeviceCert,
  removeDevice,
  getProvider,
  findProvider,
  isSubscription,
  providerRemoved,
  useProvider,
  providerStatusSource,
  providerBalanceSource,
  listProviders,
  editProvider,
  saveProvider,
  deleteProvider,
  settings,
  saveSettings,
  managedSessions,
  isSdk,
  getManaged,
  saveManaged,
  setManagedProvider,
} = store
