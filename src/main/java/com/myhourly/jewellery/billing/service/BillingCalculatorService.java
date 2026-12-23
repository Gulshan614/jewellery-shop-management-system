package com.myhourly.jewellery.billing.service;

import com.myhourly.jewellery.billing.dto.BillCalculationRequest;
import com.myhourly.jewellery.billing.dto.BillCalculationResponse;
import com.myhourly.jewellery.billing.dto.BillItemRequest;
import com.myhourly.jewellery.billing.dto.BillItemResponse;
import com.myhourly.jewellery.billing.enums.DiscountType;
import com.myhourly.jewellery.billing.enums.MakingChargeType;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class BillingCalculatorService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal MAX_MAKING_CHARGE_PERCENT = HUNDRED;
    private static final BigDecimal MAX_DISCOUNT_PERCENT = HUNDRED;

    /** The largest amount that the DECIMAL(14,2) money columns of the invoice tables can hold. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999.99");

    private final BigDecimal taxRatePercent;

    public BillingCalculatorService(@Value("${billing.tax.rate-percent:3}") BigDecimal taxRatePercent) {
        // A bad tax rate is a configuration mistake, not a client error, so the app refuses to start.
        if (taxRatePercent == null || taxRatePercent.signum() < 0 || taxRatePercent.compareTo(HUNDRED) > 0) {
            throw new IllegalStateException(
                    "billing.tax.rate-percent must be between 0 and 100 but was " + taxRatePercent);
        }
        this.taxRatePercent = taxRatePercent;
    }

    public BillCalculationResponse calculate(BillCalculationRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw invalid("At least one item is required");
        }
        validateDiscount(request.discountType(), request.discountValue());

        List<BillItemResponse> lines = new ArrayList<>();
        for (int i = 0; i < request.items().size(); i++) {
            BillItemRequest item = request.items().get(i);
            validateItem(item, i);
            lines.add(calculateLine(item, i));
        }

        BigDecimal subtotal = lines.stream()
                .map(BillItemResponse::lineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertWithinLimit(subtotal, "subtotal");

        // The discount is never more than the subtotal, the taxable amount is never more than the
        // subtotal, and the tax is never more than the taxable amount (the rate is at most 100),
        // so only the subtotal and the grand total need a limit check.
        BigDecimal discount = calculateDiscount(subtotal, request.discountType(), request.discountValue());
        BigDecimal taxable = subtotal.subtract(discount);
        BigDecimal tax = money(taxable.multiply(taxRatePercent).divide(HUNDRED));
        BigDecimal grandTotal = taxable.add(tax);
        assertWithinLimit(grandTotal, "grand total");

        return new BillCalculationResponse(lines, subtotal, discount, taxable, tax, grandTotal);
    }

    private void validateItem(BillItemRequest item, int position) {
        String where = "items[" + position + "]: ";
        if (item == null) {
            throw invalid(where + "item is required");
        }
        if (item.netWeight() == null || item.netWeight().signum() <= 0) {
            throw invalid(where + "netWeight must be greater than zero");
        }
        if (item.ratePerGram() == null || item.ratePerGram().signum() <= 0) {
            throw invalid(where + "ratePerGram must be greater than zero");
        }
        if (item.makingChargeType() == null) {
            throw invalid(where + "makingChargeType is required");
        }
        if (item.makingChargeValue() == null || item.makingChargeValue().signum() < 0) {
            throw invalid(where + "makingChargeValue must not be negative");
        }
        if (item.makingChargeType() == MakingChargeType.PERCENTAGE
                && item.makingChargeValue().compareTo(MAX_MAKING_CHARGE_PERCENT) > 0) {
            throw invalid(where + "percentage makingChargeValue must not exceed " + MAX_MAKING_CHARGE_PERCENT);
        }
    }

    private void validateDiscount(DiscountType type, BigDecimal value) {
        if (type == null || type == DiscountType.NONE) {
            if (value != null && value.signum() != 0) {
                throw invalid("discountValue requires discountType PERCENTAGE or FLAT");
            }
            return;
        }
        if (value == null) {
            throw invalid("discountValue is required for discountType " + type);
        }
        if (value.signum() < 0) {
            throw invalid("discountValue must not be negative");
        }
        if (type == DiscountType.PERCENTAGE && value.compareTo(MAX_DISCOUNT_PERCENT) > 0) {
            throw invalid("percentage discountValue must not exceed " + MAX_DISCOUNT_PERCENT);
        }
    }

    // The item was already checked by validateItem, so only the amounts are worked out here.
    private BillItemResponse calculateLine(BillItemRequest item, int position) {
        String where = "items[" + position + "] ";

        BigDecimal metalValue = money(item.netWeight().multiply(item.ratePerGram()));
        assertWithinLimit(metalValue, where + "metal value");

        BigDecimal makingCharge = switch (item.makingChargeType()) {
            case PER_GRAM -> money(item.netWeight().multiply(item.makingChargeValue()));
            case PERCENTAGE -> money(metalValue.multiply(item.makingChargeValue())
                    .divide(HUNDRED, 2, RoundingMode.HALF_UP));
            case FIXED -> money(item.makingChargeValue());
        };
        assertWithinLimit(makingCharge, where + "making charge");

        BigDecimal lineTotal = money(metalValue.add(makingCharge));
        assertWithinLimit(lineTotal, where + "line total");

        return new BillItemResponse(item.productId(), metalValue, makingCharge, lineTotal);
    }

    // The discount type and value were already checked by validateDiscount.
    private BigDecimal calculateDiscount(BigDecimal subtotal, DiscountType type, BigDecimal value) {
        if (type == null || type == DiscountType.NONE) {
            return money(BigDecimal.ZERO);
        }

        BigDecimal discount = switch (type) {
            case PERCENTAGE -> money(subtotal.multiply(value).divide(HUNDRED, 2, RoundingMode.HALF_UP));
            case FLAT -> money(value);
            case NONE -> money(BigDecimal.ZERO);
        };

        if (discount.compareTo(subtotal) > 0) {
            throw invalid("Discount cannot exceed the bill subtotal");
        }
        return discount;
    }

    /** An amount above the column limit would fail in the database, so it is rejected here with a 400. */
    private void assertWithinLimit(BigDecimal amount, String label) {
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw invalid(label + " exceeds the maximum allowed amount of " + MAX_AMOUNT.toPlainString());
        }
    }

    private BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    // The one place that creates the shared exception.
    private static BusinessValidationException invalid(String message) {
        return new BusinessValidationException(message);
    }
}