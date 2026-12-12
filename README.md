# AI 가계부 백엔드 — 4개 테이블

프론트 요구사항에 맞춘 Spring Boot + H2 + Python TimesFM 2.5 REST API입니다. 프론트 화면은 포함하지 않습니다.

- [DB 구조: category / ledger / forecast_result / chat_message](docs/DATABASE.md)
- [프론트 전달 명세](docs/FRONTEND_HANDOFF.md)
- [OpenAPI JSON](docs/openapi.json)
- [요청 예시](docs/frontend-api.http)
- [실행 안내](docs/BACKEND_SETUP.md)
- [검증 기록](docs/VERIFICATION.md)

Java 21에서 실행:

```powershell
.\gradlew.bat bootRun
```

API: http://localhost:8080/api / Swagger: http://localhost:8080/swagger-ui/index.html
기본 DB는 `data/ledger.mv.db`입니다. MySQL 설치는 필요하지 않습니다.

## 제공 기능

거래 CRUD·부분 수정, 월/날짜별 목록과 합계, 카테고리, 대시보드, 전월 마감 기준 이번 달 지출 예측 저장·자동 갱신, AI 예산·구매 상담, 대화 본문 저장·조회입니다.

월 예측은 기록 시작일부터 직전 월 말일까지의 데이터로 이번 달 전체를 예측합니다. 예를 들어 2026년 12월 2일에는 2026년 11월 30일까지의 기록으로 12월만 예측하며, 2027년 1월 예측은 12월 기록 마감 후 1월 1일부터 계산합니다. 이번 달 실적을 예상 합계에 더하지 않습니다.

4개 테이블에 맞춰 정기수입/고정지출 설정 API, 고정/변동 구분, 결제수단, 영구 대화 요청 ID/상세 결과 저장을 제거했습니다. 전체 지출을 예측하고, 미래 정기수입을 추가하지 않습니다. 과거 대화에서는 본문만 복원합니다.

최소 90일의 완전한 기록과 Python 서버가 필요하며, LLM 대화에는 OpenAI 서버 키가 추가로 필요합니다. 설정이 없어도 CRUD는 동작합니다. 예측 상·하한은 검증 전까지 null입니다. 기록 확인 설정은 실행 중 메모리에 있으며 재시작 시 다시 확인합니다.

## DB 이전

기존 데이터는 V5 마이그레이션이 자동 이전합니다. 제거되는 정보는 먼저 `data/migration-backups`에 JSON 백업합니다. 기존 DB 최초 실행 전 파일 백업도 권장합니다. Flyway 버전 관리용 기술 테이블을 제외하면 서비스 테이블은 정확히 4개입니다.

## 테스트

```powershell
.\gradlew.bat test bootJar
python scripts/verify_h2.py
```

verify_h2.py는 별도 H2 파일과 가짜 모델 서버로 API·저장·재시작 보존을 확인합니다. 유료 호출이나 사용자 DB 변경은 하지 않습니다.

현재 단일 사용자·단일 서버용입니다. 로그인/사용자 분리와 공유 서버 배포는 포함하지 않습니다.

## TimesFM 전환 (2026-11-11)

- [설치·라이선스·설정 변경](docs/TIMESFM_SETUP.md)
- [합성 DB 시연 및 실제 모델 검증 결과](docs/TIMESFM_DEMO.md)

환경변수는 `TIMESFM_URL`, `TIMESFM_API_TOKEN`으로 변경되었습니다. 기존 `CHRONOS_*` 설정을 이전하세요.

2026-11-19: 서버 시작 시 대화만 초기화합니다(거래·예측 유지). 수입 입력은 출처/메모와 금액으로 간소화했습니다. 상세 실행·패치 안내는 [프론트 데모](docs/FRONTEND_DEMO.md)를 참고하세요.
