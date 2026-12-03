"""Fill sparse dry sand beyond Bananito's original, scanned bar area."""
import gzip
import io
import struct

import numpy as np
from PIL import Image


def sample_sand(scan):
    # Sample actual sand at the bar end of the capture, where it is densest.
    raw = gzip.decompress(scan.read_bytes())
    count = struct.unpack_from('<I', raw, 8)[0]
    coords = np.frombuffer(raw, np.uint8, count*9, 16).reshape(count, 3, 3)
    rgb = np.frombuffer(raw, np.uint8, count*3, 16+count*10).reshape(count, 3)
    size = 768
    mass = np.zeros(size*size)
    sums = np.zeros((3, size*size))
    for start in range(0, count, 200000):
        batch = slice(start, start+200000)
        a = coords[batch].astype(np.int32)
        packed = a[:,:,0] | a[:,:,1] << 8 | a[:,:,2] << 16
        x,y,z = (((packed ^ 0x800000)-0x800000) / (1 << raw[13])).T
        colors = np.clip((rgb[batch].astype(np.float32)-127.5)*(.28209479/.15)+127.5,0,255)
        r,g,b = colors.T
        sand = ((x > -3) & (x < 3) & (z > -.9) & (z < 2.4) & (abs(y-.78) < .12)
                & (r > 164) & (g > 138) & (r > g) & (g >= b-2) & (r-b < 76))
        pixel = (np.floor(z[sand]*size).astype(int)%size)*size + np.floor(x[sand]*size).astype(int)%size
        mass += np.bincount(pixel,minlength=size*size)
        for channel in range(3):
            sums[channel] += np.bincount(pixel,colors[sand,channel],minlength=size*size)
    assert mass.sum() > 20000
    mean = sums.sum(axis=1)/mass.sum()
    # Periodic smoothing fills empty texels without leaving a seam at tile edges.
    tile = (sums.reshape(3,size,size) + mean[:,None,None]) / (mass.reshape(size,size)+1)
    grain = np.random.default_rng(71).normal(0, 2.2, (size,size))
    photo = io.BytesIO()
    Image.fromarray(np.uint8(np.clip(tile.transpose(1,2,0)+grain[:,:,None],0,255))).save(photo,'JPEG',quality=93)
    return photo.getvalue()


def export_beach(nav, original_nav, scan, destination, write_glb):
    cell = nav['cell']
    assert cell == original_nav['cell']
    def grid(key):
        return tuple(map(int,key.split(',')))
    ground = {grid(k): h for k,h in nav['ground'].items()}
    water = {grid(k) for k in nav['waterCells']}
    photo = sample_sand(scan)
    # Back the entire dry extension with one continuous surface below the
    # walking height. Individual scan hits must not punch holes in this mesh.
    bar_limit = min(grid(k)[1] for k in original_nav['ground']) - int(np.ceil(1/cell))
    wanted = {p for p in ground.keys() - water if p[1] < bar_limit}
    assert wanted
    interior = wanted
    weights = {p: 0. for p in wanted}
    for depth in range(1, 6):
        interior = {p for p in interior if all((p[0]+dx,p[1]+dz) in interior
                    for dx,dz in [(0,1),(0,-1),(1,0),(-1,0)])}
        weights.update(dict.fromkeys(interior, depth / 5))
    vertices = {}
    positions, opacity = [], []
    solid, fringe = [], []
    def vertex(x,z):
        if (x,z) not in vertices:
            neighbors = [(x-1,z-1),(x-1,z),(x,z-1),(x,z)]
            h = min(ground[p] for p in neighbors if p in ground)
            a = min(weights.get(p,0) for p in neighbors)
            vertices[x,z] = len(positions)
            positions.append((x*cell,h-.025-(1-a)*.12,z*cell))
            opacity.append((255,255,255,round(255*a)))
        return vertices[x,z]
    for x,z in sorted(wanted):
        a,b,c,d = [vertex(xx,zz) for xx,zz in ((x,z),(x,z+1),(x+1,z),(x+1,z+1))]
        target = solid if all(opacity[i][3] == 255 for i in (a,b,c,d)) else fringe
        target.extend((a,b,c,c,b,d))
    xyz = np.array(positions,dtype='<f4')
    uv = xyz[:,[0,2]].copy()
    colors = np.array(opacity,dtype=np.uint8)
    assert len(xyz) < 65536
    solids = np.array(solid,dtype='<u2')
    edges = np.array(fringe,dtype='<u2')
    assert len(solids) and len(edges)
    data = bytearray()
    views = []
    for payload in (xyz.tobytes(),uv.tobytes(),solids.tobytes(),colors.tobytes(),photo,edges.tobytes()):
        data.extend(bytes(-len(data)%4))
        views.append(dict(buffer=0,byteOffset=len(data),byteLength=len(payload)))
        data.extend(payload)
    surface = {'extensions':{'KHR_materials_unlit':{}},
               'pbrMetallicRoughness':{'baseColorTexture':{'index':0},'metallicFactor':0}}
    doc = dict(asset={'version':'2.0'},scene=0,scenes=[{'nodes':[0]}],nodes=[{'mesh':0}],
        meshes=[{'primitives':[
            {'attributes':{'POSITION':0,'TEXCOORD_0':1},'indices':2,'material':0},
            {'attributes':{'POSITION':0,'TEXCOORD_0':1,'COLOR_0':3},'indices':4,'material':1}]}],
        materials=[{'name':'Beach sand',**surface},{'name':'Sand transition','alphaMode':'BLEND',**surface}],
        extensionsUsed=['KHR_materials_unlit'],textures=[{'source':0}],images=[{'bufferView':4,'mimeType':'image/jpeg'}],
        bufferViews=views,accessors=[dict(bufferView=0,componentType=5126,type='VEC3',count=len(xyz),
        min=xyz.min(axis=0).tolist(),max=xyz.max(axis=0).tolist()),
        dict(bufferView=1,componentType=5126,type='VEC2',count=len(uv)),
        dict(bufferView=2,componentType=5123,type='SCALAR',count=len(solids)),
        dict(bufferView=3,componentType=5121,normalized=True,type='VEC4',count=len(colors)),
        dict(bufferView=5,componentType=5123,type='SCALAR',count=len(edges))])
    write_glb(destination,doc,data)


