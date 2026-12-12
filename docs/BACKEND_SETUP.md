# H2 백엔드 실행 — 4개 테이블

Java 21과 Gradle Wrapper를 사용합니다. MySQL이나 Docker 없이 실행할 수 있습니다.

```powershell
.\gradlew.bat bootRun
```

기본 API http://localhost:8080/api, Swagger http://localhost:8080/swagger-ui/index.html.
기본 DB 파일은 data/ledger.mv.db입니다. 재시작 후에도 거래·대화 본문·월 예측 결과가 유지됩니다.

## 최초 DB 이전

Flyway V5가 기존 8개 구조를 [4개 테이블](DATABASE.md)로 정리합니다. 기존 V1~V4 마이그레이션 파일은 변경하지 않습니다.

먼저 서버를 종료하고 기존 H2 파일을 백업하세요. V5 자체도 8개 테이블 전체를 data/migration-backups/before-v5-*.json에 보관한 후 테이블을 정리합니다. 백업 디렉터리는 LEDGER_MIGRATION_BACKUP_DIR로 변경할 수 있습니다. 백업에 실패하면 테이블 제거 전 중단합니다.

유지되는 데이터: 카테고리, 거래, 대화 본문, 월별 마지막 성공 예측.
백업으로만 남는 데이터: 정기 설정, 결제수단, 고정/변동 분류, 상세 예측 이력, 대화 구조화 결과/요청 ID/오류 상태.
Flyway 관리용 flyway_schema_history는 서비스 4개와 별개인 기술 테이블입니다.

## AI

Python 서버와 TimesFM 설치는 [TIMESFM_SETUP.md](TIMESFM_SETUP.md)의 설치 절차를 참고합니다. 로컬 Java에 TIMESFM_URL을 설정하고, 대화에는 OPENAI_API_KEY도 설정합니다. CRUD에는 AI가 필요하지 않습니다.

기록 확인은 /api/settings/history에 저장하면 현재 실행 중에만 유지됩니다. 재시작 후에도 같은 설정으로 시작하려면:

```powershell
$env:LEDGER_HISTORY_START='2026-01-01'
$env:LEDGER_CONFIRMED_THROUGH='2026-11-02'
```

실제 누락이 없다고 확인한 날짜만 지정하세요. 월 예측은 직전 월 말일까지 확인되어 있으면 계산할 수 있으며, 월이 바뀌면 새 전월 말일까지 확인해야 합니다. 실제 소비 내역 상담과 30일 잔액 상담은 어제까지 확인해야 합니다.
예측 worker는 3초마다 변경을 확인하고 전월 말일까지의 데이터로 이번 달 전체만 계산합니다. 다음 달 예측은 이번 달 마감 후 다음 달 1일부터 계산합니다. 실패 시 기존 결과를 보존하며 변경/refresh/재시작/날짜 변경 시 다시 시도합니다. 상태는 메모리에 있고 결과만 forecast_result에 저장됩니다.

## 합성 데이터

```powershell
python scripts/generate_synthetic_data.py
.\gradlew.bat bootRun --args="--spring.profiles.active=synthetic --spring.datasource.url=jdbc:h2:file:./data/synthetic-four-demo"
```

새 날짜 자료를 생성했다면 새로운 시연 DB 경로를 사용하세요. synthetic 프로필은 transactions.json을 읽으며 구형 JSON의 고정/변동 필드는 무시하고 실제 거래 모두를 저장합니다. metadata.json에 명시된 완전한 기록 구간을 런타임 설정에 반영합니다. 같은 자료를 재실행해도 description 기준으로 중복 삽입하지 않습니다.
새 모델 평가 CSV는 expense-daily.csv이며 전체 지출을 포함합니다. 기존 variable-daily.csv와 예전 백테스트는 변동지출 기준이므로 새 방식의 정확도 근거로 사용할 수 없습니다.

## 검증

```powershell
.\gradlew.bat test bootJar
python scripts/verify_h2.py
Push-Location forecast-server
.\.venv\Scripts\python.exe -m pytest -q
Pop-Location
```

자동 테스트는 메모리 DB, verify_h2.py는 data/verification 아래 별도 파일 DB와 가짜 모델 HTTP 서버를 사용합니다. 원본 사용자 DB와 유료 AI는 사용하지 않습니다. OpenAPI를 docs/openapi.json으로 내보냅니다.

기존 MySQL 설정/의존성은 선택적 호환 코드로 남아 있으나 이번 변경은 H2에서 검증합니다. 프론트는 DB가 아닌 백엔드 API 주소에 연결합니다. 단일 사용자·단일 서버 기준이며, 원격 연결 주소와 네트워크 설정은 별도입니다.
