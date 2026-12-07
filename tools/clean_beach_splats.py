"""Remove isolated pepper noise and back small coverage holes in Bananito's sand."""
import numpy as np


def clean_sand(columns, xz, down, fraction):
    # SPZ capture coordinates are X right, Y down, Z toward the ocean.
    # Both the material classification and the repair use the 3D scan itself.
    x, z = xz.T
    size = .18
    region = np.flatnonzero((abs(x) < 22) & (z > -6) & (z < 20) &
                            (down > .70) & (down < 2.0))
    grid = np.floor(xz[region] / size).astype(int)
    low = grid.min(axis=0)
    width = int(np.ptp(grid[:, 1])) + 1
    keys = (grid[:, 0] - low[0]) * width + grid[:, 1] - low[1]
    ordered = np.argsort(keys)
    groups, starts = np.unique(keys[ordered], return_index=True)
    samples = np.split(region[ordered], starts[1:])

    color = columns[2].copy()
    # Work in the encoded SH0 color space; 24 code values are about 45
    # display levels. Keep softer shading and footprint relief in the scan.
    patches = {}
    for key, ids in zip(groups, samples):
        if len(ids) < 6:
            continue
        rgb = color[ids].astype(np.float32)
        red, green, blue = rgb.T
        sand = ((green > 143) & (red >= green) & (red - blue < 38) &
                (green - blue > -2) & (green - blue < 17))
        if sand.sum() < max(5, len(ids) * .56):
            continue
        height = np.median(down[ids[sand]])
        surface = abs(down[ids] - height) < .055
        material = sand & surface
        if material.sum() < max(4, sand.sum() * .60):
            continue
        cell = (key // width + low[0], key % width + low[1])
        tone = np.median(rgb[material], axis=0)
        patches[cell] = (height, tone, ids[surface])

    backing = []
    corrected = 0
    for (i, j), (height, tone, ids) in patches.items():
        # A sand-colored pixel on a pot or a stool does not constitute ground.
        neighbors = [p for cell in ((i+1,j),(i-1,j),(i,j+1),(i,j-1))
                     if (p := patches.get(cell)) is not None and abs(p[0]-height) < .095]
        if len(neighbors) < 3:
            continue
        local = np.median([tone] + [p[1] for p in neighbors], axis=0)
        luminance = color[ids].mean(axis=1)
        dark = ids[luminance < local.mean() - 24]
        # Pull only the dark tail into the range of shaded local sand.
        color[dark] = np.rint(local - 14).clip(0, 255).astype(np.uint8)
        corrected += len(dark)
        backing.append(((i+.5)*size, height+.045, (j+.5)*size, *local))

    if not backing or not corrected:
        raise ValueError("Expected a continuous pale beach and dark ground outliers")
    backing = np.asarray(backing)
    n = len(backing)
    fixed = np.rint(backing[:, :3] * (1 << fraction)).astype(np.int32)
    packed = ((fixed[:, :, None] >> np.array([0, 8, 16])) & 255).astype('u1').reshape(n, 9)
    # Thin horizontal Gaussians, centered below the surface, overlap locally
    # to give holes a sand-colored background. They do not change navigation.
    scales = np.rint(16 * (10 + np.log([size*.60, .008, size*.60]))).astype('u1')
    support = [packed, np.full((n, 1), 228, 'u1'), np.rint(backing[:, 3:]).astype('u1'),
               np.tile(scales, (n, 1)), np.full((n, 3), 128, 'u1')]
    original = [columns[0], columns[1], color, columns[3], columns[4]]
    print(f"Sand: corrected {corrected:,} dark samples; backed {n:,} measured surface cells.")
    return [np.concatenate([a, b]) for a, b in zip(original, support)]


def bake_beach(columns, points, fraction, budget=990_000):
    """Merge neighboring samples into a single SPZ draw within the PICO decode limit."""
    columns = clean_sand(columns, points[:, [0, 2]], points[:, 1], fraction)
    # Include the measured coverage points appended by clean_sand.
    extra = columns[0][len(points):].reshape(-1, 3, 3).astype(np.int32)
    packed = extra[:, :, 0] | (extra[:, :, 1] << 8) | (extra[:, :, 2] << 16)
    points = np.vstack([points, ((packed ^ 0x800000) - 0x800000) / (1 << fraction)]).astype('f4')
    from world_prop_sites import glass_feet, keep_beach_samples
    counter = np.zeros(len(points), dtype=bool)
    for (x, y, z), _ in glass_feet():
        counter |= (((points[:, 0]-x)**2 + (points[:, 2]+z)**2 < .50**2) &
                    (np.abs(points[:, 1]+y) < .32))
    def merge(mask, limit, pitch):
        return merge_surface_splats([field[mask] for field in columns], points[mask],
                                    fraction, limit, pitch)
    detail, local = merge(counter, min(int(budget*.17), int(counter.sum())), .008)
    surround, distant = merge(~counter, budget-len(local), .041)
    centers = np.concatenate((local, distant))
    from bananito_huts import keep_hut_surrounds
    world_centers = centers * [1, -1, -1]
    keep = keep_beach_samples(world_centers) & keep_hut_surrounds(world_centers)
    print(f"Serving counters: {counter.sum():,} source samples, {len(local):,} rendered. "
          f"Beach total after clearing captured glass: {keep.sum():,}.")
    return [np.concatenate((a,b))[keep] for a,b in zip(detail,surround)]


def merge_surface_splats(columns, points, fraction, budget, pitch):
    """Merge by spatial cell and tone while retaining the local surface orientation and coverage."""
    shell = np.floor(np.log2(np.maximum(1, np.linalg.norm(points, axis=1) / 2))).astype('i8')
    local = points / (2.0 ** shell[:, None])
    tone = np.clip(((columns[2].mean(axis=1) - 127.5) * (.28209479 / .15) + 127.5) // 52, 0, 4).astype('i8')

    def cell_keys(pitch):
        cell = np.floor(local / pitch).astype('i8')
        cell -= cell.min(axis=0)
        spatial = np.ravel_multi_index(cell.T, cell.max(axis=0) + 1)
        return (spatial * (shell.max() + 1) + shell) * 5 + tone

    # Keep separate depth bands and contrasting colors at the same position.
    while True:
        keys = cell_keys(pitch)
        _, group, counts = np.unique(keys, return_inverse=True, return_counts=True)
        if len(counts) <= budget:
            break
        pitch *= 1.025
    count = len(counts)
    # Front-facing area times alpha approximates each splat's color contribution.
    scale = np.exp(columns[3].astype('f4') / 16 - 10)
    axes = np.sort(scale, axis=1)
    weight = np.maximum(1.e-12, (columns[1][:, 0] / 255.) * axes[:, 1] * axes[:, 2])
    mass = np.bincount(group, weights=weight)
    def mean(values):
        return np.bincount(group, weights=weight * values) / mass
    center = np.column_stack([mean(p) for p in points.T])
    rgb = np.column_stack([mean(c) for c in columns[2].T])
    # Retain the strongest local orientation. Include the center offsets in its
    # local axes so merged Gaussians cover the original surface footprint.
    order = np.lexsort((-weight, group))
    representative = order[np.r_[0, np.cumsum(counts)[:-1]]]
    quat = columns[4][representative]
    u, v, w = (quat.astype('f4') / 127.5 - 1).T
    t = np.sqrt(np.maximum(0, 1-u*u-v*v-w*w))
    basis = ((1-2*(v*v+w*w), 2*(u*v+t*w), 2*(u*w-t*v)),
             (2*(u*v-t*w), 1-2*(u*u+w*w), 2*(v*w+t*u)),
             (2*(u*w+t*v), 2*(v*w-t*u), 1-2*(u*u+v*v)))
    offset = points - center[group]
    merged_scale = scale[representative].astype(float)
    for axis, direction in enumerate(basis):
        displacement = sum(offset[:, k] * direction[k][group] for k in range(3))
        merged_scale[:, axis] = np.sqrt(merged_scale[:, axis]**2 + mean(displacement**2))
    footprint = np.sort(merged_scale, axis=1)
    alpha = np.minimum(1, mass / (footprint[:, 1] * footprint[:, 2]))
    fixed = np.rint(center * (1 << fraction)).astype(np.int32)
    positions = ((fixed[:, :, None] >> np.array([0,8,16])) & 255).astype('u1').reshape(count, 9)
    merged = [positions, np.rint(alpha[:, None]*255).astype('u1'), np.rint(rgb).astype('u1'),
              np.rint(16*(np.log(merged_scale)+10)).clip(0,255).astype('u1'), quat]
    singles = counts == 1
    for out, original in zip(merged, columns):
        out[singles] = original[representative[singles]]
    return merged, center
