"""Run the production pairing code against disposable Home Assistant Core and Chromium."""
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
import time
from urllib.request import urlopen, Request
from urllib.error import URLError

ROOT = Path(__file__).resolve().parents[1]
BASE = "http://127.0.0.1:18124"


def main():
    hass = Path(os.environ["SMARTTV_QA_HASS"]).resolve()
    # Never bootstrap an existing service, even if one is already listening locally.
    import socket
    with socket.socket() as guard:
        guard.bind(("127.0.0.1", 18124))
    with tempfile.TemporaryDirectory(prefix="smarttv-core-") as tmp:
        config = Path(tmp)
        storage = config / ".storage"
        storage.mkdir(mode=0o700)
        # Skip suggested external integrations and analytics during synthetic onboarding.
        (storage / "onboarding").write_text(json.dumps({"version":4,"minor_version":1,
            "key":"onboarding","data":{"done":["core_config","integration","analytics"]}}))
        (config/"configuration.yaml").write_text("""homeassistant:
  name: QA Fixture
  latitude: 0
  longitude: 0
  elevation: 0
  unit_system: metric
  time_zone: UTC
http:
  server_host: 127.0.0.1
  server_port: 18124
frontend:
api:
websocket_api:
lovelace:
  dashboards:
    dashboard-qa:
      mode: yaml
      title: QA dashboard
      show_in_sidebar: true
      filename: fixture.yaml
logger:
  default: warning
""")
        (config/"fixture.yaml").write_text("views:\n  - title: Local QA\n    path: qa\n    cards: []\n")
        password = secrets.token_urlsafe(30)
        with (config/"hass.log").open("w") as log:
            server = subprocess.Popen([str(hass),"-c",tmp,"--skip-pip"],stdout=log,stderr=log)
            try:
                for _ in range(120):
                    if server.poll() is not None:
                        raise RuntimeError("Disposable HA exited")
                    try:
                        with urlopen(BASE+"/.well-known/oauth-authorization-server",timeout=2) as r:
                            if "S256" in json.load(r)["code_challenge_methods_supported"]:
                                break
                    except URLError:
                        time.sleep(.5)
                else:
                    raise RuntimeError("Disposable HA did not become ready")
                data = json.dumps({"client_id":"http://127.0.0.1:38745/","language":"en","name":"QA Viewer",
                                   "username":"qa-viewer","password":password}).encode()
                with urlopen(Request(BASE+"/api/onboarding/users",data,{"Content-Type":"application/json"}),timeout=30) as r:
                    assert r.status == 200
                env = {**os.environ,"SMARTTV_CORE_QA":"1","SMARTTV_CORE_QA_PASSWORD":password}
                subprocess.run([str(ROOT/"gradlew"),"--no-daemon",":app:testDebugUnitTest","--tests",
                    "community.smarthometv.DisposableCoreTest"],cwd=ROOT,env=env,check=True)
            finally:
                server.terminate()
                try: server.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    server.kill()
                    server.wait()


if __name__ == "__main__":
    main()
