-- 탈퇴한 회원의 상품 쪽 개인정보(리뷰 작성자·찜·장바구니) 파기 요청 (gateway#446).
-- 회원 정보를 지우는 트랜잭션에서 함께 남기고, product.api 가 파기를 마치면 행을 지운다.
-- product.api 가 멈춰 있거나 이 서비스가 도중에 재시작해도 행이 남아 스케줄러가 이어서 처리한다.
CREATE TABLE member_purge_tasks (
    id               BIGSERIAL    PRIMARY KEY,
    keycloak_user_id VARCHAR(128) NOT NULL,
    attempts         INT          NOT NULL DEFAULT 0,
    last_error       VARCHAR(500) NULL,
    next_attempt_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_member_purge_tasks_user UNIQUE (keycloak_user_id)
);
