package com.wallet.member.controller;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.wallet.auth.security.AuthenticatedMember;
import com.wallet.auth.domain.TermScope;
import com.wallet.auth.dto.TermsResponse;
import com.wallet.auth.service.TermsService;
import com.wallet.common.ApiResponse;
import com.wallet.member.dto.MemberMeResponse;
import com.wallet.member.dto.MemberUpdateRequest;
import com.wallet.member.dto.SimplePasswordEmailVerificationResponse;
import com.wallet.member.dto.SimplePasswordEmailVerificationVerifyRequest;
import com.wallet.member.dto.SimplePasswordEmailVerificationVerifyResponse;
import com.wallet.member.dto.SimplePasswordUpdateRequest;
import com.wallet.member.dto.SimplePasswordVerifyRequest;
import com.wallet.member.dto.SimplePasswordVerifyResponse;
import com.wallet.member.dto.MemberWithdrawRequest;
import com.wallet.member.service.MemberService;
import com.wallet.member.service.SimplePasswordService;
import com.wallet.member.service.SimplePasswordVerificationService;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/members")
public class MemberController {
    private final MemberService memberService;
    private final TermsService termsService;
    private final SimplePasswordVerificationService simplePasswordVerificationService;
    private final SimplePasswordService simplePasswordService;

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<MemberMeResponse>> getMyInfo(@AuthenticationPrincipal AuthenticatedMember member) {
        MemberMeResponse response = memberService.getMyInfo(member.memberId());

        return ResponseEntity.ok(
            ApiResponse.success("회원정보 조회에 성공했습니다.", response)
        );
    }

    @PatchMapping("/me")
    public ResponseEntity<ApiResponse<MemberMeResponse>> updateMyInfo(
        @AuthenticationPrincipal AuthenticatedMember member,
        @Valid @RequestBody MemberUpdateRequest updateRequest
    ) {
        MemberMeResponse response = memberService.updateMyInfo(member.memberId(), updateRequest);

        return ResponseEntity.ok(
            ApiResponse.success("회원정보 수정에 성공했습니다.", response)
        );
    }

    @PostMapping("/me/simple-password/email-verifications")
    public ResponseEntity<ApiResponse<SimplePasswordEmailVerificationResponse>>
        sendSimplePasswordVerificationCode(@AuthenticationPrincipal AuthenticatedMember member) {
        SimplePasswordEmailVerificationResponse response =
            simplePasswordVerificationService.sendVerificationCode(member.memberId());

        return ResponseEntity.accepted().body(
            ApiResponse.success("간편비밀번호 변경 인증 코드가 발송되었습니다.", response)
        );
    }

    @PostMapping("/me/simple-password/email-verifications/verify")
    public ResponseEntity<ApiResponse<SimplePasswordEmailVerificationVerifyResponse>>
        verifySimplePasswordVerificationCode(
            @AuthenticationPrincipal AuthenticatedMember member,
            @Valid @RequestBody SimplePasswordEmailVerificationVerifyRequest verifyRequest
        ) {
        SimplePasswordEmailVerificationVerifyResponse response =
            simplePasswordVerificationService.verifyCode(member.memberId(), verifyRequest);

        return ResponseEntity.ok(
            ApiResponse.success("간편비밀번호 변경 이메일 인증이 완료되었습니다.", response)
        );
    }

    @PutMapping("/me/simple-password")
    public ResponseEntity<ApiResponse<Void>> updateSimplePassword(
        @AuthenticationPrincipal AuthenticatedMember member,
        @Valid @RequestBody SimplePasswordUpdateRequest updateRequest
    ) {
        simplePasswordService.updateSimplePassword(member.memberId(), updateRequest);

        return ResponseEntity.ok(
            ApiResponse.success("간편비밀번호 설정 또는 변경이 완료되었습니다.", null)
        );
    }

    @PostMapping("/me/simple-password/verifications")
    public ResponseEntity<ApiResponse<SimplePasswordVerifyResponse>> verifySimplePassword(
        @AuthenticationPrincipal AuthenticatedMember member,
        @Valid @RequestBody SimplePasswordVerifyRequest verifyRequest
    ) {
        SimplePasswordVerifyResponse response =
            simplePasswordService.verifySimplePassword(member.memberId(), verifyRequest);

        return ResponseEntity.ok(
            ApiResponse.success("간편비밀번호 검사에 성공했습니다.", response)
        );
    }

    // 응답 바디에 데이터가 필요 없어 ApiResponse<Void>로 응답한다.
    @DeleteMapping("/me")
    public ResponseEntity<ApiResponse<Void>> withdraw(
        @AuthenticationPrincipal AuthenticatedMember member,
        @Valid @RequestBody MemberWithdrawRequest withdrawRequest
    ) {
        memberService.withdraw(member.memberId(), withdrawRequest);

        return ResponseEntity.ok(
            ApiResponse.success("회원 탈퇴가 완료되었습니다.", null)
        );
    }

    // 탈퇴 화면에 진입했을 때 프론트가, 고지 문구와 term_version_id를 받아가는 API.
    // 이 term_version_id를 사용자가 "동의" 체크 후 DELETE /api/members/me 요청의
    // termVersionId로 그대로 담아 보내면, 그 값이 지금 실제로 유효한
    // WITHDRAWAL 스코프 약관 버전이 맞는지 서버가 한 번 더 검증한다(프론트가
    // 보낸 값을 그대로 믿지 않는다).
    //
    // 이 API는 활성 회원의 인증이 필요하며, 현재 유효한 약관을 조회한다.
    @GetMapping("/me/withdrawal-terms")
    public ResponseEntity<ApiResponse<TermsResponse>> getWithdrawalTerms() {
        TermsResponse response = termsService.getTerms(TermScope.WITHDRAWAL);

        return ResponseEntity.ok(
            ApiResponse.success("탈퇴 안내 약관 조회에 성공했습니다.", response)
        );
    }
}