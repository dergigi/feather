#!/usr/bin/env python3
"""Pack Wisp's pinned LightGBM model. Run with a path to Wisp's app/src/main/assets/nspam."""
import hashlib
from pathlib import Path
import struct
import sys
import zipfile

source = Path(sys.argv[1])
assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"
for name, digest in {
    "model.txt": "0c6e63604b78a668b8bd282d5bc5ad07e54331dd27a6c3f5c06113b8b2c84960",
    "calibration.npz": "62653a59086ae153f70ca4efc15d6d89d2ea4658c6fae962fdc4c74172358c3b",
}.items():
    if hashlib.sha256((source / name).read_bytes()).hexdigest() != digest:
        sys.exit(f"Unexpected {name}. See NOTICE for the pinned Wisp revision.")

# All 500 trees use numeric <= splits, with children in [-63, 61].
# Store only inference data, at the same float precision as Wisp.
data = bytearray(b"NSP1")
with zipfile.ZipFile(source / "calibration.npz") as calibration:
    for name in ("calib_x.npy", "calib_y.npy"):
        array = calibration.read(name)
        header_size = struct.unpack_from("<H", array, 8)[0]
        values = struct.unpack("<4f", array[10 + header_size:])
        data.extend(struct.pack(">4f", *values))

trees = (source / "model.txt").read_text().split("\nend of trees")[0].split("\nTree=")[1:]
assert len(trees) == 500
for tree in trees:
    fields = dict(line.split("=", 1) for line in tree.splitlines() if "=" in line)
    assert fields["decision_type"].split() == ["2"] * 62
    for name, fmt, convert in (
        ("split_feature", ">62i", int),
        ("threshold", ">62f", float),
        ("left_child", ">62b", int),
        ("right_child", ">62b", int),
        ("leaf_value", ">63f", float),
    ):
        data.extend(struct.pack(fmt, *map(convert, fields[name].split())))
(assets / "nspam.bin").write_bytes(data)
