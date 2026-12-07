"""Finish Niu Lai's imported valley pages with an open sky and solid pasture ledges."""
import io
import json
import struct
from pathlib import Path

import numpy as np
from PIL import Image
from scipy import ndimage

from import_world_models import write_glb
from villa_hillside import Geometry


def read_mesh(path):
    raw = path.read_bytes()
    size = struct.unpack_from('<I', raw, 12)[0]
    doc = json.loads(raw[20:20 + size])
    binary = memoryview(raw)[28 + size:]
    views = [binary[v.get('byteOffset', 0):v.get('byteOffset', 0) + v['byteLength']]
             for v in doc['bufferViews']]
    return doc, views


def save_mesh(path, doc, views):
    binary = bytearray()
    for entry, view in zip(doc['bufferViews'], views):
        binary.extend(bytes(-len(binary) % 4))
        entry.update(byteOffset=len(binary), byteLength=len(view))
        binary.extend(view)
    write_glb(path, doc, binary)


def remove_canopy(path):
    doc, views = read_mesh(path)
    mesh = doc['meshes'][0]
    kept = []
    removed = 0
    texture_cache = {}
    for part in mesh['primitives']:
        position = doc['accessors'][part['attributes']['POSITION']]
        vertices = np.frombuffer(views[position['bufferView']], '<f4').reshape(-1, 3)
        index = doc['accessors'][part['indices']]
        faces = np.frombuffer(views[index['bufferView']], '<u4').reshape(-1, 3)
        x, y, z = vertices.T
        # The photographed oak surrounds the capture pole. Its reconstructed underside
        # folds into long triangles at grazing angles, including on atlas-only pages.
        crown = (np.hypot(x - .42, z - .55) < 2.12) & (y > .71)
        trunk = (x > .12) & (x < .76) & (z > .29) & (z < .85) & (y > -.17)
        sky = np.arctan2(y, np.hypot(x, z)) > np.deg2rad(38.)
        # The sides of these two scanned crowns have sky painted onto the leaves.
        # Their replacements have full view-independent foliage and bark on all sides.
        left_oak = (abs(x + 5.06) < 1.23) & (abs(z - 3.53) < .98) & (y > .33)
        right_oak = (abs(x + .14) < 1.10) & (abs(z + 4.10) < .91) & (y > .23)
        discard = (crown | trunk | sky | left_oak | right_oak)[faces].any(axis=1)
        # Sky pixels also got baked into more distant tree cards. Those cards
        # rise above the skyline when seen from the lake instead of the capture pole.
        elevated = np.flatnonzero(~discard & (y[faces].min(axis=1) > .18))
        if len(elevated):
            material = doc['materials'][part.get('material', 0)]
            texture = material['pbrMetallicRoughness']['baseColorTexture']['index']
            source = doc['textures'][texture]['source']
            if source not in texture_cache:
                im = Image.open(io.BytesIO(views[doc['images'][source]['bufferView']])).convert('RGB')
                im.thumbnail((2048, 2048))
                texture_cache[source] = np.asarray(im).astype('i2')
            image = texture_cache[source]
            uv_access = doc['accessors'][part['attributes']['TEXCOORD_0']]
            texcoords = np.frombuffer(views[uv_access['bufferView']], '<f4').reshape(-1, 2)
            uv = texcoords[faces[elevated]]
            votes = np.zeros(len(uv), 'u1')
            for weights in ((1,1,1),(4,1,1),(1,4,1),(1,1,4)):
                sample = np.average(uv, axis=1, weights=weights)
                px, py = (sample * image.shape[:2][::-1]).astype(int).T
                r,g,b = image[py.clip(0,image.shape[0]-1),px.clip(0,image.shape[1]-1)].T
                votes += (b > g + 15) & (b > r + 27) & (b > 87)
            discard[elevated[votes >= 2]] = True
        nz, nx = PASTURE_LEVELS.shape
        # Cut the full reconstructed column, including the floating scraps above
        # the measured ground. The new caps and the grove supply its visible top.
        on_bank = (x >= -.26) & (x < -.26+nx*.47) & (z >= 2.07) & (z < 2.07+nz*.42)
        discard |= on_bank[faces].any(axis=1)
        removed += discard.sum()
        if discard.all():
            continue
        kept.append(part)
        if discard.any():
            indices = faces[~discard].ravel()
            views[index['bufferView']] = indices.tobytes()
            index['count'] = len(indices)
    if removed:
        if not kept:
            raise ValueError(f'Empty terrain page {path}')
        mesh['primitives'] = kept
        save_mesh(path, doc, views)
    return removed


