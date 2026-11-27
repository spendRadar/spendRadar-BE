"""Launch the local frontend integration demo with a separate synthetic H2 database."""
import json
import os
import subprocess
import sys
import time
from pathlib import Path
from urllib.error import URLError
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1]
FRONTEND = ROOT / "build/frontend-integration"
WORK = ROOT / "data/frontend-demo"

def wait_ready(url, process, history=False):
    for _ in range(180):
        if process.poll() is not None:
            raise RuntimeError("A demo server exited. Check logs in " + str(WORK))
        try:
            with urlopen(url, timeout=2) as response:
                if response.status == 200:
                    if not history or json.load(response).get("confirmedThrough"):
                        return
        except (URLError, TimeoutError, ConnectionError):
            pass
        time.sleep(.5)
    raise RuntimeError("Server startup timed out. Check logs in " + str(WORK))

def main():
    if not (FRONTEND / "build/client/index.html").exists():
        raise RuntimeError("Build the integration frontend with npm run build in " + str(FRONTEND))
    for port in (8080, 18081):
        import socket
        with socket.socket() as probe:
            if probe.connect_ex(("127.0.0.1", port)) == 0:
                raise RuntimeError(f"Port {port} is already in use.")
    WORK.mkdir(parents=True, exist_ok=True)
    subprocess.run([sys.executable, str(ROOT / "scripts/generate_synthetic_data.py"),
                    "--output", str(WORK / "data/synthetic")],
                   stdout=subprocess.DEVNULL, check=True)
    env = {**os.environ, "HF_HOME": str(ROOT / "data/huggingface"),
           "HF_HUB_OFFLINE": "1", "PYTHONIOENCODING": "utf-8"}
    env.pop("TIMESFM_API_TOKEN", None)
    children = []

    def start(name, args, cwd):
        with (WORK / (name + ".log")).open("ab") as log:
            process = subprocess.Popen(args, cwd=cwd, env=env, stdin=subprocess.DEVNULL,
                                       stdout=log, stderr=subprocess.STDOUT,
                                       creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
        children.append((name, process))
        return process

    try:
        model = start("timesfm", [str(ROOT / "forecast-server/.venv/Scripts/python.exe"),
                      "-m", "uvicorn", "app:app", "--host", "127.0.0.1", "--port", "18081"],
                      ROOT / "forecast-server")
        wait_ready("http://127.0.0.1:18081/health", model)
        backend = start("backend", ["java", "-jar", str(ROOT / "build/libs/ai-ledger-0.0.1-SNAPSHOT.jar"),
                        "--spring.config.import=" + (ROOT / "application-local.properties").as_uri(),
                        "--spring.profiles.active=synthetic", "--server.port=8080",
                        "--app.frontend.enabled=true",
                        "--spring.web.resources.static-locations=" + (FRONTEND / "build/client").as_uri() + "/",
                        "--spring.datasource.url=jdbc:h2:file:" + (WORK / "ledger").as_posix(),
                        "--app.ai.timesfm-url=http://127.0.0.1:18081", "--app.ai.timesfm-token=",
                        "--app.ai.timeout-seconds=240", "--app.chat.clear-on-startup=true"], WORK)
        wait_ready("http://127.0.0.1:8080/api/settings/history", backend, history=True)
        wait_ready("http://127.0.0.1:8080/home", backend)
        (WORK / "processes.json").write_text(json.dumps(
            {name: process.pid for name, process in children}, indent=2), encoding="utf-8")
        print("Tomcat frontend and API ready http://localhost:8080/home", flush=True)
        print("Swagger ready http://localhost:8080/swagger-ui/index.html", flush=True)
        print("Synthetic demo database " + str(WORK / "ledger.mv.db"), flush=True)
        print("Process IDs " + str({name: process.pid for name, process in children}), flush=True)
        print("Keep this terminal open. Press Ctrl+C to stop backend and TimesFM.", flush=True)
        while True:
            for name, process in children:
                if process.poll() is not None:
                    raise RuntimeError(name + " exited; check logs in " + str(WORK))
            time.sleep(.5)
    except KeyboardInterrupt:
        print("Stopping demo servers...", flush=True)
    finally:
        for _, process in reversed(children):
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()
        print("Demo servers stopped.", flush=True)

if __name__ == "__main__":
    main()
