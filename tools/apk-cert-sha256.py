#!/usr/bin/env python3
"""Print the SHA-256 fingerprint of an APK's v2 signing certificate (hex, lowercase).

Pure stdlib: parses the APK Signature Scheme v2 block (no Android SDK needed), so the
release gate in CI can pin the expected signer without relying on apksigner being
present. Usage: python3 tools/apk-cert-sha256.py app.apk [more.apks...]
Exits non-zero when no v2 signature block or no certificate is found.
"""
import hashlib
import struct
import sys

BLOCK_MAGIC = b"APK Sig Block 42"
V2_BLOCK_ID = 0x7109871A


def _u32(data, off):
    return struct.unpack_from("<I", data, off)[0]


def _u64(data, off):
    return struct.unpack_from("<Q", data, off)[0]


def signing_block(data: bytes) -> bytes:
    """Returns the pair-payload bytes of the APK signing block."""
    # End of central directory: last 64KiB + 22, scan backwards for its signature.
    tail_at = max(0, len(data) - (65535 + 22))
    eocd = data.rfind(b"PK\x05\x06", tail_at)
    if eocd < 0:
        raise ValueError("not a zip/APK (no end of central directory)")
    # EOCD layout: sig(4) disk(2) cdDisk(2) entriesDisk(2) entriesTotal(2) cdSize(4) cdOffset(4) commentLen(2).
    cd_offset = _u32(data, eocd + 16)
    if cd_offset == 0xFFFFFFFF:
        raise ValueError("ZIP64 APKs are not supported by this checker")
    footer_at = cd_offset - 24
    if data[footer_at + 8:footer_at + 24] != BLOCK_MAGIC:
        raise ValueError("no APK signing block footer")
    block_size = _u64(data, footer_at)  # size excluding the 8-byte size field itself
    block_start = cd_offset - (block_size + 8)
    if block_start < 0 or _u64(data, block_start) != block_size:
        raise ValueError("corrupt APK signing block")
    # Pairs start after the leading size field and end before the footer (size+magic).
    return data[block_start + 8:footer_at]


def certificates(data: bytes) -> list:
    pairs = signing_block(data)
    off = 0
    v2 = None
    while off < len(pairs):
        if off + 12 > len(pairs):
            break
        pair_len = _u64(pairs, off)
        block_id = _u32(pairs, off + 8)
        value = pairs[off + 12:off + 8 + pair_len]
        if block_id == V2_BLOCK_ID:
            v2 = value
            break
        off += 8 + pair_len
    if v2 is None:
        raise ValueError("no v2 signing block (older signature scheme only)")
    # v2 value: length-prefixed sequence of signers; each signer is itself
    # length-prefixed and starts with length-prefixed signed-data:
    #   signers(4+len) -> signer(4+len) -> signedData(4+len) -> digests(4+len) -> certs(4+len)
    signers_len = _u32(v2, 0)
    signers = v2[4:4 + signers_len]
    signer_len = _u32(signers, 0)
    signer = signers[4:4 + signer_len]
    signed_len = _u32(signer, 0)
    signed = signer[4:4 + signed_len]
    # signed-data: digests (len-prefixed seq), certificates (len-prefixed seq), ...
    digests_len = _u32(signed, 0)
    certs_at = 4 + digests_len
    certs_len = _u32(signed, certs_at)
    certs = signed[certs_at + 4:certs_at + 4 + certs_len]
    out = []
    off = 0
    while off < len(certs):
        cert_len = _u32(certs, off)
        out.append(certs[off + 4:off + 4 + cert_len])
        off += 4 + cert_len
    return out


def fingerprint(path: str) -> str:
    # The signing block lives outside the zip entries, so read the raw file.
    with open(path, "rb") as fh:
        data = fh.read()
    certs = certificates(data)
    if not certs:
        raise ValueError("signing block carries no certificates")
    return hashlib.sha256(certs[0]).hexdigest()


def main(argv):
    if len(argv) < 2:
        print("usage: apk-cert-sha256.py <apk> [more.apks...]", file=sys.stderr)
        return 2
    status = 0
    for path in argv[1:]:
        try:
            print(fingerprint(path), path)
        except Exception as e:  # noqa: BLE001 - report and continue with other files
            print(f"error: {path}: {e}", file=sys.stderr)
            status = 1
    return status


if __name__ == "__main__":
    sys.exit(main(sys.argv))
