"""Restore the surveyed library entrance, gallery ceiling, windows and bookcases."""
from io import BytesIO
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont
from scipy.ndimage import map_coordinates

from import_world_mesh import write_textured_mesh
from refine_dream_house import spherical_uv

EYE = np.array([.018, -.069, -.009])
UV = np.array([[0, 1], [1, 1], [1, 0], [0, 0]])


class Surface:
    def __init__(self):
        self.xyz, self.uv, self.faces = [], [], []

    def quad(self, points, uv=UV):
        start = len(self.xyz)
        self.xyz.extend(points)
        self.uv.extend(uv)
        self.faces.extend(start + np.array([0, 1, 2, 0, 2, 3]))

    def save(self, path, doc, primitive, image):
        encoded = BytesIO()
        image.save(encoded, 'PNG')
        vertices = np.asarray(self.xyz, '<f4')
        quads = vertices.reshape(-1, 4, 3)
        normals = np.cross(quads[:, 1]-quads[:, 0], quads[:, 3]-quads[:, 0])
        normals /= np.maximum(1e-9, np.linalg.norm(normals, axis=1)[:, None])
        write_textured_mesh(path, doc, primitive, vertices, normals.repeat(4, axis=0),
                            np.asarray(self.uv, '<f4'), np.asarray(self.faces), encoded.getvalue())


def rectify(photo, points):
    h, w = points.shape[:2]
    uv = spherical_uv((points-EYE).reshape(-1, 3)).reshape(h, w, 2)
    coords = [uv[:, :, 1]*photo.shape[0]-.5, uv[:, :, 0]*photo.shape[1]-.5]
    return Image.fromarray(np.stack([map_coordinates(channel, coords, order=1, mode='wrap')
                                     for channel in photo.transpose(2, 0, 1)], axis=-1))


def plane_grid(horizontal, vertical, size):
    u = np.linspace(*horizontal, size[0])
    v = np.linspace(*reversed(vertical), size[1])
    return np.meshgrid(u, v)


def trace_arch(cx, rx, spring, ry, base):
    # Join the vertical jambs tangentially to the sampled intrados.
    angle = np.linspace(np.pi, 0, 81)
    return np.vstack(([cx-rx, base], np.column_stack((cx+rx*np.cos(angle), spring+ry*np.sin(angle))),
                      [cx+rx, base]))


def strip(mesh, a, b, tex):
    for i in range(len(a)-1):
        points = np.array([a[i], a[i+1], b[i+1], b[i]])
        mesh.quad(points, tex(points))


def library_arch(folder, photo, doc, primitive):
    # In the rectified z=1.10 image the opening crosses the panorama seam.
    # The inner jambs span x=-.28..+.80, with a spring at .136 and crown at .696.
    # The GLB depth survey puts the face at .415 and the back of the reveal at .70.
    xr, yr = (-3.6, 4.2), (-3.9, 3.65)
    x, y = plane_grid(xr, yr, (2048, 1792))
    img = rectify(photo, np.stack((x, y, np.full_like(x, 1.10)), axis=-1))
    mesh = Surface()
    def uv(p):
        rays = (p-EYE)*((1.10-EYE[2])/(p[:, 2:3]-EYE[2]))+EYE
        return np.column_stack(((rays[:, 0]-xr[0])/(xr[1]-xr[0]), (yr[1]-rays[:, 1])/(yr[1]-yr[0])))
    def contour(rx, ry, depth):
        ring = trace_arch(.26, rx, .136, ry, -4.0)
        p = np.column_stack((ring, np.full(len(ring), 1.10)))
        p = EYE + (p-EYE)*((depth-EYE[2])/(1.10-EYE[2]))
        p[[0,-1], 1] = -1.38
        return p
    # Narrow ridges between recessed stone bands give binocular depth to the moulding.
    rings = [contour(rx, ry, z) for rx, ry, z in
             [(1.40,1.39,.425),(1.32,1.32,.415),(1.24,1.24,.431),
              (1.19,1.19,.453),(1.13,1.13,.455),(1.03,1.04,.48),
              (.88,.89,.53),(.746,.88,.55),(.738,.864,.55),(.54,.56,.70)]]
    for a,b in zip(rings,rings[1:]):
        strip(mesh, a, b, uv)
    # Flat facade over the arch and piers, closed up to the vaulted ceiling.
    a = rings[0]
    b = a[1:-1].copy()
    b[:,1] = 1.53
    strip(mesh, a[1:-1], b, uv)
    for i, end in [(1,-1.39),(-2,1.59)]:
        side = a[i,0]
        p = np.array([[side,-1.38,.425],[end,-1.38,.425],[end,1.53,.425],[side,1.53,.425]])
        mesh.quad(p, uv(p))
    mesh.save(folder/'library-arch.glb',doc,primitive,img)
    return rings[-1]


