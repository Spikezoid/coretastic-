// Ablauf ohne Oberflaeche, damit er mit einem nachgebauten Geraet testbar ist (test in app/test/web_test.py)
export const CHUNK=0x40000;
const md5=b=>SparkMD5.ArrayBuffer.hash(b.buffer.byteLength===b.byteLength?b.buffer:b.slice().buffer);
export const esp32ok=d=>d.length>=0x10010&&d.length<=16<<20&&d[0]===0xE9&&d[12]===9&&d[0x8000]===0xAA&&d[0x8001]===0x50;
export function kind(b){let s='';const t=new TextDecoder('latin1');let ct=false,mc=false,mt=false;
  for(let i=0;i<b.length;i+=1<<20){s=t.decode(b.subarray(i,i+(1<<20)+16));ct||=s.includes('Coretastic ');mc||=s.includes('MeshCore');mt||=s.includes('meshtastic')}
  return ct?'Coretastic':mt&&!mc?'Meshtastic':mc&&!mt?'MeshCore':'Firmware'}
/** Liest den ganzen Speicher und vergleicht jeden Abschnitt mit der Pruefsumme des Chips. */
export async function readAll(l,size,prog){const out=new Uint8Array(size);
  for(let a=0;a<size;a+=CHUNK){const n=Math.min(CHUNK,size-a);
    for(let t=0;;t++){let d=null,err=null;
      try{d=await l.readFlash(a,n);if(d.length!==n||md5(d)!==await l.flashMd5sum(a,n))throw new Error('Prüffehler beim Lesen.')}catch(e){err=e}
      if(!err){out.set(d,a);break}
      if(t>=3)throw err;await new Promise(r=>setTimeout(r,500))}
    prog((a+n)/size)}
  return out}
export async function writeAll(l,img,prog){
  await l.writeFlash({fileArray:[{data:img,address:0}],flashMode:'keep',flashFreq:'keep',flashSize:'keep',eraseAll:false,compress:true,reportProgress:(i,w,n)=>prog(w/n)});
  const pad=new Uint8Array(Math.ceil(img.length/4)*4).fill(255);pad.set(img);
  if(await l.flashMd5sum(0,pad.length)!==md5(pad))throw new Error('Die Prüfung ist fehlgeschlagen. Bitte noch einmal aufspielen.')}
export function uf2ok(f,ours){if(f.length<512||f.length%512)return false;const v=new DataView(f.buffer,f.byteOffset,f.length),n=f.length/512;
  for(let i=0;i<n;i++){const o=i*512,g=k=>v.getUint32(o+k,true);
    if(g(0)!==0x0A324655||g(4)!==0x9E5D5157||g(508)!==0x0AB16F30||g(20)!==i||g(24)!==n)return false;
    if(ours&&(g(28)!==0xADA52840||g(12)<0x26000||g(12)>=0xED000))return false}
  return true}
