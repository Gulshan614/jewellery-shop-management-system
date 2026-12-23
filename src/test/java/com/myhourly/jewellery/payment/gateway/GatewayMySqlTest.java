package com.myhourly.jewellery.payment.gateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfSystemProperty(named="jms.gateway.mysql", matches="true")
@ActiveProfiles(value="mysql-verification", inheritProfiles=false)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class GatewayMySqlTest extends GatewayIntegrationTest {
    private static final String DB="jms_gateway_sandbox_"+java.util.UUID.randomUUID().toString().replace("-","");
    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:"+Integer.getInteger("jms.mysql.port",3306)+"/"+DB+"?createDatabaseIfNotExist=true");
    }

    @BeforeEach void checkCatalog() {
        assertEquals(DB,jdbc.queryForObject("select database()",String.class));
    }
}
