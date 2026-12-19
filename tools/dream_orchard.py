"""Build Strawberlina's orchard and berry collectibles in the castle survey frame."""
from math import atan2, cos, sin, tau, pi
import numpy as np

from dream_landscape import (SEA, CASTLES, ORCHARD, ground, shore, field, grid, mix,
                             paint, smooth, pathdata, write_course, build_land, LOUNGER, BOUQUET)
from villa_hillside import Geometry
from dream_castle import build_castle
from villa_rooms import Room
from build_world_props import Model, lounger, cliff_flowers


def plants():
    rng = np.random.default_rng(87)
    shape = (512,512)
    v,u = np.indices(shape)/511
    cloud, fleck, detail = [field(rng,shape,j,True) for j in (31,4,1.25)]
    # Leaf shadows, skylight and warm tips, with a distinct underside to each crown.
    light = np.clip(.09+.92*v+.063*cloud+.037*fleck,0,1)
    colors = {}
    for name,dark,mid,top in [
        ('lime',[35,82,66],[109,158,43],[244,225,98]),
        ('pear',[27,78,72],[80,146,61],[184,220,76]),
        ('pine',[25,84,78],[44,141,86],[141,199,80]),
        ('mist',[80,144,141],[102,171,134],[165,209,144]),
        ('hedge',[19,65,48],[64,125,43],[148,189,64]),
        ('cliff',[106,76,73],[174,134,94],[231,195,138]),
    ]:
        base = mix(dark,mid,smooth(light*1.9))
        base = mix(base,top,smooth((light-.42)*1.72))
        base += (5*detail+5*fleck+11*cloud+19*np.maximum(fleck-.96,0))[:,:,None]
        if name not in ('cliff','mist'):
            # Broken spots of sun on small leaves around the outside of each crown.
            for k in range(1350):
                i,j = rng.integers(4,508,2)
                base[i:i+2,j:j+3] += rng.uniform(-23,52)
        colors[name] = paint(base)
    colors['bark'] = paint(mix([89,47,34],[173,108,57],.46+.13*field(rng,shape,(118,5),True)+
                           .08*np.sin(19*tau*u+4*np.sin(v*6))+.08*cloud))
    side = np.abs(.5-u)*2
    vein = np.exp(-2400*(np.sin(4*pi*(v-.15*side)))**2)
    leaf = mix([35,104,44],[154,202,60],.08+.68*v+.11*cloud+.13*fleck)
    leaf += (41*np.exp(-800*side**2)+32*vein+3*detail)[:,:,None]
    colors['leaves'] = paint(leaf)
    for name,base,tip in [('cherry',[181,28,61],[255,150,167]),('peach',[245,154,81],[255,245,206]),
                          ('blossom',[252,154,168],[255,240,229])]:
        colors[name] = paint(mix(base,tip,smooth(v*1.5))+(1.5*detail+6*cloud)[:,:,None])
    colors['pollen'] = paint(mix([211,101,26],[255,220,76],v))
    colors['fruit'] = berry_paint()
    colors['sand'] = paint(mix([123,164,140],[240,216,161],.64+.09*cloud+.033*fleck))
    return colors


def berry_paint():
    # Dimples, a tiny oval achene and a crescent of reflected light per seed.
    v,u = np.indices((512,1024))/511.
    u *= 511/1023
    color = mix([156,13,44],[255,48,56],smooth((v+.05)*1.61))
    color = mix(color,[252,100,64],smooth((v-.64)/.35)*.60)
    color += (3.6*field(np.random.default_rng(33),v.shape,2,True))[:,:,None]
    for i,(h,count) in enumerate([(.14,4),(.265,7),(.406,9),(.56,11),(.708,11),(.841,9)]):
        x = ((u*count+.5*(i%2))%1-.5)*.19
        y = v-h
        color = mix(color,[109,5,26],.83*np.exp(-((x/.031)**2+((y-.009)/.043)**2)))
        color += (64*np.exp(-((x/.024)**2+((y+.031)/.014)**2)))[:,:,None]
        seed = np.hypot((x-y*.12)/.014,y/.027)
        color = mix(color,[255,202,79],smooth((1.04-seed)*7))
        color += (91*np.exp(-((x/.009)**2+((y-.011)/.011)**2)))[:,:,None]
    for x,y,r,s in [(.22,.68,.035,.105),(.69,.65,.024,.082),(.24,.78,.012,.032),(.65,.76,.01,.026)]:
        color = mix(color,[255,249,230],.73*np.exp(-(((u-x)/r)**2+((v-y)/s)**2)))
    return paint(color)


