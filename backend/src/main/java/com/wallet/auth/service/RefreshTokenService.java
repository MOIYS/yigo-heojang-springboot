package com.wallet.auth.service;

import java.time.LocalDateTime;
import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.wallet.auth.domain.RefreshToken;
import com.wallet.auth.mapper.RefreshTokenMapper;
import com.wallet.auth.mapper.RefreshTokenMapper.TokenFamily;
import com.wallet.common.util.Sha256Hasher;

@RequiredArgsConstructor
@Service
public class RefreshTokenService {
    private final RefreshTokenMapper refreshTokenMapper;
    private final Sha256Hasher sha256Hasher;

    @Transactional
    public void createFamily(Long memberId, String refreshToken, LocalDateTime expiresAt) {
        String familyId = UUID.randomUUID().toString();
        String tokenHash = sha256Hasher.sha256(refreshToken);

        refreshTokenMapper.insert(memberId, familyId, tokenHash, expiresAt);
    }

    @Transactional(readOnly = true)
    public RefreshToken findValidToken(String refreshToken) {
        String tokenHash = sha256Hasher.sha256(refreshToken);

        return refreshTokenMapper.findValidTokenByHash(tokenHash);
    }

    @Transactional
    public void revokeFamilyByToken(String refreshToken) {
        String tokenHash = sha256Hasher.sha256(refreshToken);
        TokenFamily family = refreshTokenMapper.findTokenFamilyByHash(tokenHash);
        if (family == null) {
            return;
        }

        refreshTokenMapper.revokeFamily(
            family.memberId(),
            family.familyId(),
            RefreshToken.REVOKE_REASON_LOGOUT
        );
    }

    @Transactional
    public void revokeAllByPasswordReset(Long memberId) {
        refreshTokenMapper.revokeAllByMemberId(
            memberId,
            RefreshToken.REVOKE_REASON_PASSWORD_RESET
        );
    }

    // 회원 탈퇴 시 이 회원의 모든 refresh token을 폐기
    @Transactional
    public void revokeAllByWithdrawal(Long memberId) {
        refreshTokenMapper.revokeAllByMemberId(
            memberId,
            RefreshToken.REVOKE_REASON_MEMBER_WITHDRAWN
        );
    }
}
