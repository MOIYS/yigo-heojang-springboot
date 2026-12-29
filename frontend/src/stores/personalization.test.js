import { createPinia, setActivePinia } from 'pinia';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { getPersonalization, updatePersonalization } from '@/api/personalizationApi';
import { useAuthStore } from './authStore';
import { usePersonalizationStore } from './personalization';

vi.mock('@/api/personalizationApi', () => ({ getPersonalization: vi.fn(), updatePersonalization: vi.fn() }));

const catalog = (brands = ['스타벅스']) => ({
  groups: [{ children: [{ categoryId: 102, categoryCode: 'CAFE', selected: true, brands }] }],
});

describe('개인화 설정', () => {
  beforeEach(() => {
    const storage = new Map();
    vi.stubGlobal('localStorage', {
      getItem: key => storage.get(key) ?? null,
      setItem: (key, value) => storage.set(key, value),
      removeItem: key => storage.delete(key),
    });
    setActivePinia(createPinia());
  });

  afterEach(() => {
    vi.resetAllMocks();
    vi.unstubAllGlobals();
  });

  it('저장에 실패하거나 초안을 버려도 스토어의 카테고리와 브랜드는 그대로다', async () => {
    const store = usePersonalizationStore();
    getPersonalization.mockResolvedValue(catalog());
    await store.load();

    const draft = store.createDraft();
    draft[0].checked = false;
    draft[0].tags.splice(0, 1);
    expect(store.createDraft()[0]).toMatchObject({ checked: true, tags: ['스타벅스'] });
    expect(updatePersonalization).not.toHaveBeenCalled();

    updatePersonalization.mockRejectedValue(new Error('저장 실패'));
    await expect(store.save(draft)).rejects.toThrow('저장 실패');
    expect(store.getActiveCategories()).toMatchObject([{ id: 102, tags: ['스타벅스'] }]);
  });

  it('저장된 서버 값이 새로고침 후에도 카테고리 ID에 연결된다', async () => {
    const store = usePersonalizationStore();
    const draft = store.createDraft();
    draft[0].checked = true;
    draft[0].tags.push(' 스타벅스 ');
    updatePersonalization.mockResolvedValue(catalog());

    expect(await store.save(draft)).toBe(true);
    expect(updatePersonalization).toHaveBeenCalledWith({
      categoryIds: [102], brands: [{ categoryId: 102, brandName: ' 스타벅스 ' }],
    }, expect.any(AbortSignal));
    expect(store.getActiveCategories()).toMatchObject([{ id: 102, key: 'cafe', tags: ['스타벅스'] }]);

    setActivePinia(createPinia());
    const refreshed = usePersonalizationStore();
    getPersonalization.mockResolvedValue(catalog());
    await refreshed.load();
    expect(refreshed.getActiveCategories()).toMatchObject([{ id: 102, key: 'cafe', tags: ['스타벅스'] }]);
    expect(refreshed.categories.find(category => category.key === 'convenience')).toMatchObject({
      id: 201, checked: false, tags: [],
    });
  });

  it('로그아웃과 계정 전환 시 개인화를 초기화하고 이전 조회 결과는 반영하지 않는다', async () => {
    const store = usePersonalizationStore();
    const auth = useAuthStore();
    auth.setLogin('첫 토큰', { memberId: 1 });
    getPersonalization.mockResolvedValue(catalog());
    await store.load();
    auth.setAccessToken('재발급 토큰');
    expect(store.getActiveCategories()).toHaveLength(1);

    const oldRead = Promise.withResolvers();
    getPersonalization.mockReturnValueOnce(oldRead.promise);
    const pending = store.load();
    const [signal] = getPersonalization.mock.lastCall;
    auth.logout();
    expect(store.getActiveCategories()).toEqual([]);
    expect(signal.aborted).toBe(true);

    auth.setLogin('두 번째 토큰', { memberId: 2 });
    getPersonalization.mockResolvedValueOnce(catalog(['투썸플레이스']));
    await store.load();
    oldRead.resolve(catalog());
    await pending;
    expect(store.getActiveCategories()).toMatchObject([{ tags: ['투썸플레이스'] }]);
    auth.setLogin('세 번째 토큰', { memberId: 3 });
    expect(store.getActiveCategories()).toEqual([]);
  });

  it('계정 전환 전에 보낸 저장 응답은 새 계정의 설정에 반영하지 않는다', async () => {
    const store = usePersonalizationStore();
    const auth = useAuthStore();
    auth.setLogin('첫 토큰', { memberId: 1 });
    const oldSave = Promise.withResolvers();
    updatePersonalization.mockReturnValue(oldSave.promise);
    const pending = store.save(store.createDraft());
    const [, signal] = updatePersonalization.mock.lastCall;

    auth.setLogin('두 번째 토큰', { memberId: 2 });
    expect(signal.aborted).toBe(true);
    oldSave.resolve(catalog());

    expect(await pending).toBe(false);
    expect(store.getActiveCategories()).toEqual([]);
  });
});
