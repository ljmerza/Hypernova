// A stand-in for the Agent SDK's `query`: it records what it was given, reads the prompt the way the
// real SDK would (as the session's input) and answers from a script. It starts no process at all.

import type {
  AccountInfo,
  Options,
  Query,
  SDKControlInitializeResponse,
  SDKUserMessage,
  SlashCommand,
} from '@anthropic-ai/claude-agent-sdk'
import type { ClaudeSdk } from '../../src/sdk.ts'

export type QueryParams = { prompt: string | AsyncIterable<SDKUserMessage>; options?: Options }

export type Script = {
  /** The initialize answer (default: an empty one), or a function making it (may reject or hang). */
  init?: SDKControlInitializeResponse | ((signal: AbortSignal) => Promise<SDKControlInitializeResponse>)
  supportedCommands?: () => Promise<SlashCommand[]>
  accountInfo?: () => Promise<AccountInfo>
  /** Thrown synchronously by query() itself. */
  queryThrows?: unknown
}

export type Started = {
  params: QueryParams
  q: Query
  /** What the prompt yielded (must stay empty). */
  yielded: unknown[]
  /** True once the prompt's iterator reported done. */
  readonly promptEnded: boolean
  readonly signal: AbortSignal
  calls: string[]
}

export const emptyInit = (commands: SlashCommand[] = []): SDKControlInitializeResponse => ({
  commands,
  models: [],
  account: {},
  agents: [],
  output_style: 'default',
  available_output_styles: ['default'],
})

export function fakeSdk(script: Script = {}) {
  const started: Started[] = []
  let loads = 0

  function query(params: QueryParams): Query {
    if (script.queryThrows !== undefined) {
      started.push({
        params,
        q: undefined as unknown as Query,
        yielded: [],
        promptEnded: false,
        signal: params.options!.abortController!.signal,
        calls: [],
      })
      throw script.queryThrows
    }
    const signal = params.options!.abortController!.signal
    const calls: string[] = []
    const record = {
      params,
      yielded: [] as unknown[],
      promptEnded: false,
      signal,
      calls,
      q: undefined as unknown as Query,
    }
    // Read the input the way the SDK does: everything it yields would be sent to the model.
    if (typeof params.prompt !== 'string') {
      const prompt = params.prompt
      void (async () => {
        for await (const message of prompt) {
          // Anything yielded would be sent to the model. Record it and stop reading, so a prompt that
          // yields without end fails the test instead of spinning for ever.
          record.yielded.push(message)
          return
        }
        record.promptEnded = true
      })()
    }
    const q = {
      initializationResult(): Promise<SDKControlInitializeResponse> {
        calls.push('initializationResult')
        const init = script.init ?? emptyInit()
        return typeof init === 'function' ? init(signal) : Promise.resolve(init)
      },
      supportedCommands(): Promise<SlashCommand[]> {
        calls.push('supportedCommands')
        return script.supportedCommands ? script.supportedCommands() : Promise.resolve([])
      },
      mcpServerStatus() {
        calls.push('mcpServerStatus')
        return Promise.resolve([])
      },
      accountInfo(): Promise<AccountInfo> {
        calls.push('accountInfo')
        return script.accountInfo ? script.accountInfo() : Promise.resolve({})
      },
    }
    record.q = q as unknown as Query
    started.push(record)
    return record.q
  }

  const sdk = { query } as unknown as Pick<ClaudeSdk, 'query'>
  return {
    sdk,
    started,
    get loads() {
      return loads
    },
    load: (): Promise<Pick<ClaudeSdk, 'query'>> => {
      loads++
      return Promise.resolve(sdk)
    },
  }
}

/** A promise that never settles until aborted, then rejects as the real SDK does. */
export function untilAborted<T>(signal: AbortSignal): Promise<T> {
  return new Promise<T>((_, reject) => {
    const fail = () => reject(Object.assign(new Error('Claude Code process aborted by user'), { name: 'AbortError' }))
    if (signal.aborted) fail()
    else signal.addEventListener('abort', fail, { once: true })
  })
}
