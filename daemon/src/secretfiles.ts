// Modified by Leonardo Merza, 2026. See NOTICE.
// Which files hold keys, the home folder's key places and agents' plans (docs/PROTOCOL.md, "Files with
// keys", "The key places", "Agents' plans"), under the names the daemon uses. The rules are in
// files/keep-back.ts, written from a description and kept as they came.
export { holdsKeys as isSecretFile, keyPlaceList as KEY_PLACES, isReadablePlan as isAgentPlan, keyPlacePathsUnder as keyPlacesIn } from './files/keep-back.ts'
