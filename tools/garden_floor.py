"""One registered surface for the garden path, shoreline, wading bed and foot contact."""
import io
import json
import struct
from copy import deepcopy

import numpy as np
from PIL import Image
from scipy import ndimage
from scipy.spatial import cKDTree

from garden_banks import pond_distance
from mesh_course_surface import REGISTRATION
from refine_dream_house import spherical_uv


class GardenFloor:
    def __init__(self, folder, outline, triangles):
        path = folder/'navigation.json'
        nav = json.loads(path.read_text())
        rows = nav['nodes']
        ij = np.array([r[:2] for r in rows])
        base = ij.min(0)-6
        w,h = ij.max(0)-base+7
        self.cell = nav['cell']
        self.step = self.cell / 4
        self.origin = (base+.5)*self.cell
        self.level = next(r[3] for r in rows if r[3] is not None)
        occupied = np.zeros((h,w),bool)
        x,z = (ij-base).T
        occupied[z,x] = True
        heights = np.zeros((h,w))
        heights[z,x] = [r[2] for r in rows]
        wet = np.zeros_like(occupied)
        wet[z,x] = [r[3] is not None for r in rows]
        dry = occupied & ~wet
        heights = heights[tuple(ndimage.distance_transform_edt(~dry,return_distances=False,return_indices=True))]
        heights = ndimage.gaussian_filter(heights,.85)
        j,i = np.indices(((h-1)*4+1,(w-1)*4+1))
        zz,xx = self.origin[1]+j*self.step, self.origin[0]+i*self.step
        def up(a):
            return ndimage.map_coordinates(a.astype(float), [j/4,i/4],order=1)
        self.extent = up(ndimage.distance_transform_edt(~occupied))*self.cell
        water = pond_distance(np.c_[xx.ravel(),np.full(xx.size,self.level),zz.ravel()],outline).reshape(xx.shape)>0
        # A reflection can look like dry ground in the panorama. Include the
        # surveyed pond beneath it and carry the water across the low bank.
        self.photo_shore = (ndimage.distance_transform_edt(water)-ndimage.distance_transform_edt(~water))*self.step
        water |= up(wet) >= .5
        water = ndimage.distance_transform_edt(~water)*self.step <= .18
        self.shore = (ndimage.distance_transform_edt(water)-ndimage.distance_transform_edt(~water))*self.step
        self.shore = ndimage.gaussian_filter(self.shore,1.)
        self.bed = self.level-np.minimum(self.shore.clip(0)*.54,.40)
        # Meet the water at zero depth; blend smoothly into the surveyed dry path.
        rise = np.maximum(.022,up(heights)-self.level)
        self.bed += np.minimum((-self.shore).clip(0)*.50,rise)
        mm = np.rint(1000*self.bed).astype('>i2')
        (folder/'footing.bin').write_bytes(struct.pack('>iifff',xx.shape[1],xx.shape[0],*self.origin,self.step)+mm.tobytes())
        self.bed = mm.astype('f4')*.001
        for row,cx,cz in zip(rows,4*x,4*z):
            row[2] = round(float(self.bed[cz,cx]),3)
            row[3] = self.level if self.shore[cz,cx]>0 else None
        path.write_text(json.dumps(nav,separators=(',',':')))
        self.extend_pond(outline, triangles)
        # Sample the complete visible shoreline independently of walkable cells.
        step = .08
        zs,xs = np.mgrid[self.z[0]:self.z[-1]+step:step,self.x[0]:self.x[-1]+step:step]
        fade = np.clip(self.sample(self.shore,xs,zs,-1)/.16,0,1)
        mask = np.rint(255*fade*fade*(3-2*fade)).astype('u1')
        assert not any(np.any(edge) for edge in (mask[0],mask[-1],mask[:,0],mask[:,-1]))
        (folder/'shoreline.bin').write_bytes(struct.pack('>IIffff',mask.shape[1],mask.shape[0],
                                              self.x[0],self.z[0],step,self.level)+mask.tobytes())

    def extend_pond(self, outline, triangles):
        # Intersect the photographed shore rays with the level of the pond.
        ex,ey,ez = REGISTRATION['secret-capybara-toilet'][1:]
        py,px = np.where(outline > 0)
        pitch = (py-.5)*np.pi/outline.shape[0]
        bearing = ((px+.5)/outline.shape[1]-.75)*2*np.pi
        radius = (self.level-ey)*np.tan(pitch)
        shore_x = ex+radius*np.cos(bearing)
        shore_z = ez+radius*np.sin(bearing)
        def axis(origin, count, limits):
            near = origin+np.arange(count)*self.step
            # Keep the fine survey underfoot and use progressively larger quads
            # beyond the play area. Both sides share the same boundary vertices.
            def offsets(span):
                if span <= 0:
                    return []
                distances = np.cumsum(np.minimum(.12,self.step*1.12**np.arange(int(span/.12)+40)))
                return distances[:np.searchsorted(distances,span)+1]
            before = np.asarray(offsets(max(near[0]-limits.min(),0)+3.5))
            after = np.asarray(offsets(max(limits.max()-near[-1],0)+3.5))
            return np.r_[near[0]-before[::-1],near,near[-1]+after], slice(len(before),len(before)+count)
        h,w = self.bed.shape
        self.x,xi = axis(self.origin[0],w,shore_x)
        self.z,zi = axis(self.origin[1],h,shore_z)
        x,z = np.meshgrid(self.x,self.z)
        rays = np.c_[x.ravel(),np.full(x.size,self.level),z.ravel()]
        # Measure horizontal distance on a uniform grid. Dividing the angular
        # mask by its local gradient produced alternating deep and shallow
        # triangles wherever a panorama row followed the shore.
        pitch = .04
        gz,gx = np.mgrid[self.z[0]:self.z[-1]+pitch:pitch,self.x[0]:self.x[-1]+pitch:pitch]
        samples = np.c_[gx.ravel(),np.full(gx.size,self.level),gz.ravel()]
        flooded = pond_distance(samples,outline).reshape(gx.shape) > 0
        distance = (ndimage.distance_transform_edt(flooded)-ndimage.distance_transform_edt(~flooded))*pitch
        far = ndimage.map_coordinates(distance,[(z-self.z[0])/pitch,(x-self.x[0])/pitch],order=1)
        # Blend through the old survey perimeter so both water and bed cross it.
        ox = np.clip(x,self.x[xi][0],self.x[xi][-1])
        oz = np.clip(z,self.z[zi][0],self.z[zi][-1])
        outside = np.hypot(x-ox,z-oz)
        mix = np.clip(outside/.50,0,1)
        mix = mix*mix*(3-2*mix)
        coords = [(oz-self.origin[1])/self.step,(ox-self.origin[0])/self.step]
        def extend(field, distant):
            return ndimage.map_coordinates(field,coords,order=1,mode='nearest')*(1-mix)+distant*mix
        self.extent = ndimage.map_coordinates(self.extent,coords,order=1,mode='nearest')+outside
        self.shore = extend(self.shore,far+.18)
        self.photo_shore = extend(self.photo_shore,far)
        self.bed = extend(self.bed,self.level-np.clip(self.shore*.54,-.05,.40))

        # Recover low, upward-facing land from the supplied GLB. Fit the bank
        # beyond the walking survey without bringing back its disconnected faces.
        normal = np.cross(triangles[:,1]-triangles[:,0], triangles[:,2]-triangles[:,0])
        centers = triangles.mean(axis=1)
        land = ((abs(normal[:,1]) > .60*np.linalg.norm(normal,axis=1)) &
                (centers[:,1] > self.level-.12) & (centers[:,1] < self.level+.80))
        points = centers[land]
        distance, index = cKDTree(points[:,[0,2]]).query(rays[:,[0,2]],k=8)
        height = np.median(points[index,1],axis=1).reshape(x.shape)
        confidence = np.clip(1-distance[:,0].reshape(x.shape)/.55,0,1)
        inland = np.maximum(-self.shore,0.)
        rise = np.minimum(inland*.17,.14)
        relief = rise + confidence*(np.clip(height-self.level,0,np.minimum(inland*.24,.20))-rise)
        blend = np.clip((self.extent-.08)/.42,0,1)
        blend *= blend*(3-2*blend)
        self.bed += np.where(inland>0,blend*(self.level+relief-self.bed),0)
        # Fade the local soil texture back into the photographed landscape
        # beyond the pond and path, keeping one mesh across the transition.
        inland_fade = np.clip((1.25-inland)/.85,0,1)
        path_fade = np.clip((1.05-self.extent)/.70,0,1)
        border = np.minimum(np.minimum(x-self.x[0],self.x[-1]-x),
                            np.minimum(z-self.z[0],self.z[-1]-z))
        fade = np.maximum(inland_fade,path_fade)
        self.coverage = fade*fade*(3-2*fade)
        # Join the outermost land to the matching rays on the horizon sphere.
        # Transparent strips can expose a stepped depth edge behind PICO splats.
        collar = np.clip(1-border/2.4,0,1)
        self.collar = collar*collar*(3-2*collar)

    def sample(self, field, x, z, outside):
        ix = np.interp(x,self.x,np.arange(len(self.x)),left=-1,right=len(self.x))
        iz = np.interp(z,self.z,np.arange(len(self.z)),left=-1,right=len(self.z))
        return ndimage.map_coordinates(field,[iz,ix],order=1,mode='constant',cval=outside)

    def bank_opacity(self, p):
        x,y,z = p.T
        bed = self.sample(self.bed,x,z,self.level)
        shore = self.sample(self.shore,x,z,-2.)
        wet = np.clip((shore+.04)/.25,0,1)
        floor = np.maximum(bed-.045,self.level+.70*wet-.10)
        fade = np.clip((y-floor)/.14,0,1)
        return fade*fade*(3-2*fade)

    def write_mesh(self, folder, panorama, doc, primitive):
        from import_world_mesh import write_textured_mesh
        h,w = self.bed.shape
        zz,xx = np.indices((h,w))
        xyz = np.stack((self.x[xx],self.bed,self.z[zz]),axis=2)
        ids = np.arange(h*w,dtype='u4').reshape(h,w)
        corners = (ids[:-1,:-1],ids[:-1,1:],ids[1:,:-1],ids[1:,1:])
        assert np.all(self.collar[self.shore>=-.15] == 0)
        uv = np.stack((xx/(w-1),zz/(h-1)),axis=2)
        # Bake the cleaned source at full pixel density on the path. Reflective
        # paint follows its source water plane, independent of the sloping bed.
        with Image.open(panorama) as im:
            photo = np.array(im.convert('RGB'))
        width,height = [min(4096,int(n*self.step*375)) for n in (w,h)]
        image = np.empty((height,width,3),'u1')
        # Smooth regional colours under the transparent animated surface. Interpolate
        # these in continuous world coordinates so grid cells never show on the bed.
        eye = REGISTRATION['secret-capybara-toilet'][1:]
        rays = xyz.reshape(-1,3).copy()
        rays[:,1] = self.level
        rays_uv = spherical_uv(rays-eye)
        pu,pv = (rays_uv*photo.shape[1::-1]-.5).T
        donor = self.photo_shore > .12
        nearest = ndimage.distance_transform_edt(~donor,return_distances=False,return_indices=True)
        colours = photo[pv.astype(int).clip(0,photo.shape[0]-1),pu.astype(int)%photo.shape[1]].reshape(h,w,3)
        extension = ndimage.gaussian_filter(colours[tuple(nearest)].astype('f4'),(4,4,0))
        # At grazing capture angles a single panorama pixel can span a long
        # strip of ground. Sample the garden's own near-field gravel, damp
        # soil and pond bottom in metres for those newly exposed surfaces.
        def patch(cx,cy,rx,ry):
            return photo[4*(cy-ry):4*(cy+ry),4*(cx-rx):4*(cx+rx)].astype('f4')
        soil = patch(844,342,10,6)
        gravel = patch(819,463,13,6)
        bottom = patch(118,455,12,9)
        def grain(tile, x, z):
            coords = [z*95+6*np.sin(x*2.3+z),x*107+5*np.cos(z*2.8-x)]
            return np.stack([ndimage.map_coordinates(tile[:,:,c],coords,order=1,mode='reflect')
                             for c in range(3)],axis=-1)
        for j in range(0,height,64):
            tz,tx = np.meshgrid(np.arange(j,min(j+64,height))/(height-1)*(h-1),
                                np.arange(width)/(width-1)*(w-1),indexing='ij')
            y = ndimage.map_coordinates(self.bed,[tz,tx],order=1)
            p = np.c_[np.interp(tx.ravel(),np.arange(w),self.x),np.maximum(y.ravel(),self.level),
                      np.interp(tz.ravel(),np.arange(h),self.z)]
            photo_shore = ndimage.map_coordinates(self.photo_shore,[tz,tx],order=1)
            depth = self.level-y
            blend = np.clip(depth/.04,0,1)*np.clip((.16-photo_shore)/.16,0,1)
            coords = spherical_uv(p-eye)
            u,v = (coords * photo.shape[1::-1]-.5).T
            x,z = (p[:,axis].reshape(tx.shape) for axis in (0,2))
            shore = ndimage.map_coordinates(self.shore,[tz,tx],order=1)
            oblique = np.clip((np.hypot(x-eye[0],z-eye[2])-1.65)/1.6,0,1)
            oblique *= oblique*(3-2*oblique)
            oblique *= ndimage.map_coordinates(self.coverage,[tz,tx],order=1)
            # Inland variation breaks up repeated grains, while the dark wet
            # lip and submerged sand meet at the same height as the water.
            gravel_mix = (.5+.25*np.sin(2.5*x+1.6*z)+.25*np.cos(3*z-x))[:,:,None]
            earth = grain(soil,x,z)*(1-gravel_mix)+grain(gravel,x,z)*gravel_mix
            light = .71+.13*np.sin(2*x-z)*np.cos(1.3*z)+.10*np.sin(4*z+x)
            earth *= (light*(.65+.35*np.clip(-shore/.28,0,1)))[:,:,None]
            pond = grain(bottom,x,z)*(.94+.06*np.sin(x+z))[:,:,None]
            water_mix = np.clip((shore+.04)/.31,0,1)[:,:,None]
            local = earth*(1-water_mix)+pond*water_mix
            for channel in range(3):
                original = ndimage.map_coordinates(photo[:,:,channel],
                    [v.clip(0,photo.shape[0]-1),u%photo.shape[1]],order=1).reshape(tx.shape)
                wet = ndimage.map_coordinates(extension[:,:,channel],[tz,tx],order=1)
                projected = original*(1-blend)+wet*blend
                image[j:j+len(tz),:,channel] = projected*(1-oblique)+local[:,:,channel]*oblique
        png=io.BytesIO()
        Image.fromarray(image).save(png,'PNG',compress_level=3)
        ground_doc=deepcopy(doc)
        for mat in ground_doc['materials']:
            mat.update(alphaMode='OPAQUE',doubleSided=True)
        # Meet the interior of the 45-unit sky mesh along its own sightlines.
        # The last ring uses its exact equirectangular paint and stays inside
        # its triangulated surface. No rectangular or cut-out shore edges remain.
        directions = xyz - eye
        directions /= np.linalg.norm(directions,axis=2,keepdims=True)
        xyz += (44.7*directions-xyz)*self.collar[:,:,None]
        a,b,c,d = [v.ravel() for v in corners]
        faces = np.stack((a,c,b,b,c,d),axis=1)
        pts=xyz.reshape(-1,3).astype('<f4')
        normals=np.zeros_like(pts);normals[:,1]=1
        write_textured_mesh(folder/'path-and-bed.glb',ground_doc,primitive,pts,normals,
                            uv.reshape(-1,2).astype('<f4'),faces,png.getvalue())
