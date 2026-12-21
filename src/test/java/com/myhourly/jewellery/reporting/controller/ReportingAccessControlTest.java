package com.myhourly.jewellery.reporting.controller;

import com.myhourly.jewellery.reporting.service.InventoryReportService;
import com.myhourly.jewellery.reporting.service.ProductSalesReportService;
import com.myhourly.jewellery.reporting.service.SalesReportService;
import com.myhourly.jewellery.security.jwt.JwtAuthenticationFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {SalesReportController.class, InventoryReportController.class},
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = JwtAuthenticationFilter.class))
@Import(ReportingControllerTestSecurity.class)
class ReportingAccessControlTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SalesReportService salesReportService;

    @MockitoBean
    private ProductSalesReportService productSalesReportService;

    @MockitoBean
    private InventoryReportService inventoryReportService;

    @AfterEach
    void noReportWasComputed() {
        verifyNoInteractions(salesReportService, productSalesReportService, inventoryReportService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/reports/daily-sales?date=2026-01-01",
            "/api/reports/sales?from=2026-01-01&to=2026-01-31",
            "/api/reports/product-sales?from=2026-01-01&to=2026-01-31",
            "/api/reports/inventory"
    })
    @WithMockUser(roles = "SALES_STAFF")
    void salesStaffIsForbidden(String url) throws Exception {
        mockMvc.perform(get(url)).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/reports/daily-sales?date=2026-01-01",
            "/api/reports/sales?from=2026-01-01&to=2026-01-31",
            "/api/reports/product-sales?from=2026-01-01&to=2026-01-31",
            "/api/reports/inventory"
    })
    @WithAnonymousUser
    void anonymousIsUnauthorized(String url) throws Exception {
        mockMvc.perform(get(url)).andExpect(status().isUnauthorized());
    }
}
