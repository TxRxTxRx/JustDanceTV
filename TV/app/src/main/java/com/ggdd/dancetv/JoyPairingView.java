package com.ggdd.dancetv;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import android.view.KeyEvent;

final class JoyPairingView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean[] connected = new boolean[2];
    private final long[] landed = new long[2];
    private final int[] accents = {0xff53e9ff,0xffff598b};
    private final Shader[] lights = new Shader[2];
    private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
    private boolean permission;
    private boolean enabled;

    enum Action {
        CONTINUE, SETTINGS, EXIT, IGNORE;

        static Action forKey(int key, boolean settingsAvailable) {
            switch (key) {
                case KeyEvent.KEYCODE_BACK: return EXIT;
                case KeyEvent.KEYCODE_DPAD_DOWN: return settingsAvailable ? SETTINGS : IGNORE;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_BUTTON_A: return CONTINUE;
                default: return IGNORE;
            }
        }
    }

    private boolean settingsAvailable() {
        return android.os.Build.VERSION.SDK_INT >= 26 && !connected[0] && !connected[1] && !enabled;
    }

    Action action(int key) {
        return Action.forKey(key, settingsAvailable());
    }

    private final int buttonColor, buttonText;
    private boolean scoredRound;
    private static final String SKIP = "跳过，进入无体感游戏";

    JoyPairingView(Context context, int buttonColor, int buttonText) {
        super(context);
        this.buttonColor = buttonColor;
        this.buttonText = buttonText;
        setFocusable(true);
        p.setTextAlign(Paint.Align.CENTER);
        for (int i=0;i<2;i++) lights[i] = new RadialGradient(0,0,157,
                (accents[i]&0xffffff)|0x52000000, accents[i]&0xffffff, Shader.TileMode.CLAMP);
    }

    void update(boolean left, boolean right, boolean allowed, boolean bluetooth, boolean scoredRound) {
        this.scoredRound = scoredRound;
        permission = allowed;
        enabled = bluetooth;
        if (left && !connected[0]) landed[0] = SystemClock.uptimeMillis();
        if (right && !connected[1]) landed[1] = SystemClock.uptimeMillis();
        connected[0]=left;
        connected[1]=right;
        setContentDescription(left || right ? "手柄已连接，按确认键继续" : SKIP);
        invalidate();
    }

    private void label(Canvas c,String text,float x,float y,float size,int color,boolean strong) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(strong ? bold : Typeface.DEFAULT);
        p.setTextSize(size);
        p.setColor(color);
        c.drawText(text,x,y,p);
    }

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        boolean ready = connected[0] || connected[1];
        boolean both = connected[0] && connected[1];
        c.save();
        c.scale(getWidth()/960f,getHeight()/540f);
        c.drawColor(0x79100721);
        label(c,ready ? "手柄已连接" : "连接手柄",480,75,33,Color.WHITE,true);
        boolean supported = android.os.Build.VERSION.SDK_INT >= 26;
        String help = !supported ? "连接 Joy-Con 2 需要 Android 8.0 或更高版本" : !permission ? "请在应用权限中允许访问附近的设备" : !enabled ? "请先打开电视蓝牙"
                : both ? "双人已就绪，选择舞者后自动计分" : ready ? "可以直接开始，也可以长按另一只手柄的 SYNC 键加入"
                : "长按 Joy-Con 2 侧面的 SYNC 键，直到指示灯闪烁";
        if (!ready && scoredRound) help = "重新连接手柄可继续计分，跳过后本局成绩不会保存";
        label(c,help,480,111,17,0xffe3dff4,false);
        controller(c,0,now);
        controller(c,1,now);
        p.setStyle(Paint.Style.FILL);
        p.setColor(buttonColor);
        c.drawRoundRect(326,429,634,477,24,24,p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(Color.WHITE);
        c.drawRoundRect(326,429,634,477,24,24,p);
        label(c,ready ? "按 SL 或 SR 继续" : SKIP,480,460,19,buttonText,true);
        String keys = "遥控器确认键继续  ·  返回键退出";
        if (settingsAvailable()) keys += "  ·  按 ↓ 打开设置";
        label(c,keys,480,510,15,0xffcbc6dc,false);
        c.restore();
        if (supported && isShown() && enabled && (!both || now-Math.max(landed[0],landed[1])<600))
            postInvalidateDelayed(33);
    }

    private void controller(Canvas c,int side,long now) {
        boolean left=side==0, online=connected[side];
        int dir=left ? 1 : -1, color=accents[side];
        float phase=(now%1800)/1800f;
        float dock=online ? Math.max(0,1-(now-landed[side])/360f) : 1;
        c.save();
        c.translate(left?338:622,252);
        p.setShader(lights[side]);
        p.setColor(Color.WHITE);
        c.drawCircle(0,0,157,p);
        p.setShader(null);
        label(c,online ? (left?"左手柄已连接":"右手柄已连接") : (left?"左手柄":"右手柄"),0,141,18,online?color:Color.WHITE,true);
        c.translate(-dir*14*dock,online?-18*dock*dock:enabled?(float)Math.sin(phase*Math.PI*2)*4:0);
        c.save();
        c.scale(dir,1);
        p.setColor(color);
        c.drawRoundRect(-47,-96,39,96,37,37,p);
        c.drawRoundRect(0,-96,40,96,8,8,p);
        p.setColor(0xff212339);
        c.drawRoundRect(-44,-94,34,94,35,35,p);
        c.drawRoundRect(-1,-94,34,94,6,6,p);
        p.setColor(0xff101020);
        c.drawRoundRect(31,-91,51,91,7,7,p);
        p.setColor(color);
        c.drawRoundRect(35,-78,47,-46,5,5,p);
        c.drawRoundRect(35,46,47,78,5,5,p);
        p.setColor(0xfffafafa);
        c.drawRect(8,-77,22,-74,p);
        if(!left)c.drawRect(13.5f,-82.5f,16.5f,-68.5f,p);
        int stick = left?-42:36;
        p.setColor(0xff090b18);
        c.drawCircle(-7,stick,22,p);
        p.setColor(0xff515267);
        c.drawCircle(-7,stick,18,p);
        p.setColor(0xff28293b);
        c.drawCircle(-7,stick,16,p);
        for(int i=0;i<4;i++) {
            float x=-7+(i==0?-17:i==1?17:0);
            float y=-stick+(i==2?-17:i==3?17:0);
            p.setColor(0xff080a15);
            c.drawCircle(x,y,10,p);
            p.setColor(0xff414053);
            c.drawCircle(x,y-1,8,p);
            p.setColor(online ? (i==side?0xff8cff92:0xff42445a) :
                    enabled && Math.abs(phase*6-3-i)<1.1f ? 0xff8cff92 : 0xff42445a);
            c.drawCircle(41,3+i*9,2.6f,p);
        }
        p.setColor(online?color:Color.WHITE);
        c.drawCircle(41,-19,5,p);
        if(!online && enabled){
            p.setStrokeWidth(2);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(color);
            p.setAlpha((int)(255*(1-phase)));
            c.drawCircle(41,-19,7+phase*15,p);
            p.setColor(color);
            c.drawLine(53,-19,77,-19,p);
        }
        c.restore();
        if(!online && enabled) label(c,"SYNC",dir*101,-14,13,color,true);
        c.restore();
    }
}
