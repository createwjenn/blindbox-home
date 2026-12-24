"""Render Niu's in-game shelf mesh and a miniature pasture for the valley reward.

Run after build_niu.py with Blender's bpy, NumPy and a Cycles CPU device.
The gallery frame keeps its original mounting geometry.
"""
import json
import math
import random
import struct

import bpy
from mathutils import Vector
from import_world_models import ASSETS, write_glb

ART = ASSETS.parent/'res/drawable-nodpi'
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
scene.render.engine = 'CYCLES'
scene.cycles.device = 'CPU'
scene.cycles.samples = 12
scene.cycles.max_bounces = 4
scene.cycles.use_denoising = True
scene.view_settings.view_transform = 'AgX'
scene.view_settings.look = 'AgX - Medium High Contrast'
scene.world = bpy.data.worlds.new("Daylight")
scene.world.color = (.55,.70,.92)
scene.render.resolution_percentage = 100
bpy.ops.import_scene.gltf(filepath=str(ASSETS/'figures/niu-lai.glb'))
hero = next(ob for ob in scene.objects if ob.type == 'MESH')
for material in hero.data.materials:
    shader = material.node_tree.nodes.get('Principled BSDF')
    shader.inputs['Emission Strength'].default_value = .1
# Catch a thin line of light at voxel edges in the high resolution renders.
bevel = hero.modifiers.new("Portrait edge light",'BEVEL')
bevel.width = .0015
bevel.segments = 2
bevel.use_clamp_overlap = False
bevel.limit_method = 'ANGLE'
bpy.ops.object.camera_add()
camera = scene.camera = bpy.context.object
camera.data.type = 'ORTHO'


def aim(obj, target):
    obj.rotation_euler = (Vector(target)-obj.location).to_track_quat('-Z','Y').to_euler()


def area(position, energy, size, tone):
    bpy.ops.object.light_add(type='AREA',location=position)
    ob = bpy.context.object
    ob.data.energy, ob.data.size, ob.data.color = energy, size, tone
    aim(ob,(0,0,.5))


area((-2,-3,4.5),245,3,(1,.86,.69))
area((3,-2,2.5),90,3,(.77,.89,1))
area((0,2,3),255,2,(1,.82,.49))


def render(path,width,height,scale,center,transparent):
    camera.location = (0,-8,center+1.40)
    aim(camera,(0,0,center))
    camera.data.ortho_scale = scale
    scene.render.resolution_x = width
    scene.render.resolution_y = height
    scene.render.film_transparent = transparent
    settings = scene.render.image_settings
    settings.file_format = 'PNG' if transparent else 'JPEG'
    settings.color_mode = 'RGBA' if transparent else 'RGB'
    settings.quality = 96
    scene.render.filepath = str(path)
    bpy.ops.render.render(write_still=True)


hero.rotation_mode = 'XYZ'
hero.rotation_euler.z = math.radians(-13)
render(ART/'world_portrait_niu_lai.png',512,512,1.17,.49,True)

# A new scene built from the same block vocabulary as the playable character.
materials = {}
def box(x,y,z,w,d,h,color,glow=0):
    if color not in materials:
        m = bpy.data.materials.new(color)
        if not m.use_nodes:
            m.use_nodes = True
        p = m.node_tree.nodes.get('Principled BSDF')
        rgb = [((n/255+.055)/1.055)**2.4 for n in bytes.fromhex(color)]+[1]
        p.inputs['Base Color'].default_value = rgb
        p.inputs['Roughness'].default_value = .88
        p.inputs['Emission Color'].default_value = rgb
        p.inputs['Emission Strength'].default_value = glow
        materials[color] = m
    coords = [(x+a*w/2,y+b*d/2,z+c*h/2) for c in (-1,1) for a,b in ((-1,-1),(1,-1),(1,1),(-1,1))]
    mesh = bpy.data.meshes.new('Voxel')
    mesh.from_pydata(coords,[],[(3,2,1,0),(4,5,6,7),(0,1,5,4),(1,2,6,5),(2,3,7,6),(3,0,4,7)])
    mesh.materials.append(materials[color])
    scene.collection.objects.link(bpy.data.objects.new('Pasture',mesh))


hero.rotation_euler.z = math.radians(16)
rng = random.Random(117)
box(0,8,1,12,.1,6,'76C5F5',.98)
for x,z in [(-.54,.42),(.48,.33),(-.1,.14)]:
    box(x,6.4,z,.52,.08,.07,'FFFAEC',1.45)
    box(x-.04,6.4,z+.06,.23,.08,.07,'FFFAEC',1.45)
for row in range(2):
    for k in range(-12,13):
        x = k*.13
        h = (.55 if row else .78)+.22*math.sin(5*x+row*2)+rng.uniform(-.09,.09)
        box(x,4.6-row,-.18+h/2,.131,.65,h,'467D88' if row else '769DB2',.42)
        box(x,4.6-row,h-.18,.132,.66,.11,'92BA77' if row else 'C8E6EC',.44)
box(0,1.95,-.30,5,2.8,.18,'4BBCCF',.18)
for k in range(20):
    box(rng.uniform(-1,1),rng.uniform(1.,3),-.205,rng.uniform(.08,.37),.036,.01,'94E4D8',.32)
for k in range(-9,10):
    for j in range(-18,5):
        z = -.105 if j>=3 else 0
        box(k*.16,j*.19,z-.14,.161,.191,.28,rng.choice(['87AE46','A1C453','97BE4F','94B94E']))
for x,y,scale in [(-.59,.85,1.12),(.68,1.25,1.48),(-.49,2.25,.78),(.48,2.6,.69)]:
    box(x,y,.24,.12,.12,1.,'89532B')
    for j,c in enumerate(['25624F','338363','56A15B','81B959']):
        size = (.55-.10*j)*scale
        box(x,y,(.42+.20*j)*scale,size,size,.25*scale,c,.10)
for k in range(88):
    x,y = rng.uniform(-.77,.77), rng.uniform(-2.6,.62)
    if abs(x)<.38 and y>-.64:continue
    z = .13 if abs(x)>.36 else .035
    z *= rng.uniform(.75,1.45)
    box(x,y,z/2,.013,.013,z,'2E7640')
    box(x+.021,y,z*.45,.04,.02,.024,'54A64A')
    c = rng.choice(['F2769E','F99AC4','FFF2CD','FFBC5B'])
    for dx,dz in [(0,1),(-1,0),(1,0),(0,-1)]:
        box(x+.037*dx,y,z+.037*dz,.04,.037,.04,c,.14)
    box(x,y-.009,z,.039,.045,.04,'FFCD3B')
painting = ART/'painting_niu_lai.jpg'
render(painting,941,1672,2.19,.59,False)

frame = ASSETS/'furniture/painting_niu_lai.glb'
data = frame.read_bytes()
n, = struct.unpack_from('<I',data,12)
doc = json.loads(data[20:20+n])
art_view = doc['images'][0]['bufferView']
binary = bytearray()
for i,v in enumerate(doc['bufferViews']):
    start = 28+n+v.get('byteOffset',0)
    chunk = painting.read_bytes() if i == art_view else data[start:start+v['byteLength']]
    binary.extend(bytes(-len(binary)%4))
    v.update(byteOffset=len(binary),byteLength=len(chunk))
    binary.extend(chunk)
write_glb(frame,doc,binary)
