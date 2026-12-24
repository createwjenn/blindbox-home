// Run with node after rebuilding room looks or shop assets. Pass the path to
// meshoptimizer 1.0.1's meshopt_simplifier.js if it isn't installed locally.
import {readFileSync, writeFileSync, readdirSync, mkdirSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {join} from 'node:path';
import assert from 'node:assert/strict';
import {lightProduct,lightRoom,packMesh} from './showroom_lighting.mjs';
const {MeshoptSimplifier: opt} = await import(process.argv.slice(2).find(arg=>!arg.startsWith('--')) || 'meshoptimizer');
await opt.ready;
const assets = fileURLToPath(new URL('../app/src/main/assets/',import.meta.url));
function read(file,base) {
    const raw=readFileSync(join(assets,file)), offset=base ? 4 : 20;
    const n=raw.readUInt32LE(base ? 0 : 12);
    const json=JSON.parse(raw.subarray(offset,offset+n));
    const body=base ? Buffer.concat([base,raw.subarray(4+n)]) : raw.subarray(28+n);
    assert.equal(json.buffers[0].byteLength,body.length);
    return {json,body};
}
function save(file,json,body,base) {
    const data=Buffer.from(JSON.stringify(json));
    const padded=Buffer.concat([data, Buffer.alloc((-data.length)&3,32)]);
    const words=(...v)=>Buffer.from(new Uint32Array(v).buffer);
    if(base) assert(body.subarray(0,base.length).equals(base));
    const output=base ? [words(padded.length),padded,body.subarray(base.length)] :
        [words(0x46546c67,2,28+padded.length+body.length,padded.length,0x4e4f534a),
         padded,words(body.length,0x004e4942),body];
    writeFileSync(join(assets,file),Buffer.concat(output));
}
function rewrite(json,body,edit) {
    const changes=new Map();
    const components={5121:Uint8Array,5123:Uint16Array,5125:Uint32Array,5126:Float32Array};
    function array(id) {
        const a=json.accessors[id],v=json.bufferViews[a.bufferView];
        const width={SCALAR:1,VEC2:2,VEC3:3,VEC4:4}[a.type];
        assert(!v.byteStride && !a.byteOffset && width);
        const values=new components[a.componentType](body.buffer,body.byteOffset+(v.byteOffset||0),a.count*width);
        assert.equal(v.byteLength,values.byteLength);
        return values.slice();
    }
    function replace(id,values,width) {
        const a=json.accessors[id];
        assert(!changes.has(a.bufferView));
        changes.set(a.bufferView, Buffer.from(values.buffer,values.byteOffset,values.byteLength));
        a.count=values.length/width;
        if(a.min || a.max) {
            a.min=Array(width).fill(Infinity);a.max=Array(width).fill(-Infinity);
            values.forEach((x,i)=>{const k=i%width;a.min[k]=Math.min(a.min[k],x);a.max[k]=Math.max(a.max[k],x)});
        }
    }
    for(const m of json.meshes) for(const p of m.primitives) {
        const modify=edit(m.name,json.accessors[p.indices].count/3);
        if(!modify) continue;
        const attrs=Object.fromEntries(Object.entries(p.attributes).map(([k,v])=>[k,array(v)]));
        const original=array(p.indices), indices=modify(Uint32Array.from(original),attrs);
        assert(indices.length && indices.length%3===0);
        const [map,n]=opt.compactMesh(indices);
        const count=attrs.POSITION.length/3;
        assert(map.length<=count);
        for(const [k,id] of Object.entries(p.attributes)) {
            const input=attrs[k], width=input.length/count;
            assert(Number.isInteger(width));
            const result=new input.constructor(n*width);
            map.forEach((v,i)=>{if(v<n) result.set(input.subarray(i*width,i*width+width),v*width)});
            replace(id,result,width);
        }
        replace(p.indices,original.constructor.from(indices),1);
    }
    let end=0,length=0;
    const chunks=[];
    for(const [i,v] of Array.from(json.bufferViews.entries()).sort((a,b)=>a[1].byteOffset-b[1].byteOffset)) {
        const start=v.byteOffset||0;
        assert(start>=end);
        const data=changes.get(i) || body.subarray(start,start+v.byteLength);
        const pad=(-data.length)&3;
        chunks.push(body.subarray(end,start),data,Buffer.alloc(pad));
        end=(start+v.byteLength+3)&~3;
        v.byteOffset=length+chunks.at(-3).length;
        v.byteLength=data.length;
        length=v.byteOffset+data.length+pad;
    }
    chunks.push(body.subarray(end));
    const output=Buffer.concat(chunks);
    json.buffers[0].byteLength=output.length;
    return output;
}
function simplify(ratio,error,flags=[]) {
    return (idx,a)=>{
        const [out]=opt.simplify(idx,a.POSITION,3,Math.max(12,Math.floor(idx.length*ratio/3)*3),error,flags);
        return out.length ? out : idx;
    };
}
// These solid boxes and cylinders have outward-facing triangles. Reject a face
// only if ALL possible eye positions inside the loft are on its back side.
function outside(idx,{POSITION:p}) {
    const out=[];
    for(let i=0;i<idx.length;i+=3) {
        const a=3*idx[i], b=3*idx[i+1], c=3*idx[i+2];
        const x=p[b]-p[a],y=p[b+1]-p[a+1],z=p[b+2]-p[a+2];
        const u=p[c]-p[a],v=p[c+1]-p[a+1],w=p[c+2]-p[a+2];
        const nx=y*w-z*v,ny=z*u-x*w,nz=x*v-y*u;
        if(nx*p[a]+ny*(p[a+1]-2)+nz*p[a+2] <=
           5*Math.abs(nx)+3*Math.abs(ny)+5*Math.abs(nz)+1e-8)
            out.push(idx[i],idx[i+1],idx[i+2]);
    }
    return Uint32Array.from(out);
}
// Keep all 73 floor lines, replacing each tiny 12-triangle beam with a
// two-triangle silver strip just above the tower glass. Retain the pyramid.
function bands(idx,a) {
    const p=a.POSITION, normal=a.NORMAL, out=[];
    const n=73*32;
    assert.equal(idx.length/3,n*12+44);
    for(let k=0;k<n;k++) {
        const first=k*24;
        for(const j of [0,12]) {
            const b=first+j;
            const x=(p[b*3]+p[(b+6)*3])/2, z=(p[b*3+2]+p[(b+6)*3+2])/2;
            const r=Math.hypot(x+24,z-3), nx=(x+24)/r,nz=(z-3)/r;
            for(const side of [0,1]) {
                p.set([x+.009*nx,p[b*3+1]+(side ? .016 : -.016),z+.009*nz],3*(b+side));
                normal.set([nx,0,nz],3*(b+side));
            }
        }
        out.push(first,first+12,first+1,first+1,first+12,first+13);
    }
    return outside(Uint32Array.from([...out,...idx.subarray(n*36)]),a);
}
const total=j=>j.meshes.flatMap(m=>m.primitives).reduce((n,p)=>n+j.accessors[p.indices].count/3,0);
const solid=new Set(['Sidewalk block','Roof parapet','Rooftop HVAC','Bridge roadway edge','Bridge deck','Suspension cable','Bridge light','Embarcadero seawall']);
// The panoramas and facades have identical base and emission textures, already
// graded for each weather study. Sample once, with no apartment light calculations.
function bakedDistance(doc) {
    for(const node of doc.nodes) {
        if (!node.name?.startsWith('SF ') || node.mesh===undefined) continue;
        for(const part of doc.meshes[node.mesh].primitives) {
            const m=doc.materials[part.material], pbr=m.pbrMetallicRoughness;
            if(!m.emissiveTexture || m.emissiveTexture.index!==pbr.baseColorTexture?.index) continue;
            const gain=Math.min(1,m.emissiveFactor[0]+.14);
            pbr.baseColorFactor=[gain,gain,gain,1];
            m.extensions={KHR_materials_unlit:{}};
            delete m.emissiveFactor;
            delete m.emissiveTexture;
        }
    }
}
// Keep the six extremal vertices so proxy and detailed models have identical
// bounds, pivot, support height and pick volume even when far away.
function merchandise(idx,a) {
    const p=a.POSITION, lock=new Uint8Array(p.length/3);
    for(let k=0;k<3;k++) {
        let min=k,max=k;
        for(let i=k;i<p.length;i+=3) {
            if(p[i]<p[min]) min=i;
            if(p[i]>p[max]) max=i;
        }
        lock[(min-k)/3]=lock[(max-k)/3]=1;
    }
    const [out]=opt.simplifyWithAttributes(idx,p,3,a.NORMAL,3,[.001,.001,.001],lock,
        Math.floor(idx.length*.22/3)*3,.006,['Permissive']);
    return out.length ? out : idx;
}
function skyline(name,n) {
    if(name==='Salesforce floor band' && n===28076) return bands;
    if(name==='East Bay ridgeline' && n>9000) return simplify(.30,.00055,['LockBorder']);
    return solid.has(name) ? outside : null;
}
// Loft originals live inside collection-room.glb. Package only the selected
// group's dependencies so a single preview never loads the whole apartment.
function exportLoftPreviews() {
    const {json,body}=read('collection-room.glb');
    mkdirSync(join(assets,'shop/loft'),{recursive:true});
    for(const group of json.nodes) {
        if(!group.name?.startsWith('furnishing_'))continue;
        const id=group.name.slice('furnishing_'.length);
        if(['record-player','stand','machine'].includes(id))continue;
        const j=structuredClone(json);
        delete j.extras;
        delete j.extensionsRequired;
        j.nodes=group.children.map(i=>j.nodes[i]);
        j.scenes=[{nodes:j.nodes.map((_,i)=>i)}];
        j.scene=0;
        const meshes=[...new Set(j.nodes.map(n=>n.mesh))];
        j.meshes=meshes.map(i=>j.meshes[i]);
        for(const n of j.nodes)n.mesh=meshes.indexOf(n.mesh);
        const packed=packMesh(j,body);
        save('shop/loft/'+id+'.glb',j,packed);
    }
}
const previewsOnly=process.argv.includes('--previews-only');
const shopOnly=previewsOnly || process.argv.includes('--shop-only');
if (!shopOnly) {
    const base='collection-room.glb';
    const {json,body}=read(base);
    const before=total(json);
    bakedDistance(json);
    const shared=rewrite(json,body,skyline);
    const variants=[];
    for(const name of readdirSync(join(assets,'atmosphere')).filter(f=>f.endsWith('.look'))) {
        const file='atmosphere/'+name, look=read(file,body);
        bakedDistance(look.json);
        const bin=rewrite(look.json,look.body,skyline);
        assert(bin.subarray(0,shared.length).equals(shared));
        variants.push([file,look.json,bin,shared]);
    }
    assert.equal(variants.length,8);
    save(base,json,shared);
    for(const args of variants) save(...args);
    console.log('Loft',before,total(json));
}
exportLoftPreviews();
const layout=JSON.parse(readFileSync(join(assets,'../../../../design/shop-source/display-bounds.json')));
const products=new Map(JSON.parse(readFileSync(join(assets,'furniture/catalogue.json'))).map(row=>[row[0],row]));
// Catalogue-only products use the same lighting, but are never loaded on entry.
const permanent=new Set(layout.map(d=>d.id));
mkdirSync(join(assets,'shop/previews'),{recursive:true});
for(const [id,row] of products) {
    if(permanent.has(id))continue;
    const asset=read('furniture/'+id+'.glb');
    lightProduct(asset,row);
    save('shop/previews/'+id+'.glb',asset.json,asset.body);
}
if(previewsOnly)process.exit(0);
const models=new Map();
mkdirSync(join(assets,'shop/distant'),{recursive:true});
let high=0,low=0;
for(const {id} of layout) {
    const file=id+'.glb';
    const asset=read('furniture/'+file);
    models.set(id,lightProduct(asset,products.get(id)));
    const {json,body}=asset, count=total(json);
    save('shop/items/'+file,json,body);
    high+=count;
    if(count>=4000) {
        const bin=rewrite(json,body,(_,n)=>n>80 ? merchandise : null);
        save('shop/distant/'+file,json,bin);
        console.log(file,count,total(json));
    }
    low+=total(json);
}
console.log('Merchandise',high,low);

const shop='shop/shop-interior.glb';
const shell=read('../../../../design/shop-source/shop-interior.glb'), shellCount=total(shell.json);
lightRoom(shell,layout,models);
function simplifyRoom(idx,a) {
    // Preserve the sampled pools of light, even across a geometrically flat wall.
    const light=Float32Array.from(a.COLOR_0,c=>c/255);
    const [out]=opt.simplifyWithAttributes(idx,a.POSITION,3,light,4,[.012,.012,.012,0],null,
        Math.floor(idx.length*.32/3)*3,.004,['LockBorder']);
    return out.length ? out : idx;
}
const compact=rewrite(shell.json,shell.body,(_,n)=>n>=3200 ? simplifyRoom : null);
save(shop,shell.json,compact);
console.log('Showroom',shellCount,total(shell.json));
if (!shopOnly) {
    // These two small static props accounted for over 100k triangles between them.
    for (const name of ['corner-shop','display-grass']) {
        const path='props/'+name+'.glb';
        const {json,body}=read(path), count=total(json);
        if(count<50000) continue;
        const bin=rewrite(json,body,(_,n)=>n>600 ? simplify(.32,.0016) : null);
        save(path,json,bin);
        console.log(name,count,total(json));
    }

    // Forty small moving instances live inside the machine by the window. Use
    // cheaper meshes there only, retaining full-detail props for prizes in hand.
    mkdirSync(join(assets,'props/globe'),{recursive:true});
    for(const name of ['gumball-red','gumball-pink','mini-slop']) {
        const {json,body}=read('props/'+name+'.glb'), count=total(json);
        const bin=rewrite(json,body,(_,n)=>n>48 ? simplify(.25,.005) : null);
        save('props/globe/'+name+'.glb',json,bin);
        console.log(name,count,total(json));
    }
}
