package com.ggdd.dancetv;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;

final class ClubLights {
    private final Bitmap venue;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Shader violet, red;

    ClubLights(Resources resources, SkinTheme theme) {
        venue = BitmapFactory.decodeResource(resources, R.drawable.club_interior);
        violet = bloom(theme.clubViolet);
        red = bloom(theme.clubRose);
    }

    private static Shader bloom(int color) {
        return new RadialGradient(0, 0, 1,
                new int[]{color, (color & 0xffffff) | 0x50000000, color & 0xffffff},
                new float[]{0, .45f, 1}, Shader.TileMode.CLAMP);
    }

    private void light(Canvas c, Shader shader, float x, float y, float w, float h, float alpha) {
        c.save();
        c.translate(x, y);
        c.scale(w, h);
        paint.setShader(shader);
        paint.setAlpha(Math.round(alpha));
        c.drawRect(-1, -1, 1, 1, paint);
        c.restore();
    }

    void draw(Canvas c, int width, int height, double beat) {
        c.save();
        // 灯位按原图像素标定，顶部留出两盏灯，避免被第一排卡片遮住。
        float scale = Math.max(width / (venue.getWidth() * .91f), height / (venue.getHeight() * .91f));
        c.translate((width - venue.getWidth() * scale) / 2, height - venue.getHeight() * scale);
        c.scale(scale, scale);
        paint.setShader(null);
        paint.setAlpha(255);
        c.drawBitmap(venue, 0, 0, paint);
        double t = beat * Math.PI / 4;
        float pulse = (float) Math.pow(.5 + .5 * Math.cos(beat * 2 * Math.PI), 3);
        float left = (float) Math.sin(3 * t);
        float right = (float) Math.cos(4 * t + .7);
        light(c, violet, 493, 132, 210, 165, 67 + 41 * left + 82 * pulse);
        light(c, red, 1417, 143, 190, 160, 66 + 40 * right + 77 * pulse);
        light(c, violet, 365 + 125 * left, 360, 280, 330, 56 + 24 * left);
        light(c, red, 1280 + 110 * right, 340, 310, 305, 50 + 28 * right);
        light(c, violet, 397, 655, 164, 85, 25 + 19 * left + 38 * pulse);
        light(c, red, 1300, 650, 180, 92, 23 + 17 * right + 36 * pulse);
        c.restore();
    }
}
