#!/usr/bin/env python3
"""Validate signed APKs and sign their publication metadata."""
import argparse
import base64
import hashlib
import json
import re
import subprocess
from pathlib import Path
from urllib.parse import quote, urlsplit

ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
PACKAGE = "ru.hamannhaker.alinkvpn"


def read_apk(path, tools, signer):
    output = subprocess.check_output(
        [str(tools / "apksigner"), "verify", "--print-certs", str(path)], text=True
    )
    signers = re.findall(r"certificate SHA-256 digest: ([\da-f]+)", output)
    if signers != [signer]:
        raise ValueError(f"unexpected signer for {path.name}")
    output = subprocess.check_output([str(tools / "aapt"), "dump", "badging", str(path)], text=True)
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", output, re.M)
    sdk = re.search(r"^sdkVersion:'(\d+)'", output, re.M)
    abi = re.search(r"^native-code: '([^']+)'\s*$", output, re.M)
    if not (package and package[1] == PACKAGE and sdk and abi and abi[1] in ABIS):
        raise ValueError(f"unexpected APK metadata for {path.name}")
    version = package[3]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError(f"invalid stable version for {path.name}")
    if path.name != f"ALink-VPN-v{version}-{abi[1]}.apk":
        raise ValueError(f"unexpected APK filename {path.name}")
    with path.open("rb") as stream:
        sha256 = hashlib.file_digest(stream, "sha256").hexdigest()
    return (int(package[2]), version, int(sdk[1])), abi[1], sha256


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--github-ref", help="Immutable commit SHA for APKs in the private GitHub Contents API")
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--signer", required=True)
    parser.add_argument("--key", type=Path, required=True)
    parser.add_argument("--passfile", type=Path, required=True)
    parser.add_argument("--public-key", type=Path, required=True)
    parser.add_argument("--notes", type=Path, required=True)
    parser.add_argument("--source", type=Path, help="Corresponding source archive for the Pages bundle")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("apks", type=Path, nargs="+")
    args = parser.parse_args()

    base = urlsplit(args.base_url)
    if base.scheme != "https" or not base.hostname or base.username or base.password or base.query or base.fragment:
        parser.error("an HTTPS base URL without credentials or query is required")
    if args.github_ref and (
        not re.fullmatch(r"[0-9a-f]{40}", args.github_ref)
        or args.base_url.rstrip("/") != "https://api.github.com/repos/hakerhamann/Alink_VPN/contents"
    ):
        parser.error("--github-ref requires the ALink GitHub Contents API and a full commit SHA")
    key_password = f"file:{args.passfile}"
    public = subprocess.check_output([
        "openssl", "pkey", "-in", args.key, "-passin", key_password, "-pubout", "-outform", "DER",
    ])
    if public != base64.b64decode(args.public_key.read_text().strip(), validate=True):
        raise ValueError("publication key does not match the embedded public key")
    assets, checksums = {}, []
    release = None
    for apk in sorted(args.apks):
        metadata, abi, sha256 = read_apk(apk, args.build_tools, args.signer.lower())
        if release is not None and metadata != release:
            raise ValueError("APK versions and SDK levels differ")
        if abi in assets:
            raise ValueError(f"duplicate ABI: {abi}")
        release = metadata
        asset_url = args.base_url.rstrip("/") + "/" + quote(apk.name)
        if args.github_ref:
            asset_url += "?ref=" + args.github_ref
        assets[abi] = {
            "name": apk.name,
            "url": asset_url,
            "size": apk.stat().st_size,
            "sha256": sha256,
        }
        checksums.append(f"{sha256}  {apk.name}")
    if "arm64-v8a" not in assets:
        raise ValueError("missing ARM64 APK")

    version_code, version_name, min_sdk = release
    manifest = {
        "schema": 1, "packageName": PACKAGE, "versionCode": version_code, "versionName": version_name,
        "minSdk": min_sdk, "assets": assets, "changelog": args.notes.read_text(),
    }
    if args.source is not None:
        if args.source.name != "ALink-VPN-sources.tar.gz":
            raise ValueError("unexpected source archive filename")
        with args.source.open("rb") as stream:
            source_hash = hashlib.file_digest(stream, "sha256").hexdigest()
        manifest["source"] = {
            "name": args.source.name, "size": args.source.stat().st_size, "sha256": source_hash,
        }
    payload = json.dumps(manifest, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")
    signature = subprocess.check_output([
        "openssl", "dgst", "-sha256", "-sign", args.key, "-passin", key_password,
    ], input=payload)
    envelope = {name: base64.b64encode(data).decode() for name, data in
                (("payload", payload), ("signature", signature))}
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / "alink-update.json").write_text(json.dumps(envelope, separators=(",", ":")) + "\n")
    (args.output / "SHA256SUMS").write_text("\n".join(checksums) + "\n")


if __name__ == "__main__":
    main()
