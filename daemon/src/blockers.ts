// Modified by Leonardo Merza, 2026. See NOTICE.
// What stops Claude from replying, read into one shape (docs/PROTOCOL.md, "Account"), under the
// names the rest of the daemon uses. The reading itself is in blockers/, written from a description
// and kept as it came; this file only gives it those names.
import { CONTINUE_PROMPTS } from './blockers/words.ts'

export type {
  AccountCondition as AccountState,
  LimitWindowName as LimitWindow,
  AccountReasonName as AccountReason,
  LimitFacts as Limit,
  StopKind as BlockedKind,
  ResumeWhyName as ResumeWhy,
  ResumeFacts as Resume,
  StopFacts as Blocked,
  ProviderCondition as ProviderState,
  ErrorReading as Blocker,
  ApiErrorFacts as ApiError,
  LimitLineReading as LimitNotice,
} from './blockers/types.ts'
export { tidyLine as cleanText, continuationKind as autoContinueOf, planEndedTitle as trialEnded } from './blockers/words.ts'
export { readClockText as parseWhen } from './blockers/times.ts'
export { readApiError as classifyApiError, readProviderReset as providerReset } from './blockers/api-error.ts'
export { stripTerminalTail as limitNoticeText, readLimitLine as classifyNotice } from './blockers/limit-lines.ts'

/** The prompts that carry a session on (docs/DECISIONS.md, "Carrying on after signing in again"). */
export const CONTINUE_TEXT = {
  claude: CONTINUE_PROMPTS.limitReset,
  provider: CONTINUE_PROMPTS.rateLimitReset,
  manual: CONTINUE_PROMPTS.byHand,
  login: CONTINUE_PROMPTS.afterLogin,
  loginManual: CONTINUE_PROMPTS.afterLoginByHand,
} as const
