"""Bake the scanned walking surfaces where the detailed exports have missing floor paint."""
import gzip
import io
import struct

import numpy as np
from PIL import Image, ImageFilter
from scipy.ndimage import distance_transform_edt, gaussian_filter, map_coordinates


# Uniform alignment in the navigation coordinate frame, measured against walkable surfaces.
REGISTRATION = {
    "ballerina-capuccina": (.677, .018, -.069, -.009),
    "tung-tung-tung": (1., 0., 0., 0.),
    "niu-lai": (.45, -.627, .106, .831),
    "chill-guy": (1.10, -.258, -.082, 0.),
    "secret-capybara-toilet": (1.007, .190, .117, .007),
}


def pad_unpainted(atlas):
    # Fill empty texels before GPU filtering. Use a coarse-to-fine color pyramid
    # so wide UV gutters cannot become black outlines at distant mip levels.
    source = np.asarray(atlas)
    valid = source.max(2) > 7
    if valid.all():
        return atlas
    weight = Image.fromarray(valid.astype('float32'))
    bands = [Image.fromarray((source[:, :, i] * valid).astype('float32')) for i in range(3)]
    field = Image.new('RGB', (1, 1))
    scales = [2 ** i for i in range(1, 15) if 2 ** i < max(atlas.size)] + [max(atlas.size)]
    for size in scales:
        dims = tuple(max(1, round(n * size / max(atlas.size))) for n in atlas.size)
        density = np.asarray(weight.resize(dims, Image.Resampling.BOX))
        color = np.stack([np.asarray(b.resize(dims, Image.Resampling.BOX)) /
                          np.maximum(density, 1e-8) for b in bands], axis=2)
        field = Image.composite(Image.fromarray(np.uint8(color.clip(0, 255))),
            field.resize(dims, Image.Resampling.BILINEAR), Image.fromarray(np.uint8((density > .001) * 255)))
    return field


