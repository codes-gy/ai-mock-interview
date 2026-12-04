-- ANA 모듈: 답변 분석 지표 (REQ-ANA-01~05). 답변을 저장할 때 마스킹본으로 계산해 함께 저장한다 (LLM 미사용)

CREATE TABLE answer_metrics (
    answer_id           BIGINT       PRIMARY KEY REFERENCES answers (id) ON DELETE CASCADE,
    char_count          INTEGER      NOT NULL CHECK (char_count >= 0),          -- 공백 제외 글자 수
    sentence_count      INTEGER      NOT NULL CHECK (sentence_count >= 0),
    avg_sentence_length NUMERIC(7, 1) NOT NULL CHECK (avg_sentence_length >= 0),
    length_status       VARCHAR(10)  NOT NULL CHECK (length_status IN ('SHORT', 'OK', 'LONG')),
    filler_counts       JSONB        NOT NULL,                                  -- {"음": 2, "사실": 1}
    star                JSONB        NOT NULL,                                  -- {"present": ["SITUATION"], "missing": ["RESULT"]}
    numeric_count       INTEGER      NOT NULL CHECK (numeric_count >= 0),       -- 수치와 단위를 함께 쓴 횟수
    created_at          TIMESTAMPTZ  NOT NULL
);
