package com.alios.launcher;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.media.AudioManager;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.io.File;
import java.io.FileOutputStream;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
  private final ExecutorService worker=Executors.newSingleThreadExecutor();
  private final Handler ui=new Handler();
  private final ArrayList<AppEntry> apps=new ArrayList<AppEntry>();
  private final HashMap<String,String> appVersions=new HashMap<String,String>();
  private final ArrayList<View> focusables=new ArrayList<View>();
  Prefs prefs; private FrameLayout root,overlay; private LinearLayout dock,main,bar; private TextView clock,greeting,status; private View lastFocus,homeFocus; private HelloView hello; private GoldenHome ghome; private GoldenBoot gboot; private FrameLayout content; private FocusView focus; private CastView cast; private CalcView calc; private String lastPkg; private boolean castDismissed; private boolean castAuto; private java.lang.Process rootShell; private java.io.OutputStream rootOut; private String screen="home"; private boolean loading=true,receiverOn=false,safe=false,golden=false; private int theme,accent; private BroadcastReceiver changes; private volatile RemoteServer remote;
  private AmbientView ambient; private boolean ambientOn=false,resumed=false; private long lastInput=SystemClock.uptimeMillis();
  private int overlayGen=0;
  private View sysPointer; private WindowManager sysWm; private WindowManager.LayoutParams sysLp; private long sysNextTry=0; private int sysPointerGen=0;
  private volatile String remoteApps="[]",remoteRecent="[]";
  private static final int WHITE=0xffedf3ff;
  private static final int FILE_MANAGER_REQUEST=73;
  NotesStore notesStore;
  FocusTimerStore focusTimerStore;
  private OpenCodeClient openCode;
  private BackupManager backupManager;
  private ApkInstallQueue apkInstallQueue;
  private ApkCatalogClient apkCatalogClient;
  private ArrayList<ApkRelease> apkReleases=new ArrayList<ApkRelease>();
  private LinearLayout apkLibraryRows;
  private boolean apkCatalogLoading=false;
  private String apkCatalogError="";
  private String drawerCategory="All";
  private BroadcastReceiver netReceiver;
  private TextView pairingUrlView;
  private final long startedAt=SystemClock.elapsedRealtime();
  private boolean watchdogScheduled=false;
  private final Runnable remoteWatchdog=new Runnable(){public void run(){if(isFinishing()||prefs==null||!prefs.yes("remote",true)){watchdogScheduled=false;return;}if(remote==null||!remote.isAlive()){android.util.Log.w("AliOS","Remote watchdog restarting listener");if(remote!=null)remote.stop();remote=null;startRemote();}ui.postDelayed(this,15000);}};
  static final class AppEntry {String pkg,label;ComponentName component;boolean disabled,persistent,system;Drawable icon;AppEntry(String p,String l,ComponentName c,boolean d,boolean persist,boolean isSystem,Drawable i){pkg=p;label=l;component=c;disabled=d;persistent=persist;system=isSystem;icon=i;}}
  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().setFlags(1024,1024);
    applyImmersive();
    prefs=new Prefs(this);
    apkInstallQueue=new ApkInstallQueue(this);
    apkInstallQueue.setListener(new ApkInstallQueue.Listener(){public void onQueueChanged(List<ApkInstallQueue.Job> jobs){if("apk library".equals(screen))renderApkLibraryRows();}});
    configureApkCatalog();
    notesStore=new NotesStore(this);
    focusTimerStore=new FocusTimerStore(this);
    focusTimerStore.load();
    if(focusTimerStore.completeIfDue())FocusAlarmReceiver.ring();
    openCode=new OpenCodeClient();
    backupManager=new BackupManager(this);
    safe=prefs.number("crashes",0,0,99)>=3 && System.currentTimeMillis()-prefs.p.getLong("first_crash",0)<600000;
    theme=safe?0:prefs.number("theme",0,0,8);
    accent=prefs.number("accent",0,0,7);
    golden=!safe&&prefs.yes("golden",true);if(golden)buildGolden();else buildHome();refreshApps();registerChanges();registerNetworkChanges();startWheelFix();ui.post(castWatch);
    // One-time repair for this build: the phone lane was reported broken while
    // the remote pref had been switched off. Bring it back on, once.
    if(!prefs.yes("patched_07",false)){prefs.put("patched_07",true);if(!prefs.yes("remote",true))prefs.put("remote",true);}
    if(prefs.yes("remote",true)&&!safe)startRemote();
    final boolean first=!prefs.yes("welcomed",false);
    final boolean playHello=!safe&&(first||prefs.yes("play_hello",true));
    if(playHello)ui.post(new Runnable(){public void run(){
      Guard.run(MainActivity.this,new Runnable(){public void run(){startHello(first);}});
    }});
    else if(golden)ui.post(new Runnable(){public void run(){
      Guard.run(MainActivity.this,new Runnable(){public void run(){enterGolden(false);}});
    }});
    if(safe)ui.postDelayed(new Runnable(){public void run(){
      Guard.run(MainActivity.this,new Runnable(){public void run(){
        if(safe){safe=false;prefs.put("crashes",0);theme=prefs.number("theme",0,0,8);buildHome();}
      }});
    }},600000);
    ui.postDelayed(keepImmersive,500);
    ui.postDelayed(idleCheck,8000);
    final String selfUpdateReport=SelfUpdateRecovery.recover(this);
    if(selfUpdateReport.length()>0)ui.postDelayed(new Runnable(){public void run(){if(!isFinishing())toast(selfUpdateReport);}},1800);
  }
  /** Keep the TV's stock system bar out of AliOS for good. */
  private final Runnable keepImmersive=new Runnable(){public void run(){applyImmersive();ui.postDelayed(this,3500);}};
  private void applyImmersive(){try{getWindow().getDecorView().setSystemUiVisibility(
    View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_FULLSCREEN);}catch(Throwable ignored){}}
  @Override public void onWindowFocusChanged(boolean has){super.onWindowFocusChanged(has);if(has)applyImmersive();}
  private void startHello(final boolean first){hello=new HelloView(this,new Runnable(){public void run(){if(hello!=null){root.removeView(hello);hello=null;}if(golden){enterGolden(AliApp.takeCold());}else{if(first)showSwipeHint();if("home".equals(screen)&&overlay!=null&&overlay.getVisibility()!=View.VISIBLE)home();}}});root.addView(hello,new FrameLayout.LayoutParams(-1,-1));hello.setOnClickListener(new View.OnClickListener(){public void onClick(View v){Guard.run(MainActivity.this,new Runnable(){public void run(){hello.dismiss();}});}});}
  private TextView swipeHint;
  private void showSwipeHint(){if(root==null)return;swipeHint=text("Swipe up to begin",14,false);swipeHint.setTextColor(0x88A9C4E8);swipeHint.setGravity(Gravity.CENTER);swipeHint.setLetterSpacing(.20f);root.addView(swipeHint,at(-1,dp(34),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,0,0,0,dp(120)));}
  private void clearSwipeHint(){if(swipeHint!=null&&root!=null){root.removeView(swipeHint);swipeHint=null;}}
  private boolean welcomePending(){return swipeHint!=null;}
  private void acceptWelcome(){if(!welcomePending())return;prefs.put("welcomed",true);clearSwipeHint();showWelcome();}
  private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
  private int fg(){return Palette.text(theme);} private int sub(){return Palette.secondary(theme);} private int highlight(){return Palette.accent(theme,accent);} private int bg(){return Palette.BOTTOM[Palette.resolved(theme)];}
  private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
  private TextView text(String s,int sp,boolean medium){TextView t=new TextView(this);t.setText(s);t.setTextColor(fg());t.setTextSize(sp*prefs.number("text_size",100,90,115)/100f);t.setTypeface(android.graphics.Typeface.create("sans-serif"+(medium?"-medium":"-light"),0));t.setGravity(Gravity.CENTER_VERTICAL);t.setIncludeFontPadding(false);return t;}
  private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);return l;}
  private FrameLayout.LayoutParams at(int w,int h,int gravity,int left,int top,int right,int bottom){FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h),gravity);p.setMargins(dp(left),dp(top),dp(right),dp(bottom));return p;}
  private void buildHome(){if(golden)return;root=new FrameLayout(this);root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{Palette.TOP[Palette.resolved(theme)],bg(),bg()}));setContentView(root);
    View glow=new View(this);glow.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0x224e98ed,0x003067ab,0x0020436e}));root.addView(glow,new FrameLayout.LayoutParams(-1,-1));
    main=column();main.setPadding(dp(48),dp(26),dp(48),dp(24));root.addView(main,new FrameLayout.LayoutParams(-1,-1));
    bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);main.addView(bar,new LinearLayout.LayoutParams(-1,dp(44)));
    TextView logo=text("AliOS",28,true);logo.setLetterSpacing(-.04f);bar.addView(logo,new LinearLayout.LayoutParams(0,-1,1));
    clock=text("",18,true);clock.setTextColor(sub());bar.addView(clock);updateClock();
    TextView gear=text("Settings",16,true);gear.setGravity(Gravity.CENTER);gear.setPadding(dp(20),0,dp(20),0);gear.setBackground(shape(0x264e657f,24));LinearLayout.LayoutParams gp=new LinearLayout.LayoutParams(-2,dp(40));gp.leftMargin=dp(28);bar.addView(gear,gp);action(gear,new Runnable(){public void run(){showSettings();}},null);
    View spacer=new View(this);main.addView(spacer,new LinearLayout.LayoutParams(1,0,1));
    int hour=Calendar.getInstance().get(Calendar.HOUR_OF_DAY);greeting=text((hour<12?"Good morning":hour<17?"Good afternoon":"Good evening")+", Ali Asgar.",34,false);greeting.setLetterSpacing(-.01f);main.addView(greeting);status=text(safe?"Safe mode is on. Open Settings to exit.":prefs.p.getLong("crash_time",0)>System.currentTimeMillis()-60000?"AliOS restarted after an error.":"A quieter way home.",18,false);status.setTextColor(sub());LinearLayout.LayoutParams st=new LinearLayout.LayoutParams(-1,dp(35));st.topMargin=dp(8);main.addView(status,st);
    TextView recentLabel=text("RECENT",14,true);recentLabel.setTextColor(sub());recentLabel.setLetterSpacing(.06f);LinearLayout.LayoutParams rl=new LinearLayout.LayoutParams(-1,dp(28));rl.topMargin=dp(28);main.addView(recentLabel,rl);recentLabel.setTag("recentLabel");
    LinearLayout recent=new LinearLayout(this);recent.setGravity(Gravity.CENTER_VERTICAL);main.addView(recent,new LinearLayout.LayoutParams(-1,dp(70)));recent.setTag("recent");
    View gap=new View(this);main.addView(gap,new LinearLayout.LayoutParams(1,0,1));
    TextView dockTitle=text("YOUR SPACE",14,true);dockTitle.setTextColor(sub());dockTitle.setLetterSpacing(.06f);LinearLayout.LayoutParams dt=new LinearLayout.LayoutParams(-1,dp(24));dt.bottomMargin=dp(12);main.addView(dockTitle,dt);
    dock=new LinearLayout(this);dock.setGravity(Gravity.CENTER_VERTICAL);dock.setPadding(dp(14),dp(8),dp(14),dp(8));dock.setBackground(shape(0x77354159,28));main.addView(dock,new LinearLayout.LayoutParams(-1,dp(102)));
    overlay=new FrameLayout(this);overlay.setVisibility(View.GONE);root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));renderDock();renderRecent();
  }
  private void updateClock(){if(clock!=null)clock.setText(new SimpleDateFormat(prefs.yes("clock24",true)?"HH:mm  ·  EEE, MMM d":"h:mm a  ·  EEE, MMM d",Locale.getDefault()).format(new Date()));}
  private void registerChanges(){changes=new BroadcastReceiver(){public void onReceive(Context c,Intent i){Guard.run(MainActivity.this,new Runnable(){public void run(){refreshApps();}});}};IntentFilter f=new IntentFilter();f.addAction(Intent.ACTION_PACKAGE_ADDED);f.addAction(Intent.ACTION_PACKAGE_REMOVED);f.addAction(Intent.ACTION_PACKAGE_CHANGED);f.addDataScheme("package");registerReceiver(changes,f);receiverOn=true;
    // Time broadcasts without a URI need a separate filter.
    IntentFilter tf=new IntentFilter();tf.addAction(Intent.ACTION_TIME_TICK);tf.addAction(Intent.ACTION_TIME_CHANGED);tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);registerReceiver(timeReceiver=new BroadcastReceiver(){public void onReceive(Context c,Intent i){Guard.run(MainActivity.this,new Runnable(){public void run(){updateClock();}});}},tf);}
  private BroadcastReceiver timeReceiver;
  private void registerNetworkChanges(){
    netReceiver=new BroadcastReceiver(){public void onReceive(Context c,Intent i){if(cast!=null){cast.releaseFrame();if(remote!=null)remote.clearCastFrame();}if(remote!=null){remote.refreshAddress();if(pairingUrlView!=null&&pairingUrlView.isAttachedToWindow())pairingUrlView.setText(remote.address());}if(ghome!=null)ghome.invalidate();}};
    try{registerReceiver(netReceiver,new IntentFilter(android.net.ConnectivityManager.CONNECTIVITY_ACTION));}catch(Throwable e){netReceiver=null;}
  }
  private void refreshApps(){loading=true;worker.execute(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){final ArrayList<AppEntry> found=new ArrayList<AppEntry>();PackageManager pm=getPackageManager();HashMap<String,AppEntry> map=new HashMap<String,AppEntry>();scan(pm,Intent.CATEGORY_LAUNCHER,map,false);scan(pm,Intent.CATEGORY_LEANBACK_LAUNCHER,map,true);found.addAll(map.values());String selfPkg=getPackageName();boolean hasTerminal=false;for(AppEntry a:found)if(a.pkg.equals(selfPkg))hasTerminal=true;if(!hasTerminal)found.add(new AppEntry(selfPkg,"Terminal",new ComponentName(MainActivity.this,TerminalActivity.class),false,false,false,null));found.add(new AppEntry(selfPkg+".clock","Clock",new ComponentName(MainActivity.this,ClockActivity.class),false,false,false,null));found.add(new AppEntry(selfPkg+".files","Files",new ComponentName(MainActivity.this,FileManagerActivity.class),false,false,false,null));found.add(new AppEntry(selfPkg+".gallery","Gallery",new ComponentName(MainActivity.this,GalleryActivity.class),false,false,false,null));found.add(new AppEntry(selfPkg+".music","Music",new ComponentName(MainActivity.this,MusicActivity.class),false,false,false,null));Collections.sort(found,new Comparator<AppEntry>(){public int compare(AppEntry a,AppEntry b){return a.label.compareToIgnoreCase(b.label);}});ui.post(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){apps.clear();appVersions.clear();apps.addAll(found);loading=false;if(!golden){renderDock();renderRecent();}updateRemoteSnapshot();if(ghome!=null)ghome.reload();if(!golden&&"all apps".equals(screen))showDrawer("");}});}});}});}});}
  private void scan(PackageManager pm,String category,HashMap<String,AppEntry> map,boolean preferred){Intent i=new Intent(Intent.ACTION_MAIN);i.addCategory(category);List<ResolveInfo> list=pm.queryIntentActivities(i,0);if(list==null)return;for(ResolveInfo r:list){if(r.activityInfo==null||r.activityInfo.packageName.equals(getPackageName()))continue;String pkg=r.activityInfo.packageName;if(map.containsKey(pkg)&&!preferred)continue;String label=String.valueOf(r.loadLabel(pm));Drawable icon=null;try{icon=r.loadIcon(pm);}catch(Throwable e){android.util.Log.w("AliOS","Icon unavailable",e);}map.put(pkg,new AppEntry(pkg,label,new ComponentName(pkg,r.activityInfo.name),!r.activityInfo.enabled||!r.activityInfo.applicationInfo.enabled,(r.activityInfo.applicationInfo.flags&8)!=0,(r.activityInfo.applicationInfo.flags&android.content.pm.ApplicationInfo.FLAG_SYSTEM)!=0,icon));}}
  private ArrayList<AppEntry> visible(){ArrayList<AppEntry> result=new ArrayList<AppEntry>();String hidden=prefs.text("hidden",",");for(AppEntry a:apps)if(!hidden.contains(","+a.pkg+","))result.add(a);return result;}
  private AppEntry find(String pkg){for(AppEntry a:apps)if(a.pkg.equals(pkg))return a;return null;}
  private void action(final View v,final Runnable click,final Runnable hold){v.setFocusable(true);v.setOnFocusChangeListener(new View.OnFocusChangeListener(){public void onFocusChange(View x,boolean has){x.animate().cancel();x.animate().scaleX(has?1.07f:1).scaleY(has?1.07f:1).setDuration(prefs.number("motion",0,0,2)==2?0:has?140:100).start();x.setElevation(has?dp(12):0);if(has)lastFocus=x;}});v.setOnClickListener(new View.OnClickListener(){public void onClick(View x){Guard.run(MainActivity.this,click);}});if(hold!=null)v.setOnLongClickListener(new View.OnLongClickListener(){public boolean onLongClick(View x){Guard.run(MainActivity.this,hold);return true;}});v.setOnHoverListener(new View.OnHoverListener(){public boolean onHover(View x,MotionEvent e){if(e.getAction()==MotionEvent.ACTION_HOVER_ENTER&&prefs.yes("hover",true))x.requestFocus();return false;}});}
  private TextView tile(String symbol,String label){TextView t=text(symbol+"\n"+label,17,true);t.setGravity(Gravity.CENTER);t.setMaxLines(2);t.setFocusableInTouchMode(true);t.setBackground(shape(0x67475972,18));t.setTextColor(fg());return t;}
  private void addDockTile(String symbol,String label,Runnable click,Runnable hold){TextView t=tile(symbol,label);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-1,1);p.setMargins(dp(5),0,dp(5),0);dock.addView(t,p);action(t,click,hold);if(dock.getChildCount()==1&&"home".equals(screen))t.requestFocus();}
  private void renderDock(){if(dock==null)return;dock.removeAllViews();ArrayList<AppEntry> shown=visible();String pins=prefs.text("pins",",");int count=0;for(String pkg:pins.split(",")){final AppEntry a=find(pkg);if(a!=null&&shown.contains(a)&&count++<5){addDockTile("●",a.label,new Runnable(){public void run(){launch(a);}},new Runnable(){public void run(){showAppMenu(a);}});dock.getChildAt(dock.getChildCount()-1).setTag(a);}}
    if(count==0){for(int i=0;i<Math.min(3,shown.size());i++){final AppEntry a=shown.get(i);addDockTile("●",a.label,new Runnable(){public void run(){launch(a);}},new Runnable(){public void run(){showAppMenu(a);}});dock.getChildAt(dock.getChildCount()-1).setTag(a);}}
    addDockTile("▣","Switcher",new Runnable(){public void run(){showSwitcher();}},null);addDockTile("▦","All apps",new Runnable(){public void run(){showDrawer("");}},null);addDockTile("✦","Close background apps",new Runnable(){public void run(){closeAll();}},null);addDockTile("⚙","Settings",new Runnable(){public void run(){showSettings();}},null);}
  private void renderRecent(){if(main==null)return;View row=main.findViewWithTag("recent");View label=main.findViewWithTag("recentLabel");if(!(row instanceof LinearLayout))return;LinearLayout l=(LinearLayout)row;l.removeAllViews();String[] rec=prefs.text("recent","").split(",");int n=0;for(String pkg:rec){final AppEntry a=find(pkg);if(a==null)continue;TextView t=text(a.label,18,true);t.setPadding(dp(16),0,dp(16),0);t.setBackground(shape(0x55495b76,12));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,dp(54));p.rightMargin=dp(12);l.addView(t,p);t.setTag(a);action(t,new Runnable(){public void run(){launch(a);}},new Runnable(){public void run(){showAppMenu(a);}});if(++n==4)break;}l.setVisibility(n==0?View.GONE:View.VISIBLE);label.setVisibility(n==0?View.GONE:View.VISIBLE);}
  void launch(AppEntry a){lastPkg=a.pkg;if(a.disabled){toast(a.label+" is disabled");return;}try{Intent i=new Intent(Intent.ACTION_MAIN);i.setComponent(a.component);i.addCategory(Intent.CATEGORY_LAUNCHER);i.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);if((getPackageName()+".files").equals(a.pkg))startActivityForResult(i,FILE_MANAGER_REQUEST);else{i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);startActivity(i);}markLaunched(a);}catch(Throwable e){
      // Stability: some boxes refuse the resolved component - retry the package's own intent.
      try{Intent j=getPackageManager().getLaunchIntentForPackage(a.pkg);if(j!=null){j.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);startActivity(j);markLaunched(a);return;}}catch(Throwable ignored){}
      new Prefs(this).put("last_error",e.toString());toast("Can't open "+a.label);refreshApps();}}
  private void markLaunched(AppEntry a){prefs.put("recent",Policy.ring(prefs.text("recent",""),a.pkg,12));renderRecent();updateRemoteSnapshot();}
  private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
  private LinearLayout panel(String title,String description){if(overlay==null)return null;if("home".equals(screen))homeFocus=getCurrentFocus();View old=overlay.findFocus();if(old!=null)old.clearFocus();overlay.removeAllViews();overlay.setVisibility(View.VISIBLE);overlay.setBackgroundColor(0xe6000714);LinearLayout sheet=column();sheet.setPadding(dp(48),dp(28),dp(48),dp(28));sheet.setClipToPadding(false);sheet.setClipChildren(false);sheet.setBackground(shape(Palette.resolved(theme)==7?0xffe9f1f5:0xff1a2940,28));sheet.setElevation(dp(16));overlay.addView(sheet,at(-1,-1,Gravity.CENTER,70,38,70,38));TextView header=text(title,34,false);sheet.addView(header,new LinearLayout.LayoutParams(-1,dp(50)));if(description!=null){TextView desc=text(description,17,false);desc.setTextColor(sub());LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(34));p.bottomMargin=dp(18);sheet.addView(desc,p);}screen=title.toLowerCase(Locale.US);overlayGen++;overlay.setAlpha(1f);sheet.setAlpha(0);sheet.setTranslationY(dp(18));sheet.setScaleX(0.96f);sheet.setScaleY(0.96f);sheet.animate().alpha(1).translationY(0).scaleX(1).scaleY(1).setDuration(prefs.number("motion",0,0,2)==2?0:240).start();return sheet;}
  private void row(LinearLayout parent,String title,String detail,final Runnable run){TextView t=text(title+(detail==null?"":"\n"+detail),detail==null?20:18,true);t.setGravity(Gravity.CENTER_VERTICAL);t.setPadding(dp(18),dp(7),dp(18),dp(7));t.setBackground(shape(Palette.resolved(theme)==7?0x33496b8b:0x263f526b,12));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(detail==null?54:66));p.bottomMargin=dp(7);parent.addView(t,p);if(run!=null){action(t,run,null);}}
  private void scrollRows(LinearLayout sheet,LinearLayout content){ScrollView scroll=new ScrollView(this);scroll.setFillViewport(false);scroll.addView(content);sheet.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));scroll.post(new Runnable(){public void run(){scroll.scrollTo(0,0);}});}
  private void showDrawer(final String query){LinearLayout sheet=panel("All apps",loading?"Finding installed apps...":"Search installed apps. Use the letter grid with a remote.");if(sheet==null)return;final EditText search=new EditText(this);search.setSingleLine(true);search.setTextColor(WHITE);search.setHintTextColor(0xff9aabc2);search.setHint("Search apps");search.setText(query);search.setTextSize(19);search.setInputType(1);sheet.addView(search,new LinearLayout.LayoutParams(-1,dp(58)));row(sheet,"Category · "+drawerCategory,"All · Recent · System · Installed",new Runnable(){public void run(){drawerCategory="All".equals(drawerCategory)?"Recent":"Recent".equals(drawerCategory)?"System":"System".equals(drawerCategory)?"Installed":"All";showDrawer(search.getText().toString());}});
    final LinearLayout letters=column();letters.setVisibility(View.GONE);row(sheet,"Type with remote",null,new Runnable(){public void run(){letters.setVisibility(letters.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);if(letters.getVisibility()==View.VISIBLE)((LinearLayout)letters.getChildAt(0)).getChildAt(0).requestFocus();}});sheet.addView(letters,new LinearLayout.LayoutParams(-1,dp(180)));
    for(int i=0;i<4;i++){LinearLayout line=new LinearLayout(this);letters.addView(line,new LinearLayout.LayoutParams(-1,0,1));for(int j=0;j<7;j++){int index=i*7+j;final String letter=index<26?String.valueOf((char)('A'+index)):index==26?"Space":"Delete";if(index>27)break;TextView key=tile(letter,"");key.setTextSize(15);LinearLayout.LayoutParams kp=new LinearLayout.LayoutParams(0,-1,1);kp.setMargins(dp(2),dp(2),dp(2),dp(2));line.addView(key,kp);action(key,new Runnable(){public void run(){if(letter.equals("Delete")){if(search.length()>0)search.setText(search.getText().subSequence(0,search.length()-1));}else search.append(letter.equals("Space")?" ":letter);}},null);}}
    LinearLayout list=column();scrollRows(sheet,list);fillDrawer(list,query);search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int st,int before,int count){fillDrawer(list,s.toString());}public void afterTextChanged(android.text.Editable e){}});search.setShowSoftInputOnFocus(false);search.requestFocus();}
  private void fillDrawer(LinearLayout list,String query){list.removeAllViews();row(list,"APK Library & Updates",apkReleases.size()+" owner releases · check installed version",new Runnable(){public void run(){showApkLibrary();}});String recent=prefs.text("recent",",");HashSet<String> recentSet=new HashSet<String>(Arrays.asList(recent.split(",")));ArrayList<AppEntry> candidates=visible();if("Recent".equals(drawerCategory)){final HashMap<String,Integer> ranks=new HashMap<String,Integer>();String[] ordered=recent.split(",");for(int i=0;i<ordered.length;i++)ranks.put(ordered[i],i);Collections.sort(candidates,new Comparator<AppEntry>(){public int compare(AppEntry a,AppEntry b){return Integer.compare(ranks.containsKey(a.pkg)?ranks.get(a.pkg):Integer.MAX_VALUE,ranks.containsKey(b.pkg)?ranks.get(b.pkg):Integer.MAX_VALUE);}});}int count=0;for(final AppEntry a:candidates){ boolean system=isSystemApp(a);if("Recent".equals(drawerCategory)&&!recentSet.contains(a.pkg))continue;if("System".equals(drawerCategory)&&!system)continue;if("Installed".equals(drawerCategory)&&system)continue;if(!a.label.toLowerCase(Locale.US).contains(query.toLowerCase(Locale.US))&&!a.pkg.toLowerCase(Locale.US).contains(query.toLowerCase(Locale.US)))continue;row(list,a.label+(a.disabled?" (disabled)":""),a.pkg+" · "+appVersion(a),new Runnable(){public void run(){launch(a);}});View v=list.getChildAt(list.getChildCount()-1);v.setTag(a);v.setOnLongClickListener(new View.OnLongClickListener(){public boolean onLongClick(View view){showAppMenu(a);return true;}});if(++count>=100)break;}if(count==0)row(list,loading?"Finding apps...":"No apps match this category.",null,null);}
  private boolean isSystemApp(AppEntry a){return a.system;}
  private String appVersion(AppEntry a){String pkg=a.component.getPackageName(),cached=appVersions.get(pkg);if(cached!=null)return cached;String value;try{PackageInfo info=getPackageManager().getPackageInfo(pkg,0);value=(info.versionName==null?"version":info.versionName)+" ("+info.versionCode+")";}catch(Throwable e){value="version unavailable";}appVersions.put(pkg,value);return value;}
  void showAppMenu(final AppEntry a){LinearLayout sheet=panel(a.label,"App actions");row(sheet,"Open",null,new Runnable(){public void run(){launch(a);}});final boolean pinned=prefs.text("pins",",").contains(","+a.pkg+",");row(sheet,pinned?"Unpin":"Pin to Dock",null,new Runnable(){public void run(){String v=prefs.text("pins",",");prefs.put("pins",pinned?v.replace(","+a.pkg+",",","):(v+a.pkg+","));renderDock();home();}});row(sheet,"Hide from All apps",null,new Runnable(){public void run(){prefs.put("hidden",prefs.text("hidden",",")+a.pkg+",");renderDock();updateRemoteSnapshot();home();}});final boolean kept=prefs.text("keep",",").contains(","+a.pkg+",");row(sheet,kept?"Stop keeping running":"Keep running",null,new Runnable(){public void run(){String v=prefs.text("keep",",");prefs.put("keep",kept?v.replace(","+a.pkg+",",","):(v+a.pkg+","));home();}});row(sheet,"Version · "+appVersion(a),"Installed package version",null);row(sheet,"App info",null,new Runnable(){public void run(){try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+a.pkg)));}catch(Exception e){toast("Not available on this box");}}});if(!a.component.getPackageName().equals(getPackageName())&&!isSystemApp(a))row(sheet,"Uninstall…","Android will ask for final confirmation",new Runnable(){public void run(){new AlertDialog.Builder(MainActivity.this).setTitle("Uninstall "+a.label+"?").setMessage("Android will open its package uninstaller. The app is removed only after you confirm there.").setNegativeButton("Cancel",null).setPositiveButton("Continue",(d,w)->{try{startActivity(new Intent(Intent.ACTION_DELETE,android.net.Uri.parse("package:"+a.component.getPackageName())));}catch(Throwable e){toast("Android could not open the uninstaller.");}}).show();}});}
  private void showSwitcher(){LinearLayout sheet=panel("Switcher","Recent means opened through AliOS, not currently running.");final TextView memory=text("Checking memory...",18,false);memory.setTextColor(0xffb5c5da);sheet.addView(memory,new LinearLayout.LayoutParams(-1,dp(46)));updateMemory(memory);row(sheet,"Close background apps","Best-effort request to Android",new Runnable(){public void run(){closeAll();}});LinearLayout list=column();scrollRows(sheet,list);int n=0;for(String pkg:prefs.text("recent","").split(",")){final AppEntry a=find(pkg);if(a==null)continue;row(list,a.label,"OK to open / hold or Delete to close",new Runnable(){public void run(){launch(a);}});View card=list.getChildAt(list.getChildCount()-1);card.setTag(a);card.setOnLongClickListener(new View.OnLongClickListener(){public boolean onLongClick(View v){closeOne(a);return true;}});if(++n==12)break;}if(n==0)row(list,"Nothing here yet","Open an app to see it here.",null);}
  private void updateMemory(TextView v){ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();((ActivityManager)getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);v.setText((m.availMem/1048576)+" MB free of "+(m.totalMem/1048576)+" MB"+(m.lowMemory?" · Low memory":""));}
  private void closeOne(final AppEntry a){worker.execute(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){((ActivityManager)getSystemService(ACTIVITY_SERVICE)).killBackgroundProcesses(a.pkg);ui.post(new Runnable(){public void run(){toast("Asked Android to stop "+a.label+" in the background.");showSwitcher();}});}});}});}
  private void closeAll(){
    AudioManager audio=(AudioManager)getSystemService(AUDIO_SERVICE);
    if(audio!=null&&audio.isMusicActive()){
      final AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Audio is playing").setMessage("Close background apps anyway? Music may stop.").setNegativeButton("Cancel",null).setPositiveButton("Close background apps",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int which){performCloseAll();}}).create();
      dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener(){public void onShow(android.content.DialogInterface d){dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();}});dialog.show();return;
    }
    performCloseAll();
  }
  private void performCloseAll(){final ArrayList<AppEntry> candidates=new ArrayList<AppEntry>(apps);final String keep=prefs.text("keep",",");final ActivityManager am=(ActivityManager)getSystemService(ACTIVITY_SERVICE);
    worker.execute(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){
      String ime=Settings.Secure.getString(getContentResolver(),Settings.Secure.DEFAULT_INPUT_METHOD);
      ActivityManager.MemoryInfo before=new ActivityManager.MemoryInfo();am.getMemoryInfo(before);
      for(AppEntry a:candidates)if(Policy.canStop(a.pkg,ime,keep,a.persistent))try{am.killBackgroundProcesses(a.pkg);}catch(Exception e){android.util.Log.w("AliOS","Could not stop "+a.pkg,e);}
      try{Thread.sleep(700);}catch(InterruptedException e){Thread.currentThread().interrupt();}
      final ActivityManager.MemoryInfo after=new ActivityManager.MemoryInfo();am.getMemoryInfo(after);final long delta=Math.max(0,(after.availMem-before.availMem)/1048576);
      ui.post(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){toast(delta>0?"Android reports "+delta+" MB more available after the best-effort request. "+(after.availMem/1048576)+" MB free.":"Android reports no measurable free-memory change.");if("switcher".equals(screen))showSwitcher();}});}});
    }});}});
  }
  void showSettings(){LinearLayout sheet=panel("Settings","Make AliOS yours.");LinearLayout list=column();scrollRows(sheet,list);row(list,"Appearance · "+Palette.NAMES[theme],"Change the theme",new Runnable(){public void run(){theme=(theme+1)%Palette.NAMES.length;prefs.put("theme",theme);buildHome();showSettings();}});row(list,"Accent · "+Palette.ACCENT_NAMES[accent],"One quiet highlight",new Runnable(){public void run(){accent=(accent+1)%8;prefs.put("accent",accent);buildHome();showSettings();}});row(list,"Text size · "+prefs.number("text_size",100,90,115)+"%",null,new Runnable(){public void run(){int v=prefs.number("text_size",100,90,115);prefs.put("text_size",v==90?100:v==100?115:90);buildHome();showSettings();}});row(list,"Motion · "+new String[]{"Full","Reduced","Off"}[prefs.number("motion",0,0,2)],null,new Runnable(){public void run(){prefs.put("motion",(prefs.number("motion",0,0,2)+1)%3);showSettings();}});row(list,"Clock · "+(prefs.yes("clock24",true)?"24-hour":"12-hour"),null,new Runnable(){public void run(){prefs.put("clock24",!prefs.yes("clock24",true));updateClock();showSettings();}});row(list,"Play hello at startup · "+(prefs.yes("play_hello",true)?"On":"Off"),null,new Runnable(){public void run(){prefs.put("play_hello",!prefs.yes("play_hello",true));showSettings();}});row(list,"Home · "+(prefs.yes("golden",true)?"Golden Gate":"Classic"),"Golden Gate is the macOS-style home",new Runnable(){public void run(){prefs.put("golden",!prefs.yes("golden",true));recreateHome();}});row(list,"Wallpaper · "+(prefs.number("gw_wall",0,0,1)==1?"Sunset":"Night"),null,new Runnable(){public void run(){prefs.put("gw_wall",(prefs.number("gw_wall",0,0,1)+1)%2);if(ghome!=null)ghome.reload();showSettings();}});row(list,"Mouse scroll ·"+(prefs.yes("wheel_fix",true)?"Arrows":"Native"),"Wheel moves the selection in players like SmartTube",new Runnable(){public void run(){prefs.put("wheel_fix",!prefs.yes("wheel_fix",true));if(prefs.yes("wheel_fix",true))startWheelFix();else stopWheelFix();showSettings();}});row(list,"Caches ·"+(prefs.yes("cache_clean",true)?"Clean on close":"Keep"),"Clears the app you just left, so nothing piles up",new Runnable(){public void run(){prefs.put("cache_clean",!prefs.yes("cache_clean",true));showSettings();}});row(list,"Clean caches now",null,new Runnable(){public void run(){cleanCaches("ALL");toast("Cleaning caches...");}});row(list,"Hidden apps","Reveal or restore hidden apps",new Runnable(){public void run(){showHidden();}});row(list,"Keep running","Protected from background-close requests",new Runnable(){public void run(){showKept();}});row(list,"Launch check","Installed launcher activities",new Runnable(){public void run(){showLaunchCheck();}});row(list,"Phone Remote · "+(prefs.yes("remote",true)?"On":"Off"),"LAN only · PIN required",new Runnable(){public void run(){if(prefs.yes("remote",true)){prefs.put("remote",false);if(remote!=null){remote.stop();remote=null;}showSettings();}else{prefs.put("remote",true);startRemote();showPairing();}}});row(list,"OpenCode · "+(openCode!=null&&openCode.connected()?"Connected · owner-tested":"Not connected"),"Text-only questions to a PC/server · never runs tools",new Runnable(){public void run(){showCodeClient();}});row(list,"APK Library & Updates", "HTTPS owner catalog · device token · no cloud commands",new Runnable(){public void run(){showApkLibrary();}});row(list,"Cursor overlay · "+(Settings.canDrawOverlays(this)?"On":"Off"),"Show the phone cursor above other apps",new Runnable(){public void run(){openOverlaySettings();}});if(remote!=null)row(list,"Pair a phone","Show URL and PIN",new Runnable(){public void run(){showPairing();}});row(list,"Android settings",null,new Runnable(){public void run(){startActivity(new Intent(Settings.ACTION_SETTINGS));}});row(list,"Screensaver \u00b7 "+(prefs.number("screensaver_min",1,1,30)==1?"1 minute":prefs.number("screensaver_min",1,1,30)+" minutes"),"Ambient clock after idle",new Runnable(){public void run(){int m=prefs.number("screensaver_min",1,1,30);m=m>=30?1:m+1;prefs.put("screensaver_min",m);showSettings();}});row(list,"Preview screensaver",null,new Runnable(){public void run(){hideOverlayForPreview();}});row(list,"Diagnostics","Version, remote health and recovery actions",new Runnable(){public void run(){showDiagnostics();}});row(list,"Export AliOS backup","Plain-text settings and Notes → shared storage",new Runnable(){public void run(){confirmExportBackup();}});row(list,"Restore AliOS backup","Restore the backup on this TV",new Runnable(){public void run(){confirmImportBackup();}});row(list,"Reset AliOS","Clear AliOS settings and Notes",new Runnable(){public void run(){confirmReset();}});row(list,"Last error",prefs.text("last_error","No errors recorded").equals("No errors recorded")?"No errors recorded":"An issue was recorded. Open Diagnostics for recovery.",null);if(safe)row(list,"Exit safe mode",null,new Runnable(){public void run(){prefs.put("crashes",0);safe=false;buildHome();showSettings();}});row(list,"About AliOS","AliOS "+appVersion()+"  ·  Made for Ali Asgar",null);}
  private String uptimeLabel(){long sec=Math.max(0,(SystemClock.elapsedRealtime()-startedAt)/1000L);long h=sec/3600L,m=(sec%3600L)/60L;return h+" h "+m+" min";}
  private String castAgeLabel(){long stamp=castFrameStamp();if(stamp<=0)return "No recent cast frame";long age=Math.max(0,System.currentTimeMillis()-stamp);return age/1000L+" s ago";}
  private String diagnosticsText(){ActivityManager.MemoryInfo mi=new ActivityManager.MemoryInfo();((ActivityManager)getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mi);String url=remote==null?"Off":remote.address();String err=prefs.text("last_error","").replace('\n',' ').replace('\r',' ');if(err.length()>500)err=err.substring(0,500);return "AliOS "+appVersion()+"\n"+"Remote: "+url+"\n"+"Uptime: "+uptimeLabel()+"\n"+"Free memory: "+(mi.availMem/1048576)+" MB / "+(mi.totalMem/1048576)+" MB\n"+"Cast frame: "+castAgeLabel()+"\n"+"Last error: "+(err.length()==0?"None recorded":err);}
  private void showDiagnostics(){LinearLayout sheet=panel("Diagnostics","Local device health and recovery.");LinearLayout list=column();scrollRows(sheet,list);row(list,"AliOS · "+appVersion(),"Build 10 · package com.alios.launcher",null);row(list,"Phone Remote · "+(remote==null?"Off":"On"),remote==null?"Not listening":remote.address(),null);row(list,"Uptime · "+uptimeLabel(),"Free memory and cast frame age are included in the export",null);row(list,"Last error",prefs.text("last_error","").length()==0?"No errors recorded":"An issue was recorded. Export diagnostics for support.",null);row(list,"Restart Phone Remote",null,new Runnable(){public void run(){if(!prefs.yes("remote",true)){toast("Phone Remote is off in Settings");return;}if(remote!=null){remote.stop();remote=null;}startRemote();toast("Restarting the local remote…");showDiagnostics();}});row(list,"Clear last error",null,new Runnable(){public void run(){prefs.p.edit().remove("last_error").remove("crash_time").apply();toast("Last error cleared");showDiagnostics();}});row(list,"Export diagnostics","Includes the last recorded error as plain text",new Runnable(){public void run(){confirmExportDiagnostics();}});row(list,"Export backup","Settings and Notes · shared-storage plain text",new Runnable(){public void run(){confirmExportBackup();}});}
  private boolean copyWithRoot(String source,String destination){try{String cmd="mkdir -p '"+new File(destination).getParent()+"' && cp '"+source+"' '"+destination+"' && chmod 644 '"+destination+"'";java.lang.Process p=Runtime.getRuntime().exec(new String[]{"su","-c",cmd});int rc=p.waitFor();p.destroy();return rc==0;}catch(Throwable e){return false;}}
  private void confirmExportBackup(){new AlertDialog.Builder(this).setTitle("Export settings and Notes?").setMessage("The backup is plain text in shared storage. Other apps with storage access may be able to read it.").setNegativeButton("Cancel",null).setPositiveButton("Export",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){exportBackup();}}).show();}
  private void exportBackup(){worker.execute(new Runnable(){public void run(){String msg;try{File file=backupManager.create();boolean ok=copyWithRoot(file.getAbsolutePath(),BackupManager.publicDirectory()+"/alios-backup.json");msg=ok?"Backup saved to "+BackupManager.publicDirectory()+"/alios-backup.json":"Backup was created privately, but could not be copied to shared storage.";}catch(Throwable e){new Prefs(MainActivity.this).put("last_error","Backup export failed");msg="Backup could not be saved. Check storage access and try again.";}final String message=msg;ui.post(new Runnable(){public void run(){toast(message);}});}});}
  private void confirmImportBackup(){new AlertDialog.Builder(this).setTitle("Restore AliOS backup?").setMessage("Only restore a backup you created. This replaces all current AliOS settings and Notes with the plain-text file in /sdcard/AliOS/backup/.").setNegativeButton("Cancel",null).setPositiveButton("Restore",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){importBackup();}}).show();}
  private void importBackup(){worker.execute(new Runnable(){public void run(){String msg;try{File local=new File(getFilesDir(),"alios-import.json");if(!copyWithRoot(BackupManager.publicDirectory()+"/alios-backup.json",local.getAbsolutePath()))throw new Exception("Backup file unavailable");backupManager.restore(local);msg="Backup restored. AliOS is restarting.";ui.postDelayed(new Runnable(){public void run(){try{recreate();}catch(Throwable ignored){}}},700);}catch(Throwable e){msg="Backup could not be restored. Check the file and try again.";new Prefs(MainActivity.this).put("last_error","Backup restore failed");}final String message=msg;ui.post(new Runnable(){public void run(){toast(message);}});}});}
  private void confirmReset(){new AlertDialog.Builder(this).setTitle("Reset AliOS?").setMessage("This clears AliOS settings and saved Notes on this TV. It does not uninstall apps or change the Android system.").setNegativeButton("Cancel",null).setPositiveButton("Reset AliOS",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){ArrayList<String> oldNotes=notesStore.load();Map<String,?> oldPrefs=prefs.p.getAll();if(!notesStore.clear()){toast("AliOS could not be reset. Notes were left unchanged.");return;}if(!prefs.p.edit().clear().commit()){boolean settingsRestored=BackupManager.replacePreferences(prefs.p,oldPrefs);boolean notesRestored=notesStore.replace(oldNotes);toast(settingsRestored&&notesRestored?"AliOS reset failed; the previous data was restored.":"AliOS reset failed and rollback was incomplete. Check device storage.");return;}toast("AliOS was reset. Restarting.");ui.postDelayed(new Runnable(){public void run(){try{recreate();}catch(Throwable ignored){}}},500);}}).show();}
  private void confirmExportDiagnostics(){new AlertDialog.Builder(this).setTitle("Export diagnostics?").setMessage("The text file may contain the last recorded app error and will be visible in shared storage.").setNegativeButton("Cancel",null).setPositiveButton("Export",new android.content.DialogInterface.OnClickListener(){public void onClick(android.content.DialogInterface d,int w){exportDiagnostics();}}).show();}
  private void exportDiagnostics(){worker.execute(new Runnable(){public void run(){boolean okTmp=false;try{File f=new File(getFilesDir(),"alios-diagnostics.txt");FileOutputStream o=new FileOutputStream(f);try{o.write(diagnosticsText().getBytes("UTF-8"));o.flush();o.getFD().sync();}finally{o.close();}String name="/sdcard/AliOS/logs/diagnostics-"+System.currentTimeMillis()+".txt";okTmp=copyWithRoot(f.getAbsolutePath(),name);}catch(Throwable e){okTmp=false;}final boolean ok=okTmp;ui.post(new Runnable(){public void run(){toast(ok?"Diagnostics saved to /sdcard/AliOS/logs/":"Could not export diagnostics. Try again while the TV is awake.");}});}});}
  private void showHidden(){LinearLayout sheet=panel("Hidden apps","Select an app to reveal it.");LinearLayout list=column();scrollRows(sheet,list);int count=0;for(final AppEntry a:apps)if(prefs.text("hidden",",").contains(","+a.pkg+",")){count++;row(list,a.label,null,new Runnable(){public void run(){prefs.put("hidden",prefs.text("hidden",",").replace(","+a.pkg+",", ","));renderDock();updateRemoteSnapshot();showHidden();}});}if(count==0)row(list,"No hidden apps",null,new Runnable(){public void run(){}});}
  private void showKept(){LinearLayout sheet=panel("Keep running","Best-effort request to stop eligible apps in the background.");LinearLayout list=column();scrollRows(sheet,list);int count=0;for(final AppEntry a:apps)if(prefs.text("keep",",").contains(","+a.pkg+",")){count++;row(list,a.label,"Select to remove protection",new Runnable(){public void run(){prefs.put("keep",prefs.text("keep",",").replace(","+a.pkg+",", ","));showKept();}});}if(count==0)row(list,"No protected apps","Long press an app to protect it.",new Runnable(){public void run(){}});}
  private void showLaunchCheck(){LinearLayout sheet=panel("Launch check","Checks resolved activities. Does not open apps.");LinearLayout list=column();scrollRows(sheet,list);for(AppEntry a:apps)row(list,a.label,a.disabled?"Disabled":a.component==null?"No launcher activity":"OK",null);}
  private void showWelcome(){clearSwipeHint();LinearLayout sheet=panel("Hello, Ali Asgar.","Welcome to AliOS.");row(sheet,"Theme · "+Palette.NAMES[theme],"Select to preview the next theme",new Runnable(){public void run(){theme=(theme+1)%9;prefs.put("theme",theme);buildHome();showWelcome();}});row(sheet,"Text size · "+prefs.number("text_size",100,90,115)+"%",null,new Runnable(){public void run(){int v=prefs.number("text_size",100,90,115);prefs.put("text_size",v==90?100:v==100?115:90);buildHome();showWelcome();}});row(sheet,"Motion · "+new String[]{"Full","Reduced","Off"}[prefs.number("motion",0,0,2)],null,new Runnable(){public void run(){prefs.put("motion",(prefs.number("motion",0,0,2)+1)%3);showWelcome();}});row(sheet,"Start with AliOS",null,new Runnable(){public void run(){home();}});}
  private void showQuick(){LinearLayout sheet=panel("Quick settings","Small changes, right here.");row(sheet,"All apps",null,new Runnable(){public void run(){showDrawer("");}});row(sheet,"Switcher",null,new Runnable(){public void run(){showSwitcher();}});row(sheet,"Close background apps","Best-effort request to Android",new Runnable(){public void run(){closeAll();}});row(sheet,"Settings",null,new Runnable(){public void run(){showSettings();}});row(sheet,"Tips",null,new Runnable(){public void run(){showTips();}});}
  private void showTips(){LinearLayout sheet=panel("Tips","A few ways around.");row(sheet,"Remote","D-pad to move · OK to open · Back to return",new Runnable(){public void run(){}});row(sheet,"Keyboard","/ search · Q quick settings · S switcher · Esc back",new Runnable(){public void run(){}});row(sheet,"Mouse","Hover to focus · right-click for quick settings",null);}
  private void openOverlaySettings(){if(Settings.canDrawOverlays(this)){toast("Cursor overlay is already enabled");return;}try{startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,android.net.Uri.parse("package:"+getPackageName())));}catch(Exception e){toast("Open Android Settings → Apps → AliOS → Display over other apps");}}
  private void startRemote(){if(remote!=null)return;remote=new RemoteServer(this);remote.start();if(!watchdogScheduled){watchdogScheduled=true;ui.postDelayed(remoteWatchdog,15000);}}
  private void showPairing(){if(remote==null){toast("Phone Remote is off");return;}LinearLayout sheet=panel("Pair a phone","LAN access · PIN required · text-only OpenCode at /code.");final TextView url=text(remote.address(),26,true);pairingUrlView=url;sheet.addView(url,new LinearLayout.LayoutParams(-1,dp(76)));ui.postDelayed(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){if(remote!=null&&url.isAttachedToWindow())url.setText(remote.address());}});}},500);TextView code=text(remote.pin(),64,false);code.setLetterSpacing(.06f);sheet.addView(code,new LinearLayout.LayoutParams(-1,dp(100)));TextView pairingNote=text("Enter the URL above and PIN 5253 on your phone. QR pairing is pending.",15,false);pairingNote.setTextColor(sub());sheet.addView(pairingNote,new LinearLayout.LayoutParams(-1,dp(42)));row(sheet,"Turn off Phone Remote",null,new Runnable(){public void run(){prefs.put("remote",false);remote.stop();remote=null;showSettings();}});}
  private void configureApkCatalog(){
    try{String address=prefs.text("apk_catalog_url","");String token=prefs.text("apk_catalog_token","");if(address.length()==0||token.length()<32){apkCatalogClient=null;if(apkInstallQueue!=null)apkInstallQueue.setCatalog(null);return;}apkCatalogClient=new ApkCatalogClient(address,token);if(apkInstallQueue!=null)apkInstallQueue.setCatalog(apkCatalogClient);}
    catch(Exception e){apkCatalogClient=null;if(apkInstallQueue!=null)apkInstallQueue.setCatalog(null);apkCatalogError=e.getMessage()==null?"Catalog settings are invalid.":e.getMessage();}
  }
  private void fetchApkCatalog(){
    configureApkCatalog();if(apkCatalogClient==null){apkCatalogError="Save a valid HTTPS catalog URL and the configured TV device token.";renderApkLibraryRows();return;}if(apkCatalogLoading)return;apkCatalogLoading=true;apkCatalogError="";renderApkLibraryRows();final ApkCatalogClient client=apkCatalogClient;
    worker.execute(new Runnable(){public void run(){ArrayList<ApkRelease> f=null;String err="";try{f=client.listReleases();}catch(Exception e){f=null;err=e.getMessage()==null?"Catalog request failed.":e.getMessage();}final ArrayList<ApkRelease> found=f;final String error=err;ui.post(new Runnable(){public void run(){apkCatalogLoading=false;if(found!=null){apkReleases.clear();apkReleases.addAll(found);apkCatalogError="";}else apkCatalogError=error;if("apk library".equals(screen))renderApkLibraryRows();}});}});
  }
  private void showApkLibrary(){
    LinearLayout sheet=panel("APK Library","HTTPS release metadata · TV verifies every downloaded APK before root installation.");if(sheet==null)return;
    LinearLayout form=column();scrollRows(sheet,form);
    TextView note=text("Catalog access is read-only metadata and short-lived download links. It is not a cloud command channel. The LAN phone APK installer remains separate. Android 6 cannot capture phone audio.",15,false);note.setTextColor(sub());note.setPadding(0,0,0,dp(10));form.addView(note,new LinearLayout.LayoutParams(-1,-2));
    final EditText address=new EditText(this);address.setSingleLine(true);address.setHint("https://your-vercel-host");address.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);address.setTextColor(WHITE);address.setHintTextColor(sub());address.setText(prefs.text("apk_catalog_url",""));address.setPadding(dp(12),0,dp(12),0);address.setBackground(shape(0x33283c56,12));address.setShowSoftInputOnFocus(false);form.addView(address,new LinearLayout.LayoutParams(-1,dp(54)));
    final EditText token=new EditText(this);token.setSingleLine(true);token.setHint(prefs.text("apk_catalog_token","").length()>=32?"Device token stored · enter replacement or leave blank":"TV device token · never included in backup");token.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);token.setTextColor(WHITE);token.setHintTextColor(sub());token.setPadding(dp(12),0,dp(12),0);token.setBackground(shape(0x33283c56,12));token.setShowSoftInputOnFocus(false);form.addView(token,new LinearLayout.LayoutParams(-1,dp(54)));
    row(form,"Save catalog settings & refresh",null,new Runnable(){public void run(){String url=address.getText().toString().trim(),secret=token.getText().toString().trim();if(secret.length()>0)prefs.put("apk_catalog_token",secret);prefs.put("apk_catalog_url",url);configureApkCatalog();token.setText("");fetchApkCatalog();}});
    apkLibraryRows=column();form.addView(apkLibraryRows,new LinearLayout.LayoutParams(-1,-2));renderApkLibraryRows();if(apkCatalogClient!=null&&apkReleases.size()==0)fetchApkCatalog();
  }
  private int installedAliOsVersion(){try{return getPackageManager().getPackageInfo(getPackageName(),0).versionCode;}catch(Exception e){return -1;}}
  private void renderApkLibraryRows(){
    if(apkLibraryRows==null||!"apk library".equals(screen))return;apkLibraryRows.removeAllViews();int installed=installedAliOsVersion();
    row(apkLibraryRows,"Installed AliOS · "+(installed<0?"unknown":String.valueOf(installed)),"Package "+getPackageName()+" · signature is compared with this installed package",null);
    if(apkCatalogLoading)row(apkLibraryRows,"Catalog","Refreshing HTTPS release metadata…",null);else if(apkCatalogError.length()>0)row(apkLibraryRows,"Catalog unavailable",apkCatalogError,null);else if(apkReleases.size()==0)row(apkLibraryRows,"No published releases","Refresh the configured owner catalog.",null);
    ArrayList<ApkRelease> sorted=new ArrayList<ApkRelease>(apkReleases);Collections.sort(sorted,new Comparator<ApkRelease>(){public int compare(ApkRelease a,ApkRelease b){return a.versionCode==b.versionCode?0:(a.versionCode>b.versionCode?-1:1);}});
    for(final ApkRelease release:sorted){String state=release.versionCode>installed?"Update available":release.versionCode==installed?"Installed version":"Older release · downgrade blocked";String detail="VersionCode "+release.versionCode+" · "+state+" · "+(release.sizeBytes/1024)+" KB";Runnable action=null;if(release.versionCode>=installed&&release.minApi<=Build.VERSION.SDK_INT){action=new Runnable(){public void run(){confirmApkInstall(release);}};}row(apkLibraryRows,"AliOS "+release.versionName,detail,action);}
    if(apkInstallQueue!=null){for(final ApkInstallQueue.Job job:apkInstallQueue.snapshot()){String detail=job.state+" · "+job.progress+"% · "+job.detail;row(apkLibraryRows,job.title(),detail,null);if(ApkInstallQueue.FAILED.equals(job.state)||ApkInstallQueue.CANCELLED.equals(job.state)){row(apkLibraryRows,"Retry "+job.title(),null,new Runnable(){public void run(){apkInstallQueue.retry(job.id);}});}else if(!ApkInstallQueue.SUCCESS.equals(job.state)&&!ApkInstallQueue.INSTALLING.equals(job.state)){row(apkLibraryRows,"Cancel "+job.title(),null,new Runnable(){public void run(){apkInstallQueue.cancel(job.id);}});}}
      if(new ApkHistory(this).hasPrevious())row(apkLibraryRows,"Rollback to previous verified APK","Explicit downgrade · root pm install -r -d",new Runnable(){public void run(){new AlertDialog.Builder(MainActivity.this).setTitle("Roll back AliOS?").setMessage("Install the locally retained previous APK. The TV rechecks its stored SHA-256, package and signing certificate, then uses root pm install -r -d. Continue?").setNegativeButton("Cancel",null).setPositiveButton("Rollback",new android.content.DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){apkInstallQueue.enqueueRollback();}}).show();}});
    }
  }
  private void confirmApkInstall(final ApkRelease release){int installed=installedAliOsVersion();if(release.versionCode<installed){toast("Lower versionCode rejected; use the explicit verified rollback action");return;}new AlertDialog.Builder(this).setTitle((release.versionCode>installed?"Update":"Reinstall")+" AliOS?").setMessage("Release "+release.versionName+" (versionCode "+release.versionCode+"). The TV downloads the bytes, recomputes SHA-256, verifies package and signing certificate against the installed app, then installs with root pm install -r. Continue?").setNegativeButton("Cancel",null).setPositiveButton("Continue",new android.content.DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){apkInstallQueue.enqueue(release);}}).show();}

  void requestLocalApkInstall(final File apk){
    worker.execute(new Runnable(){public void run(){try{final ApkVerifier.Verified candidate=ApkVerifier.inspectLocal(MainActivity.this,apk);ui.post(new Runnable(){public void run(){if(isFinishing())return;LocalApkTrustPrompt.show(MainActivity.this,apk,candidate,new LocalApkTrustPrompt.Installer(){public void enqueue(File selected,ApkVerifier.Verified verified){if(apkInstallQueue.enqueueLocal(selected,verified)==null)toast("APK was not queued; signer trust confirmation is required.");else toast("APK added to the verified install queue");}},new LocalApkTrustPrompt.Reporter(){public void report(String message){toast(message);}});}});}catch(final Exception e){ui.post(new Runnable(){public void run(){toast(e.getMessage()==null?"APK verification failed.":e.getMessage());}});}}});
  }
  private void showCodeClient(){
    LinearLayout sheet=panel("OpenCode","PC/server only · sends text · all tool permissions must be denied.");
    if(sheet==null)return;
    LinearLayout list=column();scrollRows(sheet,list);
    TextView statusLine=text(openCode!=null&&openCode.connected()?"Connected · owner-tested":"Not connected",17,true);statusLine.setTextColor(sub());list.addView(statusLine,new LinearLayout.LayoutParams(-1,dp(42)));
    final EditText address=new EditText(this);address.setSingleLine(true);address.setHint("https://host:port or http://192.168.x.x:port");address.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);address.setTextColor(WHITE);address.setHintTextColor(sub());address.setText("");address.setPadding(dp(12),0,dp(12),0);address.setBackground(shape(0x33283c56,12));list.addView(address,new LinearLayout.LayoutParams(-1,dp(54)));address.setShowSoftInputOnFocus(false);
    final EditText username=new EditText(this);username.setSingleLine(true);username.setHint("OpenCode server username");username.setTextColor(WHITE);username.setHintTextColor(sub());username.setText("opencode");username.setPadding(dp(12),0,dp(12),0);username.setBackground(shape(0x33283c56,12));list.addView(username,new LinearLayout.LayoutParams(-1,dp(54)));username.setShowSoftInputOnFocus(false);
    final EditText password=new EditText(this);password.setSingleLine(true);password.setHint("Server password · memory only, not saved");password.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);password.setTextColor(WHITE);password.setHintTextColor(sub());password.setPadding(dp(12),0,dp(12),0);password.setBackground(shape(0x33283c56,12));list.addView(password,new LinearLayout.LayoutParams(-1,dp(54)));password.setShowSoftInputOnFocus(false);
    TextView caution=text("Use a trusted OpenCode server on your PC. HTTPS is required off-LAN; plain HTTP is limited to private LAN hosts. AliOS creates a dedicated session, verifies one wildcard deny rule, and checks it before every text prompt. Unsupported servers are rejected. AliOS has not tested your server: do not connect until you verify this exact server/version denies all tool calls.",15,false);caution.setTextColor(sub());caution.setPadding(0,dp(8),0,dp(12));list.addView(caution,new LinearLayout.LayoutParams(-1,-2));
    final CheckBox verified=new CheckBox(this);verified.setText("I tested this exact OpenCode server and confirmed wildcard deny blocks every tool call.");verified.setTextColor(WHITE);verified.setTextSize(15);verified.setPadding(0,dp(4),0,dp(10));verified.setShowSoftInputOnFocus(false);list.addView(verified,new LinearLayout.LayoutParams(-1,-2));android.text.TextWatcher resetAttestation=new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){verified.setChecked(false);}public void afterTextChanged(android.text.Editable e){}};address.addTextChangedListener(resetAttestation);username.addTextChangedListener(resetAttestation);
    row(list,"Connect · create restricted session",null,new Runnable(){public void run(){final String u=address.getText().toString().trim(),n=username.getText().toString().trim(),p=password.getText().toString();if(!verified.isChecked()){toast("Verify this exact server's no-tools policy before connecting");return;}if(u.length()==0||n.length()==0||p.length()==0){toast("Enter the server URL, username and password");return;}statusLine.setText("Checking server and no-tools policy…");worker.execute(new Runnable(){public void run(){String result;try{result=openCode.connect(u,n,p,true);}catch(Exception e){result=e.getMessage()==null?"Could not connect safely.":e.getMessage();}final String message=result;ui.post(new Runnable(){public void run(){if(openCode.connected())password.setText("");if(statusLine.isAttachedToWindow())statusLine.setText(openCode.connected()?"Connected · owner-tested":"Not connected · "+message);toast(message);}});}});}});
    row(list,"Disconnect · delete if server is reachable",null,new Runnable(){public void run(){if(openCode==null||!openCode.connected()){toast("No OpenCode session is connected");return;}statusLine.setText("Disconnecting…");worker.execute(new Runnable(){public void run(){openCode.disconnect();ui.post(new Runnable(){public void run(){if(statusLine.isAttachedToWindow())statusLine.setText("Not connected");toast("Disconnected locally; server cleanup is best-effort");}});}});}});
    row(list,"Pair phone for /code", "Open the same TV address with /code after pairing",new Runnable(){public void run(){if(remote==null||!remote.isAlive()){toast("Enable Phone Remote before opening /code");return;}showPairing();}});
  }
  String remoteCodeStatus(){return openCode==null?"{\"connected\":false,\"tool_access\":\"unverified\"}":openCode.safeStatusJson();}
  String remoteCodeMessage(String text)throws Exception{if(openCode==null)throw new Exception("OpenCode is not available.");return openCode.send(text);}
  private static String json(String value){return "\""+value.replace("\\","\\\\").replace("\"","\\\"").replace("\n"," ").replace("\r"," ")+"\"";}
  private void updateRemoteSnapshot(){StringBuilder a=new StringBuilder("[");for(AppEntry entry:visible()){if(a.length()>1)a.append(',');a.append("{\"pkg\":").append(json(entry.pkg)).append(",\"label\":").append(json(entry.label)).append('}');}a.append(']');remoteApps=a.toString();StringBuilder r=new StringBuilder("[");for(String pkg:prefs.text("recent","").split(",")){if(find(pkg)==null)continue;if(r.length()>1)r.append(',');r.append(json(pkg));}r.append(']');remoteRecent=r.toString();}
  String remoteState(){ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();((ActivityManager)getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);return "{\"free\":"+(m.availMem/1048576)+",\"total\":"+(m.totalMem/1048576)+",\"apps\":"+remoteApps+",\"recent\":"+remoteRecent+"}";}
  void remoteLaunch(String pkg){AppEntry a=find(pkg);if(a!=null&&visible().contains(a))launch(a);else toast("App is not available in AliOS");}
  void remoteNotice(String message){if(!isFinishing())toast(message);}
  void remoteCloseAll(){closeAll();}
  void remoteText(String value){if(golden&&ghome!=null){ghome.openLaunchpad(value);return;}showDrawer(value);}
  void remoteKey(int key){
    if(key==KeyEvent.KEYCODE_VOLUME_UP||key==KeyEvent.KEYCODE_VOLUME_DOWN||key==KeyEvent.KEYCODE_VOLUME_MUTE){AudioManager audio=(AudioManager)getSystemService(AUDIO_SERVICE);if(key==KeyEvent.KEYCODE_VOLUME_MUTE)audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,AudioManager.ADJUST_TOGGLE_MUTE,AudioManager.FLAG_SHOW_UI);else audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,key==KeyEvent.KEYCODE_VOLUME_UP?AudioManager.ADJUST_RAISE:AudioManager.ADJUST_LOWER,AudioManager.FLAG_SHOW_UI);return;}
    boolean arrow=key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN||key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT;if(!resumed||getCurrentFocus()==null||arrow){injectRoot(key);return;}
    if(key==KeyEvent.KEYCODE_HOME){home();return;}
    dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,key));dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,key));
  }
  /** When another app is in front, inject the key through the system input pipeline. */
  private void injectRoot(final int key){new Thread(new Runnable(){public void run(){try{java.lang.Process p=Runtime.getRuntime().exec(new String[]{"su","-c","input keyevent "+key});try{p.waitFor();}catch(InterruptedException ignored){Thread.currentThread().interrupt();}p.destroy();}catch(Throwable ignored){}}}).start();}
  private void home(){screen="home";miniPillHide();closeCalculator();if(lastPkg!=null){String lp=lastPkg;lastPkg=null;if(prefs.yes("cache_clean",true))cleanCaches(lp);}if(cast!=null)cast.close();closeOverlay();if(golden&&ghome!=null)ghome.closeOverlays();if(homeFocus!=null&&homeFocus.isAttachedToWindow())homeFocus.requestFocus();else if(golden&&ghome!=null)ghome.requestFocus();else if(dock!=null&&dock.getChildCount()>0)dock.getChildAt(0).requestFocus();}
  /** Fades the sheet away instead of yanking it - Apple-style close. */
  private void closeOverlay(){
    if(overlay==null)return;
    overlay.animate().cancel();
    if(overlay.getVisibility()!=View.VISIBLE){overlay.removeAllViews();return;}
    final int gen=++overlayGen;
    View sheet=overlay.getChildCount()>0?overlay.getChildAt(0):null;
    if(sheet!=null&&prefs.number("motion",0,0,2)!=2){
      sheet.animate().cancel();
      sheet.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f).translationY(dp(8)).setDuration(140).start();
    }
    overlay.animate().alpha(0f).setDuration(170).withEndAction(new Runnable(){public void run(){
      if(overlay!=null&&gen==overlayGen){overlay.setVisibility(View.GONE);overlay.setAlpha(1f);overlay.removeAllViews();}
    }}).start();
  }
  @Override public void onBackPressed(){if(!"home".equals(screen))home();}
  @Override protected void onNewIntent(Intent i){super.onNewIntent(i);if(hello!=null)hello.dismiss();if(i!=null&&i.getBooleanExtra("alios_cast",false))return;home();}
  private final Runnable idleCheck=new Runnable(){public void run(){
    if(!resumed){ui.postDelayed(this,5000);return;}
    if(hello!=null||gboot!=null||focus!=null||cast!=null||welcomePending()||overlay==null||overlay.getVisibility()==View.VISIBLE){ui.postDelayed(this,5000);return;}
    long idle=SystemClock.uptimeMillis()-lastInput;
    if(!ambientOn&&idle>=prefs.number("screensaver_min",1,1,30)*60000L){showAmbient();}
    ui.postDelayed(this,5000);
  }};
  private void hideOverlayForPreview(){home();lastInput=0;ui.postDelayed(new Runnable(){public void run(){showAmbient();}},400);}
  void showAmbient(){if(ambientOn||root==null)return;ambientOn=true;ambient=new AmbientView(this,true,prefs.number("motion",0,0,2)==0);root.addView(ambient,new FrameLayout.LayoutParams(-1,-1));ambient.setContentDescription("Screensaver: 12-hour clock, press any key to dismiss");ambient.setOnClickListener(new View.OnClickListener(){public void onClick(View v){hideAmbient();}});ambient.setFocusable(true);ambient.requestFocus();if(prefs.number("motion",0,0,2)!=2){ambient.setAlpha(0f);ambient.animate().alpha(1f).setDuration(650).start();}}
  private void hideAmbient(){if(!ambientOn)return;ambientOn=false;final View a=ambient;ambient=null;if(a!=null&&root!=null){if(prefs.number("motion",0,0,2)==2){root.removeView(a);}else{a.animate().alpha(0f).setDuration(380).withEndAction(new Runnable(){public void run(){if(root!=null){try{root.removeView(a);}catch(Throwable ignored){}}}}).start();}}lastInput=SystemClock.uptimeMillis();if(ghome!=null)ghome.invalidate();if(homeFocus!=null&&homeFocus.isAttachedToWindow())homeFocus.requestFocus();else if(dock!=null&&dock.getChildCount()>0)dock.getChildAt(0).requestFocus();}
  @Override public boolean dispatchKeyEvent(KeyEvent e){if(e.getAction()==KeyEvent.ACTION_DOWN){lastInput=SystemClock.uptimeMillis();if(ambientOn){hideAmbient();return true;}if(welcomePending()&&(e.getKeyCode()==KeyEvent.KEYCODE_DPAD_UP||e.getKeyCode()==KeyEvent.KEYCODE_DPAD_CENTER||e.getKeyCode()==KeyEvent.KEYCODE_ENTER)){acceptWelcome();return true;}}if(e.getAction()!=KeyEvent.ACTION_DOWN)return super.dispatchKeyEvent(e);if(hello!=null){int hk=e.getKeyCode();if(hk==KeyEvent.KEYCODE_VOLUME_UP||hk==KeyEvent.KEYCODE_VOLUME_DOWN||hk==KeyEvent.KEYCODE_VOLUME_MUTE)return super.dispatchKeyEvent(e);hello.dismiss();return true;}int k=e.getKeyCode();if(k==KeyEvent.KEYCODE_VOLUME_UP||k==KeyEvent.KEYCODE_VOLUME_DOWN||k==KeyEvent.KEYCODE_VOLUME_MUTE||k==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)return super.dispatchKeyEvent(e);if(gboot!=null){gboot.act();return true;}if(cast!=null||focus!=null||calc!=null)return super.dispatchKeyEvent(e);if(golden&&ghome!=null){if(overlay==null||overlay.getVisibility()==View.VISIBLE)return super.dispatchKeyEvent(e);if(k==KeyEvent.KEYCODE_BACK||k==KeyEvent.KEYCODE_ESCAPE){if(ghome.back())return true;return super.dispatchKeyEvent(e);}if(ghome.key(k,e))return true;return super.dispatchKeyEvent(e);}
    if(k==KeyEvent.KEYCODE_ESCAPE||k==KeyEvent.KEYCODE_BACK||k==KeyEvent.KEYCODE_DEL&&!"all apps".equals(screen)&&!"switcher".equals(screen)&&!"notes".equals(screen)){onBackPressed();return true;}
    if(k==KeyEvent.KEYCODE_DEL&&"notes".equals(screen))return super.dispatchKeyEvent(e);
    if(k==KeyEvent.KEYCODE_MENU){if(lastFocus!=null&&lastFocus.getTag() instanceof AppEntry)showAppMenu((AppEntry)lastFocus.getTag());else showQuick();return true;}
    if(k==KeyEvent.KEYCODE_F5){refreshApps();toast("Refreshing apps");return true;}
    if("switcher".equals(screen)&&lastFocus!=null&&lastFocus.getTag() instanceof AppEntry&&(k==KeyEvent.KEYCODE_FORWARD_DEL||k==KeyEvent.KEYCODE_DEL||e.isCtrlPressed()&&k==KeyEvent.KEYCODE_W)){closeOne((AppEntry)lastFocus.getTag());return true;}
    if(k==KeyEvent.KEYCODE_M&&!"all apps".equals(screen)){if(lastFocus!=null&&lastFocus.getTag() instanceof AppEntry)showAppMenu((AppEntry)lastFocus.getTag());else showQuick();return true;}
    if(k==KeyEvent.KEYCODE_Q&&!"all apps".equals(screen)){showQuick();return true;}
    if(k==KeyEvent.KEYCODE_S&&!"all apps".equals(screen)){showSwitcher();return true;}
    if(k==KeyEvent.KEYCODE_SLASH||e.isCtrlPressed()&&k==KeyEvent.KEYCODE_F){showDrawer("");return true;}
    if(k==KeyEvent.KEYCODE_A&&e.isMetaPressed()){showDrawer("");return true;}
    if(k==KeyEvent.KEYCODE_COMMA&&e.isCtrlPressed()){showSettings();return true;}
    if(k==KeyEvent.KEYCODE_W&&e.isCtrlPressed()&&e.isShiftPressed()){closeAll();return true;}
    if(k>=KeyEvent.KEYCODE_A&&k<=KeyEvent.KEYCODE_Z&&"home".equals(screen)&&!e.isAltPressed()&&!e.isCtrlPressed()&&!e.isMetaPressed()){showDrawer(String.valueOf((char)('a'+k-KeyEvent.KEYCODE_A)));return true;}
    if(k==KeyEvent.KEYCODE_ENTER||k==KeyEvent.KEYCODE_DPAD_CENTER||k==KeyEvent.KEYCODE_SPACE){View v=getCurrentFocus();if(v!=null&&!(v instanceof EditText)){v.performClick();return true;}}
    return super.dispatchKeyEvent(e);
  }
  @Override public boolean onGenericMotionEvent(MotionEvent e){if(golden&&ghome!=null&&overlay!=null&&overlay.getVisibility()!=View.VISIBLE){lastInput=SystemClock.uptimeMillis();if(ghome.motion(e))return true;}if((e.getSource()&android.view.InputDevice.SOURCE_MOUSE)!=0&&e.getAction()==MotionEvent.ACTION_BUTTON_PRESS&&e.getActionButton()==MotionEvent.BUTTON_SECONDARY){if(lastFocus!=null&&lastFocus.getTag() instanceof AppEntry)showAppMenu((AppEntry)lastFocus.getTag());else showQuick();return true;}return super.onGenericMotionEvent(e);}
  private float touchY0=-1;
  @Override public boolean onTouchEvent(MotionEvent e){if(golden&&ghome!=null&&overlay!=null&&overlay.getVisibility()!=View.VISIBLE){lastInput=SystemClock.uptimeMillis();if(ghome.motion(e))return true;return super.onTouchEvent(e);}if(!welcomePending())return super.onTouchEvent(e);if(e.getAction()==MotionEvent.ACTION_DOWN){touchY0=e.getY();return true;}if(e.getAction()==MotionEvent.ACTION_UP){if(touchY0>0&&touchY0-e.getY()>60)acceptWelcome();touchY0=-1;return true;}return true;}
  @Override protected void onResume(){super.onResume();resumed=true;if(focusTimerStore!=null)focusTimerStore.cancelAlarm();lastInput=SystemClock.uptimeMillis();if(ghome!=null)ghome.invalidate();ui.removeCallbacks(idleCheck);ui.postDelayed(idleCheck,8000);}
  @Override protected void onPause(){resumed=false;ui.removeCallbacks(idleCheck);if(ambientOn)hideAmbient();if(cast!=null){cast.releaseFrame();if(remote!=null)remote.clearCastFrame();}if(focusTimerStore!=null)focusTimerStore.scheduleIfBackgrounded();super.onPause();}
  @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==FILE_MANAGER_REQUEST&&result==RESULT_OK&&data!=null){String path=data.getStringExtra("alios_apk_path");if(path!=null)requestLocalApkInstall(new File(path));}}
  @Override protected void onDestroy(){if(receiverOn){unregisterReceiver(changes);unregisterReceiver(timeReceiver);receiverOn=false;}if(netReceiver!=null){try{unregisterReceiver(netReceiver);}catch(Throwable ignored){}netReceiver=null;}ui.removeCallbacks(remoteWatchdog);watchdogScheduled=false;if(remote!=null){remote.stop();remote=null;}if(openCode!=null&&openCode.connected()){final OpenCodeClient code=openCode;new Thread(new Runnable(){public void run(){code.disconnect();}},"AliOS OpenCode cleanup").start();}if(rootShell!=null){try{rootShell.destroy();}catch(Throwable ignored){}rootShell=null;rootOut=null;}worker.shutdownNow();if(apkInstallQueue!=null)apkInstallQueue.setListener(null);ui.removeCallbacksAndMessages(null);super.onDestroy();}
  @Override public void onLowMemory(){super.onLowMemory();for(AppEntry a:apps)a.icon=null;}

  // ---- 0.6 Golden Gate bindings (GoldenHome / GoldenBoot call these) ----
  ArrayList<AppEntry> homeApps(){return visible();}
  ArrayList<AppEntry> homeRecent(){
    ArrayList<AppEntry> out=new ArrayList<AppEntry>();
    String[] rec=prefs.text("recent","").split(",");
    for(String pkg:rec){
      AppEntry a=find(pkg);
      if(a!=null&&!out.contains(a)){out.add(a);if(out.size()==6)break;}
    }
    return out;
  }
  void homeCloseAll(){closeAll();}
  boolean remoteEnabled(){return remote!=null&&prefs.yes("remote",true);}
  boolean isDesktopBlocked(){return !resumed||ambientOn||hello!=null||gboot!=null||focus!=null||cast!=null||calc!=null||(overlay!=null&&overlay.getVisibility()==View.VISIBLE);}
  void setRemote(boolean on){
    prefs.put("remote",on);
    if(on)startRemote();
    else if(remote!=null){remote.stop();remote=null;}
    toast(on?"Phone Remote is on":"Phone Remote is off");
    if(ghome!=null)ghome.reload();
  }
  String remoteUrl(){return remote==null?null:remote.address();}
  String remotePin(){return remote==null?"----":remote.pin();}
  /** Version straight from the package, so every label stays in sync. */
  String appVersion(){
    try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
    catch(Throwable t){return "0.8";}
  }
  void openTerminal(){try{startActivity(new Intent(this,TerminalActivity.class));}catch(Throwable e){toast("Can't open Terminal");}}
  String deviceLine(){String ip=localIp();return ip==null?"AliOS "+appVersion():"IP "+ip;}
  private String localIp(){
    try{
      java.util.Enumeration<java.net.NetworkInterface> nets=java.net.NetworkInterface.getNetworkInterfaces();
      while(nets!=null&&nets.hasMoreElements()){
        java.net.NetworkInterface ni=nets.nextElement();
        if(ni.isLoopback()||!ni.isUp())continue;
        java.util.Enumeration<java.net.InetAddress> addrs=ni.getInetAddresses();
        while(addrs.hasMoreElements()){
          java.net.InetAddress a=addrs.nextElement();
          if(!a.isLoopbackAddress()&&a.getAddress().length==4)return a.getHostAddress();
        }
      }
    }catch(Throwable ignored){}
    return null;
  }
  void lockScreen(){
    if(content==null||gboot!=null)return;
    gboot=new GoldenBoot(this,prefs,new Runnable(){public void run(){ui.post(new Runnable(){public void run(){if(gboot!=null){content.removeView(gboot);gboot=null;}if(ghome!=null)ghome.requestFocus();}});}});
    content.addView(gboot,new FrameLayout.LayoutParams(-1,-1));
  }
  void replayHello(){if(root==null||hello!=null)return;startHello(false);}
  void switchHome(boolean wantGolden){
    prefs.put("golden",wantGolden);
    toast(wantGolden?"Golden Gate home":"Classic home");
    recreateHome();
  }
  void recreateHome(){ui.postDelayed(new Runnable(){public void run(){try{recreate();}catch(Throwable ignored){}}},250);}
  void volume(int dir){
    AudioManager am=(AudioManager)getSystemService(AUDIO_SERVICE);
    if(am!=null)am.adjustStreamVolume(AudioManager.STREAM_MUSIC,dir>0?AudioManager.ADJUST_RAISE:AudioManager.ADJUST_LOWER,AudioManager.FLAG_SHOW_UI);
    if(ghome!=null)ghome.invalidate();
  }
  void remoteAppsChanged(){refreshApps();}
  // ---- 0.7 additions: Focus Timer, Phone Cast, cache cleaning, wheel bridge ----
  String userName(){return prefs.text("user_name","Ali Asgar");}
  private final Runnable castWatch=new Runnable(){public void run(){try{long st=castFrameStamp();boolean fresh=st>0&&System.currentTimeMillis()-st<3000;if(!fresh)castDismissed=false;if(fresh&&cast==null&&!castDismissed){Intent b=new Intent(MainActivity.this,MainActivity.class);b.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);b.putExtra("alios_cast",true);startActivity(b);showPhoneCast();castAuto=true;}else if(castAuto&&!fresh&&cast!=null){cast.close();castAuto=false;}}catch(Throwable ignored){}ui.postDelayed(this,2000);}};
  void showFocus(){if(root==null||focus!=null)return;final FocusView f=new FocusView(this,new Runnable(){public void run(){ui.post(new Runnable(){public void run(){final FocusView old=focus;if(old==null)return;old.animate().alpha(0f).setDuration(180).withEndAction(new Runnable(){public void run(){if(focus==old){try{root.removeView(old);}catch(Throwable ignored){}focus=null;}if(golden&&ghome!=null)ghome.requestFocus();}}).start();}});}});focus=f;f.setAlpha(0f);f.setScaleX(0.99f);f.setScaleY(0.99f);root.addView(f,new FrameLayout.LayoutParams(-1,-1));if(prefs.number("motion",0,0,2)!=2)f.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).start();else f.setAlpha(1f);f.requestFocus();}
  void showCalculator(){
    if(root==null||calc!=null)return;
    calc=new CalcView(this,new Runnable(){public void run(){
      ui.post(new Runnable(){public void run(){if(calc!=null){try{root.removeView(calc);}catch(Throwable ignored){}calc=null;}if(golden&&ghome!=null)ghome.requestFocus();}});
    }});
    root.addView(calc,new FrameLayout.LayoutParams(-1,-1));
    calc.requestFocus();
  }
  private void closeCalculator(){if(calc!=null&&root!=null){try{root.removeView(calc);}catch(Throwable ignored){}calc=null;}}
  // ---- Notes: type from the phone's Keyboard tab (root input text lands here) ----
  void showNotes(){
    LinearLayout sheet=panel("Notes","Type from the phone's Keyboard tab, or use a keyboard.");
    if(sheet==null)return;
    final EditText edit=new EditText(this);
    edit.setHint("Write something\u2026");
    edit.setTextColor(WHITE);
    edit.setHintTextColor(0xff93a7c0);
    edit.setTextSize(17);
    edit.setBackground(shape(0x263f526b,14));
    edit.setPadding(dp(16),dp(12),dp(16),dp(12));
    edit.setSingleLine(true);
    edit.setShowSoftInputOnFocus(false);
    sheet.addView(edit,new LinearLayout.LayoutParams(-1,dp(58)));
    final LinearLayout list=column();
    row(sheet,"Save note",null,new Runnable(){public void run(){
      String s=edit.getText().toString().replace('\u0001',' ').trim();
      if(s.length()==0){toast("Nothing to save");return;}
      if(!notesStore.add(s)){toast("Note could not be saved. Check device storage.");return;}
      edit.setText("");
      toast("Saved on this TV");
      showNotes();
    }});
    scrollRows(sheet,list);
    final ArrayList<String> saved=notesStore.load();
    if(saved.isEmpty())row(list,"No notes yet","Saved notes stay on this TV",null);
    else{
      for(int i=saved.size()-1;i>=0;i--){
        final int index=i;
        String n=saved.get(i);
        String pv=n.length()>64?n.substring(0,63)+"\u2026":n;
        row(list,pv,"Select to delete",new Runnable(){public void run(){if(!notesStore.removeAt(index))toast("Note could not be deleted. Check device storage.");showNotes();}});
      }
    }
    edit.requestFocus();
  }
  // ---- Weather: a live reading from wttr.in, cached for instant open ----
  void showWeather(){
    LinearLayout sheet=panel("Weather","Live conditions, straight from the network.");
    if(sheet==null)return;
    final TextView big=text(prefs.text("weather_line","\u2014"),26,true);
    big.setTextColor(WHITE);
    sheet.addView(big,new LinearLayout.LayoutParams(-1,dp(64)));
    final TextView small=text("Fetching\u2026",15,false);
    small.setTextColor(sub());
    sheet.addView(small,new LinearLayout.LayoutParams(-1,dp(34)));
    row(sheet,"Refresh",null,new Runnable(){public void run(){small.setText("Fetching\u2026");fetchWeather(big,small);}});
    row(sheet,"Show on greeting card \u00B7 "+(prefs.yes("weather_card",false)?"On":"Off"),"A small line under the time",new Runnable(){public void run(){prefs.put("weather_card",!prefs.yes("weather_card",false));showWeather();}});
    fetchWeather(big,small);
  }
  private void fetchWeather(final TextView big,final TextView small){
    worker.execute(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){
      String out=null;
      try{
        java.net.HttpURLConnection c=(java.net.HttpURLConnection)new java.net.URL("http://wttr.in/?format=%l:+%C+%t").openConnection();
        c.setConnectTimeout(5000);c.setReadTimeout(6000);c.setRequestProperty("User-Agent","curl/7.0");
        java.io.InputStream in=c.getInputStream();
        java.io.ByteArrayOutputStream bo=new java.io.ByteArrayOutputStream();
        byte[] buf=new byte[512];int n;while((n=in.read(buf))>0)bo.write(buf,0,n);
        in.close();c.disconnect();
        out=new String(bo.toByteArray(),"UTF-8").trim();
      }catch(Throwable ignored){}
      final String line=(out==null||out.length()==0||out.length()>120)?null:out;
      ui.post(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){
        if(line!=null){prefs.put("weather_line",line);big.setText(line);small.setText("Updated just now");}
        else small.setText(prefs.text("weather_line","").length()==0?"No connection right now. Try again in a moment.":"Showing the last reading.");
      }});}});
    }});}});
  }
  void showPhoneCast(){if(root==null)return;if(cast!=null){miniPillHide();cast.setVisibility(View.VISIBLE);cast.bringToFront();cast.requestFocus();return;}final CastView f=new CastView(this,new Runnable(){public void run(){ui.post(new Runnable(){public void run(){final CastView old=cast;if(old==null)return;old.animate().alpha(0f).setDuration(180).withEndAction(new Runnable(){public void run(){if(cast==old){castDismissed=true;castAuto=false;try{root.removeView(old);}catch(Throwable ignored){}cast=null;}if(golden&&ghome!=null)ghome.requestFocus();}}).start();}});}});cast=f;f.setAlpha(0f);f.setScaleX(0.985f);f.setScaleY(0.985f);root.addView(f,new FrameLayout.LayoutParams(-1,-1));if(prefs.number("motion",0,0,2)!=2)f.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).start();else f.setAlpha(1f);f.requestFocus();}
  byte[] castFrameBytes(){return remote==null?null:remote.castFrame();}
  long castFrameStamp(){return remote==null?0:remote.castStamp();}
  String castPhoneState(){return remote==null?"idle":remote.castPhoneState();}
  long castPhoneStateStamp(){return remote==null?0:remote.castPhoneStateStamp();}
  String castOrientation(){return remote==null?"unknown":remote.castOrientation();}
  // ---- window controls: minimize keeps the session alive, the pill restores it ----
  private TextView miniPill;
  void minimizeFocus(){if(focus==null)return;focus.setVisibility(View.GONE);miniPillShow("Focus",new Runnable(){public void run(){if(focus!=null){focus.setVisibility(View.VISIBLE);focus.bringToFront();focus.requestFocus();}}});}
  void minimizeCast(){if(cast==null)return;cast.setVisibility(View.GONE);miniPillShow("Cast",new Runnable(){public void run(){if(cast!=null){cast.setVisibility(View.VISIBLE);cast.bringToFront();cast.requestFocus();}}});}
  void stopPhoneCast(){if(remote!=null)remote.stopCastSession();castDismissed=true;}
  private void miniPillShow(String label,final Runnable restore){
    miniPillHide();if(root==null)return;
    TextView t=text("\u25CF  "+label+"   \u00B7   Open",13,true);
    t.setTextColor(0xFFEAF2FF);t.setGravity(Gravity.CENTER);t.setLetterSpacing(.06f);
    t.setPadding(dp(20),0,dp(20),0);t.setBackground(shape(0xE61A2940,22));t.setElevation(dp(12));
    t.setOnClickListener(new View.OnClickListener(){public void onClick(View v){miniPillHide();if(restore!=null)restore.run();}});
    root.addView(t,at(-2,dp(42),Gravity.BOTTOM|Gravity.END,0,0,dp(28),dp(26)));
    miniPill=t;t.requestFocus();
  }
  private void miniPillHide(){if(miniPill!=null&&root!=null){try{root.removeView(miniPill);}catch(Throwable ignored){}}miniPill=null;}
  int accentColor(){return highlight();}
  // ---- focus history ----
  int focusStreak(){return prefs.number("focus_ist_streak",0,0,9999);}
  int focusToday(){return FocusSession.istDay(System.currentTimeMillis()).equals(prefs.text("focus_ist_day",""))?prefs.number("focus_ist_today",0,0,9999):0;}
  int focusTotal(){return prefs.number("focus_total",0,0,999999);}
  // ---- phone trackpad: a real pointer with root-injected clicks ----
  private float curX=-1,curY=-1;private View pointer;private int pointerGen=0;
  private final class Pointer extends View{
    private final Paint pp=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow=new Path();
    Pointer(){super(MainActivity.this);
      arrow.moveTo(1.2f,1.2f);arrow.lineTo(1.2f,18.8f);arrow.lineTo(5.7f,14.3f);
      arrow.lineTo(8.3f,20.9f);arrow.lineTo(11.2f,19.7f);arrow.lineTo(8.6f,13.2f);
      arrow.lineTo(14.7f,13.0f);arrow.close();}
    @Override protected void onDraw(Canvas c){
      float d=getResources().getDisplayMetrics().density;
      c.save();c.scale(d,d);
      pp.setStyle(Paint.Style.FILL);pp.setColor(0xFFFFFFFF);c.drawPath(arrow,pp);
      pp.setStyle(Paint.Style.STROKE);pp.setStrokeWidth(1.5f);pp.setColor(0x8A000000);c.drawPath(arrow,pp);
      c.restore();
    }
  }
  void mouseMove(float dx,float dy){
    if(root==null)return;
    final int w=root.getWidth(),h=root.getHeight();
    if(w<=0||h<=0)return;
    if(curX<0){curX=w*0.5f;curY=h*0.5f;}
    curX=Math.max(6,Math.min(w-6,curX+dx));
    curY=Math.max(6,Math.min(h-6,curY+dy));
    lastInput=SystemClock.uptimeMillis();
    ui.post(new Runnable(){public void run(){
      if(root==null)return;
      if(ensureSysPointer()){
        sysLp.x=Math.round(curX);sysLp.y=Math.round(curY);
        try{sysWm.updateViewLayout(sysPointer,sysLp);}catch(Throwable ignored){}
        if(sysPointer.getVisibility()!=View.VISIBLE)sysPointer.setVisibility(View.VISIBLE);
        miniPointerHide();
        final int gen=++sysPointerGen;
        ui.postDelayed(new Runnable(){public void run(){if(gen==sysPointerGen&&sysPointer!=null)sysPointer.setVisibility(View.GONE);}},6000);
        return;
      }
      if(pointer==null){pointer=new Pointer();root.addView(pointer,new FrameLayout.LayoutParams(dp(20),dp(26)));}
      pointer.setX(curX-dp(2));pointer.setY(curY-dp(2));
      pointer.bringToFront();pointer.invalidate();
      final int gen=++pointerGen;
      ui.postDelayed(new Runnable(){public void run(){if(gen==pointerGen){miniPointerHide();}}},6000);
    }});
  }
  /** A cursor window above every app, so the phone's mouse is visible in any player. */
  private boolean ensureSysPointer(){
    if(sysPointer!=null)return true;
    long now=SystemClock.uptimeMillis();
    if(now<sysNextTry)return false;
    sysNextTry=now+4000;
    try{
      if(!Settings.canDrawOverlays(this))return false;
      sysWm=(WindowManager)getSystemService(WINDOW_SERVICE);
      if(sysWm==null)return false;
      sysPointer=new Pointer();
      sysLp=new WindowManager.LayoutParams(dp(20),dp(26),WindowManager.LayoutParams.TYPE_PHONE,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT);
      sysLp.gravity=Gravity.TOP|Gravity.LEFT;
      sysLp.x=Math.round(curX<0?root.getWidth()/2f:curX);sysLp.y=Math.round(curY<0?root.getHeight()/2f:curY);
      sysWm.addView(sysPointer,sysLp);
      return true;
    }catch(Throwable e){sysPointer=null;return false;}
  }
  private void miniPointerHide(){if(pointer!=null&&root!=null){try{root.removeView(pointer);}catch(Throwable ignored){}}pointer=null;}
  void mouseClick(boolean right){
    lastInput=SystemClock.uptimeMillis();
    if(right){injectRoot(KeyEvent.KEYCODE_MENU);return;}
    final int w=root==null?1920:root.getWidth();
    final int h=root==null?1080:root.getHeight();
    final int x=(int)(curX<0?w/2f:curX),y=(int)(curY<0?h/2f:curY);
    new Thread(new Runnable(){public void run(){try{java.lang.Process p=Runtime.getRuntime().exec(new String[]{"su","-c","input tap "+x+" "+y});try{p.waitFor();}catch(InterruptedException ignored){Thread.currentThread().interrupt();}p.destroy();}catch(Throwable ignored){}}}).start();
  }
  void remoteCleanCaches(){cleanCaches("ALL");toast("Caches cleared.");}
  private void cleanCaches(final String pkg){worker.execute(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){try{ensureHelper("alios-clean.sh",CLEAN_SH);Runtime.getRuntime().exec(new String[]{"su","-c","sh /data/local/tmp/alios-clean.sh "+pkg}).waitFor();}catch(Throwable ignored){}}});}});}
  private void startWheelFix(){if(!prefs.yes("wheel_fix",true))return;worker.execute(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){try{ensureHelper("alios-wheel.sh",WHEEL_SH);rootShellRun("for p in $(pgrep -f \"[a]lios-wheel.sh\"); do kill -9 $p 2>/dev/null; done; setsid sh /data/local/tmp/alios-wheel.sh </dev/null >/dev/null 2>&1 & echo ok");}catch(Throwable ignored){}}});}});}
  private void stopWheelFix(){worker.execute(new Runnable(){public void run(){Guard.run(MainActivity.this,new Runnable(){public void run(){try{rootShellRun("for p in $(pgrep -f \"[a]lios-wheel.sh\"); do kill -9 $p 2>/dev/null; done");}catch(Throwable ignored){}}});}});}
  /** Keeps one live su session so detached helpers survive; drains its output. */
  private synchronized void rootShellRun(String cmd){
    try{
      if(rootShell==null||rootOut==null){
        rootShell=Runtime.getRuntime().exec("su");
        rootOut=rootShell.getOutputStream();
        final java.lang.Process drainTarget=rootShell;
        new Thread(new Runnable(){public void run(){try{byte[] b=new byte[4096];while(drainTarget.getInputStream().read(b)>0){} }catch(Throwable ignored){}}},"AliOS su drain").start();
      }
      rootOut.write((cmd+"\n").getBytes("UTF-8"));
      rootOut.flush();
    }catch(Throwable e){
      try{if(rootShell!=null)rootShell.destroy();}catch(Throwable ignored){}
      rootShell=null;rootOut=null;
    }
  }
  private void ensureHelper(String name,String body){try{java.io.File f=new java.io.File(getFilesDir(),name);if(!f.exists()||f.length()!=body.length()){java.io.FileOutputStream o=new java.io.FileOutputStream(f);o.write(body.getBytes("UTF-8"));o.close();}String dst="/data/local/tmp/"+name;Runtime.getRuntime().exec(new String[]{"su","-c","cp "+f.getAbsolutePath()+" "+dst+" && chmod 755 "+dst}).waitFor();}catch(Throwable ignored){}}
  private static final String CLEAN_SH="#!/system/bin/sh\nif [ \"$1\" = \"ALL\" ]; then\n  for d in /data/data/*/cache; do\n    [ -d \"$d\" ] && rm -rf \"$d\"/* \"$d\"/.[!.]* 2>/dev/null\n  done\n  sync\n  exit 0\nfi\nif [ -n \"$1\" ] && [ -d \"/data/data/$1/cache\" ]; then\n  rm -rf \"/data/data/$1/cache\"/* \"/data/data/$1/cache\"/.[!.]* \"/data/data/$1/code_cache\"/* 2>/dev/null\nfi\nexit 0\n";
  private static final String WHEEL_SH="#!/system/bin/sh\n: > /data/local/tmp/alios-wheel.log\nchmod 666 /data/local/tmp/alios-wheel.log\n: > /data/local/tmp/alios-wheel.err\nchmod 666 /data/local/tmp/alios-wheel.err\necho \"started\" >> /data/local/tmp/alios-wheel.err\nid >> /data/local/tmp/alios-wheel.err 2>&1\nls -l /dev/input/event3 >> /data/local/tmp/alios-wheel.err 2>&1\nwhile true; do\n  getevent -l /dev/input/event3 2>>/data/local/tmp/alios-wheel.err | while read -r line; do\n    case \"$line\" in\n      *REL_WHEEL*)\n        echo \"$line\" >> /data/local/tmp/alios-wheel.log\n        set -- $line\n        eval v=\\${$#}\n        case \"$v\" in\n          -*) /system/bin/input keyevent 20 ;;\n          *ffffff*) /system/bin/input keyevent 20 ;;\n          *) /system/bin/input keyevent 19 ;;\n        esac\n        ;;\n    esac\n  done\n  sleep 1\ndone\n";

  private void buildGolden(){    root=new FrameLayout(this);
    root.setBackgroundColor(0xFF070B12);
    content=new FrameLayout(this);
    root.addView(content,new FrameLayout.LayoutParams(-1,-1));
    overlay=new FrameLayout(this);
    overlay.setVisibility(View.GONE);
    root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));
    setContentView(root);
  }
  private void enterGolden(final boolean withBoot){
    if(content==null||ghome!=null||gboot!=null)return;
    prefs.put("welcomed",true);
    if(withBoot){
      gboot=new GoldenBoot(this,prefs,new Runnable(){public void run(){ui.post(new Runnable(){public void run(){if(gboot!=null){content.removeView(gboot);gboot=null;}showGoldenHome();}});}});
      content.addView(gboot,new FrameLayout.LayoutParams(-1,-1));
    }else showGoldenHome();
  }
  private void showGoldenHome(){
    if(ghome!=null)return;
    ghome=new GoldenHome(this);
    content.addView(ghome,new FrameLayout.LayoutParams(-1,-1));
    ghome.setFocusable(true);
    ghome.setFocusableInTouchMode(true);
    ghome.requestFocus();
  }
}
