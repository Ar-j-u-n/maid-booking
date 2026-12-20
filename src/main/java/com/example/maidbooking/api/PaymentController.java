package com.example.maidbooking.api;

import org.springframework.web.bind.annotation.RequestAttribute;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.api.dto.PaymentResponse;
import com.example.maidbooking.application.PaymentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
@Access(Access.Level.CUSTOMER)
public class PaymentController {

    private final PaymentService paymentService;
    private final Ownership ownership;

    public PaymentController(PaymentService paymentService, Ownership ownership) {
        this.paymentService = paymentService;
        this.ownership = ownership;
    }

    @GetMapping("/{paymentId}")
    public PaymentResponse get(@PathVariable String paymentId, @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.payment(me, paymentId);
        return PaymentResponse.from(paymentService.get(paymentId));
    }
}
