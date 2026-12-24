"""Build Niu from a grid of original cuboids, including the shelf and animated GLBs.

Run with NumPy. The asset slug stays stable for saved collections and valley routes.
Use render_niu.py afterwards for the picker and the framed reward.
"""
import math
import struct
import zlib

import numpy as np
from bake_wearable_motion import bake
from import_world_models import ASSETS, add_swim_height_mask, write_glb

UNIT = .98 / 40
# The face looks down local +Z, just like the shelf and the valley walker.
BONES = {
    "Body": (None, (0, 0, 0)),
    "Neck": ("Body", (0, 19, 0)),
    "Head": ("Neck", (0, 21, 0)),
    "ArmL": ("Body", (-8.5, 18, 0)),
    "ArmR": ("Body", (8.5, 18, 0)),
    "LegL": ("Body", (-4, 9, 0)),
    "LegR": ("Body", (4, 9, 0)),
    "Tail": ("Body", (0, 12, -6)),
}
GOLD, SUN, LIGHT, HONEY = "F5B438", "FFCD4C", "FFDC74", "E3992F"
CREAM, MILK = "FFE8A6", "FFF4D1"
MAPLE, COCOA, TOAST, INK = "A55E32", "6B3928", "CC8441", "301F25"
ROSE, BLUSH, PINK, LIP = "EC8B8F", "FFACA6", "FFC5B8", "BD5A64"
parts = []


def block(bone, center, size, color, pattern=None):
    parts.append((bone, np.array(center), np.array(size), color, pattern))


