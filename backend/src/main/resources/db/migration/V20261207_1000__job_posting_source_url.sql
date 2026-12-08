-- 공고를 주소로 등록한다 (REQ-JD-01, ADR-017). 서버가 읽어 온 본문은 raw_text에 그대로 둔다.
-- 이 변경 전에 본문으로 등록한 공고는 주소가 없다.
ALTER TABLE job_postings ADD COLUMN source_url VARCHAR(2048);
