package com.alios.launcher;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/** Non-root file operations confined to a user-selected mounted storage root. */
final class StorageFileOps {
  private StorageFileOps() { }

  static boolean contains(File root,File value){try{String base=root.getCanonicalPath(),path=value.getCanonicalPath();return path.equals(base)||path.startsWith(base+File.separator);}catch(Exception e){return false;}}
  static void copy(File source,File target,File root)throws Exception{copy(source,target,root,root);}
  static void copy(File source,File target,File sourceRoot,File targetRoot)throws Exception{
    requireChild(sourceRoot,source,false);requireChild(targetRoot,target,true);
    if(source.equals(sourceRoot.getCanonicalFile()))throw new Exception("The storage root cannot be copied.");
    if(target.exists())throw new Exception("A file or folder with that name already exists.");
    if(source.isDirectory()&&contains(source,target))throw new Exception("A folder cannot be copied into itself.");
    File parent=target.getParentFile();if(parent==null||!parent.isDirectory())throw new Exception("Destination folder is unavailable.");
    try{copyNode(source,target,sourceRoot,targetRoot);}catch(Exception e){deletePartial(target,targetRoot);throw e;}
  }
  static void move(File source,File target,File root)throws Exception{move(source,target,root,root);}
  static void move(File source,File target,File sourceRoot,File targetRoot)throws Exception{
    requireChild(sourceRoot,source,false);requireChild(targetRoot,target,true);
    if(source.equals(sourceRoot.getCanonicalFile()))throw new Exception("The storage root cannot be moved.");
    if(target.exists())throw new Exception("A file or folder with that name already exists.");
    if(source.isDirectory()&&contains(source,target))throw new Exception("A folder cannot be moved into itself.");
    File parent=target.getParentFile();if(parent==null||!parent.isDirectory())throw new Exception("Destination folder is unavailable.");
    if(sourceRoot.equals(targetRoot)&&source.renameTo(target))return;
    copy(source,target,sourceRoot,targetRoot);
    if(!delete(source,sourceRoot)){deletePartial(target,targetRoot);throw new Exception("Copied successfully, but the source could not be removed; both files were retained where possible.");}
  }
  static boolean delete(File source,File root){try{requireChild(root,source,false);if(source.equals(root.getCanonicalFile()))return false;if(source.isDirectory()){File[] children=source.listFiles();if(children==null)return false;for(File child:children)if(!delete(child,root))return false;}return source.delete();}catch(Exception e){return false;}}

  private static void copyNode(File source,File target,File sourceRoot,File targetRoot)throws Exception{
    requireChild(sourceRoot,source,false);requireChild(targetRoot,target,true);
    if(source.isDirectory()){
      if(!target.mkdir())throw new Exception("Could not create destination folder.");
      File[] children=source.listFiles();if(children==null)throw new Exception("Could not read folder contents.");
      for(File child:children)copyNode(child,new File(target,child.getName()),sourceRoot,targetRoot);
      return;
    }
    if(!source.isFile()||!source.canRead())throw new Exception("Source file cannot be read.");
    FileInputStream input=new FileInputStream(source);FileOutputStream output=null;
    try{output=new FileOutputStream(target,false);byte[] buffer=new byte[32768];int n;while((n=input.read(buffer))!=-1)output.write(buffer,0,n);output.getFD().sync();}
    finally{try{input.close();}catch(Throwable ignored){}if(output!=null)try{output.close();}catch(Throwable ignored){}}
  }
  private static void requireChild(File root,File value,boolean destination)throws Exception{
    if(root==null||value==null||!contains(root,root)||!contains(root,value))throw new Exception("This path is outside the mounted storage root.");
    if(!value.getAbsolutePath().equals(value.getCanonicalPath()))throw new Exception("Symbolic-link paths are not supported for file operations.");
    if(!destination&&!value.exists())throw new Exception("Selected source no longer exists.");
    if(destination&&value.equals(root.getCanonicalFile()))throw new Exception("The storage root cannot be overwritten.");
  }
  private static void deletePartial(File target,File root){delete(target,root);}
}
