"""#359 recorded evidence audit: review/day/bonus/week statistics and local model privacy."""
import importlib.util
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("audit343", ROOT / "scripts/test-dual-device-acceptance.py")
audit = importlib.util.module_from_spec(spec)
spec.loader.exec_module(audit)
audit.EVIDENCE = ROOT / "docs/testing/互审打卡战斗与跨周周报验收"
load, check = audit.load, audit.check


def financial(state):
    f = state["financial"]
    check((f["checkIns"], f["pointsAwarded"], f["creditRows"]) == (2, 1, 1), "Two approvals, one daily credit")
    check(sorted(r["points"] for r in f["postedReviews"]) == [0, 1], "First approval credited, second not")
    check(len({r["date"] for r in f["postedReviews"]}) == 1, "Approvals on the same date")
    check(state["progress"]["targetCount"] == 3 and state["progress"]["achievedCount"] == 2,
          "Historical progress 2/3")


def main():
    audit.audit_evidence(audit.EVIDENCE, 12, 15)
    before = load("checkpoints/before-timer.json")
    tick = load("checkpoints/timer-advanced.json")
    prior = load("checkpoints/before-week-rollover.json")
    after = load("checkpoints/after-week-rollover.json")
    final = load("checkpoints/final-verification.json")
    for state in (before, tick, prior, after, final):
        financial(state)
    check(all(s["financial"] == before["financial"] for s in (tick, prior, after, final)),
          "Timer and rollover do not add review rewards")
    print("PASS two same-day approvals, progress2/3 and one unchanged daily credit")

    for state in (before, tick, prior):
        c, risk = state["battle"]["challenge"], state["battle"]["myRisk"]
        check((c["inspirationStacks"], c["bonusPercent"], c["expectedAttack"]) == (1, 10, 6),
              "One habit gives one 10% stack")
        check(c["nightDamage"] == risk["baseDamage"] == 3, "Fixed normal night damage")
        check(c["myContribution"] == 6 and state["battle"]["balance"] == 0, "Attack6 and one point spent")
    check(prior["regression"]["balance"] == 2, "Count/timed credits")
    check(all(h["achievedDays"] == 1 for h in prior["regression"]["progress"].values()),
          "Count/timed each one day")
    print("PASS single inspiration stack, attack credit, fixed night and count/timed regression")

    check(sorted(r["status"] for r in prior["submissions"]) == ["Approved", "Approved", "Pending"],
          "Pending third before rollover")
    for state in (after, final):
        check(sorted(r["status"] for r in state["submissions"]) == ["Approved", "Approved", "Expired"],
              "Third expires after rollover")
    check(after["reviewerInboxCount"] == 0, "Reviewer inbox clears")
    check(after["battle"]["challenge"]["inspirationStacks"] == 0, "Daily inspiration resets")
    check(all(m["currentHp"] == 13 for m in after["battle"]["members"]), "First fixed night HP")
    print("PASS cross-week expiry, unchanged approvals/rewards, empty inbox and daily reset")

    report = final["report"]
    check(report["status"] == "Completed", "Weekly report completed")
    check(report["statistics"]["start"] == before["week"], "Weekly report source week")
    h, = report["statistics"]["habits"]
    check((h["target"], h["completed"], h["unit"]) == (3, 2, "次"), "Weekly approved count")
    requests = load("checkpoints/model-input.json")
    check(len(requests) == 1 and requests == final["modelRequests"], "Single local model call")
    check(requests[0]["provider"] == "local deterministic mock", "Explicit local model")
    check(requests[0]["input"] == {"habits": [{"code": "h1", "target": 3, "completed": 2}]},
          "Anonymous input with no images, notes, names or accounts")
    check(final["reportRows"] == 1 and final["repeatReadsStable"], "Single cached weekly report")
    print("PASS weekly2/3, strict anonymous payload and single cached report")


if __name__ == "__main__":
    main()
