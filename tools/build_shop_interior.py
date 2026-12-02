"""Metre-scale sculpted showroom. Dependency-free deterministic GLB source authoring.
The standalone candidate is imported and reviewed in Spatial Editor before app delivery.
"""
import math, json, struct, zlib, random
from pathlib import Path
R=Path(__file__).resolve().parents[1]; OUT=R/'design/shop-source'; OUT.mkdir(exist_ok=True)
sin,cos,pi=math.sin,math.cos,math.pi
blob=bytearray(); views=[]; acc=[]; meshes=[]; nodes=[]; images=[]; textures=[]; mats=[]
def buf(data):
 while len(blob)%4:blob.append(0)
 i=len(views);views.append(dict(buffer=0,byteOffset=len(blob),byteLength=len(data)));blob.extend(data);return i
def array(values,n,kind=5126):
 flat=[v for row in values for v in row] if n>1 else values
 i=len(acc); a=dict(bufferView=buf(struct.pack('<'+('f' if kind==5126 else 'I')*len(flat),*flat)),componentType=kind,count=len(values),type={1:'SCALAR',2:'VEC2',3:'VEC3',4:'VEC4'}[n])
 if n==3:a.update(min=[min(v[k] for v in values) for k in range(3)],max=[max(v[k] for v in values) for k in range(3)])
 acc.append(a);return i
def png(data,w,h):
 def chunk(k,d):return struct.pack('>I',len(d))+k+d+struct.pack('>I',zlib.crc32(k+d)&0xffffffff)
 raw=b''.join(b'\0'+bytes(data[y*w*3:(y+1)*w*3]) for y in range(h))
 return b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>2I5B',w,h,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(raw))+chunk(b'IEND',b'')
def noise(x,y,scale,seed):
 x=x/scale;y=y/scale;ix=int(x);iy=int(y);fx=x-ix;fy=y-iy
 fx=fx*fx*(3-2*fx);fy=fy*fy*(3-2*fy)
 def h(a,b):
  n=((a*374761393+b*668265263+seed*1447)^seed)&0xffffffff
  n=((n^(n>>13))*1274126177)&0xffffffff
  return ((n^(n>>16))&65535)/65535
 return (h(ix,iy)*(1-fx)+h(ix+1,iy)*fx)*(1-fy)+(h(ix,iy+1)*(1-fx)+h(ix+1,iy+1)*fx)*fy

def texture(name,base):
 rng=random.Random(28); data=[]; norm=[]
 for y in range(256):
  for x in range(256):
   t=.92+.07*(noise(x,y,48,4)-.5)+.05*(noise(x,y,17,8)-.5)+rng.uniform(-.015,.015)
   data.extend(int(max(0,min(255,c*t))) for c in base)
   norm.extend((int(128+rng.uniform(-2,2)),int(128+rng.uniform(-2,2)),255))
 ids=[]
 for suffix,d in [('color',data),('normal',norm)]:
  b=png(d,256,256);(OUT/f'{name}-{suffix}.png').write_bytes(b)
  idx=len(images);images.append(dict(bufferView=buf(b),mimeType='image/png'));textures.append(dict(source=idx));ids.append(idx)
 return ids
def mat(name,color,rough=.7,metal=0,tex=None,emission=None):
 p=dict(baseColorFactor=[*color,1],roughnessFactor=rough,metallicFactor=metal)
 m=dict(name=name,pbrMetallicRoughness=p,doubleSided=True)
 if tex is not None:p['baseColorTexture']={'index':tex[0]};m['normalTexture']={'index':tex[1],'scale':.38}
 if emission:m['emissiveFactor']=emission
 mats.append(m);return len(mats)-1
plaster=mat('Hand trowelled charcoal mineral plaster',(1,1,1),.91,tex=texture('plaster',(110,105,96)))
floor=mat('Honed warm limestone',(1,1,1),.35,tex=texture('limestone',(160,151,134)))
bronze=mat('Satin champagne aluminium',(.47,.43,.34),.32,.72)
light=mat('Warm concealed shelf LED',(1,.90,.69),.4,emission=(1,.87,.62))
dark=mat('Shadow gap',(.035,.032,.028),.95)
def mesh(name,v,f,material,uv=None,colors=None):
 normals=[[0.,0.,0.] for _ in v]
 for a,b,c in f:
  u=[v[b][i]-v[a][i] for i in range(3)];w=[v[c][i]-v[a][i] for i in range(3)]
  n=[u[1]*w[2]-u[2]*w[1],u[2]*w[0]-u[0]*w[2],u[0]*w[1]-u[1]*w[0]]
  for j in (a,b,c):
   for i in range(3):normals[j][i]+=n[i]
 normals=[[x/(math.sqrt(sum(a*a for a in n)) or 1) for x in n] for n in normals]
 attrs={'POSITION':array(v,3),'NORMAL':array(normals,3),'TEXCOORD_0':array(uv or [(x*.4,z*.4) for x,y,z in v],2)}
 if colors:attrs['COLOR_0']=array(colors,4)
 meshes.append({'name':name,'primitives':[{'attributes':attrs,'indices':array([i for tri in f for i in tri],1,5125),'material':material}]});nodes.append({'name':name,'mesh':len(meshes)-1})
