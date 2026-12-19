"""One terrain survey for the Dream House paving, coast, foot contacts and routes.

Capture units are 2.4 m. All nodes, flowers and landmarks use the original castle frame.
The promenade curls around the hill, with a second route through the orchard.
"""
import json
import struct
from pathlib import Path

import numpy as np
from PIL import Image
from scipy import ndimage as nd
from scipy.interpolate import CubicSpline
from scipy.spatial import cKDTree

from villa_hillside import Geometry, smooth

SEA = -1.515
CELL = .12
START = (-1, -11)
PATHS = [
    [(-1.43,-2.44),(-.75,-1.95),(-.06,-1.26),(.30,-.82),(.69,-.43),
     (1.19,-.19),(1.85,-.135),(2.55,-.32),(3.19,-.49),(3.86,-.21),(4.11,.36)],
    [(.14,-1.00),(-.42,-.68),(-.84,-.08),(-.63,.51),(-.18,.69),(.17,.44),(.25,-.08),(.69,-.43)],
    [(2.76,-.40),(3.05,-.86),(3.54,-1.11),(4.05,-.80),(4.09,-.03)],
]
CASTLES = [(1.548,-1.403,.847),(-.245,-3.01,.605),(.595,-2.972,.529),(4.88,.91,.686)]
# Locations of the named props, kept clear of pathing.
LOUNGER = (.84,.32)
BOUQUET = (.105,.985)


def curve(points):
    p = np.asarray(points)
    length = np.r_[0,np.linalg.norm(np.diff(p,axis=0),axis=1).cumsum()]
    t = np.linspace(0,length[-1],int(length[-1]*350))
    return CubicSpline(length,p,bc_type="natural")(t),t


LINES = [curve(points) for points in PATHS]
TREES = [cKDTree(p) for p,t in LINES]


def pathdata(x,z):
    shape = np.broadcast(x,z).shape
    p = np.stack(np.broadcast_arrays(x,z),axis=-1).reshape(-1,2)
    distance = np.full(len(p),100.)
    along = np.zeros(len(p))
    across = np.zeros(len(p))
    for tree,(line,t) in zip(TREES,LINES):
        dist,i = tree.query(p)
        nearer = dist < distance
        tangent = np.gradient(line,axis=0)[i]
        offset = p-line[i]
        sign = np.sign(tangent[:,0]*offset[:,1]-tangent[:,1]*offset[:,0])
        along[nearer] = t[i[nearer]]
        across[nearer] = (dist*sign)[nearer]
        distance = np.minimum(dist,distance)
    return tuple(v.reshape(shape) for v in (distance,along,across))


def shore(x,z):
    # A scalloped coast, a small cove to the right of the stairs, and a separate headland.
    def oval(a,b,rx,rz):
        return (1-np.hypot((x-a)/rx,(z-b)/rz))*min(rx,rz)
    main = np.maximum.reduce([oval(-.85,-1.54,2.64,3.21),oval(1.55,-1.98,3.78,2.66),
                              oval(3.47,-.63,1.31,1.34),oval(4.38,.23,.67,.89),oval(4.98,.97,1.16,1.04)])
    return main+.045*np.sin(6*x+z)*np.sin(z*5)-.032*np.sin(x*3-z*7)


def ground(x,z):
    # A gentle descent from the upper landing. The small stone bands share
    # exactly this surface, including the corners under the actor's feet.
    run = .39*x + .82*z
    y = -.785 - .477*smooth((run+1.11)/1.34) + .19*smooth((x-2.1)/1.68)
    y += .022*np.sin(3*x+.7*z)*np.sin(3*z)
    y += .13*np.exp(-((x+.95)**2+(z+.02)**2)/.49)
    y += .43*smooth((-x-1.25)/1.72) + .43*smooth((-z-2.1)/1.63)
    for a,b,r in CASTLES:
        y += .29*smooth((r*1.37-np.hypot(x-a,z-b))/(r*.70))
    # The scanned hill rises through the balcony on its uphill side. Ease the
    # earth under the slabs, including the area between the two rear towers.
    for (a,b,r),floor in zip(CASTLES,(-.651,-.257,-.323,-.78)):
        blend = smooth((np.hypot(x-a,z-b)-r-.04)/.32)
        y = np.minimum(y, floor-.097+.68*blend)
    return SEA-.26+(y-SEA+.26)*smooth((shore(x,z)+.095)/.27)


