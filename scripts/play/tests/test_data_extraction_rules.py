"""Keep automatic OS backups separate from explicit user-controlled JSON exports."""
from pathlib import Path
import unittest
from xml.etree import ElementTree as ET

APP = Path(__file__).resolve().parents[3] / "app/src/main"
ANDROID = "{http://schemas.android.com/apk/res/android}"
DOMAINS = {"root", "file", "database", "sharedpref", "external", "device_root",
           "device_file", "device_database", "device_sharedpref"}


class BackupPolicyTests(unittest.TestCase):
    def test_automatic_backup_and_device_transfer_exclusions(self):
        app = ET.parse(APP / "AndroidManifest.xml").getroot().find("application")
        self.assertEqual("false", app.get(ANDROID + "allowBackup"))
        for attr, tag, targets in (
            ("fullBackupContent", "full-backup-content", ("",)),
            ("dataExtractionRules", "data-extraction-rules", ("cloud-backup", "device-transfer")),
        ):
            rule = app.get(ANDROID + attr, "")
            self.assertTrue(rule.startswith("@xml/"))
            tree = ET.parse(APP / "res" / (rule[1:] + ".xml")).getroot()
            self.assertEqual(tag, tree.tag)
            self.assertEqual([], tree.findall(".//include"))
            for target in targets:
                parent = tree.find(target) if target else tree
                self.assertIsNotNone(parent)
                self.assertEqual(DOMAINS, {e.get("domain") for e in parent.findall("exclude")
                                           if e.get("path") == "."})
