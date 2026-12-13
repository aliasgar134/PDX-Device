package com.alios.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local MediaStore audio browser and foreground-service transport. */
public final class MusicActivity extends Activity {
  private static final int REQUEST_READ=81;
  private final ExecutorService worker=Executors.newSingleThreadExecutor();
  private final ArrayList<Track> tracks=new ArrayList<Track>(),filtered=new ArrayList<Track>();
  private ListView list;private TextView status,nowPlaying;private EditText search;private SeekBar seek;private Button playPause,resumeLast;private TrackAdapter adapter;private boolean registered,seeking;
  static final class Track {final long id,duration,size;final Uri uri;final String title,artist;Track(long i,long d,long s,Uri u,String t,String a){id=i;duration=d;size=s;uri=u;title=t;artist=a;}}
  private final BroadcastReceiver stateReceiver=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){if(MusicService.STATE_ACTION.equals(i.getAction()))updateState(i);}};
  @Override public void onCreate(Bundle state){super.onCreate(state);getWindow().setFlags(1024,1024);build();refreshResumeButton();if(checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED)loadTracks();else requestRead();}
  @Override protected void onStart(){super.onStart();IntentFilter filter=new IntentFilter(MusicService.STATE_ACTION);registerReceiver(stateReceiver,filter);registered=true;}
  @Override protected void onStop(){if(registered){unregisterReceiver(stateReceiver);registered=false;}super.onStop();}
  @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
  private void build(){LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(20,12,20,14);root.setBackgroundColor(0xff111a29);TextView title=new TextView(this);title.setText("MUSIC");title.setTextColor(0xfff6c85f);title.setTextSize(24);root.addView(title,new LinearLayout.LayoutParams(-1,46));search=new EditText(this);search.setSingleLine(true);search.setTextColor(0xffffffff);search.setHintTextColor(0xffaab8ca);search.setHint("Search songs or artists");root.addView(search,new LinearLayout.LayoutParams(-1,52));nowPlaying=new TextView(this);nowPlaying.setTextColor(0xffdce6f2);nowPlaying.setText("Nothing playing");root.addView(nowPlaying,new LinearLayout.LayoutParams(-1,34));seek=new SeekBar(this);seek.setMax(1000);root.addView(seek,new LinearLayout.LayoutParams(-1,38));seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int p,boolean from){seeking=from;}public void onStartTrackingTouch(SeekBar b){seeking=true;}public void onStopTrackingTouch(SeekBar b){seeking=false;Intent i=command(MusicService.ACTION_SEEK);i.putExtra("position",b.getProgress());startService(i);}});LinearLayout controls=new LinearLayout(this);root.addView(controls,new LinearLayout.LayoutParams(-1,54));playPause=button("Play / Pause");controls.addView(playPause,new LinearLayout.LayoutParams(0,-1,1));playPause.setOnClickListener(v->startService(command(MusicService.ACTION_TOGGLE)));resumeLast=button("Resume saved");controls.addView(resumeLast,new LinearLayout.LayoutParams(0,-1,1));resumeLast.setOnClickListener(v->resumeSaved());Button stop=button("Stop");controls.addView(stop,new LinearLayout.LayoutParams(0,-1,1));stop.setOnClickListener(v->startService(command(MusicService.ACTION_STOP)));status=new TextView(this);status.setTextColor(0xffaab8ca);status.setTextSize(14);status.setGravity(Gravity.CENTER_VERTICAL);root.addView(status,new LinearLayout.LayoutParams(-1,34));list=new ListView(this);root.addView(list,new LinearLayout.LayoutParams(-1,0,1));adapter=new TrackAdapter();list.setAdapter(adapter);search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int count,int after){}public void onTextChanged(CharSequence s,int st,int before,int count){filter(s.toString());}public void afterTextChanged(Editable e){}});setContentView(root);}
  private void requestRead(){if(shouldShowRequestPermissionRationale(Manifest.permission.READ_EXTERNAL_STORAGE))new AlertDialog.Builder(this).setTitle("Music library access").setMessage("AliOS Music reads local audio metadata and plays selected files on this device. It does not record or upload audio.").setNegativeButton("Not now",(d,w)->finish()).setPositiveButton("Continue",(d,w)->requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},REQUEST_READ)).show();else requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},REQUEST_READ);}
  @Override public void onRequestPermissionsResult(int request,String[] names,int[] results){super.onRequestPermissionsResult(request,names,results);if(request==REQUEST_READ){if(checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED)loadTracks();else new AlertDialog.Builder(this).setTitle("Music permission denied").setMessage("Grant storage read permission in Android Settings → Apps → AliOS → Permissions.").setNegativeButton("Close",(d,w)->finish()).setPositiveButton("Open Settings",(d,w)->{try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}catch(Throwable ignored){}}).show();}}
  private void loadTracks(){status.setText("Scanning local audio…");worker.execute(()->{ArrayList<Track> result=new ArrayList<Track>();String error="";Cursor cursor=null;try{String[] cols={MediaStore.Audio.Media._ID,MediaStore.Audio.Media.TITLE,MediaStore.Audio.Media.ARTIST,MediaStore.Audio.Media.DURATION,MediaStore.Audio.Media.SIZE};cursor=getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,cols,MediaStore.Audio.Media.IS_MUSIC+" != 0",null,MediaStore.Audio.Media.TITLE+" COLLATE NOCASE ASC");if(cursor!=null){int id=cursor.getColumnIndex(MediaStore.Audio.Media._ID),title=cursor.getColumnIndex(MediaStore.Audio.Media.TITLE),artist=cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST),duration=cursor.getColumnIndex(MediaStore.Audio.Media.DURATION),size=cursor.getColumnIndex(MediaStore.Audio.Media.SIZE);while(cursor.moveToNext()){long key=cursor.getLong(id),length=duration<0?0:Math.max(0,cursor.getLong(duration)),bytes=size<0?0:Math.max(0,cursor.getLong(size));String name=title<0?"Track "+key:cursor.getString(title),author=artist<0?"Unknown artist":cursor.getString(artist);result.add(new Track(key,length,bytes,Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,String.valueOf(key)),name==null||name.length()==0?"Untitled":name,author==null?"Unknown artist":author));}}}catch(SecurityException e){error="Storage permission was revoked; grant it in Android App Settings.";}catch(Throwable e){error="The local audio library could not be read.";}finally{if(cursor!=null)cursor.close();}final ArrayList<Track> found=result;final String message=error;runOnUiThread(()->{if(isFinishing())return;tracks.clear();tracks.addAll(found);filter(search.getText().toString());status.setText(message.length()>0?message:tracks.isEmpty()?"No local music found.":tracks.size()+" local tracks · playback stays on this device");});});}
  private void filter(String query){String q=query==null?"":query.trim().toLowerCase(Locale.getDefault());filtered.clear();for(Track t:tracks)if(q.length()==0||t.title.toLowerCase(Locale.getDefault()).contains(q)||t.artist.toLowerCase(Locale.getDefault()).contains(q))filtered.add(t);if(adapter!=null)adapter.notifyDataSetChanged();}
  private void play(Track t){Intent i=command(MusicService.ACTION_PLAY);i.setData(t.uri);i.putExtra("title",t.title);i.putExtra("artist",t.artist);startService(i);}
  private Intent command(String action){Intent i=new Intent(this,MusicService.class);i.setAction(action);return i;}
  private void resumeSaved(){android.content.SharedPreferences saved=getSharedPreferences("music_state",MODE_PRIVATE);String raw=saved.getString("last_uri",null);if(raw==null)return;try{Intent i=command(MusicService.ACTION_PLAY);i.setData(Uri.parse(raw));i.putExtra("title",saved.getString("last_title","Unknown track"));i.putExtra("artist",saved.getString("last_artist",""));i.putExtra("resume_position",saved.getLong("last_position",0));startService(i);}catch(Throwable e){status.setText("Saved audio location is no longer available.");}}
  private void refreshResumeButton(){if(resumeLast==null)return;android.content.SharedPreferences saved=getSharedPreferences("music_state",MODE_PRIVATE);String raw=saved.getString("last_uri",null);long position=saved.getLong("last_position",0);resumeLast.setEnabled(raw!=null&&position>0);String title=saved.getString("last_title","last track");if(title.length()>18)title=title.substring(0,17)+"…";resumeLast.setText(raw!=null&&position>0?"Resume: "+title+" · "+time(position):"Resume saved");}
  private void updateState(Intent i){String title=i.getStringExtra("title"),artist=i.getStringExtra("artist"),message=i.getStringExtra("status");boolean playing=i.getBooleanExtra("playing",false);long position=i.getLongExtra("position",0),duration=i.getLongExtra("duration",0);if(title!=null)nowPlaying.setText((playing?"▶ ":"Ⅱ ")+title+(artist==null?"":" — "+artist)+"   "+time(position)+" / "+time(duration));if(!seeking)seek.setProgress(duration>0?(int)Math.min(1000,position*1000L/duration):0);playPause.setText(playing?"Pause":"Play / Pause");if(message!=null&&message.length()>0)status.setText(message);refreshResumeButton();}
  private static String time(long ms){long s=Math.max(0,ms/1000);return String.format(Locale.US,"%d:%02d",s/60,s%60);}
  private Button button(String text){Button b=new Button(this);b.setText(text);b.setFocusable(true);return b;}
  private final class TrackAdapter extends BaseAdapter {public int getCount(){return filtered.size();}public Track getItem(int p){return filtered.get(p);}public long getItemId(int p){return getItem(p).id;}public View getView(int p,View old,android.view.ViewGroup parent){Track t=getItem(p);LinearLayout row=new LinearLayout(MusicActivity.this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(10,4,10,4);row.setOrientation(LinearLayout.VERTICAL);TextView a=new TextView(MusicActivity.this);a.setText(t.title);a.setTextColor(0xffffffff);a.setTextSize(18);a.setSingleLine(true);row.addView(a,new LinearLayout.LayoutParams(-1,30));TextView b=new TextView(MusicActivity.this);b.setText(t.artist+" · "+time(t.duration)+" · "+FileStorageRoots.format(t.size));b.setTextColor(0xffaab8ca);b.setTextSize(13);row.addView(b,new LinearLayout.LayoutParams(-1,25));row.setOnClickListener(v->play(t));return row;}}
}
