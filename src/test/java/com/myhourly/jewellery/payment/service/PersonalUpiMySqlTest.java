package com.myhourly.jewellery.payment.service;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@EnabledIfSystemProperty(named="jms.personal.mysql",matches="true")
@ActiveProfiles(value="mysql-verification",inheritProfiles=false)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class PersonalUpiMySqlTest extends PersonalUpiTest {
    @DynamicPropertySource
    static void scratchDatabase(DynamicPropertyRegistry registry) {
        String db="jms_personal_test_"+java.util.UUID.randomUUID().toString().replace("-","");
        registry.add("spring.datasource.url",()->"jdbc:mysql://127.0.0.1:"+Integer.getInteger("jms.mysql.port",3306)+"/"+db+"?createDatabaseIfNotExist=true");
    }
}
