// A recording fake of the server's store.
import type { PhoneRecord as PhoneEntry } from '../../../src/store.ts'
import { fake } from './fake-state.ts'

fake.storeLoads++

export function storePhone(phone: PhoneEntry, token: string): unknown {
  fake.phones.push({ phone, token })
  return undefined
}
