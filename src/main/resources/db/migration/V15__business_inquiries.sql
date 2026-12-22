-- 사업 문의: www.posselect.com/partners(입점)·/ads(광고) 비로그인 접수 (gateway#412).
-- public_id: 화면에 보여 주는 접수 번호이자 관리 API 의 식별자(UUIDv7). 순번 PK 는 밖으로 내보내지 않는다.
-- request_id: 폼이 제출마다 만드는 멱등성 키. 응답을 못 받고 다시 눌러도 문의가 두 건 생기지 않는다.
CREATE TABLE business_inquiries (
    id BIGSERIAL PRIMARY KEY,
    public_id UUID NOT NULL,
    request_id UUID NOT NULL,
    type VARCHAR(16) NOT NULL CHECK (type IN ('PARTNERSHIP', 'ADVERTISING')),
    company_name VARCHAR(100) NOT NULL,
    contact_name VARCHAR(50) NOT NULL,
    phone VARCHAR(20) NOT NULL,
    email VARCHAR(254) NOT NULL,
    content TEXT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'RECEIVED' CHECK (status IN ('RECEIVED', 'REVIEWING', 'COMPLETED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uq_business_inquiries_public_id ON business_inquiries (public_id);
CREATE UNIQUE INDEX uq_business_inquiries_request_id ON business_inquiries (request_id);
CREATE INDEX idx_business_inquiries_created ON business_inquiries (created_at DESC, id DESC);
