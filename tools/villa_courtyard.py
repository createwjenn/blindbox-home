"""Reconstruct a continuous photo-textured courtyard from the villa capture."""
import os
from pathlib import Path
import struct
import subprocess
import tempfile

import numpy as np
from PIL import Image, ImageFilter
from scipy import ndimage

from import_world_mesh import write_textured_mesh
from villa_pond import bake_pond, png_bytes
from refine_dream_house import spherical_uv


def capture_depth(vertices, faces, rays):
    """Sample the first surface along each ray, including silhouettes at the panorama seam."""
    with tempfile.TemporaryDirectory() as tmp:
        program = Path(tmp) / 'visibility'
        subprocess.run([os.environ.get('CXX', 'c++'), '-O2', '-std=c++17',
                        Path(__file__).with_name('capture_visibility.cpp'), '-o', program], check=True)
        data = (struct.pack('=II', len(vertices), len(faces)) + vertices.astype('=f4').tobytes()
                + faces.astype('=u4').tobytes())
        raw = subprocess.run([program, '--depth'], input=data, stdout=subprocess.PIPE, check=True).stdout
    fields = np.frombuffer(raw, '=f4').reshape(3, 2, 1024, 1024)
    dominant = np.argmax(np.abs(rays), axis=2)
    depth = np.full(dominant.shape, 20., dtype='f4')
    for axis in range(3):
        for side, sign in enumerate((-1, 1)):
            mask = (dominant == axis) & (sign*rays[:,:,axis] > 0)
            direction = rays[mask]
            forward = sign*direction[:,axis]
            px = ((1 + direction[:,(axis+1)%3]/forward)*512).astype(int).clip(0,1023)
            py = ((1 + direction[:,(axis+2)%3]/forward)*512).astype(int).clip(0,1023)
            inverse_radius = fields[axis,side,py,px]*forward
            depth[mask] = 1 / np.maximum(inverse_radius, .05)
    return depth