def beach_backdrop_floor(original, xyz, colors, alpha, origin):
    """Reproject photographed sand/deck into undersampled downward background rays."""
    # xyz is in metres relative to the same eye that baked the original horizon.
    x, y, z = xyz.T
    height = y + origin[1]
    near_floor = (height > -.93) & (height < -.58) & (y < 0)
    # Photograph one contiguous 1.5 m square of unobstructed sand alongside the deck.
    # Keep its variation in place instead of averaging all samples to one fill colour.
    span = 1.5
    tx = (x + origin[0] + 3.1) / span
    tz = (z + origin[2] + 1.8) / span
    patch = near_floor & (tx >= 0) & (tx < 1) & (tz >= 0) & (tz < 1)
    tile_size = 192
    tile_ids = (tz[patch] * tile_size).astype(int)*tile_size + (tx[patch]*tile_size).astype(int)
    sample_weight = (alpha[patch].astype(float)/255)**2
    assert len(tile_ids) > 5000
    tile_mean = np.average(colors[patch], axis=0, weights=sample_weight)
    tile = normalized_photo(tile_ids, sample_weight, colors[patch], (tile_size,tile_size),
                            tile_mean, (16,32,64,128,tile_size))

    w,h = original.width*2, original.height*2
    lon = ((np.arange(w)+.5)/w-.5)*2*np.pi
    lat = (.5-(np.arange(h//2,h)+.5)/h)*np.pi
    # Project in ground space to keep a natural perspective, including at the nadir.
    distance = (origin[1]+.80) / np.maximum(.01, -np.tan(lat))
    def mirrored_texel(coord):
        phase = (coord/span) % 2
        return np.minimum((np.minimum(phase,2-phase)*tile_size).astype(int),tile_size-1)
    u = mirrored_texel(origin[0]+distance[:,None]*np.sin(lon))
    v = mirrored_texel(origin[2]-distance[:,None]*np.cos(lon))
    underlay = Image.fromarray(np.asarray(tile)[v,u])
    radius = np.linalg.norm(xyz,axis=1)
    keep = near_floor & (radius < 9) & (radius > .12)
    floor_lat = np.arcsin((y[keep]/radius[keep]).clip(-1,0))
    row = np.floor(-floor_lat*h/np.pi).astype(int).clip(0,h//2-1)
    col = np.floor((np.arctan2(x[keep],-z[keep])/(2*np.pi)+.5)*w).astype(int) % w
    weight = (alpha[keep].astype(float)/255)**2
    measured = normalized_photo(row*w+col,weight,colors[keep],(w,h//2),underlay,
                                (w//16,w//8,w//4,w//2,w))

    result = original.resize((w,h),Image.Resampling.BICUBIC)
    # Leave the ocean/sky and the horizon at the original stand viewpoint. Make
    # a gradual transition below the shoreline, before the old grey band begins.
    blend = np.clip((-lat - np.radians(4))/np.radians(13),0,1)
    blend = blend*blend*(3-2*blend)
    mask = Image.fromarray(np.uint8(255*blend)[:,None]).resize(measured.size)
    result.paste(measured,(0,h//2),mask)
    return result


def normalized_photo(pixel, weights, colors, size, fallback, widths):
    """Pool radiance and coverage together so empty texels inherit nearby evidence."""
    w,h = size
    mass = np.bincount(pixel,weights,minlength=w*h).reshape(h,w).astype('float32')
    sums = [Image.fromarray(np.bincount(pixel,weights*ch,minlength=w*h).reshape(h,w).astype('float32'))
            for ch in colors.T]
    coverage = Image.fromarray(mass)
    result = fallback if isinstance(fallback,Image.Image) else Image.new('RGB',size,tuple(np.uint8(fallback)))
    # Keep the full-resolution sand underlay even in areas with no measured rays.
    for width in widths:
        level = (width, round(h*width/w))
        density = np.asarray(coverage.resize(level,Image.Resampling.BOX))
        rgb = np.stack([np.asarray(s.resize(level,Image.Resampling.BOX))/np.maximum(1e-8,density)
                        for s in sums],axis=2)
        photo = Image.fromarray(np.uint8(rgb.clip(0,255))).resize(size,Image.Resampling.BILINEAR)
        mask = Image.fromarray(np.uint8(255*(1-np.exp(-density*(w/width))))).resize(size,Image.Resampling.BILINEAR)
        result = Image.composite(photo,result,mask)
    return result
