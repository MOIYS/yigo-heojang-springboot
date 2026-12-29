import axios from 'axios'
import { useAuthStore } from '@/stores/authStore'
import { isGuestReadOnlyError, notifyGuestReadOnly } from './guestAccess'

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080',
  timeout: 30000,
  withCredentials: true,
  headers: {
    'Content-Type': 'application/json',
  },
})

let logoutInProgress = false
let logoutGeneration = 0

// 모든 API 요청에 Access Token 자동 첨부
api.interceptors.request.use(
    (config) => {
      const token = localStorage.getItem('token')
      config.logoutGeneration = logoutGeneration

      if (token) {
        config.headers.Authorization = `Bearer ${token}`
      }

      return config
    },
    (error) => {
      return Promise.reject(error)
    }
)

const refreshRetryDelays = [100, 200]
let refreshPromise = null

export const duringLogout = async (logout) => {
  logoutInProgress = true

  try {
    let refreshUncertain = false
    try {
      // 회전된 쿠키가 브라우저에 반영된 뒤 로그아웃 요청을 보낸다.
      await refreshPromise
    } catch (error) {
      refreshUncertain = error.response?.status !== 401 ||
          error.response.data?.code !== 'REFRESH_TOKEN_FAILED'
    }

    await logout(refreshUncertain)
  } finally {
    // 로그아웃 전에 보낸 요청의 401이 나중에 도착해도 재발급을 막는다.
    logoutGeneration += 1
    logoutInProgress = false
  }
}

const isRefreshBlocked = (config) =>
  logoutInProgress || config.logoutGeneration !== logoutGeneration

const refreshAccessToken = async () => {
  for (let attempt = 0; ; attempt += 1) {
    try {
      const response = await api.post('/api/auth/token')
      const newAccessToken = response.data?.data?.accessToken

      if (!newAccessToken) {
        throw new Error('Access Token 재발급 응답이 비어 있습니다.')
      }

      if (!logoutInProgress) {
        useAuthStore().setAccessToken(newAccessToken)
      }
      return
    } catch (error) {
      const isRotationConflict = error.response?.status === 409 &&
          error.response.data?.code === 'TOKEN_ALREADY_ROTATED'
      const retryDelay = refreshRetryDelays[attempt]

      if (logoutInProgress || !isRotationConflict || retryDelay === undefined) {
        throw error
      }

      await new Promise((resolve) => setTimeout(resolve, retryDelay))
      if (logoutInProgress) {
        throw error
      }
    }
  }
}

// 저장된 Access Token이 있을 때만 401 응답 시 재발급 후 원래 요청 재시도
api.interceptors.response.use(
    (response) => response,

    async (error) => {
      const originalRequest = error.config
      const status = error.response?.status
      if (isGuestReadOnlyError(error)) {
        notifyGuestReadOnly()
        return Promise.reject(error)
      }

      if (!originalRequest) {
        return Promise.reject(error)
      }

      const requestUrl = originalRequest.url || ''

      const isAuthRequest =
          requestUrl.includes('/api/auth/login') ||
          requestUrl.includes('/api/auth/guest-login') ||
          requestUrl.includes('/api/auth/token') ||
          requestUrl.includes('/api/auth/logout') ||
          requestUrl.includes('/api/auth/signup') ||
          requestUrl.includes('/api/terms')

      if (status !== 401 || originalRequest._retry || isAuthRequest ||
          isRefreshBlocked(originalRequest)) {
        return Promise.reject(error)
      }

      const storedToken = localStorage.getItem('token')
      if (!storedToken) {
        return Promise.reject(error)
      }

      originalRequest._retry = true

      if (!refreshPromise) {
        // 재발급이 끝난 뒤 도착한 401은 현재 토큰으로 다시 보낸다.
        if (originalRequest.headers.Authorization !== `Bearer ${storedToken}`) {
          return api(originalRequest)
        }

        refreshPromise = refreshAccessToken()
            .catch((refreshError) => {
              if (!logoutInProgress) {
                useAuthStore().logout()
                alert('로그인이 만료되었습니다. 다시 로그인해주세요.')
                window.location.href = '/auth/login'
              }
              throw refreshError
            })
            .finally(() => {
              refreshPromise = null
            })
      }

      await refreshPromise
      if (isRefreshBlocked(originalRequest)) {
        return Promise.reject(error)
      }
      return api(originalRequest)
    }
)

export default api
