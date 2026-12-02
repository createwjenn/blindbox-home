"""Build the glazed ceramic tabletop bank in metres, Y up."""
import json
import math
import struct
from pathlib import Path


def build_bank():
    positions, indices = [], []
    rings, sectors = 20, 32
    for j in range(rings + 1):
        latitude = math.pi * j / rings
        for i in range(sectors + 1):
            angle = math.tau * i / sectors
            positions.extend((math.sin(latitude) * math.cos(angle), math.cos(latitude),
                              math.sin(latitude) * math.sin(angle)))
    for j in range(rings):
        for i in range(sectors):
            a = j * (sectors + 1) + i
            b = a + sectors + 1
            indices.extend((a, a + 1, b, a + 1, b + 1, b))
    xyz = struct.pack(f'<{len(positions)}f', *positions)
    faces = struct.pack(f'<{len(indices)}H', *indices)
    binary = xyz + faces
    materials, meshes, nodes = [], [], []
    for name, rgb in [('Blush porcelain', (.96, .48, .49)), ('Rose glaze', (.85, .26, .31)),
                      ('Espresso', (.055, .019, .018)), ('Ivory', (1, .93, .8))]:
        materials.append(dict(name=name, pbrMetallicRoughness=dict(baseColorFactor=[*rgb, 1],
                         metallicFactor=.04, roughnessFactor=.25), emissiveFactor=[v*.15 for v in rgb]))
        meshes.append(dict(primitives=[dict(attributes=dict(POSITION=0, NORMAL=0),
                                            indices=1, material=len(materials)-1)]))

    def oval(name, at, radii, glaze=0, tilt=0):
        nodes.append(dict(name=name, mesh=glaze, translation=at, scale=radii,
                          rotation=[0, 0, math.sin(tilt/2), math.cos(tilt/2)]))

    oval('Belly', [0, .095, -.015], [.106, .084, .134])
    oval('Face', [0, .109, .075], [.086, .078, .073])
    oval('Snout', [0, .099, .145], [.046, .03, .022], 1)
    oval('Coin slot', [0, .179, -.015], [.031, .002, .005], 2)
    for side in (-1, 1):
        oval('Ear', [side*.057, .175, .075], [.024, .043, .016], tilt=-side*.35)
        oval('Inner ear', [side*.057, .178, .087], [.014, .028, .006], 1, -side*.35)
        oval('Eye', [side*.046, .133, .131], [.008, .009, .006], 2)
        oval('Glint', [side*.046-.002, .136, .136], [.0024]*3, 3)
        oval('Nostril', [side*.017, .1, .165], [.006, .008, .002], 2)
        for z in (-.073, .065):
            oval('Foot', [side*.059, .025, z], [.023, .025, .025])
    for i in range(17):
        angle = i * math.tau / 14
        oval('Curled tail', [.014*math.sin(angle), .109+.014*math.cos(angle), -.14-i*.0011], [.006]*3)
    doc = dict(asset=dict(version='2.0'), scene=0, scenes=[dict(nodes=list(range(len(nodes))))],
               nodes=nodes, meshes=meshes, materials=materials, buffers=[dict(byteLength=len(binary))],
               bufferViews=[dict(buffer=0, byteLength=len(xyz), target=34962),
                            dict(buffer=0, byteOffset=len(xyz), byteLength=len(faces), target=34963)],
               accessors=[dict(bufferView=0, componentType=5126, count=len(positions)//3,
                               type='VEC3', min=[-1]*3, max=[1]*3),
                          dict(bufferView=1, componentType=5123, count=len(indices), type='SCALAR')])
    meta = json.dumps(doc, separators=(',', ':')).encode()
    meta += b' ' * (-len(meta) % 4)
    return (struct.pack('<4sIIII', b'glTF', 2, 28+len(meta)+len(binary), len(meta), 0x4E4F534A)
            + meta + struct.pack('<II', len(binary), 0x004E4942) + binary)


if __name__ == '__main__':
    out = Path(__file__).resolve().parents[1] / 'app/src/main/assets/furniture/piggy-bank.glb'
    out.write_bytes(build_bank())
