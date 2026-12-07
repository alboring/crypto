"""Strict JSON gate for the app research bundle (RFC 8259, no NaN / Infinity).

The Android app parses the bundle with org.json, which rejects the bare NaN
tokens that Python's json.dump writes by default.  A single NaN made the whole
research page unreadable on a real device, so the gate lives here and runs in
the research CI (python -m unittest discover -s SRC/tests -v).
"""
from __future__ import annotations

import hashlib
import json
import os
import unittest

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
REPO = os.path.abspath(os.path.join(ROOT, ".."))
RELEASE_BUNDLE = os.path.join(ROOT, "RELEASE", "app_research_bundle.json")
ASSET_BUNDLE = os.path.join(REPO, "app", "src", "main", "assets", "research_bundle.json")


def _reject_constant(name):
    raise ValueError("non-RFC 8259 constant found: " + name)


def load_strict(path: str):
    with open(path, "r", encoding="utf-8") as fh:
        text = fh.read()
    return json.loads(text, parse_constant=_reject_constant), text


class AppBundleStrictJsonTest(unittest.TestCase):
    """The shipped bundle must parse as strict JSON on every platform."""

    def test_release_bundle_has_no_nan_or_infinity(self):
        payload, _ = load_strict(RELEASE_BUNDLE)
        self.assertIsInstance(payload, dict)

    def test_asset_bundle_has_no_nan_or_infinity(self):
        payload, _ = load_strict(ASSET_BUNDLE)
        self.assertIsInstance(payload, dict)

    def test_asset_and_release_bundle_are_byte_identical(self):
        _, asset_text = load_strict(ASSET_BUNDLE)
        _, release_text = load_strict(RELEASE_BUNDLE)
        self.assertEqual(
            hashlib.sha256(asset_text.encode("utf-8")).hexdigest(),
            hashlib.sha256(release_text.encode("utf-8")).hexdigest(),
        )

    def test_bundle_keeps_the_expected_top_level_shape(self):
        payload, _ = load_strict(ASSET_BUNDLE)
        for key in ("meta", "admission", "symbols", "conditional_statistics", "versions"):
            self.assertIn(key, payload)
        self.assertTrue(payload["symbols"], "bundle carries no symbol entries")
        self.assertEqual(payload["meta"]["research_status"], "RESEARCH_OBSERVATION")


if __name__ == "__main__":
    unittest.main()