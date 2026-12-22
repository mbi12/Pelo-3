#!/usr/bin/env python3
"""Rewrite the compileSdk fingerprint of a P40 APK's binary manifest to API 31.

AGP stamps the manifest with compileSdkVersion / platformBuildVersionCode
of the *compile* SDK (37) and the codenames ("17"). The P40 runs EMUI 12 /
Android 12 (API 31), and Huawei's forked PackageParser is stricter than
stock AOSP about an app compiled for a newer SDK. The values are purely
informational (PackageParser only stores them), so rewriting them in place
is safe and does not change how the app runs.

All four values are patched in place with same-length edits, so no chunk
sizes or string-pool offsets change:
  compileSdkVersion        typed int 37 -> 31
  platformBuildVersionCode typed int 37 -> 31
  platformBuildVersionName typed int 17 -> 12
  compileSdkVersionCodename string pool "17" -> "12" (only if that pool
                             entry is referenced by this attribute alone)

The patched AndroidManifest.xml is written back into a copy of the APK;
the copy is left UNSIGNED (signature files and the APK Signing Block are
dropped) so the caller can re-sign it, e.g. with apksigner. Stored-entry
byte alignment is preserved by copying each entry's raw bytes verbatim.

Usage: patch-manifest-sdk.py input.apk output.apk
"""

import struct
import sys
import zipfile
import zlib

SDK_VALUE = 31
SDK_NAME = 12


def u16(buf, off):
    return struct.unpack_from("<H", buf, off)[0]


def u32(buf, off):
    return struct.unpack_from("<I", buf, off)[0]


class StringPool:
    def __init__(self, data, chunk_off):
        self.data = data
        self.off = chunk_off
        self.size = u32(data, chunk_off + 4)
        self.count = u32(data, chunk_off + 8)
        self.flags = u32(data, chunk_off + 16)
        self.utf8 = bool(self.flags & 0x100)
        self.offsets = [u32(data, chunk_off + 28 + 4 * i) for i in range(self.count)]
        self.base = chunk_off + 28 + 4 * self.count

    def string_at(self, index):
        off = self.base + self.offsets[index]
        if self.utf8:
            def read_len(p):
                b = self.data[p]
                p += 1
                if b & 0x80:
                    b = ((b & 0x7F) << 8) | self.data[p]
                    p += 1
                return b, p
            n, p = read_len(off)
            return self.data[p:p + n].decode("utf-8", "replace")
        n = u16(self.data, off)
        off += 2
        if n & 0x8000:
            n = ((n & 0x7FFF) << 16) | u16(self.data, off)
            off += 2
        # AAPT2 writes the pool in UTF-16 little-endian (file endianness).
        return self.data[off:off + 2 * n].decode("utf-16-le", "replace")

    def string_offset(self, index):
        """Absolute file offset of the string's data bytes (after length prefix)."""
        off = self.base + self.offsets[index]
        if self.utf8:
            b = self.data[off]
            off += 1
            if b & 0x80:
                off += 1
            return off
        n = u16(self.data, off)
        off += 2
        if n & 0x8000:
            off += 2
        return off


def patch_manifest(data, target_sdk=SDK_VALUE, target_name=SDK_NAME):
    """Patch the compileSdk fingerprint in a binary AndroidManifest.xml."""
    data = bytearray(data)
    if u16(data, 0) != 0x0003:
        raise ValueError("not a binary XML file")
    pos = 8
    if u16(data, pos) != 0x0001:
        raise ValueError("first chunk is not a string pool")
    pool = StringPool(data, pos)
    pos += pool.size

    patched_ints = set()
    codename_index = None
    codename_refs = 0
    while pos + 8 <= len(data):
        chunk_type, chunk_size = u16(data, pos), u32(data, pos + 4)
        if chunk_type == 0x0102:  # start element
            attr_start, attr_size, attr_count = u16(data, pos + 24), u16(data, pos + 26), u16(data, pos + 28)
            ap = pos + 16 + attr_start
            for _ in range(attr_count):
                name_idx = u32(data, ap + 4)
                vtype = data[ap + 15]
                vdata = u32(data, ap + 16)
                name = pool.string_at(name_idx) if name_idx != 0xFFFFFFFF else None
                if name in ("compileSdkVersion", "platformBuildVersionCode") and vtype == 0x10:
                    struct.pack_into("<I", data, ap + 16, target_sdk)
                    patched_ints.add(name)
                elif name == "platformBuildVersionName" and vtype == 0x10:
                    struct.pack_into("<I", data, ap + 16, target_name)
                    patched_ints.add(name)
                elif name == "compileSdkVersionCodename" and vtype == 0x03:
                    codename_index = vdata
                    codename_refs += 1
                ap += attr_size
        pos += chunk_size

    expected = {"compileSdkVersion", "platformBuildVersionCode", "platformBuildVersionName"}
    missing = expected - patched_ints
    if missing:
        raise ValueError(f"did not find typed-int attributes to patch: {sorted(missing)}")
    if codename_index is None:
        raise ValueError("did not find compileSdkVersionCodename string attribute")
    # Only rewrite the pool entry if it is exactly "17" and referenced once.
    value = pool.string_at(codename_index)
    if value != "17" or codename_refs != 1:
        raise ValueError(
            f"refusing to patch codename pool entry: value={value!r} refs={codename_refs}")
    off = pool.string_offset(codename_index)
    replacement = str(target_name).encode("utf-16-le" if not pool.utf8 else "utf-8")
    assert len(replacement) == 2 * len(value) if not pool.utf8 else len(replacement) == len(value)
    data[off:off + len(replacement)] = replacement
    return bytes(data)


