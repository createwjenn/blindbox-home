"""Bake metre-scaled terrain detail over the original valley paint for close headset views."""
import io
import json
import struct
from pathlib import Path

import numpy as np
from PIL import Image, ImageFilter

from import_world_models import write_glb
from valley_course import floor_grade


def material_relief(panorama):
    # Local albedo variation from the reference's grass cap, exposed soil, and pale stone.
    image = Image.open(panorama).convert('RGB')
    patches = []
    for box in [(651,1592,923,1710),(1010,1322,1175,1425),(2427,1454,2473,1486)]:
        patch = image.crop(box).convert('L')
        rgb = np.asarray(patch,dtype='f4')
        variation = rgb-np.asarray(patch.filter(ImageFilter.GaussianBlur(4)),dtype='f4')
        patches.append(np.clip(variation/max(5,np.std(variation)),-2.5,2.5))
    return patches


def terrain_page(path, patches):
    raw = path.read_bytes()
    n = struct.unpack_from('<I',raw,12)[0]
    d = json.loads(raw[20:20+n])
    if d['asset'].get('generator')=='Valley surface detail':
        return
    binary = bytearray(raw[28+n:])
    def view(i):
        v=d['bufferViews'][i]
        at=v.get('byteOffset',0)
        return bytes(binary[at:at+v['byteLength']])
    def array(i):
        a=d['accessors'][i]
        shape={'VEC2':2,'VEC3':3,'SCALAR':1}[a['type']]
        return np.frombuffer(view(a['bufferView']),{5125:'<u4',5126:'<f4'}[a['componentType']]).reshape(-1,shape)
    def append(blob,target=None):
        binary.extend(bytes(-len(binary)%4))
        record=dict(buffer=0,byteOffset=len(binary),byteLength=len(blob))
        if target: record['target']=target
        d['bufferViews'].append(record)
        binary.extend(blob)
        return len(d['bufferViews'])-1
    def accessor(data,kind):
        index=kind=='SCALAR'
        data=np.asarray(data,dtype='<u4' if index else '<f4')
        a=dict(bufferView=append(data.tobytes(),34963 if index else 34962),count=len(data),type=kind,componentType=5125 if index else 5126)
        if kind=='VEC3':
            a.update(min=data.min(0).tolist(),max=data.max(0).tolist())
        d['accessors'].append(a)
        return len(d['accessors'])-1
    p,=d['meshes'][0]['primitives']
    tri=array(p['indices']).reshape(-1,3)
    pos=array(p['attributes']['POSITION'])[tri]
    normals=array(p['attributes']['NORMAL'])[tri]
    uv=array(p['attributes']['TEXCOORD_0'])[tri]
    photo=Image.open(io.BytesIO(view(d['images'][0]['bufferView']))).convert('RGB')
    paint=np.asarray(photo.filter(ImageFilter.UnsharpMask(1,70,3)))
    x,y,z=pos.mean(1).T
    take=(x>-20)&(x<1)&(abs(z)<6)&(abs(y-.5*floor_grade(2*x))<1.2)
    if path.stem=='lake-ledge': take[:]=True
    primitives=[]
    if (~take).any():
        primitives.append(dict(p,indices=accessor(tri[~take].ravel(),'SCALAR')))
    if not take.any(): return
    pos,normals,uv=pos[take],normals[take],uv[take]
    side=np.linalg.norm(pos-np.roll(pos,1,axis=1),axis=2).max(1)
    # Bin charts by physical length so the large ledge faces get equal texel density.
    bins=np.array([12,20,36,68,100])
    sizes=bins[np.searchsorted(bins,side*220+5).clip(0,len(bins)-1)]
    for tile in np.unique(sizes):
        ids=np.flatnonzero(sizes==tile)
        columns=2048//tile
        for chunk in range(0,len(ids),columns**2):
            part=ids[chunk:chunk+columns**2]
            cols=min(columns,len(part))
            rows=(len(part)+cols-1)//cols
            pages=np.zeros((rows*cols,tile,tile,3),'u1')
            v,u=np.mgrid[:tile,:tile].astype('f4')
            u=np.clip((u-2)/(tile-5),0,1)
            v=np.clip((v-2)/(tile-5),0,1)
            total=np.maximum(1,u+v)
            bary=np.stack((1-(u+v)/total,u/total,v/total),-1)
            for first in range(0,len(part),max(1,80000//tile**2)):
                batch=part[first:first+max(1,80000//tile**2)]
                def interp(a):
                    return np.einsum('hwk,nkc->nhwc',bary,a[batch])
                xx,yy,zz=np.moveaxis(interp(pos),-1,0)
                su,sv=np.moveaxis(interp(uv),-1,0)*np.array(photo.size)[:,None,None,None]-.5
                # Bilinear source paint at every output texel, including two gutter texels.
                su=su.clip(0,photo.width-1); sv=sv.clip(0,photo.height-1)
                i,j=su.astype(int),sv.astype(int)
                du,dv=(su-i)[...,None],(sv-j)[...,None]
                ii,jj=np.minimum(i+1,photo.width-1),np.minimum(j+1,photo.height-1)
                col=((1-du)*paint[j,i]+du*paint[j,ii])*(1-dv)+((1-du)*paint[jj,i]+du*paint[jj,ii])*dv
                r,g,b=col.transpose(3,0,1,2)
                grass=((g-b-8)/36).clip(0,1)*((g-r+16)/28).clip(0,1)
                earth=((r-b-5)/40).clip(0,1)*(1-grass)
                n=np.abs(normals[batch].mean(1))
                axis=n.argmax(1)[:,None,None]
                s=np.where(axis==0,zz,xx)
                t=np.where(axis==1,zz,-yy)
                grain=np.zeros_like(s)
                for patch,weight,span in zip(patches,[grass,earth,1-grass-earth],[.72,.46,.31]):
                    def sample(a,length):
                        return np.rint((1-abs((a/span)%2-1))*(length-1)).astype(int)
                    grain+=weight*patch[sample(t,patch.shape[0]),sample(s,patch.shape[1])]
                # A finer square grain stays registered across the grass caps and block faces.
                a=np.floor(s*49); b=np.floor(t*49)
                flecks=np.mod(np.sin(a*31.7+b*43.9)*43758.5,1)-.5
                gain=1+grain*.074+flecks*.105
                pages[first:first+len(batch)]=np.rint(col*gain[...,None]).clip(0,255).astype('u1')
            pixels=pages.reshape(rows,cols,tile,tile,3).transpose(0,2,1,3,4).reshape(rows*tile,cols*tile,3)
            photo_bytes=io.BytesIO()
            Image.fromarray(pixels).save(photo_bytes,'JPEG',quality=94,subsampling=0)
            tex=len(d['textures'])
            d['textures'].append(dict(source=len(d['images']),sampler=0))
            d['images'].append(dict(bufferView=append(photo_bytes.getvalue()),mimeType='image/jpeg'))
            m=dict(d['materials'][0],pbrMetallicRoughness=dict(d['materials'][0]['pbrMetallicRoughness'],baseColorTexture=dict(index=tex)))
            mat=len(d['materials']);d['materials'].append(m)
            k=np.arange(len(part))
            off=np.stack((k%cols,k//cols),axis=1)[:,None,:]*tile
            atlas_uv=(off+np.array([[2.5,2.5],[tile-2.5,2.5],[2.5,tile-2.5]]))/[cols*tile,rows*tile]
            attributes=dict(POSITION=accessor(pos[part].reshape(-1,3),'VEC3'),NORMAL=accessor(normals[part].reshape(-1,3),'VEC3'),
                            TEXCOORD_0=accessor(atlas_uv.reshape(-1,2),'VEC2'))
            primitives.append(dict(attributes=attributes,material=mat,indices=accessor(np.arange(3*len(part)),'SCALAR')))
    d['asset']['generator']='Valley surface detail'
    d['meshes'][0]['primitives']=primitives
    # Remove superseded indices and the old ledge atlas before uploading to the headset.
    used_a=sorted({i for prim in primitives for i in [*prim['attributes'].values(),prim['indices']]})
    used_m=sorted({prim['material'] for prim in primitives})
    used_t=[d['materials'][i]['pbrMetallicRoughness']['baseColorTexture']['index'] for i in used_m]
    images=[d['textures'][i]['source'] for i in used_t]
    for prim in primitives:
        prim['indices']=used_a.index(prim['indices'])
        prim['attributes']={k:used_a.index(i) for k,i in prim['attributes'].items()}
        prim['material']=used_m.index(prim['material'])
    d['accessors']=[d['accessors'][i] for i in used_a];d['materials']=[d['materials'][i] for i in used_m]
    d['images']=[d['images'][i] for i in images];d['textures']=[dict(source=i,sampler=0) for i in range(len(images))]
    for i,m in enumerate(d['materials']): m['pbrMetallicRoughness']['baseColorTexture']['index']=i
    fresh=bytearray();views=[]
    for obj in [*d['accessors'],*d['images']]:
        index=obj['bufferView'];blob=view(index)
        fresh.extend(bytes(-len(fresh)%4));obj['bufferView']=len(views)
        views.append(dict(d['bufferViews'][index],byteOffset=len(fresh)));fresh.extend(blob)
    d['bufferViews']=views
    write_glb(path,d,fresh)
    print(f'{path.name}: resurfaced {len(pos):,} source triangles in place.',flush=True)


def finish_valley(folder, panorama):
    patches=material_relief(panorama)
    for name in ['lake-ledge',*(f'panorama-{i}' for i in range(4))]:
        terrain_page(folder/(name+'.glb'),patches)
