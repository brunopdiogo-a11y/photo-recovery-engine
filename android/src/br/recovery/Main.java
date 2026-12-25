package br.recovery;
import android.app.Activity;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.CancellationException;

public final class Main extends Activity implements Engine.Host {
    static final int BG=0xff0e1419,PANEL=0xff182229,INK=0xfff3f7f8,SUB=0xffa7b8c0,MINT=0xff8ce3ca;
    LinearLayout page, controls;
    ScrollView scroll;
    Preview preview;
    Button open,process,save,compare,zoom,stop,review;
    TextView status,caption,sourceInfo;
    SeekBar sharp,color,blur;
    Switch naf,sr,lock;
    ProgressBar progress;
    Engine engine;
    Bitmap source,result;
    Thread worker;
    boolean busy,showOriginal,mark;
    int focus=-1;
    volatile boolean closed;
    int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    LinearLayout group(int direction){
        LinearLayout v=new LinearLayout(this);v.setOrientation(direction);v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    GradientDrawable bg(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    void add(LinearLayout parent,View v,int height,int margin){
        boolean row=parent.getOrientation()==LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(row?0:-1,height<0?height:dp(height),row?1:0);
        lp.topMargin=dp(margin);if(row&&parent.getChildCount()>0)lp.leftMargin=dp(8);
        parent.addView(v,lp);
    }
    TextView text(String s,int size,int color){
        TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(size);
        t.setLineSpacing(dp(2),1);return t;
    }
    Button button(String s,boolean primary,View.OnClickListener fn){
        Button b=new Button(this);b.setAllCaps(false);b.setText(s);b.setTextSize(14);b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary?BG:INK);b.setBackground(bg(primary?MINT:0xff25333e,13));
        b.setPadding(dp(5),0,dp(5),0);b.setOnClickListener(fn);return b;
    }
    SeekBar slider(String title,int initial){
        TextView t=text(title+"    "+initial+"%",15,INK);add(controls,t,-2,12);
        SeekBar bar=new SeekBar(this);bar.setMax(100);bar.setProgress(initial);bar.setContentDescription(title);
        bar.setProgressTintList(ColorStateList.valueOf(MINT));bar.setThumbTintList(ColorStateList.valueOf(MINT));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int n,boolean user){t.setText(title+"    "+n+"%");if(user)changed();}
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        });add(controls,bar,38,0);return bar;
    }
    Switch toggle(String label,boolean enabled){
        Switch s=new Switch(this);s.setText(label);s.setTextColor(INK);s.setTextSize(14);s.setChecked(enabled);
        s.setOnCheckedChangeListener((b,v)->changed());add(controls,s,48,0);return s;
    }
    public void onCreate(Bundle state){
        super.onCreate(state);
        scroll=new ScrollView(this);scroll.setBackgroundColor(BG);
        if(Build.VERSION.SDK_INT>=35)scroll.setOnApplyWindowInsetsListener((v,in)->{
            Insets pad=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(pad.left,pad.top,pad.right,pad.bottom);return in;
        });
        page=group(LinearLayout.VERTICAL);page.setPadding(dp(16),dp(20),dp(16),dp(34));scroll.addView(page);
        TextView title=text("Image Recovery",26,INK);title.setTypeface(Typeface.DEFAULT_BOLD);add(page,title,-2,0);
        add(page,text("RETRATOS   /   5.0 BETA     •     OFFLINE",11,MINT),-2,2);
        open=button("Escolher fotografia",true,v->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),17));
        add(page,open,50,18);
        sourceInfo=text("A foto fica no aparelho. A original é preservada.",13,SUB);add(page,sourceInfo,-2,9);
        preview=new Preview();preview.setBackground(bg(PANEL,16));add(page,preview,220,12);
        caption=text("Escolha uma foto para localizar rostos e separar o fundo.",14,SUB);add(page,caption,-2,9);
        LinearLayout nav=group(LinearLayout.HORIZONTAL);add(page,nav,-2,8);
        review=button("Rostos",false,v->{mark=!mark;focus=-1;showOriginal=true;refresh();});
        zoom=button("Ampliar",false,v->{mark=false;focus++;if(focus>=engine.faces.size())focus=-1;showOriginal=result==null;refresh();});
        compare=button("Original",false,v->{mark=false;showOriginal=!showOriginal;refresh();});
        for(Button b:new Button[]{review,zoom,compare})add(nav,b,44,0);
        status=text("",14,MINT);add(page,status,-2,12);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setProgressTintList(ColorStateList.valueOf(MINT));add(page,progress,8,6);
        stop=button("Cancelar",false,v->{if(worker!=null){worker.interrupt();status.setText("Cancelando após a etapa atual…");}});add(page,stop,44,4);
        process=button("Recuperar fotografia",true,v->render());add(page,process,50,10);
        save=button("Salvar PNG na galeria",false,v->savePhoto());add(page,save,48,8);
        controls=group(LinearLayout.VERTICAL);controls.setPadding(dp(15),dp(10),dp(15),dp(16));controls.setBackground(bg(PANEL,18));add(page,controls,-2,16);
        add(controls,text("Ajustes do retrato",18,INK),-2,6);
        sharp=slider("Nitidez das pessoas",78);color=slider("Correção de pele e luz rosa",80);blur=slider("Desfoque do fundo",22);
        naf=toggle("NAFNet   ·   reduzir desfoque",true);
        sr=toggle("Real-ESRGAN   ·   detalhes",true);
        lock=toggle("Manter rostos intactos",false);
        add(controls,text("Os modelos atuam em recortes dos rostos ativos. A ampliação interna de 4× ajuda nos detalhes e a saída mantém a resolução de trabalho. Confira olhos e sorrisos com Ampliar. Se notar mudanças, reduza a nitidez ou ative a proteção.",13,SUB),-2,9);
        add(page,text("Processamento local por CPU. A área de trabalho é limitada pela memória do aparelho, até 13 MP. O recorte automático pode incluir pessoas ao fundo ou perder fios de cabelo.",12,SUB),-2,16);
        add(page,button("Modelos e licenças",false,v->licenses()),44,12);
        setContentView(scroll);refresh();
    }
    void licenses(){
        StringBuilder b=new StringBuilder("OpenCV Zoo · YuNet, PP-HumanSeg e NAFNet adaptado para recortes pequenos. Real-ESRGAN general x4v3 convertido em ONNX. ONNX Runtime 1.22.0.\n");
        for(String name:new String[]{"face","seg","naf","sr","ort"}){
            try(BufferedReader in=new BufferedReader(new InputStreamReader(getAssets().open("licenses/"+name+".txt")))){
                String s;while((s=in.readLine())!=null)b.append(s).append('\n');
            }catch(IOException ignored){}
        }
        new android.app.AlertDialog.Builder(this).setTitle("Modelos e licenças").setMessage(b).setPositiveButton("Fechar",null).show();
    }
    void changed(){
        if(engine==null)return;
        result=null;showOriginal=true;status.setText("Ajustes alterados. Processe para conferir.");refresh();
    }
    void refresh(){
        boolean has=engine!=null,done=result!=null;
        open.setEnabled(!busy);open.setAlpha(busy?.45f:1);
        process.setVisibility(has&&!busy?0:8);save.setVisibility(done&&!busy?0:8);
        stop.setVisibility(busy&&worker!=null&&cancelable?0:8);progress.setVisibility(busy?0:8);
        status.setVisibility(status.length()>0?0:8);
        review.setVisibility(has&&!busy?0:8);zoom.setVisibility(has&&!busy&&!engine.faces.isEmpty()?0:8);
        compare.setVisibility(done&&!busy?0:8);
        compare.setText(showOriginal?"Resultado":"Original");review.setText(mark?"Concluir":"Rostos");
        zoom.setText(focus<0?"Ampliar":focus==engine.faces.size()-1?"Inteira":"Próximo");
        for(int i=0;i<controls.getChildCount();i++)controls.getChildAt(i).setEnabled(!busy);
        naf.setEnabled(!busy&&!lock.isChecked());sr.setEnabled(!busy&&!lock.isChecked());
        if(has){
            int n=0;for(Engine.Face f:engine.faces)if(f.on)n++;
            caption.setText(mark?"Toque nas marcas para ativar ou desativar. Segure sobre um rosto para incluir.":(showOriginal||!done?"Original":"Resultado")+"   ·   "+(focus<0?n+" de "+engine.faces.size()+" rostos ativos":"Rosto "+(focus+1)+" de "+engine.faces.size()));
        }
        preview.invalidate();
    }
    public String path(String name)throws Exception{
        Engine.check();
        File file=new File(getFilesDir(),name+"-5001.onnx");
        if(!file.exists()){
            File tmp=new File(getFilesDir(),name+".part");
            try(InputStream in=getAssets().open(name+".onnx");OutputStream out=new FileOutputStream(tmp)){
                byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){Engine.check();out.write(b,0,n);}
            }
            if(!tmp.renameTo(file))throw new IOException("Sem espaço para o modelo");
        }
        return file.getAbsolutePath();
    }
    public void progress(String s,int n){runOnUiThread(()->{if(!closed&&busy){status.setText(s);progress.setProgress(n);}});}
    interface Work {Runnable compute()throws Exception;}
    boolean cancelable;
    void start(boolean cancel,Work job){
        if(busy)return;
        busy=true;cancelable=cancel;progress.setProgress(0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        worker=new Thread(()->{
            Runnable finish;
            try{finish=job.compute();Engine.check();}
            catch(CancellationException e){finish=()->status.setText("Processamento cancelado.");}
            catch(OutOfMemoryError e){finish=()->status.setText("Memória insuficiente. Tente uma foto menor.");}
            catch(Exception|LinkageError e){String msg=e.getMessage();finish=()->status.setText("Não foi possível concluir. "+(msg==null?e.getClass().getSimpleName():msg.substring(0,Math.min(135,msg.length()))));}
            Runnable update=finish;
            runOnUiThread(()->{if(closed)return;busy=false;worker=null;
                if(source==null){caption.setText("Selecione uma fotografia para começar.");sourceInfo.setText("A foto fica no aparelho.");open.setText("Escolher fotografia");}getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);update.run();refresh();});
        },"Recovery");refresh();worker.start();
    }
    protected void onActivityResult(int request,int code,Intent data){
        super.onActivityResult(request,code,data);
        if(request!=17||code!=RESULT_OK||data==null||data.getData()==null||busy)return;
        Uri uri=data.getData();source=null;result=null;engine=null;mark=false;focus=-1;
        caption.setText("Analisando a nova foto…");sourceInfo.setText("Leitura local");status.setText("Abrindo fotografia…");
        start(true,()->{
            final String[] info={""};
            Bitmap original=ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(),uri),(d,i,src)->{
                int w=i.getSize().getWidth(),h=i.getSize().getHeight();
                double limit=Math.min(13000000,Runtime.getRuntime().maxMemory()/23.);
                double ratio=Math.min(1,Math.min(6000./Math.max(w,h),Math.sqrt(limit/(w*(double)h))));
                if(ratio<1){d.setTargetSize(Math.max(1,(int)(w*ratio)),Math.max(1,(int)(h*ratio)));info[0]="   ·   reduzida de "+w+" × "+h;}
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
            });
            int w=original.getWidth(),h=original.getHeight();int[] px=new int[w*h];original.getPixels(px,0,w,0,0,w,h);
            Engine e=new Engine(px,w,h,this);e.analyze();
            return ()->{engine=e;source=original;showOriginal=true;
                open.setText("Trocar fotografia");sourceInfo.setText(w+" × "+h+info[0]);
                preview.getLayoutParams().height=dp((int)Math.min(400,Math.max(210,335f*h/w)));preview.requestLayout();
                status.setText(e.faces.isEmpty()?"Use Rostos e segure para marcar manualmente.":"Confira os rostos ativos antes de recuperar.");
                scroll.smoothScrollTo(0,0);};
        });
    }
    void render(){
        mark=false;focus=-1;result=null;showOriginal=true;
        if(scroll.getScrollY()>preview.getBottom())scroll.smoothScrollTo(0,preview.getTop());
        Engine.Settings s=new Engine.Settings();s.color=color.getProgress()*.01f;s.detail=sharp.getProgress()*.01f;s.blur=blur.getProgress()*.01f;
        s.sr=sr.isChecked();s.naf=naf.isChecked();s.lock=lock.isChecked();
        start(true,()->{
            long start=System.currentTimeMillis();
            int[] px=engine.render(s);
            Bitmap finished=Bitmap.createBitmap(px,engine.w,engine.h,Bitmap.Config.ARGB_8888);
            String message=String.format(Locale.forLanguageTag("pt-BR"),"%.1f s   ·   NAFNet em %d   ·   Real-ESRGAN em %d",(System.currentTimeMillis()-start)*.001,engine.nafCount,engine.srCount);
            if(s.lock)message="Proteção ativa nos rostos selecionados.";
            if(s.blur>0&&(engine.coverage<.004f||engine.coverage>.995f))message+="   ·   Sem separação confiável para desfocar.";
            final String note=message;
            return ()->{result=finished;showOriginal=false;status.setText(note);scroll.smoothScrollTo(0,preview.getTop()-dp(8));};
        });
    }
    void savePhoto(){
        start(false,()->{
            progress("Salvando uma cópia em PNG",20);
            ContentResolver cr=getContentResolver();ContentValues values=new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME,"Recovery_"+System.currentTimeMillis()+".png");
            values.put(MediaStore.Images.Media.MIME_TYPE,"image/png");values.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Image Recovery");
            values.put(MediaStore.Images.Media.IS_PENDING,1);
            Uri uri=cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
            if(uri==null)throw new IOException("Galeria indisponível");
            try{
                try(OutputStream stream=cr.openOutputStream(uri)){
                    if(stream==null||!result.compress(Bitmap.CompressFormat.PNG,100,stream))throw new IOException("Falha ao salvar");
                }
                values.clear();values.put(MediaStore.Images.Media.IS_PENDING,0);
                if(cr.update(uri,values,null,null)<1)throw new IOException("Galeria indisponível");
            }catch(Exception e){cr.delete(uri,null,null);throw e;}
            return ()->status.setText("PNG salvo em Pictures/Image Recovery.");
        });
    }
    public void onDestroy(){closed=true;if(worker!=null&&cancelable)worker.interrupt();super.onDestroy();}
    final class Preview extends View{
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        float scale,x0,y0;
        final GestureDetector gestures;
        Preview(){
            super(Main.this);
            gestures=new GestureDetector(Main.this,new GestureDetector.SimpleOnGestureListener(){
                public boolean onDown(MotionEvent e){return true;}
                public boolean onSingleTapUp(MotionEvent ev){touch(ev,false);return true;}
                public void onLongPress(MotionEvent ev){touch(ev,true);}
            });
        }
        void touch(MotionEvent ev,boolean hold){
            if(!mark||busy||engine==null||scale<=0)return;
            float x=(ev.getX()-x0)/scale,y=(ev.getY()-y0)/scale;
            if(x<0||y<0||x>=engine.w||y>=engine.h)return;
            Engine.Face nearest=null;float best=.55f;
            for(Engine.Face f:engine.faces)if(f.dist(x,y)<best){best=f.dist(x,y);nearest=f;}
            if(hold&&nearest!=null&&nearest.score<0)engine.faces.remove(nearest);
            else if(hold&&nearest==null&&engine.faces.size()<32){
                float d=Math.min(engine.w,engine.h)*.16f;engine.faces.add(new Engine.Face(x,y,d,d*1.18f,-1));
            }else if(nearest!=null)nearest.on=!nearest.on;
            else return;
            changed();
        }
        public boolean onTouchEvent(MotionEvent e){return mark&&!busy&&gestures.onTouchEvent(e);}
        protected void onDraw(Canvas c){
            int W=getWidth(),H=getHeight();
            if(source==null){
                p.setColor(MINT);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(2));
                c.drawRoundRect(W/2f-dp(39),H/2f-dp(52),W/2f+dp(39),H/2f+dp(19),dp(14),dp(14),p);
                c.drawCircle(W/2f,H/2f-dp(17),dp(18),p);
                p.setStyle(Paint.Style.FILL);p.setColor(SUB);p.setTextSize(dp(14));p.setTextAlign(Paint.Align.CENTER);
                c.drawText("Foco, cor e fundo",W/2f,H/2f+dp(54),p);return;
            }
            Bitmap b=showOriginal||result==null?source:result;float w=b.getWidth(),h=b.getHeight();
            scale=Math.min(W/w,H/h);x0=(W-w*scale)/2;y0=(H-h*scale)/2;
            if(focus>=0&&focus<engine.faces.size()){
                Engine.Face f=engine.faces.get(focus);
                scale=Math.max(scale,Math.min(W,H)/(f.size()*1.75f));
                x0=Math.min(0,Math.max(W-w*scale,W/2f-f.x*scale));y0=Math.min(0,Math.max(H-h*scale,H/2f-f.y*scale));
            }
            p.setStyle(Paint.Style.FILL);p.setColor(Color.WHITE);c.drawBitmap(b,null,new RectF(x0,y0,x0+w*scale,y0+h*scale),p);
            if(mark)for(Engine.Face f:engine.faces){
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(2));p.setColor(f.on?MINT:0xfffb9776);
                float x=x0+f.x*scale,y=y0+f.y*scale;
                c.drawOval(x-f.w*scale*.55f,y-f.h*scale*.56f,x+f.w*scale*.55f,y+f.h*scale*.56f,p);
            }
        }
    }
}
