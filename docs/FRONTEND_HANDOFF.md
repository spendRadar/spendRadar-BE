# 프론트 연결 명세 — 4개 테이블 버전

기준: 2026-11-03. 이전 8개 테이블 버전의 명세를 대체합니다. 기본 H2, 프론트 화면 없음.

## 연결과 API

기본 주소 `http://localhost:8080/api`, Swagger `/swagger-ui/index.html`, OpenAPI `/v3/api-docs`.
허용 Origin은 기본 localhost:5173, localhost:3000입니다. 공유 서버 주소는 배포 후 별도로 전달해야 합니다.

| 메서드 | 경로 | 역할 |
|---|---|---|
| GET | /categories | 선택 가능한 코드·한글 이름 7개 |
| GET | /transactions?month=2026-11 | 월/날짜별 목록과 일 합계 |
| GET | /transactions | 모든 거래 |
| GET | /transactions/{id} | 한 건 |
| POST | /transactions | 등록, 201 |
| PATCH | /transactions/{id} | 부분 수정, 200 |
| DELETE | /transactions/{id} | 삭제, 204 |
| GET | /dashboard?month=2026-11 | 총수입·총지출·차액·월말 예상 지출 |
| GET | /forecasts | 저장된 이번 달/다음 달 예측 |
| GET | /forecasts?fromMonth=2026-11&toMonth=2026-12 | 최대 120개월의 저장 결과 |
| POST | /forecasts/refresh | 재계산 요청, 202 |
| GET | /chat/messages | 대화 본문 전체 조회 |
| GET | /chat/messages?afterId=10 | ID 10 이후 메시지 |
| POST | /chat/messages | 질문·답변 저장 및 현재 계산 결과 반환 |
| GET / PUT | /settings/history | 실행 중 기록 확인 설정 (DB 저장 없음) |

정기수입 / 고정지출 API는 제거됐습니다. 기존 /ledgers, /forecasts/monthly, /chat, /purchase-advice는 단순화된 전체 지출 기준으로 동작합니다. 새 프론트는 위 경로를 사용하세요.

## 거래

POST 예시:

```json
{"name":"점심","date":"2026-11-03","amount":12000,"categoryId":"FOOD","type":"expense","description":"학교 앞 식당"}
```

- 필수: name, date, amount, categoryId, type. description은 선택.
- name 최대 100자, description 최대 200자.
- 입력 amount는 1~1조 원의 양수 정수, type은 income / expense.
- 선택 가능한 categoryId는 FOOD(식비 / 카페), HOUSING(주거 / 통신), SHOPPING(쇼핑 / 패션), TRANSPORT(교통 / 차량), LEISURE(문화 / 여가), INCOME(급여 / 부수입), HEALTH(의료)입니다.
- 거래 요청에는 `food`, `income` 등 소문자 코드도 사용할 수 있습니다. 응답은 대문자입니다. 기존 `SALARY` 요청은 `INCOME`으로 처리합니다. 기존 `OTHER` 거래는 거래·예측 응답에 남습니다.
- paymentMethod는 선택 항목이며 결제수단 문자열을 최대 100자까지 저장합니다. PATCH에서 생략하면 기존 값을 유지하고 null이면 비웁니다.
- expenseKind / account 필드는 지원하지 않습니다. 보내면 400입니다.
- 거래 응답에서 지출 amount는 음수입니다. 수정 요청에는 절댓값을 보내세요. 합계와 예측 지출은 양수입니다.
- PATCH는 생략한 필드를 유지합니다. description:null은 메모를 비웁니다. 빈 PATCH·알 수 없는 필드는 400입니다.

단건 응답:

```json
{"id":1,"name":"점심","date":"2026-11-03","categoryId":"FOOD","category":"식비 / 카페","amount":-12000,"type":"expense","description":"학교 앞 식당"}
```

월 조회 응답:

```json
[{"year":2026,"month":11,"days":[{"date":"2026-11-03","summary":{"expense":12000,"income":0},"transactions":[{"id":1,"name":"점심","date":"2026-11-03","categoryId":"FOOD","category":"식비 / 카페","amount":-12000,"type":"expense","description":"학교 앞 식당"}]}]}]
```

기록이 없으면 []입니다. 월/날짜/ID 최신순입니다. 거래 없는 날은 목록에 포함하지 않습니다.

## 대시보드와 예측

대시보드는 month, totalIncome, totalExpense, balance, balanceDefinition, predictedMonthEndExpense, forecast를 반환합니다.
balance는 해당 월 수입−지출이며 실제 계좌 잔액/이월금이 아닙니다.

