"""Timber-framed guest villas, authored in local coordinates with the garden at -Z."""
import math

import numpy as np
from PIL import Image
from scipy import ndimage


def room_materials(photo):
    rng = np.random.default_rng(2816)
    n = 512
    yy, xx = np.indices((n,n))
    noise = rng.normal(size=(n,n))
    def grain(sigma):
        a=ndimage.gaussian_filter(noise,sigma,mode='wrap')
        return a/max(a.std(),.001)
    def tile(rgb,field):
        return Image.fromarray(np.clip(np.array(rgb)+field[...,None],0,255).astype('u1'))
    # Extract thatch from the clean, sunlit roof plane in the supplied panorama.
    # Coordinates correspond to the surveyed 2000x1000 contact sheet.
    box=np.array([750,331,824,362])*np.array([photo.width/2000,photo.height/1000]*2)
    patch=np.asarray(photo.crop(tuple(box.astype(int))).convert('L').resize((256,256)),float)
    patch=np.block([[patch,patch[:,::-1]],[patch[::-1],patch[::-1,::-1]]])
    reeds=.42*(patch-ndimage.gaussian_filter(patch,20))+14*grain((17,.85))+7*grain((45,3))
    wood=10*grain((1.3,36))+7*grain((5,54))+2*grain(.6)
    cloth=.8*grain(.7)+.9*np.cos(xx*np.pi/2)+.7*np.cos(yy*np.pi/2)
    pattern=np.cos(2*np.pi*xx/64)*np.cos(2*np.pi*yy/64)
    inlay=15*(abs(pattern)>.63)+5*np.cos(yy*np.pi/4)
    def crop_at(left,top,right,bottom):
        return photo.crop(tuple((np.array([left,top,right,bottom])*np.array(
            [photo.width/2000,photo.height/1000]*2)).astype(int)))
    # Two small framed prints hanging on the back wall in the villa photograph.
    art=crop_at(786,465,801,477).resize((128,104),Image.Resampling.LANCZOS)
    sky=np.asarray(crop_at(1540,350,1670,504).resize((192,256)),float)
    reflection=Image.fromarray((sky*.34+[112,135,128]).clip(0,255).astype('u1'))
    course=yy//105
    edge=np.minimum(np.minimum((xx+course*98)%208,208-(xx+course*98)%208),
                    np.minimum(yy%105,105-yy%105))
    stone=7*grain(6)+5*grain(.7)-42*np.exp(-((edge/2)**2))+6*np.exp(-((edge-3)/1.9)**2)
    return {'teak-heart' :tile((132,77,45),wood),'teak-edge':tile((170,107,60),wood*.8),
            'reeds':tile((164,133,91),reeds),'woven-soffit':tile((149,101,56),
              5*grain((12,1))+10*np.cos((xx+yy)*np.pi/8)*np.cos((xx-yy)*np.pi/8)),
            'limewash':tile((228,218,193),3*grain(20)+1.4*grain(.9)),
            'sandstone':tile((148,139,111),stone),'garden-slate':tile((109,113,103),4*grain(.85)+7*grain(15)),
            'bed-linen':tile((251,248,239),cloth),'pillow-piping':tile((226,221,204),cloth),
            'bed-runner':tile((140,94,49),inlay+cloth),'brass':tile((199,157,81),2*grain(4)),
            'glazing':reflection,'framed-print':art,
            'lamp-shade':tile((239,211,153),3*np.cos(xx*np.pi/3)+grain(1))}


