package com.myhourly.jewellery.order.service;

import com.myhourly.jewellery.audit.enums.AuditAction;
import com.myhourly.jewellery.audit.service.AuditService;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.common.exception.InsufficientStockException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.common.response.PageResponse;
import com.myhourly.jewellery.inventory.event.OrderEvent;
import com.myhourly.jewellery.inventory.event.OrderItemPayload;
import com.myhourly.jewellery.inventory.service.InventoryService;
import com.myhourly.jewellery.metalrate.dto.MetalValueResponse;
import com.myhourly.jewellery.metalrate.service.MetalRateService;
import com.myhourly.jewellery.order.customer.CustomerLookup;
import com.myhourly.jewellery.order.dto.CreateOrderRequest;
import com.myhourly.jewellery.order.dto.OrderItemRequest;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.entity.OrderItem;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.enums.PaymentStatus;
import com.myhourly.jewellery.order.event.OrderStockEvent;
import com.myhourly.jewellery.order.mapper.OrderMapper;
import com.myhourly.jewellery.order.repository.OrderRepository;
import com.myhourly.jewellery.product.entity.Product;
import com.myhourly.jewellery.product.repository.ProductRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

@Service
@Transactional(readOnly = true)
public class OrderService {

    public static final int MAX_PAGE_SIZE = 100;
    public static final String AUDIT_TARGET_TYPE = "ORDER";

    private static final String NUMBER_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int NUMBER_SUFFIX_LENGTH = 8;
    private static final int NUMBER_ATTEMPTS = 5;
    private static final DateTimeFormatter NUMBER_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final MetalRateService metalRateService;
    private final InventoryService inventoryService;
    private final CustomerLookup customerLookup;
    private final OrderMapper mapper;
    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final BigDecimal taxRatePercent;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public OrderService(OrderRepository orderRepository,
                        ProductRepository productRepository,
                        MetalRateService metalRateService,
                        InventoryService inventoryService,
                        CustomerLookup customerLookup,
                        OrderMapper mapper,
                        AuditService auditService,
                        ApplicationEventPublisher eventPublisher,
                        @Value("${billing.tax.rate-percent:3}") BigDecimal taxRatePercent) {
        this(orderRepository, productRepository, metalRateService, inventoryService, customerLookup,
                mapper, auditService, eventPublisher, taxRatePercent, Clock.systemDefaultZone());
    }

    OrderService(OrderRepository orderRepository,
                 ProductRepository productRepository,
                 MetalRateService metalRateService,
                 InventoryService inventoryService,
                 CustomerLookup customerLookup,
                 OrderMapper mapper,
                 AuditService auditService,
                 ApplicationEventPublisher eventPublisher,
                 BigDecimal taxRatePercent,
                 Clock clock) {
        // Same property and limits as billing, so order and invoice always use one tax rate.
        if (taxRatePercent == null || taxRatePercent.signum() < 0 || taxRatePercent.compareTo(HUNDRED) > 0) {
            throw new IllegalStateException(
                    "billing.tax.rate-percent must be between 0 and 100 but was " + taxRatePercent);
        }
        this.orderRepository = orderRepository;
        this.productRepository = productRepository;
        this.metalRateService = metalRateService;
        this.inventoryService = inventoryService;
        this.customerLookup = customerLookup;
        this.mapper = mapper;
        this.auditService = auditService;
        this.eventPublisher = eventPublisher;
        this.taxRatePercent = OrderPricing.money(taxRatePercent);
        this.clock = clock;
    }

