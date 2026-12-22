-- 입점·광고 문의의 개인정보 수집·이용 동의 시각 (gateway#412).
-- 동의 없는 접수는 API 가 400 으로 거절한다. 이 열이 생기기 전 행과 배포 중 이전 버전이 넣는 행은
-- 동의를 받은 적이 없으므로 시각을 지어내지 않고 NULL 로 둔다.
ALTER TABLE business_inquiries ADD COLUMN privacy_consented_at TIMESTAMPTZ;
