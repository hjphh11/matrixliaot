"""Prepare identical GitHub and Rainyun update assets from Gradle outputs."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
from concurrent.futures import ThreadPoolExecutor
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "app/build/outputs/apk/release"
DIST = ROOT / "dist"
ENDPOINT = "https://cn-nb1.rains3.com"
BUCKET = "qingwu"


def prepare(notes):
    meta = json.loads((BUILD / "output-metadata.json").read_bytes())
    if meta["applicationId"] != "ink.qingwu.changting":
        raise ValueError("Unexpected application ID")
    elements = meta["elements"]
    version = elements[0]["versionName"]
    code = elements[0]["versionCode"]
    manifest = dict(versionCode=code, versionName=version, notes=notes, variants={})
    DIST.mkdir(exist_ok=True)
    for item in elements:
        if (item["versionName"], item["versionCode"]) != (version, code):
            raise ValueError("Inconsistent version")
        abi = next((v["value"] for v in item["filters"] if v["filterType"] == "ABI"), None)
        apk = BUILD / item["outputFile"]
        info = dict(size=apk.stat().st_size, sha256=hashlib.sha256(apk.read_bytes()).hexdigest())
        if abi:
            manifest["variants"][abi] = info
        else:
            manifest.update(info)
        # Older clients construct this filename themselves for universal updates.
        shutil.copyfile(apk, DIST / f"changting-{version}-{abi or 'debug'}.apk")
        print(abi or "universal", info)
    if "sha256" not in manifest or set(manifest["variants"]) != {"arm64-v8a", "armeabi-v7a", "x86", "x86_64"}:
        raise ValueError("Build with -PpublishApks assembleRelease")
    (DIST / "latest.json").write_bytes((json.dumps(manifest, indent=2, ensure_ascii=False) + "\n").encode())


def publish():
    import boto3
    from botocore.config import Config
    from boto3.s3.transfer import TransferConfig
    s3 = boto3.client("s3", endpoint_url=ENDPOINT, region_name="us-east-1",
                      config=Config(signature_version="s3v4", s3={"addressing_style": "path"},
                                    request_checksum_calculation="when_required"))
    manifest = DIST / "latest.json"
    info = json.loads(manifest.read_bytes())
    apks = []
    for suffix, expected in {"debug": info, **info.get("variants", {})}.items():
        apk = DIST / f"changting-{info['versionName']}-{suffix}.apk"
        if hashlib.sha256(apk.read_bytes()).hexdigest() != expected["sha256"] or apk.stat().st_size != expected["size"]:
            raise ValueError("APK differs from manifest")
        apks.append(apk)

    def upload(file):
        key = "changting/" + file.name
        content = file.read_bytes()
        mime = "application/json" if file == manifest else "application/vnd.android.package-archive"
        transfer = TransferConfig(multipart_threshold=6 * 1024**2, multipart_chunksize=6 * 1024**2,
                                  max_concurrency=4)
        s3.upload_file(str(file), BUCKET, key, ExtraArgs={"ContentType": mime, "CacheControl": "no-cache"},
                       Config=transfer)
        with urlopen(f"{ENDPOINT}/{BUCKET}/{key}", timeout=120) as response:
            if response.read(len(content) + 1) != content:
                raise ValueError("Public download differs from local file")
        print("Verified", key, flush=True)

    with ThreadPoolExecutor(max_workers=3) as pool:
        list(pool.map(upload, apks))
    upload(manifest)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    cmd = parser.add_mutually_exclusive_group(required=True)
    cmd.add_argument("--notes", help="Prepare artifacts with this short release summary")
    cmd.add_argument("--publish-rain", action="store_true", help="Upload existing artifacts using boto3 credentials")
    args = parser.parse_args()
    if args.publish_rain:
        publish()
    else:
        prepare(args.notes)
