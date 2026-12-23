package com.myhourly.jewellery.payment.controller;

import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.payment.entity.Payment;
import com.myhourly.jewellery.payment.enums.PaymentStatus;
import com.myhourly.jewellery.payment.repository.PaymentRepository;
import com.myhourly.jewellery.payment.service.PaymentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.security.Principal;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/personal-upi")
@ConditionalOnProperty(name="payment.personal-upi.enabled",havingValue="true")
public class PersonalUpiController {
    private final PaymentService service;
    private final ShopReceiver receiver;
    private final PaymentRepository payments;

    public PersonalUpiController(PaymentService service, PaymentRepository payments, ShopReceiver receiver) {
        this.receiver = receiver;
        this.service = service;
        this.payments = payments;
    }

    public record Start(@NotNull @Positive Long orderId, @NotNull UUID requestId) {}
    public record Lookup(@NotNull UUID token) {}
    public record Receipt(@NotNull UUID token, @NotNull @Pattern(regexp="[0-9]{12}") String reference,
                          @NotNull @DecimalMin("0.01") @Digits(integer=12,fraction=2) BigDecimal amount,
                          @AssertTrue boolean creditChecked) {}
    public record Cancel(@NotNull UUID token, @AssertTrue boolean noCreditChecked) {}
    public record Session(Long paymentId, Long invoiceId, String token) {}
    public record Status(BigDecimal amount, PaymentStatus status, String receiver) {}
    public record Receiver(@NotBlank @Size(max=255) @Pattern(regexp=ShopReceiver.UPI) String upi) {}

    @GetMapping("/receiver")
    @PreAuthorize("hasRole('ADMIN')")
    public Receiver receiver() {
        return new Receiver(receiver.current());
    }

    @PostMapping("/receiver")
    @PreAuthorize("hasRole('ADMIN')")
    public Receiver setup(@Valid @RequestBody Receiver request) {
        return new Receiver(receiver.register(request.upi()));
    }

    @PostMapping("/start")
    @PreAuthorize("hasRole('ADMIN')")
    public Session start(@Valid @RequestBody Start request, Principal principal) {
        String token = request.requestId().toString();
        receiver.required();
        var dto = service.startPersonalUpi(request.orderId(), principal.getName(), token);
        return new Session(dto.getId(),dto.getInvoiceId(),dto.getPersonalUpiToken());
    }

    @GetMapping("/balance/{invoiceId}")
    @PreAuthorize("hasRole('ADMIN')")
    public PaymentService.Balance balance(@PathVariable Long invoiceId) {
        return service.balance(invoiceId);
    }

    @GetMapping("/{paymentId}")
    @PreAuthorize("hasRole('ADMIN')")
    public Session recover(@PathVariable Long paymentId) {
        var payment = payments.findById(paymentId).filter(p -> p.getPersonalUpiToken()!=null)
                .orElseThrow(() -> new ResourceNotFoundException("Personal UPI payment not found"));
        return new Session(paymentId,payment.getInvoiceId(),payment.getPersonalUpiToken());
    }

    // The opaque checkout link only grants access to the amount, pending payment recipient and current state.
    @PostMapping("/status")
    public Status status(@Valid @RequestBody Lookup request) {
        Payment p = lookup(request.token());
        return new Status(p.getAmount(),p.getStatus(),p.getStatus()==PaymentStatus.PENDING ? receiver.required() : null);
    }

    @PostMapping("/verify")
    @PreAuthorize("hasRole('ADMIN')")
    public Status verify(@Valid @RequestBody Receipt request, Principal principal) {
        var p = service.verifyPersonalUpi(lookup(request.token()).getId(), request.reference(), principal.getName(), request.amount());
        return new Status(p.getAmount(),p.getStatus(),null);
    }

    @PostMapping("/cancel")
    @PreAuthorize("hasRole('ADMIN')")
    public void cancel(@Valid @RequestBody Cancel request) {
        service.cancelPersonalUpi(lookup(request.token()).getId());
    }

    private Payment lookup(UUID token) {
        return payments.findByPersonalUpiToken(token.toString())
                .orElseThrow(() -> new ResourceNotFoundException("Personal UPI checkout not found"));
    }
}
