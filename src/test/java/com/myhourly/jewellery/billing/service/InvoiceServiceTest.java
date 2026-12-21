package com.myhourly.jewellery.billing.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.myhourly.jewellery.billing.dto.InvoiceCreateRequest;
import com.myhourly.jewellery.billing.dto.InvoiceResponse;
import com.myhourly.jewellery.billing.entity.Invoice;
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
import com.myhourly.jewellery.order.enums.PaymentStatus;
import com.myhourly.jewellery.order.service.OrderService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class InvoiceServiceTest {

    @Mock
    private InvoiceRepository repository;

    @Mock
    private OrderService orderService;

    @Mock
    private CustomerService customerService;

    private InvoiceService service;

    @BeforeEach
    void setUp() {
        service = serviceWith();
    }

    private InvoiceService serviceWith(InvoiceCancellationCheck... checks) {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        for (int i = 0; i < checks.length; i++) {
            factory.addBean("cancellationCheck" + i, checks[i]);
        }
        ObjectProvider<InvoiceCancellationCheck> provider =
                factory.getBeanProvider(InvoiceCancellationCheck.class);
        return new InvoiceService(repository, provider, orderService, customerService);
    }

    // ---------- test data ----------

    private InvoiceCreateRequest request() {
        return new InvoiceCreateRequest(100L);
    }

    /**
     * One order line as the Order module stores it: one piece weighs 10.000 g at 6000.00 per gram,
     * so metal value 60000.00 and making charge 5000.00 per piece. The line total covers all pieces.
     */
    private OrderItemResponse line(int quantity) {
        return new OrderItemResponse(1L, 1L, "GR-001", "Gold Ring", quantity,
                new BigDecimal("10.000"), 5L, new BigDecimal("6000.00"),
                new BigDecimal("60000.00"), new BigDecimal("5000.00"),
                new BigDecimal("65000.00").multiply(BigDecimal.valueOf(quantity)));
    }

    /** An order priced the way the Order module prices it: 3 percent tax on subtotal minus discount. */
    private OrderResponse order(Long customerId, OrderStatus status, BigDecimal discount,
                                OrderItemResponse... lines) {
        BigDecimal subtotal = BigDecimal.ZERO.setScale(2);
        for (OrderItemResponse line : lines) {
            subtotal = subtotal.add(line.lineTotal());
        }
        BigDecimal taxable = subtotal.subtract(discount);
        BigDecimal tax = taxable.multiply(new BigDecimal("3"))
                .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        BigDecimal total = taxable.add(tax);
        LocalDateTime time = LocalDateTime.of(2026, 12, 21, 10, 0);
        return new OrderResponse(100L, "ORD-20261221-TESTTEST", customerId, status, PaymentStatus.UNPAID,
                subtotal, discount, new BigDecimal("3.00"), tax, total, List.of(lines),
                "admin", time, "admin", time);
    }

    private CustomerResponseDto customer() {
        CustomerResponseDto customer = new CustomerResponseDto();
        customer.setId(1L);
        customer.setName("Asha Rao");
        customer.setPhone("9876543210");
        customer.setEmail("asha@example.com");
        customer.setAddress("12 Palace Road, Mysuru");
        return customer;
    }

    private void givenConfirmedOrder(int quantity, BigDecimal discount) {
        when(orderService.getById(100L))
                .thenReturn(order(1L, OrderStatus.CONFIRMED, discount, line(quantity)));
        when(customerService.getCustomerById(1L)).thenReturn(customer());
    }

    private void givenSaveAssignsId(long id) {
        when(repository.saveAndFlush(any(Invoice.class))).thenAnswer(call -> {
            Invoice invoice = call.getArgument(0);
            ReflectionTestUtils.setField(invoice, "id", id);
            return invoice;
        });
    }

    private Invoice invoiceWithId(long id, long orderId, String number) {
        BigDecimal zero = BigDecimal.ZERO;
        Invoice invoice = new Invoice(number, 1L, orderId, zero, zero, zero, zero, zero);
        ReflectionTestUtils.setField(invoice, "id", id);
        return invoice;
    }

    // ---------- creating invoices ----------

    @Test
    void createsInvoiceFromOrderAndStoresCustomerSnapshot() {
        givenConfirmedOrder(1, new BigDecimal("6500.00"));
        AtomicReference<String> numberAtInsert = new AtomicReference<>("not-captured");
        when(repository.saveAndFlush(any(Invoice.class))).thenAnswer(call -> {
            Invoice invoice = call.getArgument(0);
            numberAtInsert.set(invoice.getInvoiceNumber());
            ReflectionTestUtils.setField(invoice, "id", 7L);
            return invoice;
        });

        InvoiceResponse response = service.createInvoice(request());

        assertNull(numberAtInsert.get());
        assertEquals("INV-000007", response.invoiceNumber());
        assertEquals(InvoiceStatus.GENERATED, response.status());
        assertEquals(1L, response.customerId());
        assertEquals(100L, response.orderId());
        assertEquals(new BigDecimal("65000.00"), response.subtotal());
        assertEquals(new BigDecimal("6500.00"), response.discount());
        assertEquals(new BigDecimal("58500.00"), response.taxableAmount());
        assertEquals(new BigDecimal("1755.00"), response.tax());
        assertEquals(new BigDecimal("60255.00"), response.grandTotal());
        assertEquals("Asha Rao", response.customerName());
        assertEquals("9876543210", response.customerPhone());
        assertEquals("asha@example.com", response.customerEmail());
        assertEquals("12 Palace Road, Mysuru", response.customerAddress());
        assertEquals(1, response.items().size());
    }

    @Test
    void invoiceTotalsEqualTheOrderTotals() {
        givenConfirmedOrder(2, new BigDecimal("100.00"));
        OrderResponse order = order(1L, OrderStatus.CONFIRMED, new BigDecimal("100.00"), line(2));
        when(orderService.getById(100L)).thenReturn(order);
        givenSaveAssignsId(11L);

        InvoiceResponse response = service.createInvoice(request());

        assertEquals(order.subtotalAmount(), response.subtotal());
        assertEquals(order.discountAmount(), response.discount());
        assertEquals(order.taxAmount(), response.tax());
        assertEquals(order.totalAmount(), response.grandTotal());
    }

    @Test
    void quantityMultipliesMetalValueAndMakingCharge() {
        givenConfirmedOrder(2, new BigDecimal("0.00"));
        givenSaveAssignsId(8L);

        InvoiceResponse response = service.createInvoice(request());

        assertEquals(2, response.items().get(0).quantity());
        assertEquals(new BigDecimal("10.000"), response.items().get(0).netWeight());
        assertEquals(new BigDecimal("6000.00"), response.items().get(0).ratePerGram());
        assertEquals(new BigDecimal("120000.00"), response.items().get(0).metalValue());
        assertEquals(new BigDecimal("10000.00"), response.items().get(0).makingCharge());
        assertEquals(new BigDecimal("130000.00"), response.items().get(0).lineTotal());
        assertEquals(new BigDecimal("130000.00"), response.subtotal());
        assertEquals(new BigDecimal("3900.00"), response.tax());
        assertEquals(new BigDecimal("133900.00"), response.grandTotal());
    }

    @Test
    void invoiceNumberGrowsPastSixDigitsWithoutBreakingUniqueness() {
        givenConfirmedOrder(1, new BigDecimal("0.00"));
        givenSaveAssignsId(1234567L);

        assertEquals("INV-1234567", service.createInvoice(request()).invoiceNumber());
    }

    @Test
    void readyForBillingOrderCanBeInvoiced() {
        when(orderService.getById(100L)).thenReturn(
                order(1L, OrderStatus.READY_FOR_BILLING, new BigDecimal("0.00"), line(1)));
        when(customerService.getCustomerById(1L)).thenReturn(customer());
        givenSaveAssignsId(9L);

        assertEquals("INV-000009", service.createInvoice(request()).invoiceNumber());
    }

    @Test
    void rejectsEveryOrderStatusExceptConfirmedAndReadyForBilling() {
        for (OrderStatus status : OrderStatus.values()) {
            if (status == OrderStatus.CONFIRMED || status == OrderStatus.READY_FOR_BILLING) {
                continue;
            }
            lenient().when(orderService.getById(100L))
                    .thenReturn(order(1L, status, new BigDecimal("0.00"), line(1)));
            lenient().when(customerService.getCustomerById(1L)).thenReturn(customer());

            assertThrows(BusinessValidationException.class,
                    () -> service.createInvoice(request()), "status " + status);
        }
        verify(repository, never()).saveAndFlush(any(Invoice.class));
    }

    @Test
    void unknownOrderIsNotFoundAndCustomerIsNotLookedUp() {
        when(orderService.getById(100L))
                .thenThrow(new ResourceNotFoundException("Order not found with id 100"));

        assertThrows(ResourceNotFoundException.class, () -> service.createInvoice(request()));

        verifyNoInteractions(customerService);
        verify(repository, never()).saveAndFlush(any(Invoice.class));
    }

    @Test
    void unknownCustomerIsNotFound() {
        when(orderService.getById(100L)).thenReturn(
                order(1L, OrderStatus.CONFIRMED, new BigDecimal("0.00"), line(1)));
        when(customerService.getCustomerById(1L))
                .thenThrow(new ResourceNotFoundException("Customer not found with id: 1"));

        assertThrows(ResourceNotFoundException.class, () -> service.createInvoice(request()));

        verify(repository, never()).saveAndFlush(any(Invoice.class));
    }

    @Test
    void rejectsAnOrderWithNoItems() {
        when(orderService.getById(100L)).thenReturn(
                order(1L, OrderStatus.CONFIRMED, new BigDecimal("0.00")));
        when(customerService.getCustomerById(1L)).thenReturn(customer());

        assertThrows(BusinessValidationException.class, () -> service.createInvoice(request()));

        verify(repository, never()).saveAndFlush(any(Invoice.class));
    }

    @Test
    void rejectsAnItemWithZeroQuantity() {
        when(orderService.getById(100L)).thenReturn(
                order(1L, OrderStatus.CONFIRMED, new BigDecimal("0.00"), line(0)));
        when(customerService.getCustomerById(1L)).thenReturn(customer());

        assertThrows(BusinessValidationException.class, () -> service.createInvoice(request()));

        verify(repository, never()).saveAndFlush(any(Invoice.class));
    }

    @Test
    void rejectsAnOrderWhoseAmountsDoNotAddUp() {
        OrderResponse good = order(1L, OrderStatus.CONFIRMED, new BigDecimal("0.00"), line(1));
        OrderResponse bad = new OrderResponse(good.id(), good.orderNumber(), good.customerId(),
                good.orderStatus(), good.paymentStatus(), good.subtotalAmount(), good.discountAmount(),
                good.taxRatePercent(), good.taxAmount(), good.totalAmount().add(BigDecimal.ONE),
                good.items(), good.createdBy(), good.createdAt(), good.updatedBy(), good.updatedAt());
        when(orderService.getById(100L)).thenReturn(bad);
        when(customerService.getCustomerById(1L)).thenReturn(customer());

        assertThrows(BusinessValidationException.class, () -> service.createInvoice(request()));

        verify(repository, never()).saveAndFlush(any(Invoice.class));
    }

    @Test
    void rejectsSecondActiveInvoiceForTheSameOrder() {
        givenConfirmedOrder(1, new BigDecimal("0.00"));
        when(repository.existsByOrderIdAndStatusNot(100L, InvoiceStatus.CANCELLED)).thenReturn(true);

        assertThrows(DuplicateResourceException.class, () -> service.createInvoice(request()));

        verify(repository, never()).saveAndFlush(any(Invoice.class));
    }

    @Test
    void cancelledInvoicesDoNotBlockANewInvoiceAndNumbersAreNotReused() {
        givenConfirmedOrder(1, new BigDecimal("0.00"));
        when(repository.existsByOrderIdAndStatusNot(100L, InvoiceStatus.CANCELLED)).thenReturn(false);
        givenSaveAssignsId(10L);

        InvoiceResponse response = service.createInvoice(request());

        assertEquals("INV-000010", response.invoiceNumber());
        verify(repository).existsByOrderIdAndStatusNot(100L, InvoiceStatus.CANCELLED);
    }

    // ---------- reading invoices ----------

    @Test
    void throwsSharedNotFoundExceptionForUnknownInvoice() {
        when(repository.findById(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.getById(999L));
    }

    @Test
    void returnsTheActiveInvoiceForAnOrder() {
        when(repository.findByOrderIdAndStatusNot(100L, InvoiceStatus.CANCELLED))
                .thenReturn(Optional.of(invoiceWithId(10L, 100L, "INV-000010")));

        InvoiceResponse response = service.getActiveByOrderId(100L);

        assertEquals("INV-000010", response.invoiceNumber());
        assertEquals(InvoiceStatus.GENERATED, response.status());
    }

    @Test
    void throwsNotFoundWhenTheOrderHasNoActiveInvoice() {
        when(repository.findByOrderIdAndStatusNot(100L, InvoiceStatus.CANCELLED))
                .thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.getActiveByOrderId(100L));
    }

    @Test
    void lockingReadReturnsTheInvoice() {
        when(repository.findByIdForUpdate(5L))
                .thenReturn(Optional.of(invoiceWithId(5L, 100L, "INV-000005")));

        assertEquals("INV-000005", service.getByIdForUpdate(5L).invoiceNumber());
    }

    @Test
    void lockingReadThrowsNotFoundForAnUnknownInvoice() {
        when(repository.findByIdForUpdate(999L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> service.getByIdForUpdate(999L));
    }

    // ---------- status changes ----------

    @Test
    void generatedInvoiceCanBecomePaid() {
        when(repository.findByIdForUpdate(5L))
                .thenReturn(Optional.of(invoiceWithId(5L, 100L, "INV-000005")));

        assertEquals(InvoiceStatus.PAID, service.updateStatus(5L, InvoiceStatus.PAID).status());
    }

    @Test
    void cancellationSucceedsWhenNoCheckObjects() {
        when(repository.findByIdForUpdate(5L))
                .thenReturn(Optional.of(invoiceWithId(5L, 100L, "INV-000005")));

        assertEquals(InvoiceStatus.CANCELLED, service.updateStatus(5L, InvoiceStatus.CANCELLED).status());
    }

    @Test
    void cancellationIsBlockedWhenAPaymentCheckRejectsIt() {
        InvoiceCancellationCheck blocking = invoice -> {
            throw new BusinessValidationException("Invoice has payments");
        };
        InvoiceService guarded = serviceWith(blocking);
        Invoice invoice = invoiceWithId(5L, 100L, "INV-000005");
        when(repository.findByIdForUpdate(5L)).thenReturn(Optional.of(invoice));

        assertThrows(BusinessValidationException.class,
                () -> guarded.updateStatus(5L, InvoiceStatus.CANCELLED));
        assertEquals(InvoiceStatus.GENERATED, invoice.getStatus());
    }

    @Test
    void publicStatusUpdateCannotSetGenerated() {
        assertThrows(BusinessValidationException.class,
                () -> service.updateStatus(5L, InvoiceStatus.GENERATED));
    }

    @Test
    void markUnpaidMovesAPaidInvoiceBackToGenerated() {
        Invoice invoice = invoiceWithId(6L, 100L, "INV-000006");
        invoice.changeStatus(InvoiceStatus.PAID);
        when(repository.findByIdForUpdate(6L)).thenReturn(Optional.of(invoice));

        assertEquals(InvoiceStatus.GENERATED, service.markUnpaid(6L).status());
    }

    @Test
    void markUnpaidRejectsAnInvoiceThatIsNotPaid() {
        when(repository.findByIdForUpdate(7L))
                .thenReturn(Optional.of(invoiceWithId(7L, 100L, "INV-000007")));

        assertThrows(BusinessValidationException.class, () -> service.markUnpaid(7L));
    }
}