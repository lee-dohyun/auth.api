package com.dh.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dh.auth.dto.AddressDtos.CreateAddressRequest;
import com.dh.auth.dto.AddressDtos.UpdateAddressRequest;
import com.dh.auth.entity.MemberAddress;

/**
 * 배송지 기본 자동 승계·수정 시 기본 전환을 실제 Postgres 부분 유니크 인덱스
 * ({@code idx_member_addresses_default}) 위에서 검증한다.
 *
 * @author lee-dohyun
 * @since 2026-12-25
 * @see <a href="https://github.com/lee-dohyun/auth.api/issues/117">auth.api#117</a>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class MemberAddressServiceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withStartupTimeout(Duration.ofMinutes(3));

    @Autowired
    private MemberAddressService addressService;

    @Autowired
    private MemberService memberService;

    private String newMember() {
        String sub = UUID.randomUUID().toString();
        memberService.createMemberForSocialLogin(sub);
        return sub;
    }

    private CreateAddressRequest addr(String label, boolean isDefault) {
        return new CreateAddressRequest(label, "홍길동", "010-1234-5678", "06000", "서울시 강남구", "101호", isDefault);
    }

    @Test
    @DisplayName("기본 배송지 삭제 시 남은 배송지 중 가장 최근 항목이 기본 배송지로 자동 승계된다")
    void 기본_배송지_삭제_시_최신_배송지_자동_승계() {
        String sub = newMember();
        MemberAddress first = addressService.create(sub, addr("첫째", true));
        MemberAddress older = addressService.create(sub, addr("둘째", false));
        MemberAddress newest = addressService.create(sub, addr("셋째", false));

        addressService.delete(sub, first.getId());

        List<MemberAddress> remaining = addressService.list(sub);
        assertThat(remaining).hasSize(2);
        assertThat(remaining).filteredOn(MemberAddress::isDefault)
                .extracting(MemberAddress::getId)
                .containsExactly(newest.getId());
        assertThat(remaining).filteredOn(a -> a.getId().equals(older.getId()))
                .allMatch(a -> !a.isDefault());
    }

    @Test
    @DisplayName("비기본 배송지 삭제 시 기존 기본 배송지는 그대로 유지된다")
    void 비기본_배송지_삭제_시_기본_유지() {
        String sub = newMember();
        MemberAddress first = addressService.create(sub, addr("기본", true));
        MemberAddress second = addressService.create(sub, addr("보조", false));

        addressService.delete(sub, second.getId());

        List<MemberAddress> remaining = addressService.list(sub);
        assertThat(remaining).hasSize(1);
        assertThat(remaining.get(0).getId()).isEqualTo(first.getId());
        assertThat(remaining.get(0).isDefault()).isTrue();
    }

    @Test
    @DisplayName("유일한 기본 배송지 삭제 시 남은 배송지가 없어도 예외 없이 성공한다")
    void 마지막_배송지_삭제() {
        String sub = newMember();
        MemberAddress only = addressService.create(sub, addr("집", true));

        addressService.delete(sub, only.getId());

        assertThat(addressService.list(sub)).isEmpty();
    }

    @Test
    @DisplayName("배송지 수정 요청에 isDefault=true 를 넣으면 기존 기본을 해제하고 해당 배송지를 기본으로 전환한다")
    void 수정_시_기본_배송지_전환() {
        String sub = newMember();
        MemberAddress first = addressService.create(sub, addr("집", true));
        MemberAddress second = addressService.create(sub, addr("회사", false));

        MemberAddress updated = addressService.update(
                sub,
                second.getId(),
                new UpdateAddressRequest("회사-수정", "김철수", "010-9999-8888", "04524", "서울시 중구", "202호", true));

        assertThat(updated.isDefault()).isTrue();
        assertThat(updated.getLabel()).isEqualTo("회사-수정");

        List<MemberAddress> all = addressService.list(sub);
        assertThat(all).filteredOn(MemberAddress::isDefault)
                .extracting(MemberAddress::getId)
                .containsExactly(second.getId());
        assertThat(all).filteredOn(a -> a.getId().equals(first.getId()))
                .allMatch(a -> !a.isDefault());
    }

    @Test
    @DisplayName("타인의 배송지 삭제·수정 시 404 Not Found 로 격리한다")
    void 타인_배송지_격리() {
        String owner = newMember();
        String other = newMember();
        MemberAddress target = addressService.create(owner, addr("집", true));

        assertThatThrownBy(() -> addressService.delete(other, target.getId()))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(addressService.list(owner)).hasSize(1);
    }
}
