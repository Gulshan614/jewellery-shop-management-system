
package com.myhourly.jewellery.customer.controller;

import com.myhourly.jewellery.customer.dto.CustomerRequestDto;
import com.myhourly.jewellery.customer.dto.CustomerResponseDto;
import com.myhourly.jewellery.customer.service.CustomerService;
import org.springframework.security.access.prepost.PreAuthorize;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/customers")
public class CustomerController {

    private final CustomerService customerService;

    public CustomerController(CustomerService customerService) {
        this.customerService = customerService;
    }

    // 1. Create Customer

    @PreAuthorize("hasAnyRole('ADMIN', 'SALES_STAFF')")
    @PostMapping
    public ResponseEntity<CustomerResponseDto> createCustomer(
            @Valid @RequestBody CustomerRequestDto request) {

        CustomerResponseDto response =
                customerService.createCustomer(request);

        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    // 2. Get Customer By ID
    @PreAuthorize("hasAnyRole('ADMIN', 'SALES_STAFF')")
    @GetMapping("/{id}")
    public ResponseEntity<CustomerResponseDto> getCustomerById(
            @PathVariable Long id) {

        CustomerResponseDto response =
                customerService.getCustomerById(id);

        return ResponseEntity.ok(response);
    }

    // 3. Get All Customers
    @PreAuthorize("hasAnyRole('ADMIN', 'SALES_STAFF')")
    @GetMapping
    public ResponseEntity<List<CustomerResponseDto>> getAllCustomers() {

        List<CustomerResponseDto> customers =
                customerService.getAllCustomers();

        return ResponseEntity.ok(customers);
    }

    // 4. Update Customer
    @PreAuthorize("hasAnyRole('ADMIN', 'SALES_STAFF')")
    @PutMapping("/{id}")
    public ResponseEntity<CustomerResponseDto> updateCustomer(
            @PathVariable Long id,
            @Valid @RequestBody CustomerRequestDto request) {

        CustomerResponseDto response =
                customerService.updateCustomer(id, request);

        return ResponseEntity.ok(response);
    }

    // Deactivate Customer
    @PreAuthorize("hasRole('ADMIN')")
    @PatchMapping("/{id}/deactivate")
    public ResponseEntity<Void> deactivateCustomer(@PathVariable Long id) {

        customerService.deactivateCustomer(id);

        return ResponseEntity.noContent().build();
    }

    // Reactivate Customer
    @PreAuthorize("hasRole('ADMIN')")
    @PatchMapping("/{id}/activate")
    public ResponseEntity<Void> activateCustomer(@PathVariable Long id) {

        customerService.activateCustomer(id);

        return ResponseEntity.noContent().build();
    }
}
