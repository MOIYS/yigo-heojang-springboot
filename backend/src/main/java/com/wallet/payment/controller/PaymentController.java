package com.wallet.payment.controller;

import com.wallet.auth.security.AuthenticatedMember;
import com.wallet.common.ApiResponse;
import com.wallet.payment.dto.PaymentProcessResponse;
import com.wallet.payment.dto.PaymentRequest;
import com.wallet.payment.dto.PaymentResultResponse;
import com.wallet.payment.service.PaymentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping("/api/payments")
    public ResponseEntity<ApiResponse<PaymentProcessResponse>> processPayment(
            @AuthenticationPrincipal AuthenticatedMember member,
            @RequestBody PaymentRequest request
    ) {
        PaymentProcessResponse data =
                paymentService.processPayment(member.memberId(), request);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("결제가 완료되었습니다.", data));
    }

    @GetMapping("/api/payments/{paymentId}")
    public ApiResponse<PaymentResultResponse> getPaymentResult(
            @AuthenticationPrincipal AuthenticatedMember member,
            @PathVariable("paymentId") Long paymentId
    ) {
        PaymentResultResponse data =
                paymentService.getPaymentResult(member.memberId(), paymentId);

        return ApiResponse.success("결제 결과 조회에 성공했습니다.", data);
    }
}
