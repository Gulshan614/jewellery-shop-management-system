package com.myhourly.jewellery.payment.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.payment.dto.PaymentRequestDto;
import com.myhourly.jewellery.payment.enums.PaymentMethod;
import com.myhourly.jewellery.payment.service.PaymentService;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Service
public class GatewayPaymentService {
    private final GatewayProperties config;
    private final GatewayAttemptRepository attempts;
    private final GatewayEventRepository events;
    private final PaymentService payments;
    private final GatewayClient client;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public GatewayPaymentService(GatewayProperties config, GatewayAttemptRepository attempts,
            GatewayEventRepository events, PaymentService payments, GatewayClient client,
            ObjectMapper json, PlatformTransactionManager manager) {
        this.config=config; this.attempts=attempts; this.events=events; this.payments=payments;
        this.client=client; this.json=json; this.tx=new TransactionTemplate(manager);
        // Re-read committed receipts after waiting for another checkout's invoice lock.
        this.tx.setIsolationLevel(TransactionTemplate.ISOLATION_READ_COMMITTED);
    }

    public record Session(String requestId, Long paymentId, String gatewayOrderId, String paymentUrl,
                          String gatewayStatus, String paymentStatus, Instant expiresAt, boolean test) {}

    private static final List<String> UNRESOLVED=List.of("CREATING","pending","review","expired");
    public record Unresolved(String requestId,Long orderId,Long paymentId,BigDecimal amount,
                             String gatewayOrderId,String status,Instant expiresAt,Instant nextPoll) {}

    public List<Unresolved> unresolved(int page) {
        config.requireEnabled();
        if (page < 0 || page > 40000000) invalid("Invalid page number");
        return attempts.findByStateInOrderByPaymentIdAsc(UNRESOLVED,org.springframework.data.domain.PageRequest.of(page,50))
                .stream().filter(this::matchesMode)
                .map(a -> new Unresolved(a.id,a.orderId,a.paymentId,a.amount,a.gatewayOrderId,a.state,a.expiresAt,a.nextPoll))
                .toList();
    }

    public Session start(UUID requestId, Long orderId, BigDecimal amount, String recorder) {
        return start(requestId,orderId,amount,recorder,null);
    }

    public Session start(UUID requestId, Long orderId, BigDecimal amount, String recorder, Long invoiceId) {
        config.requireEnabled();
        if (amount == null || amount.compareTo(BigDecimal.ONE)<0 || amount.compareTo(new BigDecimal("100000"))>0
                || amount.stripTrailingZeros().scale()>2) invalid("Gateway amount must be between INR 1 and 100000 with at most 2 decimals");
        String id=requestId.toString();
        GatewayAttempt attempt=tx.execute(t -> {
            var existing=attempts.lock(id);
            if (existing.isPresent()) {
                var a=existing.get(); checkMode(a);
                if (!Objects.equals(a.orderId,orderId) || a.amount.compareTo(amount)!=0 || !a.createdBy.equals(recorder)) {
                    invalid("requestId already belongs to a different payment request");
                }
                if (invoiceId!=null && !invoiceId.equals(payments.getPaymentById(a.paymentId).getInvoiceId()))
                    invalid("This checkout belongs to a different invoice");
                return a;
            }
            var request=new PaymentRequestDto();
            request.setOrderId(orderId); request.setAmount(amount); request.setPaymentMethod(PaymentMethod.UPI);
            var a=new GatewayAttempt(); a.id=id; a.orderId=orderId; a.amount=amount; a.createdBy=recorder;
            a.gatewayMode=config.mode();
            if (config.live()) a.accountId=config.accountId();
            request.setExternalReference(id);
            var payment=payments.createGatewayPayment(request,recorder,config.mode());
            if (invoiceId!=null && !invoiceId.equals(payment.getInvoiceId()))
                invalid("Invoice changed. Refresh the customer history before collecting.");
            a.paymentId=payment.getId();
            return attempts.saveAndFlush(a);
        });
        // Network calls happen after the reservation is committed, without holding DB locks.
        if (attempt.gatewayOrderId==null) applySnapshot(id,client.create(attempt),false);
        else if (attempt.checkoutUrl==null) return reconcile(id);
        return get(id);
    }

    public Session get(String id) {
        config.requireEnabled();
        var a=attempts.findById(id).orElseThrow(() -> new ResourceNotFoundException("Gateway attempt not found"));
        checkMode(a);
        return new Session(a.id,a.paymentId,a.gatewayOrderId,a.checkoutUrl,a.state,
                payments.getPaymentById(a.paymentId).getStatus().name(),a.expiresAt,!config.live());
    }

    public Session reconcile(String id) {
        return reconcile(id, false);
    }

