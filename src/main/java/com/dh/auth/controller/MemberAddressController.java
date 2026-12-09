package com.dh.auth.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.dh.auth.config.CustomerJwtVerifier;
import com.dh.auth.config.CustomerPrincipal;
import com.dh.auth.dto.AddressDtos.AddressResponse;
import com.dh.auth.dto.AddressDtos.CreateAddressRequest;
import com.dh.auth.dto.AddressDtos.UpdateAddressRequest;
import com.dh.auth.entity.MemberAddress;
import com.dh.auth.service.MemberAddressService;

import jakarta.validation.Valid;

/**
 * 회원 배송지 CRUD API. JWT 서명 재검증으로 확보한 불변 sub({@code userId})로만 소유자를 식별한다
 * (auth.api#82).
 */
@Validated
@RestController
public class MemberAddressController {

    private static final String ACCESS_TOKEN_COOKIE = "ACCESS_TOKEN";

    private final MemberAddressService memberAddressService;
    private final CustomerJwtVerifier customerJwtVerifier;

    public MemberAddressController(
            MemberAddressService memberAddressService,
            CustomerJwtVerifier customerJwtVerifier) {
        this.memberAddressService = memberAddressService;
        this.customerJwtVerifier = customerJwtVerifier;
    }

    @GetMapping("/api/auth/addresses")
    public ResponseEntity<List<AddressResponse>> list(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<AddressResponse> addresses = memberAddressService.list(principal.userId()).stream()
                .map(AddressResponse::from)
                .toList();
        return ResponseEntity.ok(addresses);
    }

    @PostMapping("/api/auth/addresses")
    public ResponseEntity<AddressResponse> create(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @Valid @RequestBody CreateAddressRequest request) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemberAddress created = memberAddressService.create(principal.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(AddressResponse.from(created));
    }

    @PutMapping("/api/auth/addresses/{addressId}")
    public ResponseEntity<AddressResponse> update(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @PathVariable Long addressId,
            @Valid @RequestBody UpdateAddressRequest request) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemberAddress updated = memberAddressService.update(principal.userId(), addressId, request);
        return ResponseEntity.ok(AddressResponse.from(updated));
    }

    @DeleteMapping("/api/auth/addresses/{addressId}")
    public ResponseEntity<Void> delete(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @PathVariable Long addressId) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        memberAddressService.delete(principal.userId(), addressId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/api/auth/addresses/{addressId}/default")
    public ResponseEntity<AddressResponse> setDefault(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @CookieValue(value = ACCESS_TOKEN_COOKIE, required = false) String accessToken,
            @PathVariable Long addressId) {
        CustomerPrincipal principal = customerJwtVerifier.verifyRequest(authorization, accessToken);
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        MemberAddress updated = memberAddressService.setDefault(principal.userId(), addressId);
        return ResponseEntity.ok(AddressResponse.from(updated));
    }
}
