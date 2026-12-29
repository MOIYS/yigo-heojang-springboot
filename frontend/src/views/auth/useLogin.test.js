import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { login, loginGuest } from '@/api/authApi'
import { useToast } from '@/composables/useToast'
import { useAuthStore } from '@/stores/authStore'
import { useLogin } from './useLogin'

vi.mock('@/api/authApi', () => ({ login: vi.fn(), loginGuest: vi.fn() }))

describe('로그인 화면의 로그인 처리', () => {
  const member = { memberId: 71, email: 'fixture@demo.invalid', name: '테스트', nickname: '테스트' }
  const accessToken = 'fixture-access-token'
  const response = { data: { data: { accessToken, member } } }
  let push
  let consoleSpies

  beforeEach(() => {
    const stored = new Map()
    vi.stubGlobal('localStorage', {
      getItem: (key) => stored.get(key) ?? null,
      setItem: (key, value) => stored.set(key, value),
      removeItem: (key) => stored.delete(key),
    })
    setActivePinia(createPinia())
    useToast().closeToast()
    push = vi.fn()
    consoleSpies = ['log', 'info', 'warn', 'error', 'debug'].map((method) =>
      vi.spyOn(console, method).mockImplementation(() => {}))
  })

  afterEach(() => {
    vi.restoreAllMocks()
    vi.resetAllMocks()
    vi.unstubAllGlobals()
  })

  it('게스트 로그인 성공 시 조회 전용 사용자로 저장하고 홈으로 이동한다', async () => {
    loginGuest.mockResolvedValue(response)
    await useLogin({ push }).submitGuestLogin()
    expect(loginGuest).toHaveBeenCalledWith()
    expect(useAuthStore().user).toEqual({ ...member, isGuest: true })
    expect(useAuthStore().token).toBe(accessToken)
    expect(push).toHaveBeenCalledWith('/home')
    consoleSpies.forEach((spy) => expect(spy).not.toHaveBeenCalled())
  })

  it('게스트 로그인 실패 시 안내를 표시하고 다시 시도할 수 있다', async () => {
    loginGuest.mockRejectedValue({ response: { status: 503, data: { message: '게스트 로그인 준비 중' } } })
    const { pending, submitGuestLogin } = useLogin({ push })
    await submitGuestLogin()
    expect(useToast().toast.value.message).toBe('게스트 로그인 준비 중')
    expect(useAuthStore().token).toBeNull()
    expect(push).not.toHaveBeenCalled()
    expect(pending.value).toBe(false)
  })

  it('게스트 로그인 처리 중에는 두 버튼의 추가 요청을 막는다', async () => {
    const { promise, resolve } = Promise.withResolvers()
    loginGuest.mockReturnValue(promise)
    const { pending, submitGuestLogin, submitLogin } = useLogin({ push })
    const first = submitGuestLogin()
    expect(pending.value).toBe(true)
    await submitGuestLogin()
    await submitLogin({ email: member.email, password: 'fixture-password' })
    expect(loginGuest).toHaveBeenCalledTimes(1)
    expect(login).not.toHaveBeenCalled()
    resolve(response)
    await first
    expect(pending.value).toBe(false)
  })

  it('일반 로그인 성공 응답이나 요청 정보가 들어 있는 실패 객체를 콘솔에 출력하지 않는다', async () => {
    const credentials = { email: member.email, password: 'fixture-password' }
    login.mockResolvedValueOnce(response).mockRejectedValueOnce({
      config: { data: JSON.stringify(credentials) }, response: { data: { message: '로그인 실패' } },
    })
    const { submitLogin } = useLogin({ push })
    await submitLogin(credentials)
    await submitLogin(credentials)
    expect(useAuthStore().user).toEqual(member)
    expect(useToast().toast.value.message).toBe('로그인 실패')
    consoleSpies.forEach((spy) => expect(spy).not.toHaveBeenCalled())
  })
})
