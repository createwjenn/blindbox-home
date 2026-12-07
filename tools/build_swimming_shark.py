"""Make the in-world swimmer from the supplied textured shark, in metres facing +Z."""
import argparse
import io
import json
import struct
from collections import defaultdict
from pathlib import Path

import numpy as np
from PIL import Image

from import_world_models import ASSETS, write_glb


def smooth(x):
    x = np.clip(x, 0, 1)
    return x*x*(3-2*x)


def trim_shoes(pos, normal, uv, faces):
    # Only cut underneath the torso; the lower tail lobe remains intact.
    cut = -.36 + .163*smooth((pos[:,2]+.24)/.15)
    distance = pos[:,1]-cut
    v = np.column_stack((pos, normal, uv))
    out = list(v)
    keep = (distance[faces]>=0)
    tris = faces[keep.all(1)].tolist()
    cuts, edges = {}, []
    def crossing(i,j):
        key = tuple(sorted((i,j)))
        if key not in cuts:
            t = distance[i]/(distance[i]-distance[j])
            cuts[key] = len(out)
            out.append(v[i]+t*(v[j]-v[i]))
        return cuts[key]
    for tri in faces[keep.any(1)&~keep.all(1)]:
        poly, edge = [], []
        for i,j in zip(tri, np.roll(tri,-1)):
            if distance[i]>=0:
                poly.append(i)
            if (distance[i]>=0)!=(distance[j]>=0):
                k = crossing(i,j)
                poly.append(k)
                edge.append(k)
        tris.extend([poly[0],poly[j],poly[j+1]] for j in range(1,len(poly)-1))
        edges.append(edge)
    # Weld the cross-section across texture seams before closing each opening.
    groups = defaultdict(set)
    rep = {}
    for seg in edges:
        a,b = [tuple(np.round(out[i][:3],5)) for i in seg]
        rep[a],rep[b] = seg
        groups[a].add(b)
        groups[b].add(a)
    todo = set(groups)
    caps = []
    while todo:
        seen, stack = set(),[next(iter(todo))]
        while stack:
            k = stack.pop()
            if k in seen:
                continue
            seen.add(k)
            stack.extend(groups[k]-seen)
        todo -= seen
        center = np.mean([out[rep[k]] for k in seen],axis=0)
        center[1] -= .009
        center[3:6] = [0,-1,0]
        anchor = len(out)
        out.append(center)
        for a in seen:
            for b in groups[a]:
                if a>=b:
                    continue
                i,j = rep[a],rep[b]
                if np.cross(out[i][:3]-center[:3],out[j][:3]-center[:3])[1]>0:
                    i,j = j,i
                caps.append([anchor,i,j])
    indices = np.array(tris+caps)
    ids,ix = np.unique(indices,return_inverse=True)
    return np.asarray(out)[ids], ix.reshape(-1,3), len(tris)


