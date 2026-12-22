import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import router from './index'

vi.mock('vue-router', async (importOriginal) => {
  const vueRouter = await importOriginal()
  return { ...vueRouter, createWebHistory: vueRouter.createMemoryHistory }
})

const publicPaths = [
  '/auth/terms',
  '/auth/signup',
  '/auth/login',
  '/auth/password-change',
  '/onboarding',
  '/home',
  '/cards',
  '/payment',
  '/payment/recommend',
  '/points',
  '/notifications',
  '/settings',
]

const protectedPaths = [
  '/ai/chat',
  '/cards/:id',
  '/cards/register',
  '/benefits/:id',
  '/payments/qr',
  '/transactions',
  '/transactions/:id',
  '/points/financial/:id',
  '/memberships/register',
  '/memberships/:id',
  '/settings/profile',
  '/settings/account',
  '/settings/security/password',
  '/settings/notifications',
  '/settings/personalization',
  '/settings/withdrawal',
]

describe('화면 접근 가드', () => {
  let storage

  beforeEach(async () => {
    storage = new Map()
    vi.stubGlobal('localStorage', { getItem: (key) => storage.get(key) ?? null })
    await router.replace('/home')
  })

  afterEach(() => vi.unstubAllGlobals())

  it('공개·보호 경로의 합이 리다이렉트를 제외한 등록 경로 전체와 일치한다', () => {
    const registeredPaths = router.getRoutes()
      .filter((route) => !route.redirect)
      .map((route) => route.path)

    expect([...publicPaths, ...protectedPaths].sort()).toEqual(registeredPaths.sort())
  })

  it.each(publicPaths)('토큰 없이 %s에 진입할 수 있다', async (path) => {
    // 초기 경로와 같은 /home도 실제 이동으로 검사한다.
    await router.push({ path, force: true })

    expect(router.currentRoute.value.path).toBe(path)
  })

  it.each(protectedPaths)('토큰 없이 %s에 진입하면 로그인 화면으로 이동한다', async (pattern) => {
    await router.push(pattern.replace(':id', '1'))

    expect(router.currentRoute.value.path).toBe('/auth/login')
  })

  it.each(protectedPaths)('저장된 토큰이 있으면 %s에 진입할 수 있다', async (pattern) => {
    storage.set('token', 'access-token')
    const path = pattern.replace(':id', '1')

    await router.push(path)

    expect(router.currentRoute.value.path).toBe(path)
  })

  it.each(['/', '/unknown-page'])('%s는 비로그인 상태에서도 홈으로 이동한다', async (path) => {
    await router.replace('/auth/terms')
    await router.push(path)

    expect(router.currentRoute.value.path).toBe('/home')
  })
})
