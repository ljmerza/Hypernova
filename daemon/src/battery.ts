// Modified by Leonardo Merza, 2026. See NOTICE.
// The Mac's own battery, for the phone (docs/PROTOCOL.md, "Battery"), under the names its callers use.
// Reading pmset and ioreg, steadying the estimate and telling clients is machine/battery.ts, written from
// a description and kept as it came; this file gives it the daemon's broadcast and log.
import { broadcast } from './hub.ts'
import { log } from './util.ts'
import { openBattery } from './machine/battery.ts'

export { batteryNews, parseIoreg, parsePmset, steadyMinutes } from './machine/battery.ts'
export type { Battery, BatteryRead, BatteryTimes, Estimate } from './machine/contract.ts'

const reader = openBattery({ broadcast: (m) => broadcast(m), log })

export const steadyBattery = reader.steadyBattery
export const getBattery = reader.getBattery
export const noteBattery = reader.noteBattery
export const readBattery = reader.readBattery
export const startBattery = reader.startBattery
