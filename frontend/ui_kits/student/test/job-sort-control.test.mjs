import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { parse, compileScript, compileTemplate } from '@vue/compiler-sfc'

const source = await readFile(
  new URL('../src/components/JobSortControl.vue', import.meta.url),
  'utf8',
)
const descriptor = parse(source).descriptor

test('shared job sort control compiles and exposes an accessible controlled contract', () => {
  assert.doesNotThrow(() => compileScript(descriptor, { id:'job-sort-control-test' }))
  assert.deepEqual(compileTemplate({
    source:descriptor.template.content,
    filename:'JobSortControl.vue',
    id:'job-sort-control-test',
  }).errors, [])
  assert.match(source, /aria-pressed="modelValue===option\.value"/)
  assert.match(source, /defineEmits\(\['update:modelValue'\]\)/)
  assert.match(source, /if \(nextValue === props\.modelValue\) return/)
})

