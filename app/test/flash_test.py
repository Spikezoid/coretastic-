import subprocess,random,time,sys
t=bytearray(b'\xff'*900000);random.seed(4);t[0x10000:0x60000]=random.randbytes(0x50000)
t[0]=0xE9;t[12]=9;t[13]=0
t[0x8000:0x8002]=b'\xaa\x50';open('/tmp/img.bin','wb').write(t)
old=random.randbytes(3000000);open('/tmp/old.bin','wb').write(old)
subprocess.check_call('mkdir -p /tmp/t2 && javac -encoding UTF-8 -d /tmp/t2 app/src/de/coretastic/app/Proto.java app/src/de/coretastic/app/Esp.java app/test/F.java',shell=True)
def go(port,mode,*x):
    r=subprocess.Popen([sys.executable,'app/test/rom.py',str(port),'/tmp/o.bin',mode,'/tmp/old.bin']);time.sleep(1)
    o=subprocess.run(['java','-Dstdout.encoding=UTF-8','-cp','/tmp/t2','F',str(port),'/tmp/img.bin','/tmp/bak.bin',*x],capture_output=True,text=True);r.wait();print(o.stdout,o.stderr[-300:] if 'Exception' in o.stderr else '')
    b=open('/tmp/bak.bin','rb').read();return o.stdout,open('/tmp/o.bin','rb').read()[:len(t)]==t,len(b)==8<<20 and b[:len(old)]==old
for i,x in enumerate(((),('jtag',))):
    o,g,b=go(7101+i,'gut',*x);assert 'GESCHRIEBEN' in o and g and b   # der Nachbau verfaelscht zweimal einen Abschnitt, die App muss ihn neu lesen
o,g,b=go(7103,'bad');assert 'FEHLER' in o and 'GESCHRIEBEN' not in o
print('Flash-Test bestanden')
