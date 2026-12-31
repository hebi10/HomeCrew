"""Require successful checks on one main revision covering the entire cloud contract."""
import json
import os
from pathlib import Path
import re
import subprocess


WORKFLOWS = {
    "firebase-functions-code": "functions-unit",
    "firestore-security": "security-rules",
    "shared-household-emulator": "local-emulator",
}
PATHS = (
    "functions/**",
    "firebase.json",
    "firestore.rules",
    "firestore.indexes.json",
    "tests/firestore.rules.test.mjs",
    "tests/shared-households.emulator.test.mjs",
    "package.json",
    "package-lock.json",
    "app/src/**/data/cloud/**",
    "scripts/ops09/household_proof.py",
    ".github/workflows/firebase-functions-code.yml",
    ".github/workflows/firestore-security.yml",
    ".github/workflows/shared-household-emulator.yml",
)


def api(path):
    return json.loads(subprocess.check_output(["gh", "api", path], text=True))


def unchanged(checked, requested):
    if not re.fullmatch("[0-9a-f]{40}", checked):
        return False
    subprocess.run(["git", "merge-base", "--is-ancestor", checked, requested], check=True)
    return subprocess.run(["git", "diff", "--quiet", checked, requested, "--",
                           *[":(glob)" + path for path in PATHS]]).returncode == 0


def verify(repo, sha, read=api, compare=unchanged):
    proof = []
    for workflow, job in WORKFLOWS.items():
        path = f"repos/{repo}/actions/workflows/{workflow}.yml/runs?branch=main&per_page=100"
        rows = [r for r in read(path)["workflow_runs"] if r["event"] in ("push", "workflow_dispatch")
                and r["head_branch"] == "main" and r["path"] == f".github/workflows/{workflow}.yml"]
        if not rows:
            raise RuntimeError(f"Missing main check: {workflow}")
        run = max(rows, key=lambda r: (r["run_number"], r["run_attempt"]))
        if run["status"] != "completed" or run["conclusion"] != "success":
            raise RuntimeError(f"Latest check not successful: {workflow} {run['html_url']}")
        jobs = read(f"repos/{repo}/actions/runs/{run['id']}/jobs?per_page=100")
        if jobs["total_count"] != len(jobs["jobs"]) or not any(
                j["name"] == job and j["conclusion"] == "success" and j["status"] == "completed"
                for j in jobs["jobs"]):
            raise RuntimeError(f"Required check did not run: {job}")
        proof.append(run)
    checked = proof[0]["head_sha"]
    if any(run["head_sha"] != checked for run in proof) or not compare(checked, sha):
        raise RuntimeError("Server, security rules or Android cloud contract changed. "
                           "Run all three household checks on the same current main SHA.")
    if read(f"repos/{repo}/git/ref/heads/main")["object"]["sha"] != sha:
        raise RuntimeError("main moved during household verification")
    return checked, [run["html_url"] for run in proof]


if __name__ == "__main__":
    source = os.environ["GITHUB_SHA"]
    checked, links = verify(os.environ["GITHUB_REPOSITORY"], source)
    message = f"Household contract {source} verified at {checked}\n" + "\n".join(links)
    print(message)
    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as summary:
        print(message, file=summary)
    Path("household-proof.json").write_text(json.dumps(dict(source=source, checked=checked, runs=links)))
