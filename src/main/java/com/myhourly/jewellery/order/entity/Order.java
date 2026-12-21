package com.myhourly.jewellery.order.entity;

import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.enums.PaymentStatus;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A customer order. All amounts are calculated by the server (see OrderService) and stored as a
 * snapshot, so later changes to gold rates or product making charges do not change past orders.
 * <p>
 * The customer is referenced by id only, like other cross-module links (inventory.productId,
 * billing.customerId), so this module does not depend on the customer module's classes.
 * Column names are read directly by the sales reports module; do not rename them.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "orders", indexes = {
        @Index(name = "idx_orders_customer_id", columnList = "customer_id"),
        @Index(name = "idx_orders_status_created", columnList = "order_status, created_at")
})
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_number", nullable = false, unique = true, length = 30)
    private String orderNumber;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_status", nullable = false, length = 30)
    private OrderStatus orderStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 30)
    private PaymentStatus paymentStatus;

    @Column(name = "subtotal_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal subtotalAmount;

    @Column(name = "discount_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal discountAmount;

    @Column(name = "tax_rate_percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal taxRatePercent;

    @Column(name = "tax_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal taxAmount;

    @Column(name = "total_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalAmount;

    @BatchSize(size = 50)
    @OrderBy("id ASC")
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OrderItem> items = new ArrayList<>();

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by", length = 100)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Optimistic lock: two people changing the same order at once cannot both win silently. */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    public Order(String orderNumber, Long customerId, String createdBy, LocalDateTime now) {
        this.orderNumber = orderNumber;
        this.customerId = customerId;
        this.orderStatus = OrderStatus.PENDING;
        this.paymentStatus = PaymentStatus.UNPAID;
        this.createdBy = createdBy;
        this.createdAt = now;
        this.updatedBy = createdBy;
        this.updatedAt = now;
    }

    public void addItem(OrderItem item) {
        items.add(item);
        item.attachTo(this);
    }

    public List<OrderItem> getItems() {
        return Collections.unmodifiableList(items);
    }

    public void applyTotals(BigDecimal subtotal, BigDecimal discount, BigDecimal taxRatePercent,
                            BigDecimal tax, BigDecimal total) {
        this.subtotalAmount = subtotal;
        this.discountAmount = discount;
        this.taxRatePercent = taxRatePercent;
        this.taxAmount = tax;
        this.totalAmount = total;
    }

    /** Callers must check {@link OrderStatus#canMoveTo} first; this only records the change. */
    public void changeStatus(OrderStatus status, String user, LocalDateTime now) {
        this.orderStatus = status;
        touch(user, now);
    }

    /** Callers must check {@link PaymentStatus#canMoveTo} first; this only records the change. */
    public void changePaymentStatus(PaymentStatus status, String user, LocalDateTime now) {
        this.paymentStatus = status;
        touch(user, now);
    }

    private void touch(String user, LocalDateTime now) {
        this.updatedBy = user;
        this.updatedAt = now;
    }
}
