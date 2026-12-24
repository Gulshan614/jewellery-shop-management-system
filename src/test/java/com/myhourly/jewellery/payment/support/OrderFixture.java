package com.myhourly.jewellery.payment.support;

import com.myhourly.jewellery.customer.dto.CustomerRequestDto;
import com.myhourly.jewellery.customer.service.CustomerService;
import com.myhourly.jewellery.inventory.dto.CreateInventoryRequest;
import com.myhourly.jewellery.inventory.service.InventoryService;
import com.myhourly.jewellery.metalrate.entity.MetalRate;
import com.myhourly.jewellery.metalrate.repository.MetalRateRepository;
import com.myhourly.jewellery.order.dto.CreateOrderRequest;
import com.myhourly.jewellery.order.dto.OrderItemRequest;
import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.enums.OrderStatus;
import com.myhourly.jewellery.order.repository.OrderRepository;
import com.myhourly.jewellery.order.service.OrderService;
import com.myhourly.jewellery.product.entity.Product;
import com.myhourly.jewellery.product.enums.MakingChargeType;
import com.myhourly.jewellery.product.enums.MetalType;
import com.myhourly.jewellery.product.enums.Purity;
import com.myhourly.jewellery.product.repository.ProductRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@WithMockUser(username=OrderFixture.ADMIN, roles="ADMIN")
public abstract class OrderFixture {
    public static final String ADMIN = "admin@test.local";
    private static final AtomicLong PHONE = new AtomicLong(8100000000L);
    @MockitoBean KafkaTemplate<?, ?> kafka;
    @Autowired CustomerService customers;
    @Autowired protected OrderService orderService;
    @Autowired ProductRepository products;
    @Autowired MetalRateRepository rates;
    @Autowired InventoryService inventory;
    @Autowired OrderRepository repository;

    protected Long stock(String subtotal) {
        var now = LocalDateTime.now();
        if (rates.findFirstByMetalTypeAndPurityAndEffectiveFromLessThanEqualOrderByEffectiveFromDescIdDesc(
                MetalType.GOLD, Purity.K18, now).isEmpty()) {
            MetalRate rate = new MetalRate();
            rate.setMetalType(MetalType.GOLD);
            rate.setPurity(Purity.K18);
            rate.setRatePerGram(new BigDecimal("0.50"));
            rate.setEffectiveFrom(now.minusDays(1));
            rate.setCreatedBy(ADMIN);
            rates.save(rate);
        }
        Product product = Product.create();
        product.updateDetails("Payment ring", "Rings", MetalType.GOLD, Purity.K18,
                BigDecimal.ONE, BigDecimal.ZERO, MakingChargeType.FIXED,
                new BigDecimal(subtotal).subtract(new BigDecimal("0.50")));
        Long id = products.save(product).getId();
        inventory.createInventory(new CreateInventoryRequest(id, 5, 1), ADMIN);
        return id;
    }

    protected Order confirmedOrder(String subtotal) {
        var request = new CustomerRequestDto();
        String phone = Long.toString(PHONE.incrementAndGet());
        request.setName("Payment customer");
        request.setPhone(phone);
        request.setEmail(phone+"@example.test");
        request.setAddress("Test address");
        var customer = customers.createCustomer(request);
        var order = orderService.createOrder(new CreateOrderRequest(customer.getId(), BigDecimal.ZERO,
                List.of(new OrderItemRequest(stock(subtotal), 1))));
        orderService.updateStatus(order.id(), OrderStatus.CONFIRMED);
        return repository.findById(order.id()).orElseThrow();
    }
}
