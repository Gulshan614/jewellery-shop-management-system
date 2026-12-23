package com.myhourly.jewellery.desk;

import com.myhourly.jewellery.billing.dto.*;
import com.myhourly.jewellery.billing.enums.*;
import com.myhourly.jewellery.billing.service.InvoiceService;
import com.myhourly.jewellery.common.exception.BusinessValidationException;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.service.OrderService;
import com.myhourly.jewellery.payment.gateway.GatewayProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payment-gateway/${payment.gateway.mode:sandbox}/desk")
@ConditionalOnProperty(name="payment.gateway.enabled",havingValue="true")
@PreAuthorize("hasAnyRole('ADMIN','SALES_STAFF')")
public class PaymentDeskController {
    private final JdbcTemplate db;
    private final OrderService orders;
    private final InvoiceService billing;
    private final GatewayProperties config;

    public PaymentDeskController(JdbcTemplate db, OrderService orders, InvoiceService billing, GatewayProperties config) {
        this.db=db;
        this.orders=orders;
        this.billing=billing;
        this.config=config;
    }

    public record Search(@NotNull @Size(max=150) String query, @Min(0) @Max(1000000) Integer page,
                         Boolean dueOnly, @Positive Long customerId) {
        public Search {
            if(page==null) page=0;
            if(dueOnly==null) dueOnly=false;
        }
    }
    public record Bill(long customerId, String name, String phone, String email, Long orderId,
                       String orderNumber, String orderStatus, Long invoiceId, String invoiceNumber,
                       LocalDateTime date, String status, BigDecimal total, BigDecimal received,
                       BigDecimal due, BigDecimal pending) {}
    public record Page(List<Bill> bills, boolean more) {}

    // Keep contact details out of URL logs. Page the matches, not the entire customer database.
    @PostMapping("/search")
    @Transactional(readOnly=true)
    public Page search(@Valid @RequestBody Search search) {
        String term=search.query().strip().toLowerCase(java.util.Locale.ROOT);
        String digits=term.replaceAll("[ ()+.-]", "");
        String phone=digits.matches("[0-9]+") ? digits.replaceFirst("^91(?=[0-9]{10}$)", "") : term;
        String sql="""
            select c.id,c.name,c.phone,c.email,o.id,o.order_number,o.order_status,
                   i.id,i.invoice_number,coalesce(i.created_at,o.created_at,c.created_at),i.status,
                   coalesce(i.grand_total,o.total_amount,0),coalesce(r.received,0),coalesce(r.reserved,0)
            from customers c left join orders o on o.customer_id=c.id
            left join invoices i on i.order_id=o.id and i.customer_id=c.id and i.status<>'CANCELLED'
            left join (
                select invoice_id,
                  sum(case when status in ('COMPLETED','PARTIALLY_REFUNDED') then amount-coalesce(refunded_amount,0) else 0 end) received,
                  sum(case when status='PENDING' then amount else 0 end) reserved
                from payments group by invoice_id
            ) r on r.invoice_id=i.id
            where (locate(?,lower(c.name))>0 or locate(?,c.phone)>0 or locate(?,lower(c.email))>0
                   or locate(?,lower(i.invoice_number))>0 or locate(?,lower(o.order_number))>0)
            """ + (search.customerId()==null ? "" : " and c.id=? ") +
            (search.dueOnly() ? " and i.status='GENERATED' and i.grand_total>coalesce(r.received,0) " : "") +
            " order by coalesce(i.created_at,o.created_at,c.created_at) desc,c.id desc,o.id desc,i.id desc limit 13 offset ?";
        var params=new java.util.ArrayList<Object>(List.of(term,phone,term,term,term));
        if(search.customerId()!=null) params.add(search.customerId());
        params.add(search.page()*12);
        var rows=db.query(sql,(rs,n)->{
            BigDecimal total=rs.getBigDecimal(12), received=rs.getBigDecimal(13);
            return new Bill(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getObject(5,Long.class),rs.getString(6),rs.getString(7),rs.getObject(8,Long.class),
                rs.getString(9),rs.getObject(10,LocalDateTime.class),rs.getString(11),total,received,
                "GENERATED".equals(rs.getString(11)) ? total.subtract(received).max(BigDecimal.ZERO) : BigDecimal.ZERO,
                rs.getBigDecimal(14));
        },params.toArray());
        return new Page(rows.stream().limit(12).toList(),rows.size()>12);
    }

    public record Receipt(long paymentId,LocalDateTime date, String method, String status,
                          BigDecimal amount, BigDecimal refunded, String requestId) {}

    @GetMapping("/history/{invoiceId}")
    public List<Receipt> history(@PathVariable Long invoiceId) {
        return db.query("""
            select p.id,coalesce(p.payment_date,p.created_at),p.payment_method,p.status,p.amount,p.refunded_amount,a.id
            from payments p left join gateway_payment_attempts a on a.payment_id=p.id
              and a.gateway_mode=? and (a.account_id=? or (a.account_id is null and ?='sandbox'))
            where p.invoice_id=? order by p.id desc
            """,(rs,n)->new Receipt(rs.getLong(1),rs.getObject(2,LocalDateTime.class),rs.getString(3),
                rs.getString(4),rs.getBigDecimal(5),rs.getBigDecimal(6),rs.getString(7)),
                config.mode(),config.accountId(),config.mode(),invoiceId);
    }

    @PostMapping("/orders/{orderId}/bill")
    @Transactional
    public InvoiceResponse bill(@PathVariable Long orderId) {
        db.queryForList("select id from orders where id=? for update",orderId);
        var order=orders.getOrderById(orderId);
        if(!java.util.EnumSet.of(OrderStatus.PENDING,OrderStatus.CONFIRMED,OrderStatus.READY_FOR_BILLING)
                .contains(order.getOrderStatus())) throw new BusinessValidationException("Check the order status before billing.");
        if(order.getItems().isEmpty()) throw new BusinessValidationException("Order has no items.");
        var items=order.getItems().stream().map(item->{
            if(item.getQuantity()==null || item.getQuantity()<1) throw new BusinessValidationException("Check item quantity.");
            var qty=BigDecimal.valueOf(item.getQuantity());
            return new BillItemRequest(item.getProductId(),item.getNetWeight().multiply(qty),
                    item.getRatePerGramSnapshot(),MakingChargeType.FIXED,item.getMakingChargeSnapshot().multiply(qty));
        }).toList();
        if(order.getOrderStatus()==OrderStatus.PENDING)
            orders.updateOrderStatus(order.getOrderNumber(),OrderStatus.CONFIRMED);
        var discount=order.getDiscountAmount()==null ? BigDecimal.ZERO : order.getDiscountAmount();
        var invoice=billing.createInvoice(new InvoiceCreateRequest(order.getCustomerId(),orderId,items,
                discount.signum()>0 ? DiscountType.FLAT : DiscountType.NONE,discount));
        if(invoice.grandTotal().compareTo(order.getTotalAmount())!=0)
            throw new BusinessValidationException("Order and bill totals differ. Check tax and discounts before billing.");
        return invoice;
    }
}
