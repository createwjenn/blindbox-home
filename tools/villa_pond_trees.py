"""Pond-bank planting and the contact line between photographed ground and distant woods."""
import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter
from villa_hillside import smooth, add_shrub
from villa_grove import plantain, lamina_texture
from villa_pond import water_plane

# Surveyed soil contacts in the source panorama. The high fan of leaves on the
# near island and the rain tree on the right used to occupy a single depth strip.
CONTACT = [
    (.521,.550),(.537,.566),(.550,.602),(.568,.640),(.598,.650),
    (.622,.644),(.639,.595),(.653,.563),(.668,.544),(.725,.542),
    (.775,.540),(.842,.542),(.888,.544),(.918,.547),(.941,.549),
    (.965,.545),(.984,.541),
]


def bank_surface(u,v,rays,xyz):
    lo,hi=np.array(CONTACT).T
    contact=np.interp(u,lo,hi)
    sector=(u>=lo[0])&(u<=lo[-1])
    sky=sector & (v<contact)
    # Place only the soil and low planting directly at the bank. Do not
    # interpolate a trunk from this distance to the remote canopy above it.
    t=sector*smooth((contact+.054-v)/.048)
    depth=.58/np.maximum(.02,-rays[:,:,1])
    actual=np.linalg.norm(xyz,axis=2)
    result=rays/((1-t)/np.maximum(actual,.01)+t/depth)[:,:,None]
    return result,sky


def distant_woods(photo):
    """Backfill behind the modelled trees, using native woodland across the water."""
    rgb=np.asarray(photo);h,w=rgb.shape[:2]
    out=rgb.copy()
    u=(np.arange(w)+.5)/w
    # Avoid the near banana fan, the photographed little roof, and the near
    # rain-tree trunk. Native angular scale keeps the distant trees upright.
    for start,end,source in [(.512,.698,.706),(.896,.995,.746)]:
        idx=np.flatnonzero((u>=start)&(u<=end))
        sx=((source+u[idx]-start)*w).astype(int)
        fade=smooth((u[idx]-start)/.013)*smooth((end-u[idx])/.012)
        for y in range(int(.115*h),int(.78*h)):
            v=(y+.5)/h
            weight=fade*smooth((v-.115)/.08)*smooth((.78-v)/.055)
            # The stand continues down behind the 3-D bank, so a sideways
            # view cannot uncover a second reflection, boardwalk or tree base.
            sy=int(h*np.interp(v,[0,.47,.55,.79],[0,.47,.511,.538]))
            out[y,idx]=rgb[y,idx]*(1-weight[:,None])+rgb[sy,sx]*weight[:,None]
    # Behind the exposed far bank extend the forest floor a little below its
    # photographed contact, since the camera can see it from above the pond.
    idx=np.flatnonzero((u>=.680)&(u<=.906))
    fade=smooth((u[idx]-.680)/.018)*smooth((.906-u[idx])/.014)
    for y in range(int(.513*h),int(.78*h)):
        v=(y+.5)/h
        a=fade*smooth((v-.513)/.032)*smooth((.78-v)/.055)
        sy=int(h*np.interp(v,[.513,.56,.78],[.506,.515,.537]))
        out[y,idx]=out[y,idx]*(1-a[:,None])+rgb[sy,idx]*a[:,None]
    return Image.fromarray(out)


def bark_image():
    rng=np.random.default_rng(214)
    noise=rng.normal(size=(512,256))
    def noise_field(shape):
        field=gaussian_filter(noise,shape,mode='wrap')
        return field/max(field.std(),.001)
    grain=11*noise_field((21,1.5))+5*noise_field((4,1))+4*noise_field((38,7))+noise*2
    return Image.fromarray((np.array([106,97,73])+grain[:,:,None]).clip(0,255).astype('u1'))


