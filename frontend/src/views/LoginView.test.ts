import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import LoginView from './LoginView.vue'

const { state, studentLogin, teacherLogin, kakaoLoginUrl, loadCurrentUser, ensureActiveAcademy,
  clearCredential, push, messages } = vi.hoisted(() => ({
  state: { native: false, consentRequired: false, query: {} as Record<string, string> },
  studentLogin: vi.fn(), teacherLogin: vi.fn(), kakaoLoginUrl: vi.fn(),
  loadCurrentUser: vi.fn(), ensureActiveAcademy: vi.fn(), clearCredential: vi.fn(), push: vi.fn(),
  messages: { success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() },
}))

vi.mock('@/api/client', () => ({ authAPI: { studentLogin, teacherLogin, kakaoLoginUrl } }))
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({
  loadCurrentUser, ensureActiveAcademy,
  get studentConsentRequired() { return state.consentRequired },
}) }))
vi.mock('@/utils/platform', () => ({ isNativeApp: () => state.native }))
vi.mock('@/utils/credentialStore', () => ({ clearCredential }))
vi.mock('vue-router', () => ({ useRouter: () => ({ push }), useRoute: () => ({ query: state.query }) }))
vi.mock('element-plus', async importOriginal => ({
  ...await importOriginal<typeof import('element-plus')>(), ElMessage: messages,
}))

const views: ReturnType<typeof mount>[] = []
async function mountView() {
  const wrapper = mount(LoginView, { global: { plugins: [ElementPlus] } })
  views.push(wrapper)
  await flushPromises()
  return wrapper
}

async function fillStudent(wrapper: Awaited<ReturnType<typeof mountView>>) {
  await wrapper.get('#student-id').setValue('123')
  await wrapper.get('#student-pin').setValue('1234')
}

