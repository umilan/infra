package com.umilan.irremote;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Inet6Address;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * A tiny, dependency-free HTTP server that lets a browser be a <b>passive</b>
 * projection receiver over Wi-Fi.
 *
 *   GET  /         -> the receiver page (Canvas renderer, below)
 *   GET  /events   -> a Server-Sent Events stream of the same wire protocol the
 *                     Bluetooth projector speaks (SCENE|..., FRAME, CLR, DN/MV/UP)
 *
 * SSE is one-directional (server to client), so the web side can only receive —
 * it never sends anything back. The controller calls {@link #broadcast} for each
 * wire line and {@link #setSnapshot} so a freshly opened page gets current state.
 */
public class WebServer {

    private static final int[] PORTS = {8080, 8099, 8090, 0};

    private ServerSocket ss;
    private int port;
    private volatile boolean closed;
    private volatile String[] snapshot = new String[0];
    private final List<Client> clients = new ArrayList<>();
    private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
    private static final byte[] POISON = new byte[0];

    private static class Client {
        final Socket sock; final OutputStream out;
        Client(Socket s, OutputStream o) { sock = s; out = o; }
    }

    public static WebServer start() throws IOException {
        WebServer w = new WebServer();
        w.bind();
        w.writerLoop();
        w.acceptLoop();
        w.heartbeat();
        return w;
    }

    private void bind() throws IOException {
        IOException last = null;
        for (int p : PORTS) {
            try { ss = new ServerSocket(p); port = ss.getLocalPort(); return; }
            catch (IOException e) { last = e; }
        }
        throw (last != null ? last : new IOException("no port"));
    }

    public int port() { return port; }

    public String url() {
        String ip = localIp();
        return "http://" + (ip == null ? "<phone-ip>" : ip) + ":" + port;
    }

    public void setSnapshot(String[] lines) { snapshot = (lines == null ? new String[0] : lines); }

    /** Safe to call from any thread, including the UI thread: writes happen on the writer thread. */
    public void broadcast(String line) {
        queue.offer(("data: " + line + "\n\n").getBytes(StandardCharsets.UTF_8));
    }

    private void writerLoop() {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                while (!closed) {
                    try {
                        byte[] b = queue.take();
                        if (b == POISON) break;
                        writeAll(b);
                    } catch (InterruptedException e) { break; }
                }
            }
        }, "web-writer");
        t.setDaemon(true);
        t.start();
    }

    private void writeAll(byte[] bytes) {
        synchronized (clients) {
            for (int i = clients.size() - 1; i >= 0; i--) {
                Client c = clients.get(i);
                try { c.out.write(bytes); c.out.flush(); }
                catch (IOException e) { clients.remove(i); try { c.sock.close(); } catch (IOException ignore) {} }
            }
        }
    }

    public void close() {
        closed = true;
        queue.offer(POISON);
        try { if (ss != null) ss.close(); } catch (IOException ignore) {}
        synchronized (clients) {
            for (Client c : clients) try { c.sock.close(); } catch (IOException ignore) {}
            clients.clear();
        }
    }

    private void acceptLoop() {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                while (!closed) {
                    try {
                        final Socket s = ss.accept();
                        s.setTcpNoDelay(true);
                        new Thread(new Runnable() { @Override public void run() { handle(s); } }).start();
                    } catch (IOException e) { if (closed) break; }
                }
            }
        }, "web-accept");
        t.setDaemon(true);
        t.start();
    }

    private void heartbeat() {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                while (!closed) {
                    try { Thread.sleep(20000); } catch (InterruptedException e) { break; }
                    if (!closed) queue.offer(":\n\n".getBytes(StandardCharsets.UTF_8));
                }
            }
        }, "web-heartbeat");
        t.setDaemon(true);
        t.start();
    }

    private void handle(Socket socket) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String reqLine = r.readLine();
            String l;
            while ((l = r.readLine()) != null && l.length() > 0) { /* drain headers */ }
            String path = "/";
            if (reqLine != null) { String[] pr = reqLine.split(" "); if (pr.length >= 2) path = pr[1]; }

            OutputStream out = socket.getOutputStream();
            if (path.startsWith("/events")) {
                out.write(("HTTP/1.1 200 OK\r\n"
                        + "Content-Type: text/event-stream\r\n"
                        + "Cache-Control: no-cache\r\n"
                        + "Connection: keep-alive\r\n"
                        + "Access-Control-Allow-Origin: *\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                for (String s : snapshot) out.write(("data: " + s + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                synchronized (clients) { clients.add(new Client(socket, out)); }
                // keep the socket open for streaming
            } else {
                byte[] body = PAGE.getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 200 OK\r\n"
                        + "Content-Type: text/html; charset=utf-8\r\n"
                        + "Content-Length: " + body.length + "\r\n"
                        + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(body);
                out.flush();
                socket.close();
            }
        } catch (IOException e) {
            try { socket.close(); } catch (IOException ignore) {}
        }
    }

    private static String localIp() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            String fallback = null;
            while (ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a.isLoopbackAddress() || a instanceof Inet6Address) continue;
                    String h = a.getHostAddress();
                    if (a.isSiteLocalAddress()) return h;
                    if (fallback == null) fallback = h;
                }
            }
            return fallback;
        } catch (Exception e) { return null; }
    }

    // ---- the receiver page (Canvas renderer of the same wire protocol) ----

    private static final String PAGE = String.join("\n",
        "<!doctype html>",
        "<html><head><meta charset='utf-8'>",
        "<meta name='viewport' content='width=device-width,initial-scale=1,user-scalable=no'>",
        "<title>Projection receiver</title>",
        "<style>html,body{margin:0;height:100%;background:#0a0a0a;overflow:hidden}",
        "canvas{display:block;width:100vw;height:100vh}#s{position:fixed;left:10px;top:8px;font:14px sans-serif;color:#7cc4ff;opacity:.85}</style>",
        "</head><body><canvas id='c'></canvas><div id='s'>connecting…</div>",
        "<script>",
        "var cv=document.getElementById('c'),ctx=cv.getContext('2d'),sEl=document.getElementById('s');",
        "var scene=[],live=[],cur=null,frameOn=false,dpr=1;",
        "function resize(){dpr=window.devicePixelRatio||1;cv.width=innerWidth*dpr;cv.height=innerHeight*dpr;draw();}",
        "addEventListener('resize',resize);",
        "function area(){var W=innerWidth,H=innerHeight,w=W,h=W*9/16;if(h>H){h=H;w=H*16/9;}return {x:(W-w)/2,y:(H-h)/2,w:w,h:h};}",
        "function col(h){if(!h||h=='-')return 'rgba(0,0,0,0)';var v=parseInt(h,16)>>>0;var a=(v>>>24)&255,r=(v>>>16)&255,g=(v>>>8)&255,b=v&255;if(h.length<8)a=255;return 'rgba('+r+','+g+','+b+','+(a/255)+')';}",
        "function decode(line){var out=[],p=line.split('|');for(var k=1;k<p.length;k++){var fd=p[k].split(':');if(fd.length<5)continue;var cs=fd[4].split(','),pts=[];for(var i=0;i<cs.length;i++)pts.push(parseFloat(cs[i]));var wid=null;if(fd[0]=='P'&&fd.length>=6){var wc=fd[5].split(',');wid=[];for(var j=0;j<wc.length;j++)wid.push(parseFloat(wc[j]));}out.push({type:fd[0],stroke:fd[1],fill:fd[2],w:parseFloat(fd[3]),pts:pts,wid:wid});}return out;}",
        "function poly(s,a){ctx.beginPath();for(var i=0;i+1<s.pts.length;i+=2){var x=a.x+s.pts[i]*a.w,y=a.y+s.pts[i+1]*a.h;if(i==0)ctx.moveTo(x,y);else ctx.lineTo(x,y);}ctx.stroke();}",
        "function polyVar(s,a){for(var i=0;i+3<s.pts.length;i+=2){var k=i/2;ctx.lineWidth=Math.max(1,(s.wid[k]+s.wid[k+1])*0.5);ctx.beginPath();ctx.moveTo(a.x+s.pts[i]*a.w,a.y+s.pts[i+1]*a.h);ctx.lineTo(a.x+s.pts[i+2]*a.w,a.y+s.pts[i+3]*a.h);ctx.stroke();}}",
        "function drawShape(s,a){var ds=s.w>0;ctx.lineWidth=Math.max(1,s.w);ctx.lineJoin='round';ctx.lineCap='round';ctx.strokeStyle=col(s.stroke);var hf=(s.fill&&s.fill!='-');",
        " if(s.type=='P'){if(hf&&s.pts.length>=6){ctx.beginPath();ctx.moveTo(a.x+s.pts[0]*a.w,a.y+s.pts[1]*a.h);for(var i=2;i+1<s.pts.length;i+=2)ctx.lineTo(a.x+s.pts[i]*a.w,a.y+s.pts[i+1]*a.h);ctx.closePath();ctx.fillStyle=col(s.fill);ctx.fill();}if(!ds)return;if(s.wid&&s.wid.length>=s.pts.length/2){polyVar(s,a);}else{poly(s,a);}}",
        " else if(s.type=='L'){if(!ds)return;ctx.beginPath();ctx.moveTo(a.x+s.pts[0]*a.w,a.y+s.pts[1]*a.h);ctx.lineTo(a.x+s.pts[2]*a.w,a.y+s.pts[3]*a.h);ctx.stroke();}",
        " else if(s.type=='R'){var x1=a.x+Math.min(s.pts[0],s.pts[2])*a.w,y1=a.y+Math.min(s.pts[1],s.pts[3])*a.h,x2=a.x+Math.max(s.pts[0],s.pts[2])*a.w,y2=a.y+Math.max(s.pts[1],s.pts[3])*a.h;if(hf){ctx.fillStyle=col(s.fill);ctx.fillRect(x1,y1,x2-x1,y2-y1);}if(ds)ctx.strokeRect(x1,y1,x2-x1,y2-y1);}",
        " else if(s.type=='O'){var x1=a.x+Math.min(s.pts[0],s.pts[2])*a.w,y1=a.y+Math.min(s.pts[1],s.pts[3])*a.h,x2=a.x+Math.max(s.pts[0],s.pts[2])*a.w,y2=a.y+Math.max(s.pts[1],s.pts[3])*a.h;var cx=(x1+x2)/2,cy=(y1+y2)/2;ctx.beginPath();ctx.ellipse(cx,cy,Math.abs(x2-x1)/2,Math.abs(y2-y1)/2,0,0,Math.PI*2);if(hf){ctx.fillStyle=col(s.fill);ctx.fill();}if(ds)ctx.stroke();}}",
        "function brk(x,y,dx,dy,L,c){ctx.strokeStyle=c;ctx.beginPath();ctx.moveTo(x,y);ctx.lineTo(x+dx*L,y);ctx.moveTo(x,y);ctx.lineTo(x,y+dy*L);ctx.stroke();}",
        "function drawFrame(a){ctx.lineCap='butt';ctx.strokeStyle='#fff';ctx.lineWidth=2;ctx.strokeRect(a.x+1,a.y+1,a.w-2,a.h-2);var L=Math.min(a.w,a.h)*0.09;ctx.lineWidth=5;var cs=['#FF1744','#00E676','#2979FF','#FFEA00'];",
        " brk(a.x,a.y,1,1,L,cs[0]);brk(a.x+a.w,a.y,-1,1,L,cs[1]);brk(a.x+a.w,a.y+a.h,-1,-1,L,cs[2]);brk(a.x,a.y+a.h,1,-1,L,cs[3]);",
        " ctx.fillStyle='#fff';ctx.font='bold '+Math.round(L*0.42)+'px sans-serif';var o=L*0.4;",
        " ctx.fillText('1',a.x+o,a.y+o+L*0.3);ctx.fillText('2',a.x+a.w-o-L*0.3,a.y+o+L*0.3);ctx.fillText('3',a.x+a.w-o-L*0.3,a.y+a.h-o*0.5);ctx.fillText('4',a.x+o,a.y+a.h-o*0.5);}",
        "function draw(){ctx.setTransform(dpr,0,0,dpr,0,0);ctx.clearRect(0,0,cv.width,cv.height);ctx.fillStyle='#0a0a0a';ctx.fillRect(0,0,innerWidth,innerHeight);var a=area();ctx.fillStyle='#000';ctx.fillRect(a.x,a.y,a.w,a.h);",
        " for(var i=0;i<scene.length;i++)drawShape(scene[i],a);for(var j=0;j<live.length;j++){ctx.lineWidth=Math.max(1,live[j].w);ctx.lineJoin='round';ctx.lineCap='round';ctx.strokeStyle=col(live[j].stroke);poly(live[j],a);}if(frameOn)drawFrame(a);}",
        "function parse(line){if(line.indexOf('SCENE')==0){scene=decode(line);draw();return;}var t=line.split(' ');",
        " if(t[0]=='FRAME'){frameOn=(t[1]=='1');draw();}",
        " else if(t[0]=='CLR'){scene=[];live=[];cur=null;draw();}",
        " else if(t[0]=='DN'){cur={stroke:t[1],w:parseFloat(t[2]),pts:[parseFloat(t[3]),parseFloat(t[4])]};live.push(cur);draw();}",
        " else if(t[0]=='MV'){if(cur){cur.pts.push(parseFloat(t[1]),parseFloat(t[2]));draw();}}",
        " else if(t[0]=='UP'){live=[];cur=null;draw();}}",
        "var es=new EventSource('/events');",
        "es.onopen=function(){sEl.textContent='receiving';setTimeout(function(){sEl.style.display='none';},1500);};",
        "es.onerror=function(){sEl.style.display='block';sEl.textContent='reconnecting…';};",
        "es.onmessage=function(e){parse(e.data);};",
        "resize();",
        "</script></body></html>");
}