def write_course(folder):
    ix,iz = np.meshgrid(np.arange(-23,46),np.arange(-26,16))
    x,z = (ix+.5)*CELL,(iz+.5)*CELL
    y = ground(x,z)
    dist = pathdata(x,z)[0]
    inside = (dist<.81) & (shore(x,z)>.18)
    for a,b,r in CASTLES:
        inside &= np.hypot(x-a,z-b)>r+.016
    inside &= np.hypot(x-LOUNGER[0],z-LOUNGER[1])>.19
    inside &= np.hypot(x-BOUQUET[0],z-BOUQUET[1])>.105
    labels,_ = nd.label(inside)
    inside = labels == labels[(ix==START[0]) & (iz==START[1])][0]
    ids = np.full(x.shape,-1)
    ids[inside] = np.arange(inside.sum())
    nodes = [[int(ix[j,i]),int(iz[j,i]),round(float(y[j,i]),5),None,
              *(int(ids[j+dz,i+dx]) for dx,dz in [(1,0),(-1,0),(0,1),(0,-1)])]
             for j,i in zip(*np.where(inside))]
    # Two complete camera rings plus two approach rings for each strawberry.
    walk = nd.binary_erosion(inside,structure=np.ones((3,3)),iterations=2)
    eligible = nd.binary_erosion(walk,iterations=2)
    labels,_ = nd.label(walk)
    start = (ix==START[0]) & (iz==START[1])
    assert walk[start].item()
    walk &= labels == labels[start][0]
    eligible &= walk
    sx,sz = x[start].item(),z[start].item()
    along = .72*(x-sx)+.694*(z-sz)
    eligible &= (along>.14) & (np.hypot(x-sx,z-sz)>.62)
    # A loose trail of fruit, rather than a wall directly behind the model.
    available = np.stack([x[eligible],z[eligible]],-1)
    score = np.full(len(available),100.)
    chosen = []
    for k in range(30):
        if k<3:
            seed = [(.53,-.84),(-.45,-.19),(1.1,-.36)][k]
            index = np.linalg.norm(available-seed,axis=1).argmin()
        else:
            index = score.argmax()
        chosen.append(int(ids[eligible][index]))
        score = np.minimum(score,np.linalg.norm(available-available[index],axis=1))
    assert len(set(chosen)) == 30
    graph = dict(cell=CELL,runSpeed=2.2,label='strawberries',nodes=nodes,
                 pickups=chosen,spawnIndex=int(ids[start].item()))
    (folder/'navigation.json').write_text(json.dumps(graph,separators=(',',':')))
    print('Walk',walk.sum(),'of',len(nodes),'spawn',nodes[graph['spawnIndex']], 'pickups',len(chosen))
    print('Closest two berries', min(np.linalg.norm(available[i]-available[j])
          for i in np.where(np.isin(ids[eligible],chosen))[0] for j in np.where(np.isin(ids[eligible],chosen))[0] if i!=j))
    # Both the rendered terrain and the actor read this same smooth height field.
    q=.025
    x,z = np.meshgrid(np.arange(401)*q-3.75,np.arange(305)*q-5.05)
    yy = ground(x,z)
    (folder/'decal-ground.bin').write_bytes(struct.pack('>iifff',x.shape[1],len(x),-3.75,-5.05,q)+
        np.rint(1000*yy).astype('>i2').tobytes())
    write_coast(folder)
    return cKDTree(np.array([[(nodes[i][0]+.5)*CELL,(nodes[i][1]+.5)*CELL] for i in ids[walk]]))


def write_coast(folder):
    # Wave simulation is only needed near the island. The static seafloor carries
    # the same colour ramp past the fade band, all the way to the skyline.
    q=.0875
    x,z = np.meshgrid(np.arange(185)*q-6.3,np.arange(157)*q-7.6)
    distance = -shore(x,z)
    mask = (distance>-.08) & (distance<2.55)
    opacity = smooth((2.55-distance)/.86)
    data = np.column_stack([np.full(mask.sum(),SEA),opacity[mask],distance[mask].clip(0)]).astype('>f4')
    (folder/'coast.bin').write_bytes(struct.pack('>iifff',x.shape[1],len(x),-6.3,-7.6,q)+
                                     mask.astype('u1').tobytes()+data.tobytes())
    print('Wave samples',mask.sum())


def grid(rows,cols):
    i = np.arange(rows*cols).reshape(rows,cols)
    return np.stack([i[:-1,:-1],i[1:,:-1],i[:-1,1:],i[:-1,1:],i[1:,:-1],i[1:,1:]],axis=-1)


