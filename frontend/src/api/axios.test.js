import { AxiosError } from 'axios'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useToast } from '@/composables/useToast'
import { useAuthStore } from '@/stores/authStore'
import { useLogout } from '@/views/settings/useLogout'
import api from './axios'

const tokenUrl = '/api/auth/token'
const originalAdapter = api.defaults.adapter

describe('API 기본 주소', () => {
  afterEach(() => {
    vi.unstubAllEnvs()
    vi.resetModules()
  })

  it.each([
    ['미설정', undefined, 'http://localhost:8080/api/terms'],
    ['빈 값', '', '/api/terms'],
  ])('%s이면 기대한 주소를 사용한다', async (_, baseURL, expected) => {
    vi.stubEnv('VITE_API_BASE_URL', baseURL)
    vi.resetModules()

    const { default: client } = await import('./axios')
    expect(client.getUri({ url: '/api/terms' })).toBe(expected)
  })
})

const respond = async (config, status, data) => {
  const response = { config, status, data }

  if (status >= 400) {
    throw new AxiosError('요청 실패', AxiosError.ERR_BAD_REQUEST, config, undefined, response)
  }

  return response
}

const respondWithToken = (config) => respond(config, 200, {
  success: true,
  code: 'SUCCESS',
  data: { accessToken: 'new-token' },
})

const failWith = (config, status, code) => respond(config, status, {
  success: false,
  code,
  data: null,
})

const mockRequests = (refresh, expired = (config) => failWith(config, 401, 'UNAUTHORIZED')) => {
  const adapter = vi.fn((config) => {
    if (config.url === tokenUrl) {
      return refresh(config)
    }

    if (config.headers.Authorization === 'Bearer new-token') {
      return respond(config, 200, { url: config.url })
    }

    return expired(config)
  })
  api.defaults.adapter = adapter
  return adapter
}

