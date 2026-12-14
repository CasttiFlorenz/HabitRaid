"""#156: expired access, refresh/revocation and independent device sessions in disposable PostgreSQL.

Run: python scripts/test-signout-safety.py [--api-image candidate-image]
No email is sent. Token helper only mounts keys of this run's disposable API.
"""
import argparse
import importlib.util
import json
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts/signout-safety"
spec = importlib.util.spec_from_file_location("signout_database", ROOT / "scripts/test-data-model.py")
db = importlib.util.module_from_spec(spec)
spec.loader.exec_module(db)
db.PROJECT = "habitraid-signout-" + uuid4().hex[:8]


def run(*args, **kwargs):
    return subprocess.run(args, cwd=ROOT, text=True, capture_output=True, check=True, **kwargs)


def check(value, description):
    if not value:
        raise AssertionError(description)


def snapshot():
    # No token hashes, credentials or emails in the evidence.
    return json.loads(db.sql('''SELECT json_agg(t) FROM
        (SELECT "Id", "AccountId", "EndedAtUtc" IS NOT NULL AS ended
         FROM "LoginSessions" ORDER BY "Id") t'''))


def main():
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--api-image")
    args = args.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    report = dict(issues=[156,157], baseSha=run("git", "rev-parse", "HEAD").stdout.strip(),
                  status="failed", evidence=[], project=db.PROJECT,
                  startedAtUtc=datetime.now(timezone.utc).isoformat())
    if args.api_image:
        override = OUT / "image.json"
        override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}))
        def compose(*items, check=True, input_text=None):
            items = [x for x in items if x != "--build"]
            if items and items[0] == "up": items.insert(1, "--no-build")
            return subprocess.run(["docker", "compose", "--project-name", db.PROJECT,
                "-f", "compose.yaml", "-f", "compose.data-model-test.yaml", "-f", str(override), *items],
                cwd=ROOT, env=db.ENV, text=True, capture_output=True, check=check, input=input_text)
        db.compose = compose
    try:
        db.start_api("--build")
        db.wait_for_api()
        helper = OUT / "token-helper"
        run("docker", "run", "--rm", "-v", f"{ROOT}:/src", "-w", "/src/scripts/test-fixtures/ExpiredAccessToken",
            "mcr.microsoft.com/dotnet/sdk:10.0", "dotnet", "publish", "-c", "Release", "-o", "/src/artifacts/signout-safety/token-helper")
        container = db.compose("ps", "-q", "api").stdout.strip()
        api_image = run("docker", "inspect", "--format", "{{.Config.Image}}", container).stdout.strip()
        report["apiImageId"] = run("docker", "inspect", "--format", "{{.Image}}", container).stdout.strip()
        account = dict(email=f"signout-{uuid4().hex}@example.test", password="SignoutPassword123", code="042731")
        db.seed_code(account["email"], account["code"], write_sql=db.sql, key=db.ENV["RESEND_API_KEY"])
        db.api("register", 201, account)
        a = db.api("login", 200, account)
        b = db.api("login", 200, account)
        before = snapshot()
        expired = run("docker", "run", "--rm", "-i", "--network", "none", "--volumes-from", container + ":ro",
            "-v", f"{helper}:/helper:ro", "--entrypoint", "dotnet", api_image,
            "/helper/ExpiredAccessToken.dll", input=a["accessToken"] + "\n").stdout.strip()
        db.api("logout", 401, payload={}, token=expired)
        check(snapshot() == before, "Expired access must not revoke a refresh session")
        rid = str(uuid4())
        rotation = dict(refreshToken=a["refreshToken"], requestId=rid)
        rotated = db.api("refresh", 200, rotation)
        db.api("logout", 204, payload={}, token=rotated["accessToken"])
        after = snapshot()
        check(sum(row["ended"] for row in after) == 1, "Only current device may end")
        db.api("refresh", 401, rotation)
        db.api("refresh", 401, dict(refreshToken=rotated["refreshToken"], requestId=str(uuid4())))
        db.api("me", 401, token=a["accessToken"])
        db.api("me", 200, token=b["accessToken"])
        db.api("refresh", 200, dict(refreshToken=b["refreshToken"], requestId=str(uuid4())))
        report["evidence"].append(dict(case="expired-access-refresh-and-device-only-revocation", before=before, after=after,
            expiredLogout=401, refresh=200, logout=204, sameRequestReplayAfterLogout=401,
            rotatedRefreshAfterLogout=401, deviceBRead=200, deviceBRefresh=200))
        report["status"] = "passed"
        print("PASS expired access -> refresh -> logout; old/rotated refresh rejected; other device unaffected")
    finally:
        report["cleanupExitCode"] = db.compose("down", "-v", "--remove-orphans", check=False).returncode
        if report["cleanupExitCode"]: report["status"] = "failed"
        report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
        (OUT / "results.json").write_text(json.dumps(report, indent=2) + "\n")
        check(report["cleanupExitCode"] == 0, "Disposable resource cleanup failed")


if __name__ == "__main__": main()