    // =====================================================================
    // Create
    // =====================================================================

    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request) {
        requireEachProductOnce(request);
        requireActiveCustomer(request.customerId());

        String user = currentUser();
        LocalDateTime now = now();
        Order order = new Order(newOrderNumber(now), request.customerId(), user, now);

        BigDecimal subtotal = BigDecimal.ZERO;
        for (OrderItemRequest line : request.items()) {
            OrderItem item = priceLine(line);
            order.addItem(item);
            subtotal = subtotal.add(item.getLineTotal());
        }
        subtotal = OrderPricing.money(subtotal);

        BigDecimal discount = OrderPricing.money(
                request.discountAmount() == null ? BigDecimal.ZERO : request.discountAmount());
        if (discount.compareTo(subtotal) > 0) {
            throw new BusinessValidationException(
                    "discountAmount " + discount + " must not exceed the order subtotal " + subtotal);
        }
        BigDecimal taxable = subtotal.subtract(discount);
        BigDecimal tax = OrderPricing.tax(taxable, taxRatePercent);
        order.applyTotals(subtotal, discount, taxRatePercent, tax, OrderPricing.money(taxable.add(tax)));

        Order saved = orderRepository.save(order);
        auditService.log(AuditAction.ORDER_CREATED, AUDIT_TARGET_TYPE, saved.getId(),
                saved.getOrderNumber() + " for customer " + saved.getCustomerId()
                        + ", " + saved.getItems().size() + " item(s), total " + saved.getTotalAmount());
        return mapper.toResponse(saved);
    }

    private OrderItem priceLine(OrderItemRequest line) {
        int quantity = line.quantity();
        Product product = productRepository.findById(line.productId())
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id " + line.productId()));
        if (!product.isActive()) {
            throw new BusinessValidationException("Product " + product.getId() + " is inactive and cannot be ordered");
        }
        requireStock(product.getId(), quantity);

        MetalValueResponse metal = metalRateService.calculateMetalValue(
                product.getMetalType(), product.getPurity(), product.getNetWeight(), null);
        BigDecimal makingCharge = OrderPricing.makingCharge(
                product.getMakingChargeType(), product.getMakingChargeValue(),
                product.getNetWeight(), metal.metalValue());

        return new OrderItem(
                product.getId(),
                product.getSku(),
                product.getName(),
                quantity,
                product.getNetWeight(),
                metal.rateId(),
                metal.ratePerGram(),
                metal.metalValue(),
                makingCharge,
                OrderPricing.lineTotal(metal.metalValue(), makingCharge, quantity));
    }

    // =====================================================================
    // Read
    // =====================================================================

    public OrderResponse getById(Long id) {
        return mapper.toResponse(findById(id));
    }

    public OrderResponse getByOrderNumber(String orderNumber) {
        return mapper.toResponse(orderRepository.findByOrderNumber(orderNumber)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with number " + orderNumber)));
    }

    public PageResponse<OrderResponse> search(Long customerId, OrderStatus status, int page, int size) {
        if (page < 0) {
            throw new BusinessValidationException("Page index must not be negative");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessValidationException("Page size must be between 1 and " + MAX_PAGE_SIZE);
        }
        PageRequest pageable = PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        return PageResponse.from(orderRepository.search(customerId, status, pageable).map(mapper::toResponse));
    }

    // =====================================================================
    // Status changes
    // =====================================================================

    @Transactional
    public OrderResponse updateStatus(Long id, OrderStatus newStatus) {
        Order order = findById(id);
        OrderStatus current = order.getOrderStatus();
        if (!current.canMoveTo(newStatus)) {
            throw new BusinessValidationException(
                    "Order " + order.getOrderNumber() + " cannot move from " + current + " to " + newStatus);
        }
        if (newStatus == OrderStatus.CONFIRMED) {
            // Same rule as on create: the customer may have been deactivated while the order was pending.
            // Cancelling or rejecting such an order is still allowed.
            requireActiveCustomer(order.getCustomerId());
        }

        order.changeStatus(newStatus, currentUser(), now());
        Order saved = orderRepository.saveAndFlush(order);

        OrderStockEvent stockEvent = null;
        if (newStatus == OrderStatus.CONFIRMED) {
            stockEvent = OrderStockEvent.confirmed(saved, clock.instant());
        } else if (newStatus == OrderStatus.CANCELLED && current.holdsStock()) {
            stockEvent = OrderStockEvent.cancelled(saved, clock.instant());
        }
        if (stockEvent != null) {
            // Move the stock now, inside this transaction, with inventory's atomic deduct/restore.
            // If inventory refuses (e.g. another order took the last pieces), the status change rolls
            // back with it: the caller gets 409 and the order keeps its old status. Two orders can
            // therefore never be confirmed against the same stock.
            inventoryService.processOrderEvent(toInventoryEvent(stockEvent));
            // Still published to Kafka after commit for other listeners. Inventory's own listener
            // skips it because this event_id is already recorded as processed.
            eventPublisher.publishEvent(stockEvent);
        }
        auditService.log(AuditAction.ORDER_STATUS_CHANGED, AUDIT_TARGET_TYPE, saved.getId(),
                saved.getOrderNumber() + " " + current + " -> " + newStatus);
        return mapper.toResponse(saved);
    }

    /** Payment status change by a logged-in user (REST endpoint, or Payment acting for a user). */
    @Transactional
    public OrderResponse updatePaymentStatus(Long id, PaymentStatus newStatus) {
        return applyPaymentStatus(id, newStatus, this::currentUser,
                (saved, details) -> auditService.log(
                        AuditAction.ORDER_PAYMENT_STATUS_CHANGED, AUDIT_TARGET_TYPE, saved.getId(), details));
    }

    /**
     * Payment status change made by the application itself, with no logged-in user: the payment
     * gateway webhook and the scheduled reconcile job. Same rules as {@link #updatePaymentStatus};
     * the order's updated_by and the audit row record {@code "system:<source>"}.
     * Not exposed over REST. Paths that have a logged-in user must use updatePaymentStatus instead.
     */
    @Transactional
    public OrderResponse updatePaymentStatusFromSystem(Long id, PaymentStatus newStatus, String source) {
        String actor = AuditService.systemActor(source);
        return applyPaymentStatus(id, newStatus, () -> actor,
                (saved, details) -> auditService.logSystem(
                        AuditAction.ORDER_PAYMENT_STATUS_CHANGED, AUDIT_TARGET_TYPE, saved.getId(), details, source));
    }

    private OrderResponse applyPaymentStatus(Long id, PaymentStatus newStatus, Supplier<String> actor,
                                             BiConsumer<Order, String> audit) {
        Order order = findById(id);
        PaymentStatus current = order.getPaymentStatus();
        if (!current.canMoveTo(newStatus)) {
            throw new BusinessValidationException(
                    "Payment of order " + order.getOrderNumber() + " cannot move from " + current + " to " + newStatus);
        }
        OrderStatus orderStatus = order.getOrderStatus();
        if ((orderStatus == OrderStatus.CANCELLED || orderStatus == OrderStatus.REJECTED)
                && newStatus != PaymentStatus.REFUNDED) {
            throw new BusinessValidationException(
                    "Order " + order.getOrderNumber() + " is " + orderStatus + "; only a refund can be recorded");
        }

        order.changePaymentStatus(newStatus, actor.get(), now());
        Order saved = orderRepository.saveAndFlush(order);
        audit.accept(saved, saved.getOrderNumber() + " payment " + current + " -> " + newStatus);
        return mapper.toResponse(saved);
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    private Order findById(Long id) {
        return orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id " + id));
    }

    private void requireEachProductOnce(CreateOrderRequest request) {
        Set<Long> seen = new HashSet<>();
        for (OrderItemRequest item : request.items()) {
            if (!seen.add(item.productId())) {
                throw new BusinessValidationException(
                        "Product " + item.productId() + " is listed more than once; use quantity instead");
            }
        }
    }

    private void requireActiveCustomer(Long customerId) {
        boolean active = customerLookup.findActiveFlag(customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Customer not found with id " + customerId));
        if (!active) {
            throw new BusinessValidationException("Customer " + customerId + " is inactive and cannot place orders");
        }
    }

    private static OrderEvent toInventoryEvent(OrderStockEvent event) {
        return new OrderEvent(event.eventId(), event.eventType(), event.orderId(),
                event.items().stream()
                        .map(item -> new OrderItemPayload(item.productId(), item.quantity()))
                        .toList());
    }

    private void requireStock(Long productId, int quantity) {
        if (!inventoryService.checkAvailability(productId, quantity)) {
            throw new InsufficientStockException(
                    "Insufficient stock for product " + productId + " (requested " + quantity + ")");
        }
    }

    /** Format ORD-yyyyMMdd-XXXXXXXX; retried on the rare clash with an existing number. */
    private String newOrderNumber(LocalDateTime now) {
        String prefix = "ORD-" + now.format(NUMBER_DATE) + "-";
        for (int attempt = 0; attempt < NUMBER_ATTEMPTS; attempt++) {
            StringBuilder number = new StringBuilder(prefix);
            for (int i = 0; i < NUMBER_SUFFIX_LENGTH; i++) {
                number.append(NUMBER_ALPHABET.charAt(random.nextInt(NUMBER_ALPHABET.length())));
            }
            String candidate = number.toString();
            if (!orderRepository.existsByOrderNumber(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not generate a unique order number");
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
    }

    private String currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken
                || authentication.getName() == null
                || authentication.getName().isBlank()) {
            throw new IllegalStateException("An authenticated user is required to change orders");
        }
        return authentication.getName();
    }
}