describe('Access Token 재발급', () => {
  let authStore
  let navigate

  beforeEach(() => {
    const storage = new Map([['token', 'old-token']])
    vi.stubGlobal('localStorage', {
      getItem: (key) => storage.get(key) ?? null,
      setItem: (key, value) => storage.set(key, value),
      removeItem: (key) => storage.delete(key),
    })
    navigate = vi.fn()
    vi.stubGlobal('window', {
      location: {
        set href(path) {
          navigate(path)
        },
      },
    })
    vi.stubGlobal('alert', vi.fn())
    vi.useFakeTimers()

    setActivePinia(createPinia())
    authStore = useAuthStore()
    vi.spyOn(authStore, 'setAccessToken')
    vi.spyOn(authStore, 'logout')
  })

  afterEach(() => {
    api.defaults.adapter = originalAdapter
    vi.restoreAllMocks()
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('저장된 토큰이 없으면 재발급 없이 원래 401을 반환한다', async () => {
    localStorage.removeItem('token')
    const originalError = new AxiosError('요청 실패', AxiosError.ERR_BAD_REQUEST)
    const refresh = vi.fn(respondWithToken)
    const adapter = mockRequests(refresh, async (config) => {
      originalError.config = config
      originalError.response = { status: 401 }
      throw originalError
    })

    await expect(api.get('/protected')).rejects.toBe(originalError)

    expect(adapter).toHaveBeenCalledTimes(1)
    expect(refresh).not.toHaveBeenCalled()
    expect(originalError.config._retry).toBeUndefined()
    expect(localStorage.getItem('token')).toBeNull()
    expect(authStore.setAccessToken).not.toHaveBeenCalled()
    expect(authStore.logout).not.toHaveBeenCalled()
    expect(alert).not.toHaveBeenCalled()
    expect(navigate).not.toHaveBeenCalled()
  })

  it('게스트 로그인 요청의 401은 기존 세션 재발급을 시작하지 않는다', async () => {
    const refresh = vi.fn(respondWithToken)
    const adapter = mockRequests(refresh)
    await expect(api.post('/api/auth/guest-login')).rejects.toMatchObject({ response: { status: 401 } })
    expect(adapter).toHaveBeenCalledTimes(1)
    expect(refresh).not.toHaveBeenCalled()
  })

  it('게스트 변경 거부는 공통 토스트 한 건으로 표시하고 실패를 호출자에 전달한다', async () => {
    const { toast, closeToast } = useToast()
    closeToast()
    const adapter = vi.fn((config) => failWith(config, 403, 'GUEST_READ_ONLY'))
    api.defaults.adapter = adapter
    try {
      await expect(api.patch('/api/members/me', {})).rejects.toMatchObject({ response: { status: 403 } })
      const notice = toast.value
      expect(notice).toMatchObject({ type: 'warning', message: '게스트는 조회만 가능합니다.' })
      await expect(api.delete('/api/user-cards/1')).rejects.toMatchObject({ response: { status: 403 } })
      expect(toast.value).toBe(notice)
      expect(adapter.mock.calls.map(([config]) => config.url)).toEqual(['/api/members/me', '/api/user-cards/1'])
    } finally {
      closeToast()
    }
  })

  it('동시에 401을 받은 요청들은 한 번 재발급한 토큰으로 모두 성공한다', async () => {
    const gate = Promise.withResolvers()
    const refresh = vi.fn(async (config) => {
      await gate.promise
      return respondWithToken(config)
    })
    const adapter = mockRequests(refresh)
    const urls = ['/first', '/second', '/third']
    const requests = Promise.all(urls.map((url) => api.get(url)))

    await vi.advanceTimersByTimeAsync(0)
    expect(refresh).toHaveBeenCalledTimes(1)
    gate.resolve()

    expect((await requests).map(({ data }) => data.url)).toEqual(urls)
    for (const url of urls) {
      const calls = adapter.mock.calls.filter(([config]) => config.url === url)
      expect(calls.map(([config]) => config.headers.Authorization)).toEqual([
        'Bearer old-token',
        'Bearer new-token',
      ])
    }
    expect(refresh).toHaveBeenCalledTimes(1)
    expect(authStore.setAccessToken).toHaveBeenCalledExactlyOnceWith('new-token')
  })

  it('409 경합 후 100ms가 지나면 재시도한 재발급으로 원 요청이 성공한다', async () => {
    const refresh = vi.fn(respondWithToken)
        .mockImplementationOnce((config) => failWith(config, 409, 'TOKEN_ALREADY_ROTATED'))
    mockRequests(refresh)

    const request = api.get('/protected')
    await vi.advanceTimersByTimeAsync(99)
    expect(refresh).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(1)
    await expect(request).resolves.toMatchObject({ status: 200 })
    expect(refresh).toHaveBeenCalledTimes(2)
    expect(authStore.logout).not.toHaveBeenCalled()
  })

  it('409 경합이 계속되면 총 세 번 호출하고 로그인 화면으로 이동한다', async () => {
    const refresh = vi.fn((config) => failWith(config, 409, 'TOKEN_ALREADY_ROTATED'))
    mockRequests(refresh)

    const rejection = expect(api.get('/protected')).rejects.toMatchObject({
      response: { status: 409, data: { code: 'TOKEN_ALREADY_ROTATED' } },
    })
    await vi.advanceTimersByTimeAsync(299)
    expect(refresh).toHaveBeenCalledTimes(2)

    await vi.advanceTimersByTimeAsync(1)
    await rejection
    await vi.runAllTimersAsync()
    expect(refresh).toHaveBeenCalledTimes(3)
    expect(authStore.logout).toHaveBeenCalledTimes(1)
    expect(navigate).toHaveBeenCalledExactlyOnceWith('/auth/login')
  })

  it.each([
    { order: '재발급 응답 전', releaseBeforeRefresh: true },
    { order: '재발급 응답 후', releaseBeforeRefresh: false },
  ])('다른 원 요청의 401이 $order 도착해도 최신 토큰을 유지한다', async ({ releaseBeforeRefresh }) => {
    const refreshGate = Promise.withResolvers()
    const originalGate = Promise.withResolvers()
    const firstReplayGate = Promise.withResolvers()
    const refresh = vi.fn(async (config) => {
      await refreshGate.promise
      return respondWithToken(config)
    })
    api.defaults.adapter = async (config) => {
      if (config.url === tokenUrl) {
        return refresh(config)
      }
      if (config.headers.Authorization === 'Bearer new-token') {
        if (releaseBeforeRefresh && config.url === '/first') {
          await firstReplayGate.promise
        }
        return respond(config, 200, { url: config.url })
      }
      if (config.url === '/delayed') {
        await originalGate.promise
      }
      return failWith(config, 401, 'UNAUTHORIZED')
    }
    const first = api.get('/first')
    const delayed = api.get('/delayed')

    await vi.advanceTimersByTimeAsync(0)
    if (releaseBeforeRefresh) {
      originalGate.resolve()
      await vi.advanceTimersByTimeAsync(0)
      refreshGate.resolve()
      await expect(delayed).resolves.toMatchObject({ status: 200 })
      firstReplayGate.resolve()
      await expect(first).resolves.toMatchObject({ status: 200 })
    } else {
      refreshGate.resolve()
      await expect(first).resolves.toMatchObject({ status: 200 })
      originalGate.resolve()
      await expect(delayed).resolves.toMatchObject({ status: 200 })
    }

    expect(refresh).toHaveBeenCalledTimes(1)
    expect(localStorage.getItem('token')).toBe('new-token')
    expect(authStore.token).toBe('new-token')
  })

  it('재발급이 401로 실패하면 모든 대기 요청이 같은 오류로 종료된다', async () => {
    const gate = Promise.withResolvers()
    const refresh = vi.fn(async (config) => {
      await gate.promise
      return failWith(config, 401, 'REFRESH_TOKEN_FAILED')
    })
    mockRequests(refresh)
    const requests = Promise.allSettled(['/first', '/second', '/third'].map((url) => api.get(url)))

    await vi.advanceTimersByTimeAsync(0)
    gate.resolve()
    const results = await requests

    expect(results).toHaveLength(3)
    for (const result of results) {
      expect(result).toMatchObject({
        status: 'rejected',
        reason: { response: { status: 401, data: { code: 'REFRESH_TOKEN_FAILED' } } },
      })
      expect(result.reason).toBe(results[0].reason)
    }
    expect(refresh).toHaveBeenCalledTimes(1)
    expect(authStore.logout).toHaveBeenCalledTimes(1)
    expect(alert).toHaveBeenCalledExactlyOnceWith('로그인이 만료되었습니다. 다시 로그인해주세요.')
    expect(navigate).toHaveBeenCalledExactlyOnceWith('/auth/login')
  })

  it('토큰 경합 코드가 없는 409는 재발급을 재시도하지 않는다', async () => {
    const refresh = vi.fn((config) => failWith(config, 409, 'OTHER_CONFLICT'))
    mockRequests(refresh)

    const rejection = expect(api.get('/protected')).rejects.toMatchObject({
      response: { status: 409, data: { code: 'OTHER_CONFLICT' } },
    })
    await vi.runAllTimersAsync()
    await rejection

    expect(refresh).toHaveBeenCalledTimes(1)
  })

  it.each([tokenUrl, '/api/auth/login', '/api/auth/logout', '/api/auth/signup', '/api/terms'])(
    '%s의 401은 재발급을 시작하지 않는다',
    async (url) => {
      const adapter = vi.fn((config) => failWith(config, 401, 'UNAUTHORIZED'))
      api.defaults.adapter = adapter

      await expect(api.request({ url })).rejects.toMatchObject({ response: { status: 401 } })
      expect(adapter).toHaveBeenCalledTimes(1)
      expect(authStore.logout).not.toHaveBeenCalled()
    },
  )

  describe('설정 로그아웃과 재발급 경합', () => {
    let router

    beforeEach(() => {
      router = { push: vi.fn() }
    })

    afterEach(() => {
      useToast().closeToast()
    })

    it('진행 중인 재발급 응답을 받은 뒤 서버에 로그아웃을 요청한다', async () => {
      const refreshGate = Promise.withResolvers()
      const logoutUrl = '/api/auth/logout'
      const adapter = vi.fn(async (config) => {
        if (config.url === tokenUrl) {
          await refreshGate.promise
          return respondWithToken(config)
        }
        if (config.url === logoutUrl) {
          return respond(config, 200, { success: true })
        }
        return failWith(config, 401, 'UNAUTHORIZED')
      })
      api.defaults.adapter = adapter
      const protectedRequest = expect(api.get('/protected')).rejects.toMatchObject({
        response: { status: 401 },
      })
      await vi.advanceTimersByTimeAsync(0)

      const pending = useLogout(authStore, router).logout()
      await vi.advanceTimersByTimeAsync(0)
      expect(adapter.mock.calls.map(([config]) => config.url)).toEqual(['/protected', tokenUrl])

      refreshGate.resolve()
      await pending
      await protectedRequest
      expect(adapter.mock.calls.map(([config]) => config.url)).toEqual([
        '/protected', tokenUrl, logoutUrl,
      ])
      expect(authStore.setAccessToken).not.toHaveBeenCalled()
      expect(localStorage.getItem('token')).toBeNull()
      expect(router.push).toHaveBeenCalledExactlyOnceWith('/')
      expect(useToast().toast.value).toBeNull()
    })

    it('로그아웃 중과 직후에 도착한 이전 요청의 401은 재발급을 시작하지 않는다', async () => {
      const logoutGate = Promise.withResolvers()
      const duringGate = Promise.withResolvers()
      const afterGate = Promise.withResolvers()
      const refresh = vi.fn(respondWithToken)
      mockRequests(refresh, async (config) => {
        if (config.url === '/api/auth/logout') {
          await logoutGate.promise
          return respond(config, 200, { success: true })
        }
        await (config.url === '/during' ? duringGate.promise : afterGate.promise)
        return failWith(config, 401, 'UNAUTHORIZED')
      })
      const during = expect(api.get('/during')).rejects.toMatchObject({ response: { status: 401 } })
      const after = expect(api.get('/after')).rejects.toMatchObject({ response: { status: 401 } })
      await vi.advanceTimersByTimeAsync(0)

      const pending = useLogout(authStore, router).logout()
      duringGate.resolve()
      await during
      logoutGate.resolve()
      await pending
      afterGate.resolve()
      await after

      expect(refresh).not.toHaveBeenCalled()
      expect(authStore.setAccessToken).not.toHaveBeenCalled()
      expect(localStorage.getItem('token')).toBeNull()
      expect(navigate).not.toHaveBeenCalled()
    })

    it.each([
      ['갱신 거부', (config) => failWith(config, 401, 'REFRESH_TOKEN_FAILED'), false],
      ['응답 시간 초과', (config) => {
        throw new AxiosError('재발급 응답 시간 초과', AxiosError.ECONNABORTED, config)
      }, true],
      ['회전 충돌', (config) => failWith(config, 409, 'TOKEN_ALREADY_ROTATED'), true],
    ])('재발급 %s 뒤에도 설정 로그아웃을 완료한다', async (_, fail, warns) => {
      const refreshGate = Promise.withResolvers()
      const refresh = vi.fn(async (config) => {
        await refreshGate.promise
        return fail(config)
      })
      const adapter = mockRequests(refresh, (config) =>
        config.url === '/api/auth/logout'
          ? respond(config, 200, { success: true })
          : failWith(config, 401, 'UNAUTHORIZED'),
      )
      const protectedRequest = expect(api.get('/protected')).rejects.toBeInstanceOf(AxiosError)
      await vi.advanceTimersByTimeAsync(0)

      const pending = useLogout(authStore, router).logout()
      refreshGate.resolve()
      await pending
      await protectedRequest
      await vi.runAllTimersAsync()

      expect(refresh).toHaveBeenCalledTimes(1)
      expect(adapter.mock.calls.at(-1)[0].url).toBe('/api/auth/logout')
      expect(authStore.setAccessToken).not.toHaveBeenCalled()
      expect(localStorage.getItem('token')).toBeNull()
      expect(authStore.logout).toHaveBeenCalledTimes(1)
      expect(router.push).toHaveBeenCalledExactlyOnceWith('/')
      expect(alert).not.toHaveBeenCalled()
      expect(navigate).not.toHaveBeenCalled()
      expect(useToast().toast.value?.type).toBe(warns ? 'warning' : undefined)
    })
  })
})
