package com.finsure.pharmacy.customer;

import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.pharmacy.customer.dto.CustomerDtos.CustomerDto;
import com.finsure.pharmacy.customer.dto.CustomerDtos.CustomerRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Customers of the selected organization (CUSTOMER_VIEW / CUSTOMER_MANAGE). */
@Tag(name = "Customers")
@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
public class CustomerController {

    private final CustomerService customerService;

    @Operation(summary = "Search customers (q matches name, code, mobile or GSTIN)")
    @GetMapping
    public ApiResponse<PageResponse<CustomerDto>> list(@RequestParam(required = false) String q,
                                                       @RequestParam(required = false) String type,
                                                       @RequestParam(required = false) String status,
                                                       @RequestParam(defaultValue = "0") int page,
                                                       @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(customerService.list(q, type, status, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<CustomerDto> get(@PathVariable UUID id) {
        return ApiResponse.ok(customerService.get(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CustomerDto> create(@Valid @RequestBody CustomerRequest request) {
        return ApiResponse.ok(customerService.create(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<CustomerDto> update(@PathVariable UUID id, @Valid @RequestBody CustomerRequest request) {
        return ApiResponse.ok(customerService.update(id, request));
    }
}
