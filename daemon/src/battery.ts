// The Mac's own battery, for the phone (docs/PROTOCOL.md, "Battery"), under the names its callers use.
// Reading pmset and ioreg, steadying the estimate and telling clients is machine/battery.ts, written from
// a description and kept as it came; this file gives it the daemon's broadcast and log.
import { fanOut } from './hub.ts'
import { log } from './util.ts'
import { openBattery } from './machine/battery.ts'

export { powerNews as batteryNews, readIoreg as parseIoreg, readPmset as parsePmset, stableMinutes as steadyMinutes } from './machine/battery.ts'
export type { Power as Battery, PowerRead as BatteryRead, PowerTimes as BatteryTimes, Forecast as Estimate } from './machine/contract.ts'

const reader = openBattery({ broadcast: (m) => fanOut(m), log })

export const steadyPower = reader.steadyBattery
export const getPower = reader.getBattery
export const notePower = reader.noteBattery
export const readPower = reader.readBattery
export const startPower = reader.startBattery
