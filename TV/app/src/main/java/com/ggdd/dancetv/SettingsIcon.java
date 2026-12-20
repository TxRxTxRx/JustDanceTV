package com.ggdd.dancetv;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** 设置列表的线性图标，使用 24 × 24 坐标。 */
final class SettingsIcon extends Drawable {
    enum Kind { GAMEPAD, MUSIC, SCREEN, LIBRARY, PHONE, OPTIONS, HOME, EXIT, BACK, INFO, RESET, CLOUD, COLOR, REFRESH }
    private final Kind kind;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);

    SettingsIcon(Kind kind, int color) {
        this.kind = kind;
        pen.setColor(color);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStrokeWidth(1.8f);
        pen.setStyle(Paint.Style.STROKE);
    }

    private void line(Canvas c, float x, float y, float u, float v) {
        c.drawLine(x,y,u,v,pen);
    }

    @Override public void draw(Canvas c) {
        Rect r = getBounds();
        c.save();
        c.translate(r.left,r.top);
        c.scale(r.width()/24f,r.height()/24f);
        switch(kind) {
            case GAMEPAD:
                c.drawRoundRect(2,6,22,18,5,5,pen);
                line(c,5,12,10,12); line(c,7.5f,9.5f,7.5f,14.5f);
                c.drawCircle(15,13,0.6f,pen); c.drawCircle(18,10,0.6f,pen); break;
            case MUSIC:
                c.drawOval(2,15,8,20,pen); c.drawOval(15,12,21,17,pen);
                line(c,8,17,8,6); line(c,8,6,21,3); line(c,21,3,21,14); break;
            case SCREEN:
                c.drawRoundRect(2,4,22,17,3,3,pen); line(c,8,21,16,21); line(c,12,17,12,21); break;
            case LIBRARY:
                c.drawRoundRect(2,4,7,20,1,1,pen); line(c,11,4,11,20);
                line(c,15,5,20,20); break;
            case PHONE:
                c.drawRoundRect(6,2,18,22,3,3,pen); line(c,11,18,13,18); break;
            case OPTIONS:
                for (int i=0;i<3;i++) {
                    int y=5+i*7, x=i==1 ? 16 : 8;
                    line(c,3,y,x-2,y); c.drawCircle(x,y,2,pen); line(c,x+2,y,21,y);
                }
                break;
            case HOME:
                line(c,2,11,12,3); line(c,12,3,22,11);
                line(c,5,9,5,20); line(c,19,9,19,20); line(c,5,20,19,20);
                line(c,12,20,12,14); break;
            case EXIT:
                c.drawArc(3,3,21,21,-55,290,false,pen); line(c,12,2,12,11); break;
            case BACK:
                line(c,3,12,21,12); line(c,3,12,10,5); line(c,3,12,10,19); break;
            case INFO:
                c.drawCircle(12,12,9,pen); line(c,12,11,12,16); c.drawPoint(12,7,pen); break;
            case RESET:
                line(c,3,6,21,6); line(c,9,3,15,3); c.drawRoundRect(6,6,18,21,2,2,pen);
                line(c,10,10,10,17); line(c,14,10,14,17); break;
            case CLOUD:
                c.drawArc(2,10,10,18,90,180,false,pen);
                c.drawArc(6,4,18,16,180,180,false,pen);
                c.drawArc(14,10,22,18,-90,180,false,pen); line(c,6,18,18,18); break;
            case COLOR:
                c.drawCircle(8,15,5,pen); c.drawCircle(16,15,5,pen); c.drawCircle(12,8,5,pen); break;
            case REFRESH:
                c.drawArc(4,4,20,20,0,310,false,pen); line(c,17,6,17,1); line(c,17,6,12,6); break;
        }
        c.restore();
    }

    @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
