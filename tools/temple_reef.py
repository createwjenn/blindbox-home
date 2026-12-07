"""Preserve the nearby temple's scanned surfaces in one depth-sorted headset draw."""
import gzip
import struct

import numpy as np

from build_headset_worlds import WIDTHS, read_spz
from clean_beach_splats import merge_surface_splats


REEF_RADIUS = 6.8


def reef_range(x, forward):
    # Carry the arch, both walls and the blue channel through to the far sand.
    bearing = np.degrees(np.arctan2(x, forward))
    blend = np.clip((40 - abs(bearing + 127)) / 12, 0, 1)
    return REEF_RADIUS + 8.5 * blend * blend * (3 - 2 * blend)


def build_reef(folder):
    fields = [[] for _ in WIDTHS]
    centers = []
    header = None
    for path in sorted(folder.parent.glob('section-*.spz')):
        raw, current = read_spz(path)
        if header and header[3:] != current[3:]:
            raise ValueError("Temple sections use different SPZ encodings")
        header = current
        count = header[2]
        packed = np.frombuffer(raw, 'u1', count*9, 16).reshape(-1, 3, 3).astype('i4')
        bits = packed[:, :, 0] | packed[:, :, 1] << 8 | packed[:, :, 2] << 16
        points = (((bits ^ 0x800000) - 0x800000) / (1 << header[4])).astype('f4')
        # Overlap the first band of distant rock so there is no open ring at the join.
        inside = np.linalg.norm(points, axis=1) <= reef_range(points[:,0], points[:,2]) + .55
        centers.append(points[inside])
        offset = 16
        for field, width in zip(fields, WIDTHS):
            field.append(np.frombuffer(raw, 'u1', count*width, offset).reshape(count, width)[inside])
            offset += count*width
    if not centers:
        raise ValueError("Original temple scan sections are missing")
    points = np.concatenate(centers)
    columns = [np.concatenate(col) for col in fields]
    # Keep the pavilion, walkway, and the reef underneath at native scan detail.
    # Allocate the remaining slots to the surrounding cave, not to duplicate points.
    x, down, forward = points.T
    bearing = np.degrees(np.arctan2(x, forward))
    elevation = np.degrees(np.arctan2(-down, np.hypot(x, forward)))
    preserve = (abs(bearing-17) < 27) & (elevation > -46) & (elevation < 26)
    remaining = 990_000 - np.count_nonzero(preserve)
    if remaining <= 0:
        raise ValueError("Native temple view exceeds the single-draw budget")
    channel = (abs(bearing + 127) < 36) & (abs(elevation) < 34)
    passage, _ = merge_surface_splats([col[channel] for col in columns], points[channel],
                                       header[4], 250_000, pitch=.017)
    other = ~(channel | preserve)
    surround, _ = merge_surface_splats([col[other] for col in columns], points[other],
                                        header[4], remaining - len(passage[0]), pitch=.030)
    merged = [np.concatenate((col[preserve], bank, group))
              for col,bank,group in zip(columns,passage,surround)]
    print(f"Retained {preserve.sum():,} native samples on the temple approach.")
    count = len(merged[0])
    payload = struct.pack('<IIIBBBB', *header[:2], count, *header[3:])
    payload += b''.join(col.tobytes() for col in merged)
    (folder/'reef.spz').write_bytes(gzip.compress(payload, compresslevel=4, mtime=0))
    print(f"Temple reef: {len(points):,} source Gaussians in one {count:,}-sample draw.")
