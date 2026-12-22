import { ref } from 'vue';
import { logout as logoutFromServer } from '@/api/authApi';
import { duringLogout } from '@/api/axios';
import { useToast } from '@/composables/useToast';

const isLoggingOut = ref(false);

export function useLogout(authStore, router) {
  const { showToast } = useToast();

  const logout = async () => {
    if (isLoggingOut.value) return;
    isLoggingOut.value = true;

    try {
      await duringLogout(async (refreshUncertain) => {
        let serverSessionUncertain = refreshUncertain;
        try {
          await logoutFromServer();
        } catch {
          serverSessionUncertain = true;
        }

        authStore.logout();
        if (serverSessionUncertain) {
          showToast('warning', '이 기기에서 로그아웃했지만 서버 세션이 남아 있을 수 있어요. 공용 기기라면 브라우저의 쿠키를 삭제해 주세요.');
        }
        await router.push('/');
      });
    } finally {
      isLoggingOut.value = false;
    }
  };

  return { logout, isLoggingOut };
}