def gallery_windows(folder, photo, doc, primitive):
    x = 1.56
    zr, yr = (-5.28,.43), (-1.48,1.45)
    z,y = plane_grid(zr,yr,(2304,1408))
    img = np.asarray(rectify(photo,np.stack((np.full_like(z,x), y,z),axis=-1))).copy()
    # The source eye sees a sofa and a potted tree in front of the lower jambs.
    # Reuse the same clear vertical slice of the pilaster below the sill line.
    donor = int((yr[1]-.05)/(yr[1]-yr[0])*(len(img)-1))
    weight=np.clip((-.44-y)/.22,0,1)[:,:,None]
    img=np.uint8(img*(1-weight)+img[donor:donor+1]*weight)
    mesh = Surface()
    stone = Surface()
    def uv(p):
        return np.column_stack(((p[:,2]-zr[0])/(zr[1]-zr[0]),(yr[1]-p[:,1])/(yr[1]-yr[0])))
    def quad(z0,z1,y0,y1,depth=x):
        p=np.array([[depth,y0,z0],[depth,y0,z1],[depth,y1,z1],[depth,y1,z0]])
        mesh.quad(p,uv(p))
    # Four traced arched panes on the capture plane. The masonry has real openings.
    holes = [(-3.79,.240,.238,.367),(-2.40,.265,.237,.36),
             (-1.206,.302,.23,.344),(-.155,.31,.212,.31)]
    last = zr[0]
    bars = Surface()
    def bar(z0,z1,y0,y1):
        bars.quad([[x+.078,y0,z0],[x+.078,y0,z1],[x+.078,y1,z1],[x+.078,y1,z0]])
    frame_colors=[(132,122,102),(169,155,129),(202,190,161),(147,131,102),
                  (107,98,80),(84,78,66),(172,158,132),(187,177,152)]
    palette=Image.new('RGB',(8,1))
    palette.putdata(frame_colors)
    def coat(color):
        return lambda points: np.broadcast_to([(.5+color)/8,.5],(4,2))
    for center,rx,spring,ry in holes:
        z0,z1=center-rx,center+rx
        quad(last,z0,*yr)
        ledge=np.array([[x-.045,yr[0],z0-.045],[x-.045,yr[0],z1+.045],
                        [x-.045,-1.31,z1+.045],[x-.045,-1.31,z0-.045]])
        stone.quad(ledge,coat(6)(ledge))
        stone.quad([[x-.045,-1.31,z0-.045],[x-.045,-1.31,z1+.045],
                    [x+.085,-1.31,z1+.045],[x+.085,-1.31,z0-.045]],coat(7)(ledge))
        arc=trace_arch(center,rx,spring,ry,-1.31)
        rim=np.column_stack((np.full(len(arc),x),arc[:,1],arc[:,0]))
        top=rim[1:-1].copy();top[:,1]=yr[1]
        strip(mesh,rim[1:-1],top,uv)
        inset=rim.copy()
        inset[:,0]+=.081
        inset[:,2]=center+(rim[:,2]-center)*.961
        inset[:,1]=np.where(rim[:,1]>spring,spring+(rim[:,1]-spring)*.94,rim[:,1])
        # Solid returns and a slim dark gasket keep the photographed frame sharp in profile.
        def section(depth,grow):
            contour=trace_arch(center,rx+grow,spring,ry+grow,-1.31)
            return np.column_stack((np.full(len(contour),depth),contour[:,1],contour[:,0]))
        outer=section(x-.003,.048)
        for depth,grow,color in [(x-.016,.044,0),(x-.023,.037,2),(x-.017,.022,1),
                                  (x-.010,.015,3),(x-.009,.006,2),(x,0,4)]:
            contour=section(depth,grow)
            strip(stone,outer,contour,coat(color))
            outer=contour
        strip(stone,rim,inset,coat(5))
        inner=inset.copy()
        inner[:,2]=center+(inset[:,2]-center)*.977
        inner[:,1]=np.where(inset[:,1]>spring,spring+(inset[:,1]-spring)*.97,inset[:,1])
        strip(bars,inset,inner,lambda p:UV)
        bar(center-.005, center+.005,-1.31,spring+ry*.90)
        for level in (-.91,-.56,.195):
            bar(center-.985*rx,center+.985*rx,level-.005,level+.005)
        last=z1
    quad(last,zr[1],*yr)
    mesh.save(folder/'windows.glb',doc,primitive,Image.fromarray(img))
    stone.save(folder/'window-stone.glb',doc,primitive,palette.resize((512,32),Image.Resampling.NEAREST))
    bars.save(folder/'window-bars.glb',doc,primitive,Image.new('RGB',(4,4),(44,39,32)))
    garden = Surface()
    # A wide backdrop beyond the flight path supplies the horizon; the terrace
    # and lawn below it cover the downward view from the upper flight.
    lawn=Image.open(Path(__file__).resolve().parents[1]/'world-sources/ballerina-capuccina/estate-lawn.jpg')
    # Wrap the park around the entire outward half-space. Curving and tessellating
    # the horizon preserves coverage through the farthest pane at grazing angles.
    angles=np.linspace(-np.pi*.52,np.pi*.52,89)
    def horizon(a,y):
        return [1.58+9*np.cos(a),y,-2.24+9*np.sin(a)]
    for j,(a,b) in enumerate(zip(angles,angles[1:])):
        u,v=j/(len(angles)-1),(j+1)/(len(angles)-1)
        garden.quad([horizon(a,-4.2),horizon(b,-4.2),horizon(b,5.5),horizon(a,5.5)],
                    [[u,1],[v,1],[v,0],[u,0]])
        garden.quad([[1.57,-1.49,-2.24+9*np.sin(a)],[1.57,-1.49,-2.24+9*np.sin(b)],
                     horizon(b,-4.2),horizon(a,-4.2)],[[u,1],[v,1],[v,.993],[u,.993]])
    garden.save(folder/'parkland.glb',doc,primitive,lawn)


