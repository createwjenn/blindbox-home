"""Rincon Hill-inspired 3D exterior. Blender coordinates: Z up, NW is -X, bay is +Y.
An art-directed panorama, not a survey from a specific address. All looks share geometry.
Run with Blender Python to replace only exterior nodes in the already-baked loft GLB.
"""
from pathlib import Path
import math, json, struct, copy, random
import bpy
import numpy as np
from PIL import Image, ImageDraw
from mathutils import Vector
ROOT=Path(__file__).resolve().parents[1]

def material(name, color, emission=.55, metallic=0):
    m=bpy.data.materials.new(name);m.use_nodes=True;p=m.node_tree.nodes.get('Principled BSDF')
    rgb=tuple(int(color[i:i+2],16)/255 for i in (0,2,4))
    p.inputs['Base Color'].default_value=(*rgb,1);p.inputs['Roughness'].default_value=.65;p.inputs['Metallic'].default_value=metallic
    p.inputs['Emission Color'].default_value=(*rgb,1);p.inputs['Emission Strength'].default_value=emission
    return m

def textured(name, im, emission=.7):
    m=material(name,'FFFFFF',emission);p=m.node_tree.nodes.get('Principled BSDF')
    path=Path('/tmp')/('sf-'+name.replace(' ','-')+'.png');im.save(path)
    tex=m.node_tree.nodes.new('ShaderNodeTexImage');tex.image=bpy.data.images.load(str(path));tex.image.pack()
    for slot in ['Base Color','Emission Color']:m.node_tree.links.new(tex.outputs['Color'],p.inputs[slot])
    return m

def mesh(name, verts, faces, mat, uvs=None):
    d=bpy.data.meshes.new(name);d.from_pydata(verts,[],faces);d.update();o=bpy.data.objects.new('SF '+name,d);bpy.context.collection.objects.link(o);d.materials.append(mat)
    if uvs:
        uv=d.uv_layers.new()
        for face,coords in zip(d.polygons,uvs):
            for loop,p in zip(face.loop_indices,coords):uv.data[loop].uv=p
    return o

def box(name,x,y,z,w,d,h,mat):
    v=[(x+sx*w/2,y+sy*d/2,z+sz*h/2) for sx,sy,sz in [(-1,-1,-1),(1,-1,-1),(1,1,-1),(-1,1,-1),(-1,-1,1),(1,-1,1),(1,1,1),(-1,1,1)]]
    return mesh(name,v,[(0,3,2,1),(4,5,6,7),(0,1,5,4),(1,2,6,5),(2,3,7,6),(3,0,4,7)],mat,[[(0,0),(w/3,0),(w/3,h/5),(0,h/5)]]*6)

def beam(name,a,b,r,mat,sides=6):
    a,b=Vector(a),Vector(b);axis=(b-a).normalized();u=axis.cross(Vector((0,0,1)))
    if u.length<.01:u=axis.cross(Vector((0,1,0)))
    u.normalize();v=axis.cross(u);verts=[]
    for p in [a,b]:
        verts.extend(tuple(p+r*(u*math.cos(t*math.tau/sides)+v*math.sin(t*math.tau/sides))) for t in range(sides))
    faces=[tuple(range(sides-1,-1,-1)),tuple(range(sides,2*sides))]+[(i,(i+1)%sides,(i+1)%sides+sides,i+sides) for i in range(sides)]
    return mesh(name,verts,faces,mat)

def facade_texture(index):
    rng=random.Random(230+index);im=Image.new('RGB',(256,512),(72+index*9,92+index*8,105+index*6));d=ImageDraw.Draw(im)
    for y in range(0,512,16):
        for x in range(0,256,16):
            c=rng.choice([(112,147,164),(151,174,183),(83,118,140),(192,196,182)])
            d.rectangle((x+2,y+2,x+13,y+13),fill=c)
    return im

from skyline_textures import coast_geometry, water_geometry, water_image

