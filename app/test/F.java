import de.coretastic.app.Esp; import java.io.*; import java.net.*; import java.nio.file.*; import java.util.*;
public class F { public static void main(String[] a) throws Exception {
  final Socket s=new Socket("127.0.0.1",Integer.parseInt(a[0])); s.setTcpNoDelay(true); final boolean jtag=a.length>3;
  Esp.Port p=new Esp.Port(){ public void write(byte[] d)throws IOException{s.getOutputStream().write(d);} public int read(byte[] b,int t)throws IOException{s.setSoTimeout(t);try{return Math.max(0,s.getInputStream().read(b));}catch(SocketTimeoutException e){return 0;}} public void baud(int b){} public void lines(boolean d,boolean r){} public boolean jtag(){return jtag;} public void pause(int ms)throws IOException{try{Thread.sleep(ms);}catch(Exception e){}} };
  try { Esp e=new Esp(p,Files.readAllBytes(Paths.get("app/assets/stub_s3.bin")),(t,q)->{}); int n=e.open(); System.out.println("Speicher "+n);
    ByteArrayOutputStream o=new ByteArrayOutputStream(); e.read(n,o); Files.write(Paths.get(a[2]),o.toByteArray()); System.out.println("GESICHERT "+o.size());
    byte[] f=Files.readAllBytes(Paths.get(a[1])); boolean k=e.keeps(f); System.out.println(k?"BEHALTEN":"ALLES NEU"); e.write(f,n,k); e.restart(); System.out.println("GESCHRIEBEN"); } catch(IOException e){System.out.println("FEHLER: "+e.getMessage());} s.close(); } }
