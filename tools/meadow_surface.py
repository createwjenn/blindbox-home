"""Build a continuous meadow floor from the uploaded GLB and retain volumetric vegetation."""
import gzip
import io
import json
import struct

import numpy as np
from PIL import Image, ImageDraw
from scipy.ndimage import gaussian_filter, map_coordinates
from scipy.spatial import cKDTree

from build_headset_worlds import WIDTHS, read_spz
from clean_beach_splats import merge_surface_splats
from garden_pond_panorama import fit_walking_heights
from import_world_horizons import sphere
from import_world_mesh import write_textured_mesh
from mesh_course_surface import REGISTRATION
from refine_dream_house import spherical_uv


def build_meadow(folder, capture, faces, uv, atlas, panorama, doc, primitive):
    scale, *offset = REGISTRATION['chill-guy']
    pos = capture * scale + np.array(offset, dtype='f4')
    fit_walking_heights(folder, pos, faces)
    nav = json.loads((folder/'navigation.json').read_text())
    nodes = np.array([row[:3] for row in nav['nodes']])
    xz = (nodes[:, :2]+.5)*nav['cell']
    route = cKDTree(xz)
    tri = pos[faces]
    centers = tri.mean(1)
    delta, near = route.query(centers[:, [0,2]])
    n = np.cross(tri[:,1]-tri[:,0], tri[:,2]-tri[:,0])
    error = abs(centers[:,1]-nodes[near,2])
    valid = ((delta < 4) & (error < .45) & (abs(n[:,1]) > .68*np.linalg.norm(n,axis=1))
             & (np.ptp(tri,axis=1).max(1) < 1.25))
    ids = np.flatnonzero(valid)
    tri = tri[ids]
    lo = xz.min(0)-1.8
    hi = xz.max(0)+1.8
    def coords(s, t):
        return lo + np.stack(np.broadcast_arrays(s,t),axis=-1)*(hi-lo)
    gx, gz = np.meshgrid(np.linspace(0,1,145), np.linspace(0,1,161))
    grid = coords(gx,gz)
    distance, nearest = cKDTree(centers[ids][:,[0,2]]).query(grid,k=8)
    weights = 1/np.maximum(.025,distance)**2
    ground = gaussian_filter((centers[ids,1][nearest]*weights).sum(-1)/weights.sum(-1), .9)
    # Keep the character and the visible floor coincident on the playable route.
    distance, nearest = route.query(grid,k=4)
    w = 1/np.maximum(.008,distance)**2
    fit = (nodes[nearest,2]*w).sum(-1)/w.sum(-1)
    blend = np.clip(1-distance[:,:,0]/.5,0,1)
    ground = ground*(1-blend)+fit*blend
    def sample_floor(xz):
        s,t = ((xz-lo)/(hi-lo)).T
        return map_coordinates(ground,[t*(len(ground)-1), s*(ground.shape[1]-1)],order=1,mode='nearest')
    verts = np.stack([grid[:,:,0],ground,grid[:,:,1]],axis=-1).reshape(-1,3).astype('<f4')
    width,height = 2560,3072
    # Top-down face IDs preserve chart seams and the atlas's authored UVs.
    canvas = Image.new('I',(width,height),-1)
    draw = ImageDraw.Draw(canvas)
    xy = (tri[:,:,[0,2]]-lo)/(hi-lo)*[width,height]-.5
    for i in np.argsort(error[ids])[::-1]:
        draw.polygon(xy[i].flatten().tolist(),fill=int(i))
    facemap = np.asarray(canvas)
    rgb = np.asarray(atlas)
    with Image.open(panorama) as image:
        photo = np.array(image.convert('RGB'))
        sphere(folder/'sky.glb',image.convert('RGB'),lossless=True)
    texture = np.empty((height,width,3),dtype='u1')
    for top in range(0,height,64):
        rows,cols = np.indices((min(64,height-top),width))
        xz_block = coords((cols.ravel()+.5)/width, (rows.ravel()+top+.5)/height)
        xx,zz = xz_block.T
        rays = (np.column_stack((xx,sample_floor(xz_block),zz))-offset)/scale
        pu,pv = (spherical_uv(rays)*photo.shape[1::-1]-.5).T
        fallback = np.column_stack([map_coordinates(photo[:,:,c],[pv,pu],order=1,mode='nearest') for c in range(3)])
        idx = facemap[top:top+len(rows)].ravel()
        use = idx>=0
        ii = idx[use]
        a,b,c = tri[ii][:,:,[0,2]].transpose(1,0,2)
        e,f,q = b-a,c-a,xz_block[use]-a
        det = e[:,0]*f[:,1]-e[:,1]*f[:,0]
        u = (q[:,0]*f[:,1]-q[:,1]*f[:,0])/det
        v = (e[:,0]*q[:,1]-e[:,1]*q[:,0])/det
        ta,tb,tc = uv[faces[ids[ii]]].transpose(1,0,2)
        sx,sy = ((ta+(tb-ta)*u[:,None]+(tc-ta)*v[:,None])*atlas.size-.5).T
        col = np.column_stack([map_coordinates(rgb[:,:,c],[sy,sx],order=1,mode='nearest') for c in range(3)])
        paint = np.clip((col.max(1).astype(float)-8)/20,0,1)[:,None]
        fallback[use] = np.rint(col*paint+fallback[use]*(1-paint))
        texture[top:top+len(rows)] = fallback.reshape((*rows.shape,3))
    # The source has torn UV islands under the flowers. Reject sharp islands
    # against the local paint while preserving the larger fork, light and shade.
    from PIL import ImageFilter
    local = Image.fromarray(texture).resize((320,384),Image.Resampling.BOX)
    local = local.filter(ImageFilter.MedianFilter(5)).resize((width,height), Image.Resampling.BICUBIC)
    guide = np.asarray(local).astype('f4')
    detail = texture.astype('f4')-guide
    weight = np.clip(1-abs(detail).max(2)/70,.03,.8)
    texture = np.uint8(np.clip(guide+detail*weight[:,:,None],0,255))
    ground_cover(folder,lo,hi,sample_floor,texture)
    png = io.BytesIO()
    Image.fromarray(texture).save(png,'PNG')
    normals = np.zeros_like(verts)
    normals[:,1] = 1
    base = np.arange(gx.size).reshape(gx.shape)[:-1,:-1].ravel()
    stride = gx.shape[1]
    ix = np.column_stack([base,base+stride,base+1,base+1,base+stride,base+stride+1])
    write_textured_mesh(folder/'path.glb',doc,primitive,verts,normals,
                        np.stack([gx,gz],axis=-1).reshape(-1,2).astype('<f4'),ix,png.getvalue())
    # Keep individual blades, flower heads and canopy in stereo. The inside of
    # the route is already painted by the mesh, so drop coincident ground splats.
    fields = [[] for _ in WIDTHS]
    centers = []
    for section in sorted(folder.parent.glob('section-*.spz')):
        raw,header = read_spz(section)
        count = header[2]
        packed = np.frombuffer(raw,'u1',count*9,16).reshape(-1,3,3).astype('i4')
        bits = packed[:,:,0] | packed[:,:,1]<<8 | packed[:,:,2]<<16
        pts = (((bits^0x800000)-0x800000)/(1<<header[4])).astype('f4')
        sxz = pts[:,[0,2]]*[1,-1]
        margin = np.minimum(sxz-lo,hi-sxz).min(1)
        keep = ((np.linalg.norm(pts,axis=1)<24) &
                ((margin<.55) | (-pts[:,1]>sample_floor(sxz)+.15)))
        centers.append(pts[keep])
        at = 16
        for field,width in zip(fields,WIDTHS):
            field.append(np.frombuffer(raw,'u1',count*width,at).reshape(count,width)[keep])
            at += count*width
    packed, points = merge_surface_splats([np.concatenate(f) for f in fields],np.concatenate(centers),
                                           header[4],920000,.012)
    hdr = struct.pack('<IIIBBBB',*header[:2],len(points),*header[3:])
    (folder/'planting.spz').write_bytes(gzip.compress(hdr+b''.join(f.tobytes() for f in packed),mtime=0))
    print(f'{len(ids):,} original floor faces, {100*(facemap>=0).mean():.1f}% atlas coverage, {len(points):,} vegetation and surround samples.')


