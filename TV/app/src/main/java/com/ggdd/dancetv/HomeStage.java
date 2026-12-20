package com.ggdd.dancetv;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.Calendar;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** 首页使用 960 × 540 设计坐标，舞步和灯光共用音频时钟。 */
final class HomeStage extends View {
    static final int STAGE_OFFSET = 50;
    interface Clock { double beat(); }
    private final Clock clock;
    private final Bitmap pugs;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Rect source = new Rect();
    private final RectF target = new RectF();
    private final Shader pulse;
    private final Shader floor;
    private final Paint reflection = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    HomeStage(Context context, Bitmap pugs, SkinTheme theme, Clock clock) {
        super(context);
        this.pugs = pugs;
        this.clock = clock;
        floor = new RadialGradient(0,0,1,theme.clubViolet,theme.clubViolet & 0xffffff,Shader.TileMode.CLAMP);
        reflection.setAlpha(34);
        pulse = new RadialGradient(0, 0, 1, theme.homePink, theme.homePink & 0xffffff, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(getWidth()/960f, getHeight()/540f);
        double beat = clock.beat();
        float level = (float)Math.pow(.5 + .5 * Math.cos(beat * Math.PI * 2), 3);
        c.save();
        c.translate(492 + STAGE_OFFSET, 21);
        c.scale(232, 160);
        paint.setShader(pulse);
        paint.setAlpha(28 + (int)(level * 100));
        c.drawCircle(0, 0, 1, paint);
        c.restore();
        paint.setShader(null);
        dance(c, 0, 630, 337, 108, beat);
        dance(c, 1, 878, 337, 98, beat);
        c.restore();
        if (isShown() && hasWindowFocus()) postInvalidateDelayed(40);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) invalidate();
    }

    private void dance(Canvas c, int row, float x, float y, float size, double beat) {
        int step = (int)Math.floor(beat * 2 + .5) & 7;
        int pose = step % 2 == 1 ? 1 : step == 6 ? 3 : (step / 2 + row) % 2 * 2;
        double phase = beat - Math.floor(beat);
        float lift = (float)Math.pow(Math.cos(phase * Math.PI), 2);
        float landingOffset = step == 6 ? size * .045f : 0;
        float sway = (float)Math.cos(beat * Math.PI) * (row == 0 ? -4 : 4);
        c.save();
        c.translate(x,y);
        c.scale(size*.54f,9);
        paint.setShader(floor);
        paint.setAlpha(112 + (int)(58 * lift));
        c.drawCircle(0,0,1,paint);
        paint.setShader(null);
        c.restore();
        paint.setColor(Color.BLACK);
        paint.setAlpha(step == 6 ? 50 : 92);
        c.drawOval(x-size*.22f, y-5, x+size*.22f, y+2, paint);
        paint.setAlpha(255);
        int l = pose * pugs.getWidth()/4, t = row * pugs.getHeight()/2;
        source.set(l, t, (pose+1)*pugs.getWidth()/4, (row+1)*pugs.getHeight()/2);
        float ground = y;
        x += sway;
        y += landingOffset;
        target.set(x-size/2, y-size, x+size/2, y);
        c.save();
        c.translate(0,ground);
        c.scale(1,-.15f);
        c.translate(0,-ground);
        c.drawBitmap(pugs,source,target,reflection);
        c.restore();
        c.drawBitmap(pugs, source, target, paint);
    }

    static final class Cover extends android.widget.ImageView {
        private final Paint mask = new Paint();

        Cover(Context context) {
            super(context);
            mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w,h,oldW,oldH);
            if (w==0 || h==0) return;
            int[] colors = {Color.TRANSPARENT,Color.WHITE,Color.WHITE,Color.TRANSPARENT};
            Shader edges = new LinearGradient(0,0,w,0,colors,new float[]{0,.075f,.925f,1},Shader.TileMode.CLAMP);
            Shader ends = new LinearGradient(0,0,0,h,colors,new float[]{0,.16f,.62f,1},Shader.TileMode.CLAMP);
            mask.setShader(new ComposeShader(edges,ends,PorterDuff.Mode.DST_IN));
        }

