import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const source = await readFile(
  new URL('../src/components/JobResultCard.vue', import.meta.url),
  'utf8',
)

test('unavailable historical jobs keep their original route and open the status page', () => {
  assert.match(source, /该岗位已删除、下线或截止/)
  assert.match(source, /:to="`\/job\/\$\{job\.id\}`"/)
  assert.match(source, /job\.available === false \? '查看状态' : '查看岗位'/)
  assert.doesNotMatch(source, /<RouterLink\s+v-else/)
})
