package com.wallet.point.controller;

import com.wallet.auth.security.AuthenticatedMember;
import com.wallet.common.ApiResponse;
import com.wallet.point.dto.PointHistoryListResponse;
import com.wallet.point.dto.PointListResponse;
import com.wallet.point.dto.PointUsagePlaceListResponse;
import com.wallet.point.service.PointService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PointController {

    private final PointService pointService;

    public PointController(PointService pointService) {
        this.pointService = pointService;
    }

    @GetMapping("/api/points")
    public ApiResponse<PointListResponse> getPointList(@AuthenticationPrincipal AuthenticatedMember member) {

        PointListResponse data = pointService.getPointList(member.memberId());

        return ApiResponse.success("포인트 목록 조회에 성공했습니다.", data);
    }

    @GetMapping("/api/points/history")
    public ApiResponse<PointHistoryListResponse> getPointHistory(
            @RequestParam(value = "pointWalletId", required = false) Long pointWalletId,
            @RequestParam(value = "pointType", required = false) String pointType,
            @AuthenticationPrincipal AuthenticatedMember member,
            @RequestParam(value = "yearMonth", required = false) String yearMonth
    ) {
        PointHistoryListResponse data =
                pointService.getPointHistory(member.memberId(), pointWalletId, pointType, yearMonth);

        return ApiResponse.success("포인트 내역 조회에 성공했습니다.", data);
    }

    @GetMapping("/api/points/{pointProviderId}/usage-places")
    public ApiResponse<PointUsagePlaceListResponse> getPointUsagePlaces(
            @PathVariable("pointProviderId") Long pointProviderId,
            @RequestParam(value = "categoryId", required = false) Long categoryId
    ) {
        PointUsagePlaceListResponse data =
                pointService.getPointUsagePlaces(pointProviderId, categoryId);

        return ApiResponse.success("포인트 사용처 조회에 성공했습니다.", data);
    }
}
