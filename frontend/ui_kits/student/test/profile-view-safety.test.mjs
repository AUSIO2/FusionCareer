import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { parse, compileScript } from '@vue/compiler-sfc'
import { computed, effectScope, nextTick, ref, watch } from 'vue'
import * as profilePreferences from '../src/lib/profilePreferences.mjs'
import * as profileOperationSafety from '../src/lib/profileOperationSafety.mjs'
import * as personName from '../src/lib/personName.mjs'
import * as jobRequirements from '../src/lib/jobRequirements.mjs'
import * as jobFeatures from '../src/lib/jobFeatures.mjs'

const source = await readFile(new URL('../src/views/ProfileView.vue', import.meta.url), 'utf8')
const descriptor = parse(source).descriptor
const compiled = compileScript(descriptor, { id: 'profile-view-safety-test' }).content

function setup() {
  const harness = {
    requests: [],
    errors: [],
    successes: [],
    failProfileRead: false,
    failResumeRead: false,
    holdProfilePatch: false,
    releaseProfilePatch: null,
    parseResult: { parseStatus: 'SUCCESS', updatedProfileFields: ['major'], updatedResumeFields: ['skills'] },
    profile: { userId: '1', realName: '测试同学', major: '新闻学', version: '7' },
    resume: { personalIntro: '原简介', skills: '写作', version: '11' },
    files: [{ id: 'file-1', originalName: 'resume.pdf' }],
  }

  const reply = value => structuredClone(value)
  async function apiJson(path, options = {}) {
    harness.requests.push({ path, method: options.method || 'GET' })
    if (path === '/personal-space/profile' && !options.method) {
      if (harness.failProfileRead) throw new Error('资料读取失败')
      return reply(harness.profile)
    }
    if (path === '/personal-space/resume' && !options.method) {
      if (harness.failResumeRead) throw new Error('简历读取失败')
      return reply(harness.resume)
    }
    if (path === '/user/resume/file/list') return reply(harness.files)
    if (path === '/user/resume/file/quota') return { usedBytes: 0, quotaBytes: 30 * 1024 * 1024 }
    if (path === '/job/capabilities') return jobFeatures.DISABLED_JOB_CAPABILITIES
    if (path === '/personal-space/profile' && options.method === 'PATCH') {
      if (harness.holdProfilePatch) {
        await new Promise(resolve => { harness.releaseProfilePatch = resolve })
        harness.holdProfilePatch = false
      }
      const patch = JSON.parse(options.body)
      Object.assign(harness.profile, patch.set)
      for (const field of patch.clear) harness.profile[field] = null
      harness.profile.version = String(Number(harness.profile.version) + 1)
      return reply(harness.profile)
    }
    if (path === '/personal-space/resume' && options.method === 'PATCH') {
      const patch = JSON.parse(options.body)
      Object.assign(harness.resume, patch.set)
      for (const field of patch.clear) harness.resume[field] = null
      harness.resume.version = String(Number(harness.resume.version) + 1)
      return reply(harness.resume)
    }
    if (path.endsWith('/parse')) return reply(harness.parseResult)
    if (path.startsWith('/user/resume/file/') && options.method === 'DELETE') {
      harness.files = harness.files.filter(file => !path.endsWith(`/${file.id}`))
      return {}
    }
    throw new Error(`Unexpected request: ${options.method || 'GET'} ${path}`)
  }

  const noopAsync = async () => ({})
  const modules = {
    vue: {
      ref,
      computed,
      watch,
      onMounted() {},
      onUnmounted() {},
    },
    'vue-router': {
      useRoute: () => ({ query: {} }),
      useRouter: () => ({ push() {}, replace() {} }),
    },
    '@/lib/profilePreferences.mjs': profilePreferences,
    '@/lib/profileOperationSafety.mjs': profileOperationSafety,
    '@/lib/personName.mjs': personName,
    '@/lib/jobRequirements.mjs': jobRequirements,
    '@/lib/jobFeatures.mjs': jobFeatures,
    '@/composables/useToast': {
      useToast: () => ({
        error(message) { harness.errors.push(message) },
        success(message) { harness.successes.push(message) },
      }),
    },
    '@/lib/api': {
      apiJson,
      async apiForm(path) {
        harness.requests.push({ path, method: 'POST' })
        return { parseStatus: 'NOT_REQUESTED', message: '简历已上传' }
      },
      apiDownloadBlob: noopAsync,
      getToken: () => 'profile-test-token',
      logoutSession: noopAsync,
    },
    '@/composables/useQuestionnaireForm': {
      loadMyApplicationsPage: noopAsync,
      loadQuestionnaireBundle: noopAsync,
      loadMyAnswerRecord: noopAsync,
      loadResumeFileList: noopAsync,
      mapResumeFilesForPicker: () => [],
      applyParsedToProfileForm() {},
      validateRequiredAnswers: () => '',
      submitQuestionnaire: noopAsync,
      saveDraftQuestionnaire: noopAsync,
      uploadQuestionnaireFile: noopAsync,
      validateQuestionnaireUploadFile: () => '',
      canEditApplication: () => true,
      submissionStatusToTabKey: () => 'all',
    },
  }

  const injected = compiled.replace(
    /import\s+([\s\S]*?)\s+from\s+(['"])([^'"]+)\2\s*;?/g,
    (_, binding, _quote, specifier) => {
      if (specifier.endsWith('.vue')) return `const ${binding.trim()} = {};\n`
      assert.ok(Object.hasOwn(modules, specifier), `Unexpected dependency ${specifier}`)
      return `const ${binding.trim().replace(/\bas\b/g, ':')} = __modules[${JSON.stringify(specifier)}];\n`
    },
  ).replace('export default', 'return')
  const component = new Function('__modules', injected)(modules)
  const scope = effectScope()
  const state = scope.run(() => component.setup({}, { expose() {} }))
  return { harness, state, stop: () => scope.stop() }
}

const countRequests = (harness, suffix) => harness.requests.filter(request => request.path.endsWith(suffix)).length

test('unsaved profile or resume drafts block upload and reparsing without overwriting either form', async t => {
  const app = setup()
  t.after(app.stop)
  assert.equal(await app.state.loadAll(), true)

  app.state.profileForm.value.major = '尚未保存的专业'
  await app.state.parseResume({ id: 'file-1' })
  assert.equal(countRequests(app.harness, '/parse'), 0)
  assert.equal(app.harness.errors.at(-1), '“我的资料”有未保存的修改，请先保存或取消后再重新解析简历')

  const uploadEvent = { target: { files: [{}], value: 'draft.pdf' } }
  await app.state.handleUpload(uploadEvent)
  assert.equal(app.harness.requests.some(request => request.path.includes('/upload')), false)
  assert.equal(uploadEvent.target.value, '')
  assert.equal(app.harness.errors.at(-1), '“我的资料”有未保存的修改，请先保存或取消后再上传简历')

  app.state.resetProfile()
  app.state.resumeForm.value.personalIntro = '尚未保存的简介'
  await app.state.parseResume({ id: 'file-1' })
  assert.equal(countRequests(app.harness, '/parse'), 0)
  assert.equal(app.harness.errors.at(-1), '“简历正文”有未保存的修改，请先保存或取消后再重新解析简历')
  assert.equal(app.state.resumeForm.value.personalIntro, '尚未保存的简介')
})

test('a pending profile save excludes resume save, upload and parsing', async t => {
  const app = setup()
  t.after(app.stop)
  await app.state.loadAll()
  app.state.profileForm.value.major = '保存中的专业'
  app.state.resumeForm.value.personalIntro = '等待保存的简介'
  app.harness.holdProfilePatch = true

  const saving = app.state.saveProfile()
  assert.equal(app.state.savingProfile.value, true)
  const requestCount = app.harness.requests.length
  await app.state.saveResume()
  await app.state.parseResume({ id: 'file-1' })
  await app.state.handleUpload({ target: { files: [{}], value: 'busy.pdf' } })
  assert.equal(app.harness.requests.length, requestCount)
  assert.equal(app.state.lockResume.value, true)

  app.harness.releaseProfilePatch()
  await saving
  assert.equal(app.state.savingProfile.value, false)
  assert.equal(app.state.resumeForm.value.personalIntro, '等待保存的简介')
})

test('a successful parse only reports completion after both forms reload, and a failed reload locks stale forms', async t => {
  const app = setup()
  t.after(app.stop)
  await app.state.loadAll()
  const oldProfile = JSON.parse(JSON.stringify(app.state.profileForm.value))
  const oldResume = JSON.parse(JSON.stringify(app.state.resumeForm.value))
  Object.assign(app.harness.profile, { major: 'AI 新专业', version: '8' })
  Object.assign(app.harness.resume, { skills: 'AI 新技能', version: '12' })
  app.harness.failResumeRead = true

  await app.state.parseResume({ id: 'file-1' })
  assert.deepEqual(app.state.profileForm.value, oldProfile)
  assert.deepEqual(app.state.resumeForm.value, oldResume)
  assert.equal(app.harness.successes.length, 0)
  assert.equal(app.harness.errors.at(-1), '解析已完成，但资料刷新失败；请重新加载后再继续编辑')
  assert.equal(app.state.displayPageError.value, '简历读取失败')
  assert.equal(app.state.lockProfile.value, true)
  assert.equal(app.state.lockResume.value, true)

  const patchCount = countRequests(app.harness, '/personal-space/profile')
  await app.state.saveProfile()
  assert.equal(countRequests(app.harness, '/personal-space/profile'), patchCount)

  app.harness.failResumeRead = false
  assert.equal(await app.state.loadAll(), true)
  assert.equal(app.state.profileForm.value.major, 'AI 新专业')
  assert.equal(app.state.resumeForm.value.skills, 'AI 新技能')
  assert.equal(app.state.lockProfile.value, false)
  assert.equal(app.state.lockResume.value, false)
})

test('resume deletion respects drafts and the shared operation lock', async t => {
  const app = setup()
  t.after(app.stop)
  await app.state.loadAll()

  app.state.resumeForm.value.personalIntro = '尚未保存的删除前草稿'
  app.state.deleteResume(0)
  assert.equal(app.state.showDeleteModal.value, false)
  assert.equal(app.harness.errors.at(-1), '“简历正文”有未保存的修改，请先保存或取消后再删除简历')

  app.state.resetResume()
  app.state.deleteResume(0)
  assert.equal(app.state.showDeleteModal.value, true)
  app.state.savingProfile.value = true
  await app.state.confirmDeleteResume()
  assert.equal(app.harness.requests.some(request => request.method === 'DELETE'), false)
  app.state.savingProfile.value = false
  await app.state.confirmDeleteResume()
  assert.equal(app.harness.requests.some(request => request.method === 'DELETE'), true)
  assert.equal(app.state.resumeFiles.value.length, 0)
})

test('personal-space change events wait for the active operation before reloading', async t => {
  const app = setup()
  t.after(app.stop)
  await app.state.loadAll()
  const initialProfileReads = countRequests(app.harness, '/personal-space/profile')

  app.state.parsingFileId.value = 'file-1'
  app.state.refreshChangedSpace()
  assert.equal(app.state.pendingSpaceRefresh.value, true)
  assert.equal(countRequests(app.harness, '/personal-space/profile'), initialProfileReads)
  await nextTick()

  app.state.parsingFileId.value = null
  await nextTick()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(app.state.operationBusy.value, false)
  assert.equal(app.state.pageLoading.value, false)
  assert.equal(app.state.pendingSpaceRefresh.value, false)
  assert.equal(countRequests(app.harness, '/personal-space/profile'), initialProfileReads + 1)
})
