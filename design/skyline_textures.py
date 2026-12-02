"""Shared bay texture for all four light studies."""
import numpy as np
from PIL import Image

def water_image(phase='day'):
    colors={'day':(62,117,137),'sunrise':(117,136,155),'sunset':(93,105,129),'night':(13,31,48)}
    y,x=np.mgrid[:512,:1024];rng=np.random.default_rng(919)
    ripple=np.sin(y*.38+np.sin(x*.063)*4)+.4*np.sin(y*.81+x*.09)+rng.normal(0,.3,x.shape)
    base=np.array(colors[phase]);gain=1.5 if phase=='night' else 2.5
    arr=base+ripple[:,:,None]*gain
    # Broken warm/cool reflections, subdued enough to keep the bay dark at night.
    reflection=np.exp(-((x-650)/190)**2)*np.maximum(0,np.sin(y*.49+np.sin(x*.02)))
    if phase!='day':arr+=reflection[:,:,None]*np.array((25,17,7))
    return Image.fromarray(np.uint8(np.clip(arr,0,255)))

