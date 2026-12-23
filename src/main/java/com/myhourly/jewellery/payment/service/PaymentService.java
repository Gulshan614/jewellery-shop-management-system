package com.myhourly.jewellery.payment.service;

import com.myhourly.jewellery.billing.dto.InvoiceResponse;
import com.myhourly.jewellery.billing.enums.InvoiceStatus;
import com.myhourly.jewellery.billing.service.InvoiceService;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.payment.entity.Payment;
import com.myhourly.jewellery.payment.dto.PaymentRequestDto;
import com.myhourly.jewellery.payment.dto.PaymentResponseDto;
import com.myhourly.jewellery.payment.enums.OrderPaymentStatus;
import com.myhourly.jewellery.payment.enums.PaymentStatus;
import com.myhourly.jewellery.payment.mapper.PaymentMapper;
import com.myhourly.jewellery.payment.repository.PaymentRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@Service
public class PaymentService implements com.myhourly.jewellery.billing.service.InvoiceReceipts {

    @Override
    @Transactional(readOnly = true)
    public BigDecimal receivedForInvoice(Long invoiceId) {
        return netAmount(invoiceId, SUCCESSFUL_STATUSES);
    }

    private void requireCollectible(Long orderId) {
        if (orderPaymentStatusUpdater.closedForCollection(orderId)) {
            throw new BusinessValidationException("This order is closed for collections");
        }
    }

    @Override
    public boolean closedForCollection(Long orderId) {
        return orderPaymentStatusUpdater.closedForCollection(orderId);
    }

    public record Balance(Long orderId, BigDecimal total, BigDecimal received, BigDecimal due) {}

    @Transactional(readOnly = true)
    public Balance balance(Long invoiceId) {
        var invoice = invoiceService.getById(invoiceId);
        var received = receivedForInvoice(invoiceId);
        return new Balance(invoice.orderId(), invoice.grandTotal(), received,
                invoice.status() == InvoiceStatus.CANCELLED || closedForCollection(invoice.orderId())
                        ? BigDecimal.ZERO : invoice.grandTotal().subtract(received).max(BigDecimal.ZERO));
    }


    private static final Logger log =
            LoggerFactory.getLogger(PaymentService.class);

    private static final BigDecimal MIN_AMOUNT = new BigDecimal("0.01");
    private static final int MAX_REASON_LENGTH = 500;

    // Payments that already use up part of the invoice total (pending ones
    // are counted too, so two clients cannot pay the same rupee twice).
    private static final List<PaymentStatus> RESERVED_STATUSES = List.of(
            PaymentStatus.PENDING,
            PaymentStatus.COMPLETED,
            PaymentStatus.PARTIALLY_REFUNDED);

    // Payments whose money has really been received (minus refunds).
    private static final List<PaymentStatus> SUCCESSFUL_STATUSES = List.of(
            PaymentStatus.COMPLETED,
            PaymentStatus.PARTIALLY_REFUNDED);

    private final PaymentRepository paymentRepository;
    private final InvoiceService invoiceService;
    private final OrderPaymentStatusUpdater orderPaymentStatusUpdater;

