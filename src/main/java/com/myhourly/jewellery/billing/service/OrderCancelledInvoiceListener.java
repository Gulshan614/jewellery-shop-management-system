package com.myhourly.jewellery.billing.service;

import com.myhourly.jewellery.order.event.OrderStockEvent;
import com.myhourly.jewellery.order.service.OrderService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Keeps invoices in step with cancelled orders. The Order module publishes an in-app
 * {@link OrderStockEvent} inside its status-change transaction; this listener runs synchronously in
 * that same transaction, so the invoice is cancelled together with the order, or the order cancel
 * is refused (a PAID invoice) and nothing changes. Only orders that held stock get this event, which
 * covers every invoiceable status (CONFIRMED, IN_PROGRESS, READY_FOR_BILLING).
 */
@Component
public class OrderCancelledInvoiceListener {

    private final OrderService orderService;
    private final InvoiceService invoiceService;

    public OrderCancelledInvoiceListener(OrderService orderService, InvoiceService invoiceService) {
        this.orderService = orderService;
        this.invoiceService = invoiceService;
    }

    @EventListener
    public void onOrderStockEvent(OrderStockEvent event) {
        if (!OrderStockEvent.ORDER_CANCELLED.equals(event.eventType())) {
            return;
        }
        // The event carries the order number; billing stores the order id.
        Long orderId = orderService.getByOrderNumber(event.orderId()).id();
        invoiceService.cancelForCancelledOrder(orderId, event.orderId());
    }
}
