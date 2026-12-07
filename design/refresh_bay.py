"""Rebake just the bay in the shipped loft and its existing weather studies.

Run from any directory with Python, Pillow and NumPy. The room loader takes geometry
from the base GLB and appends each .look's private image buffers at load time.
"""
from io import BytesIO
import json
from pathlib import Path
import struct

import numpy as np

from skyline_textures import coast_geometry, water_geometry, water_image

ASSETS = Path(__file__).resolve().parents[1] / 'app/src/main/assets'


def primitive(doc, material):
    for node in doc['nodes']:
        if 'mesh' in node:
            for part in doc['meshes'][node['mesh']]['primitives']:
                if doc['materials'][part['material']]['name'] == material:
                    return part
    raise ValueError(f'Missing {material}')


def encode_water(phase, cloudy):
    data = BytesIO()
    water_image(phase, cloudy).save(data, 'JPEG', quality=94, subsampling=0)
    return data.getvalue()


def gltf_positions(points):
    return np.column_stack((points[:, 0], points[:, 2], -points[:, 1]))


def replace_geometry(doc, changes, water, coast):
    def array(index, values, kind):
        acc = doc['accessors'][index]
        view = doc['bufferViews'][acc['bufferView']]
        assert acc.get('byteOffset', 0) == 0 and 'byteStride' not in view
        integer = kind == 'SCALAR'
        values = np.asarray(values, dtype='<u2' if integer else '<f4')
        acc.update(count=len(values), type=kind, componentType=5123 if integer else 5126)
        acc.pop('normalized', None)
        if 'min' in acc:
            acc.update(min=values.reshape(len(values), -1).min(0).tolist(),
                       max=values.reshape(len(values), -1).max(0).tolist())
        changes[acc['bufferView']] = values.tobytes()

    sea = primitive(doc, 'SF bay water')
    attrs = sea['attributes']
    positions, uv, triangles = water
    array(attrs['POSITION'], gltf_positions(positions), 'VEC3')
    array(attrs['NORMAL'], np.tile([0,1,0], (len(positions), 1)), 'VEC3')
    array(attrs['TEXCOORD_0'], np.column_stack((uv[:,0], 1-uv[:,1])), 'VEC2')
    array(sea['indices'], triangles.ravel(), 'SCALAR')

    hills = primitive(doc, 'SF island')
    attrs = hills['attributes']
    positions, colors, triangles = coast
    array(attrs['POSITION'], gltf_positions(positions), 'VEC3')
    # The coast is unlit. Reuse its dedicated normal stream for baked terrain colors.
    if 'COLOR_0' not in attrs:
        attrs['COLOR_0'] = attrs.pop('NORMAL')
    array(attrs['COLOR_0'], colors, 'VEC3')
    array(hills['indices'], triangles.ravel(), 'SCALAR')


def coast_light(doc, phase, cloudy):
    material = doc['materials'][primitive(doc, 'SF island')['material']]
    tint = {'day': (1,1,1), 'sunrise': (1,.78,.71), 'sunset': (.91,.65,.56),
            'night': (.057,.071,.11)}[phase]
    factor = .80 if cloudy else 1.
    material['pbrMetallicRoughness'] = dict(baseColorFactor=[*(c*factor for c in tint),1],
                                            metallicFactor=0, roughnessFactor=1)
    material.pop('emissiveFactor', None)
    material.setdefault('extensions', {})['KHR_materials_unlit'] = {}
    used = doc.setdefault('extensionsUsed', [])
    if 'KHR_materials_unlit' not in used:
        used.append('KHR_materials_unlit')


def replace_water(doc, changes, name, data):
    image = next(i for i in doc['images'] if i['name'] == name)
    image['mimeType'] = 'image/jpeg'
    changes[image['bufferView']] = data


def repack(doc, body, changes):
    # Preserve layout order, including the saved original-interior prefix used
    # by sf_skyline.replace_exterior. Only rewritten views can change length.
    result = bytearray()
    cursor = 0
    for index, view in sorted(enumerate(doc['bufferViews']), key=lambda pair: pair[1].get('byteOffset', 0)):
        start = view.get('byteOffset', 0)
        end = start + view['byteLength']
        assert start >= cursor and end <= len(body)
        result.extend(body[cursor:start])
        data = changes.get(index, body[start:end])
        view.update(byteOffset=len(result), byteLength=len(data))
        result.extend(data)
        result.extend(bytes(-len(result)%4))
        cursor = (end+3)//4*4
    result.extend(body[cursor:])
    doc['buffers'][0]['byteLength'] = len(result)
    return result


def header(doc):
    data = json.dumps(doc, separators=(',', ':')).encode()
    return data + b' '*(-len(data)%4)


def read_base(path):
    original = path.read_bytes()
    size = struct.unpack_from('<I', original, 12)[0]
    return json.loads(original[20:20+size]), original[28+size:]


def refresh():
    base = ASSETS/'collection-room.glb'
    doc, body = read_base(base)
    water, coast = water_geometry(), coast_geometry()
    default = encode_water('day', False)

    def update(doc, full_body, phase, cloudy, variant):
        changes = {}
        replace_geometry(doc, changes, water, coast)
        coast_light(doc, phase, cloudy)
        replace_water(doc, changes, 'sf-SF-bay-water', default)
        if variant:
            mat = doc['materials'][primitive(doc, 'SF bay water')['material']]
            texture = mat['pbrMetallicRoughness']['baseColorTexture']['index']
            name = doc['images'][doc['textures'][texture]['source']]['name']
            replace_water(doc, changes, name, default if (phase, cloudy)==('day', False)
                          else encode_water(phase, cloudy))
        return repack(doc, full_body, changes)

    new_base = update(doc, body, 'day', False, False)
    meta = header(doc)
    outputs = {base: struct.pack('<4sIIII', b'glTF', 2, 28+len(meta)+len(new_base), len(meta), 0x4e4f534a)
               + meta + struct.pack('<II', len(new_base), 0x004e4942) + new_base}
    for phase in ('day', 'sunrise', 'sunset', 'night'):
        for cloudy in (False, True):
            path = ASSETS/'atmosphere'/(phase + ('-cloud' if cloudy else '') + '.look')
            old = path.read_bytes()
            size = struct.unpack_from('<I', old)[0]
            look = json.loads(old[4:4+size])
            merged = update(look, body+old[4+size:], phase, cloudy, True)
            assert merged[:len(new_base)] == new_base, f'{path.name} has incompatible base geometry'
            meta = header(look)
            outputs[path] = struct.pack('<I', len(meta)) + meta + merged[len(new_base):]
    for path, data in outputs.items():
        path.write_bytes(data)


if __name__ == '__main__':
    refresh()