def is_signature_entry(name):
    return name == "META-INF/MANIFEST.MF" or (
        name.startswith("META-INF/") and name.endswith((".SF", ".RSA", ".DSA", ".EC")))


def rebuild_unsigned(src_path, dst_path, manifest_bytes):
    """Copy src to dst, replacing AndroidManifest.xml and dropping all
    signature files and the APK Signing Block (entries stay byte-identical)."""
    src = open(src_path, "rb").read()
    with zipfile.ZipFile(src_path) as zf:
        infos = zf.infolist()
    # Central directory location / signing block boundaries.
    eocd = src.rfind(b"PK\x05\x06")
    if eocd < 0:
        raise ValueError("no EOCD record")
    cd_size, cd_off = struct.unpack_from("<II", src, eocd + 12)
    # The APK Signing Block (if any) sits immediately before the central
    # directory; rebuilding the archive from entries only drops it.

    out = bytearray()
    kept = [info for info in infos if not is_signature_entry(info.filename)]
    for info in kept:
        lh_off = info.header_offset
        nl, xl = struct.unpack_from("<HH", src, lh_off + 26)
        if info.filename == "AndroidManifest.xml":
            # Re-encode the manifest entry keeping its original method.
            header = bytearray(src[lh_off:lh_off + 30 + nl + xl])
            if info.compress_type == 8:
                compressor = zlib.compressobj(wbits=-15)  # raw DEFLATE, like zip
                body_data = compressor.compress(manifest_bytes) + compressor.flush()
            else:
                body_data = manifest_bytes
            struct.pack_into("<I", header, 14, zipfile.crc32(manifest_bytes) & 0xFFFFFFFF)
            struct.pack_into("<I", header, 18, len(body_data))
            struct.pack_into("<I", header, 22, len(manifest_bytes))
            body = bytes(header) + body_data
        else:
            body = src[lh_off:lh_off + 30 + nl + xl + info.compress_size]
        out += body

    # Rebuild the central directory from the original one (signature entries
    # dropped), then fix each record's local-header offset to its new position.
    cd = bytearray()
    p = cd_off
    for info in infos:
        if is_signature_entry(info.filename):
            p += 46 + sum(struct.unpack_from("<HHH", src, p + 28))
            continue
        assert src[p:p + 4] == b"PK\x01\x02", f"bad CD record at {p}"
        rec = bytearray(src[p:p + 46])
        nl, xl, cl = struct.unpack_from("<HHH", rec, 28)
        rec += src[p + 46:p + 46 + nl + xl + cl]
        cd += rec
        p += 46 + nl + xl + cl
    q = 0
    off = 0
    for info in kept:
        struct.pack_into("<I", cd, q + 42, off)
        if info.filename == "AndroidManifest.xml":
            if info.compress_type == 8:
                compressor = zlib.compressobj(wbits=-15)
                comp_len = len(compressor.compress(manifest_bytes) + compressor.flush())
            else:
                comp_len = len(manifest_bytes)
            struct.pack_into("<I", cd, q + 16, zipfile.crc32(manifest_bytes) & 0xFFFFFFFF)
            struct.pack_into("<I", cd, q + 20, comp_len)
            struct.pack_into("<I", cd, q + 24, len(manifest_bytes))
        nl, xl = struct.unpack_from("<HH", src, info.header_offset + 26)
        body_len = 30 + nl + xl + (comp_len if info.filename == "AndroidManifest.xml" else info.compress_size)
        off += body_len
        nl, xl, cl = struct.unpack_from("<HHH", cd, q + 28)
        q += 46 + nl + xl + cl
    new_cd_off = len(out)
    out += cd
    # EOCD: copy, fix entry counts (signature entries dropped), CD size/offset.
    eocd_rec = bytearray(src[eocd:eocd + 22])
    struct.pack_into("<H", eocd_rec, 8, len(kept))   # entries on this disk
    struct.pack_into("<H", eocd_rec, 10, len(kept))  # total entries
    struct.pack_into("<H", eocd_rec, 20, 0)          # comment length
    struct.pack_into("<I", eocd_rec, 12, len(cd))
    struct.pack_into("<I", eocd_rec, 16, new_cd_off)
    out += eocd_rec
    with open(dst_path, "wb") as f:
        f.write(out)


def main():
    if len(sys.argv) != 3:
        print("usage: patch-manifest-sdk.py input.apk output.apk", file=sys.stderr)
        return 2
    src_path, dst_path = sys.argv[1], sys.argv[2]
    with zipfile.ZipFile(src_path) as zf:
        manifest = zf.read("AndroidManifest.xml")
    patched = patch_manifest(manifest)
    rebuild_unsigned(src_path, dst_path, patched)
    print(f"patched {src_path} -> {dst_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
