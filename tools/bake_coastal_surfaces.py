"""Bake water coverage and cosmetic ground heights from the two shipped captures."""
import gzip
import io
import json
import struct
from pathlib import Path

import numpy as np
from PIL import Image

WORLDS = Path(__file__).resolve().parents[1] / 'app/src/main/assets/worlds'


def samples(folder):
    if folder.name == 'bananito':
        raw = gzip.decompress((folder / 'sand-clean.spz').read_bytes())
        count = struct.unpack_from('<I', raw, 8)[0]
        xyz = np.frombuffer(raw, 'u1', count*9, 16).reshape(count, 3, 3).astype('i4')
        bits = xyz[:,:,0] | xyz[:,:,1] << 8 | xyz[:,:,2] << 16
        p = ((bits ^ 0x800000) - 0x800000).astype('f') / (1 << raw[13])
        p[:,1:] *= -1
        rgb = np.frombuffer(raw, 'u1', count*3, 16+count*10).reshape(-1,3)
        return p, np.clip((rgb.astype('f')-127.5)*(.28209479/.15)+127.5,0,255)
    positions, colors = [], []
    for path in sorted((folder / 'dream-house').glob('*.glb')):
        raw = path.read_bytes()
        size = struct.unpack_from('<I',raw,12)[0]
        doc = json.loads(raw[20:20+size])
        def view(index):
            v = doc['bufferViews'][index]
            a = 28 + size + v.get('byteOffset',0)
            return memoryview(raw)[a:a+v['byteLength']]
        faces = np.frombuffer(view(3),'<u4').reshape(-1,3)
        xyz = np.frombuffer(view(0),'<f4').reshape(-1,3)[faces]
        uv = np.frombuffer(view(2),'<f4').reshape(-1,2)[faces]
        tex = np.asarray(Image.open(io.BytesIO(view(4))).convert('RGB'))
        h,w = tex.shape[:2]
        for weights in ([1/3]*3,[.7,.15,.15],[.15,.7,.15],[.15,.15,.7]):
            pos = xyz.transpose(0,2,1) @ weights
            st = uv.transpose(0,2,1) @ weights
            positions.append(pos)
            colors.append(tex[(st[:,1]*h).astype(int).clip(0,h-1),(st[:,0]*w).astype(int)%w])
    return np.vstack(positions), np.vstack(colors)


def blur(a, passes):
    for _ in range(passes):
        for axis in (0,1):
            # All useful samples are inside a zero-padded perimeter.
            a = (np.roll(a,1,axis) + 2*a + np.roll(a,-1,axis)) * .25
    return a


def ground(folder, p):
    nav = json.loads((folder/'navigation.json').read_text())
    nodes, cell = np.array([row[:3] for row in nav['nodes']]), nav['cell']
    # These two captures have one navigable deck per horizontal cell.
    assert len(set(map(tuple,nodes[:,:2]))) == len(nodes)
    base = nodes[:,:2].min(0).astype(int)-2
    dim = nodes[:,:2].max(0).astype(int)-base+3
    step = cell/8
    coarse = np.full(dim[::-1],np.nan)
    ix,iz = (nodes[:,:2].astype(int)-base).T
    coarse[iz,ix] = nodes[:,2]
    for _ in range(2):
        neighbors = [np.roll(coarse,k,a) for a in (0,1) for k in (-1,1)]
        cnt = np.isfinite(neighbors).sum(0)
        coarse = np.where(np.isfinite(coarse),coarse,np.where(cnt>0,np.nansum(neighbors,axis=0)/cnt.clip(1),np.nan))
    origin = base*cell
    grid = np.repeat(np.repeat(coarse,8,axis=0),8,axis=1)
    h,w = grid.shape
    gx,gz = np.rint((p[:,[0,2]]-origin)/step).astype(int).T
    keep = (gx>=0)&(gx<w)&(gz>=0)&(gz<h)
    gx,gz,y = gx[keep],gz[keep],p[keep,1]
    keep = np.abs(y-grid[gz,gx]) < (.12 if folder.name=='strawberlina' else .09)
    measured = np.full((h,w),-np.inf)
    np.maximum.at(measured,(gz[keep],gx[keep]),y[keep])
    # Fill small gaps between triangle samples/splats, staying on the local deck.
    for _ in range(5):
        valid = np.isfinite(measured)
        weights = blur(valid.astype(float),1)
        mean = blur(np.where(valid,measured,0),1)/weights.clip(.0001)
        measured = np.where(valid,measured,np.where(weights>.01,mean,-np.inf))
    mm = np.rint(np.where(np.isfinite(measured), measured*1000, -32768)).astype('>i2')
    (folder/'decal-ground.bin').write_bytes(struct.pack('>iifff',w,h,*origin,step)+mm.tobytes())


