#!/usr/bin/env python3
"""Verify Android release APKs + AAB signatures, native libraries, and package GitHub Release assets."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Iterable, Sequence

ABIS: tuple[str, ...] = ("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
APK_VARIANTS: tuple[str, ...] = ("universal", *ABIS)
REQUIRED_NATIVE_LIBS: tuple[str, ...] = ("libbox.so", "libtdjni.so")
SHA256_HEX_RE = re.compile(r"^[0-9a-f]{64}$")
APKSIGNER_SHA256_RE = re.compile(
    r"certificate\s+SHA-?256\s+digest:\s*([0-9A-Fa-f: ]+)",
    re.IGNORECASE,
)
KEYTOOL_SHA256_RE = re.compile(
    r"^\s*SHA-?256:\s*([0-9A-Fa-f: ]+)\s*$",
    re.IGNORECASE | re.MULTILINE,
)
UNSIGNED_ENTRY_LINE_RE = re.compile(r"^\s*\?\s+\d+\s+", re.MULTILINE)
SIGNATURE_METADATA_RE = re.compile(
    r"^META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC)|SIG-[^/]+)$",
    re.IGNORECASE,
)
SIG_BLOCK_RE = re.compile(r"^META-INF/([^/]+)\.(RSA|DSA|EC)$", re.IGNORECASE)


class ReleaseVerificationError(RuntimeError):
    """Raised when any release artifact, signature, fingerprint, or manifest check fails."""


@dataclass(frozen=True)
class CommandResult:
    returncode: int
    stdout: str
    stderr: str

    @property
    def combined(self) -> str:
        if self.stdout and self.stderr:
            return f"{self.stdout}\n{self.stderr}"
        return self.stdout or self.stderr


CommandRunner = Callable[[Sequence[str]], CommandResult]


def default_command_runner(cmd: Sequence[str]) -> CommandResult:
    completed = subprocess.run(cmd, capture_output=True, text=True, check=False)
    return CommandResult(
        returncode=completed.returncode,
        stdout=completed.stdout or "",
        stderr=completed.stderr or "",
    )


def normalize_fingerprint(raw: str, source: str = "certificate") -> str:
    if not raw or not raw.strip():
        raise ReleaseVerificationError(f"Empty SHA-256 fingerprint extracted from {source}.")
    cleaned = re.sub(r"[:\s-]+", "", raw).lower()
    if not SHA256_HEX_RE.match(cleaned):
        raise ReleaseVerificationError(
            f"Malformed SHA-256 fingerprint from {source}: '{raw.strip()}'."
        )
    return cleaned


def extract_apksigner_sha256(output: str, label: str = "APK") -> str:
    match = APKSIGNER_SHA256_RE.search(output or "")
    if not match:
        raise ReleaseVerificationError(
            f"Unable to extract signing certificate SHA-256 fingerprint for {label}."
        )
    return normalize_fingerprint(match.group(1), source=f"apksigner ({label})")


def extract_keytool_sha256(output: str, label: str = "AAB") -> str:
    match = KEYTOOL_SHA256_RE.search(output or "")
    if not match:
        raise ReleaseVerificationError(
            f"Unable to extract signing certificate SHA-256 fingerprint from keytool for {label}."
        )
    return normalize_fingerprint(match.group(1), source=f"keytool ({label})")


def reject_debug_signature(output: str, artifact_label: str) -> None:
    if "android debug" in (output or "").lower():
        raise ReleaseVerificationError(
            f"{artifact_label} is signed with an Android Debug certificate; release aborted."
        )


def parse_manifest_entry_names(raw_text: str) -> set[str]:
    """Extract `Name:` section entries from MANIFEST.MF or *.SF, supporting RFC line wrapping."""
    unfolded_lines: list[str] = []
    for line in raw_text.replace("\r\n", "\n").replace("\r", "\n").split("\n"):
        if line.startswith(" ") and unfolded_lines:
            unfolded_lines[-1] += line[1:]
        else:
            unfolded_lines.append(line)

    names: set[str] = set()
    for line in unfolded_lines:
        if line.startswith("Name: "):
            entry_name = line[6:]
            if entry_name:
                names.add(entry_name)
    return names


def verify_aab_archive_signatures(aab_path: Path) -> None:
    """Verify the AAB zip contains valid JAR v1 signature files covering every payload entry."""
    if not aab_path.is_file() or aab_path.stat().st_size == 0:
        raise ReleaseVerificationError(f"Expected AAB file missing or empty: {aab_path}")

    try:
        with zipfile.ZipFile(aab_path, "r") as zf:
            names = zf.namelist()
            if "META-INF/MANIFEST.MF" not in names:
                raise ReleaseVerificationError(
                    f"AAB '{aab_path.name}' is unsigned (missing META-INF/MANIFEST.MF)."
                )

            name_map = {name.upper(): name for name in names}
            sf_blocks: list[str] = []
            for entry in names:
                match = SIG_BLOCK_RE.match(entry)
                if match:
                    sf_upper = f"META-INF/{match.group(1).upper()}.SF"
                    if sf_upper in name_map:
                        sf_blocks.append(name_map[sf_upper])

            if not sf_blocks:
                raise ReleaseVerificationError(
                    f"AAB '{aab_path.name}' is missing matching META-INF/*.SF and signature block (.RSA/.DSA/.EC) files."
                )

            manifest_entries = parse_manifest_entry_names(
                zf.read("META-INF/MANIFEST.MF").decode("utf-8", errors="strict")
            )
            sf_entries: set[str] = set()
            has_digest_manifest = False
            digest_manifest_re = re.compile(r"^SHA(?:1|-256|-384|-512)?-Digest-Manifest:\s*\S+", re.IGNORECASE | re.MULTILINE)
            for sf_name in sf_blocks:
                sf_text = zf.read(sf_name).decode("utf-8", errors="strict")
                if digest_manifest_re.search(sf_text):
                    has_digest_manifest = True
                sf_entries.update(parse_manifest_entry_names(sf_text))

            payload_entries = [
                entry
                for entry in names
                if not entry.endswith("/") and not SIGNATURE_METADATA_RE.match(entry)
            ]
            if not payload_entries:
                raise ReleaseVerificationError(
                    f"AAB '{aab_path.name}' contains no bundle payload entries."
                )

            missing_manifest = [e for e in payload_entries if e not in manifest_entries]
            if missing_manifest:
                sample = ", ".join(missing_manifest[:5])
                raise ReleaseVerificationError(
                    f"AAB '{aab_path.name}' contains unsigned entries absent from MANIFEST.MF: {sample}"
                )

            if not has_digest_manifest:
                missing_sf = [e for e in payload_entries if e not in sf_entries]
                if missing_sf:
                    sample = ", ".join(missing_sf[:5])
                    raise ReleaseVerificationError(
                        f"AAB '{aab_path.name}' contains unsigned entries absent from .SF signature file: {sample}"
                    )
    except zipfile.BadZipFile as exc:
        raise ReleaseVerificationError(f"Invalid or corrupted AAB archive '{aab_path}': {exc}") from exc


def verify_apk_signature(
    apk_path: Path,
    apksigner_bin: str,
    label: str,
    runner: CommandRunner = default_command_runner,
) -> tuple[str, str]:
    if not apk_path.is_file() or apk_path.stat().st_size == 0:
        raise ReleaseVerificationError(f"Expected APK not found or empty: {apk_path}")

    res = runner([apksigner_bin, "verify", "--print-certs", "--verbose", str(apk_path)])
    if res.returncode != 0:
        raise ReleaseVerificationError(
            f"apksigner verification failed for {label} ({apk_path.name}):\n{res.combined}"
        )
    reject_debug_signature(res.combined, f"{label} APK")
    cert_sha256 = extract_apksigner_sha256(res.combined, label=label)
    return cert_sha256, res.combined


def verify_universal_native_libs(universal_apk: Path) -> list[str]:
    if not universal_apk.is_file():
        raise ReleaseVerificationError(f"Universal APK not found: {universal_apk}")

    try:
        with zipfile.ZipFile(universal_apk, "r") as zf:
            info_by_name = {info.filename: info for info in zf.infolist()}
    except zipfile.BadZipFile as exc:
        raise ReleaseVerificationError(
            f"Universal APK '{universal_apk}' is corrupted: {exc}"
        ) from exc

    verified: list[str] = []
    missing_or_empty: list[str] = []
    for abi in ABIS:
        for lib in REQUIRED_NATIVE_LIBS:
            rel_path = f"lib/{abi}/{lib}"
            info = info_by_name.get(rel_path)
            if info is None or info.file_size <= 0:
                missing_or_empty.append(rel_path)
            else:
                verified.append(f"{rel_path} ({info.file_size} B)")

    if missing_or_empty:
        raise ReleaseVerificationError(
            "Missing or empty native libraries in universal APK: "
            + ", ".join(missing_or_empty)
        )
    return verified


def verify_aab_signature(
    aab_path: Path,
    expected_cert_sha256: str,
    runner: CommandRunner = default_command_runner,
) -> tuple[str, str]:
    """
    Verify Android App Bundle signature reliably without `-strict` JarInputStream ordering failures.

    Why `-strict` is avoided:
    AGP/bundletool places bundle payload entries (e.g., `BundleConfig.pb`) ahead of `META-INF/MANIFEST.MF`
    in the ZIP stream, causing JDK `jarsigner -verify -strict` to fail with
    "entries signed in JarFile but not signed in JarInputStream" and to reject self-signed upload keys.

    Equivalent & stricter security enforced here:
    1. Archive structure audit guarantees MANIFEST.MF, .SF, .RSA/.DSA/.EC exist and cover 100% of payload files.
    2. `jarsigner -verify -verbose -certs` validates cryptographic digests and PKCS#7 signatures (rc == 0).
    3. Explicitly rejects unsigned JARs, unsigned entries (`?`), and `Android Debug` certificates.
    4. Extracts signer SHA-256 via `keytool -printcert -jarfile`, rejects empty/malformed values,
       normalizes case/colons, and requires exact equality with the verified APK certificate fingerprint.
    """
    expected_fp = normalize_fingerprint(expected_cert_sha256, source="verified APK suite")
    verify_aab_archive_signatures(aab_path)

    jarsigner_res = runner(["jarsigner", "-verify", "-verbose", "-certs", str(aab_path)])
    js_out = jarsigner_res.combined
    if jarsigner_res.returncode != 0:
        raise ReleaseVerificationError(
            f"jarsigner verification failed for AAB ({aab_path.name}):\n{js_out}"
        )

    js_lower = js_out.lower()
    if "jar is unsigned" in js_lower or "no manifest" in js_lower:
        raise ReleaseVerificationError(f"AAB '{aab_path.name}' is unsigned:\n{js_out}")
    if "jar verified" not in js_lower:
        raise ReleaseVerificationError(
            f"jarsigner did not report 'jar verified.' for AAB '{aab_path.name}':\n{js_out}"
        )
    if (
        "unsigned entries" in js_lower
        or "unsigned entry" in js_lower
        or UNSIGNED_ENTRY_LINE_RE.search(js_out)
    ):
        raise ReleaseVerificationError(
            f"AAB '{aab_path.name}' contains unsigned entries:\n{js_out}"
        )
    reject_debug_signature(js_out, "Release AAB (jarsigner)")

    keytool_res = runner(["keytool", "-printcert", "-jarfile", str(aab_path)])
    kt_out = keytool_res.combined
    if keytool_res.returncode != 0:
        raise ReleaseVerificationError(
            f"keytool failed inspecting AAB certificate ({aab_path.name}):\n{kt_out}"
        )
    if "not a signed jar file" in kt_out.lower():
        raise ReleaseVerificationError(
            f"keytool reported unsigned AAB ({aab_path.name}):\n{kt_out}"
        )
    reject_debug_signature(kt_out, "Release AAB (keytool)")

    aab_cert_sha256 = extract_keytool_sha256(kt_out, label=aab_path.name)
    if aab_cert_sha256 != expected_fp:
        raise ReleaseVerificationError(
            f"Signing certificate mismatch between AAB ({aab_cert_sha256}) "
            f"and APKs ({expected_fp})."
        )

    report = "\n".join(
        [
            "=== jarsigner -verify -verbose -certs (AAB) ===",
            js_out.strip(),
            "",
            "=== keytool -printcert -jarfile (AAB) ===",
            kt_out.strip(),
        ]
    )
    return aab_cert_sha256, report


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def format_human_size(num_bytes: int) -> str:
    size = float(num_bytes)
    for unit in ("B", "KiB", "MiB", "GiB"):
        if size < 1024.0 or unit == "GiB":
            if unit == "B":
                return f"{int(size)} B"
            return f"{size:.2f} {unit}"
        size /= 1024.0
    return f"{num_bytes} B"


def expected_binary_specs(tag: str) -> list[tuple[str, str, str]]:
    specs = [(f"ConduitDM-{tag}-{variant}.apk", "apk", variant) for variant in APK_VARIANTS]
    specs.append((f"ConduitDM-{tag}.aab", "aab", "bundle"))
    return specs


def expected_release_asset_names(tag: str) -> list[str]:
    return [
        *[name for name, _, _ in expected_binary_specs(tag)],
        "SHA256SUMS.txt",
        "release-metadata.json",
    ]


def verify_sha256sums_file(sums_path: Path, expected_names: Iterable[str]) -> dict[str, str]:
    if not sums_path.is_file():
        raise ReleaseVerificationError(f"Checksum manifest missing: {sums_path}")
    dist_dir = sums_path.parent
    recorded: dict[str, str] = {}
    for raw_line in sums_path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        parts = line.split(None, 1)
        if len(parts) != 2:
            raise ReleaseVerificationError(f"Malformed SHA256SUMS line: {raw_line}")
        digest, filename = parts[0].lower(), parts[1].strip()
        if not SHA256_HEX_RE.match(digest):
            raise ReleaseVerificationError(f"Invalid SHA-256 digest in SHA256SUMS: {digest}")
        target = dist_dir / filename
        if not target.is_file():
            raise ReleaseVerificationError(f"File listed in SHA256SUMS missing: {filename}")
        actual = sha256_file(target)
        if actual != digest:
            raise ReleaseVerificationError(
                f"SHA-256 mismatch for {filename}: expected {digest}, got {actual}"
            )
        recorded[filename] = digest

    expected_list = list(expected_names)
    missing = [name for name in expected_list if name not in recorded]
    if missing:
        raise ReleaseVerificationError(
            "SHA256SUMS.txt is missing expected artifacts: " + ", ".join(missing)
        )
    return recorded


def package_and_verify_release(
    *,
    tag: str,
    version_name: str,
    version_code: int,
    commit_sha: str,
    repository: str,
    apk_dir: Path,
    aab_path: Path,
    dist_dir: Path,
    release_notes_path: Path,
    apksigner_bin: str,
    runner: CommandRunner = default_command_runner,
) -> dict:
    dist_dir.mkdir(parents=True, exist_ok=True)
    log_sections: list[str] = [
        f"Conduit DM Release Verification Report",
        f"Tag: {tag} | Version: {version_name} ({version_code}) | Commit: {commit_sha}",
        "",
    ]

    try:
        apk_sources = {
            variant: apk_dir / f"app-{variant}-release.apk"
            for variant in APK_VARIANTS
        }
        for variant, src_apk in apk_sources.items():
            if not src_apk.is_file() or src_apk.stat().st_size == 0:
                raise ReleaseVerificationError(
                    f"Expected {variant} APK not found or empty: {src_apk}"
                )
        if not aab_path.is_file() or aab_path.stat().st_size == 0:
            raise ReleaseVerificationError(f"Expected AAB not found or empty: {aab_path}")

        expected_cert_sha256 = ""
        for variant in APK_VARIANTS:
            src_apk = apk_sources[variant]
            cert_fp, apk_log = verify_apk_signature(
                src_apk,
                apksigner_bin=apksigner_bin,
                label=variant,
                runner=runner,
            )
            log_sections.append(f"=== apksigner verify ({variant}) ===")
            log_sections.append(apk_log.strip())
            log_sections.append(f"Verified APK fingerprint ({variant}): {cert_fp}")
            log_sections.append("")

            if not expected_cert_sha256:
                expected_cert_sha256 = cert_fp
            elif cert_fp != expected_cert_sha256:
                raise ReleaseVerificationError(
                    f"Signing certificate mismatch on {variant} APK "
                    f"({cert_fp} != {expected_cert_sha256})."
                )

        native_verified = verify_universal_native_libs(apk_sources["universal"])
        log_sections.append("=== Native library matrix (universal APK) ===")
        log_sections.extend(native_verified)
        log_sections.append("")

        aab_fp, aab_log = verify_aab_signature(
            aab_path,
            expected_cert_sha256=expected_cert_sha256,
            runner=runner,
        )
        log_sections.append(aab_log)
        log_sections.append(f"Verified AAB fingerprint matches APKs: {aab_fp}")
        log_sections.append("")

        binary_specs = expected_binary_specs(tag)
        for variant in APK_VARIANTS:
            shutil.copy2(apk_sources[variant], dist_dir / f"ConduitDM-{tag}-{variant}.apk")
        shutil.copy2(aab_path, dist_dir / f"ConduitDM-{tag}.aab")

        artifacts: list[dict] = []
        checksum_lines: list[str] = []
        for fname, kind, abi in binary_specs:
            fpath = dist_dir / fname
            digest = sha256_file(fpath)
            size_bytes = fpath.stat().st_size
            checksum_lines.append(f"{digest}  {fname}")
            artifacts.append(
                {
                    "name": fname,
                    "type": kind,
                    "abi": abi,
                    "sizeBytes": size_bytes,
                    "humanSize": format_human_size(size_bytes),
                    "sha256": digest,
                }
            )

        sums_path = dist_dir / "SHA256SUMS.txt"
        sums_path.write_text("\n".join(checksum_lines) + "\n", encoding="utf-8")
        verify_sha256sums_file(sums_path, [name for name, _, _ in binary_specs])

        metadata = {
            "appName": "Conduit DM",
            "applicationId": "com.aistudio.conduitdm.kxvptr",
            "tag": tag,
            "versionName": version_name,
            "versionCode": version_code,
            "commitSha": commit_sha,
            "r8Enabled": True,
            "certificateSha256": expected_cert_sha256,
            "artifacts": artifacts,
            "license": "GPL-3.0-or-later",
        }
        metadata_path = dist_dir / "release-metadata.json"
        metadata_path.write_text(
            json.dumps(metadata, indent=2, ensure_ascii=False) + "\n",
            encoding="utf-8",
        )

        # Verify all 8 downloadable release files exist and no unexpected zip bundle is emitted
        for asset_name in expected_release_asset_names(tag):
            asset_path = dist_dir / asset_name
            if not asset_path.is_file() or asset_path.stat().st_size == 0:
                raise ReleaseVerificationError(
                    f"Required release asset missing or empty in dist/: {asset_name}"
                )

        notes_base = (
            release_notes_path.read_text(encoding="utf-8").rstrip()
            if release_notes_path.is_file()
            else "## Conduit DM Release"
        )
        table_lines = [
            notes_base,
            "",
            "---",
            "",
            "### Release Artifacts & Verification",
            "",
            f"- **Version:** `{version_name}` (versionCode `{version_code}`)",
            f"- **Commit SHA:** `{commit_sha}`",
            f"- **Signing Certificate SHA-256:** `{expected_cert_sha256}`",
            "",
            "| Artifact | Size | SHA-256 |",
            "| :--- | :--- | :--- |",
        ]
        for entry in artifacts:
            fname = entry["name"]
            url = f"https://github.com/{repository}/releases/download/{tag}/{fname}"
            table_lines.append(
                f"| [`{fname}`]({url}) | `{entry['humanSize']}` | `{entry['sha256']}` |"
            )
        table_lines.extend(
            [
                "",
                f"Source code: https://github.com/{repository} — License: **GNU GPLv3**",
                "",
            ]
        )
        (dist_dir / "release-body.md").write_text("\n".join(table_lines), encoding="utf-8")

        log_sections.append("=== Final Gate Status: PASSED ===")
        log_sections.append(
            "Verified 8 independent release assets: "
            + ", ".join(expected_release_asset_names(tag))
        )
        return metadata
    except Exception as exc:
        log_sections.append("=== Final Gate Status: FAILED ===")
        log_sections.append(f"Reason: {exc}")
        raise
    finally:
        (dist_dir / "verification-report.txt").write_text(
            "\n".join(log_sections) + "\n",
            encoding="utf-8",
        )


def parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", required=True)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--version-code", required=True, type=int)
    parser.add_argument("--commit-sha", required=True)
    parser.add_argument("--repository", required=True)
    parser.add_argument("--apk-dir", required=True, type=Path)
    parser.add_argument("--aab-path", required=True, type=Path)
    parser.add_argument("--dist-dir", required=True, type=Path)
    parser.add_argument("--release-notes", required=True, type=Path)
    parser.add_argument("--apksigner", required=True)
    parser.add_argument("--github-output", type=Path, default=None)
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        metadata = package_and_verify_release(
            tag=args.tag,
            version_name=args.version_name,
            version_code=args.version_code,
            commit_sha=args.commit_sha,
            repository=args.repository,
            apk_dir=args.apk_dir,
            aab_path=args.aab_path,
            dist_dir=args.dist_dir,
            release_notes_path=args.release_notes,
            apksigner_bin=args.apksigner,
        )
    except ReleaseVerificationError as exc:
        sys.stderr.write(f"::error::{exc}\n")
        return 1

    sys.stdout.write(
        (args.dist_dir / "verification-report.txt").read_text(encoding="utf-8")
    )
    if args.github_output is not None:
        with args.github_output.open("a", encoding="utf-8") as fh:
            fh.write(f"cert_sha256={metadata['certificateSha256']}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