def field(rng,shape,period,wrap=False):
    dims = np.maximum(3,np.rint(np.array(shape)/period).astype(int))
    data = rng.normal(0,1,dims).astype('f4')
    if wrap:
        data[:, -1] = data[:,0]
        data[-1] = data[0]
    return nd.zoom(data,np.array(shape)/dims,order=3,mode='grid-wrap' if wrap else 'reflect')


def paint(rgb):
    return Image.fromarray(np.clip(rgb,0,255).astype('u1'))


def mix(a,b,t):
    ratio = np.asarray(t,dtype='f4')[...,None]
    return np.array(a,dtype='f4')*(1-ratio)+np.asarray(b,dtype='f4')*ratio


# Roots beyond the running surface, with a window onto the water down the main axis.
ORCHARD = [
    (-1.82,-.81,1.08),(-1.56,.64,.87),(-.55,1.33,1.09),(-2.31,-1.85,1.28),
    (-.77,-3.73,1.16),(1.12,-2.76,1.11),(2.25,-2.39,1.12),(2.76,-2.23,.93),
    (3.36,-1.99,.76),(4.26,-1.88,.84),(4.76,-1.34,.88),(4.67,-.42,.71),
    (5.53,.65,.82),(5.61,1.44,.93),(4.91,1.78,.81),(4.34,1.58,.58),
    (-2.59,-.39,.86),(-2.32,-3.31,.98),(-1.71,-3.66,1.21),(2.11,-3.32,1.36),
]


def sunlight(x,z):
    light = np.ones_like(x)
    for a,b,r in ORCHARD:
        ua,ub = (x-a)/r,(z-b)/r
        light -= .27*np.exp(-((ua-.28)**2+(ub+.18)**2)/.52)
        light -= .32*np.exp(-(ua**2+ub**2)/.037)
    for a,b,r in CASTLES:
        light -= .36*np.exp(-((x-a-.06)**2+(z-b+.09)**2)/(r*r*1.35))
    return np.clip(light,.48,1)


