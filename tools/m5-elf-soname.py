"""m5-elf-soname.py —— 读 ELF 的 DT_SONAME / DT_NEEDED（不依赖 readelf），用于整理 Android 运行时库目录。

用法：
  python tools/m5-elf-soname.py artifacts/m5/runtime/node artifacts/m5/runtime/lib/*.so* 
输出每个文件的 SONAME 和它需要的库名。
"""
import struct
import sys


def parse(path: str):
    with open(path, "rb") as fh:
        data = fh.read()
    if data[:4] != b"\x7fELF" or data[4] != 2:
        return None, []
    e_shoff, = struct.unpack_from("<Q", data, 0x28)
    e_shentsize, e_shnum = struct.unpack_from("<HH", data, 0x3A)
    sections = []
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        sh_name, sh_type, sh_flags, sh_addr, sh_offset, sh_size, sh_link, sh_info, sh_addralign, sh_entsize = struct.unpack_from(
            "<IIQQQQIIQQ", data, off
        )
        sections.append(
            dict(name=sh_name, type=sh_type, offset=sh_offset, size=sh_size, link=sh_link, entsize=sh_entsize)
        )
    soname = None
    needed = []
    for sec in sections:
        if sec["type"] != 6:  # SHT_DYNAMIC
            continue
        strtab = sections[sec["link"]]
        str_off = strtab["offset"]
        str_end = str_off + strtab["size"]
        count = sec["size"] // 16
        for j in range(count):
            tag, val = struct.unpack_from("<QQ", data, sec["offset"] + j * 16)
            if tag == 0:
                break
            name_off = str_off + val
            if name_off >= str_end:
                continue
            end = data.find(b"\x00", name_off)
            name = data[name_off:end].decode("utf-8", "replace")
            if tag == 14:
                soname = name
            elif tag == 1:
                needed.append(name)
    return soname, needed


def main() -> int:
    for path in sys.argv[1:]:
        soname, needed = parse(path)
        print(f"{path}\n  SONAME: {soname}\n  NEEDED: {', '.join(needed) if needed else '(none)'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
