# Prueft die von der App gebauten Sendepakete mit den offiziellen Meshtastic-Protobufs und eigener MeshCore-Entschluesselung
import struct,sys,hmac,hashlib
from Crypto.Cipher import AES
from Crypto.Util import Counter
from meshtastic.protobuf import mesh_pb2
m,t,u=[bytes.fromhex(l) for l in open(sys.argv[1]).read().split()]
S=bytes.fromhex('8b3387e9c5cdea6ac9e5edbaa115cd72');K=bytes.fromhex('d4f1bb3a20290759f0bcffabcf4e6901')
assert m[0]==0x15 and m[1]==0 and m[2]==hashlib.sha256(S).digest()[0] and m[3:5]==hmac.new(S+bytes(16),m[5:],hashlib.sha256).digest()[:2]
p=AES.new(S,AES.MODE_ECB).decrypt(m[5:]);assert struct.unpack('<IB',p[:5])==(1700000000,0) and p[5:].rstrip(b'\0').decode()=='Christian: Hallo Netz ä'
def mt(b):
    to,fr,i,fl,ch,nh,rl=struct.unpack('<IIIBBBB',b[:16]);assert (to,fr,fl,ch,nh,rl)==(0xffffffff,0xf1b2c3d4,0x63,8,0,0xd4)
    return mesh_pb2.Data.FromString(AES.new(K,AES.MODE_CTR,counter=Counter.new(128,initial_value=int.from_bytes(struct.pack('<QII',i,fr,0),'big'))).decrypt(b[16:]))
d=mt(t);assert d.portnum==1 and d.payload.decode()=='Grüße'
d=mt(u);n=mesh_pb2.User.FromString(d.payload);assert d.portnum==4 and (n.id,n.long_name,n.short_name,n.hw_model)==('!f1b2c3d4','Christian Klein','Chri',43)
print('Sendepakete in Ordnung')
