"""Rebuild the measured carpet flight and rails in the registered foyer frame."""
import io
import numpy as np
from PIL import Image

from import_world_mesh import write_textured_mesh

# Measured nosings in the latest foyer GLB, top landing to library.
EDGES = np.array([-2.80,-2.60,-2.47,-2.33,-2.16,-2.02,-1.86,-1.70,-1.54,-1.39,
                  -1.22,-1.05,-.89,-.73,-.57,-.39,-.21,-.02,.15,.32,.49,.66,.78])
HEIGHTS = np.array([-.16,-.25,-.31,-.37,-.43,-.50,-.565,-.63,-.70,-.762,-.818,
                    -.87,-.915,-.966,-1.012,-1.055,-1.095,-1.14,-1.182,-1.227,-1.276,-1.329])
# Each band ends at the vertical riser going down to the next tread.
def tread_height(z):
    return HEIGHTS[np.searchsorted(EDGES[1:], z, side='right').clip(0,len(HEIGHTS)-1)]


def axis(z):
    return np.interp(z, [-2.8,-2.45,-2.15,-.45,-.15,.32,.78], [-.54,-.46,-.36,-.20,-.13,.11,.16])


def width(z):
    return np.interp(z, [-2.8,-2.1,-.5,.3,.78], [.29,.32,.345,.39,.38])


