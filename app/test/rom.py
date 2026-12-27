# Nachgebauter Startlader des ESP32-S3 (nur ROM-Befehle) auf einem TCP-Port, zum Testen gegen esptool und die App.
import socket,struct,zlib,hashlib,sys
port,out=int(sys.argv[1]),sys.argv[2]; bad=len(sys.argv)>3
s=socket.socket();s.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1);s.bind(('127.0.0.1',port));s.listen(1);print('bereit',flush=True);c,_=s.accept()
fl=bytearray(b'\x55'*(8<<20));buf=b'';z=None;exp=0
def send(op,val=0,data=b'',st=b'\0\0\0\0'):
    b=struct.pack('<BBHI',1,op,len(data)+4,val)+data+st
    c.sendall(b'\xc0'+b.replace(b'\xdb',b'\xdb\xdd').replace(b'\xc0',b'\xdb\xdc')+b'\xc0')
REG={0x40001000:9}
try:
  while 1:
    d=c.recv(65536)
    if not d:break
    buf+=d
    while buf.count(b'\xc0')>=2:
        a=buf.index(b'\xc0');e=buf.index(b'\xc0',a+1);p=buf[a+1:e]
        if not p: buf=buf[e:];continue
        buf=buf[e+1:];p=p.replace(b'\xdb\xdc',b'\xc0').replace(b'\xdb\xdd',b'\xdb')
        if len(p)<8 or p[0]!=0:continue
        _,op,n,chk=struct.unpack('<BBHI',p[:8]);d=p[8:]
        if len(d)!=n: send(op,st=b'\1\5\0\0');continue
        w=struct.unpack('<%dI'%(min(n,24)//4),d[:min(n,24)//4*4])
        if op==8:
            for _ in range(8):send(op,0x20120707)
        elif op==0x0a:send(op,REG.get(w[0],0))
        elif op==9:send(op)
        elif op==0x14:send(op,0,struct.pack('<I8B2I',0,0,*[0]*7,9,0))
        elif op in(0x0d,0x0b,0x0f):send(op)
        elif op==0x10:
            assert len(w)==5 and w[2]==0x400; print('begin',w); fl[w[3]:w[3]+w[0]]=b'\xff'*w[0];z=zlib.decompressobj();pos=w[3];exp=0;send(op)
        elif op==0x11:
            q=d[16:];x=0xef
            for v in q:x^=v
            if x!=chk or w[1]!=exp or w[0]!=len(q): send(op,st=b'\1\7\0\0');continue
            exp+=1;r=z.decompress(q);fl[pos:pos+len(r)]=r;pos+=len(r);send(op)
        elif op==0x13:
            if bad: fl[5000]^=1
            send(op,0,hashlib.md5(fl[w[0]:w[0]+w[1]]).hexdigest().encode())
        elif op==0x12:send(op)
        else:print('unbekannt',hex(op));send(op,st=b'\1\5\0\0')
except ConnectionError:pass
open(out,'wb').write(fl)
