import axios from 'axios'
import { useAuthStore } from '@/stores/authStore'

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080',
  timeout: 30000,
  withCredentials: true,
  headers: {
    'Content-Type': 'application/json',
  },
})

// 모든 API 요청에 Access Token 자동 첨부
api.interceptors.request.use(
    (config) => {
      const token = localStorage.getItem('token')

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

const refreshAccessToken = async () => {
  for (let attempt = 0; ; attempt += 1) {
    try {
      const response = await api.post('/api/auth/token')
      const newAccessToken = response.data?.data?.accessToken

      if (!newAccessToken) {
        throw new Error('Access Token 재발급 응답이 비어 있습니다.')
      }

      useAuthStore().setAccessToken(newAccessToken)
      return
    } catch (error) {
      const isRotationConflict = error.response?.status === 409 &&
          error.response.data?.code === 'TOKEN_ALREADY_ROTATED'
      const retryDelay = refreshRetryDelays[attempt]

      if (!isRotationConflict || retryDelay === undefined) {
        throw error
      }

      await new Promise((resolve) => setTimeout(resolve, retryDelay))
    }
  }
}

// 401 발생 시 Access Token 재발급 후 원래 요청 재시도
api.interceptors.response.use(
    (response) => response,

    async (error) => {
      const originalRequest = error.config
      const status = error.response?.status

      if (!originalRequest) {
        return Promise.reject(error)
      }

      const requestUrl = originalRequest.url || ''

      const isAuthRequest =
          requestUrl.includes('/api/auth/login') ||
          requestUrl.includes('/api/auth/token') ||
          requestUrl.includes('/api/auth/logout') ||
          requestUrl.includes('/api/auth/signup') ||
          requestUrl.includes('/api/terms')

      if (status !== 401 || originalRequest._retry || isAuthRequest) {
        return Promise.reject(error)
      }

      originalRequest._retry = true

      if (!refreshPromise) {
        const storedToken = localStorage.getItem('token')

        // 재발급이 끝난 뒤 도착한 401은 현재 토큰으로 다시 보낸다.
        if (storedToken && originalRequest.headers.Authorization !== `Bearer ${storedToken}`) {
          return api(originalRequest)
        }

        refreshPromise = refreshAccessToken()
            .catch((refreshError) => {
              useAuthStore().logout()
              alert('로그인이 만료되었습니다. 다시 로그인해주세요.')
              window.location.href = '/auth/login'
              throw refreshError
            })
            .finally(() => {
              refreshPromise = null
            })
      }

      await refreshPromise
      return api(originalRequest)
    }
)

export default api
