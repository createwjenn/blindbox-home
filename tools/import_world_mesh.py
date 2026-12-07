"""Import a textured World Labs mesh into its playable capture coordinates.

Usage: python3 tools/import_world_mesh.py <original.glb> --world tralalero-tralala
"""
import argparse
import io
import json
import struct
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"

MESH_FOLDERS = {
    "strawberlina": "dream-house", "tralalero-tralala": "temple",
    "ballerina-capuccina": "foyer", "tung-tung-tung": "villa",
    "niu-lai": "valley", "chill-guy": "meadow",
    "secret-capybara-toilet": "garden-pond",
}


def export(source, world="strawberlina", panorama=None):
    if world == "secret-capybara-toilet":
        from tempfile import TemporaryDirectory
        from garden_koi import clean_panorama
        with TemporaryDirectory() as tmp:
            cleaned = Path(tmp) / 'garden.png'
            clean_panorama(panorama or source.with_name(
                source.stem.removesuffix('_texture_mesh') + '_pano.png'), cleaned)
            return export_mesh(source, world, cleaned)
    return export_mesh(source, world, panorama)


def export_mesh(source, world, panorama):
    data = source.read_bytes()
    json_size = struct.unpack_from('<I', data, 12)[0]
    doc = json.loads(data[20:20 + json_size])
    binary = memoryview(data)[28 + json_size:]

    def view(index):
        v = doc['bufferViews'][index]
        start = v.get('byteOffset', 0)
        return binary[start:start + v['byteLength']]

    import numpy as np
    from PIL import Image

    def array(index, dtype, width):
        a = doc['accessors'][index]
        return np.frombuffer(view(a['bufferView']), dtype, a['count'] * width,
                             a.get('byteOffset', 0)).reshape(-1, width)

    primitive, = doc['meshes'][0]['primitives']
    attrs = primitive['attributes']
    # The export's root applies a display scale/height; navigation is authored
    # in the original capture units. Its mesh-local axes are X right, Z up.
    def capture_axes(a):
        result = np.ascontiguousarray(a[:, [0, 2, 1]])
        result[:, 2] *= -1
        return result

    pos = capture_axes(array(attrs['POSITION'], '<f4', 3))
    normals = capture_axes(array(attrs['NORMAL'], '<f4', 3))
    uv = array(attrs['TEXCOORD_0'], '<f4', 2)
    indices = array(primitive['indices'], '<u4', 1).reshape(-1, 3)
    image = Image.open(io.BytesIO(view(doc['images'][0]['bufferView'])))
    assert image.size == (8192, 8192) and image.getchannel('A').getextrema() == (255, 255)
    atlas = image.convert('RGB')
    folder = ASSETS / 'worlds' / world / MESH_FOLDERS[world]
    folder.mkdir(parents=True, exist_ok=True)
    if world == "ballerina-capuccina":
        from capture_water import remove_depth_bridges
        from foyer_flight import rebuild_flight
        from repair_dream_house import repair_surface
        from foyer_navigation import survey_foyer
        from garden_pond_panorama import export_panorama_texture, raster_visible_faces
        from mesh_course_surface import REGISTRATION, pad_unpainted
        if panorama is None:
            panorama = source.with_name(source.stem.removesuffix('_texture_mesh') + '_pano.png')
        survey_foyer(source, folder)
        indices = remove_depth_bridges(pos, indices)
        capture, normals, uv, indices, atlas = repair_surface(pos, normals, uv, indices, atlas, soften_distant_sky=False)
        scale, *offset = REGISTRATION[world]
        pos = capture * np.float32(scale) + np.asarray(offset, dtype='<f4')
        from foyer_seating import restore_seating
        indices = indices[restore_seating(folder, pos, indices, panorama, doc, primitive)]
        indices = indices[rebuild_flight(folder, pos, indices, panorama, doc, primitive)]
        from foyer_architecture import rebuild_architecture
        indices = indices[rebuild_architecture(folder, pos, indices, panorama, doc, primitive)]
        painted = export_panorama_texture(capture, pos, normals, indices, uv, atlas, panorama, folder,
                                          doc, primitive, project_hidden_blanks=False,
                                          extra_faces=raster_visible_faces(capture, indices))
        indices = indices[~painted]
        atlas = pad_unpainted(atlas)
    elif world == "strawberlina":
        from repair_dream_house import repair_surface
        from refine_dream_house import project_panorama
        from dream_castle import build_castle, replaceable_faces
        if panorama is None:
            panorama = source.with_name(source.stem.removesuffix('_texture_mesh') + '_pano.png')
        pano = panorama.read_bytes()
        pos, normals, uv, indices, atlas = repair_surface(pos, normals, uv, indices, atlas)
        indices = indices[~replaceable_faces(pos, indices)]
        build_castle(folder, panorama)
        pos, visible = project_panorama(pos, indices, normals, pano, folder, doc, primitive)
        indices = indices[~visible]
    elif world == "niu-lai":
        from valley_bank import restore_lake_ledge
        from garden_pond_panorama import export_panorama_texture
        from mesh_course_surface import pad_unpainted
        from valley_course import extend_swim_corridor, fit_rendered_ground, valley_floor_faces, write_valley_course
        from valley_sky import build_valley_sky, write_valley_horizon
        from valley_water import bake_valley_water
        if panorama is None:
            panorama = source.with_name("Minecraft Valley with Lake and Waterfall_pano.png")
        capture = pos
        # A rigid quarter turn puts the lake down the course's leftward travel axis.
        pos = capture[:, [2, 1, 0]].copy() * .5
        pos[:, 2] *= -1
        normals = normals[:, [2, 1, 0]].copy()
        normals[:, 2] *= -1
        write_valley_course(folder, capture, indices, panorama)
        backdrop, sky_faces = build_valley_sky(panorama, capture, indices)
        fall_rows, old_water = bake_valley_water(folder, capture, indices, backdrop, doc, primitive)
        indices = indices[~(sky_faces | old_water)]
        fit_rendered_ground(folder, pos[indices])
        ledge, ledge_sides = restore_lake_ledge(folder, pos, indices, panorama, doc, primitive)
        # The rounded lip is the final surface under the hooves.
        fit_rendered_ground(folder, np.concatenate((pos[indices], ledge_sides)))
        extend_swim_corridor(folder)
        indices = indices[~ledge]
        print(f"Removed {sky_faces.sum():,} overlapping sky faces.")
        painted = export_panorama_texture(capture, pos, normals, indices, uv, atlas, panorama, folder, doc, primitive,
                                          sky_quarter_turns=-1, project_hidden_blanks=False,
                                          extra_faces=valley_floor_faces(capture, indices), write_sky=False)
        write_valley_horizon(folder, backdrop, doc, primitive, fall_rows)
        from valley_detail import finish_valley
        finish_valley(folder, panorama)
        indices = indices[~painted]
        atlas = pad_unpainted(atlas)
    elif world == "tralalero-tralala":
        from temple_reef import build_reef, reef_range
        from capture_water import bake_water
        from import_world_horizons import sphere
        if panorama is None:
            panorama = source.with_name(source.stem.removesuffix('_texture_mesh') + '_pano.png')
        build_reef(folder)
        # Only distant stone uses the mesh. Near silhouettes and the seabed
        # come from the original Gaussians, including their continuous colour.
        centers = pos[indices].mean(axis=1)
        indices = indices[np.linalg.norm(centers, axis=1) >= reef_range(centers[:,0], -centers[:,2])]
        with Image.open(panorama) as image:
            sphere(folder/'sky.glb', image.convert('RGB'), lossless=True)
        bake_water(folder, panorama)
    elif world == "chill-guy":
        from meadow_surface import build_meadow
        panorama = panorama or source.with_name("Whimsical Meadow Path to Portal_pano.png")
        build_meadow(folder, pos, indices, uv, atlas, panorama, doc, primitive)
        return
    elif world in ("tung-tung-tung", "secret-capybara-toilet"):
        from capture_water import bake_water, remove_depth_bridges
        from repair_dream_house import repair_surface
        if panorama is None:
            panorama = source.with_name(source.stem.removesuffix('_texture_mesh') + '_pano.png')
        indices = remove_depth_bridges(pos, indices)
        pos, normals, uv, indices, atlas = repair_surface(
            pos, normals, uv, indices, atlas, soften_distant_sky=False)
        capture = pos
        if world == "secret-capybara-toilet":
            from garden_koi import clean_pond_mesh
            pos, _ = clean_pond_mesh(capture, indices)
            from mesh_course_surface import REGISTRATION
            scale, *offset = REGISTRATION[world]
            pos = (pos * scale + np.asarray(offset, dtype='<f4'))
            from garden_pond_panorama import fit_walking_heights
            fit_walking_heights(folder, pos, indices)
        if world == "secret-capybara-toilet":
            from garden_floor import GardenFloor
            from garden_banks import build_banks, water_outline, write_shore_stones
            from import_world_horizons import sphere
            outline = water_outline()
            ground = GardenFloor(folder, outline, pos[indices])
            ground.write_mesh(folder, panorama, doc, primitive)
            write_shore_stones(folder, ground, panorama, doc, primitive)
            build_banks(folder, ground.level, outline, panorama, ground)
            with Image.open(panorama) as photo:
                sphere(folder/'sky.glb', photo.convert('RGB'), lossless=True)
            bake_water(folder, panorama)
            # Retire the previously generated partial scan triangles. The bed,
            # bank and shoreline now form a single continuous sampled surface.
            (folder/'outer-bank.glb').unlink(missing_ok=True)
            for prefix, count in (('panorama',4),('tile',16)):
                for page in range(count):
                    (folder/f'{prefix}-{page}.glb').unlink(missing_ok=True)
            return
        if world == "tung-tung-tung":
            from villa_courtyard import build_courtyard
            from import_world_horizons import sphere
            build_courtyard(folder, pos, indices, uv, atlas, panorama, doc, primitive)
            with Image.open(panorama) as photo:
                from villa_pavilion import woodland_backfill
                from villa_hillside import forest_paint
                from villa_pond_trees import distant_woods
                sky = distant_woods(woodland_backfill(forest_paint(photo.convert('RGB'))))
                sphere(folder/'sky.glb', sky, lossless=True)
            bake_water(folder, panorama)
            for prefix, count in (('panorama',4),('tile',16)):
                for page in range(count):
                    (folder/f'{prefix}-{page}.glb').unlink(missing_ok=True)
            return
    regions = np.floor(uv[indices].mean(axis=1) * 4).astype(int).clip(0, 3)
    page = regions[:, 1] * 4 + regions[:, 0]
    # A cleaned valley can leave entire atlas pages empty. Split the busiest
    # remaining page along U to keep all sixteen headset uploads useful.
    if world != "strawberlina":
        for empty in np.flatnonzero(np.bincount(page, minlength=16) == 0):
            group = np.flatnonzero(page == np.bincount(page).argmax())
            order = np.argsort(uv[indices[group], 0].mean(axis=1))
            page[group[order[len(order)//2:]]] = empty
    total = 0
    for tile in range(16):
        triangles = indices[page == tile]
        ids, remap = np.unique(triangles.ravel(), return_inverse=True)
        pixels = uv[ids].astype('f8') * atlas.size
        # Each whole triangle belongs to one page. Extend that page past the
        # nominal tile boundary to preserve texture samples on crossing faces.
        lo = np.maximum(0, np.floor(pixels.min(axis=0)).astype(int) - 8)
        hi = np.minimum(atlas.size, np.ceil(pixels.max(axis=0)).astype(int) + 8)
        if world == "ballerina-capuccina" and max(hi-lo) > 4096:
            raise ValueError(f"Foyer atlas page {tile} exceeds the headset texture budget: {hi-lo}")
        tile_uv = ((pixels - lo) / (hi - lo)).astype('<f4')
        png = io.BytesIO()
        atlas.crop((*lo, *hi)).save(png, 'PNG', compress_level=3)
        write_textured_mesh(folder / f'tile-{tile}.glb', doc, primitive,
                            pos[ids], normals[ids], tile_uv, remap, png.getvalue())
        total += len(triangles)
    assert total == len(indices)
    if world == "niu-lai":
        from valley_highlands import finish_highlands
        finish_highlands(folder, panorama)
    print(f'Packed {total:,} triangles and full-resolution texture samples across 16 GLBs.')


def write_textured_mesh(path, doc, primitive, positions, normals, coords, indices, png, wrap_s=33071, opacity=None, colors=None):
    from import_world_models import write_glb
    payload = bytearray()
    views, accessors = [], []

    def append(blob, target=None):
        payload.extend(bytes(-len(payload) % 4))
        record = {'buffer': 0, 'byteOffset': len(payload), 'byteLength': len(blob)}
        if target:
            record['target'] = target
        views.append(record)
        payload.extend(blob)
        return len(views) - 1

    for values, kind in [(positions, 'VEC3'), (normals, 'VEC3'), (coords, 'VEC2')]:
        accessors.append({'bufferView': append(values.tobytes(), 34962), 'componentType': 5126,
                          'count': len(values), 'type': kind})
    accessors[0].update(min=positions.min(axis=0).tolist(), max=positions.max(axis=0).tolist())
    accessors.append({'bufferView': append(indices.astype('<u4').tobytes(), 34963),
                      'componentType': 5125, 'count': indices.size, 'type': 'SCALAR'})
    result = {'asset': {'version': '2.0'}, 'scene': 0, 'scenes': [{'nodes': [0]}],
              'nodes': [{'mesh': 0}], 'meshes': [{'primitives': [dict(primitive, attributes={
                  'POSITION': 0, 'NORMAL': 1, 'TEXCOORD_0': 2}, indices=3)]}],
              'materials': doc['materials'], 'extensionsUsed': doc['extensionsUsed'],
              'samplers': [dict(doc['samplers'][0], wrapS=wrap_s, wrapT=33071)],
              'textures': [{'source': 0, 'sampler': 0}],
              'images': [{'mimeType': 'image/png', 'bufferView': append(png)}],
              'bufferViews': views, 'accessors': accessors}
    if opacity is not None:
        import numpy as np
        from copy import deepcopy
        rgba = np.ones((len(positions), 4), dtype='u1') * 255
        rgba[:, 3] = np.rint(255*opacity).astype('u1')
        accessors.append({'bufferView': append(rgba.tobytes(), 34962), 'componentType': 5121,
                          'normalized': True, 'count': len(positions), 'type': 'VEC4'})
        result['meshes'][0]['primitives'][0]['attributes']['COLOR_0'] = len(accessors)-1
        result['materials'] = deepcopy(result['materials'])
        result['materials'][0]['alphaMode'] = 'BLEND'
    if colors is not None:
        assert opacity is None and colors.shape == (len(positions), 3)
        accessors.append({'bufferView': append(colors.astype('<f4').tobytes(), 34962), 'componentType': 5126,
                          'count': len(positions), 'type': 'VEC3'})
        result['meshes'][0]['primitives'][0]['attributes']['COLOR_0'] = len(accessors)-1
    write_glb(path, result, payload)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('--world', choices=MESH_FOLDERS, default="strawberlina")
    parser.add_argument('--panorama', type=Path)
    args = parser.parse_args()
    export(args.source, args.world, args.panorama)
