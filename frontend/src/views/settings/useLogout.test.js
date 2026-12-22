import { AxiosError } from 'axios'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import api from '@/api/axios'
import { useToast } from '@/composables/useToast'
import { useAuthStore } from '@/stores/authStore'
import { useLogout } from './useLogout'

const originalAdapter = api.defaults.adapter

describe('설정 로그아웃', () => {
  let authStore
  let router
  let toast

  beforeEach(() => {
    const storage = new Map([['token', 'old-token'], ['user', '{}']])
    vi.stubGlobal('localStorage', {
      getItem: (key) => storage.get(key) ?? null,
      setItem: (key, value) => storage.set(key, value),
      removeItem: (key) => storage.delete(key),
    })
    setActivePinia(createPinia())
    authStore = useAuthStore()
    router = {
      push: vi.fn(async () => {
        expect(localStorage.getItem('token')).toBeNull()
        expect(localStorage.getItem('user')).toBeNull()
      }),
    }
    toast = useToast().toast
  })

  afterEach(() => {
    api.defaults.adapter = originalAdapter
    useToast().closeToast()
    vi.unstubAllGlobals()
  })

  it('처리 중 여러 번 호출해도 서버에 로그아웃을 한 번 요청한다', async () => {
    const sent = Promise.withResolvers()
    const response = Promise.withResolvers()
    const adapter = vi.fn(() => {
      sent.resolve()
      return response.promise
    })
    api.defaults.adapter = adapter
    const { logout, isLoggingOut } = useLogout(authStore, router)
    const pending = logout()

    try {
      await sent.promise
      expect(isLoggingOut.value).toBe(true)
      await logout()
      await useLogout(authStore, router).logout()
      expect(adapter).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
        method: 'post', url: '/api/auth/logout', timeout: 5000,
      }))
      expect(localStorage.getItem('token')).toBe('old-token')
      expect(localStorage.getItem('user')).toBe('{}')
    } finally {
      response.resolve({ status: 200, data: { success: true } })
      await pending
    }

    expect(isLoggingOut.value).toBe(false)
    expect(authStore.token).toBeNull()
    expect(authStore.user).toBeNull()
    expect(router.push).toHaveBeenCalledExactlyOnceWith('/')
    expect(toast.value).toBeNull()
  })

  it.each([
    ['네트워크 오류', AxiosError.ERR_NETWORK],
    ['시간 초과', AxiosError.ECONNABORTED],
    ['500 응답', AxiosError.ERR_BAD_RESPONSE, 500],
  ])('%s에도 화면에서 로그아웃하고 서버 세션을 안내한다', async (_, code, status) => {
    api.defaults.adapter = async (config) => {
      const response = status ? { config, status } : undefined
      throw new AxiosError('로그아웃 실패', code, config, undefined, response)
    }
    const { logout, isLoggingOut } = useLogout(authStore, router)

    await logout()

    expect(isLoggingOut.value).toBe(false)
    expect(router.push).toHaveBeenCalledExactlyOnceWith('/')
    expect(toast.value).toMatchObject({
      type: 'warning',
      message: '이 기기에서 로그아웃했지만 서버 세션이 남아 있을 수 있어요. 공용 기기라면 브라우저의 쿠키를 삭제해 주세요.',
    })
  })
})