def rebuild_flight(folder, pos, faces, panorama, doc, primitive):
    vertices, normals, texcoords, triangles = [], [], [], []
    # One texture page keeps the curved marble borders and carpet on the same draw.
    photo = Image.open(panorama).convert('RGB')
    w,h = photo.size
    rng = np.random.default_rng(7)
    page = np.zeros((256,1024,3), 'u1')
    grain = rng.normal(0,1.8,(256,256,1))
    y,x = np.indices((256,256))
    sample = np.asarray(photo.crop((int(.43*w),int(.86*h),int(.49*w),int(.94*h))).resize((256,256))).astype(float)
    carpet = np.median(sample.reshape(-1,3),axis=0)
    light = .83 + .19*x/255 + .12*np.exp(-((x-246)/6)**2)
    page[:,:256] = np.clip((carpet + .18*(sample-carpet) + grain)*light[:,:,None],0,255)
    page[:,256:512] = np.clip([193,178,152]+(2.6*np.sin(x/40+y/20)+grain[:,:,0])[:,:,None],0,255)
    page[:,512:768] = np.clip([139,91,32]+(np.cos(x/256*2*np.pi-.8)*35+
                               65*np.maximum(0,np.cos(x/256*2*np.pi-.8))**16)[:,:,None],0,255)
    page[:,768:] = np.clip(.72*page[:,:256].astype(float),0,255)
    def quad(p, band, u0=0., u1=1.):
        p=np.asarray(p)
        n=np.cross(p[1]-p[0],p[2]-p[0])
        n=n/max(np.linalg.norm(n),1e-10)
        first=len(vertices)
        vertices.extend(p); normals.extend([n]*4)
        texcoords.extend([((band+(u*.98+.01))/4,v) for u,v in [(u0,.01),(u1,.01),(u1,.99),(u0,.99)]])
        triangles.extend([first,first+1,first+2,first,first+2,first+3])
    def point(z,side,y):
        return [axis(z)+side*width(z),y,z]
    for i,(z0,z1,top) in enumerate(zip(EDGES,EDGES[1:],HEIGHTS)):
        low=HEIGHTS[i+1] if i+1<len(HEIGHTS) else -1.35
        for left,right,band in [(-1,-.65,1),(-.65,.65,0),(.65,1,1)]:
            quad([point(z0,left,top),point(z1,left,top),point(z1,right,top),point(z0,right,top)],band)
            quad([point(z1,left,top),point(z1,left,low),point(z1,right,low),point(z1,right,top)],3 if band==0 else 1)
        quad([point(z0,-1,top),point(z1,-1,top),point(z1,-1,top-.13),point(z0,-1,top-.13)],1)
        # The gallery-facing stair string runs down to the lounge floor. Its
        # solid face hides the space between the floor and the raised flight.
        quad([point(z0,1,top),point(z1,1,top),point(z1,1,-1.44),point(z0,1,-1.44)],1)
    def tube(path,radius):
        path=np.asarray(path)
        tangent=np.gradient(path,axis=0)
        tangent/=np.linalg.norm(tangent,axis=1)[:,None]
        across=np.cross(tangent,[1.,0.,0.])
        across/=np.linalg.norm(across,axis=1)[:,None]
        other=np.cross(tangent,across)
        angle=np.arange(13)*2*np.pi/12
        rings=path[:,None,:]+radius*(np.cos(angle)[None,:,None]*across[:,None,:]+np.sin(angle)[None,:,None]*other[:,None,:])
        for a,b in zip(rings,rings[1:]):
            for j in range(12):
                quad([a[j],a[j+1],b[j+1],b[j]],2,j/12,(j+1)/12)
    mid=(EDGES[:-1]+EDGES[1:])/2
    def rail(z,side,above):
        return point(z,side*.97,np.interp(z,mid,HEIGHTS)+above)
    for side in (-1,1):
        zs=np.linspace(EDGES[0],(-.22 if side==1 else EDGES[-1]-.12),90)
        tube([rail(z,side,.295) for z in zs],.010)
        tube([rail(z,side,.05) for z in zs],.006)
        for z0,z1 in zip(zs[:-1:8],zs[8::8]):
            tube([rail(z0,side,a) for a in (tread_height(z0)-np.interp(z0,mid,HEIGHTS),.295)],.008)
            # Repeating oval goldwork follows the slope of each bay.
            oval=np.linspace(0,2*np.pi,27)
            tube([rail((z0+z1)/2+.46*(z1-z0)*np.cos(t),side,.172+.109*np.sin(t)) for t in oval],.005)
    # Low side steps through the open end of the rail into the window lounge.
    for z0,z1,top in zip(EDGES,EDGES[1:],HEIGHTS):
        if z0 < -.22 or z1 > .49:
            continue
        for band in range(3):
            lo,hi=band*.076,(band+1)*.076
            y=top+(band+1)*(-1.42-top)/4
            x0,x1=axis(z0)+width(z0),axis(z1)+width(z1)
            quad([[x0+lo,y,z0],[x1+lo,y,z1],[x1+hi,y,z1],[x0+hi,y,z0]],1)
            upper=top+band*(-1.42-top)/4
            quad([[x0+lo,upper,z0],[x1+lo,upper,z1],[x1+lo,y,z1],[x0+lo,y,z0]],1)
    # Join the runner to a solid landing and replace the folded-back scanner
    # triangles beside the upper stairs with the photographed plaster panelling.
    back=-3.94
    start=EDGES[0]
    for left,right,band in [(-1,-.65,1),(-.65,.65,0),(.65,1,1)]:
        quad([point(back,left,-.16),point(start,left,-.16),point(start,right,-.16),point(back,right,-.16)],band)
    quad([point(back,-1.45,-.16),point(start,-1.45,-.16),point(start,-1,-.16),point(back,-1,-.16)],1)
    for side in (-1,1):
        tube([point(z,side*.97,.135) for z in [back,start]],.010)
        for z in np.linspace(back,start,7):
            tube([point(z,side*.97,y) for y in [-.16,.135]],.008)
    wall=[];coords=[];idx=[]
    def panel(z0,z1,bottom,top):
        first=len(wall)
        for z,y in [(z0,bottom),(z1,bottom),(z1,top),(z0,top)]:
            wall.append([axis(z)-width(z)-.105,y,z])
        coords.extend([(0,1),(1,1),(1,0),(0,0)])
        idx.extend([first,first+1,first+2,first,first+2,first+3])
    zs=np.linspace(back,.425,6)
    for z0,z1 in zip(zs,zs[1:]):
        panel(z0,z1,-1.5,1.65)
    # The solid pier behind the last armchair is at z=-3.90. Its lower
    # plaster was occluded in the capture. Carry the panel down to the floor
    # and turn it into the adjoining doorway to close the exposed jamb.
    panel_normals=[[1.,0.,0.]]*len(wall)
    for a,b in [(.36,.97),(.97,1.58)]:
        first=len(wall)
        wall.extend([[a,-1.44,-3.84],[b,-1.44,-3.84],[b,1.46,-3.84],[a,1.46,-3.84]])
        coords.extend([(0,1),(1,1),(1,0),(0,0)])
        idx.extend([first,first+1,first+2,first,first+2,first+3])
        panel_normals.extend([[0.,0.,1.]]*4)
    first=len(wall)
    wall.extend([[.36,-1.44,-4.48],[.36,-1.44,-3.84],[.36,1.46,-3.84],[.36,1.46,-4.48]])
    coords.extend([(0,1),(1,1),(1,0),(0,0)])
    idx.extend([first,first+1,first+2,first,first+2,first+3])
    panel_normals.extend([[-1.,0.,0.]]*4)
    texture=photo.crop((int(.175*w),int(.28*h),int(.30*w),int(.68*h)))
    png=io.BytesIO();texture.save(png,'PNG')
    write_textured_mesh(folder/'panelling.glb',doc,primitive,np.array(wall,'<f4'),
                        np.asarray(panel_normals,'<f4'),np.array(coords,'<f4'),np.array(idx),png.getvalue())

    encoded=io.BytesIO(); Image.fromarray(page).save(encoded,'PNG')
    write_textured_mesh(folder/'flight.glb',doc,primitive,np.asarray(vertices,'<f4'),np.asarray(normals,'<f4'),
                        np.asarray(texcoords,'<f4'),np.asarray(triangles),encoded.getvalue())
    tri=pos[faces]
    c=tri.mean(1);z=c[:,2]
    level=tread_height(z)
    replaced=(z>=EDGES[0]-.015)&(z<=EDGES[-1]+.015)&(abs(c[:,0]-axis(z))<width(z)+.065)
    flight = replaced & (c[:,1]>level-.14) & (c[:,1]<1.52)
    landing = (z>-4.02)&(z<-2.75)&(c[:,0]>-1.6)&(c[:,0]<-.12)&(c[:,1]>-.36)&(c[:,1]<1.55)
    spiral = (z>-3.96)&(z<.67)&(c[:,0]<axis(z)-.06)&(c[:,0]>-2.2)&(c[:,1]>level-.13)&(c[:,1]<1.52)
    return ~(flight | landing | spiral)

