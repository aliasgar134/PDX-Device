import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.File;
public class Artwork {
  static void make(String name,int w,int h) throws Exception {
    BufferedImage im=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
    Graphics2D g=im.createGraphics(); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
    g.setPaint(new GradientPaint(0,0,new Color(20,38,67),w,h,new Color(7,12,24)));g.fillRect(0,0,w,h);
    g.setPaint(new RadialGradientPaint(w*.73f,h*.63f,w*.65f,new float[]{0,1},new Color[]{new Color(77,114,169,128),new Color(77,114,169,0)}));g.fillRect(0,0,w,h);
    int size=Math.min(w,h); int cx=w/2,cy=h/2;
    g.setStroke(new BasicStroke(Math.max(2,size*.012f),BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
    g.setColor(new Color(236,243,255));
    Path2D p=new Path2D.Double(); p.moveTo(cx-size*.27,cy+size*.20);p.lineTo(cx-size*.06,cy-size*.25);p.lineTo(cx+size*.16,cy+size*.20);p.moveTo(cx-size*.19,cy+size*.04);p.lineTo(cx+size*.08,cy+size*.04);p.moveTo(cx+size*.27,cy-size*.25);p.lineTo(cx+size*.27,cy+size*.20);g.draw(p);
    g.dispose();ImageIO.write(im,"png",new File("android/res/drawable/"+name+".png"));
  }
  public static void main(String[] args) throws Exception {make("icon",192,192);make("banner",320,180);}
}