예측 응답 예시(숫자는 설명용):

```json
{"forecasts":[{"month":"2026-12","status":"READY","stale":false,"errorCode":null,"generatedAt":"2026-11-03T14:00:00+09:00","estimatedTotal":350000,"categories":[{"categoryId":"FOOD","categoryName":"식비 / 카페","predictedAmount":350000,"lowerBound":null,"upperBound":null}],"intervalLevel":null}]}
```

- 이번 달 = 어제까지 실제 전체 지출 + 오늘부터 월말까지 예상 전체 지출.
- 다음 달 = 해당 월 전체 예상 지출. 별도 고정지출 설정을 더하지 않습니다.
- 거래 변경 시 자동 갱신합니다. DB 트리거 안에서 외부 모델을 호출하지 않고 커밋 후 백엔드 작업으로 실행합니다.
- PENDING은 계산 중, READY는 성공, INSUFFICIENT_HISTORY는 기록 부족/확인 필요, FAILED는 실패, NOT_AVAILABLE은 저장 결과 없음입니다.
- 기존 성공 결과가 남아 있으면 stale 여부와 생성 시각을 함께 표시하세요. 재시작 직후에는 최신 여부를 재검증하기 전까지 stale일 수 있습니다.
- 화면에서 3~5초 간격으로 조회하고 PENDING이 끝나거나 화면을 벗어나면 폴링을 중단합니다.
- 실패 후 자동 무한 재시도하지 않습니다. /forecasts/refresh로 재요청합니다.
- 월별 카테고리 결과는 최신 성공값으로 교체합니다. 실행 이력이나 runId/dataVersion은 DB/API에 제공하지 않습니다.
- lowerBound / upperBound / intervalLevel은 현재 null입니다. null은 0이 아닙니다.

## 대화

POST /chat/messages:

```json
{"content":"이번 달 식비 예산 50만원이면 충분할까?"}
```

content는 최대 2,000자입니다. requestId는 사용하지 않습니다. 서버가 최근 10개 메시지를 읽어 후속 질문에 사용합니다. 전송 중 버튼을 비활성화하세요. 중복 요청의 영구 방지 기능은 없으므로 자동 재전송 전에 GET으로 기록을 확인하세요.

POST 응답은 status, userMessage, assistantMessage, result입니다. result에 현재 상담의 forecast / budget / purchase와 explanationSource 등이 들어 있습니다. NEEDS_CLARIFICATION이면 답변을 추가 질문으로 표시하세요. TEMPLATE이면 설명 생성 실패 후 계산 결과에 기반한 대체 설명입니다.

GET 응답:

```json
{"messages":[{"id":1,"role":"user","content":"예산은 충분할까?","createdAt":"2026-11-03T14:00:00+09:00"},{"id":2,"role":"assistant","content":"예산 금액을 알려주세요.","createdAt":"2026-11-03T14:00:02+09:00"}]}
```

메시지 DB는 id/role/content/created_at만 저장합니다. 과거 메시지의 구조화된 숫자·차트 결과를 복원하지 않습니다. 현재 POST 응답의 result로 차트를 그릴 수 있습니다.
모델 실패 시 원래 오류 HTTP/code/message를 반환하고 사용자 질문만 남습니다. 가짜 답변은 저장하지 않습니다. 예를 들어 키가 없으면 503/LLM_NOT_CONFIGURED입니다.

## 기록 확인

PUT /settings/history:

```json
{"historyStart":"2026-01-01","historyComplete":true,"confirmedThrough":"2026-11-02"}
```

최소 90일(구매 상담 180일)의 누락 없는 기록이 필요합니다. confirmedThrough 생략 시 어제를 사용합니다. 누락을 자동으로 판단하지 않으므로 실제 확인한 날짜를 보내세요. 미래 날짜는 허용하지 않습니다.
이 설정은 DB 테이블 없이 메모리에 유지합니다. 서버 재시작 후 재전송하거나 서버의 LEDGER_HISTORY_START / LEDGER_CONFIRMED_THROUGH 환경변수를 지정해야 합니다. GET의 revision은 현재 프로세스 내 작업 조정값일 뿐 영구 DB 버전이 아닙니다.

## 제한 및 오류

400: 입력 오류, 404: 없는 거래, 422: 기록 부족/질문 해석 거부, 502: 모델 연결/응답 오류, 503: 모델/키 설정 없음.
저장 예측의 오류는 GET 200 응답 안의 status/errorCode로 표현합니다.

