package com.wallet.auth.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.wallet.auth.domain.RefreshToken;

@Mapper
public interface RefreshTokenMapper {
    void insert(
        @Param("memberId") Long memberId,
        @Param("familyId") String familyId,
        @Param("tokenHash") String tokenHash,
        @Param("expiresAt") LocalDateTime expiresAt,
        @Param("createdAt") LocalDateTime createdAt
    );

    RefreshToken findTokenByHash(@Param("tokenHash") String tokenHash);

    RefreshToken findTokenByIdForUpdate(@Param("tokenId") Long tokenId);

    List<RefreshToken> findLatestFamilyTokensForUpdate(
        @Param("memberId") Long memberId,
        @Param("familyId") String familyId
    );

    void markReissued(@Param("tokenId") Long tokenId, @Param("revokedAt") LocalDateTime revokedAt);

    void revokeFamily(
        @Param("memberId") Long memberId,
        @Param("familyId") String familyId,
        @Param("revokeReason") String revokeReason,
        @Param("revokedAt") LocalDateTime revokedAt
    );

    void revokeAllByMemberId(
        @Param("memberId") Long memberId,
        @Param("revokeReason") String revokeReason,
        @Param("revokedAt") LocalDateTime revokedAt
    );
}
