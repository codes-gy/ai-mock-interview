-- LLM 모듈: 사용자별 하루 분석 횟수 (Issue #98, REQ-LLM-08)
--
-- 공고나 이력서를 지워도 그날 쓴 횟수가 줄지 않도록 따로 센다. 날짜는 한국 시간 기준이다.
-- 무엇을 분석했는지는 남기지 않는다. 탈퇴하면 함께 지워진다.
CREATE TABLE daily_analysis_usage (
    user_id    BIGINT  NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    usage_date DATE    NOT NULL,
    used       INTEGER NOT NULL CHECK (used > 0),
    PRIMARY KEY (user_id, usage_date)
);
