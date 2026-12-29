import unittest
from unittest.mock import patch
import friends_apk as qa


class SyntheticBuildTests(unittest.TestCase):
    def setUp(self):
        self.data = qa.fixture("a" * 40)
        self.client = self.data["client"][0]

    def test_single_package_and_signer(self):
        self.assertEqual("com.hebi.homecrew", qa.PACKAGE)
        self.assertEqual("demo-homecrew-shared-ci", qa.DEMO)
        self.assertEqual({"a" * 40}, qa.validate_client(self.data))

    def test_production_and_unrelated_projects_rejected(self):
        for target in ("homecrew-1b14b", "homecrew-friends", "demo-unknown"):
            self.data["project_info"]["project_id"] = target
            with self.subTest(target=target), self.assertRaises(ValueError):
                qa.validate_client(self.data)

    def test_incorrect_android_package_and_duplicate_clients_rejected(self):
        self.client["client_info"]["android_client_info"]["package_name"] = "com.hebi.homecrew.friends"
        with self.assertRaises(ValueError):
            qa.validate_client(self.data)
        self.data["client"].append(qa.fixture("a" * 40)["client"][0])
        with self.assertRaises(ValueError):
            qa.validate_client(self.data)

    def test_missing_oauth_or_unregistered_signing_certificate_rejected(self):
        web, android = self.client["oauth_client"]
        for invalid in ([android], [web], [web, dict(android, android_info={
                "package_name": qa.PACKAGE, "certificate_hash": "invalid"})]):
            self.client["oauth_client"] = invalid
            with self.assertRaises(ValueError):
                qa.validate_client(self.data)

    def test_wrong_project_number_and_nonfixture_key_rejected(self):
        self.data["project_info"]["project_number"] = "900"
        with self.assertRaises(ValueError):
            qa.validate_client(self.data)
        other = qa.fixture("a" * 40)
        other["client"][0]["api_key"][0]["current_key"] = "different"
        with self.assertRaises(ValueError):
            qa.validate_client(other)

    def test_no_real_project_cli_or_non_pr_execution(self):
        with patch.object(qa.sys, "argv", ["qa", "--project", "homecrew-1b14b"]), \
                patch.object(qa.sys, "stderr"), self.assertRaises(SystemExit):
            qa.main()
        for env in ({}, {"GITHUB_ACTIONS": "true", "GITHUB_EVENT_NAME": "push"}):
            with patch.object(qa.sys, "argv", ["qa", "--ci-fixture"]), \
                    patch.dict(qa.os.environ, env, clear=True), self.assertRaises(ValueError):
                qa.main()

    def test_apk_resource_must_disable_cloud_in_every_configuration(self):
        row = ("  resource 0x7f050001 com.hebi.homecrew:bool/homecrew_shared_households_preview: "
               "t=0x12 d=0x00000000 (s=0x0008 r=0x00)\n")
        qa.assert_sharing_disabled(row)
        for invalid in ("", row.replace("t=0x12", "t=0x10"), row + row.replace("00000000", "ffffffff")):
            with self.assertRaises(ValueError):
                qa.assert_sharing_disabled(invalid)
