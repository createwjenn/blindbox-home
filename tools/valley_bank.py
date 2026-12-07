"""Close the scanned lake ledge and paint its exposed sides in surface space."""
import io
import json

import numpy as np
from PIL import Image
from scipy.spatial import cKDTree

from refine_dream_house import spherical_uv
from valley_course import LAKE_LEVEL


def restore_lake_ledge(folder, positions, faces, panorama, doc, primitive):
    from import_world_mesh import write_textured_mesh

    nav = json.loads((folder / "navigation.json").read_text())
    tiles = (np.array([n[:2] for n in nav["nodes"]]) + .5) * nav["cell"]
    wet = np.array([n[3] is not None for n in nav["nodes"]])
    lake, bank = cKDTree(tiles[wet]), cKDTree(tiles[~wet])

    # The source duplicates vertices at UV seams. Only edges with one geometric
    # incident triangle expose an underside when the camera leaves the photo eye.
    points, welded = np.unique(positions, axis=0, return_inverse=True)
    tri = welded.ravel()[faces]
    directed = tri[:, [0, 1, 1, 2, 2, 0]].reshape(-1, 2)
    _, first, counts = np.unique(np.sort(directed, axis=1), axis=0,
                                 return_index=True, return_counts=True)
    exposed = first[counts == 1]
    ends = directed[exposed]
    rim = points[ends]
    middle = rim.mean(axis=1)
    beside = np.maximum(lake.query(middle[:, [0, 2]])[0], bank.query(middle[:, [0, 2]])[0])
    keep = ((beside < 1.8) & (rim[:, :, 1].max(1) > LAKE_LEVEL-.03)
            & (rim[:, :, 1].max(1) < LAKE_LEVEL+1.35))
    ends = ends[keep]
    if not len(ends):
        raise ValueError("No exposed lake-bank edges found in the valley capture")
    # Remove short sawteeth in the cut without rounding the large block terraces.
    # Welded vertices keep the atlas and panorama parts of the lip coincident.
    original_points = points.copy()
    connected = np.bincount(ends.ravel(), minlength=len(points))
    movable = connected == 2
    for _ in range(4):
        total = np.zeros_like(points)
        np.add.at(total, ends[:,0], points[ends[:,1]])
        np.add.at(total, ends[:,1], points[ends[:,0]])
        delta = (total[movable]*.5-points[movable])*.5
        shift = points[movable]+delta-original_points[movable]
        limit = np.minimum(1,.10/np.maximum(np.linalg.norm(shift,axis=1,keepdims=True),1e-8))
        points[movable] = original_points[movable]+shift*limit
    positions[:] = points[welded.ravel()]
    rim = points[ends]
    samples = np.concatenate([rim[:, 0], rim.mean(axis=1), rim[:, 1]])
    outline = cKDTree(samples)
    original = positions[faces]
    distances = outline.query(original.reshape(-1, 3))[0].reshape(-1, 3)
    painted = distances.min(1) < .92
    top = original[painted]
    # Round off the shoulder, then slope the foot into the lake. At a shared
    # corner both strips must use the same outward vector and the same rings.
    inner = points[tri[exposed[keep]//3]].mean(1)
    direction = rim.mean(1)-inner
    direction[:,1] = 0
    direction /= np.maximum(np.linalg.norm(direction,axis=1,keepdims=True),1e-8)
    outward = np.zeros_like(points)
    np.add.at(outward,ends[:,0],direction)
    np.add.at(outward,ends[:,1],direction)
    outward /= np.maximum(np.linalg.norm(outward,axis=1,keepdims=True),1e-8)
    height = np.maximum(0,rim[:,:,1]-LAKE_LEVEL+.20)
    reach = np.minimum(.26,height*.44)[:,:,None]
    walls = []
    previous = rim
    # Where a cut ends against intact land, cap the side of the repair as well.
    terminal = connected[ends] == 1
    bottom = rim[terminal].copy()
    bottom[:,1] = np.minimum(bottom[:,1], LAKE_LEVEL-.20)
    for down, forward in ((.10,.38),(.38,.62),(1.,1.)):
        ring = rim + outward[ends]*reach*forward
        ring[:,:,1] -= height*down
        a,b = previous.transpose(1,0,2)
        c,d = ring.transpose(1,0,2)
        walls.extend((np.stack((b,a,c),1),np.stack((b,c,d),1)))
        caps = np.stack((previous[terminal],ring[terminal],bottom),1)
        caps[terminal.nonzero()[1] == 0] = caps[terminal.nonzero()[1] == 0, ::-1]
        walls.append(caps)
        previous = ring
    walls = np.concatenate(walls)
    face_normal = np.cross(walls[:,1]-walls[:,0],walls[:,2]-walls[:,0])
    walls = walls[np.linalg.norm(face_normal,axis=1) > 1e-8]
    mesh = np.concatenate([top, walls])
    normals = np.cross(mesh[:,1]-mesh[:,0],mesh[:,2]-mesh[:,0])
    normals /= np.maximum(np.linalg.norm(normals,axis=1,keepdims=True),1e-12)

    photo = Image.open(panorama).convert("RGB")
    # Sample clear stone, earth and turf from the supplied panorama. The new
    # side has no photograph of its own; map these local samples by metres.
    def patch(box):
        # Coordinates were surveyed on the 4608 by 2304 source.
        return np.asarray(photo.crop(tuple(round(v * photo.width / 4608) for v in box)))
    stone = patch((2427,1454,2473,1486))
    earth = patch((1010,1322,1175,1425))
    turf = patch((650,1590,930,1720))
    photo = np.asarray(photo)
    def mirrored(texture, u, v):
        def pixel(q, size):
            return np.rint((1-np.abs(q % 2-1))*(size-1)).astype(int)
        return texture[pixel(v,texture.shape[0]),pixel(u,texture.shape[1])].astype('f')
    def ease(x):
        t = np.clip(x,0,1)
        return t*t*(3-2*t)

    # Each triangle gets a guttered chart. The rock texture is continuous in
    # world space even across the old UV seams and the newly closed underside.
    tile = 32
    columns = int(np.ceil(np.sqrt(len(mesh))))
    rows = (len(mesh)+columns-1)//columns
    texture = np.empty((rows,columns,tile,tile,3),dtype='u1')
    texture[:] = [107,96,75]
    yy,xx = np.indices((tile,tile))
    u,v = np.clip((np.stack((xx,yy)) - 2) / (tile-5),0,1)
    total = np.maximum(u+v,1)
    weights = np.stack((1-(u+v)/total,u/total,v/total),-1).astype('f')
    influence = 1-ease((distances[painted]-.22)/.70)
    influence = np.concatenate((influence,np.ones((len(walls),3),'f')))
    for start in range(0,len(mesh),48):
        s = slice(start,min(start+48,len(mesh)))
        xyz = np.einsum('uvk,nkc->nuvc',weights,mesh[s])
        x,y,z = xyz.transpose(3,0,1,2)
        n = normals[s]
        # Use all three projections at corners, with a darker wet foot.
        blend = np.abs(n)**4
        blend /= np.maximum(blend.sum(1,keepdims=True),1e-8)
        colour = np.zeros_like(xyz)
        for axis,(a,b) in enumerate(((z,-y),(x,z),(x,-y))):
            mineral = mirrored(stone,a/.53,b/.42)*[.77,.79,.77]
            soil = mirrored(earth,a/.94,b/.68)
            rock = mineral*.68 + soil*.32
            moss = mirrored(turf,a/1.3,b/1.1)
            grass = ease((np.abs(n[:,1,None,None])-.48)/.48)*ease((y-LAKE_LEVEL-.09)/.30)*.72
            local = rock + (moss-rock)*grass[:,:,:,None]
            colour += local*blend[:,axis,None,None,None]
        colour *= (.68+.32*ease((y-LAKE_LEVEL+.08)/.38))[:,:,:,None]
        capture = np.stack((-z,y,x),axis=-1)
        uv = spherical_uv(capture.reshape(-1,3)).reshape(*x.shape,2)
        px = (uv[:,:,:,0]*photo.shape[1]).astype(int)%photo.shape[1]
        py = (uv[:,:,:,1]*photo.shape[0]).astype(int).clip(0,photo.shape[0]-1)
        weight = np.einsum('uvk,nk->nuv',weights,influence[s])[:,:,:,None]
        colours = photo[py,px]*(1-weight)+colour*weight
        ids = np.arange(start,s.stop)
        texture[ids//columns,ids%columns] = np.uint8(colours.clip(0,255))
    texture = texture.transpose(0,2,1,3,4).reshape(rows*tile,columns*tile,3)
    image = io.BytesIO()
    Image.fromarray(texture).save(image,'PNG')
    ids = np.arange(len(mesh))
    origin = np.stack((ids%columns,ids//columns),axis=1)[:,None,:]*tile
    coords = (origin+np.array([[2.5,2.5],[tile-2.5,2.5],[2.5,tile-2.5]]))/[columns*tile,rows*tile]
    write_textured_mesh(folder/'lake-ledge.glb', doc, primitive, mesh.reshape(-1,3).astype('<f4'),
                        np.repeat(normals,3,axis=0).astype('<f4'),coords.reshape(-1,2).astype('<f4'),
                        np.arange(mesh.size//3),image.getvalue())
    print(f"Closed {len(rim)} waterline edges; resurfaced {len(top)} shoreline triangles.")
    return painted, walls
