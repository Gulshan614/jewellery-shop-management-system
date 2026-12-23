package com.myhourly.jewellery.payment.gateway;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.security.Principal;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payment-gateway/${payment.gateway.mode:sandbox}")
public class GatewayController {
    private final GatewayPaymentService service;
    private final GatewaySignatureVerifier signatures;
    public GatewayController(GatewayPaymentService service, GatewaySignatureVerifier signatures) { this.service=service; this.signatures=signatures; }
    public record StartRequest(@NotNull UUID requestId, @NotNull @Positive Long orderId,
                               @NotNull @DecimalMin("1.00") @DecimalMax("100000.00") @Digits(integer=6,fraction=2) BigDecimal amount, @Positive Long invoiceId) {}
    @PostMapping("/sessions")
    @PreAuthorize("hasAnyRole('ADMIN','SALES_STAFF')")
    public GatewayPaymentService.Session start(@Valid @RequestBody StartRequest request, Principal principal) {
        return service.start(request.requestId(),request.orderId(),request.amount(),principal.getName(),request.invoiceId());
    }
    @GetMapping("/sessions/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SALES_STAFF')")
    public GatewayPaymentService.Session get(@PathVariable UUID id) { return service.get(id.toString()); }
    @PostMapping("/sessions/{id}/reconcile")
    @PreAuthorize("hasAnyRole('ADMIN','SALES_STAFF')")
    public GatewayPaymentService.Session reconcile(@PathVariable UUID id) { return service.reconcile(id.toString()); }
    @GetMapping("/sessions/unresolved")
    @PreAuthorize("hasRole('ADMIN')")
    public java.util.List<GatewayPaymentService.Unresolved> unresolved(@RequestParam(defaultValue="0") int page) {
        return service.unresolved(page);
    }

    @PostMapping("/webhook")
    public void webhook(jakarta.servlet.http.HttpServletRequest request,
                        @RequestHeader(value="X-Signature",required=false) String signature) throws java.io.IOException {
        byte[] raw=request.getInputStream().readNBytes(GatewaySignatureVerifier.MAX_BYTES+1);
        if (raw.length>GatewaySignatureVerifier.MAX_BYTES) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE,"Gateway event exceeds 32 KiB");
        }
        signatures.verify(raw,signature); service.receive(raw);
    }
}
