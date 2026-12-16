"""Generate an original, three-page CBZ for offline reader smoke tests."""

import argparse
import struct
import zipfile
import zlib
from pathlib import Path


def png_chunk(kind, payload):
    return (
        struct.pack(">I", len(payload))
        + kind
        + payload
        + struct.pack(">I", zlib.crc32(kind + payload))
    )


def page(panel_count, paper, ink):
    width, height = 320, 480
    rows = []
    for y in range(height):
        row = bytearray([0])
        section_y = (y - 24) * panel_count % (height - 48)
        for x in range(width):
            in_border = 24 <= x < width - 24 and 24 <= y < height - 24
            in_panel = in_border and section_y < height - 48 - 8 * panel_count
            row.extend(ink if in_panel else paper)
        rows.append(row)
    return (
        b"\x89PNG\r\n\x1a\n"
        + png_chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
        + png_chunk(b"IDAT", zlib.compress(b"".join(rows)))
        + png_chunk(b"IEND", b"")
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    with zipfile.ZipFile(args.output, "x", zipfile.ZIP_DEFLATED) as archive:
        for name, panels, ink in (
            ("page10.png", 3, (91, 128, 102)),
            ("page2.png", 2, (161, 89, 68)),
            ("page1.png", 1, (54, 83, 120)),
        ):
            archive.writestr(name, page(panels, (247, 245, 240), ink))


if __name__ == "__main__":
    main()
