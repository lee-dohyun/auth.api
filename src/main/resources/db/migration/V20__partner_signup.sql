-- 협력사 화면 가입 (gateway#433).

-- 인증번호에 용도를 붙인다. 고객 가입용으로 받은 번호가 협력사 가입에 통하면 안 되므로 주소+용도마다 한 행이다.
-- 기존 행은 전부 고객 가입용이고, 배포 중 이전 버전이 넣는 행도 기본값으로 고객 가입용이 된다.
ALTER TABLE email_verifications ADD COLUMN purpose VARCHAR(20) NOT NULL DEFAULT 'CUSTOMER_SIGNUP';
ALTER TABLE email_verifications ADD CONSTRAINT uq_email_verifications_email_purpose UNIQUE (email, purpose);
ALTER TABLE email_verifications DROP CONSTRAINT uq_email_verifications_email;

-- 승인 전 신청의 로그인 정보. Keycloak 계정은 승인 때 만들므로 그때까지 비밀번호 해시만 여기 둔다.
-- 상호·연락처 같은 사업자 정보는 product.api sellers 에만 있다(public_id 로 이어진다).
CREATE TABLE partner_signup_applications (
    id                   BIGSERIAL    PRIMARY KEY,
    -- product.api sellers.signup_application_id 와 같은 값
    public_id            UUID         NOT NULL,
    -- 인증을 마친 주소(소문자). 승인되면 로그인 아이디가 된다
    email                VARCHAR(254) NOT NULL,
    -- 계정을 만들면 즉시 NULL
    password_hash        VARCHAR(200) NULL,
    privacy_consented_at TIMESTAMPTZ  NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL,
    -- 마지막 신청 시각. 계정이 안 만들어진 채 90일이 지나면 배치가 지운다
    submitted_at         TIMESTAMPTZ  NOT NULL,
    activated_at         TIMESTAMPTZ  NULL,
    CONSTRAINT uq_partner_signup_applications_public_id UNIQUE (public_id),
    CONSTRAINT uq_partner_signup_applications_email UNIQUE (email)
);
