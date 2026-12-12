package com.wallet.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.wallet.auth.domain.RefreshToken;
import com.wallet.auth.mapper.RefreshTokenMapper;
import com.wallet.common.ErrorCode;
import com.wallet.common.util.Sha256Hasher;
import com.wallet.member.domain.Member;
import com.wallet.member.mapper.MemberMapper;

class RefreshTokenServiceTest {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime EXPECTED_KST_MILLIS = LocalDateTime.parse("2026-12-11T10:02:03.456");
    private static final Clock CLOCK = Clock.fixed(
        EXPECTED_KST_MILLIS.atZone(KST).toInstant(),
        KST
    );
    private static final String FAMILY = UUID.randomUUID().toString();
    private static final Long MEMBER = 1L;

    private RefreshTokenMapper refreshTokenMapper;
    private MemberMapper memberMapper;
    private RefreshTokenService refreshTokenService;
    private Sha256Hasher sha256Hasher;

    @BeforeEach
    void setUp() {
        refreshTokenMapper = mock(RefreshTokenMapper.class);
        memberMapper = mock(MemberMapper.class);
        sha256Hasher = new Sha256Hasher();
        refreshTokenService = new RefreshTokenService(refreshTokenMapper, memberMapper, sha256Hasher, CLOCK, 10);
    }

    @Test
    @DisplayName("Refresh Token 발급 - 새 family에 토큰 해시와 KST 밀리초 시각을 저장한다")
    void createFamily_storesHashedTokenWithUtcTimestamps() {
        String refreshToken = "refresh.token.value";
        String expectedHash = sha256Hasher.sha256(refreshToken);

        refreshTokenService.createFamily(MEMBER, refreshToken, 43_200);

        ArgumentCaptor<String> familyId = ArgumentCaptor.forClass(String.class);
        verify(refreshTokenMapper).insert(
            eq(MEMBER), familyId.capture(), eq(expectedHash), eq(EXPECTED_KST_MILLIS.plusHours(12)), eq(EXPECTED_KST_MILLIS)
        );
        assertThat(UUID.fromString(familyId.getValue()).toString()).isEqualTo(familyId.getValue());
        verifyNoMoreInteractions(refreshTokenMapper);
    }

    @Test
    @DisplayName("회전된 토큰 판정 - 직전 토큰의 유예 종료 시각에 family를 폐기한다")
    void checkRotation_revokesFamily_whenGraceEnds() {
        RefreshToken previous = token(1L, EXPECTED_KST_MILLIS, RefreshToken.REVOKE_REASON_REISSUED);
        when(refreshTokenMapper.findLatestFamilyTokensForUpdate(MEMBER, FAMILY))
            .thenReturn(List.of(token(2L, null, null), previous));

        assertThat(refreshTokenService.checkRotation(previous, EXPECTED_KST_MILLIS.plusSeconds(10)))
            .isEqualTo(ErrorCode.REFRESH_TOKEN_FAILED);
        verify(refreshTokenMapper).revokeFamily(
            MEMBER, FAMILY, "REUSE_DETECTED", EXPECTED_KST_MILLIS.plusSeconds(10)
        );
    }

    @Test
    @DisplayName("Refresh Token 폐기 - 첫 조회에서 활성인 토큰의 family를 폐기한다")
    void revokeFamilyByToken_revokesFamily_whenTokenIsActive() {
        String refreshToken = "refresh.token.value";
        when(refreshTokenMapper.findTokenByHash(sha256Hasher.sha256(refreshToken)))
            .thenReturn(token(1L, null, null));
        when(memberMapper.findByIdForUpdate(MEMBER)).thenReturn(mock(Member.class));

        refreshTokenService.revokeFamilyOnLogout(refreshToken);

        verify(refreshTokenMapper).revokeFamily(
            MEMBER, FAMILY, RefreshToken.REVOKE_REASON_LOGOUT, EXPECTED_KST_MILLIS
        );
    }

    @Test
    @DisplayName("로그아웃 - 이미 회전된 토큰의 family를 유지한다")
    void revokeFamilyByToken_preservesFamily_whenTokenWasAlreadyRotated() {
        String refreshToken = "refresh.token.value";
        String hash = sha256Hasher.sha256(refreshToken);
        when(refreshTokenMapper.findTokenByHash(hash))
            .thenReturn(token(1L, EXPECTED_KST_MILLIS, RefreshToken.REVOKE_REASON_REISSUED));

        refreshTokenService.revokeFamilyOnLogout(refreshToken);

        verify(refreshTokenMapper).findTokenByHash(hash);
        verifyNoMoreInteractions(refreshTokenMapper);
        verifyNoInteractions(memberMapper);
    }

    @Test
    @DisplayName("로그아웃 - 제시된 토큰이 없으면 폐기를 건너뛴다")
    void revokeFamilyOnLogoutIsUnknown() {
        String refreshToken = "unknown.refresh.token";

        refreshTokenService.revokeFamilyOnLogout(refreshToken);

        verify(refreshTokenMapper).findTokenByHash(sha256Hasher.sha256(refreshToken));
        verifyNoMoreInteractions(refreshTokenMapper);
    }

    @Test
    @DisplayName("비밀번호 재설정으로 회원의 모든 Refresh Token을 폐기한다")
    void revokeAllByPasswordReset_revokesAllTokensByMemberId() {
        refreshTokenService.revokeAllByPasswordReset(MEMBER);

        verify(refreshTokenMapper).revokeAllByMemberId(
            MEMBER, RefreshToken.REVOKE_REASON_PASSWORD_RESET, EXPECTED_KST_MILLIS
        );
    }

    private RefreshToken token(long tokenId, LocalDateTime revokedAt, String reason) {
        RefreshToken token = new RefreshToken();
        ReflectionTestUtils.setField(token, "refreshTokenId", tokenId);
        ReflectionTestUtils.setField(token, "memberId", MEMBER);
        ReflectionTestUtils.setField(token, "familyId", FAMILY);
        ReflectionTestUtils.setField(token, "expiresAt", EXPECTED_KST_MILLIS.plusHours(12));
        ReflectionTestUtils.setField(token, "revokedAt", revokedAt);
        ReflectionTestUtils.setField(token, "revokeReason", reason);
        return token;
    }
}
