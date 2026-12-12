package com.wallet.auth.dto;

import com.wallet.common.ErrorCode;

public record ReissueResult(
    TokenResponse response,
    String refreshToken,
    long refreshTokenExpiresIn,
    ErrorCode errorCode
) {
    public static ReissueResult success(TokenResponse response, String refreshToken, long refreshTokenExpiresIn) {
        return new ReissueResult(response, refreshToken, refreshTokenExpiresIn, null);
    }

    public static ReissueResult failure(ErrorCode errorCode) {
        return new ReissueResult(null, null, 0, errorCode);
    }
}
