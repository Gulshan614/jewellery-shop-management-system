package com.myhourly.jewellery.order.customer;

import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Reads the customer module's {@code customers} table (columns {@code id} and {@code active}).
 * The customer module must be deployed for orders to be created.
 */
@Component
public class JdbcCustomerLookup implements CustomerLookup {

    static final String SQL = "SELECT active FROM customers WHERE id = ?";

    private final JdbcTemplate jdbcTemplate;

    public JdbcCustomerLookup(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<Boolean> findActiveFlag(Long customerId) {
        try {
            List<Boolean> rows = jdbcTemplate.query(SQL, (rs, rowNum) -> rs.getBoolean("active"), customerId);
            return rows.stream().findFirst();
        } catch (BadSqlGrammarException e) {
            throw new IllegalStateException(
                    "The customers table is not available; the customer module must be deployed before orders", e);
        }
    }
}
