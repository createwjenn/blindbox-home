"""Remove photographed koi from the pond, leaving the six animated actors independent."""
import numpy as np
from PIL import Image, ImageDraw, ImageFilter
from scipy import ndimage
from scipy.spatial import cKDTree

from refine_dream_house import spherical_uv


# Fish outlines in the 4608 x 2304 source, traced on two 1:1 inspection crops.
# Each crop origin is expressed on the 1536 x 768 overview.
SCHOOLS = [
    ((620, 455), [
        [(91,87),(112,89),(121,127),(141,151),(151,178),(128,184),(99,195),(66,178),(65,155),(89,146)],
        [(210,81),(238,87),(263,101),(321,128),(337,160),(319,174),(280,165),(249,144),(240,119)],
        [(162,134),(196,138),(261,172),(293,190),(301,214),(282,223),(238,216),(215,225),(192,203)],
        [(165,190),(221,204),(248,229),(313,213),(356,218),(362,238),(333,254),(326,280),(292,285),(254,305),(226,305),(226,280),(172,302),(153,286),(181,255),(204,242)],
        [(420,134),(453,125),(529,105),(555,88),(574,88),(577,124),(544,129),(501,152),(505,166),(471,172),(425,169)],
        [(431,188),(463,176),(503,156),(524,139),(540,135),(542,157),(526,181),(512,197),(534,207),(534,224),(504,229),(477,237),(448,231)],
        [(216,39),(242,33),(281,43),(326,61),(347,68),(382,76),(406,101),(420,120),(389,122),(365,109),(329,100),(298,94),(271,78),(242,72)],
    ]),
    ((665, 380), [
        [(84,49),(133,42),(171,43),(166,58),(143,65),(83,63)],
        [(145,43),(185,39),(211,46),(212,58),(170,60)],
        [(99,62),(138,57),(174,60),(185,72),(153,77),(101,75)],
        [(230,54),(256,51),(282,48),(285,63),(261,70),(234,66)],
    ]),
]


def fish_mask():
    mask = Image.new('L', (4608,2304))
    pen = ImageDraw.Draw(mask)
    for (x,y), school in SCHOOLS:
        for outline in school:
            pen.polygon([(3*x+u,3*y+v) for u,v in outline], fill=255)
    return mask.filter(ImageFilter.MaxFilter(9))


def clean_panorama(source, destination):
    image = Image.open(source).convert('RGB')
    mask = fish_mask()
    if image.size != mask.size:
        raise ValueError("Expected the original 4608 x 2304 Japanese garden panorama")
    # Solve the missing low-frequency water colour from the surrounding reflections.
    # Restore fine ripple texture from neighbouring unoccupied water in the same pond.
    for (x,y), school in SCHOOLS:
        points = np.array([point for outline in school for point in outline]) + [3*x,3*y]
        left,top = points.min(axis=0)-32
        right,bottom = points.max(axis=0)+32
        box=(left,top,right,bottom)
        missing=np.asarray(mask.crop(box))>0
        rgb=np.array(image.crop(box), dtype='f4')
        weight=(~missing).astype('f4')
        sigma=24 if y==455 else 10
        density=ndimage.gaussian_filter(weight,sigma)
        estimate=ndimage.gaussian_filter(rgb*weight[:,:,None],(sigma,sigma,0))
        estimate/=np.maximum(density[:,:,None],.00001)
        # Sample beyond the entire school. A smaller shift copies the fine
        # outlines of the next fish back into the repaired patch.
        dx,dy=(12,285) if y==455 else (-160,0)
        donor=np.array(image.crop((left+dx,top+dy,right+dx,bottom+dy)),dtype='f4')
        detail=donor-ndimage.gaussian_filter(donor,(9,9,0))
        estimate+=detail*.70
        outside=ndimage.distance_transform_edt(~missing)
        fade=np.clip(1-outside/14,0,1)
        alpha=(fade*fade*(3-2*fade))[:,:,None]
        image.paste(Image.fromarray(np.rint(rgb*(1-alpha)+estimate.clip(0,255)*alpha).astype('u1')),box)
    image.save(destination)


def clean_pond_mesh(points, faces):
    """Level the small protruding fish shapes onto the measured bed along their camera rays."""
    mask=np.asarray(fish_mask())
    def coordinates(vertices):
        xy=(spherical_uv(vertices)*mask.shape[::-1]).astype('i4')
        return xy[:,0]%mask.shape[1],xy[:,1].clip(0,mask.shape[0]-1)
    x,y=coordinates(points)
    marked=mask[y,x]>0
    # Survey the actual near pond below the foreground school. The distant school
    # sits against a stone bank, where only the painted texture should change.
    front=(x>1820)&(x<2520)&(y>1370)&(y<1700)
    bed=front & ~marked & (points[:,1]<-.68) & (points[:,1]>-.88)
    smooth=front & marked & (points[:,1]<-.38) & (points[:,1]>-.92)
    samples=np.column_stack((x[bed],y[bed]))
    tree=cKDTree(samples)
    _,nearest=tree.query(np.column_stack((x[smooth],y[smooth])),k=48)
    height=np.median(points[bed,1][nearest],axis=1)
    restored=points.copy()
    restored[smooth]*=(height/points[smooth,1])[:,None]
    # Border faces can meet an outline without containing a marked vertex.
    # Cover their complete footprint, so the old fish atlas cannot show from behind.
    lo_x,hi_x=x[faces].min(1),x[faces].max(1)
    lo_y,hi_y=y[faces].min(1),y[faces].max(1)
    area=np.pad((mask>0).astype('i4'),((1,0),(1,0))).cumsum(0,dtype='i4').cumsum(1,dtype='i4')
    hits=area[hi_y+1,hi_x+1]-area[lo_y,hi_x+1]-area[hi_y+1,lo_x]+area[lo_y,lo_x]
    project=(hits>0)&(hi_x-lo_x<mask.shape[1]//2)
    print(f"Restored {smooth.sum():,} pond vertices; projected clean water on {project.sum():,} faces.")
    return restored,project
