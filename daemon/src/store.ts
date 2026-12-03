// The daemon's saved state in <support> (store/core.ts) opened once, at import, under the names its
// callers use: identity, the admin token and hook secret, paired devices, providers, settings and the
// sessions the daemon started. The piece was written from a description and is kept as it came; this
// file only hands it the daemon's folders and file writers.
import { existsSync, readFileSync } from 'node:fs'
import { HOME, STATE_DIR, loadJson, storeJson, storeText } from './util.ts'
import { MACHINE } from './platform.ts'
import { openStore } from './store/core.ts'

export type { Device, ManagedSession, ProviderBalance, ProviderInput, ProviderKind, ProviderModels, ProviderRecord, ProviderSaved, ProviderStatus, ProviderView, Settings } from './store/core.ts'
export type { PhoneRecord } from './store/contract.ts'
export { CLAUDE_EFFORTS, LONGEST_NAME as NAME_MAX, OPENROUTER_BASE as OPENROUTER_URL, BackendError as ProviderError, GONE_TEXT as REMOVED_TEXT, tidyBaseUrl as cleanBaseUrl, tidyKey as cleanKey, isClaudeEffort, loopbackHost as localHost, backendEnv as providerEnv, backendUrl as providerUrl } from './store/core.ts'

const store = openStore({
  dir: STATE_DIR,
  home: HOME,
  machine: MACHINE,
  readJson: (path, fallback) => loadJson(path, fallback),
  writeJson: (path, value) => storeJson(path, value),
  readText: (path) => {
    try {
      return readFileSync(path, 'utf8')
    } catch {
      return null
    }
  },
  writeText: (path, text) => storeText(path, text),
  exists: (path) => existsSync(path),
})

export const {
  identity,
  adminToken: ownerToken,
  hookSecret: hookKey,
  listDevices: listPhones,
  addDevice: storePhone,
  deviceForToken: phoneForToken,
  getDevice: getPhone,
  deviceForCert: phoneForCredential,
  setDeviceCert: setPhoneCredential,
  hasDeviceCert: hasPhoneCredential,
  removeDevice: removePhone,
  getProvider: getBackend,
  findProvider: findBackend,
  isSubscription: paysByPlan,
  providerRemoved: backendRemoved,
  useProvider: useBackend,
  providerStatusSource: backendStatusSource,
  providerBalanceSource: backendBalanceSource,
  listProviders: listBackends,
  editProvider: editBackend,
  saveProvider: saveBackend,
  deleteProvider: deleteBackend,
  settings,
  saveSettings: storeSettings,
  managedSessions: managedChats,
  isSdk: runsInSdk,
  getManaged: managedFor,
  saveManaged: storeManaged,
  setManagedProvider: setManagedBackend,
} = store
