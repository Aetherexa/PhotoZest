import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import javax.imageio.ImageIO;
public class ZipCompressionCheck {
    static class Counter extends OutputStream {
        long size;
        public void write(int v) {size++;}
        public void write(byte[] data, int offset,int length){size+=length;}
    }
    static long[] run(List<byte[]> photos,int level)throws Exception {
        Counter dest=new Counter();
        long start=System.nanoTime();
        try(ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(dest,65536))){
            for(int i=0;i<photos.size();i++){
                zip.setLevel(level);
                zip.putNextEntry(new ZipEntry("photo-"+i+".jpg"));
                byte[] b=photos.get(i);
                for(int at=0;at<b.length;at+=65536)zip.write(b,at,Math.min(65536,b.length-at));
                zip.closeEntry();
            }
        }
        return new long[]{System.nanoTime()-start,dest.size};
    }
    public static void main(String[] args)throws Exception{
        Random r=new Random(2026);
        List<byte[]> photos=new ArrayList<>();
        for(int i=0;i<20;i++){
            BufferedImage image=new BufferedImage(1920,1440,BufferedImage.TYPE_INT_RGB);
            for(int y=0;y<1440;y++)for(int x=0;x<1920;x++){
                int texture=r.nextInt(61)-30;
                int red=Math.max(0,Math.min(255, (x*223/1920)+texture));
                int green=Math.max(0,Math.min(255, (y*220/1440)+texture));
                int blue=Math.max(0,Math.min(255, ((x+y+i*300)%250)+texture));
                image.setRGB(x,y,(red<<16)|(green<<8)|blue);
            }
            ByteArrayOutputStream b=new ByteArrayOutputStream();
            ImageIO.write(image,"jpg",b);
            photos.add(b.toByteArray());
        }
        run(photos,1);run(photos,0);
        long[] old=new long[5],next=new long[5];long a=0,b=0;
        for(int i=0;i<5;i++){long[] p=run(photos,1),q=run(photos,0); old[i]=p[0];next[i]=q[0];a=p[1];b=q[1];}
        Arrays.sort(old);Arrays.sort(next);
        System.out.printf(Locale.ROOT,"%d synthetic 1920x1440 JPEGs, %.1f MB original bytes; median ZIP deflate level 1 %.1f ms, level 0 %.1f ms; archive size %.1f vs %.1f MB (%+.1f%%)%n",photos.size(),photos.stream().mapToLong(p->p.length).sum()/1e6,old[2]/1e6,next[2]/1e6,a/1e6,b/1e6,100.0*(b-a)/a);
    }
}
