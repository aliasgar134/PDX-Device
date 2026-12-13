package com.alios.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.webkit.MimeTypeMap;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Non-root browser for shared internal and mounted removable storage. */
public final class FileManagerActivity extends Activity {
  private static final int PERMISSION_REQUEST=73;
  private static final String READ=Manifest.permission.READ_EXTERNAL_STORAGE,WRITE=Manifest.permission.WRITE_EXTERNAL_STORAGE;
  private static final int SORT_NAME=0,SORT_SIZE=1,SORT_DATE=2,SORT_TYPE=3;
  private final ExecutorService worker=Executors.newSingleThreadExecutor();
  private final ArrayList<FileStorageRoots.Root> roots=new ArrayList<FileStorageRoots.Root>();
  private LinearLayout root,toolbar,rows;
  private TextView location,status;
  private FileStorageRoots.Root currentRoot,clipboardRoot;
  private File currentDir,selected,clipboard;
  private boolean moveClipboard;
  private int sort=SORT_NAME;

  @Override public void onCreate(Bundle saved){super.onCreate(saved);getWindow().setFlags(1024,1024);build();if(hasStoragePermission())loadRoots();else requestStoragePermission();}
  @Override protected void onResume(){super.onResume();if(hasStoragePermission())loadRoots();}
  @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
  @Override public void onBackPressed(){if(currentRoot==null){super.onBackPressed();return;}if(currentDir!=null&&!currentDir.equals(currentRoot.path)){currentDir=currentDir.getParentFile();renderFolder();}else showRoots();}
  @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request!=PERMISSION_REQUEST)return;if(hasStoragePermission())loadRoots();else showPermissionDenied();}

  private void build(){root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(24,16,24,16);root.setBackgroundColor(0xff111a29);TextView title=new TextView(this);title.setText("FILES");title.setTextColor(0xfff6c85f);title.setTextSize(24);root.addView(title,new LinearLayout.LayoutParams(-1,48));location=text("Choose a storage volume",17);root.addView(location,new LinearLayout.LayoutParams(-1,42));toolbar=new LinearLayout(this);toolbar.setOrientation(LinearLayout.VERTICAL);root.addView(toolbar,new LinearLayout.LayoutParams(-1,-2));status=text("",15);status.setTextColor(0xffaab8ca);root.addView(status,new LinearLayout.LayoutParams(-1,38));ScrollView scroll=new ScrollView(this);rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);scroll.addView(rows);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);}

  private boolean hasStoragePermission(){return checkSelfPermission(READ)==PackageManager.PERMISSION_GRANTED&&checkSelfPermission(WRITE)==PackageManager.PERMISSION_GRANTED;}
  private void requestStoragePermission(){if(shouldShowRequestPermissionRationale(READ)||shouldShowRequestPermissionRationale(WRITE)){new AlertDialog.Builder(this).setTitle("Storage access for Files").setMessage("AliOS Files needs Android's read and write storage permission to browse and manage shared internal and mounted USB storage. It does not use root access.").setNegativeButton("Not now",(d,w)->showPermissionDenied()).setPositiveButton("Continue",(d,w)->requestPermissions(new String[]{READ,WRITE},PERMISSION_REQUEST)).show();}else requestPermissions(new String[]{READ,WRITE},PERMISSION_REQUEST);}
  private void showPermissionDenied(){new AlertDialog.Builder(this).setTitle("Storage permission denied").setMessage("Files cannot browse shared storage without both read and write permission. Grant them under Android Settings → Apps → AliOS → Permissions, then return here.").setNegativeButton("Close",(d,w)->finish()).setPositiveButton("Open app settings",(d,w)->{try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}catch(Throwable e){message("Open Android Settings → Apps → AliOS → Permissions.");}}).show();}

  private void loadRoots(){String oldRoot=currentRoot==null?null:currentRoot.path.getAbsolutePath();File oldDir=currentDir;roots.clear();roots.addAll(FileStorageRoots.available(this));if(roots.isEmpty()){currentRoot=null;currentDir=null;location.setText("No mounted shared-storage volume is available.");status.setText("Connect USB/SD storage and reopen Files; no root access is used.");rows.removeAllViews();showToolbar(true);return;}if(oldRoot!=null){for(FileStorageRoots.Root item:roots)if(item.path.getAbsolutePath().equals(oldRoot)){currentRoot=item;currentDir=oldDir!=null&&StorageFileOps.contains(item.path,oldDir)?oldDir:item.path;renderFolder();return;}}showRoots();}
  private void showRoots(){currentRoot=null;currentDir=null;selected=null;location.setText("Storage volumes · USB/SD volumes appear when Android mounts them");status.setText("");rows.removeAllViews();showToolbar(false);for(final FileStorageRoots.Root volume:roots){TextView item=rowText(volume.label,"Browse · "+volume.path.getAbsolutePath()+"\n"+FileStorageRoots.totals(volume.path));rows.addView(item);item.setOnClickListener(v->{currentRoot=volume;currentDir=volume.path;selected=null;renderFolder();});}}

  private void renderFolder(){if(currentRoot==null||currentDir==null){showRoots();return;}try{currentDir=currentDir.getCanonicalFile();}catch(Exception e){message("This folder path cannot be resolved safely.");showRoots();return;}if(!StorageFileOps.contains(currentRoot.path,currentDir)||!currentDir.isDirectory()){message("This folder is unavailable or outside the selected storage volume.");showRoots();return;}
    location.setText(currentRoot.label+"  ›  "+relativePath(currentRoot.path,currentDir));status.setText(FileStorageRoots.totals(currentRoot.path)+"  ·  "+currentDir.getAbsolutePath());showToolbar(false);rows.removeAllViews();File[] children=currentDir.listFiles();if(children==null){TextView denied=rowText("Folder cannot be read","Check Android storage permission or choose another mounted volume.");rows.addView(denied);return;}ArrayList<File> items=new ArrayList<File>();for(File file:children)if(StorageFileOps.contains(currentRoot.path,file))items.add(file);sortItems(items);if(items.size()==0){rows.addView(rowText("This folder is empty",null));return;}for(final File file:items)addFileRow(file);}

  private void showToolbar(boolean noVolume){toolbar.removeAllViews();LinearLayout nav=new LinearLayout(this);toolbar.addView(nav,new LinearLayout.LayoutParams(-1,58));Button rootsButton=button("Volumes");nav.addView(rootsButton,new LinearLayout.LayoutParams(140,-1));rootsButton.setOnClickListener(v->showRoots());Button up=button("Up");nav.addView(up,new LinearLayout.LayoutParams(100,-1));up.setEnabled(currentDir!=null&&currentRoot!=null&&!currentDir.equals(currentRoot.path));up.setOnClickListener(v->onBackPressed());Button sortButton=button("Sort: "+new String[]{"Name","Size","Date","Type"}[sort]);nav.addView(sortButton,new LinearLayout.LayoutParams(180,-1));sortButton.setOnClickListener(v->{sort=(sort+1)%4;if(currentRoot!=null)renderFolder();});Button folder=button("New folder");nav.addView(folder,new LinearLayout.LayoutParams(160,-1));folder.setEnabled(currentDir!=null);folder.setOnClickListener(v->newFolder());
    if(selected!=null&&!selected.equals(currentRoot==null?null:currentRoot.path)){LinearLayout actions=new LinearLayout(this);toolbar.addView(actions,new LinearLayout.LayoutParams(-1,58));Button copy=button("Copy");actions.addView(copy,new LinearLayout.LayoutParams(0,-1,1));copy.setOnClickListener(v->chooseTransfer(false));Button move=button("Move");actions.addView(move,new LinearLayout.LayoutParams(0,-1,1));move.setOnClickListener(v->chooseTransfer(true));Button rename=button("Rename");actions.addView(rename,new LinearLayout.LayoutParams(0,-1,1));rename.setOnClickListener(v->renameSelected());Button delete=button("Delete");actions.addView(delete,new LinearLayout.LayoutParams(0,-1,1));delete.setOnClickListener(v->confirmDelete());}
    if(clipboard!=null&&currentDir!=null){Button paste=button((moveClipboard?"Move":"Paste")+" “"+clipboard.getName()+"” here");toolbar.addView(paste,new LinearLayout.LayoutParams(-1,56));paste.setOnClickListener(v->pasteClipboard());Button clear=button("Clear clipboard");toolbar.addView(clear,new LinearLayout.LayoutParams(-1,48));clear.setOnClickListener(v->{clipboard=null;clipboardRoot=null;renderFolder();});}}

  private void addFileRow(final File file){boolean directory=file.isDirectory();long size=directory?0:file.length();String type=directory?"Folder":fileType(file);String modified=file.lastModified()<=0?"Date unavailable":new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.getDefault()).format(new Date(file.lastModified()));String details=(directory?"—":FileStorageRoots.format(size))+"  ·  "+modified+"  ·  "+type;TextView row=rowText((directory?"▸  ":"   ")+file.getName(),details);rows.addView(row);row.setOnClickListener(v->{if(directory){currentDir=file;selected=null;renderFolder();}else openFile(file);});row.setOnLongClickListener(v->{selected=file;renderFolder();return true;});}
  private TextView rowText(String title,String detail){TextView t=text(title+(detail==null?"":"\n"+detail),detail==null?20:17);t.setPadding(18,8,18,8);t.setBackgroundColor(0xff202d40);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,detail==null?56:72);p.bottomMargin=6;t.setLayoutParams(p);return t;}

  private void openFile(File file){if(file.getName().toLowerCase(Locale.US).endsWith(".apk")){Intent result=new Intent();result.putExtra("alios_apk_path",file.getAbsolutePath());setResult(Activity.RESULT_OK,result);finish();return;}String mime=mime(file);try{Intent view=new Intent(Intent.ACTION_VIEW);view.setDataAndType(SharedFileProvider.uriFor(file),mime);view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(view);}catch(Throwable error){message("No installed app can open this "+fileType(file)+" file.");}}
  private void chooseTransfer(boolean move){if(selected==null||currentRoot==null)return;clipboard=selected;clipboardRoot=currentRoot;moveClipboard=move;selected=null;renderFolder();}
  private void pasteClipboard(){if(clipboard==null||currentRoot==null)return;if(moveClipboard){new AlertDialog.Builder(this).setTitle("Move “"+clipboard.getName()+"”?").setMessage("This removes the selected item from "+clipboardRoot.label+" and moves it into the current folder. Continue?").setNegativeButton("Cancel",null).setPositiveButton("Move",(d,w)->performPaste()).show();}else performPaste();}
  private void performPaste(){if(clipboard==null||currentRoot==null)return;final File source=clipboard,destination=new File(currentDir,source.getName());final FileStorageRoots.Root sourceRoot=clipboardRoot,targetRoot=currentRoot;final boolean move=moveClipboard;status.setText(move?"Moving…":"Copying…");worker.execute(new Runnable(){public void run(){String result;try{if(move)StorageFileOps.move(source,destination,sourceRoot.path,targetRoot.path);else StorageFileOps.copy(source,destination,sourceRoot.path,targetRoot.path);result=(move?"Moved ":"Copied ")+source.getName();}catch(Exception e){result=e.getMessage()==null?"Copy/move failed.":e.getMessage();}final String report=result;runOnUiThread(()->{status.setText(report);if(report.startsWith("Moved ")||report.startsWith("Copied ")){clipboard=null;clipboardRoot=null;}renderFolder();});}});}

  private void newFolder(){final EditText input=nameInput("Folder name");new AlertDialog.Builder(this).setTitle("Create folder").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Create",(d,w)->{String name=input.getText().toString().trim();if(!validName(name)){message("Enter a valid folder name without slashes.");return;}File folder=new File(currentDir,name);if(!StorageFileOps.contains(currentRoot.path,folder)||!folder.mkdir())message("Folder could not be created. Check storage permission and free space.");renderFolder();}).show();}
  private void renameSelected(){if(selected==null||currentRoot==null)return;final File source=selected;final EditText input=nameInput(source.getName());new AlertDialog.Builder(this).setTitle("Rename").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Rename",(d,w)->{String name=input.getText().toString().trim();if(!validName(name)){message("Enter a valid name without slashes.");return;}File target=new File(source.getParentFile(),name);try{if(!StorageFileOps.contains(currentRoot.path,target)||target.exists()||!source.renameTo(target))message("Item could not be renamed; it may be read-only or already exist.");else selected=null;}catch(Throwable e){message("Item could not be renamed.");}renderFolder();}).show();}
  private void confirmDelete(){if(selected==null||currentRoot==null)return;final File source=selected,storageRoot=currentRoot.path;new AlertDialog.Builder(this).setTitle("Delete “"+source.getName()+"”?").setMessage("This permanently deletes the selected item"+(source.isDirectory()?" and all contents":"")+" from shared storage.").setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w)->{status.setText("Deleting…");worker.execute(()->{boolean ok=StorageFileOps.delete(source,storageRoot);runOnUiThread(()->{selected=null;status.setText(ok?"Deleted":"Delete failed; check permission or read-only media");renderFolder();});});}).show();}
  private EditText nameInput(String initial){EditText input=new EditText(this);input.setSingleLine(true);input.setText(initial);input.setTextColor(Color.WHITE);input.setHintTextColor(0xffaab8ca);input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);return input;}
  private static boolean validName(String value){return value!=null&&value.length()>0&&value.length()<=240&&!".".equals(value)&&!"..".equals(value)&&value.indexOf('/')<0&&value.indexOf('\\')<0;}

  private void sortItems(ArrayList<File> items){Collections.sort(items,new Comparator<File>(){public int compare(File a,File b){if(a.isDirectory()!=b.isDirectory())return a.isDirectory()?-1:1;int c;if(sort==SORT_SIZE)c=Long.compare(a.length(),b.length());else if(sort==SORT_DATE)c=Long.compare(a.lastModified(),b.lastModified());else if(sort==SORT_TYPE)c=fileType(a).compareToIgnoreCase(fileType(b));else c=a.getName().compareToIgnoreCase(b.getName());return c==0?a.getName().compareToIgnoreCase(b.getName()):c;}});}
  private static String mime(File file){String name=file.getName();int dot=name.lastIndexOf('.');String ext=dot<0||dot==name.length()-1?"":name.substring(dot+1);String type=ext.length()==0?null:MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.US));return type==null?"application/octet-stream":type;}
  private static String fileType(File file){if(file.isDirectory())return "Folder";String type=mime(file);if("application/octet-stream".equals(type)){int dot=file.getName().lastIndexOf('.');return dot<0?"File":file.getName().substring(dot+1).toUpperCase(Locale.US)+" file";}return type;}
  private static String relativePath(File root,File current){String base=root.getAbsolutePath(),path=current.getAbsolutePath();return path.equals(base)?"/":path.substring(Math.min(base.length(),path.length()));}
  private Button button(String value){Button b=new Button(this);b.setText(value);b.setTextSize(15);b.setFocusable(true);return b;}
  private TextView text(String value,int size){TextView t=new TextView(this);t.setText(value);t.setTextColor(Color.WHITE);t.setTextSize(size);t.setGravity(Gravity.CENTER_VERTICAL);return t;}
  private void message(String value){new AlertDialog.Builder(this).setMessage(value).setPositiveButton("OK",null).show();}
}
