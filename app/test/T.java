import de.coretastic.app.Proto; import java.io.*; import java.util.*;
public class T { static int bad=0; static void eq(Object a,Object b){ if(!Objects.equals(a,b)){bad++;System.out.println("FEHLER: "+a+" statt "+b);} }
 public static void main(String[] x) throws Exception { BufferedReader r=new BufferedReader(new InputStreamReader(System.in)); List<Proto.Msg> m=new ArrayList<>(); String l;
  while((l=r.readLine())!=null){ String[] p=l.split(" "); byte[] b=new byte[p[1].length()/2]; for(int i=0;i<b.length;i++) b[i]=(byte)Integer.parseInt(p[1].substring(2*i,2*i+2),16); Proto.Msg q=Proto.parse(Integer.parseInt(p[0]),b); m.add(q); System.out.println(q.kind+" | "+q.from+" | "+q.name+" | "+q.text+" | "+q.detail+" | "+q.hops); }
  eq(m.get(0).text,"Grüße aus Kassel 👋"); eq(m.get(0).from,"!a1b2c3d4"); eq(m.get(0).hops,1); eq(m.get(1).name,"Test Knoten"); eq(m.get(2).kind,"Position"); eq(m.get(3).kind,"Verschlüsselt");
  eq(m.get(4).text,"Hallo Netz ä"); eq(m.get(4).from,"Anna"); eq(m.get(4).key,m.get(5).key); eq(m.get(5).hops,3); eq(m.get(6).text,"über Region"); eq(m.get(7).name,"Repeater Köln"); eq(m.get(7).detail,"Repeater"); eq(m.get(8).kind,"Nicht lesbar"); eq(m.get(9).kind,"Nicht lesbar");
  Random g=new Random(1); int ghost=0; for(int i=0;i<200000;i++){ byte[] b=new byte[16+20+g.nextInt(60)]; g.nextBytes(b); if(Proto.parse(1,b).text!=null) ghost++; if(Proto.parse(0,b).text!=null) ghost++; } System.out.println("Geister-Nachrichten aus 400000 Zufallspaketen: "+ghost); if(ghost>5) bad++;
  Proto.Joiner j=new Proto.Joiner(); eq(j.add(new byte[]{1,0x02,7}),null); eq(Arrays.toString(j.add(new byte[]{1,0x12,8})),"[7, 8]"); eq(j.add(new byte[]{2,0x12,8}),null);
  System.out.println(bad==0?"Alle Prüfungen bestanden":bad+" Fehler"); System.exit(bad); } }