        @Override public void draw(Canvas canvas) {
            int layer = canvas.saveLayer(0,0,getWidth(),getHeight(),null);
            super.draw(canvas);
            canvas.drawRect(0,0,getWidth(),getHeight(),mask);
            canvas.restoreToCount(layer);
        }
    }

    static long[] week(JSONArray history, Calendar now) {
        Calendar day = (Calendar)now.clone();
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        day.add(Calendar.DATE, -(day.get(Calendar.DAY_OF_WEEK) + 5) % 7);
        long[] start = new long[8], kcal = new long[7];
        for (int i=0; i<8; i++) {
            start[i] = day.getTimeInMillis();
            day.add(Calendar.DATE, 1);
        }
        for (int i=0; i<history.length(); i++) {
            JSONObject entry = history.optJSONObject(i);
            if (entry == null) continue;
            long ts = entry.optLong("ts");
            for (int d=0; d<7; d++) {
                if (ts >= start[d] && ts < start[d+1]) kcal[d] += entry.optLong("kcal");
            }
        }
        return kcal;
    }

    static final class Stats extends View {
        private final SkinTheme skin;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final long[] week;
        private final int today;
        private final String count, duration, kcal;
        private final float progress;
        private final Shader ring, bars;
        private final Path flame = new Path();

        Stats(Context context, SkinTheme skin, JSONArray history, long[] stats, int goal) {
            super(context);
            this.skin = skin;
            Calendar now = Calendar.getInstance();
            week = week(history, now);
            today = (now.get(Calendar.DAY_OF_WEEK)+5)%7;
            kcal = String.valueOf(stats[2]);
            count = stats[0] + " 首";
            long seconds = stats[1]/1000;
            duration = String.format(Locale.ROOT, "%02d:%02d", seconds/60, seconds%60);
            progress = Math.min(1f, stats[2]/(float)goal);
            ring = new LinearGradient(0, 146, 0, 302, skin.homePink, skin.clubRose, Shader.TileMode.CLAMP);
            bars = new LinearGradient(0, 240, 0, 295, skin.difficultyColors[2], skin.clubViolet, Shader.TileMode.CLAMP);
            flame.moveTo(224, 180);
            flame.cubicTo(223,191,205,198,225,210);
            flame.cubicTo(242,208,239,192,232,190);
            flame.lineTo(231,196);
            flame.quadTo(231,187,224,180);
            setContentDescription("今日运动 " + kcal + " 千卡，目标 " + goal + " 千卡，运动时长 " + duration + "，已跳 " + count);
        }

        private void label(Canvas c, String text, float x, float y, int size, boolean bold, boolean center) {
            p.setColor(skin.homeText);
            p.setTextAlign(center ? Paint.Align.CENTER : Paint.Align.LEFT);
            p.setTextSize(size);
            p.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            c.drawText(text, x, y, p);
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.scale(getWidth()/960f, getHeight()/540f);
            label(c, "今日运动", 225, 133, 23, true, true);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(18);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(skin.homePink);
            p.setAlpha(66);
            c.drawCircle(225, 233, 73, p);
            p.setAlpha(255);
            p.setShader(ring);
            if (progress > 0) c.drawArc(152,160,298,306,-90,360*progress,false,p);
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(skin.difficultyColors[3]);
            c.drawPath(flame,p);
            label(c,kcal,225,254,kcal.length()>3 ? 38 : 50,true,true);
            label(c,"千卡",225,280,17,false,true);
            p.setColor(skin.homeCyan);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.8f);
            c.drawCircle(357,162,11,p);
            c.drawLine(354,147,360,147,p);
            c.drawLine(357,155,357,162,p);
            c.drawLine(357,162,361,165,p);
            p.setStyle(Paint.Style.FILL);
            label(c,duration,380,168,duration.length()>5 ? 21 : 24,true,false);
            label(c,"运动时长",381,189,14,false,false);
            p.setColor(skin.difficultyColors[2]);
            c.drawOval(481,167,491,174,p);
            c.drawOval(497,162,507,169,p);
            p.setStrokeWidth(3);
            c.drawLine(490,170,490,152,p);
            c.drawLine(506,166,506,148,p);
            p.setStrokeWidth(5);
            c.drawLine(491,153,505,149,p);
            label(c,count,519,168,24,true,false);
            label(c,"已跳歌曲",520,189,14,false,false);
            label(c,"本周运动",347,233,17,true,false);
            long max = 1;
            for (long value : week) max = Math.max(max, value);
            for (int i=0; i<7; i++) {
                int x = 361+i*32;
                p.setColor(i==today ? skin.homePink : skin.clubViolet);
                if (week[i] > 0 && i!=today) p.setShader(bars);
                if (week[i]==0) p.setAlpha(108);
                float height = week[i]==0 ? 3 : Math.max(6, 53f*week[i]/max);
                c.drawRoundRect(x-10,295-height,x+10,295,4,4,p);
                p.setShader(null);
                label(c,"一二三四五六日".substring(i,i+1),x,313,13,i==today,true);
            }
            c.restore();
        }
    }
}
