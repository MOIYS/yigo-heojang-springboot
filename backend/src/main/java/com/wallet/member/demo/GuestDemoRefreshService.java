package com.wallet.member.demo;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.wallet.common.util.AfterCommitExecutor;
import com.wallet.member.domain.Member;
import com.wallet.member.mapper.CreditInfoWithdrawalMapper;
import com.wallet.member.mapper.MemberDataCleanupMapper;
import com.wallet.member.mapper.MemberMapper;
import com.wallet.notification.redis.NotificationUnreadCountCacheRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class GuestDemoRefreshService {

    static final String SEOUL = "Asia/Seoul";
    static final String GUEST_EMAIL = "guest@demo.invalid";

    private final Clock clock;
    private final GuestDemoData data;
    private final MemberMapper memberMapper;
    private final MemberDataCleanupMapper memberCleanup;
    private final CreditInfoWithdrawalMapper creditCleanup;
    private final PasswordEncoder passwordEncoder;
    private final NotificationUnreadCountCacheRepository unreadCountCache;

    @Transactional
    public void refreshIfDue() {
        LocalDate lastRefresh = data.lockLastRefreshDate();
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneId.of(SEOUL)));
        LocalDate today = now.toLocalDate();
        if (lastRefresh != null && !lastRefresh.isBefore(today)) {
            return;
        }

        var catalog = data.loadCatalog();
        var missingTypes = catalog.missingTypes();
        if (!missingTypes.isEmpty()) {
            log.warn("게스트 데모 데이터 갱신 건너뜀. 기준 데이터 부족. date={}, missing={}", today, missingTypes);
            return;
        }

        // 삭제 직전에 게스트 플래그를 다시 읽고 해당 회원 행을 커밋까지 잠근다.
        Long existingGuestId = memberMapper.findActiveGuestIdForUpdate(GUEST_EMAIL);
        long memberId;
        if (existingGuestId == null) {
            Member guest = Member.createSignupMember(GUEST_EMAIL,
                passwordEncoder.encode(UUID.randomUUID().toString()), "게스트", "게스트");
            memberMapper.insertGuestMember(guest);
            memberId = guest.getMemberId();
        } else {
            memberId = existingGuestId;
            deleteGuestData(memberId);
        }

        data.populate(memberId, now, catalog);
        data.markRefreshed(today);
        AfterCommitExecutor.run(() -> {
            unreadCountCache.invalidate(memberId);
            log.info("게스트 데모 데이터 갱신 완료. date={}", today);
        });
    }

    private void deleteGuestData(long memberId) {
        memberCleanup.deleteNotificationByMemberId(memberId);
        memberCleanup.deleteSimplePasswordVerificationByMemberId(memberId);
        memberCleanup.deleteMemberPersonalizationBrandByMemberId(memberId);
        memberCleanup.deleteMemberPersonalizationCategoryByMemberId(memberId);
        creditCleanup.deletePaymentQrByMemberId(memberId);
        creditCleanup.deletePaymentByMemberId(memberId);
        creditCleanup.deletePointHistoryByMemberId(memberId);
        creditCleanup.deleteExpenseByMemberId(memberId);
        creditCleanup.deletePointWalletByMemberId(memberId);
        creditCleanup.deleteUserCardBenefitSelectionByMemberId(memberId);
        creditCleanup.deleteUserCardMonthlyStateByMemberId(memberId);
        creditCleanup.deleteUserBenefitUsageByMemberId(memberId);
        creditCleanup.deleteUserCardByMemberId(memberId);
        creditCleanup.deleteMembershipRegisterByMemberId(memberId);
        creditCleanup.deleteRecommendInputByMemberId(memberId);
        memberCleanup.deleteTermAgreementByMemberId(memberId);
    }
}
