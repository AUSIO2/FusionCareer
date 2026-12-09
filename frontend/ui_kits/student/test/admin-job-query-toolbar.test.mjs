import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { parse, compileScript, compileTemplate } from '@vue/compiler-sfc'
import { computed } from 'vue'
import * as browse from '../src/lib/jobBrowse.mjs'
import * as filters from '../src/lib/adminJobFilters.mjs'

const source = await readFile(new URL('../src/components/AdminJobQueryToolbar.vue', import.meta.url), 'utf8')
const descriptor = parse(source).descriptor
const compiled = compileScript(descriptor, { id:'admin-job-query-toolbar-test' }).content

function setup(context, modelValue = {}) {
  const modules = {
    vue:{ computed },
    '@/lib/jobBrowse.mjs':browse,
    '@/lib/adminJobFilters.mjs':filters,
  }
  const injected = compiled.replace(
    /import\s+([\s\S]*?)\s+from\s+(['"])([^'"]+)\2\s*;?/g,
    (_, binding, _quote, specifier) => specifier.endsWith('.vue')
      ? `const ${binding.trim()} = {};\n`
      : `const ${binding.trim().replace(/\bas\b/g, ':')} = __modules[${JSON.stringify(specifier)}];\n`,
  ).replace('export default', 'return')
  const component = new Function('__modules', injected)(modules)
  const props = { context, modelValue }
  const events = []
  const state = component.setup(props, { expose() {}, emit(name, value) {
    events.push({ name, value })
    // Mirrors the parent's synchronous v-model assignment, before the change event.
    if (name === 'update:modelValue') props.modelValue = value
  } })
  return { component, props, events, state }
}

test('shared query toolbar template compiles with the existing sorting component', () => {
  assert.deepEqual(compileTemplate({
    source:descriptor.template.content,
    filename:'AdminJobQueryToolbar.vue',
    id:'admin-job-query-toolbar-test',
  }).errors, [])
})

test('typing updates only the input model and filter changes publish the new model first', () => {
  const app = setup('jobs', { keyword:'applied', category:'MEDIA', sort:'newest' })
  app.state.update('keyword', 'unsubmitted')
  assert.deepEqual(app.events.map(event => event.name), ['update:modelValue'])
  assert.equal(app.props.modelValue.keyword, 'unsubmitted')
  app.state.change('sort', 'deadlineDesc')
  assert.deepEqual(app.events.map(event => event.name), ['update:modelValue', 'update:modelValue', 'change'])
  assert.equal(app.events[1].value.sort, 'deadlineDesc')
  assert.equal(app.events[1].value.keyword, 'unsubmitted')
  assert.equal(app.events[1].value.category, 'MEDIA')
})

test('draft updates cannot expand their status while preserving the union of query fields', () => {
  const app = setup('drafts', {
    keyword:'稿件', category:'MEDIA', recruit:'DAILY_INTERNSHIP', status:'PUBLISHED', sort:'deadlineAsc',
  })
  assert.equal(app.state.isDraft.value, true)
  assert.equal(app.state.prefix.value, 'admin-draft')
  app.state.change('category', 'ENTERPRISE')
  assert.deepEqual(app.props.modelValue, {
    keyword:'稿件', category:'ENTERPRISE', recruit:'DAILY_INTERNSHIP', status:'OFFLINE', sort:'deadlineAsc',
  })
  assert.equal(app.events.at(-1).name, 'change')
  assert.equal(setup('jobs').state.prefix.value, 'admin-job')
})

test('a partial query model has a safe component default and does not mutate its input', () => {
  const input = Object.freeze({})
  const app = setup('jobs', input)
  app.state.update('keyword', '搜索')
  assert.deepEqual(input, {})
  assert.deepEqual(app.props.modelValue, { keyword:'搜索' })
  assert.deepEqual(app.component.props.modelValue.default(), {})
})