describe('LoginView existing-account-first layout', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    state.native = false
    state.consentRequired = false
    state.query = {}
    studentLogin.mockResolvedValue({ data: { userId: 123 } })
    teacherLogin.mockResolvedValue({ data: { userId: 45 } })
    loadCurrentUser.mockResolvedValue({})
    ensureActiveAcademy.mockResolvedValue(undefined)
    clearCredential.mockResolvedValue(undefined)
    push.mockResolvedValue(undefined)
    kakaoLoginUrl.mockImplementation(persona => `/api/auth/kakao/login?persona=${persona}`)
  })

  afterEach(() => {
    for (const wrapper of views.splice(0)) wrapper.unmount()
  })

  it('shows the student ID/PIN form before Kakao and keeps all three roles explicit', async () => {
    const wrapper = await mountView()
    expect(wrapper.findAll('.login-role').map(button => button.text())).toEqual(['학생', '학부모', '선생님'])
    expect(wrapper.get('.login-role').attributes('aria-pressed')).toBe('true')
    const form = wrapper.get('form').element
    const kakao = wrapper.get('.kakao-login-button').element
    expect(form.compareDocumentPosition(kakao) & Node.DOCUMENT_POSITION_FOLLOWING).not.toBe(0)
    expect(wrapper.get('.kakao-login-button').attributes('href')).toBe('/api/auth/kakao/login?persona=student')
    expect(wrapper.text()).toContain('처음 연결할 때는 학생 ID와 PIN이 필요해요.')
    expect(wrapper.get('label[for="student-id"]').text()).toBe('학생 ID')
    expect(wrapper.get('#student-pin').attributes('maxlength')).toBe('4')
    expect(clearCredential).not.toHaveBeenCalled()
  })

  it('validates the existing student credentials before calling the API', async () => {
    const wrapper = await mountView()
    await wrapper.get('form').trigger('submit')
    expect(messages.error).toHaveBeenLastCalledWith('학생 ID를 입력해주세요')
    await wrapper.get('#student-id').setValue('123')
    await wrapper.get('form').trigger('submit')
    expect(messages.error).toHaveBeenLastCalledWith('PIN을 입력해주세요')
    expect(studentLogin).not.toHaveBeenCalled()
  })

  it.each([
    { consentRequired: false, destination: '/student/dashboard' },
    { consentRequired: true, destination: '/student/consent' },
  ])('preserves the student login and consent destination: $destination', async ({ consentRequired, destination }) => {
    state.consentRequired = consentRequired
    const wrapper = await mountView()
    await fillStudent(wrapper)
    await wrapper.get('input[type="checkbox"]').setValue(true)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(studentLogin).toHaveBeenCalledExactlyOnceWith(123, '1234', true)
    expect(loadCurrentUser).toHaveBeenCalledOnce()
    expect(ensureActiveAcademy).not.toHaveBeenCalled()
    expect(push).toHaveBeenCalledExactlyOnceWith(destination)
  })

  it('preserves student API error messages without navigating', async () => {
    studentLogin.mockRejectedValue({ isAxiosError: true, response: { data: { message: 'PIN이 올바르지 않습니다.' } } })
    const wrapper = await mountView()
    await fillStudent(wrapper)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(messages.error).toHaveBeenCalledWith('PIN이 올바르지 않습니다.')
    expect(push).not.toHaveBeenCalled()
    expect(wrapper.get('button[type="submit"]').attributes('disabled')).toBeUndefined()
  })

  it.each([
    new Error('offline'),
    { isAxiosError: true, response: { data: { message: '' } } },
    { isAxiosError: true, response: { data: { message: { unexpected: true } } } },
  ])('uses the existing fallback for a missing or invalid error message: %j', async error => {
    studentLogin.mockRejectedValue(error)
    const wrapper = await mountView()
    await fillStudent(wrapper)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(messages.error).toHaveBeenCalledWith('로그인에 실패했습니다')
    expect(push).not.toHaveBeenCalled()
  })

  it('keeps teacher ID/PIN login, academy selection and Kakao connection guidance', async () => {
    const wrapper = await mountView()
    await wrapper.get('.login-role:nth-child(3)').trigger('click')
    expect(wrapper.find('#student-id').exists()).toBe(false)
    expect(wrapper.get('#teacher-pin').attributes('maxlength')).toBe('6')
    expect(wrapper.get('.kakao-login-button').attributes('href')).toBe('/api/auth/kakao/login?persona=teacher')
    expect(wrapper.text()).toContain('설정에서 카카오를 연결해 주세요.')
    await wrapper.get('#teacher-id').setValue('teacher-one')
    await wrapper.get('#teacher-pin').setValue('123456')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(teacherLogin).toHaveBeenCalledExactlyOnceWith('teacher-one', '123456', false)
    expect(loadCurrentUser).toHaveBeenCalledOnce()
    expect(ensureActiveAcademy).toHaveBeenCalledOnce()
    expect(push).toHaveBeenCalledWith('/')
    expect(studentLogin).not.toHaveBeenCalled()
  })

  it('does not call teacher login with missing ID or PIN', async () => {
    const wrapper = await mountView()
    await wrapper.get('.login-role:nth-child(3)').trigger('click')
    await wrapper.get('form').trigger('submit')
    expect(messages.error).toHaveBeenLastCalledWith('아이디를 입력해주세요')
    await wrapper.get('#teacher-id').setValue('teacher-one')
    await wrapper.get('form').trigger('submit')
    expect(messages.error).toHaveBeenLastCalledWith('PIN을 입력해주세요')
    expect(teacherLogin).not.toHaveBeenCalled()
  })

  it('preserves teacher login failures without choosing an academy or navigating', async () => {
    teacherLogin.mockRejectedValue({ isAxiosError: true, response: { data: { message: '로그인이 잠겼습니다.' } } })
    const wrapper = await mountView()
    await wrapper.get('.login-role:nth-child(3)').trigger('click')
    await wrapper.get('#teacher-id').setValue('teacher-one')
    await wrapper.get('#teacher-pin').setValue('123456')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(messages.error).toHaveBeenCalledWith('로그인이 잠겼습니다.')
    expect(ensureActiveAcademy).not.toHaveBeenCalled()
    expect(push).not.toHaveBeenCalled()
  })

  it('shows only Kakao and the teacher invitation guidance for guardians', async () => {
    const wrapper = await mountView()
    await wrapper.get('.login-role:nth-child(2)').trigger('click')
    expect(wrapper.find('form').exists()).toBe(false)
    expect(wrapper.find('input').exists()).toBe(false)
    expect(wrapper.find('.login-divider').exists()).toBe(false)
    expect(wrapper.get('.kakao-login-button').attributes('href')).toBe('/api/auth/kakao/login?persona=guardian')
    expect(wrapper.text()).toContain('선생님이 보낸 초대 링크에서 시작해 주세요.')
    expect(studentLogin).not.toHaveBeenCalled()
    expect(teacherLogin).not.toHaveBeenCalled()
  })

  it('keeps each role’s typed credentials separate while switching roles', async () => {
    const wrapper = await mountView()
    await fillStudent(wrapper)
    await wrapper.get('.login-role:nth-child(3)').trigger('click')
    expect(wrapper.get<HTMLInputElement>('#teacher-id').element.value).toBe('')
    await wrapper.get('#teacher-id').setValue('teacher-one')
    await wrapper.get('.login-role:nth-child(1)').trigger('click')
    expect(wrapper.get<HTMLInputElement>('#student-id').element.value).toBe('123')
    expect(wrapper.get<HTMLInputElement>('#student-pin').element.value).toBe('1234')
  })

  it.each([
    { kakao: 'unlinked', reason: '' },
    { kakao: 'error', reason: 'KAKAO_NOT_LINKED' },
  ])('directs an unlinked teacher back to existing login: $kakao/$reason', async ({ kakao, reason }) => {
    state.query = { kakao, reason }
    const wrapper = await mountView()
    expect(wrapper.find('#teacher-id').exists()).toBe(true)
    expect(messages.warning).toHaveBeenCalledWith(expect.stringContaining('기존 선생님 계정'))
    expect(teacherLogin).not.toHaveBeenCalled()
  })

  it('retains the guardian invitation-required callback', async () => {
    state.query = { kakao: 'error', reason: 'GUARDIAN_INVITE_REQUIRED' }
    const wrapper = await mountView()
    expect(wrapper.find('form').exists()).toBe(false)
    expect(wrapper.get('.kakao-login-button').attributes('href')).toContain('persona=guardian')
    expect(messages.warning).toHaveBeenCalledWith(expect.stringContaining('초대 링크'))
  })

  it.each([
    { kakao: 'cancelled', message: 'info' as const },
    { kakao: 'error', message: 'error' as const },
  ])('retains Kakao callback messages without logging in: $kakao', async ({ kakao, message }) => {
    state.query = { kakao }
    await mountView()
    expect(messages[message]).toHaveBeenCalledOnce()
    expect(studentLogin).not.toHaveBeenCalled()
    expect(teacherLogin).not.toHaveBeenCalled()
    expect(push).not.toHaveBeenCalled()
  })

  it.each<Record<string, string>>([{}, { kakao: 'unlinked' }, { kakao: 'error', reason: 'GUARDIAN_INVITE_REQUIRED' }])(
    'keeps the native app student-only even with a web callback: %j', async query => {
      state.native = true
      state.query = query
      const wrapper = await mountView()
      expect(wrapper.find('.login-roles').exists()).toBe(false)
      expect(wrapper.find('.kakao-login-button').exists()).toBe(false)
      expect(wrapper.find('#teacher-id').exists()).toBe(false)
      expect(wrapper.find('#student-id').exists()).toBe(true)
      expect(wrapper.get<HTMLInputElement>('input[type="checkbox"]').element.checked).toBe(true)
      expect(messages.warning).not.toHaveBeenCalled()
      await flushPromises()
      expect(clearCredential).toHaveBeenCalledOnce()
    },
  )

  it('blocks duplicate student submission and role changes while login is pending', async () => {
    let finish: ((result: { data: { userId: number } }) => void) | undefined
    studentLogin.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const wrapper = await mountView()
    await fillStudent(wrapper)
    await wrapper.get('form').trigger('submit')
    await wrapper.get('form').trigger('submit')
    expect(studentLogin).toHaveBeenCalledOnce()
    expect(wrapper.get('.login-role:nth-child(3)').attributes('disabled')).toBeDefined()
    if (!finish) throw new Error('Student login did not start')
    finish({ data: { userId: 123 } })
    await flushPromises()
  })

  it('keeps the privacy policy accessible without authentication', async () => {
    const wrapper = await mountView()
    await wrapper.get('.login-policy').trigger('click')
    expect(push).toHaveBeenCalledWith('/privacy')
  })
})
