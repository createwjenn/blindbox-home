"""Restore the upholstered shapes where the single-view scan tore through their backs."""
import io
import numpy as np
from PIL import Image
from import_world_mesh import write_textured_mesh


def restore_seating(folder, pos, faces, panorama, doc, primitive):
    vertices, normals, uv, indices = [], [], [], []
    layout = [(.99,-2.49,-np.pi/2,1.47,3),(.87,-1.39,np.pi,.40,1),
              (.87,-.44,.23,.40,1),(.89,-3.53,-.28,.43,1)]
    page=np.empty((128,512,3),'u1')
    row,col=np.indices((128,128))
    grain=np.random.default_rng(11).normal(0,1.6,(128,128))
    photo=Image.open(panorama).convert('RGB')
    w,h=photo.size
    fabric=np.asarray(photo.crop((int(.646*w),int(.773*h),int(.669*w),int(.783*h)))
                      .resize((128,128),Image.Resampling.BICUBIC),dtype=float)
    fabric-=np.median(fabric,axis=(0,1))
    for band,base in enumerate(([176,152,119],[160,136,104],[73,49,32],[196,172,138])):
        texture=grain+.65*np.sin(col*2.5)+.6*np.cos(row*2.7)
        relief=.45*np.clip(fabric,-50,50) if band!=2 else 3*np.sin((col+4*np.sin(row/29))/4)[:,:,None]
        page[:,band*128:(band+1)*128]=np.clip(np.array(base)+texture[:,:,None]+relief,0,255)
    from foyer_lounge_floor import build_floor
    build_floor(folder,doc,primitive,layout)
    for cx,cz,yaw,length,seats in [*layout,(.49,-2.60,0,.24,0)]:
        co,si=np.cos(yaw),np.sin(yaw)
        def piece(center,size,radius,material,tilt=0,curve=0):
            half=np.array(size)/2
            core=half-radius
            # Bevel each box on a grid; a shared surface normal gives the
            # upholstered corners a continuous highlight on all six sides.
            for normal_axis in range(3):
                ax,bx=(normal_axis+1)%3,(normal_axis+2)%3
                for sign in (-1,1):
                    origin=len(vertices)
                    def knots(h):
                        return np.r_[np.linspace(-h,-h+radius,5),np.linspace(h-radius,h,5)]
                    for j,b in enumerate(knots(half[bx])):
                        for i,a in enumerate(knots(half[ax])):
                            q=np.zeros(3);q[normal_axis]=sign*half[normal_axis];q[ax]=a;q[bx]=b
                            inner=q.clip(-core,core)
                            n=q-inner;n/=np.linalg.norm(n)
                            x,y,z=inner+radius*n
                            nx,ny,nz=n
                            # The timber-framed upholstered backs wrap around the seat.
                            if curve:
                                slope=2*curve*x/(half[0]**2)
                                z+=curve*(x/half[0])**2
                                nx-=slope*nz
                                nx,ny,nz=np.array([nx,ny,nz])/np.linalg.norm([nx,ny,nz])
                            y,z=y*np.cos(tilt)-z*np.sin(tilt),y*np.sin(tilt)+z*np.cos(tilt)
                            x,y,z=np.array(center)+[x,y,z]
                            vertices.append([cx+co*x+si*z,y-1.422,cz-si*x+co*z])
                            ny,nz=ny*np.cos(tilt)-nz*np.sin(tilt),ny*np.sin(tilt)+nz*np.cos(tilt)
                            normals.append([co*nx+si*nz,ny,co*nz-si*nx])
                            uv.append([(material+.015+.97*(a/size[ax]+.5))/4,.015+.97*(b/size[bx]+.5)])
                            if i and j:
                                k=origin+j*10+i
                                indices.extend((k-11,k,k-1,k-11,k-10,k) if sign==1 else (k-11,k-1,k,k-11,k,k-10))
        def rail(path, radii, material=2):
            path=np.array(path)
            tangent=np.gradient(path,axis=0)
            tangent/=np.linalg.norm(tangent,axis=1)[:,None]
            axis=np.cross(tangent,[1.,0,0])
            axis/=np.linalg.norm(axis,axis=1)[:,None]
            radial=np.cross(tangent,axis)
            start=len(vertices)
            for j,(point,radius) in enumerate(zip(path,radii)):
                for i,angle in enumerate(np.linspace(0,2*np.pi,13)):
                    n=axis[j]*np.cos(angle)+radial[j]*np.sin(angle)
                    x,y,z=point+radius*n
                    vertices.append([cx+co*x+si*z,y-1.422,cz-si*x+co*z])
                    normals.append([co*n[0]+si*n[2],n[1],co*n[2]-si*n[0]])
                    uv.append([(material+.02+.96*i/12)/4,.02+.96*j/(len(path)-1)])
                    if i and j:
                        k=start+13*j+i
                        indices.extend((k-14,k,k-1,k-14,k-13,k))
        if not seats:
            # Slim walnut and brass low table from the original seating group.
            piece((0,.145,0),(length,.035,.93),.013,2)
            piece((0,.165,0),(length+.015,.019,.945),.008,3)
            for side in (-1,1):
                for end in (-1,1):
                    piece((side*.085,.068,end*.41),(.028,.136,.032),.008,2)
            continue
        for side in (-1,1):
            for end in (-1,1):
                rail([(side*(length/2-off),y,end*z) for off,y,z in
                      [(.025,.009,.194),(.037,.042,.188),(.045,.092,.160),(.045,.15,.152)]],
                     [.011,.013,.016,.020])
        piece((0,.136,0),(length,.065,.41),.024,2)
        piece((0,.170,0),(length-.012,.074,.42),.031,1)
        for i in range(seats):
            w=(length-.058)/seats
            x=(i-(seats-1)/2)*w
            piece((x,.210,.025),(w-.005,.075,.355),.034,0)
            piece((x,.315,-.160),(w-.005,.245,.072),.030,2,-.22,.025)
            piece((x,.315,-.190),(w-.030,.219,.032),.015,1,-.22,.025)
            piece((x,.319,-.135),(w-.020,.224,.082),.037,0,-.22,.025)
        for side in (-1,1):
            arm=side*(length/2-.012)
            rail([(arm,y,z) for y,z in [(.142,.161),(.195,.154),(.250,.139),(.284,.144)]],
                 [.013,.012,.013,.016])
            rail([(arm,y,z) for y,z in [(.274,.182),(.284,.157),(.279,.090),
                                          (.284,.001),(.317,-.090),(.375,-.158)]],
                 [.013,.017,.014,.016,.017,.015])
    data=io.BytesIO(); Image.fromarray(page).save(data,'PNG')
    # Match baked illumination in the capture with vertex colors on the new
    # cushions, including the sides visible while descending the flight.
    norm=np.asarray(normals)
    light=np.clip(.76+.16*norm[:,1]+.09*norm[:,0]-.04*norm[:,2],.55,1)
    colors=np.broadcast_to(light[:,None],(len(light),3))
    write_textured_mesh(folder/'seating.glb',doc,primitive,np.array(vertices,'<f4'),norm.astype('<f4'),
                        np.array(uv,'<f4'),np.array(indices),data.getvalue(),colors=colors)
    from foyer_flight import axis, tread_height, width
    c=pos[faces].mean(axis=1)
    x,y,z=c.T
    # Retire the complete occupied scan volume, including the displaced
    # underside of the rug and the painted silhouettes between chair legs.
    # The surveyed end wall behind the far armchair sits at z=-3.90.
    inside=(z> -3.84)&(z<.48)&(x>axis(z)-width(z))&(x<1.62)
    under_floor=y< -1.37
    in_lounge=(x>axis(z)+width(z)-.095)&(y<-.50)
    under_flight=(x>axis(z))&(y<tread_height(z)-.035)&(y<-.57)
    return ~(inside & (under_floor|in_lounge|under_flight))
