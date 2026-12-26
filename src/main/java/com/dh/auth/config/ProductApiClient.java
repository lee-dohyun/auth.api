package com.dh.auth.config;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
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
}
