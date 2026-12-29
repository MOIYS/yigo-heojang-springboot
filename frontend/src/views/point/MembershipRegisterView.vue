<script setup>
import { isGuestReadOnlyError } from '@/api/guestAccess';
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { getMembershipProviders, registerMembership } from '@/api/walletApi'

import PageHeader from '@/components/common/PageHeader.vue'

const router = useRouter()
const errorMessage = ref('')

const loadProviders = async () => {
  try {
    const data = await getMembershipProviders()
    membershipList.value = (data?.providers || data || [])
      .filter((provider) => !provider.isRegistered)
      .map((provider) => ({
        id: Number(provider.pointProviderId),
        name: provider.providerName,
        logo: provider.logoImageUrl || '',
        // 서버가 주요 사용처 3곳을 쉼표로 이어 보낸다. 없으면 빈 배열.
        mainUses: (provider.mainUsePlaces || '').split(',').filter(Boolean),
      }))
  } catch (error) {
    errorMessage.value = error?.response?.data?.message || error?.message || '제휴 멤버십을 불러오지 못했습니다.'
  }
}


// 검색어
const keyword = ref('')


// 팝업 상태
const showModal = ref(false)


// 선택한 멤버십
const selectedMembership = ref(null)


// API에서 로드된 멤버십 데이터
const membershipList = ref([])


// 한글 초성만 추출 (예: "스타벅스" → "ㅅㅌㅂㅅ")
const extractChoseong = (text) => {
  const choseong = ['ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ'];

  let result = '';
  for (let char of text) {
    const code = char.charCodeAt(0);
    if (code >= 0xAC00 && code <= 0xD7A3) {
      const temp = code - 0xAC00;
      const cho = Math.floor(temp / (28 * 21));
      result += choseong[cho];
    } else {
      result += char;
    }
  }
  return result;
};

// 이름 또는 alias가 검색어와 매칭되는지 확인 (완성형 + 초성)
const isMatched = (text, lowerKeyword, keywordChoseong) => {
  const lowerText = text.toLowerCase();
  const textChoseong = extractChoseong(lowerText);

  return (
    lowerText.includes(lowerKeyword) ||
    textChoseong.includes(keywordChoseong) ||
    textChoseong.includes(lowerKeyword)
  );
};

// 검색 결과 (완성형 + 초성 + 영문/한글 별칭 검색 모두 지원)
const searchResult = computed(() => {

  if (!keyword.value.trim()) {
    return []
  }

  const lowerKeyword = keyword.value.trim().toLowerCase();
  const keywordChoseong = extractChoseong(lowerKeyword);

  return membershipList.value.filter((membership) => {
    const nameMatched = isMatched(membership.name, lowerKeyword, keywordChoseong);
    const aliasMatched = (membership.alias || []).some((a) =>
      isMatched(a, lowerKeyword, keywordChoseong)
    );

    return nameMatched || aliasMatched;
  })

})

// 검색어와 매칭되는 alias 반환 (이름 자체와 다를 때 부가 표시용)
const getMatchedAlias = (membership, searchText) => {
  if (!searchText) return null;

  const lowerKeyword = searchText.trim().toLowerCase();
  const keywordChoseong = extractChoseong(lowerKeyword);

  return (membership.alias || []).find((a) =>
    isMatched(a, lowerKeyword, keywordChoseong)
  );
};

// 검색어 강조 표시 (완성형 + 초성 매칭 모두 지원)
const highlightKeyword = (name, searchText) => {

  if (!searchText) {
    return name
  }

  const lowerKeyword = searchText.toLowerCase();
  const lowerName = name.toLowerCase();

  // 완성형 직접 매칭
  if (lowerName.includes(lowerKeyword)) {
    const regex = new RegExp(
      `(${lowerKeyword.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')})`,
      'gi'
    );
    return name.replace(regex, '<span class="highlight">$1</span>');
  }

  // 초성 매칭
  const keywordChoseong = extractChoseong(lowerKeyword);
  const nameChoseong = extractChoseong(lowerName);

  if (nameChoseong.includes(keywordChoseong)) {
    let result = '';
    let choseongIndex = 0;

    for (let i = 0; i < name.length; i++) {
      const char = name[i];
      const charChoseong = extractChoseong(char.toLowerCase());

      if (
        nameChoseong.substring(choseongIndex, choseongIndex + keywordChoseong.length) === keywordChoseong
      ) {
        result += `<span class="highlight">${char}</span>`;
        choseongIndex += charChoseong.length;
      } else {
        result += char;
        choseongIndex += charChoseong.length;
      }
    }
    return result;
  }

  return name;

}


