// A test file in miniature, run as a child by world.test.ts (W11, W12): two places, a file in each, an `after`
// hook that looks for them. Prints lines starting `KIT ` for the parent. With `gone`, removes one place itself.
import { existsSync, rmSync, writeFileSync } from 'node:fs'
import { after, test } from 'node:test'
import { throwaway } from '../../helpers/kit.ts'

const one = await throwaway('kit-exit-one-')
const two = await throwaway('kit-exit-two-')
writeFileSync(one.at('early.txt'), 'early')
console.log(`KIT ${JSON.stringify({ one: one.dir, two: two.dir })}`)
if (process.argv[2] === 'gone') rmSync(one.dir, { recursive: true })

test('writes into the second place', () => {
  writeFileSync(two.at('late.txt'), 'late')
})

after(() => {
  console.log(`KIT ${JSON.stringify({ early: existsSync(one.at('early.txt')), late: existsSync(two.at('late.txt')) })}`)
})