def rain_tree(model,root,height,seed):
    rng=np.random.default_rng(seed);up=np.array([0.,1.,0.])
    def limb(p,q,r0,r1,rooted=False):
        direction=(q-p)/np.linalg.norm(q-p)
        side=np.cross(direction,[0.,0.,1.]); side/=np.linalg.norm(side)
        other=np.cross(direction,side)
        angles=np.linspace(0,2*np.pi,13)
        rings=np.outer(np.cos(angles),side)+np.outer(np.sin(angles),other)
        bend=side*rng.uniform(-.068,.068)*np.linalg.norm(q-p)
        points=[];uv=[];light=[];faces=[]
        for k,t in enumerate((0,.13,.42,.73,1)):
            radius=(1-t)*r0+t*r1
            flare=(1+(.8+.32*np.cos(5*angles))*(1-t)**8) if rooted else np.ones_like(angles)
            points.extend(p+(q-p)*t+bend*np.sin(np.pi*t)+rings*(radius*flare)[:,None])
            uv.extend([(i/12,t*np.linalg.norm(q-p)/.7) for i in range(13)])
            light.extend(.74+.20*np.cos(angles-.65))
            if k:
                for i in range(12):
                    a=(k-1)*13+i;faces.extend([a,a+1,a+13,a+1,a+14,a+13])
        model.mesh('pond-bark',points,uv,faces,light)
    def spray(p,out,scale):
        across=np.cross(up,out);length=scale*rng.uniform(.65,1.06)
        tip=p+out*length+up*rng.uniform(-.12,.2)*scale
        limb(p,tip,.014*scale,.005*scale)
        pts=[];uv=[];faces=[];light=[]
        for i,t in enumerate(np.linspace(.09,1,11)):
            direction=(out*.51+across*(1 if i%2 else -1)*.84)
            side=np.cross(up,direction)
            size=scale*rng.uniform(.21,.39);base=p+(tip-p)*t
            tone=rng.uniform(.76,1.08);start=len(pts)
            for k,f in enumerate((0,.22,.54,.81,1)):
                mid=base+size*(direction*f+up*(.19*np.sin(np.pi*f)-.17*f*f))
                width=size*(.002+.225*np.sin(np.pi*f)**.83)
                pts.extend([mid-side*width,mid+up*width*.36,mid+side*width])
                uv.extend([(f,0),(f,.5),(f,1)])
                light.extend(tone*l for l in (.85,1,.92))
                if k:faces.extend(start+3*k+j for j in (-3,-2,0,-2,1,0,-2,-1,1,-1,2,1))
        model.mesh('pond-leaves',pts,uv,faces,light)
    root=np.asarray(root);fork=root+height*np.array([-.052,.39,.024])
    limb(root,fork,.052*height,.038*height,True)
    for j in range(6):
        a=2.40*j+seed*.13
        radial=np.array([np.cos(a),0,np.sin(a)])
        arm=fork+height*(radial*rng.uniform(.15,.27)+up*rng.uniform(.22,.38))
        limb(fork,arm,.031*height,.017*height)
        for k in range(4):
            b=a+(k-1.5)*.58
            out=np.array([np.cos(b),0,np.sin(b)])
            end=arm+height*(out*rng.uniform(.13,.23)+up*rng.uniform(.06,.22))
            limb(arm,end,height*.014,height*.005)
            for n in range(8):
                c=b+n*2.4
                spray(end,np.array([np.cos(c),0,np.sin(c)]),height*rng.uniform(.075,.14))


