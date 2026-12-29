import android.content.Context;
import android.content.pm.*;
import android.net.Uri;
import android.os.Looper;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static java.nio.charset.StandardCharsets.UTF_8;

public class PhoneFiles {
    static String ip, auth;
    static volatile long last;
    static final AtomicInteger active = new AtomicInteger();
    static final Set<String> apks = ConcurrentHashMap.newKeySet();
    static final File root = new File("/sdcard");
    static final File lock = new File("/data/local/tmp/omni-files.lock");
    static final File owner = new File("/data/local/tmp/omni-files.owner");
    static PackageManager pm;

    public static void main(String[] args) throws Exception {
        ip = args[0];
        String token = new BufferedReader(new InputStreamReader(System.in)).readLine();
        if (!token.matches("[0-9a-f]{64}")) return;
        auth = "Bearer " + token;
        String id = UUID.randomUUID().toString();
        Files.write(owner.toPath(), id.getBytes(UTF_8));
        try (RandomAccessFile pid = new RandomAccessFile(lock,"rw")) {
            FileLock held = null;
            for (int i=0;i<40 && held==null;i++) {
                held = pid.getChannel().tryLock();
                if (held==null) Thread.sleep(100);
            }
            if (held==null) return;
            pid.setLength(0);
            pid.writeBytes(""+android.os.Process.myPid());
            try {
                Looper.prepareMainLooper();
                Class<?> at = Class.forName("android.app.ActivityThread");
                Object thread = at.getMethod("systemMain").invoke(null);
                pm = ((Context)at.getMethod("getSystemContext").invoke(thread)).getPackageManager();
            } catch (Throwable ignored) {}
            ServerSocket server = ServerSocketChannel.open().socket();
            server.bind(new InetSocketAddress(0));
            server.setSoTimeout(1000);
            System.out.println("PORT="+server.getLocalPort());
            System.out.flush();
            last = System.nanoTime();
            ExecutorService pool = new ThreadPoolExecutor(0, 8, 10, TimeUnit.SECONDS, new SynchronousQueue<>());
            while (id.equals(new String(Files.readAllBytes(owner.toPath()), UTF_8)) &&
                   (active.get()>0 || System.nanoTime()-last<600000000000L)) {
                try {
                    Socket s = server.accept();
                    if (!ip.equals(s.getInetAddress().getHostAddress())) { s.close(); continue; }
                    try { pool.execute(() -> serve(s)); }
                    catch (RejectedExecutionException e) { s.close(); }
                } catch (SocketTimeoutException ignored) {}
            }
        } finally { System.exit(0); }
    }

