package com.myhourly.jewellery.billing.service;

import com.myhourly.jewellery.billing.dto.InvoiceItemResponse;
import com.myhourly.jewellery.billing.dto.InvoiceResponse;
import org.springframework.stereotype.Component;

@Component
public class InvoiceHtmlRenderer {
    private InvoiceReceipts receipts;

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setReceipts(InvoiceReceipts receipts) {
        this.receipts = receipts;
    }


    public String render(InvoiceResponse invoice) {
        StringBuilder rows = new StringBuilder();
        for (InvoiceItemResponse item : invoice.items()) {
            rows.append("<tr>")
                    .append("<td>").append(item.productId()).append("</td>")
                    .append("<td>").append(item.quantity()).append("</td>")
                    .append("<td>").append(item.netWeight()).append("</td>")
                    .append("<td>").append(item.ratePerGram()).append("</td>")
                    .append("<td>").append(item.metalValue()).append("</td>")
                    .append("<td>").append(item.makingCharge()).append("</td>")
                    .append("<td>").append(item.lineTotal()).append("</td>")
                    .append("</tr>");
        }

        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\">")
                .append("<title>Invoice ").append(escape(invoice.invoiceNumber())).append("</title>")
                .append("<style>")
                .append("body{font-family:Arial,sans-serif;margin:40px;}")
                .append("table{border-collapse:collapse;width:100%;margin-top:20px;}")
                .append("th,td{border:1px solid #999;padding:8px;text-align:right;}")
                .append("th{background:#eee;}")
                .append(".totals{margin-top:20px;width:320px;margin-left:auto;}")
                .append(".totals div{display:flex;justify-content:space-between;padding:4px 0;}")
                .append(".grand{font-weight:bold;border-top:2px solid #000;}")
                .append("</style></head><body>")
                .append("<h1>Jewellery Shop - Invoice</h1>")
                .append("<p><strong>Invoice No:</strong> ").append(escape(invoice.invoiceNumber())).append("<br>")
                .append("<strong>Date:</strong> ").append(invoice.createdAt()).append("<br>")
                .append("<strong>Order ID:</strong> ").append(invoice.orderId()).append("<br>")
                .append("<strong>Status:</strong> ").append(invoice.status()).append("</p>")
                .append("<p><strong>Customer ID:</strong> ").append(invoice.customerId()).append("<br>")
                .append("<strong>Name:</strong> ").append(escape(invoice.customerName())).append("<br>")
                .append("<strong>Phone:</strong> ").append(escape(invoice.customerPhone())).append("<br>")
                .append("<strong>Email:</strong> ").append(escape(invoice.customerEmail())).append("<br>")
                .append("<strong>Address:</strong> ").append(escape(invoice.customerAddress())).append("</p>")
                .append("<table><tr><th>Product</th><th>Qty</th><th>Net weight per piece (g)</th>")
                .append("<th>Rate/g</th><th>Metal value</th><th>Making charge</th><th>Line total</th></tr>")
                .append(rows)
                .append("</table><div class=\"totals\">")
                .append("<div><span>Subtotal</span><span>").append(invoice.subtotal()).append("</span></div>")
                .append("<div><span>Discount</span><span>").append(invoice.discount()).append("</span></div>")
                .append("<div><span>Taxable amount</span><span>").append(invoice.taxableAmount()).append("</span></div>")
                .append("<div><span>Tax</span><span>").append(invoice.tax()).append("</span></div>")
                .append("<div class=\"grand\"><span>Grand total</span><span>").append(invoice.grandTotal()).append("</span></div>");
        if (receipts != null && invoice.status() != com.myhourly.jewellery.billing.enums.InvoiceStatus.CANCELLED) {
            var received = receipts.receivedForInvoice(invoice.id()).setScale(2);
            var closed = invoice.status() == com.myhourly.jewellery.billing.enums.InvoiceStatus.CANCELLED
                    || receipts.closedForCollection(invoice.orderId());
            var due = closed ? java.math.BigDecimal.ZERO.setScale(2) : invoice.grandTotal().subtract(received).max(java.math.BigDecimal.ZERO).setScale(2);
            html.append("<div><span>Net received</span><span>").append(received.toPlainString()).append("</span></div>")
                .append("<div class=\"grand\"><span>Balance due</span><span>").append(due.toPlainString()).append("</span></div>");
            if (closed) html.append("<p>Closed for collection</p>");
            if (received.signum() > 0 && due.signum() > 0) html.append("<p>Partially paid</p>");
        }
        html.append("</div></body></html>");
        return html.toString();
    }

    /** Customer details are free text, so special characters are escaped. Missing values show a dash. */
    private static String escape(String value) {
        if (value == null || value.isBlank()) {
            return "-";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}