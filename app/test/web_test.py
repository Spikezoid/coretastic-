# Testet den Web-Flasher in Chrome: navigator.serial wird durch eine Bruecke zum nachgebauten Startlader ersetzt.
import asyncio,base64,os,subprocess,sys,random
from playwright.async_api import async_playwright
R=os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
old=bytearray(random.Random(4).randbytes(3000000))
t=bytearray(b'\xff'*900000);t[0x10000:0x60000]=random.Random(5).randbytes(0x50000);t[0]=0xE9;t[12]=9;t[13]=0;t[0x8000:0x8002]=b'\xaa\x50'
KEEP='neu' not in sys.argv                       # ohne 'neu': Update von Coretastic, PIN und Kopplung muessen bleiben
if KEEP: old[0x8000:0x9000]=t[0x8000:0x9000];old[0x9100:0x910B]=b'coretastic\0'
open('/tmp/old.bin','wb').write(old)
F=R+'/flasher/';open(F+'coretastic-v3.bin','wb').write(t);open(F+'firmware.json','w').write('{"version":"test","v3":"coretastic-v3.bin"}')
JS='''const mk=()=>({opened:0,getInfo:()=>({usbVendorId:0x10c4,usbProductId:0xea60}),async open(){await window.pyOpen();const me=this;window.push=null;
 this.readable=new ReadableStream({start(c){window.push=s=>{try{c.enqueue(Uint8Array.from(atob(s),x=>x.charCodeAt(0)))}catch(e){}}}});
 this.writable=new WritableStream({async write(b){let s='';for(const x of b)s+=String.fromCharCode(x);await window.pyWrite(btoa(s))}})},async close(){},async setSignals(){},addEventListener(){},removeEventListener(){}});
Object.defineProperty(navigator,'serial',{value:{requestPort:async()=>mk(),addEventListener(){}}});delete window.showSaveFilePicker;'''
async def main():
    srv=subprocess.Popen([sys.executable,'-m','http.server','8098','-d',F],stderr=subprocess.DEVNULL)
    rom=subprocess.Popen([sys.executable,R+'/app/test/rom.py','7200','/tmp/web_o.bin','gut','/tmp/old.bin']);await asyncio.sleep(1)
    async with async_playwright() as p:
        b=await p.chromium.launch(executable_path='/usr/bin/google-chrome',args=['--no-sandbox','--no-proxy-server']);g=await b.new_page(viewport={'width':420,'height':900});st={}
        g.on('pageerror',lambda e:print('Seitenfehler',e))
        async def opn():
            if 'w' in st:return
            r,st['w']=await asyncio.open_connection('127.0.0.1',7200)
            async def pump():
                while d:=await r.read(65536): await g.evaluate('s=>window.push&&window.push(s)',base64.b64encode(d).decode())
            st['t']=asyncio.create_task(pump())
        async def wr(s): st['w'].write(base64.b64decode(s));await st['w'].drain()
        await g.expose_function('pyOpen',opn);await g.expose_function('pyWrite',wr);await g.add_init_script(JS);await g.goto('http://localhost:8098/');await g.wait_for_timeout(500)
        await g.screenshot(path='/tmp/web1.png',full_page=True);await g.click('#go');await g.wait_for_selector('dialog[open]');await g.screenshot(path='/tmp/web2.png')
        async with g.expect_download(timeout=240000) as d: await g.click('text=Sichern und aufspielen')
        f=await d.value;await f.save_as('/tmp/web_bak.bin');print(f.suggested_filename);await g.click('text=Ja, weiter')
        try: await g.wait_for_function("/Fertig|Siehe/.test(document.getElementById('msg').textContent)",timeout=200000)
        finally: print(await g.inner_text('#msg'));print((await g.text_content('#log'))[-300:])
        await b.close()
    if 'w' in st:
        st['w'].close()
        try: await st['w'].wait_closed()
        except Exception: pass
    rom.wait();srv.kill()
    x=open('/tmp/web_bak.bin','rb').read();assert len(x)==8<<20 and x[:len(old)]==old,'Sicherung falsch'
    want=t[:]
    if KEEP: want[0x9000:0xE000]=old[0x9000:0xE000]
    assert open('/tmp/web_o.bin','rb').read()[:len(t)]==want,'Inhalt falsch';print('Web-Flasher-Test bestanden')
    os.remove(F+'coretastic-v3.bin');os.remove(F+'firmware.json')
asyncio.run(main())
