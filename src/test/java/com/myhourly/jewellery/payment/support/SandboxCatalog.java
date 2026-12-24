package com.myhourly.jewellery.payment.support;

import com.myhourly.jewellery.inventory.dto.CreateInventoryRequest;
import com.myhourly.jewellery.inventory.service.InventoryService;
import com.myhourly.jewellery.metalrate.entity.MetalRate;
import com.myhourly.jewellery.metalrate.repository.MetalRateRepository;
import com.myhourly.jewellery.product.entity.Product;
import com.myhourly.jewellery.product.enums.MakingChargeType;
import com.myhourly.jewellery.product.enums.MetalType;
import com.myhourly.jewellery.product.enums.Purity;
import com.myhourly.jewellery.product.repository.ProductRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import javax.sql.DataSource;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Local counter only. Never packaged in the application. */
@Configuration
@Profile("gateway-sandbox")
public class SandboxCatalog {
    @Bean
    @SuppressWarnings({"unchecked","rawtypes"})
    KafkaTemplate sandboxKafka() {
        // Inventory is updated synchronously by OrderService. No external notifications in this demo.
        return org.mockito.Mockito.mock(KafkaTemplate.class);
    }

    @Bean
    ApplicationRunner seedCatalog(DataSource db, ProductRepository products, MetalRateRepository rates,
                                  InventoryService inventory, TransactionTemplate tx) {
        return args -> {
            try (var connection=db.getConnection()) {
                String url=connection.getMetaData().getURL();
                if (!url.startsWith("jdbc:h2:mem:jms-gateway-demo")
                        && !url.equals("jdbc:h2:file:./.local/payment-gateway/jms_gateway_sandbox_desk_v2")) {
                    throw new IllegalStateException("Demo catalog requires a dedicated H2 sandbox");
                }
            }
            tx.executeWithoutResult(status -> {
                if (products.count()!=0 || rates.count()!=0) return;
                var rate=new MetalRate();
                rate.setMetalType(MetalType.GOLD);
                rate.setPurity(Purity.K22);
                rate.setRatePerGram(new BigDecimal("5000.00"));
                rate.setEffectiveFrom(LocalDateTime.now().minusDays(1));
                rate.setCreatedBy("Sandbox catalog");
                rates.save(rate);
                var product=Product.create();
                product.updateDetails("Demo ring","Rings",MetalType.GOLD,Purity.K22,
                        BigDecimal.ONE,BigDecimal.ZERO,MakingChargeType.FIXED,new BigDecimal("50.00"));
                products.save(product);
                product.generateSku();
                inventory.createInventory(new CreateInventoryRequest(product.getId(),10000,1),"Sandbox catalog");
            });
        };
    }
}