def globe(mesh,mat,at,r,phase=0,n=13,m=8,noise=.045,bright=1.):
    # Rounded, irregular crowns and granite rather than intersecting flat cards.
    a,b = np.meshgrid(np.linspace(0,tau,n+1),np.linspace(-pi/2,pi/2,m+1))
    c = np.cos(b)
    d = np.stack([c*np.sin(a),np.sin(b),c*np.cos(a)],-1)
    wav = c*(np.sin(4*a+phase+2*b)+.6*np.sin(7*a-3*b+phase)+.35*np.sin(10*a+6*b))
    p = at+d*np.array(r)*(1+noise*wav[...,None])
    light = bright*(.866+.135*(.77*d[:,:,0]-.51*d[:,:,2]+.38*d[:,:,1])+.025*wav)
    mesh.mesh(mat,p,np.stack([a/tau,b/pi+.5],-1),grid(*a.shape),light.ravel())


def wood(mesh,line,radii,n=10):
    line = np.asarray(line)
    axis = np.gradient(line,axis=0)
    axis /= np.linalg.norm(axis,axis=1)[:,None]
    u = np.cross(axis,[0,0,1])
    u /= np.linalg.norm(u,axis=1)[:,None].clip(.0001)
    v = np.cross(u,axis)
    a,t = np.meshgrid(np.linspace(0,tau,n+1),np.linspace(0,1,len(line)))
    normal = u[:,None]*np.cos(a[...,None])+v[:,None]*np.sin(a[...,None])
    pts = line[:,None]+normal*np.asarray(radii)[:,None,None]
    mesh.mesh('bark',pts,np.stack([a/tau,t],-1),grid(*a.shape),
              (.72+.22*normal[:,:,0]-.14*normal[:,:,2]+.05*t).ravel())


def orchard_tree(mesh,rng,at,s,mat):
    base = np.array(at)
    lean = rng.uniform(-.21,.21,2)
    def stem(t):
        return base+s*np.array([lean[0]*t+.034*sin(5*t),t,lean[1]*t])
    wood(mesh,[stem(y) for y in (-.26,.02,.14,.58,.96,1.37,1.93)],
         s*np.array([.248,.164,.113,.085,.066,.045,.013]),14)
    for j in range(5):
        a=tau*j/5+rng.uniform(-.2,.2)
        out = np.array([sin(a),0,cos(a)])
        end=stem(-.065)+s*out*.32
        midpoint=stem(.05)+s*out*.14
        end[1]=float(ground(end[0],end[2]))-.037
        midpoint[1]=float(ground(midpoint[0],midpoint[2]))+.014
        wood(mesh,[stem(.275),midpoint,end],s*np.array([.056,.072,.012]),7)
        height = rng.uniform(.75,1.04)
        branch = stem(height)
        reach = s*rng.uniform(.42,.67)*out
        top = stem(rng.uniform(1.38,1.66))+reach
        fork = .51*branch+.49*top+out*s*.06
        wood(mesh,[branch,fork,.37*fork+.63*top,top],s*np.array([.053,.042,.022,.009]))
        twig = top+np.array([out[2],-.07,-out[0]])*s*.245
        wood(mesh,[fork,(twig+fork)*.5+out*.046*s,twig],s*np.array([.026,.016,.006]),7)
        radius = s*rng.uniform(.385,.50)
        globe(mesh,mat,top,[radius,radius*.91,radius],a,14,9,.049)
        globe(mesh,mat,twig,[radius*.70,radius*.65,radius*.68],a+.4,10,6,.057,.95)
    globe(mesh,mat,stem(1.87),[s*.58,s*.545,s*.58],s,20,13,.051)


def leaf(mesh,mat,root,theta,length,width,rise,bend,light,rows=5):
    t,u = np.meshgrid(np.linspace(0,1,rows+1),np.array([-1.,0.,1.]),indexing='ij')
    extent = width*(.015+.985*np.sin(pi*t)**.73)*(1+.08*np.cos(t*23.4))
    radial = length*t
    height = t*rise+bend*np.sin(t*pi)-.25*np.abs(u)*extent
    p = root+np.stack([radial*sin(theta)+extent*u*cos(theta),height,
                       radial*cos(theta)-extent*u*sin(theta)],-1)
    mesh.mesh(mat,p,np.stack([u*.5+.5,t],-1),grid(*t.shape),
              (light*(.77+.23*t-.08*u)).ravel())


