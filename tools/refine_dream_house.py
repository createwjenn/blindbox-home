"""Register the Dream House panorama on the visible side of its cleaned capture mesh."""
import numpy as np


def spherical_uv(points):
    x, y, z = points.T
    # Capture origin, Y up. The source panorama's middle looks along -Z.
    return np.column_stack(((.75 + np.arctan2(z, x) / (2*np.pi)) % 1,
                            np.arctan2(np.hypot(x, z), y) / np.pi))


def panorama_visible_faces(vertices):
    # Depth-test surface samples from the panorama eye. Hidden backs keep
    # their own repaired atlas rather than receiving a foreground strawberry.
    width, height = 1024, 512
    depth = np.full((height, width), np.inf, 'f')
    def sample(point):
        px, py = (spherical_uv(point) * [width, height]).astype(int).T
        return px % width, py.clip(0, height-1), np.linalg.norm(point, axis=1)
    for i in range(6):
        for j in range(6-i):
            p = (i*vertices[:,0] + j*vertices[:,1] + (5-i-j)*vertices[:,2]) / 5
            x, y, r = sample(p)
            np.minimum.at(depth, (y, x), r)
    votes = np.zeros(len(vertices), 'u1')
    for i, j, k in ((1,1,1), (4,1,1), (1,4,1), (1,1,4)):
        x, y, r = sample((i*vertices[:,0]+j*vertices[:,1]+k*vertices[:,2]) / (i+j+k))
        votes += r <= depth[y, x] + .018 + .025*r
    return votes >= 3


def project_panorama(pos, faces, normals, png, folder, doc, primitive):
    from import_world_mesh import write_textured_mesh
    from world_prop_sites import restore_garden_backing
    pos, png, backing = restore_garden_backing(pos, png)
    points, ids = np.unique(pos, axis=0, return_inverse=True)
    ids = ids.ravel()
    welded = ids[faces]
    # Relax only depth along the source camera rays. This keeps the image
    # registration fixed and prevents a UV seam from opening in the geometry.
    radius = np.linalg.norm(points, axis=1)
    rays = points / np.maximum(radius[:, None], 1e-8)
    total = np.zeros_like(radius)
    weights = np.zeros_like(radius)
    for a, b in ((0, 1), (1, 2), (2, 0)):
        left, right = welded[:, a], welded[:, b]
        delta = radius[right] - radius[left]
        close = np.abs(delta) < .035
        for vertex, offset in ((left, delta), (right, -delta)):
            np.add.at(total, vertex[close], offset[close])
            np.add.at(weights, vertex[close], 1)
    shift = np.clip(.45 * total / np.maximum(weights, 1), -.006, .006)
    pos = (points + rays * shift[:, None])[ids]
    vertices = pos[faces]
    visible = panorama_visible_faces(vertices) | (backing[faces].mean(axis=1) > .25)
    tri = vertices[visible]
    n = normals[faces[visible]]
    # Split wide angular spans so linear UV interpolation follows the panorama
    # on large sky faces. Unwrap each triangle crossing the longitude seam.
    positions, directions, texcoords = [], [], []
    for level in range(5):
        uv = spherical_uv(tri.reshape(-1, 3)).reshape(-1, 3, 2)
        u = uv[:,:,0]
        seam = np.ptp(u, axis=1) > .5
        u[(u < .5) & seam[:,None]] += 1
        split = (np.ptp(uv, axis=1).max(1) > .035) if level < 4 else np.zeros(len(tri), bool)
        positions.append(tri[~split]); directions.append(n[~split]); texcoords.append(uv[~split])
        if not split.any():
            break
        def quarters(v):
            a,b,c = v[split].transpose(1,0,2)
            ab,bc,ca = (a+b)/2, (b+c)/2, (c+a)/2
            return np.concatenate([np.stack(t, axis=1) for t in
                                   ((a,ab,ca), (ab,b,bc), (ca,bc,c), (ab,bc,ca))])
        tri, n = quarters(tri), quarters(n)
    p = np.concatenate(positions).reshape(-1,3)
    n = np.concatenate(directions).reshape(-1,3)
    uv = np.concatenate(texcoords).reshape(-1,2).astype('<f4')
    write_textured_mesh(folder / 'garden.glb', doc, primitive, p, n, uv,
                        np.arange(len(p), dtype='<u4'), png, wrap_s=10497)
    print(f'Panorama registered on {visible.sum():,} faces; {(~visible).sum():,} retain local paint.')
    return pos, visible
