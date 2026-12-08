package com.devine.clusterbench;
import java.net.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import android.content.Context;
import android.content.pm.*;
import org.json.*;
final class Updates {
 static int semver(String v){
    if(v==null||!v.matches("[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}"))return -1;
    String[] a=v.split("\\.");return Integer.parseInt(a[0])*1000000+Integer.parseInt(a[1])*1000+Integer.parseInt(a[2]);
 }
 static byte[] read(String url,int max)throws Exception{
    if(!url.startsWith("https://"))throw new IOException("HTTPS required");
    HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(15000);c.setReadTimeout(30000);c.setRequestProperty("User-Agent","ClusterBench updater");c.setRequestProperty("Accept","application/vnd.github+json");
    try{if(c.getResponseCode()!=200)throw new IOException("HTTP "+c.getResponseCode());if(!c.getURL().getProtocol().equals("https"))throw new IOException("Insecure redirect");
        ByteArrayOutputStream o=new ByteArrayOutputStream();try(InputStream in=c.getInputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(o.size()+n>max)throw new IOException("Response too large");o.write(b,0,n);}}return o.toByteArray();
    }finally{c.disconnect();}
 }
 static JSONObject latest(String current)throws Exception{
    JSONArray rs=new JSONArray(new String(read("https://api.github.com/repos/"+Score.REPO+"/releases?per_page=30",2000000),java.nio.charset.StandardCharsets.UTF_8));
    int best=semver(current);String url="",tag="";
    for(int i=0;i<rs.length();i++){JSONObject rel=rs.getJSONObject(i);String t=rel.optString("tag_name");if(rel.optBoolean("draft")||rel.optBoolean("prerelease")||!t.startsWith("clusterbench-v"))continue;
      int code=semver(t.substring("clusterbench-v".length()));if(code<=best)continue;
      JSONArray assets=rel.optJSONArray("assets");if(assets==null)continue;String candidate="";boolean checksum=false;
      for(int z=0;z<assets.length();z++){JSONObject a=assets.getJSONObject(z);String n=a.optString("name"),link=a.optString("browser_download_url");if(n.equals("ClusterBench-release.apk")&&trusted(link))candidate=link;if(n.equals("ClusterBench-release.apk.sha256"))checksum=true;}
      if(!candidate.isEmpty()&&checksum){best=code;url=candidate;tag=t;}
    }
    return new JSONObject().put("url",url).put("message",url.isEmpty()?"Нет более новой опубликованной версии":"Доступно "+tag+" · обновление с проверкой подписи");
 }
 static boolean trusted(String u){return u.startsWith("https://github.com/"+Score.REPO+"/releases/download/")&&u.endsWith("/ClusterBench-release.apk")&&!u.contains("?")&&!u.contains("#");}
 static File download(Context ctx,String url)throws Exception{
    if(!trusted(url))throw new IOException("Invalid release URL");
    String expected=new String(read(url+".sha256",4096),java.nio.charset.StandardCharsets.UTF_8).trim().split("\\s+")[0].toLowerCase(Locale.US);
    if(!expected.matches("[0-9a-f]{64}"))throw new IOException("Invalid checksum");
    File dir=new File(ctx.getCacheDir(),"updates");if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cache unavailable");
    File tmp=new File(dir,"pending.apk");File dest=new File(dir,"ClusterBench-release.apk");MessageDigest digest=MessageDigest.getInstance("SHA-256");
    HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(15000);c.setReadTimeout(30000);c.setRequestProperty("User-Agent","ClusterBench updater");
    try{if(c.getResponseCode()!=200||!c.getURL().getProtocol().equals("https"))throw new IOException("Download rejected");
        try(InputStream in=c.getInputStream();FileOutputStream o=new FileOutputStream(tmp)){byte[] b=new byte[65536];int n;long total=0;while((n=in.read(b))!=-1){total+=n;if(total>200L*1024*1024)throw new IOException("APK too large");digest.update(b,0,n);o.write(b,0,n);}}
        StringBuilder h=new StringBuilder();for(byte b:digest.digest())h.append(String.format(Locale.US,"%02x",b&255));if(!expected.equals(h.toString()))throw new IOException("SHA-256 mismatch");
        PackageManager pm=ctx.getPackageManager();
        PackageInfo installed=pm.getPackageInfo(ctx.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
        PackageInfo next=pm.getPackageArchiveInfo(tmp.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
        if(next==null||!ctx.getPackageName().equals(next.packageName)||next.getLongVersionCode()<=installed.getLongVersionCode())throw new IOException("Wrong package or version");
        if(installed.signingInfo==null||next.signingInfo==null)throw new IOException("No signing certificate");
        Set<Signature> before=new HashSet<>(Arrays.asList(installed.signingInfo.getApkContentsSigners())),after=new HashSet<>(Arrays.asList(next.signingInfo.getApkContentsSigners()));
        if(before.isEmpty()||!before.equals(after))throw new IOException("Different signing key. Export history and install the official release manually.");
        if(dest.exists()&&!dest.delete())throw new IOException("Cannot replace cached APK");if(!tmp.renameTo(dest))throw new IOException("Cannot save APK");return dest;
    }finally{c.disconnect();tmp.delete();}
 }
}