def grid(name,nu,nv,fn,material):
 v=[];uv=[];colors=[];f=[]
 for j in range(nv+1):
  for i in range(nu+1):
   x,y,z=fn(i/nu,j/nv);v.append((x,y,z));uv.append((i/nu*6,j/nv*4))
   # Soft architectural occlusion; live point lighting supplies specular and local falloff.
   ao=.72+.24*min(1,max(0,y)/.8) if material==plaster else 1
   colors.append((ao,ao,ao,1))
 for j in range(nv):
  for i in range(nu):
   a=j*(nu+1)+i;b=a+1;c=a+nu+1;d=c+1;f.extend([(a,c,b),(b,c,d)])
 mesh(name,v,f,material,uv,colors)
def box(name,x,y,z,w,h,d,m):
 v=[];f=[]
 for face in [((0,0,-1),(1,0,0),(0,1,0)),((0,0,1),(-1,0,0),(0,1,0)),((-1,0,0),(0,0,-1),(0,1,0)),((1,0,0),(0,0,1),(0,1,0)),((0,1,0),(1,0,0),(0,0,1)),((0,-1,0),(1,0,0),(0,0,-1))]:
  n,u,t=face;k=len(v)
  for a,b in [(-1,-1),(1,-1),(1,1),(-1,1)]:v.append(tuple([x,y,z][i]+(n[i]+a*u[i]+b*t[i])*[w,h,d][i]/2 for i in range(3)))
  f.extend([(k,k+1,k+2),(k,k+2,k+3)])
 mesh(name,v,f,m)
# 12 x 16m. Continuous vault transitions into vertical walls, with asymmetric gentle ripples.
def vault(u,v):
 t=u*pi;z=-8+16*v
 return (6*cos(t)+.16*sin(z*.63)*sin(t)**2, 2.6+3.2*sin(t)+.18*sin(z*.46+u*3)*sin(t), z)
grid('Continuous_sculpted_vault',100,100,vault,plaster)
for side in [-1,1]:grid('Organic_side_wall_'+str(side).replace('-','n'),80,24,lambda u,v,s=side:(s*(6+.07*sin(u*8)*sin(v*pi)),2.6*v,-8+16*u),plaster)
grid('Limestone_floor',40,50,lambda u,v:(-6+12*u,0,-8+16*v),floor)
# End wall under the same vault; entrance gap is centred at front.
for front in [-8,8]:
 for lo,hi in ([(-6,-1.0),(1.0,6)] if front==8 else [(-6,6)]):
  grid('End_wall_'+str(front).replace('-','n')+'_'+str(lo).replace('-','n').replace('.','_'),50,36,lambda u,v,z=front,l=lo,h=hi:(l+(h-l)*u,v*(2.6+3.2*math.sqrt(max(0,1-((l+(h-l)*u)/6)**2))),z),plaster)
box('Entrance_lintel',0,4.25,8,2,3.5,.2,plaster)
box('Entrance_dark_reveal',0,1.4,8.18,2,2.8,.15,dark)
# Three continuous wavy shelves, supported on thin vertical fins on the left only.
def shelf_y(z,y):return y
def shelf_x(z):return -5.12+.18*sin(z*.64)+.10*sin(z*1.2)
for tier,y in enumerate([.38,1.18,1.98]):
 for surface,offset,m in [('top',.028,bronze),('bottom',-.028,bronze),('LED',-.035,light)]:
  width=.84 if surface!='LED' else .025
  grid(f'Shelf_{tier}_{surface}',100,2,lambda u,v,y=y,o=offset,w=width:(shelf_x(-6.6+13*u)+(v-.5)*w,shelf_y(-6.6+13*u,y)+o,-6.6+13*u),m)
 grid(f'Shelf_{tier}_edge',100,2,lambda u,v,y=y:(shelf_x(-6.6+13*u)+.42,shelf_y(-6.6+13*u,y)-.028+.056*v,-6.6+13*u),bronze)
grid('Sweeping_illuminated_crown',120,2,lambda u,v:(shelf_x(-6.6+13*u)+(v-.5)*.86,2.98+.24*sin((-6.6+13*u)*.55)+.1*sin((-6.6+13*u)*.95),-6.6+13*u),bronze)
grid('Crown_concealed_LED',120,1,lambda u,v:(shelf_x(-6.6+13*u)-.40+v*.025,2.95+.24*sin((-6.6+13*u)*.55)+.1*sin((-6.6+13*u)*.95),-6.6+13*u),light)
for i in range(14):
 z=-6.45+i*.98;h=shelf_y(z,1.98)-.028;box('Shelf_fin_'+str(i),shelf_x(z),h/2,z,.79,h,.035,bronze)
# Subtle ceiling fixture slots; no ground rings.
for i,z in enumerate([-5,-1,3]):
 box('Ceiling_slot_'+str(i),2.5,5.42,z,.8,.035,.14,dark)
 box('Ceiling_diffuser_'+str(i),2.5,5.395,z,.72,.012,.085,light)
gltf={'asset':{'version':'2.0','generator':'BlindboxWorld sculpted showroom'},'scene':0,'scenes':[{'nodes':list(range(len(nodes)))}],'nodes':nodes,'meshes':meshes,'materials':mats,'textures':textures,'images':images,'buffers':[{'byteLength':len(blob)}],'bufferViews':views,'accessors':acc}
a=json.dumps(gltf,separators=(',',':')).encode();a+=b' ' *((-len(a))%4);blob+=b'\0'*((-len(blob))%4)
b=b'glTF'+struct.pack('<II',2,12+8+len(a)+8+len(blob))+struct.pack('<I4s',len(a),b'JSON')+a+struct.pack('<I4s',len(blob),b'BIN\0')+blob
(OUT/'shop-interior.glb').write_bytes(b)
print('Wrote',len(b),'bytes;',len(nodes),'meshes')
