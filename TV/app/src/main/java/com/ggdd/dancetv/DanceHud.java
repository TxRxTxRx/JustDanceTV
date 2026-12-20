package com.ggdd.dancetv;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** All positions use a 1600 × 900 stage. Each TimelineView owns its animation state. */
final class DanceHud {
    private final SkinTheme t;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path star = new Path();
    private final Path slash = new Path();
    private final Typeface heavy = Typeface.create("sans-serif-black", Typeface.NORMAL);
    private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
    private final Shader shade, progress;
    private final Slot[] slots = {new Slot(),new Slot()};
    private String time="";
    private long lastSecond=-1;

    static final class Slot {
        String player, score="", kcal="", combo="";
        int shown=-1, calories=-1, streak, stars;
        long tick, earned;
        Drawable portrait;
        Bitmap picture;
    }

    DanceHud(SkinTheme theme) {
        t=theme;
        shade=new LinearGradient(0,0,0,900,
                new int[]{0xcb090822,0x66090822,0,0,0xb0090822,0xe0090822},
                new float[]{0,.16f,.35f,.69f,.94f,1},Shader.TileMode.CLAMP);
        progress=new LinearGradient(46,0,1554,0,t.homeCyan,t.homePink,Shader.TileMode.CLAMP);
        for(int i=0;i<10;i++){
            double a=i*Math.PI/5-Math.PI/2;
            float r=i%2==0?14:6.6f;
            star.lineTo((float)Math.cos(a)*r,(float)Math.sin(a)*r);
        }
        star.close();
        slash.moveTo(-113,17); slash.quadTo(-20,9,110,18);
        slash.quadTo(-12,16,-113,23); slash.close();
    }

