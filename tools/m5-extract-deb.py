"""m5-extract-deb.py —— 从 Termux 的 .deb 里取出可执行文件与 .so（T-60 spike 用）。

.deb 是 ar 归档：debian-binary / control.tar.xz / data.tar.xz
用法：
  python tools/m5-extract-deb.py --deb artifacts/m5/debs/libc__.deb --out artifacts/m5/libs --pattern "usr/lib/*.so*"
  python tools/m5-extract-deb.py --deb artifacts/m5/nodejs.deb --out artifacts/m5/runtime --pattern "usr/bin/node" --flatten
"""
import argparse
import io
import os
import sys
import tarfile


def read_ar(data: bytes):
    if not data.startswith(b"!<arch>\n"):
        raise ValueError("不是 ar 归档")
    pos = 8
    entries = {}
    while pos + 60 <= len(data):
        header = data[pos:pos + 60]
        name = header[0:16].decode("ascii", "replace").strip().rstrip("/")
        size = int(header[48:58].decode("ascii").strip() or "0")
        pos += 60
        body = data[pos:pos + size]
        entries[name] = body
        pos += size + (size % 2)
    return entries


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--deb", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--pattern", required=True, help="data.tar 内的路径通配，例如 usr/lib/*.so*")
    ap.add_argument("--flatten", action="store_true", help="去掉目录层级，只保留文件名")
    args = ap.parse_args()

    with open(args.deb, "rb") as fh:
        entries = read_ar(fh.read())

    if "data.tar.xz" not in entries:
        print("找不到 data.tar.xz", file=sys.stderr)
        return 1

    os.makedirs(args.out, exist_ok=True)
    extracted = 0
    with tarfile.open(fileobj=io.BytesIO(entries["data.tar.xz"]), mode="r:xz") as tar:
        for member in tar.getmembers():
            if not member.isfile():
                continue
            name = member.name.lstrip("./")
            # 通配匹配：* 只匹配文件名部分
            import fnmatch

            if not fnmatch.fnmatch(name, args.pattern):
                continue
            payload = tar.extractfile(member)
            if payload is None:
                continue
            target = os.path.join(args.out, os.path.basename(name) if args.flatten else name)
            os.makedirs(os.path.dirname(target), exist_ok=True) if os.path.dirname(target) else None
            with open(target, "wb") as out:
                out.write(payload.read())
            os.chmod(target, 0o755)
            extracted += 1
            print(f"  {name} -> {target} ({os.path.getsize(target)} bytes)")

    print(f"[ok] 取出 {extracted} 个文件到 {args.out}")
    return 0 if extracted else 2


if __name__ == "__main__":
    raise SystemExit(main())
