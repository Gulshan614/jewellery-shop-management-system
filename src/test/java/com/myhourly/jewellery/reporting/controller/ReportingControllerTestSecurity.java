package com.myhourly.jewellery.reporting.controller;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

/**
 * Enables @PreAuthorize in @WebMvcTest slices. The app's SecurityConfig (and its JWT filter)
 * is not loaded in the slice, so role checks are exercised with @WithMockUser instead.
 */
@TestConfiguration
@EnableMethodSecurity
class ReportingControllerTestSecurity {
}
