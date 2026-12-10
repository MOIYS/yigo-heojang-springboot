package com.wallet.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.wallet.auth.domain.RefreshToken;
import com.wallet.auth.mapper.RefreshTokenMapper;
import com.wallet.auth.mapper.RefreshTokenMapper.TokenFamily;
import com.wallet.common.util.Sha256Hasher;

public class RefreshTokenServiceTest {
    private RefreshTokenMapper refreshTokenMapper;
    private RefreshTokenService refreshTokenService;
    private Sha256Hasher sha256Hasher;

    @BeforeEach
    void setUp() {
        refreshTokenMapper = mock(RefreshTokenMapper.class);
        sha256Hasher = new Sha256Hasher();
        refreshTokenService = new RefreshTokenService(refreshTokenMapper, sha256Hasher);
    }

    @Test
    @DisplayName("유효 Refresh Token 조회 - 원문 토큰을 해시로 변환해 조회한다")
    void findValidToken_returnsMatchingToken() {
        // given
        String refreshToken = "refresh.token.value";
        String expectedHash = sha256Hasher.sha256(refreshToken);

        RefreshToken savedToken = new RefreshToken();

        when(refreshTokenMapper.findValidTokenByHash(expectedHash))
            .thenReturn(savedToken);

        // when
        RefreshToken result = refreshTokenService.findValidToken(refreshToken);

        // then
        assertThat(result).isEqualTo(savedToken);
        verify(refreshTokenMapper).findValidTokenByHash(expectedHash);
    }

    @Test
    @DisplayName("Refresh Token 발급 - 새 family에 토큰 해시를 저장한다")
    void createFamily_storesHashWithNewFamilyId() {
        // given
        Long memberId = 1L;
        String refreshToken = "refresh.token.value";
        String expectedHash = sha256Hasher.sha256(refreshToken);
        LocalDateTime expiresAt = LocalDateTime.now().plusDays(1);

        // when
        refreshTokenService.createFamily(memberId, refreshToken, expiresAt);

        // then
        ArgumentCaptor<String> familyId = ArgumentCaptor.forClass(String.class);
        verify(refreshTokenMapper).insert(eq(memberId), familyId.capture(), eq(expectedHash), eq(expiresAt));
        assertThat(UUID.fromString(familyId.getValue()).toString()).isEqualTo(familyId.getValue());
        verifyNoMoreInteractions(refreshTokenMapper);
    }

    @Test
    @DisplayName("Refresh Token 폐기 - 제시된 토큰의 family를 LOGOUT 사유로 폐기한다")
    void revokeFamilyByToken_revokesFamilyWithLogoutReason() {
        // given
        String refreshToken = "refresh.token.value";
        String expectedHash = sha256Hasher.sha256(refreshToken);
        TokenFamily family = new TokenFamily(1L, UUID.randomUUID().toString());
        when(refreshTokenMapper.findTokenFamilyByHash(expectedHash)).thenReturn(family);

        // when
        refreshTokenService.revokeFamilyByToken(refreshToken);

        // then
        verify(refreshTokenMapper).revokeFamily(
            family.memberId(),
            family.familyId(),
            RefreshToken.REVOKE_REASON_LOGOUT);
    }

    @Test
    @DisplayName("로그아웃 - 제시된 토큰이 없으면 폐기를 건너뛴다")
    void revokeFamilyByToken_skipsRevocation_whenTokenIsUnknown() {
        String refreshToken = "unknown.refresh.token";

        refreshTokenService.revokeFamilyByToken(refreshToken);

        verify(refreshTokenMapper).findTokenFamilyByHash(sha256Hasher.sha256(refreshToken));
        verifyNoMoreInteractions(refreshTokenMapper);
    }

    @Test
    @DisplayName("비밀번호 재설정으로 회원의 모든 Refresh Token을 폐기한다")
    void revokeAllByPasswordReset_revokesAllTokensByMemberId() {
        // given
        Long memberId = 1L;

        // when
        refreshTokenService.revokeAllByPasswordReset(memberId);

        // then
        verify(refreshTokenMapper).revokeAllByMemberId(
            memberId,
            RefreshToken.REVOKE_REASON_PASSWORD_RESET
        );
    }
}
