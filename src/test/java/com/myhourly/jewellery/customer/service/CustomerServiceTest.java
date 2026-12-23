package com.myhourly.jewellery.customer.service;

import com.myhourly.jewellery.common.exception.BusinessException;
import com.myhourly.jewellery.common.exception.DuplicateResourceException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.customer.dto.CustomerRequestDto;
import com.myhourly.jewellery.customer.dto.CustomerResponseDto;
import com.myhourly.jewellery.customer.entity.Customer;
import com.myhourly.jewellery.customer.mapper.CustomerMapper;
import com.myhourly.jewellery.customer.repository.CustomerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomerServiceTest {

    @Mock
    private CustomerRepository repository;

    private CustomerService service;

    @BeforeEach
    void setUp() {
        service = new CustomerService(repository, new CustomerMapper());
    }

    @Test
    void createSavesNormalizedCustomer() {
        when(repository.save(any(Customer.class))).thenAnswer(inv -> {
            Customer c = inv.getArgument(0);
            c.setId(1L);
            return c;
        });

        CustomerResponseDto response = service.createCustomer(request("  Asha Rao ", "9876543210", "Asha@Example.COM"));

        ArgumentCaptor<Customer> saved = ArgumentCaptor.forClass(Customer.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("Asha Rao");
        assertThat(saved.getValue().getEmail()).isEqualTo("asha@example.com");
        assertThat(saved.getValue().isActive()).isTrue();
        assertThat(response.getId()).isEqualTo(1L);
        assertThat(response.getEmail()).isEqualTo("asha@example.com");
    }

    @Test
    void createRejectsDuplicatePhone() {
        when(repository.existsByPhone("9876543210")).thenReturn(true);

        assertThatThrownBy(() -> service.createCustomer(request("Asha", "9876543210", "asha@example.com")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("phone");
        verify(repository, never()).save(any());
    }

    @Test
    void createRejectsDuplicateEmailIgnoringCase() {
        when(repository.existsByEmailIgnoreCase("asha@example.com")).thenReturn(true);

        assertThatThrownBy(() -> service.createCustomer(request("Asha", "9876543210", "ASHA@example.com")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("email");
        verify(repository, never()).save(any());
    }

    @Test
    void getByIdThrowsWhenMissing() {
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getCustomerById(99L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getAllReturnsOnlyActiveCustomers() {
        when(repository.findByActiveTrue()).thenReturn(List.of(customer(1L, true), customer(2L, true)));

        assertThat(service.getAllCustomers()).extracting(CustomerResponseDto::getId).containsExactly(1L, 2L);
    }

    @Test
    void updateChangesFieldsWhenNoConflict() {
        Customer existing = customer(5L, true);
        when(repository.findById(5L)).thenReturn(Optional.of(existing));
        when(repository.save(existing)).thenReturn(existing);

        CustomerResponseDto response = service.updateCustomer(5L, request("New Name", "9000000001", "New@Example.com"));

        assertThat(response.getName()).isEqualTo("New Name");
        assertThat(response.getPhone()).isEqualTo("9000000001");
        assertThat(response.getEmail()).isEqualTo("new@example.com");
    }

    @Test
    void updateRejectsPhoneOwnedByAnotherCustomer() {
        when(repository.findById(5L)).thenReturn(Optional.of(customer(5L, true)));
        when(repository.existsByPhoneAndIdNot("9000000001", 5L)).thenReturn(true);

        assertThatThrownBy(() -> service.updateCustomer(5L, request("X", "9000000001", "x@example.com")))
                .isInstanceOf(DuplicateResourceException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void updateRejectsEmailOwnedByAnotherCustomer() {
        when(repository.findById(5L)).thenReturn(Optional.of(customer(5L, true)));
        when(repository.existsByEmailIgnoreCaseAndIdNot("x@example.com", 5L)).thenReturn(true);

        assertThatThrownBy(() -> service.updateCustomer(5L, request("X", "9000000001", "X@example.com")))
                .isInstanceOf(DuplicateResourceException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void updateThrowsWhenMissing() {
        when(repository.findById(5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateCustomer(5L, request("X", "9000000001", "x@example.com")))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void deactivateAndActivateToggleFlag() {
        Customer c = customer(7L, true);
        when(repository.findById(7L)).thenReturn(Optional.of(c));

        service.deactivateCustomer(7L);
        assertThat(c.isActive()).isFalse();

        service.activateCustomer(7L);
        assertThat(c.isActive()).isTrue();
    }

    @Test
    void deactivateRejectsAlreadyInactive() {
        when(repository.findById(7L)).thenReturn(Optional.of(customer(7L, false)));

        assertThatThrownBy(() -> service.deactivateCustomer(7L)).isInstanceOf(BusinessException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void activateRejectsAlreadyActive() {
        when(repository.findById(7L)).thenReturn(Optional.of(customer(7L, true)));

        assertThatThrownBy(() -> service.activateCustomer(7L)).isInstanceOf(BusinessException.class);
        verify(repository, never()).save(any());
    }

    private static CustomerRequestDto request(String name, String phone, String email) {
        CustomerRequestDto dto = new CustomerRequestDto();
        dto.setName(name);
        dto.setPhone(phone);
        dto.setEmail(email);
        dto.setAddress("12 MG Road, Bengaluru");
        return dto;
    }

    private static Customer customer(Long id, boolean active) {
        Customer c = new Customer();
        c.setId(id);
        c.setName("Customer " + id);
        c.setPhone("90000000" + String.format("%02d", id));
        c.setEmail("c" + id + "@example.com");
        c.setAddress("Somewhere");
        c.setActive(active);
        return c;
    }
}
