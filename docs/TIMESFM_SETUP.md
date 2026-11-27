# TimesFM 2.5 실행

선택 모델은 `google/timesfm-2.5-200m-pytorch`, Python 패키지는 `timesfm[torch]==2.0.2`입니다. 패키지 버전과 모델 버전은 서로 다릅니다.

## 사용 조건

[공식 라이선스 안내](https://github.com/google-research/timesfm#license-notice-for-pretrained-weights)와 [2.5 모델 카드](https://huggingface.co/google/timesfm-2.5-200m-pytorch)를 확인했습니다(2026-11-11).
2.5 코드·가중치는 Apache-2.0으로 졸업작품 및 상용 서비스에 사용할 수 있습니다. 재배포 시 라이선스·저작권 고지와 해당하는 NOTICE를 보존하고 수정 사실을 표시해야 합니다.
3.0 공개 가중치는 비상업·비운영 용도 제한이 있으므로 자동으로 바꾸지 않습니다. 공식 Google Cloud 서비스 사용은 별도 서비스 약관을 따릅니다.
사용 허용과 예측 정확도는 별개입니다. 가계부 적용 성능은 따로 평가해야 합니다.

## 설치 및 실행 (프로젝트 루트, PowerShell)

```powershell
python -m venv forecast-server/.venv
.\forecast-server\.venv\Scripts\python.exe -m pip install -r forecast-server/requirements.txt
$env:HF_HOME = Join-Path (Get-Location) 'data/huggingface'
.\forecast-server\.venv\Scripts\python.exe forecast-server/warmup.py
.\forecast-server\.venv\Scripts\python.exe -m uvicorn app:app --app-dir forecast-server --host 127.0.0.1 --port 8001
```

첫 실행은 가중치를 내려받습니다. 이후 캐시를 재사용합니다. PyTorch가 사용 가능한 CUDA 장치를 자동 선택하고 없으면 CPU로 실행합니다. Windows 호환성을 위해 torch.compile은 끕니다. 이번 환경에서 CPU 실제 추론을 확인했습니다.
입력은 일별 90~1,830개 관측, 모델 context는 2,048, 최대 예측은 간격을 포함해 93일입니다. 원화 단위 정규화 후 일별 중앙값을 사용하고 음수는 0으로 보정합니다. 월별 신뢰구간은 제공하지 않습니다.

별도 터미널:

```powershell
$env:TIMESFM_URL='http://127.0.0.1:8001'
.\gradlew.bat bootRun
```

`application-local.properties`를 사용한다면 `app.ai.timesfm-url`, `app.ai.timesfm-token`을 설정하세요. 구 `app.ai.chronos-*` 및 `CHRONOS_*`는 더 이상 사용하지 않습니다. 토큰을 쓰면 Python의 `TIMESFM_API_TOKEN`과 동일하게 설정합니다. LLM은 기존 `OPENAI_API_KEY` 설정을 사용합니다.
API 경로와 요청·응답 구조는 유지하며 예측 source는 `TIMESFM`, modelId는 위 모델 ID가 됩니다. 기존 저장값은 보존되므로 새로운 모델 결과는 예측 새로고침으로 갱신하세요.

## 별도 시연 DB 실행

```powershell
python scripts/generate_synthetic_data.py --end 2026-11-11 --scenario clear --output data/timesfm-demo-20261111
.\gradlew.bat bootRun --args="--spring.profiles.active=synthetic --spring.datasource.url=jdbc:h2:file:./data/timesfm-demo-20261111/ledger --app.synthetic.directory=data/timesfm-demo-20261111 --server.port=18081"
```

개인 DB와 분리됩니다. 생성기·시연 스크립트에 고정된 날짜는 이번 재현 실험용입니다. 다른 날짜에 시연하려면 해당 날짜로 데이터를 생성하고 새 DB 경로를 사용하세요.

`python scripts/run_timesfm_demo.py`는 빌드된 JAR와 Python 서버를 18081/18083에 잠시 띄워 실제 월 예측 및 LLM 응답을 JSON으로 저장한 뒤 종료합니다. 로컬 LLM 키가 있으면 실제 API 호출이 발생합니다. 키가 없으면 오류를 기록합니다.

## 검증

```powershell
.\gradlew.bat test bootJar
python scripts/verify_h2.py
cd forecast-server
.\.venv\Scripts\python.exe -m pytest tests -q
.\.venv\Scripts\python.exe backtest.py ../data/timesfm-demo-20261111/expense-daily.csv --days 30 --output ../data/timesfm-demo-20261111/backtest-report.json
```
