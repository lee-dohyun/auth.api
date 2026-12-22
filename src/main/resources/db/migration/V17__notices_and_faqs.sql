-- 공지사항·FAQ (gateway#417). store.front 에 하드코딩돼 있던 글을 그대로 옮긴다.
-- notices.public_id: www.posselect.com/notices/{public_id} 주소다. 옮긴 글은 기존 주소가 깨지지 않게 옛 번호를
--   그대로 쓰고, 새 글은 UUIDv7 을 쓴다. 그래서 UUID 가 아니라 문자열이다. 순번 PK 는 밖으로 내보내지 않는다.
-- request_id: 작성 화면이 제출마다 만드는 멱등성 키. 다시 눌러도 글이 두 개 생기지 않는다(옮긴 글은 NULL).
CREATE TABLE notices (
    id BIGSERIAL PRIMARY KEY,
    public_id VARCHAR(36) NOT NULL,
    request_id UUID,
    category VARCHAR(16) NOT NULL CHECK (category IN ('NOTICE', 'EVENT', 'MAINTENANCE')),
    title VARCHAR(200) NOT NULL,
    body TEXT NOT NULL,
    posted_on DATE NOT NULL,
    published BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE UNIQUE INDEX uq_notices_public_id ON notices (public_id);
CREATE UNIQUE INDEX uq_notices_request_id ON notices (request_id);

CREATE TABLE faqs (
    id BIGSERIAL PRIMARY KEY,
    public_id UUID NOT NULL,
    request_id UUID,
    category VARCHAR(16) NOT NULL CHECK (category IN ('DELIVERY', 'RETURN_EXCHANGE', 'MEMBER', 'ORDER_PAYMENT')),
    question VARCHAR(200) NOT NULL,
    answer TEXT NOT NULL,
    sort_order INTEGER NOT NULL,
    published BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE UNIQUE INDEX uq_faqs_public_id ON faqs (public_id);
CREATE UNIQUE INDEX uq_faqs_request_id ON faqs (request_id);

INSERT INTO notices (public_id, category, title, body, posted_on, published) VALUES
('1', 'NOTICE', 'PosSelect 서비스를 시작합니다', '안녕하세요, PosSelect입니다.

저희 PosSelect가 정식으로 서비스를 시작했습니다. 다양한 카테고리의 상품을 합리적인 가격에 만나보실 수 있으며, 앞으로도 더 나은 쇼핑 경험을 드릴 수 있도록 노력하겠습니다.

많은 관심과 이용 부탁드립니다.', '2026-05-01', TRUE),
('2', 'NOTICE', '이용약관 개정 안내', '이용약관이 일부 개정되어 안내드립니다.

· 시행일자: 2026년 6월 15일
· 주요 변경사항: 청약철회 절차 조항 구체화, 분쟁해결 조항 추가

변경된 약관은 시행일부터 적용되며, 자세한 내용은 이용약관 페이지에서 확인하실 수 있습니다.', '2026-06-15', TRUE),
('4', 'EVENT', '여름 시즌오프 특가전 (최대 40% 할인)', '여름 상품 시즌오프 특가전을 진행합니다.

· 기간: 2026년 7월 20일 ~ 8월 3일
· 대상: 여름 카테고리 전 상품, 최대 40% 할인
· 특가 상품은 재고 소진 시 조기 종료될 수 있습니다

많은 이용 부탁드립니다.', '2026-07-20', TRUE),
('6', 'NOTICE', '개인정보처리방침 개정 안내', '개인정보처리방침이 일부 개정되어 안내드립니다.

· 시행일자: 2026년 8월 13일
· 주요 변경사항: 개인정보 처리 위탁업체 목록 갱신, 보유기간 명시 방식 구체화

자세한 내용은 개인정보처리방침 페이지에서 확인하실 수 있습니다.', '2026-08-13', TRUE),
('7', 'MAINTENANCE', '서버 정기 점검 완료 안내', '보다 안정적인 서비스 제공을 위해 진행한 정기 점검이 완료되었습니다.

· 점검 일시: 2026년 8월 16일(일) 02:00 ~ 04:00 (2시간)
· 점검 내용: 서버 인프라 점검 및 성능 개선
· 영향: 점검 시간 동안 주문/결제/로그인 등 전 서비스 이용이 일시 중단되었습니다

이용에 불편을 드려 죄송했습니다.', '2026-08-16', TRUE),
('9', 'NOTICE', '추석 연휴 배송 및 고객센터 운영 안내', '다가오는 추석 연휴 기간(9/24~9/27) 동안 배송 및 고객센터 운영이 아래와 같이 변경될 예정임을 미리 안내드립니다.

· 주문 마감: 9/23(수) 15시까지 결제 완료 건은 연휴 전 출고
· 배송: 연휴 기간 중 택배사 휴무로 배송이 지연될 수 있습니다
· 고객센터: 연휴 기간 휴무, 9/28(월)부터 정상 운영

이용에 불편을 드리지 않도록 미리 준비해 주시길 바랍니다.', '2026-08-20', TRUE),
('10', 'NOTICE', '개인정보처리방침 변경 안내 (2026년 12월 29일 시행)', '입점 문의와 광고 문의를 온라인으로 접수하기 위해 개인정보처리방침을 아래와 같이 변경합니다.

· 시행일자: 2026년 12월 29일
· 추가되는 수집 항목: 입점·광고 문의 시(필수) 회사명 또는 브랜드명, 담당자 이름, 연락처, 이메일, 문의 내용
· 추가되는 이용 목적: 입점·광고 문의 확인, 상담, 답변 연락
· 추가되는 보유 기간: 입점·광고 문의 기록은 처리 완료 후 1년 동안 보관한 뒤 파기

입점·광고 문의를 남기지 않는 고객님의 개인정보 처리에는 달라지는 내용이 없습니다. 변경된 개인정보처리방침은 시행일부터 개인정보처리방침 페이지에서 확인하실 수 있습니다.', '2026-12-22', TRUE);

INSERT INTO faqs (public_id, category, question, answer, sort_order, published) VALUES
(gen_random_uuid(), 'DELIVERY', '배송은 보통 얼마나 걸리나요?', '출고 일정은 상품마다 다릅니다. 상품 상세의 배송 정보에 적힌 일정을 확인해 주세요.
출고 후에는 택배사 사정에 따라 도착이 늦어질 수 있습니다.', 10, TRUE),
(gen_random_uuid(), 'DELIVERY', '배송지를 변경할 수 있나요?', '주문한 뒤에는 배송지를 바꿀 수 없습니다.
상품이 출고되기 전이라면 마이페이지 > 주문 상세의 ''취소·반품·교환''에서 주문을 취소한 뒤, 새 배송지로 다시 주문해 주세요.', 20, TRUE),
(gen_random_uuid(), 'RETURN_EXCHANGE', '교환이나 반품은 어떻게 신청하나요?', '배송 완료 후 7일 이내에 마이페이지 > 주문 상세의 ''취소·반품·교환''에서 신청할 수 있습니다.
교환은 상품 하자나 오배송일 때만 신청할 수 있습니다. 단순 변심 반품은 상품별 반품 배송비(편도)를 뺀 금액이 환불됩니다.', 30, TRUE),
(gen_random_uuid(), 'MEMBER', '비회원도 구매가 가능한가요?', '네, 가능합니다.
로그인하지 않고 주문하면 비회원 주문이 됩니다. 주문 내역은 비회원 주문 조회(https://product.posselect.com/guest-order)에서 주문번호와 주문할 때 적은 연락처로 확인할 수 있고, 같은 화면에서 취소·반품·교환도 신청할 수 있습니다.', 40, TRUE),
(gen_random_uuid(), 'MEMBER', '회원 탈퇴는 어떻게 하나요?', '마이페이지의 ''회원 탈퇴'' 버튼으로 진행하실 수 있습니다.', 50, TRUE);
