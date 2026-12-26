"""#343: audit committed manual evidence; no emulator, database or credentials required.

Checks recorded ledgers and screenshot integrity, not a replay of the manual UI session.
"""
import hashlib
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
EVIDENCE = ROOT / "docs/testing/双端难度与结算验收"


def load(path):
    return json.loads((EVIDENCE / path).read_text(encoding="utf-8"))


def check(condition, message):
    if not condition:
        raise AssertionError(message)


def players(snapshot):
    return {p["actor"]: (p["hp"], p["contribution"]) for p in snapshot["players"]}


def stage(name, before, after):
    record = load("checkpoints/" + name + ".json")
    check(players(record["before"]) == before, name + ": initial players")
    check(players(record["after"]) == after, name + ": resulting players")
    for side in ("before", "after"):
        actions = record[side].get("actions", [])
        check(len({a["requestId"] for a in actions}) == len(actions), name + ": duplicate request")
        check(all(a["cost"] == 1 for a in actions), name + ": action costs")
    return record


def settlement(record, reason, multiplier, amounts, items):
    reports = record["reports"]
    check(len(reports) == 2, reason + ": two reports")
    for report, amount in zip(reports, amounts):
        check(report["phase"] == "completed" and report["reason"] == reason, reason + ": terminal state")
        check(report["teamContribution"] == 17, reason + ": total contribution")
        check(report["experiencePercent"] == multiplier, reason + ": multiplier")
        reward = report["reward"]
        check(reward["experience"]["amount"] == amount == report["myContribution"] * multiplier // 100,
              reason + ": personal experience")
        check([item["id"] for item in reward["items"]] == items, reason + ": item reward")
    settlements = record.get("settlements", record["after"].get("settlements", []))
    experience = record.get("experience", record["after"].get("experience", []))
    check(len(settlements) == 1, reason + ": single settlement")
    check(len(experience) == 2 and sorted(e["amount"] for e in experience) == sorted(amounts),
          reason + ": one experience entry per player")


def main():
    result = load("results.json")
    cases, images = result["manualCases"], result["screenshots"]
    check(result["summary"] == dict(cases=15, passed=15, screenshots=29), "Evidence totals")
    check(len(cases) == 15 and len({c["id"] for c in cases}) == 15, "Unique case IDs")
    check(len(images) == 29 and len({i["path"] for i in images}) == 29, "Unique screenshot paths")
    paths = {i["path"] for i in images}
    for item in images:
        path = (EVIDENCE / item["path"]).resolve()
        check(path.is_relative_to(EVIDENCE.resolve()), "Screenshot outside evidence directory")
        raw = path.read_bytes()
        check(raw.startswith(b"\x89PNG\r\n\x1a\n"), "Not a PNG: " + item["path"])
        check(hashlib.sha256(raw).hexdigest() == item["sha256"], "Screenshot hash: " + item["path"])
    for case in cases:
        check(case["status"] == "passed" and case["evidence"] and set(case["evidence"]) <= paths,
              "Case evidence: " + case["id"])
    report = (EVIDENCE / "report.md").read_text(encoding="utf-8")
    for target in re.findall(r"\]\(([^)]+)\)", report):
        if not target.startswith("https://"):
            check((EVIDENCE / target.split("#", 1)[0]).is_file(), "Broken report link: " + target)
    print("PASS 15 cases, 29 original screenshot hashes and report references")

    normal = stage("normal-first-night", {"人物甲": (16, 6), "人物乙": (16, 5)},
                   {"人物甲": (16, 9), "人物乙": (13, 5)})
    check(sorted((n["RawDamage"], n["Mitigated"], n["HpAfter"]) for n in normal["after"]["nights"])
          == [(3, 0, 13), (3, 3, 16)], "Normal night damage and shield credit")
    timeout = stage("normal-timeout", {"人物甲": (16, 12), "人物乙": (16, 5)},
                    {"人物甲": (16, 12), "人物乙": (16, 5)})
    settlement(timeout, "Timeout", 100, [12, 5], ["leaf"])
    print("PASS normal night, effective shield/support and timeout rewards")

    hard = stage("hard-first-night", {"人物甲": (16, 5), "人物乙": (16, 4)},
                 {"人物甲": (12, 5), "人物乙": (8, 8)})
    check(sorted((n["RawDamage"], n["Mitigated"], n["HpAfter"]) for n in hard["after"]["nights"])
          == [(8, 0, 8), (8, 4, 12)], "Hard night damage and shield credit")
    stage("hard-second-night", {"人物甲": (16, 5), "人物乙": (8, 12)},
          {"人物甲": (8, 5), "人物乙": (0, 12)})
    wipe = stage("hard-wipe", {"人物甲": (8, 5), "人物乙": (0, 12)},
                 {"人物甲": (0, 5), "人物乙": (0, 12)})
    settlement(wipe, "Wipe", 200, [10, 24], [])
    check([r["reward"]["experience"]["levelAfter"] for r in wipe["reports"]] == [2, 2], "Hard final levels")
    print("PASS hard support, down-player contribution retention and wipe experience")

    for record, balances in ((timeout, {"人物甲": 7, "人物乙": 7}), (wipe, {"人物甲": 9, "人物乙": 5})):
        actions = record["after"]["actions"]
        check(len(actions) == 4, "Four posted actions per run")
        support, = [a for a in actions if a["kind"] == "support"]
        check(support["contributionAfter"] - support["contributionBefore"] == support["effect"], "Effective support credit")
        check({p["actor"]: p["balance"] for p in record["after"]["balances"]} == balances, "Final action-point balance")
    print("PASS distinct action requests, effective support contribution and final balances")


if __name__ == "__main__":
    main()
