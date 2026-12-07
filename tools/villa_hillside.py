"""Rebuild the two thatched cottages and planted slope beyond the villa garden."""
from collections import defaultdict
from io import BytesIO

import numpy as np
from PIL import Image
from scipy import ndimage

from import_world_models import write_glb


def smooth(t):
    t = np.clip(t, 0, 1)
    return t*t*(3-2*t)


def distant_sector(u):
    # Both guest houses straddle the longitude seam in the source photo.
    angle = ((u+.5)%1)-.5
    return smooth((angle+.113)/.039)*smooth((.146-angle)/.022)


def forest_depth(u, v, original, rays):
    # Move the distant woods outside the entire playable garden. Keep the
    # close deck, leaves beside the pond and overhead branches at their depth.
    weight = distant_sector(u)*smooth((.648-v)/.07)*smooth((v-.045)/.13)
    distance = 24/np.maximum(.12,np.hypot(rays[:,:,0],rays[:,:,2]))
    return rays/((1-weight)/original + weight/distance)[:,:,None]


def forest_paint(photo):
    # Replace the old photographed huts behind the freestanding cottages.
    # Sample native woodland around the opposite bank at its source scale.
    image = np.asarray(photo).copy()
    h,w = image.shape[:2]
    u = (np.arange(w)+.5)/w
    azimuth = ((u+.5)%1)-.5
    src_x = ((.811+azimuth*.74)*w).astype(int)%w
    for y in range(int(h*.345),int(h*.646)):
        v = (y+.5)/h
        alpha = distant_sector(u)*smooth((v-.345)/.075)*smooth((.646-v)/.05)
        # Below the treeline keep sampling the shaded undergrowth, never
        # the pond, decking or buildings on the opposite shore.
        src_y = int(h*(.296 + (v-.345)*.78))
        image[y] = image[y]*(1-alpha[:,None])+image[src_y,src_x]*alpha[:,None]
    return Image.fromarray(image)


class Geometry:
    def __init__(self):
        self.parts = defaultdict(list)

    def mesh(self, material, points, uv, triangles, light=1.):
        points=np.asarray(points,'<f4').reshape(-1,3)
        uv=np.asarray(uv,'<f4').reshape(-1,2)
        light=np.broadcast_to(np.array(light,'f4'),(len(points),))
        colors=(np.clip(light,0,1)**2.2).astype('<f4')
        self.parts[material].append((points,uv,colors,np.asarray(triangles,'<u4').reshape(-1)))

    def quad(self, mat, points, uv=None, light=1.):
        self.mesh(mat,points,[(0,1),(1,1),(1,0),(0,0)] if uv is None else uv,[0,1,2,0,2,3],light)

    def save(self, path, textures):
        blob=bytearray()
        views=[]; access=[]; materials=[]; images=[]; primitives=[]
        def buffer(data,target=None):
            blob.extend(bytes(-len(blob)%4))
            views.append(dict(buffer=0,byteOffset=len(blob),byteLength=len(data)))
            if target is not None:
                views[-1]['target']=target
            blob.extend(data)
            return len(views)-1
        def accessor(data,kind,number,**extra):
            access.append(dict(bufferView=buffer(data.tobytes(),34963 if kind=='SCALAR' else 34962),componentType=number,count=len(data),type=kind,**extra))
            return len(access)-1
        for name,parts in self.parts.items():
            p,t,c,faces=zip(*parts)
            offsets=np.cumsum([0]+[len(x) for x in p[:-1]])
            indices=np.concatenate([f+k for f,k in zip(faces,offsets)]).astype('<u4')
            p=np.concatenate(p);t=np.concatenate(t);c=np.concatenate(c)
            vertex=accessor(p,'VEC3',5126,min=p.min(0).tolist(),max=p.max(0).tolist())
            tex=accessor(t,'VEC2',5126)
            col=accessor(np.column_stack((c,c,c)),'VEC3',5126)
            faces=indices.reshape(-1,3)
            face_normals=np.cross(p[faces[:,1]]-p[faces[:,0]],p[faces[:,2]]-p[faces[:,0]])
            normals=np.zeros_like(p)
            for corner in faces.T:
                np.add.at(normals,corner,face_normals)
            lengths=np.linalg.norm(normals,axis=1)
            normals[lengths<1e-10]=(0,1,0)
            normals/=np.linalg.norm(normals,axis=1)[:,None]
            norm=accessor(normals,'VEC3',5126)
            mat=len(materials)
            stream=BytesIO()
            alpha=textures[name].mode=='RGBA'
            if alpha: textures[name].save(stream,'PNG')
            else: textures[name].save(stream,'JPEG',quality=94,subsampling=0)
            images.append(dict(name=name,mimeType='image/png' if alpha else 'image/jpeg',bufferView=buffer(stream.getvalue())))
            materials.append(dict(name=name,doubleSided=True,extensions={'KHR_materials_unlit':{}},
                                  pbrMetallicRoughness=dict(baseColorTexture=dict(index=mat),metallicFactor=0,roughnessFactor=1)))
            if alpha: materials[-1].update(alphaMode='MASK',alphaCutoff=.46)
            primitives.append(dict(attributes=dict(POSITION=vertex,NORMAL=norm,TEXCOORD_0=tex,COLOR_0=col),
                                   indices=accessor(indices,'SCALAR',5125),material=mat))
        # Mobile renderer respects glTF BLEND for the two sliding door leaves.
        for material in materials:
            if material['name']=='glazing':
                material['alphaMode']='BLEND'
                material['pbrMetallicRoughness']['baseColorFactor']=[1.,1.,1.,.22]
        write_glb(path,dict(asset={'version':'2.0'},scene=0,scenes=[{'nodes':[0]}],nodes=[{'mesh':0}],
                            meshes=[{'primitives':primitives}],extensionsUsed=['KHR_materials_unlit'],materials=materials,
                            images=images,samplers=[dict(wrapS=10497,wrapT=10497,minFilter=9987,magFilter=9729)],
                            textures=[dict(source=i,sampler=0) for i in range(len(images))],
                            bufferViews=views,accessors=access),blob)


