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

    /**
     * 배송지 정보를 수정한다. {@code request.isDefault()} 가 {@code true} 이면 같은 트랜잭션 안에서
     * 기존 기본 배송지를 해제하고 이 배송지를 기본 배송지로 전환한다.
     *
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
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
        if (Boolean.TRUE.equals(request.isDefault())) {
            applyDefault(address.getMember().getId(), address);
        }
        return address;
    }

    /**
     * 배송지를 삭제한다. 삭제한 배송지가 기본 배송지였다면 남은 배송지 중 가장 최근 항목을
     * 기본 배송지로 자동 승계해 "기본 배송지 0건" 상태를 막는다.
     *
     * <p>부분 유니크 인덱스({@code idx_member_addresses_default}) 충돌을 막기 위해 DELETE 를
     * 먼저 flush 한 뒤 승계 대상을 조회·갱신한다.
     *
     * @author lee-dohyun
     * @since 2026-12-25
     * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
     */
    @Transactional
    public void delete(String keycloakUserId, Long addressId) {
        MemberAddress address = resolveOwnedAddress(keycloakUserId, addressId);
        boolean wasDefault = address.isDefault();
        Long memberId = address.getMember().getId();
        memberAddressRepository.delete(address);
        memberAddressRepository.flush();
        if (wasDefault) {
            memberAddressRepository.findFirstByMemberIdOrderByCreatedAtDescIdDesc(memberId)
                    .ifPresent(MemberAddress::markAsDefault);
        }
    }

    @Transactional
    public MemberAddress setDefault(String keycloakUserId, Long addressId) {
        MemberAddress address = resolveOwnedAddress(keycloakUserId, addressId);
        applyDefault(address.getMember().getId(), address);
        return address;
    }

    /**
     * 기본 배송지를 교체한다. Postgres 부분 유니크 인덱스({@code idx_member_addresses_default})는
     * UPDATE 순서가 뒤집히면 일시적 중복으로 실패하므로 해제 결과를 먼저 flush 한다.
     */
    private void applyDefault(Long memberId, MemberAddress newDefault) {
        memberAddressRepository.findByMemberIdAndIsDefaultTrue(memberId)
                .filter(current -> !current.getId().equals(newDefault.getId()))
                .ifPresent(current -> {
                    current.unmarkAsDefault();
                    memberAddressRepository.flush();
                });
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