    private Session reconcile(String id, boolean background) {
        config.requireEnabled();
        var a=attempts.findById(id).orElseThrow(() -> new ResourceNotFoundException("Gateway attempt not found"));
        checkMode(a);
        // Fair retry scheduling, also when the network or local Order update fails.
        tx.executeWithoutResult(t -> { var locked=lock(id); locked.nextPoll=Instant.now().plusSeconds(60); });
        var snapshot=client.lookup(a.gatewayOrderId==null?a.id:a.gatewayOrderId);
        if (snapshot==null && a.gatewayOrderId!=null) invalid("Previously created gateway session is missing; investigate before collecting again");
        applySnapshot(id, snapshot == null ? client.create(a) : snapshot, background);
        return get(id);
    }

    public void receive(byte[] raw) {
        config.requireEnabled();
        JsonNode event=parse(new String(raw,StandardCharsets.UTF_8));
        String eventId=text(event,"event_id");
        if (eventId.length()>64 || eventId.isBlank()) invalid("Invalid gateway event id");
        long sequence=event.path("event_sequence").asLong(-1);
        if (sequence<=0 || !event.path("event_sequence").canConvertToLong() || !event.path("event_sequence").isIntegralNumber()) invalid("Invalid event sequence");
        String name=text(event,"event");
        String expected=Map.of("order.paid","paid","order.failed","failed","order.pending","pending",
                "order.timeout","pending","order.expired","expired","order.under_review","review").get(name);
        if (expected==null) invalid("Unsupported gateway event");
        JsonNode data=event.path("data");
        String id=text(data,"client_order_id");
        tx.executeWithoutResult(t -> {
            var a=lock(id); validate(a,data);
            if (a.gatewayOrderId==null) a.gatewayOrderId=text(data,"order_id");
            if (!expected.equals(text(data,"status"))) invalid("Gateway event and status do not match");
            var prior=events.findById(eventId);
            if (prior.isPresent()) {
                if (!prior.get().attemptId.equals(id) || !parse(prior.get().payload).equals(event)) invalid("Event id was reused with different data");
                return;
            }
            var saved=new GatewayEvent(); saved.id=eventId; saved.attemptId=id; saved.payload=event.toString();
            events.saveAndFlush(saved);
        });
        // A local sync failure must not erase an authenticated paid event.
        if (!config.live()) process(eventId);
    }

    public void process(String eventId) {
        config.requireEnabled();
        try {
            var incoming=events.findById(eventId).orElseThrow();
            if (incoming.processed) return;
            // A live callback is a notification. Only the authenticated merchant API can settle.
            JsonNode snapshot=config.live() ? client.lookup(incoming.attemptId) : null;
            if (config.live() && snapshot==null) invalid("Gateway order is not yet available");

            tx.executeWithoutResult(t -> {
                var a=lock(incoming.attemptId);
                var e=events.findById(eventId).orElseThrow();
                if (e.processed) return;
                var payload=parse(e.payload); long seq=payload.path("event_sequence").asLong();
                if (seq>a.lastSequence) {
                    if (config.live() && "paid".equals(text(payload.path("data"),"status"))
                            && !"paid".equals(text(snapshot,"status"))) invalid("Waiting for gateway payment confirmation");
                    apply(a,config.live()?snapshot:payload.get("data"),true);
                    a.lastSequence=seq;
                }
                e.processed=true; e.lastError=null;
            });
        } catch (RuntimeException ex) {
            tx.executeWithoutResult(t -> {
                var attemptId=events.attemptIdFor(eventId);
                if (!matchesMode(attempts.lock(attemptId).orElseThrow())) return;
                var e=events.findById(eventId).orElseThrow();
                if (!e.processed) {
                    e.attempts++; e.lastError="Local synchronization failed; pending retry";
                    e.nextTry=Instant.now().plusSeconds(Math.min(3600,60L*e.attempts));
                }
            });
        }
    }

    public void retryDue() {
        if (!config.enabled()) return;
        for (var event:events.findTop20ByProcessedFalseAndNextTryBeforeOrderByNextTryAsc(Instant.now())) process(event.id);
        for (var a:attempts.findTop20ByStateInAndNextPollBeforeOrderByNextPollAsc(
                UNRESOLVED,Instant.now())) {
            try { reconcile(a.id, true); }
            catch (RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(GatewayPaymentService.class)
                        .warn("Gateway reconciliation pending for payment {} ({})",a.paymentId,ex.getClass().getSimpleName());
            }
        }
    }

    private void applySnapshot(String id, JsonNode data, boolean background) {
        tx.executeWithoutResult(t -> apply(lock(id),data,background));
    }

