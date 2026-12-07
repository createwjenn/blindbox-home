"""Repair unpainted reconstruction faces using colors from the same mesh surface."""
import numpy as np
from PIL import Image, ImageDraw


def repair_surface(pos, normals, uv, faces, atlas, *, soften_distant_sky=True):
    rgb = np.asarray(atlas)
    face_uv = uv[faces]
    center = face_uv.mean(axis=1)

    def sample(points):
        xy = np.clip((points * atlas.size).astype(int), 0, np.array(atlas.size) - 1)
        return rgb[xy[..., 1], xy[..., 0]]

    mid = sample(center)
    corners = sample(.75 * face_uv + .25 * center[:, None, :])
    # Pure black is used for empty atlas space. Restrict replacement to faces
    # with a black center and at least two other unpainted interior samples.
    missing = (mid.max(1) == 0) & ((corners.max(2) == 0).sum(1) >= 2)
    _, vertices = np.unique(pos, axis=0, return_inverse=True)
    topology = vertices.ravel()[faces]
    labels = np.arange(vertices.max() + 1)
    while True:
        previous = labels.copy()
        lowest = labels[topology].min(1)
        for side in topology.T:
            np.minimum.at(labels, side, lowest)
        labels = labels[labels]
        if np.array_equal(labels, previous):
            break
    islands = labels[topology[:, 0]]
    counts = np.bincount(islands)
    blank = np.bincount(islands, weights=missing, minlength=len(counts))
    # Detached, mostly untextured scan fragments make little black shards.
    debris = (counts[islands] < 256) & (blank[islands] > .5 * counts[islands])
    painted = ~missing & ~debris
    colors = np.zeros((len(labels), 3))
    votes = np.zeros(len(labels))
    for i in range(3):
        color = np.where(corners[:, i].max(1)[:, None] > 0, corners[:, i], mid)
        valid = painted & (color.max(1) > 0)
        np.add.at(colors, topology[valid, i], color[valid])
        np.add.at(votes, topology[valid, i], 1)
    known = votes > 0
    colors[known] /= votes[known, None]
    repairs = topology[missing & ~debris]
    # Extend color over holes along welded edges. Do not borrow a color
    # across a gap, such as from the grass below a pale staircase tread.
    while True:
        boundary = repairs[known[repairs].any(1) & ~known[repairs].all(1)]
        if not len(boundary):
            break
        estimates = colors[boundary].sum(1) / known[boundary].sum(1)[:, None]
        for side in boundary.T:
            new = ~known[side]
            np.add.at(colors, side[new], estimates[new])
            np.add.at(votes, side[new], 1)
        filled = (votes > 0) & ~known
        colors[filled] /= votes[filled, None]
        known |= filled
    fix = missing & ~debris & known[topology].all(1)
    # Some large sky faces have an unpainted patch in the middle of a
    # textured chart. Fill only zero texels, from that triangle's own paint.
    # A topology-derived color is a fallback where all interior samples miss.
    paint = np.zeros((len(faces), 3))
    weight = np.zeros(len(faces))
    for a in range(1, 8):
        for b in range(1, 9 - a):
            point = (a * face_uv[:, 0] + b * face_uv[:, 1] + (9-a-b) * face_uv[:, 2]) / 9
            value = sample(point)
            valid = value.max(1) > 0
            paint[valid] += value[valid]
            weight[valid] += 1
    paint[weight > 0] /= weight[weight > 0, None]
    paint[weight == 0] = colors[topology[weight == 0]].mean(1)
    # Large distant sky triangles span several damaged charts. A shared
    # vertex gradient from the sky's own paint avoids per-face patch edges.
    face_distance = np.linalg.norm(pos[faces].mean(1), axis=1)
    red, green, blue = paint.T
    sky = (soften_distant_sky & ~debris & (face_distance > 12) & (green > 155) & (blue > green - 9)
           & (red < green + 9))
    sky_colors = np.zeros_like(colors)
    sky_area = np.zeros_like(votes)
    for side_indices in topology[sky].T:
        np.add.at(sky_colors, side_indices, paint[sky])
        np.add.at(sky_area, side_indices, 1)
    on_sky = sky_area > 0
    sky_colors[on_sky] /= sky_area[on_sky, None]
    fix |= sky
    original = faces[~debris & ~fix]
    damaged = faces[fix].reshape(-1)
    # A swatch per repaired triangle interpolates its three neighboring
    # surface colors. The original chart pixels of painted faces stay intact.
    side = 12
    columns = atlas.width // side
    count = int(fix.sum())
    extra = ((count + columns - 1) // columns) * side
    height = atlas.height + extra
    combined = Image.new('RGB', (atlas.width, height))
    fill = Image.new('RGB', atlas.size)
    brush = ImageDraw.Draw(fill)
    coords_px = (face_uv * atlas.size).astype('i4')
    for face in np.flatnonzero(~debris & ~fix):
        brush.polygon(coords_px[face].ravel().tolist(), fill=tuple(paint[face].astype('u1').tolist()))
    # Bilinear sampling also touches the texel just outside a UV triangle.
    # Extend its color across that border before compositing the source paint.
    padded = np.array(fill)
    for axis in (0, 1):
        for step in (1, -1):
            neighbor = np.roll(padded, step, axis=axis)
            empty = ~padded.any(2)
            padded[empty] = neighbor[empty]
    value = rgb.max(2)
    blank_pixel = value == 0
    near_blank = blank_pixel.copy()
    for axis in (0, 1):
        for step in (1, -1):
            near_blank |= np.roll(blank_pixel, step, axis=axis)
    alpha = np.where(near_blank, np.minimum(value.astype('u2') * 12, 255), 255)
    combined.paste(Image.composite(atlas, Image.fromarray(padded), Image.fromarray(alpha.astype('u1'))))
    swatches = np.zeros((extra, atlas.width, 3), 'u1')
    x = (np.arange(count) % columns) * side
    y = (np.arange(count) // columns) * side
    corner_colors = colors[topology[fix]]
    corner_colors[sky[fix]] = sky_colors[topology[sky]]
    c0, c1, c2 = corner_colors.transpose(1, 0, 2)
    for j in range(side):
        for i in range(side):
            a = np.clip((i - 3) / 5, 0, 1)
            b = np.clip((j - 3) / 5, 0, 1 - a)
            swatches[y+j, x+i] = np.rint(c0*(1-a-b) + c1*a + c2*b)
    combined.paste(Image.fromarray(swatches), (0, atlas.height))
    anchors = np.stack([x, y + atlas.height], axis=1)[:, None, :]
    mapped = anchors + np.array([[3.5, 3.5], [8.5, 3.5], [3.5, 8.5]])
    coords = np.vstack((uv * atlas.size, mapped.reshape(-1, 2))) / combined.size
    replacement = np.arange(len(pos), len(pos) + len(damaged), dtype='<u4').reshape(-1, 3)
    print(f'Repaired paint on {count:,} faces; removed {debris.sum():,} detached fragment faces.')
    return (np.vstack((pos, pos[damaged])), np.vstack((normals, normals[damaged])),
            coords.astype('<f4'), np.vstack((original, replacement)), combined)
