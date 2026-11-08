process.env.TZ = 'Australia/Sydney'
const { periodSuite } = await import('./periods-shared.ts')
periodSuite('Australia/Sydney autumn', [2026, 4, 5], 25)
periodSuite('Australia/Sydney spring', [2026, 10, 4], 23)
