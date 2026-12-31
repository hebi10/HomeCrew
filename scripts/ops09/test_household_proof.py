import contextlib
import io
import json
import os
from pathlib import Path
import re
import textwrap
import unittest
from unittest.mock import patch

from household_proof import PATHS, WORKFLOWS, verify

ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = (ROOT / ".github/workflows/settings-regression.yml").read_text(encoding="utf-8")
SELECT, VERIFY = [textwrap.dedent(part) for part in re.findall(
    r"python3 - <<'PY'[^\n]*\n(.*?)\n          PY", WORKFLOW, re.DOTALL)]


def select(*paths):
    result = io.StringIO()
    with patch.dict(os.environ, BASE_SHA="base", HEAD_SHA="head"), contextlib.redirect_stdout(result), \
            patch("subprocess.check_output", return_value="\n".join(paths)):
        exec(SELECT, {})
    return json.loads(result.getvalue().removeprefix("cases="))


class Household(unittest.TestCase):
    def test_scope_is_identical_for_all_three(self):
        for name in WORKFLOWS:
            text = (ROOT / f".github/workflows/{name}.yml").read_text()
            self.assertNotIn(" install --no-audit", text)
            for path in PATHS:
                self.assertEqual(text.count(f"- '{path}'"), 2)

    def proof(self, failed=None, missing=None, matches=True):
        def read(path):
            if "git/ref" in path:
                return {"object": {"sha": "current"}}
            for workflow, job in WORKFLOWS.items():
                if workflow + ".yml" in path:
                    return {"workflow_runs": [dict(status="completed", event="push", head_branch="main",
                         conclusion="failure" if workflow == failed else "success", html_url="link",
                         head_sha="checked", path=f".github/workflows/{workflow}.yml",
                         id=workflow, run_number=10, run_attempt=1)]}
                if workflow + "/jobs" in path:
                    jobs = [] if job == missing else [dict(name=job, status="completed", conclusion="success")]
                    return dict(total_count=len(jobs), jobs=jobs)
            raise AssertionError(path)
        return verify("owner/app", "current", read, lambda a, b: matches)

    def test_app_only_uses_verified_source(self):
        self.assertEqual(self.proof(), ("checked", ["link"] * 3))

    def test_missing_scenario_failed_rules_or_changed_contract(self):
        for kwargs in (dict(failed="firestore-security"), dict(missing="local-emulator"), dict(matches=False)):
            with self.subTest(kwargs=kwargs), self.assertRaises(RuntimeError):
                self.proof(**kwargs)

    def test_restore_and_setup_dependencies_once(self):
        base = "app/src/main/java/com/hebi/homecrew/"
        backup = base + "data/local/HomeCrewLocalBackup.kt"
        setup = base + "ui/setup/LocalHouseholdStore.kt"
        for paths in ([backup], [setup], [setup, backup]):
            labels = [c["label"] for c in select(*paths)]
            for label in ("initial-setup-recovery", "initial-backup-recovery", "legacy-initial-backup"):
                self.assertEqual(labels.count(label), 1)

    def test_shared_pages_group_but_restarts_remain_independent(self):
        prefix = "app/src/androidTest/java/com/hebi/homecrew/qa/"
        cases = select(prefix + "HomeCrewSharedPagesInstrumentedTest.kt", prefix + "HomeCrewActivityRestartTest.kt")
        self.assertEqual(len(cases), 3)
        self.assertEqual([c["label"] for c in cases if "," in c["test"]], ["shared-page-fixtures"])

    def test_only_two_isolated_room_methods_share_a_device(self):
        cases = select("app/src/main/java/com/hebi/homecrew/data/local/HomeCrewRoomRepository.kt")
        self.assertEqual([case["label"] for case in cases if "," in case["test"]], ["room-edits"])
        tests = next(c["test"] for c in cases if c["label"] == "room-edits")
        self.assertEqual(len(tests.split(",")), 2)
        with patch.dict(os.environ, TEST_CASE=tests), patch("pathlib.Path.rglob", return_value=[io.StringIO(
                '<testsuite><testcase classname="com.hebi.homecrew.data.local.HomeCrewRoomRepositoryTest" '
                'name="pastOneTimeSaveCannotDropPendingWork"/></testsuite>')]):
            with self.assertRaisesRegex(SystemExit, "editingOnSecondTurn"):
                exec(VERIFY, {})