def ocean(folder, p, color):
    beach = folder.name == 'bananito'
    # The blue-painted cocktail stands lie inland. Only sample the seaward band.
    x0,z0,x1,z1,spacing = (-30,-35,30,-5,.20) if beach else (-11,-1.5,6,10,.084)
    w,h = int((x1-x0)/spacing)+1,int((z1-z0)/spacing)+1
    x,y,z = p.T
    ix,iz = np.rint((x-x0)/spacing).astype(int),np.rint((z-z0)/spacing).astype(int)
    keep = (ix>=0)&(iz>=0)&(ix<w)&(iz<h)&(y<(-.48 if beach else -1.38))&(y>(-2.7 if beach else -3.5))
    ix,iz,y = ix[keep],iz[keep],y[keep]
    r,g,b = color[keep].astype(float).T
    blue = (g>r+16)&(b>r+18)&(g>b-38)
    def scatter(vals, use):
        a=np.zeros((h,w))
        np.add.at(a,(iz[use],ix[use]),vals)
        return a
    passes = 7 if beach else 2
    votes = blur(scatter(1,blue),passes)
    all_votes = blur(scatter(1,np.ones(len(ix),bool)),passes)
    ratio = votes/all_votes.clip(.001)
    coverage = ((ratio-.30)/.40).clip(0,1) * (votes/(.09 if beach else .7)).clip(0,1)
    # The depth of the captured ocean varies with distance from the original
    # eye. Fit its local surface so the waves stay visible against the scan.
    level = blur(scatter(y[blue],blue),passes)/votes.clip(.00001)
    land = (coverage < .15)
    dist = np.where(land,0.,64.)
    for _ in range(48):
        dist = np.minimum.reduce([dist,np.roll(dist,1,0)+1,np.roll(dist,-1,0)+1,
                                  np.roll(dist,1,1)+1,np.roll(dist,-1,1)+1,
                                  np.roll(np.roll(dist,1,0),1,1)+1.414,
                                  np.roll(np.roll(dist,-1,0),-1,1)+1.414,
                                  np.roll(np.roll(dist,1,0),-1,1)+1.414,
                                  np.roll(np.roll(dist,-1,0),1,1)+1.414])
    dist = blur(dist,3)*spacing
    zz,xx=np.indices((h,w))
    border=np.minimum.reduce([xx,w-1-xx,zz,h-1-zz])
    coverage *= (border/7).clip(0,1)
    use=coverage>.018
    # Store compact vertices plus a grid index for constructing connected quads.
    rows=np.column_stack([level[use],coverage[use],dist[use]]).astype('>f4')
    with (folder/'coast.bin').open('wb') as f:
        f.write(struct.pack('>iifff',w,h,x0,z0,spacing))
        f.write(use.astype('u1').tobytes()); f.write(rows.tobytes())
    print(folder.name, int(use.sum()), 'coastal samples')


def wind_texture(path):
    """Periodic capillary-wave slopes under a broad sky and a narrow sun reflection."""
    rng = np.random.default_rng(813)
    v,u = np.indices((512,512)) * (2*np.pi/512)
    bend = .08*np.sin(u+v) + .045*np.cos(2*u-v)
    slope_x = np.zeros_like(u)
    slope_z = np.zeros_like(u)
    for k in range(48):
        frequency = rng.uniform(3,46)
        heading = rng.normal(1.15,.35)
        x = round(frequency*np.cos(heading))
        z = round(frequency*np.sin(heading))
        phase = np.cos(x*u+z*(v+bend)+rng.uniform(0,2*np.pi))
        slope_x += x*phase / frequency**1.32
        slope_z += z*phase / frequency**1.32
    slope_x /= slope_x.std()
    slope_z /= slope_z.std()
    sky = np.tanh(.48*slope_z+.15*slope_x)
    sun = np.exp(-2.8*(slope_z-.65)**2-1.15*(slope_x+.35)**2)
    value = (188+30*sky+58*sun).clip(0,255).astype('u1')
    path.parent.mkdir(parents=True, exist_ok=True)
    Image.fromarray(value).convert('RGBA').save(path)


if __name__ == '__main__':
    wind_texture(WORLDS / 'coastal-ripples.png')
    from dream_landscape import write_course
    write_course(WORLDS / 'strawberlina')
    folder = WORLDS / 'bananito'
    xyz,rgb=samples(folder)
    ground(folder,xyz)
    ocean(folder,xyz,rgb)
