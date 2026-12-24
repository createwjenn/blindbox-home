"""Build the apartment flybys with baked dimensions, +Z forward, and one material per part."""
from math import cos, sin, tau
import numpy as np
from import_world_models import ASSETS, write_glb

OUT = ASSETS / "atmosphere"
white, pearl, blue, ink, red = (0.93, .96, 1), (.57, .69, .79), (.035, .20, .53), (.009, .023, .055), (.94, .14, .06)


class Model:
    def __init__(self):
        self.positions, self.colors, self.normals = [], [], []

    def face(self, color, *points):
        a, b, c = np.asarray(points[:3])
        normal = np.cross(b-a, c-a)
        normal /= np.linalg.norm(normal)
        for i in range(1, len(points)-1):
            self.positions.extend([points[0], points[i], points[i+1]])
            self.normals.extend([normal]*3)
            self.colors.extend([color]*3)

    def shell(self, x, y, rings, color, segments=16):
        last = None
        for z, radius, rise in rings:
            row = [(x+radius*cos(tau*i/segments), y+rise+radius*sin(tau*i/segments), z)
                   for i in range(segments)]
            if last:
                for i in range(segments):
                    shade = color(i, z) if callable(color) else color
                    self.face(shade, last[i-1], last[i], row[i], row[i-1])
            last = row

    def export(self, name):
        doc = dict(asset=dict(version="2.0"), scene=0, scenes=[dict(nodes=[0])],
                   nodes=[dict(mesh=0, name=name)], accessors=[], bufferViews=[],
                   extensionsUsed=["KHR_materials_unlit"],
                   materials=[dict(doubleSided=True, extensions={"KHR_materials_unlit": {}})],
                   meshes=[dict(name=name, primitives=[dict(material=0, indices=3,
                          attributes=dict(POSITION=0, NORMAL=1, COLOR_0=2))])])
        binary = bytearray()
        for i, data in enumerate([self.positions, self.normals, self.colors, range(len(self.positions))]):
            a = np.array(data, '<u2' if i == 3 else '<f4')
            assert np.isfinite(a).all()
            doc["bufferViews"].append(dict(buffer=0, byteOffset=len(binary), byteLength=a.nbytes))
            doc["accessors"].append(dict(bufferView=i, type='SCALAR' if i == 3 else 'VEC3',
                                         componentType=5123 if i == 3 else 5126, count=len(a)))
            if i == 0:
                doc["accessors"][0].update(min=a.min(0).tolist(), max=a.max(0).tolist())
            binary.extend(a.tobytes())
        write_glb(OUT / (name+'.glb'), doc, binary)
        print(name, len(self.positions)//3, "triangles")


def airliner():
    jet = Model()
    # A tapered 13:1 fuselage with a raised tail cone. Tint the underside
    # directly so a distant aircraft does not need a light or a shadow pass.
    def livery(i, z):
        if z > 1.10 and z < 1.29 and i in (1, 2, 7, 8):
            return ink
        return white if 1 <= i <= 8 else (blue if i in (9, 0) else pearl)
    jet.shell(0, 0, [(-1.46,.006,.062),(-1.25,.048,.045),(-.85,.105,0),
                      (.94,.105,0),(1.09,.098,0),(1.22,.083,-.005),
                      (1.30,.060,-.014),(1.36,.027,-.020),(1.37,.002,-.020)], livery)
    jet.face(blue, (0.,.04,-.89),(0.,.405,-1.32),(0.,.405,-1.46),(0.,.047,-1.38))
    jet.face(red, (0.,.405,-1.32),(0.,.46,-1.38),(0.,.46,-1.47),(0.,.405,-1.46))
    for s in (-1, 1):
        jet.face(pearl, (0.,-.03,.34),(s*1.15,.05,-.385),(s*1.15,.05,-.49),(0.,-.025,-.25))
        jet.face(red, (s*1.15,.05,-.385),(s*1.19,.17,-.47),(s*1.19,.17,-.54),(s*1.15,.05,-.49))
        jet.face(white, (0.,.047,-.91),(s*.444,.11,-1.30),(s*.444,.11,-1.37),(0.,.047,-1.235))
        jet.shell(s*.404,-.093,[(-.155,.036,0),(-.10,.069,0),(.137,.075,0),
                                (.158,.065,0)],blue,12)
        jet.shell(s*.404,-.093,[(.158,.065,0),(.159,.002,0)],ink,12)
        for k in range(19):
            z = -.76 + k*.092
            jet.face(ink,(s*.106,.009,z),(s*.106,.009,z+.032),
                     (s*.103,.036,z+.032),(s*.103,.036,z))
    jet.export("airliner")


def swallows():
    bird = Model()
    bird.shell(0,0,[(-.19,.004,0),(-.045,.04,0),(.071,.043,0),(.122,.028,.012),(.166,.002,.003)],
               lambda i,z: ink if i in range(1,5) or z>.10 else pearl, 8)
    for s, name in [(-1,"left"),(1,"right")]:
        bird.face(ink,(0.,.0,-.145),(.102*s,.0,-.283),(.036*s,.015,-.08),(0.,.012,-.061))
        wing = Model()
        wing.face(ink,(0.,.01,.065),(.20*s,.058,.085),(.236*s,.035,-.056),(0.,.0,-.10))
        wing.face(ink,(.20*s,.058,.085),(.454*s,.104,-.071),(.236*s,.035,-.056))
        wing.face(blue,(.236*s,.035,-.056),(.454*s,.104,-.071),(.202*s,.028,-.079))
        wing.export('swift-'+name)
    bird.export('swift-body')


if __name__ == '__main__':
    airliner()
    swallows()