def build_skyline():
    rng=random.Random(91)
    facade=[textured('City facade '+str(i),facade_texture(i)) for i in range(4)]
    roof=material('SF rooftop','81929B');steel=material('SF bridge steel','9CAEB9',.6);cable=material('SF bridge cables','B4C6CC',.75)
    road=material('SF roadway','485661',.4);lamps=material('SF bridge lights','FFE4A3',1)
    land=material('SF island','526E69',.6);shore=material('SF shoreline','798A84');crown=material('SF crown','BACBD0',.8)
    water=textured('SF bay water',water_image(),.85)
    positions, uv, triangles = water_geometry()
    mesh('San Francisco Bay',positions.tolist(),triangles.tolist(),water,uv[triangles].tolist())
    # Large inward-facing sky enclosure: no system-home gaps when looking through either window.
    gradient=np.zeros((512,16,3),np.uint8)
    for i in range(512):gradient[i,:,:]=np.array((81,138,199))*(1-i/511)+np.array((225,235,233))*i/511
    sky=textured('Evening sky',Image.fromarray(gradient),1)
    for i in range(32):
        a,b=i*math.tau/32,(i+1)*math.tau/32
        mesh('Horizon sky',[(96*math.cos(a),96*math.sin(a),-20),(96*math.cos(b),96*math.sin(b),-20),(96*math.cos(b),96*math.sin(b),65),(96*math.cos(a),96*math.sin(a),65)],[(0,1,2,3)],sky,[[(i/32,0),((i+1)/32,0),((i+1)/32,1),(i/32,1)]])
    mesh('Sky cap',[(-100,-100,64),(100,-100,64),(100,100,64),(-100,100,64)],[(3,2,1,0)],sky,[[(0,1),(1,1),(1,1),(0,1)]])
    # Distant Oakland / East Bay ridge and Yerba Buena Island beyond the western bridge spans.
    positions, colors, triangles = coast_geometry()
    hills=mesh('East Bay ridgeline',positions.tolist(),triangles.tolist(),land)
    tint=hills.data.color_attributes.new(name='Coastal vegetation',type='FLOAT_COLOR',domain='POINT')
    tint.data.foreach_set('color',np.column_stack((colors,np.ones(len(colors)))).astype('f4').ravel())
    vertex=land.node_tree.nodes.new('ShaderNodeVertexColor')
    vertex.layer_name=tint.name
    land.node_tree.links.new(vertex.outputs['Color'],land.node_tree.nodes['Principled BSDF'].inputs['Base Color'])
    # Solid city ground and street grid: downtown sits on land, with the bay beyond the waterfront.
    asphalt=material('SF city streets','66727A',.5)
    pavement=material('SF city blocks','93928A',.55)
    box('San Francisco peninsula',-39,-24,-12.1,66,76,.4,asphalt)
    for x in range(-67,-8,6):
        for y in range(-59,12,7):box('City block',x,y,-11.85,5.15,6.1,.12,pavement)
    # Low Rincon Hill and Financial District blocks leave landmark sightlines open.
    for x,y,w,d,top in [(-13,-12,3,3,-1),(-12,-5,3,3,-2),(-13,3,3,3,-3),(-17,14,3,3,-4),(-24,17,3,4,0),(-30,-20,4,4,3),(-35,-11,3,4,5),(-38,3,3,4,2),(-43,17,4,4,3),(-40,25,4,4,1),(-23,-23,3,3,1),(-12,15,3,3,-6)]:
        box('District building',x,y,(-12+top)/2,w,d,top+12,rng.choice(facade));box('Roof',x,y,top+.05,w+.1,d+.1,.10,roof)
    # Salesforce Tower: elliptical tapered glass shaft, rounded crown and tight horizontal banding.
    x,y=-24,-3
    rings=[(-12,1.9),(-8,1.92),(-3,1.86),(2,1.74),(5,1.53),(7,1.24),(8,.96),(8.5,.55),(8.7,.05)]
    verts=[(x+r*math.cos(t*math.tau/48),y+r*.85*math.sin(t*math.tau/48),z) for z,r in rings for t in range(48)]
    faces=[];uv=[]
    for j in range(len(rings)-1):
        for i in range(48):
            faces.append((j*48+i,j*48+(i+1)%48,(j+1)*48+(i+1)%48,(j+1)*48+i));uv.append([(i/12,(rings[j][0]+12)/7),((i+1)/12,(rings[j][0]+12)/7),((i+1)/12,(rings[j+1][0]+12)/7),(i/12,(rings[j+1][0]+12)/7)])
    ob=mesh('Salesforce Tower',verts,faces,facade[0],uv)
    for p in ob.data.polygons:p.use_smooth=True
    for z in np.arange(-11,8.5,.27):
        j=next((j for j in range(len(rings)-1) if rings[j][0]<=z<=rings[j+1][0]),0);f=(z-rings[j][0])/(rings[j+1][0]-rings[j][0]);r=rings[j][1]*(1-f)+rings[j+1][1]*f
        # Fine silver perimeter bands retain the tower's rounded silhouette.
        for i in range(32):
            a,b=i*math.tau/32,(i+1)*math.tau/32
            beam('Salesforce floor band',(x+(r+.012)*math.cos(a),y+(r+.012)*.85*math.sin(a),z),(x+(r+.012)*math.cos(b),y+(r+.012)*.85*math.sin(b),z),.016,crown,4)
    # Transamerica Pyramid with square taper and distinctive projecting elevator wings.
    x,y=-32,12;bottom=-12;top=6.8;r=1.8
    mesh('Transamerica Pyramid',[(x-r,y-r,bottom),(x+r,y-r,bottom),(x+r,y+r,bottom),(x-r,y+r,bottom),(x,y,top)],[(0,1,4),(1,2,4),(2,3,4),(3,0,4)],facade[2],[[(0,0),(1,0),(.5,4)]]*4)
    for side in [-1,1]:box('Transamerica wing',x+side*.94,y,.5,.38,.60,5.4,crown)
    beam('Transamerica spire',(x,y,6.3),(x,y,7.6),.035,crown)
    # Bay Bridge western double suspension spans; roadway, two parallel cable planes, braced towers.
    origin=Vector((-19,15,-7.5));axis=Vector((-.5,.866,0));side=Vector((-.866,-.5,0))
    def p(t,l=0,z=0):return tuple(origin+axis*t+side*l+Vector((0,0,z)))
    for l in [-.64,.64]:beam('Bridge roadway edge',p(-4,l),p(48,l),.095,steel)
    for t in np.arange(-4,48,.55):beam('Bridge deck',p(t,-.61),p(t,.61),.075,road)
    towers=[3,15,27,39]
    for t in towers:
        for l in [-.72,.72]:
            beam('Bridge tower pier',p(t,l,-4.5),p(t,l,7.1),.18,steel)
        for z in [0,1.5,3.3,5.2,7.05]:beam('Bridge tower crossbeam',p(t,-.72,z),p(t,.72,z),.13,steel)
        for z in [1.5,3.3,5.2]:
            beam('Bridge tower brace',p(t,-.72,z),p(t,.72,z+1.75),.055,steel);beam('Bridge tower brace',p(t,.72,z),p(t,-.72,z+1.75),.055,steel)
    for start,end in [(-4,3),(3,15),(15,27),(27,39),(39,48)]:
        points=np.linspace(start,end,max(10,int((end-start)*3)))
        def height(t):
            u=(t-start)/(end-start)
            if start==-4:return 1+6*u
            if end==48:return 7-6*u
            return 1.4+5.6*(2*u-1)**2
        for l in [-.72,.72]:
            for a,b in zip(points,points[1:]):beam('Suspension cable',p(a,l,height(a)),p(b,l,height(b)),.036,cable)
            for t in np.arange(start+.6,end,.8):
                beam('Vertical hanger',p(t,l,.05),p(t,l,height(t)),.018,cable,4)
                beam('Bridge light',p(t,l,.15),p(t,l,.21),.035,lamps,6)
    # Embarcadero waterfront below the corner window.
    box('Waterfront promenade',-5,13,-11.2,18,3,.65,shore)
    for x in [-11,-6,-1]:box('Pier',x,16,-11.35,1.3,6,.35,shore)
    # Merge by material for a bounded draw-call count.
    for mat in list(bpy.data.materials):
        group=[o for o in bpy.context.scene.objects if o.type=='MESH' and o.name.startswith('SF ') and o.active_material==mat]
        if not group:continue
        bpy.ops.object.select_all(action='DESELECT')
        for o in group:o.select_set(True)
        bpy.context.view_layer.objects.active=group[0];bpy.ops.object.join();group[0].name='SF '+mat.name
    return sky