로그인, 사용자별 격리, 은행 연동, 예산 목표 CRUD, 정기 항목 설정, 결제수단 저장, 신뢰구간은 제공하지 않습니다. 구매 상담은 미래 수입 없이 전체 예상 지출을 차감하는 시나리오입니다.

### 카테고리별 추가 구매 상담

`interpretation.intent=CATEGORY_PURCHASE_CHECK`가 추가되었습니다. 예: “20만 원 운동화를 추가로 살까? 이번 달 쇼핑 전체 예산은 30만 원이야.” 가격·분류·예산이 부족하면 `NEEDS_CLARIFICATION` 응답을 반환합니다. 다음 요청의 history에 앞선 대화를 포함하세요.

이 의도에서는 `forecast`가 구매 전 카테고리 월 예상액이고 `budget.estimatedExpense`는 여기에 구매 가격을 더한 금액입니다. `budget.remaining`이 음수면 예상 예산 초과입니다. `purchase`는 null이며 기존 PURCHASE_CHECK의 잔액 예측 구조와 다릅니다. 예산은 요청 대화에서 받으며 영구 저장하지 않습니다. 구매는 다른 소비에 추가되는 가상 시나리오이고 거래를 자동 등록하지 않습니다.

답변 표시: LLM `answer`는 문장 사이에 빈 줄(`\n\n`)을 넣도록 요청합니다. 프론트는 줄바꿈이 보이도록 `white-space: pre-wrap` 또는 동등한 텍스트 렌더링을 적용하세요. HTML 문자열로 직접 삽입하지 말고 텍스트로 렌더링합니다.


### 2026-11-19 수입과 대화 정책

`POST /api/transactions` 수입 최소 요청: `{"name":"급여 출처 메모","amount":300000,"type":"income"}`. date 생략 시 서울 기준 오늘, categoryId는 INCOME으로 고정, paymentMethod는 null로 저장합니다. name에는 출처/메모를 넣습니다. 지출은 기존처럼 date와 지출 categoryId가 필수입니다. 지출→수입 수정 시 기존 지출 카테고리·결제수단을 제거하며 수입→지출 수정 시 지출 카테고리를 지정해야 합니다. 양수 금액만 입력하고 응답은 수입 +, 지출 - 부호를 유지합니다.

백엔드는 기본적으로 시작할 때 chat_message만 삭제합니다. 과거 대화가 다음 서버 실행의 LLM 문맥에도 포함되지 않습니다. 거래·예측·카테고리는 보존합니다. 같은 실행 중 대화 저장·조회는 계속 동작합니다. 보존이 필요하면 CHAT_CLEAR_ON_STARTUP=false로 실행합니다.

### 실시간 답변 스트리밍

프론트 채팅은 `POST /api/chat/messages/stream`을 사용합니다. 요청은 기존과 같은 `{"content":"질문"}`이며 응답은 `text/event-stream`입니다.

- `user`: 저장된 사용자 메시지
- `status`: `{"text":"소비 기록으로 예상 지출을 계산하고 있어요."}` 등 진행 안내
- `delta`: `{"text":"텍스트 조각"}`. 도착 순서대로 이어 붙입니다. 조각은 단어 경계가 아닐 수 있습니다.
- `done`: 기존 `Exchange` 구조. 임시 답변을 최종 `assistantMessage`로 교체합니다.
- `error`: `{"message":"안내 문구"}`. 중단된 부분 답변은 완료 메시지로 저장하지 않습니다. 이미 보낸 부분 답변 뒤에 대체 답변을 이어 붙이지 않습니다.

질문 해석은 구조화 JSON으로 완료 후 처리하며 TimesFM 예측 후 설명 생성 단계부터 OpenAI `response.output_text.delta`를 실시간 전달합니다. 불충분한 입력의 추가 질문은 `done`으로 한 번에 반환합니다. 기존 비스트리밍 POST와 조회 API는 유지됩니다.

프론트는 fetch/ReadableStream과 TextDecoder로 한국어와 줄바꿈을 보존하고, 중복 전송을 막으며 페이지 이탈 시 요청을 취소합니다. 실패한 요청은 자동 재전송하지 않습니다. 정상 완료한 답변만 저장합니다. 오류 시 사용자 질문은 기록에 남습니다.

테스트: `node tests/chat-stream.mjs` (프론트 폴더), `gradlew.bat test bootJar` (백엔드). 실제 스트리밍 확인 결과는 로컬 `data/streaming-verification/stream-report.json`을 참조합니다.
