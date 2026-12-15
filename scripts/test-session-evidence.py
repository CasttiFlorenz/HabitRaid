"""#158 supplementary session/storage evidence; account B data checks are deferred.

Use two running Android emulators. A separate test application ID protects the
user's installed app and credentials. No raw credentials are printed or saved.
"""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
from datetime import datetime, timezone
from uuid import uuid4
from urllib.error import HTTPError
from urllib.request import Request, ProxyHandler, build_opener
import xml.etree.ElementTree as ET

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts/session-evidence"
PACKAGE = "com.habitraid.app.evidence158"
spec = importlib.util.spec_from_file_location("session_db", ROOT / "scripts/test-data-model.py")
db = importlib.util.module_from_spec(spec)
spec.loader.exec_module(db)
RUN = uuid4().hex[:8]
db.PROJECT = "habitraid-session158-" + RUN
EVENTS = []


def run(*args, input=None, timeout=180):
    p = subprocess.run(args, cwd=ROOT, input=input, capture_output=True, text=True, timeout=timeout)
    if p.returncode: raise RuntimeError(f"{Path(str(args[0])).name} returned {p.returncode}")
    return p.stdout.strip()


def sha(path): return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def event(device, phase, **values):
    EVENTS.append(dict(atUtc=datetime.now(timezone.utc).isoformat(), device=device, phase=phase, **values))
    print("PASS " + device + " " + phase, flush=True)


