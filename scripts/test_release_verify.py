#!/usr/bin/env python3
"""Unit and integration tests for Conduit DM release verification and workflow assets."""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import release_verify as rv  # noqa: E402


def create_keystore(directory: Path, name: str, dname: str) -> tuple[Path, str]:
    ks_path = directory / f"{name}.p12"
    subprocess.run(
        [
            "keytool",
            "-genkeypair",
            "-keystore",
            str(ks_path),
            "-storetype",
            "PKCS12",
            "-storepass",
            "testpass",
            "-keypass",
            "testpass",
            "-alias",
            "upload",
            "-keyalg",
            "RSA",
            "-keysize",
            "2048",
            "-validity",
            "30",
            "-dname",
            dname,
        ],
        check=True,
        capture_output=True,
        text=True,
    )
    list_out = subprocess.run(
        [
            "keytool",
            "-list",
            "-v",
            "-keystore",
            str(ks_path),
            "-storepass",
            "testpass",
            "-alias",
            "upload",
        ],
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    fp = rv.extract_keytool_sha256(list_out, label=name)
    return ks_path, fp


def create_signed_aab(directory: Path, filename: str, ks_path: Path, reorder_bundle_first: bool = True) -> Path:
    aab_path = directory / filename
    with zipfile.ZipFile(aab_path, "w") as zf:
        zf.writestr("BundleConfig.pb", b"bundle-config-proto-bytes")
        zf.writestr("base/manifest/AndroidManifest.xml", b"manifest-binary-xml")
        zf.writestr("base/dex/classes.dex", b"dex-payload")
        zf.writestr("META-INF/com/android/build/gradle/app-metadata.properties", b"appMetadataVersion=1.1")

    subprocess.run(
        [
            "jarsigner",
            "-keystore",
            str(ks_path),
            "-storepass",
            "testpass",
            "-keypass",
            "testpass",
            str(aab_path),
            "upload",
        ],
        check=True,
        capture_output=True,
        text=True,
    )

    if reorder_bundle_first:
        reordered_path = directory / f"reordered_{filename}"
        with zipfile.ZipFile(aab_path, "r") as zin, zipfile.ZipFile(reordered_path, "w") as zout:
            names = zin.namelist()
            ordered = [n for n in names if not n.startswith("META-INF/")] + [
                n for n in names if n.startswith("META-INF/")
            ]
            for entry in ordered:
                zout.writestr(entry, zin.read(entry))
        reordered_path.replace(aab_path)

    return aab_path


def create_fake_apk(path: Path, universal: bool = False, drop_native_lib: str | None = None) -> None:
    with zipfile.ZipFile(path, "w") as zf:
        zf.writestr("AndroidManifest.xml", b"apk-manifest")
        zf.writestr("classes.dex", b"apk-dex")
        if universal:
            for abi in rv.ABIS:
                for lib in rv.REQUIRED_NATIVE_LIBS:
                    rel = f"lib/{abi}/{lib}"
                    if rel != drop_native_lib:
                        zf.writestr(rel, f"elf-{abi}-{lib}".encode("utf-8"))


class ReleaseVerificationTests(unittest.TestCase):
    def test_valid_reordered_aab_passes_even_when_strict_stream_check_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            ks_path, fp_lower = create_keystore(tmp_dir, "release", "CN=Conduit Release,O=ConduitDM,C=US")
            aab_path = create_signed_aab(tmp_dir, "app-release.aab", ks_path, reorder_bundle_first=True)

            # Confirm the synthetic AAB reproduces the exact -strict JarInputStream error
            strict_res = subprocess.run(
                ["jarsigner", "-verify", "-strict", str(aab_path)],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(0, strict_res.returncode)
            self.assertIn("JarInputStream", strict_res.stdout)

            # Confirm our AAB verifier succeeds and matches formatted/uppercase colon fingerprint too
            colon_upper_fp = ":".join(fp_lower[i : i + 2].upper() for i in range(0, len(fp_lower), 2))
            verified_fp, log = rv.verify_aab_signature(aab_path, expected_cert_sha256=colon_upper_fp)
            self.assertEqual(fp_lower, verified_fp)
            self.assertIn("jar verified", log.lower())

    def test_empty_or_missing_aab_fingerprint_fails_loudly(self) -> None:
        with self.assertRaises(rv.ReleaseVerificationError):
            rv.extract_keytool_sha256("Owner: CN=Release\nSHA1: AA:BB\n", label="empty-sha256")

        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            ks_path, fp = create_keystore(tmp_dir, "release", "CN=Conduit Release,O=ConduitDM,C=US")
            aab_path = create_signed_aab(tmp_dir, "app-release.aab", ks_path)

            def runner_with_missing_sha256(cmd: list[str] | tuple[str, ...]) -> rv.CommandResult:
                if cmd[0] == "keytool":
                    return rv.CommandResult(returncode=0, stdout="Signer #1:\nOwner: CN=Conduit Release\n", stderr="")
                return rv.default_command_runner(cmd)

            with self.assertRaises(rv.ReleaseVerificationError) as ctx:
                rv.verify_aab_signature(aab_path, expected_cert_sha256=fp, runner=runner_with_missing_sha256)
            self.assertIn("Unable to extract", str(ctx.exception))

    def test_mismatched_aab_and_apk_certificate_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            _, apk_fp = create_keystore(tmp_dir, "apk_key", "CN=APK Signer,O=ConduitDM,C=US")
            aab_ks, _ = create_keystore(tmp_dir, "aab_key", "CN=Other Signer,O=ConduitDM,C=US")
            aab_path = create_signed_aab(tmp_dir, "app-release.aab", aab_ks)

            with self.assertRaises(rv.ReleaseVerificationError) as ctx:
                rv.verify_aab_signature(aab_path, expected_cert_sha256=apk_fp)
            self.assertIn("mismatch", str(ctx.exception).lower())

    def test_debug_certificate_on_aab_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            dbg_ks, dbg_fp = create_keystore(tmp_dir, "debug", "CN=Android Debug,O=Android,C=US")
            aab_path = create_signed_aab(tmp_dir, "debug-release.aab", dbg_ks)

            with self.assertRaises(rv.ReleaseVerificationError) as ctx:
                rv.verify_aab_signature(aab_path, expected_cert_sha256=dbg_fp)
            self.assertIn("Android Debug", str(ctx.exception))

    def test_unsigned_partially_signed_tampered_and_corrupted_aab_fail(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            ks_path, fp = create_keystore(tmp_dir, "release", "CN=Conduit Release,O=ConduitDM,C=US")

            # 1. Unsigned zip
            unsigned = tmp_dir / "unsigned.aab"
            with zipfile.ZipFile(unsigned, "w") as zf:
                zf.writestr("BundleConfig.pb", b"unsigned-payload")
            with self.assertRaises(rv.ReleaseVerificationError):
                rv.verify_aab_signature(unsigned, expected_cert_sha256=fp)

            # 2. Signed then injected with unsigned entry
            partial = create_signed_aab(tmp_dir, "partial.aab", ks_path, reorder_bundle_first=False)
            with zipfile.ZipFile(partial, "a") as zf:
                zf.writestr("base/dex/injected.dex", b"evil")
            with self.assertRaises(rv.ReleaseVerificationError):
                rv.verify_aab_signature(partial, expected_cert_sha256=fp)

            # 3. Signed then payload modified (tampered)
            tampered_src = create_signed_aab(tmp_dir, "tamper_src.aab", ks_path, reorder_bundle_first=False)
            tampered = tmp_dir / "tampered.aab"
            with zipfile.ZipFile(tampered_src, "r") as zin, zipfile.ZipFile(tampered, "w") as zout:
                for entry in zin.namelist():
                    data = b"modified-bytes" if entry == "BundleConfig.pb" else zin.read(entry)
                    zout.writestr(entry, data)
            with self.assertRaises(rv.ReleaseVerificationError):
                rv.verify_aab_signature(tampered, expected_cert_sha256=fp)

            # 4. Corrupted non-zip bytes
            corrupted = tmp_dir / "corrupted.aab"
            corrupted.write_bytes(b"not-a-zip-archive")
            with self.assertRaises(rv.ReleaseVerificationError):
                rv.verify_aab_signature(corrupted, expected_cert_sha256=fp)

    def test_package_and_verify_release_produces_all_eight_assets_and_fails_on_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            ks_path, fp = create_keystore(tmp_dir, "release", "CN=Conduit Release,O=ConduitDM,C=US")
            apk_dir = tmp_dir / "apk_release"
            apk_dir.mkdir()
            for variant in rv.APK_VARIANTS:
                create_fake_apk(apk_dir / f"app-{variant}-release.apk", universal=(variant == "universal"))
            aab_path = create_signed_aab(tmp_dir, "app-release.aab", ks_path, reorder_bundle_first=True)
            notes = tmp_dir / "RELEASE_NOTES.md"
            notes.write_text("## Release Notes\n", encoding="utf-8")

            def hybrid_runner(cmd: list[str] | tuple[str, ...]) -> rv.CommandResult:
                if Path(cmd[0]).name == "apksigner":
                    return rv.CommandResult(
                        returncode=0,
                        stdout=(
                            "Verifies\n"
                            "Signer #1 certificate DN: CN=Conduit Release, O=ConduitDM, C=US\n"
                            f"Signer #1 certificate SHA-256 digest: {fp}\n"
                        ),
                        stderr="",
                    )
                return rv.default_command_runner(cmd)

            dist_dir = tmp_dir / "dist"
            tag = "v0.9.0-rc.1"
            metadata = rv.package_and_verify_release(
                tag=tag,
                version_name="0.9.0-rc.1",
                version_code=9,
                commit_sha="0123456789abcdef",
                repository="owner/conduit",
                apk_dir=apk_dir,
                aab_path=aab_path,
                dist_dir=dist_dir,
                release_notes_path=notes,
                apksigner_bin="apksigner",
                runner=hybrid_runner,
            )

            expected_assets = rv.expected_release_asset_names(tag)
            self.assertEqual(8, len(expected_assets))
            for asset in expected_assets:
                self.assertTrue((dist_dir / asset).is_file(), f"Missing asset {asset}")
            self.assertEqual([], list(dist_dir.glob("*.zip")))

            saved_meta = json.loads((dist_dir / "release-metadata.json").read_text(encoding="utf-8"))
            self.assertEqual(fp, saved_meta["certificateSha256"])
            self.assertEqual(6, len(metadata["artifacts"]))
            self.assertEqual(
                [
                    "ConduitDM-v0.9.0-rc.1-universal.apk",
                    "ConduitDM-v0.9.0-rc.1-arm64-v8a.apk",
                    "ConduitDM-v0.9.0-rc.1-armeabi-v7a.apk",
                    "ConduitDM-v0.9.0-rc.1-x86_64.apk",
                    "ConduitDM-v0.9.0-rc.1-x86.apk",
                    "ConduitDM-v0.9.0-rc.1.aab",
                ],
                [item["name"] for item in saved_meta["artifacts"]],
            )
            verified_sums = rv.verify_sha256sums_file(
                dist_dir / "SHA256SUMS.txt",
                [item["name"] for item in saved_meta["artifacts"]],
            )
            self.assertEqual(6, len(verified_sums))
            self.assertIn("Final Gate Status: PASSED", (dist_dir / "verification-report.txt").read_text(encoding="utf-8"))

            # Missing an ABI APK must fail cleanly and record failure diagnostics
            (apk_dir / "app-x86-release.apk").unlink()
            fail_dist = tmp_dir / "dist_missing_apk"
            with self.assertRaises(rv.ReleaseVerificationError):
                rv.package_and_verify_release(
                    tag=tag,
                    version_name="0.9.0-rc.1",
                    version_code=9,
                    commit_sha="0123456789abcdef",
                    repository="owner/conduit",
                    apk_dir=apk_dir,
                    aab_path=aab_path,
                    dist_dir=fail_dist,
                    release_notes_path=notes,
                    apksigner_bin="apksigner",
                    runner=hybrid_runner,
                )
            self.assertIn("Final Gate Status: FAILED", (fail_dist / "verification-report.txt").read_text(encoding="utf-8"))

            # Missing native library inside universal APK must fail cleanly
            create_fake_apk(apk_dir / "app-x86-release.apk", universal=False)
            create_fake_apk(
                apk_dir / "app-universal-release.apk",
                universal=True,
                drop_native_lib="lib/arm64-v8a/libtdjni.so",
            )
            with self.assertRaises(rv.ReleaseVerificationError) as native_ctx:
                rv.package_and_verify_release(
                    tag=tag,
                    version_name="0.9.0-rc.1",
                    version_code=9,
                    commit_sha="0123456789abcdef",
                    repository="owner/conduit",
                    apk_dir=apk_dir,
                    aab_path=aab_path,
                    dist_dir=tmp_dir / "dist_missing_native",
                    release_notes_path=notes,
                    apksigner_bin="apksigner",
                    runner=hybrid_runner,
                )
            self.assertIn("lib/arm64-v8a/libtdjni.so", str(native_ctx.exception))

    def test_release_workflow_publishes_eight_individual_assets_and_diagnostic_artifacts_only(self) -> None:
        workflow_path = REPO_ROOT / ".github" / "workflows" / "release.yml"
        workflow = workflow_path.read_text(encoding="utf-8")

        # Must NOT use the broken -strict flag
        self.assertNotIn("jarsigner -verify -strict", workflow)
        # Must call tested verification script and run its unit tests
        self.assertIn("python3 scripts/release_verify.py", workflow)
        self.assertIn('python3 -m unittest discover -s scripts -p "test_*.py" -v', workflow)

        # Must NOT upload dist/ wholesale or use compression-level: 0 in release.yml
        self.assertNotIn("compression-level: 0", workflow)
        self.assertIsNone(re.search(r"^\s*path:\s*dist/?\s*$", workflow, re.MULTILINE))

        # Publish step must list all 8 individual assets (never a zip)
        publish_match = re.search(
            r"- name: Publish to GitHub Releases(?P<body>.*?)(?=\n\s+- name:|\Z)",
            workflow,
            re.DOTALL,
        )
        self.assertIsNotNone(publish_match)
        publish_block = publish_match.group("body")
        self.assertNotIn("if: always()", publish_block)
        self.assertNotIn(".zip", publish_block.lower())

        expected_entries = [
            "dist/ConduitDM-${{ needs.verify.outputs.release_tag }}-universal.apk",
            "dist/ConduitDM-${{ needs.verify.outputs.release_tag }}-arm64-v8a.apk",
            "dist/ConduitDM-${{ needs.verify.outputs.release_tag }}-armeabi-v7a.apk",
            "dist/ConduitDM-${{ needs.verify.outputs.release_tag }}-x86_64.apk",
            "dist/ConduitDM-${{ needs.verify.outputs.release_tag }}-x86.apk",
            "dist/ConduitDM-${{ needs.verify.outputs.release_tag }}.aab",
            "dist/SHA256SUMS.txt",
            "dist/release-metadata.json",
        ]
        for entry in expected_entries:
            self.assertIn(entry, publish_block)

        # Release diagnostics artifact must NOT include APK or AAB binaries
        diag_match = re.search(
            r"- name: Upload release diagnostics artifact(?P<body>.*?)(?=\n\s+- name:|\Z)",
            workflow,
            re.DOTALL,
        )
        self.assertIsNotNone(diag_match)
        diag_block = diag_match.group("body")
        self.assertIn("dist/SHA256SUMS.txt", diag_block)
        self.assertIn("dist/release-metadata.json", diag_block)
        self.assertIn("dist/verification-report.txt", diag_block)
        self.assertNotIn(".apk", diag_block)
        self.assertNotIn(".aab", diag_block)


if __name__ == "__main__":
    unittest.main()
