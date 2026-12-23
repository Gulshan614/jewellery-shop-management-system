package com.myhourly.jewellery.billing.service;

import com.myhourly.jewellery.billing.dto.InvoiceCreateRequest;
import com.myhourly.jewellery.billing.dto.InvoiceItemResponse;
import com.myhourly.jewellery.billing.dto.InvoiceResponse;
import com.myhourly.jewellery.billing.entity.Invoice;
import com.myhourly.jewellery.billing.entity.InvoiceItem;
import com.myhourly.jewellery.billing.enums.InvoiceStatus;
import com.myhourly.jewellery.billing.repository.InvoiceRepository;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.common.exception.DuplicateResourceException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.customer.dto.CustomerResponseDto;
import com.myhourly.jewellery.customer.service.CustomerService;
import com.myhourly.jewellery.order.dto.OrderItemResponse;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.service.OrderService;
import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InvoiceService {

    private static final String INVOICE_NUMBER_FORMAT = "INV-%06d";

    private static final Set<OrderStatus> INVOICEABLE_ORDER_STATUSES =
            EnumSet.of(OrderStatus.CONFIRMED, OrderStatus.READY_FOR_BILLING);

    private final InvoiceRepository repository;
    private final ObjectProvider<InvoiceCancellationCheck> cancellationChecks;
    private final OrderService orderService;
    private final CustomerService customerService;

    public InvoiceService(InvoiceRepository repository,
                          ObjectProvider<InvoiceCancellationCheck> cancellationChecks,
                          OrderService orderService, CustomerService customerService) {
        this.repository = repository;
        this.cancellationChecks = cancellationChecks;
        this.orderService = orderService;
        this.customerService = customerService;
    }

    /**
     * Creates the invoice for an order. Everything comes from the order and its customer, never from
     * the client. The invoice copies the order's own amounts, because the Order module already prices
     * the order with the same billing.tax.rate-percent. Nothing is written back to the order.
     * Checks run in this order: the order exists, its status is invoiceable, the customer exists,
     * no active invoice exists for the order, and the order's amounts add up.
     * The unique active_order_id column is the final guard when two requests arrive at the same moment.
     */
    @Transactional
    public InvoiceResponse createInvoice(InvoiceCreateRequest request) {
        OrderResponse order = orderService.getById(request.orderId());
        assertInvoiceable(order);
        CustomerResponseDto customer = customerService.getCustomerById(order.customerId());
        if (repository.existsByOrderIdAndStatusNot(order.id(), InvoiceStatus.CANCELLED)) {
            throw new DuplicateResourceException(
                    "An active invoice already exists for order " + order.id());
        }
        assertAmountsAddUp(order);

        BigDecimal taxable = order.subtotalAmount().subtract(order.discountAmount());

        // The invoice number is derived from the database-generated id, so it is left
        // null here and assigned below, inside the same transaction.
        Invoice invoice = new Invoice(null, order.customerId(), order.id(),
                order.subtotalAmount(), order.discountAmount(), taxable,
                order.taxAmount(), order.totalAmount());
        invoice.assignCustomerSnapshot(customer.getName(), customer.getPhone(),
                customer.getEmail(), customer.getAddress());

        for (OrderItemResponse line : order.items()) {
            // The order stores metal value and making charge per piece. The invoice line keeps the
            // weight and rate of one piece, and the metal value and making charge of all pieces.
            BigDecimal quantity = BigDecimal.valueOf(line.quantity());
            invoice.addItem(new InvoiceItem(line.productId(), line.quantity(), line.netWeight(),
                    line.ratePerGram(), line.metalValue().multiply(quantity),
                    line.makingCharge().multiply(quantity), line.lineTotal()));
        }

        Invoice saved;
        try {
            saved = repository.saveAndFlush(invoice);
        } catch (DataIntegrityViolationException ex) {
            // The check above passed, but another request saved an active invoice for this order first.
            throw new DuplicateResourceException("An active invoice already exists for order "
                    + order.id() + " (created by another request at the same time)");
        }
        saved.assignInvoiceNumber(String.format(INVOICE_NUMBER_FORMAT, saved.getId()));
        return toResponse(saved);
    }

    private void assertInvoiceable(OrderResponse order) {
        if (!INVOICEABLE_ORDER_STATUSES.contains(order.orderStatus())) {
            throw new BusinessValidationException("Order " + order.id() + " has status "
                    + order.orderStatus()
                    + " and cannot be invoiced. Only CONFIRMED or READY_FOR_BILLING orders can be invoiced");
        }
    }

    /** Refuses an order whose own numbers do not add up, so a bad order can never produce a bad invoice. */
    private void assertAmountsAddUp(OrderResponse order) {
        List<OrderItemResponse> lines = order.items();
        if (lines == null || lines.isEmpty()) {
            throw new BusinessValidationException("Order " + order.id() + " has no items to invoice");
        }
        BigDecimal linesTotal = BigDecimal.ZERO;
        for (OrderItemResponse line : lines) {
            if (line.quantity() < 1) {
                throw new BusinessValidationException(
                        "Order " + order.id() + " has an item with a quantity below 1");
            }
            linesTotal = linesTotal.add(line.lineTotal());
        }
        BigDecimal taxable = order.subtotalAmount().subtract(order.discountAmount());
        boolean linesMatch = linesTotal.compareTo(order.subtotalAmount()) == 0;
        boolean totalMatches = taxable.add(order.taxAmount()).compareTo(order.totalAmount()) == 0;
        if (!linesMatch || !totalMatches) {
            throw new BusinessValidationException(
                    "Order " + order.id() + " has amounts that do not add up and cannot be invoiced");
        }
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getById(Long id) {
        return toResponse(repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice not found with id " + id)));
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getByInvoiceNumber(String invoiceNumber) {
        return toResponse(repository.findByInvoiceNumber(invoiceNumber)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Invoice not found with number " + invoiceNumber)));
    }

    @Transactional(readOnly = true)
    public List<InvoiceResponse> getByOrderId(Long orderId) {
        return repository.findByOrderId(orderId).stream().map(this::toResponse).toList();
    }

    /** The one non-cancelled invoice of an order. Note that a PAID invoice is still active. */
    @Transactional(readOnly = true)
    public InvoiceResponse getActiveByOrderId(Long orderId) {
        return toResponse(repository.findByOrderIdAndStatusNot(orderId, InvoiceStatus.CANCELLED)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No active invoice found for order " + orderId)));
    }

    /**
     * Locks the invoice row until the caller's transaction ends. MANDATORY makes it fail when
     * the caller has no transaction, because the lock would be released immediately.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public InvoiceResponse getByIdForUpdate(Long id) {
        return toResponse(findForUpdate(id));
    }

    /**
     * GENERATED to PAID or CANCELLED. Safe to repeat: when the invoice already has the requested
     * status, it is returned unchanged and nothing runs again (a second cancel does not repeat the
     * payment check). Cancelling runs every registered cancellation check.
     * <p>
     * There is deliberately no role check here. Payment calls this method from paths that have no
     * logged-in user (the public gateway webhook and the scheduled reconcile job). Who may call it
     * from outside is decided at the entry points: the PATCH endpoint in InvoiceController is
     * ADMIN only and accepts CANCELLED only, and Payment's own controllers protect its endpoints.
     */
    @Transactional
    public InvoiceResponse updateStatus(Long id, InvoiceStatus newStatus) {
        if (newStatus == InvoiceStatus.GENERATED) {
            throw new BusinessValidationException(
                    "An invoice can only be set back to GENERATED through the refund flow");
        }
        Invoice invoice = findForUpdate(id);
        if (invoice.getStatus() == newStatus) {
            return toResponse(invoice);
        }
        if (newStatus == InvoiceStatus.CANCELLED) {
            InvoiceResponse current = toResponse(invoice);
            cancellationChecks.orderedStream().forEach(check -> check.assertCanCancel(current));
        }
        invoice.changeStatus(newStatus);
        return toResponse(invoice);
    }

    /**
     * For the Payment module: PAID back to GENERATED after a refund drops the net paid amount.
     * Not exposed over REST. Safe to repeat: an invoice that is already GENERATED is returned
     * unchanged. No role check here, for the same reason as updateStatus: the caller is Payment,
     * and Payment's refund endpoint decides who may refund (ADMIN only).
     */
    @Transactional
    public InvoiceResponse markUnpaid(Long id) {
        Invoice invoice = findForUpdate(id);
        if (invoice.getStatus() == InvoiceStatus.GENERATED) {
            return toResponse(invoice);
        }
        invoice.changeStatus(InvoiceStatus.GENERATED);
        return toResponse(invoice);
    }

    /**
     * Called when an order is cancelled, inside the order's own transaction. A GENERATED invoice is
     * cancelled with the order (the usual cancellation checks still run, so Payment can still block
     * it). A PAID invoice blocks the order cancel: the exception rolls back the whole cancel,
     * including the stock that was given back, until the payment is refunded. Safe to repeat: an
     * order without an active invoice is left alone.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelForCancelledOrder(Long orderId, String orderNumber) {
        Invoice active = repository.findByOrderIdAndStatusNot(orderId, InvoiceStatus.CANCELLED)
                .flatMap(invoice -> repository.findByIdForUpdate(invoice.getId()))
                .orElse(null);
        if (active == null || active.getStatus() == InvoiceStatus.CANCELLED) {
            return;
        }
        if (active.getStatus() == InvoiceStatus.PAID) {
            throw new BusinessValidationException("Order " + orderNumber + " cannot be cancelled because invoice "
                    + active.getInvoiceNumber() + " is PAID. Refund the payment first");
        }
        updateStatus(active.getId(), InvoiceStatus.CANCELLED);
    }

    private Invoice findForUpdate(Long id) {
        return repository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice not found with id " + id));
    }

    private InvoiceResponse toResponse(Invoice invoice) {
        List<InvoiceItemResponse> items = invoice.getItems().stream()
                .map(i -> new InvoiceItemResponse(i.getProductId(), i.getQuantity(), i.getNetWeight(),
                        i.getRatePerGram(), i.getMetalValue(), i.getMakingCharge(), i.getLineTotal()))
                .toList();
        return new InvoiceResponse(invoice.getId(), invoice.getInvoiceNumber(),
                invoice.getCustomerId(), invoice.getOrderId(), invoice.getStatus(),
                invoice.getCreatedAt(), items, invoice.getSubtotal(), invoice.getDiscountAmount(),
                invoice.getTaxableAmount(), invoice.getTaxAmount(), invoice.getGrandTotal(),
                invoice.getCustomerName(), invoice.getCustomerPhone(),
                invoice.getCustomerEmail(), invoice.getCustomerAddress());
    }
}