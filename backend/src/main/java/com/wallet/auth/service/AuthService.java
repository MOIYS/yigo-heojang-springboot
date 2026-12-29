package com.wallet.auth.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.wallet.auth.domain.MemberTermAgreement;
import com.wallet.auth.domain.RefreshToken;
import com.wallet.auth.domain.TermScope;
import com.wallet.auth.dto.LoginMemberResponse;
import com.wallet.auth.dto.LoginRequest;
import com.wallet.auth.dto.LoginResult;
import com.wallet.auth.dto.ReissueResult;
import com.wallet.auth.dto.SignupRequest;
import com.wallet.auth.dto.SignupResponse;
import com.wallet.auth.dto.TermAgreementRequest;
import com.wallet.auth.dto.TokenResponse;
import com.wallet.auth.jwt.JwtTokenProvider;
import com.wallet.auth.mapper.TermAgreementMapper;
import com.wallet.auth.support.RefreshTokenGenerator;
import com.wallet.common.ErrorCode;
import com.wallet.common.exception.BusinessException;
import com.wallet.member.domain.Member;
import com.wallet.member.mapper.MemberMapper;

@RequiredArgsConstructor
@Service
public class AuthService {
    private static final String[] NICKNAME_ADJECTIVES = {
        "든든한", "똑똑한", "알뜰한", "빠른", "차분한", "성실한"
    };

    private static final String[] NICKNAME_NOUNS = {
        "밥그릇", "카드", "충전기", "얼룩말", "고래", "토끼"
    };

    private static final SecureRandom RANDOM = new SecureRandom();

    private final MemberMapper memberMapper;
    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenGenerator refreshTokenGenerator;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;
    private final TermAgreementMapper termAgreementMapper;
    private final SignupEmailVerificationService signupEmailVerificationService;
    private final Clock clock;

    @Value("${demo.guest.enabled:false}")
    private boolean guestEnabled;

    @Transactional
    public SignupResponse signup(SignupRequest request) {
        Long signupEmailVerificationId =
            signupEmailVerificationService.validateSignupVerificationToken(
                request.email(),
                request.signupVerificationToken()
            );

        validateEmailNotDuplicated(request.email());
        validateTermsAgreements(request.termsAgreements());

        String encodedPassword = passwordEncoder.encode(request.password());
        String nickname = generateRandomNickname();

        Member member = Member.createSignupMember(
            request.email(),
            encodedPassword,
            request.name(),
            nickname
        );

        memberMapper.insertMember(member);

        List<MemberTermAgreement> agreements = request.termsAgreements()
            .stream()
            .map(termAgreement -> new MemberTermAgreement(
                member.getMemberId(),
                termAgreement.termsVersionId(),
                termAgreement.agreed()
            ))
            .toList();

        termAgreementMapper.insertMemberTermAgreements(agreements);

        signupEmailVerificationService.markAsUsed(signupEmailVerificationId);

        Member savedMember = memberMapper.findById(member.getMemberId());

        return SignupResponse.from(savedMember);
    }


    @Transactional
    public LoginResult login(LoginRequest request) {
        Member member = memberMapper.findByEmail(request.email());

        validateLoginMember(request, member);

        Member lockedMember = memberMapper.findByIdIncludingWithdrawnForUpdate(member.getMemberId());
        if (lockedMember == null) {
            throw new BusinessException(ErrorCode.LOGIN_CREDENTIAL_MISMATCH);
        }
        // 탈퇴 시 비밀번호 해시도 익명화되므로 탈퇴 상태를 먼저 판정한다.
        if (!"WITHDRAWN".equals(lockedMember.getMemberStatus())
            && !member.getPassword().equals(lockedMember.getPassword())) {
            throw new BusinessException(ErrorCode.LOGIN_CREDENTIAL_MISMATCH);
        }
        validateActiveMember(lockedMember);

        return issueLoginSession(member);
    }

    @Transactional
    public LoginResult loginGuest() {
        Long guestId = guestEnabled ? memberMapper.findReadyGuestId() : null;
        if (guestId == null) {
            throw new BusinessException(ErrorCode.GUEST_UNAVAILABLE);
        }
        Member guest = memberMapper.findByIdForUpdate(guestId);
        if (guest == null || !guest.isGuest() || !"ACTIVE".equals(guest.getMemberStatus())) {
            throw new BusinessException(ErrorCode.GUEST_UNAVAILABLE);
        }
        return issueLoginSession(guest);
    }

