package com.wallet.auth.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.wallet.auth.domain.RefreshToken;
import com.wallet.auth.mapper.RefreshTokenMapper;
import com.wallet.common.ErrorCode;
import com.wallet.common.util.Sha256Hasher;
import com.wallet.member.mapper.MemberMapper;

@Service
public class RefreshTokenService {
    private final RefreshTokenMapper refreshTokenMapper;
    private final MemberMapper memberMapper;
    private final Sha256Hasher sha256Hasher;
    private final Clock clock;
    private final long graceSeconds;

    public RefreshTokenService(
        RefreshTokenMapper refreshTokenMapper,
        MemberMapper memberMapper,
        Sha256Hasher sha256Hasher,
        Clock clock,
        @Value("${auth.refresh-token.rotation-grace-seconds}") long graceSeconds
    ) {
        if (graceSeconds < 0) {
            throw new IllegalArgumentException("Refresh token rotation grace must be non-negative");
        }
        this.refreshTokenMapper = refreshTokenMapper;
        this.memberMapper = memberMapper;
        this.sha256Hasher = sha256Hasher;
        this.clock = clock;
        this.graceSeconds = graceSeconds;
    }

    @Transactional
    public void createFamily(Long memberId, String refreshToken, long validitySeconds) {
        LocalDateTime now = LocalDateTime.now(clock);
        refreshTokenMapper.insert(
            memberId,
            UUID.randomUUID().toString(),
            sha256Hasher.sha256(refreshToken),
            now.plusSeconds(validitySeconds),
            now
        );
    }

    RefreshToken findToken(String refreshToken) {
        return refreshTokenMapper.findTokenByHash(sha256Hasher.sha256(refreshToken));
    }

    RefreshToken lockToken(Long tokenId) {
        return refreshTokenMapper.findTokenByIdForUpdate(tokenId);
    }

    ErrorCode checkRotation(RefreshToken token, LocalDateTime now) {
        if (token.getRevokedAt() == null) {
            return token.getExpiresAt().isAfter(now) ? null : ErrorCode.REFRESH_TOKEN_FAILED;
        }
        if (!RefreshToken.REVOKE_REASON_REISSUED.equals(token.getRevokeReason())) {
            return ErrorCode.REFRESH_TOKEN_FAILED;
        }

        List<RefreshToken> latestTokens = refreshTokenMapper.findLatestFamilyTokensForUpdate(
            token.getMemberId(), token.getFamilyId()
        );
        if (latestTokens.size() < 2 || latestTokens.getFirst().getRevokedAt() != null) {
            return ErrorCode.REFRESH_TOKEN_FAILED;
        }

        boolean isPrevious = token.getRefreshTokenId().equals(latestTokens.get(1).getRefreshTokenId());
        if (isPrevious && now.isBefore(token.getRevokedAt().plusSeconds(graceSeconds))) {
            return ErrorCode.TOKEN_ALREADY_ROTATED;
        }

        refreshTokenMapper.revokeFamily(
            token.getMemberId(), token.getFamilyId(), RefreshToken.REVOKE_REASON_REUSE_DETECTED, now
        );
        return ErrorCode.REFRESH_TOKEN_FAILED;
    }

    void rotate(RefreshToken currentRefreshToken, String newRefreshToken, LocalDateTime now) {
        refreshTokenMapper.markReissued(currentRefreshToken.getRefreshTokenId(), now);
        refreshTokenMapper.insert(
            currentRefreshToken.getMemberId(), currentRefreshToken.getFamilyId(),
            sha256Hasher.sha256(newRefreshToken), currentRefreshToken.getExpiresAt(), now
        );
    }

    @Transactional
    public void revokeFamilyOnLogout(String refreshToken) {
        RefreshToken storedRefreshToken = findToken(refreshToken);
        if (storedRefreshToken == null || storedRefreshToken.getRevokedAt() != null
            || !storedRefreshToken.getExpiresAt().isAfter(LocalDateTime.now(clock))) {
            return;
        }

        // 회전이 먼저 잠금을 획득해도 첫 조회에서 확인한 로그아웃 자격을 유지한다.
        if (memberMapper.findByIdForUpdate(storedRefreshToken.getMemberId()) == null) {
            return;
        }
        refreshTokenMapper.revokeFamily(
            storedRefreshToken.getMemberId(), storedRefreshToken.getFamilyId(), RefreshToken.REVOKE_REASON_LOGOUT, LocalDateTime.now(clock)
        );
    }

    @Transactional
    public void revokeAllByPasswordReset(Long memberId) {
        refreshTokenMapper.revokeAllByMemberId(
            memberId, RefreshToken.REVOKE_REASON_PASSWORD_RESET, LocalDateTime.now(clock)
        );
    }

    // 회원 탈퇴 시 이 회원의 모든 refresh token을 폐기
    @Transactional
    public void revokeAllByWithdrawal(Long memberId) {
        refreshTokenMapper.revokeAllByMemberId(
            memberId, RefreshToken.REVOKE_REASON_MEMBER_WITHDRAWN, LocalDateTime.now(clock)
        );
    }
}
