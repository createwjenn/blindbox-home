"""Combine actual shipped merchandise and showroom shell for Editor review (not runtime)."""
import json,struct,math,copy
from pathlib import Path
R=Path(__file__).resolve().parents[1];out=R/'design/shop-source'
def read(p):
 b=p.read_bytes();n=struct.unpack_from('<I',b,12)[0];return json.loads(b[20:20+n]),b[28+n:]
d,blob=read(out/'shop-interior.glb');blob=bytearray(blob);d.setdefault('samplers',[])
rows=json.loads((R/'app/src/main/assets/furniture/catalogue.json').read_text());small=large=art=0;placements=[]
for row in rows:
 id,title,kind,_,price,w,h,depth=row
 if kind=='frame':
  i=art;art+=1;x,y,z,yaw=-3.6+(i%6)*1.4,1.5,-7.8,0
 elif h<.74 and w<.65 and depth<.65:
  i=small;small+=1
  if i>=36:continue
  z=-5.96+(i%12)*.98;x=-5.12+.18*math.sin(z*.64)+.10*math.sin(z*1.2);y=.408+(i//12)*.8;yaw=90
 else:
  i=large;large+=1
  if i>=12:continue
  x,y,z,yaw=4.6-(i//6)*1.9,0,-5.8+(i%6)*2.1,-90
 a,b=read(R/'app/src/main/assets/furniture'/f'{id}.glb')
 # Keep the original home's deliberately bright materials untouched.
 for material in a.get('materials',[]):
  if not any(word in material.get('name','').lower() for word in ('led','emissive','bulb','filament')):
   material.pop('emissiveFactor',None)
 shopdir=R/'app/src/main/assets/shop/items';shopdir.mkdir(parents=True,exist_ok=True)
 material_json=json.dumps(a,separators=(',',':')).encode();material_json+=b' '*((-len(material_json))%4)
 (shopdir/f'{id}.glb').write_bytes(b'glTF'+struct.pack('<II',2,28+len(material_json)+len(b))+struct.pack('<I4s',len(material_json),b'JSON')+material_json+struct.pack('<I4s',len(b),b'BIN\0')+b)
 assert len(a['nodes'])==1 and 'matrix' not in a['nodes'][0] and 'translation' not in a['nodes'][0],id
 bounds=[a['accessors'][p['attributes']['POSITION']] for m in a['meshes'] for p in m['primitives']]
 lo=[min(t['min'][k] for t in bounds) for k in range(3)];hi=[max(t['max'][k] for t in bounds) for k in range(3)]
 offsets={k:len(d.setdefault(k,[])) for k in ['nodes','meshes','materials','textures','images','samplers','accessors','bufferViews']}
 while len(blob)%4:blob.append(0)
 bo=len(blob);blob.extend(b)
 for v in a['bufferViews']:v['byteOffset']=v.get('byteOffset',0)+bo
 for v in a['accessors']:
  if 'bufferView' in v:v['bufferView']+=offsets['bufferViews']
 for v in a.get('images',[]):v['bufferView']+=offsets['bufferViews']
 for v in a.get('textures',[]):
  v['source']+=offsets['images']
  if 'sampler' in v:v['sampler']+=offsets['samplers']
 def remap_tex(o):
  if isinstance(o,dict):
   for k,v in o.items():
    if k.endswith('Texture') and isinstance(v,dict) and 'index' in v:v['index']+=offsets['textures']
    else:remap_tex(v)
  elif isinstance(o,list):
   for v in o:remap_tex(v)
 for m in a.get('materials',[]):remap_tex(m)
 for m in a['meshes']:
  for p in m['primitives']:
   p['attributes']={k:v+offsets['accessors'] for k,v in p['attributes'].items()}
   p['indices']+=offsets['accessors'];p['material']+=offsets['materials']
 for n in a['nodes']:
  if 'mesh' in n:n['mesh']+=offsets['meshes']
  if 'children' in n:n['children']=[j+offsets['nodes'] for j in n['children']]
 for k in offsets:d[k].extend(a.get(k,[]))
 child=offsets['nodes'];d['nodes'][child]['translation']=[-(lo[0]+hi[0])/2,-lo[1],-(lo[2]+hi[2])/2]
 holder=len(d['nodes']);d['nodes'].append(dict(name='Display_'+id,translation=[x,y,z],rotation=[0,math.sin(math.radians(yaw)/2),0,math.cos(math.radians(yaw)/2)],children=[child]));d['scenes'][0]['nodes'].append(holder)
 placements.append(dict(id=id,position=[x,y,z],yaw=yaw,size=[hi[k]-lo[k] for k in range(3)]))
d['buffers']=[{'byteLength':len(blob)}];j=json.dumps(d,separators=(',',':')).encode();j+=b' '*((-len(j))%4);blob+=b'\0'*((-len(blob))%4)
b=b'glTF'+struct.pack('<II',2,28+len(j)+len(blob))+struct.pack('<I4s',len(j),b'JSON')+j+struct.pack('<I4s',len(blob),b'BIN\0')+blob
(out/'shop-furnished-preview.glb').write_bytes(b);(out/'display-bounds.json').write_text(json.dumps(placements,indent=2));print('products',len(placements),'bytes',len(b))