def build():
    # The asymmetric blaze folds over the crown. Butterscotch patches wrap the
    # sides and back so that the player sees the pattern while following Niu.
    def face(x, y, z):
        if z > 7:
            if y >= 31 and -4 <= x < 2 or y >= 29 and -2 <= x < 1 or y >= 34 and -5 <= x < 4:
                return MILK
            if x < -4 and y >= 29 or x < -7 and y >= 26:
                return HONEY
            if y <= 22:
                return GOLD
        if x > 9 and (y < 26 and z < 2 or y < 29 and z < -3):
            return CREAM
        if x < -9 and y >= 28 and z > -2:
            return HONEY
        if z < -7:
            if x > 3 and y < 27 or x > 6 and y < 30 or 1 < x < 5 and y < 24:
                return CREAM
            if x < -3 and y > 30 or x < -6 and y > 26 or -5 < x < 0 and 32 < y < 35:
                return HONEY
            if -3 < x < 2 and 24 < y < 28 or -5 < x < -1 and 25 < y < 27:
                return GOLD
        if y > 34 and z > 7 and x > 2:
            return LIGHT
        if y > 35 and -4 <= x < 2 and z > -3:
            return MILK
        return SUN

    def coat(x, y, z):
        # Shade the chest under the overhanging head and separate the arms.
        if y >= 18 or (abs(x) >= 6.5 and z > 5):
            return CREAM if abs(x)<3 and z>5 else HONEY
        if z > 5 and abs(x) < (5 if 9 < y < 16 else 3):
            return MILK if y > 10 else CREAM
        if z < -5:
            if x < -2 and y < 14 or x < -4 and y < 17 or -3 < x < 0 and y < 11:
                return CREAM
            if x > 2 and y >= 15 or x > 4 and y >= 12:
                return HONEY
        if x < -7 and z < -2 and y < 14:
            return CREAM
        return GOLD

    block("Body", (0, 13, 0), (15, 14, 12), GOLD, coat)
    block("Body", (0, 6, 0), (13, 2, 10), HONEY)
    block("Neck", (0, 20, 0), (12, 3, 10), HONEY)
    block("Head", (0, 28, 0), (20, 16, 16), SUN, face)
    # Short ivory forelock, two heights, softened cheek pixels.
    block("Head", (-1, 36.5, 1), (5, 1, 7), CREAM)
    block("Head", (-2, 37.5, 0), (3, 1, 4), MILK)
    for sign, suffix in [(-1, "L"), (1, "R")]:
        def head(x, y, z, w, h, d, color):
            block("Head", (sign*x, y, z), (w,h,d), color)
        # Stepped horns, broad ears, pink linings and light-catching rims.
        head(7.5, 36.5, -2.5, 3, 3, 4, MAPLE)
        head(9, 38, -2.5, 2, 2, 3, TOAST)
        head(9.5, 39.5, -2.5, 1, 1, 2, "F2B96F")
        head(12, 30, -.5, 4, 4, 5, GOLD)
        head(14.5, 30.5, -.5, 1, 3, 4, HONEY)
        head(12, 30, 2.05, 3, 2, .3, BLUSH)
        head(11, 29.5, 2.24, 1, 1, .18, ROSE)
        head(12.5, 32, .5, 5, 1, 3, LIGHT)
        # Square eyes with warm lower irises and offset catchlights.
        head(5.5, 28, 8.09, 3, 4, .24, INK)
        head(5.5, 26.5, 8.24, 2, 1, .12, COCOA)
        block("Head", (sign*5.5-.73, 29, 8.27), (1.25, 1.25, .19), "FFFCED")
        head(7.5, 25, 8.07, 3, 1.5, .17, ROSE)
        head(8.5, 25.25, 8.2, 1, 1, .12, BLUSH)
        arm = "Arm" + suffix
        leg = "Leg" + suffix
        block(arm, (sign*9.15, 14.7, .1), (3.7, 8.6, 6), GOLD)
        block(arm, (sign*9.25, 10.3, .1), (3.4, 2.4, 5.5), CREAM)
        block(arm, (sign*9.25, 8.8, .45), (3.5, 2.6, 5.6), BLUSH)
        block(arm, (sign*9.25, 8.4, 3.26), (.45, 1.8, .1), LIP)
        block(leg, (sign*4, 5.7, 0), (6, 6.6, 7), GOLD)
        block(leg, (sign*4, 3, 0), (5.9, 2, 6.9), CREAM)
        block(leg, (sign*4, 1.35, .55), (6.2, 2.7, 7.9), ROSE)
        for half in (-1,1):
            block(leg, (sign*4 + half*1.55, 1.4, 3.48), (2.86, 2.7, 2.2), PINK)
        block(leg, (sign*4, .32, .55), (6.22, .64, 7.94), "C77270")
    # A broad, two-tone snout with a small stepped smile and separate nostrils.
    block("Head", (0, 23.1, 9.45), (12, 5.8, 3.5), BLUSH)
    block("Head", (0, 25.9, 9.25), (10, 1, 3.7), PINK)
    block("Head", (0, 20.45, 9.35), (10, 1.1, 3.85), ROSE)
    for side in (-1,1):
        block("Head", (side*3.65, 24, 11.25), (1.65, 1.55, .25), "804243")
        block("Head", (side*2.35, 22.28, 11.26), (.75,.7,.23), COCOA)
    block("Head", (0, 21.74, 11.27), (4, .64, .21), COCOA)
    block("Tail", (0, 10, -6.55), (1.5, 5, 1.5), HONEY)
    block("Tail", (.5, 7, -7.5), (1.5, 2.5, 1.5), GOLD)
    block("Tail", (1, 5, -7.5), (3, 3, 3), MAPLE)
    block("Tail", (1, 3.5, -7.5), (2, 1, 2), COCOA)