def meadow_paint():
    rng = np.random.default_rng(82653)
    size = (2048,2560)
    x,z = np.meshgrid(np.linspace(-3.75,6.25,640),np.linspace(-5.05,2.55,512))
    d = pathdata(x,z)[0]
    shade = sunlight(x,z)
    # The light is baked into the ground for two-eye consistency and zero shadow passes.
    h = ground(x,z)
    dz,dx = np.gradient(h,7.6/511,10/639)
    key = (.9-.25*dx+.22*dz)/np.sqrt(1+dx*dx+dz*dz)
    shade *= np.clip(.66+.40*key,.53,1.05)
    shade *= 1-.48*np.exp(-(((x-.84)/.16)**2+((z-.32)/.16)**2))
    # Sun through the canopy and the shadow of the elevated cottage.
    shade *= 1-.27*np.exp(-(((x-.95)/.67)**2+((z+1.03)/.72)**2))
    shade *= 1-.19*np.exp(-(((x+.56)/.46)**2+((z+1.65)/.43)**2))
    def large(a):
        return nd.zoom(a.astype('f4'),4,order=1)
    d,shade,h = map(large,(d,shade,h))
    z,x = np.indices(size,dtype='f4')
    x = x/2559*10-3.75
    z = z/2047*7.6-5.05
    fine,grain,broad,leaf = (field(rng,size,k) for k in (1.2,6,67,18))
    turf = mix([97,141,47],[181,201,74],np.clip(.47+.21*broad+.15*leaf+.06*grain,0,1))
    turf += (8*fine+5*grain-7*np.maximum(0,grain-1))[:,:,None]
    # Grass tufts, tiny blossoms and mineral grain under the raised foliage.
    for col,count in [([245,229,145],23000),([229,248,150],38000),([68,117,55],34000)]:
        i,j = rng.integers((0,0),np.array(size)-4,(count,2)).T
        for k in range(3):
            turf[i+k,j+k//2] = .62*turf[i+k,j+k//2]+.38*np.array(col)
    turf = mix([142,119,91],turf,smooth((h-SEA-.07)/.18))
    # Cream limestone paving with rounded edges, offset joints and mottled warm shadows.
    u=(.83*x-.55*z+.033*np.cos(z*5)+.004*grain)/.305
    v=(.55*x+.83*z+.056*np.sin(x*3)+.004*grain)/.179
    u+=.51*np.floor(v)
    tint = np.sin(1.6*np.floor(u)+3.47*np.floor(v))
    uu,vv = (np.abs(np.mod(a,1)-.5) for a in (u,v))
    inset = np.hypot(np.maximum(uu-.425,0)*.305,np.maximum(vv-.37,0)*.179)
    bevel = 1-smooth((inset-.013)/.010)
    stone = mix([150,126,91],[245,224,183],bevel)
    stone += (9*tint+2.8*fine+3*grain+3*broad+3*leaf+6*np.sin(v*np.pi*2))[:,:,None]
    edge = d+.005*grain+.012*leaf+.025*broad
    # The verge is narrower than the traversable lawn, including at junctions.
    path = smooth((.315-edge)/.039)
    light = shade*(1-.18*np.exp(-((edge-.326)/.072)**2))
    sunspots = np.clip(.56+.36*leaf+.12*grain+.28*broad,0,1)
    light += (1-shade)*.45*sunspots
    dapples = smooth((.46*broad+.36*leaf-.01)/.41)
    light *= 1-.13*dapples*(.35+.65*smooth((edge-.07)/.21))
    return paint(mix(turf,stone,path)*light[:,:,None])


def sky_paint():
    # Equirectangular daylight gradient. Longitude wraps in both the cloud field
    # and the warm sun aureole, leaving a continuous horizon on every orbit.
    rng = np.random.default_rng(1592)
    shape = 1024,2048
    t,p = np.meshgrid(np.linspace(0,2*np.pi,shape[1]),np.linspace(0,np.pi,shape[0]))
    alt = np.cos(p)
    col = mix([255,233,198],[91,204,249],smooth((alt+.071)/.277))
    col = mix(col,[48,134,214],smooth((alt-.17)/.85))
    glow = np.clip(np.sin(p)*np.cos(t-1.54)*.944+alt*.33,0,1)
    col += (np.power(glow,7)*.34+np.power(glow,98)*.38)[...,None]*[255,172,80]
    cloud = sum(field(rng,shape,s,True)*w for s,w in
                [((18,87),.44),((17,43),.38),((10,18),.19),((4,8),.085),(2,.026)])
    cumulus = cloud+.35*np.sin(3*t-5*p)-.5*smooth((alt-.15)/.62)
    coverage = smooth((cumulus-.17)/.44)*smooth((alt+.01)/.09)*smooth((.998-alt)/.12)
    rim = np.clip((cumulus-np.roll(cumulus,7,axis=0))*1.6+.56,0,1)
    clouds = mix([255,252,230],[250,212,188],rim*.58)
    col = mix(col,clouds,coverage*.90)
    col += np.exp(-((np.arccos(glow)/.047)**2))[...,None]*[120,140,130]
    return paint(col)


def build_land(folder):
    sky = Geometry()
    u,v = np.meshgrid(np.linspace(0,1,97),np.linspace(0,1,41))
    t,p = 2*np.pi*u,np.pi*v
    r = 33*np.sin(p)
    sky.mesh('daylight',np.stack([r*np.cos(t),33*np.cos(p),r*np.sin(t)],-1),np.stack([u,v],-1),grid(*u.shape))
    sky.save(folder/'sky.glb',{'daylight':sky_paint()})
    mesh = Geometry()
    x,z = np.meshgrid(np.linspace(-3.75,6.25,251),np.linspace(-5.05,2.55,191))
    y = ground(x,z)
    faces = grid(*y.shape).reshape(-1,3)
    faces = faces[y.ravel()[faces].max(1)>SEA-.085]
    mesh.mesh('promenade',np.stack([x,y,z],-1),np.stack([(x+3.75)/10,(z+5.05)/7.6],-1),faces)
    # Water reaches the skydome. The runtime overlays a narrow moving swell
    # and foam pass near land, so there is no static seam at the horizon.
    x,z = np.meshgrid(np.linspace(-36,36,57),np.linspace(-36,36,57))
    wave = 1-.14*smooth((-shore(x,z)-1)/4.5)+.14*smooth((np.hypot(x,z)-6)/16)
    mesh.mesh('open sea',np.stack([x,x*0+SEA-.004,z],-1),np.stack([x*.18,z*.18],-1),grid(*x.shape),wave.ravel())
    rng = np.random.default_rng(811)
    shape = (1024,1024)
    v,u = np.indices(shape)/1024
    flow = np.sin(u*31.416+2*np.sin(12.566*v))*.012
    waves = field(rng,shape,(11,52),True)+.58*field(rng,shape,(4,24),True)
    waves = nd.map_coordinates(waves,[(v+flow)*1023,u*1023],order=1,mode='wrap')
    sea = mix([22,162,207],[89,233,216],.55+.21*np.tanh(waves))
    sea = mix(sea,[232,255,243],.74*smooth((waves-1.36)/.48))
    mesh.save(folder/'garden.glb',{'promenade':meadow_paint(),'open sea':paint(sea)})
