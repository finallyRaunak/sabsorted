#!/usr/bin/env python3
"""What the readable header of a backup file says (docs/data-model.md, "Layout"). The salt, which without a
passphrase is the key, and the key check are passed over and never kept."""

import struct

import labkit

MAGIC = b"SSBAK"
MAX_HEADER = 4096
KEY_CHECK = 32


def _take(data, at, layout):
    size = struct.calcsize(layout)
    if at + size > len(data):
        raise labkit.LabError("The backup file is cut inside its header")
    return struct.unpack_from(layout, data, at), at + size


def read(data):
    """`data`: the file's first bytes, at least its header."""
    if data[: len(MAGIC)] != MAGIC:
        raise labkit.LabError("Not a backup file")
    (version, length), at = _take(data, len(MAGIC), ">HI")
    (kdf, _, memory, iterations, lanes, salt), at = _take(data, at, ">BBIIBB")
    (cipher, compression, created, version_length), at = _take(data, at + salt, ">BBQB")
    (hint,), at = _take(data, at + version_length, ">H")
    at += hint + KEY_CHECK
    if at != length or length > MAX_HEADER or length > len(data):
        raise labkit.LabError("The header's length does not fit its fields")
    return {"version": version, "kdf": kdf, "memory_kib": memory, "iterations": iterations, "lanes": lanes,
            "cipher": cipher, "compression": compression, "created_at": created, "hint_bytes": hint}
