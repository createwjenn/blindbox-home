"""Timber guest rooms and planting for the main open-air pavilion."""
import numpy as np
from PIL import Image

from villa_hillside import Geometry, smooth

# Control points on the original panorama, expressed in a 920x650 crop of
# its 2000x1000 contact sheet (left 200, top 50). They trace the lower
# terrace to preserve the original paving around the pavilion foundations.
BASE = [(46,475),(85,493),(111,505),(149,525),(196,544),(255,566),
        (325,589),(379,600),(423,602),(460,607),(510,583),(550,540),
        (622,540),(697,531),(760,516),(811,499),(857,494),(882,486)]


def trace(points, x):
    a=np.asarray(points)
    return np.interp(x,a[:,0],a[:,1])


def photo_xy(u,v):
    return 2000*u-200,1000*v-50


def stabilize_woods(u,v,xyz,rays):
    x,y=photo_xy(u,v)
    # The scan mixes foreground leaves with sky at the same azimuth. Put
    # this treeline on a continuous distant surface behind the new architecture.
    sector=smooth((x+45)/90)*smooth((1025-x)/144)
    lower=trace(BASE,x)
    strength=sector*smooth((lower+78-y)/50)
    # Above the pavilion the canopy is a distant layer. At its feet continue
    # the measured pavement, with relief from the deck mesh in front.
    horizontal=np.hypot(rays[:,:,0],rays[:,:,2])
    distance=21/np.maximum(.38,horizontal)
    pavement=.54/np.maximum(.001,-rays[:,:,1])
    floor_mix=smooth((y-lower+12)/58)
    distance=1/((1-floor_mix)/distance+floor_mix/pavement)
    # Across the pond the scan placed high foliage immediately beside the
    # viewer. It used to cross the pavilion as elongated green triangles.
    # Transition the overhead canopy to the woodland distance. At the
    # shoreline keep the water, lotus leaves, decking and ground plants.
    pond_side=smooth((u-.51)/.065)*smooth((1.03-u)/.08)
    overhead=pond_side*smooth((.579-v)/.11)
    distance=(1-overhead)*distance+overhead*17/np.maximum(.38,horizontal)
    strength=np.maximum(strength,overhead)
    old=np.linalg.norm(xyz,axis=2)
    return rays/((1-strength)/np.maximum(.01,old)+strength/distance)[:,:,None], strength


def woodland_backfill(photo):
    # Behind both pitches use an unbroken slice of native canopy. Filling
    # only the exact roof outline leaves a second roof-shaped cutout in the
    # distant trees as soon as the observer moves off the capture centre.
    source=np.asarray(photo)
    pixels=source.copy()
    h,w=pixels.shape[:2]
    x=2000*(np.arange(w)+.5)/w-200
    longitude=(np.arange(w)+.5)/w
    # The original canopy above the actual roofline contains the finest
    # branches. Only backfill the architecture and a narrow silhouette margin.
    roof=trace([(0,203),(122,199),(155,149),(194,103),(237,79),(325,54),
                (345,136),(388,142),(449,154),(532,199),(550,210),(1000,210)],longitude*1000)
    sector=smooth((x+45)/90)*smooth((1025-x)/144)
    sill=trace(BASE,x)
    # Use woodland at its original angular resolution. Distribute overlapping
    # native strips behind the now-modelled architecture; one stretched strip
    # made the upright branches behind both roofs look like horizontal streaks.
    sources=[(.073,.249,.727),(.231,.401,.740),(.380,.554,.719),(.535,.656,.753)]
    weights=np.array([smooth((longitude-lo)/.021)*smooth((hi-longitude)/.021)
                      for lo,hi,_ in sources])
    total=weights.sum(axis=0)
    src=[((origin+longitude-lo)*w).astype(int)%w for lo,_,origin in sources]
    for row in range(h):
        v=(row+.5)/h
        mix=sector*smooth((sill+20-(1000*v-50))/42)*smooth((500*v-roof+13)/10)
        # Transition from tree crowns into dense understory below the eaves.
        # Continue through distinct rows of the source at every height.
        sy=int(h*np.interp(v,[0,.30,.50,.72,1],[0,.30,.47,.536,.539]))
        incoming=np.zeros((w,3),dtype=np.float32)
        for idx,weight in zip(src,weights):
            incoming+=source[sy,idx]*weight[:,None]
        incoming/=np.maximum(total[:,None],.001)
        mix*=np.minimum(total,1)
        pixels[row]=source[row]*(1-mix[:,None])+incoming*mix[:,None]
    return Image.fromarray(pixels)