    private void apply(GatewayAttempt a, JsonNode data, boolean background) {
        validate(a,data);
        String status=text(data,"status");
        if (!Set.of("pending","paid","failed","expired","review").contains(status)) invalid("Unknown gateway state");
        a.gatewayOrderId=text(data,"order_id"); a.checkoutUrl=text(data,"payment_url");
        if (!data.path("expires_at").isNull() && data.has("expires_at")) {
            try { a.expiresAt=java.time.OffsetDateTime.parse(data.get("expires_at").asText()).toInstant(); }
            catch (java.time.DateTimeException ex) { invalid("Invalid gateway expiry"); }
        }
        var local=payments.getPaymentById(a.paymentId).getStatus();
        if (local==com.myhourly.jewellery.payment.enums.PaymentStatus.COMPLETED) return;
        if (local==com.myhourly.jewellery.payment.enums.PaymentStatus.FAILED) {
            if ("paid".equals(status)) invalid("Conflicting payment result requires investigation");
            return;
        }
        if (status.equals("paid")) {
            if (config.live()) {
                if (!"provider".equals(text(data,"verified_by")) || text(data,"paid_at").isBlank()) {
                    a.state="review";
                    a.nextPoll=Instant.now().plusSeconds(300);
                    return;
                }
                try { java.time.OffsetDateTime.parse(text(data,"paid_at")); }
                catch (java.time.DateTimeException ex) { invalid("Invalid provider payment timestamp"); }
            } else if (!"sandbox".equals(text(data,"verified_by"))) invalid("Expected sandbox verification");
            payments.confirmGatewayPayment(a.paymentId, background);
        } else if (status.equals("failed") && local==com.myhourly.jewellery.payment.enums.PaymentStatus.PENDING) {
            payments.failGatewayPayment(a.paymentId);
        }
        // Expiry leaves the reservation in place; verified late success can still arrive.
        a.state=status; a.nextPoll=Instant.now().plusSeconds("expired".equals(status)?300:60);
    }

    private void validate(GatewayAttempt a, JsonNode data) {
        if (!data.isObject() || !config.mode().equals(text(data,"environment")) || !data.path("test").isBoolean()
                || data.path("test").asBoolean()==config.live() || !"INR".equals(text(data,"currency"))
                || !a.id.equals(text(data,"client_order_id"))) invalid("Gateway environment or payment reference mismatch");
        try {
            if (new BigDecimal(text(data,"amount")).compareTo(a.amount)!=0) invalid("Gateway amount mismatch");
        } catch (NumberFormatException ex) { invalid("Invalid gateway amount"); }
        String order=text(data,"order_id");
        if (!order.matches((config.live()?"ORD":"TST")+"[A-Z0-9]{16}") || (a.gatewayOrderId!=null && !a.gatewayOrderId.equals(order))) invalid("Gateway order mismatch");
        if (config.live() && (!data.has("upi_intent") || !data.get("upi_intent").isNull())) {
            invalid("Only hosted gateway checkout is supported");
        }
        URI base=URI.create(config.baseUrl()), checkout;
        try { checkout=URI.create(text(data,"payment_url")); }
        catch (IllegalArgumentException ex) { throw new BusinessValidationException("Invalid gateway checkout URL"); }
        if (!Objects.equals(base.getScheme(),checkout.getScheme()) || !Objects.equals(base.getHost(),checkout.getHost())
                || base.getPort()!=checkout.getPort() || checkout.getUserInfo()!=null || checkout.getQuery()!=null
                || checkout.getFragment()!=null || !checkout.getRawPath().equals(base.getPath().replaceAll("/+$","")+(config.live()?"/pay/":"/sandbox/pay/")+order)) {
            invalid("Gateway checkout URL does not match configured gateway host");
        }
    }

    private boolean matchesMode(GatewayAttempt a) {
        return config.mode().equals(a.gatewayMode==null?"sandbox":a.gatewayMode)
                && (!config.live() || Objects.equals(a.accountId,config.accountId()));
    }
    private void checkMode(GatewayAttempt a) {
        if (!matchesMode(a)) invalid("Gateway mode or account mismatch");
    }
    private GatewayAttempt lock(String id) {
        var a=attempts.lock(id).orElseThrow(() -> new ResourceNotFoundException("Gateway attempt not found"));
        checkMode(a);
        return a;
    }
    private JsonNode parse(String value) {
        try {
            JsonNode node=json.readTree(value);
            if (node==null || !node.isObject()) throw new BusinessValidationException("Expected gateway JSON object");
            return node;
        }
        catch (com.fasterxml.jackson.core.JsonProcessingException ex) { throw new BusinessValidationException("Invalid gateway JSON"); }
    }
    private String text(JsonNode node,String field) { return node.path(field).asText(""); }
    private void invalid(String reason) { throw new BusinessValidationException(reason); }
}
