package com.ggdd.dancetv;

import android.content.Context;
import android.graphics.*;
import android.widget.ImageView;

final class SettingsArtView extends ImageView {
    private final Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG);

    SettingsArtView(Context context) {
        super(context);
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        super.onSizeChanged(w,h,oldW,oldH);
        if (w==0 || h==0) return;
        int[] colors = {Color.TRANSPARENT,Color.WHITE,Color.WHITE,Color.TRANSPARENT};
        float[] stops = {0,.12f,.85f,1};
        Shader x = new LinearGradient(0,0,w,0,colors,stops,Shader.TileMode.CLAMP);
        Shader y = new LinearGradient(0,0,0,h,colors,stops,Shader.TileMode.CLAMP);
        mask.setShader(new ComposeShader(x,y,PorterDuff.Mode.DST_IN));
    }

    @Override protected void onDraw(Canvas canvas) {
        int layer = canvas.saveLayer(0,0,getWidth(),getHeight(),null);
        super.onDraw(canvas);
        canvas.drawRect(0,0,getWidth(),getHeight(),mask);
        canvas.restoreToCount(layer);
    }
}