def mesh():
    vertices, normals, colors, joints, indices = [], [], [], [], []
    # Rectangular runs of equal coat colour share a single quad. The whole cow
    # uses one texture and draw, with no separate eye or spot materials.
    for bone, center, size, tone, pattern in parts:
        for axis in range(3):
            for sign in (-1, 1):
                i, j = (axis+1)%3, (axis+2)%3
                if sign < 0:
                    i,j = j,i
                normal = np.eye(3)[axis]*sign
                start = center-size/2
                if sign > 0:
                    start[axis] += size[axis]
                nx, ny = (int(size[i]), int(size[j])) if pattern else (1,1)
                u, v = np.eye(3)[i]*size[i]/nx, np.eye(3)[j]*size[j]/ny
                grid = [[pattern(*(start+(x+.5)*u+(y+.5)*v)) if pattern else tone
                         for x in range(nx)] for y in range(ny)]
                for y in range(ny):
                    for x in range(nx):
                        color = grid[y][x]
                        if not color:
                            continue
                        w = h = 1
                        while x+w<nx and grid[y][x+w]==color:
                            w += 1
                        while y+h<ny and grid[y+h][x:x+w]==[color]*w:
                            h += 1
                        for row in grid[y:y+h]:
                            row[x:x+w] = [None]*w
                        p = start + x*u + y*v
                        tint = [(.90,.96),(.76,1.06),(.94,1.)][axis][int(sign>0)]
                        rgb = tuple(min(255, round(b*tint)) for b in bytes.fromhex(color))
                        n = len(vertices)
                        vertices.extend([p,p+w*u,p+w*u+h*v,p+h*v])
                        indices.extend([n,n+1,n+2,n,n+2,n+3])
                        colors.extend([rgb]*4)
                        normals.extend([normal]*4)
                        joints.extend([[list(BONES).index(bone),0,0,0]]*4)
    return np.array(vertices)*UNIT, normals, colors, joints, indices


