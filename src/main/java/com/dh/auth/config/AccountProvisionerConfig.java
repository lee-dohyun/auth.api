package com.dh.auth.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.dh.auth.security.RealmAccountProvisioner;

@Configuration
public class AccountProvisionerConfig {

    /** partner 렐름 계정 발급. admin.front 의 수동 발급과 같은 서비스 계정(partner-provisioner)을 쓴다. */
    @Bean
    RealmAccountProvisioner partnerAccountProvisioner(
            @Value("${keycloak.url}") String keycloakUrl,
            @Value("${partner-signup.realm}") String realm,
            @Value("${partner-signup.provisioner-client-id}") String clientId,
            @Value("${partner-signup.provisioner-client-secret}") String clientSecret) {
        return new RealmAccountProvisioner(keycloakUrl, realm, clientId, clientSecret);
    }

    /** staff 렐름 계정 발급(gateway#434). 직원 계정을 만들 수 있는 유일한 앱 자격증명이다. */
    @Bean
    RealmAccountProvisioner staffAccountProvisioner(
            @Value("${keycloak.url}") String keycloakUrl,
            @Value("${staff-signup.realm}") String realm,
            @Value("${staff-signup.provisioner-client-id}") String clientId,
            @Value("${staff-signup.provisioner-client-secret}") String clientSecret) {
        return new RealmAccountProvisioner(keycloakUrl, realm, clientId, clientSecret);
    }
}
