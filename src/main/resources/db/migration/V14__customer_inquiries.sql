-- 1:1 고객 문의 (gateway#335).
CREATE TABLE customer_inquiries (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(128) NOT NULL,
    order_id BIGINT,
    category VARCHAR(32) NOT NULL CHECK (category IN ('ORDER', 'DELIVERY', 'PRODUCT', 'PAYMENT', 'ACCOUNT', 'OTHER')),
    title VARCHAR(200) NOT NULL,
    content TEXT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'ANSWERED')),
    answer_content TEXT,
    answered_by_sub VARCHAR(128),
    answered_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_customer_inquiries_user_created ON customer_inquiries (user_id, created_at DESC);
CREATE INDEX idx_customer_inquiries_status_created ON customer_inquiries (status, created_at DESC);
