'''#165. Run on an isolated emulator, with host port 8080 free.'''
import argparse
import importlib.util
import json
import re
import subprocess
import sys
import time
from pathlib import Path
from tempfile import TemporaryDirectory
from uuid import uuid4
from xml.etree import ElementTree

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("inv", Path(__file__).with_name("test-squad-invitations.py"))
inv = importlib.util.module_from_spec(spec)
spec.loader.exec_module(inv)
db, check = inv.db, inv.check
db.PROJECT = "habitraid-growth-" + uuid4().hex[:10]
OUT = db.ROOT / "artifacts/issue165"
APP = "com.habitraid.acceptance165"
TESTS = "server/HabitRaid.Raids.Tests"


def exercise(adb, serial):
    def device(*args):
        return subprocess.check_output([adb, "-s", serial, *args], timeout=35)

    def find(*labels):
        for _ in range(5):
            xml = device("exec-out", "uiautomator", "dump", "/dev/tty")
            if b"</hierarchy>" not in xml:
                time.sleep(1)
                continue
            tree = ElementTree.fromstring(xml[:xml.index(b"</hierarchy>") + len(b"</hierarchy>")])
            texts = {n.get("text"): n.get("bounds") for n in tree.iter("node") if n.get("package") == APP}
            if all(label in texts for label in labels):
                return texts[labels[0]]
            time.sleep(.5)
        raise AssertionError(f"Missing Android labels {labels}")

    def tap(label):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", find(label)))
        device("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))

    def account(name):
        email = name + "@example.test"
        data = dict(email=email, password="ValidPass123", code="042731")
        db.seed_code(email, data["code"], write_sql=db.sql, key=db.ENV["RESEND_API_KEY"])
        actor = inv.request("auth/register", expected=201, payload=data)["id"]
        return actor, inv.request("auth/login", payload=data)["accessToken"]

    def login(name):
        tap("邮箱")
        device("shell", "input", "text", name + "@example.test")
        device("shell", "input", "keyevent", "KEYCODE_BACK")
        tap("密码")
        device("shell", "input", "text", "ValidPass123")
        device("shell", "input", "keyevent", "KEYCODE_BACK")
        tap("登录")
        tap("我的")

    def verify(label, user, xp, level, count):
        actor, token = user
        raw = db.sql(f'''SELECT coalesce(p."Experience",0),coalesce(p."Level",1),
            (SELECT count(*) FROM "ExperienceEntries" WHERE "AccountId"=a."Id")
            FROM "Accounts" a LEFT JOIN "UserProgresses" p ON p."AccountId"=a."Id"
            WHERE a."Id"='{actor}';''')
        check(raw.strip() == f"{xp}|{level}|{count}", "Unexpected progress or entry count")
        profile = inv.request("auth/me", token)
        earned, required = (xp, 10) if level == 1 else (xp-10, 20)
        keys = ("experience", "level", "experienceInLevel", "experienceRequiredForLevelUp")
        check([profile[k] for k in keys] == [xp, level, earned, required], "Profile mismatch")
        find(("growth165" if user == owner else "control165") + "@example.test", f"累计经验 {xp}", f"等级 {level}", f"本级经验 {earned} / {required}")
        (OUT / (label + ".png")).write_bytes(device("exec-out", "screencap", "-p"))
        print(f"PASS {label}: DB, HTTP, Android = {xp}/L{level}, entries={count}", flush=True)

    port = db.compose("port", "db", "5432").stdout.strip().split(":")[-1]
    owner, control = account("growth165"), account("control165")
    device("shell", "am", "start", "-W", "-n", APP + "/com.habitraid.app.MainActivity")
    login("growth165")
    verify("initial", owner, 0, 1, 0)
    second = str(uuid4())
    for label, source, amount, total in [("first", str(uuid4()), 4, 4), ("second", second, 6, 10),
                                        ("replay", second, 6, 10)]:
        output = subprocess.check_output(["dotnet", "run", "--no-build", "--project", TESTS, "--",
                                          "--profile-grant", port, owner[0], source, str(amount)], cwd=db.ROOT)
        check(output.strip().endswith(b"replayed" if label == "replay" else b"posted"), "Posting mismatch")
        tap("刷新成长资料")
        verify(label, owner, total, 1 if total < 10 else 2, 1 if total < 10 else 2)
    device("shell", "input", "swipe", "540", "1700", "540", "720", "350")
    tap("退出登录")
    login("growth165")
    verify("relogin", owner, 10, 2, 2)
    device("shell", "input", "swipe", "540", "1700", "540", "720", "350")
    tap("退出登录")
    login("control165")
    verify("control", control, 0, 1, 0)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--api-image")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    check(re.fullmatch(r"emulator-\d+", args.serial), "Use an isolated emulator")
    OUT.mkdir(parents=True, exist_ok=True)
    subprocess.run(["dotnet", "build", TESTS], cwd=db.ROOT, check=True)
    with TemporaryDirectory() as tmp:
        override = Path(tmp) / "ports.json"
        api = {"ports": [f"127.0.0.1:{args.port}:8080"]}
        if args.api_image:
            api["image"] = args.api_image
        override.write_text(json.dumps({"services": {"api": api, "db": {
            "ports": [{"target": 5432, "host_ip": "127.0.0.1"}]}}}), encoding="utf-8")

        def compose(*items, check=True, input_text=None):
            return subprocess.run(["docker", "compose", "--project-name", db.PROJECT,
                                   "-f", "compose.yaml", "-f", str(override), *items],
                                  cwd=db.ROOT, env=db.ENV, input=input_text, text=True,
                                  capture_output=True, check=check)
        db.compose = compose
        try:
            db.start_api("--no-build" if args.api_image else "--build")
            inv.wait_for_api()
            exercise(args.adb, args.serial)
        finally:
            db.compose("down", "-v", "--remove-orphans")


if __name__ == "__main__":
    main()
