/**
 * The waits and polling intervals the commands use. Production never changes these;
 * tests shorten them (the "injectable timer" the specification allows).
 */
export const timing = {
  /** How long setup waits for a freshly started service to answer. */
  serviceAnswerMs: 30000,
  /** waitUntilAnswering's polling interval. */
  answerPollMs: 300,
  /** userManagerReady's polling interval. */
  managerPollMs: 500,
  /** hypernova pair's device polling interval. */
  pairPollMs: 1500,
  /** hypernova logs -f's polling interval. */
  followMs: 500,
  /** Ends hypernova logs -f when aborted. Production never sets it, so following runs until interrupted. */
  followSignal: undefined as AbortSignal | undefined,
}

export function sleep(ms: number): Promise<void> {
  return new Promise((r) => setTimeout(r, ms))
}
