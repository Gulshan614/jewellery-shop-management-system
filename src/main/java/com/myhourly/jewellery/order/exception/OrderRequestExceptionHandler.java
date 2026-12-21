package com.myhourly.jewellery.order.exception;

import com.myhourly.jewellery.common.response.ApiError;
import com.myhourly.jewellery.order.controller.OrderController;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.Map;

/** Order-specific errors; everything else falls through to the shared GlobalExceptionHandler. */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = OrderController.class)
public class OrderRequestExceptionHandler {

    /** Two people changed the same order at once; the second must reload and retry. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiError> handleConcurrentChange(
            OptimisticLockingFailureException ex, HttpServletRequest request) {
        HttpStatus status = HttpStatus.CONFLICT;
        ApiError body = new ApiError(
                Instant.now(),
                status.value(),
                status.getReasonPhrase(),
                "The order was changed by someone else; reload it and try again",
                request.getRequestURI(),
                Map.of());
        return ResponseEntity.status(status).body(body);
    }
}
