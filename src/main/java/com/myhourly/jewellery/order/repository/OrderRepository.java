package com.myhourly.jewellery.order.repository;

import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.enums.OrderStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByOrderNumber(String orderNumber);

    boolean existsByOrderNumber(String orderNumber);

    @Query("""
            select o from Order o
            where (:customerId is null or o.customerId = :customerId)
              and (:status is null or o.orderStatus = :status)
            """)
    Page<Order> search(@Param("customerId") Long customerId,
                       @Param("status") OrderStatus status,
                       Pageable pageable);
}
