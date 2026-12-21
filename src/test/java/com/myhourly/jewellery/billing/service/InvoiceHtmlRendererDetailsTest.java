package com.myhourly.jewellery.billing.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.myhourly.jewellery.billing.dto.InvoiceItemResponse;
import com.myhourly.jewellery.billing.dto.InvoiceResponse;
import com.myhourly.jewellery.billing.enums.InvoiceStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class InvoiceHtmlRendererDetailsTest {

    private final InvoiceHtmlRenderer renderer = new InvoiceHtmlRenderer();

    private InvoiceItemResponse item() {
        return new InvoiceItemResponse(1L, 2, new BigDecimal("10.000"), new BigDecimal("6000.00"),
                new BigDecimal("120000.00"), new BigDecimal("10000.00"), new BigDecimal("130000.00"));
    }

    private InvoiceResponse invoice(String name, String phone, String email, String address) {
        return new InvoiceResponse(1L, "INV-000001", 1L, 100L, InvoiceStatus.GENERATED,
                LocalDateTime.now(), List.of(item()),
                new BigDecimal("130000.00"), new BigDecimal("0.00"), new BigDecimal("130000.00"),
                new BigDecimal("3900.00"), new BigDecimal("133900.00"),
                name, phone, email, address);
    }

    @Test
    void showsQuantityAndCustomerDetails() {
        String html = renderer.render(invoice("Asha Rao", "9876543210", "asha@example.com",
                "12 Palace Road, Mysuru"));

        assertTrue(html.contains("Asha Rao"));
        assertTrue(html.contains("9876543210"));
        assertTrue(html.contains("asha@example.com"));
        assertTrue(html.contains("12 Palace Road, Mysuru"));
        assertTrue(html.contains("<td>2</td>"));
        assertTrue(html.contains("133900.00"));
    }

    @Test
    void escapesSpecialCharactersInCustomerText() {
        String html = renderer.render(invoice("<script>alert(1)</script>", "1", "a@b.c", "Tom & Co"));

        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(html.contains("Tom &amp; Co"));
    }

    @Test
    void invoiceWithoutCustomerDetailsStillRenders() {
        InvoiceResponse older = new InvoiceResponse(1L, "INV-000001", 1L, 100L, InvoiceStatus.GENERATED,
                LocalDateTime.now(), List.of(item()),
                new BigDecimal("130000.00"), new BigDecimal("0.00"), new BigDecimal("130000.00"),
                new BigDecimal("3900.00"), new BigDecimal("133900.00"));

        String html = renderer.render(older);

        assertTrue(html.contains("INV-000001"));
        assertTrue(html.contains("<strong>Name:</strong> -"));
    }
}