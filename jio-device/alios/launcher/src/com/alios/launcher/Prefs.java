package com.alios.launcher;
import android.content.Context;
import android.content.SharedPreferences;
final class Prefs {
  final SharedPreferences p;
  Prefs(Context c) { p=c.getSharedPreferences("alios_prefs",0); }
  int number(String key,int fallback,int min,int max){ int v;try{v=p.getInt(key,fallback);}catch(Exception e){return fallback;}return v>=min&&v<=max?v:fallback; }
  boolean yes(String key,boolean fallback){try{return p.getBoolean(key,fallback);}catch(Exception e){return fallback;}}
  String text(String key,String fallback){try{String s=p.getString(key,fallback);return s==null?fallback:s;}catch(Exception e){return fallback;}}
  void put(String key,int v){p.edit().putInt(key,v).apply();}
  void put(String key,boolean v){p.edit().putBoolean(key,v).apply();}
  void put(String key,String v){p.edit().putString(key,v).apply();}
}