// 많이 사용하는 멤버십 — 상위 5개만 표시
const popularMemberships = computed(() => {
  return membershipList.value.slice(0, 5)
})


const addMembership = async (membership) => {
  try {
    await registerMembership(membership.id)
    selectedMembership.value = membership
    showModal.value = true
    membershipList.value = membershipList.value.filter((item) => item.id !== membership.id)
  } catch (error) {
    if (isGuestReadOnlyError(error)) return;
    errorMessage.value = error?.response?.data?.message || error?.message || '멤버십 추가에 실패했습니다.'
  }
}


// 팝업 닫기
const closeModal = () => {

  showModal.value = false

  selectedMembership.value = null

  keyword.value = ''

}

// 멤버십 목록 이동
const goMembershipList = () => {

  showModal.value = false

  keyword.value = ''

  router.push('/points')

}

//선택 함수 추가
const selectedSearchMembership = ref(null)

const selectMembership = (membership) => {

  selectedSearchMembership.value = membership

  keyword.value = membership.name

}

onMounted(loadProviders)

// 자동완성 선택
const selectSuggestion = (membership) => {

  keyword.value = membership.name

}

</script>


<template>

  <div class="membership-register">

    <!-- 헤더 -->
    <PageHeader title="멤버십 추가" @back="router.back()" />



    <!-- 안내 문구 -->
    <p class="description">
      자주 사용하는 멤버십을 추가해보세요
    </p>

    <!-- 에러 메시지 -->
    <p v-if="errorMessage" class="error-message">{{ errorMessage }}</p>

    <!-- 검색 -->
    <div class="search-box">

      <input
       :value="keyword"
        @input="keyword = $event.target.value"
         placeholder="멤버십 이름을 입력해주세요"
      />

    </div>



    <!-- 자동완성 제안 -->
    <div v-if="keyword.trim()" class="search-result-area">
      <div
        v-if="searchResult.length"
        class="suggestion-box"
      >
        <div
          v-for="membership in searchResult"
          :key="membership.id"
          class="suggestion-item"
          @click="selectSuggestion(membership)"
        >
          <div class="suggestion-text">
            <span
              v-html="highlightKeyword(membership.name, keyword)"
            ></span>

            <span
              v-if="getMatchedAlias(membership, keyword)"
              class="suggestion-alias"
            >
              (
              <span
                v-html="highlightKeyword(getMatchedAlias(membership, keyword), keyword)"
              ></span>
              )
            </span>
          </div>

          <button
            @click.stop="addMembership(membership)"
          >
            추가
          </button>
        </div>
      </div>

      <div v-else class="empty-search">
        <p>검색 결과가 없습니다</p>
      </div>
    </div>




    <!-- 인기 멤버십 -->
    <section class="section">


      <h2>
        많이 사용하는 멤버십
      </h2>


      <div
        v-for="(membership, index) in popularMemberships"
        :key="membership.id"
        class="membership-item"
        :class="{ 'is-featured': index === 0 }"
      >

        <span>
          {{ membership.name }}
        </span>


        <button
          @click="addMembership(membership)"
        >
          추가
        </button>


      </div>


    </section>




    <!-- 완료 팝업 -->
    <div
      v-if="showModal"
      class="modal-background"
    >

      <div class="modal">


        <h2>
          {{ selectedMembership.name }} 추가 완료!
        </h2>



        <p class="modal-title">
          주요 사용처
        </p>


        <ul>

          <li
            v-for="use in selectedMembership.mainUses"
            :key="use"
          >
            {{ use }}
          </li>

        </ul>


        <button
  class="confirm-button"
  @click="goMembershipList"
