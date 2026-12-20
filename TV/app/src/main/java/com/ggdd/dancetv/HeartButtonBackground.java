package com.ggdd.dancetv;

import android.graphics.*;
import android.graphics.drawable.Drawable;

final class HeartButtonBackground extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path heart = new Path();
    private final boolean saved;

    HeartButtonBackground(boolean saved) {
        this.saved = saved;
        heart.moveTo(26,38);
        heart.cubicTo(24,36,13,29,13,22);
        heart.cubicTo(13,14,22,12,26,18);
        heart.cubicTo(30,12,39,14,39,22);
        heart.cubicTo(39,29,28,36,26,38);
        heart.close();
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override public boolean isStateful() { return true; }
    @Override protected boolean onStateChange(int[] states) { invalidateSelf(); return true; }
    @Override public void draw(Canvas c) {
        boolean focus = false;
        for (int s : getState()) if (s == android.R.attr.state_focused || s == android.R.attr.state_selected) focus = true;
        c.save();
        c.translate(getBounds().left, getBounds().top);
        c.scale(getBounds().width()/52f,getBounds().height()/52f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(focus ? 0xff612052 : 0xbc17132e);
        c.drawCircle(26,26,24,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(focus ? 2.5f : 1);
        paint.setColor(focus ? Color.WHITE : 0x55ffffff);
        c.drawCircle(26,26,24,paint);
        paint.setColor(saved ? 0xffff498e : Color.WHITE);
        paint.setStyle(saved ? Paint.Style.FILL : Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f);
        c.drawPath(heart,paint);
        c.restore();
    }
    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