def surface_textures(rng,turf):
    size=1024
    z,x=np.indices((size,size),dtype='f4')
    noise=rng.normal(size=(size,size)).astype('f4')
    def field(sigma):
        a=ndimage.gaussian_filter(noise,sigma,mode='wrap')
        return a/max(a.std(),1e-7)
    fine=field(.8); mottled=field(9); cloud=field(50)
    def tint(rgb,detail):
        return Image.fromarray((np.array(rgb)+detail[:,:,None]).clip(0,255).astype('u1'))
    leaf=tint([78,117,52],6*cloud+4*fine+5*np.cos(2*np.pi*(x/35+abs(z-512)/85)))
    return dict(leaf=leaf,turf=turf,stone=tint([116,116,103],fine*9+cloud*5+mottled*6),
                bark=tint([102,90,67],field((18,2))*12+fine*4-9*np.exp(-(np.sin(z*.025+.1*cloud)/.15)**2)))


def palm(model,x,y,z,height,rng):
    twist=rng.uniform(0,6.28);lean=rng.uniform(.08,.20)*height
    def axis(t):
        return np.array([x+lean*t*t*np.cos(twist),y+height*t,z+lean*t*t*np.sin(twist)])
    angles=np.arange(10)*2*np.pi/9
    circle=np.stack((np.cos(angles),np.zeros(10),np.sin(angles)),1)
    layers=[axis(t)+(.044+.036*(1-t)**2)*height*.5*circle for t in np.linspace(0,1,9)]
    for j in range(8):
        for k in range(9):
            model.quad('bark',[layers[j][k],layers[j][k+1],layers[j+1][k+1],layers[j+1][k]],
                       [(k/9,j*.6),((k+1)/9,j*.6),((k+1)/9,(j+1)*.6),(k/9,(j+1)*.6)],.72+.22*(1+np.cos(angles[k]))/2)
    top=axis(1)
    for k in range(13):
        a=twist+k*2.4;direction=np.array([np.cos(a),0,np.sin(a)]);side=np.array([-np.sin(a),0,np.cos(a)])
        length=height*rng.uniform(.35,.66);rise=rng.uniform(.28,.6)
        def stem(t):return top+length*(direction*t+[0,rise*np.sin(np.pi*t)-.13*t,0])
        for j in range(16):
            t=(j+1)/18;p=stem(t);q=stem(t+.055)
            model.quad('leaf',[p-.009*side,p+.009*side,q+.008*side,q-.008*side],light=.80)
            span=length*(.025+.205*np.sin(np.pi*t)**.76)
            for sign in [-1,1]:
                # Narrow curved pinnae twist down away from a continuous rachis.
                sweep=direction*(.11*length)
                bend=side*sign*span
                tip=p+bend+sweep-[0,.46*span,0]
                coords=[];uvs=[];shade=[];faces=[]
                tone=rng.uniform(.70,.96)
                for n,f in enumerate((0,.24,.55,.81,1)):
                    center=(1-f)*p+f*tip+[0,span*.31*np.sin(np.pi*f),0]
                    width=length*(.001+.014*np.sin(np.pi*(.07+.91*f))**.82)
                    coords.extend([center-direction*width,center+[0,width*.52,0],center+direction*width])
                    uvs.extend([(f,0),(f,.5),(f,1)])
                    shade.extend([tone*.78,tone*1.12,tone*.94])
                    if n: faces.extend(3*n+i for i in (-3,-2,0,-2,1,0,-2,-1,1,-1,2,1))
                model.mesh('plantain',coords,uvs,faces,shade)


