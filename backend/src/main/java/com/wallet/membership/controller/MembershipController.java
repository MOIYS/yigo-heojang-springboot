package com.wallet.membership.controller;

import jakarta.validation.Valid;

import com.wallet.auth.security.AuthenticatedMember;
import com.wallet.common.ApiResponse;
import com.wallet.membership.dto.MembershipCancelResponse;
import com.wallet.membership.dto.MembershipDetailResponse;
import com.wallet.membership.dto.MembershipProviderListResponse;
import com.wallet.membership.dto.MembershipRegisterRequest;
import com.wallet.membership.dto.MembershipRegisterResponse;
import com.wallet.membership.dto.MyMembershipListResponse;
import com.wallet.membership.service.MembershipService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/memberships")
public class MembershipController {

    private final MembershipService membershipService;

    public MembershipController(MembershipService membershipService) {
        this.membershipService = membershipService;
    }

    @GetMapping
    public ApiResponse<MyMembershipListResponse> getMyMemberships(@AuthenticationPrincipal AuthenticatedMember member) {
        MyMembershipListResponse data = membershipService.getMyMemberships(member.memberId());
        return ApiResponse.success("내 멤버십 목록 조회에 성공했습니다.", data);
    }

    @GetMapping("/providers")
    public ApiResponse<MembershipProviderListResponse> getMembershipProviders(@AuthenticationPrincipal AuthenticatedMember member) {
        MembershipProviderListResponse data = membershipService.getMembershipProviders(member.memberId());
        return ApiResponse.success("멤버십 등록 가능 목록 조회에 성공했습니다.", data);
    }

    @PostMapping
    public ApiResponse<MembershipRegisterResponse> registerMembership(
            @AuthenticationPrincipal AuthenticatedMember member,
            @Valid @RequestBody MembershipRegisterRequest registerRequest
    ) {
        MembershipRegisterResponse data = membershipService.registerMembership(member.memberId(), registerRequest);
        return ApiResponse.success("멤버십 등록에 성공했습니다.", data);
    }

    @DeleteMapping("/{membershipRegisterId}")
    public ApiResponse<MembershipCancelResponse> cancelMembership(
            @AuthenticationPrincipal AuthenticatedMember member,
            @PathVariable Long membershipRegisterId
    ) {
        MembershipCancelResponse data = membershipService.cancelMembership(member.memberId(), membershipRegisterId);
        return ApiResponse.success("멤버십 등록 해제에 성공했습니다.", data);
    }

    @GetMapping("/{membershipRegisterId}")
    public ApiResponse<MembershipDetailResponse> getMembershipDetail(
            @AuthenticationPrincipal AuthenticatedMember member,
            @PathVariable Long membershipRegisterId
    ) {
        MembershipDetailResponse data = membershipService.getMembershipDetail(member.memberId(), membershipRegisterId);
        return ApiResponse.success("멤버십 상세 조회에 성공했습니다.", data);
    }
}
