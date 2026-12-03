-- 기준 마이그레이션. 각 모듈의 테이블은 모듈 Issue에서 추가한다.
-- 파일 이름 규칙: V<yyyyMMdd_HHmm>__<설명>.sql (병합된 파일은 수정하지 않는다)
COMMENT ON SCHEMA public IS 'AI 모의면접 플랫폼';
