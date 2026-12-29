import { defineStore } from 'pinia';
import { ref } from 'vue';
import { getPersonalization, updatePersonalization } from '@/api/personalizationApi';

export const usePersonalizationStore = defineStore(
  'personalization',
  () => {
    // 개인화 카테고리 설정 (현장 결제 기준)
    const defaultCategories = () => [
      {
        id: 102,
        key: 'cafe',
        label: '카페',
        checked: false,
        tags: [],
        inputTag: '',
      },
      {
        id: 201,
        key: 'convenience',
        label: '편의점',
        checked: false,
        tags: [],
        inputTag: '',
      },
      {
        id: 101,
        key: 'food',
        label: '음식점',
        checked: false,
        tags: [],
        inputTag: '',
      },
      {
        id: 202,
        key: 'mart',
        label: '마트',
        checked: false,
        tags: [],
        inputTag: '',
      },
      {
        id: 204,
        key: 'shopping',
        label: '쇼핑',
        checked: false,
        tags: [],
        inputTag: '',
      },
      {
        id: 205,
        key: 'beauty',
        label: '뷰티',
        checked: false,
        tags: [],
        inputTag: '',
      },
      {
        id: 501,
        key: 'culture',
        label: '문화/여가',
        checked: false,
        tags: [],
        inputTag: '',
      },
      {
        id: 301,
        key: 'transport',
        label: '교통',
        checked: false,
        tags: [],
        inputTag: '',
      },
      {
        id: 601,
        key: 'medical',
        label: '의료',
        checked: false,
        tags: [],
        inputTag: '',
      },
    ];
    const categories = ref(defaultCategories());
    let revision = 0;
    let sessionRequests = new AbortController();

    // 활성화된 카테고리만 가져오기
    const getActiveCategories = () => {
      return categories.value.filter(cat => cat.checked);
    };

    const createDraft = () => categories.value.map(category => ({ ...category, tags: [...category.tags] }));

    const applyResponse = ({ groups }) => {
      const byId = new Map(groups.flatMap(group => group.children).map(child => [child.categoryId, child]));
      categories.value = defaultCategories().map(category => {
        const saved = byId.get(category.id);
        return { ...category, checked: saved?.selected ?? false, tags: [...(saved?.brands ?? [])] };
      });
    };

    const load = async () => {
      const requestedRevision = revision;
      const { signal } = sessionRequests;
      try {
        const response = await getPersonalization(signal);
        if (requestedRevision === revision) applyResponse(response);
      } catch (error) {
        if (!signal.aborted) throw error;
      }
    };

    const save = async (draft) => {
      const requestedRevision = revision;
      const { signal } = sessionRequests;
      const selected = draft.filter(category => category.checked);
      try {
        const response = await updatePersonalization({
          categoryIds: selected.map(category => category.id),
          brands: selected.flatMap(({ id, tags }) => tags.map(brandName => ({ categoryId: id, brandName }))),
        }, signal);
        if (requestedRevision !== revision) return false;

        revision += 1;
        applyResponse(response);
        return true;
      } catch (error) {
        if (!signal.aborted) throw error;
        return false;
      }
    };

    const reset = () => {
      revision += 1;
      sessionRequests.abort();
      sessionRequests = new AbortController();
      categories.value = defaultCategories();
    };

    return {
      categories,
      getActiveCategories,
      createDraft,
      load,
      save,
      reset,
    };
  }
);
