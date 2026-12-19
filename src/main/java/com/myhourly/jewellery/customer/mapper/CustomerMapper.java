
package com.myhourly.jewellery.customer.mapper;

import com.myhourly.jewellery.customer.dto.CustomerRequestDto;
import com.myhourly.jewellery.customer.dto.CustomerResponseDto;
import com.myhourly.jewellery.customer.entity.Customer;
import org.springframework.stereotype.Component;

import java.util.Locale;

@Component
public class CustomerMapper {

    public Customer toEntity(CustomerRequestDto dto) {
        Customer customer = new Customer();
        updateEntity(customer, dto);
        return customer;
    }

    public void updateEntity(Customer customer, CustomerRequestDto dto) {
        customer.setName(dto.getName().trim());
        customer.setPhone(dto.getPhone());
        customer.setEmail(normalizeEmail(dto.getEmail()));
        customer.setAddress(dto.getAddress().trim());
    }

    /** Emails are stored trimmed and lower-case so duplicates are caught regardless of case. */
    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public CustomerResponseDto toResponse(Customer customer) {
        CustomerResponseDto dto = new CustomerResponseDto();

        dto.setId(customer.getId());
        dto.setName(customer.getName());
        dto.setPhone(customer.getPhone());
        dto.setEmail(customer.getEmail());
        dto.setAddress(customer.getAddress());
        dto.setCreatedAt(customer.getCreatedAt());
        dto.setActive(customer.isActive());

        return dto;
    }
}
