package com.myhourly.jewellery.billing.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.myhourly.jewellery.billing.dto.InvoiceResponse;
import com.myhourly.jewellery.billing.entity.Invoice;
import com.myhourly.jewellery.billing.enums.InvoiceStatus;
import com.myhourly.jewellery.billing.repository.InvoiceRepository;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.customer.service.CustomerService;
import com.myhourly.jewellery.order.service.OrderService;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class InvoiceStatusRulesTest {

    @Mock
    private InvoiceRepository repository;

    @Mock
    private OrderService orderService;

    @Mock
    private CustomerService customerService;

    private InvoiceService serviceWith(InvoiceCancellationCheck... checks) {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        for (int i = 0; i < checks.length; i++) {
            factory.addBean("cancellationCheck" + i, checks[i]);
        }
        ObjectProvider<InvoiceCancellationCheck> provider =
                factory.getBeanProvider(InvoiceCancellationCheck.class);
        return new InvoiceService(repository, provider, orderService, customerService);
    }

    private Invoice invoice(long id, InvoiceStatus status) {
        BigDecimal zero = BigDecimal.ZERO;
        Invoice invoice = new Invoice("INV-%06d".formatted(id), 1L, 100L, zero, zero, zero, zero, zero);
        ReflectionTestUtils.setField(invoice, "id", id);
        if (status == InvoiceStatus.PAID) {
            invoice.changeStatus(InvoiceStatus.PAID);
        } else if (status == InvoiceStatus.CANCELLED) {
            invoice.changeStatus(InvoiceStatus.CANCELLED);
        }
        return invoice;
    }

    // ---------- repeat-safe status updates ----------

    @Test
    void markingAPaidInvoiceAsPaidAgainReturnsItUnchanged() {
        when(repository.findByIdForUpdate(5L)).thenReturn(Optional.of(invoice(5L, InvoiceStatus.PAID)));

        InvoiceResponse response = serviceWith().updateStatus(5L, InvoiceStatus.PAID);

        assertEquals(InvoiceStatus.PAID, response.status());
    }

    @Test
    void cancellingACancelledInvoiceAgainReturnsItUnchangedWithoutRunningTheChecks() {
        InvoiceCancellationCheck check = mock(InvoiceCancellationCheck.class);
        when(repository.findByIdForUpdate(6L)).thenReturn(Optional.of(invoice(6L, InvoiceStatus.CANCELLED)));

        InvoiceResponse response = serviceWith(check).updateStatus(6L, InvoiceStatus.CANCELLED);

        assertEquals(InvoiceStatus.CANCELLED, response.status());
        verify(check, never()).assertCanCancel(any(InvoiceResponse.class));
    }

    @Test
    void markUnpaidOnAnInvoiceThatIsAlreadyGeneratedReturnsItUnchanged() {
        when(repository.findByIdForUpdate(7L)).thenReturn(Optional.of(invoice(7L, InvoiceStatus.GENERATED)));

        assertEquals(InvoiceStatus.GENERATED, serviceWith().markUnpaid(7L).status());
    }

    @Test
    void markUnpaidTwiceAfterARefundStaysGenerated() {
        Invoice paid = invoice(8L, InvoiceStatus.PAID);
        when(repository.findByIdForUpdate(8L)).thenReturn(Optional.of(paid));
        InvoiceService service = serviceWith();

        assertEquals(InvoiceStatus.GENERATED, service.markUnpaid(8L).status());
        assertEquals(InvoiceStatus.GENERATED, service.markUnpaid(8L).status());
    }

    @Test
    void markUnpaidStillRejectsACancelledInvoice() {
        when(repository.findByIdForUpdate(9L)).thenReturn(Optional.of(invoice(9L, InvoiceStatus.CANCELLED)));

        assertThrows(BusinessValidationException.class, () -> serviceWith().markUnpaid(9L));
    }

    @Test
    void invalidMovesAreStillRejected() {
        when(repository.findByIdForUpdate(10L)).thenReturn(Optional.of(invoice(10L, InvoiceStatus.PAID)));
        when(repository.findByIdForUpdate(11L)).thenReturn(Optional.of(invoice(11L, InvoiceStatus.CANCELLED)));
        InvoiceService service = serviceWith();

        assertThrows(BusinessValidationException.class,
                () -> service.updateStatus(10L, InvoiceStatus.CANCELLED));
        assertThrows(BusinessValidationException.class,
                () -> service.updateStatus(11L, InvoiceStatus.PAID));
    }

    // ---------- role rules on the service methods ----------

    private String ruleOf(String method, Class<?>... parameterTypes) throws NoSuchMethodException {
        Method found = InvoiceService.class.getMethod(method, parameterTypes);
        PreAuthorize annotation = found.getAnnotation(PreAuthorize.class);
        assertNotNull(annotation, method + " needs a @PreAuthorize rule");
        return annotation.value();
    }

    @Test
    void updateStatusAllowsAdminAnyStatusAndStaffOnlyPaid() throws NoSuchMethodException {
        String rule = ruleOf("updateStatus", Long.class, InvoiceStatus.class);

        assertTrue(rule.contains("hasRole('ADMIN')"));
        assertTrue(rule.contains("hasRole('SALES_STAFF')"));
        assertTrue(rule.contains("#newStatus"));
        assertTrue(rule.contains("InvoiceStatus).PAID"));
        assertTrue(!rule.contains("CANCELLED"));
    }

    @Test
    void markUnpaidIsAdminOnly() throws NoSuchMethodException {
        String rule = ruleOf("markUnpaid", Long.class);

        assertEquals("hasRole('ADMIN')", rule);
    }
}