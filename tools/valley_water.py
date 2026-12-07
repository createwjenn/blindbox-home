"""Bake the visible lake footprint, reflected landscape and waterfall spray."""
import struct

import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage
from scipy.spatial import ConvexHull

from refine_dream_house import spherical_uv


def panorama_rays(u, v):
    az=(u-.5)*2*np.pi
    el=(.5-v)*np.pi
    return np.stack((np.sin(az)*np.cos(el),np.sin(el),-np.cos(az)*np.cos(el)),axis=2)


def stage_points(rays, depths):
    pos=rays*depths[:,:,None]
    stage=pos[:,:,[2,1,0]]*.5
    stage[:,:,2]*=-1
    return stage


def bake_valley_water(folder,capture,faces,backdrop,doc,primitive):
    # Trace the actual waterline in the panorama, including the inlet at the falls.
    low,high=.462,.58
    top,bottom=.523,.595
    w,h=250,130
    u,v=np.meshgrid(np.linspace(low,high,w),np.linspace(top,bottom,h))
    polygon=[(.465,.526),(.471,.526),(.483,.528),(.494,.531),(.508,.530),(.522,.532),
             (.529,.535),(.524,.538),(.534,.543),(.554,.547),(.566,.551),(.577,.552),
             (.569,.558),(.561,.558),(.558,.566),(.554,.572),(.548,.577),(.547,.586),
             (.538,.590),(.525,.587),(.511,.583),(.504,.579),(.497,.574),(.501,.570),
             (.491,.566),(.492,.561),(.484,.558),(.481,.553),(.478,.55),(.476,.541),
             (.472,.536),(.467,.534)]
    mask=Image.new('1',(w,h))
    ImageDraw.Draw(mask).polygon([((x-low)/(high-low)*(w-1),(y-top)/(bottom-top)*(h-1)) for x,y in polygon],fill=1)
    wet=np.asarray(mask)
    from valley_course import LAKE_LEVEL
    from import_world_mesh import write_textured_mesh
    import io
    rays=panorama_rays(u,v)
    # A lake is level. A first ray hit on a leaf or the side of the inlet
    # must never pull a water vertex upwards into a tall reflective sheet.
    pos=stage_points(rays,2*LAKE_LEVEL/rays[:,:,1])
    # From another bank the player can see behind leaves that occluded water
    # in the panorama. Extend the basin underneath both banks in world space.
    survey = pos[wet][:,[0,2]]
    hull = ConvexHull(survey)
    pitch = .14
    low_x,low_z = survey.min(0)-2.4
    high_x,high_z = survey.max(0)+2.4
    xx,zz=np.meshgrid(np.arange(low_x,high_x,pitch),np.arange(low_z,high_z,pitch))
    distance=np.max(hull.equations[:,0]*xx[:,:,None]+hull.equations[:,1]*zz[:,:,None]+hull.equations[:,2],axis=2)
    wet=distance<2.0
    h,w=wet.shape
    shore=np.clip((2.0-distance)/1.35,0,1)
    pos=np.stack((xx,np.full_like(xx,LAKE_LEVEL),zz),axis=2)
    rays_back=np.stack((-zz,np.full_like(xx,LAKE_LEVEL),xx),axis=2)
    puv=spherical_uv(rays_back.reshape(-1,3)).reshape(h,w,2)
    impact=np.exp(-((puv[:,:,0]-.47)/.009)**2-((puv[:,:,1]-.530)/.004)**2)
    with (folder/'lake.bin').open('wb') as file:
        file.write(struct.pack('>ii',w,h));file.write(wet.astype('u1').tobytes())
        file.write(np.dstack((pos,shore,impact))[wet].astype('>f4').tobytes())
    # Give the lake optical depth beneath the moving reflections. Feather the
    # edge so the source shoreline can cover the transition naturally.
    grid=np.full(wet.shape,-1);grid[wet]=np.arange(wet.sum())
    a,b,c,e=(g.ravel() for g in (grid[:-1,:-1],grid[:-1,1:],grid[1:,:-1],grid[1:,1:]))
    tri=np.concatenate((np.stack((a,c,b),1),np.stack((b,c,e),1)))
    tri=tri[tri.min(1)>=0]
    pts=pos[wet].copy();pts[:,1]-=.025
    uv=np.column_stack(((xx[wet]-xx.min())/(xx.max()-xx.min()),(zz[wet]-zz.min())/(zz.max()-zz.min())))
    shallow=np.exp(-ndimage.distance_transform_edt(wet)/14)
    rng=np.random.default_rng(1359)
    caustic=ndimage.gaussian_filter(rng.normal(size=(h,w)),(1,3))
    caustic=np.clip(caustic/caustic.std(),-2,2)
    bed=np.array([24,70,91])+shallow[:,:,None]*[26,33,16]+caustic[:,:,None]*[2,3,3]
    bed+=impact[:,:,None]*[110,106,99]
    tex=io.BytesIO();Image.fromarray(np.uint8(bed.clip(0,255))).save(tex,'PNG')
    normals=np.zeros_like(pts);normals[:,1]=1
    write_textured_mesh(folder/'lake-bed.glb',doc,primitive,pts.astype('<f4'),normals.astype('<f4'),
                        uv.astype('<f4'),tri,tex.getvalue(),opacity=np.minimum(1,2*shore[wet]))
    # Remove baked blue water within the replacement footprint. Retain bank
    # geometry at the feathered border and foreground surfaces outside it.
    centers=capture[faces].mean(1)
    cu,cv=spherical_uv(centers).T
    cmask=Image.new('1',(512,256))
    ImageDraw.Draw(cmask).polygon([((x-low)/(high-low)*511,(y-top)/(bottom-top)*255) for x,y in polygon],fill=True)
    inside=ndimage.binary_erosion(np.asarray(cmask),iterations=2)
    i=np.rint((cu-low)/(high-low)*511).astype(int).clip(0,511)
    j=np.rint((cv-top)/(bottom-top)*255).astype(int).clip(0,255)
    submerged=inside[j,i]&(cu>low)&(cu<high)&(cv>top)&(cv<bottom)&(np.linalg.norm(centers,axis=1)>9)
    # The lip is narrower than the spray at the bottom. Rows follow the visible
    # left and right banks of the curtain and end at the lake's impact patch.
    frac=np.linspace(0,1,73)
    left=np.interp(frac,[0,.16,.65,1],[.4657,.4652,.4646,.4647])
    right=np.interp(frac,[0,.16,.65,1],[.4733,.4736,.4741,.4732])
    uu=left[:,None]+(right-left)[:,None]*np.linspace(0,1,65)
    vv=np.broadcast_to((.529-frac*.0588)[:,None],uu.shape)
    rays=panorama_rays(uu,vv)
    # Use the same cliff profile as the horizon mesh so the curtain stays on
    # the face when viewed from either bank.
    # The lower lip meets the same plane as the lake. Keep the drop close
    # to vertical, with a modest outward arc toward its plunge pool.
    radius=2*LAKE_LEVEL/rays[0,32,1]
    profile=(radius+1.0*frac)/np.cos((.5-vv[:,0])*np.pi)
    pos=stage_points(rays,profile[:,None]-.46)
    (folder/'waterfall.bin').write_bytes(pos.astype('>f4').tobytes())
    write_valley_water_textures(folder, backdrop)
    print(f'Lake has {wet.sum():,} vertices; cascade depths {profile.min():.1f} to {profile.max():.1f}.')
    return (vv[::-1,0],profile[::-1]), submerged


