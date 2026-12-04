-- 운영 대시보드(REQ-ADM-02)의 프롬프트 버전별 평균 점수를 위해 평가에 채점 프롬프트 버전을 남긴다.
-- 질문을 모두 건너뛰어 LLM을 부르지 않은 평가와 이 변경 전의 평가는 NULL이다
ALTER TABLE evaluations ADD COLUMN prompt_version VARCHAR(40);
