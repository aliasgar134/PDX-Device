package com.alios.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.util.LruCache;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** MediaStore gallery with sampled async thumbnails and system video viewing. */
public final class GalleryActivity extends Activity {
  private static final int PERMISSION_REQUEST=74;
  private static final int SORT_DATE=0,SORT_NAME=1,SORT_SIZE=2;
  private final ExecutorService worker=Executors.newSingleThreadExecutor();
  private final ThreadPoolExecutor thumbnails=new ThreadPoolExecutor(2,2,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<Runnable>(64),new ThreadPoolExecutor.DiscardOldestPolicy());
  private final ArrayList<MediaItem> items=new ArrayList<MediaItem>();
  private GridView grid;
  private TextView status;
  private GridAdapter adapter;
  private int sort=SORT_DATE;
  private boolean loading;

  static final class MediaItem {final long id,size,date;final Uri uri;final String name,mime;final boolean video;MediaItem(long i,long s,long d,Uri u,String n,String m,boolean v){id=i;size=s;date=d;uri=u;name=n;mime=m;video=v;}}

  @Override public void onCreate(Bundle state){super.onCreate(state);getWindow().setFlags(1024,1024);build();if(hasPermission())loadMedia();else requestPermission();}
  @Override protected void onResume(){super.onResume();if(hasPermission()&&!loading)loadMedia();}
  @Override protected void onDestroy(){worker.shutdownNow();thumbnails.shutdownNow();if(grid!=null)grid.setAdapter(null);if(adapter!=null)adapter.release();super.onDestroy();}
  @Override public void onLowMemory(){super.onLowMemory();if(grid!=null&&adapter!=null){grid.setAdapter(null);adapter.release();adapter=new GridAdapter();grid.setAdapter(adapter);}}
  @Override public void onRequestPermissionsResult(int request,String[] names,int[] results){super.onRequestPermissionsResult(request,names,results);if(request==PERMISSION_REQUEST){if(hasPermission())loadMedia();else permissionDenied();}}

