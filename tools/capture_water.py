"""Build a reflective surface in the same coordinate frame as the swimming course."""
import struct

import numpy as np
from PIL import Image


def bake_water(folder, panorama):
    shore = folder / 'shoreline.bin'
    if not shore.exists():
        shore = folder.parent / 'shoreline.bin'
    raw = shore.read_bytes()
    cols, rows, x0, z0, step, level = struct.unpack_from('>IIffff', raw)
    strength = np.frombuffer(raw, 'u1', offset=24).reshape(rows, cols)
    assert strength.size == cols * rows
    mask = strength > 1
    if folder.name == 'garden-pond':
        from scipy.ndimage import binary_dilation
        # Carry the grid under the solid bank so its square perimeter is
        # always buried, even on diagonal sections between shoreline samples.
        mask = binary_dilation(mask,iterations=4)
    z, x = np.where(mask)
    vertices = np.column_stack((x0 + x * step, np.full(len(x), level + .006),
                                z0 + z * step, strength[mask] / 255, np.zeros(len(x))))
    (folder / 'surface.bin').write_bytes(struct.pack('>II', cols, rows) + mask.astype('u1').tobytes() +
                                         vertices.astype('>f4').tobytes())
    # Reflections are intentionally softer than directly visible stone, plants and timber.
    with Image.open(panorama) as source:
        if folder.name in ('garden-pond','villa'):
            # A hemisphere disc has continuous UVs across every compass bearing.
            # Replicate the horizon outside the disc to protect filtered edge samples.
            size = 2048 if folder.name == 'villa' else 1536
            v,u = (np.indices((size,size),dtype='f4')+.5)*(2/size)-1
            r = np.minimum(1,np.hypot(u,v))
            azimuth = np.arctan2(u,-v)
            px = (.5+azimuth/(2*np.pi))*source.width-.5
            py = 2*np.arctan(r)/np.pi*source.height-.5
            from scipy.ndimage import map_coordinates
            rgb = np.asarray(source.convert('RGB'))
            # Wrap horizontally only. The top row is the reflected zenith.
            rgb = np.pad(rgb,((0,0),(1,1),(0,0)),mode='wrap')
            coords = [py.clip(0,source.height-1),px%source.width+1]
            disc = np.stack([map_coordinates(rgb[:,:,c],coords,order=1) for c in range(3)],axis=-1)
            Image.fromarray(disc).save(folder/'reflection.jpg',quality=94)
        else:
            source.convert('RGB').resize((1536, 768), Image.Resampling.LANCZOS).save(folder/'reflection.jpg',quality=94)


def remove_depth_bridges(pos, faces):
    # Sliver triangles stretched almost end-on from a foreground silhouette to distant
    # scenery turn into sheets when viewed from the side. Keep oblique walls and roof faces.
    a, b, c = pos[faces].transpose(1, 0, 2)
    normal = np.cross(b-a, c-a)
    area2 = np.linalg.norm(normal, axis=1)
    center = (a+b+c)/3
    grazing = np.abs((normal*center).sum(1)) / np.maximum(area2*np.linalg.norm(center, axis=1), 1e-12)
    radii = np.linalg.norm(pos[faces], axis=2)
    spans = radii.max(1) - radii.min(1)
    debris = (area2 < 1e-12) | ((spans > 1.0) & (spans > .65*radii.min(1)) & (grazing < .018))
    print(f'Removed {debris.sum():,} degenerate or stretched silhouette faces.')
    return faces[~debris]