    static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        while (b.size()<16384) {
            int c=in.read();
            if (c<0) throw new EOFException();
            if (c=='\n') return b.toString("UTF-8").trim();
            b.write(c);
        }
        throw new IOException();
    }

    static File checked(String path, boolean allowRoot) throws Exception {
        if (allowRoot && "/sdcard".equals(path)) return root;
        if (path==null || !path.startsWith("/sdcard/") || path.indexOf(0)>=0) throw new IOException();
        File f=root;
        for (String part:path.substring(8).split("/",-1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new IOException();
            f=new File(f,part);
            if (Files.isSymbolicLink(f.toPath())) throw new IOException();
        }
        if (!f.getCanonicalPath().startsWith(root.getCanonicalPath()+"/")) throw new IOException();
        return f;
    }

    static void header(OutputStream out,int status,long size,String extra) throws IOException {
        out.write(("HTTP/1.1 "+status+" OK\r\nConnection: close\r\n"+extra+
            (size<0?"":"Content-Length: "+size+"\r\n")+"\r\n").getBytes(UTF_8));
    }

    static void serve(Socket s) {
        boolean counted=false;
        try {
            s.setSoTimeout(15000);
            s.setTcpNoDelay(true);
            s.setSendBufferSize(2097152);
            s.setReceiveBufferSize(2097152);
            InputStream in=new BufferedInputStream(s.getInputStream());
            OutputStream out=s.getOutputStream();
            String[] request=line(in).split(" ");
            Uri uri=Uri.parse(request[1]);
            String op=uri.getPath();
            Map<String,String> headers=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (int i=0;i<32;i++) {
                String h=line(in);
                if (h.isEmpty()) break;
                String[] kv=h.split(":",2);
                headers.put(kv[0],kv[1].trim());
                if(i==31) return;
            }
            if (!MessageDigest.isEqual(auth.getBytes(UTF_8), String.valueOf(headers.get("Authorization")).getBytes(UTF_8))) {
                header(out,403,0,""); return;
            }
            active.incrementAndGet(); counted=true;
            String path=uri.getQueryParameter("path");
            String result="{}";
            if ("GET".equals(request[0])) {
                switch(op) {
                    case "/health": break;
                    case "/apk-paths":
                        PackageInfo info=pm.getPackageInfo(uri.getQueryParameter("pkg"), PackageManager.GET_SIGNING_CERTIFICATES);
                        ApplicationInfo app=info.applicationInfo;
                        List<String> paths=new ArrayList<>();
                        paths.add(app.sourceDir);
                        if(app.splitSourceDirs!=null) Collections.addAll(paths,app.splitSourceDirs);
                        long total=0;
                        JSONArray files=new JSONArray();
                        for(String p:paths) {
                            apks.add(p);
                            long n=new File(p).length();
                            total+=n;
                            files.put(new JSONObject().put("path",p).put("size",n));
                        }
                        String sign="";
                        if(info.signingInfo!=null) {
                            Signature[] sigs=info.signingInfo.hasMultipleSigners()
                                ?info.signingInfo.getApkContentsSigners()
                                :info.signingInfo.getSigningCertificateHistory();
                            if(sigs!=null && sigs.length>0) sign=sigs[0].toCharsString();
                        }
                        result=new JSONObject().put("files",files).put("total",total)
                            .put("version",info.getLongVersionCode()).put("system",(app.flags&1)!=0)
                            .put("sign",sign).toString();
                        break;
                    case "/stat":
                        File item=checked(path,true);
                        result=new JSONObject().put("exists",item.exists()).put("dir",item.isDirectory())
                            .put("size",item.length()).put("mtime",item.lastModified()).toString();
                        break;
                    case "/measure":
                        File tree=checked(path,true);
                        Set<String> excluded=Collections.emptySet();
                        if(uri.getQueryParameter("exclude")!=null)
                            excluded=new HashSet<>(Arrays.asList(uri.getQueryParameter("exclude").split(",")));
                        result=new JSONObject().put("exists",tree.exists())
                            .put("size",tree.exists()?measure(tree,excluded):0L).toString();
                        break;
                    case "/list":
                        JSONArray entries=new JSONArray();
                        File[] listed=checked(path,true).listFiles();
                        if(listed==null) throw new IOException();
                        for(File f:listed) {
                            if(Files.isSymbolicLink(f.toPath())) continue;
                            String[] children=f.isDirectory()?f.list():null;
                            entries.put(new JSONObject().put("name",f.getName()).put("path",f.getPath())
                                .put("dir",f.isDirectory()).put("size",f.length()).put("mtime",f.lastModified())
                                .put("count",children==null?0:children.length));
                        }
                        result=entries.toString(); break;
                    case "/download":
                        try(FileInputStream file=new FileInputStream(apks.contains(path)?new File(path):checked(path,false))) {
                            FileChannel ch=file.getChannel();
                            long size=ch.size(), start=0,end=size-1;
                            String range=headers.get("Range");
                            if(range!=null) {
                                String[] bounds=range.substring(6).split("-");
                                start=Long.parseLong(bounds[0]);
                                if(bounds.length>1) end=Long.parseLong(bounds[1]);
                                if(start<0 || start>end || end>=size) { header(out,416,0,""); return; }
                            }
                            header(out,range==null?200:206,end-start+1,range==null?"":"Content-Range: bytes "+start+"-"+end+"/"+size+"\r\n");
                            while(start<=end) {
                                long n=ch.transferTo(start,Math.min(end-start+1,8388608),s.getChannel());
                                if(n<=0) return;
                                start+=n;
                            }
                        }
                        return;
                    case "/tar-stream":
                        File dir=checked(path,true);
                        String exclude=uri.getQueryParameter("exclude");
                        Set<String> skip=exclude==null?Collections.emptySet():new HashSet<>(Arrays.asList(exclude.split(",")));
                        OutputStream buf=new BufferedOutputStream(out,262144);
                        header(buf,200,-1,"");
                        tar(dir,"",skip,buf);
                        buf.write(new byte[1024]); buf.flush(); return;
                    default: throw new IOException();
                }
            } else {
                File f=checked(path,false);
                if ("PUT".equals(request[0]) && op.equals("/upload")) {
                    long size=Long.parseLong(headers.get("Content-Length"));
                    if(size<0) throw new IOException();
                    File tmp=File.createTempFile(".omni", ".part",f.getParentFile());
                    try {
                        try(OutputStream dest=new FileOutputStream(tmp)) { pump(in,dest,size); }
                        if(!tmp.renameTo(f)) throw new IOException();
                    } finally { tmp.delete(); }
                    new ProcessBuilder("am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d",Uri.fromFile(f).toString()).start();
                } else if ("POST".equals(request[0])) {
                    switch(op) {
                        case "/mkdir": if(!f.mkdirs()&&!f.isDirectory()) throw new IOException(); break;
                        case "/delete": if(new ProcessBuilder("rm","-rf",f.getPath()).start().waitFor()!=0) throw new IOException(); break;
                        case "/rename": case "/move": case "/copy":
                            File dst=checked(uri.getQueryParameter("to"),false);
                            if(dst.exists() || dst.getPath().startsWith(f.getPath()+"/")) throw new IOException();
                            if(op.equals("/copy")) {
                                if(new ProcessBuilder("cp","-R",f.getPath(),dst.getPath()).start().waitFor()!=0) throw new IOException();
                            } else if(!f.renameTo(dst)) throw new IOException();
                            break;
                        default: throw new IOException();
                    }
                } else throw new IOException();
            }
            byte[] bytes=result.getBytes(UTF_8);
            header(out,200,bytes.length,""); out.write(bytes);
        } catch(Exception ignored) {
            try { header(s.getOutputStream(),400,0,""); } catch(IOException ignored2) {}
        } finally {
            if(counted) { last=System.nanoTime(); active.decrementAndGet(); }
            try { s.close(); } catch(IOException ignored) {}
        }
    }

    static long measure(File f,Set<String> skip) throws IOException {
        if(!f.isDirectory()) return f.length();
        long total=0;
        File[] children=f.listFiles();
        if(children==null) return 0;
        for(File child:children) {
            if(!skip.contains(child.getName()) && !Files.isSymbolicLink(child.toPath()))
                total+=measure(child,skip);
        }
        return total;
    }

    static void pump(InputStream in,OutputStream out,long size) throws IOException {
        byte[] b=new byte[65536];
        while(size>0) {
            int n=in.read(b,0,(int)Math.min(size,b.length));
            if(n<0) throw new EOFException();
            out.write(b,0,n); size-=n;
        }
    }
    static void field(byte[] h,int offset,String value) {
        byte[] bytes=value.getBytes(UTF_8);
        System.arraycopy(bytes,0,h,offset,bytes.length);
    }
    static void tarHeader(OutputStream out,String name,char type,long size,long modified) throws IOException {
        byte[] h=new byte[512];
        field(h,0,name);
        field(h,100,type=='5'?"0000755":"0000644");
        if(size>077777777777L) {
            h[124]=(byte)128;
            java.nio.ByteBuffer.wrap(h).putLong(128,size);
        } else field(h,124,String.format(Locale.US,"%011o",size));
        field(h,136,String.format(Locale.US,"%011o",Math.max(0,modified)));
        field(h,148,"        "); h[156]=(byte)type;
        field(h,257,"ustar"); field(h,263,"00");
        int sum=0; for(byte b:h) sum+=b&255;
        field(h,148,String.format(Locale.US,"%06o",sum)); h[154]=0;
        out.write(h);
    }
    static void tar(File dir,String prefix,Set<String> skip,OutputStream out) throws IOException {
        File[] children=dir.listFiles();
        if(children==null) return;
        for(File f:children) {
            if(Files.isSymbolicLink(f.toPath()) || skip.contains(f.getName())) continue;
            boolean folder=f.isDirectory();
            long size=folder?0:f.length();
            String name=prefix+f.getName();
            byte[] path=name.getBytes(UTF_8);
            if(path.length>100) {
                tarHeader(out,"././@LongLink",'L',path.length+1,0);
                out.write(path);
                out.write(new byte[512-path.length%512]);
            }
            tarHeader(out,path.length>100?"long-name":name,folder?'5':'0',size,f.lastModified()/1000);
            if(folder) tar(f,name+"/",skip,out);
            else {
                try(InputStream src=new FileInputStream(f)) { pump(src,out,size); }
                out.write(new byte[(int)((512-size%512)%512)]);
            }
        }
    }
}