  private void build(){LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(20,14,20,18);root.setBackgroundColor(0xff111a29);TextView title=new TextView(this);title.setText("GALLERY");title.setTextSize(24);title.setTextColor(0xfff6c85f);root.addView(title,new LinearLayout.LayoutParams(-1,48));LinearLayout bar=new LinearLayout(this);root.addView(bar,new LinearLayout.LayoutParams(-1,54));Button sortButton=button("Sort: Date");bar.addView(sortButton,new LinearLayout.LayoutParams(180,-1));sortButton.setOnClickListener(v->{sort=(sort+1)%3;sortButton.setText("Sort: "+new String[]{"Date","Name","Size"}[sort]);sortItems();if(adapter!=null)adapter.notifyDataSetChanged();});Button refresh=button("Refresh");bar.addView(refresh,new LinearLayout.LayoutParams(150,-1));refresh.setOnClickListener(v->loadMedia());status=new TextView(this);status.setTextColor(0xffaab8ca);status.setTextSize(15);root.addView(status,new LinearLayout.LayoutParams(-1,34));grid=new GridView(this);grid.setNumColumns(GridView.AUTO_FIT);grid.setColumnWidth(dp(220));grid.setHorizontalSpacing(10);grid.setVerticalSpacing(10);grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);root.addView(grid,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);}

  private boolean hasPermission(){return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED&&checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED;}
  private void requestPermission(){String[] requested={Manifest.permission.READ_EXTERNAL_STORAGE,Manifest.permission.WRITE_EXTERNAL_STORAGE};if(shouldShowRequestPermissionRationale(Manifest.permission.READ_EXTERNAL_STORAGE)||shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)){new AlertDialog.Builder(this).setTitle("Gallery storage access").setMessage("AliOS Gallery needs read permission to list local media and write permission for confirmed deletes. Photos and videos are not uploaded.").setNegativeButton("Not now",(d,w)->finish()).setPositiveButton("Continue",(d,w)->requestPermissions(requested,PERMISSION_REQUEST)).show();}else requestPermissions(requested,PERMISSION_REQUEST);}
  private void permissionDenied(){new AlertDialog.Builder(this).setTitle("Media permission denied").setMessage("Grant read and write storage permissions in Android Settings → Apps → AliOS → Permissions to use Gallery.").setNegativeButton("Close",(d,w)->finish()).setPositiveButton("Open app settings",(d,w)->{try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}catch(Throwable e){status.setText("Open Android Settings → Apps → AliOS → Permissions.");}}).show();}

  private void loadMedia(){if(loading)return;loading=true;status.setText("Reading local MediaStore…");worker.execute(()->{ArrayList<MediaItem> found=new ArrayList<MediaItem>();String error="";try{query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,false,found);query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,true,found);}catch(SecurityException e){error="Media permission was revoked. Grant read permission in Android App Settings.";}catch(Throwable e){error="MediaStore could not be read. Check storage permission and media availability.";}final ArrayList<MediaItem> result=found;final String report=error;runOnUiThread(()->{if(isFinishing())return;loading=false;items.clear();items.addAll(result);sortItems();grid.setAdapter(null);if(adapter!=null)adapter.release();adapter=new GridAdapter();grid.setAdapter(adapter);status.setText(report.length()>0?report:items.size()==0?"No local photos or videos were found.":items.size()+" local photos and videos · OK opens; long-press for actions · nothing is uploaded");});});}
  private void query(Uri collection,boolean video,ArrayList<MediaItem> out){String[] columns={MediaStore.MediaColumns._ID,MediaStore.MediaColumns.DISPLAY_NAME,MediaStore.MediaColumns.SIZE,MediaStore.MediaColumns.DATE_ADDED,MediaStore.MediaColumns.MIME_TYPE};Cursor cursor=null;try{cursor=getContentResolver().query(collection,columns,null,null,MediaStore.MediaColumns.DATE_ADDED+" DESC");if(cursor==null)return;int id=cursor.getColumnIndex(MediaStore.MediaColumns._ID),name=cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME),size=cursor.getColumnIndex(MediaStore.MediaColumns.SIZE),date=cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED),mime=cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE);while(cursor.moveToNext()){long key=cursor.getLong(id),bytes=size<0?0:Math.max(0,cursor.getLong(size)),added=date<0?0:Math.max(0,cursor.getLong(date))*1000L;String label=name<0?"Media "+key:cursor.getString(name),type=mime<0?"application/octet-stream":cursor.getString(mime);out.add(new MediaItem(key,bytes,added,Uri.withAppendedPath(collection,String.valueOf(key)),label==null?"Media":label,type==null?"application/octet-stream":type,video));}}finally{if(cursor!=null)cursor.close();}}
  private void sortItems(){Collections.sort(items,new Comparator<MediaItem>(){public int compare(MediaItem a,MediaItem b){int c=sort==SORT_NAME?a.name.compareToIgnoreCase(b.name):sort==SORT_SIZE?Long.compare(a.size,b.size):Long.compare(b.date,a.date);return c==0?Long.compare(a.id,b.id):c;}});}
  private void open(MediaItem item){if(item.video){try{Intent view=new Intent(Intent.ACTION_VIEW);view.setDataAndType(item.uri,item.mime);view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(view);}catch(Throwable e){message("No system video player can open this file.");}return;}Intent view=new Intent(this,GalleryViewerActivity.class);view.putExtra("media_uri",item.uri.toString());view.putExtra("media_name",item.name);view.putExtra("media_mime",item.mime);startActivity(view);}
  private void share(MediaItem item){try{Intent send=new Intent(Intent.ACTION_SEND);send.setType(item.mime);send.putExtra(Intent.EXTRA_STREAM,item.uri);send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(Intent.createChooser(send,"Share media"));}catch(Throwable e){message("Media could not be shared.");}}
  private void confirmDelete(final MediaItem item){new AlertDialog.Builder(this).setTitle("Delete “"+item.name+"”?").setMessage("This permanently deletes this local "+(item.video?"video":"image")+" from MediaStore.").setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w)->worker.execute(()->{String result;try{int count=getContentResolver().delete(item.uri,null,null);result=count>0?"Deleted":"Media could not be deleted; check write permission.";}catch(Throwable e){result="Media could not be deleted; check write permission.";}final String report=result;runOnUiThread(()->{status.setText(report);loadMedia();});})).show();}
  private void showItemMenu(final MediaItem item){String[] actions={"Open","Share","Delete"};new AlertDialog.Builder(this).setTitle(item.name).setItems(actions,(dialog,which)->{if(which==0)open(item);else if(which==1)share(item);else confirmDelete(item);}).show();}

  private final class GridAdapter extends BaseAdapter {
    private final LruCache<String,Bitmap> cache=new LruCache<String,Bitmap>(8*1024){@Override protected int sizeOf(String key,Bitmap bitmap){return Math.max(1,bitmap.getByteCount()/1024);}};
    private boolean released;
    @Override public int getCount(){return items.size();}
    @Override public MediaItem getItem(int position){return items.get(position);}
    @Override public long getItemId(int position){return items.get(position).id;}
    @Override public View getView(int position,View recycled,android.view.ViewGroup parent){final MediaItem item=getItem(position);final FrameLayout tile=recycled instanceof FrameLayout?(FrameLayout)recycled:new FrameLayout(GalleryActivity.this);tile.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1,dp(190)));tile.removeAllViews();tile.setTag(item);ImageView image=new ImageView(GalleryActivity.this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setBackgroundColor(0xff27364b);image.setImageResource(item.video?android.R.drawable.ic_media_play:android.R.drawable.ic_menu_gallery);tile.addView(image,new FrameLayout.LayoutParams(-1,-1));TextView label=new TextView(GalleryActivity.this);label.setText(item.name+(item.video?"  ▶":"")+"\n"+formatDate(item.date)+" · "+FileStorageRoots.format(item.size));label.setTextSize(13);label.setTextColor(Color.WHITE);label.setMaxLines(2);label.setBackgroundColor(0xb0000000);label.setPadding(8,5,8,5);FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);tile.addView(label,lp);tile.setOnClickListener(v->open(item));tile.setOnLongClickListener(v->{showItemMenu(item);return true;});final ImageView target=image;final String key=item.uri.toString();Bitmap cached=cache.get(key);if(cached!=null){image.setImageBitmap(cached);return tile;}thumbnails.execute(()->{Bitmap bitmap=null;try{BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=2;bitmap=item.video?MediaStore.Video.Thumbnails.getThumbnail(getContentResolver(),item.id,MediaStore.Video.Thumbnails.MINI_KIND,options):MediaStore.Images.Thumbnails.getThumbnail(getContentResolver(),item.id,MediaStore.Images.Thumbnails.MINI_KIND,options);}catch(Throwable ignored){}final Bitmap loaded=bitmap;if(loaded!=null)synchronized(cache){if(released){loaded.recycle();return;}cache.put(key,loaded);}runOnUiThread(()->{if(released||isFinishing()||tile.getTag()!=item)return;if(loaded!=null)target.setImageBitmap(loaded);else{TextView error=new TextView(GalleryActivity.this);error.setText(item.video?"VIDEO":"IMAGE\nPREVIEW UNAVAILABLE");error.setGravity(Gravity.CENTER);error.setTextColor(0xffcbd7e8);error.setBackgroundColor(0xff27364b);tile.addView(error,0,new FrameLayout.LayoutParams(-1,-1));}});});return tile;}
    void release(){ArrayList<Bitmap> bitmaps;synchronized(cache){released=true;bitmaps=new ArrayList<Bitmap>(cache.snapshot().values());cache.evictAll();}for(Bitmap bitmap:bitmaps)if(bitmap!=null&&!bitmap.isRecycled())bitmap.recycle();}
  }

  private static String formatDate(long millis){return millis<=0?"Date unavailable":new SimpleDateFormat("yyyy-MM-dd",Locale.getDefault()).format(new Date(millis));}
  private int dp(float value){return (int)(value*getResources().getDisplayMetrics().density+.5f);}
  private Button button(String value){Button b=new Button(this);b.setText(value);b.setTextSize(16);b.setFocusable(true);return b;}
  private void message(String value){new AlertDialog.Builder(this).setMessage(value).setPositiveButton("OK",null).show();}
}
