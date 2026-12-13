package com.alios.launcher;
import android.content.Context;
final class Guard {
 static void run(Context c,Runnable r){try{r.run();}catch(Throwable e){try{new Prefs(c).put("last_error",e.toString());android.util.Log.e("AliOS","Handled error",e);}catch(Throwable ignored){}}}
}