def berry(mesh,center,size,phase=0,hero=False):
    n,m = (32,20) if hero else (14,10)
    a,t = np.meshgrid(np.linspace(0,tau,n+1),np.linspace(0,1,m+1))
    # Round the shoulders, taper to a soft point and dish the crown below the leaves.
    radius = np.sin(pi*t)**.96*(.45+.54*t)*size
    y = (-1+1.67*(.58*t+.42*(.5-.5*np.cos(pi*t)))-.109*t**12)*size
    p = center+np.stack([radius*np.sin(a+phase),y,radius*np.cos(a+phase)],-1)
    light = .905+.106*np.sin(a+phase-.6)*np.sin(pi*t)+.08*t
    mesh.mesh('fruit',p,np.stack([a/tau,t],-1),grid(*t.shape),light.ravel())
    for j in range(7):
        angle = j*tau/7+phase
        leaf(mesh,'leaves',center+np.array([0,.59*size,0]),angle,(.62+.09*sin(j*3))*size,
             .185*size,(.16 if j%2 else -.13)*size,.155*size,.92+.08*cos(angle),7 if hero else 3)
    if hero:
        wood(mesh,[center+size*np.array([x,h,z]) for x,h,z in [(0,.54,0),(.01,.79,.015),(.11,.96,.035)]],
             size*np.array([.071,.057,.036]),9)


def flower(mesh,at,size,theta,mat):
    for j in range(5):
        a = theta+j*tau/5
        leaf(mesh,mat,at,a,size,.41*size,size*(.34+.37*cos(a+theta)),.16*size,1.,3)
    globe(mesh,'pollen',at+[0,.16*size,0],[.32*size,.25*size,.32*size],0,7,4,.01)



def save_pickup(file, textures):
    # One opaque atlas keeps each of the 30 separately animated pickups to one primitive.
    from PIL import Image
    model,merged = Geometry(),Geometry()
    berry(model,np.zeros(3),.138,hero=True)
    atlas = Image.new('RGB',(1024,1024))
    for key,x,y,w in [('fruit',0,0,1024),('leaves',0,512,512),('bark',512,512,512)]:
        pad = 10
        tile = np.asarray(textures[key].resize((w-2*pad,512-2*pad),Image.Resampling.LANCZOS))
        atlas.paste(Image.fromarray(np.pad(tile,((pad,pad),(pad,pad),(0,0)),mode='edge')),(x,y))
        for p,uv,c,faces in model.parts[key]:
            uv = (uv*[w-pad*2,512-pad*2]+[x+pad,y+pad])/1024
            merged.parts['strawberry'].append((p,uv.astype('<f4'),c,faces))
    merged.save(file,{'strawberry':atlas})


def window_gardens(mesh):
    for x,z,yaw,w,d,floor,front in [
            (1.548,-1.403,atan2(-.724,.69),.67,.59,-.646,.225),
            (-.245,-3.01,-.08,.65,.58,-.254,.19),
            (4.88,.91,atan2(-.9,-.4),.75,.64,-.776,.255)]:
        facade=Room(mesh,(x,z),floor,yaw)
        def local(a,b,c):
            return np.array([a,b,c])@facade.rotation+facade.origin
        for side in (-1,1):
            for fraction in (.28,.72):
                ledge = front+d*(fraction-1)
                for i in range(-2,3):
                    base=local(side*(w*.5+.034),.112,ledge+i*.036)
                    globe(mesh,'hedge',base,[.035,.027,.033],i,8,5,.04)
                    flower(mesh,base+[0,.019,0],.026,.6*i,'cherry' if i%2 else 'blossom')
            # A climbing rose trails over the corners of each timber gable.
            for j in range(19):
                t=j/18
                base=local(side*(w+.053)*(1-t*.76),.50+.36*t,front+.096)
                leaf(mesh,'leaves',base,yaw+side*(.46 if j%2 else -.78),.06,.025,
                     -.097 if j%2 else -.051,.021,.92,4)
                if j%3==0:
                    flower(mesh,base+[0,.007,0],.039,t*8,'blossom' if j%2 else 'cherry')
        if x==1.548:
            for angle in (.43,.83,1.86,2.7,3.85,4.45,5.46,5.93):
                root=local(.694*sin(angle),.004,.694*cos(angle))
                globe(mesh,'hedge',root,[.077,.054,.077],angle)
                for j in range(3):
                    theta = angle+tau*j/3
                    flower(mesh,root+[.04*sin(theta),.045,.04*cos(theta)],.034,
                           theta,'peach' if j==2 else 'cherry')


