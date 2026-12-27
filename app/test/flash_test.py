import subprocess,random,time,sys
t=bytearray(b'\xff'*900000);random.seed(4);t[0x10000:0x60000]=random.randbytes(0x50000)
for o in(0,0x10000):t[o]=0xE9;t[o+12]=9;t[o+13]=0
t[0x8000:0x8002]=b'\xaa\x50';open('/tmp/img.bin','wb').write(t)
subprocess.check_call('mkdir -p /tmp/t2 && javac -encoding UTF-8 -d /tmp/t2 app/src/de/coretastic/app/Proto.java app/src/de/coretastic/app/Esp.java app/test/F.java',shell=True)
def go(port,*x):
    r=subprocess.Popen([sys.executable,'app/test/rom.py',str(port),'/tmp/o.bin',*x]);time.sleep(1)
    o=subprocess.run(['java','-Dstdout.encoding=UTF-8','-cp','/tmp/t2','F',str(port),'/tmp/img.bin'],capture_output=True,text=True).stdout;r.wait();print(o);return o,open('/tmp/o.bin','rb').read()[:len(t)]==t
o,g=go(7101);assert 'OK [' in o and g
o,g=go(7102,'bad');assert 'FEHLER' in o
print('Flash-Test bestanden')
