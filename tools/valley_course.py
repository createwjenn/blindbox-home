"""Fit Niu Lai's walking, swimming and water effects to the intact valley mesh."""
import json
from collections import deque

import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage
from scipy.spatial import cKDTree

from refine_dream_house import spherical_uv


LAKE_LEVEL = -2.26


def valley_floor_faces(capture, faces):
    # Faces uncovered as the player approaches the lake share the same photograph
    # as their neighbours. Mixing the two paints here exposes triangular seams.
    x, y, z = capture[faces].mean(axis=1).T
    return (z < 2) & (z > -38) & (x > -11) & (x < 13) & (abs(y-floor_grade(z)) < 2.)


def floor_grade(z):
    return np.interp(z, [-34,-22,-14,-8,-3,0,2], [-5.9,-5.1,-3.9,-2.8,-1.45,-.62,-.5])


def write_valley_course(folder, capture, faces, panorama):
    # Work in the same half-scale, quarter-turned frame as the runtime mesh.
    cell = .12
    ix, iz = np.meshgrid(np.arange(-140, 8), np.arange(-54, 36))
    x, z = -(iz + .5) * cell * 2, (ix + .5) * cell * 2
    samples = np.column_stack((x.ravel(), z.ravel()))
    # Survey boundary around the stone path, both banks, and the near lake.
    outline = [(-2,1), (-3,-5), (-5,-12), (-4,-18), (-7,-29), (-6,-33),
               (6,-33), (10,-25), (10,-19), (7,-14), (5,-10), (4,-4), (2,1)]
    mask = Image.new('1', (ix.shape[1], ix.shape[0]))
    ImageDraw.Draw(mask).polygon([(vz/(2*cell)-ix.min()-.5, -vx/(2*cell)-iz.min()-.5)
                                  for vx, vz in outline], fill=1)
    domain = np.asarray(mask).copy()

    a, b, c = capture[faces].transpose(1, 0, 2)
    e, f = b-a, c-a
    n = np.cross(e, f)
    centroids = (a+b+c)/3
    # The valley floor descends toward the photographed lake. Exclude canopy
    # and sky layers before choosing the supporting triangle in each column.
    keep = (abs(n[:,1]) > .40*np.linalg.norm(n, axis=1)) & (abs(centroids[:,1]-floor_grade(centroids[:,2])) < 2.)
    tree = cKDTree(centroids[keep][:,[0,2]])
    a, e, f, det = a[keep], e[keep], f[keep], -n[keep,1]
    heights = np.full(len(samples), np.nan)
    for batch in np.array_split(np.flatnonzero(domain.ravel()), 24):
        ids = tree.query(samples[batch], k=96)[1]
        dx = samples[batch,0,None]-a[ids,0]
        dz = samples[batch,1,None]-a[ids,2]
        u = (dx*f[ids,2]-dz*f[ids,0])/det[ids]
        v = (e[ids,0]*dz-e[ids,2]*dx)/det[ids]
        y = a[ids,1]+u*e[ids,1]+v*f[ids,1]
        error = abs(y-floor_grade(samples[batch,1,None]))
        error[(u<0)|(v<0)|(u+v>1)] = np.inf
        choice = error.argmin(1)
        valid = error.min(1) < 1.6
        heights[batch[valid]] = y[np.arange(len(batch)),choice][valid]
    heights = heights.reshape(x.shape)
    gap, nearest = ndimage.distance_transform_edt(~np.isfinite(heights), return_indices=True)
    domain &= gap <= 3
    heights = heights[tuple(nearest)]

    photo = np.asarray(Image.open(panorama).convert('RGB'))
    uv = spherical_uv(np.stack((x,heights,z),axis=-1).reshape(-1,3))
    col, row = (uv * [photo.shape[1], photo.shape[0]]).astype(int).T
    r,g,b = photo[row.clip(0, photo.shape[0]-1),col%photo.shape[1]].astype(float).T.reshape(3,*x.shape)
    blue = (b>r+15) & (b>g+5) & (z < -11)
    wet = ndimage.binary_fill_holes(ndimage.binary_closing(ndimage.median_filter(blue, size=3), iterations=2)) & domain
    water_depth = np.minimum(.40, ndimage.distance_transform_edt(wet)*cell*.7)
    surface = heights * .5
    shore_distance = ndimage.distance_transform_edt(~wet)*cell
    join = np.clip(shore_distance/1.9,0,1)
    surface = LAKE_LEVEL+(surface-LAKE_LEVEL)*join
    cells = list(zip(*np.where(domain)))
    ids = {coord:i for i,coord in enumerate(cells)}
    nodes = []
    for j,i in cells:
        links = []
        for dj,di in ((0,1),(0,-1),(1,0),(-1,0)):
            other = j+dj,i+di
            links.append(ids[other] if other in ids and abs(surface[other]-surface[j,i]) < .28 else -1)
        y = surface[j,i]
        nodes.append([int(ix[j,i]),int(iz[j,i]),round(y-water_depth[j,i],4),
                      round(y,4) if wet[j,i] else None,*links])

    # The chase camera starts near the panorama eye, facing down the stone path.
    spawn = min(range(len(cells)), key=lambda k: (x[cells[k]]+.23)**2+(z[cells[k]]+2.6)**2)
    queue = deque([spawn])
    reachable = {spawn}
    while queue:
        for k in nodes[queue.popleft()][4:]:
            if k >= 0 and k not in reachable:
                reachable.add(k)
                queue.append(k)
    keep = sorted(reachable)
    remap = {old:new for new,old in enumerate(keep)}
    nodes = [nodes[k][:4]+[remap.get(i,-1) for i in nodes[k][4:]] for k in keep]
    spawn = remap[spawn]
    # Spread the same 30 flower pickups over the connected route. Prefer
    # cells with open neighbours so each flower can be approached and tapped.
    coords = np.array([row[:2] for row in nodes])
    eligible = np.array([min(row[4:])>=0 for row in nodes])
    distances = ((coords-coords[spawn])**2).sum(1)
    picks = []
    for _ in range(30):
        k = int(np.argmax(np.where(eligible, distances, -1)))
        picks.append(k)
        distances = np.minimum(distances, ((coords-coords[k])**2).sum(1))
    graph = dict(cell=cell, runSpeed=4.2, label="pink flowers", nodes=nodes, pickups=picks, spawnIndex=spawn)
    (folder/'navigation.json').write_text(json.dumps(graph,separators=(',',':')))


