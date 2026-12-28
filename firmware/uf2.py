# Intel-HEX der T114-Firmware in eine UF2-Datei wandeln (Laufwerk-Verfahren des Startladers)
import struct,sys
mem={};base=0
for l in open(sys.argv[1]):
    b=bytes.fromhex(l.strip()[1:]);n,a,t=b[0],b[1]<<8|b[2],b[3];d=b[4:4+n]
    if t==4:base=int.from_bytes(d,'big')<<16
    elif t==2:base=int.from_bytes(d,'big')<<4
    elif t==0:
        for i,x in enumerate(d):mem[base+a+i]=x
pages=sorted({a&~255 for a in mem});out=b''
assert pages[0]==0x26000 and pages[-1]<0xED000,(hex(pages[0]),hex(pages[-1]))
for i,p in enumerate(pages):
    out+=struct.pack('<8I',0x0A324655,0x9E5D5157,0x2000,p,256,i,len(pages),0xADA52840)+bytes(mem.get(p+k,255) for k in range(256)).ljust(476,b'\0')+struct.pack('<I',0x0AB16F30)
open(sys.argv[2],'wb').write(out);print(len(pages),'Seiten',hex(pages[0]),hex(pages[-1]))
