"""Strawberry Dream House in the capture's Y-up coordinates.

The circular terrace is fitted to the nearest depth hits along its front lip
(centre 1.548, -1.403; radius .847). The other two towers share the landing
at the head of the staircase. The reference panorama is indexed at 1200x600.
"""
from math import atan2, cos, pi, sin, tau

import numpy as np
from PIL import Image
from scipy import ndimage
from villa_rooms import Room
from villa_hillside import Geometry


def materials(panorama):
    rng=np.random.default_rng(172)
    n=512
    y,x=np.indices((n,n))
    noise=rng.normal(0,1,(n,n))
    def grain(sigma):
        a=ndimage.gaussian_filter(noise,sigma,mode='wrap')
        return a/max(a.std(),1.e-6)
    def paint(rgb,detail):
        return Image.fromarray(np.uint8(np.clip(np.array(rgb)+detail[...,None],0,255)))
    grout=np.minimum(np.minimum(y%64,64-y%64), np.minimum((x+64*(y//64))%128,128-(x+64*(y//64))%128))
    stone=2*grain(1)+3*grain(12)-28*np.exp(-(grout/1.6)**2)
    wood=4*grain((20,1))+2*grain((8,.7))+2*grain(8)
    stucco=2.7*grain(7)+1.4*grain(.7)
    roof=6*grain((4,2))+4*grain(12)+1.7*grain(.8)
    def crop(coords):
        return panorama.crop(tuple(round(v*panorama.width/1200) for v in coords))
    return {'plaster':paint((247,230,201),stucco), 'ashlar':paint((214,193,151),stone),
            'baluster':paint((221,186,134),wood),'trim':paint((250,226,178),wood*.55),
            'shingles':paint((193,63,69),roof),'rafters':paint((125,77,48),wood),
            'rosewood':paint((172,100,63),wood),'leaf':paint((86,139,60),stucco*1.5),
            'door':crop((747,311,778,352)), 'shadow':paint((66,65,45),stucco),
            'shutter':paint((137,92,60),wood),
            'moss':paint((97,96,45),7*grain(11)+4*grain(2)+3*grain(.6))}


def revolve(room, mat, x,z, profile, segments=48, shade=1., phase=0):
    """Continuous lathed moulding or post, UV and seam indexed around the ring."""
    angles=np.linspace(0,tau,segments+1)+phase
    r,h=np.asarray(profile).T
    px=x+r[:,None]*np.sin(angles); pz=z+r[:,None]*np.cos(angles)
    points=np.stack((px,np.broadcast_to(h[:,None],px.shape),pz),axis=-1)
    u,v=np.meshgrid(np.linspace(0,1,segments+1),np.linspace(1,0,len(r)))
    a=np.arange(points.size//3).reshape(px.shape)
    faces=np.stack((a[:-1,:-1],a[1:,:-1],a[1:,1:],a[:-1,:-1],a[1:,1:],a[:-1,1:]),axis=-1)
    light=np.broadcast_to(shade*(.895+.105*np.cos(angles-.8)),px.shape)
    room.mesh(mat,points.reshape(-1,3),np.stack((u,v),-1).reshape(-1,2),faces,light.ravel())


def terrace_mound(room, x,z, radius,floor,base):
    angles=np.linspace(0,tau,49)
    rings=[(radius*1.11,base-.06),(radius*.89,base+.09),
           (radius*.71,floor-.18),(radius*.69,floor-.067)]
    vertices=[];uv=[]
    for r,h in rings:
        for a in angles:
            spread=r*(1+.046*sin(3*a)+.035*cos(5*a))
            vertices.append((x+spread*sin(a),h+.02*sin(a*4),z+spread*cos(a)))
            uv.append((a*1.8,(floor-h)*3.2))
    stride=len(angles)
    faces=[[j,j+stride,j+stride+1,j,j+stride+1,j+1]
           for k in range(len(rings)-1) for j in range(k*stride,(k+1)*stride-1)]
    room.mesh('moss',vertices,uv,faces,.76)


def terrace(room, x,z, radius, floor, base, count, gap=None):
    base -= .36
    terrace_mound(room,x,z,radius,floor,base)
    revolve(room,'ashlar',x,z,[(0,floor-.096),(radius*.995,floor-.096),(radius,floor-.014),(radius*.99,floor),(0,floor)],80)
    # Columns carry the slab down into the actual hillside. Railing and
    # balusters share their centreline and overlap the cap and bottom bead.
    radius*=.981
    for a in np.arange(10)*tau/10:
        px,pz=x+radius*.86*sin(a),z+radius*.86*cos(a)
        revolve(room,'ashlar',px,pz,[(.048,base),(.05,base+.032),(.038,base+.052),
            (.034,floor-.152),(.048,floor-.133),(.055,floor-.094)],12)
    height=.18
    for j in range(count):
        a,b=tau*j/count,tau*(j+1)/count
        if gap and gap[0] < (a+b)/2 < gap[1]:
            continue
        px,pz=x+radius*sin(a),z+radius*cos(a)
        if j%5==0:
            revolve(room,'trim',px,pz,[(.018,floor-.006),(.017,floor+.03),(.012,floor+.035),
                (.012,floor+height),(.02,floor+height+.01),(.017,floor+height+.034),(.003,floor+height+.047)],16)
        else:
            revolve(room,'baluster',px,pz,[(.011,floor-.004),(.012,floor+.019),(.007,floor+.044),
                (.009,floor+.095),(.007,floor+.117),(.008,floor+height)],14)
        # The lower rail is inset so its shadows read through the open slots.
        for level,width in ((.03,.014),(height,.024)):
            def rail(angle):
                return (x+radius*sin(angle),floor+level,z+radius*cos(angle))
            mid = (a+b)/2
            room.beam('trim',rail(a),rail(mid),width,width,1.)
            room.beam('trim',rail(mid),rail(b),width,width,1.)


def door(room,w,bottom,z,height):
    radius=w/2
    spring=bottom+height-radius
    # Recessed jamb, upright stone blocks and a real semicircular masonry arch.
    room.quad('door',[(-radius,bottom,z),(radius,bottom,z),(radius,spring+radius,z),(-radius,spring+radius,z)])
    for side in (-1,1):
        for j in range(5):
            lo=bottom+(spring-bottom)*j/5
            hi=bottom+(spring-bottom)*(j+1)/5-.0014
            cx=side*(radius+.021)
            room.box('ashlar',cx-.021,cx+.021,lo,hi,z-.023,z+.009,1.)
    for a,b in zip(np.linspace(0,pi,16)[:-1],np.linspace(0,pi,16)[1:]):
        a+=.002;b-=.002
        coords=[(r*cos(t),spring+r*sin(t)) for r,t in [(radius,a),(radius,b),(radius+.043,b),(radius+.043,a)]]
        room.quad('ashlar',[(x,y,z+.009) for x,y in coords],shade=.94+.05*sin(a))
        for i in [0,2]:
            x,y=coords[i];xx,yy=coords[(i+1)%4]
            room.quad('ashlar',[(x,y,z-.021),(xx,yy,z-.021),(xx,yy,z+.009),(x,y,z+.009)],shade=.81)


def cottage(room, width, depth, floor, eave, peak, front):
    # Cream masonry faces, separate fascia, individual scalloped shingles.
    w,d=width/2,depth
    back=front-d
    room.box('plaster',-w,w,floor-.015,eave,back,front)
    for z in (back,front):
        room.mesh('plaster',[(-w,eave,z),(w,eave,z),(0,peak,z)],[(0,1),(1,1),(.5,0)],[0,1,2],1.)
    for side in (-1,1):
        xedge=side*(w+.075); ze=front+.075; zb=back-.075
        room.quad('rafters',[(0,peak+.011,zb),(0,peak+.011,ze),(xedge,eave-.026,ze),(xedge,eave-.026,zb)])
        room.beam('trim',(xedge,eave-.027,zb),(xedge,eave-.027,ze),.035,.029)
        # Each overlapping course ends in a lobed lower edge. Distant roofs
        # keep the same silhouette even as the diffuse map enters lower mips.
        rows,cols=7,max(8,round((ze-zb)/.071))
        for j in range(rows):
            u0=max(0,(j-.23)/rows);u1=(j+1)/rows
            for k in range(-1,cols):
                v0=max(0,(k+(j%2)*.5)/cols);v1=min(1,(k+1+(j%2)*.5)/cols)
                if v1<=v0:continue
                positions=[];uv=[]
                for u in (u0,u1):
                    for t in np.linspace(0,1,7):
                        uu=u + (.024*sin(pi*t) if u==u1 else 0)
                        ridge=.025-.0026*j
                        positions.append((uu*xedge,peak+(eave-.026-peak)*uu+ridge+.005*sin(pi*t),zb+(ze-zb)*(v0+(v1-v0)*t)))
                        uv.append((t,(u-u0)/(u1-u0)))
                faces=[[i,i+7,i+8,i,i+8,i+1] for i in range(6)]
                shade=.80+.20*((j*11+(k+2)*7)%17)/16
                room.mesh('shingles',positions,uv,faces,shade*np.tile([.79,.92,.98,1.,.99,.95,.86],2))
    door(room,width*.42,floor+.012,front+.008,(eave-floor)*.94)
    # A recessed attic rose with a wooden frame breaks the broad gable face.
    cy=eave+(peak-eave)*.33
    angles=np.linspace(0,tau,25)
    for a,b in zip(angles,angles[1:]):
        room.mesh('shadow',[(0,cy,front+.003),(.059*cos(a),cy+.059*sin(a),front+.004),
                  (.059*cos(b),cy+.059*sin(b),front+.004)],[(.5,.5),(0,0),(1,1)],[0,1,2],.74)
        room.quad('rafters',[(r*cos(t),cy+r*sin(t),front+.009) for r,t in
                  [( .058,a),(.076,a),(.076,b),(.058,b)]])
    for a in (0, pi/2):
        dx,dy=.059*cos(a),.059*sin(a)
        room.beam('trim',(-dx,cy-dy,front+.009),(dx,cy+dy,front+.009),.009,.009)
    # Recessed wood shutters on both returns give the moving camera a finished side elevation.
    for side in (-1,1):
        x=side*(w+.004)
        for f in (.28,.72):
            z=back+d*f
            bottom=floor+.13;top=eave-.055
            room.quad('shadow',[(x,bottom,z-.076),(x,bottom,z+.076),(x,top,z+.076),(x,top,z-.076)])
            for zz in (z-.082,z+.082,z):
                room.beam('trim',(x,bottom-.012,zz),(x,top+.012,zz),.016,.013)
            for y in (bottom,(bottom+top)*.5,top):
                room.beam('trim',(x,y,z-.084),(x,y,z+.084),.013,.012)
            # Deep window boxes and cream sills above the garden.
            room.box('rosewood',x-.042,x+.042,bottom-.081,bottom-.021,z-.104,z+.104,.94)
            room.box('trim',x-.046,x+.046,bottom-.029,bottom-.016,z-.108,z+.108)
        room.beam('rafters',(side*w,floor,front),(side*w,eave,front),.028,.024)
        room.beam('trim',(side*(w+.059),eave-.023,front+.079),(0,peak+.012,front+.079),.024,.03)
    # Chimney stack and the ridge cap.
    chimney=width*.23
    room.box('ashlar',.07,.07+chimney,eave,peak+.075,back+.07,back+.07+chimney)
    room.box('trim',.06,.08+chimney,peak+.068,peak+.101,back+.06,back+.08+chimney)
    room.beam('shingles',(0,peak+.024,back-.072),(0,peak+.024,front+.072),.037,.036)


def build_castle(folder,panorama):
    mesh=Geometry()
    main=Room(mesh,(1.548,-1.403),0,atan2(-.724,.69))
    terrace(main,0,0,.847,-.651,-1.28,30)
    cottage(main,.67,.59,-.646,-.118,.395,.225)
    rear=Room(mesh,(-.245,-3.01),0,-.08)
    terrace(rear,0,0,.605,-.257,-.81,22,gap=(4.59,5.1))
    cottage(rear,.65,.58,-.254,.308,.887,.19)
    turret=Room(mesh,(.595,-2.972),0,-.08)
    terrace(turret,0,0,.529,-.323,-.84,20)
    revolve(turret,'plaster',0,0,[(.33,-.82),(.337,-.326),(.326,-.319),(.325,.298),(.353,.319)],48)
    for j in range(6):
        r=.444*(1-j/6)
        revolve(turret,'shingles',0,0,[(r,.291+j*.062),(r*.984,.310+j*.062),(max(.027,r-.075),.371+j*.062)],48,shade=.90+.08*(j%2))
    revolve(turret,'trim',0,0,[(.04,.64),(.028,.71),(.011,.75),(0,.80)],12)
    for j in range(9):
        a=.4+j*tau/9
        for b in (-.040,.040):
            x=.329*sin(a+b);z=.329*cos(a+b)
            turret.beam('trim',(x,-.19,z),(x,.19,z),.019,.016)
        p=[(.328*sin(a+d),h,.328*cos(a+d)) for d,h in [(-.075,-.16),(.075,-.16),(.075,.18),(-.075,.18)]]
        turret.quad('shutter',p)
    island=Room(mesh,(4.88,.91),0,atan2(-.9,-.4))
    terrace(island,0,0,.686,-.78,-1.38,25)
    cottage(island,.75,.64,-.776,-.22,.34,.255)
    mesh.save(folder/'castle.glb',materials(Image.open(panorama).convert('RGB')))