def forest_floor(model,wetness):
    # Continue the soil under the bank to close its silhouette at low angles.
    # Under water, keep the soil below the existing pond bed and surface.
    u=np.linspace(CONTACT[0][0],CONTACT[-1][0],172)
    angle=(u-.75)*2*np.pi
    directions=np.column_stack((np.cos(angle),np.zeros(len(u)),np.sin(angle)))
    samples=np.linspace(.2,12,320)
    probe=directions[:,None,:]*samples[None,:,None]
    wet=wetness(probe.reshape(-1,3)).reshape(probe.shape[:2])>0
    start=np.maximum(3.7,np.max(np.where(wet,samples,0),axis=1)+.32)
    f=np.linspace(0,1,60)
    radius=np.broadcast_to(.55+18.45*f,(len(u),len(f)))
    pos=directions[:,None,:]*radius[:,:,None]
    rise=smooth((radius-start[:,None]+.13)/.47)
    pos[:,:,1]=-1.23+rise*(.60+.08*f*np.sin(pos[:,:,0]*.42+pos[:,:,2]*.7))
    g=np.arange(radius.size).reshape(radius.shape)
    a,b,c,d=g[:-1,:-1],g[1:,:-1],g[:-1,1:],g[1:,1:]
    model.mesh('bank-loam',pos,pos[:,:,[0,2]]*.83,np.stack((a,c,b,b,c,d),axis=-1))
    rng=np.random.default_rng(723)
    for _ in range(460):
        heading=rng.uniform(u[0],u[-1]); near=np.interp(heading,u,start)
        r=near+rng.uniform(.44,6.4);theta=(heading-.75)*2*np.pi
        x,z=r*np.cos(theta),r*np.sin(theta)
        size=rng.uniform(.26,.64)
        # The bridge runs out to the bank around u=.76; leave its landing clear.
        if abs(heading-.761)<.021 and r<near+1.2: continue
        add_shrub(model,(x,-.68,z),size,rng.uniform(.22,.57),rng)
    rng=np.random.default_rng(722);noise=rng.normal(size=(512,512))
    coarse=gaussian_filter(noise,9,mode='wrap')
    scale=7*coarse/coarse.std()+4*noise
    return Image.fromarray((np.array([62,58,34])+scale[:,:,None]).clip(0,255).astype('u1'))


def bridge_planks(model):
    from villa_rooms import Room
    # The four deck corners on the source panorama, along the island
    # footbridge visible between the tree clump and the opposite bank.
    def corner(u,v):return water_plane(np.array(u),np.array(v),-.58)
    a,b=corner(.633,.556),corner(.637,.573)
    c,d=corner(.762,.534),corner(.762,.546)
    room=Room(model,(0,0),0,0)
    step=np.linalg.norm((c+d-a-b)/2)/36
    for j in range(36):
        t=(j+.5)/36
        left=a*(1-t)+t*c;right=b*(1-t)+t*d
        # Follow the surveyed quadrilateral; leave only a narrow joint.
        t0=(j+.012)/36;t1=(j+.988)/36
        corners=np.array([a*(1-t0)+c*t0,b*(1-t0)+d*t0,
                          b*(1-t1)+d*t1,a*(1-t1)+c*t1])
        corners[:,1]+=.018
        length=np.linalg.norm(right-left)
        room.quad('teak-heart',corners,[(0,0),(length*2,0),(length*2,step*3),(0,step*3)],
                  .84+.10*np.sin(j*4.2))
    for a,b in [(a,c),(b,d)]:
        room.beam('teak-heart',a-[0,.042,0],b-[0,.042,0],.065,.092,.75)


def plant_bank(model,wetness):
    rng=np.random.default_rng(460)
    def ground(u,v):
        return water_plane(np.asarray(u),np.asarray(v),-.58)
    bridge_planks(model)
    # The central fan grows from the near island, with no trunks in the pool.
    for u,v,h in [(.591,.647,1.65),(.610,.646,1.42),(.575,.647,.81),
                  (.627,.635,.72),(.554,.619,.51)]:
        plantain(model,ground(u,v),h,rng)
    for u,v,h,seed in [(.930,.546,3.85,51),(.811,.534,3.6,70),
                       (.713,.531,3.4,36),(.964,.533,3.8,85)]:
        rain_tree(model,ground(u,v)-[0,.14,0],h,seed)
    for u,v,h in [(.668,.535,.72),(.689,.536,.60),(.733,.534,.77),
                  (.773,.535,.58),(.855,.537,.64),(.883,.538,.81),
                  (.906,.545,.62),(.947,.547,.63),(.967,.543,.55)]:
        plantain(model,ground(u,v),h,rng)
    return {'leaf':lamina_texture(),'plantain':lamina_texture(),'pond-bark':bark_image(),'pond-leaves':lamina_texture(),
            'bank-loam':forest_floor(model,wetness)}
