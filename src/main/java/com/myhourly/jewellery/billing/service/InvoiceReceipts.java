package com.myhourly.jewellery.billing.service;

import java.math.BigDecimal;

/** Net confirmed receipts, excluding reservations and refunded amounts. */
public interface InvoiceReceipts {
    BigDecimal receivedForInvoice(Long invoiceId);
}