def build_orchard(folder,walk):
    textures = plants()
    save_pickup(folder.parent/'pickup.glb',textures)
    mesh=Geometry()
    window_gardens(mesh)
    rng=np.random.default_rng(217)
    for i,(x,z,s) in enumerate(ORCHARD):
        floor = float(ground(x,z))
        if walk.query([x,z])[0]<.22*s or shore(x,z)<.15:
            continue
        orchard_tree(mesh,rng,[x,floor-.018,z],s,['lime','pear','pine','pear','lime'][i%5])
    # Low, hazy headlands leave long glimpses of open water between them.
    for a,distance,width,h in [(-1.23,14,4.9,1.84),(-.37,18,3.1,1.64),
                                (.42,15.5,3.92,1.79),(1.34,19,5.3,2.3),
                                (2.39,17,3.9,1.92),(-2.84,16,3.8,1.53)]:
        for j in range(-2,3):
            t=a+.31*j*width/distance
            p=np.array([distance*sin(t),SEA-.32,distance*cos(t)])
            globe(mesh,'mist',p,[width*.44,h*rng.uniform(.69,1.09)*(1-.21*abs(j)),width*.44],
                  t,22,11,.067)
            globe(mesh,'sand',p+[0,.23,0],[width*.47,.15,width*.47],t,23,6,.031)
        # Small tree silhouettes give the far shoreline a readable scale.
        travel=np.array([sin(a),0,cos(a)])
        across=np.array([cos(a),0,-sin(a)])
        for j in range(-5,6):
            scale=1-.112*abs(j)
            p=travel*distance+across*(width*j*.15)+np.array([0,SEA+h*scale*.77-.21,0])
            r=width*.152*scale
            globe(mesh,'mist',p,[r,r*rng.uniform(1.,1.52),r],j,12,7,.07,.91)
    # Warm rock outcrops follow the same contour as the animated surf.
    candidates=rng.uniform([-3.6,-4.8],[6.2,2.1],(8600,2))
    x,z=candidates.T
    sea=shore(x,z)
    for x,z in candidates[(sea>-.09)&(sea<.035)][::3]:
        r=rng.uniform(.043,.18)
        globe(mesh,'cliff',np.array([x,SEA-.031,z]),[r,.96*r,r*1.21],x,11,7,.093)
    # Plant the verge and leave the middle of the paving, camera and fruit trail clear.
    x,z=candidates.T
    dist=pathdata(x,z)[0]
    clear=walk.query(candidates)[0]
    valid=(sea>.154)&(dist>.345)&(dist<1.19)
    for a,b,r in CASTLES+[(LOUNGER[0],LOUNGER[1],.25),(BOUQUET[0],BOUQUET[1],.11)]:
        valid &= np.hypot(x-a,z-b)>r+.036
    for i in rng.permutation(np.where(valid & (clear>.14) & (dist>.52))[0])[:163]:
        a,b=candidates[i]
        r=min(rng.uniform(.083,.278),clear[i]*.91)
        if any(np.hypot(x-a,z-b)<radius+r for x,z,radius in CASTLES):
            continue
        if .55-r<a<1.12+r and .47-r<b<.62+r:
            continue
        p=np.array([a,ground(a,b)-.029,b])
        globe(mesh,'hedge',p,[r,r*rng.uniform(.71,1.08),r*.89],a+b,11,7,.051)
    for i in rng.permutation(np.where(valid & (dist<.71))[0])[:326]:
        a,b=candidates[i]
        base=np.array([a,ground(a,b)-.012,b])
        s=rng.uniform(.048,.105) if clear[i]>.061 else rng.uniform(.031,.056)
        angle=rng.uniform(0,tau)
        for j in range(5):
            theta=angle+j*tau/5
            leaf(mesh,'leaves',base,theta,s*rng.uniform(.64,1.13),.31*s,
                 rng.uniform(.24,.87)*s,.29*s,rng.uniform(.76,1.),4)
        if rng.random()<.14 and clear[i]>.115:
            berry(mesh,base+[0,s*.71,0],s*.385,angle)
        elif rng.random()<.74:
            flower(mesh,base+[0,s*.76,0],s*.46,angle,rng.choice(['cherry','peach','blossom','blossom']))
    mesh.save(folder/'orchard.glb',textures)
    garden=Model()
    lounger(garden)
    cliff_flowers(garden)
    garden.save(folder.parent/'cliff-garden.glb')


def build(world,panorama):
    folder=world/'dream-house'
    folder.mkdir(exist_ok=True,parents=True)
    walk=write_course(world)
    build_land(folder)
    build_castle(folder,panorama)
    build_orchard(folder,walk)
