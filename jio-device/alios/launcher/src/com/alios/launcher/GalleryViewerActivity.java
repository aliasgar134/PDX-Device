package com.alios.launcher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.InputStream;

/** Sampled image viewer with touch pinch/pan and remote zoom controls. */
public final class GalleryViewerActivity extends Activity {
  private final java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor();
  private Uri uri;
  private String name,mime;
  private ZoomImageView image;
  private TextView status;

  @Override public void onCreate(Bundle state){super.onCreate(state);getWindow().setFlags(1024,1024);Intent launch=getIntent();try{uri=Uri.parse(launch.getStringExtra("media_uri"));}catch(Throwable ignored){}name=launch.getStringExtra("media_name");mime=launch.getStringExtra("media_mime");build();loadImage();}
  @Override protected void onDestroy(){worker.shutdownNow();if(image!=null)image.releaseBitmap();super.onDestroy();}
  @Override protected void onLowMemory(){super.onLowMemory();if(image!=null)image.releaseBitmap();if(status!=null)status.setText("Image released to free memory. Select Reload to open it again.");}

  private void build(){LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(Color.BLACK);LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);root.addView(bar,new LinearLayout.LayoutParams(-1,62));TextView title=new TextView(this);title.setText(name==null?"Photo":name);title.setTextColor(Color.WHITE);title.setTextSize(18);title.setSingleLine(true);bar.addView(title,new LinearLayout.LayoutParams(0,-1,1));Button zoomOut=button("−");bar.addView(zoomOut,new LinearLayout.LayoutParams(78,-1));zoomOut.setOnClickListener(v->{if(image!=null)image.zoomBy(.8f);});Button zoomIn=button("＋");bar.addView(zoomIn,new LinearLayout.LayoutParams(78,-1));zoomIn.setOnClickListener(v->{if(image!=null)image.zoomBy(1.25f);});Button fit=button("Fit");bar.addView(fit,new LinearLayout.LayoutParams(80,-1));fit.setOnClickListener(v->{if(image!=null)image.fit();});Button reload=button("Reload");bar.addView(reload,new LinearLayout.LayoutParams(110,-1));reload.setOnClickListener(v->loadImage());Button share=button("Share");bar.addView(share,new LinearLayout.LayoutParams(105,-1));share.setOnClickListener(v->share());Button delete=button("Delete");bar.addView(delete,new LinearLayout.LayoutParams(105,-1));delete.setOnClickListener(v->confirmDelete());image=new ZoomImageView(this);root.addView(image,new LinearLayout.LayoutParams(-1,0,1));status=new TextView(this);status.setTextColor(0xffbec9d8);status.setGravity(Gravity.CENTER);status.setTextSize(14);root.addView(status,new LinearLayout.LayoutParams(-1,34));setContentView(root);}

  private void loadImage(){if(uri==null){status.setText("Media location is invalid.");return;}status.setText("Loading sampled image…");worker.execute(()->{Bitmap decoded=null;String error="";try{decoded=decodeSampled(uri);}catch(OutOfMemoryError e){error="Image is too large for available memory. Try another photo.";}catch(Throwable e){error="Image is missing, corrupt or inaccessible.";}final Bitmap result=decoded;final String report=error;runOnUiThread(()->{if(isFinishing()){if(result!=null)result.recycle();return;}if(result==null){status.setText(report);return;}image.setBitmap(result);status.setText("Pinch or use Zoom controls · image is sampled to screen size");});});}

  private Bitmap decodeSampled(Uri source)throws Exception{int width=getResources().getDisplayMetrics().widthPixels,height=getResources().getDisplayMetrics().heightPixels;BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;InputStream first=getContentResolver().openInputStream(source);if(first==null)throw new java.io.FileNotFoundException();try{BitmapFactory.decodeStream(first,null,bounds);}finally{first.close();}if(bounds.outWidth<1||bounds.outHeight<1)throw new Exception("Invalid image dimensions");int sample=1;while(bounds.outWidth/(sample*2)>Math.max(1,width)||bounds.outHeight/(sample*2)>Math.max(1,height))sample*=2;BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=Math.max(1,sample);options.inPreferredConfig=Bitmap.Config.ARGB_8888;InputStream second=getContentResolver().openInputStream(source);if(second==null)throw new java.io.FileNotFoundException();try{return BitmapFactory.decodeStream(second,null,options);}finally{second.close();}}
  private void share(){if(uri==null)return;try{Intent intent=new Intent(Intent.ACTION_SEND);intent.setType(mime==null?"image/*":mime);intent.putExtra(Intent.EXTRA_STREAM,uri);intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(Intent.createChooser(intent,"Share image"));}catch(Throwable e){status.setText("Image could not be shared.");}}
  private void confirmDelete(){if(uri==null)return;new AlertDialog.Builder(this).setTitle("Delete “"+(name==null?"image":name)+"”?").setMessage("This permanently deletes this image from MediaStore.").setNegativeButton("Cancel",null).setPositiveButton("Delete",(d,w)->worker.execute(()->{String result;try{int count=getContentResolver().delete(uri,null,null);result=count>0?"Image deleted.":"Image could not be deleted; check write permission.";}catch(Throwable e){result="Image could not be deleted; check write permission.";}final String report=result;runOnUiThread(()->{status.setText(report);if(report.startsWith("Image deleted"))finish();});})).show();}
  private Button button(String text){Button b=new Button(this);b.setText(text);b.setTextSize(14);b.setFocusable(true);return b;}

  private static final class ZoomImageView extends ImageView {
    private final Matrix matrix=new Matrix();
    private final ScaleGestureDetector detector;
    private Bitmap bitmap;
    private float scale=1f,minScale=1f,maxScale=8f,lastX,lastY;
    ZoomImageView(Activity context){super(context);setScaleType(ScaleType.MATRIX);setBackgroundColor(Color.BLACK);detector=new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener(){@Override public boolean onScale(ScaleGestureDetector detector){float factor=detector.getScaleFactor(),next=Math.max(minScale,Math.min(maxScale,scale*factor));factor=next/scale;scale=next;matrix.postScale(factor,factor,detector.getFocusX(),detector.getFocusY());setImageMatrix(matrix);return true;}});}
    void setBitmap(Bitmap next){if(bitmap!=null&&bitmap!=next&&!bitmap.isRecycled())bitmap.recycle();bitmap=next;setImageBitmap(next);post(new Runnable(){public void run(){fit();}});}
    void fit(){if(bitmap==null||getWidth()<=0||getHeight()<=0)return;float w=getWidth(),h=getHeight();minScale=Math.min(w/bitmap.getWidth(),h/bitmap.getHeight());if(minScale<=0)minScale=1f;maxScale=minScale*8f;scale=minScale;matrix.reset();matrix.setScale(scale,scale);matrix.postTranslate((w-bitmap.getWidth()*scale)/2f,(h-bitmap.getHeight()*scale)/2f);setImageMatrix(matrix);}
    void zoomBy(float factor){if(bitmap==null)return;float next=Math.max(minScale,Math.min(maxScale,scale*factor));float applied=next/scale;scale=next;matrix.postScale(applied,applied,getWidth()/2f,getHeight()/2f);setImageMatrix(matrix);}
    void releaseBitmap(){Bitmap old=bitmap;bitmap=null;setImageDrawable(null);matrix.reset();if(old!=null&&!old.isRecycled())old.recycle();}
    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){super.onSizeChanged(w,h,oldw,oldh);if(bitmap!=null)fit();}
    @Override public boolean onTouchEvent(android.view.MotionEvent event){detector.onTouchEvent(event);int action=event.getActionMasked();if(action==android.view.MotionEvent.ACTION_DOWN){lastX=event.getX();lastY=event.getY();return true;}if(action==android.view.MotionEvent.ACTION_MOVE&&!detector.isInProgress()&&event.getPointerCount()==1){float x=event.getX(),y=event.getY();matrix.postTranslate(x-lastX,y-lastY);lastX=x;lastY=y;setImageMatrix(matrix);return true;}if(action==android.view.MotionEvent.ACTION_UP){performClick();return true;}return true;}
    @Override public boolean performClick(){super.performClick();return true;}
  }
}
