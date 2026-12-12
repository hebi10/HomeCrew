"""Build an isolated debug APK and verify the exact Android OAuth signing certificate."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
CONFIG = ROOT / "app/google-services.json"
APK = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
PACKAGE = "com.hebi.homecrew.friends"
DEMO = "demo-homecrew-friends-qa"


def validate_client(config, expected):
    if not re.fullmatch(r"[a-z][a-z0-9-]{4,29}", expected) or expected == "homecrew-1b14b":
        raise ValueError
    project = config["project_info"]
    if project["project_id"] != expected:
        raise ValueError
    client, = [item for item in config["client"]
               if item["client_info"]["android_client_info"]["package_name"] == PACKAGE]
    if client["client_info"]["mobilesdk_app_id"].split(":")[1:3] != [project["project_number"], "android"]:
        raise ValueError
    oauth = client["oauth_client"]
    if not any(item.get("current_key") for item in client["api_key"]) or not any(
            item.get("client_type") == 3 and item.get("client_id") for item in oauth):
        raise ValueError
    hashes = {item["android_info"]["certificate_hash"].lower().replace(":", "")
              for item in oauth if item.get("client_type") == 1 and item.get("client_id")
              and item["android_info"]["package_name"] == PACKAGE}
    if not hashes or any(not re.fullmatch("[0-9a-f]{40}", value) for value in hashes):
        raise ValueError
    return hashes


def certificate(tools):
    output = subprocess.check_output(
        [tools / "apksigner", "verify", "--print-certs", APK], text=True)
    digest, = re.findall(r"certificate SHA-1 digest: ([a-f0-9]{40})", output)
    return digest


def fixture(digest):
    # The local-only CI runner has no real Firebase configuration. This APK is never distributed.
    return {"project_info": {"project_number": "123456789000", "project_id": DEMO}, "client": [{
        "client_info": {"android_client_info": {"package_name": PACKAGE},
                        "mobilesdk_app_id": "1:123456789000:android:0000000000000000"},
        "oauth_client": [{"client_type": 3, "client_id": "fixture-web.invalid"},
                         {"client_type": 1, "client_id": "fixture-android.invalid",
                          "android_info": {"package_name": PACKAGE, "certificate_hash": digest}}],
        "api_key": [{"current_key": "fixture-only"}]
    }]}


def build(project, tools):
    hashes = validate_client(json.loads(CONFIG.read_text(encoding="utf-8-sig")), project)
    subprocess.run([str(ROOT / "gradlew"), "--no-daemon", ":app:assembleDebug",
                    "-PhomecrewFriendsTest=true", "-PhomecrewSharedHouseholdsPreview=true",
                    "-PhomecrewSharedHouseholdsPreviewProject=" + project], cwd=ROOT, check=True)
    manifest = subprocess.check_output([tools / "aapt", "dump", "badging", APK], text=True)
    if f"package: name='{PACKAGE}'" not in manifest or "application-label:'HomeCrew Friends'" not in manifest:
        raise ValueError
    if certificate(tools) not in hashes:
        raise ValueError
    print("Friends QA package, label and signing certificate match. Online sign-in remains unverified.")


def main():
    parser = argparse.ArgumentParser()
    args = parser.add_mutually_exclusive_group(required=True)
    args.add_argument("--project")
    args.add_argument("--ci-fixture", action="store_true")
    options = parser.parse_args()
    tools = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"]) / "build-tools/35.0.0"
    if options.ci_fixture:
        if os.environ.get("GITHUB_ACTIONS") != "true" or CONFIG.exists() or CONFIG.is_symlink():
            raise ValueError
        mock = fixture(certificate(tools))
        with CONFIG.open("x", encoding="utf-8") as stream:
            json.dump(mock, stream)
        try:
            build(DEMO, tools)
        finally:
            CONFIG.unlink()
    else:
        if options.project.startswith("demo-"):
            raise ValueError
        build(options.project, tools)
        print("Validated test APK", APK.relative_to(ROOT), "SHA-256", hashlib.sha256(APK.read_bytes()).hexdigest())


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, AttributeError, TypeError, OSError, subprocess.CalledProcessError):
        sys.exit("Friends QA failed. Check the test project, OAuth clients, debug SHA-1, SDK and APK. Do not install.")
