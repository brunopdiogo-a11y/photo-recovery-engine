package br.recovery;
import java.io.*;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
class Test {
 public static void main(String[] files)throws Exception{
 for(String file:files){
 BufferedImage img=ImageIO.read(new File(file));int w=img.getWidth(),h=img.getHeight();
 int[] a=img.getRGB(0,0,w,h,null,0,w);
 Engine e=new Engine(a,w,h,new Engine.Host(){
 public String path(String name){return "models/"+name+".onnx";}
 public void progress(String l,int p){System.out.println(p+" "+l);}
 });
 e.analyze();System.out.println("mask "+e.coverage);
 for(Engine.Face f:e.faces)System.out.printf("%d %d %.2f %d %.2f %b%n",(int)f.x,(int)f.y,f.score,(int)f.size(),e.cast(f),f.on);
 Engine.Settings opt=new Engine.Settings();
 int[] out=e.render(opt);
 if(e.nafCount==0||e.srCount!=e.nafCount)throw new AssertionError();
 img.setRGB(0,0,w,h,out,0,w);ImageIO.write(img,"png",new File(file+".test.png"));
 opt.lock=true;int[] protectedImage=e.render(opt);
 for(Engine.Face f:e.faces)if(f.on){int i=w*(int)f.y+(int)f.x;if(protectedImage[i]!=a[i])throw new AssertionError();}
 opt.blur=opt.detail=opt.color=0;
 if(!java.util.Arrays.equals(a,e.render(opt)))throw new AssertionError();
 System.out.println("OK");
 }}
}