def palette(colors):
    # Eight identical texels around each UV protect the palette from filtering.
    choices = list(dict.fromkeys(colors))
    cols = 16
    rows = math.ceil(len(choices)/cols)
    uv = [((i%cols+.5)/cols,(i//cols+.5)/rows) for i in map(choices.index,colors)]
    choices.extend([(0,0,0)]*(rows*cols-len(choices)))
    pixels = np.array(choices, dtype='u1').reshape(rows,cols,3).repeat(16,0).repeat(16,1)
    def chunk(label, data):
        return struct.pack('>I',len(data))+label+data+struct.pack('>I',zlib.crc32(label+data))
    data = b''.join(b'\0'+row.tobytes() for row in pixels)
    header = struct.pack('>IIBBBBB',cols*16,rows*16,8,2,0,0,0)
    png = b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',header)+chunk(b'IDAT',zlib.compress(data))+chunk(b'IEND',b'')
    return uv, png

def write_model(path, animated):
    positions, normals, colors, joints, indices = mesh()
    uv, png = palette(colors)
    body = bytearray()
    views, accessors = [], []

    def view(data, target=None):
        body.extend(bytes(-len(body)%4))
        item = dict(buffer=0, byteOffset=len(body), byteLength=len(data))
        if target:
            item['target'] = target
        views.append(item)
        body.extend(data)
        return len(views)-1

    def array(values, shape, kind=5126, target=None, bounds=False):
        data = np.asarray(values, {5126:'<f4',5123:'<u2',5121:'u1'}[kind])
        desc = dict(bufferView=view(data.tobytes(),target),componentType=kind,count=len(data),type=shape)
        if bounds:
            desc.update(min=np.atleast_1d(data.min(0)).tolist(),max=np.atleast_1d(data.max(0)).tolist())
        accessors.append(desc)
        return len(accessors)-1

    attrs = {'POSITION':array(positions,'VEC3',target=34962,bounds=True),
             'NORMAL':array(normals,'VEC3',target=34962),'TEXCOORD_0':array(uv,'VEC2',target=34962)}
    primitive = dict(attributes=attrs,indices=array(indices,'SCALAR',5123,34963),material=0)
    nodes = [dict(name="Niu",mesh=0)]
    roots = [0]
    doc = dict(asset=dict(version='2.0',generator='Blindbox Home / Niu'),scene=0,scenes=[dict(nodes=roots)],
               nodes=nodes,meshes=[dict(name='Niu',primitives=[primitive])],bufferViews=views,accessors=accessors,
               images=[dict(mimeType='image/png',bufferView=view(png))],
               textures=[dict(source=0,sampler=0)],samplers=[dict(magFilter=9728,minFilter=9728)],
               materials=[dict(name='Honey and cream',pbrMetallicRoughness=dict(
                   metallicFactor=0,roughnessFactor=.86,baseColorTexture=dict(index=0)),
                   # The valley receives much less indirect light than the shelf.
                   emissiveTexture=dict(index=0),emissiveFactor=[.82 if animated else .60]*3)])
    if animated:
        attrs.update(JOINTS_0=array(joints,'VEC4',5123,34962),
                     WEIGHTS_0=array([[1,0,0,0]]*len(joints),'VEC4',target=34962))
        add_swim_height_mask(doc,body)
        ids = {name:k+1 for k,name in enumerate(BONES)}
        rest = {name:np.array(offset)*UNIT for name,(_,offset) in BONES.items()}
        inverse = []
        for name,(parent,_) in BONES.items():
            pos = rest[name] - (rest[parent] if parent else 0)
            nodes.append(dict(name='Niu:'+name,translation=pos.tolist()))
            if parent:
                nodes[ids[parent]].setdefault('children',[]).append(ids[name])
            else:
                roots.append(ids[name])
            bind = np.eye(4)
            bind[:3,3] = -rest[name]
            inverse.append(bind.T.flatten())
        nodes[0]['skin'] = 0
        doc['skins'] = [dict(name='Niu',skeleton=ids['Body'],joints=list(ids.values()),
                             inverseBindMatrices=array(inverse,'MAT4'))]
        doc['animations'] = []
        for name,seconds in [('Walk',.96), ('Run',.72), ('Jump',.70)]:
            times = np.linspace(0,seconds,33)
            phase = times*(math.tau/seconds)
            wave = np.sin(phase)
            airborne = np.sin(phase/2)**2
            run, jump = name=='Run', name=='Jump'
            keys = array(times,'SCALAR',bounds=True)
            channels, samplers = [], []
            def track(bone, path, values):
                output = array(values, 'VEC4' if path=='rotation' else 'VEC3')
                channels.append(dict(sampler=len(samplers),target=dict(node=ids[bone],path=path)))
                samplers.append(dict(input=keys,output=output,interpolation='LINEAR'))
            def rotate(bone,axis,angle):
                q = np.zeros((len(times),4))
                q[:,axis] = np.sin(angle/2)
                q[:,3] = np.cos(angle/2)
                track(bone,'rotation',q)

            # Standing is exactly frame zero of Walk. The root follows the game's
            # surveyed ground height. Only the torso bobs relative to the legs.
            bounce = .016*airborne if jump else (.028 if run else .014)*wave**2
            track('Body','translation',np.column_stack((0*wave,bounce,0*wave)))
            rotate('Neck',1,.042*wave)
            rotate('Head',2,.034*wave if not jump else .08*airborne)
            rotate('Tail',2,.51*wave)
            for sign,side in [(-1,'L'),(1,'R')]:
                arm, leg = 'Arm'+side, 'Leg'+side
                angle = sign*((.46*airborne) if jump else (.76 if run else .44)*wave)
                rotate(leg,0,angle)
                if jump:
                    rotate(arm,2,sign*1.62*airborne)
                else:
                    rotate(arm,0,-angle*.93)
                # Counter the rotated foot's lowest corner, then lift only the
                # advancing hoof. The planted hoof stays on the ground plane.
                reach = np.where(angle>0,4.57,3.42)
                lift = UNIT*(reach*np.abs(np.sin(angle)) - 9*(1-np.cos(angle)))
                lift += .032*airborne if jump else (.065 if run else .037)*np.maximum(0,-sign*np.cos(phase))**2 * (1 if run else np.sin(phase/2)**2)
                pose = np.tile(rest[leg], (len(times),1))
                pose[:,1] += lift-bounce
                track(leg,'translation',pose)
            doc['animations'].append(dict(name=name,channels=channels,samplers=samplers))
    write_glb(path,doc,body)
    print(path.name, len(indices)//3, 'triangles',path.stat().st_size,'bytes')


if __name__ == '__main__':
    build()
    write_model(ASSETS/'figures/niu-lai.glb',False)
    actor = ASSETS/'worlds/niu-lai/actor.glb'
    write_model(actor,True)
    bake(actor,ASSETS/'accessory-motion/niu-lai.bin')
