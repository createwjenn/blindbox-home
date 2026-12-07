"""Model the villa's garden road and its flanking lawns in world space."""
import json
import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage
from scipy.interpolate import PchipInterpolator
from scipy.spatial import cKDTree
from import_world_mesh import write_textured_mesh
from villa_pond import png_bytes

# Inside the garden walls and alongside the deck. Coordinates follow the
# original GLB's stone footpath, which widens and bends toward the garden gate.
GARDEN = [(-6.75,-.16),(-5.05,-.22),(-2.36,1.82),(-.89,.08),(-.69,.03),
          (-.10,.64),(.60,1.11),(3.55,3.32),(4.08,3.85),(3.11,6.30),(2.12,8.25),
          (-4.80,8.25),(-6.96,5.35)]
ROAD = [(-.12,.68,.21),(.035,1.20,.24),(-.02,1.70,.27),(-.43,2.46,.30),
        (-.91,3.31,.33),(-1.39,4.19,.36),(-1.21,4.91,.33),(-1.17,5.50,.36),
        (-1.55,6.20,.38),(-2.53,6.91,.39),(-3.72,8.28,.40)]
LO = np.array([-7.0,-.28])
HI = np.array([4.20,8.32])


def build_landscape(folder, wetness, doc, primitive, pos, uv, atlas, photo):
    rng = np.random.default_rng(2147)
    nav = json.loads((folder.parent/'navigation.json').read_text())
    rows = np.array([r[:3] for r in nav['nodes'] if r[3] is None])
    tree = cKDTree((rows[:,:2]+.5)*nav['cell'])
    # Use the game's surveyed support elevation. Smooth within a fraction of
    # a cell so Tung's feet and the crown of the road meet at every turn.
    grid_x = np.linspace(LO[0],HI[0],281)
    grid_z = np.linspace(LO[1],HI[1],216)
    x,z = np.meshgrid(grid_x,grid_z)
    points = np.stack((x,z),axis=-1)
    distance,ids = tree.query(points,k=5)
    weight = 1/(.003+distance**2)
    ground = ndimage.gaussian_filter((rows[ids,2]*weight).sum(2)/weight.sum(2),.85)
    polygon = Image.new('L',(len(grid_x),len(grid_z)))
    scale = np.array([len(grid_x)-1,len(grid_z)-1])/(HI-LO)
    ImageDraw.Draw(polygon).polygon([tuple(p) for p in (np.array(GARDEN)-LO)*scale],fill=1)
    inside = np.array(polygon,dtype=bool)
    xyz = np.stack((x,ground,z),axis=2)
    inside &= wetness(xyz.reshape(-1,3)).reshape(x.shape)<.04
    distance_to_edge = (ndimage.distance_transform_edt(inside)-ndimage.distance_transform_edt(~inside))/scale[0]

    def sample(field,xx,zz):
        return ndimage.map_coordinates(field,[(zz-LO[1])*scale[1],(xx-LO[0])*scale[0]],order=1,mode='nearest')

    road = np.array(ROAD)
    center = PchipInterpolator(road[:,1],road[:,0])
    width = PchipInterpolator(road[:,1],road[:,2])
    def road_distance(xx,zz):
        t = np.clip(zz,road[0,1],road[-1,1])
        # Perpendicular distance keeps the width consistent around the bend.
        offset = abs(xx-center(t))/np.sqrt(1+center.derivative()(t)**2)
        return np.hypot(offset,zz-t)-width(t)

    # Broad daylight and canopy shadows come from the original ground texture.
    # Discard its projected high-frequency paint and sample new detail in X/Z.
    src = (pos[:,0]>LO[0])&(pos[:,0]<HI[0])&(pos[:,2]>LO[1])&(pos[:,2]<HI[1])
    footprint = pos[src]
    floor = abs(footprint[:,1]-sample(ground,footprint[:,0],footprint[:,2]))<.20
    coords = uv[src][floor]
    pixels=(coords*np.array(atlas.size)).astype(int).clip(0,np.array(atlas.size)-1)
    rgb=np.asarray(atlas)[pixels[:,1],pixels[:,0]].astype(float)
    light = rgb @ [.24,.62,.14]
    valid = light>22
    dist,closest = cKDTree(footprint[floor][valid][:,[0,2]]).query(points)
    illumination = np.where(dist<.45,np.clip(light[valid][closest]/115,.50,1.24),.9)
    illumination = ndimage.gaussian_filter(illumination,3.7)
    def bake_texture():
        pixels_per_unit=240
        w,h=np.ceil((HI-LO)*pixels_per_unit).astype(int)
        zz,xx=np.indices((h,w),dtype='f4')
        xx=xx/pixels_per_unit+LO[0];zz=zz/pixels_per_unit+LO[1]
        noise=rng.standard_normal((h,w),dtype='f4')
        def band(sigma):
            result=ndimage.gaussian_filter(noise,sigma)
            return result/max(result.std(),.00001)
        medium=band(3);fine=band(.85);broad=sample(illumination,xx,zz)
        variation=medium*3.1+fine*4.9+noise*2.3
        turf=np.array([67,88,43])+variation[:,:,None]*[.88,1.,.63]
        turf=(turf*broad[:,:,None]).clip(0,255).astype('u1')
        # Tiny overlapping blades persist between the modelled tufts and at
        # distance; their physical size does not depend on the camera angle.
        image=Image.fromarray(turf)
        pen=ImageDraw.Draw(image)
        for col,row in zip(rng.integers(0,w,145000),rng.integers(0,h,145000)):
            base=turf[row,col].astype(int)
            drift=int(rng.integers(-5,6))
            length=int(rng.integers(3,10))
            tint=int(rng.integers(-18,27))
            pen.line((col,row,col+drift,row-length),fill=tuple((base+[tint,tint,int(tint*.65)]).clip(0,255)),width=1)
        # Weathered andesite setts with staggered joints and varied, chipped
        # corners. The stone pattern uses physical distances along the road.
        s=.148
        row=np.floor((zz+.006*medium)/s).astype(int)
        local_z=(zz+.006*medium)/s-row
        across=xx+.018*np.sin(zz*3.1)+.006*fine
        cell=across/.215+row*.49+.14*np.sin(row*6.7)
        column=np.floor(cell).astype(int);local_x=cell-column
        joint=np.minimum(np.minimum(local_x,1-local_x)*.215,np.minimum(local_z,1-local_z)*s)
        bevel=np.clip((joint-.002)/.009,0,1)
        salt=np.mod(np.sin(column*43.78+row*13.267)*43758.55,1)
        fleck=medium*3.4+fine*4.5+noise*3.9
        stone=(np.array([95,99,98])+(salt*22-11+fleck)[:,:,None])*broad[:,:,None]
        mortar=(np.array([52,55,46])+medium[:,:,None]*3)*broad[:,:,None]
        paving=mortar*(1-bevel[:,:,None])+stone*bevel[:,:,None]
        verge=road_distance(xx,zz)+.008*medium+.012*np.sin(4.6*zz)
        road_alpha=np.clip(.5-verge/.026,0,1)[:,:,None]
        return Image.fromarray((np.asarray(image)*(1-road_alpha)+paving*road_alpha).clip(0,255).astype('u1'))

    road_offset=road_distance(x,z)
    # A gently crowned road sheds into the lawn at the joint. Tuck the
    # perimeter beneath the existing garden rather than exposing a raised lip.
    support=ground+.013+.012*np.clip(-road_offset/.18,0,1)-.065*np.clip(1-distance_to_edge/.14,0,1)
    xyz[:,:,1]=support
    grid=np.arange(x.size).reshape(x.shape)
    draw=inside[:-1,:-1]&inside[1:,1:]
    a,b,c,d=[idx[draw] for idx in (grid[:-1,:-1],grid[1:,:-1],grid[:-1,1:],grid[1:,1:])]
    triangles=np.stack((a,b,c,c,b,d),axis=-1)
    coords=(points-LO)/(HI-LO)
    normals=np.zeros_like(xyz);normals[:,:,1]=1
    ground_paint=bake_texture()
    # Sample the same turf on the continuation of the hill. Mirrored borders
    # keep the repeating detail continuous past the walking survey.
    from villa_hillside import build_hillside
    patch=np.asarray(ground_paint.crop((870,708,1190,1028)))
    tile=np.concatenate((patch,patch[:,::-1]),axis=1)
    tile=np.concatenate((tile,tile[::-1]),axis=0)
    def edge_distance(xx,zz):
        dx=np.maximum(np.maximum(LO[0]-xx,xx-HI[0]),0)
        dz=np.maximum(np.maximum(LO[1]-zz,zz-HI[1]),0)
        return sample(distance_to_edge,xx,zz)-np.hypot(dx,dz)
    build_hillside(folder,photo,lambda xx,zz:sample(support,xx,zz),edge_distance,Image.fromarray(tile))
    write_textured_mesh(folder/'lawn-and-road.glb',doc,primitive,xyz.reshape(-1,3).astype('<f4'),
                        normals.reshape(-1,3).astype('<f4'),coords.reshape(-1,2).astype('<f4'),
                        triangles,png_bytes(ground_paint))

    # Bent tapered grass blades have visible silhouettes in stereo. Keep the
    # road and pond free of grass, including between the tufts at the verge.
    roots=rng.uniform(LO,HI,size=(17000,2))
    xx,zz=roots.T
    keep=(sample(distance_to_edge,xx,zz)>.07)&(road_distance(xx,zz)>.018)
    roots=np.repeat(roots[keep],4,axis=0)
    xx,zz=roots.T; theta=rng.uniform(0,2*np.pi,len(roots))
    xx=xx+.012*np.cos(theta);zz=zz+.012*np.sin(theta)
    foot=np.stack((xx,sample(support,xx,zz)-.001,zz),axis=1)
    direction=np.stack((np.cos(theta),np.zeros(len(theta)),np.sin(theta)),axis=1)
    side=np.stack((-direction[:,2],direction[:,1],direction[:,0]),axis=1)*rng.uniform(.002,.004,(len(xx),1))
    height=rng.uniform(.017,.044,len(xx))
    mid=foot+direction*height[:,None]*.26;mid[:,1]+=height*.64
    tip=foot+direction*height[:,None]*.74;tip[:,1]+=height
    vertices=np.stack((foot-side,foot+side,mid-side*.55,mid+side*.55,tip),axis=1)
    lighting=sample(illumination,xx,zz)*rng.uniform(.81,1.12,len(xx))
    hue=rng.uniform(-7,8,len(xx))
    grass=np.stack((66+hue,91+hue,40+hue*.48),axis=1)*lighting[:,None]
    shades=np.array([.69,.75,.98,1.04,1.24])[None,:,None]
    colors=(grass[:,None,:]*shades/255).clip(0,1)
    # COLOR_0 is linear glTF colour; convert our sRGB palette for display.
    colors=np.where(colors<=.04045,colors/12.92,((colors+.055)/1.055)**2.4)
    faces=np.arange(len(roots))[:,None]*5+np.array([0,1,2,2,1,3,2,3,4])
    normals=np.zeros_like(vertices);normals[:,:,1]=1
    write_textured_mesh(folder/'lawn-blades.glb',doc,primitive,vertices.reshape(-1,3).astype('<f4'),
                        normals.reshape(-1,3).astype('<f4'),np.zeros((vertices.size//3,2),'<f4'),
                        faces,png_bytes(Image.new('RGB',(2,2),'white')),colors=colors.reshape(-1,3))
    print(f'Garden road and lawn: {len(a)*2:,} terrain triangles, {len(roots):,} blades.')

    def replaces(vertices):
        shape=vertices.shape[:-1]
        xx,yy,zz=vertices.reshape(-1,3).T
        in_bounds=(xx>=LO[0])&(xx<=HI[0])&(zz>=LO[1])&(zz<=HI[1])
        inside=sample(distance_to_edge,xx,zz)>.065
        # Retain trees, the raised villa and the neighbouring gardens. Remove
        # low scan surfaces which otherwise poke through the road or lawn.
        below=yy<sample(support,xx,zz)+.38
        return (in_bounds&inside&below).reshape(shape)
    return replaces
