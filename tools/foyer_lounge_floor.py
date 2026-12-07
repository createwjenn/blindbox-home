"""The lower window lounge: a single floor surface with an inlaid textile map."""
import numpy as np
from PIL import Image, ImageDraw

from foyer_architecture import Surface

FLOOR = -1.422
X_RANGE = (-1.38, 1.60)
Z_RANGE = (-5.30, .73)
RUG_X = (.035, 1.12)
RUG_Z = (-3.47, -1.43)


def rug_image(width, height):
    # A woven floral field, narrow guard stripes and a vine border using the
    # muted claret, flax and olive tones visible between the original chairs.
    img = Image.new('RGB', (width, height), (107, 87, 78))
    draw = ImageDraw.Draw(img)
    for inset, color, weight in [(1,'#b5a58b',3), (5,'#62564d',3), (9,'#b3a08a',2),
                                 (14,'#716957',17), (31,'#c1ad8f',3), (36,'#64574b',3)]:
        draw.rectangle((inset,inset,width-1-inset,height-1-inset),outline=color,width=weight)
    def rosette(x, y, radius, color, petals):
        t = np.linspace(0, 2*np.pi, 97)
        r = radius * (.77+.23*np.cos(petals*t))
        draw.polygon(list(zip(x+r*np.cos(t),y+r*np.sin(t))),fill=color)
        draw.ellipse((x-radius*.26,y-radius*.26,x+radius*.26,y+radius*.26),fill='#a99a7a')
    for x in range(23, width-23, 23):
        for y in (23,height-24):
            rosette(x,y,7,'#c1ad8c',4)
    for y in range(23, height-23, 23):
        for x in (23,width-24):
            rosette(x,y,7,'#c1ad8c',4)
    for row,y in enumerate(range(62,height-48,32)):
        for x in range(60+(row%2)*22,width-48,44):
            rosette(x,y,10,'#9b9a7c' if row%2 else '#b8a188',6)
            draw.arc((x-27,y-24,x+1,y+2),0,95,fill='#b3a58b',width=2)
            draw.arc((x-1,y-2,x+27,y+24),180,275,fill='#73735b',width=2)
    a=np.asarray(img,dtype=float)
    y,x=np.indices((height,width))
    nap=np.random.default_rng(32).normal(0,3.5,(height,width))+1.8*np.cos(x*2.7)+1.4*np.sin(y*2.3)
    return Image.fromarray(np.uint8(np.clip(a+nap[:,:,None],0,255)))


def build_floor(folder, doc, primitive, arrangement):
    size=(1024,2048)
    x,z=np.meshgrid(np.linspace(*X_RANGE,size[0]),np.linspace(*Z_RANGE,size[1]))
    rng=np.random.default_rng(75)
    cloud=Image.fromarray(rng.integers(60,195,(42,24),dtype='uint8')).resize(size,Image.Resampling.BICUBIC)
    stone=(np.asarray(cloud,dtype=float)-128)*.12+rng.normal(0,1.2,x.shape)
    # Light from the window wall and fine recessed joints in the limestone.
    joints=np.minimum(abs((x+.405)%.81-.405),abs((z+.585)%1.17-.585))
    light=stone+6*(x-.3)-9*np.exp(-(joints/.0028)**2)
    image=Image.fromarray(np.uint8(np.clip(np.array([170,160,144])+light[:,:,None],0,255)))
    def pixel(x,z):
        return (round((x-X_RANGE[0])/(X_RANGE[1]-X_RANGE[0])*(size[0]-1)),
                round((z-Z_RANGE[0])/(Z_RANGE[1]-Z_RANGE[0])*(size[1]-1)))
    x0,y0=pixel(RUG_X[0],RUG_Z[0])
    x1,y1=pixel(RUG_X[1],RUG_Z[1])
    rug=rug_image((x1-x0)*2,(y1-y0)*2).resize((x1-x0,y1-y0),Image.Resampling.LANCZOS)
    image.paste(rug,(x0,y0))
    # Ground each leg assembly with the diffuse contact visible in the capture.
    shade=np.ones(x.shape)
    for cx,cz,yaw,length,_ in [*arrangement,(.49,-2.60,0,.24,0)]:
        dx,dz=x-cx,z-cz
        a=dx*np.cos(yaw)-dz*np.sin(yaw)
        b=dx*np.sin(yaw)+dz*np.cos(yaw)
        dz_half=.43 if length==.24 else .15
        d2=np.maximum(0,abs(a)-length*.38)**2+np.maximum(0,abs(b)-dz_half)**2
        shade*=1-.23*np.exp(-d2/.008)
    image=Image.fromarray(np.uint8(np.asarray(image)*shade[:,:,None]))
    # Subdivide the plane so near-plane clipping on the stairs stays local.
    mesh=Surface()
    for a,b in zip(np.linspace(*X_RANGE,9)[:-1],np.linspace(*X_RANGE,9)[1:]):
        for c,d in zip(np.linspace(*Z_RANGE,17)[:-1],np.linspace(*Z_RANGE,17)[1:]):
            p=np.array([[a,FLOOR,c],[a,FLOOR,d],[b,FLOOR,d],[b,FLOOR,c]])
            uv=np.column_stack(((p[:,0]-X_RANGE[0])/(X_RANGE[1]-X_RANGE[0]),
                                (p[:,2]-Z_RANGE[0])/(Z_RANGE[1]-Z_RANGE[0])))
            mesh.quad(p,uv)
    mesh.save(folder/'lounge-floor.glb',doc,primitive,image)
