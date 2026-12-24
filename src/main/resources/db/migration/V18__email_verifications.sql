-- 회원가입 이메일 인증번호 (auth.api#110). 주소당 한 행만 두고 재발송 때 갱신한다.
-- 가입 전 데이터라 회원과 연결하지 않는다. 마지막 발송 하루 뒤 배치가 지운다(개인정보 최소 보유).
CREATE TABLE email_verifications (
    id                    BIGSERIAL    PRIMARY KEY,
    -- 앞뒤 공백을 없애고 소문자로 바꾼 값
    email                 VARCHAR(254) NOT NULL,
    -- 확인에 성공하면 즉시 NULL
    otp_code              VARCHAR(6)   NULL,
    otp_expires_at        TIMESTAMP    NOT NULL,
    attempt_count         INT          NOT NULL DEFAULT 0,
    last_sent_at          TIMESTAMP    NOT NULL,
    -- 주소당 하루 발송 상한 계산용
    send_count            INT          NOT NULL,
    send_window_started_at TIMESTAMP   NOT NULL,
    -- 확인에 성공한 사람만 아는 값. 가입 요청이 이 값을 내야 한다
    verification_token    VARCHAR(36)  NULL,
    verified_at           TIMESTAMP    NULL,
    CONSTRAINT uq_email_verifications_email UNIQUE (email)
);

CREATE INDEX idx_email_verifications_last_sent_at ON email_verifications (last_sent_at);
