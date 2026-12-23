package com.myhourly.jewellery.billing.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.myhourly.jewellery.billing.dto.InvoiceCreateRequest;
import com.myhourly.jewellery.billing.entity.Invoice;
import com.myhourly.jewellery.billing.enums.InvoiceStatus;
import com.myhourly.jewellery.billing.repository.InvoiceRepository;
import com.myhourly.jewellery.common.exception.DuplicateResourceException;
import com.myhourly.jewellery.customer.dto.CustomerResponseDto;
import com.myhourly.jewellery.customer.service.CustomerService;
import com.myhourly.jewellery.order.dto.OrderItemResponse;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.enums.PaymentStatus;
import com.myhourly.jewellery.order.service.OrderService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class InvoiceDuplicateGuardTest {

    @Mock
    private InvoiceRepository repository;

    @Mock
    private OrderService orderService;

    @Mock
    private CustomerService customerService;

    private Invoice newInvoice() {
        BigDecimal zero = BigDecimal.ZERO;
        return new Invoice(null, 1L, 100L, zero, zero, zero, zero, zero);
    }

    @Test
    void newInvoiceHoldsItsOrder() {
        assertEquals(100L, newInvoice().getActiveOrderId());
    }

    @Test
    void paidInvoiceStillHoldsItsOrder() {
        Invoice invoice = newInvoice();
        invoice.changeStatus(InvoiceStatus.PAID);

        assertEquals(100L, invoice.getActiveOrderId());
    }

    @Test
    void refundedInvoiceStillHoldsItsOrder() {
        Invoice invoice = newInvoice();
        invoice.changeStatus(InvoiceStatus.PAID);
        invoice.changeStatus(InvoiceStatus.GENERATED);

        assertEquals(100L, invoice.getActiveOrderId());
    }

    @Test
    void cancellingReleasesTheOrder() {
        Invoice invoice = newInvoice();
        invoice.changeStatus(InvoiceStatus.CANCELLED);

        assertNull(invoice.getActiveOrderId());
        assertEquals(100L, invoice.getOrderId());
    }

    @Test
    void requestThatLosesTheRaceGetsAConflict() {
        ObjectProvider<InvoiceCancellationCheck> provider =
                new StaticListableBeanFactory().getBeanProvider(InvoiceCancellationCheck.class);
        InvoiceService service = new InvoiceService(repository, provider, orderService, customerService);

        OrderItemResponse line = new OrderItemResponse(1L, 1L, "GR-001", "Gold Ring", 1,
                new BigDecimal("10.000"), 5L, new BigDecimal("6000.00"),
                new BigDecimal("60000.00"), new BigDecimal("5000.00"), new BigDecimal("65000.00"));
        LocalDateTime time = LocalDateTime.of(2026, 12, 22, 10, 0);
        OrderResponse order = new OrderResponse(100L, "ORD-20261222-TESTTEST", 1L, OrderStatus.CONFIRMED,
                PaymentStatus.UNPAID, new BigDecimal("65000.00"), new BigDecimal("0.00"),
                new BigDecimal("3.00"), new BigDecimal("1950.00"), new BigDecimal("66950.00"),
                List.of(line), "admin", time, "admin", time);
        CustomerResponseDto customer = new CustomerResponseDto();
        customer.setId(1L);
        customer.setName("Asha Rao");
        customer.setPhone("9876543210");
        customer.setEmail("asha@example.com");
        customer.setAddress("12 Palace Road, Mysuru");

        when(orderService.getById(100L)).thenReturn(order);
        when(customerService.getCustomerById(1L)).thenReturn(customer);
        when(repository.saveAndFlush(any(Invoice.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate active_order_id"));

        assertThrows(DuplicateResourceException.class,
                () -> service.createInvoice(new InvoiceCreateRequest(100L)));
    }
}