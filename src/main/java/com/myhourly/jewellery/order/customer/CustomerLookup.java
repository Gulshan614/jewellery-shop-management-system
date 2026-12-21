package com.myhourly.jewellery.order.customer;

import java.util.Optional;

/**
 * What the order module needs to know about a customer. Keeping this as a small interface means
 * the order module does not compile against the customer module's classes.
 */
public interface CustomerLookup {

    /**
     * @return empty if no customer has this id; otherwise whether the customer is active
     */
    Optional<Boolean> findActiveFlag(Long customerId);
}
