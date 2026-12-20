package com.ggdd.dancetv;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.Locale;

/** The pause and result screens share the home screen's 960 × 540 layout. */
final class RoundStage extends FrameLayout {
    private final SkinTheme theme;
    private final FrameLayout stage;
    private final float density;

    RoundStage(Context context, SkinTheme theme) {
        super(context);
        this.theme = theme;
        density = getResources().getDisplayMetrics().density;
        stage = new FrameLayout(context);
        stage.setPivotX(0);
        stage.setPivotY(0);
        stage.setClipChildren(false);
        addView(stage, new LayoutParams(px(960), px(540)));
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{theme.roundShade, theme.roundCenter, theme.roundShade}));
    }

    private int px(int n) { return Math.round(n * density); }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed,l,t,r,b);
        stage.setScaleX((r-l)/(float)stage.getWidth());
        stage.setScaleY((b-t)/(float)stage.getHeight());
    }

    private void place(View view, int x, int y, int width, int height) {
        LayoutParams lp = new LayoutParams(px(width),px(height));
        lp.leftMargin = px(x);
        lp.topMargin = px(y);
        stage.addView(view,lp);
    }

    private static int alpha(int color, int opacity) {
        return (color & 0xffffff) | (opacity << 24);
    }

    private GradientDrawable wash(int from, int to, int radius) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{from,to});
        d.setCornerRadius(px(radius));
        return d;
    }

    private void line(int x, int y, int w, int h, int from, int to) {
        if (w <= 0) return;
        View v = new View(getContext());
        v.setBackground(wash(from,to,h));
        place(v,x,y,w,h);
    }

    private TextView label(String value, int x, int y, int w, int h, int size, int color, int align) {
        TextView v = new TextView(getContext());
        v.setText(value);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,size);
        v.setTextColor(color);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER_VERTICAL | align);
        v.setSingleLine();
        v.setIncludeFontPadding(false);
        v.setEllipsize(TextUtils.TruncateAt.END);
        place(v,x,y,w,h);
        return v;
    }

    Button action(String title, int x, int y, int width, boolean manual) {
        Button b = new Button(getContext());
        b.setText(title);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,17);
        b.setSingleLine();
        b.setPadding(0,0,0,0);
        b.setGravity(Gravity.CENTER);
        b.setFocusable(!manual);
        b.setStateListAnimator(null);
        int[] selected = {manual ? android.R.attr.state_selected : android.R.attr.state_focused};
        int[] pressed = {android.R.attr.state_pressed};
        StateListDrawable bg = new StateListDrawable();
        bg.addState(pressed,wash(theme.homeText,theme.homeText,26));
        bg.addState(selected,wash(theme.homeCyan,theme.roundMint,26));
        bg.addState(new int[0],wash(theme.roundButton,theme.roundButton,26));
        b.setBackground(bg);
        b.setTextColor(new android.content.res.ColorStateList(
                new int[][]{pressed,selected,{}},new int[]{theme.roundInk,theme.roundInk,theme.homeText}));
        place(b,x,y,width,50);
        return b;
    }

    static String clock(int ms) {
        int seconds = Math.max(0,ms)/1000;
        return String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
    }

    ImageView pause(String song, String artist, String edition, int position, int duration) {
        setClickable(true);
        ImageView image = new ImageView(getContext());
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        place(image,64,99,416,234);
        line(519,110,6,23,theme.homeCyan,theme.homeCyan);
        line(530,110,6,23,theme.homeCyan,theme.homeCyan);
        label("已暂停",550,101,300,40,21,theme.homeCyan,Gravity.START);
        label(song,518,150,389,56,34,theme.homeText,Gravity.START);
        label(artist,520,208,380,32,19,theme.homeText,Gravity.START);
        label(edition,520,243,380,28,15,theme.roundSoft,Gravity.START);
        if (duration > 0) {
            line(520,292,376,5,theme.roundTrack,theme.roundTrack);
            line(520,292,Math.round(376f*Math.min(1f,position/(float)duration)),5,theme.homeCyan,theme.homePink);
            label(clock(position),520,300,180,30,15,theme.homeText,Gravity.START);
            label(clock(duration),716,300,180,30,15,theme.roundSoft,Gravity.END);
        }
        return image;
    }

    TextView results(String title, String artist, String countdown) {
        label("本次评分",48,23,220,48,30,theme.homeText,Gravity.START);
        line(49,76,67,4,theme.homeCyan,theme.homePink);
        label(title,279,21,633,36,21,theme.homeText,Gravity.END);
        label(artist,279,56,633,24,15,theme.roundSoft,Gravity.END);
        return label(countdown,48,451,505,50,16,theme.roundSoft,Gravity.START);
    }

    void empty() {
        label("本次没有评分记录",80,216,800,60,24,theme.homeText,Gravity.CENTER);
    }

    void player(int index, int count, String name, android.graphics.drawable.Drawable portrait,
                int score, int stars, int starColor, String[] grades, int[] hits) {
        int width = Math.min(420,876/count-12);
        int x = (960-(width+12)*count)/2+6+(width+12)*index;
        int mid = x+width/2;
        int accent = index%2==0 ? theme.homeCyan : theme.homePink;
        boolean narrow = count > 3;
        View surface = new View(getContext());
        GradientDrawable glow = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{alpha(accent,50),theme.roundPanel});
        glow.setCornerRadius(px(22));
        surface.setBackground(glow);
        place(surface,x,100,width,326);
        int pad = narrow ? 9 : width/10;
        int size = narrow ? 30 : 42;
        int start = mid-Math.min(width/2-pad,76);
        ImageView icon = new ImageView(getContext());
        icon.setImageDrawable(portrait);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        place(icon,start,135-size/2,size,size);
        label(name,start+size+8,115,x+width-pad-start-size-8,40,narrow?15:20,theme.homeText,Gravity.START);
        label(String.format(Locale.US,"%,d",score),x,157,width,64,narrow?31:48,theme.homeText,Gravity.CENTER);
        TextView starRow = label("★★★★★",x,220,width,32,narrow?17:23,theme.roundTrack,Gravity.CENTER);
        starRow.setContentDescription(stars+" 星");
        android.text.SpannableString row = new android.text.SpannableString("★★★★★");
        if (stars>0) row.setSpan(new android.text.style.ForegroundColorSpan(starColor),0,stars,0);
        starRow.setText(row);
        int total = 0;
        for (int hit : hits) total += hit;
        for (int j=0;j<grades.length;j++) {
            int y = 262+25*j;
            int col = j==0 ? theme.homeStar : j==5 ? theme.roundSoft : accent;
            int bar = width-2*pad-(narrow?72:100);
            label(grades[j],x+pad,y,narrow?33:46,24,narrow?13:15,col,Gravity.START);
            int bx = x+pad+(narrow?34:50);
            line(bx,y+10,bar,4,theme.roundTrack,theme.roundTrack);
            if (hits[j]>0) line(bx,y+10,Math.max(2,Math.round(bar*hits[j]/(float)total)),4,col,col);
            label(String.valueOf(hits[j]),x+width-pad-48,y,48,24,narrow?13:16,theme.homeText,Gravity.END);
        }
    }
}
