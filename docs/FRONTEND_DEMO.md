# 프론트 연동 데모

프론트 main의 e146045를 로컬 브랜치 codex/api-integration에서 수정해 실제 백엔드 API에 연결했습니다.

## 접속

- 가계부 http://localhost:8080/home
- AI 상담 http://localhost:8080/assets
- 실제 지출과 예측 http://localhost:8080/dashboard
- Swagger http://localhost:8080/swagger-ui/index.html

프론트 코드는 build/frontend-integration에 있습니다. 프론트의 npm run build 결과를 현재 백엔드의 내장 Tomcat이 정적 파일로 제공합니다. 브라우저의 /api 요청도 같은 Tomcat 8080으로 직접 전달됩니다. TimesFM은 18081에서 실행합니다.

Spring Boot 실행 옵션으로 app.frontend.enabled=true와 spring.web.resources.static-locations를 설정합니다. 프론트의 /home, /assets, /dashboard에 직접 접속하거나 새로고침하면 index.html을 제공해 React 화면이 열립니다.

## 데이터와 실제 AI

data/frontend-demo/ledger.mv.db는 이 데모 전용 H2 파일 DB입니다. 합성 거래를 사용하며 화면에서 추가한 거래와 질문 및 답변도 이 DB에 저장합니다. 질문 처리에는 application-local.properties의 실제 모델 설정을 사용합니다. 이 파일의 키를 프론트로 전달하지 않습니다.

## 재실행

서버가 모두 종료된 상태에서 프로젝트 루트에서 실행합니다.

```powershell
python scripts/start_frontend_demo.py
```

실행 JAR와 프론트 build/client가 준비된 현재 작업 환경을 기준으로 합니다. 실행 프로세스 ID는 data/frontend-demo/processes.json, 각 서버 로그는 같은 폴더에 기록합니다. 8080 또는 18081 포트를 다른 프로세스가 사용 중이면 시작을 중단합니다.

프론트를 수정했다면 build/frontend-integration에서 npm run build를 실행하고, 백엔드를 수정했다면 프로젝트 루트에서 gradlew.bat bootJar를 실행해 갱신합니다.

## 확인한 동작

- 브라우저에서 의료 거래 18000원 및 결제수단 저장
- 새로고침 후 거래 복원, 21000원으로 수정, 테스트 거래 삭제
- 식비 50만원 예산 질문과 실제 AI 답변 표시
- 식비 60만원 예산으로 변경한 후속 질문의 문맥 유지
- 새로고침 후 질문과 답변 4개 복원
- 월별 실제 지출 및 전월 마감 기준 이번 달 예측 표시, 의료 필터 적용

## 변경 전달

deliverables/frontend-api-integration.patch는 e146045 프론트 코드에 적용할 변경입니다. 프론트 저장소에서 git apply로 적용할 수 있습니다. 기존 디자인의 컴포넌트를 사용하고, API 호출 및 로딩과 오류 표시를 연결했습니다.

결제수단 저장을 위해 백엔드 V7 마이그레이션으로 ledger.payment_method를 추가했습니다. 선택 항목이며 생략한 기존 API 요청도 허용합니다.


## 2026-11-19 수입 화면 / 대화 초기화

서버 시작 시 대화 테이블만 비웁니다. 같은 서버 실행 중 새로고침하면 대화를 다시 볼 수 있으며, 서버를 재시작하면 빈 대화로 시작합니다. 거래와 월 예측은 유지합니다. 필요할 경우 `CHAT_CLEAR_ON_STARTUP=false`로 대화 보존을 선택할 수 있습니다.

수입 추가·수정 화면은 수입 금액과 수입 출처/메모만 입력합니다. 신규 수입은 서울 기준 오늘, 수정은 원래 날짜를 유지합니다. 입금일은 화면에 표시하지만 수입 폼에서 직접 수정하지 않습니다. 카테고리·결제수단은 숨기고 서버에서도 INCOME / null로 정규화합니다. 지출 입력 화면은 카테고리·결제수단·날짜를 유지합니다.

추가 변경 패치 `deliverables/frontend-income-ui.patch`는 기존 frontend-api-integration.patch가 반영된 소스에 적용합니다. `deliverables/frontend-income-ui.zip`에는 변경한 소스 파일도 포함했습니다. 실제 실행용 프론트 소스는 계속 build/frontend-integration에 있으므로 gradle clean 전에 패치나 ZIP을 보존하세요.

검증: 타입 검사·프론트 빌드, 브라우저 수입 등록(25만원)·수정(30만원)·재진입 날짜 확인, 백엔드 테스트 및 파일 H2 재시작 후 대화 삭제·거래/예측 보존 확인.

채팅은 실제 OpenAI 스트리밍을 사용합니다. 질문 확인·예측 계산 중에는 진행 안내를 표시하고, 설명 생성 시에는 도착하는 텍스트 조각부터 출력합니다. 기존처럼 문장별 줄바꿈을 유지합니다. 최종 답변이 완료되면 대화 기록에 저장하며 중단된 부분 답변은 저장하지 않습니다. 변경 후 백엔드 JAR와 프론트 build/client 모두 갱신해야 합니다.
