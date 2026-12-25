package br.recovery;

import ai.onnxruntime.*;
import java.nio.FloatBuffer;
import java.util.*;
import java.util.concurrent.CancellationException;

public final class Engine {
    public interface Host {
        String path(String name) throws Exception;
        void progress(String label,int percent);
    }
    public static final class Face {
        public float x,y,w,h,score;
        public boolean on=true;
        public Face(float cx,float cy,float width,float height,float prob){
            x=cx;y=cy;w=width;h=height;score=prob;
        }
        float size(){return Math.max(w,h);}
        float dist(float a,float b){
            float u=(a-x)/w,v=(b-y)/h;
            return u*u+v*v;
        }
    }
    public static final class Settings {
        public float detail=.78f,color=.80f,blur=.22f;
        public boolean naf=true,sr=true,lock=false;
    }
    final int w,h;
    final Host host;
    final int[] original;
    public final ArrayList<Face> faces=new ArrayList<>();
    float[] segmentation;
    public float coverage;
    public int nafCount,srCount;
    public Engine(int[] argb,int width,int height,Host host){
        this.host=host;w=width;h=height;original=argb;
        if(w<8||h<8||w*h!=argb.length)throw new IllegalArgumentException("Imagem incompatível");
    }
    static float clip(float x,float low,float high){return Math.min(high,Math.max(low,x));}
    static float ease(float x){x=clip(x,0,1);return x*x*(3-2*x);}
    static int rgb(float r,float g,float b){
        return 0xff000000|Math.round(clip(r,0,255))<<16|Math.round(clip(g,0,255))<<8|Math.round(clip(b,0,255));
    }
    static float lum(int p){return .2126f*((p>>16)&255)+.7152f*((p>>8)&255)+.0722f*(p&255);}
    static float sample(float[] field,int len,float x,float y){
        x=clip(x,0,len-1.001f);y=clip(y,0,len-1.001f);
        int x0=(int)x,y0=(int)y,i=y0*len+x0;float a=x-x0,b=y-y0;
        return (1-b)*(field[i]*(1-a)+field[i+1]*a)+b*(field[i+len]*(1-a)+field[i+len+1]*a);
    }
    static int blend(int a,int b,float q){
        if(q>=1)return b;if(q<=0)return a;
        return rgb(((a>>16)&255)*(1-q)+((b>>16)&255)*q,((a>>8)&255)*(1-q)+((b>>8)&255)*q,(a&255)*(1-q)+(b&255)*q);
    }
    static void check(){if(Thread.currentThread().isInterrupted())throw new CancellationException();}
    void say(String s,int n){check();host.progress(s,n);}
    static final class Net implements AutoCloseable {
        final OrtEnvironment env=OrtEnvironment.getEnvironment();
        final OrtSession session;
        Net(String path)throws Exception{
            try(OrtSession.SessionOptions op=new OrtSession.SessionOptions()){
                op.setIntraOpNumThreads(3);op.setInterOpNumThreads(1);
                op.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT);
                op.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR);
                session=env.createSession(path,op);
            }
        }
        Map<String,float[]> run(float[] data,int n)throws Exception{
            check();
            try(OnnxTensor x=OnnxTensor.createTensor(env,FloatBuffer.wrap(data),new long[]{1,3,n,n});
                OrtSession.Result r=session.run(Collections.singletonMap(session.getInputNames().iterator().next(),x))){
                Map<String,float[]> out=new LinkedHashMap<>();
                for(Map.Entry<String,OnnxValue> e:r){
                    FloatBuffer buf=((OnnxTensor)e.getValue()).getFloatBuffer();
                    float[] vals=new float[buf.remaining()];buf.get(vals);
                    for(float v:vals)if(!Float.isFinite(v))throw new IllegalStateException("Inferência inválida");
                    out.put(e.getKey(),vals);
                }
                check();return out;
            }
        }
        public void close()throws OrtException{session.close();}
    }
    // mode 0: RGB [0,1], 1: RGB [-1,1], 2: BGR byte range, letterboxed.
    float[] input(int n,float left,float top,float width,float height,int mode){
        int plane=n*n;float[] a=new float[3*plane];
        for(int y=0;y<n;y++)for(int x=0;x<n;x++){
            float u=left+(x+.5f)*width/n-.5f,v=top+(y+.5f)*height/n-.5f;
            if(mode==2&&(u<-.5||v<-.5||u>=w-.5||v>=h-.5))continue;
            u=clip(u,0,w-1.001f);v=clip(v,0,h-1.001f);
            int i=(int)v*w+(int)u,j=y*n+x;u-=(int)u;v-=(int)v;
            int p=blend(blend(original[i],original[i+1],u),blend(original[i+w],original[i+w+1],u),v);
            for(int c=0;c<3;c++){
                int k=(p>>(8*(mode==2?c:2-c)))&255;
                a[j+c*plane]=mode==2?k:mode==1?k/127.5f-1:k/255f;
            }
        }
        return a;
    }
    public void analyze()throws Exception{
        say("Separando pessoas e fundo",15);
        try(Net seg=new Net(host.path("seg"))){
            float[] mask=seg.run(input(192,0,0,w,h,1),192).values().iterator().next();
            segmentation=Arrays.copyOfRange(mask,192*192,2*192*192);
            coverage=0;for(float m:segmentation)coverage+=m/segmentation.length;
        }
        say("Localizando rostos",62);
        faces.clear();
        float side=Math.max(w,h),left=(w-side)/2,top=(h-side)/2,scale=side/640;
        ArrayList<Face> candidates=new ArrayList<>();
        try(Net face=new Net(host.path("face"))){
            Map<String,float[]> m=face.run(input(640,left,top,side,side,2),640);
            for(int k:new int[]{8,16,32}){
                float[] box=m.get("bbox_"+k),cls=m.get("cls_"+k),obj=m.get("obj_"+k);
                for(int i=0;i<cls.length;i++){
                    float score=(float)Math.sqrt(clip(cls[i],0,1)*clip(obj[i],0,1));
                    if(score<.62f)continue;
                    float cx=(i%(640/k)+box[4*i])*k*scale+left,cy=(i/(640/k)+box[4*i+1])*k*scale+top;
                    float fw=(float)Math.exp(box[4*i+2])*k*scale,fh=(float)Math.exp(box[4*i+3])*k*scale;
                    if(cx>=0&&cx<w&&cy>=0&&cy<h&&fw>12&&fw<side&&fh<side)candidates.add(new Face(cx,cy,fw,fh,score));
                }
            }
        }
        candidates.sort((a,b)->Float.compare(b.score,a.score));
        for(Face f:candidates){
            boolean dup=false;for(Face g:faces)if(g.dist(f.x,f.y)<.22f||f.dist(g.x,g.y)<.22f)dup=true;
            if(!dup)faces.add(f);
        }
        faces.sort((a,b)->Float.compare(b.size(),a.size()));
        while(faces.size()>24)faces.remove(faces.size()-1);
        for(int i=0;i<faces.size();i++)faces.get(i).on=i<8&&faces.get(i).size()>=faces.get(0).size()*.34f;
        // A second, closer pass recovers small bodies missed in group photographs.
        try(Net seg=new Net(host.path("seg"))){
            int count=0;
            for(Face f:faces){
                if(!f.on||f.size()>.23f*side)continue;
                say("Refinando o recorte "+(++count),72+count*3);
                float width=Math.min(w,4.8f*f.size()),height=Math.min(h,8f*f.size());
                float x0=clip(f.x-width/2,0,w-width),y0=clip(f.y-1.6f*f.size(),0,h-height);
                float[] local=seg.run(input(192,x0,y0,width,height,1),192).values().iterator().next();
                float[] field=Arrays.copyOfRange(local,192*192,2*192*192);
                for(int j=0;j<192*192;j++){
                    float x=((j%192+.5f)*w/192-x0)/width, y=((j/192+.5f)*h/192-y0)/height;
                    float edge=Math.min(Math.min(x,1-x),Math.min(y,1-y));
                    if(edge<=0)continue;
                    float alpha=sample(field,192,x*192-.5f,y*192-.5f)*ease(edge*10);
                    segmentation[j]=Math.max(segmentation[j],alpha);
                }
            }
        }
        coverage=0;for(float v:segmentation)coverage+=v/segmentation.length;
        say("Análise concluída",100);
    }
    float person(int x,int y){
        return ease((sample(segmentation,192,(x+.5f)*192/w-.5f,(y+.5f)*192/h-.5f)-.16f)/.60f);
    }
    // The mask expands smoothly around each selected head, including hair.
    float head(Face f,float x,float y){
        float u=(x-f.x)/f.w,v=(y-f.y+.10f*f.h)/f.h;
        return 1-ease((u*u*1.2f+v*v-.32f)/.34f);
    }
    void headMask(byte[] mask,Face f){
        for(int y=Math.max(0,(int)(f.y-f.h));y<Math.min(h,f.y+f.h);y++)
            for(int x=Math.max(0,(int)(f.x-f.w));x<Math.min(w,f.x+f.w);x++){
                int i=y*w+x;mask[i]=(byte)Math.max(mask[i]&255,Math.round(255*head(f,x,y)));
            }
    }
    // Weighted, separable blur. Exclude the foreground when estimating background colours.
    static void box(float[] src,float[] dst,int width,int height,int radius){
        for(int y=0;y<height;y++){
            int off=y*width;float sum=0;
            for(int x=-radius;x<width;x++){
                if(x+radius<width)sum+=src[off+x+radius];
                if(x>radius)sum-=src[off+x-radius-1];
                if(x>=0)dst[x*height+y]=sum/(2*radius+1);
            }
        }
    }
    void background(int[] out,byte[] heads,float amount){
        if(amount<=0||coverage<.004f||coverage>.995f)return;
        int step=Math.max(1,Math.max(w,h)/850);
        int gw=(w+step-1)/step,gh=(h+step-1)/step;
        int radius=Math.max(1,Math.round(Math.max(gw,gh)*.010f*amount));
        float[][] t=new float[4][gw*gh];
        float[] tmp=new float[gw*gh];
        for(int y=0;y<h;y++){
            if((y&63)==0)check();
            for(int x=0;x<w;x++){
                int i=y*w+x,j=y/step*gw+x/step,c=original[i];
                float a=1-Math.max(person(x,y),(heads[i]&255)/255f);
                t[0][j]+=a;t[1][j]+=a*((c>>16)&255);t[2][j]+=a*((c>>8)&255);t[3][j]+=a*(c&255);
            }
        }
        for(float[] channel:t)for(int p=0;p<2;p++){
            box(channel,tmp,gw,gh,radius);box(tmp,channel,gh,gw,radius);
        }
        for(int y=0;y<h;y++){
            if((y&63)==0)check();
            for(int x=0;x<w;x++){
                int i=y*w+x;
                float a=1-Math.max(person(x,y),(heads[i]&255)/255f);
                if(a<=0)continue;
                float u=clip((x+.5f)/step-.5f,0,gw-1.001f),v=clip((y+.5f)/step-.5f,0,gh-1.001f);
                int j=(int)v*gw+(int)u;u-=(int)u;v-=(int)v;
                float wt=interp(t[0],j,gw,u,v);
                if(wt<.001f)continue;
                int c=rgb(interp(t[1],j,gw,u,v)/wt,interp(t[2],j,gw,u,v)/wt,interp(t[3],j,gw,u,v)/wt);
                out[i]=blend(original[i],c,a*ease(amount*5));
            }
        }
    }
    static float interp(float[] p,int j,int stride,float a,float b){
        return (1-b)*(p[j]*(1-a)+p[j+1]*a)+b*(p[j+stride]*(1-a)+p[j+stride+1]*a);
    }
    // Estimate colored light from a face, applying correction only where
    // the same cast is present on a person. Preserve dark hair and saturated lights.
    float cast(Face f){
        float sum=0;int num=0;
        for(int a=-8;a<=8;a++)for(int b=-8;b<=8;b++){
            int x=(int)(f.x+f.w*a/25),y=(int)(f.y+f.h*b/25);
            if(x<0||x>=w||y<0||y>=h)continue;
            int p=original[y*w+x];float r=(p>>16)&255,g=(p>>8)&255,bl=p&255;
            if(r>g&&g>28&&r<251){sum+=bl-g;num++;}
        }
        return num<15?0: ease((sum/num+2)/36f);
    }
    void color(int[] out,byte[] heads,List<Face> selected,float amount){
        if(amount<=0)return;
        float cast=0;for(Face f:selected)cast=Math.max(cast,cast(f));
        for(int y=0;y<h;y++){
            if((y&63)==0)check();
            for(int x=0;x<w;x++){
                int i=y*w+x,c=out[i];float r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                float subject=Math.max((heads[i]&255)/255f,person(x,y));
                if(subject==0)continue;
                float skin=ease((r-g+18)/42)*ease((r-b+105)/96)*ease((g-10)/55);
                float q=amount*subject*skin;
                float tint=ease((b-g+30)/42)*(.18f+.82f*cast);
                float lift=13*ease((185-lum(c))/130);
                float excess=Math.max(0,b-g+10)*tint;
                float pink=cast*ease((r-g-18)/60)*ease((b-g+28)/42);
                float rr=r+q*(lift-.11f*excess+6*cast*ease((b-r)/30));
                float gg=g+q*(lift+.44f*excess+21*pink);
                float bb=b+q*(lift-.57f*excess+7*pink);
                // Compress chroma shifts under strong pink illumination. Keep
                // the original pixel's lightness variation and dark features.
                float strength=amount*subject*cast*ease((g-13)/73)*ease((r-g+24)/47)
                              *ease((b-g+32)/53)*ease((r-b+109)/93);
                float y0=.2126f*rr+.7152f*gg+.0722f*bb;
                float warmth=clip(14+.19f*(r-g),10,34)*ease((247-y0)/68);
                float mix=.82f*strength;
                out[i]=rgb(rr+mix*(y0+warmth-rr),gg+mix*(y0-.21f*warmth-gg),bb+mix*(y0-.87f*warmth-bb));
            }
        }
    }
    // Predict on compact square crops. Only use the bounded change in luminance.
    void enhance(int[] out,Face f,Net net,boolean sr,float amount)throws Exception{
        int n=sr?144:192, k=sr?4:1, size=n*k;
        float side=Math.max(48,f.size()*1.86f),left=f.x-side/2,top=f.y-side*.56f;
        float[] input=input(n,left,top,side,side,0);
        float[] y=net.run(input,n).values().iterator().next();
        int plane=size*size;
        if(y.length!=3*plane)throw new IllegalStateException("Saída inesperada");
        float[] residual=new float[plane];
        for(int i=0;i<plane;i++){
            int j=(i/size/k)*n+(i%size)/k;
            residual[i]=255*(.2126f*(y[i]-input[j])+.7152f*(y[i+plane]-input[j+n*n])+.0722f*(y[i+2*plane]-input[j+2*n*n]));
        }
        // PixelShuffle has a nearest-neighbour skip. Reconstruct the SR signal
        // relative to a bilinear base to avoid introducing 4x4 steps.
        if(sr){
            float[] base=new float[n*n];
            for(int i=0;i<base.length;i++)base[i]=255*(.2126f*input[i]+.7152f*input[i+n*n]+.0722f*input[i+2*n*n]);
            for(int i=0;i<plane;i++){
                int x=i%size,v=i/size;
                residual[i]+=base[v/k*n+x/k]-sample(base,n,(x+.5f)/k-.5f,(v+.5f)/k-.5f);
            }
        }
        for(int v=Math.max(1,(int)top);v<Math.min(h-1,top+side);v++)
            for(int u=Math.max(1,(int)left);u<Math.min(w-1,left+side);u++){
                float mask=head(f,u,v);if(mask==0)continue;
                int i=v*w+u;
                float pred=sample(residual,size,(u+.5f-left)*size/side-.5f,(v+.5f-top)*size/side-.5f);
                float l=lum(original[i]);
                float edge=l-(lum(original[i-1])+lum(original[i+1])+lum(original[i-w])+lum(original[i+w]))*.25f;
                float limit=sr?12:10;
                float delta=clip(pred*(sr?.57f:.71f),-limit,limit);
                if(delta*edge<0)delta*=.36f;
                out[i]=shift(out[i],amount*mask*delta);
            }
    }
    static int shift(int p,float delta){
        int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
        int q=Math.round(clip(delta,-Math.min(r,Math.min(g,b)),255-Math.max(r,Math.max(g,b))));
        return rgb(r+q,g+q,b+q);
    }
    public int[] render(Settings s)throws Exception{
        if(segmentation==null)throw new IllegalStateException("Abra a foto novamente");
        nafCount=srCount=0;
        ArrayList<Face> selected=new ArrayList<>();
        byte[] heads=new byte[w*h];
        for(Face f:faces)if(f.on){selected.add(f);headMask(heads,f);}
        say("Desfocando o fundo",6);
        int[] out=original.clone();
        background(out,heads,s.blur);
        say("Corrigindo a luz na pele",18);
        color(out,heads,selected,s.color);
        if(!s.lock&&s.detail>0&&!selected.isEmpty()){
            for(int pass=0;pass<2;pass++){
                boolean sr=pass==1;
                if(sr?!s.sr:!s.naf)continue;
                String name=sr?"Real-ESRGAN":"NAFNet";
                say("Carregando "+name,25+pass*34);
                try(Net net=new Net(host.path(sr?"sr":"naf"))){
                    int index=0;
                    for(Face f:selected){
                        say(name+"  ·  "+(index+1)+" de "+selected.size(),26+pass*34+index*32/selected.size());
                        enhance(out,f,net,sr,s.detail);index++;
                        if(sr)srCount++;else nafCount++;
                    }
                }
            }
        }
        say("Finalizando os contornos",94);
        int rad=Math.max(1,Math.min(4,Math.max(w,h)/1100));
        for(int y=0;y<h;y++){
            if((y&127)==0)check();
            for(int x=0;x<w;x++){
                int i=y*w+x;
                float face=(heads[i]&255)/255f;
                if(s.lock&&face>0)out[i]=blend(out[i],original[i],ease(face*1.8f));
                if(s.detail<=0||x<rad||x>=w-rad||y<rad||y>=h-rad)continue;
                float subject=Math.max(face,person(x,y));
                if(s.lock)subject*=1-ease(face*1.8f);
                if(subject<.01f)continue;
                float a=lum(original[i-rad]),b=lum(original[i+rad]),c=lum(original[i-w*rad]),d=lum(original[i+w*rad]);
                float edge=lum(original[i])-.25f*(a+b+c+d);
                float signal=ease((Math.abs(a-b)+Math.abs(c-d)-5)/28);
                out[i]=shift(out[i],clip(edge*.72f,-11,11)*s.detail*subject*signal);
            }
        }
        say("Pronto",100);
        return out;
    }
}