def build_courtyard(folder, pos, faces, uv, atlas, panorama, doc, primitive):
    with Image.open(panorama) as source:
        photo = source.convert('RGB')
    from villa_pavilion import build_pavilion, stabilize_woods, woodland_backfill
    level, wetness, footprint = bake_pond(folder, photo, doc, primitive)
    build_pavilion(folder, photo, wetness)
    from villa_landscape import build_landscape
    from villa_hillside import distant_sector, forest_depth, forest_paint
    replaces_ground = build_landscape(folder, wetness, doc, primitive, pos, uv, atlas, photo)
    # Resample the depth, not the paint. Adjacent triangles share every edge on
    # the path, villa walls and plants. No independent slivers or overlapping splats.
    width, height = 768, 384
    v,u = np.indices((height+1,width), dtype='f4')
    u /= width
    v /= height
    angle = (u-.75)*2*np.pi
    rays = np.stack((np.sin(v*np.pi)*np.cos(angle), np.cos(v*np.pi),
                     np.sin(v*np.pi)*np.sin(angle)), axis=2)
    radius = capture_depth(pos, faces, rays)
    # Suppress one-sample depth spikes while preserving near/far boundaries.
    radius = ndimage.median_filter(np.pad(radius, ((0,0),(2,2)), mode='wrap'),
                                   size=5, mode='nearest')[:,2:-2]
    inv = ndimage.gaussian_filter(1/radius, sigma=1.4, mode=('nearest','wrap'))
    # A post in front of a distant wall is two distinct surfaces. Connecting
    # their depths makes a long rubbery strip when the player leans past it.
    near = ndimage.minimum_filter(radius,size=3,mode=('nearest','wrap'))
    far = ndimage.maximum_filter(radius,size=3,mode=('nearest','wrap'))
    architecture = (u>.118)&(u<.55)&(v>.12)&(v<.75)
    jumps = (far-near > .12 + .14*near) & architecture
    breaks = ndimage.binary_dilation(jumps,iterations=2)
    # Preserve the unfiltered depth on either side of a true silhouette.
    inv[breaks] = 1/radius[breaks]
    breaks &= ~((distant_sector(u)>.05)&(v<.60))
    xyz = forest_depth(u, v, 1/inv, rays)
    xyz, woodland = stabilize_woods(u,v,xyz,rays)
    breaks &= woodland < .02
    from villa_pond_trees import bank_surface
    xyz, pond_treeline = bank_surface(u,v,rays,xyz)
    # A ray hitting the original pond looks into the new bed. Leave the bridge,
    # coping, walls and all foliage in front of the pond at their measured depths.
    down = rays[:,:,1] < -.015
    pond_distance = np.full_like(radius, 1e4)
    pond_distance[down] = level/rays[:,:,1][down]
    plane = rays*pond_distance[:,:,None]
    pond = down & (wetness(plane.reshape(-1,3)).reshape(radius.shape)>.14)
    traced = footprint[(v*576).astype(int).clip(0,575),(u*1152).astype(int)%1152] > 0
    # Match the surface and frame in depth, as well as in the photograph.
    # The frame sits slightly above water while the actual plane extends underneath.
    rim = ndimage.distance_transform_edt(~traced)
    lip = np.clip(1-rim/3.5,0,1) * down
    lip *= (traced | (np.abs(xyz[:,:,1]-level)<.30))
    xyz += lip[:,:,None]*(plane-xyz)
    xyz[:,:,1] += .016*lip
    underwater = traced | (pond & (1/inv >= pond_distance-.05) & (rim<2))
    xyz[underwater] = plane[underwater]
    xyz[:,:,1][underwater] = level-.12
    interior = ndimage.binary_erosion(underwater,iterations=1) | replaces_ground(xyz)
    paint = woodland_backfill(forest_paint(photo)).filter(ImageFilter.UnsharpMask(radius=1.0,percent=68,threshold=3))
    # Recover side faces and occluded paint from the actual GLB at depth
    # discontinuities. Only these narrow angular strips use native topology.
    tri = pos[faces]
    center = tri.mean(axis=1)
    samples = np.concatenate((tri,center[:,None,:]),axis=1)
    tex = spherical_uv(samples.reshape(-1,3)).reshape(-1,4,2)
    iu = (tex[:,:,0]*width).astype(int)%width
    iv = np.rint(tex[:,:,1]*height).astype(int).clip(0,height)
    region = ndimage.binary_dilation(breaks,iterations=2)
    repair = region[iv,iu].any(1) & (np.ptp(tri,axis=1).max(axis=1)<1.4)
    restored = faces[repair & ~replaces_ground(center)]
    # Keep the original UV charts. These samples see another part of the
    # timber or wall in the reference panorama when viewed from the side.
    ids,remap = np.unique(restored,return_inverse=True)
    vertices = pos[ids].astype('<f4')
    texcoords = uv[ids].astype('<f4')
    normals = np.zeros_like(vertices); normals[:,1] = 1
    write_textured_mesh(folder/'villa-joinery.glb',doc,primitive,vertices,normals,texcoords,
                        remap,png_bytes(atlas.resize((4096,4096),Image.Resampling.LANCZOS)))
    # Four full-resolution vertical strips have filter gutters and retain every
    # native texel. The indices are local to each strip, without texture wrap seams.
    image = np.asarray(paint)
    for page in range(4):
        first, last = page*width//4, (page+1)*width//4
        columns = np.arange(first,last+1)
        xx = columns%width
        points = xyz[:,xx].copy().astype('<f4')
        rows,cols = points.shape[:2]
        grid = np.arange(rows*cols).reshape(rows,cols)
        a,b,c,d = grid[:-1,:-1],grid[1:,:-1],grid[:-1,1:],grid[1:,1:]
        dry = ~interior[:,xx]
        arch = (breaks | pond_treeline)[:,xx]
        keep1 = (dry[:-1,:-1]|dry[:-1,1:]|dry[1:,:-1]) & ~(arch[:-1,:-1]|arch[1:,:-1]|arch[:-1,1:])
        keep2 = (dry[1:,:-1]|dry[:-1,1:]|dry[1:,1:]) & ~(arch[1:,:-1]|arch[:-1,1:]|arch[1:,1:])
        triangles = np.concatenate([np.stack((a,b,c),-1)[keep1],np.stack((b,d,c),-1)[keep2]])
        left = first*photo.width//width-4
        right = last*photo.width//width+4
        coords = np.stack(np.broadcast_arrays((columns/width*photo.width-left)/(right-left),
                                              np.arange(rows)[:,None]/height),axis=2)
        texture = Image.fromarray(image[:,np.arange(left,right)%photo.width])
        write_textured_mesh(folder/f'courtyard-{page}.glb',doc,primitive,points.reshape(-1,3),
                            -rays[:,xx].reshape(-1,3).astype('<f4'),coords.reshape(-1,2).astype('<f4'),
                            triangles,png_bytes(texture))
    for obsolete in ('courtyard.spz','timber-and-stone.glb','surroundings.spz'):
        (folder/obsolete).unlink(missing_ok=True)
