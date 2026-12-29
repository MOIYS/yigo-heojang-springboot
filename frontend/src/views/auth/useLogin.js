import { ref } from 'vue'
import { login, loginGuest } from '@/api/authApi'
import { useToast } from '@/composables/useToast'
import { useAuthStore } from '@/stores/authStore'

export function useLogin(router) {
  const authStore = useAuthStore()
  const { showToast } = useToast()
  const pending = ref(false)

  const submit = async (request, isGuest) => {
    if (pending.value) return
    pending.value = true
    try {
      const { data: { data: { accessToken, member } } } = await request()
      authStore.setLogin(accessToken, isGuest ? { ...member, isGuest: true } : member)
      await router.push('/home')
    } catch (error) {
      showToast('error', error.response?.data?.message || '서버와 연결할 수 없습니다.')
    } finally {
      pending.value = false
    }
  }

  return {
    pending,
    submitLogin: (credentials) => submit(() => login(credentials), false),
    submitGuestLogin: () => submit(loginGuest, true),
  }
}
