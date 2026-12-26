package com.dh.auth.config;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** product.api 의 내부 API 를 호출한다. 클러스터 내부망 전용이라 게이트웨이를 거치지 않는다 (gateway#446). */
@Component
public class ProductApiClient {

    private final RestClient restClient;

    public ProductApiClient(
            RestClient.Builder builder,
            @Value("${product-api.base-url:http://product-api.customer.svc.cluster.local:8080}") String baseUrl) {
        // 고객의 탈퇴 요청 안에서도 부르므로 product.api 가 멈춰 있으면 빨리 포기하고 재시도에 맡긴다.
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(2))
                        .build());
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = builder
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    String requestId = MDC.get(RequestCorrelationFilter.MDC_REQUEST_ID);
                    if (requestId != null && !requestId.isBlank()) {
                        request.getHeaders().set(RequestCorrelationFilter.REQUEST_ID_HEADER, requestId);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }

    /**
     * 탈퇴한 회원의 리뷰 작성자 정보·찜·장바구니를 파기한다. 여러 번 불러도 결과가 같다.
     *
     * @throws org.springframework.web.client.RestClientException 연결 실패·시간 초과·2xx 가 아닌 응답
     */
    public void purgeMemberData(String keycloakUserId) {
        restClient.post()
                .uri("/internal/member-data/purge")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("userId", keycloakUserId))
                .retrieve()
                .toBodilessEntity();
    }

    /** 협력사가 가입 화면에 적은 사업자 정보. */
    public record SellerApplication(
            String name,
            String businessRegistrationNo,
            String mailOrderSalesNo,
            String representativeName,
            String address,
            String phone,
            String email) {
    }

    /** 화면 가입으로 만들어진 판매자. */
    public record SignupSeller(Long sellerId, UUID signupApplicationId, String name, String status) {
    }

    /**
     * 협력사 가입 신청을 심사 대기 판매자로 올린다. 같은 신청 번호로 여러 번 불러도 판매자는 하나다 (gateway#433).
     *
     * @throws org.springframework.web.client.RestClientException 연결 실패·시간 초과·2xx 가 아닌 응답
     */
    public void submitSellerApplication(UUID applicationId, SellerApplication application) {
        restClient.put()
                .uri("/internal/seller-applications/{applicationId}", applicationId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(application)
                .retrieve()
                .toBodilessEntity();
    }

    /** @return 화면 가입으로 만들어진 판매자가 아니면 empty */
    public Optional<SignupSeller> findSignupSeller(long sellerId) {
        try {
            return Optional.ofNullable(restClient.get()
                    .uri("/internal/seller-applications/by-seller/{sellerId}", sellerId)
                    .retrieve()
                    .body(SignupSeller.class));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }
}
