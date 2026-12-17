#!/usr/bin/env python3
"""Готовит офлайн-пакет инструментов Kotlin для сборки на телефоне.

ЗАПУСКАТЬ НА КОМПЬЮТЕРЕ С ИНТЕРНЕТОМ. Скрипт:
  1. скачивает артефакты из bundle_manifest.json с Maven Central;
  2. сверяет SHA-256 с манифестом (если хэш в манифесте указан);
  3. пишет zip-пакет и итоговый манифест с размерами и хэшами;
  4. печатает общий размер, чтобы было видно, сколько весит пакет.

Режим --dry-run проверяет упаковку на локальных файлах без сети.
"""
import argparse
import hashlib
import json
import pathlib
import sys
import urllib.request
import zipfile

MAVEN = "https://repo1.maven.org/maven2"


def sha256(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def maven_url(coord: str) -> str:
    group, artifact, version = coord.split(":")
    name = f"{artifact}-{version}.jar"
    return f"{MAVEN}/{group.replace('.', '/')}/{artifact}/{version}/{name}"


def fetch(entry: dict, out_dir: pathlib.Path) -> pathlib.Path:
    dest = out_dir / entry["file"]
    if not dest.exists():
        url = entry.get("url") or maven_url(entry["coord"])
        print(f"скачиваю {url}")
        urllib.request.urlretrieve(url, dest)
    return dest


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--manifest", default="bundle_manifest.json")
    ap.add_argument("--work", default="bundle_work")
    ap.add_argument("--out", default="apktrial-kotlin-toolchain.zip")
    ap.add_argument("--dry-run", action="store_true", help="без сети: использовать уже лежащие файлы")
    args = ap.parse_args()

    manifest = json.loads(pathlib.Path(args.manifest).read_text(encoding="utf-8"))
    work = pathlib.Path(args.work)
    work.mkdir(parents=True, exist_ok=True)

    records = []
    total = 0
    for entry in manifest["artifacts"]:
        path = work / entry["file"]
        if args.dry_run:
            if not path.exists():
                print(f"нет файла для dry-run: {path}", file=sys.stderr)
                return 2
        else:
            path = fetch(entry, work)
        digest = sha256(path)
        expected = entry.get("sha256")
        if expected and expected != digest:
            print(f"ОШИБКА SHA-256: {entry['file']} ожидалось {expected}, получено {digest}", file=sys.stderr)
            return 3
        size = path.stat().st_size
        total += size
        records.append({"file": entry["file"], "size": size, "sha256": digest, "purpose": entry.get("purpose", "")})
        print(f"ok {entry['file']} {size} байт {digest[:16]}…")

    out = pathlib.Path(args.out)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for rec in records:
            z.write(work / rec["file"], rec["file"])
        z.writestr("PACK_MANIFEST.json", json.dumps({"artifacts": records, "total_bytes": total}, ensure_ascii=False, indent=2))
    print(f"готово: {out} ({out.stat().st_size} байт упаковано, {total} байт исходных файлов)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
