"""Convert the villa rig's authored forward run into a looping, in-place gait."""
import json
import struct

import numpy as np

from bake_wearable_motion import ASSETS, bake
from import_world_models import write_glb


def mask_swimming_hands(doc, binary):
    # In the running clip the wrists swing independently of bind-pose height.
    # Keep them visible at the dry cutoff of zero, and clip them on immersion.
    def vectors(index, dtype):
        accessor = doc['accessors'][index]
        view = doc['bufferViews'][accessor['bufferView']]
        step = np.dtype(dtype).itemsize
        return np.ndarray((accessor['count'], 4), dtype, buffer=binary,
                          offset=view.get('byteOffset', 0) + accessor.get('byteOffset', 0),
                          strides=(view.get('byteStride', 4 * step), step))

    for node in doc['nodes']:
        if 'skin' not in node or 'mesh' not in node:
            continue
        joints = doc['skins'][node['skin']]['joints']
        names = [doc['nodes'][joint]['name'].split(':')[-1] for joint in joints]
        for primitive in doc['meshes'][node['mesh']]['primitives']:
            attrs = primitive['attributes']
            types = [doc['accessors'][attrs[key]]['componentType']
                     for key in ('JOINTS_0', 'WEIGHTS_0', 'COLOR_0')]
            assert types == [5121, 5126, 5121]
            ids = vectors(attrs['JOINTS_0'], 'u1')
            weights = vectors(attrs['WEIGHTS_0'], '<f4')
            alpha = vectors(attrs['COLOR_0'], 'u1')[:, 3]
            for side in ('Left', 'Right'):
                hand = np.array([name.startswith(side + 'Hand') for name in names])
                affected = (hand[ids] * weights).sum(axis=1) >= .12
                if not np.any(affected):
                    raise ValueError(f'Missing {side} hand weights on Tung')
                alpha[affected] = 1


def repair(path):
    raw = path.read_bytes()
    size, = struct.unpack_from('<I', raw, 12)
    doc = json.loads(raw[20:20+size])
    binary = bytearray(raw[28+size:])
    clip = next(a for a in doc['animations'] if a['name'] == 'Run')
    channel, = (c for c in clip['channels'] if c['target']['path'] == 'translation'
                and doc['nodes'][c['target']['node']]['name'].endswith(':Hips'))
    sampler = clip['samplers'][channel['sampler']]

    def samples(index, width):
        a = doc['accessors'][index]
        v = doc['bufferViews'][a['bufferView']]
        assert a['componentType'] == 5126
        return np.ndarray((a['count'],width), '<f4', buffer=binary,
                          offset=v.get('byteOffset',0)+a.get('byteOffset',0),
                          strides=(v.get('byteStride',width*4),4))

    times = samples(sampler['input'], 1)[:,0]
    motion = samples(sampler['output'], 3)
    bind = doc['nodes'][channel['target']['node']]['translation']
    phase = (times-times[0]) / (times[-1]-times[0])
    # Keep the sway around the stride and the vertical bounce. Remove only the
    # advancing trajectory so the path controller owns horizontal travel.
    for axis in (0,2):
        values = motion[:,axis]
        values[:] = bind[axis] + (values-values[0]) - phase*(values[-1]-values[0])
    a = doc['accessors'][sampler['output']]
    a.update(min=motion.min(0).tolist(), max=motion.max(0).tolist())
    mask_swimming_hands(doc, binary)
    write_glb(path, doc, binary)


if __name__ == '__main__':
    path = ASSETS/'tung-walking.glb'
    repair(path)
    bake(path, ASSETS/'accessory-motion/tung-tung-tung.bin')