def paint_sky(path):
    doc, views = read_mesh(path)
    if doc['asset'].get('generator') == 'Open valley daylight':
        return
    view = doc['images'][0]['bufferView']
    old = np.array(Image.open(io.BytesIO(views[view])).convert('RGB'))
    height, width = old.shape[:2]
    u = (np.arange(width) + .5) / width
    # Restore the far hillside hidden behind the original near trunk on the horizon shell.
    # Use the same contiguous bank at the opposite end of the panorama's wrap.
    trunk = np.clip(np.minimum((u - .080) / .014, (.231 - u) / .018), 0, 1)
    rows = (np.arange(height) + .5) / height
    blend = trunk[None, :] * np.clip((.71 - rows[:, None]) / .045, 0, 1)
    far = old[:, ((u + .738) % 1 * width).astype(int)]
    base = (old + (far.astype('f4') - old) * blend[:, :, None]).astype('u1')
    # Follow the terrain pixels in the existing registered horizon, where open sky is
    # cool blue or bright cloud. Keep tree crowns, crags, and the waterfall silhouette.
    sample = np.asarray(Image.fromarray(base).resize((1152, 576))).astype(int)
    r, g, b = sample.transpose(2, 0, 1)
    is_land = ~(((b > r + 9) & (b > g + 3)) | ((r > 179) & (g > 181) & (b > 182)))
    # Cloud undersides in the old panorama can be grey-lilac. Use the green
    # or warm ridge colour in wooded sectors so a cloud never becomes a hill.
    wooded = (np.arange(1152)/1152 < .428) | (np.arange(1152)/1152 > .563)
    is_land[:,wooded] &= ((g > b*1.035) | (r > b+6))[:,wooded]
    is_land = ndimage.binary_opening(is_land, structure=np.ones((6,1), bool))
    is_land[:int(.286 * 576)] = False
    is_land[int(.475 * 576):] = True
    is_land = ndimage.median_filter(is_land.astype('u1'), 3)
    ridge = np.argmax(is_land, axis=0) / 576
    # One narrow vertical streak survives the source exposure above the fall.
    # Bridge it between the two adjacent slopes at their measured heights.
    columns = np.arange(len(ridge)) / len(ridge)
    streak = (columns > .4645) & (columns < .4690)
    ridge[streak] = np.interp(columns[streak], columns[~streak], ridge[~streak])
    skyline = np.interp(u, (np.arange(1152) + .5) / 1152, ridge, period=1.)
    lon = (u - .5) * 2 * np.pi
    dx, dz = -np.cos(lon), -np.sin(lon)
    rng = np.random.default_rng(340)
    # Horizontal cloud banks made of adjoining volumes. Ray/box intersections give
    # each an angular silhouette and distinguish the sunlit sides from its underside.
    clouds = []
    for angle in np.linspace(-np.pi, np.pi, 15, endpoint=False) + rng.uniform(-.09, .09, 15):
        distance = rng.uniform(10, 31)
        cx, cz = np.cos(angle)*distance, np.sin(angle)*distance
        for j in range(rng.integers(2, 5)):
            width_x, width_z = rng.uniform(.60, 1.55, 2)
            x, z = cx + j*.69, cz + rng.uniform(-.48, .48)
            low = 5.2 + rng.uniform(-.19, .22)
            clouds.append((x-width_x, x+width_x, low, low+rng.uniform(.25, .66), z-width_z, z+width_z))
    sun = np.array([-.069, .368, -.927])
    sun /= np.linalg.norm(sun)
    for start in range(0, int(height*.48)+1, 32):
        v = rows[start:start+32, None]
        el = (.5-v)*np.pi
        x, y, z = np.cos(el)*dx, np.sin(el), np.cos(el)*dz
        t = np.maximum(y, 0)**.69
        rgb = (np.array([193,221,239]) + t[:,:,None]*np.array([-123,-85,-35]))
        rgb = np.broadcast_to(rgb, (*x.shape, 3)).copy()
        dot = np.clip(x*sun[0] + y*sun[1] + z*sun[2], -1, 1)
        angle = np.arccos(dot)
        glow = .41*np.exp(-(angle/.095)**2) + .57*np.exp(-(angle/.016)**4)
        rgb += (np.array([255,248,217]) - rgb)*glow[:,:,None]
        depth = np.full(x.shape, np.inf)
        for xmin,xmax,ymin,ymax,zmin,zmax in clouds:
            xa, xb = xmin/x, xmax/x
            za, zb = zmin/z, zmax/z
            near_x, near_z = np.minimum(xa,xb), np.minimum(za,zb)
            near_y = ymin/y
            near = np.maximum(np.maximum(near_x, near_z), near_y)
            hit = (near > 0) & (near < depth) & (near < np.minimum(np.minimum(np.maximum(xa,xb),np.maximum(za,zb)),ymax/y))
            if hit.any():
                shade = np.where(near==near_y, .89, np.where(near==near_x, .96, 1.))
                rgb[hit] = np.array([244,248,252])*shade[hit,None]
                depth[hit] = near[hit]
        a = np.clip((skyline[None,:] - v)*height / 3. + .6, 0, 1)
        base[start:start+len(v)] = rgb*a[:,:,None] + base[start:start+len(v)]*(1-a[:,:,None])
    out = io.BytesIO()
    Image.fromarray(base).save(out, 'PNG')
    views[view] = out.getvalue()
    doc['asset']['generator'] = 'Open valley daylight'
    doc['samplers'][0]['wrapS'] = 10497
    save_mesh(path, doc, views)


