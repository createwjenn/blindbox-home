"""Reconstruct the wooded bank seen from the lake, in valley-local coordinates."""
import io
import struct

import numpy as np
from PIL import Image
from scipy import ndimage

from valley_course import LAKE_LEVEL
from villa_hillside import Geometry


def shore(x):
    # The slanting peninsula at the east end returns into the captured bank.
    return np.interp(x, [-28,-25,-22,-18,-15,-12,-10,-9,-8,-7,-6,-4,-2,2,7,10,15,21],
                     [.3,-2.3,-3.9,-4.9,-5.8,-6.0,-5.45,-4.85,-3.65,-2.85,
                      -2.70,-2.82,-4.30,-4.70,-6.4,-7.8,-10.1,-13.])


def ridge_textures(panorama):
    rng = np.random.default_rng(403)
    size = 256
    y,x = np.indices((size,size))
    def noise(sigma):
        a = ndimage.gaussian_filter(rng.normal(size=(size,size)), sigma, mode='wrap')
        return a / a.std()
    moss, fleck, speck = noise(14), noise(2.3), noise(.48)
    stones = noise(6)
    joint = np.exp(-((stones + .24*moss)/.13)**2)
    def paint(base, value, tint=(1,1,1)):
        return Image.fromarray(np.clip(np.asarray(base)+value[:,:,None]*tint,0,255).astype('u1'))
    grass = 5*moss+5*fleck+4*speck
    for _ in range(920):
        a,b = rng.integers(size,size=2)
        grass[(a+np.arange(4))%size,(b+np.array([0,0,1,1]))%size] += rng.uniform(9,22)
    # A seamless vertical texture for every cliff. No view direction enters its UVs.
    veins = np.sin(2*np.pi*(3*y/size + .12*np.sin(2*np.pi*x/size)+.12*moss))
    result = dict(meadow=paint((110,144,59),grass,(1,1.17,.64)),
                  moss=paint((89,120,53),grass,(.92,1.18,.67)),
                  shale=paint((119,121,111),6*moss+6*fleck+3*speck+5*veins-8*joint),
                  ochre=paint((135,118,88),7*moss+5*fleck+4*speck+7*veins),
                  soil=paint((109,79,51),7*moss+8*fleck+4*speck-8*joint),
                  gravel=paint((130,126,108),7*moss+7*fleck+5*speck-13*joint))
    # Extract front-facing swatches from the supplied panorama. They are small
    # pieces of one material, never entire hills or rows of trees on a card.
    with Image.open(panorama) as original:
        photo=original.convert('RGB')
    def swatch(rect,grid,brightness,name):
        scale=np.array([photo.width/1050,photo.height/525]*2)
        crop=photo.crop(tuple(np.rint(np.asarray(rect)*scale).astype(int))).resize((64,64),Image.Resampling.BOX)
        pixels=np.asarray(crop).astype(float).reshape(-1,3)
        if name in ('leaves','leaflight'):
            pixels=pixels[(pixels[:,1]>pixels[:,2]*1.24)&(pixels[:,1]>pixels[:,0]*.92)]
        # Use the source colours at the scale of individual blocks. Re-synthesise
        # their grain so foreshortened panorama pixels cannot create stripes.
        mid=np.median(pixels,axis=0)
        palette=pixels[np.argsort(pixels.mean(1))[len(pixels)//8:7*len(pixels)//8]]
        w,h=grid
        grain=palette[rng.integers(len(palette),size=(h,w))]
        grain=mid + (.41 if name=="soil" else .64)*(grain-mid)
        if name in ("leaves","leaflight"):
            grain=.77*grain+np.array([16,25,7])
        if name=='bark':
            grain+=rng.normal(0,6,(1,w,1))
        grain=Image.fromarray(np.clip(grain*brightness,0,255).astype('u1')).resize((256,256),Image.Resampling.NEAREST)
        a=np.array(grain).astype(float)+2*fleck[:,:,None]+2*speck[:,:,None]
        return Image.fromarray(a.clip(0,255).astype('u1'))
    for name,rect,grid,brightness in [
            ('meadow',(821,333,882,351),(43,43),1.10),
            ('moss',(753,359,797,372),(37,37),.99),
            ('soil',(243,306,330,322),(39,39),1.15),
            ('bark',(142,163,177,227),(24,38),.94),
            ('leaves',(286,164,325,181),(24,24),1.04),
            ('leaflight',(869,179,894,190),(24,24),1.10)]:
        result[name]=swatch(rect,grid,brightness,name)
    return result


# This tongue of scanned ground is visible edge-on when swimming back toward spawn.
# Its height survey is also the source used by the character controller.
APRON = (-10.68, -5.04, -7.02, 2.18)


def lake_apron(model, materials, folder):
    x0,x1,z0,z1 = APRON
    raw = (folder/'footing.bin').read_bytes()
    w,h,fx,fz,step = struct.unpack_from('>iifff',raw)
    mm = np.frombuffer(raw,'>i2',offset=20).reshape(h,w)
    xs = np.linspace(x0,x1,round((x1-x0)/.04)+1)
    zs = np.linspace(z0,z1,round((z1-z0)/.04)+1)
    x,z = np.meshgrid(xs,zs)
    heights = np.full(x.shape,LAKE_LEVEL-.36)
    # Continue the shoreline underwater beyond the measured walk surface.
    col = np.rint((x-fx)/step).astype(int)
    row = np.rint((z-fz)/step).astype(int)
    inside = (col>=0)&(col<w)&(row>=0)&(row<h)
    sample = mm[row.clip(0,h-1),col.clip(0,w-1)]
    valid = inside & (sample!=-32768)
    heights[valid] = sample[valid]*.001
    dist,near = ndimage.distance_transform_edt(~valid,return_indices=True)
    unmapped = ~valid
    heights[unmapped] = np.maximum(heights[unmapped],
        heights[tuple(near)][unmapped]-.017*dist[unmapped])
    # A slight bevel removes survey stair-stepping without erasing real ledges.
    heights = ndimage.gaussian_filter(heights,.72) - .004
    nz,nx = x.shape
    grid = np.arange(nx*nz).reshape(nz,nx)
    a,b,c,d = grid[:-1,:-1],grid[1:,:-1],grid[1:,1:],grid[:-1,1:]
    tris = np.stack((a,b,c,a,c,d),axis=-1)
    model.mesh('bank',np.stack((x,heights,z),axis=-1),
               np.stack(((x-x0)/(x1-x0),(z-z0)/(z1-z0)),axis=-1),tris)
    # Bake the different ground materials together in metres along the bank. The
    # low waterline stays gravel, with sandstone on steep cuts and turf on benches.
    width,height=1024,1664
    v,u=np.mgrid[:height,:width].astype('f4')
    v=(v+.5)/height;u=(u+.5)/width
    sx=x0+u*(x1-x0);sz=z0+v*(z1-z0)
    y=ndimage.map_coordinates(heights,[v*(nz-1),u*(nx-1)],order=1)
    slope_z,slope_x=np.gradient(heights,zs,xs)
    def grad(g):return ndimage.map_coordinates(g,[v*(nz-1),u*(nx-1)],order=1)
    gx,gz=grad(slope_x),grad(slope_z)
    slope=np.hypot(gx,gz)
    def color(name,scale):
        im=np.asarray(materials[name])
        return im[np.floor(sz/scale*im.shape[0]).astype(int)%im.shape[0],
                  np.floor(sx/scale*im.shape[1]).astype(int)%im.shape[1]].astype('f4')
    def mix(a,b,t):return a+(b-a)*np.clip(t,0,1)[:,:,None]
    noise=np.sin(sx*3.8+sz*2.4)*.065+np.sin(sz*8.5-sx*4.9)*.035
    colour=mix(color('gravel',.83),color('ochre',1.21),.23+.7*slope)
    turf=np.clip((y-LAKE_LEVEL-.13+noise)*3,0,1)*np.clip(1.4-slope*.95,0,1)
    colour=mix(colour,color('meadow',1.08),turf)
    light=.89+.16*(-.42*gx+.76*gz+.65)/np.sqrt(1+slope*slope)
    materials['bank']=Image.fromarray(np.clip(colour*light[:,:,None],0,255).astype('u1'))


def build_mountains(folder, panorama):
    from valley_highlands import box, read_mesh, save_mesh, textures
    model = Geometry()
    rng = np.random.default_rng(496)
    step = .42
    xs = np.arange(-28, 20.5, step)
    offsets = np.arange(0, 19.1, step)
    xc = (xs[:-1]+xs[1:])*.5
    depth, x = np.meshgrid((offsets[:-1]+offsets[1:])*.5, xc, indexing='ij')
    join = np.clip(depth / 3, 0, 1)
    flank = np.sin(x*.67 + depth*.24)*.26 + np.sin(x*.33-depth*.4)*.22
    # Spines at different depths leave saddles and overlapping shoulders in profile.
    height = LAKE_LEVEL-.25 + .26*depth + join*(flank+.33*np.sin(depth*.6+x*.18))
    for cx,cz,rx,rz,h in [(-25,8,4,4,2.9),(-17,11,5.2,4.3,3.6),(-8,8,3,4,2.0),
                         (-1,13,4.8,4.6,4.4),(-14,17,5,4,5.1),(5,7,3.9,3.2,2.7),(11,6,4.9,3.4,4.8),(16,6,3.8,2.6,3.9)]:
        height += h*np.exp(-((x-cx)/rx)**2-((depth-cz)/rz)**2)
    height += .22*np.sin(x*1.56+depth*.61)*np.sin(depth*1.14)*join
    # A low shoulder in front of the crags gives the far summits a separate silhouette.
    height -= .68*np.exp(-((depth-4.2)/2.7)**2)
    for cx,cz,rx,rz,h in [(-19,14,3.4,3.1,3.9),(-12,15.5,2.3,2.2,3.5),(1,14,3.1,2.7,3.8)]:
        height += h*np.maximum(0,1-np.sqrt(((x-cx)/rx)**2+((depth-cz)/rz)**2))
    # Raise the east end back to the scanned pasture, then sink the hidden ends.
    height += np.interp(x,[-10,-8,-6,-4,-2,2,7],[0,.18,.63,1.0,1.3,1.55,1.25])*np.minimum(1,depth/.95)
    height -= np.maximum(0,-25-x)*.43+np.maximum(0,x-17)*.52+np.maximum(0,depth-16)*1.1
    # Tie the cow's existing grass pad into the bank along its full underside.
    pad = np.exp(-((x+4.68)/1.75)**4-((shore(x)-depth+3.84)/1.22)**4)
    height += np.maximum(0,.53-height)*pad
    height = .18*np.round(height/.18)
    # Shift entire station columns together so adjacent terraces share every corner.
    lip = shore(xs)
    def point(i,j,y):
        return (xs[i], y, lip[i]-offsets[j])
    def wall(a,b,lo,hi,material,light):
        if hi-lo < .0001: return
        axis=0 if abs(a[0]-b[0])>abs(a[2]-b[2]) else 2
        u0,u1=a[axis]/.75,b[axis]/.75
        uv=[(u0,-lo/.75),(u1,-lo/.75),(u1,-hi/.75),(u0,-hi/.75)]
        model.quad(material,[(a[0],lo,a[2]),(b[0],lo,b[2]),(b[0],hi,b[2]),(a[0],hi,a[2])],uv,light)
    rows,cols=height.shape
    for j,i in np.ndindex(height.shape):
        h=height[j,i]; d=depth[j,i]
        corners=[point(i,j,h),point(i+1,j,h),point(i+1,j+1,h),point(i,j+1,h)]
        light=np.clip(.93+.04*np.sin(x[j,i]*.72+d*.33)+rng.uniform(-.018,.018),.82,1.)
        outcrop=(h>4.2 or d>3 and np.sin(x[j,i]*.78+d*.37)+.66*np.cos(d*.93)>.99)
        # Shade recesses against the next up-sun terrace.
        horizon=max((height[min(rows-1,j+k),max(0,i-k)]-h)/(.59*k) for k in (1,2,4,7))
        light *= 1-.25*np.clip(horizon-.32,0,1)
        top=('gravel' if d<.94 else 'shale' if outcrop else 'moss' if np.sin(x[j,i]*.43-d*.81)>.36 else 'meadow')
        model.quad(top,corners,[(a/.84,b/.84) for a,_,b in corners],light)
        for edge,(di,dj) in enumerate([(0,-1),(1,0),(0,1),(-1,0)]):
            u,v=i+di,j+dj
            lo=height[v,u] if 0<=u<cols and 0<=v<rows else min(h-.05,LAKE_LEVEL-.65)
            if h<=lo:continue
            a,b=corners[edge],corners[(edge+1)%4]
            rock='ochre' if np.sin(x[j,i]*.55+d*.44)>.65 else 'shale'
            face_light=light*(.78 if edge in (1,2) else .95)
            if outcrop or d<.94:
                wall(a,b,lo,h,rock,face_light)
            else:
                soil_base=max(lo,h-.33)
                turf_base=max(lo,h-.048)
                wall(a,b,lo,soil_base,rock,face_light)
                wall(a,b,soil_base,turf_base,'soil',face_light)
                wall(a,b,turf_base,h,'moss',face_light)

    # Variable-height woodland in clusters. Each trunk and leaf crown has depth on all sides.
    trees=[]
    for _ in range(190):
        i=int(rng.integers(2,cols-2));j=int(rng.integers(5,rows-2))
        px=xc[i];pz=shore(px)-depth[j,i]
        if any(np.hypot(px-a,pz-b)<1.38 for a,b in trees):continue
        if (.75*np.sin(px*.65+depth[j,i]*.25)+np.cos(depth[j,i]*.77)<-.67 or
                depth[j,i]<3.6 and px>-8.5):continue
        trees.append((px,pz))
        base = np.array([px,height[j,i]-.04,pz]); s=rng.uniform(.65,1.38)
        def place(p):return base+p*s
        box(model,place,(0,.54,0),(.23,1.50,.24),'bark')
        if rng.random()<.48:
            for level,r in enumerate([.65,.49,.33,.16]):
                box(model,place,(0,1.+level*.30,0),(2*r,.39,2*r*.85),'leaves' if level<2 else 'leaflight')
        else:
            for k,(dx,dy,dz,w) in enumerate([(-.27,1.15,.08,.83),(.22,1.32,-.18,.91),(.01,1.65,.05,.77)]):
                box(model,place,(dx,dy,dz),(w,.53,w*.88),'leaves' if k<2 else 'leaflight')
    # Place compact shrubs and sandstone outcrops at the toe. Their shaded
    # sides and irregular spacing make the steps readable from water level.
    for _ in range(160):
        i=int(rng.integers(3,cols-2));j=int(rng.integers(2,12))
        if np.cos(x[j,i]*1.15+depth[j,i]*1.6)<.15:continue
        base=np.array([xc[i],height[j,i]-.045,shore(xc[i])-depth[j,i]])
        if base[1]<LAKE_LEVEL+.07:continue
        size=rng.uniform(.13,.32)
        def place(p):return base+size*p
        if rng.random()<.55:
            box(model,place,(0,.21,0),(1.24,.51,.86),'shale')
            box(model,place,(.16,.45,-.1),(.84,.26,.63),'ochre')
        else:
            box(model,place,(0,.32,0),(1.12,.71,.93),'leaves')
            box(model,place,(.23,.67,-.05),(.61,.39,.58),'leaflight')
    # A second, more distant spur crosses the notch visible through the near
    # trees. It is behind the entry pasture and overlaps the wooded range.
    gx=np.linspace(5,22,35);gz=np.linspace(-15,8,47)
    px,pz=np.meshgrid((gx[:-1]+gx[1:])*.5,(gz[:-1]+gz[1:])*.5)
    ridge_x=14.2+1.7*np.sin(.37*pz)
    envelope=np.clip(1-abs((pz+4)/13)**4,0,1)
    profile=np.maximum(0,1-abs(px-ridge_x)/7.7)
    back=-2.7+envelope*profile*(7.4+1.42*np.sin(pz*.73)+.86*np.cos(pz*1.57))
    back=np.round(back/.31)*.31
    for j,i in np.ndindex(back.shape):
        h=back[j,i]
        if h<LAKE_LEVEL-.25:continue
        a,b=gx[i:i+2];c,d=gz[j:j+2]
        corners=[(a,h,c),(a,h,d),(b,h,d),(b,h,c)]
        crag=h>3.6 or (h>1.15 and np.cos(i*.77+j*.36)>.48)
        model.quad('shale' if crag else 'moss',corners,[(xx/.9,zz/.9) for xx,_,zz in corners],.91)
        for edge,(di,dj) in enumerate([(-1,0),(0,1),(1,0),(0,-1)]):
            ii,jj=i+di,j+dj
            below=back[jj,ii] if 0<=jj<back.shape[0] and 0<=ii<back.shape[1] else -3.
            wall(corners[edge],corners[(edge+1)%4],below,h,'shale' if crag else 'soil',
                 .79 if edge%2 else .95)
        if h>1.7 and not crag and i%4==0 and j%4==0:
            base=np.array([px[j,i],h-.10,pz[j,i]])
            def place(p): return base+.73*p
            box(model,place,(0,.4,0),(.18,1.0,.20),'bark')
            for k,r in enumerate([.54,.39,.21]):
                box(model,place,(0,.84+k*.29,0),(2*r,.36,2*r),'leaflight' if k==2 else 'leaves')
    materials = textures()
    materials.update(ridge_textures(panorama))
    lake_apron(model,materials,folder)
    model.save(folder/'wooded-mountains.glb',materials)

    clear_backdrop(folder/'sky.glb')

    # Remove folded scan fragments inside the replacement. Leave a narrow overlap
    # at the submerged toe and at the ends so that there is no visible cut plane.
    for path in [*sorted(folder.glob('panorama-*.glb')),*sorted(folder.glob('tile-*.glb')),folder/'lake-ledge.glb']:
        doc,views=read_mesh(path)
        changed=False
        parts=doc['meshes'][0]['primitives']; kept=[]
        for part in parts:
            acc=doc['accessors'][part['attributes']['POSITION']]
            p=np.frombuffer(views[acc['bufferView']],'<f4').reshape(-1,3)
            acc=doc['accessors'][part['indices']]
            faces=np.frombuffer(views[acc['bufferView']],'<u4').reshape(-1,3)
            c=p[faces].mean(axis=1);xx,yy,zz=c.T; inland=shore(xx)-zz
            cut=(xx>-27.3)&(xx<6.1)&(inland>.20)&(inland<17.6)
            # Isolated photographed canopy fragment suspended over the saddle.
            cut |= (xx>2.4)&(xx<5.4)&(zz>-5.5)&(zz<-3.15)&(yy>3.72)&(yy<4.72)
            x0,x1,z0,z1=APRON
            # Leave the two surfaces lapped at the perimeter and preserve tree/pasture props.
            cut |= (xx>x0+.18)&(xx<x1-.18)&(zz>z0+.18)&(zz<z1-.18)&(yy < -.52)
            if np.any(~cut):
                kept.append(part)
                if cut.any():
                    changed=True
                    out=faces[~cut].ravel()
                    views[acc['bufferView']]=out.tobytes();acc['count']=out.size
        if not changed:continue
        if not kept: raise ValueError(f'Empty terrain page {path}')
        doc['meshes'][0]['primitives']=kept
        save_mesh(path,doc,views)


def clear_backdrop(path):
    from valley_highlands import read_mesh, save_mesh
    doc,views=read_mesh(path)
    if doc['asset'].get('extras',{}).get('openRidgeSaddle'):return
    view=doc['images'][0]['bufferView']
    pixels=np.array(Image.open(io.BytesIO(views[view])).convert('RGB'))
    h,w=pixels.shape[:2]
    u=(np.arange(w)+.5)/w
    v=(np.arange(h)+.5)/h
    # In the headset the large slanting oak behind the new saddle was on the
    # distant panorama shell (u=.89–.95), not on either wooded slope.
    longitude=(u-.705)%1
    sector=np.clip(longitude/.023,0,1)*np.clip((.359-longitude)/.024,0,1)
    vertical=np.clip((v-.20)/.055,0,1)*np.clip((.68-v)/.06,0,1)
    sky=np.array([193,221,239])+np.maximum(np.sin((.5-v)*np.pi),0)[:,None]**.69*np.array([-123,-85,-35])
    alpha=sector[None,:,None]*vertical[:,None,None]
    pixels=np.rint(pixels+(sky[:,None,:]-pixels)*alpha).clip(0,255).astype('u1')
    out=io.BytesIO()
    Image.fromarray(pixels).save(out,'PNG')
    views[view]=out.getvalue()
    doc['asset'].setdefault('extras',{})['openRidgeSaddle']=True
    save_mesh(path,doc,views)
