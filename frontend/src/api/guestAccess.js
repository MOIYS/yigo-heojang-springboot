import { useToast } from '@/composables/useToast'

const readOnlyMessage = '게스트는 조회만 가능합니다.'

export const isGuestReadOnlyError = (error) =>
  error?.response?.status === 403 && error.response?.data?.code === 'GUEST_READ_ONLY'

export const notifyGuestReadOnly = () => {
  const { toast, showToast } = useToast()
  if (toast.value?.message !== readOnlyMessage) {
    showToast('warning', readOnlyMessage)
  }
}

export const blockGuestAction = (user) => {
  if (!user?.isGuest) return false
  notifyGuestReadOnly()
  return true
}
