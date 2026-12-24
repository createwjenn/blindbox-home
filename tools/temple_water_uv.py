"""Repair unpainted overhead water triangles in the generated underwater temple tiles.

Run on the temple directory after packing. Only private UVs are changed, so the
captured positions, navigation, normals, PNG data and other UV islands stay intact.
"""
import io
import json
import struct
from pathlib import Path

import numpy as np
from PIL import Image


def repair_tile(path):
    blob = bytearray(path.read_bytes())
    size = struct.unpack_from('<I', blob, 12)[0]
    doc = json.loads(blob[20:20 + size])
    primitive, = doc['meshes'][0]['primitives']

    def view(index):
        info = doc['bufferViews'][index]
        start = 28 + size + info.get('byteOffset', 0)
        return memoryview(blob)[start:start + info['byteLength']]

    def array(index, dtype, width):
        accessor = doc['accessors'][index]
        return np.frombuffer(view(accessor['bufferView']), dtype, accessor['count'] * width,
                             accessor.get('byteOffset', 0)).reshape(-1, width)

    pos = array(primitive['attributes']['POSITION'], '<f4', 3)
    uv = array(primitive['attributes']['TEXCOORD_0'], '<f4', 2)
    faces = array(primitive['indices'], '<u4', 1).reshape(-1, 3)
    pixels = np.asarray(Image.open(io.BytesIO(view(doc['images'][0]['bufferView']))))
    centers = pos[faces].mean(axis=1)
    coords = uv[faces].mean(axis=1)
    x, y = (coords * pixels.shape[1::-1]).astype(int).T
    colors = pixels[y, x, :3].astype(float)
    # Only the high reconstruction of the surface. Leave the cave and seabed alone.
    high = centers[:, 1] > 6
    # Partial holes frequently miss the triangle centre. Sample its interior and
    # edges as well, and never borrow a turquoise patch with an unpainted corner.
    missing = np.zeros(len(faces), dtype=bool)
    ids = np.flatnonzero(high)
    triangles = uv[faces[ids]]
    for a in range(11):
        for b in range(11 - a):
            weights = np.array([a, b, 10 - a - b]) / 10
            sample = (triangles * weights[None, :, None]).sum(axis=1)
            u, v = (sample * pixels.shape[1::-1]).astype(int).T
            missing[ids] |= pixels[v, u, :3].max(axis=1) == 0
    missing |= high & (colors.max(axis=1) == 0)
    if not missing.any():
        return 0
    if np.any(np.bincount(faces.ravel())[faces[missing]] > 1):
        raise ValueError(f'{path}: unpainted surface shares vertices with other faces')
    lit = np.flatnonzero(high & ~missing & (colors.max(axis=1) > 48))
    # Adjacent atlas islands often depict distant objects. Choose by position in
    # the capture, then match the local median colour to avoid isolated dark seams.
    for i in np.flatnonzero(missing):
        sq = ((centers[lit] - centers[i]) ** 2).sum(axis=1)
        nearby = lit[np.argsort(sq)[:8]]
        local = colors[nearby]
        diff = local - np.median(local, axis=0)
        donor = nearby[np.argmin((diff * diff).sum(axis=1))]
        # Stay well inside the donor triangle, away from black atlas gutters.
        uv[faces[i]] = coords[donor] + .10 * (uv[faces[donor]] - coords[donor])
    path.write_bytes(blob)
    return int(missing.sum())


def repair_water_uv(folder):
    count = sum(repair_tile(folder / f'tile-{i}.glb') for i in range(16))
    print(f'Remapped {count} unpainted overhead water triangles.')


if __name__ == '__main__':
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('folder', type=Path)
    repair_water_uv(parser.parse_args().folder)