def write_valley_water_textures(folder, backdrop):
    # Keep the real valley colour and sky/treeline contrast for mirror rays.
    reflection=np.asarray(backdrop.resize((2048,1024),Image.Resampling.LANCZOS)).astype('f')
    # Water absorbs warm light. Compress extreme highlights before compositing
    # the reflected sky and trees over the transmitted lake colour.
    reflection=reflection*[.62,.68,.70]+[26,43,55]
    Image.fromarray(np.uint8(reflection.clip(0,255))).save(folder/'reflection.png')
    rng=np.random.default_rng(144)
    def noise(sy,sx):
        a=ndimage.gaussian_filter(rng.normal(size=(1024,1024)),(sy,sx),mode='wrap')
        return a/a.std()
    short=noise(2.2,10)*.64+noise(5,26)*.36+noise(.9,4)*.17
    crest=np.clip((short-.7)*1.55,0,1)
    wind=np.full((1024,1024,4),255,dtype='u1')
    wind[:,:,3]=np.uint8(245*crest**1.8)
    Image.fromarray(wind).save(folder/'wind-glints.png')
    ribbons=noise(40,3.6)*.50+noise(10,1.4)*.22+noise(74,10)*.38+noise(24,.75)*.18
    air=np.clip(.45+.33*ribbons,0,1)
    rgba=np.stack((.56+.44*air,.73+.27*air,.84+.16*air,.14+.86*air**1.4),axis=2)
    Image.fromarray(np.uint8(255*rgba)).save(folder/'fall-filaments.png')