def add_shrub(model, center, radius, height, rng):
    """A loose mound of folded, tapered leaves, rooted on the hillside."""
    points, coords, faces, shades = [], [], [], []
    cx, ground, cz = center
    for _ in range(80):
        angle = rng.uniform(0, 2*np.pi)
        outward = np.array([np.cos(angle), 0, np.sin(angle)])
        side = np.array([-outward[2], 0, outward[0]])
        reach = np.sqrt(rng.random())
        stem = np.array([cx, ground + height*(.12 + .57*(1-reach**2)), cz])
        stem += outward*radius*reach*.78
        length = radius*rng.uniform(.23,.48)
        width = length*rng.uniform(.13,.23)
        mid = stem + outward*length*.48 + [0,length*rng.uniform(.45,.75),0]
        tip = stem + outward*length + [0,length*rng.uniform(.32,.80),0]
        start = len(points)
        points.extend([stem, mid-side*width, mid+[0,width*.42,0], mid+side*width, tip])
        coords.extend([(0,.5),(.52,0),(.52,.5),(.52,1),(1,.5)])
        faces.extend(start+i for i in (0,1,2,0,2,3,1,4,2,2,4,3))
        tone = rng.uniform(.67,1.)*(.84+.16*np.cos(angle-.7))
        shades.extend(tone*v for v in (.70,.88,1,.87,.99))
    model.mesh('leaf',points,coords,faces,shades)


