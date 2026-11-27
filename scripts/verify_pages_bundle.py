#!/usr/bin/env python3
"""Verify a signed Pages bundle and copy the published files to a fresh directory."""
import argparse
import base64
import hashlib
import json
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

from release_manifest import ABIS, PACKAGE, read_apk

MANIFEST = "alink-update.json"
SOURCE = "ALink-VPN-sources.tar.gz"
MAX_ENVELOPE_BYTES = 256 * 1024


def bundle_file(bundle, name):
    path = bundle / name
    if path.is_symlink() or not path.is_file():
        raise ValueError(f"missing regular file: {name}")
    return path


def verified_manifest(path, public_key):
    if path.stat().st_size > MAX_ENVELOPE_BYTES:
        raise ValueError("update manifest exceeds the Android limit")
    envelope = json.loads(path.read_bytes())
    payload = base64.b64decode(envelope["payload"], validate=True)
    signature = base64.b64decode(envelope["signature"], validate=True)
    der = base64.b64decode(public_key.read_text().strip(), validate=True)
    with tempfile.TemporaryDirectory() as directory:
        key_file = Path(directory) / "manifest-key.der"
        sig_file = Path(directory) / "manifest-signature.der"
        key_file.write_bytes(der)
        sig_file.write_bytes(signature)
        subprocess.run(
            ["openssl", "dgst", "-sha256", "-verify", str(key_file), "-keyform", "DER",
             "-signature", str(sig_file)],
            input=payload, check=True,
        )
    return json.loads(payload)


def verify_bundle(bundle, tools, signer, public_key, base_url, version):
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("expected a stable version name")
    manifest_path = bundle_file(bundle, MANIFEST)
    manifest = verified_manifest(manifest_path, public_key)
    version_code = manifest["versionCode"]
    min_sdk = manifest["minSdk"]
    if (manifest["schema"] != 1 or manifest["packageName"] != PACKAGE
            or manifest["versionName"] != version or type(version_code) is not int
            or not 0 < version_code <= 2_147_483_647 or type(min_sdk) is not int
            or min_sdk < 26 or not isinstance(manifest["changelog"], str)):
        raise ValueError("unexpected signed release metadata")

    assets = manifest["assets"]
    if set(assets) != set(ABIS):
        raise ValueError("expected one APK per supported ABI")
    files = [manifest_path]
    checksums = []
    for abi in ABIS:
        entry = assets[abi]
        name = f"ALink-VPN-v{version}-{abi}.apk"
        path = bundle_file(bundle, name)
        metadata, actual_abi, digest = read_apk(path, tools, signer)
        if metadata != (version_code, version, min_sdk) or actual_abi != abi:
            raise ValueError(f"APK metadata mismatch: {name}")
        if (entry["name"] != name or entry["url"] != f"{base_url.rstrip('/')}/{name}"
                or entry["size"] != path.stat().st_size or not 0 < entry["size"] <= 250_000_000
                or entry["sha256"] != digest):
            raise ValueError(f"signed asset mismatch: {name}")
        files.append(path)
        checksums.append(f"{digest}  {name}")

    source = bundle_file(bundle, SOURCE)
    with source.open("rb") as stream:
        source_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    if manifest["source"] != {"name": SOURCE, "size": source.stat().st_size, "sha256": source_hash}:
        raise ValueError("source archive does not match signed metadata")
    files.append(source)
    checksums.append(f"{source_hash}  {SOURCE}")

    return files, checksums


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", required=True, type=Path)
    parser.add_argument("--build-tools", required=True, type=Path)
    parser.add_argument("--signer-file", required=True, type=Path)
    parser.add_argument("--public-key", required=True, type=Path)
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    signer = args.signer_file.read_text().strip().lower()
    files, checksums = verify_bundle(
        args.bundle, args.build_tools, signer, args.public_key, args.base_url, args.version,
    )

    args.output.mkdir()
    for path in files:
        shutil.copyfile(path, args.output / path.name)
    (args.output / "SHA256SUMS").write_text("\n".join(checksums) + "\n")
    (args.output / ".nojekyll").touch()


if __name__ == "__main__":
    main()
