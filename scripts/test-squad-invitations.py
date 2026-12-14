"""Issue #111: protected squad invitation issuance, permissions and preview."""
import argparse
import hashlib
import secrets
import time
from concurrent.futures import ThreadPoolExecutor
import importlib.util
import json
import os
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("database", ROOT / "scripts/test-data-model.py")
db = importlib.util.module_from_spec(spec)
spec.loader.exec_module(db)
db.PROJECT = f"habitraid-invite-test-{uuid4().hex[:8]}"
ARTIFACTS = ROOT / "artifacts/squad-invitations"
CASES = []
EVIDENCE = []


def check(value, message):
    if not value:
        raise AssertionError(message)


def passed(name):
    CASES.append(name)
    print("PASS " + name, flush=True)


def request(path, token=None, expected=200, payload=None, method=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = Request(db.BASE_URL + "/api/v1/" + path,
                  json.dumps(payload).encode() if payload is not None else None, headers, method=method)
    try:
        response = build_opener(ProxyHandler({})).open(req, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        body = response.read().decode()
        check(response.status in (expected if isinstance(expected, tuple) else (expected,)), f"{path}: {response.status}, expected {expected}")
        if "invitations" in path and response.status in (200, 201):
            check(response.headers.get("Cache-Control") == "no-store", "Invitation response was cacheable")
        if expected == 401:
            check(not body, "401 exposed data")
        return json.loads(body) if body else None


def account():
    data = dict(email=f"invite-{uuid4().hex}@example.test", password="ValidPass123", code="042731")
    db.seed_code(data["email"], data["code"], write_sql=db.sql, key=db.ENV["RESEND_API_KEY"])
    aid = request("auth/register", expected=201, payload=data)["id"]
    return aid, request("auth/login", payload=data)["accessToken"]



CODES = []

def team(owner, limit=5):
    return request("squads", owner, 201, dict(name="Private readers", description="Evening club",
        visibility="private", memberLimit=limit, requestId=str(uuid4())))["id"]


def create(squad, owner, request_id=None, expected=201):
    result=request(f"squads/{squad}/invitations",owner,expected,dict(requestId=request_id or str(uuid4())))
    if expected in (200,201) and result.get("code"): CODES.append(result["code"])
    return result


def current(squad,owner,expected=200):
    return request(f"squads/{squad}/invitations/current",owner,expected)


def preview(code,actor,expected=200):
    return request("squad-invitations/preview",actor,expected,dict(code=code))


def revoke(squad,invite,actor,expected=200):
    return request(f"squads/{squad}/invitations/{invite}/revoke",actor,expected,method="POST")


def wait_for_api():
    for _ in range(60):
        state = db.compose("ps", "-a", "--format", "{{.State}}", "api", check=False).stdout.strip()
        if state in ("exited", "dead"):
            raise AssertionError("Disposable API exited during startup; inspect compose.log")
        try:
            with build_opener(ProxyHandler({})).open(db.BASE_URL + "/health/ready", timeout=2) as response:
                if response.status == 200: return
        except (HTTPError, URLError, OSError):
            pass
        time.sleep(1)
    raise TimeoutError("Disposable API readiness timed out")


def restart_api(recreate=False):
    if not recreate: db.compose("stop","api")
    db.compose("up","-d","--no-build",*( ["--force-recreate"] if recreate else [] ),"api")
    address=db.compose("port","api","8080").stdout.strip()
    check(address.startswith("127.0.0.1:"),"Expected loopback port")
    db.BASE_URL="http://"+address
    wait_for_api()


def add_member(squad,account):
    db.sql(f'''INSERT INTO "SquadMemberships" ("Id","SquadId","AccountId","Role","JoinedAtUtc")
        VALUES ('{uuid4()}','{squad}','{account}','Member',now());''')


def checks():
    aid,owner=account()
    bid,member=account()
    _,guest=account()
    _,outsider=account()
    squad=team(owner)
    path=f"squads/{squad}/invitations"
    for token in (None,"invalid-token"):
        request(path,token,401,dict(requestId=str(uuid4())))
        request(path+"/current",token,401)
        revoke(squad,str(uuid4()),token,401)
        preview("bad",token,401)
    passed("all-invitation-routes-require-active-session")
    legacy_code="hr_"+secrets.token_urlsafe(32)
    CODES.append(legacy_code)
    legacy_id=str(uuid4())
    db.sql(f'''INSERT INTO "SquadInvitations" ("Id","SquadId","CodeHash","ExpiresAtUtc")
        VALUES ('{legacy_id}','{squad}','{hashlib.sha256(legacy_code.encode()).hexdigest().upper()}',now()+interval '1 day');''')
    restart_api()
    db.compose("stop","api")
    db.sql('''ALTER TABLE "SquadInvitations" DROP COLUMN "ProtectedCode", DROP COLUMN "CreatedAtUtc",
        DROP COLUMN "CreatedByAccountId" CASCADE, DROP COLUMN "RequestId" CASCADE;
        CREATE INDEX "IX_SquadInvitations_SquadId" ON "SquadInvitations" ("SquadId");
        DELETE FROM "__EFMigrationsHistory" WHERE "MigrationId" LIKE '%_AddSquadInvitationIssuance';''')
    restart_api()
    legacy=current(squad,owner)
    check(legacy["id"]==legacy_id and legacy["code"] is None and legacy["status"]=="unavailable","Legacy invitation upgrade")
    check(preview(legacy_code,guest,410)["errorCode"]=="invitation_unavailable","Hash-only legacy code accepted")
    passed("empty-and-existing-database-upgrade-keeps-legacy-hash-without-recoverable-code")
    add_member(squad,bid)
    create(squad,member,expected=403)
    current(squad,member,403)
    revoke(squad,legacy_id,member,403)
    create(squad,outsider,expected=404)
    current(squad,outsider,404)
    revoke(squad,legacy_id,outsider,404)
    request(path,owner,400,dict(requestId=str(uuid4()).replace("-","x")))
    request(path,owner,400,dict(requestId="00000000-0000-0000-0000-000000000000"))
    passed("leader-only-management-and-request-validation")
    request_id=str(uuid4())
    issued=create(squad,owner,request_id)
    code=issued["code"]
    check(len(code)==46 and issued["status"]=="active","Issued code")
    check(current(squad,owner)==issued,"Current code not recoverable")
    check(create(squad,owner,request_id,200)==issued,"Creation retry not idempotent")
    row=json.loads(db.sql(f'''SELECT json_build_object('hash',"CodeHash",'cipher',"ProtectedCode",
        'issuer',"CreatedByAccountId",'request',"RequestId",'seconds',extract(epoch FROM ("ExpiresAtUtc"-"CreatedAtUtc")))
        FROM "SquadInvitations" WHERE "Id" = '{issued['id']}';'''))
    check(row["hash"]==hashlib.sha256(code.encode()).hexdigest().upper() and code not in row["cipher"],"Plaintext persistence")
    check(row["issuer"]==aid and row["request"]==request_id and row["seconds"]==86400,"Issuance metadata")
    check(db.sql(f'''SELECT "RevokedAtUtc" IS NOT NULL FROM "SquadInvitations" WHERE "Id"='{legacy_id}';''')=="t","Legacy code not superseded")
    EVIDENCE.append(dict(case="issuance",status=issued["status"],codeLength=len(code),lifetimeSeconds=row["seconds"],
                         hashMatches=True,protectedCopyPresent=True))
    passed("cryptographic-code-hash-encrypted-copy-metadata-and-idempotency")
    shown=preview("  "+code+"  ",guest)
    check(set(shown)=={"invitationId","squadId","name","description","visibility","memberLimit","memberCount","expiresAtUtc"},"Unexpected preview fields")
    check(shown["squadId"]==squad and shown["memberCount"]==2 and shown["visibility"]=="private","Preview config")
    request(f"squads/{squad}",guest,404)
    request(f"squads/{squad}/members",guest,404)
    check(preview(code,member,409)["errorCode"]=="already_squad_member","Existing member accepted")
    for invalid in (None,"", "bad-code", "hr_"+"!"*43,"hr_"+secrets.token_urlsafe(32), code[:-1]+("A" if code[-1]!="A" else "B")):
        preview(invalid,guest,404)
    EVIDENCE.append(dict(case="preview",response=shown,memberFieldsAbsent=True,codeAbsent=True))
    passed("preview-capability-minimal-fields-forgery-and-membership-checks")
    restart_api(recreate=True)
    check(current(squad,owner)==issued,"Container recreation lost encrypted code or authentication keys")
    check(preview(code,guest)==shown,"Preview after recreation")
    passed("persistent-keys-recover-code-and-session-after-container-recreation")
    rotated=create(squad,owner)
    check(rotated["id"]!=issued["id"],"Rotation reused invitation")
    check(preview(code,guest,410)["errorCode"]=="invitation_revoked","Rotated code usable")
    check(create(squad,owner,request_id,200)["status"]=="revoked","Old request reactivated invitation")
    check(current(squad,owner)==rotated,"Old replay replaced current")
    revoked=revoke(squad,rotated["id"],owner)
    check(revoked["code"] is None and revoked["status"]=="revoked","Revoke result")
    check(revoke(squad,rotated["id"],owner)==revoked,"Revoke not idempotent")
    check(preview(rotated["code"],guest,410)["errorCode"]=="invitation_revoked","Revoked code usable")
    passed("rotation-revoke-replay-and-current-state")
    expiring=create(squad,owner)
    db.sql(f'''UPDATE "SquadInvitations" SET "CreatedAtUtc"=now()-interval '2 days', "ExpiresAtUtc"=now()-interval '1 day'
        WHERE "Id"='{expiring['id']}';''')
    check(preview(expiring["code"],guest,410)["errorCode"]=="invitation_expired","Expired code accepted")
    passed("expired-code-rejected-by-real-api")
    full=team(owner,2)
    add_member(full,bid)
    full_invite=create(full,owner)
    check(preview(full_invite["code"],guest,409)["errorCode"]=="squad_full","Full squad accepted")
    passed("current-capacity-rechecked-at-preview")
    rollback_team=team(owner)
    original=create(rollback_team,owner)
    db.sql(f'''CREATE FUNCTION invite_fail_insert() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        IF NEW."SquadId"='{rollback_team}' THEN RAISE EXCEPTION 'intentional_invitation_insert_failure'; END IF;
        RETURN NEW; END $$;
        CREATE TRIGGER invite_fail_insert BEFORE INSERT ON "SquadInvitations" FOR EACH ROW EXECUTE FUNCTION invite_fail_insert();''')
    try:
        create(rollback_team,owner,expected=500)
        check(current(rollback_team,owner)==original,"Failed rotation revoked the original invitation")
        check(db.sql(f'''SELECT count(*) FROM "SquadInvitations" WHERE "SquadId"='{rollback_team}';''')=="1","Partial failed rotation")
        preview(original["code"],guest)
    finally: db.sql('DROP TRIGGER invite_fail_insert ON "SquadInvitations"; DROP FUNCTION invite_fail_insert();')
    EVIDENCE.append(dict(case="failed-rotation",invitationRows=1,originalStillActive=True))
    passed("failed-rotation-retains-original-invitation")

    # Concurrent creations serialize on squad row: retries reserve one invitation.
    concurrent=team(owner)
    retry=str(uuid4())
    with ThreadPoolExecutor(max_workers=2) as pool:
        codes=list(pool.map(lambda _:request(f"squads/{concurrent}/invitations",owner,(201,200),dict(requestId=retry)),range(2)))
    # request helper below returns body for success, accepting a status tuple.
    check(codes[0]==codes[1],"Concurrent retry differs")
    CODES.extend(c["code"] for c in codes)
    check(db.sql(f'''SELECT count(*) FROM "SquadInvitations" WHERE "SquadId"='{concurrent}';''')=="1","Duplicate concurrent invitation")
    with ThreadPoolExecutor(max_workers=2) as pool:
        created=list(pool.map(lambda _:create(concurrent,owner),range(2)))
    check(db.sql(f'''SELECT count(*) FROM "SquadInvitations" WHERE "SquadId"='{concurrent}' AND "RevokedAtUtc" IS NULL;''')=="1","Concurrent rotation left multiple codes")
    check(current(concurrent,owner)["id"] in {i["id"] for i in created},"Current concurrent invitation")
    EVIDENCE.append(dict(case="concurrency",retryRows=1,unrevokedAfterRotation=1))
    passed("concurrent-idempotency-and-rotation")
    # Revoke and preview contend for the same squad lock; revoked state wins on re-read.
    live=current(concurrent,owner)
    db.sql(f'''CREATE SEQUENCE invite_gate;
        CREATE FUNCTION invite_gate() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        IF NEW."Id"='{live['id']}' THEN PERFORM nextval('invite_gate'); PERFORM pg_sleep(2); END IF; RETURN NEW; END $$;
        CREATE TRIGGER invite_gate BEFORE UPDATE ON "SquadInvitations" FOR EACH ROW EXECUTE FUNCTION invite_gate();''')
    try:
        with ThreadPoolExecutor(max_workers=2) as pool:
            pending=pool.submit(revoke,concurrent,live["id"],owner)
            for _ in range(50):
                if db.sql('SELECT is_called FROM invite_gate;')=="t":break
                time.sleep(.02)
            else:raise AssertionError("Revoke did not reach gate")
            check(preview(live["code"],guest,410)["errorCode"]=="invitation_revoked","Preview did not re-read after lock")
            pending.result()
    finally:db.sql('DROP TRIGGER invite_gate ON "SquadInvitations"; DROP FUNCTION invite_gate(); DROP SEQUENCE invite_gate;')
    passed("preview-rechecks-revocation-after-competing-transaction")
    # Disbanding revokes the still-issued code and removes membership permissions.
    version=request(f"squads/{full}",owner)["version"]
    request(f"squads/{full}/disband",owner,payload=dict(confirmed=True,expectedVersion=version))
    preview(full_invite["code"],guest,410)
    create(full,owner,expected=404)
    passed("disbanding-invalidates-invitations")
    limited=False
    for _ in range(125):
        if preview("bad",guest,(404,429)) is None:
            limited=True
            break
    check(limited,"Invitation rate limit did not reject requests")
    current(rollback_team,owner)
    preview(original["code"],outsider)
    passed("invitation-rate-limit-isolated-per-account")

    request("auth/logout",owner,204,method="POST")
    current(squad,owner,401)
    preview(code,owner,401)
    passed("logout-invalidates-invitation-access")
    # Existing squad APIs and deferred constraints remain compatible with legacy inserts.
    env={**os.environ,**db.ENV,"COMPOSE_PROJECT_NAME":db.PROJECT,"HABITRAID_TEST_URL":db.BASE_URL}
    subprocess.run([sys.executable,str(ROOT/"scripts/test-squads.py")],cwd=ROOT,env=env,check=True)
    passed("existing-squad-api-and-constraint-regressions")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", help="Use a locally compiled API image instead of building deploy/Dockerfile")
    args = parser.parse_args()
    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    if args.api_image:
        override = ARTIFACTS / "local-image.json"
        override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}))
        def compose(*items, check=True, input_text=None):
            items = [i for i in items if i != "--build"]
            if items and items[0] == "up":
                items.insert(1, "--no-build")
            return subprocess.run(["docker", "compose", "--project-name", db.PROJECT,
                "-f", "compose.yaml", "-f", "compose.data-model-test.yaml", "-f", str(override), *items],
                cwd=ROOT, env=db.ENV, input=input_text, text=True, capture_output=True, check=check)
        db.compose = compose
    report = dict(issue=111, project=db.PROJECT, status="failed", cases=CASES, apiImage=args.api_image,
                  startedAtUtc=datetime.now(timezone.utc).isoformat())
    try:
        db.start_api("--build")
        wait_for_api()
        checks()
        report["status"] = "passed"
    except Exception as error:
        report["error"] = str(error)
        if getattr(error, "stdout", None):
            (ARTIFACTS / "build.log").write_text(error.stdout, encoding="utf-8")
        raise
    finally:
        logs = db.compose("logs", "--no-color", check=False)
        log_text = logs.stdout + logs.stderr
        leaked = any(code in log_text for code in CODES)
        # A failed log-privacy assertion must itself redact the secret before saving logs.
        for code in CODES: log_text = log_text.replace(code, "[REDACTED_INVITATION]")
        (ARTIFACTS / "compose.log").write_text(log_text, encoding="utf-8")
        report["plaintextInLogs"] = leaked
        if leaked: report["status"] = "failed"
        cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
        report["cleanupExitCode"] = cleanup.returncode
        report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
        if cleanup.returncode:
            report["status"] = "failed"
        (ARTIFACTS / "results.json").write_text(json.dumps(report, indent=2)+'\n', encoding="utf-8")
        (ARTIFACTS / "database-comparison.json").write_text(json.dumps(EVIDENCE, indent=2)+'\n', encoding="utf-8")
        check(cleanup.returncode == 0, "Test resource cleanup failed")
        check(not leaked, "Plaintext invitation appeared in API/database logs")
    print(f"Issue #111: {len(CASES)} integration groups passed.", flush=True)


if __name__ == "__main__":
    main()
