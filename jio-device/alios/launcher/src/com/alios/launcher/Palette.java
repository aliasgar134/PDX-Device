package com.alios.launcher;
import android.graphics.Color;
final class Palette {
 static final String[] NAMES={"Midnight","Graphite","Ocean","Sunset","Aurora","Forest","Rose","Light","Auto"};
 static final int[] TOP={0xff162b49,0xff292d35,0xff103b54,0xff583243,0xff263b53,0xff1d403b,0xff573d51,0xffd9e4ed};
 static final int[] BOTTOM={0xff080d19,0xff111319,0xff071c2a,0xff241520,0xff101826,0xff0a201f,0xff221622,0xffa8bbc9};
 static final int[] ACCENTS={0xff9dc3ff,0xff81ded4,0xffa0dcb1,0xffffd28b,0xffffb68b,0xffff9e9e,0xfff6a7d2,0xffc4adff};
 static final String[] ACCENT_NAMES={"Blue","Teal","Green","Amber","Orange","Red","Pink","Violet"};
 static int resolved(int theme){if(theme!=8)return theme;int h=java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);return h>=7&&h<19?7:0;}
 static int text(int theme){return resolved(theme)==7?0xff142439:0xffedf3ff;}
 static int secondary(int theme){return resolved(theme)==7?0xff41556b:0xffaab8cc;}
 static int accent(int theme,int index){return resolved(theme)==7?0xff225a91:ACCENTS[index];}
 static double luminance(int color){double[] a={Color.red(color)/255.0,Color.green(color)/255.0,Color.blue(color)/255.0};double s=0;double[] weights={.2126,.7152,.0722};for(int i=0;i<3;i++){a[i]=a[i]<=.04045?a[i]/12.92:Math.pow((a[i]+.055)/1.055,2.4);s+=a[i]*weights[i];}return s;}
 static double contrast(int a,int b){double x=luminance(a),y=luminance(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05);}
}
