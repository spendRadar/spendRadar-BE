# DB 구조 — 서비스 테이블 4개

2026-11-03. 프론트에서 제시한 카테고리 / 가계부 / Foundation Model 예측 / LLM 결과 구조를 적용했습니다. 기본 DB는 파일 H2입니다.

## 1. category (카테고리)

| 컬럼 | 형식 | 설명 |
|---|---|---|
| id | VARCHAR(24), PK | FOOD 등 카테고리 코드 |
| name | VARCHAR(40) | 한글 이름 |
| created_at | TIMESTAMP | 생성 시각 |

## 2. ledger (가계부)

| 컬럼 | 형식 | 설명 |
|---|---|---|
| id | BIGINT, PK, 자동 증가 | 거래 ID |
| name | VARCHAR(100), 필수 | 거래명 |
| date | DATE, 필수 | 거래일 |
| amount | BIGINT, 필수 | 원 단위 양수 |
| category_id | VARCHAR(24), FK | category.id 참조 |
| type | VARCHAR(16), 필수 | DB: INCOME / EXPENSE, API: income / expense |
| description | VARCHAR(200), 선택 | 메모 |
| payment_method | VARCHAR(100), 선택 | 결제수단 |

전체 지출을 집계·예측합니다. V7에서 프론트 거래 폼의 결제수단을 저장하는 payment_method를 추가합니다.

## 3. forecast_result (Foundation Model 예측)

| 컬럼 | 형식 | 설명 |
|---|---|---|
| id | BIGINT, PK, 자동 증가 | 결과 ID |
| month | VARCHAR(7), 필수 | 대상 월 YYYY-MM |
| category_id | VARCHAR(24), FK | category.id 참조 |
| amount | BIGINT, 필수 | 카테고리 월 예상 지출 |
| lower_bound | BIGINT, 선택 | 하한, 현재 null |
| upper_bound | BIGINT, 선택 | 상한, 현재 null |
| interval_level | DOUBLE, 선택 | 구간 수준, 현재 null |
| generated_at | TIMESTAMP, 필수 | 생성 시각 |

(month, category_id)는 유일합니다. 거래 추가/수정/삭제 시 전월 말일까지의 기록으로 이번 달 전체 예측을 다시 계산하고, 월 단위 트랜잭션으로 해당 월 결과를 교체합니다. 이번 달 실적은 모델 입력이나 예상 합계에 포함하지 않습니다. 다음 달은 이번 달 마감 후 다음 달 1일부터 계산하며, 미래 월의 기존 저장값은 조회에 노출하지 않습니다. 예측 실패 시 기존 성공값은 유지합니다.

## 4. chat_message (LLM 결과)

| 컬럼 | 형식 | 설명 |
|---|---|---|
| id | BIGINT, PK, 자동 증가 | 메시지 ID |
| role | VARCHAR(16), 필수 | user / assistant |
| content | LONGTEXT, 필수 | 질문 또는 답변 본문 |
| created_at | TIMESTAMP, 필수 | 생성 시각 |

질문과 답변을 각각 한 행으로 저장합니다. 기본 설정에서는 서버를 시작할 때 chat_message만 삭제하여 대화 문맥을 초기화합니다. 같은 실행 중에는 새로고침해도 기록을 유지합니다. request_id, reply_to, status, result_json, error_code 컬럼은 없습니다. 계산 근거는 새 질문의 응답에만 제공하고 메시지 DB에는 저장하지 않습니다.

## 관계와 표기

- category 1 : N ledger
- category 1 : N forecast_result
- chat_message는 독립 테이블
- 사진의 intervalLevel / createdAt은 DB에서 interval_level / created_at, JSON에서 intervalLevel / createdAt으로 표기합니다.
- month는 H2 예약어이므로 직접 SQL에서는 백틱으로 감싸야 합니다.
- 별도의 정기수입·고정지출·예측 작업·기록 설정 테이블은 없습니다.
- Flyway의 `flyway_schema_history`는 스키마 버전 관리용 기술 테이블입니다. 서비스 테이블은 위 4개이며, DB 도구에서는 기술 테이블까지 총 5개가 보입니다.

## 기존 데이터 이전

V1~V4 이력을 유지하고 V5에서 4개 구조로 이전합니다. 기존 거래·카테고리·대화 본문은 유지하고, 예측은 월별 마지막 성공 결과를 옮깁니다.

V6는 프론트의 6개 선택 항목에 맞춰 이름을 갱신하고, 기존 `HEALTH`를 의료로 표시합니다. `SALARY`를 참조하는 거래와 저장된 예측은 `INCOME`으로 이전합니다. `OTHER`는 기존 거래와 예측에 남기고 신규 선택 목록에서는 제외합니다.

이전 전에 기존 8개 테이블 전체 내용을 `data/migration-backups/before-v5-*.json`에 백업합니다. 백업에 실패하면 테이블 제거를 시작하지 않습니다. 제거된 정기 설정, 결제수단, 고정/변동 구분, 과거 예측 이력, 대화 상세 JSON은 백업 파일에서 확인할 수 있습니다. 파일은 Git에서 제외됩니다.

별도 기록 확인과 예측 처리 상태는 메모리에만 있습니다. 서버 재시작 후 기록 확인을 다시 하거나 LEDGER_HISTORY_START / LEDGER_CONFIRMED_THROUGH 환경변수를 지정해야 합니다. 저장된 거래·월 예측은 재시작 후에도 유지됩니다. 대화는 기본적으로 재시작 때 초기화하며 CHAT_CLEAR_ON_STARTUP=false일 때만 보존합니다.