>
  멤버십 보러 가기
</button>


<button
  class="more-button"
  @click="closeModal"
>
  다른 멤버십 추가
</button>


      </div>

    </div>



  </div>

</template>



<style scoped>

.membership-register {

  padding: var(--space-lg);

  padding-bottom: var(--space-2xl);
  margin: 0 auto;
  max-width: 480px;
  box-sizing: border-box;

}



/* 타이틀 (Display Typography) */
h1 {

  font-size: var(--typo-display-medium-size);

  font-weight: var(--typo-display-medium-weight);

  line-height: var(--typo-display-medium-line-height);

  letter-spacing: var(--typo-display-medium-letter-spacing);

  color: var(--color-text-primary);

}



.description {

  margin: var(--space-xs) 0 var(--space-xl);

  color: var(--color-text-secondary);

  font-size: var(--font-sm);

}

.error-message {
  margin-bottom: var(--space-md);
  padding: var(--space-sm) var(--space-md);
  background: rgba(255, 107, 107, 0.1);
  border: 1px solid rgba(255, 107, 107, 0.3);
  border-radius: var(--radius-md);
  font-size: var(--font-sm);
  color: var(--color-coral);
  line-height: 1.5;
}

.search-result-area {
  margin-top: var(--space-sm);
}

.empty-search {
  padding: var(--space-lg) var(--space-md);
  text-align: center;
  border-radius: var(--radius-md);
  background: rgba(var(--color-text-tertiary-rgb, 128, 128, 128), 0.05);
}

.empty-search p {
  margin: 0;
  font-size: var(--font-sm);
  color: var(--color-text-secondary);
}

.search-box {

  width: 100%;

  box-sizing: border-box;

}

.search-box input {

  width: 100%;

  height: 48px;

  padding: 0 var(--space-md);

  border-radius: var(--radius-md);

  border: 1px solid var(--color-input-border);

  background: var(--color-surface);

  color: var(--color-text-primary);

  box-sizing: border-box;

  transition: var(--transition-fast);

}

.search-box input:focus {

  outline: none;

  border-color: var(--color-input-focus);

}

.search-box input::placeholder {

  color: var(--color-text-tertiary);

}


.section {

  margin-top: var(--space-2xl);

}



h2 {

  margin: 0 0 var(--space-md);

  color: var(--color-text-primary);

  font-size: var(--font-lg);

  font-weight: var(--font-bold);

  letter-spacing: -0.3px;

}



/* 멤버십 카드 (Bento: 차등 크기) */
.membership-item {

  display: flex;

  justify-content: space-between;

  align-items: center;

  padding: var(--space-md);

  margin-bottom: var(--space-sm);

  border-radius: var(--radius-md);

  background: var(--color-surface);

  border: 1px solid var(--color-border);

  color: var(--color-text-primary);

  transition: var(--transition-fast);

}




button {

  border: none;

  background: linear-gradient(90deg, var(--color-btn-primary-start), var(--color-btn-primary-end));

  color: var(--color-btn-primary-text);

  border-radius: var(--radius-md);

  padding: var(--space-xs) var(--space-sm);

  font-weight: var(--font-semibold);

  cursor: pointer;

  transition: var(--transition-fast);

}

button:hover {

  opacity: 0.9;

}



.modal-background {
  position: fixed;
  top: 0;
  bottom: 0;
  left: 50%;
  width: 100%;
  max-width: 480px;
  transform: translateX(-50%);
  background: rgba(0, 0, 0, 0.4);
  display: flex;
  justify-content: center;
  align-items: center;
  z-index: 1000;
  animation: overlay-fade-in 0.3s ease-out;
}

@keyframes overlay-fade-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

