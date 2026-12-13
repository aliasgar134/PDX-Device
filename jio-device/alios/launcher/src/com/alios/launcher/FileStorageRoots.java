package com.alios.launcher;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;
import java.io.File;
import java.util.ArrayList;

/** Mounted shared-storage roots visible to this non-root app. */
final class FileStorageRoots {
  static final class Root {final File path;final String label;final boolean primary;Root(File file,String title,boolean main){path=file;label=title;primary=main;}}
  private FileStorageRoots() { }

  static ArrayList<Root> available(Context context){ArrayList<Root> roots=new ArrayList<Root>();add(roots,Environment.getExternalStorageDirectory(),"Internal shared storage",true);File[] appDirs;
    try{appDirs=context.getExternalFilesDirs(null);}catch(Throwable e){appDirs=null;}
    if(appDirs!=null)for(File appDir:appDirs){if(appDir==null)continue;File cursor=appDir;while(cursor!=null&&!"Android".equals(cursor.getName()))cursor=cursor.getParentFile();File volume=cursor==null?null:cursor.getParentFile();if(volume==null)continue;String state;try{state=Environment.getExternalStorageState(volume);}catch(Throwable ignored){state=Environment.MEDIA_UNKNOWN;}if(!Environment.MEDIA_MOUNTED.equals(state)&&!Environment.MEDIA_MOUNTED_READ_ONLY.equals(state))continue;String name=volume.getName();add(roots,volume,"USB / external storage"+(name.length()==0?"":" · "+name),false);}
    return roots;}

  private static void add(ArrayList<Root> roots,File path,String label,boolean primary){if(path==null||!path.isDirectory()||!path.canRead())return;try{File canonical=path.getCanonicalFile();for(Root root:roots)if(root.path.equals(canonical))return;roots.add(new Root(canonical,label,primary));}catch(Exception ignored){}}

  static String totals(File path){try{StatFs stat=new StatFs(path.getAbsolutePath());long block=stat.getBlockSizeLong(),total=stat.getBlockCountLong()*block,free=stat.getAvailableBlocksLong()*block;return "Free "+format(free)+" of "+format(total);}catch(Throwable e){return "Storage totals unavailable";}}
  static String format(long bytes){if(bytes<1024)return bytes+" B";double value=bytes;String[] units={"KB","MB","GB","TB"};int unit=-1;do{value/=1024;unit++;}while(value>=1024&&unit<units.length-1);return String.format(java.util.Locale.US,"%.1f %s",value,units[unit]);}
}