    public PaymentService(PaymentRepository paymentRepository,
                          InvoiceService invoiceService,
                          OrderPaymentStatusUpdater orderPaymentStatusUpdater) {
        this.paymentRepository = paymentRepository;
        this.invoiceService = invoiceService;
        this.orderPaymentStatusUpdater = orderPaymentStatusUpdater;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PaymentResponseDto createPayment(
            PaymentRequestDto request,
            String createdBy) {

        return createPaymentInternal(request, createdBy, null, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PaymentResponseDto createGatewayPayment(PaymentRequestDto request, String createdBy, String mode) {
        return createPaymentInternal(request, createdBy, mode, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Payment startPersonalUpi(Long orderId, String recorder, String token) {
        var prior = paymentRepository.findByPersonalUpiToken(token);
        if (prior.isPresent()) {
            Payment p = prior.get();
            if (!p.getCreatedBy().equals(recorder) || !orderId.equals(invoiceService.getById(p.getInvoiceId()).orderId())) {
                throw new BusinessValidationException("This checkout belongs to another request");
            }
            return p;
        }
        // Serialize desks on this bill. Reuse the original token after a refresh.
        InvoiceResponse invoice = invoiceService.getByIdForUpdate(invoiceService.getActiveByOrderId(orderId).id());
        requireGenerated(invoice);
        requireCollectible(orderId);
        for (Payment existing : paymentRepository.findByInvoiceIdOrderByCreatedAtDesc(invoice.id())) {
            if (existing.getStatus() != PaymentStatus.PENDING) continue;
            if (existing.getPersonalUpiToken() != null) return existing;
            throw new BusinessValidationException("Resolve the other pending payment before collecting UPI.");
        }
        BigDecimal due = invoice.grandTotal().subtract(netAmount(invoice.id(), SUCCESSFUL_STATUSES));
        validateAmount(due, "Outstanding balance");
        PaymentRequestDto request = new PaymentRequestDto();
        request.setOrderId(orderId);
        request.setPaymentMethod(com.myhourly.jewellery.payment.enums.PaymentMethod.UPI);
        request.setAmount(due);
        return savePending(request, recorder, null, token, invoice.id());
    }

    private PaymentResponseDto createPaymentInternal(PaymentRequestDto request, String createdBy, String mode, String personalToken) {
        if (request == null) {
            throw new BusinessValidationException(
                    "Payment request is required");
        }

        if (createdBy == null || createdBy.isBlank()) {
            throw new BusinessValidationException(
                    "The payment recorder must be identified");
        }

        validateOrderId(request.getOrderId());
        validateAmount(request.getAmount(), "Payment amount");

        if (request.getPaymentMethod() == null) {
            throw new BusinessValidationException(
                    "Payment method is required");
        }

        // Find the order's active invoice and lock it until this
        // transaction ends, so parallel payments cannot overpay it.
        InvoiceResponse invoice = invoiceService.getByIdForUpdate(
                invoiceService.getActiveByOrderId(request.getOrderId()).id());

        requireGenerated(invoice);
        requireCollectible(request.getOrderId());

        BigDecimal outstanding = invoice.grandTotal().subtract(
                netAmount(invoice.id(), RESERVED_STATUSES));

        if (request.getAmount().compareTo(outstanding) > 0) {
            throw new BusinessValidationException(
                    "Payment exceeds the outstanding invoice amount: "
                            + outstanding.max(BigDecimal.ZERO).toPlainString());
        }

        return PaymentMapper.toResponseDto(savePending(request, createdBy, mode, personalToken, invoice.id()));
    }

    private Payment savePending(PaymentRequestDto request, String createdBy, String mode, String personalToken,
                                Long invoiceId) {
        Payment payment = new Payment();
        payment.setPersonalUpiToken(personalToken);
        payment.setGatewayManaged(mode != null);
        payment.setGatewayMode(mode);
        payment.setInvoiceId(invoiceId);
        payment.setAmount(request.getAmount());
        payment.setPaymentMethod(request.getPaymentMethod());
        payment.setCreatedBy(createdBy.trim());
        payment.setExternalReference(
                normalizeReference(request.getExternalReference()));

        // Keep payment pending until the payment process confirms success.
        payment.setStatus(PaymentStatus.PENDING);
        payment.setRefundedAmount(BigDecimal.ZERO);

        return paymentRepository.save(payment);
    }

    @Transactional(readOnly = true)
    public List<PaymentResponseDto> getAllPayments() {
        return paymentRepository.findAll()
                .stream()
                .map(PaymentMapper::toResponseDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public PaymentResponseDto getPaymentById(Long id) {

        validateId(id);

        Payment payment = paymentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Payment not found: " + id));

        return PaymentMapper.toResponseDto(payment);
    }

    @Transactional(readOnly = true)
    public List<PaymentResponseDto> getPaymentsForInvoice(Long invoiceId) {

        validateInvoiceId(invoiceId);

        return paymentRepository.findByInvoiceIdOrderByCreatedAtDesc(invoiceId)
                .stream()
                .map(PaymentMapper::toResponseDto)
                .toList();
    }

    // Payments still waiting for confirmation (for example because the Order
    // module could not be updated). Staff can confirm them again later.
    @Transactional(readOnly = true)
    public List<PaymentResponseDto> getPendingPayments() {
        return paymentRepository
                .findByStatusOrderByCreatedAtDesc(PaymentStatus.PENDING)
                .stream()
                .map(PaymentMapper::toResponseDto)
                .toList();
    }

    // PENDING -> COMPLETED (payment confirmed by the configured process)
    private enum Confirmation { STAFF, DESK_GATEWAY, BACKGROUND_GATEWAY }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PaymentResponseDto confirmPayment(Long id) {
        return confirmInternal(id, Confirmation.STAFF, null, null, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PaymentResponseDto confirmGatewayPayment(Long id, boolean background) {
        return confirmInternal(id, background ? Confirmation.BACKGROUND_GATEWAY : Confirmation.DESK_GATEWAY, null, null, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public PaymentResponseDto verifyPersonalUpi(Long id, String reference, String admin, BigDecimal credit) {
        return confirmInternal(id, Confirmation.STAFF, reference, admin, credit);
    }

    private PaymentResponseDto confirmInternal(Long id, Confirmation channel, String reference, String admin, BigDecimal credit) {
        Payment payment = lockPending(id, PaymentStatus.COMPLETED);
        if (payment.isGatewayManaged() != (channel != Confirmation.STAFF)) {
            throw new BusinessValidationException("Gateway payments require verified gateway processing");
        }

        if (payment.getPersonalUpiToken() != null || admin != null) {
            if (payment.getPersonalUpiToken() == null || admin == null || admin.isBlank()
                    || reference == null || !reference.matches("[0-9]{12}")) {
                throw new BusinessValidationException("Personal UPI requires admin receipt verification");
            }
            if (paymentRepository.existsByExternalReference(reference)) {
                throw new BusinessValidationException("This UPI reference has already been recorded");
            }
            validateAmount(credit, "Received amount");
            if (credit.compareTo(payment.getAmount()) > 0) {
                throw new BusinessValidationException("Credit exceeds this checkout balance. Reconcile the bank credit first.");
            }
            // Replace the reservation with only the amount actually received.
            payment.setAmount(credit);
            payment.recordPersonalReceipt(reference, admin);
        }

        // Lock the invoice too and make sure it still accepts payments
        // (it may have been cancelled after this payment was created).
        InvoiceResponse invoice =
                invoiceService.getByIdForUpdate(payment.getInvoiceId());
        requireGenerated(invoice);

        transition(payment, PaymentStatus.COMPLETED);
        payment.setPaymentDate(LocalDateTime.now());
        PaymentResponseDto response = saveAndMap(payment);

        // When the money received reaches the invoice total, Billing marks
        // the invoice PAID.
        if (netAmount(invoice.id(), SUCCESSFUL_STATUSES)
                .compareTo(invoice.grandTotal()) >= 0) {
            invoiceService.updateStatus(invoice.id(), InvoiceStatus.PAID);
        }

        syncOrderPaymentStatus(payment.getId(), invoice, channel == Confirmation.BACKGROUND_GATEWAY);

        return response;
    }

    // PENDING -> FAILED
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PaymentResponseDto failPayment(Long id) {
        Payment payment = changePendingStatus(id, PaymentStatus.FAILED);
        return saveAndMap(payment);
    }

    // PENDING -> CANCELLED
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PaymentResponseDto cancelPayment(Long id) {
        Payment payment = changePendingStatus(id, PaymentStatus.CANCELLED);
        return saveAndMap(payment);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PaymentResponseDto recordRefund(
            Long id,
            BigDecimal refundAmount,
            String refundReason) {

        validateId(id);

        // Lock the payment row to prevent concurrent refund updates.
        Payment payment = paymentRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Payment not found: " + id));

        if (payment.getStatus() != PaymentStatus.COMPLETED
                && payment.getStatus() != PaymentStatus.PARTIALLY_REFUNDED) {
            throw new BusinessValidationException(
                    "Only successful payments can be refunded");
        }

        requireManual(payment);
        validateAmount(refundAmount, "Refund amount");

        if (refundReason == null || refundReason.isBlank()) {
            throw new BusinessValidationException(
                    "Refund reason is required");
        }

        BigDecimal paymentAmount = payment.getAmount();

        if (paymentAmount == null || paymentAmount.signum() <= 0) {
            throw new BusinessValidationException(
                    "Payment has an invalid amount");
        }

        BigDecimal refunded = payment.getRefundedAmount() == null
                ? BigDecimal.ZERO
                : payment.getRefundedAmount();

        BigDecimal remainingRefundable = paymentAmount.subtract(refunded);

        if (remainingRefundable.signum() <= 0
                || refundAmount.compareTo(remainingRefundable) > 0) {
            throw new BusinessValidationException(
                    "Refund exceeds the remaining refundable amount");
        }

        // Keep earlier refund reasons for audit instead of overwriting them.
        String newReason = refundReason.trim();
        String combinedReason = isBlank(payment.getRefundReason())
                ? newReason
                : payment.getRefundReason() + "; " + newReason;

        if (combinedReason.length() > MAX_REASON_LENGTH) {
            throw new BusinessValidationException(
                    "Refund reason history exceeds " + MAX_REASON_LENGTH
                            + " characters; use a shorter reason");
        }

        // Lock the invoice too, so a refund and a new payment cannot race.
        InvoiceResponse invoice =
                invoiceService.getByIdForUpdate(payment.getInvoiceId());

        BigDecimal totalRefunded = refunded.add(refundAmount);

        payment.setRefundedAmount(totalRefunded);
        payment.setRefundReason(combinedReason);

        // Status change goes through the validated transition rules.
        PaymentStatus newStatus = totalRefunded.compareTo(paymentAmount) == 0
                ? PaymentStatus.REFUNDED
                : PaymentStatus.PARTIALLY_REFUNDED;

        transition(payment, newStatus);

        PaymentResponseDto response = saveAndMap(payment);

        // If the refund drops the money received below the invoice total,
        // Billing moves the invoice from PAID back to GENERATED.
        if (invoice.status() == InvoiceStatus.PAID
                && netAmount(invoice.id(), SUCCESSFUL_STATUSES)
                        .compareTo(invoice.grandTotal()) < 0) {
            invoiceService.markUnpaid(invoice.id());
        }

        syncOrderPaymentStatus(payment.getId(), invoice, false);

        return response;
    }

    // Tells the Order module how much of the order is paid. This runs in the
    // same transaction, so the invoice, the payments and the order never
    // disagree. If the Order module fails, the whole confirm/refund rolls
    // back (a payment being confirmed stays PENDING and can be confirmed
    // again once the order problem is fixed) and the failure is logged with
    // both ids so the stuck payment can be found.
    private void syncOrderPaymentStatus(Long paymentId,
                                        InvoiceResponse invoice, boolean background) {
        BigDecimal received = netAmount(invoice.id(), SUCCESSFUL_STATUSES);

        OrderPaymentStatus status;
        if (received.compareTo(invoice.grandTotal()) >= 0) {
            status = OrderPaymentStatus.PAID;
        } else if (received.signum() > 0) {
            status = OrderPaymentStatus.PARTIALLY_PAID;
        } else {
            // Called only after a confirm or a refund: nothing left means
            // everything that was paid has been refunded.
            status = OrderPaymentStatus.REFUNDED;
        }

        try {
            if (background) {
                orderPaymentStatusUpdater.updateFromGateway(invoice.orderId(), status);
            } else {
                orderPaymentStatusUpdater.updatePaymentStatus(invoice.orderId(), status);
            }
        } catch (RuntimeException ex) {
            String reason = ex.getMessage() == null
                    ? ex.getClass().getSimpleName()
                    : ex.getMessage();

            log.error("Order update failed, payment {} was not changed: "
                            + "order {} could not be set to {} ({})",
                    paymentId, invoice.orderId(), status, reason, ex);

            throw new BusinessValidationException(
                    "Payment " + paymentId + " was not changed because order "
                            + invoice.orderId() + " could not be updated ("
                            + reason + "). Fix the order problem and try again.");
        }
    }

    // Saves an existing payment and flushes right away, so @PreUpdate has
    // already set updatedAt before the response DTO is built.
    private PaymentResponseDto saveAndMap(Payment payment) {
        Payment saved = paymentRepository.save(payment);
        paymentRepository.flush();
        return PaymentMapper.toResponseDto(saved);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public void cancelPersonalUpi(Long id) {
        Payment payment = lockPending(id, PaymentStatus.CANCELLED);
        if (payment.getPersonalUpiToken() == null) {
            throw new BusinessValidationException("Not a personal UPI payment");
        }
        transition(payment, PaymentStatus.CANCELLED);
        saveAndMap(payment);
    }

    private Payment changePendingStatus(Long id, PaymentStatus target) {
        Payment payment = lockPending(id, target);
        requireManual(payment);
        if (payment.getPersonalUpiToken() != null) {
            throw new BusinessValidationException("Use admin personal UPI cancellation after checking for credit");
        }
        transition(payment, target);
        return payment;
    }

    // Loads the payment with a row lock and checks that it is still PENDING.
    private Payment lockPending(Long id, PaymentStatus target) {

        validateId(id);

        // Lock the row so confirm/fail/cancel cannot race each other.
        Payment payment = paymentRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Payment not found: " + id));

        if (payment.getStatus() != PaymentStatus.PENDING) {
            throw new BusinessValidationException(
                    "Only pending payments can be moved to " + target
                            + "; current status: " + payment.getStatus());
        }

        return payment;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void failGatewayPayment(Long id) {
        Payment payment = lockPending(id, PaymentStatus.FAILED);
        if (!payment.isGatewayManaged()) throw new BusinessValidationException("Not a gateway payment");
        transition(payment, PaymentStatus.FAILED);
        saveAndMap(payment);
    }

    private void requireManual(Payment payment) {
        if (payment.isGatewayManaged()) {
            throw new BusinessValidationException("Gateway payments cannot be manually changed or refunded; no bank refund is supported");
        }
    }

    // Money counted for an invoice: payment amounts minus refunds,
    // for the given payment statuses.
    private BigDecimal netAmount(Long invoiceId,
                                 List<PaymentStatus> statuses) {
        BigDecimal paid = paymentRepository
                .sumAmountsByInvoiceIdAndStatusIn(invoiceId, statuses);
        BigDecimal refunded = paymentRepository
                .sumRefundedAmountsByInvoiceIdAndStatusIn(invoiceId, statuses);
        return paid.subtract(refunded);
    }

    private void requireGenerated(InvoiceResponse invoice) {
        if (invoice.status() != InvoiceStatus.GENERATED) {
            throw new BusinessValidationException(
                    "Payments are accepted only for GENERATED invoices; "
                            + "invoice " + invoice.id() + " is "
                            + invoice.status());
        }
    }

    private void transition(Payment payment, PaymentStatus newStatus) {
        try {
            payment.transitionTo(newStatus);
        } catch (IllegalStateException | IllegalArgumentException ex) {
            throw new BusinessValidationException(
                    ex.getMessage());
        }
    }

    private void validateOrderId(Long orderId) {
        if (orderId == null || orderId <= 0) {
            throw new BusinessValidationException(
                    "Order ID must be greater than zero");
        }
    }

    private void validateInvoiceId(Long invoiceId) {
        if (invoiceId == null || invoiceId <= 0) {
            throw new BusinessValidationException(
                    "Invoice ID must be greater than zero");
        }
    }

    private void validateId(Long id) {
        if (id == null || id <= 0) {
            throw new BusinessValidationException(
                    "Payment ID must be greater than zero");
        }
    }

    private void validateAmount(BigDecimal amount, String label) {
        if (amount == null || amount.compareTo(MIN_AMOUNT) < 0) {
            throw new BusinessValidationException(
                    label + " must be at least 0.01");
        }

        if (amount.stripTrailingZeros().scale() > 2) {
            throw new BusinessValidationException(
                    label + " cannot have more than 2 decimal places");
        }
    }

    // Blank reference means "no reference".
    private String normalizeReference(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}