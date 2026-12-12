"""Four-table H2 integration check using fake model HTTP servers.

Creates a separate H2 database under data/verification/.
No H2, external AI calls or user database changes.
"""
import json
import os
from pathlib import Path
import subprocess
import threading
import time
from datetime import datetime, timedelta, timezone, date
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.request import Request, urlopen
from urllib.error import HTTPError, URLError
import uuid

ROOT = Path(__file__).resolve().parents[1]
TODAY = datetime.now(timezone(timedelta(hours=9))).date()
MONTH = TODAY.strftime("%Y-%m")
BASE = "http://127.0.0.1:18080"


class FakeModel(BaseHTTPRequestHandler):
    calls = 0

    def log_message(self, *args):
        pass

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.path == "/forecast":
            start = date.fromisoformat(body["start"])
            assert start == TODAY.replace(day=1), "Monthly forecast must start on the first day"
            for series in body["series"]:
                assert date.fromisoformat(series["history"][-1]["date"]) == start - timedelta(days=1)
                assert all(date.fromisoformat(row["date"]) < start for row in series["history"])
            result = {"modelId": "verification-fake-model", "predictions": [
                {"id": series["id"], "date": (start + timedelta(days=i)).isoformat(), "amount": 100}
                for series in body["series"] for i in range(body["days"])]}
        elif self.path == "/responses":
            type(self).calls += 1
            if body["text"]["format"]["name"] == "expense_question":
                result = {"intent": "BUDGET_CHECK", "month": MONTH, "categories": ["FOOD"],
                          "budget": 100000, "purchasePrice": None, "availableBalance": None,
                          "clarificationQuestion": None}
            else:
                result = {"answer": "검증용 가짜 모델 설명입니다."}
            result = {"status": "completed", "output": [{"type": "message", "content": [
                {"type": "output_text", "text": json.dumps(result, ensure_ascii=False)}]}]}
        else:
            self.send_error(404)
            return
        raw = json.dumps(result, ensure_ascii=False).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)


def api(method, path, body=None, status=200):
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode()
    req = Request(BASE + path, data=data, method=method, headers={"Content-Type": "application/json"})
    try:
        response = urlopen(req, timeout=30)
    except HTTPError as error:
        response = error
    with response:
        raw = response.read().decode()
        assert response.status == status, (path, response.status, raw[:1000])
        return json.loads(raw) if raw else None


def wait_for(fn, seconds=60):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        try:
            result = fn()
            if result:
                return result
        except (URLError, TimeoutError, ConnectionError):
            pass
        time.sleep(0.5)
    raise AssertionError("Timed out waiting for the backend; see data/h2-four-table-verification-app.log")


