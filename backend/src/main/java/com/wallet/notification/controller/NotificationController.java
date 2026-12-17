package com.wallet.notification.controller;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.wallet.auth.security.AuthenticatedMember;
import com.wallet.common.ApiResponse;
import com.wallet.notification.dto.NotificationListResponse;
import com.wallet.notification.dto.NotificationSettingResponse;
import com.wallet.notification.dto.NotificationSettingUpdateRequest;
import com.wallet.notification.dto.NotificationUnreadCountResponse;
import com.wallet.notification.service.NotificationService;
import com.wallet.notification.service.NotificationSettingService;
import com.wallet.notification.service.NotificationUnreadCountService;

/**
 * @RestController : @Controller + @ResponseBody가 합쳐진 것이다.
 *                    메서드 반환값을 뷰(JSP 등)로 렌더링하지 않고, 그대로 JSON으로
 *                    응답 본문에 써준다. 이 프로젝트는 JSP 화면이 없는 API 서버이므로
 *                    모든 컨트롤러가 @RestController를 쓴다.
 * @RequestMapping : 이 컨트롤러의 모든 메서드가 공유하는 URL 앞부분("/api/notifications")을 지정한다.
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;
    private final NotificationUnreadCountService notificationUnreadCountService;
    private final NotificationSettingService notificationSettingService;

    /**
     * 로그인 회원의 알림 목록을 조회한다.
     * <p>
     * 조회할 회원 ID는 회원 인증 정보에서 가져온다.
     */
    @GetMapping
    public ResponseEntity<ApiResponse<NotificationListResponse>> getNotifications(
        @AuthenticationPrincipal AuthenticatedMember member,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "10") int size
    ) {
        NotificationListResponse response =
            notificationService.getNotifications(member.memberId(), page, size);

        return ResponseEntity.ok(
            ApiResponse.success("알림 목록 조회에 성공했습니다.", response));
    }

    /**
     * 알림을 읽음 처리한다.
     * <p>
     * 처리 결과로 돌려줄 데이터가 없으므로 ResponseEntity.noContent()로
     * 응답 본문 없이 HTTP 204 No Content만 반환한다.
     */
    @PatchMapping("/{notificationId}/read")
    public ResponseEntity<Void> markAsRead(
        @AuthenticationPrincipal AuthenticatedMember member,
        @PathVariable Long notificationId
    ) {
        notificationService.markAsRead(member.memberId(), notificationId);
        return ResponseEntity.noContent().build();
    }

    /** 알림을 삭제 처리한다. */
    @DeleteMapping("/{notificationId}")
    public ResponseEntity<Void> deleteNotification(
        @AuthenticationPrincipal AuthenticatedMember member,
        @PathVariable Long notificationId
    ) {
        notificationService.deleteNotification(member.memberId(), notificationId);
        return ResponseEntity.noContent().build();
    }

    /** 안 읽은 알림 수를 조회한다. Redis 캐시를 우선 확인하고, 없으면 MySQL로 계산한다. */
    @GetMapping("/unread-count")
    public ResponseEntity<ApiResponse<NotificationUnreadCountResponse>> getUnreadCount(
        @AuthenticationPrincipal AuthenticatedMember member
    ) {
        int unreadCount = notificationUnreadCountService.getUnreadCount(member.memberId());
        return ResponseEntity.ok(
            ApiResponse.success("안 읽은 알림 수 조회에 성공했습니다.", new NotificationUnreadCountResponse(unreadCount)));
    }

    @GetMapping("/settings")
    public ResponseEntity<ApiResponse<NotificationSettingResponse>> getSettings(
        @AuthenticationPrincipal AuthenticatedMember member
    ) {
        NotificationSettingResponse response = notificationSettingService.getSetting(member.memberId());
        return ResponseEntity.ok(ApiResponse.success("알림 설정 조회에 성공했습니다.", response));
    }

    @PatchMapping("/settings")
    public ResponseEntity<ApiResponse<NotificationSettingResponse>> updateSettings(
        @AuthenticationPrincipal AuthenticatedMember member,
        @Valid @RequestBody NotificationSettingUpdateRequest request
    ) {
        NotificationSettingResponse response = notificationSettingService.updateSetting(member.memberId(), request);
        return ResponseEntity.ok(ApiResponse.success("알림 설정이 변경되었습니다.", response));
    }
}