def plant_trees(model,photo):
    """Branching crowns between the roof silhouette and the distant panorama."""
    rng=np.random.default_rng(1472)
    def stem(p,q,r0,r1):
        axis=q-p
        side=np.cross(axis,[0,0,1]); side/=np.linalg.norm(side)
        across=np.cross(axis,side); across/=np.linalg.norm(across)
        ring=np.linspace(0,2*np.pi,9)
        directions=np.cos(ring)[:,None]*side+np.sin(ring)[:,None]*across
        points=np.vstack((p+r0*directions,q+r1*directions))
        uv=[(a/8,b) for b in [0,1] for a in range(9)]
        faces=[[i,i+1,i+9,i+9,i+1,i+10] for i in range(8)]
        model.mesh('trunk',points,uv,faces,np.tile(.78+.16*np.cos(ring),2))
    def tuft(p,width):
        # Terminal twigs carry alternating pairs of glossy broad leaves.
        # Keep the crowns airy and give each leaf a curved, drooping silhouette.
        for j in range(7):
            a=j*2.40+rng.uniform(-.35,.35)
            out=np.array([np.cos(a),0,np.sin(a)])
            lateral=np.array([-out[2],0,out[0]])
            end=p+width*(out*rng.uniform(.72,1.14)+[0,rng.uniform(-.45,.58),0])
            stem(p,end,.010,.003)
            for k,t in enumerate(np.linspace(.12,.98,8)):
                base=p+(end-p)*t
                direction=lateral*(-1 if k%2 else 1)*.82+out*.57
                side=np.array([-direction[2],0,direction[0]])
                length=rng.uniform(.12,.24)*(1.15-.30*t)
                coords=[];uv=[];shade=[];faces=[]
                light=rng.uniform(.65,1.12)
                for n,f in enumerate((0,.20,.45,.72,1)):
                    axis=base+length*(direction*f+[0,.21*np.sin(np.pi*f)-.24*f*f,0])
                    half=length*(.003+.20*np.sin(np.pi*f)**.82)
                    coords.extend([axis-half*side,axis+[0,half*.36,0],axis+half*side])
                    uv.extend([(f,0),(f,.5),(f,1)])
                    shade.extend(light*v for v in (.80,.99,.92))
                    if n: faces.extend(3*n+i for i in (-3,-2,0,-2,1,0,-2,-1,1,-1,2,1))
                model.mesh('canopy',coords,uv,faces,shade)
    for x,z,h in [(-5.8,2.9,4.0),(-6.7,.4,5.4),(-6.9,-2.4,4.2),
                  (-5.1,-5.6,5.4),(-2.7,-7.2,4.8),(.2,-7.6,5.6),(2.8,-6.9,4.7)]:
        base=np.array([x,-.62,z]); shoulder=base+[rng.uniform(-.28,.28),h*.67,rng.uniform(-.3,.3)]
        stem(base,shoulder,.105,.062)
        for j in range(8):
            a=j*2.4+rng.uniform(-.35,.35);ray=np.array([np.cos(a),0,np.sin(a)])
            branch=shoulder+ray*rng.uniform(.45,1.18)+[0,h*rng.uniform(.10,.23),0]
            stem(shoulder,branch,.044,.016)
            for n in range(4):
                b=a+rng.uniform(-1.2,1.2)
                tip=branch+[np.cos(b)*.5,rng.uniform(.14,.53),np.sin(b)*.5]
                stem(branch,tip,.018,.006)
                tuft(tip,rng.uniform(.34,.60))
    # The crop contains the dappled bark beside the original glass wing.
    bark=photo.crop((222,245,261,415)).resize((96,256),Image.Resampling.LANCZOS)
    from villa_grove import lamina_texture
    return {'trunk':bark,'canopy':lamina_texture()}


def build_pavilion(folder,photo,wetness):
    from villa_rooms import build_room, room_materials
    model=Geometry()
    # Foot of the front posts in the original GLB (X/Z capture axes).
    # The bed and glass door positions are authored inside these footprints.
    wings=[((-2.364,1.604),(-1.059,-.093),-.39,.91,1.15,True),
           ((-2.014,-1.666),(.100,-3.963),-.395,1.16,1.27,False)]
    for left,right,floor,depth,height,gable in wings:
        left,right=np.array(left),np.array(right)
        span=left-right
        width=np.linalg.norm(span)
        x_axis=span/width
        inward=np.array([-x_axis[1],x_axis[0]])
        center=(left+right)/2+inward*depth
        yaw=np.arctan2(-x_axis[1],x_axis[0])
        build_room(model,center,floor-.13*height,yaw,width/2,depth,height,gable=gable)
    # Laid stone beneath and between the wings covers the gap left by the
    # original scan. Stop at the existing photographed paving along the pond.
    from villa_rooms import Room
    court=Room(model,(-1.74,-.82),-.552,-2.40)
    for j in range(11):
        for k in range(17):
            x=(k-8)*.365+(j%2)*.175; z=-1.17+j*.262
            xx,_,zz=np.array([x,0,z])@court.rotation+court.origin
            if xx>.36 or zz>1.8 or zz< -4.25:
                continue
            tone=.96+.034*np.sin(j*8.7+k*3.5)
            court.box('garden-slate',x-.184,x+.184,-.075,0,z-.132,z+.132,tone)
    materials=room_materials(photo)
    materials.update(plant_trees(model,photo))
    from villa_pond_trees import plant_bank
    materials.update(plant_bank(model,wetness))
    model.save(folder/'main-pavilion.glb',materials)
