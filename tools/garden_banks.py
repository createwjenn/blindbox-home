"""Build the banks and trees from the garden scan, retaining the cleaned GLB pond bed."""
import gzip
import struct
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw
from scipy.ndimage import distance_transform_edt, map_coordinates

from build_headset_worlds import WIDTHS, read_spz
from clean_beach_splats import merge_surface_splats
from mesh_course_surface import REGISTRATION
from refine_dream_house import spherical_uv


def water_outline():
    # Registered panorama coordinates (1024 x 512). Follow the bottom of the
    # border stones rather than the overhanging grass, including the near seam.
    edge = [(0,450),(11,429),(24,387),(36,360),(38,328),(34,308),(22,288),
            (23,282),(51,278),(103,279),(145,276),(201,276),(241,274),(272,274),
            (321,265),(405,263),(461,261),(509,262),(529,267),(544,269),
            (559,279),(560,292),(568,304),(578,309),(567,322),(565,339),
            (572,353),(579,366),(595,371),(598,389),(610,400),(622,401),
            (637,423),(664,436),(684,441),(696,456),(733,464),(783,462),
            (802,456),(825,462),(848,455),(863,464),(898,466),(936,456),
            (960,441),(982,442),(1006,432),(1024,450)]
    island = [(270,257),(447,253),(455,276),(452,296),(431,297),(421,310),
              (398,314),(386,320),(343,320),(315,312),(295,312),(279,301),(271,292)]
    mask = Image.new('L',(1024,512))
    draw = ImageDraw.Draw(mask)
    draw.polygon(edge+[(1024,512),(0,512)],fill=1)
    draw.polygon(island,fill=0)
    mask = np.asarray(mask, dtype=bool)
    tiled = np.tile(mask, (1,3))
    return (distance_transform_edt(tiled)-distance_transform_edt(~tiled))[:,1024:2048]


def pond_distance(points, outline):
    _, *offset = REGISTRATION['secret-capybara-toilet']
    uv = spherical_uv(points - offset)
    return map_coordinates(outline, [uv[:,1]*512, (uv[:,0]*1024)%1024],
                           order=1, mode='nearest')