class Room:
    def __init__(self, model, center, base, yaw):
        self.model=model
        self.origin=np.array([center[0],base,center[1]])
        c,s=math.cos(yaw),math.sin(yaw)
        self.rotation=np.array([[c,0,-s],[0,1,0],[s,0,c]])

    def mesh(self,mat,points,uv,faces,shade):
        self.model.mesh(mat,np.asarray(points)@self.rotation+self.origin,uv,faces,shade)

    def quad(self,mat,points,uv=None,shade=1.):
        self.mesh(mat,points,uv if uv is not None else [(0,1),(1,1),(1,0),(0,0)],
                  [0,1,2,0,2,3],shade)

    def beam(self,mat,start,end,width,depth,shade=1.):
        """A solid rectangular timber with grain following its length."""
        a,b=np.array(start,float),np.array(end,float)
        axis=b-a
        length=np.linalg.norm(axis); unit=axis/length
        ref=[0,0,1] if abs(unit[1])>.98 else [0,1,0]
        side=np.cross(unit,ref); side*=.5*width/np.linalg.norm(side)
        normal=np.cross(unit,side);normal*=.5*depth/np.linalg.norm(normal)
        rim=[-side-normal,side-normal,side+normal,-side+normal]
        for k in range(4):
            p,q=rim[k],rim[(k+1)%4]
            face_normal=(p+q)/np.linalg.norm(p+q)
            light=.80+.15*face_normal[1]-.06*face_normal[2]
            self.quad(mat,[a+p,b+p,b+q,a+q],[(0,0),(length*1.9,0),
                      (length*1.9,np.linalg.norm(p-q)*3),(0,np.linalg.norm(p-q)*3)],shade*light)
        self.quad(mat,[a+p for p in rim],shade=.75*shade)
        self.quad(mat,[b+p for p in rim],shade=.86*shade)

    def box(self,mat,x0,x1,y0,y1,z0,z1,shade=1.):
        self.beam(mat,(x0,(y0+y1)/2,(z0+z1)/2),(x1,(y0+y1)/2,(z0+z1)/2),
                  z1-z0,y1-y0,shade)

    def cushion(self,mat,center,sizes,shade=1.,softness=.35,tilt=0):
        """Closed rounded upholstery; puff the centre and roll the edges into a seam."""
        lat=np.linspace(-np.pi/2,np.pi/2,19)[:,None]
        lon=np.linspace(0,2*np.pi,49)[None,:]
        def rounded(a,power):
            return np.sign(a)*abs(a)**power
        ring=rounded(np.cos(lat),softness)
        x=ring*rounded(np.cos(lon),softness)*sizes[0]
        z=ring*rounded(np.sin(lon),softness)*sizes[2]
        y=rounded(np.sin(lat),softness)*np.ones_like(x)*sizes[1]
        y+=sizes[1]*.02*np.sin(7*x/sizes[0]+2*z/sizes[2])*np.cos(lat)
        ct,st=np.cos(tilt),np.sin(tilt)
        pts=np.stack((x,y*ct-z*st,y*st+z*ct),axis=-1)+center
        uv=np.stack(np.broadcast_arrays(lon/(2*np.pi),.5-lat/np.pi),axis=-1)
        idx=np.arange(x.size).reshape(x.shape)
        a,b,c,d=idx[:-1,:-1],idx[1:,:-1],idx[:-1,1:],idx[1:,1:]
        self.mesh(mat,pts,uv,np.stack((a,b,c,b,d,c),axis=-1),
                  (shade*(.86+.12*np.sin(lat)-.025*np.sin(lon)*np.cos(lat))).ravel())

    def quilt(self,bw,bl,bz,base,h):
        def cover(z0,z1,mat,lift):
            u,v=np.meshgrid(np.linspace(-1.13,1.13,47),np.linspace(z0,z1,43))
            sx=np.minimum(abs(u),1)+.032*np.tanh(np.maximum(0,abs(u)-1)*15)
            foot=np.maximum(0,-v-.97)
            side=np.maximum(0,abs(u)-.96)
            x=np.sign(u)*bw*sx
            z=bz+bl*(np.maximum(v,-.97)-.043*np.tanh(foot*14))
            crease=(.54*np.cos(u*25+v*8)+.32*np.sin(u*15-v*14)+.14*np.cos(v*29))
            weight=.23+.65*abs(u)**2+.37*abs(v)**3
            y=base+h*(.19+lift+.009*crease*weight-.64*side-.69*foot)
            # Bake soft diffuse shading into the folds for the headset's unlit material.
            gy,gx=np.gradient(y)
            shade=(.976-.04*np.maximum(0,-crease)*weight+.13*np.clip(gx/.015,-.7,.15)
                   -.26*side-.32*foot).clip(.77,1)
            grid=np.arange(u.size).reshape(u.shape)
            a,b,c,d=grid[:-1,:-1],grid[1:,:-1],grid[:-1,1:],grid[1:,1:]
            self.mesh(mat,np.stack((x,y,z),axis=2),np.stack((u*2,v*2),axis=2),
                      np.stack((a,b,c,b,d,c),axis=-1),shade.ravel())
        cover(-1.13,.65,'bed-linen',0)
        cover(-.81,-.52,'bed-runner',.006)

    def lamp(self,x,z,base,scale):
        for y0,y1,r0,r1,mat in [(0,.05,.10,.10,'teak-edge'),(.05,.20,.065,.04,'brass'),
                              (.20,.22,.034,.034,'brass'),(.22,.38,.14,.09,'lamp-shade')]:
            angle=np.linspace(0,2*np.pi,21)
            for a,b in zip(angle,angle[1:]):
                pts=[(x+scale*r*np.cos(t),base+scale*y,z+scale*r*np.sin(t))
                     for t,y,r in [(a,y0,r0),(b,y0,r0),(b,y1,r1),(a,y1,r1)]]
                self.quad(mat,pts,shade=.90+.09*np.cos(a))


