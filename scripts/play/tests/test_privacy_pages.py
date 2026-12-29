"""Offline regression tests for HomeCrew's account deletion web publishing gate."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[3]


class HomeCrewPrivacyPagesPolicyTests(unittest.TestCase):
    def test_privacy_pages_require_explicit_manual_approval(self):
        workflow = (ROOT / ".github/workflows/privacy-pages.yml").read_text(encoding="utf-8")
        self.assertIn("workflow_dispatch:", workflow)
        self.assertNotIn("\n  push:", workflow)
        self.assertIn("inputs.publish_approval == 'HOMECREW_PRIVACY_PAGES_APPROVED'", workflow)
        self.assertIn("cp docs/privacy-policy.html _site/privacy-policy.html", workflow)
        self.assertIn("cp docs/delete-account.html _site/delete-account.html", workflow)

    def test_account_deletion_page_is_actionable_and_limits_claims(self):
        deletion = (ROOT / "docs/delete-account.html").read_text(encoding="utf-8")
        policy = (ROOT / "docs/privacy-policy.html").read_text(encoding="utf-8")
        self.assertIn('mailto:asdlkj0104@gmail.com?subject=', deletion)
        self.assertIn("<h1>고루살림 계정 삭제 요청</h1>", deletion)
        self.assertIn("<h1>고루살림 개인정보처리방침</h1>", policy)
        for page in (policy, deletion):
            self.assertIn("기존 HomeCrew", page)
        self.assertIn("집 소유자가 승인", policy)
        self.assertIn("별명", policy)
        self.assertIn("Firebase Authentication", deletion)
        self.assertIn("Firebase Authentication", policy)
        self.assertIn('href="delete-account.html"', policy)
        self.assertNotIn("로그인 기능이 없습니다", policy)


    def test_live_scope_and_reciprocal_deletion_routes(self):
        policy = (ROOT / "docs/privacy-policy.html").read_text(encoding="utf-8")
        deletion = (ROOT / "docs/delete-account.html").read_text(encoding="utf-8")
        self.assertNotIn("시행 예정일", policy)
        self.assertNotIn("향후 테스트 버전", policy)
        self.assertIn("알림 권한", policy)
        self.assertIn("자동으로 전송되지 않습니다", policy)
        self.assertIn("암호화되지 않", policy)
        self.assertIn('href="privacy-policy.html"', deletion)
        self.assertIn("고루살림이 설치되어 있다면 설정 → 계정 → 계정 삭제", deletion)
        self.assertIn('id="request-by-email"', deletion)
        self.assertIn(
            '구버전 HomeCrew를 사용 중이라면 <a href="#request-by-email">이메일로 삭제를 요청해 주세요</a>',
            deletion,
        )
        self.assertIn(
            '구버전 HomeCrew를 사용 중이라면 <a href="delete-account.html#request-by-email">',
            policy,
        )
        self.assertIn("Google 계정 자체는 삭제하지 않습니다", deletion)
        self.assertIn("공동 공간", deletion)
        self.assertIn("본인 확인", deletion)
        for page in (policy, deletion):
            self.assertIn("com.hebi.homecrew", page)
            self.assertIn("hebi10", page)
            self.assertIn("JSON", page)
            self.assertIn("mailto:", page)


if __name__ == "__main__":
    unittest.main()
