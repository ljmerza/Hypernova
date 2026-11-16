// The quiet process: starts Claude Code through the SDK in a folder WITHOUT EVER SENDING IT A PROMPT,
// lets the caller ask the process questions, and always ends the process afterwards.
//
// The three rules this file exists for:
//  1. The prompt is an async iterable that never yields anything; it stays open until the end.
//  2. Whatever happens (success, a rejection, the time limit), the process is ended: the time limit is
//     cancelled, the prompt is finished and the abort controller is aborted, each once, none throwing.
//  3. A load that rejects (the SDK is missing) is passed through untouched and nothing is started.

import type { Options, Query, SDKControlInitializeResponse, SDKUserMessage } from '@anthropic-ai/claude-agent-sdk'
import { claudeSdk, type ClaudeSdk } from './sdk.ts'

/** The error the helper rejects with when the time limit passed and nothing settled on the abort. */
export class QuietProcessTimeoutError extends Error {
  readonly limitMs: number
  constructor(limitMs: number) {
    super(`Claude Code didn’t answer within ${limitMs} ms.`)
    this.name = 'QuietProcessTimeoutError'
    this.limitMs = limitMs
  }
}

/** An input stream that never yields: every read stays pending until `finish()`, then completes as done. */
type SilentPrompt = AsyncIterable<SDKUserMessage> & { finish(): void }

function silentPrompt(): SilentPrompt {
  let finished = false
  const waiting = new Set<(result: IteratorResult<SDKUserMessage>) => void>()
  const done = (): IteratorResult<SDKUserMessage> => ({ done: true, value: undefined })
  return {
    [Symbol.asyncIterator](): AsyncIterator<SDKUserMessage> {
      return {
        next() {
          if (finished) return Promise.resolve(done())
          return new Promise((resolve) => waiting.add(resolve))
        },
        // The reader giving up ends only its own reads; nothing is ever sent either way.
        return() {
          return Promise.resolve(done())
        },
      }
    },
    finish() {
      if (finished) return
      finished = true
      for (const resolve of waiting) resolve(done())
      waiting.clear()
    },
  }
}

export function withQuietProcess<T>(
  options: Options,
  limitMs: number,
  work: (q: Query, init: SDKControlInitializeResponse) => Promise<T>,
  load: () => Promise<Pick<ClaudeSdk, 'query'>> = claudeSdk,
): Promise<T> {
  return (async () => {
    // A rejection here (SdkMissingError) passes through untouched, before anything is made.
    const sdk = await load()

    const controller = options.abortController ?? new AbortController()
    const prompt = silentPrompt()

    let aborted = false
    const abortOnce = () => {
      if (aborted) return
      aborted = true
      try {
        controller.abort()
      } catch {
        // An abort listener threw; the controller is aborted all the same.
      }
    }

    let timer: ReturnType<typeof setTimeout> | undefined
    let late: ReturnType<typeof setImmediate> | undefined
    // The time limit aborts the controller. If nothing settles on that abort (by the end of the
    // current turn of the event loop), the helper gives up waiting and rejects, so it can't hang.
    const limit = new Promise<never>((_, reject) => {
      timer = setTimeout(() => {
        timer = undefined
        abortOnce()
        late = setImmediate(() => {
          late = undefined
          reject(new QuietProcessTimeoutError(limitMs))
        })
      }, limitMs)
    })

    const run = (async () => {
      const q = sdk.query({ prompt, options: { ...options, abortController: controller } })
      const init = await q.initializationResult()
      return await work(q, init)
    })()

    try {
      return await Promise.race([run, limit])
    } finally {
      try {
        if (timer !== undefined) clearTimeout(timer)
        if (late !== undefined) clearImmediate(late)
      } catch {
        // Clearing a timer doesn't throw; never let the end throw regardless.
      }
      try {
        prompt.finish()
      } catch {
        // finish() only resolves pending reads.
      }
      abortOnce()
    }
  })()
}
