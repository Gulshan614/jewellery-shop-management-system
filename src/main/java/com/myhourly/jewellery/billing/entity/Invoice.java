package com.myhourly.jewellery.billing.entity;

import com.myhourly.jewellery.billing.enums.InvoiceStatus;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "invoices")
public class Invoice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, length = 40)
    private String invoiceNumber;

    @Column(nullable = false)
    private Long customerId;

    private Long orderId;

    /**
     * Equals orderId while the invoice is active (GENERATED or PAID) and is empty once the invoice is
     * cancelled. The unique constraint lets MySQL refuse a second active invoice for one order even when
     * two requests arrive at the same moment. MySQL allows many empty values, so cancelled invoices
     * never block a new invoice.
     */
    @Column(name = "active_order_id", unique = true)
    private Long activeOrderId;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal subtotal;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal discountAmount;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal taxableAmount;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal taxAmount;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal grandTotal;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InvoiceStatus status;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    // Copy of the customer's details at invoicing time, so the printed invoice stays the same
    // even if the customer's details change or the customer is deactivated later.
    @Column(length = 255)
    private String customerName;

    @Column(length = 50)
    private String customerPhone;

    @Column(length = 255)
    private String customerEmail;

    @Column(length = 1000)
    private String customerAddress;

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<InvoiceItem> items = new ArrayList<>();

    protected Invoice() {
    }

    public Invoice(String invoiceNumber, Long customerId, Long orderId, BigDecimal subtotal,
                   BigDecimal discountAmount, BigDecimal taxableAmount, BigDecimal taxAmount,
                   BigDecimal grandTotal) {
        this.invoiceNumber = invoiceNumber;
        this.customerId = customerId;
        this.orderId = orderId;
        this.activeOrderId = orderId;
        this.subtotal = subtotal;
        this.discountAmount = discountAmount;
        this.taxableAmount = taxableAmount;
        this.taxAmount = taxAmount;
        this.grandTotal = grandTotal;
        this.status = InvoiceStatus.GENERATED;
        this.createdAt = LocalDateTime.now();
    }

    public void addItem(InvoiceItem item) {
        items.add(item);
        item.setInvoice(this);
    }

    public void assignInvoiceNumber(String invoiceNumber) {
        this.invoiceNumber = invoiceNumber;
    }

    public void assignCustomerSnapshot(String name, String phone, String email, String address) {
        this.customerName = name;
        this.customerPhone = phone;
        this.customerEmail = email;
        this.customerAddress = address;
    }

    public Long getId() { return id; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public Long getCustomerId() { return customerId; }
    public Long getOrderId() { return orderId; }
    public Long getActiveOrderId() { return activeOrderId; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscountAmount() { return discountAmount; }
    public BigDecimal getTaxableAmount() { return taxableAmount; }
    public BigDecimal getTaxAmount() { return taxAmount; }
    public BigDecimal getGrandTotal() { return grandTotal; }
    public InvoiceStatus getStatus() { return status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public String getCustomerName() { return customerName; }
    public String getCustomerPhone() { return customerPhone; }
    public String getCustomerEmail() { return customerEmail; }
    public String getCustomerAddress() { return customerAddress; }
    public List<InvoiceItem> getItems() { return items; }

    public void changeStatus(InvoiceStatus newStatus) {
        boolean allowed = switch (this.status) {
            case GENERATED -> newStatus == InvoiceStatus.PAID || newStatus == InvoiceStatus.CANCELLED;
            case PAID -> newStatus == InvoiceStatus.GENERATED;
            case CANCELLED -> false;
        };
        if (!allowed) {
            throw new BusinessValidationException(
                    "Invoice status cannot change from " + this.status + " to " + newStatus);
        }
        this.status = newStatus;
        if (newStatus == InvoiceStatus.CANCELLED) {
            // A cancelled invoice no longer holds its order, so a new invoice can be created.
            this.activeOrderId = null;
        }
    }
}