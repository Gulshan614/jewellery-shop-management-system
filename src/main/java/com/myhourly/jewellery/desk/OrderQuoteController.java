package com.myhourly.jewellery.desk;

import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.inventory.service.InventoryService;
import com.myhourly.jewellery.metalrate.service.MetalRateService;
import com.myhourly.jewellery.order.service.OrderPricing;
import com.myhourly.jewellery.product.service.ProductService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Read-only estimate. OrderService rechecks stock and the rate at creation. */
@RestController
@ConditionalOnProperty(name="payment.gateway.enabled", havingValue="true")
@RequestMapping("/api/payment-gateway/${payment.gateway.mode:sandbox}/desk")
public class OrderQuoteController {
    private final ProductService products;
    private final MetalRateService rates;
    private final InventoryService inventory;
    private final BigDecimal taxRate;

    public OrderQuoteController(ProductService products, MetalRateService rates, InventoryService inventory,
                                @Value("${billing.tax.rate-percent:3}") BigDecimal taxRate) {
        this.products = products;
        this.rates = rates;
        this.inventory = inventory;
        this.taxRate = taxRate;
    }

    public record QuoteRequest(@NotNull @Positive Long productId, @Min(1) @Max(1000) int quantity,
                               @NotNull @PositiveOrZero @Digits(integer=12,fraction=2) BigDecimal discount) {}
    public record Quote(BigDecimal ratePerGram, BigDecimal makingCharge, BigDecimal subtotal,
                        BigDecimal discount, BigDecimal tax, BigDecimal grandTotal) {}

    @PostMapping("/quote")
    @PreAuthorize("hasAnyRole('ADMIN','SALES_STAFF')")
    @Transactional(readOnly=true)
    public Quote quote(@Valid @RequestBody QuoteRequest request) {
        var product = products.getById(request.productId());
        if (!product.active() || inventory.getInventory(product.id()).getAvailableQuantity() < request.quantity()) {
            throw new BusinessValidationException("Product unavailable or insufficient stock");
        }
        var metal = rates.calculateMetalValue(product.metalType(), product.purity(), product.netWeight(), null);
        var making = OrderPricing.makingCharge(product.makingChargeType(), product.makingChargeValue(),
                product.netWeight(), metal.metalValue());
        var subtotal = OrderPricing.lineTotal(metal.metalValue(), making, request.quantity());
        var taxable = subtotal.subtract(request.discount());
        if (taxable.signum() <= 0) throw new BusinessValidationException("Discount must be below the subtotal");
        var tax = OrderPricing.tax(taxable, taxRate);
        return new Quote(metal.ratePerGram(), making, subtotal, request.discount(), tax, taxable.add(tax));
    }
}