def build_room(model,center,base,yaw,w,d,h,*,gable=False):
    """w/d are half-spans between foundation edges; h is the post height."""
    room=Room(model,center,base,yaw)
    beam,box=room.beam,room.box
    f=.13*h; e=f+h; post=.055*h
    box('sandstone',-w-.08,w+.08,-.38*h,f-.046*h,-d-.13,d+.06,.83)
    # Deck planks have visible end grain and shallow joints.
    n=max(12,round(2*d/(.092*h)))
    for k in range(n):
        z=-d-.15+(2*d+.21)*k/n
        box('teak-edge',-w-.075,w+.075,f-.045*h,f,z,z+(2*d+.21)/n-.002,
            .89+.065*np.sin(4.92*k))
    for k in range(2):
        z=-d-.16-(2-k)*.13*h
        box('sandstone',-w*.53,w*.53,-.22*h,f-(2-k)*.065*h,z,z+.14*h,.91)
    # Full rear enclosure and a short return protect the headboard. The
    # rest of the side walls, and the double bay facing the path, are open.
    box('limewash',-w,w,f,e,-.04*h+d,d+.024*h,.88)
    box('teak-heart',-w,-w+.045*h,f,e,d*.39,d,.80)
    for j in range(12):
        z=d*(.40+.58*j/12)
        beam('teak-edge',(-w+.048*h,f,z),(-w+.048*h,e,z),.018*h,.02*h,.85)
    # Reference print in a recessed timber frame above the headboard.
    for px in [-w*.29,w*.29]:
        fw,fh=.135*h,.104*h
        py=f+.775*h
        box('teak-heart',px-fw,px+fw,py-fh,py+fh,d-.07*h,d-.038*h)
        room.quad('framed-print',[(px-fw*.82,py-fh*.78,d-.071*h),(px+fw*.82,py-fh*.78,d-.071*h),
                   (px+fw*.82,py+fh*.78,d-.071*h),(px-fw*.82,py+fh*.78,d-.071*h)],shade=.94)
    for x in [-w,w]:
        for z in [-d,d]:
            beam('teak-heart',(x,f,z),(x,e,z),post*1.38,post*1.38)
            box('teak-edge',x-post,x+post,f,f+h*.083,z-post,z+post,.91)
            for l in (.086,.13,.84,.92):
                box('teak-edge',x-post*.84,x+post*.84,f+l*h,f+(l+.017)*h,z-post*.84,z+post*.84)
            dx=-np.sign(x);dz=-np.sign(z)
            beam('teak-edge',(x,e-.24*h,z),(x+dx*.25*h,e,z),.043*h,.065*h)
            beam('teak-edge',(x,e-.24*h,z),(x,e,z+dz*.25*h),.043*h,.065*h)
    for z in [-d,d]:
        beam('teak-heart',(-w-.13*h,e,z),(w+.13*h,e,z),.097*h,.105*h)
    for x in [-w,w]:
        beam('teak-heart',(x,e,-d-.12*h),(x,e,d+.12*h),.097*h,.105*h)
    # Two partially slid door leaves at one end of their track. The central
    # opening is empty space; both glass panes are transparent in the runtime.
    for z in [-d,-d+.035*h]:
        beam('brass',(-w+.04*h,f+.008*h,z),(w-.04*h,f+.008*h,z),.013*h,.009*h,.77)
    for j in range(2):
        z=-d+j*.034*h
        a=-w+.045*h+j*.29*w;b=a+.59*w
        low=f+.024*h; high=e-.054*h;rail=.033*h
        for x in [a,b]:
            beam('teak-edge',(x,low,z),(x,high,z),rail,rail)
        for y in [low,high]:
            beam('teak-edge',(a,y,z),(b,y,z),rail,rail)
        room.quad('glazing',[(a+rail/2,low+rail/2,z),(b-rail/2,low+rail/2,z),
                            (b-rail/2,high-rail/2,z),(a+rail/2,high-rail/2,z)])
        pull=b-.009*h
        for y in [f+.37*h,f+.54*h]:
            beam('brass',(pull,y,z-.012*h),(pull,y,z-.033*h),.014*h,.014*h)
        beam('brass',(pull,f+.37*h,z-.025*h),(pull,f+.54*h,z-.025*h),.012*h,.015*h)
    # Bed frame with recessed feet, a curved mattress, a separate folded duvet,
    # two plump pillows and a woven runner. All can be viewed from either side.
    bw=min(w*.62,.64*h);bz=.16*d;bl=min(d*.73,.76*h)
    basebed=f+.17*h
    for x in [-bw*.84,bw*.84]:
        for z in [bz-bl*.83,bz+bl*.83]:
            box('teak-heart',x-.04*h,x+.04*h,f,basebed,z-.04*h,z+.04*h,.74)
    box('teak-heart',-bw-.037*h,bw+.037*h,basebed-.066*h,basebed,bz-bl-.035*h,bz+bl+.035*h,.94)
    room.cushion('bed-linen',(0,basebed+.068*h,bz),(bw,.071*h,bl),1.,.23)
    room.quilt(bw,bl,bz,basebed,h)
    room.cushion('pillow-piping',(0,basebed+.161*h,bz+.47*bl),(bw,.037*h,bl*.13),1.,.34)
    for x in [-bw*.48,bw*.48]:
        room.cushion('bed-linen',(x,basebed+.20*h,bz+.77*bl),(bw*.45,.078*h,bl*.205),1.,.55,-.21)
    headz=bz+bl+.04*h
    box('teak-heart',-bw-.10*h,bw+.10*h,f,basebed+.49*h,headz,headz+.065*h,.85)
    for x in np.linspace(-bw-.063*h,bw+.063*h,25):
        beam('teak-edge',(x,basebed+.13*h,headz-.011*h),(x,basebed+.46*h,headz-.011*h),.023*h,.017*h)
    for x in [-.5*(bw+w),.5*(bw+w)]:
        box('teak-heart',x-.108*h,x+.108*h,f,f+.229*h,headz-.22*h,headz-.015*h,.88)
        room.lamp(x,headz-.12*h,f+.229*h,.76*h)
    # The long wing has an open gable; hip-roofed villas end in a short ridge.
    rw=w+.25*h;rd=d+.24*h
    ridge=w*.46 if not gable else rw
    peak=e+.64*h
    def roof(zsign,t,s):
        return ((2*t-1)*((1-s)*rw+s*ridge), e+.64*h*(.76*s+.24*s*s), zsign*rd*(1-s))
    def course(point,tone):
        for j in range(9):
            lo,hi=j/9,(j+1)/9
            corners=np.array([point(0,lo),point(1,lo),point(1,hi),point(0,hi)])
            uv=[(0,lo*2),(3.6,lo*2),(3.6,hi*2),(0,hi*2)]
            room.quad('reeds',corners,uv,shade=tone*(.92+.048*np.sin(j*2.8)))
            room.quad('woven-soffit',corners-[0,.052*h,0],uv,shade=.69)
    for sign in [-1,1]:
        # Small uneven bundles break up the silhouette along the long eaves.
        rng=np.random.default_rng(42+sign)
        for x in np.linspace(-rw+.025,rw-.025,round(135*rw)):
            z=sign*rd
            pts=[(x-.010*h,e+.007*h,z),(x+.012*h,e+.007*h,z),
                 (x+.006*h,e-h*rng.uniform(.015,.038),z+sign*.013*h)]
            room.mesh('reeds',pts,[(0,0),(1,0),(.5,1)],[0,1,2],rng.uniform(.73,.96))
        course(lambda t,s:roof(sign,t,s),.99 if sign<0 else .85)
        beam('teak-edge',(-rw,e-.033*h,sign*rd),(rw,e-.033*h,sign*rd),.068*h,.085*h)
        for t in np.linspace(.015,.985,16):
            for lo,hi in [(0,.45),(.45,1)]:
                beam('teak-edge',np.array(roof(sign,t,lo))-[0,.075*h,0],
                     np.array(roof(sign,t,hi))-[0,.075*h,0],.031*h,.039*h,.94)
    for sign in [-1,1]:
        def end(t,s):
            return (sign*(rw*(1-s)+ridge*s),e+.64*h*(.76*s+.24*s*s),(2*t-1)*rd*(1-s))
        if not gable:
            course(end,.88 if sign>0 else .93)
            beam('teak-edge',(sign*rw,e-.032*h,-rd),(sign*rw,e-.032*h,rd),.068*h,.085*h)
        for zsign in [-1,1]:
            beam('teak-heart',(sign*rw,e-.054*h,zsign*rd),(sign*ridge,peak-.045*h,0),.066*h,.070*h)
        if gable:
            beam('teak-heart',(sign*w,e,-d),(sign*w,e,d),.078*h,.068*h)
            beam('teak-edge',(sign*w,e,0),(sign*w,peak-.08*h,0),.047*h,.054*h)
    beam('teak-heart',(-ridge-.055*h,peak,0),(ridge+.055*h,peak,0),.077*h,.078*h)
