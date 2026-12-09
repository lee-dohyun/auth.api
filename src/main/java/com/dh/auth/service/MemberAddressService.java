package com.dh.auth.service;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.dh.auth.config.Messages;
import com.dh.auth.dto.AddressDtos.CreateAddressRequest;
import com.dh.auth.dto.AddressDtos.UpdateAddressRequest;
import com.dh.auth.entity.Member;
import com.dh.auth.entity.MemberAddress;
import com.dh.auth.repository.MemberAddressRepository;
import com.dh.auth.repository.MemberRepository;

/** 회원 배송지 CRUD. JWT 재검증으로 확보한 Keycloak sub(불변 식별자)를 기준으로 Member 를 찾아 소유권을 확인한다 (auth.api#82). */
@Service
public class MemberAddressService {

    private final MemberAddressRepository memberAddressRepository;
    private final MemberRepository memberRepository;
    private final Messages messages;

    public MemberAddressService(
            MemberAddressRepository memberAddressRepository,
            MemberRepository memberRepository,
            Messages messages) {
        this.memberAddressRepository = memberAddressRepository;
        this.memberRepository = memberRepository;
        this.messages = messages;
    }

    @Transactional(readOnly = true)
    public List<MemberAddress> list(String keycloakUserId) {
        Member member = resolveMember(keycloakUserId);
        return memberAddressRepository.findByMemberIdOrderByIsDefaultDescCreatedAtDesc(member.getId());
    }

    @Transactional
    public MemberAddress create(String keycloakUserId, CreateAddressRequest request) {
        Member member = resolveMember(keycloakUserId);
        boolean makeDefault = Boolean.TRUE.equals(request.isDefault())
                || memberAddressRepository.findByMemberIdAndIsDefaultTrue(member.getId()).isEmpty();

        MemberAddress address = new MemberAddress(
                member,
                request.label(),
                request.recipientName(),
                request.phoneNumber(),
                request.zipCode(),
                request.address1(),
                request.address2(),
                false);
        memberAddressRepository.save(address);

        if (makeDefault) {
            applyDefault(member.getId(), address);
        }
        return address;
    }

    @Transactional
    public MemberAddress update(String keycloakUserId, Long addressId, UpdateAddressRequest request) {
        MemberAddress address = resolveOwnedAddress(keycloakUserId, addressId);
        address.update(
                request.label(),
                request.recipientName(),
                request.phoneNumber(),
                request.zipCode(),
                request.address1(),
                request.address2());
        return address;
    }

    @Transactional
    public void delete(String keycloakUserId, Long addressId) {
        MemberAddress address = resolveOwnedAddress(keycloakUserId, addressId);
        memberAddressRepository.delete(address);
    }

    @Transactional
    public MemberAddress setDefault(String keycloakUserId, Long addressId) {
        MemberAddress address = resolveOwnedAddress(keycloakUserId, addressId);
        applyDefault(address.getMember().getId(), address);
        return address;
    }

    private void applyDefault(Long memberId, MemberAddress newDefault) {
        memberAddressRepository.findByMemberIdAndIsDefaultTrue(memberId)
                .filter(current -> !current.getId().equals(newDefault.getId()))
                .ifPresent(MemberAddress::unmarkAsDefault);
        newDefault.markAsDefault();
    }

    private MemberAddress resolveOwnedAddress(String keycloakUserId, Long addressId) {
        Member member = resolveMember(keycloakUserId);
        return memberAddressRepository.findByIdAndMemberId(addressId, member.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, messages.get("address.notFound")));
    }

    private Member resolveMember(String keycloakUserId) {
        return memberRepository.findByKeycloakUserId(keycloakUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, messages.get("member.notFound")));
    }
}
