package com.myhourly.jewellery.order.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * One product line of an order, with the prices that applied when the order was placed.
 * Per-piece values: netWeight, metalValue, makingCharge. Line value: lineTotal = (metalValue + makingCharge) x quantity,
 * before discount and tax (those are applied once on the whole order).
 * The sales reports module reads product_id, quantity, net_weight and line_total.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "order_items")
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "product_sku", length = 50)
    private String productSku;

    @Column(name = "product_name", nullable = false, length = 150)
    private String productName;

    @Column(name = "quantity", nullable = false)
    private Integer quantity;

    @Column(name = "net_weight", nullable = false, precision = 12, scale = 3)
    private BigDecimal netWeight;

    @Column(name = "metal_rate_id", nullable = false)
    private Long metalRateId;

    @Column(name = "rate_per_gram", nullable = false, precision = 12, scale = 2)
    private BigDecimal ratePerGram;

    @Column(name = "metal_value", nullable = false, precision = 14, scale = 2)
    private BigDecimal metalValue;

    @Column(name = "making_charge", nullable = false, precision = 14, scale = 2)
    private BigDecimal makingCharge;

    @Column(name = "line_total", nullable = false, precision = 14, scale = 2)
    private BigDecimal lineTotal;

    public OrderItem(Long productId, String productSku, String productName, int quantity,
                     BigDecimal netWeight, Long metalRateId, BigDecimal ratePerGram,
                     BigDecimal metalValue, BigDecimal makingCharge, BigDecimal lineTotal) {
        this.productId = productId;
        this.productSku = productSku;
        this.productName = productName;
        this.quantity = quantity;
        this.netWeight = netWeight;
        this.metalRateId = metalRateId;
        this.ratePerGram = ratePerGram;
        this.metalValue = metalValue;
        this.makingCharge = makingCharge;
        this.lineTotal = lineTotal;
    }

    void attachTo(Order order) {
        this.order = order;
    }
}
