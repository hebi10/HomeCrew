import unittest
import friends_apk as qa


class FriendsBuildTests(unittest.TestCase):
    def setUp(self):
        self.data = qa.fixture("a" * 40)
        self.client = self.data["client"][0]

    def test_separate_package_and_signer(self):
        self.assertEqual({"a" * 40}, qa.validate_client(self.data, qa.DEMO))

    def test_production_and_mismatched_project_rejected(self):
        self.data["project_info"]["project_id"] = "homecrew-1b14b"
        for target in ("homecrew-1b14b", qa.DEMO):
            with self.assertRaises(ValueError):
                qa.validate_client(self.data, target)

    def test_incorrect_android_package_rejected(self):
        self.client["client_info"]["android_client_info"]["package_name"] = "com.hebi.homecrew"
        with self.assertRaises(ValueError):
            qa.validate_client(self.data, qa.DEMO)

    def test_missing_oauth_or_unregistered_signing_certificate_rejected(self):
        web, android = self.client["oauth_client"]
        for invalid in ([android], [web], [web, dict(android, android_info={
                "package_name": qa.PACKAGE, "certificate_hash": "invalid"})]):
            self.client["oauth_client"] = invalid
            with self.assertRaises(ValueError):
                qa.validate_client(self.data, qa.DEMO)