.modal {
  width: 90%;
  max-width: 320px;
  padding: 24px;
  border-radius: var(--radius-xl);
  background: linear-gradient(135deg, rgba(255, 255, 255, 0.95) 0%, var(--color-surface) 60%);
  border: 1px solid rgba(255, 255, 255, 0.5);
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.25);
  backdrop-filter: blur(12px);
  -webkit-backdrop-filter: blur(12px);
  animation: modal-emerge 0.5s cubic-bezier(0.34, 1.56, 0.64, 1);
  box-sizing: border-box;
  max-height: 90vh;
  overflow-y: auto;
}

@keyframes modal-emerge {
  from {
    opacity: 0;
    transform: scale(0.85) translateY(30px);
  }
  to {
    opacity: 1;
    transform: scale(1) translateY(0);
  }
}

[data-theme="dark"] .modal {
  background: linear-gradient(135deg, rgba(255, 255, 255, 0.06) 0%, var(--color-surface) 60%);
  border: 1px solid rgba(255, 255, 255, 0.08);
  box-shadow: 0 16px 40px rgba(0, 0, 0, 0.4), inset 0 1px 0 rgba(255, 255, 255, 0.05);
}

[data-theme="dark"] .modal {

  background: linear-gradient(135deg, rgba(255, 255, 255, 0.06) 0%, var(--color-surface) 60%);

  border: 1px solid rgba(255, 255, 255, 0.08);

  box-shadow: 0 16px 40px rgba(0, 0, 0, 0.4), inset 0 1px 0 rgba(255, 255, 255, 0.05);

}

.modal h2 {

  color: var(--color-text-primary);

  font-weight: var(--font-bold);

}

.modal ul {

  color: var(--color-text-primary);

  list-style: none;

  padding: 0;

}

.modal li {

  padding: var(--space-xs) 0;

}


.modal-title {

  margin-top: var(--space-lg);

  font-weight: var(--font-semibold);

  color: var(--color-text-primary);

}



.confirm-button {
  width: 100%;

  height: 48px;

  background: linear-gradient(90deg, var(--color-btn-primary-start), var(--color-btn-primary-end));

  color: var(--color-btn-primary-text);

  border: none;

  font-weight: var(--font-semibold);

  border-radius: var(--radius-md);

  cursor: pointer;

  transition: var(--transition-fast);

}

.confirm-button:hover {

  opacity: 0.9;

}

.more-button {
  width: 100%;
  height: 44px;
  margin-top: var(--space-xs);
  background: transparent;
  color: var(--color-primary);
  border: 1px solid rgba(var(--color-primary-rgb), 0.4);
  border-radius: var(--radius-md);
  font-weight: var(--font-semibold);
  cursor: pointer;
  transition: var(--transition-fast);
}

.more-button:hover {
  background: rgba(var(--color-primary-rgb), 0.05);
  border-color: rgba(var(--color-primary-rgb), 0.6);
  color: var(--color-primary);
}

/* 자동완성 (Soft Glassmorphism) */
.suggestion-box {
  width: 100%;
  margin-top: var(--space-sm);
  border-radius: var(--radius-md);
  overflow: hidden;
  box-sizing: border-box;
  background: var(--color-surface);
  border: 1px solid rgba(var(--color-primary-rgb), 0.2);
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.08);
}

[data-theme="dark"] .suggestion-box {
  background: var(--color-surface);
  border: 1px solid rgba(var(--color-primary-rgb), 0.15);
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.2);
}


.suggestion-item {

  padding: var(--space-sm) var(--space-md);

  border-bottom: 1px solid var(--color-border);

  cursor: pointer;

  display: flex;

  justify-content: space-between;

  align-items: center;

  color: var(--color-text-primary);

  transition: var(--transition-fast);

}

.suggestion-text {

  display: flex;

  flex-direction: column;

  gap: 2px;

}

.suggestion-alias {

  font-size: var(--font-xs);

  color: var(--color-text-tertiary);

}


.suggestion-item:last-child {

  border-bottom: none;

}


.suggestion-item:hover {

  background: rgba(255, 255, 255, 0.15);

}

[data-theme="dark"] .suggestion-item:hover {

  background: rgba(255, 255, 255, 0.04);

}


:deep(.highlight) {

  color: var(--color-gold-text);

  font-weight: var(--font-bold);

}

</style>