def build(source, dest):
    raw = source.read_bytes()
    n = struct.unpack_from('<I',raw,12)[0]
    doc = json.loads(raw[20:20+n])
    binary = raw[28+n:]
    def view(i):
        v = doc['bufferViews'][i]
        at = v.get('byteOffset',0)
        return binary[at:at+v['byteLength']]
    def array(i):
        a = doc['accessors'][i]
        width = {'VEC3':3,'VEC2':2,'SCALAR':1}[a['type']]
        dtype = {5125:'<u4',5126:'<f4',5123:'<u2'}[a['componentType']]
        return np.frombuffer(view(a['bufferView']),dtype,a['count']*width,a.get('byteOffset',0)).reshape(-1,width)
    p, = doc['meshes'][0]['primitives']
    a = p['attributes']
    v, faces, main = trim_shoes(array(a['POSITION'])[:,[1,2,0]],array(a['NORMAL'])[:,[1,2,0]],
                                 array(a['TEXCOORD_0']),array(p['indices']).reshape(-1,3))
    v[:,1] += .325
    x,y,z = v[:,:3].T
    tail = smooth((-z-.11)/.16)
    tip = smooth((-z-.27)/.17)
    fin = smooth((abs(x)-.14)/.15)*(1-smooth((abs(z+.02)-.11)/.11))
    weights = np.column_stack((1-tail-fin*(1-tail),tail*(1-tip),tail*tip,fin*(1-tail)))
    joints = np.zeros((len(v),4),'u1')
    joints[:,1:3] = [1,2]
    joints[:,3] = np.where(x<0,3,4)
    pivots = np.array([[0,0,0],[0,.34,-.16],[0,.34,-.32],[-.14,.31,-.02],[.14,.31,-.02]])
    names = ['Body','Tail','TailTip','LeftFin','RightFin']
    parents = [None,0,1,0,0]
    nodes = [{'name':'Swimming shark','mesh':0,'skin':0}]
    for i,name in enumerate(names):
        local = pivots[i] if parents[i] is None else pivots[i]-pivots[parents[i]]
        nodes.append(dict(name=name,translation=local.tolist()))
    nodes[1]['children'] = [2,4,5]
    nodes[2]['children'] = [3]
    payload,views,acc = bytearray(),[],[]
    def append(blob):
        payload.extend(bytes(-len(payload)%4))
        views.append(dict(buffer=0,byteOffset=len(payload),byteLength=len(blob)))
        payload.extend(blob)
        return len(views)-1
    def accessor(values, kind, dtype='<f4', bounds=False):
        vals = np.asarray(values,dtype=dtype)
        a = dict(bufferView=append(vals.tobytes()),componentType={'<f4':5126,'<u4':5125,'u1':5121}[dtype],
                 count=len(vals),type=kind)
        if bounds:
            a.update(min=vals.reshape(len(vals),-1).min(0).tolist(),max=vals.reshape(len(vals),-1).max(0).tolist())
        acc.append(a)
        return len(acc)-1
    attrs = dict(POSITION=accessor(v[:,:3],'VEC3',bounds=True), NORMAL=accessor(v[:,3:6],'VEC3'),
                 TEXCOORD_0=accessor(v[:,6:],'VEC2'), JOINTS_0=accessor(joints,'VEC4','u1'),
                 WEIGHTS_0=accessor(weights,'VEC4'))
    prim = [dict(attributes=attrs,indices=accessor(f.flatten(),'SCALAR','<u4'),material=i)
            for i,f in enumerate([faces[:main],faces[main:]]) if len(f)]
    inverse = np.tile(np.eye(4),(len(pivots),1,1))
    inverse[:,3,:3] = -pivots  # glTF matrices are serialized column-major.
    bind = accessor(inverse,'MAT4')
    times = np.linspace(0,2,49)
    time = accessor(times,'SCALAR',bounds=True)
    channels,samplers = [],[]
    for joint,axis,amp,phase in [(1,1,12,0),(2,1,16,-.8),(3,2,5,-.4),(4,2,-5,-.4)]:
        theta = np.deg2rad(amp)*np.sin(times*np.pi+phase)/2
        q = np.zeros((len(times),4))
        q[:,axis],q[:,3] = np.sin(theta),np.cos(theta)
        channels.append(dict(sampler=len(samplers),target=dict(node=joint+1,path='rotation')))
        samplers.append(dict(input=time,output=accessor(q,'VEC4'),interpolation='LINEAR'))
    img = doc['images'][0]
    mats = doc['materials']
    # Match the other in-world rigs' fill lighting under the temple canopy.
    mats[0].update(emissiveTexture={'index':0},emissiveFactor=[.40,.43,.47])
    mats.append(dict(name='Underside',emissiveFactor=[.19,.21,.23],doubleSided=True,pbrMetallicRoughness=dict(
        baseColorFactor=[.46,.48,.51,1],metallicFactor=0,roughnessFactor=.9)))
    # The PICO character loader uploads a single texture per rig. Use the
    # proven 2048 character-atlas size and keep the reduced sRGB paint lossless.
    with Image.open(io.BytesIO(view(img['bufferView']))) as original:
        texture = original.convert('RGB').resize((2048,2048),Image.Resampling.LANCZOS)
    png = io.BytesIO()
    texture.save(png,'PNG',compress_level=4)
    result = dict(asset=dict(version='2.0'),scene=0,scenes=[dict(nodes=[0,1])],nodes=nodes,
                  meshes=[dict(primitives=prim)],materials=mats,skins=[dict(joints=[1,2,3,4,5],skeleton=1,inverseBindMatrices=bind)],
                  animations=[dict(name='Swim',channels=channels,samplers=samplers)],
                  images=[dict(mimeType='image/png',bufferView=append(png.getvalue()))],
                  textures=doc['textures'],samplers=[dict(magFilter=9729,minFilter=9987,wrapS=10497,wrapT=10497)],bufferViews=views,accessors=acc)
    write_glb(dest,result,payload)
    print(f'{len(v):,} vertices, {main:,} textured faces and {len(faces)-main} underside faces; one Swim loop.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source',type=Path)
    build(parser.parse_args().source,ASSETS/'worlds/tralalero-tralala/swimming-shark.glb')