def textures():
    rng = np.random.default_rng(511)
    colors = dict(turf=(111,145,54), earth=(119,82,51), rock=(133,133,119),
                  leaves=(64,102,37), leaflight=(81,119,44), bark=(98,70,41),
                  charcoal=(52,49,45), ivory=(230,220,192), copper=(159,89,50),
                  oat=(188,153,105), muzzle=(186,140,121), horn=(209,193,155), eye=(36,30,26))
    result = {}
    for name, color in colors.items():
        terrain = name in ('turf','earth','rock','leaves','leaflight','bark')
        n = 32 if terrain else 16
        detail = np.repeat(np.repeat(rng.normal(0, 1, (n//2,n//2)),2,axis=0),2,axis=1)
        detail += rng.normal(0, .7, (n,n))
        rgb = np.clip(color + detail[:,:,None] * (10 if terrain else 3.2), 0, 255)
        if name in ('leaves', 'leaflight'):
            clustered = np.repeat(np.repeat(rng.normal(0,1,(8,8)),4,0),4,1)
            rgb += clustered[:,:,None] * [9,13,5]
            for _ in range(54):
                x,z = rng.integers(0,29,2)
                rgb[z:z+2,x:x+3] += [13,18,5]
        if name == 'bark':
            rgb += rng.normal(0,9,(1,n,1))
        if name == 'earth':
            fringe = rng.integers(3,7,n)
            mask = np.arange(n)[:,None] < fringe
            rgb[mask] = np.array(colors['turf']) + detail[mask,None] * 10
        result[name] = Image.fromarray(rgb.clip(0,255).astype('u1')).resize((256,256), Image.Resampling.NEAREST)
    return result


def box(model, transform, center, size, material, top=None):
    half = np.asarray(size)*.5
    corners = np.array([[-1,-1,-1],[1,-1,-1],[1,-1,1],[-1,-1,1],
                        [-1,1,-1],[1,1,-1],[1,1,1],[-1,1,1]]) * half + center
    p = transform(corners)
    for ids, light, mat in [([0,1,5,4],.90,material),([2,3,7,6],.94,material),
                            ([3,0,4,7],.85,material),([1,2,6,5],.98,material),
                            ([4,5,6,7],1.,top or material),([3,2,1,0],.78,material)]:
        model.quad(mat, p[ids][::-1], uv=[(0,0),(1,0),(1,1),(0,1)], light=light)


def cow(model, at, yaw, size, coat, patches, grazing):
    angle = np.deg2rad(yaw)
    matrix = np.array([[np.cos(angle),0,np.sin(angle)],[0,1,0],[-np.sin(angle),0,np.cos(angle)]])
    def transform(p):
        return (p @ matrix)*size + at
    def part(center, dims, paint):
        box(model, transform, center, dims, paint)
    for x in (-.29,.29):
        for z in (-.145,.145):
            shift = .035 if x*z>0 else -.025
            part((x+shift,.18,z),(.13,.36,.13),coat)
            part((x+shift,.035,z),(.137,.07,.135),'charcoal')
    part((0,.45,0),(.87,.37,.46),coat)
    for side in (-1,1):
        for x,y,w,h in [(-.27,.46,.18,.22),(-.13,.51,.14,.14),(.19,.39,.17,.17)]:
            part((x,y,side*.229),(w,h,.012),patches)
    part((-.43,.41,.055),(.056,.35,.059),coat)
    part((-.44,.235,.055),(.076,.107,.078),'charcoal')
    neck_y = .44 if grazing else .63
    pitch = np.deg2rad(35 if grazing else 4)
    rot = np.array([[np.cos(pitch),-np.sin(pitch),0],[np.sin(pitch),np.cos(pitch),0],[0,0,1]])
    def head(center,dims,mat):
        box(model, lambda p: transform((p @ rot)+[.36,neck_y,0]), center,dims,mat)
    head((.12,0,0),(.35,.32,.34),coat)
    head((.285,-.072,0),(.14,.15,.31),'muzzle')
    head((.219,.063,0),(.118,.14,.343),patches)
    for side in (-1,1):
        head((.02,.075,side*.207),(.14,.07,.125),coat)
        head((.038,.184,side*.134),(.065,.068,.065),'horn')
        head((.04,.22,side*.154),(.048,.053,.052),'horn')
        head((.221,.018,side*.177),(.041,.046,.014),'eye')
        head((.356,-.052,side*.075),(.01,.035,.037),'charcoal')


# Grass-cap heights surveyed in the original mesh on the sunlit bank. Shared
# cell edges keep the silhouette solid even when seen from below at the lake.
PASTURE_LEVELS = np.array([
    [.00,.00,.00,.00,.00,.15,.30,.45,.60, .60,.75,.75,.90],
    [.15,.15,.15,.15,.15,.30,.45,.60,.75, .90,1.05,1.20,1.35],
    [.30,.30,.30,.30,.45,.75,.90,1.05,1.20, 1.35,1.50,1.50,1.80],
    [.60,.45,.45,.45,.60,.90,1.20,1.35,1.50, 1.65,1.80,1.95,2.10],
    [.90,.75,.60,.60,.75,1.05,1.35,1.50,1.65, 1.80,1.95,2.10,2.40],
    [1.20,1.05,.90,.90,1.05,1.35,1.65,1.80,1.95, 2.10,2.10,2.25,2.55],
    [1.50,1.50,1.35,1.20,1.35,1.50,1.80,2.10,2.25, 2.25,2.40,2.55,2.70],
    [1.80,1.80,1.65,1.65,1.80,1.95,2.10,2.40,2.40, 2.40,2.55,2.70,2.85],
    [1.95,2.10,2.10,2.10,1.95,2.10,2.40,2.55,2.70, 2.70,2.85,3.00,3.00],
    [2.25,2.40,2.40,2.25,2.25,2.40,2.55,2.70,2.85, 3.00,3.15,3.15,3.30],
])


def connect_lake_ridge(model, folder):
    """Carry the stone shelf past its last scanned face into the wooded bank."""
    from valley_course import LAKE_LEVEL
    # Shore survey in stage coordinates. The toe stays outside the swimming course
    # and inside the lake mesh, with both ends returning underneath existing land.
    xs = np.linspace(-25.1, -6.65, 42)
    station = [-25.1,-22,-18,-15,-12,-10,-8.4,-7.4,-6.65]
    toe = np.interp(xs, station, [6.70,5.72,4.35,3.03,2.35,1.72,1.60,2.48,3.02])
    toe += .12*np.sin(xs*1.7) + .07*np.sin(xs*3.8)
    navigation = json.loads((folder/'navigation.json').read_text())
    nodes = (np.array([n[:2] for n in navigation['nodes']])+.5)*navigation['cell']
    for i, x in enumerate(xs):
        nearby = nodes[np.abs(nodes[:,0]-x) <= (xs[1]-xs[0])+.06, 1]
        if len(nearby):
            toe[i] = max(toe[i], nearby.max()+.25)
    offsets = np.array([0,.31,.72,1.25,1.95,2.85,3.95,5.25,6.8,8.8])
    cap = np.interp(xs, station, [-1.82,-1.56,-1.39,-1.56,-1.48,-1.69,-1.62,-1.34,-1.00])
    nx, rows = len(xs)-1, len(offsets)-1
    height = np.empty((rows,nx))
    for j in range(rows):
        bank = .10*np.sin(xs[:-1]*1.1+j*.39) + .06*np.sin(xs[:-1]*2.17-j*.6)
        rise = [-.37,-.08,.24,.43,.76,1.06,1.49,1.94,2.43][j]
        rise += .095*np.sin(xs[:-1]*.68+j*.82) + .085*np.cos(xs[:-1]*.38-j*1.12)
        height[j] = np.round((cap[:-1]+rise+bank)/.15)*.15
    def point(i,j,y):
        return (xs[i],y,toe[i]+offsets[j])
    def soil_wall(a,b,low,high,rock):
        # Split the riser at the damp stone band. Tile vertically on taller banks.
        levels = np.unique([low, np.clip(LAKE_LEVEL+.23,low,high), high])
        for bottom,top in zip(levels[:-1],levels[1:]):
            material = 'rock' if rock or top <= LAKE_LEVEL+.23 else 'earth'
            u = np.hypot(a[0]-b[0],a[2]-b[2])/.46
            v = (top-bottom)/.46
            model.quad(material,[(a[0],bottom,a[2]),(b[0],bottom,b[2]),
                                 (b[0],top,b[2]),(a[0],top,a[2])],
                       uv=[(0,v),(u,v),(u,0),(0,0)],light=.86 if material=='rock' else .92)
    for j in range(rows):
        for i in range(nx):
            y = height[j,i]
            corners = [point(i,j,y),point(i,j+1,y),point(i+1,j+1,y),point(i+1,j,y)]
            exposed = j==0 and (i>=nx-8 or (i//3)%4==0)
            u,v = (xs[i+1]-xs[i])/.5, (offsets[j+1]-offsets[j])/.5
            model.quad('rock' if exposed else 'turf',corners,
                       uv=[(0,0),(0,v),(u,v),(u,0)],light=.95+.035*np.sin(i*.72+j*.28))
            if j == 0:
                # A submerged batter meets the feathered edge of the water mesh,
                # including where the existing walkable rock juts into the cove.
                front = min(y,LAKE_LEVEL+.025)
                a,b=corners[0],corners[-1]
                model.quad('rock',[(a[0],LAKE_LEVEL-.24,a[2]-.85),(a[0],front,a[2]),
                                   (b[0],front,b[2]),(b[0],LAKE_LEVEL-.24,b[2]-.85)],light=.80)
            for edge,(di,dj) in enumerate([(-1,0),(0,1),(1,0),(0,-1)]):
                ii,jj=i+di,j+dj
                lower=height[jj,ii] if 0<=ii<nx and 0<=jj<rows else LAKE_LEVEL-.39
                if lower < y:
                    soil_wall(corners[(edge+1)%4],corners[edge],lower,y,exposed)
    return xs,toe,offsets,height


def ridge_grove(model, ridge):
    xs,toe,offsets,heights=ridge
    for i,j,s in [(5,7,.93),(9,6,.78),(13,8,1.03),(17,6,.83),(21,8,1.12),
                  (24,6,.90),(28,7,.98),(33,7,.81),(37,8,1.08)]:
        center=np.array([(xs[i]+xs[i+1])*.5,heights[j,i],
                         (toe[i]+toe[i+1]+offsets[j]+offsets[j+1])*.5])
        def place(p):
            return p*s+center
        box(model,place,(0,.68,0),(.30,1.42,.32),'bark')
        for pos,size,mat in [
                ((-.11,1.22,.05),(1.12,.52,.91),'leaves'),
                ((.41,1.41,-.16),(.67,.54,.86),'leaves'),
                ((-.33,1.51,-.19),(.75,.53,.78),'leaflight'),
                ((.02,1.70,.07),(.85,.46,.79),'leaflight')]:
            box(model,place,pos,size,mat)


def build_pastures(folder):
    model = Geometry()
    rng = np.random.default_rng(226)
    for iz, row in enumerate(PASTURE_LEVELS):
        for ix, top in enumerate(row):
            x, z = -.26+(ix+.5)*.47, 2.07+(iz+.5)*.42
            floor = min(PASTURE_LEVELS[max(0,iz-1):iz+2,max(0,ix-1):ix+2].min()-.06, top-.17)
            if ix in (0,len(row)-1) or iz in (0,len(PASTURE_LEVELS)-1):
                floor -= .43
            # Top and exposed risers only. Coincident internal faces would flicker.
            x0,x1,z0,z1 = x-.235,x+.235,z-.21,z+.21
            corners = [(x0,z0),(x0,z1),(x1,z1),(x1,z0)]
            model.quad('turf',[(px,top,pz) for px,pz in corners],light=rng.uniform(.91,1))
            for edge,(dx,dz) in enumerate([(-1,0),(0,1),(1,0),(0,-1)]):
                nx,nz=ix+dx,iz+dz
                low=PASTURE_LEVELS[nz,nx] if 0<=nx<len(row) and 0<=nz<len(PASTURE_LEVELS) else floor
                if low >= top:
                    continue
                a,b=corners[edge],corners[(edge+1)%4]
                model.quad('earth',[(b[0],low,b[1]),(a[0],low,a[1]),(a[0],top,a[1]),(b[0],top,b[1])],
                           light=.92 if dx else .85)
    # Centres surveyed on dry terraces on both sides of the lake, outside the walk graph.
    # The top is just proud of the sloped scan. Each cow stands on its own level grass cap.
    sites = [(1.76,.86,3.96, 126,.62,'copper','ivory',True),
             (.06,.38,2.76,-98,.41,'ivory','copper',False),
             (-5.54,.17,2.84, -55,.67,'charcoal','ivory',False),
             (-4.68,.60,-3.84, 62,.62,'ivory','charcoal',True),
             (-1.34,.05,-3.86, 8,.59,'charcoal','ivory',False),
             (1.73,-.16,-2.20, -12,.50,'oat','ivory',True)]
    cattle = []
    for i,(x,y,z,yaw,s,coat,patch,grazing) in enumerate(sites):
        identity = np.asarray
        toward = 1 if z>0 else -1
        for j, (ox,oz,w,d,drop) in enumerate([(0,0,1.02,.82,0),(.69,.10,.38,.61,.12),
                                             (-.54,-.16,.48,.49,.18),(.12,-.52,.61,.37,.26)]):
            if i in (0,1) and j in (1,3):
                continue  # the surrounding terraces already provide these risers
            h = .48 + .07*(j%2)
            box(model,identity,(x+ox,y-drop-h/2,z+oz*toward),(w,h,d),
                'rock' if j==2 and i%2 else 'earth','turf')
        name = f'pasture-cow-{i+1}'
        animal = Geometry()
        cow(animal,np.zeros(3),0,s,coat,patch,grazing)
        animal.save(folder/(name+'.glb'),textures())
        if name == 'pasture-cow-6':
            # This grazer uses the existing dry lake bank beside the opening trail.
            x,y,z,yaw = -7.50,-1.60,1.32,-70
        cattle.append(dict(asset=name,x=x,y=y,z=z,yaw=-yaw,afloat=False))
    for x,y,z,scale in [(-5.10,-.03,3.76,1.05),(-.06,-.14,-4.55,.98),
                        (3.14,2.55,5.47,1.0),(5.23,2.55,4.93,.80),(.59,2.25,6.04,.86)]:
        def place(points):
            return points*scale + [x,y,z]
        box(model,place,(0,.71,0),(.28,1.58,.33),'bark')
        box(model,place,(-.21,1.16,.04),(.41,.17,.18),'bark')
        for center, dims, mat in [
                ((-.24,1.28,.06),(1.02,.53,.88),'leaves'),
                ((.38,1.37,-.12),(.75,.63,.93),'leaves'),
                ((-.16,1.46,-.32),(.91,.59,.66),'leaves'),
                ((.04,1.68,.01),(1.07,.45,.93),'leaflight'),
                ((-.34,1.77,.06),(.64,.33,.65),'leaflight'),
                ((.23,1.90,-.10),(.52,.23,.51),'leaflight')]:
            box(model,place,center,dims,mat)
    ridge_grove(model, connect_lake_ridge(model, folder))
    model.save(folder/'hills-and-herd.glb', textures())
    from valley_course import LAKE_LEVEL
    for name,x,z,yaw,coat,patch,size in [
            ('piebald',-11.45,-.98,138,'ivory','charcoal',.65),
            ('chestnut',-15.57,-.10,30,'copper','ivory',.70)]:
        animal = Geometry()
        cow(animal,np.array([0.,-.405*size,0.]),0,size,coat,patch,False)
        asset = 'floating-'+name
        animal.save(folder/(asset+'.glb'),textures())
        cattle.append(dict(asset=asset,x=x,y=LAKE_LEVEL,z=z,yaw=yaw,afloat=True))
    (folder/'cattle.json').write_text(json.dumps(cattle,indent=2)+'\n')


def finish_highlands(folder, panorama=None):
    folder = Path(folder)
    pages = sorted(folder.glob('panorama-*.glb')) + sorted(folder.glob('tile-*.glb'))
    assert len(pages) == 20
    removed = sum(remove_canopy(page) for page in pages)
    paint_sky(folder/'sky.glb')
    build_pastures(folder)
    from valley_mountains import build_mountains
    if panorama is None:
        # The standalone finisher also runs on an imported folder. Its horizon
        # contains the registered panorama, including the ground swatches.
        sky, views = read_mesh(folder/'sky.glb')
        panorama = io.BytesIO(bytes(views[sky['images'][0]['bufferView']]))
    build_mountains(folder, panorama)
    print(f'Removed {removed:,} overhead facets and built six hillside cattle.')


if __name__ == '__main__':
    import sys
    finish_highlands(Path(sys.argv[1]), Path(sys.argv[2]) if len(sys.argv)>2 else None)
