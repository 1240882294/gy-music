#!/usr/bin/env python3
"""生成 latest.json —— 客户端的更新清单。

用法：
    python3 deploy/make_manifest.py --version 0.2.0 --repo owner/repo \
        --asset android:universal:dist/gy-music-0.2.0.apk \
        --asset windows:x64:dist/GY-Music_0.2.0_x64-setup.exe \
        --notes "更新说明" --out dist/latest.json

为什么要单独生成：客户端不解析网页，只认这个结构。
改结构等于改协议，三端要一起改，所以它必须由脚本产出而不是手写。
"""
import argparse
import hashlib
import json
import os
from datetime import datetime, timezone


def sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", required=True)
    ap.add_argument("--repo", required=True, help="owner/repo")
    ap.add_argument("--notes", default="")
    ap.add_argument("--channel", default="stable")
    ap.add_argument("--min-version", default="")
    ap.add_argument("--tag", default="", help="默认 v{version}")
    ap.add_argument("--asset", action="append", default=[],
                    help="platform:arch:path")
    ap.add_argument("--out", required=True)
    args = ap.parse_args()

    tag = args.tag or f"v{args.version}"
    assets = []
    for spec in args.asset:
        platform, arch, path = spec.split(":", 2)
        if not os.path.exists(path):
            raise SystemExit(f"找不到文件: {path}")
        name = os.path.basename(path)
        assets.append({
            "platform": platform,
            "arch": arch,
            "name": name,
            "url": f"https://github.com/{args.repo}/releases/download/{tag}/{name}",
            "size": os.path.getsize(path),
            "sha256": sha256(path),
        })

    manifest = {
        "version": args.version.lstrip("v"),
        "channel": args.channel,
        "releasedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "notes": args.notes,
        "minVersion": args.min_version,
        "assets": assets,
    }

    os.makedirs(os.path.dirname(args.out) or ".", exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    print(f"wrote {args.out} ({len(assets)} assets)")


if __name__ == "__main__":
    main()