def build_banks(folder, level, outline, panorama, ground):
    slug = folder.parent.name
    project = Path(__file__).resolve().parents[1]
    sources = (folder.parent, project/'world-sources'/slug,
               project.parent/'blindbox-home/app/src/main/assets/worlds'/slug)
    source = next((p for p in sources if len(list(p.glob('section-*.spz'))) == 5), None)
    if source is None:
        raise FileNotFoundError(f'Place five original scan sections in world-sources/{slug}')
    fields = [[] for _ in WIDTHS]
    centers = []
    for path in sorted(source.glob('section-*.spz')):
        raw, header = read_spz(path)
        count = header[2]
        a = np.frombuffer(raw,'u1',count*9,16).reshape(-1,3,3).astype('i4')
        bits = a[:,:,0] | a[:,:,1]<<8 | a[:,:,2]<<16
        points = (((bits ^ 0x800000)-0x800000) / (1<<header[4])).astype('f4')
        world = points * [1,-1,-1]
        shore = pond_distance(world, outline)
        keep = (world[:,1] > level+.27) | ((shore < -2) & (world[:,1] > level-.19))
        # Beyond the garden the original full-resolution panorama supplies the horizon.
        keep &= (np.linalg.norm(points,axis=1) < 16)
        centers.append(points[keep])
        offset = 16
        for field,width in zip(fields,WIDTHS):
            field.append(np.frombuffer(raw,'u1',count*width,offset).reshape(-1,width)[keep])
            offset += count*width
    points = np.concatenate(centers)
    columns = [np.concatenate(parts) for parts in fields]
    # Keep the low bank in full relief. Let the photographed background take
    # over behind the near canopy, where coarse splats obscure individual leaves.
    eye = np.array(REGISTRATION[slug][1:])
    relative = points * [1,-1,-1] - eye
    distance = np.linalg.norm(relative,axis=1)
    low_bank = np.clip((.9 + points[:,1])/.7, 0,1)
    end = 6.5 + 5*low_bank
    opacity = np.clip((end-distance)/1.5,0,1)
    dry = np.clip((-pond_distance(points*[1,-1,-1], outline)-6)/8,0,1)
    on_path = np.clip((level+.20+points[:,1])/.12,0,1)
    opacity *= (1 - .85*dry*on_path) * ground.bank_opacity(points*[1,-1,-1])
    columns[1][:,0] = np.rint(columns[1][:,0] * opacity*opacity*(3-2*opacity)).astype('u1')
    # Transfer the supplied panorama's paint only to the first visible layer
    # along a capture ray. Hidden sides keep their own multiview scan colour.
    with Image.open(panorama) as photo:
        rgb = np.asarray(photo.convert('RGB'))
    uv = spherical_uv(relative)
    px,py = (uv*rgb.shape[1::-1]).astype('i4').T
    px %= rgb.shape[1]
    py = py.clip(0,rgb.shape[0]-1)
    w = (rgb.shape[1]+3)//4
    ray = (py//4)*w + px//4
    nearest = np.full(w*((rgb.shape[0]+3)//4), np.inf, dtype='f4')
    np.minimum.at(nearest,ray,distance)
    visible = np.clip(1-(distance-nearest[ray])/.24,0,1)
    paint = 127.5+(rgb[py,px].astype('f4')-127.5)*(.15/.28209479)
    columns[2] = np.rint(columns[2] + .80*visible[:,None]*(paint-columns[2])).clip(0,255).astype('u1')
    used = columns[1][:,0] > 1
    points = points[used]
    columns = [col[used] for col in columns]
    # Reserve most of the sample budget for stones, roots, grasses and low branches.
    low = (-points[:,1] < .8) & (np.linalg.norm(points[:,[0,2]],axis=1) < 5.7)
    merged = []
    for selection, budget, pitch in ((low,590000,.012),(~low,390000,.024)):
        part,_ = merge_surface_splats([col[selection] for col in columns], points[selection],
                                      header[4],budget,pitch=pitch)
        merged.append(part)
    out = [np.concatenate(parts) for parts in zip(*merged)]
    payload = struct.pack('<IIIBBBB',*header[:2],len(out[0]),*header[3:])
    (folder/'banks.spz').write_bytes(gzip.compress(payload+b''.join(a.tobytes() for a in out),
                                                   compresslevel=4,mtime=0))
    print(f'Garden: {len(points):,} source samples on land, packed into {len(out[0]):,}.')


def write_shore_stones(folder, ground, panorama, doc, primitive):
    """Rebuild the photographed stone edging on the non-walkable outer bank."""
    import io
    from import_world_mesh import write_textured_mesh
    rng = np.random.default_rng(730)
    j,i = np.where((abs(ground.shore+.035)<.11) & (ground.extent>.42))
    centers = []
    for k in rng.permutation(len(i)):
        x,z = ground.x[i[k]],ground.z[j[k]]
        if np.hypot(x,z)>10 or np.hypot(x,z)<1.8:
            continue
        radius = rng.uniform(.085,.22)
        if any(np.hypot(x-cx,z-cz)<(radius+r)*1.24 for cx,cz,r in centers):
            continue
        centers.append((x,z,radius))
    # Each rounded stone has a distinct silhouette, a buried base and a small
    # chart sampled from mineral surfaces in the near bank of the source image.
    photo = np.asarray(Image.open(panorama).convert('RGB'))
    swatches = [(753,465),(790,484),(1008,488),(1063,469)]
    tile = 64
    columns = int(np.ceil(np.sqrt(len(centers))))
    atlas = np.empty((columns*tile,columns*tile,3),'u1')
    atlas.fill(100)
    def surface(u,v):
        return np.stack((np.sin(v)*np.cos(u),np.cos(v),np.sin(v)*np.sin(u)),axis=-1)
    tv,tu = np.mgrid[:tile,:tile]
    tex_n = surface((tu-2)/(tile-5)*2*np.pi,(tv-2)/(tile-5)*np.pi)
    v,u = np.mgrid[0:np.pi:13j,0:2*np.pi:25j]
    unit = surface(u,v)
    base = np.arange(unit.shape[0]*unit.shape[1]).reshape(u.shape)
    faces = np.stack((base[:-1,:-1],base[1:,:-1],base[:-1,1:],
                      base[:-1,1:],base[1:,:-1],base[1:,1:]),-1).ravel()
    positions, normals, uvs, indices = [],[],[],[]
    for index,(x,z,radius) in enumerate(centers):
        phase, yaw = rng.uniform(0,2*np.pi,2)
        cy,sy = np.cos(yaw),np.sin(yaw)
        size = radius*np.array([rng.uniform(1.,1.35),rng.uniform(.39,.74),rng.uniform(.70,1.)])
        bump = 1+.055*np.sin(3*unit[:,:,0]+phase)*np.cos(4*unit[:,:,2]-phase)
        shape = unit*bump[:,:,None]*size
        height = ground.sample(ground.bed,[x],[z],ground.level)[0]
        # Keep the base in the bed even at the wet side of a bank.
        positions.append(np.stack((x+cy*shape[:,:,0]-sy*shape[:,:,2],height+shape[:,:,1],
                                   z+sy*shape[:,:,0]+cy*shape[:,:,2]),axis=-1).reshape(-1,3))
        normal = unit/size
        normal /= np.linalg.norm(normal,axis=2,keepdims=True)
        normals.append(np.stack((cy*normal[:,:,0]-sy*normal[:,:,2],normal[:,:,1],
                                 sy*normal[:,:,0]+cy*normal[:,:,2]),axis=-1).reshape(-1,3))
        tx,ty = index%columns,index//columns
        coords = np.stack((tx*tile+2.5+u/(2*np.pi)*(tile-5),
                           ty*tile+2.5+v/np.pi*(tile-5)),axis=-1)
        uvs.append(coords.reshape(-1,2)/(columns*tile))
        indices.append(faces+index*unit.shape[0]*unit.shape[1])
        px,py = swatches[rng.integers(len(swatches))]
        coords = [4*py+18*tex_n[:,:,1]+5*tex_n[:,:,2],4*px+26*tex_n[:,:,0]]
        mineral = np.stack([map_coordinates(photo[:,:,c],coords,order=1) for c in range(3)],axis=-1)
        colour = mineral*.44 + np.array([121,119,107])*.56
        light = .71+.20*tex_n[:,:,1]+.10*(cy*tex_n[:,:,0]-sy*tex_n[:,:,2])
        atlas[ty*tile:(ty+1)*tile,tx*tile:(tx+1)*tile] = np.clip(colour*light[:,:,None],0,255)
    buf=io.BytesIO()
    Image.fromarray(atlas).save(buf,'PNG')
    write_textured_mesh(folder/'shore-stones.glb',doc,primitive,np.concatenate(positions).astype('<f4'),
                        np.concatenate(normals).astype('<f4'),np.concatenate(uvs).astype('<f4'),
                        np.concatenate(indices),buf.getvalue())