def build_hillside(folder, photo, support_at, interior_distance, turf):
    rng=np.random.default_rng(653)
    def height(x,z):
        # Continue the measured lawn behind its old border, then climb in long
        # smooth contours. The cottage foundations extend below this same grade.
        d=interior_distance(x,z)
        rise=smooth((z-6.7)/7.7)
        return support_at(x,z)-.075+.71*rise+.18*rise*np.sin(.40*x+.20*z)-.10*smooth((d+.04)/.18)
    model=Geometry()
    gx=np.linspace(-24,19,345);gz=np.linspace(-1,28,233)
    x,z=np.meshgrid(gx,gz);y=height(x,z)
    mask=(interior_distance(x,z)<.17)&((z>4.0)|((x< -4.8)&(z>1.4))|((x>3.4)&(z>3.7)))
    grid=np.arange(x.size).reshape(x.shape)
    cells=mask[:-1,:-1]&mask[1:,1:]
    a,b,c,d=[g[cells] for g in (grid[:-1,:-1],grid[1:,:-1],grid[:-1,1:],grid[1:,1:])]
    light=.89+.06*np.sin(.71*x+.25*z)*np.cos(.73*z)+.035*np.sin(x*1.3-z*1.24)
    for cx,cz in [(-2.05,10.6),(-6.85,9.8)]:
        light-=.17*np.exp(-((x-cx+.22)/2.15)**4-((z-cz+.42)/1.61)**4)
    model.mesh('turf',np.stack((x,y,z),2),np.stack((x*.74,z*.74),2),np.stack((a,b,c,c,b,d),1),light.ravel())
    def stepping_path(controls):
        controls=np.array(controls)
        lengths=np.r_[0,np.cumsum(np.linalg.norm(np.diff(controls,axis=0),axis=1))]
        for i,t in enumerate(np.arange(.09,lengths[-1],.19)):
            j=min(len(controls)-2,np.searchsorted(lengths[1:],t))
            vec=controls[j+1]-controls[j];direction=vec/np.linalg.norm(vec)
            side=np.array([-direction[1],direction[0]])
            center=controls[j]+direction*(t-lengths[j])
            for k in (-1,0,1):
                point=center+k*.202*side
                points=[]
                for dx,dz in [(-.087,-.080),(.072,-.086),(.095,-.055),(.09,.074),(.054,.088),(-.088,.081)]:
                    xx,zz=point+side*dx+direction*dz
                    yy=height(np.array([xx]),np.array([zz]))[0]+.016
                    points.append([xx,yy,zz])
                arr=np.array(points)
                model.mesh('stone',arr,arr[:,[0,2]]*2,[0,1,2,0,2,3,0,3,4,0,4,5],rng.uniform(.73,.96))
    stepping_path([(-3.67,8.20),(-3.64,8.52),(-3.43,8.77),(-3.16,8.99)])
    stepping_path([(-3.59,8.53),(-4.69,8.07),(-5.93,7.99),(-7.40,8.38)])
    from villa_rooms import build_room, room_materials
    for cx,cz,yaw,white in [(-2.05,10.6,.40,True),(-6.85,9.8,.63,False)]:
        base=float(height(np.array([cx]),np.array([cz]))[0])
        dims=(1.57,1.23,1.65) if white else (1.27,1.04,1.51)
        build_room(model,(cx,cz),base,yaw,*dims,gable=not white)
    for xx,zz,h in [(-9,11.4,3.6),(-6,13.3,4.6),(-4.72,11.9,3.5),(.27,11.4,4.6),(2.2,9.5,3.3),
                     (-11.3,7.5,4.1),(-10.3,15,4.),(-1.2,15.5,4.3),(4.6,13.5,5.6),(-6.1,15.7,4.8)]:
        palm(model,xx,float(height(np.array([xx]),np.array([zz]))[0]),zz,h,rng)
    # Underplant the woodland and cottage corners, leaving both entrances clear.
    beds=[(-4.4,11.0,1.1,.8),(-4.9,12.9,1.9,1.2),(-9.1,10.7,1.2,.9),
          (.45,10.3,1.1,.85),(-.1,13.7,2.2,1.2),(-7.8,14.2,2.0,1.15),
          (-11.1,8.5,1.5,1.),(3.2,12.4,2.0,1.2),(-3.,16.,2.4,1.45)]
    for cx,cz,radius,stature in beds:
        for _ in range(15):
            a=rng.uniform(0,2*np.pi); d=radius*np.sqrt(rng.random())
            xx,zz=cx+np.cos(a)*d,cz+np.sin(a)*d*.72
            def inside_deck(cx,cz,yaw,w,d):
                dx,dz=xx-cx,zz-cz
                return (abs(np.cos(yaw)*dx-np.sin(yaw)*dz)<w+.51 and
                        abs(np.sin(yaw)*dx+np.cos(yaw)*dz)<d+.61)
            if inside_deck(-2.05,10.6,.40,1.57,1.23) or inside_deck(-6.85,9.8,.63,1.27,1.04):
                continue
            base=float(height(np.array([xx]),np.array([zz]))[0])-.04
            add_shrub(model,(xx,base,zz),rng.uniform(.36,.63),
                      stature*rng.uniform(.42,.8)*(1.22-.42*d/radius),rng)
    from villa_grove import lamina_texture, plantain, photographed_crown, woodland_spray
    grove_rng=np.random.default_rng(1984)
    # Two staggered layers behind the cottages and along the forest return.
    # The crown remains behind the eaves when sighted from the paved path.
    for xx,zz,h in [(-10.2,9.8,3.1),(-9.1,12.2,4.2),(-7.2,13.4,4.7),
                    (-4.8,13.0,4.1),(-3.2,14.6,5.3),(-.4,13.3,4.4),
                    (1.1,11.9,4.0),(2.7,10.2,3.9),(4.4,8.8,4.5),
                    (5.4,6.7,3.8),(-12.0,8.3,4.3),(-11.7,5.5,3.7)]:
        yy=float(height(np.array([xx]),np.array([zz]))[0])
        plantain(model,(xx,yy,zz),h,grove_rng)
    for xx,zz,h in [(-12.8,10,6.9),(-11.8,14.4,7.2),(-9.6,16.8,6.7),
                    (-6.9,17.2,7.9),(-3.3,17.0,7.2),(.6,16.2,7.4),
                    (3.7,13.1,7.0),(5.7,10.1,6.5),(6.8,6.8,6.1)]:
        yy=float(height(np.array([xx]),np.array([zz]))[0])
        photographed_crown(model,(xx,yy,zz),h,grove_rng)
    model.save(folder/'hillside.glb',{**surface_textures(rng,turf), **room_materials(photo),
                                     'plantain':lamina_texture(), 'woodland-spray':woodland_spray(photo)})