    private LoginResult issueLoginSession(Member member) {
        String accessToken = jwtTokenProvider.createAccessToken(member);
        String refreshToken = refreshTokenGenerator.generate();

        long refreshTokenValidity = jwtTokenProvider.getRefreshTokenValidityInSeconds();

        refreshTokenService.createFamily(
            member.getMemberId(),
            refreshToken,
            refreshTokenValidity
        );

        LoginMemberResponse memberResponse = new LoginMemberResponse(
            member.getMemberId(),
            member.getEmail(),
            member.getName(),
            member.getNickname()
        );

        return new LoginResult(
            accessToken,
            refreshToken,
            "Bearer",
            jwtTokenProvider.getAccessTokenValidityInSeconds(),
            refreshTokenValidity,
            memberResponse
        );
    }

    @Transactional
    public ReissueResult reissueTokens(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_FAILED);
        }

        RefreshToken storedRefreshToken = refreshTokenService.findToken(refreshToken);
        if (storedRefreshToken == null) {
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_FAILED);
        }

        // 비밀번호 재설정과 회원 탈퇴도 회원 행을 먼저 갱신한 뒤 세션을 폐기한다.
        Member member = memberMapper.findByIdForUpdate(storedRefreshToken.getMemberId());
        if (member == null) {
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_FAILED);
        }

        RefreshToken lockedToken = refreshTokenService.lockToken(storedRefreshToken.getRefreshTokenId());
        if (lockedToken == null) {
            throw new BusinessException(ErrorCode.REFRESH_TOKEN_FAILED);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        ErrorCode rotationError = refreshTokenService.checkRotation(lockedToken, now);
        if (rotationError != null) {
            // family 폐기가 커밋된 뒤 컨트롤러에서 오류 응답으로 변환한다.
            return ReissueResult.failure(rotationError);
        }

        validateActiveMember(member);

        String accessToken = jwtTokenProvider.createAccessToken(member);
        String newRefreshToken = refreshTokenGenerator.generate();
        refreshTokenService.rotate(lockedToken, newRefreshToken, now);
        long remainingSeconds = Duration.between(now, lockedToken.getExpiresAt()).toSeconds();
        TokenResponse response = new TokenResponse(
            accessToken, "Bearer", jwtTokenProvider.getAccessTokenValidityInSeconds()
        );
        return ReissueResult.success(response, newRefreshToken, remainingSeconds);
    }

    @Transactional
    public void logout(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return;
        }

        refreshTokenService.revokeFamilyOnLogout(refreshToken);
    }

    private void validateEmailNotDuplicated(String email) {
        if (memberMapper.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
    }

    private void validateTermsAgreements(List<TermAgreementRequest> termsAgreements) {
        Set<Long> requestedTermVersionIds = termsAgreements.stream()
            .map(TermAgreementRequest::termsVersionId)
            .collect(Collectors.toSet());
        if (requestedTermVersionIds.size() != termsAgreements.size()) {
            throw new BusinessException(ErrorCode.INPUT_INVALID);
        }

        int activeTermVersionCount = termAgreementMapper.countActiveTermVersionsByIds(
            List.copyOf(requestedTermVersionIds),
            TermScope.SIGNUP
        );
        if (activeTermVersionCount != requestedTermVersionIds.size()) {
            throw new BusinessException(ErrorCode.INPUT_INVALID);
        }

        Set<Long> agreedTermVersionIds = termsAgreements.stream()
            .filter(TermAgreementRequest::agreed)
            .map(TermAgreementRequest::termsVersionId)
            .collect(Collectors.toSet());

        List<Long> requiredTermVersionIds = termAgreementMapper.findActiveRequiredTermVersionIds(TermScope.SIGNUP);

        if (!agreedTermVersionIds.containsAll(requiredTermVersionIds)) {
            throw new BusinessException(ErrorCode.INPUT_INVALID);
        }
    }

    private String generateRandomNickname() {
        String adjective = NICKNAME_ADJECTIVES[RANDOM.nextInt(NICKNAME_ADJECTIVES.length)];
        String noun = NICKNAME_NOUNS[RANDOM.nextInt(NICKNAME_NOUNS.length)];
        int number = RANDOM.nextInt(10_000);
        
        return adjective + noun + String.format("%04d", number);
    }

    private void validateLoginMember(LoginRequest request, Member member) {
        if (member == null) {
            throw new BusinessException(ErrorCode.LOGIN_CREDENTIAL_MISMATCH);
        }

        if (!passwordEncoder.matches(request.password(), member.getPassword())) {
            throw new BusinessException(ErrorCode.LOGIN_CREDENTIAL_MISMATCH);
        }

        validateActiveMember(member);
    }

    private void validateActiveMember(Member member) {
        if ("WITHDRAWN".equals(member.getMemberStatus())) {
            throw new BusinessException(ErrorCode.MEMBER_WITHDRAWN);
        }

        if (!"ACTIVE".equals(member.getMemberStatus())) {
            throw new BusinessException(ErrorCode.MEMBER_SUSPENDED);
        }
    }
}
