# Erzeugt Pruefpakete unabhaengig von der App (offizielle Meshtastic-Protobufs + eigene MeshCore-Verschluesselung)
import struct,hashlib,hmac
from Crypto.Cipher import AES
from Crypto.Util import Counter
from meshtastic.protobuf import mesh_pb2,portnums_pb2
K=bytes.fromhex('d4f1bb3a20290759f0bcffabcf4e6901')
def mt(port,payload,fr=0xa1b2c3d4,pid=0x12345678,to=0xffffffff,ch=8,fl=(3<<5)|2):
    d=mesh_pb2.Data(portnum=port,payload=payload,bitfield=1).SerializeToString()
    n=struct.pack('<QI',pid,fr)+bytes(4)
    c=AES.new(K,AES.MODE_CTR,counter=Counter.new(128,initial_value=int.from_bytes(n,'big'))).encrypt(d)
    return struct.pack('<IIIBBBB',to,fr,pid,fl,ch,0,0)+c
S=bytes.fromhex('8b3387e9c5cdea6ac9e5edbaa115cd72')
def mc(txt,route=1,path=b'\x11\x22'):
    p=struct.pack('<IB',1700000000,0)+txt.encode(); p+=bytes(-len(p)%16)
    e=AES.new(S,AES.MODE_ECB).encrypt(p); m=hmac.new(S+bytes(16),e,hashlib.sha256).digest()[:2]
    return bytes([5<<2|route])+(bytes(4) if route in(0,3) else b'')+bytes([len(path)])+path+hashlib.sha256(S).digest()[:1]+m+e
adv=bytes([4<<2|1,0])+bytes(range(32))+bytes(4)+bytes(64)+bytes([0x92])+struct.pack('<ii',51000000,9500000)+'Repeater Köln'.encode()
u=mesh_pb2.User(id='!a1b2c3d4',long_name='Test Knoten',short_name='TK').SerializeToString()
for n,b in((1,mt(1,'Grüße aus Kassel 👋'.encode())),(1,mt(4,u,pid=5)),(1,mt(3,b'\x0d\0\0\0\0',pid=6)),(1,b'\x01\0\0\0'+mt(1,b'x',ch=0)[4:]),(0,mc('Anna: Hallo Netz ä')),(0,mc('Anna: Hallo Netz ä',path=b'\x11\x22\x33')),(0,mc('Bob: über Region',route=0)),(0,adv),(0,b'\x15'),(1,b'abc')): print(n,b.hex())