def read_glb(path):
    data=path.read_bytes();n=struct.unpack_from('<I',data,12)[0];return json.loads(data[20:20+n]),data[28+n:]
def write_glb(path,doc,body):
    j=json.dumps(doc,separators=(',',':')).encode();j+=b' '*(-len(j)%4);body+=b'\0'*(-len(body)%4)
    path.write_bytes(struct.pack('<III',0x46546c67,2,28+len(j)+len(body))+struct.pack('<II',len(j),0x4e4f534a)+j+struct.pack('<II',len(body),0x004e4942)+body)

def replace_exterior(base,addition):
    doc,body=read_glb(base);add,extra=read_glb(addition)
    kinds=['nodes','meshes','materials','accessors','bufferViews','images','textures','samplers']
    # Preserve the baked interior byte-for-byte and replace prior skyline append on rebuild.
    saved=doc.get('extras',{}).get('sfSkylineBase')
    if saved:
        for k in kinds:doc[k]=doc.get(k,[])[:saved['counts'][k]]
        body=body[:saved['binaryLength']]
        for s,nodes in zip(doc['scenes'],saved['sceneNodes']):s['nodes']=nodes
    else:saved={'counts':{k:len(doc.get(k,[])) for k in kinds},'binaryLength':len(body),'sceneNodes':[s['nodes'][:] for s in doc['scenes']]}
    old={'Evening sky','Zinc roof',*[f'City facade {i}' for i in range(4)]}
    hidden={i for i,n in enumerate(doc['nodes']) if n.get('name') in old or n.get('name','').startswith('SF ')}
    for s in doc['scenes']:s['nodes']=[i for i in s['nodes'] if i not in hidden]
    # Some importers materialize orphan nodes; remove retired meshes as well as scene links.
    for i in hidden:doc['nodes'][i].pop('mesh',None)
    offset={k:len(doc.get(k,[])) for k in kinds}
    for v in add.get('bufferViews',[]):v['buffer']=0;v['byteOffset']=v.get('byteOffset',0)+len(body)
    for a in add.get('accessors',[]):
        if 'bufferView' in a:a['bufferView']+=offset['bufferViews']
    for im in add.get('images',[]):
        if 'bufferView' in im:im['bufferView']+=offset['bufferViews']
    for t in add.get('textures',[]):
        if 'source' in t:t['source']+=offset['images']
        if 'sampler' in t:t['sampler']+=offset['samplers']
    def fix_textures(o):
        if isinstance(o,dict):
            for k,v in o.items():
                if k.endswith('Texture') and isinstance(v,dict) and 'index' in v:v['index']+=offset['textures']
                else:fix_textures(v)
        elif isinstance(o,list):
            for v in o:fix_textures(v)
    for m in add.get('materials',[]):fix_textures(m)
    for m in add.get('meshes',[]):
        for p in m['primitives']:
            p['attributes']={k:v+offset['accessors'] for k,v in p['attributes'].items()}
            if 'indices' in p:p['indices']+=offset['accessors']
            if 'material' in p:p['material']+=offset['materials']
    for n in add.get('nodes',[]):
        if 'mesh' in n:n['mesh']+=offset['meshes']
        if 'children' in n:n['children']=[i+offset['nodes'] for i in n['children']]
    for k in kinds:doc.setdefault(k,[]).extend(add.get(k,[]))
    doc['scenes'][doc.get('scene',0)]['nodes'].extend(i+offset['nodes'] for i in add['scenes'][add.get('scene',0)]['nodes'])
    for k in ['extensionsUsed','extensionsRequired']:doc[k]=list(dict.fromkeys(doc.get(k,[])+add.get(k,[])))
    doc['buffers'][0]['byteLength']=len(body)+len(extra);doc.setdefault('extras',{})['sfSkylineBase']=saved
    write_glb(base,doc,body+extra)

if __name__=='__main__':
    bpy.ops.wm.read_factory_settings(use_empty=True);build_skyline()
    out=ROOT/'design/reference-library/sf-skyline.glb'
    bpy.ops.export_scene.gltf(filepath=str(out),export_format='GLB',export_yup=True)
    replace_exterior(ROOT/'app/src/main/assets/collection-room.glb',out)
    print('SF exterior exported and integrated',flush=True)