def fit_rendered_ground(folder, triangles):
    """Survey the retained terrain after the lake and distant cliff are replaced."""
    import struct
    nav_path = folder/'navigation.json'
    graph = json.loads(nav_path.read_text())
    rows = graph['nodes']
    cell = graph['cell']
    # Four samples per navigation tile preserve the banks between tile centres.
    step = cell/4
    tiles = np.array([row[:2] for row in rows])
    origin = (tiles.min(0)-1)*cell
    width, height = (tiles.max(0)-tiles.min(0)+3)*4+1
    samples = np.full((height,width), -np.inf)
    a,b,c = triangles.transpose(1,0,2)
    normals = np.cross(b-a,c-a)
    centers = (a+b+c)/3
    # Restrict vertical rays to the valley-floor band, below tree canopies.
    usable = ((abs(normals[:,1]) > .35*np.linalg.norm(normals,axis=1)) &
              (abs(centers[:,1]-.5*floor_grade(centers[:,0]*2)) < 1.))
    tri = triangles[usable]
    grid = (tri[:,:,[0,2]]-origin)/step
    lo = np.maximum(np.ceil(grid.min(1)).astype(int),0)
    hi = np.minimum(np.floor(grid.max(1)).astype(int),[width-1,height-1])
    # Test every triangle covering a sample. Centroid proximity alone can skip
    # a large block below the feet or pick an overlapping, buried triangle.
    for i in np.flatnonzero((hi>=lo).all(1)):
        left,top=lo[i];right,bottom=hi[i]
        yy,xx=np.ogrid[top:bottom+1,left:right+1]
        g=grid[i];e,f=g[1]-g[0],g[2]-g[0]
        det=e[0]*f[1]-e[1]*f[0]
        u=((xx-g[0,0])*f[1]-(yy-g[0,1])*f[0])/det
        v=(e[0]*(yy-g[0,1])-e[1]*(xx-g[0,0]))/det
        y=tri[i,0,1]+u*(tri[i,1,1]-tri[i,0,1])+v*(tri[i,2,1]-tri[i,0,1])
        patch=samples[top:bottom+1,left:right+1]
        np.maximum(patch,y,out=patch,where=(u>=-1e-6)&(v>=-1e-6)&(u+v<=1+1e-6))
    # Support both hooves at narrow block edges and bridge sub-sample scan gaps.
    samples=ndimage.maximum_filter(samples, footprint=np.array([[0,1,0],[1,1,1],[0,1,0]],bool))
    lake=(folder/'lake.bin').read_bytes()
    columns, lines=struct.unpack_from('>ii',lake)
    mask=np.frombuffer(lake,'u1',columns*lines,8).reshape(lines,columns).astype(bool)
    water_pos=np.frombuffer(lake,'>f4',offset=8+mask.size).reshape(-1,5)
    # Only the opaque interior of the lake supports swimming. Its outer rim
    # feathers under the land; a bank protruding through the water stays dry.
    water_tree=cKDTree(water_pos[water_pos[:,3]>.5][:,[0,2]])
    coords=(tiles+.5)*cell
    on_lake=water_tree.query(coords)[0]<.105
    for k,(x,z) in enumerate(np.rint((coords-origin)/step).astype(int)):
        row=rows[k]
        ground=samples[z,x]
        if on_lake[k] and (not np.isfinite(ground) or ground<LAKE_LEVEL):
            row[2]=round(max(float(ground),LAKE_LEVEL-.40),4)
            row[3]=LAKE_LEVEL
        else:
            if np.isfinite(ground):
                row[2]=round(float(ground),4)
            row[3]=None
    # Unknown terrain (including open lake) uses the local navigation bed.
    mm=np.full(samples.shape,-32768,'>i2')
    valid=np.isfinite(samples)
    mm[valid]=np.rint(samples[valid]*1000).astype('>i2')
    (folder/'footing.bin').write_bytes(struct.pack('>iifff',width,height,*origin,step)+mm.tobytes())
    nav_path.write_text(json.dumps(graph,separators=(',',':')))


