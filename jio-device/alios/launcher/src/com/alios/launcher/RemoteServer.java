package com.alios.launcher;
import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.*;
import java.lang.ref.WeakReference;
import java.net.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;

/**
 * The phone remote: a tiny LAN HTTP server (PIN 5253, cookie session).
 * 0.6 adds live touch injection, real text typing, quality-selectable screen
 * streaming and phone-to-TV APK installation (root, silent).
 */
final class RemoteServer {
  private final WeakReference<MainActivity> owner;
  private final Context context;
  private NsdManager nsdManager;
  private NsdManager.RegistrationListener nsdListener;
  private final Handler ui=new Handler(Looper.getMainLooper());
  private final ThreadPoolExecutor clients=new ThreadPoolExecutor(8,8,0L,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<Runnable>(24));
  private final ThreadPoolExecutor actions=new ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<Runnable>(128));
  private volatile ServerSocket server; private volatile boolean running; private Thread acceptThread;
  private final Object shotLock=new Object(); private byte[] lastShot; private long lastShotAt; private int lastShotW=-1,lastShotQ=-1;
  private volatile Socket streamSocket;
  private String helperLocal="/data/local/tmp/alios-cap.sh";
  private volatile byte[] castFrame; private volatile long castStamp;
  private volatile boolean castStopped;
  private volatile String castPhoneState="idle";
  private volatile long castPhoneStateStamp;
  private volatile String castOrientation="unknown";
  private volatile int castWidth,castHeight;
  private byte[] castApkBytes;

  private final SecureRandom random=new SecureRandom();
  private final HashMap<String,RateWindow> rateWindows=new HashMap<String,RateWindow>();
  private static final class RateWindow {long start;int count;}
  private volatile String pin,token,address="Phone Remote is starting..."; private volatile long expires,lockedUntil; private volatile int failures,port,lockouts;
  RemoteServer(MainActivity activity){owner=new WeakReference<MainActivity>(activity);context=activity.getApplicationContext();helperLocal=activity.getFilesDir().getAbsolutePath()+"/alios-cap.sh";renew();}
  synchronized void renew(){pin="5253";byte[] b=new byte[16];random.nextBytes(b);StringBuilder s=new StringBuilder();for(byte n:b)s.append(String.format(Locale.US,"%02x",n&255));token=s.toString();expires=0;failures=0;}
  String pin(){return pin;}int port(){return port;}
  byte[] castFrame(){return castFrame;}long castStamp(){return castStamp;}
  String castPhoneState(){return castPhoneState;}long castPhoneStateStamp(){return castPhoneStateStamp;}String castOrientation(){return castOrientation;}int castWidth(){return castWidth;}int castHeight(){return castHeight;}
  void clearCastFrame(){castFrame=null;castStamp=0;}
  void stopCastSession(){castStopped=true;castPhoneState="stopped";castPhoneStateStamp=System.currentTimeMillis();clearCastFrame();}
  // Keep 8099 retired with the removed Bridge root-command service.
  void start(){if(running)return;running=true;acceptThread=new Thread(new Runnable(){public void run(){try{for(int p=8090;p<=8098;p++){try{server=new ServerSocket(p,8);port=p;break;}catch(IOException e){android.util.Log.w("AliOS","Port unavailable: "+p,e);}}if(server==null){address="No available port on this box";running=false;return;}address=resolveAddress();advertiseService(port);while(running){Socket s=null;try{s=server.accept();final Socket client=s;clients.execute(new Runnable(){public void run(){serve(client);}});}catch(RejectedExecutionException e){if(s!=null)try{s.close();}catch(IOException ignored){}}catch(IOException e){if(running)android.util.Log.e("AliOS","Accept failed",e);}}}catch(Throwable e){android.util.Log.e("AliOS","Remote unavailable",e);address="Phone Remote unavailable on this box";running=false;}}},"AliOS remote");acceptThread.start();}
  private synchronized void advertiseService(int activePort){
    try{
      nsdManager=(NsdManager)context.getSystemService(Context.NSD_SERVICE);
      if(nsdManager==null)return;
      NsdServiceInfo service=new NsdServiceInfo();
      service.setServiceName("AliOS-"+activePort);
      service.setServiceType("_alios._tcp.");
      service.setPort(activePort);
      service.setAttribute("version","0.9.0".getBytes("UTF-8"));
      service.setAttribute("port",String.valueOf(activePort).getBytes("UTF-8"));
      service.setAttribute("pin-required","true".getBytes("UTF-8"));
      nsdListener=new NsdManager.RegistrationListener(){
        public void onServiceRegistered(NsdServiceInfo info){android.util.Log.i("AliOS","LAN service advertised: "+info.getServiceName());if(!running)stopAdvertisement();}
        public void onRegistrationFailed(NsdServiceInfo info,int error){android.util.Log.w("AliOS","LAN service advertisement failed: "+error);}
        public void onServiceUnregistered(NsdServiceInfo info){android.util.Log.i("AliOS","LAN service advertisement stopped");}
        public void onUnregistrationFailed(NsdServiceInfo info,int error){android.util.Log.w("AliOS","LAN service unregistration failed: "+error);}
      };
      nsdManager.registerService(service,NsdManager.PROTOCOL_DNS_SD,nsdListener);
    }catch(Throwable e){android.util.Log.w("AliOS","mDNS advertisement unavailable",e);}
  }
  private synchronized void stopAdvertisement(){
    if(nsdManager!=null&&nsdListener!=null){try{nsdManager.unregisterService(nsdListener);}catch(Throwable e){android.util.Log.w("AliOS","Could not stop mDNS advertisement",e);}}
    nsdListener=null;nsdManager=null;
  }
  void stop(){running=false;stopAdvertisement();try{if(server!=null)server.close();}catch(IOException e){android.util.Log.w("AliOS","Socket close failed",e);}try{if(streamSocket!=null)streamSocket.close();}catch(IOException ignored){}streamSocket=null;castFrame=null;castStamp=0;castPhoneState="idle";castPhoneStateStamp=0;castOrientation="unknown";castWidth=0;castHeight=0;castStopped=false;synchronized(rateWindows){rateWindows.clear();}clients.shutdownNow();actions.shutdownNow();renew();}
  String address(){return address;}
  boolean isAlive(){ServerSocket s=server;Thread t=acceptThread;return running&&s!=null&&!s.isClosed()&&t!=null&&t.isAlive();}
  void refreshAddress(){if(port>0&&running)address=resolveAddress();}
  private String resolveAddress(){try{Enumeration<NetworkInterface> it=NetworkInterface.getNetworkInterfaces();while(it.hasMoreElements()){NetworkInterface net=it.nextElement();if(!net.isUp()||net.isLoopback())continue;Enumeration<InetAddress> addrs=net.getInetAddresses();while(addrs.hasMoreElements()){InetAddress a=addrs.nextElement();if(a instanceof Inet4Address&&!a.isLoopbackAddress()&&privateIp(a))return "http://"+a.getHostAddress()+":"+port;}}}catch(Exception e){android.util.Log.w("AliOS","No LAN address",e);}return "Connect to Wi-Fi or Ethernet";}
  private boolean privateIp(InetAddress ip){byte[] b=ip.getAddress();int a=b[0]&255,c=b[1]&255;return a==10||a==172&&c>=16&&c<=31||a==192&&c==168||a==169&&c==254;}
  private boolean equal(String a,String b){return MessageDigest.isEqual(a.getBytes(java.nio.charset.StandardCharsets.UTF_8),b.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
  private String cookieValue(String h){for(String s:h.split(";")){s=s.trim();if(s.startsWith("alios="))return s.substring(6);}return "";}
  private String value(String body,String key)throws UnsupportedEncodingException{for(String s:body.split("&")){int n=s.indexOf('=');if(n>0&&s.substring(0,n).equals(key))return URLDecoder.decode(s.substring(n+1),"UTF-8");}return "";}
  private static String esc(String v){StringBuilder b=new StringBuilder("\"");for(int i=0;i<v.length();i++){char c=v.charAt(i);if(c=='\\'||c=='"')b.append('\\').append(c);else if(c=='\n')b.append("\\n");else if(c=='\r')b.append("\\r");else if(c=='\t')b.append("\\t");else if(c<32)b.append(String.format(Locale.US,"\\u%04x",(int)c));else b.append(c);}return b.append('"').toString();}
  private static int clamp(int v,int lo,int hi){return v<lo?lo:(v>hi?hi:v);}
  private static float num(String s,float fallback){try{return Float.parseFloat(s);}catch(Throwable e){return fallback;}}
  private static int inum(String s,int fallback){try{return Integer.parseInt(s.trim());}catch(Throwable e){return fallback;}}
  private void notice(final String message){final MainActivity a=owner.get();if(a!=null)ui.post(new Runnable(){public void run(){try{a.remoteNotice(message);}catch(Throwable ignored){}}});}
  private boolean rateAllowed(String ip,String path){
    int max=120;long period=60000L;
    if("/api/pin".equals(path)){max=8;period=60000L;}
    else if("/api/install".equals(path)||"/api/install_local".equals(path)){max=3;period=60000L;}
    else if("/api/key".equals(path)){max=35;period=1000L;}
    else if("/api/touch".equals(path)||"/api/mouse".equals(path)){max=45;period=1000L;}
    else if("/api/type".equals(path)||"/api/text".equals(path)){max=10;period=1000L;}
    else if("/api/cast/frame".equals(path)){max=12;period=1000L;}
    else if("/api/cast/state".equals(path)){max=12;period=1000L;}
    else if("/api/screen".equals(path)){max=10;period=1000L;}
    else if("/api/code/message".equals(path)){max=3;period=60000L;}
    else if("/api/code/status".equals(path)){max=30;period=60000L;}
    String key=ip+path;long now=SystemClock.elapsedRealtime();
    synchronized(rateWindows){
      RateWindow w=rateWindows.get(key);
      if(w==null){
        if(rateWindows.size()>=1024){java.util.Iterator<Map.Entry<String,RateWindow>> it=rateWindows.entrySet().iterator();boolean removed=false;while(it.hasNext()){if(now-it.next().getValue().start>120000L){it.remove();removed=true;break;}}if(!removed)return false;}
        w=new RateWindow();w.start=now;rateWindows.put(key,w);
      }
      if(now-w.start>=period){w.start=now;w.count=0;}
      if(w.count>=max)return false;
      w.count++;
      if(rateWindows.size()>512){java.util.Iterator<Map.Entry<String,RateWindow>> it=rateWindows.entrySet().iterator();while(it.hasNext()){RateWindow old=it.next().getValue();if(now-old.start>120000L)it.remove();}}
      return true;
    }
  }

  private void serve(Socket sock){
    try{
      sock.setSoTimeout(8000);
      if(!privateIp(sock.getInetAddress())){sock.close();return;}
      InputStream in=sock.getInputStream();
      ByteArrayOutputStream header=new ByteArrayOutputStream();int prev=0,c;
      while((c=in.read())!=-1){header.write(c);if(header.size()>8192)throw new IOException("Request too large");if(prev==13&&c==10&&header.toString("UTF-8").endsWith("\r\n\r\n"))break;prev=c;}
      String h=header.toString("UTF-8");String[] lines=h.split("\r\n");if(lines.length==0)throw new IOException("Empty request");
      String[] first=lines[0].split(" ");if(first.length<2)throw new IOException("Bad request");
      int length=0;String cookie="",castHeaderState="",castHeaderOrientation="";int castHeaderWidth=0,castHeaderHeight=0;
      for(String line:lines){String low=line.toLowerCase(Locale.US);if(low.startsWith("content-length:"))length=Integer.parseInt(line.substring(15).trim());if(low.startsWith("cookie:"))cookie=line.substring(7).trim();if(low.startsWith("x-alios-cast-state:"))castHeaderState=line.substring(19).trim().toLowerCase(Locale.US);if(low.startsWith("x-alios-width:"))castHeaderWidth=inum(line.substring(14),0);if(low.startsWith("x-alios-height:"))castHeaderHeight=inum(line.substring(15),0);if(low.startsWith("x-alios-orientation:"))castHeaderOrientation=line.substring(20).trim().toLowerCase(Locale.US);}
      if(length<0||length>400*1024*1024)throw new IOException("Bad length");
      String path=first[1],query="",method=first[0];
      int qi=path.indexOf('?');if(qi>=0){query=path.substring(qi+1);path=path.substring(0,qi);}
      long bodyLimit="/api/install".equals(path)?256L*1024L*1024L:"/api/cast/frame".equals(path)?3L*1024L*1024L:"/api/code/message".equals(path)?32768L:65536L;
      if(length>bodyLimit){respond(sock,413,"application/json; charset=utf-8","{\"error\":\"Request body is too large.\"}","");return;}
      String remoteIp=sock.getInetAddress().getHostAddress();
      if(!rateAllowed(remoteIp,path)){respond(sock,429,"application/json; charset=utf-8","{\"error\":\"Please slow down and try again.\"}","");return;}
      boolean authed=cookie.contains("alios=")&&expires>=System.currentTimeMillis()&&equal(cookieValue(cookie),token);
      String result="{}",extra="";int code=200;

      if(path.equals("/api/ping")&&method.equals("GET")){
        MainActivity p0=owner.get();String pv="?";
        if(p0!=null)try{pv=p0.getPackageManager().getPackageInfo(p0.getPackageName(),0).versionName;}catch(Throwable ignored){}
        respond(sock,200,"application/json; charset=utf-8","{\"ok\":true,\"app\":\"AliOS\",\"v\":"+esc(pv)+"}","");return;
      }
      if(path.equals("/api/version")&&method.equals("GET")){
        MainActivity v0=owner.get();String v="?";
        if(v0!=null)try{v=v0.getPackageManager().getPackageInfo(v0.getPackageName(),0).versionName;}catch(Throwable ignored){}
        respond(sock,200,"application/json; charset=utf-8","{\"ok\":true,\"version\":"+esc(v)+"}","");return;
      }
      if((path.equals("/")||path.equals("/code"))&&method.equals("GET")){respond(sock,200,"text/html; charset=utf-8",RemotePage.HTML,"");return;}
      if(path.equals("/cast.apk")&&method.equals("GET")){byte[] apk=castApk();if(apk==null){respond(sock,404,"text/plain; charset=utf-8","Cast app not built.","");return;}respond(sock,200,"application/vnd.android.package-archive",apk,"Content-Disposition: attachment; filename=AliOS-Cast.apk\r\n");return;}
      if(path.equals("/api/pin")&&method.equals("POST")){
        byte[] bytes=readBody(in,length);
        String candidate=value(new String(bytes,"UTF-8"),"pin");
        synchronized(this){
          long now=System.currentTimeMillis();
          if(now<lockedUntil){long left=(lockedUntil-now+999)/1000;result="{\"error\":\"Too many attempts. Try again in "+left+" seconds.\"}";}
          else if(equal(candidate,pin)){failures=0;lockouts=0;lockedUntil=0;expires=now+86400000L;castStopped=false;castFrame=null;castStamp=0;castPhoneState=validCastState(castHeaderState)?castHeaderState:"connecting";castPhoneStateStamp=now;extra="Set-Cookie: alios="+token+"; HttpOnly; SameSite=Strict; Path=/; Max-Age=86400\r\n";result="{\"ok\":true}";notice("A phone paired with AliOS.");}
          else{if(++failures>=5){lockouts=Math.min(5,lockouts+1);long delay=60000L*(1L<<(lockouts-1));lockedUntil=now+Math.min(delay,960000L);failures=0;notice("Phone pairing is locked after repeated incorrect PIN attempts.");}result="{\"error\":\"Incorrect PIN.\"}";}
        }
      }
      else if(!authed){result="{\"error\":\"Pair with the TV first.\"}";code=403;}
      else if(path.equals("/api/install")&&method.equals("POST")){install(sock,in,length);return;}
      else if(path.equals("/api/cast/state")&&method.equals("POST")){receiveCastState(sock,in,length);return;}
      else if(path.equals("/api/cast/frame")&&method.equals("POST")){receiveFrame(sock,in,length,castHeaderState,castHeaderWidth,castHeaderHeight,castHeaderOrientation);return;}
      else if(path.equals("/api/code/status")&&method.equals("GET")){MainActivity a=owner.get();result=a==null?"{\"connected\":false,\"tool_access\":\"unverified\"}":a.remoteCodeStatus();}
      else if(path.equals("/api/state")&&method.equals("GET")){MainActivity a=owner.get();result=a==null?"{\"error\":\"TV not reachable\"}":a.remoteState();}
      else if(path.equals("/api/localapks")&&method.equals("GET")){result=localApks();}
      else if(path.equals("/api/tvaudio")&&method.equals("GET")){
        // Experimental: a 5 s clip of whatever the box is playing, recorded with tinycap.
        byte[] clip=recordTvAudio(5);
        if(clip==null){code=501;result="{\"error\":\"This box has no audio capture tool (tinycap).\"}";}
        else{respond(sock,200,"audio/wav",clip,"Content-Disposition: inline; filename=alios-tv.wav\r\n");return;}
      }
      else if(path.equals("/api/screen")&&method.equals("GET")){
        int w=clamp(inum(qvalue(query,"w"),960),240,1920),q=clamp(inum(qvalue(query,"q"),62),30,92);
        byte[] shot=captureScreen(w,q);
        if(shot==null){code=503;result="{\"error\":\"Screen view needs root on this box\"}";}
        else{respond(sock,200,"image/jpeg",shot,"");return;}
      }
      else if(path.equals("/api/stream")&&method.equals("GET")){
        int w=clamp(inum(qvalue(query,"w"),960),240,1920),q=clamp(inum(qvalue(query,"q"),62),30,92);
        stream(sock,w,q);return;
      }
      else if(method.equals("POST")){
        final MainActivity a=owner.get();
        byte[] bytes=readBody(in,length);
        String body=new String(bytes,"UTF-8");
        if(a==null){code=503;result="{\"error\":\"TV not reachable\"}";}
        else if(path.equals("/api/code/message")){
          String prompt=value(body,"text").trim();
          if(prompt.length()>2000){code=413;result="{\"error\":\"Keep the question under 2,000 characters.\"}";}
          else try{String answer=a.remoteCodeMessage(prompt);result="{\"ok\":true,\"reply\":"+esc(answer)+"}";}
          catch(Exception e){code=409;String message=e.getMessage()==null?"OpenCode request was not completed.":e.getMessage();result="{\"error\":"+esc(message)+"}";}
        }
        else if(path.equals("/api/key")){
          final int key=inum(value(body,"key"),-1);
          if(!allowed(key)){code=400;result="{\"error\":\"Key not allowed\"}";}
          else{ui.post(new Runnable(){public void run(){Guard.run(a,new Runnable(){public void run(){a.remoteKey(key);}});}});result="{\"ok\":true}";}
        }
        else if(path.equals("/api/launch")){
          final String pkg=value(body,"package");
          if(!pkg.matches("[a-zA-Z0-9_.]{1,180}")){code=400;result="{\"error\":\"Bad package\"}";}
          else{ui.post(new Runnable(){public void run(){Guard.run(a,new Runnable(){public void run(){a.remoteLaunch(pkg);}});}});result="{\"ok\":true}";}
        }
        else if(path.equals("/api/type")||path.equals("/api/text")){
          String txt=value(body,"text");
          if(path.equals("/api/text")&&txt.length()>80)txt=txt.substring(0,80);
          if(txt.length()>200)txt=txt.substring(0,200);
          final String typed=sanitize(txt);
          final boolean enter="1".equals(value(body,"enter"));
          if(typed.length()>0||enter){actions.execute(new Runnable(){public void run(){String cmd="input text '"+typed+"'";if(enter)cmd=cmd+"; input keyevent 66";if(typed.length()==0)cmd="input keyevent 66";runSu(cmd);}});}
          result="{\"ok\":true}";
        }
        else if(path.equals("/api/touch")){
          final String type=value(body,"type");
          final float nx=num(value(body,"nx"),0.5f),ny=num(value(body,"ny"),0.5f),nx2=num(value(body,"nx2"),0.5f),ny2=num(value(body,"ny2"),0.5f);
          final int ms=inum(value(body,"ms"),200);
          touch(type,nx,ny,nx2,ny2,ms);
          result="{\"ok\":true}";
        }
        else if(path.equals("/api/mouse")){
          final float dx=num(value(body,"dx"),0),dy=num(value(body,"dy"),0);
          final boolean click="1".equals(value(body,"click")),right="1".equals(value(body,"right"));
          final boolean back="1".equals(value(body,"back"));
          if(click||right){
            ui.post(new Runnable(){public void run(){Guard.run(a,new Runnable(){public void run(){a.mouseClick(right);}});}});
            result="{\"ok\":true}";
          }else if(back){
            ui.post(new Runnable(){public void run(){Guard.run(a,new Runnable(){public void run(){a.remoteKey(4);}});}});
            result="{\"ok\":true}";
          }else if(dx!=0||dy!=0){
            ui.post(new Runnable(){public void run(){Guard.run(a,new Runnable(){public void run(){a.mouseMove(dx,dy);}});}});
            result="{\"ok\":true}";
          }else result="{\"ok\":true}";
        }
        else if(path.equals("/api/close_all")){ui.post(new Runnable(){public void run(){Guard.run(a,new Runnable(){public void run(){a.remoteCloseAll();}});}});result="{\"message\":\"Asked Android to close background apps. Check the TV for the measured result.\"}";}
        else if(path.equals("/api/install_local")){
          final String lp=value(body,"path");
          if(!lp.matches("[a-zA-Z0-9_./ -]{4,200}")||!(lp.startsWith("/sdcard/")||lp.startsWith("/data/local/tmp/"))||lp.contains("..")||!lp.toLowerCase(Locale.US).endsWith(".apk")){code=400;result="{\"error\":\"Pick an APK from the TV's storage\"}";}
          else{new Thread(new Runnable(){public void run(){String out=runSu("pm install -r -d '"+lp+"'");if(out.contains("Success")){final MainActivity t=owner.get();if(t!=null)ui.post(new Runnable(){public void run(){Guard.run(t,new Runnable(){public void run(){t.remoteAppsChanged();}});}});}}},"AliOS install").start();result="{\"ok\":true,\"message\":\"Installing from the TV...\"}";}
        }
        else if(path.equals("/api/clean")){final MainActivity ca=owner.get();new Thread(new Runnable(){public void run(){runSu("sh /data/local/tmp/alios-clean.sh ALL");if(ca!=null)ui.post(new Runnable(){public void run(){Guard.run(ca,new Runnable(){public void run(){ca.remoteCleanCaches();}});}});}},"AliOS clean").start();result="{\"ok\":true,\"message\":\"Cleaning caches now.\"}";}
        else if(path.equals("/api/power")){
          String mode=value(body,"mode");
          if("sleep".equals(mode)){actions.execute(new Runnable(){public void run(){runSu("input keyevent 26");}});result="{\"ok\":true,\"message\":\"TV is going to sleep. Wake it with the TV remote.\"}";}
          else if("wake".equals(mode)){actions.execute(new Runnable(){public void run(){runSu("input keyevent 224");}});result="{\"ok\":true,\"message\":\"Wake signal sent.\"}";}
          else{code=400;result="{\"error\":\"mode must be sleep or wake\"}";}
        }
        else if(path.equals("/api/restart")){
          // Restart the launcher after replying, so an update can load without adb.
          new Thread(new Runnable(){public void run(){
            try{Thread.sleep(1200);}catch(InterruptedException ignored){Thread.currentThread().interrupt();}
            runSu("am force-stop com.alios.launcher; sleep 1; am start -n com.alios.launcher/.MainActivity");
          }},"AliOS restart").start();
          result="{\"ok\":true,\"message\":\"AliOS is restarting.\"}";
        }
        else{code=404;result="{\"error\":\"Not found\"}";}
      }
      else{code=404;result="{\"error\":\"Not found\"}";}
      respond(sock,code,"application/json; charset=utf-8",result,extra);
    }catch(Exception e){android.util.Log.w("AliOS","Remote request rejected",e);try{respond(sock,400,"application/json; charset=utf-8","{\"error\":\"Bad request\"}","");}catch(Exception ignored){}}
    finally{try{sock.close();}catch(IOException e){android.util.Log.w("AliOS","Socket close failed",e);}}
  }

  private String qvalue(String query,String key){try{return value(query,key);}catch(UnsupportedEncodingException e){return "";}}
  private byte[] readBody(InputStream in,int length)throws IOException{return readBody(in,length,65536);}
  private byte[] readBody(InputStream in,int length,int cap)throws IOException{if(length>cap)throw new IOException("Body too large");byte[] bytes=new byte[length];int offset=0;while(offset<length){int n=in.read(bytes,offset,length-offset);if(n<0)throw new IOException("Short body");offset+=n;}return bytes;}

  /** Phone text lands in whatever field is focused on the TV, via root input. */
  private static String sanitize(String s){
    StringBuilder b=new StringBuilder();
    for(int i=0;i<s.length();i++){
      char c=s.charAt(i);
      if(c==39)continue;                       // a lone quote would break the shell
      if(c==' ')b.append("%s");
      else if(c>=32&&c<127)b.append(c);
    }
    return b.toString();
  }

  private void touch(String type,float nx,float ny,float nx2,float ny2,int ms){
    MainActivity a=owner.get();
    int sw=1920,sh=1080;
    // Use the real display size: getResources() reports the app area (1080-72 nav bar),
    // which shifted every phone tap ~7% up. input tap takes absolute screen pixels.
    if(a!=null){android.util.DisplayMetrics dm=new android.util.DisplayMetrics();a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);sw=dm.widthPixels;sh=dm.heightPixels;}
    final int x=clamp((int)(nx*sw),0,sw-1),y=clamp((int)(ny*sh),0,sh-1),x2=clamp((int)(nx2*sw),0,sw-1),y2=clamp((int)(ny2*sh),0,sh-1);
    final int dur=clamp(ms,60,2000);
    final String t=type==null?"tap":type;
    actions.execute(new Runnable(){public void run(){
      String cmd;
      if("swipe".equals(t))cmd="input swipe "+x+" "+y+" "+x2+" "+y2+" "+dur;
      else if("long".equals(t))cmd="input swipe "+x+" "+y+" "+x+" "+y+" 700";
      else cmd="input tap "+x+" "+y;
      runSu(cmd);
    }});
  }

  private String runSu(String cmd){
    try{
      Process p=Runtime.getRuntime().exec(new String[]{"su","-c",cmd});
      InputStream in=p.getInputStream();ByteArrayOutputStream o=new ByteArrayOutputStream();byte[] b=new byte[1024];int n;
      while((n=in.read(b))>0)o.write(b,0,n);
      p.waitFor();p.destroy();
      return o.toString("UTF-8");
    }catch(Throwable e){return "";}
  }

  /** Amlogic boxes ship tinycap; record a short WAV of the live output for the phone. */
  private byte[] recordTvAudio(int seconds){
    String path="/data/local/tmp/alios-tv.wav";
    String[] tries={
      "tinycap "+path+" -r 44100 -c 2 -b 16",
      "tinycap "+path+" -r 44100 -c 2 -b 16 -d 1",
      "tinycap "+path+" -r 48000 -c 2 -b 16 -d 1"
    };
    for(String rec:tries){
      runSu("rm -f "+path);
      runSu("command -v tinycap >/dev/null 2>&1 || exit 3; ("+rec+" >/dev/null 2>&1 & CP=$!; sleep "+seconds+"; kill $CP 2>/dev/null); sleep 1; ls "+path+" 2>/dev/null");
      try{
        java.io.File f=new java.io.File(path);
        if(f.exists()&&f.length()>4000){
          byte[] b=new byte[(int)f.length()];
          java.io.FileInputStream fi=new java.io.FileInputStream(f);
          try{int off=0,n;while(off<b.length&&(n=fi.read(b,off,b.length-off))>0)off+=n;}finally{fi.close();}
          try{f.delete();}catch(Throwable ignored){}
          return b;
        }
      }catch(Throwable ignored){}
    }
    return null;
  }

  /** Streams the APK body to app storage, then installs it with root pm. */
  private void install(final Socket sock,InputStream in,int length)throws IOException{
    final MainActivity a=owner.get();
    sock.setSoTimeout(60000);
    File tmp=new File(a==null?new File("/data/local/tmp"):a.getFilesDir(),"alios-upload.apk");
    FileOutputStream fo=null;
    try{
      fo=new FileOutputStream(tmp);
      byte[] buf=new byte[262144];long got=0;int n;
      while(got<length&&(n=in.read(buf,0,(int)Math.min(buf.length,length-got)))>0){fo.write(buf,0,n);got+=n;}
    }finally{if(fo!=null)try{fo.close();}catch(Throwable ignored){}}
    if(tmp.length()<1024){try{tmp.delete();}catch(Throwable ignored){}respond(sock,400,"application/json; charset=utf-8","{\"ok\":false,\"error\":\"Upload incomplete\"}","");return;}
    final String path=tmp.getAbsolutePath();
    String out="";
    boolean ok=false;
    try{
      // Copy into /data/local/tmp first: pm runs as root and may not be able to
      // read an app-private file under SELinux (the reason phone uploads failed).
      String cmd="cp '"+path+"' /data/local/tmp/alios-upload.apk && chmod 644 /data/local/tmp/alios-upload.apk"
        +" && pm install -r -d /data/local/tmp/alios-upload.apk";
      Process p=Runtime.getRuntime().exec(new String[]{"su","-c",cmd});
      InputStream is=p.getInputStream();ByteArrayOutputStream o=new ByteArrayOutputStream();byte[] b=new byte[1024];int n;
      while((n=is.read(b))>0)o.write(b,0,n);
      int rc=p.waitFor();p.destroy();
      out=o.toString("UTF-8").trim();
      ok=rc==0&&out.contains("Success");
      if(!ok&&out.length()==0)out="pm install failed (no output)";
    }catch(Throwable e){out="Install error: "+e;}
    try{tmp.delete();}catch(Throwable ignored){}
    try{new java.io.File("/data/local/tmp/alios-upload.apk").delete();}catch(Throwable ignored){}
    if(ok&&a!=null){ui.post(new Runnable(){public void run(){Guard.run(a,new Runnable(){public void run(){a.remoteAppsChanged();}});}});}
    respond(sock,ok?200:500,"application/json; charset=utf-8","{\"ok\":"+ok+",\"output\":"+esc(out)+"}","");
  }

  private void stream(Socket sock,int w,int q)throws IOException{
    Socket old=streamSocket;streamSocket=sock;
    if(old!=null){try{old.close();}catch(IOException ignored){}}
    sock.setSoTimeout(0);
    OutputStream o=sock.getOutputStream();
    o.write(("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=aliosframe\r\nCache-Control: no-store, no-cache\r\nPragma: no-cache\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
    o.flush();
    long end=System.currentTimeMillis()+60*60*1000L;
    try{
      while(running&&streamSocket==sock&&System.currentTimeMillis()<end){
        byte[] jpg=captureScreen(w,q);
        if(jpg==null){Thread.sleep(600);continue;}
        o.write(("--aliosframe\r\nContent-Type: image/jpeg\r\nContent-Length: "+jpg.length+"\r\n\r\n").getBytes("UTF-8"));
        o.write(jpg);
        o.write("\r\n".getBytes("UTF-8"));
        o.flush();
        Thread.sleep(24);
      }
    }catch(IOException ignored){}
    catch(InterruptedException e){Thread.currentThread().interrupt();}
    finally{if(streamSocket==sock)streamSocket=null;try{sock.close();}catch(IOException ignored){}}
  }

  /** Single-flight capture with a short cache so several viewers share frames. */
  private byte[] captureScreen(int w,int q){
    synchronized(shotLock){
      long now=System.currentTimeMillis();
      if(lastShot!=null&&lastShotW==w&&lastShotQ==q&&now-lastShotAt<140)return lastShot;
      byte[] shot=grabScreen(w,q);
      if(shot!=null){lastShot=shot;lastShotAt=now;lastShotW=w;lastShotQ=q;}
      return shot;
    }
  }

  /** screencap's raw header is little-endian; DataInputStream.readInt() is big-endian. */
  private static int readLE(DataInputStream in)throws IOException{
    int b0=in.read(),b1=in.read(),b2=in.read(),b3=in.read();
    if((b0|b1|b2|b3)<0)throw new IOException("EOF");
    return (b0&255)|((b1&255)<<8)|((b2&255)<<16)|((b3&255)<<24);
  }

  private byte[] grabScreen(int targetW,int quality){
    byte[] shot=tryStdout(targetW,quality);
    if(shot!=null)return shot;
    return grabFile(targetW,quality);
  }

  /** Fast path: stream the raw framebuffer straight out of root's screencap. */
  private byte[] tryStdout(int targetW,int quality){
    Process p=null;
    try{
      p=Runtime.getRuntime().exec(new String[]{"su","-c","screencap"});
      DataInputStream din=new DataInputStream(new BufferedInputStream(p.getInputStream(),262144));
      int w=readLE(din),h=readLE(din),fmt=readLE(din);
      if(w<=0||h<=0||w>4096||h>4096){din.close();p.destroy();return null;}
      int ow=Math.min(targetW,w),oh=Math.max(1,(int)Math.round((double)h*ow/w));
      int[] small=new int[ow*oh];
      byte[] row=new byte[w*4];
      int nextOutY=0;
      for(int y=0;y<h;y++){
        din.readFully(row);
        if(nextOutY<oh){
          int targetSrc=(int)((long)nextOutY*h/oh);
          if(y==targetSrc){
            int dy=nextOutY*ow;
            for(int ox=0;ox<ow;ox++){
              int o=(int)((long)ox*w/ow)*4;
              small[dy+ox]=0xFF000000|((row[o]&255)<<16)|((row[o+1]&255)<<8)|(row[o+2]&255);
            }
            nextOutY++;
          }
        }
      }
      din.close();
      p.destroy();
      if(nextOutY<oh)return null;
      return jpeg(small,ow,oh,quality);
    }catch(Throwable e){android.util.Log.w("AliOS","Stdout capture failed",e);return null;}
    finally{if(p!=null){try{p.destroy();}catch(Throwable ignored){}}}
  }

  /** Fallback: root helper writes the raw file, we read and downscale it. */
  private byte[] grabFile(int targetW,int quality){
    final String raw="/data/local/tmp/alios-live.raw";
    try{
      ensureHelper();
      String shared="/data/local/tmp/alios-cap.sh";
      String cmd=new File(shared).exists()?shared:"sh "+helperLocal;
      runSu(cmd);
      File f=new File(raw);
      if(!f.exists()||f.length()<4096){android.util.Log.w("AliOS","Screen file missing ("+f.length()+"b)");return null;}
      DataInputStream din=new DataInputStream(new BufferedInputStream(new FileInputStream(f),262144));
      int w=readLE(din),h=readLE(din),fmt=readLE(din);
      if(w<=0||h<=0||w>4096||h>4096){din.close();android.util.Log.w("AliOS","Bad raw header "+w+"x"+h);return null;}
      int ow=Math.min(targetW,w),oh=Math.max(1,(int)Math.round((double)h*ow/w));
      int[] small=new int[ow*oh];
      byte[] row=new byte[w*4];
      int nextOutY=0;
      for(int y=0;y<h;y++){
        din.readFully(row);
        if(nextOutY<oh){
          int targetSrc=(int)((long)nextOutY*h/oh);
          if(y==targetSrc){
            int dy=nextOutY*ow;
            for(int ox=0;ox<ow;ox++){
              int o=(int)((long)ox*w/ow)*4;
              small[dy+ox]=0xFF000000|((row[o]&255)<<16)|((row[o+1]&255)<<8)|(row[o+2]&255);
            }
            nextOutY++;
          }
        }
      }
      din.close();
      f.delete();
      if(nextOutY<oh)return null;
      return jpeg(small,ow,oh,quality);
    }catch(Throwable e){android.util.Log.w("AliOS","Screen capture failed",e);return null;}
  }

  private static byte[] jpeg(int[] pixels,int w,int h,int quality){
    Bitmap b=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888);
    ByteArrayOutputStream out=new ByteArrayOutputStream(65536);
    b.compress(Bitmap.CompressFormat.JPEG,quality,out);
    b.recycle();
    return out.toByteArray();
  }

  /** Installs the root capture helper once (only used by the slow fallback path). */
  private void ensureHelper(){
    String body="#!/system/bin/sh\nscreencap > /data/local/tmp/alios-live.raw\nchmod 666 /data/local/tmp/alios-live.raw\n";
    try{
      try{
        File shared=new File("/data/local/tmp/alios-cap.sh");
        if(!shared.exists()){
          FileOutputStream o=new FileOutputStream(shared);
          o.write(body.getBytes("UTF-8"));
          o.close();
        }
      }catch(Throwable ignored){}
      File h=new File(helperLocal);
      if(!h.exists()){
        FileOutputStream o=new FileOutputStream(h);
        o.write(body.getBytes("UTF-8"));
        o.close();
      }
      runSu("chmod 755 "+helperLocal);
    }catch(Throwable e){android.util.Log.w("AliOS","Helper install failed",e);}
  }

  private void receiveCastState(Socket sock,InputStream in,int length)throws IOException{
    if(length<=0||length>1024)throw new IOException("Bad Cast state");
    String value=value(new String(readBody(in,length,1024),"UTF-8"),"state").toLowerCase(Locale.US);
    if(castStopped){respond(sock,410,"application/json; charset=utf-8","{\"error\":\"Cast stopped by TV\"}","");return;}
    if(!validCastState(value)){respond(sock,400,"application/json; charset=utf-8","{\"error\":\"Invalid Cast state\"}","");return;}
    castPhoneState=value;castPhoneStateStamp=System.currentTimeMillis();
    respond(sock,200,"application/json; charset=utf-8","{\"ok\":true}","");
  }
  private boolean validCastState(String value){return "idle".equals(value)||"requesting permission".equals(value)||"connecting".equals(value)||"streaming".equals(value)||"paused".equals(value)||"reconnecting".equals(value)||"stopped".equals(value)||"error".equals(value);}
  private void receiveFrame(Socket sock,InputStream in,int length,String stateHeader,int frameWidth,int frameHeight,String orientation)throws IOException{
    if(length<=0||length>3*1024*1024)throw new IOException("Bad frame");
    byte[] accepted=readBody(in,length,3*1024*1024);
    if(castStopped){respond(sock,410,"application/json; charset=utf-8","{\"error\":\"Cast stopped by TV\"}","");return;}
    castFrame=accepted;
    castStamp=System.currentTimeMillis();castPhoneState=validCastState(stateHeader)?stateHeader:"streaming";castPhoneStateStamp=castStamp;
    if(frameWidth>0&&frameWidth<=4096)castWidth=frameWidth;if(frameHeight>0&&frameHeight<=4096)castHeight=frameHeight;
    if("landscape".equals(orientation)||"portrait".equals(orientation))castOrientation=orientation;
    respond(sock,200,"application/json; charset=utf-8","{\"ok\":true}","");
  }

  /** Lists APK files already on the TV's storage so the phone can install them. */
  private String localApks(){
    String out=runSu("find /sdcard/Download /sdcard /data/local/tmp -maxdepth 2 -iname '*.apk' 2>/dev/null");
    StringBuilder j=new StringBuilder("[");
    HashSet<String> seen=new HashSet<String>();
    int n=0;
    for(String line:out.split("\n")){
      String p=line.trim();
      if(p.length()<6||!p.toLowerCase(Locale.US).endsWith(".apk"))continue;
      if(!seen.add(p))continue;
      if(n>0)j.append(',');
      String name=p.substring(p.lastIndexOf('/')+1);
      j.append("{\"path\":").append(esc(p)).append(",\"name\":").append(esc(name)).append("}");
      if(++n>=40)break;
    }
    j.append(']');
    return j.toString();
  }

  /** Reads the bundled AliOS Cast phone app once, then serves it from memory. */
  private synchronized byte[] castApk(){
    if(castApkBytes!=null)return castApkBytes;
    MainActivity a=owner.get();
    if(a==null)return null;
    try{
      InputStream is=a.getResources().openRawResource(R.raw.alios_cast);
      ByteArrayOutputStream o=new ByteArrayOutputStream(262144);byte[] b=new byte[65536];int n;
      while((n=is.read(b))>0)o.write(b,0,n);
      is.close();
      castApkBytes=o.toByteArray();
      return castApkBytes;
    }catch(Throwable e){android.util.Log.w("AliOS","Cast APK missing",e);return null;}
  }

  private boolean allowed(int k){return k==3||k==4||k==19||k==20||k==21||k==22||k==23||k==24||k==25||k==61||k==66||k==67||k==82||k==85||k==164;}
  private void respond(Socket s,int code,String type,String body,String extra)throws IOException{respond(s,code,type,body.getBytes("UTF-8"),extra);}
  private void respond(Socket s,int code,String type,byte[] b,String extra)throws IOException{OutputStream o=s.getOutputStream();o.write(("HTTP/1.1 "+code+(code==200?" OK":" Error")+"\r\nContent-Type: "+type+"\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nContent-Security-Policy: default-src 'self' 'unsafe-inline'\r\n"+extra+"Content-Length: "+b.length+"\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));o.write(b);o.flush();}
}
