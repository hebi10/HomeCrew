"""CI-only synthetic debug APK check. Keep this path for the existing Android workflow."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
CONFIG = ROOT / "app/google-services.json"
APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
PACKAGE = "com.hebi.homecrew"
DEMO = "demo-homecrew-shared-ci"


def fixture(digest):
    # Synthetic values only. This APK is not installed or uploaded.
    return {"project_info": {"project_number": "123456789000", "project_id": DEMO}, "client": [{
        "client_info": {"android_client_info": {"package_name": PACKAGE},
                        "mobilesdk_app_id": "1:123456789000:android:0000000000000000"},
        "oauth_client": [{"client_type": 3, "client_id": "123456789000-fixtureweb.apps.googleusercontent.com"},
                         {"client_type": 1, "client_id": "123456789000-fixtureandroid.apps.googleusercontent.com",
                          "android_info": {"package_name": PACKAGE, "certificate_hash": digest}}],
        "api_key": [{"current_key": "fixture-only"}]
    }]}


def validate_client(config):
    # Reject any real project or credentials, extra clients, package substitution
    # and missing Android/Web OAuth entries. Only the local debug signer varies.
    client, = config["client"]
    digest, = [item["android_info"]["certificate_hash"] for item in client["oauth_client"]
               if item.get("client_type") == 1]
    if not re.fullmatch("[0-9a-f]{40}", digest) or config != fixture(digest):
        raise ValueError
    return {digest}


def certificate(tools):
    output = subprocess.check_output(
        [tools / "apksigner", "verify", "--print-certs", APK], text=True)
    digest, = re.findall(r"certificate SHA-1 digest: ([a-f0-9]{40})", output)
    return digest


def assert_sharing_disabled(resources):
    # aapt prints one typed resource per configuration. Reject missing, non-boolean,
    # aliased or enabled values, even when the default configuration is disabled.
    rows = re.findall(r"(?m)^[ \t]*resource\s+0x[0-9a-fA-F]+\s+"
                      r"(?:[\w.]+:)?bool/homecrew_shared_households_preview:\s*([^\n]*)", resources)
    if not rows or any(not re.match(r"t=0x12\s+d=0x0+\b", row) for row in rows):
        raise ValueError


def build(tools, signer):
    hashes = validate_client(json.loads(CONFIG.read_text(encoding="utf-8")))
    if signer not in hashes:
        raise ValueError
    subprocess.run([str(ROOT / "gradlew"), "--no-daemon", ":app:assembleDebug"], cwd=ROOT, check=True)
    manifest = subprocess.check_output([tools / "aapt", "dump", "badging", APK], text=True)
    if f"package: name='{PACKAGE}'" not in manifest or "application-label:'고루살림'" not in manifest:
        raise ValueError
    if certificate(tools) != signer:
        raise ValueError
    assert_sharing_disabled(subprocess.check_output([tools / "aapt", "dump", "resources", APK], text=True))
    print("Synthetic debug APK verified. Package, label and signing certificate match. Sharing is disabled.")


def main():
    parser = argparse.ArgumentParser(allow_abbrev=False)
    parser.add_argument("--ci-fixture", action="store_true", required=True)
    parser.parse_args()
    if os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("GITHUB_EVENT_NAME") != "pull_request":
        raise ValueError
    if CONFIG.exists() or CONFIG.is_symlink() or os.environ.get("HOMECREW_GOOGLE_SERVICES_JSON_BASE64"):
        raise ValueError
    tools = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"]) / "build-tools/35.0.0"
    signer = certificate(tools)
    mock = fixture(signer)
    with CONFIG.open("x", encoding="utf-8") as stream:
        json.dump(mock, stream)
    try:
        build(tools, signer)
    finally:
        # Never unlink a replacement or an existing developer/service configuration.
        if CONFIG.is_symlink() or CONFIG.read_text(encoding="utf-8") != json.dumps(mock):
            raise ValueError
        CONFIG.unlink()


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, AttributeError, TypeError, OSError, subprocess.CalledProcessError):
        sys.exit("Synthetic Android QA failed. Check the fixture, signer, label and disabled sharing.")
