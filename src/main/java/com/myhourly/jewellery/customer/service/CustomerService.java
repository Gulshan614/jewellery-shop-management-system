package com.myhourly.jewellery.customer.service;

import com.myhourly.jewellery.common.exception.BusinessException;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import com.myhourly.jewellery.customer.dto.CustomerRequestDto;
import com.myhourly.jewellery.customer.dto.CustomerResponseDto;
import com.myhourly.jewellery.customer.entity.Customer;
import com.myhourly.jewellery.customer.mapper.CustomerMapper;
import com.myhourly.jewellery.customer.repository.CustomerRepository;
import com.myhourly.jewellery.common.exception.DuplicateResourceException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CustomerService {

    private final CustomerRepository customerRepository;
    private final CustomerMapper customerMapper;

    public CustomerService(
            CustomerRepository customerRepository,
            CustomerMapper customerMapper) {

        this.customerRepository = customerRepository;
        this.customerMapper = customerMapper;
    }


    @Transactional
    public CustomerResponseDto createCustomer(CustomerRequestDto request) {

        if (customerRepository.existsByPhone(request.getPhone())) {
            throw new DuplicateResourceException(
                    "Customer with this phone number already exists.");
        }

        if (customerRepository.existsByEmailIgnoreCase(
                CustomerMapper.normalizeEmail(request.getEmail()))) {
            throw new DuplicateResourceException(
                    "Customer with this email address already exists.");
        }

        Customer customer = customerMapper.toEntity(request);

        Customer savedCustomer = customerRepository.save(customer);

        return customerMapper.toResponse(savedCustomer);
    }


    @Transactional(readOnly = true)
    public CustomerResponseDto getCustomerById(Long id) {

        Customer customer = customerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Customer not found with id: " + id));

        return customerMapper.toResponse(customer);
    }


    @Transactional(readOnly = true)
    public List<CustomerResponseDto> getAllCustomers() {

        List<Customer> customers = customerRepository.findByActiveTrue();

        return customers.stream()
                .map(customerMapper::toResponse)
                .toList();
    }


    @Transactional
    public CustomerResponseDto updateCustomer(
            Long id,
            CustomerRequestDto request) {

        Customer customer = customerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Customer not found with id: " + id));

        if (customerRepository.existsByPhoneAndIdNot(request.getPhone(), id)) {
            throw new DuplicateResourceException(
                    "Customer with this phone number already exists.");
        }

        if (customerRepository.existsByEmailIgnoreCaseAndIdNot(
                CustomerMapper.normalizeEmail(request.getEmail()), id)) {
            throw new DuplicateResourceException(
                    "Customer with this email address already exists.");
        }

        customerMapper.updateEntity(customer, request);

        Customer updatedCustomer = customerRepository.save(customer);

        return customerMapper.toResponse(updatedCustomer);
    }


    @Transactional
    public void deactivateCustomer(Long id) {

        Customer customer = customerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Customer not found with id: " + id));

        if (!customer.isActive()) {
            throw new BusinessException("Customer is already inactive.");
        }

        customer.setActive(false);
        customerRepository.save(customer);
    }

    @Transactional
    public void activateCustomer(Long id) {

        Customer customer = customerRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Customer not found with id: " + id));

        if (customer.isActive()) {
            throw new BusinessException("Customer is already active.");
        }

        customer.setActive(true);
        customerRepository.save(customer);
    }


}