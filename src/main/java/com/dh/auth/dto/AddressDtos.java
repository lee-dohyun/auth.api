package com.dh.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.dh.auth.entity.MemberAddress;

/**
 * 회원 배송지 요청/응답 DTO. 컬럼 길이 한도(V3__member_addresses.sql)를 입력 단계에서 검증해
 * DB 절단 오류(500) 대신 400 Bad Request 를 반환한다.
 *
 * @author lee-dohyun
 * @since 2026-12-25
 * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
 */
public class AddressDtos {

    public record CreateAddressRequest(
            @Size(max = 30) String label,
            @NotBlank(message = "{validation.recipientName.required}") @Size(max = 50) String recipientName,
            @NotBlank(message = "{validation.contact.required}") @Size(max = 20) String phoneNumber,
            @NotBlank(message = "{validation.zipCode.required}") @Size(max = 10) String zipCode,
            @NotBlank(message = "{validation.address.required}") @Size(max = 200) String address1,
            @Size(max = 200) String address2,
            Boolean isDefault) {
    }

    public record UpdateAddressRequest(
            @Size(max = 30) String label,
            @NotBlank(message = "{validation.recipientName.required}") @Size(max = 50) String recipientName,
            @NotBlank(message = "{validation.contact.required}") @Size(max = 20) String phoneNumber,
            @NotBlank(message = "{validation.zipCode.required}") @Size(max = 10) String zipCode,
            @NotBlank(message = "{validation.address.required}") @Size(max = 200) String address1,
            @Size(max = 200) String address2,
            /** {@code true} 이면 기존 기본 배송지를 해제하고 이 배송지를 기본 배송지로 전환한다. */
            Boolean isDefault) {
    }

    public record AddressResponse(
            Long id,
            String label,
            String recipientName,
            String phoneNumber,
            String zipCode,
            String address1,
            String address2,
            boolean isDefault) {

        public static AddressResponse from(MemberAddress address) {
            return new AddressResponse(
                    address.getId(),
                    address.getLabel(),
                    address.getRecipientName(),
                    address.getPhoneNumber(),
                    address.getZipCode(),
                    address.getAddress1(),
                    address.getAddress2(),
                    address.isDefault());
        }
    }
}