def ground_cover(folder, lo, hi, sample_floor, texture):
    from import_world_models import write_glb
    rng = np.random.default_rng(299)
    paths = []
    colors = []
    def triangles(vertices, rgb):
        paths.append(vertices.reshape(-1,3))
        colors.append(rgb.reshape(-1,3))
    xz = rng.uniform(lo+.12,hi-.12,(26000,2))
    sx,sz = ((xz-lo)/(hi-lo)*texture.shape[1::-1]).astype(int).T
    color = texture[sz,sx].astype(float)
    grassy = (color[:,1]>color[:,0]*.92)&(color[:,1]>color[:,2]+18)
    xz,color = xz[grassy],color[grassy]
    # Blade tone follows the actual light and shadow baked on the meadow.
    def line(array):
        return np.repeat(array[:,None,:],3,axis=1)
    for i in range(4):
        points = xz + rng.normal(0,.018,xz.shape)
        x,z = points.T
        h = rng.uniform(.021,.073,len(x))
        angle = rng.uniform(0,2*np.pi,len(x))
        width = rng.uniform(.0025,.006,len(x))
        dx,dz = width*np.cos(angle),width*np.sin(angle)
        y = sample_floor(points)-.003
        verts = np.stack([np.column_stack((x-dx,y,z-dz)),np.column_stack((x+dx,y,z+dz)),
                          np.column_stack((x+.29*h+dz,y+h,z-.13*h+dx))],axis=1)
        tone = line(color)
        tone[:,0:2] *= .82
        tone[:,2] = np.minimum(255,color*1.2+[5,7,0])
        triangles(verts,tone)
    # Group flowers loosely in grassy places with breaks between stands.
    patches = xz[rng.choice(len(xz),100,replace=False)]
    buds = np.repeat(patches,7,axis=0)+rng.normal(0,.095,(len(patches)*7,2))
    sx,sz = ((buds-lo)/(hi-lo)*texture.shape[1::-1]).astype(int).T
    sx,sz = sx.clip(0,texture.shape[1]-1),sz.clip(0,texture.shape[0]-1)
    col = texture[sz,sx].astype(float)
    keep = (col[:,1]>col[:,0]*.9)&(col[:,1]>col[:,2]+18)
    buds,col = buds[keep],col[keep]
    x,z = buds.T
    gy = sample_floor(buds)
    y = gy+rng.uniform(.04,.11,len(x))
    radius = rng.uniform(.009,.023,len(x))
    spin = rng.uniform(0,2*np.pi,len(x))
    light = (.50+.50*col[:,1:2]/160).clip(.45,1)
    palette = np.array([[251,203,74],[253,227,141],[242,170,168],[241,230,197]])
    paint = palette[rng.choice(4,len(x),p=[.55,.20,.15,.1])]*light
    triangles(np.stack([np.column_stack((x-.0016,gy,z)),np.column_stack((x+.0016,gy,z)),np.column_stack((x,y,z))],axis=1),line(col))
    for angle in np.arange(7)*(2*np.pi/7):
        a = angle+spin
        c,s = np.cos(a)*radius,np.sin(a)*radius
        verts = np.stack([np.column_stack((x,y,z)),np.column_stack((x+c-.28*s,y+.14*radius,z+s+.28*c)),
                          np.column_stack((x+c+.28*s,y+.19*radius,z+s-.28*c))],axis=1)
        tone = line(paint)
        tone[:,0] *= [.79,.62,.42]
        triangles(verts,tone)
    pos = np.concatenate(paths).astype('<f4')
    col = np.concatenate(colors).clip(0,255)/255
    # Vertex colors are linear glTF values; the source paint is sRGB.
    rgb = np.where(col<=.04045,col/12.92,((col+.055)/1.055)**2.4).astype('<f4')
    size = pos.nbytes
    d = dict(asset=dict(version='2.0'),scene=0,scenes=[dict(nodes=[0])],nodes=[dict(mesh=0)],
             meshes=[dict(primitives=[dict(attributes=dict(POSITION=0,COLOR_0=1),material=0)])],
             materials=[dict(doubleSided=True,extensions={'KHR_materials_unlit':{}})],extensionsUsed=['KHR_materials_unlit'],
             bufferViews=[dict(buffer=0,byteOffset=0,byteLength=size),dict(buffer=0,byteOffset=size,byteLength=rgb.nbytes)],
             accessors=[dict(bufferView=0,count=len(pos),componentType=5126,type='VEC3',min=pos.min(0).tolist(),max=pos.max(0).tolist()),
                        dict(bufferView=1,count=len(rgb),componentType=5126,type='VEC3')])
    write_glb(folder/'ground-cover.glb',d,bytearray(pos.tobytes()+rgb.tobytes()))
