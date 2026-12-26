-- 관리자 화면 직원 가입 신청 (gateway#434). 승인 전에는 Keycloak 계정이 없고 비밀번호 해시만 여기 둔다.
CREATE TABLE staff_signup_applications (
    id                   BIGSERIAL    PRIMARY KEY,
    public_id            UUID         NOT NULL,
    -- 인증을 마친 주소(소문자). 승인되면 로그인 아이디가 된다
    email                VARCHAR(254) NOT NULL,
    name                 VARCHAR(100) NOT NULL,
    -- 계정을 만들면 즉시 NULL
    password_hash        VARCHAR(200) NULL,
    status               VARCHAR(20)  NOT NULL,
    -- 승인할 때 관리자가 고른 역할(쉼표 구분). 신청 본문에서는 받지 않는다
    granted_roles        VARCHAR(255) NULL,
    privacy_consented_at TIMESTAMPTZ  NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL,
    -- 마지막 신청 시각. 계정이 안 만들어진 채 90일이 지나면 배치가 지운다
    submitted_at         TIMESTAMPTZ  NOT NULL,
    decided_at           TIMESTAMPTZ  NULL,
    -- 계정과 역할까지 만든 시각. APPROVED 인데 NULL 이면 계정 생성을 다시 해야 한다
    provisioned_at       TIMESTAMPTZ  NULL,
    CONSTRAINT uq_staff_signup_applications_public_id UNIQUE (public_id),
    CONSTRAINT uq_staff_signup_applications_email UNIQUE (email),
    CONSTRAINT ck_staff_signup_applications_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_staff_signup_applications_roles CHECK (status <> 'APPROVED' OR granted_roles IS NOT NULL)
);
CREATE INDEX ix_staff_signup_applications_status ON staff_signup_applications (status, submitted_at DESC);