def gallery_ceiling(folder,photo,doc,primitive):
    # Level soffit and a shallow rise towards the centre, surveyed in capture metres.
    xr,zr=(-1.4,1.58),(-5.30,.44)
    def height(x):
        return 1.46-.10*((x-.10)/1.50)**2
    from foyer_lighting import plaster_ceiling, chandeliers
    size=(1408,2304)
    medallion=(int((.18-xr[0])/(xr[1]-xr[0])*size[0]),int((zr[1]+1.50)/(zr[1]-zr[0])*size[1]))
    image=plaster_ceiling(photo,size,medallion)
    chandeliers(folder,doc,primitive,height)
    mesh=Surface()
    for a,b in zip(np.linspace(*xr,25)[:-1],np.linspace(*xr,25)[1:]):
        p=np.array([[a,height(a),zr[0]],[b,height(b),zr[0]],[b,height(b),zr[1]],[a,height(a),zr[1]]])
        uv=np.column_stack(((p[:,0]-xr[0])/(xr[1]-xr[0]),(zr[1]-p[:,2])/(zr[1]-zr[0])))
        mesh.quad(p,uv)
    mesh.save(folder/'gallery-vault.glb',doc,primitive,image)


def binding_atlas():
    # Each binding occupies its own padded tile: grain, raised bands, a small
    # stamped title and a gilded publisher's mark survive the near headset view.
    tile = 192
    size = tile*8
    atlas = Image.new('RGB',(size,size))
    draw = ImageDraw.Draw(atlas)
    fontfile = '/System/Library/Fonts/Supplemental/Georgia.ttf'
    try:
        title = ImageFont.truetype(fontfile,20)
        small = ImageFont.truetype(fontfile,14)
    except OSError:
        title = small = ImageFont.load_default()
    y,x = np.mgrid[:tile,:tile]
    rng = np.random.default_rng(440)
    palette = [(103,58,41),(86,62,42),(94,50,43),(62,73,64),(125,89,59),
               (96,79,58),(106,88,69),(66,62,57),(115,101,76),(71,68,51)]
    words=['VERSE','ATLAS','ESSAYS','HISTORY','BOTANY','MUSIC','POETRY','LETTERS','FLORA']
    romans=['I','II','III','IV','V','VI','VII','VIII','IX']
    for i in range(64):
        ox,oy=i%8*tile,i//8*tile
        fleck=rng.normal(0,2.3,(tile,tile))
        if i<48:
            base=palette[i%len(palette)]
            shading=.18*np.sin(x/tile*np.pi)-.16*np.exp(-x/10)-.21*np.exp((x-tile)/9)
            values=np.array(base)*(1+shading[:,:,None])+fleck[:,:,None]
        elif i in (48,49,50):
            base={48:(71,47,34),49:(95,67,48),50:(45,32,25)}[i]
            grain=4*np.sin(x*.49+np.sin(y*.021)*3)+3*np.sin(x*.11+np.cos(y*.013))
            values=np.array(base)+(grain+fleck)[:,:,None]
        else:
            base={51:(162,147,119),52:(191,178,149),53:(153,125,79),54:(196,181,150),
                  55:(201,191,168),56:(196,185,162)}.get(i,(129,115,93))
            values=np.array(base)+(fleck+2*np.cos(x/56+y/41))[:,:,None]
        atlas.paste(Image.fromarray(np.uint8(np.clip(values,0,255))),(ox,oy))
        if i>=48:
            continue
        gold=(181+(i%4)*6,147+(i%4)*6,93+(i%4)*5)
        for band in (16,22,63+i%4,136,166,173):
            draw.line((ox+4,oy+band,ox+tile-5,oy+band),fill=(48,36,24),width=3)
            draw.line((ox+4,oy+band-2,ox+tile-5,oy+band-2),fill=gold,width=2)
        draw.text((ox+tile/2,oy+43),words[i%len(words)],font=title,fill=gold,anchor='mm')
        draw.text((ox+tile/2,oy+119),romans[(i//2)%len(romans)],font=small,fill=gold,anchor='mm')
        for r in (5,9):
            draw.line([(ox+96,oy+88-r),(ox+96+r,oy+88),(ox+96,oy+88+r),
                       (ox+96-r,oy+88),(ox+96,oy+88-r)],fill=gold,width=2)
    return atlas


def library(folder,doc,primitive,opening):
    mesh=Surface()
    def patch(points,tile):
        x,y=tile%8,tile//8
        mesh.quad(points,(np.array([x,y])+.02+.96*UV)/8)
    def box(lo,hi,mat):
        x,y,z=lo;X,Y,Z=hi
        patch([[x,y,z],[X,y,z],[X,Y,z],[x,Y,z]],mat)
        patch([[X,y,Z],[x,y,Z],[x,Y,Z],[X,Y,Z]],mat)
        patch([[x,y,Z],[x,y,z],[x,Y,z],[x,Y,Z]],mat)
        patch([[X,y,z],[X,y,Z],[X,Y,Z],[X,Y,z]],mat)
        patch([[x,Y,z],[X,Y,z],[X,Y,Z],[x,Y,Z]],mat)
        patch([[x,y,Z],[X,y,Z],[X,y,z],[x,y,z]],mat)
    low,high=-1.365,.98
    left,right,front,back=-.86,1.57,.705,3.63
    # Fit individual limestone flags with narrow joints at the threshold.
    xs=np.linspace(left,right,8)
    zs=np.linspace(.62,back,10)
    for m,(x0,x1) in enumerate(zip(xs,xs[1:])):
        for n,(z0,z1) in enumerate(zip(zs,zs[1:])):
            patch([[x0,low,z0],[x1,low,z0],[x1,low,z1],[x0,low,z1]],55+(m+n)%2)
    box((left-.05,low,front),(left,high,back),52)
    box((right,low,front),(right+.05,high,back),52)
    box((left,low,back),(right,high,back+.05),52)
    box((left,high,front),(right,high+.03,back),52)
    # The back face of the entrance shares the exact outline of its front reveal.
    arc=opening[1:-1].copy()
    for a,b in zip(arc,arc[1:]):
        patch([a,b,[b[0],high,front],[a[0],high,front]],51)
    for edge,end in [(arc[0,0],left),(arc[-1,0],right)]:
        patch([[edge,low,front],[end,low,front],[end,high,front],[edge,high,front]],51)
    for inset,h,thick,depth,tile in [(.01,.83,.044,.045,51),(.01,.88,.020,.045,53),
                                      (.016,.913,.07,.052,52),(.14,.972,.008,.012,53)]:
        for wall in (left+inset,right-inset-depth):
            box((wall,h,front+inset),(wall+depth,h+thick,back-inset),tile)
        for wall in (front+inset,back-inset-depth):
            box((left+inset,h,wall),(right-inset,h+thick,wall+depth),tile)
    rng=np.random.default_rng(20261205)
    # Place joinery in wall-local coordinates. Depth increases towards the aisle.
    def bookcase(start,along,inward,width,bays):
        origin=np.array(start);u=np.array(along);v=np.array(inward)
        def point(s,h,d):
            return origin+s*u+d*v+[0,h,0]
        def join(a,b,h,k,d,f,mat,face=None):
            p=[point(a,h,f),point(b,h,f),point(b,k,f),point(a,k,f)]
            if face is not None and np.dot(np.cross(u,[0,1,0]),v)<0:
                p=[p[1],p[0],p[3],p[2]]
            patch(p,mat if face is None else face)
            patch([point(a,k,f),point(b,k,f),point(b,k,d),point(a,k,d)],mat)
            for i in (a,b):
                patch([point(i,h,d),point(i,h,f),point(i,k,f),point(i,k,d)],mat if face is None else 48)
            patch([point(a,h,d),point(b,h,d),point(b,h,f),point(a,h,f)],mat)
        join(0,width,low,.55,0,.018,50)
        for h,thick,depth,mat in [(low,.055,.163,48),(-.89,.045,.158,49),
                                   (.526,.038,.172,49),(.569,.014,.178,53),(.584,.037,.174,48)]:
            join(0,width,h,h+thick,0,depth,mat)
        for i in range(bays+1):
            at=width*i/bays
            join(max(0,at-.016),min(width,at+.016),low,.55,0,.155,49)
        for i in range(bays):
            a=width*i/bays+.022;b=width*(i+1)/bays-.022
            for j in range(2):
                m=a+(b-a)*j/2+.007;n=a+(b-a)*(j+1)/2-.007
                join(m,n,low+.065,-.91,.02,.127,48)
                join(m+.017,n-.017,low+.092,-.938,.127,.133,49)
                join(m+.03,n-.03,low+.11,-.958,.133,.136,48)
            levels=np.linspace(-.841,.522,6)
            for h,k in zip(levels,levels[1:]):
                join(a,b,h,h+.017,0,.151,49)
                s=a+.004
                while s+.03<b:
                    w=min(rng.uniform(.023,.049),b-s-.002)
                    height=(k-h)*rng.uniform(.69,.93)
                    depth=rng.uniform(.102,.145)
                    join(s,s+w,h+.018,h+height,.018,depth,54,int(rng.integers(48)))
                    s+=w+rng.uniform(.0015,.004)
    bookcase((left+.017,0,back-.02),(1,0,0),(0,0,-1),right-left-.034,4)
    for wall,direction in [(left+.012,1),(right-.012,-1)]:
        bookcase((wall,0,front+.27),(0,0,1),(direction,0,0),back-front-.50,4)
    mesh.save(folder/'reading-room.glb',doc,primitive,binding_atlas())


def rebuild_architecture(folder,pos,faces,panorama,doc,primitive):
    photo=np.asarray(Image.open(panorama).convert('RGB'))
    split_swallow(folder)
    opening=library_arch(folder,photo,doc,primitive)
    library(folder,doc,primitive,opening)
    gallery_ceiling(folder,photo,doc,primitive)
    gallery_windows(folder,photo,doc,primitive)
    tri=pos[faces]
    x,y,z=tri.mean(axis=1).T
    # Keep the foyer floor, original furnishings and side walls. Every removed
    # doorway, library, ceiling and window fragment has a continuous replacement.
    library_region=(z>.405)&(x>-1.6)&(x<2.3)&((y>-1.348)|(z>.73))
    beside_arch=(z>.31)&(z<.83)&(x>-.96)&(x<1.48)&(y>-.96)
    glazing=(x>1.26)&((z<.48)|(x>1.55))&(y>-1.60)
    roof=(y>.47)&(x>-.99)&(x<1.74)&(z<.55)&(z>-5.6)
    return ~(library_region|beside_arch|glazing|roof)


def split_swallow(folder):
    """Split the existing banked swallow at the shoulders for in-flight wing motion."""
    import json
    import struct
    from copy import deepcopy
    from import_world_models import write_glb
    src=folder.parents[2]/'atmosphere/swallow.glb'
    raw=src.read_bytes()
    size=struct.unpack_from('<I',raw,12)[0]
    doc=json.loads(raw[20:20+size])
    data=raw[28+size:]
    prim=doc['meshes'][0]['primitives'][0]
    def array(i,kind,width):
        a=doc['accessors'][i]
        v=doc['bufferViews'][a['bufferView']]
        return np.frombuffer(data,kind,a['count']*width,v.get('byteOffset',0)+a.get('byteOffset',0)).reshape(-1,width)
    p=array(prim['attributes']['POSITION'],'<f4',3)
    i=prim['indices']
    t=array(i,{5123:'<u2',5125:'<u4'}[doc['accessors'][i]['componentType']],1).reshape(-1,3)
    tri=p[t,0]
    side=np.where(tri.max(axis=1)>.17,1,np.where(tri.min(axis=1)<-.17,-1,0))
    for value,name in [(0,'body'),(-1,'left'),(1,'right')]:
        part=t[side==value].astype('<u2')
        assert len(part)>0
        content=bytearray(data)
        content.extend(bytes(-len(content)%4))
        d=deepcopy(doc)
        d['bufferViews'].append({'buffer':0,'byteOffset':len(content),'byteLength':part.nbytes,'target':34963})
        content.extend(part.tobytes())
        d['accessors'].append({'bufferView':len(d['bufferViews'])-1,'componentType':5123,'count':part.size,'type':'SCALAR'})
        d['meshes'][0]['primitives'][0]['indices']=len(d['accessors'])-1
        write_glb(folder/f'swallow-{name}.glb',d,content)