    private void fill(int color) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
    }

    private void text(Canvas c,String value,float x,float y,float size,int color,Paint.Align align,float maxWidth) {
        fill(color);
        p.setTextSize(size);
        p.setTextAlign(align);
        float width=p.measureText(value);
        if(width>maxWidth)p.setTextSize(size*maxWidth/width);
        p.setShadowLayer(5,0,2,0xe0000014);
        c.drawText(value,x,y,p);
        p.clearShadowLayer();
    }

    void backdrop(Canvas c,float w,float h) {
        c.save();
        c.scale(w/1600,h/900);
        fill(Color.WHITE);
        p.setShader(shade);
        c.drawRect(0,0,1600,900,p);
        p.setShader(null);
        c.restore();
    }

    void lane(Canvas c,float x,float y,float width,float height,float pulse,int color) {
        c.save();
        c.translate(x,y);
        float unit=height/900;
        c.scale(unit,unit);
        float r=Math.min(124,width/unit);
        fill(0x88ffffff);
        c.drawRect(0,0,1600,2,p);
        for(int i=4;i>0;i--) {
            p.setColor(color);
            p.setAlpha(i==1?252:(int)((18+36*pulse)/i));
            p.setStrokeWidth(i==1?2.6f:i*3);
            p.setStyle(Paint.Style.STROKE);
            c.drawOval(-r,-6,r,6,p);
            c.drawLine(-r,-143,-r,15,p);
        }
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }

    void clock(Canvas c,long elapsed,float fraction,boolean solo) {
        long seconds=elapsed/1000;
        if(seconds!=lastSecond) {
            lastSecond=seconds;
            time=String.format(java.util.Locale.ROOT,"%02d:%02d",seconds/60,seconds%60);
        }
        p.setTypeface(bold);
        text(c,time,solo?1490:800,52,34,t.homeText,Paint.Align.CENTER,190);
        float end=46+1508*Math.min(1,Math.max(0,fraction));
        fill(0x66ffffff);
        c.drawRoundRect(46,862,1554,870,4,4,p);
        fill(Color.WHITE);
        p.setShader(progress);
        c.drawRoundRect(46,862,end,870,4,4,p);
        fill(t.homeText);
        p.setShadowLayer(12,0,0,t.homePink);
        c.drawCircle(end,866,9,p);
        p.clearShadowLayer();
    }

    Slot slot(int index) { return slots[index]; }

    void player(Canvas c,int index,String name,int score,int stars,int starColor,int kcal,
                String grade,long age,int combo,long now,boolean solo) {
        Slot s=slots[index];
        boolean left=index==0;
        int color=left?t.homeCyan:t.homePink;
        int dir=left?1:-1;
        Paint.Align near=left?Paint.Align.LEFT:Paint.Align.RIGHT;
        Paint.Align far=left?Paint.Align.RIGHT:Paint.Align.LEFT;
        float x=left?98:1502, a=x+dir*81, b=a+dir*210;
        if(solo){c.save();c.translate(573,28);c.scale(.92f,.92f);}
        if(s.shown!=score){
            int delta=score-s.shown;
            int step=Math.max(1,(int)(Math.abs(delta)*Math.min(1,(now-s.tick)/120f)));
            s.shown=s.shown<0?score:s.shown+Integer.signum(delta)*Math.min(Math.abs(delta),step);
            s.score=s.shown<1000?Integer.toString(s.shown):String.format(java.util.Locale.US,"%,d",s.shown);
        }
        s.tick=now;
        if(stars!=s.stars){s.earned=now;s.stars=stars;}
        if(kcal!=s.calories){s.calories=kcal;s.kcal=kcal+" kcal";}
        if(combo!=s.streak){s.streak=combo;s.combo="×"+combo;}
        float bounce=age>=0 && age<320 && ("A".equals(grade)||"Y".equals(grade))
                ?(float)Math.sin(Math.PI*age/320)*.07f:0;
        c.save();
        c.translate(x,85);
        c.scale(1+bounce,1+bounce);
        fill(color);
        p.setShadowLayer(16,0,0,color);
        c.drawCircle(0,0,64,p);
        p.clearShadowLayer();
        fill(0xff191335);
        c.drawCircle(0,0,61,p);
        if(s.portrait!=null){s.portrait.setBounds(-61,-61,61,61);s.portrait.draw(c);}
        else if(s.picture!=null && !s.picture.isRecycled()){
            c.scale(120f/s.picture.getWidth(),120f/s.picture.getHeight());
            c.drawBitmap(s.picture,-s.picture.getWidth()/2f,-s.picture.getHeight()/2f,p);
        } else if(!name.isEmpty()) text(c,name.substring(0,1),0,17,50,t.homeText,Paint.Align.CENTER,80);
        c.restore();
        p.setTypeface(bold);
        text(c,name,a,58,33,t.homeText,near,100);
        text(c,s.score,b,58,33,t.homeText,far,103);
        for(int i=0;i<5;i++) {
            c.save();
            c.translate(a+dir*(14+i*33),84);
            if(i==stars-1 && now-s.earned<430){
                float pop=1+.43f*(float)Math.sin(Math.PI*(now-s.earned)/430);
                c.scale(pop,pop);
            }
            fill(i<stars?starColor:0x88787892);
            p.setShadowLayer(i<stars?7:3,0,1,i<stars?starColor:Color.BLACK);
            c.drawPath(star,p);
            p.clearShadowLayer();
            c.restore();
        }
        fill(0x66ffffff);
        c.drawRoundRect(Math.min(a,b),105,Math.max(a,b),111,3,3,p);
        float tip=a+(b-a)*Math.min(1,s.shown/10000f);
        fill(color);
        p.setShadowLayer(7,0,0,color);
        c.drawRoundRect(Math.min(a,tip),105,Math.max(a,tip),111,3,3,p);
        p.clearShadowLayer();
        text(c,s.kcal,a+dir*27,147,23,t.homeText,near,100);
        if(grade!=null && age>=0 && age<1000) verdict(c,s,grade,age,left?211:1389,combo);
        if(solo)c.restore();
    }

    private void verdict(Canvas c,Slot s,String grade,long age,float xCenter,int combo) {
        String label;
        int color;
        switch(grade){
            case "A":label="PERFECT";color=t.homeStar;break;
            case "Y":label="YEAH";color=t.homeStar;break;
            case "B":label="SUPER";color=t.difficultyColors[2];break;
            case "C":label="GOOD";color=t.difficultyColors[0];break;
            case "D":label="OK";color=t.homeCyan;break;
            default:label="MISS";color=t.homePink;
        }
        float alpha=Math.min(1,(1000-age)/380f);
        float zoom=age<100?.65f+.0045f*age:Math.max(1,1.1f-(age-100)/1600f);
        c.save();
        c.translate( xCenter,232-age*.018f);
        c.rotate(-9);
        c.scale(zoom,zoom);
        p.setTypeface(heavy);
        p.setTextSkewX(-.21f);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(66);
        fill(color);
        p.setAlpha((int)(255*alpha));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(6);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setShadowLayer(10,0,3,0xcc0a052b);
        c.drawText(label,0,9,p);
        p.setStyle(Paint.Style.FILL);
        p.setShadowLayer(12,0,0,color);
        c.drawPath(slash,p);
        p.setColor(Color.WHITE);
        p.setAlpha((int)(255*alpha));
        c.drawText(label,0,9,p);
        p.clearShadowLayer();
        if(combo>1){
            text(c,s.combo,95,63,44,(color&0xffffff)|((int)(255*alpha)<<24),Paint.Align.RIGHT,135);
        }
        p.setTextSkewX(0);
        fill(color);
        for(int i=0;i<13;i++) {
            double theta=i*2.4;
            float r=1+age/1400f;
            float dx=(float)Math.cos(theta)*143*r,dy=(float)Math.sin(theta)*49*r-15;
            float len=(i%3+1)*2*alpha;
            p.setAlpha((int)(235*alpha));
            c.drawRect(dx-1,dy-len,dx+1,dy+len,p);
            c.drawRect(dx-len,dy-1,dx+len,dy+1,p);
        }
        c.restore();
    }
}