def api(path, expected, payload=None, token=None):
    req = Request(db.BASE_URL + "/api/v1/" + path,
                  None if payload is None else json.dumps(payload).encode(),
                  {"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {})})
    try: response = build_opener(ProxyHandler({})).open(req, timeout=15)
    except HTTPError as failure: response = failure
    with response:
        if response.status != expected: raise AssertionError(path + ": unexpected status " + str(response.status))
        raw = response.read()
        return json.loads(raw) if raw else None


def sessions():
    return json.loads(db.sql('''SELECT json_agg(t) FROM
        (SELECT "Id", "AccountId", "StartedAtUtc", "EndedAtUtc" FROM "LoginSessions" ORDER BY "Id") t'''))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", required=True)
    parser.add_argument("--device-a", required=True)
    parser.add_argument("--device-b", required=True)
    parser.add_argument("--sdk", default=os.environ.get("ANDROID_HOME", str(Path.home()/"AppData/Local/Android/Sdk")))
    args = parser.parse_args()
    adb = str(Path(args.sdk)/"platform-tools/adb.exe")
    serials = [args.device_a, args.device_b]
    if serials[0] == serials[1]: raise AssertionError("Two different devices required")
    apk = ROOT/"android/app/build/outputs/apk/debug/app-debug.apk"
    test_apk = ROOT/"android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
    metadata = json.loads(apk.with_name("output-metadata.json").read_text())
    if metadata["applicationId"] != PACKAGE: raise AssertionError("Build the separate evidence158 package first")
    OUT.mkdir(parents=True, exist_ok=True)
    report = dict(issue=158, project=db.PROJECT, sourceSha=run("git", "rev-parse", "HEAD"), scriptSha256=sha(__file__),
                  status="failed", events=EVENTS, apkSha256=sha(apk), testApkSha256=sha(test_apk),
                  applicationId=PACKAGE, versionName=metadata["elements"][0]["versionName"],
                  versionCode=metadata["elements"][0]["versionCode"], devices=serials,
                  startedAtUtc=datetime.now(timezone.utc).isoformat(), deferred=["B check-ins", "B balance", "B squads"])
    report["testSourceHashes"] = {str(path.relative_to(ROOT)):sha(path) for path in (
        ROOT/"android/app/build.gradle.kts",
        ROOT/"android/app/src/androidTest/java/com/habitraid/app/SignOutStorageInstrumentation.kt")}
    override = OUT/"compose.json"
    override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}))
    def compose(*items, check=True, input_text=None):
        return subprocess.run(["docker", "compose", "--project-name", db.PROJECT, "-f", "compose.yaml",
            "-f", "compose.data-model-test.yaml", "-f", str(override), *items], cwd=ROOT, env=db.ENV,
            input=input_text, capture_output=True, text=True, check=check)
    db.compose = compose
    installed = []
    def device(serial, *items): return run(adb, "-s", serial, *items)
    def instrument(serial, **values):
        items = ["shell", "am", "instrument", "-w"]
        for k,v in values.items(): items.extend(["-e",k,v])
        items.append(PACKAGE+".test/com.habitraid.app.SignOutStorageInstrumentation")
        result = device(serial, *items)
        if "PASS" not in result or "FAIL" in result: raise AssertionError("Instrumentation failed on " + serial)
        return result
    try:
        report["existingInstalls"] = []
        for serial in serials:
            if device(serial,"get-state") != "device": raise AssertionError("Device unavailable")
            if "package:"+PACKAGE in device(serial,"shell","pm","list","packages",PACKAGE).splitlines():
                raise AssertionError("Test package already installed; retain it for inspection or uninstall explicitly")
            paths = device(serial,"shell","pm","path","com.habitraid.app")
            if paths.startswith("package:"):
                dest=OUT/(serial+"-installed.apk")
                device(serial,"pull",paths.splitlines()[0][8:],str(dest))
                report["existingInstalls"].append(dict(serial=serial,avd=device(serial,"emu","avd","name").splitlines()[0],apkSha256=sha(dest)))
        compose("up","-d","--no-build","db","api")
        address=compose("port","api","8080").stdout.strip()
        if not address.startswith("127.0.0.1:"): raise AssertionError("Expected isolated loopback API")
        db.BASE_URL="http://"+address
        db.wait_for_api()
        base="http://10.0.2.2:"+address.rsplit(':',1)[1]+"/"
        cid=compose("ps","-q","api").stdout.strip()
        report["apiImageId"]=run("docker","inspect","--format","{{.Image}}",cid)
        report["candidateApiAssemblySha256"]=run("docker","exec",cid,"sha256sum","/app/HabitRaid.Api.dll").split()[0]
        current=run("docker","ps","--filter","name=^habitraid-api-1$","--format","{{.ID}}")
        if current:
            report["runningUserApiImageId"]=run("docker","inspect","--format","{{.Image}}",current)
            report["runningUserApiAssemblySha256"]=run("docker","exec",current,"sha256sum","/app/HabitRaid.Api.dll").split()[0]
        account=dict(email="evidence158-"+RUN+"@example.test",password="SignoutPassword123",code="042731")
        db.seed_code(account["email"],account["code"],write_sql=db.sql,key=db.ENV["RESEND_API_KEY"])
        api("auth/register",201,account)
        for i,serial in enumerate(serials):
            device(serial,"install","-r",str(apk)); installed.append(serial)
            device(serial,"install","-r",str(test_apk))
            instrument(serial,deviceAction="login",testEmail=account["email"],testBaseUrl=base)
            event("甲" if i==0 else "乙","same-account-login")
        original=device(serials[0],"shell","run-as",PACKAGE,"cat","cache/test-access")
        old_refresh=device(serials[0],"shell","run-as",PACKAGE,"cat","cache/test-refresh")
        for serial in serials:
            device(serial,"shell","run-as",PACKAGE,"rm","-f","cache/test-access","cache/test-refresh")
        report["sessionsBefore"]=sessions()
        fixture=OUT/"ticket-fixture"; fixture.mkdir(exist_ok=True)
        (fixture/"Fixture.csproj").write_text('<Project Sdk="Microsoft.NET.Sdk.Web"><PropertyGroup><TargetFramework>net10.0</TargetFramework><OutputType>Exe</OutputType><ImplicitUsings>enable</ImplicitUsings></PropertyGroup></Project>')
        (fixture/"Program.cs").write_text('''using Microsoft.AspNetCore.Authentication.BearerToken;
using Microsoft.AspNetCore.DataProtection;
using Microsoft.Extensions.Options;
var b=WebApplication.CreateBuilder(new WebApplicationOptions{ContentRootPath="/app"});
b.Logging.ClearProviders();b.Services.AddDataProtection().PersistKeysToFileSystem(new DirectoryInfo("/app/keys"));
b.Services.AddAuthentication(BearerTokenDefaults.AuthenticationScheme).AddBearerToken();using var app=b.Build();
var p=app.Services.GetRequiredService<IOptionsMonitor<BearerTokenOptions>>().Get(BearerTokenDefaults.AuthenticationScheme).BearerTokenProtector;
var t=p.Unprotect(Console.ReadLine());if(t==null)throw new Exception("Fixture key mismatch");
t.Properties.IssuedUtc=DateTimeOffset.UtcNow.AddHours(-3);t.Properties.ExpiresUtc=DateTimeOffset.UtcNow.AddMinutes(-1);
Console.Write(p.Protect(t));''')
        report["stage"]="fixture-build"
        run("docker","run","--rm","-v",str(fixture)+":/src","-w","/src","mcr.microsoft.com/dotnet/sdk:10.0",
            "dotnet","publish","-c","Release","-o","/src/out")
        report["stage"]="expire-test-ticket"
        expired=run("docker","run","--rm","-i","--network","none","--volumes-from",cid+":ro",
            "-v",str(fixture/"out")+":/fixture:ro","--entrypoint","dotnet",args.api_image,"/fixture/Fixture.dll",input=original+"\n")
        report["stage"]="expired-logout"
        api("auth/logout",401,{},expired)
        if sessions()!=report["sessionsBefore"]:raise AssertionError("Expired access unexpectedly revoked session")
        event("甲","expired-access-rejected",http=401)
        instrument(serials[0],deviceAction="logout",testEmail=account["email"],expiredAccess=expired,testBaseUrl=base)
        api("auth/refresh",401,dict(refreshToken=old_refresh,requestId=str(uuid4())))
        report["sessionsAfter"]=sessions()
        if sum(row["EndedAtUtc"] is not None for row in report["sessionsAfter"])!=1:
            raise AssertionError("Expected exactly one revoked device session")
        event("甲","logout-and-old-refresh-rejected",oldRefreshHttp=401,localCredentialAbsent=True,accountStateEmpty=True)
        instrument(serials[1],deviceAction="verify",testEmail=account["email"],testBaseUrl=base)
        event("乙","real-profile-read-and-refresh",profileHttp=200,refreshHttp=200)
        result=instrument(serials[0])
        event("甲","storage-return-false-and-exception-retry",checks=result.splitlines())
        device(serials[0],"shell","am","force-stop",PACKAGE)
        instrument(serials[0],coldReadOnly="true")
        event("甲","new-process-cold-read",credentialAbsent=True)
        report["unitTests"]=[]
        report["sessionUnitCases"]=[]
        for xml in (ROOT/"android/app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"):
            suite=ET.parse(xml).getroot()
            report["unitTests"].append({k:suite.attrib[k] for k in ("name","tests","failures","errors")})
            if suite.attrib["name"].endswith(("SignOutSafetyTest", "SessionLifecycleTest", "SessionRefreshTest")):
                report["sessionUnitCases"].extend(dict(suite=suite.attrib["name"],name=case.attrib["name"],
                    passed=case.find("failure") is None and case.find("error") is None)
                    for case in suite.findall("testcase"))
        if not report["unitTests"] or any(int(x["failures"])+int(x["errors"]) for x in report["unitTests"]):raise AssertionError("Unit results unavailable or failed")
        report["status"]="passed"
    except Exception as error:
        report["errorType"]=type(error).__name__
        if isinstance(error,(RuntimeError,AssertionError)):report["errorDetail"]=str(error)
        raise RuntimeError("Evidence failed; inspect sanitized results") from None
    finally:
        report["cleanupExitCode"]=compose("down","-v","--remove-orphans",check=False).returncode
        report["testPackageCleanup"]={serial: [] for serial in installed}
        for serial in installed:
            for package in (PACKAGE+".test",PACKAGE):
                p=subprocess.run([adb,"-s",serial,"uninstall",package],capture_output=True,text=True,timeout=30)
                report["testPackageCleanup"][serial].append(p.returncode)
        if report["cleanupExitCode"] or any(code for codes in report["testPackageCleanup"].values() for code in codes):report["status"]="failed"
        report["finishedAtUtc"]=datetime.now(timezone.utc).isoformat()
        (OUT/"results.json").write_text(json.dumps(report,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print("Session evidence completed",flush=True)


if __name__=="__main__":main()