def extend_swim_corridor(folder):
    """Continue the far lake into the opaque, surveyed inlet, keeping the camera reserve."""
    import struct
    path = folder/'navigation.json'
    graph = json.loads(path.read_text())
    rows = graph['nodes']
    cell = graph['cell']
    if any(row[0] < -138 for row in rows):
        return
    water = (folder/'lake.bin').read_bytes()
    width, height = struct.unpack_from('>ii',water)
    surface = np.frombuffer(water,'>f4',offset=8+width*height).reshape(-1,5)
    tree = cKDTree(surface[surface[:,3]>.9][:,[0,2]])
    existing = {(r[0],r[1]):i for i,r in enumerate(rows)}
    # The original survey ends in a line across deep water. Continue from
    # that line towards the falls (negative X, positive Z), bending gently.
    frontier = [r for r in rows if r[0]==-137 and r[3] is not None]
    if len(frontier)<30:
        raise ValueError('Expected a continuous deep-water approach at the far bank')
    changed = set()
    for step in range(1,18):
        for row in frontier:
            x,z = row[0]-step, row[1]+round(step*.27)
            if (x,z) in existing or tree.query([(x+.5)*cell,(z+.5)*cell])[0]>.104:
                continue
            existing[x,z] = len(rows)
            rows.append([x,z,LAKE_LEVEL-.40,LAKE_LEVEL,-1,-1,-1,-1])
            changed.add((x,z))
    for x,z in changed:
        i = existing[x,z]
        for d,(dx,dz) in enumerate(((1,0),(-1,0),(0,1),(0,-1))):
            j = existing.get((x+dx,z+dz))
            if j is not None and rows[j][3] is not None and abs(rows[j][2]-rows[i][2])<.28:
                rows[i][4+d],rows[j][4+(d^1)] = j,i
    path.write_text(json.dumps(graph,separators=(',',':')))