def bake_course(folder, world, pos, indices, doc, primitive):
    import json
    from import_world_mesh import write_textured_mesh
    nav = json.loads((folder.parent / 'navigation.json').read_text())
    cell = nav['cell']
    nodes = nav['nodes']
    ix, iz = np.array([row[:2] for row in nodes]).T
    # These two outdoor courses have one navigable surface per horizontal tile.
    assert len(set(zip(ix, iz))) == len(nodes)
    levels = np.array([row[2] if row[3] is None else max(row[2],row[3]) for row in nodes])
    xmin, zmin = ix.min()-3, iz.min()-3
    x, z = ix-xmin, iz-zmin
    size = (int(z.max()+4), int(x.max()+4))
    occupied = np.zeros(size, bool)
    heights = np.zeros(size, 'f')
    occupied[z,x] = True
    heights[z,x] = levels
    dist, nearest = distance_transform_edt(~occupied, return_indices=True)
    heights = heights[tuple(nearest)]
    # Keep high-frequency color from the original, local full-detail scan.
    # A surface-height filter keeps tree crowns and roofs out of the ground texture.
    ppm = min(220, 3600 / (max(size)*cell))
    w, h = int(np.ceil(size[1]*cell*ppm)), int(np.ceil(size[0]*cell*ppm))
    sums = np.zeros((4,h*w),'f')
    for path in sorted(folder.parent.glob('section-*.spz')):
        raw = gzip.decompress(path.read_bytes())
        count = struct.unpack_from('<I',raw,8)[0]
        p = np.frombuffer(raw,'u1',count*9,16).reshape(-1,3,3).astype('i4')
        bits = p[:,:,0] | p[:,:,1]<<8 | p[:,:,2]<<16
        xyz = (((bits^0x800000)-0x800000)/(1<<raw[13])).astype('f')
        px, py, pz = xyz.T
        py, pz = -py, -pz
        cx = px/cell - xmin
        cz = pz/cell - zmin
        on = (cx>=0)&(cz>=0)&(cx<size[1])&(cz<size[0])
        at = np.flatnonzero(on)
        ground = heights[cz[at].astype(int),cx[at].astype(int)]
        delta = py[at] - ground
        weight = np.exp(-.5*(delta/.115)**2)
        alpha = np.frombuffer(raw,'u1',count,16+9*count)[at]/255.
        weight *= alpha**2
        ids = (cz[at]/size[0]*h).astype(int).clip(0,h-1)*w + (cx[at]/size[1]*w).astype(int).clip(0,w-1)
        col = np.frombuffer(raw,'u1',3*count,16+10*count).reshape(-1,3)[at]
        col = ((col.astype('f')-127.5)*(.28209479/.15)+127.5).clip(0,255)
        sums[0] += np.bincount(ids,weight,minlength=h*w).astype('f')
        for j in range(3):
            sums[j+1] += np.bincount(ids,weight*col[:,j],minlength=h*w).astype('f')
    sums = sums.reshape(4,h,w)
    for band in sums:
        gaussian_filter(band,1.1,output=band)
    mass = sums[0]
    color = np.moveaxis(sums[1:] / np.maximum(mass,1e-8),0,-1)
    valid = mass > .0005
    if not valid.any():
        raise ValueError('No ground color found')
    rgb = np.uint8(color.clip(0,255))
    # Reconstruct sparse samples at progressively coarser scales. Nearest-point
    # filling draws hard polygon boundaries across expanses of lake and grass.
    rgb[~valid] = 0
    surface = pad_unpainted(Image.fromarray(rgb))
    if world == 'niu-lai':
        wet = np.zeros(size, dtype=np.uint8)
        wet[z,x] = [255 if row[3] is not None else 0 for row in nodes]
        shoreline = Image.fromarray(wet[tuple(nearest)]).resize((w,h), Image.Resampling.BILINEAR)
        lake = surface.filter(ImageFilter.GaussianBlur(max(2, ppm * .12)))
        surface = Image.composite(lake, surface, shoreline)
    out = io.BytesIO()
    surface.save(out, 'PNG', compress_level=3)
    # The perimeter tapers into the exported mesh across three cells. The
    # interior uses the same elevations as character movement and collectibles.
    zc,xc = np.indices(size)
    verts=np.stack([(xc+xmin+.5)*cell,heights-.008,(zc+zmin+.5)*cell],axis=2).astype('f')
    uv=np.stack([(xc+.5)/size[1],(zc+.5)/size[0]],axis=2).astype('f')
    alpha=np.clip(1-dist/3,0,1).astype('f')
    within=(dist<3)
    use=within[:-1,:-1]&within[1:,:-1]&within[:-1,1:]&within[1:,1:]
    base=np.flatnonzero(use.ravel())
    row,col=np.unravel_index(base,use.shape)
    a=row*size[1]+col
    faces=np.column_stack([a,a+size[1],a+1,a+1,a+size[1],a+size[1]+1]).ravel()
    normals=np.zeros_like(verts);normals[:,:,1]=1
    write_textured_mesh(folder/'course.glb',doc,primitive,verts.reshape(-1,3),
        normals.reshape(-1,3),uv.reshape(-1,2),faces,out.getvalue(),opacity=alpha.ravel())

    # Lower only the nearby exported ground in the playable corridor to avoid a
    # second coplanar surface. Leave walls, trees and the distant landscape intact.
    coords=np.vstack([pos[:,2]/cell-zmin-.5,pos[:,0]/cell-xmin-.5])
    floor=map_coordinates(heights,coords,order=1,mode='nearest')
    influence=map_coordinates(alpha,coords,order=1,mode='constant',cval=0.)
    above=pos[:,1]-floor
    limit=.80 if world=='niu-lai' else .42
    if world == "niu-lai":
        # The exported bank spans some playable lake cells above camera height.
        # Keep the camera corridor clear where navigation records open water.
        water_weight = map_coordinates(wet[tuple(nearest)].astype("f") / 255, coords,
                                       order=1, mode="constant", cval=0.)
        # Remove intersecting triangles as units. Pulling one corner down
        # stretches its UVs into long streaks along the shoreline.
        in_lake = (water_weight > .35) & (influence > .4)
        blocked = in_lake & (above > -.015) & (above < 2.35)
        indices = indices[~blocked[indices].any(axis=1)]
    amount=np.clip(1-np.maximum(0.,above-limit)/.3,0,1)*influence
    if world == "niu-lai":
        amount[in_lake] = 0
    pos[:,1]-=amount*np.maximum(0.,above+.04)
    return indices
