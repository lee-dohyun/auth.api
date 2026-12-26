package com.dh.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;

/**
 * 비밀번호 해시를 옮겨 만든 계정으로 실제 Keycloak 에 로그인되는지 본다 (gateway#433). 해시 형식은 Keycloak 내부
 * 표현이라 실제 서버로만 확인된다. 비밀번호 정책은 운영과 같게 켠다.
 */
class RealmAccountProvisionerIntegrationTest {

    private static final String REALM = "partner-provision";
    private static final String PASSWORD = "승인전-password-1";

    private static RealmAccountProvisioner provisioner;
    private static KeycloakClient login;

    @BeforeAll
    static void setUpRealm() {
        KeycloakTestServer.createRealm(REALM, Map.of("passwordPolicy", "length(10) and notUsername"));
        provisioner = KeycloakTestServer.provisioner(REALM);
        login = KeycloakTestServer.client(REALM);
    }

    @Test
    @DisplayName("신청 때 정한 비밀번호로 로그인되고, 속성이 붙고, 같은 주소로는 다시 만들지 않는다")
    void 해시로_계정_생성() {
        String email = "seller@example.com";
        PasswordHash hash = PasswordHash.parse(PasswordHash.create(email, PASSWORD).serialize());

        assertThat(provisioner.createAccount(email, "상점", Map.of("seller_id", List.of("77")), hash)).isTrue();

        assertThat(login.passwordGrant(email, PASSWORD, false).accessToken()).isNotBlank();
        assertThat(provisioner.findByUsername(email)).get()
                .satisfies(a -> assertThat(a.attributes()).containsEntry("seller_id", List.of("77")));
        assertThat(provisioner.createAccount(email, "상점", Map.of("seller_id", List.of("78")), hash)).isFalse();
        assertThat(provisioner.findByUsername("nobody@example.com")).isEmpty();
    }

    @Test
    @DisplayName("manage-users 만으로 고른 렐름 역할을 주고, 다시 줘도 같으며, 없는 역할이 섞이면 아무것도 주지 않는다")
    void 렐름_역할_부여() {
        KeycloakTestServer.createRealmRole(REALM, "ORDER_MANAGER");
        KeycloakTestServer.createRealmRole(REALM, "PARTNER");
        String email = "staff@example.com";
        provisioner.createAccount(email, "직원", Map.of(), PasswordHash.create(email, PASSWORD));
        String id = provisioner.findByUsername(email).orElseThrow().id();

        assertThatThrownBy(() -> provisioner.grantRealmRoles(id, List.of("ORDER_MANAGER", "NOPE")))
                .isInstanceOf(RestClientException.class);
        assertThat(KeycloakTestServer.realmRolesOf(REALM, id)).doesNotContain("ORDER_MANAGER");

        provisioner.grantRealmRoles(id, List.of("ORDER_MANAGER"));
        provisioner.grantRealmRoles(id, List.of("ORDER_MANAGER"));
        assertThat(KeycloakTestServer.realmRolesOf(REALM, id)).contains("ORDER_MANAGER").doesNotContain("PARTNER");
    }
}
