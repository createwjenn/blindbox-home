"""Apply the original pond panorama to visible faces without editing the mesh."""
import io
import numpy as np
from PIL import Image
from refine_dream_house import panorama_visible_faces, spherical_uv


def raster_visible_faces(points, faces):
    import os
    from pathlib import Path
    import struct
    import subprocess
    import tempfile

    with tempfile.TemporaryDirectory() as tmp:
        exe = Path(tmp) / 'capture_visibility'
        subprocess.run([os.environ.get('CXX', 'c++'), '-O2', '-std=c++17',
                        Path(__file__).with_name('capture_visibility.cpp'), '-o', exe], check=True)
        data = (struct.pack('=II', len(points), len(faces)) + points.astype('=f4').tobytes() +
                faces.astype('=u4').tobytes())
        answer = subprocess.run([exe], input=data, stdout=subprocess.PIPE, check=True)
        return np.frombuffer(answer.stdout, 'u1').astype(bool)


def export_panorama_texture(capture, pos, normals, faces, original_uv, atlas, panorama, folder, doc, primitive,
                            *, sky_quarter_turns=0, project_hidden_blanks=True, extra_faces=None, write_sky=True):
    from import_world_mesh import write_textured_mesh
    from import_world_horizons import sphere

    photo = Image.open(panorama).convert('RGB')
    width, height = photo.size
    if width != 2 * height:
        raise ValueError("A full equirectangular panorama is required")

    # The panorama and mesh share the capture eye; gameplay placement is a
    # separate rigid transform. Test visibility before applying that placement.
    visible = panorama_visible_faces(capture[faces])
    if extra_faces is not None:
        visible |= extra_faces
    # Empty charts in the export otherwise become conspicuous black triangles
    # when a previously occluded bank comes into view from the chase camera.
    centers = original_uv[faces].mean(axis=1)
    px, py = np.clip((centers * atlas.size).astype(int), 0, np.array(atlas.size)-1).T
    if project_hidden_blanks:
        visible |= np.asarray(atlas)[py, px].max(axis=1) < 8
    uv = spherical_uv(capture).astype('<f4')[faces]
    u = uv[:, :, 0]
    seam = np.ptp(u, axis=1) > .5
    u[(u < .5) & seam[:, None]] += 1
    # Keep the original 8K paint for faces crossing a pole, where a linear
    # triangle UV cannot faithfully represent the spherical projection.
    visible &= np.ptp(uv, axis=1).max(axis=1) < .18
    pages = (u.mean(axis=1) * 4).astype(int) % 4
    for page in range(4):
        selected = visible & (pages == page)
        tri = faces[selected].ravel()
        coords = uv[selected].reshape(-1, 2).copy()
        longitude = u[selected].mean(axis=1)
        coords[:, 0] -= np.repeat(np.floor(longitude), 3)
        # Wrap image pixels beyond the longitude seam into the page's gutter.
        px = coords[:, 0].astype('f8') * width
        left, right = int(np.floor(px.min())) - 8, int(np.ceil(px.max())) + 8
        pixels = np.asarray(photo)[:, np.arange(left, right) % width]
        buf = io.BytesIO()
        Image.fromarray(pixels).save(buf, 'PNG')
        coords[:, 0] = (px - left) / (right - left)
        write_textured_mesh(folder / f'panorama-{page}.glb', doc, primitive, pos[tri],
                            normals[tri], coords, np.arange(len(tri)), buf.getvalue())
    if write_sky:
        from PIL import ImageChops
        sky = ImageChops.offset(photo, sky_quarter_turns * width // 4, 0) if sky_quarter_turns else photo
        sphere(folder / 'sky.glb', sky, lossless=True)
    print(f'Panorama on {visible.sum():,} faces; original atlas on {(~visible).sum():,}.')
    return visible


def fit_walking_heights(folder, pos, faces):
    """Move the walking surface to the exported bank without deforming the GLB."""
    import json
    from scipy.spatial import cKDTree

    nav = json.loads((folder.parent / 'navigation.json').read_text())
    koi = folder.parent / 'koi-paths.json'
    water_level = json.loads(koi.read_text())['level'] if koi.is_file() else -np.inf
    dry = [row for row in nav['nodes'] if row[3] is None]
    centers = (np.array([row[:2] for row in dry]) + .5) * nav['cell']
    target = np.array([row[2] for row in dry])
    a, b, c = pos[faces].transpose(1, 0, 2)
    e, f = b-a, c-a
    normal = np.cross(e, f)
    walkable = np.flatnonzero(np.abs(normal[:, 1]) > .45 * np.linalg.norm(normal, axis=1))
    centroid = (a[walkable] + b[walkable] + c[walkable]) / 3
    ids = walkable[cKDTree(centroid[:, [0, 2]]).query(centers, k=128)[1]]
    x, z = centers[:, 0, None] - a[ids, 0], centers[:, 1, None] - a[ids, 2]
    det = -normal[ids, 1]
    u = (x*f[ids, 2] - z*f[ids, 0]) / det
    v = (e[ids, 0]*z - e[ids, 2]*x) / det
    heights = a[ids, 1] + u*e[ids, 1] + v*f[ids, 1]
    error = np.abs(heights - target[:, None])
    error[(u < 0) | (v < 0) | (u+v > 1)] = np.inf
    fitted = 0
    for i, row in enumerate(dry):
        nearest = np.argmin(error[i])
        # In gaps around the shore, a ray can hit the submerged pond bed.
        # It cannot be the supporting surface for a dry bank cell.
        if error[i, nearest] < .45 and heights[i, nearest] > water_level + .01:
            row[2] = round(float(heights[i, nearest]), 4)
            fitted += 1
    print(f'Fitted {fitted:,} of {len(dry):,} dry walking cells to the mesh.')
    (folder / 'navigation.json').write_text(json.dumps(nav, separators=(',', ':')))