def main():
    env = os.environ.copy()
    folder = ROOT / "data/verification"
    folder.mkdir(parents=True, exist_ok=True)
    database = (folder / ("four-tables-" + uuid.uuid4().hex)).as_posix()
    server = ThreadingHTTPServer(("127.0.0.1", 18082), FakeModel)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    command = ["java", "-jar", str(ROOT / "build/libs/ai-ledger-0.0.1-SNAPSHOT.jar"),
               "--spring.profiles.active=demo", "--spring.datasource.url=jdbc:h2:file:" + database, "--spring.config.import=", "--server.port=18080",
               "--app.ai.openai-key=verification-not-a-real-key", "--app.ai.openai-base-url=http://127.0.0.1:18082",
               "--app.ai.timesfm-url=http://127.0.0.1:18082", "--app.forecast.poll-ms=500"]
    log = (ROOT / "data/h2-four-table-verification-app.log").open("w", encoding="utf-8")
    process = None
    try:
        process = subprocess.Popen(command, cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT)
        wait_for(lambda: api("GET", "/api/categories"))
        print("H2 migration and backend startup OK", flush=True)
        request = {"name": "[VERIFICATION] 식비", "date": (TODAY-timedelta(days=1)).isoformat(),
                   "amount": 12000, "categoryId": "FOOD", "type": "expense"}
        transaction = api("POST", "/api/transactions", request, 201)
        ident = transaction["id"]
        assert transaction["amount"] == -12000
        updated = api("PATCH", f"/api/transactions/{ident}", {"amount": 15000})
        assert updated["amount"] == -15000
        # Only closed-month expenses may be used by monthly forecasts.
        history_end = TODAY.replace(day=1) - timedelta(days=1)
        historical = api("POST", "/api/transactions", dict(request, date=history_end.isoformat()), 201)
        api("PUT", "/api/settings/history", {"historyStart": (TODAY-timedelta(days=200)).isoformat(),
            "historyComplete": True, "confirmedThrough": history_end.isoformat()})
        def ready():
            result = api("GET", "/api/forecasts")["forecasts"]
            return result if all(row["status"] == "READY" and not row["stale"] for row in result) else None
        predictions = wait_for(ready)
        assert len(predictions) == 1 and predictions[0]["month"] == MONTH
        month_start = TODAY.replace(day=1)
        next_month = (month_start + timedelta(days=32)).replace(day=1)
        assert predictions[0]["estimatedTotal"] == (next_month - month_start).days * 100
        future = api("GET", "/api/forecasts?fromMonth=" + next_month.strftime("%Y-%m"))["forecasts"][0]
        assert future["status"] == "NOT_AVAILABLE" and future["estimatedTotal"] is None
        direct_request = {"month": MONTH, "historyStart": (TODAY-timedelta(days=200)).isoformat(),
                          "historyComplete": True, "categories": ["FOOD"]}
        direct = api("POST", "/api/forecasts/monthly", direct_request)
        assert direct["actualThrough"] == history_end.isoformat()
        assert direct["categories"][0]["actualExpense"] == 0
        assert direct["categories"][0]["dailyForecast"][0]["date"] == month_start.isoformat()
        api("POST", "/api/forecasts/monthly", dict(direct_request, month=next_month.strftime("%Y-%m")), 400)
        dashboard = api("GET", "/api/dashboard?month=" + MONTH)
        assert dashboard["predictedMonthEndExpense"] is not None
        print("H2 CRUD, background inference, stored forecasts, dashboard OK", flush=True)
        message = {"content": "이번 달 식비 예산 10만원"}
        conversation = api("POST", "/api/chat/messages", message, 201)
        assert conversation["status"] == "COMPLETED"
        assistant_id = conversation["assistantMessage"]["id"]
        saved_prediction = predictions[0]["categories"]
        print("H2 chat persistence OK", flush=True)
        process.terminate()
        process.wait(timeout=30)
        # Disable inference for the second process to prove the results come from the DB.
        process = subprocess.Popen(command + ["--app.forecast.worker-enabled=false"], cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT)
        wait_for(lambda: api("GET", "/api/categories"))
        assert api("GET", f"/api/transactions/{ident}")["amount"] == -15000
        assert api("GET", "/api/forecasts")["forecasts"][0]["categories"] == saved_prediction
        messages = api("GET", "/api/chat/messages")["messages"]
        assert messages == [], "Chat must reset on backend restart"
        spec = api("GET", "/v3/api-docs")
        spec["servers"] = [{"url": "http://localhost:8080", "description": "Replace with your backend address"}]
        (ROOT / "docs/openapi.json").write_text(json.dumps(spec, ensure_ascii=False, indent=2), encoding="utf-8")
        api("DELETE", f"/api/transactions/{ident}", status=204)
        api("DELETE", f"/api/transactions/{historical['id']}", status=204)
        api("GET", f"/api/transactions/{ident}", status=404)
        report = {"database": "H2 four-table schema", "checkedAt": datetime.now(timezone.utc).isoformat(),
                  "checks": ["migrations", "CRUD", "dashboard", "background forecasts", "chat within run", "chat reset on restart", "ledger restart persistence", "OpenAPI export"],
                  "models": "fake HTTP servers; no paid or real model inference"}
        (ROOT / "data/h2-four-table-verification-report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
        print("Restart persistence and OpenAPI export OK; all H2 checks passed", flush=True)
    finally:
        if process is not None and process.poll() is None:
            process.terminate()
            process.wait(timeout=30)
        log.close()
        server.shutdown()
        server.server_close()


if __name__ == "__main__":
    main()
