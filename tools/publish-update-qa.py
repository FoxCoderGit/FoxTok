"""Publish signed test releases to the isolated loopback service, never production."""
import argparse
import http.cookiejar
import json
from pathlib import Path
import ssl
import urllib.request

ROOT = Path(__file__).resolve().parent.parent
QA = ROOT / ".local/update-qa"
BASE = "https://127.0.0.1:18789"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("envelope", type=Path)
    parser.add_argument("artifact", type=Path)
    args = parser.parse_args()
    config = json.loads((QA / "server.json").read_text(encoding="utf-8"))
    assert config["origin"] == "https://10.0.2.2:18789"
    assert Path(config["dataDir"]).resolve() == (QA / "state").resolve()
    opener = urllib.request.build_opener(
        urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()),
        urllib.request.HTTPSHandler(context=ssl.create_default_context(cafile=str(QA / "cert.pem"))),
    )
    csrf = ""

    def request(path, value, method="POST", mime="application/json"):
        data = value if isinstance(value, bytes) else json.dumps(value).encode()
        req = urllib.request.Request(BASE + path, data, {
            "Origin": config["origin"], "Content-Type": mime, "X-CSRF-Token": csrf,
        }, method=method)
        with opener.open(req, timeout=45) as response:
            return json.load(response)

    csrf = request("/api/login", {"password": config["adminPassword"]})["csrf"]
    manifest = request("/api/admin/releases", json.loads(args.envelope.read_text(encoding="utf-8")))
    prefix = "/api/admin/releases/" + manifest["id"]
    request(prefix + "/artifact", args.artifact.read_bytes(), "PUT", "application/vnd.android.package-archive")
    request(prefix + "/publish", {"rollout": 100})
    print("QA release published:", manifest["id"], "engine", manifest["engineVersion"])


if __name__ == "__main__":
    main()
