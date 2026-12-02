"""Build bounded SPZ v2/SH0 headset assets, preserving full-resolution sources.

Run after import_world_models.py. A world has at most 500,000 splats total,
shared proportionally across its existing depth bands. Every attribute uses the
same deterministic sample indices. This bounds GPU upload and sorting work.
"""
import gzip
import json
import struct
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[1] / 'app/src/main/assets'
BUDGET = 500_000
WIDTHS = (9, 1, 3, 3, 3)


def read_spz(path):
    raw = gzip.decompress(path.read_bytes())
    header = struct.unpack_from('<IIIBBBB', raw)
    magic, version, count, degree, fraction, flags, reserved = header
    if (magic, version, degree) != (0x5053474e, 2, 0) or len(raw) != 16 + count * sum(WIDTHS):
        raise ValueError(f'Unsupported or malformed SPZ: {path}')
    return raw, header


def build(folder):
    paths = sorted(folder.glob('section-*.spz'))
    counts = [read_spz(p)[1][2] for p in paths]
    total = sum(counts)
    out = folder / 'headset'
    out.mkdir(exist_ok=True)
    report = []
    for path, count in zip(paths, counts):
        raw, header = read_spz(path)
        keep = min(count, max(1, count * BUDGET // total))
        indices = [(i * count + count // 2) // keep for i in range(keep)] if keep < count else range(count)
        # Midpoints within equal bins, without ever crossing the final input index.
        indices = [min(count - 1, i) for i in indices]
        result = bytearray(struct.pack('<IIIBBBB', *header[:2], keep, *header[3:]))
        offset = 16
        for width in WIDTHS:
            column = memoryview(raw)[offset:offset + count * width]
            result.extend(b''.join(column[i * width:(i + 1) * width] for i in indices))
            offset += count * width
        target = out / path.name
        target.write_bytes(gzip.compress(result, compresslevel=4, mtime=0))
        checked, new_header = read_spz(target)
        assert new_header[2] == keep and checked == result
        report.append({'file': str(target.relative_to(ASSETS)), 'sourceSplats': count, 'headsetSplats': keep})
    assert sum(r['headsetSplats'] for r in report) <= BUDGET
    return report


if __name__ == '__main__':
    report = []
    for folder in sorted((ASSETS / 'worlds').iterdir()):
        if list(folder.glob('section-*.spz')):
            report.extend(build(folder))
    report.extend(build(ASSETS / 'tung-courtyard'))
    output = ASSETS.parent.parent.parent.parent / 'verification/2026-11-30-mentor/headset-splat-budget.json'
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + '\n')
    print(f'Validated {len(report)} sections; {sum(r["sourceSplats"] for r in report):,} -> {sum(r["headsetSplats"] for r in report):,} splats')
