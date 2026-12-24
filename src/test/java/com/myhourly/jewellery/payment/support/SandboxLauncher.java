package com.myhourly.jewellery.payment.support;

import com.myhourly.jewellery.JewelleryShopManagementSystemApplication;
import org.springframework.boot.SpringApplication;

/** Entry point for spring-boot:test-run. Never included in the production jar. */
public final class SandboxLauncher {
    public static void main(String[] args) {
        SpringApplication.run(new Class<?>[]{JewelleryShopManagementSystemApplication.class, SandboxCatalog.class}, args);
    }
}
