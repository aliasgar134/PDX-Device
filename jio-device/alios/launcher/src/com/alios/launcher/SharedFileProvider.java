package com.alios.launcher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Locale;

/** Read-only, URI-grant-based sharing for files selected in the Files app. */
public final class SharedFileProvider extends ContentProvider {
  static final String AUTHORITY="com.alios.launcher.files.provider";
  static Uri uriFor(File file){return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath("open").appendQueryParameter("path",file.getAbsolutePath()).build();}
  @Override public boolean onCreate(){return true;}
  @Override public String getType(Uri uri){File file=resolve(uri);if(file==null)return null;String name=file.getName();int dot=name.lastIndexOf('.');if(dot<0||dot==name.length()-1)return "application/octet-stream";String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot+1).toLowerCase(Locale.US));return mime==null?"application/octet-stream":mime;}
  @Override public Cursor query(Uri uri,String[] projection,String selection,String[] selectionArgs,String sortOrder){File file=resolve(uri);if(file==null)throw new SecurityException("Shared file URI is invalid.");String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;MatrixCursor cursor=new MatrixCursor(columns,1);Object[] values=new Object[columns.length];for(int i=0;i<columns.length;i++){if(OpenableColumns.DISPLAY_NAME.equals(columns[i]))values[i]=file.getName();else if(OpenableColumns.SIZE.equals(columns[i]))values[i]=file.length();else values[i]=null;}cursor.addRow(values);return cursor;}
  @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{if(!"r".equals(mode))throw new FileNotFoundException("Shared file provider is read-only.");File file=resolve(uri);if(file==null)throw new FileNotFoundException("Shared file is outside accessible storage.");return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);}
  @Override public Uri insert(Uri uri,ContentValues values){throw new SecurityException("Shared file provider is read-only.");}
  @Override public int delete(Uri uri,String selection,String[] selectionArgs){throw new SecurityException("Shared file provider is read-only.");}
  @Override public int update(Uri uri,ContentValues values,String selection,String[] selectionArgs){throw new SecurityException("Shared file provider is read-only.");}
  private File resolve(Uri uri){if(uri==null||!"open".equals(uri.getLastPathSegment()))return null;String path=uri.getQueryParameter("path");if(path==null||path.length()==0)return null;File file=new File(path);if(!file.isFile()||!file.canRead())return null;ArrayList<FileStorageRoots.Root> roots=FileStorageRoots.available(getContext());for(FileStorageRoots.Root root:roots)if(StorageFileOps.contains(root.path,file))try{return file.getCanonicalFile();}catch(Exception ignored){}return null;}
}
