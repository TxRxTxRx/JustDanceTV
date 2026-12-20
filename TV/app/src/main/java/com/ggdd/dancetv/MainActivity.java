package com.ggdd.dancetv;

import android.app.Activity;
import android.Manifest;
import android.content.pm.PackageManager;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.database.Cursor;
import android.text.TextUtils;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.util.Log;
import android.util.DisplayMetrics;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import jcifs.CIFSContext;
import jcifs.context.SingletonContext;
import jcifs.smb.NtlmPasswordAuthenticator;
import jcifs.smb.SmbFile;

public final class MainActivity extends Activity {
    private final ExecutorService work = Executors.newFixedThreadPool(6);
    // pictogram 解码专用：单线程串行，避免多张 2MB 纹理同时 decode + trim 撑爆小米电视的堆。
    private final ExecutorService pictoWork = Executors.newSingleThreadExecutor();
    private final ExecutorService media = Executors.newSingleThreadExecutor();
    private final ExecutorService themeWork = Executors.newSingleThreadExecutor(); // 主题 GIF 专用，避免被封面任务饿死
    private final ExecutorService artWork = Executors.newFixedThreadPool(3); // 选角页背景/立绘专用，避开 SMB 扫描排队
    private final Handler ui = new Handler(Looper.getMainLooper());

    /* ============ 1920x1080 基准等比缩放：dp/sp 随分辨率一起缩放 ============ */
    private Resources mScaledRes;
    @Override public Resources getResources() {
        Resources r = mScaledRes;
        return r != null ? r : super.getResources();
    }
    /** 以 1920x1080(16:9) 为设计基准；基准密度固定 2.0，与设备原始 density 无关，保证任意分辨率下文字/控件占屏比例一致。 */
    private static final float DESIGN_DENSITY = 2.0f;
    private void applyResolutionScale() {
        try {
            Resources base = super.getResources();
            DisplayMetrics raw = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(raw);
            if (raw.widthPixels <= 0 || raw.heightPixels <= 0) return;
            int stageW = Math.min(raw.widthPixels, Math.round(raw.heightPixels * 16f / 9f));
            float scale = stageW / 1920f;
            // 关键：基准密度取固定常量，不乘设备 raw.density。
            // 否则模拟器(240dpi=1.5)算出 1.0、电视(320dpi=2.0)算出 2.0，同一 sp 的字占屏比差 25%。
            float d = DESIGN_DENSITY * scale;
            if (d <= 0.1f) return;
            DisplayMetrics dm = new DisplayMetrics();
            dm.setTo(base.getDisplayMetrics());
            dm.density = d;
            dm.scaledDensity = d;              // sp 字号同步缩放
            dm.densityDpi = Math.round(d * 160f);
            Configuration cfg = new Configuration(base.getConfiguration());
            cfg.densityDpi = dm.densityDpi;
            cfg.fontScale = 1.0f;
            mScaledRes = new Resources(base.getAssets(), dm, cfg);
            Log.d("JustDanceTV", "分辨率适配 " + raw.widthPixels + "x" + raw.heightPixels
                    + " 基准宽=" + stageW + " density=" + d);
        } catch (Throwable t) { Log.e("JustDanceTV", "applyResolutionScale", t); }
    }

    /** 沉浸式全屏：隐藏状态栏/导航栏，避免模拟器顶部出现系统任务栏。 */
    private void applyFullscreen() {
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } catch (Throwable t) { Log.e("JustDanceTV", "applyFullscreen", t); }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyFullscreen();   // 从后台/下拉栏回来后重新隐藏，保持全屏
    }

    private TextView[] marqueeViews;   // 当前卡片需要滚动的文本（歌名/歌手行）
    private float[] marqueePeriod;     // 一份"全文+间隔"的宽度，滚过它即回到起点形成无缝循环
    private float[] marqueePos;        // 每行当前滚动位置
    private final Runnable marqueeTick = new Runnable() {
        public void run() {
            if (marqueeViews == null) return;
            boolean any = false;
            for (int k = 0; k < marqueeViews.length; k++) {
                TextView tv = marqueeViews[k];
                if (tv == null || marqueePeriod[k] <= 0) continue;
                any = true;
                marqueePos[k] += 1.0f;                        // 每帧 1px 平滑滚动
                if (marqueePos[k] >= marqueePeriod[k])
                    marqueePos[k] -= marqueePeriod[k];        // 无缝回绕：文字持续从右边续进来
                tv.scrollTo((int) marqueePos[k], 0);
            }
            if (any) ui.postDelayed(this, 16);
        }
    };

    // 选曲页高亮卡片：按主题 skin.json 的 bpm 跟随 BGM 节拍轻微脉冲。
    // 封面缩放 + 卡片背景高亮色都随节拍：高亮色取主题 cAccent（与左侧导航一致，本主题为红色）。
    // 没有 BGM 或主题 BPM 无效时不跳，卡片恢复原尺寸与静态高亮色。
    private View beatCard;
    private android.graphics.drawable.GradientDrawable beatCardBg; // 选中卡片的主题高亮背景
    private final Runnable beatTick = new Runnable() {
        public void run() {
            View v = beatCard;
            if (v == null) return;
            AudioHandle mp = bgmPlayer;
            float pulse = 0f;
            if (mp != null && theme.bpm > 0) {
                long beatMs = Math.max(100, Math.round(60000f / theme.bpm));
                int p;
                try { p = mp.isPlaying() ? mp.getCurrentPosition() : 0; }
                catch (IllegalStateException e) { p = 0; }
                float phase = (p % beatMs) / (float) beatMs;
                pulse = 1f - phase;            // 拍点最亮/最大，之后按节拍衰减
            }
            float scale = 1f + 0.035f * pulse; // 3.5% 轻微放大，不遮挡相邻卡片
            v.setScaleX(scale);
            v.setScaleY(scale);
            // 背景高亮色 = 主题强调色，透明度随节拍轻微脉冲（拍点更实，衰减后略透出背景视频）。
            if (beatCardBg != null) {
                int a = (int) (0xD0 + 0x2F * pulse); // 208~255
                beatCardBg.setColor(withAlpha(theme.cAccent, a));
            }
            ui.postDelayed(this, 16);
        }
    };

    private LinearLayout root;
    private TextView status;
    private LinearLayout sideBar, contentArea; // 左工具栏占位 / 右内容区（歌单页左右布局）
    private Button[] navButtons;               // 工具栏八项：首页/快速/列表/歌曲/收藏/搜索/设置/玩家档案
    private int pendingNavFocus = -1;          // 左侧导航被点击后，焦点保持在被点的按钮上，不被内容网格抢走
    private MediaDataSource videoSource, audioSource;
    private RollingMediaCache playbackCache;
    private boolean videoBuffering, audioBuffering, backgrounded, introRunning;
    private volatile boolean waitingForMedia;
    private long songRequestedAt;
    private final Runnable bufferTick = new Runnable() {
        @Override public void run() {
            if (!active || playbackCache == null || exoPlayer == null) return;
            if (videoSource instanceof SmbMediaSource) {
                ((SmbMediaSource) videoSource).updateBuffer(exoPlayer.getDuration(),
                        exoPlayer.getTotalBufferedDuration());
            }
            ui.postDelayed(this, 500);
        }
    };
    private AudioHandle audio;          // 主音频：系统 MediaPlayer 或（Ogg 不被支持时）ExoPlayer
    private volatile long clockReadAt;
    private volatile long audioClockMs; // 主线程刷新的音频位置缓存，供判定线程只读（ExoPlayer 主线程约束）
    private AudioHandle introPlayer;    // 前奏 wav：正常设备=系统 MediaPlayer，Exo 兼容模式=ExoPlayer
    private ExoPlayer exoPlayer;
    private File audioTempFile, introTempFile, bgmTempFile; // 解码兼容回退时落盘的临时媒体文件，停止播放时删除
    private MediaDataSource introSource;

    // 列表页背景音乐（根目录 skin/bgm.mp3）
    private AudioHandle bgmPlayer;   // 普通设备=MediaPlayer，峰米等=ExoPlayer（均用抽象操作）
    private boolean bgmStarting; // 后台正在准备 BGM，避免重复提交
    private boolean bgmPausedByPlayback; // 播放歌曲时暂停，返回后恢复（保留进度）
    private boolean bgmPlayingOnPause;   // 播放页暂停遮罩期间：BGM 以 30% 音量播放
    private boolean songLoading;         // 正在显示歌曲准备页：BGM 必须保持静音，onResume 也不能恢复
    private final Handler bgmFadeHandler = new Handler(Looper.getMainLooper());
    private Runnable bgmFadeTask;         // 当前 BGM 淡入/淡出任务，切换时先取消
    private float bgmCurVol = 1f;         // BGM 当前音量（MediaPlayer 无 getter，自行记录）
    private MediaDataSource bgmSource;
    private volatile int bgmGeneration;
    private SmbFile bgmSmb;          // SMB 共享里找到的 bgm.mp3
    private Uri bgmUri;              // SAF 本地文件夹里找到的 bgm.mp3
    private File bgmFile;            // File 本地曲库里找到的 bgm.mp3
    private static final String PREF_BGM = "bgm";
    private static final String KEY_BGM_ON = "on";
    private long lastBackPressMs;   // 主界面双击返回退出：第一次只提示
    private static final int REQ_STORAGE = 42;   // 运行时存储权限请求码
    private com.ggdd.joytest.JoyInput joyInput;
    private final boolean[] joyOnline = new boolean[2];
    private boolean joyPermissionRequested;
    private static final String JOY = "JOY";
    private static final int REQ_BT = 43;        // 运行时蓝牙/定位权限请求码
    private Runnable pendingAfterPermission;    // 授权成功后要继续执行的动作（如打开本地浏览器）
    private Runnable pendingAfterBtPermission;  // 蓝牙权限授权后继续（体感设置）
    private CrashLogServer crashServer;         // 局域网崩溃日志查看服务
    private SongAdminServer songAdmin;            // 局域网歌曲管理后台（TCP 8897）
    private boolean inCrashLog;                 // 当前在崩溃日志页
    private java.util.ArrayList<Button> crashButtons = new java.util.ArrayList<>();
    private int crashFocus = 0;
    private String scanUser = "", scanPass = ""; // 扫描时填的账号密码，供需要认证的共享预填
    private boolean bgmOn() {
        return getSharedPreferences(PREF_BGM,0).getBoolean(KEY_BGM_ON,true);
    }

    /** 是否已获得读取本地存储的权限（targetSdk 28 需运行时申请）。 */
    private boolean hasStoragePermission() {
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 确保有存储权限再执行 action；没有就弹系统授权，授权结果在 onRequestPermissionsResult 里续跑。 */
    private void withStorage(Runnable action) {
        if (hasStoragePermission() || Build.VERSION.SDK_INT < 23) { action.run(); return; }
        pendingAfterPermission = action;
        requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
    }

    /** 蓝牙相关权限：Android 12+ 要 BLUETOOTH_SCAN/CONNECT，旧系统要定位权限。 */
    private boolean hasBtPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void withBtPermission(Runnable action) {
        if (hasBtPermission() || Build.VERSION.SDK_INT < 23) { action.run(); return; }
        pendingAfterBtPermission = action;
        if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT);
        } else {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_BT);
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_BT) {
            Runnable next = pendingAfterBtPermission;
            pendingAfterBtPermission = null;
            boolean ok = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
            if (ok) { if (next != null) next.run(); }
            else Toast.makeText(this, "未获得蓝牙权限，无法扫描手柄", Toast.LENGTH_LONG).show();
            return;
        }
        if (req != REQ_STORAGE) return;
        Runnable next = pendingAfterPermission;
        pendingAfterPermission = null;
        boolean ok = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
        if (ok) {
            if (next != null) next.run();
        } else {
            Toast.makeText(this, "未获得存储权限，无法读取本地文件夹", Toast.LENGTH_LONG).show();
            if (next != null) settings(false);
        }
    }

    // 曲库来源分开存：SMB 凭据走 ShareConfig（加密），本地路径单独存，互不覆盖。
    private static final String PREF_SOURCE = "source";
    private static final String KEY_LOCAL_PATH = "local_path";
    private static final String KEY_WEBDAV = "webdav_cfg";  // url|user|pass
    private WebDavSource.Config webdavCfg;                // 当前连接的 WebDAV 配置
    private void saveLocalSource(String path) {
        getSharedPreferences(PREF_SOURCE, 0).edit().putString(KEY_LOCAL_PATH, path).apply();
    }
    private String loadLocalSource() {
        return getSharedPreferences(PREF_SOURCE, 0).getString(KEY_LOCAL_PATH, null);
    }
    private void clearLocalSource() {
        getSharedPreferences(PREF_SOURCE, 0).edit().remove(KEY_LOCAL_PATH).apply();
    }
    /** WebDAV 配置持久化：url|user|pass（密码明文存本地私有目录，与 SMB 凭据同级信任模型）。 */
    private void saveWebDav(String url, String user, String pass) {
        String v = url + "|" + (user == null ? "" : user.replace("|", "")) + "|" + (pass == null ? "" : pass.replace("|", ""));
        getSharedPreferences(PREF_SOURCE, 0).edit().putString(KEY_WEBDAV, v).apply();
        webdavCfg = new WebDavSource.Config(url, user, pass, getCacheDir());
    }
    private String[] loadWebDav() {
        String v = getSharedPreferences(PREF_SOURCE, 0).getString(KEY_WEBDAV, null);
        if (v == null || v.isEmpty()) return null;
        String[] p = v.split("\\|", -1);
        if (p.length < 3) return null;
        return new String[]{p[0], p[1], p[2]};
    }

    private WebDavSource.Config webdav() {
        if (webdavCfg != null) return webdavCfg;
        String[] c = loadWebDav();
        if (c == null) return null;
        webdavCfg = new WebDavSource.Config(c[0], c[1], c[2], getCacheDir());
        return webdavCfg;
    }
    private boolean isWebDavRef(SongRef r) { return r != null && r.webdavUrl != null; }

    /** 当前曲库来源的一行描述：存储方式 + 位置，用于“游戏文件设置”页顶部显示。 */
    private String currentSourceLine() {
        String local = loadLocalSource();
        if (local != null && local.startsWith("file://")) {
            String p = local.substring(7);
            String kind = p.toLowerCase(Locale.ROOT).contains("emulated") ? "本地文件夹（内部存储）" : "移动存储（USB / SD 卡）";
            return "当前来源：" + kind + "　位置：" + p;
        }
        try {
            String[] c = ShareConfig.load(this);
            if (c != null && c[0] != null && c[0].startsWith("smb://") && !c[0].isEmpty()) {
                return "当前来源：局域网共享（NAS）　位置：" + c[0]
                        + (c[2] != null && !c[2].isEmpty() ? "　已保存密码" : "　未保存密码");
            }
        } catch (Exception ignored) {}
        String[] wd = null;
        try { wd = loadWebDav(); } catch (Exception ignored) {}
        if (wd != null && wd[0] != null && !wd[0].isEmpty())
            return "当前来源：网络云盘（WebDAV）　位置：" + wd[0];
        return "当前来源：尚未设置";
    }

    // 主题：配色 + 循环视频背景（skin/<主题名>/skin.json、bg.mp4、bgm.mp3）
    private SkinTheme theme = new SkinTheme();
    private File themeBgFile;               // 已从共享/SAF 复制到本地缓存的 bg.mp4
    private SkinTheme.VideoBgView bgView;
    private FrameLayout screenContainer;    // 当前屏幕容器，供异步背景挂到底层
    private SmbFile themeRootSmb;
    private Uri themeTreeUri;
    private File localRoot;                 // 曲库本地根路径（跨品牌，不依赖 SAF）
    private final ArrayList<String> themeNames = new ArrayList<>();

    private boolean songStarted;
    private boolean introJumpDone;     // 开头静音只需 seek 一次：防 STATE_READY 反复回调导致无限 seek
    private boolean introSeekPending;  // seek 到前奏起点后，等该落点首帧真正渲染出来再开播，避免画面卡顿/声画错位
    private boolean introReadyStarted; // 首帧后已启动“等视频真正走起来”的检测
    private Runnable videoStableRun;   // 等视频位置推进的检测任务（切歌/退出要取消）
    private boolean playPaused;        // 暂停标志：暂停时对齐 tick 不推进，避免静音/前奏被跳过
    private FrameLayout playbackFrame; // 播放页根容器，用于叠加暂停遮罩
    private View pauseOverlay;
    private boolean showPause;         // 暂停遮罩是否正在显示
    private Button[] pauseButtons;     // 暂停菜单按钮：[0]重播 [1]播放 [2]收藏 [3]下一首(仅全曲随机) [末]退出
    private int pauseSel;              // 暂停菜单当前光标
    private int pauseNextIdx = -1;     // 暂停菜单中“下一首”的下标（-1=当前不是全曲随机模式，无此按钮）
    private SongRef playingRef;        // 当前播放曲目，供“重播”重新打开
    private View prepareBox;           // 准备页封面+歌名文字容器
    private boolean prepareSkipEnterAnim; // 从选角页过场已预览过封面：准备页直接到位
    private Bitmap prepareCoverGlowCache; // 过场预览已合成的带发光封面，准备页直接复用（避免中间空一帧闪一下）
    private String prepareCoverGlowKey;   // 该缓存对应的歌曲 key
    private long prepareEnterMs;       // 进入准备页时刻
    private Runnable prepareFadeRun;   // 黑遮罩淡出后、封面文字停留一会再淡出的任务（切歌/退出时取消）
    private TextureView playbackTexture; // 游戏视频画面
    private CenterOutFadeView coverBlackLayer; // 盖在游戏视频上的黑遮罩：首帧后从中间向两边淡出
    private ValueAnimator maskFadeAnim;        // 当前黑遮罩中间向两边淡出动画
    // 黑遮罩淡出、露出视频后，封面文字继续停留的时长（随后 1 秒淡出）
    private static final long COVER_HOLD_AFTER_MASK_MS = 0L;
    // 视频已 seek 到倒数起点(introDelayMs)，跳过开头空白；落点首帧渲染后前奏音立即接入，
    // 与画面严格同步。主歌在 videoOffsetMs 接入时 beginSong() 停掉前奏音。
    private final Runnable introAlignTick = new Runnable() {
        public void run() {
            if (!active || playPaused || waitingForMedia || backgrounded || songStarted || exoPlayer == null || introPlayer == null) return;
            if (!introPlayer.isPlaying()) {
                Log.i(TAG, "INTRO START at video pos=" + exoPlayer.getCurrentPosition() + "ms (after seek)");
                introPlayer.start();
            }
        }
    };
    private final Runnable musicAlignTick = new Runnable() {
        public void run() {
            if (!active || playPaused || waitingForMedia || backgrounded || songStarted || exoPlayer == null || audio == null) return;
            long videoPos = exoPlayer.getCurrentPosition();
            if (videoPos >= videoOffsetMs) {
                Log.i(TAG, "MUSIC START at video pos=" + videoPos + "ms (target=" + videoOffsetMs + "ms)");
                beginSong();
            } else {
                ui.postDelayed(this, 16);
            }
        }
    };
    // 前奏阶段也要按帧刷新：版本 logo 从进入播放就显示，歌词在第一句前 3 秒淡入。
    private final Runnable introFrameTick = new Runnable() {
        public void run() {
            if (!active || songStarted || timeline == null) return;
            timeline.invalidate();
            ui.postDelayed(this, 16);
        }
    };
    private boolean hasIntro;          // 本首歌是否有前奏（有才做歌词/横线淡入）
    private long songFadeStart;        // 正式歌曲开始时刻
    private long firstLyricMs = -1;    // 第一个歌词字的时间点(ms)：用于提前3秒淡入
    private int playOriginal = 0;      // 当前播放歌曲的原始版本编号：歌词出现前显示对应版本logo
    private long playbackEnterMs;      // 进入播放页时刻：版本 logo 从这里开始淡入
    private int accentColor = 0xffff2d78; // 歌词高亮+红线统一强调色（随机或预设）

    // 界面设置：提示大小倍数、歌词/彩线颜色
    private static final String PREF_UI = "ui_settings";
    private static final String KEY_FIGURE_SCALE = "figure_scale";  // 存 100~145，表示 1.00~1.45
    private static final String KEY_COLOR_MODE = "color_mode";      // 0=随机 1=固定预设 2=主题色
    private static final String KEY_FIXED_COLOR = "fixed_color";    // 固定模式下的 ARGB
    private static final int[] FIGURE_SCALES = {115, 125, 135, 145}; // 小/中/大/加大
    private static final String[] FIGURE_NAMES = {"小（1.15）", "中（1.25）", "大（1.35）", "加大（1.45）"};
    // 预设颜色（鲜艳、电视上清晰）：粉、青、黄、橙、紫、绿、蓝、红
    private static final int[] PRESET_COLORS = {
            0xffff2d78, 0xff00e5ff, 0xffffd400, 0xffff9100,
            0xffb388ff, 0xff00e676, 0xff448aff, 0xffff5252
    };
    private static final String[] PRESET_NAMES = {"粉红", "青色", "黄色", "橙色", "紫色", "绿色", "蓝色", "红色"};

    // 解码模式：0=自动(默认) 1=硬件解码优先 2=软件解码优先
    private static final String PREF_DECODE = "decode";
    private static final String KEY_DECODE_MODE = "mode";
    // 音频模式：0=自动(默认，峰米等设备自动用 ExoPlayer) 1=系统播放器 2=ExoPlayer兼容模式
    private static final String PREF_AUDIO = "audio";
    private static final String KEY_AUDIO_MODE = "mode";
    // 侧载视频：开启后优先播放与 IPK 同名的 .video.mp4（转换后的 H.264）
    private static final String PREF_SIDECAR = "sidecar";
    private static final String KEY_SIDECAR_ON = "on";
    private Surface videoOutput;
    private TimelineView timeline;
    private static final int PICTURE_BUDGET = 8 * 1024 * 1024;
    private final android.util.LruCache<String, Bitmap> images =
            new android.util.LruCache<String, Bitmap>(PICTURE_BUDGET) {
                @Override protected int sizeOf(String path, Bitmap image) {
                    return image.getAllocationByteCount();
                }
            };
    private volatile PictoLoader pictures;
    private PictoLoader.Retries pictureRetries;
    private boolean pictureBusy, pictureLowMemory;
    // 封面缓存上限：只保留最近滚入视野的 N 张歌曲封面，滚出视野最久的优先淘汰。
    // 1449 首封面常驻会把 128MB 堆撑满(logcat 已现 OOM)。索引封面 320×160，48 张约 5~10MB。
    // accessOrder=true：get/put 都把节点移到尾部，iterator().next() 即最久未访问的。
    private static final int COVER_CACHE_MAX = 48;
    private final LinkedHashMap<Song, Boolean> coverLru =
            new LinkedHashMap<Song, Boolean>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<Song, Boolean> e) { return false; }
            };
    private volatile boolean active;
    private volatile boolean releasingVideo; // 释放播放器期间：忽略解码器 error，避免误报"视频播放失败"
    private boolean atHome;
    private boolean inSettingsSub;     // 当前是否在设置的子页面（连接设置/解码设置/界面设置）
    private int generation;
    private Ipk archive;
    private ArrayList<Clip> clips = new ArrayList<>();
    private ArrayList<Lyric> lyrics = new ArrayList<>();
    private ArrayList<Line> lyricLines = new ArrayList<>();
    private double[] markers = new double[0];
    private int videoOffsetMs;
    private long introDelayMs;         // 前奏环境音起点（videoStartTime - 倒数），由游戏文件算出
    private float segHalfWidth = 0.04f; // 彩色判定线半宽：1人0.04w、≥2人0.08w（不随白带缩放）
    private double pictoStepMs;
    // 动作图进场：固定提前量，每张图从画面外滑到判定线用恒定时间，
    // 与 BPM 无关；相邻图的屏幕间距 = 速度 × 真实动作间隔，快歌图密、慢歌图疏。
    // 同屏张数：单人4张、2人及以上3张——提前量按人数取值，保证目标张数都进可见区。
    private static final double PICTO_APPROACH_MS = 2600.0;    // 2人及以上：3张同屏
    private static final double PICTO_APPROACH_SOLO_MS = 3300.0; // 单人：4张同屏

    private static final int VISIBLE_CAP = 64; // 仅作数组容量保护，正常永不触顶
    private final RectF pictoRect = new RectF(); // 绘制动作图时复用，避免每帧 new RectF 触发 GC 卡顿
    private final int[] visibleClips = new int[VISIBLE_CAP]; // 一屏可见动作图索引，复用避免每帧分配
    // 开场保护期：主歌音频起点(pos=0)之前的这段时间，动作图不显示、评分槽不计分。
    // 避开封面文字尚未消失时动作图抢先出现的问题；判定/计分/显示统一按音频时间轴过滤。
    private static final long SONG_INTRO_SKIP_MS = 5000L;
    private float pictoAspect; // 动作图最大宽高比，用于统一槽宽，避免各图宽窄不同导致间距忽大忽小
    private int pictoRawH;     // 固定基准：pictogram 原始纹理高度（裁剪前画布统一），不随加载顺序变化

    private String[] cachedCreds;
    private int scanGeneration;
    private ArrayList<SongRef> currentRefs;
    private ArrayList<SongRef> allRefs;    // 完整曲库（收藏页不被筛选后的列表覆盖）
    private String currentLabel;
    private ArrayList<Song> currentSongs;
    private SongAdapter adapter;
    private String adapterLabel;           // 当前 adapter 对应的列表标签，避免不同列表同数量误复用
    private boolean inSearch;              // 当前是否在搜索页
    private boolean inList;                // 当前是否在“列表”页
    private boolean inListDetail;          // 列表页二级：正在看某个版本的歌曲
    private boolean inFavorites;           // 当前是否在收藏页
    private String fullLabel;              // 完整曲库页标签（收藏页不覆盖）
    private GridView songGridView;         // 歌曲/收藏页主列表，用于长按确认识别高亮歌曲
    private String playReturnListKey;      // 播放来源：列表二级的版本 key（返回时回到该版本歌曲页）
    private ArrayList<Song> playReturnListGroup; // 播放来源：列表二级的版本歌曲分组
    private int playReturnPos = -1;        // 播放前的光标位置：返回歌曲页/列表页/搜索页时恢复到这里
    private final HashMap<String, Integer> lastPositions = new HashMap<>(); // 每个列表记住上次光标位置
    private int playReturnSource = 0;      // 播放来源页：1=歌曲页 2=列表二级 3=搜索 4=首页
    private boolean restorePlayPos;        // 本次进入页面是“播放返回”，需要恢复 playReturnPos
    private boolean fromQuickNav;          // 本次流程从左侧「快速」入口进入：返回时直接显示首页（无列表可回）
    private int homeReturnNavIdx = -1;     // 返回显示首页后，左栏要聚焦的按钮索引（设置=6/快速=1；-1=用首页默认焦点）
    private int quickLastIndex = -1;       // 上一首随机下标，避免连着抽到同一首

    private static final String PREF_SONG_SORT = "songsort";
    private static final String KEY_SORT_MODE = "mode";
    private int songSortMode() {
        return getSharedPreferences(PREF_SONG_SORT, 0).getInt(KEY_SORT_MODE, 0) == 2 ? 2 : 0;
    }
    private void saveSongSortMode(int m) { getSharedPreferences(PREF_SONG_SORT, 0).edit().putInt(KEY_SORT_MODE, m).apply(); }
    private int appliedSortMode = -1;      // currentSongs 当前已应用的排序模式：变了必须强制重建，绕开 reuse
    private static final String KEY_SORT_REVERSE = "reverse";
    private boolean songSortReverse() { return getSharedPreferences(PREF_SONG_SORT, 0).getBoolean(KEY_SORT_REVERSE, false); }
    private void saveSongSortReverse(boolean v) { getSharedPreferences(PREF_SONG_SORT, 0).edit().putBoolean(KEY_SORT_REVERSE, v).apply(); }
    private boolean isSongGridPage() {    // 功能键切排序/排序标题只在「歌曲」页生效
        return !active && !inSelectScreen && !atHome && !inList && !inSearch && !inFavorites
                && songGridView != null && songGridView.getParent() != null;
    }
    private boolean isFavGridPage() {     // 收藏页：功能键切收藏顺序（由新到旧/由旧到新）
        return !active && !inSelectScreen && !atHome && !inList && !inSearch && inFavorites
                && songGridView != null && songGridView.getParent() != null;
    }
    private TextView songSortTitleView;
    private TextView songCountView;        // 歌曲页右上角数量文字

    /** 自由导入进度回调（后台扫描线程 → UI）。 */
    private interface ExtraScanProgress {
        void onBegin(int total);       // 发现 total 个新文件，开始导入
        void onImport(int cur, int total, String name); // 正在导入第 cur 个
        void onDone(int added);        // 导入完成
    }
    private int songGridRealCount = -1;      // 当前网格真实歌曲数（不含分组换行占位格），用于 reuse 判断
    // 收藏排序：收藏页按收藏时刻排，0=由新到旧(默认) 1=由旧到新，功能键切换。
    private static final String PREF_FAV_SORT = "favsort";
    private static final String[] FAV_SORT_NAMES = {"由新到旧", "由旧到新"};
    private int favSortMode() { return getSharedPreferences(PREF_FAV_SORT, 0).getInt(KEY_SORT_MODE, 0); }
    private void saveFavSortMode(int m) { getSharedPreferences(PREF_FAV_SORT, 0).edit().putInt(KEY_SORT_MODE, m).apply(); }
    private int appliedFavSortMode = -1;   // 收藏页已应用顺序：变了强制重建，绕开 reuse

    // 长按方向键连续导航：歌曲/列表/搜索页长按上/下=连续按；搜索页左/右也算。
    private static final long LP_HOLD_DELAY_MS = 300L;  // 按住多久开始连发
    private static final long LP_REPEAT_MS = 60L;       // 连发间隔
    private final Handler lpHandler = new Handler(Looper.getMainLooper());
    private Runnable lpRunnable = null;                 // 正在连发的任务（null=未连发）
    private int lpKey = -1;                             // 当前连发的导航键
    private Runnable ddRepeatAction;                    // 数据驱动页连发动作（非空时定时器执行它而非注入原生键）

    private String searchQuery = "";        // 搜索页已输入的首字母
    private SearchSongAdapter searchAdapter; // 搜索结果列表（与歌曲列表分开，封面加载各自刷新）
    private GridView searchResultGrid;        // 搜索结果视图，输入变化时重新绑定 adapter
    // 搜索用自己的一份曲库数据，绝不能覆盖 currentSongs：歌曲页 adapter 持有的是打乱后的
    // currentSongs，若搜索把它重建成未打乱的新 list，返回歌曲页时 reuse=true 不重建 adapter，
    // 界面显示旧打乱列表的 A 歌、点击却从新 list 取到 B 歌（曲库随机点 A 进 B 的根因）。
    private ArrayList<Song> searchSongs;

    // 收藏：SharedPreferences 保存 uid（索引曲）/路径+舞谱（普通曲）的稳定键
    private static final String PREF_FAVORITES = "favorites";
    private static final String KEY_FAVORITES = "keys";
    private static final String PREF_FAV_TIMES = "favtimes";  // 收藏时刻：key -> 收藏时间戳ms（供收藏排序）
    private static final String PREF_SCORES = "songscores";   // 每首歌本地记录的最高分（key 同收藏键）
    private static final String PREF_SCORE_META = "scoreMeta";     // 最高分对应的生成时间戳(ms)
    private static final String PREF_SCORE_HISTORY = "scoreHistory"; // 每局分数历史：JSON数组 [{score,ts}]，供后续网络提交/排名
    private static final int MAX_SCORE_RECORDS = 100;              // 每首歌最多保留的历史条数

    private static final String PREF_WORKOUT = "workout";
    private static final String KEY_WORKOUT_HISTORY = "history";
    private static final String KEY_WORKOUT_WEIGHT = "weightKg";
    private static final int MAX_TREND_POINTS = 720;                // 趋势点上限（约每 2 秒一点，2 分钟采样上限保护）
    private static final int MAX_WORKOUT_RECORDS = 500;
    private static final float WORKOUT_MET = 7.5f;                 // 中等强度舞蹈 MET（无心率/无档案时的兜底强度）
    /** 燃脂按身高/体重/年龄/性别算基础代谢，有实时心率再叠加心率强度。
     *  Mifflin-St Jeor：BMR=10×kg + 6.25×cm - 5×岁 + (男+5 / 女-161 / 未设置取男女中值-78)。
     *  无心率：千卡 = (BMR/24)×舞蹈MET(7.5)×小时。
     *  有心率：HRmax=208-0.7×岁，强度系数=1+6.5×(心率/HRmax)（限幅1~13），千卡=(BMR/24)×强度×小时。
     *  hr<=0 表示无心率，走无心率分支；缺档案参数用中立缺省值(60kg/170cm/30岁)。 */
    private static int calcWorkoutKcal(PlayerCard card, int hr, long durMs) {
        if (durMs <= 0) return 0;
        int kg = (card != null && card.weightKg > 0) ? card.weightKg : 60;
        int cm = (card != null && card.heightCm > 0) ? card.heightCm : 170;
        int age = (card != null && card.age > 0) ? card.age : 30;
        int gender = (card != null) ? card.gender : 0;
        float sexConst = (gender == 1) ? 5f : (gender == 2) ? -161f : -78f; // 男 / 女 / 未设置取中值
        float bmr = 10f * kg + 6.25f * cm - 5f * age + sexConst;   // 基础代谢 kcal/天
        float perHour = bmr / 24f;                                  // 静息每小时 kcal
        float intensity = WORKOUT_MET;                              // 默认舞蹈强度
        if (hr > 0) {
            float hrMax = 208f - 0.7f * age;
            if (hrMax < 60f) hrMax = 60f;
            intensity = 1f + 6.5f * (hr / hrMax);
            if (intensity < 1f) intensity = 1f;
            if (intensity > 13f) intensity = 13f;                  // 心率异常过高时限幅
        }
        return Math.round(perHour * intensity * (durMs / 3_600_000f));
    }
    private long workoutStartMs;                                   // 本局计时起点（进入播放页）
    private long workoutPauseAccumMs;                              // 本局累计暂停时长
    private long workoutPauseStartMs;                              // 本次暂停开始时刻，0=未暂停
    private boolean inWorkoutSub;                                  // 运动记录首页/子页标记
    private String workoutCalDay;                                  // 运动日历：null=月视图，非 null=选中日(yyyy-MM-dd)详情
    private java.util.Calendar workoutCalMonth;                    // 运动日历当前显示月份
    // 多人运动HUD：每个玩家按自己档案算卡路里，按 pid 缓存，避免每帧查卡库。
    private final java.util.HashMap<Integer, PlayerCard> sportHudCardsByPid = new java.util.HashMap<>();
    private final Paint sportIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // 本地档案按手柄加入顺序绑定，与角色位置独立。
    private static final String PREF_PLAYER_CARDS = "playerCards";
    private static final String KEY_CARDS_JSON = "cards";          // JSON数组 [{id,name,color,avatar}]
    private final HashSet<String> favoriteKeys = new HashSet<>();
    private final HashMap<String, Long> favoriteTimes = new HashMap<>(); // 收藏时刻 key->ms（收藏排序用）
    // 收藏改由暂停页“收藏/取消收藏”按钮完成（toggleFavoriteRef）。
    private final ArrayList<SongAdapter> listGroupAdapters = new ArrayList<>(); // 列表页各版本的封面适配器
    private ScrollView listScrollView; // 列表页外层滚动容器，用于让选中项保持可见
    // 角标图标缓存：版本 logo / 难度 vX / 人数 pX，按相对路径复用同一 Bitmap
    private final HashMap<String, Bitmap> iconCache = new HashMap<>();
    private final HashSet<String> iconLoading = new HashSet<>();
    // 玩家档案头像缓存：key 为 avatar 字符串（data URI 或皮肤相对路径），随卡库下发即时刷新。
    private final HashMap<String, Bitmap> avatarCache = new HashMap<>();
    private volatile VersionAdapter versionAdapter; // 列表一级版本入口适配器（图标加载后刷新）

    /** 取玩家档案头像 Bitmap：data URI 直接解码缓存；皮肤相对路径走 iconCache 异步加载。返回 null 表示暂无。 */
    private Bitmap avatarBitmap(String avatar) {
        if (avatar == null || avatar.isEmpty()) return null;
        Bitmap hit = avatarCache.get(avatar);
        if (hit != null) return hit;
        if (avatar.startsWith("data:image")) {
            try {
                int comma = avatar.indexOf(',');
                if (comma < 0) return null;
                byte[] bytes = android.util.Base64.decode(avatar.substring(comma + 1), android.util.Base64.DEFAULT);
                Bitmap src = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (src == null) return null;
                // 统一裁成透明正圆：方形头像直接裁圆；旧圆图 JPEG 的黑角会被裁掉。
                Bitmap bmp = avatarRound(src);
                if (bmp != src) src.recycle();
                avatarCache.put(avatar, bmp);
                return bmp;
            } catch (Exception e) { return null; }
        }
        // 皮肤相对路径：直接同步解码（头像图小，且卡库变更不频繁），同时塞进 iconCache 复用
        Bitmap b = iconCache.get(avatar);
        if (b == null) {
            b = readIcon(avatar);
            if (b == null) b = readIcon(themeDirRel() + avatar);
            if (b != null) { iconCache.put(avatar, b); avatarCache.put(avatar, b); }
        }
        return b;
    }

    /** 取指定像素的圆形头像 Drawable（首页切卡标签左侧用）；无头像返回 null。 */
    private android.graphics.drawable.Drawable tabAvatarDrawable(String avatar, int sizePx) {
        Bitmap b = avatarBitmap(avatar);
        if (b == null) return null;
        Bitmap scaled = b.getWidth() == sizePx && b.getHeight() == sizePx
                ? b : Bitmap.createScaledBitmap(b, sizePx, sizePx, true);
        android.graphics.drawable.BitmapDrawable d =
                new android.graphics.drawable.BitmapDrawable(getResources(), scaled);
        d.setBounds(0, 0, sizePx, sizePx);
        return d;
    }

    /** 把头像源图裁成透明正圆（圆外 alpha=0，露出底色球，无黑角）。半径缩 0.5px 消掉抗锯齿黑边。 */
    private static Bitmap avatarRound(Bitmap src) {
        int px = Math.min(src.getWidth(), src.getHeight());
        Bitmap out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        out.eraseColor(0x00000000);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        BitmapShader sh = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        p.setShader(sh);
        float scale = Math.max(px / (float) src.getWidth(), px / (float) src.getHeight());
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate((px - src.getWidth() * scale) / 2f, (px - src.getHeight() * scale) / 2f);
        sh.setLocalMatrix(m);
        c.drawCircle(px / 2f, px / 2f, px / 2f - 0.5f, p);
        return out;
    }

    /** 冠军头像头顶佩戴的金色王冠：纯 Canvas 绘制（TV 禁 emoji），底部为向下凸的弧线以贴合圆形头顶部，整体右倾佩戴。
     *  带深色描边保证任意背景可见；位图四周留白避免旋转/描边被裁。 */

    private static final int PICK_FOLDER = 1;
    private static final int PICK_SKIN_ZIP = 7;  // 导入 ZIP 皮肤
    private static final String[] COVER_SUFFIXES = {"_cover_generic.tga.ckd", "_cover_online.tga.ckd"};

    static final class SongRef {
        final String name;
        final SmbFile smb;
        final Uri uri;
        final File localFile;        // 本地文件路径来源（跨品牌，不依赖 SAF）
        final SmbFile videoSmb;
        final Uri videoUri;
        final File videoFile;        // 本地侧载视频
        final String mapDir;
        LegacyLibrary.Chart legacy;
        Map<String, LegacyLibrary.Playlist> playlists;
        boolean duplicateTitle;
        boolean readOnly() { return legacy != null && legacy.readOnly; }
        final boolean isJdtv;
        String webdavUrl;   // WebDAV 曲包地址
        // 索引模式：元数据与封面直接从 song_index.json 预先填充，无需打开 IPK
        String idxId;     // 舞谱 id（如 cn_hello）：同歌不同版本共享，用于歌曲识别/分数聚合
        String idxUid;    // 绝对唯一记录键（id + 路径hash）：联网提交分数用
        String idxTitle, idxArtist, idxYear, idxOriginal, idxCoach, idxDifficulty, idxSweat;
        String originalName; // 原始版本对应的名称（来自 versions.json，如 9999→舞力全开：遗迹）
        String idxCover;  // 封面相对 list/ 的路径，如 covers/0001.jpg
        boolean fromIndex;
        SongRef(String name, SmbFile smb, Uri uri, SmbFile videoSmb, Uri videoUri, String mapDir) {
            this(name, smb, uri, null, videoSmb, videoUri, null, mapDir, false);
        }
        SongRef(String name, SmbFile smb, Uri uri, SmbFile videoSmb, Uri videoUri, String mapDir, boolean isJdtv) {
            this(name, smb, uri, null, videoSmb, videoUri, null, mapDir, isJdtv);
        }
        /** 本地文件路径来源：跨品牌通用，不依赖 SAF/DocumentsUI。 */
        SongRef(String name, File localFile, File videoFile, String mapDir, boolean isJdtv) {
            this(name, null, null, localFile, null, null, videoFile, mapDir, isJdtv);
        }
        SongRef(String name, SmbFile smb, Uri uri, File localFile, SmbFile videoSmb, Uri videoUri,
                File videoFile, String mapDir, boolean isJdtv) {
            this.name = name; this.smb = smb; this.uri = uri; this.localFile = localFile;
            this.videoSmb = videoSmb; this.videoUri = videoUri; this.videoFile = videoFile;
            this.mapDir = mapDir; this.isJdtv = isJdtv;
        }
        /** WebDAV 来源：远端文件 URL 作为随机读的句柄。 */
        static SongRef webdav(String name, String url, String mapDir, boolean isJdtv) {
            SongRef r = new SongRef(name, null, null, null, null, null, null, mapDir, isJdtv);
            r.webdavUrl = url;
            return r;
        }
        SongRef fromIndex(String title, String artist, String year, String coach) {
            this.fromIndex = true;
            this.idxTitle = title; this.idxArtist = artist;
            this.idxYear = year; this.idxCoach = coach;
            return this;
        }
    }

    private static boolean isPackage(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".ipk") || n.endsWith(".jdtv");
    }

    /** 判断路径是否命中 skin/任意主题名/bgm.mp3 或 skin/bgm.mp3（大小写不敏感，兼容反斜杠）。 */
    private static boolean isBgmPath(String path) {
        if (path == null) return false;
        String p = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (p.endsWith("/skin/bgm.mp3")) return true;
        // skin/default/bgm.mp3、skin/christmas/bgm.mp3 ... 任意主题名
        int i = p.lastIndexOf("/skin/");
        if (i < 0) return false;
        String rest = p.substring(i + 6); // 去掉 "/skin/"
        return rest.endsWith("/bgm.mp3") && !rest.substring(0, rest.length() - 8).contains("/");
    }

    private static String sidecarName(String ipk) {
        return ipk.endsWith(".ipk") ? ipk.substring(0, ipk.length() - 4) + ".video.mp4" : null;
    }

    private static String sidecarName(String ipk, String mapDir) {
        String base = sidecarName(ipk);
        if (base == null || mapDir == null || mapDir.isEmpty()) return base;
        return base.substring(0, base.length() - 4) + "." + shortMap(mapDir) + ".mp4";
    }

    /**
     * 侧载候选名（按优先级）：同一目录下与 IPK 同名/近似名的视频文件都接受。
     * 命中任意一个即认为该歌曲有侧载视频，避免命名规则太严导致匹配不到。
     */
    private static String[] sidecarCandidates(String ipk, String mapDir) {
        ArrayList<String> out = new ArrayList<>();
        String base = ipk.endsWith(".ipk") ? ipk.substring(0, ipk.length() - 4) : ipk;
        String map = (mapDir == null || mapDir.isEmpty()) ? null : shortMap(mapDir);
        // 1) 转换脚本 build_sidecars.py 的真实命名：xxx.<map>.video.mp4（map 在 video 前）
        if (map != null) out.add(base + "." + map + ".video.mp4");
        // 2) 其它常见规则：xxx.video.mp4 / xxx.video.<map>.mp4
        out.add(base + ".video.mp4");
        if (map != null) out.add(base + ".video." + map + ".mp4");
        // 3) 同名直接加扩展：xxx.mp4 / xxx.mkv / xxx.webm
        out.add(base + ".mp4");
        out.add(base + ".mkv");
        out.add(base + ".webm");
        // 3) 同名 + 舞谱名：xxx.<map>.mp4 等
        if (map != null) {
            out.add(base + "." + map + ".mp4");
            out.add(base + "." + map + ".mkv");
        }
        return out.toArray(new String[0]);
    }

    private static String shortMap(String dir) {
        String[] parts = dir.split("/");
        for (int i = parts.length - 1; i >= 0; i--) if (!parts[i].isEmpty()) return parts[i];
        return "歌曲";
    }

    static final class Song {
        SongRef ref;
        String title = "读取中…", artist = "", mapName = "", versionName = "";
        int year, coaches;
        int original;    // 原始版本编号（封面左上角版本 logo 用）
        int difficulty;
        boolean diffUnknown;
        String albumHeading;
        Bitmap cover;
        boolean loaded;
        boolean coverLoading; // 是否已提交加载任务（防止 getView 重复提交）
        boolean placeholder;  // 分组换行占位：不显示/不可点/不聚焦，仅把下一组顶到新行行首
    }

    static final class Clip {
        double start, end; String path; int side;
        double enterPosMs = -1; // 首次具备绘制条件（图已解码）时的音乐位置；-1=未入场
        boolean entersLate;     // 首次可画时匀速位置已在画面内 = 解码晚/刚腾出名额，需从画面外补入
    }
    static final class Lyric { double start, end; String value; boolean lineEnd; }
    static final class Line {
        final StringBuilder text = new StringBuilder();
        final ArrayList<Lyric> words = new ArrayList<>();
        double first = -1, last;
    }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        applyFullscreen();             // 沉浸式全屏：隐藏系统状态栏/导航栏
        applyResolutionScale();        // 1920x1080 基准等比缩放，必须在任何 UI 创建之前
        CrashReporter.install(this);   // 全局崩溃捕获：闪退前把堆栈写入文件，供分享排查
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
                if (info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    if (type.toLowerCase(Locale.ROOT).contains("vp9")) {
                        Log.d("JustDanceTV", "VP9 decoder: " + info.getName() + " / " + type);
                    }
                }
            }
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        cleanLegacyCache();
        loadFavorites();
        loadPlayerCards();   // 玩家档案库：本地持久化，首启生成默认卡
        work.execute(() -> {
            String[] saved = null;
            try { saved = ShareConfig.load(this); } catch (Exception ignored) {}
            final String[] result = saved;
            ui.post(() -> {
                // file:// 属于本地曲库，迁移后从 SMB 表单中清除该路径。
                if (result != null && result[0] != null && result[0].startsWith("file://")) {
                    saveLocalSource(result[0]);
                    try { ShareConfig.save(MainActivity.this, "", "", ""); } catch (Exception ignored) {}
                }
                String localPath = loadLocalSource();
                if (localPath != null && !localPath.isEmpty()) {
                    cachedCreds = new String[]{localPath, "", ""};
                    connect(localPath, "", "", true);
                } else if (result != null && result[0] != null && result[0].startsWith("smb://")
                        && !result[0].isEmpty()) {
                    cachedCreds = result;
                    connect(result[0], result[1], result[2], true);
                } else {
                    // 已保存的 WebDAV 配置必须启动自动重连，
                    // 否则会被误判为「首次使用」重新弹来源设置，每次进游戏都要重设读取方式。
                    String[] wd = null;
                    try { wd = loadWebDav(); } catch (Exception ignored) {}
                    if (wd != null && wd[0] != null && !wd[0].isEmpty()) {
                        cachedCreds = wd;
                        connectWebDav(wd[0], wd[1], wd[2], true);
                    } else {
                        cachedCreds = result;
                        discover("", "", true);
                    }
                }
            });
        });
        // 若上次异常退出，提示可扫码查看崩溃日志（不打断正常启动流程）
        final String crashFile = CrashReporter.lastCrashFile(this);
        if (crashFile != null) {
            ui.postDelayed(() -> showCrashNotice(new File(crashFile).getName()), 1200);
        }
    }

    /** 上次崩溃后的轻提示：不强制，用户可选去看日志或忽略。 */
    private void showCrashNotice(String name) {
        try {
            gameDialog("检测到上次异常退出",
                    "已保存崩溃日志：" + name + "\n可在 设置 → 崩溃日志 扫码查看并复制。", null,
                    new String[]{"查看日志", "忽略"},
                    new Runnable[]{ () -> crashLogScreen(), () -> CrashReporter.clearLastCrash(this) });
        } catch (Exception ignored) {}
    }
    private void cleanLegacyCache() {
        work.execute(() -> {
            File dir = new File(getCacheDir(), "song");
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) f.delete();
            if (files != null) dir.delete();
        });
    }

    private TextView text(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextColor(theme.cText); t.setTextSize(size);
        return t;
    }

    /** 页面标题使用普通字重和深色阴影。
     *  阴影色固定深黑半透明，不跟主题的浅色 cover 阴影走，保证任意主题下都看得见过渡阴影。
     *  位图内容相对左边缘内缩 pad，用 translationX 抵消，保证标题文字与下方说明文字/按钮左边缘在同一竖线。 */
    private ImageView shadowTitle(String s, int sizeDp) {
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(shadowTitleBmp(s, sizeDp));
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_START);
        iv.setTranslationX(-(dp(10) + dp(2))); // 抵消位图左内缩，与其它文字/按钮左对齐统一
        return iv;
    }

    /** 评分页文字统一渲染：主题文字色 theme.cText + 深黑半透明羽化阴影。
     *  左上“本局评分”、右上歌名/歌手、左下倒计时共用此函数，颜色/阴影/字重完全一致。 */
    private Bitmap shadowTitleBmp(String s, int sizeDp) {
        float size = dp(sizeDp);
        Paint m = new Paint(Paint.ANTI_ALIAS_FLAG); // 普通字重
        m.setTextSize(size);
        float w = m.measureText(s);
        int sh = dp(2);
        int pad = dp(10) + sh;
        Paint.FontMetrics fm = m.getFontMetrics();
        int bw = Math.max(1, (int) Math.ceil(w) + pad * 2);
        int bh = Math.max(1, (int) Math.ceil(fm.descent - fm.ascent) + pad * 2);
        Bitmap out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        float x = pad, y = pad - fm.ascent;
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setTextSize(size); shadow.setColor(0x99000000);
        shadow.setMaskFilter(new BlurMaskFilter(dp(3), BlurMaskFilter.Blur.NORMAL));
        c.drawText(s, x + sh, y + sh, shadow);
        Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
        core.setTextSize(size); core.setColor(theme.cText);
        c.drawText(s, x, y, core);
        return out;
    }

    /** 分数描边文字位图：白色描边 + 彩字。避开小米6.0 会 native 崩的 setShadowLayer。 */
    private Bitmap outlinedScoreText(String s, int color) {
        int size = dp(22);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setFakeBoldText(true);
        int pad = dp(7);
        int w = (int) Math.ceil(p.measureText(s)) + pad * 2;
        int h = size + pad * 2;
        Bitmap b = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float x = pad, y = pad + size * 0.86f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(6));
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(Color.WHITE);
        c.drawText(s, x, y, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawText(s, x, y, p);
        return b;
    }

    /** 星级五星位图：外深色描边+内白描边(任意背景都显眼)+按档位填充色。百万星玫红→金渐变炫彩。避开会崩的 setShadowLayer。 */
    private Bitmap outlinedStarBitmap(String s, int lv) {
        return outlinedStarBitmap(s, lv, dp(15));
    }

    /** 可指定字号大小的星级位图（评分页用大号）：描边宽度按字号等比缩放。 */
    private Bitmap outlinedStarBitmap(String s, int lv, int size) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setFakeBoldText(true);
        int pad = Math.max(dp(6), (int) (size * 0.5f));
        int w = (int) Math.ceil(p.measureText(s)) + pad * 2;
        int h = size + pad * 2;
        Bitmap b = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float x = pad, y = pad + size * 0.86f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        // 外圈深色描边：浅色封面上也能看清
        p.setStrokeWidth(size * 0.6f);
        p.setColor(0x99000000);
        c.drawText(s, x, y, p);
        // 内圈白描边
        p.setStrokeWidth(size * 0.27f);
        p.setColor(Color.WHITE);
        c.drawText(s, x, y, p);
        p.setStyle(Paint.Style.FILL);
        if (lv == 7) {
            android.graphics.LinearGradient g = new android.graphics.LinearGradient(
                    0, 0, w, 0, new int[]{0xffff4fb0, 0xffffcc33, 0xffff4fb0}, null,
                    android.graphics.Shader.TileMode.CLAMP);
            p.setShader(g);
            c.drawText(s, x, y, p);
            p.setShader(null);
        } else {
            p.setColor(starColor(lv));
            c.drawText(s, x, y, p);
        }
        return b;
    }

    /** 五星帧缓存：按档位缓存"光照扫过"动画的各帧，避免滚动时重复生成。 */
    private final HashMap<Integer, Bitmap[]> starFrameCache = new HashMap<>();

    /** 生成带光照扫过动画的五星 Drawable（帧动画，循环播放）。 */
    private android.graphics.drawable.AnimationDrawable animatedStars(int lv) {
        Bitmap[] frames = starFrameCache.get(lv);
        if (frames == null) {
            String txt = lv >= 5 ? "★★★★★" : starLabel(lv);
            Bitmap base = outlinedStarBitmap(txt, lv);
            int n = 14;
            frames = new Bitmap[n];
            int w = base.getWidth(), h = base.getHeight();
            for (int i = 0; i < n; i++) {
                Bitmap f = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(f);
                c.drawBitmap(base, 0, 0, null);
                // 光带从左到右扫过：白色渐变只叠在已有像素上(SRC_ATOP)
                float cx = -w * 0.5f + (i / (float) (n - 1)) * w * 2f;
                Paint gp = new Paint(Paint.ANTI_ALIAS_FLAG);
                android.graphics.LinearGradient g = new android.graphics.LinearGradient(
                        cx - w * 0.3f, 0, cx + w * 0.3f, 0,
                        new int[]{0x00ffffff, 0xe0ffffff, 0x00ffffff}, null,
                        android.graphics.Shader.TileMode.CLAMP);
                gp.setShader(g);
                gp.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP));
                c.drawRect(0, 0, w, h, gp);
                frames[i] = f;
            }
            starFrameCache.put(lv, frames);
        }
        android.graphics.drawable.AnimationDrawable ad = new android.graphics.drawable.AnimationDrawable();
        for (Bitmap f : frames)
            ad.addFrame(new android.graphics.drawable.BitmapDrawable(getResources(), f), 85);
        ad.setOneShot(false);
        return ad;
    }

    private Drawable selector(int normal, int focus, int pressed) {
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_focused, android.R.attr.state_selected}, new ColorDrawable(focus));
        d.addState(new int[]{android.R.attr.state_selected}, new ColorDrawable(focus));
        d.addState(new int[]{android.R.attr.state_focused}, new ColorDrawable(focus));
        d.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(pressed));
        d.addState(new int[]{}, new ColorDrawable(normal));
        return d;
    }

    /** 底色上可读的文字色：深底(如 cAccent 蓝)用白字，浅底用主题深色字。 */
    private int readableOn(int bg) {
        float lum = 0.299f * Color.red(bg) + 0.587f * Color.green(bg) + 0.114f * Color.blue(bg);
        return lum > 150f ? theme.cText : 0xFFFFFFFF;
    }

    private Drawable navBackground(boolean active) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, roundRect(theme.cPressed));
        states.addState(new int[]{android.R.attr.state_focused}, roundRect(theme.cFocus));
        states.addState(new int[]{}, active ? roundRect(theme.cAccent) : new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    private android.content.res.ColorStateList navTextColors(boolean active) {
        return new android.content.res.ColorStateList(
                new int[][]{
                        {android.R.attr.state_pressed},
                        {android.R.attr.state_focused},
                        {}
                },
                new int[]{readableOn(theme.cPressed), readableOn(theme.cFocus),
                        readableOn(active ? theme.cAccent : theme.cSide)});
    }

    private Drawable rowSelector() {
        // 常态半透明：封面盖住上半部分，只有下方文字区露出底色，背景视频能透出来；焦点态保持高亮
        return selector(withAlpha(theme.cCard, 0xB0), theme.cFocus, theme.cPressed);
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false);
        b.setTextColor(theme.cText);
        b.setBackground(selector(theme.cPanel, theme.cFocus, theme.cPressed));
        return b;
    }

    private Button button(String s, Runnable r) {
        Button b = button(s);
        if (r != null) b.setOnClickListener(v -> r.run());
        return b;
    }

    private EditText field(String hint, String value, boolean secret) {
        EditText e = new EditText(this);
        e.setSingleLine(true); e.setTextColor(theme.cText); e.setHintTextColor(theme.cMuted);
        e.setHint(hint); e.setText(value);
        if (secret) e.setInputType(129);
        return e;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    /** 给主题色加透明度（0-255），让背景视频能透出来。 */
    private static int withAlpha(int color, int a) {
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }

    /** 主题明暗：暗色主题(cBg 暗)用黑色蒙版/白字；亮色主题用主题底色蒙版/主题文字色，避免黑块压亮背景。 */
    private boolean themeIsDark() {
        int bg = theme != null ? theme.cBg : 0xff17162d;
        return 0.299f * Color.red(bg) + 0.587f * Color.green(bg) + 0.114f * Color.blue(bg) < 128f;
    }

    /** 首页蒙版后的有效底色：暗主题=黑（白字），亮主题=主题面板色（走主题文字色）。 */
    private int themeBgWithMask() {
        return themeIsDark() ? 0xff000000 : (theme != null ? theme.cPanel : 0xffffffff);
    }

    /** 启动页全屏大图层（skin/<主题名>/splash.jpg），主题 launch.cover=true 时叠加；默认只显示圆角 logo。 */
    private TextView libraryProgress;
    private ImageView launchCoverView;
    private ImageView launchLogoView;     // 圆角矩形 logo：封面开启时隐藏，只留满屏图
    private long launchShownAt;           // 启动页出现时刻，按主题 launch.durationMs 控制停留

    /** 启动界面：默认只显示圆角矩形 logo；主题 launch.cover=true 时显示该主题目录下的满屏图。 */
    private void loadingScreen() {
        setMenuMusic(false);
        songLoading = false;
        if (bgView != null) { bgView.release(); bgView = null; }
        screenContainer = null;
        lastScan = null;
        scannedShare = null;
        launchShownAt = System.currentTimeMillis();
        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(theme != null ? theme.cBg : 0xff17162d);

        // 全屏大图层：默认 GONE，主题开启且读到 skin/<主题名>/splash.jpg 后才显示。
        launchCoverView = new ImageView(this);
        launchCoverView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        launchCoverView.setVisibility(View.GONE);
        fl.addView(launchCoverView, new FrameLayout.LayoutParams(-1, -1));

        // 圆角矩形 logo：启动页默认内容。
        launchLogoView = new ImageView(this);
        launchLogoView.setImageResource(R.drawable.app_icon);
        launchLogoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int logoSize = dp(360);
        fl.addView(launchLogoView, new FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER));
        libraryProgress = text("", 16);
        libraryProgress.setGravity(Gravity.CENTER);
        libraryProgress.setPadding(dp(12), dp(8), dp(12), dp(24));
        fl.addView(libraryProgress, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        setContentView(fl);
        root = null; // 加载画面没有可聚焦控件
    }

    private boolean startupHomePending = true; // 启动后首次曲库就绪时切到运动记录首页

    /** 等启动封面显示满指定时长，再载入曲库。首次载入后进入手柄配对页。 */
    private void afterLaunch(Runnable go) {
        long wait = 0;
        if (theme != null && theme.showLaunchCover)
            wait = theme.launchDurationMs - (System.currentTimeMillis() - launchShownAt);
        Runnable wrapped = () -> {
            go.run();
            if (startupHomePending) {
                startupHomePending = false;
                showJoyPairing();

                getWindow().getDecorView().postOnAnimation(() ->
                        getWindow().getDecorView().postOnAnimation(this::reportFullyDrawn));
            }
        };
        if (wait > 0) ui.postDelayed(wrapped, wait); else ui.post(wrapped);
    }

    /** 主题加载完成后调用：按 launch.cover 从当前主题目录读满屏图叠到启动页。非阻塞。 */
    private void applyLaunchCover(final SmbFile root, final Uri tree) {
        final boolean show = theme != null && theme.showLaunchCover;
        if (!show) return;
        final String rel = "skin/" + SkinTheme.currentName(this) + "/" + theme.launchFile;
        work.execute(() -> {
            byte[] bytes = null;
            try {
                if (localRoot != null) {
                    bytes = readLibFile(rel, 3_000_000);
                } else if (root != null) {
                    SmbFile cv = new SmbFile(root, rel);
                    if (cv.exists()) bytes = readAll(cv.getInputStream(), 3_000_000);
                } else if (tree != null) {
                    Uri cu = findLocalUri(tree, rel);
                    if (cu != null) bytes = readAll(getContentResolver().openInputStream(cu), 3_000_000);
                }
            } catch (Exception ignored) {}
            final byte[] data = bytes;
            if (data == null) return;
            // 低内存电视上按屏幕尺寸采样 + RGB_565，避免整张 1920×1080 解码吃满堆。
            BitmapFactory.Options bound = new BitmapFactory.Options();
            bound.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bound);
            int maxW = getResources().getDisplayMetrics().widthPixels;
            int sample = bound.outWidth > maxW ? Math.max(1, bound.outWidth / maxW) : 1;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            opt.inPreferredConfig = Bitmap.Config.RGB_565;
            final Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, opt);
            if (bm == null) return;
            ui.post(() -> {
                try {
                    if (launchCoverView != null) {
                        launchCoverView.setImageBitmap(bm);
                        launchCoverView.setVisibility(View.VISIBLE);
                        if (launchLogoView != null) launchLogoView.setVisibility(View.GONE);
                    } else {
                        bm.recycle();
                    }
                } catch (Exception ignored) { bm.recycle(); }
            });
        });
    }

    private void screen(String title) {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(32), dp(18), dp(32), dp(18));
        root.setBackgroundColor(theme.cBg);
        if (title != null && !title.isEmpty()) {
            ImageView tv = shadowTitle(title, 27);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
            tlp.bottomMargin = dp(14); // 标题与下方状态/选项拉开距离，不贴合
            root.addView(tv, tlp);
        }
        status = text("", 16);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.bottomMargin = dp(12); // 说明文字与下方按钮/内容拉开，形成一个清晰区域
        root.addView(status, slp);
        installScreen();
    }

    private void focusNextFrame(final View v) {
        if (v == null) return;
        v.requestFocus();
        ui.post(() -> {
            if (v.getParent() == null) return;
            v.requestFocus();
            ui.post(() -> { if (v.getParent() != null) v.requestFocus(); });
        });
    }

    /**
     * 合成圆角封面 + 外发光 + 阴影。用软件 Canvas 一次性绘制到位图，BlurMaskFilter 稳定生效，
     * 再按原尺寸交给 ImageView，避免依赖 View 层硬件加速导致发光/阴影不显示。
     * 返回的位图比封面四周各大 pad 像素，用于容纳发光与阴影。
     */
    private Bitmap glowCover(Bitmap src, int cw, int ch, int pad, int glowColor) {
        int w = cw + pad * 2, h = ch + pad * 2;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        float r = dp(16);

        // 阴影：主题 cover.shadowColor 圆角矩形，向下偏移后模糊（缺省黑）
        Paint sh = new Paint(Paint.ANTI_ALIAS_FLAG);
        sh.setColor(theme.coverShadowColor);
        sh.setAlpha(theme.coverShadowAlpha);
        sh.setMaskFilter(new BlurMaskFilter(dp(10), BlurMaskFilter.Blur.NORMAL));
        RectF sr = new RectF(pad, pad + dp(8), pad + cw, pad + ch + dp(8));
        c.drawRoundRect(sr, r, r, sh);

        // 外发光：主题 cover.glowColor 圆角矩形略外扩后模糊（缺省黑）
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setColor(theme.coverGlowColor);
        glow.setAlpha(theme.coverGlowAlpha);
        glow.setMaskFilter(new BlurMaskFilter(dp(14), BlurMaskFilter.Blur.NORMAL));
        RectF gr = new RectF(pad - dp(3), pad - dp(3), pad + cw + dp(3), pad + ch + dp(3));
        c.drawRoundRect(gr, r + dp(3), r + dp(3), glow);

        // 封面本体：用 BitmapShader 填进圆角矩形，实现圆角切割
        Bitmap scaled = Bitmap.createScaledBitmap(src, cw, ch, true);
        Paint cp = new Paint(Paint.ANTI_ALIAS_FLAG);
        cp.setShader(new BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        RectF cf = new RectF(pad, pad, pad + cw, pad + ch);
        c.drawRoundRect(cf, r, r, cp);
        return out;
    }

    /** 正在准备歌曲：中间封面 + 下方居中歌名/歌手/原始版本，无左上角标题提示。 */
    private void prepareSongScreen(SongRef ref) {
        // 背景视频在准备页播放；数据就绪后先淡出成黑，封面文字显示满5秒后再淡出进游戏。
        prepareEnterMs = System.currentTimeMillis();
        // 重播/任何重新进歌都必须清零上一局分数与判定显示，否则暂停→重播会残留旧分（bug）。
        if (roundPlayers != null) for (RoundPlayer sp : roundPlayers) {
            sp.score = sp.perfectRun = sp.shownRun = 0; sp.grade = null; sp.gradeAtMs = 0; sp.lastGradeShowMs = 0;
        }
        ui.removeCallbacks(prepareFadeRun);
        prepareFadeRun = null;
        prepareBox = null;
        ui.removeCallbacks(beatTick);
        beatCard = null;
        screen(null); // 保留 status 供后续进度更新，但不显示标题
        status.setVisibility(View.GONE);
        // 从选角页进来（已有游戏背景图）才用该图铺底做无黑过场；其它入口保持原黑色过渡。
        if (selectBgBitmap != null && !selectBgBitmap.isRecycled() && screenContainer != null) {
            root.setBackgroundColor(Color.TRANSPARENT);
            ImageView tbg = new ImageView(this);
            tbg.setImageBitmap(selectBgBitmap);
            tbg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            int idx = screenContainer.indexOfChild(root);
            if (idx < 0) idx = screenContainer.getChildCount();
            screenContainer.addView(tbg, idx, new FrameLayout.LayoutParams(-1, -1));
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);

        final ImageView cover = new ImageView(this);
        // 用 FIT_XY：glowCover 已把发光/阴影和圆角都合成进位图，ImageView 只做原样显示
        cover.setScaleType(ImageView.ScaleType.FIT_XY);
        // 封面 2:1，居中宽度 480dp；四周各留 24dp 容纳外发光与阴影
        final int cw = dp(480), ch = cw / 2, pad = dp(24);
        FrameLayout coverWrap = new FrameLayout(this);
        coverWrap.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        box.addView(coverWrap, new LinearLayout.LayoutParams(cw + pad * 2, ch + pad * 2));

        String title = ref.idxTitle != null && !ref.idxTitle.isEmpty() ? ref.idxTitle : ref.name;
        ImageView t = new ImageView(this); // 带阴影文字位图，避开小米6.0 setShadowLayer 崩溃
        t.setScaleType(ImageView.ScaleType.CENTER);
        t.setImageBitmap(shadowTextBitmap(title, theme.coverTextSizeSp, coverMetaTextColor(), cw, coverMetaTextShadow()));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(cw, -2);
        tp.topMargin = dp(20);
        box.addView(t, tp);

        String artist = ref.idxArtist != null ? ref.idxArtist : "";
        ImageView a = new ImageView(this);
        a.setScaleType(ImageView.ScaleType.CENTER);
        a.setImageBitmap(shadowTextBitmap(artist, 20, coverMetaTextColor(), cw, coverMetaTextShadow()));
        box.addView(a, new LinearLayout.LayoutParams(cw, -2));

        String ver = ref.originalName != null && !ref.originalName.isEmpty() ? ref.originalName
                : (ref.idxOriginal != null && !ref.idxOriginal.isEmpty() ? ref.idxOriginal : "");
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setImageBitmap(shadowTextBitmap(ver, 16, coverMetaTextColor(), cw, coverMetaTextShadow()));
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(cw, -2);
        vp.topMargin = dp(6);
        box.addView(v, vp);

        // 封面优先用选角页顺带读出的游戏包原图（画质高于列表缩略图）；读不到才回退列表小图。
        // 选角页人物加载出来后才加载封面——这里进准备页时缓存已就绪，直接用内存，零等待。
        final String rel = ref.idxCover;
        final String refKey = ref.idxUid != null && !ref.idxUid.isEmpty()
                ? ref.idxUid : (ref.name + "|" + ref.mapDir);
        final Bitmap cachedCover = (gameCoverCache != null && refKey.equals(gameCoverCacheKey))
                ? gameCoverCache : null;
        // 等封面和光晕都就绪后一起淡入。
        final boolean skipEnter = prepareSkipEnterAnim;
        prepareSkipEnterAnim = false;
        // 选角页过场已经合成好同一张封面：直接同步复用，避免"过场预览移除→准备页异步加载"之间空一帧闪一下。
        final Bitmap preGlow = (skipEnter && prepareCoverGlowCache != null && !prepareCoverGlowCache.isRecycled()
                && refKey.equals(prepareCoverGlowKey)) ? prepareCoverGlowCache : null;
        prepareCoverGlowCache = null;
        prepareCoverGlowKey = null;
        if (skipEnter) {
            box.setAlpha(1f); box.setScaleX(1f); box.setScaleY(1f);
        } else {
            box.setAlpha(0f); box.setScaleX(0.86f); box.setScaleY(0.86f);
        }
        if (preGlow != null) {
            // 过场封面已在内存：同步塞进 ImageView，第一帧就完整显示，无空档。
            cover.setImageBitmap(preGlow);
        } else work.execute(() -> {
            Bitmap bmp = cachedCover; // 游戏包原图优先，缺失时使用列表缩略图
            if (bmp == null && rel != null && !rel.isEmpty()) {
                try {
                    if (localRoot != null) {
                        // 本地 File 曲库：封面在 <根>/list/<rel>
                        File cv = new File(localRoot, "list/" + rel);
                        if (cv.exists()) {
                            byte[] bytes = readAll(new FileInputStream(cv), 2_000_000);
                            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                        }
                    } else if (ref.smb != null && indexRootSmb != null) {
                        SmbFile cv = new SmbFile(indexRootSmb, "list/" + rel);
                        byte[] bytes = readAll(cv.getInputStream(), 2_000_000);
                        bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    } else if (ref.uri != null) {
                        Uri cu = findLocalByName(rel.substring(rel.lastIndexOf('/') + 1));
                        if (cu != null) {
                            byte[] bytes = readAll(getContentResolver().openInputStream(cu), 2_000_000);
                            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                        }
                    } else if (ref.webdavUrl != null && webdavCfg != null) {
                        byte[] bytes = webdavCfg.readSmall("list/" + rel);
                        if (bytes != null) bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    }
                } catch (Exception ignored) {}
            }
            final Bitmap fb = bmp;
            ui.post(() -> {
                if (fb != null) {
                    cover.setImageBitmap(glowCover(fb, cw, ch, pad, theme.cAccent));
                } else {
                    // 封面缺失时也画一个带发光/阴影的占位圆角块，保持视觉一致
                    Bitmap ph = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888);
                    ph.eraseColor(theme.cPanel);
                    cover.setImageBitmap(glowCover(ph, cw, ch, pad, theme.cAccent));
                }
                if (skipEnter) {
                    box.setAlpha(1f); box.setScaleX(1f); box.setScaleY(1f);
                } else {
                    box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).start();
                }
            });
        });

        // screen(null) 内部已调用 installScreen()，这里只把内容加进 root，避免重复挂载
        root.addView(box, new LinearLayout.LayoutParams(-1, 0, 1));
        prepareBox = box;
    }

    /**
     * 数据就绪后立即进游戏画面（背景视频的淡出交给游戏 frame 的黑遮罩层完成）。
     * 封面文字、黑遮罩、视频的淡出时序见 startPlayback / onIntroFrameReady。
     */
    private void enterPlaybackAfterPrepare(final int token, final Runnable start) {
        if (token != generation) return;
        // 从选角页进入时沿用背景，视频就绪后从中心展开。
        if (selectBgBitmap != null && !selectBgBitmap.isRecycled()) { start.run(); return; }
        // 无背景图（重播/快速试听连播）：黑色从屏幕中间向两边铺开，只把【背景】柔和推黑，
        // 封面文字（prepareBox 在 root 里）保持显示不动，不随背景一起被涂黑。
        // 关键：黑化层必须插在 bgView 之上、root 之下 —— 若 addView 到最上层会盖住封面文字，
        // 铺满后再 start 重建播放页、封面文字又冒出来，就是「瞬间跳到下个封面」。
        // 铺满后 enterPlayback：播放页 frame 是纯黑底，与这里铺满的黑无缝衔接，无跳变。
        // 纯动画、不读图、不缓存，快速切歌零等待。
        final CenterInBlackView blackIn = new CenterInBlackView(this);
        final ViewGroup host = screenContainer;
        if (host != null) {
            // 层级：背景(bgView/ambientBg)=0 → blackIn=1 → root(封面文字)=2。插在 root 之前。
            int rootIndex = host.indexOfChild(root);
            if (rootIndex < 0) rootIndex = host.getChildCount();
            host.addView(blackIn, rootIndex, new FrameLayout.LayoutParams(-1, -1));
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(theme.bgFadeOutMs);
            anim.addUpdateListener(a -> blackIn.setProgress((Float) a.getAnimatedValue()));
            anim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    if (blackIn.getParent() != null) ((ViewGroup) blackIn.getParent()).removeView(blackIn);
                    if (token == generation) start.run();
                }
            });
            anim.start();
        } else {
            start.run();
        }
    }

    /** 把当前页面放进一个容器，底层可选叠加循环视频背景（已模糊预处理，拉伸铺满）。 */
    private void installScreen() {
        installScreen(!inSelectScreen && !inPlaySession && !active);
    }

    private void installScreen(boolean music) {
        if (!"workoutHome".equals(root.getTag())) nowPlaying = null;
        setMenuMusic(music);
        if (versionAdapter != null && versionAdapter.page != root) versionAdapter = null;
        stopLongPressNav(); // 切页立即停止长按连发，避免定时器在新页面继续注入方向键
        if (root.getParent() instanceof ViewGroup) {
            try { ((ViewGroup) root.getParent()).removeView(root); } catch (Exception ignored) {}
        }
        if (bgView != null) { bgView.release(); bgView = null; }
        if (ambientBg != null) { ambientBg.release(); ambientBg = null; }
        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(theme.blackColor); // 背景视频淡出后露出的过渡底色（皮肤 transition.blackColor，缺省黑）
        screenContainer = fl;
        if ("workoutHome".equals(root.getTag())) {
            root.setBackgroundColor(theme.blackColor);
        } else if (themeBgFile != null && themeBgFile.exists() && theme.bgFile != null && !theme.bgFile.isEmpty()) {
            bgView = new SkinTheme.VideoBgView(this, themeBgFile);
            fl.addView(bgView, new FrameLayout.LayoutParams(-1, -1));
            root.setBackgroundColor(Color.TRANSPARENT);
        } else {
            boolean useClub = themeIsDark() && "default".equals(theme.name)
                    && theme.ambientGlowCount > 0 && theme.ambientGlowColors.isEmpty();
            if (useClub && clubLights == null) clubLights = new ClubLights(getResources(), theme);
            ambientBg = new AmbientBgView(this, theme, useClub ? clubLights : null);
            fl.addView(ambientBg, new FrameLayout.LayoutParams(-1, -1));
            root.setBackgroundColor(Color.TRANSPARENT);
        }
        fl.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(fl);
        if (pendingNavFocus >= 0) {
            final int idx = pendingNavFocus;
            ui.post(() -> {
                if (pendingNavFocus != idx || navButtons == null || idx >= navButtons.length) return;
                Button target = navButtons[idx];
                if (target != null && target.getParent() != null) target.requestFocus();
                pendingNavFocus = -1;
            });
        }
    }

    private boolean joySongBrowser() {
        return !atHome && !inSelectScreen && !inPlaySession && !inScoreScreen
                && sideBar != null && sideBar.getParent() == root && sideBar.isShown()
                && (inSearch || inList || inFavorites || isSongGridPage());
    }

    private LinearLayout navBar(int activeIndex) {
        sideBar = new LinearLayout(this);
        sideBar.setOrientation(LinearLayout.VERTICAL);
        sideBar.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{withAlpha(theme.cSide, 0xE0), withAlpha(theme.cSide, 0xD0),
                        withAlpha(theme.cSide, 0x00)}));
        sideBar.setPadding(dp(10), dp(14), dp(10), dp(18));

        // 顶部游戏图标（圆角矩形 app_icon），不抢遥控器焦点
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.app_icon);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER); // 正方形图完整显示，不裁切
        logo.setFocusable(false);
        // 与下面导航按钮列同宽(dp(80))、同中线：左右 margin 归零，从内容区左边缘起排。
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(80), dp(80));
        logoLp.leftMargin = 0;
        logoLp.rightMargin = 0;
        logoLp.topMargin = dp(8);
        logoLp.bottomMargin = dp(16);
        sideBar.addView(logo, logoLp);

        // 玩家档案在首页切换。
        String[] navLabels = {"首页", "快速", "合辑", "歌曲", "收藏", "搜索", "设置"};
        navButtons = new Button[navLabels.length];
        for (int i = 0; i < navLabels.length; i++) {
            Button b = new Button(this);
            b.setText(navLabels[i]); b.setAllCaps(false);
            b.setTextSize(13);
            boolean active = i == activeIndex;
            b.setStateListAnimator(null);
            b.setElevation(0);
            b.setBackground(navBackground(active));
            b.setTextColor(navTextColors(active));
            b.setFocusable(true); // 「首页」= 运动记录页，可聚焦可点击
            final int idx = i;
            b.setOnClickListener(v -> {
                // 记住用户点的是哪个导航项；新页面建好后焦点回到它，而不是跳进内容网格。
                fromQuickNav = false; // 切换导航即清掉快速入口标记（快速由 quickRandomPlay 自己置位）
                if (root instanceof OptionsPage) inSettingsSub = false;
                pendingNavFocus = idx;
                if (idx == 0) workoutHomeScreen();
                else if (idx == 1) quickRandomPlay();
                else if (idx == 2) listScreen();
                else if (idx == 3) {
                    if (allRefs != null) showSongs(allRefs, fullLabel != null ? fullLabel : "全部歌曲", true);
                    else if (currentRefs != null) showSongs(currentRefs, fullLabel != null ? fullLabel : "全部歌曲", true);
                    checkLibraryChanges();
                } else if (idx == 4) favoritesScreen();
                else if (idx == 5) searchScreen();
                else if (idx == 6) { settingsFocus.clear(); settingsMenu(); }
            });
            LinearLayout.LayoutParams item = new LinearLayout.LayoutParams(dp(80), dp(40));
            item.topMargin = item.bottomMargin = dp(6);
            sideBar.addView(b, item);
            navButtons[i] = b;
        }
        return sideBar;
    }

    private TextView libraryHeading(String label) {
        TextView heading = text(label, 16);
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        heading.setTextColor(readableOn(themeBgWithMask()));
        heading.setSingleLine(true);
        return heading;
    }

    private Button libraryButton(String label, int color) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(16);
        b.setTypeface(null, android.graphics.Typeface.BOLD);
        b.setStateListAnimator(null);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setMinimumHeight(0);
        b.setPadding(0, 0, 0, 0);
        b.setTextColor(navTextColors(false));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, songSurface(theme.cPressed, 10));
        bg.addState(new int[]{android.R.attr.state_focused}, songSurface(theme.cFocus, 10));
        bg.addState(new int[]{}, songSurface(color, 10));
        b.setBackground(bg);
        return b;
    }

    private TextView searchCount;
    private void searchScreen() {
        stopPlayback();
        atHome = inList = inListDetail = inFavorites = false;
        inSearch = true;
        boolean restore = restorePlayPos && playReturnSource == 3;
        restorePlayPos = false;
        if (!restore) searchQuery = "";
        root = new LinearLayout(this);
        root.setTag("navHome:5");
        root.setBackgroundColor(theme.cBg);
        root.addView(navBar(5), new LinearLayout.LayoutParams(dp(100), -1));
        contentArea = new LinearLayout(this);
        contentArea.setOrientation(LinearLayout.VERTICAL);
        contentArea.setPadding(dp(26), dp(16), dp(26), dp(14));
        LinearLayout header = new LinearLayout(this);
        header.addView(libraryHeading("搜索歌曲"), new LinearLayout.LayoutParams(0, -2, 1));
        searchCount = libraryHeading("");
        header.addView(searchCount);
        contentArea.addView(header);
        LinearLayout body = new LinearLayout(this);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, 0, 1);
        bp.topMargin = dp(12);
        contentArea.addView(body, bp);
        LinearLayout keyboard = new LinearLayout(this);
        keyboard.setOrientation(LinearLayout.VERTICAL);
        keyboard.setBackground(songSurface(withAlpha(theme.cSide, 0xe0), 18));
        keyboard.setPadding(dp(12), dp(14), dp(12), dp(14));
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(dp(268), -1);
        kp.rightMargin = dp(16);
        body.addView(keyboard, kp);
        TextView queryView = text(searchQuery, 16);
        queryView.setHint("歌名、歌手或拼音首字母");
        queryView.setHintTextColor(theme.cMuted);
        queryView.setTextColor(theme.cText);
        queryView.setSingleLine(true);
        queryView.setEllipsize(android.text.TextUtils.TruncateAt.START);
        queryView.setGravity(Gravity.CENTER_VERTICAL);
        queryView.setPadding(dp(10), 0, dp(8), 0);
        queryView.setBackground(songSurface(theme.cBg, 12));
        Drawable icon = getDrawable(android.R.drawable.ic_menu_search).mutate();
        icon.setTint(theme.cText);
        icon.setBounds(0, 0, dp(21), dp(21));
        queryView.setCompoundDrawables(icon, null, null, null);
        queryView.setCompoundDrawablePadding(dp(6));
        keyboard.addView(queryView, new LinearLayout.LayoutParams(-1, dp(50)));
        String letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        for (int row = 0; row < 7; row++) {
            LinearLayout line = new LinearLayout(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1);
            lp.topMargin = dp(row == 0 || row == 6 ? 14 : 6);
            keyboard.addView(line, lp);
            for (int col = 0; col < (row == 6 ? 2 : 6); col++) {
                String key = row == 6 ? (col == 0 ? "删除" : "清空")
                        : String.valueOf(letters.charAt(row * 6 + col));
                Button button = libraryButton(key, row == 6 ? theme.cPanel : theme.cCard);
                if (row == 0 && col == 0) button.setTag("firstSearchKey");
                button.setOnClickListener(v -> {
                    if ("清空".equals(key)) searchQuery = "";
                    else if ("删除".equals(key)) searchQuery = searchQuery.substring(0, Math.max(0, searchQuery.length()-1));
                    else searchQuery += key;
                    queryView.setText(searchQuery);
                    applySearchFilter();
                });
                LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, -1, 1);
                if (col > 0) cell.leftMargin = dp(6);
                line.addView(button, cell);
            }
        }
        FrameLayout results = new FrameLayout(this);
        body.addView(results, new LinearLayout.LayoutParams(0, -1, 1));
        GridView result = new GridView(this);
        searchResultGrid = result;
        result.setNumColumns(3);
        result.setVerticalSpacing(dp(10));
        result.setHorizontalSpacing(dp(10));
        result.setSelector(new ColorDrawable(Color.TRANSPARENT));
        results.addView(result);
        TextView empty = text("没有找到匹配的歌曲\n试试更短的歌名或歌手首字母", 17);
        empty.setGravity(Gravity.CENTER);
        empty.setLineSpacing(dp(8), 1);
        empty.setBackground(songSurface(withAlpha(theme.cSide, 0xcb), 18));
        results.addView(empty);
        result.setEmptyView(empty);
        searchSongs = songsFromRefs(allRefs != null ? allRefs : currentRefs);
        result.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                lastPositions.put("search", position);
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        result.setOnItemClickListener((parent, view, position, id) -> {
            playReturnListGroup = null; // 搜索页进入：返回应回搜索页，不走列表
            playReturnSource = 3;       // 搜索页
            playReturnPos = position;   // 记住播放前的光标位置
            lastPositions.put("search", position);
            if (searchAdapter != null && position < searchAdapter.getCount())
                selectScreen(searchAdapter.getSong(position).ref);
        });
        root.addView(contentArea, new LinearLayout.LayoutParams(0, -1, 1));
        pendingNavFocus = -1;
        installScreen(false);
        applySearchFilter();
        int position = playReturnPos;
        result.post(() -> {
            if (!result.isAttachedToWindow()) return;
            if (restore && result.getCount() > 0) {
                result.requestFocus();
                result.setSelection(Math.min(Math.max(position, 0), result.getCount() - 1));
            } else keyboard.findViewWithTag("firstSearchKey").requestFocus();
        });
    }

    private void applySearchFilter() {
        ArrayList<Song> out = new ArrayList<>();
        if (searchSongs != null) {
            String q = searchQuery.toUpperCase(Locale.ROOT);
            for (Song s : searchSongs) {
                if (q.isEmpty()) { out.add(s); continue; }
                String title = s.title == null ? "" : s.title;
                String artist = s.artist == null ? "" : s.artist;
                String id = s.ref != null && s.ref.idxId != null ? s.ref.idxId : "";
                String name = s.ref != null && s.ref.name != null ? s.ref.name : "";
                // 中文歌名常夹在英文标题里（如 Big Bowl Thick Noodle (大碗宽面)），
                // 拼音首字母必须能命中中间片段，所以用 contains。
                if (title.toUpperCase(Locale.ROOT).contains(q)
                        || Pinyin.initials(title).contains(q)
                        || artist.toUpperCase(Locale.ROOT).contains(q)
                        || Pinyin.initials(artist).contains(q)
                        || id.toUpperCase(Locale.ROOT).contains(q)
                        || name.toUpperCase(Locale.ROOT).contains(q)) out.add(s);
            }
        }
        searchAdapter = new SearchSongAdapter(out);
        searchCount.setText((searchQuery.isEmpty() ? "共 " : "找到 ") + out.size() + " 首歌曲");
        searchResultGrid.setAdapter(searchAdapter);
        fitSongGridThreeRows(searchResultGrid, searchAdapter);
    }

    /** 搜索结果专用适配器：暴露 getSong 供点击播放，其余复用卡片渲染。 */
    private final class SearchSongAdapter extends SongAdapter {
        SearchSongAdapter(ArrayList<Song> songs) { super(songs); }
        Song getSong(int p) { return songs.get(p); }
    }

    private String albumFolder;

    private void listScreen() {
        listScreen(null);
    }

    private void listScreen(String folder) {
        albumFolder = folder;
        stopPlayback();
        atHome = false;
        inSearch = false;
        inList = true;
        inListDetail = false;

        root = new LinearLayout(this);
        if (folder == null) root.setTag("navHome:2");
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(theme.cBg);
        root.addView(navBar(2), new LinearLayout.LayoutParams(dp(100), -1));

        contentArea = new LinearLayout(this);
        contentArea.setOrientation(LinearLayout.VERTICAL);
        contentArea.setPadding(dp(24), dp(14), dp(24), dp(12));

        Albums<Song> albums = new Albums<>();
        Map<String, LegacyLibrary.Playlist> originals = Collections.emptyMap();
        ArrayList<SongRef> listRefs = (allRefs != null && !allRefs.isEmpty()) ? allRefs : currentRefs;
        for (Song song : songsFromRefs(listRefs)) {
            if (song.placeholder) continue;
            SongRef ref = song.ref;
            if (ref.playlists != null) originals = ref.playlists;
            String id = ref.idxId == null ? null : ref.idxId.toLowerCase(Locale.ROOT);
            albums.add(id, song.original, song, versionNames.containsKey(String.valueOf(song.original)));
        }
        albums.finish(originals, versionOrder);
        if (folder != null && !albums.folders.containsKey(folder)) {
            listScreen();
            return;
        }
        String positionKey = "albums/" + folder;
        final ArrayList<String> keys = folder == null ? albums.home : albums.folders.get(folder);
        TextView heading = text(folder == null ? "合辑" : "合辑  /  " + folder, 18);
        heading.setTextColor(readableOn(themeBgWithMask()));
        heading.setPadding(dp(6), 0, 0, dp(10));
        contentArea.addView(heading);

        GridView grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setColumnWidth(dp(300));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setVerticalSpacing(dp(12));
        grid.setHorizontalSpacing(dp(12));
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        versionAdapter = new VersionAdapter(keys, albums);
        grid.setAdapter(versionAdapter);
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                lastPositions.put(positionKey, position); // 记住版本入口光标，二级返回时恢复
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        grid.setOnItemClickListener((parent, view, position, id) -> {
            lastPositions.put(positionKey, position); // 进入版本前记下位置，返回回到这里
            String key = keys.get(position);
            if (albums.folders.containsKey(key)) listScreen(key);
            else listVersionScreen(key, albums.songs.get(key), true);
        });
        contentArea.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(contentArea, new LinearLayout.LayoutParams(0, -1, 1));
        installScreen();
        int verPos = lastPositions.containsKey(positionKey)
                ? Math.min(lastPositions.get(positionKey), Math.max(0, keys.size() - 1)) : 0;
        grid.requestFocus();
        grid.setSelection(verPos);
        grid.post(() -> { grid.requestFocus(); grid.setSelection(verPos); });
    }

    private String groupName(String key) {
        if (!key.matches("-?[0-9]+")) return Albums.label(key);
        String name = versionNames.get(key);
        if (name != null && !name.isEmpty()) return name;
        return key.matches("([1-4]|20[0-9]{2})") ? "Just Dance " + key : "未登记版本 " + key;
    }

    /** 列表页二级：某个版本的歌曲，普通 GridView 只加载可视区卡片。 */
    private void listVersionScreen(String key, ArrayList<Song> songs) {
        listVersionScreen(key, songs, false); // 默认不洗牌（播放返回保持原顺序，光标才对得上）
    }

    /** shuffle=true 首次进入随机打乱歌单；false 播放返回时用保存的原分组恢复。 */
    private void listVersionScreen(String key, ArrayList<Song> songs, boolean shuffle) {
        inListDetail = true;
        String name = groupName(key);
        final ArrayList<Song> group = new ArrayList<>(songs);
        // 从列表进入某版本，默认按名称排序（符号与数字 → A-Z，中文按拼音归字母组），
        // 顺序与歌曲页相同，但分组首尾衔接（不插空白格换行）；只排这份内存数组，不改歌曲页全局排序模式。
        // 播放返回(shuffle=false)沿用保存的原分组和光标，保证返回时位置对得上。
        int realCount = group.size(); // 真实歌曲数，顶栏数量显示用它
        if (shuffle && !key.startsWith(Albums.PLAY) && !key.equals(Albums.FAN)) sortListVersionByName(group);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(theme.cBg);
        root.addView(navBar(2), new LinearLayout.LayoutParams(dp(100), -1));

        contentArea = new LinearLayout(this);
        contentArea.setOrientation(LinearLayout.VERTICAL);
        contentArea.setPadding(dp(26), dp(16), dp(26), dp(14)); // 与歌曲页/收藏页统一左右对齐
        // 顶部一行与歌曲页/收藏页统一——左上版本名、右上「当前有N首歌曲」，同为14号字、两端呼应。
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView nameView = text(name, 14);
        // 列表二级顶栏版本名与歌曲/收藏页左上标题同位置，统一与首页文字同配色(暗主题白/亮主题深色)
        nameView.setTextColor(readableOn(themeBgWithMask()));
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView cntView = text("当前有 " + realCount + " 首歌曲", 14);
        cntView.setTextColor(theme.cMuted);
        top.addView(cntView, new LinearLayout.LayoutParams(-2, -2));
        contentArea.addView(top, new LinearLayout.LayoutParams(-1, -2) {{ bottomMargin = dp(10); }});

        listGroupAdapters.clear();
        GridView grid = new GridView(this);
        // 列表内的版本歌曲页一行四首；列表一级版本入口仍三首。
        grid.setNumColumns(4);
        grid.setColumnWidth(dp(220));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setVerticalSpacing(dp(12));
        grid.setHorizontalSpacing(dp(12));
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        SongAdapter ga = new SongAdapter(group);
        listGroupAdapters.add(ga);
        grid.setAdapter(ga);
        grid.setOnItemClickListener((parent, view, position, id) -> {
            Song clicked = group.get(position);
            if (clicked == null || clicked.placeholder) return; // 分组换行占位格：不可点
            playReturnListKey = key;              // 记住来源：从该版本进入播放，返回时回到这里
            playReturnListGroup = group;
            playReturnSource = 2;                 // 列表二级（版本歌曲页）
            playReturnPos = position;             // 记住播放前的光标位置
            selectScreen(clicked.ref);
        });
        contentArea.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(contentArea, new LinearLayout.LayoutParams(0, -1, 1));
        installScreen(false);
        // 播放返回时恢复播放前的光标位置；普通进入仍从头开始，用完即清标记。
        int restore = (restorePlayPos && playReturnSource == 2 && playReturnPos >= 0)
                ? Math.min(playReturnPos, Math.max(0, ga.getCount() - 1)) : 0;
        restorePlayPos = false;
        grid.requestFocus();
        grid.setSelection(restore);
        grid.post(() -> { grid.requestFocus(); grid.setSelection(restore); });
        fitSongGridThreeRows(grid, ga); // 列表二级歌曲页同样一屏 3 行均分
    }

    /** 版本入口卡片：版本名 + 歌曲数，一行三个。 */
    private final class VersionAdapter extends BaseAdapter {
        final ArrayList<String> keys;
        final Albums<Song> albums;
        final View page = root;
        final Map<String, Bitmap> backgrounds = new HashMap<>();

        private void bindBackground(String key, ImageView image, ViewGroup grid) {
            image.setTag(key);
            if (backgrounds.containsKey(key)) {
                image.setImageBitmap(backgrounds.get(key));
                return;
            }
            backgrounds.put(key, null);
            artWork.execute(() -> {
                if (versionAdapter != this) return;
                ArrayList<Song> pool = albums.backgroundCandidates(key);
                for (int i = 0; i < Math.min(4, pool.size()); i++) {
                    if (versionAdapter != this) return;
                    SongRef ref = pool.get(i).ref;
                    Bitmap small;
                    try (Ipk ipk = open(ref)) {
                        byte[] raw = ipk.read(entry(ipk, ref, "map_bkg.tga.ckd"), 4_000_000);
                        Bitmap source = decodeArt(raw);
                        if (source == null) continue;
                        small = scaleLongEdge(source, 512);
                        if (source != small) source.recycle();
                    } catch (Exception unavailable) {
                        continue;
                    }
                    ui.post(() -> {
                        if (versionAdapter != this) {
                            small.recycle();
                            return;
                        }
                        backgrounds.put(key, small);
                        ImageView target = grid.findViewWithTag(key);
                        if (target != null) target.setImageBitmap(small);
                    });
                    return;
                }
            });
        }

        VersionAdapter(ArrayList<String> keys, Albums<Song> albums) {
            this.keys = keys; this.albums = albums;
        }
        public int getCount() { return keys.size(); }
        public Object getItem(int p) { return keys.get(p); }
        public long getItemId(int p) { return p; }
        public View getView(int p, View cv, ViewGroup parent) {
            String key = keys.get(p);
            String name = groupName(key);
            Bitmap bmp = null;
            if (key.matches("[0-9]+")) {
                String verRel = verLogoRel(safeInt(key));
                bmp = iconCache.get(verRel);
                if (bmp == null) requestIcon(verRel, "list/verlogo/jd.png");
            }

            FrameLayout tile = new FrameLayout(MainActivity.this);
            int radius = dp(14);
            int stroke = dp(4);
            android.graphics.drawable.GradientDrawable surface = new android.graphics.drawable.GradientDrawable();
            surface.setColor(theme.cCard);
            surface.setCornerRadius(radius);
            tile.setBackground(surface);
            tile.setClipToOutline(true);
            ImageView image = new ImageView(MainActivity.this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(image, new FrameLayout.LayoutParams(-1, -1));
            bindBackground(key, image, parent);

            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            card.setPadding(dp(8), dp(8), dp(8), dp(8));
            card.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{withAlpha(theme.cBg, 0x22), withAlpha(theme.cBg, 0xAD),
                            withAlpha(theme.cBg, 0x88)}));
            tile.addView(card, new FrameLayout.LayoutParams(-1, -1));
            android.graphics.drawable.GradientDrawable outline = new android.graphics.drawable.GradientDrawable();
            outline.setCornerRadius(radius - stroke / 2f);
            outline.setStroke(stroke, theme.cFocus);
            StateListDrawable focus = new StateListDrawable();
            focus.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(withAlpha(theme.cPressed, 0x70)));
            focus.addState(new int[]{android.R.attr.state_selected}, outline);
            tile.setForeground(focus);
            if (bmp != null) {
                ImageView logo = new ImageView(MainActivity.this);
                logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                logo.setImageBitmap(bmp);
                // logo 限高 44dp，等比缩放（有的 logo 200×89 很高，不能让它撑破格子）
                int lh = dp(44), lw = Math.min(dp(140), lh * bmp.getWidth() / bmp.getHeight());
                card.addView(logo, new LinearLayout.LayoutParams(lw, lh));
            }
            TextView title = text(name, 15);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
            tp.topMargin = dp(4);
            card.addView(title, tp);
            ArrayList<String> children = albums.folders.get(key);
            TextView cnt = text(children == null ? albums.songs.get(key).size() + " 张舞谱"
                    : children.size() + " 个合辑", 13);
            cnt.setTextColor(theme.cText);
            cnt.setGravity(Gravity.CENTER);
            card.addView(cnt, new LinearLayout.LayoutParams(-1, -2));
            // 固定卡片高度，避免长名字 + 高 logo 撑破格子导致文字叠到下一行
            tile.setMinimumHeight(dp(120));
            return tile;
        }
    }

    /** 嵌在 ScrollView 里：测量全部行高，不自己滚动。 */
    private static final class ExpandedGridView extends GridView {
        ExpandedGridView(android.content.Context c) { super(c); }
        @Override protected void onMeasure(int wm, int hm) {
            int expand = View.MeasureSpec.makeMeasureSpec(Integer.MAX_VALUE >> 2, View.MeasureSpec.AT_MOST);
            super.onMeasure(wm, expand);
        }
    }

    private void addSortKey(LinearLayout bar, String key, String action, int color) {
        TextView cap = text(key, 13);
        cap.setGravity(Gravity.CENTER);
        cap.setTypeface(null, android.graphics.Typeface.BOLD);
        cap.setTextColor(readableOn(color));
        cap.setBackground(roundRect(color));
        bar.addView(cap, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView label = text(action, 14);
        label.setPadding(dp(6), 0, dp(18), 0);
        bar.addView(label);
    }

    private void songScreen(int count) {
        root = new LinearLayout(this);
        // 返回焦点归位：歌曲页 → 左栏「歌曲」，收藏页 → 左栏「收藏」
        root.setTag(inFavorites ? "navHome:4" : "navHome:3");
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(theme.cBg);
        root.setPadding(0, 0, 0, 0);

        root.addView(navBar(inFavorites ? 4 : 3), new LinearLayout.LayoutParams(dp(100), -1));

        // 右侧内容区：右上角歌曲数量 + 状态 + 歌曲网格
        contentArea = new LinearLayout(this);
        contentArea.setOrientation(LinearLayout.VERTICAL);
        contentArea.setPadding(dp(26), dp(16), dp(26), dp(14));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        songSortTitleView = libraryHeading(inFavorites
                ? "我的收藏" + (count > 1 ? " · " + FAV_SORT_NAMES[favSortMode()] : "") : "");
        // 由标题占据剩余宽度，避免空白占位视图挤掉歌曲列表。
        top.addView(songSortTitleView, new LinearLayout.LayoutParams(0, -2, 1f));
        if (inFavorites) {
            if (count > 1) addSortKey(top, "X", "切换收藏顺序", theme.cAccent);
        } else {
            addSortKey(top, "Y", "切换分类", theme.cFocus);
            addSortKey(top, "X", "正序 / 倒序", theme.cAccent);
        }
        songCountView = libraryHeading(
                  (inFavorites ? "已收藏 " : "当前有 ") + count + " 首歌曲");
        top.addView(songCountView, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(-1, -2);
        topLp.bottomMargin = dp(10);
        contentArea.addView(top, topLp);

        status = text("", 16);
        status.setVisibility(View.GONE);
        contentArea.addView(status);
        root.addView(contentArea, new LinearLayout.LayoutParams(0, -1, 1));
        installScreen(false);
    }

    /** 应用版本号与发布时间（随版本更新手动改；与 build.gradle / 发布目录更新说明保持一致）。 */
    private static final String APP_VERSION = BuildConfig.VERSION_NAME;
    private final HashMap<String,Integer> settingsFocus = new HashMap<>();
    private Bitmap settingsArt;

    private static Bitmap scaleLongEdge(Bitmap src, int maxEdge) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        int longest = Math.max(w, h);
        if (longest <= maxEdge) return src;
        float s = maxEdge / (float) longest;
        return Bitmap.createScaledBitmap(src, Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true);
    }
    private org.json.JSONArray mergeCardHistory(org.json.JSONArray a, org.json.JSONArray b) {
        java.util.LinkedHashMap<Object, org.json.JSONArray> byTs = new java.util.LinkedHashMap<>();
        java.util.ArrayList<Object> order = new java.util.ArrayList<>();
        org.json.JSONArray[] srcs = {a, b};
        for (org.json.JSONArray src : srcs) {
            if (src == null) continue;
            for (int i = 0; i < src.length(); i++) {
                org.json.JSONArray row = src.optJSONArray(i);
                if (row == null) continue;
                Object key = row.length() > 8 ? row.opt(8)
                        : (row.optString(0, "") + "|" + row.optString(1, "") + "|" + row.opt(2));
                if (key == null) continue;
                if (!byTs.containsKey(key)) order.add(key);
                byTs.put(key, row);
            }
        }
        java.util.Collections.sort(order, (x, y) -> {
            long lx = histTs(x), ly = histTs(y);
            return (lx > 0 && ly > 0) ? Long.compare(ly, lx) : 0;
        });
        org.json.JSONArray out = new org.json.JSONArray();
        for (Object k : order) out.put(byTs.get(k));
        while (out.length() > MAX_WORKOUT_RECORDS) out.remove(out.length() - 1);
        return out;
    }

    private long histTs(Object o) {
        try { if (o instanceof Number) return ((Number) o).longValue(); return Long.parseLong(String.valueOf(o)); }
        catch (Exception e) { return 0; }
    }
    private TextView homeFirstTab;
    private class OptionsPage extends LinearLayout {
        final String title;
        final Runnable back;
        final LinearLayout rows = new LinearLayout(MainActivity.this);
        final TextView caption = libraryHeading("");
        final TextView note = text("",16);
        final int ink = readableOn(themeBgWithMask());

        OptionsPage(String title, Runnable back) {
            super(MainActivity.this);
            this.title = title;
            this.back = back;
            atHome = true;
            inSettingsSub = back != null;
            inSearch = inFavorites = inList = inListDetail = false;
            pendingNavFocus = -1;
            root = this;
            status = text("",15);
            status.setVisibility(GONE);
            addView(status);
            View sidebar = navBar(6);
            if (allRefs == null && currentRefs == null) sidebar.setVisibility(INVISIBLE);
            addView(sidebar,new LinearLayout.LayoutParams(dp(100),-1));
            LinearLayout menu = new LinearLayout(MainActivity.this);
            menu.setOrientation(VERTICAL);
            menu.setPadding(dp(30),dp(30),dp(8),dp(20));
            TextView heading = libraryHeading(title);
            heading.setTextSize(27);
            menu.addView(heading,new LinearLayout.LayoutParams(-1,dp(51)));
            rows.setOrientation(VERTICAL);
            rows.setPadding(0,dp(12),0,0);
            ScrollView scroll = new ScrollView(MainActivity.this);
            scroll.setFocusable(false);
            scroll.setVerticalScrollBarEnabled(true);
            scroll.addView(rows);
            menu.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
            addView(menu,new LinearLayout.LayoutParams(0,-1, .46f));

            LinearLayout preview = new LinearLayout(MainActivity.this);
            preview.setOrientation(VERTICAL);
            preview.setGravity(Gravity.CENTER);
            preview.setPadding(dp(26),dp(10),dp(30),dp(10));
            ImageView duo = new SettingsArtView(MainActivity.this);
            if (settingsArt == null) settingsArt = BitmapFactory.decodeResource(getResources(), R.drawable.settings_duo);
            duo.setImageBitmap(settingsArt);
            duo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            preview.addView(duo,new LinearLayout.LayoutParams(-1,dp(261)));
            caption.setTextSize(23);
            caption.setGravity(Gravity.CENTER);
            preview.addView(caption,new LinearLayout.LayoutParams(-1,dp(53)));
            note.setTextColor(ink);
            note.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            note.setLineSpacing(dp(5),1);
            preview.addView(note,new LinearLayout.LayoutParams(-1,dp(92)));
            addView(preview,new LinearLayout.LayoutParams(0,-1,.54f));
        }

        void option(SettingsIcon.Kind kind, String label, String value, String description, Runnable action) {
            int index = rows.getChildCount();
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16),0,dp(16),0);
            row.setFocusable(true);
            row.setBackground(navBackground(false));
            TextView name = libraryHeading(label);
            name.setTextSize(18);
            SettingsIcon icon = new SettingsIcon(kind,ink);
            icon.setBounds(0,0,dp(23),dp(23));
            name.setCompoundDrawables(icon,null,null,null);
            name.setCompoundDrawablePadding(dp(15));
            row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            TextView detail = text(value == null ? "›" : value, value == null ? 26 : 15);
            detail.setMaxWidth(dp(115));
            detail.setSingleLine(true);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
            detail.setTextColor(ink);
            row.addView(detail);
            row.setContentDescription(label + (value == null ? "" : "，" + value));
            row.setOnFocusChangeListener((v,on) -> {
                int color = on ? readableOn(theme.cFocus) : ink;
                name.setTextColor(color);
                icon.setColorFilter(new android.graphics.PorterDuffColorFilter(color,PorterDuff.Mode.SRC_IN));
                detail.setTextColor(color);
                if (on) {
                    if (row.getId() == View.NO_ID) row.setId(View.generateViewId());
                    navButtons[6].setNextFocusRightId(row.getId());
                    settingsFocus.put(title,index);
                    caption.setText(label);
                    note.setText(description);
                }
            });
            if (action != null) row.setOnClickListener(v -> action.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,dp(51));
            lp.bottomMargin = dp(8);
            rows.addView(row,lp);
        }

        void show() {
            if (back != null) option(SettingsIcon.Kind.BACK,"返回","", "回到上一级设置",back);
            int index = Math.min(settingsFocus.containsKey(title) ? settingsFocus.get(title) : 0, rows.getChildCount()-1);
            View target = rows.getChildAt(index);
            installScreen(true);
            focusNextFrame(target);
        }
    }

    private String joyStatus() {
        if (joyOnline[0] && joyOnline[1]) return "双手柄已连接";
        if (joyOnline[0]) return "左手柄已连接";
        return joyOnline[1] ? "右手柄已连接" : "未连接";
    }

    private boolean vibrationEnabled() {
        return getSharedPreferences("ui_settings",0).getBoolean("joy_vibration",true);
    }

    private void joySettings() {
        OptionsPage page = new OptionsPage("手柄设置",this::settingsMenu);
        page.option(SettingsIcon.Kind.GAMEPAD,"连接手柄",joyStatus(),
                "长按 Joy-Con 2 侧面的 SYNC 键，指示灯闪烁后等待连接。",() -> new JoyPage(false).show());
        page.option(SettingsIcon.Kind.REFRESH,"体感测试",null,
                "分别挥动左右手柄，查看动作反馈。测试不会计分。",() -> new JoyPage(true).show());
        page.option(SettingsIcon.Kind.OPTIONS,"振动反馈",vibrationEnabled() ? "已开启" : "已关闭",
                "连接、选歌和命中动作时提供振动反馈。",() -> {
                    boolean enabled = !vibrationEnabled();
                    getSharedPreferences("ui_settings",0).edit().putBoolean("joy_vibration",enabled).apply();
                    if (joyInput != null) joyInput.setVibration(enabled);
                    joySettings();
                });
        page.show();
    }

    private final class JoyPage extends OptionsPage {
        final boolean testing;
        final android.widget.ProgressBar[] meters = new android.widget.ProgressBar[2];
        final TextView[] labels = new TextView[2];
        JoyPage(boolean test) {
            super(test ? "体感测试" : "连接手柄", MainActivity.this::joySettings);
            testing = test;
            String hint = test ? "握紧手柄并轻轻挥动，观察对应的进度条。" :
                    "长按手柄侧面的 SYNC 键，指示灯闪烁后等待连接。连接成功后四灯常亮。";
            for (int i=0;i<2;i++) {
                option(SettingsIcon.Kind.GAMEPAD,i==0 ? "左手柄" : "右手柄","",hint,null);
                labels[i] = (TextView)((LinearLayout)rows.getChildAt(rows.getChildCount()-1)).getChildAt(1);
                if (test) {
                    meters[i] = new android.widget.ProgressBar(MainActivity.this,null,android.R.attr.progressBarStyleHorizontal);
                    meters[i].setProgressTintList(android.content.res.ColorStateList.valueOf(i==0 ? theme.homeCyan : theme.cFocus));
                    rows.addView(meters[i],new LinearLayout.LayoutParams(-1,dp(24)));
                }
                refresh(i);
            }
            if (!test) option(SettingsIcon.Kind.OPTIONS,"蓝牙设置",null,
                    "无法连接时，请检查电视蓝牙和应用权限。",MainActivity.this::openBluetoothSettings);
            startJoyInput();
        }

        void refresh(int side) {
            labels[side].setText(joyOnline[side] ? "已连接" : "未连接");
            ((View)labels[side].getParent()).setContentDescription((side==0 ? "左手柄，" : "右手柄，")+labels[side].getText());
            if (testing) meters[side].setProgress(0);
        }

        void sample(int side,float x,float y,float z) {
            if (testing) meters[side].setProgress((int)Math.min(100,Math.sqrt(x*x+y*y+z*z)*20));
        }
    }

    private void settingsMenu() {
        stopPlayback();
        OptionsPage page = new OptionsPage("设置",null);
        page.option(SettingsIcon.Kind.MUSIC,"菜单音乐",bgmOn() ? "已开启" : "已关闭",
                "随机播放曲库里的歌曲。\n进入选歌页后，菜单音乐会自动停止。",() -> {
            boolean enabled = !bgmOn();
            getSharedPreferences(PREF_BGM,0).edit().putBoolean(KEY_BGM_ON,enabled).apply();
            if (!enabled) stopBgm();
            settingsMenu();
        });
        page.option(SettingsIcon.Kind.SCREEN,"画面与提示",null,"更换主题，调整舞步提示大小和歌词颜色。",this::uiSettings);
        int songs = allRefs == null ? 0 : allRefs.size();
        page.option(SettingsIcon.Kind.LIBRARY,"我的曲库",songs > 0 ? songs + " 首" : null,
                "添加歌曲来源，或刷新曲库查找新歌。",() -> settings(false));
        page.option(SettingsIcon.Kind.GAMEPAD,"手柄设置",joyStatus(),"连接 Joy-Con 2，测试体感或调整振动反馈。",this::joySettings);
        page.option(SettingsIcon.Kind.OPTIONS,"高级设置",null,"调整播放兼容性，查看设备信息或管理数据。",this::advancedSettings);
        page.option(SettingsIcon.Kind.HOME,"返回游戏","","回到首页继续跳舞。",() -> { homeReturnNavIdx = 6; workoutHomeScreen(); });
        page.option(SettingsIcon.Kind.EXIT,"退出游戏","","关闭游戏，回到电视桌面。",this::exitGame);
        page.show();
    }

    private void advancedSettings() {
        OptionsPage page = new OptionsPage("高级设置",this::settingsMenu);
        page.option(SettingsIcon.Kind.SCREEN,"播放兼容性",null,"画面卡顿或听不到声音时，可在这里更换播放方式。",this::decoderSettings);
        page.option(SettingsIcon.Kind.INFO,"关于游戏",null,"查看版本和电视的局域网地址。",this::aboutGame);
        page.option(SettingsIcon.Kind.OPTIONS,"故障日志",null,"游戏意外退出时，可在这里查看错误记录。",this::crashLogScreen);
        page.option(SettingsIcon.Kind.RESET,"重置与清除",null,"重置设置或清除全部游戏数据。\n清除后无法恢复。",this::clearDataScreen);
        page.show();
    }

    private void aboutGame() {
        OptionsPage page = new OptionsPage("关于游戏",this::advancedSettings);
        page.option(SettingsIcon.Kind.INFO,"游戏版本",APP_VERSION,"舞力全开 TV 版",null);
        String ip = CrashLogServer.localIp(this);
        page.option(SettingsIcon.Kind.PHONE,"电视地址",ip == null ? "未连接" : ip,"仅在同一局域网内连接设备时使用。",null);
        page.show();
    }

    // ===== 清除数据（设置页入口）：分两级，均为游戏内自建确认页 =====
    private static final String[] PREF_SETTINGS = {
            "bgm", "source", "ui_settings", "decode", "audio", "sidecar", "songsort", "favsort"
    };
    private static final String[] PREF_USERDATA = {
            "favorites", "favtimes", "songscores", "scoreMeta", "scoreHistory",
            "workout", "playerCards"
    };

    /** 清除数据入口页：两个选项，各自二次确认。 */
    private void clearDataScreen() {
        OptionsPage page = new OptionsPage("重置与清除",this::advancedSettings);
        page.option(SettingsIcon.Kind.OPTIONS,"重置设置",null,"重置曲库来源、界面、手柄、排序和播放设置。玩家档案、成绩、收藏和运动记录会保留。",() ->
                gameDialog("重置设置？","曲库来源、界面、手柄、排序和播放设置将恢复默认，无法撤销。玩家档案、成绩、收藏和运动记录会保留。",null,
                        new String[]{"重置设置","取消"},new Runnable[]{() -> doClearData(false),null}));
        page.option(SettingsIcon.Kind.RESET,"清除全部数据",null,"删除本机设置、玩家档案、成绩、收藏、运动记录和日志，无法恢复。曲库文件会保留。",() ->
                gameDialog("清除全部数据？","本机设置、玩家档案、成绩、收藏、运动记录和日志将被永久删除。曲库文件会保留。",null,
                        new String[]{"清除全部数据","取消"},new Runnable[]{() -> doClearData(true),null}));
        settingsFocus.put(page.title,2);
        page.show();
    }

    /** 只有明确选择清除全部数据时才删除玩家档案和成绩。 */
    private void doClearData(boolean clearAll) {
        try {
            for (String p : PREF_SETTINGS) getSharedPreferences(p, 0).edit().clear().apply();
            if (clearAll) {
                for (String p : PREF_USERDATA) getSharedPreferences(p, 0).edit().clear().apply();
                try { clearAllPrefsFiles(); } catch (Throwable ignored) {}
                try { CrashReporter.clearLastCrash(this); } catch (Throwable ignored) {}
                try { for (java.io.File f : CrashReporter.listCrashFiles(this)) f.delete(); } catch (Throwable ignored) {}
            }
            // WebDAV 文本索引缓存（按地址隔离，清设置时一并删）
            try { clearWebDavCache(); } catch (Throwable ignored) {}
        } catch (Throwable e) {
            Toast.makeText(this, "清除出错：" + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, clearAll ? "全部数据已清除，正在重启" : "设置已重置，正在重启", Toast.LENGTH_SHORT).show();
        ui.postDelayed(() -> {
            finish();
            try { android.os.Process.killProcess(android.os.Process.myPid()); } catch (Throwable ignored) {}
            try { System.exit(0); } catch (Throwable ignored) {}
        }, 800);
    }

    /** 清除所有剩下的 SharedPreferences 文件（兜底，覆盖未在清单内的 Prefs）。 */
    private void clearAllPrefsFiles() {
        java.io.File dir = new java.io.File(getApplicationInfo().dataDir, "shared_prefs");
        java.io.File[] fs = dir.listFiles();
        if (fs == null) return;
        for (java.io.File f : fs) {
            String n = f.getName();
            if (n.endsWith(".xml")) {
                // 保留系统/兼容库必要的配置，避免下次启动异常
                if (n.startsWith("com.google") || n.contains("webkit") || n.contains("androidx")) continue;
                f.delete();
            }
        }
    }

    /** 设置页「退出游戏」——finish 触发 onDestroy 统一清理服务/播放器后退出。 */
    private void exitGame() {
        Toast.makeText(this, "已退出舞力全开TV版", Toast.LENGTH_SHORT).show();
        finish();
    }

    private void playerCardScreen() {
        stopPlayback();
        atHome = true;
        screen("玩家档案");
        status.setVisibility(View.GONE);
        TextView tip = text("玩家按手柄接入顺序自动绑定：第1人用卡1、第2人用卡2…", 15);
        tip.setTextColor(theme.cMuted);
        root.addView(tip);

        for (int i = 0; i < playerCards.size(); i++) {
            final int idx = i;
            PlayerCard card = playerCards.get(i);
            Button b = button((i + 1) + ". " + card.name);
            b.setTextColor(card.color != 0 ? card.color : theme.cText);
            b.setOnClickListener(v -> editPlayerCard(idx));
            root.addView(b);
        }
        Button add = button("新增玩家档案");
        add.setOnClickListener(v -> {
            String name = "舞者" + (playerCards.size() + 1);
            int color = CARD_PALETTE[new Random().nextInt(CARD_PALETTE.length)];
            playerCards.add(newPlayerCard(name, color));
            savePlayerCards();
            playerCardScreen();
        });
        root.addView(add);
        Button back = button("返回");
        back.setOnClickListener(v -> {
            if (allRefs != null) showSongs(allRefs, "全部歌曲");
            else settingsMenu();
        });
        root.addView(back);
    }

    /** 编辑单张玩家档案：改名 / 换色 / 删除。名字用输入框，颜色在预设色里循环。 */
    private void editPlayerCard(final int idx) {
        if (idx < 0 || idx >= playerCards.size()) return;
        PlayerCard card = playerCards.get(idx);
        screen("编辑玩家档案 · " + card.name);
        status.setVisibility(View.GONE);

        final EditText nameField = field("玩家档案昵称", card.name, false);
        root.addView(nameField);
        Button saveName = button("保存昵称");
        saveName.setOnClickListener(v -> {
            String n = nameField.getText().toString().trim();
            if (!n.isEmpty()) { card.name = n; savePlayerCards(); }
            editPlayerCard(idx);
        });
        root.addView(saveName);

        Button recolor = button("更换颜色");
        recolor.setOnClickListener(v -> {
            int cur = card.color;
            int next = CARD_PALETTE[0];
            for (int i = 0; i < CARD_PALETTE.length; i++) {
                if (CARD_PALETTE[i] == cur) { next = CARD_PALETTE[(i + 1) % CARD_PALETTE.length]; break; }
            }
            card.color = next;
            savePlayerCards();
            editPlayerCard(idx);
        });
        recolor.setTextColor(card.color != 0 ? card.color : theme.cText);
        root.addView(recolor);

        TextView sportTitle = text("运动参数", 15);
        sportTitle.setTextColor(theme.cMuted);
        root.addView(sportTitle, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = dp(6); }});
        String sportInfo = "体重 " + (card.weightKg > 0 ? card.weightKg + " kg" : "未设置")
                + "　身高 " + (card.heightCm > 0 ? card.heightCm + " cm" : "未设置")
                + "　年龄 " + (card.age > 0 ? card.age + " 岁" : "未设置")
                + "　性别 " + (card.gender == 1 ? "男" : card.gender == 2 ? "女" : "未设置");
        TextView sportView = text(sportInfo, 15);
        root.addView(sportView, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = dp(4); }});
        TextView sportTip = text("燃脂数据根据玩家体重估算。", 13);
        sportTip.setTextColor(theme.cMuted);
        root.addView(sportTip, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = dp(4); }});

        // 该卡运动记录：与首页运动记录同格式（时间 + 时长 + 千卡 + 分数 + 心率 + 歌名），最近在前。
        // 记录只能随玩家档案一起删除，不单独提供清除入口。
        TextView histTitle = text("运动记录（最近 " + (card.history != null ? Math.min(card.history.length(), 10) : 0) + " 条）", 15);
        histTitle.setTextColor(theme.cMuted);
        root.addView(histTitle);
        if (card.history != null && card.history.length() > 0) {
            int show = Math.min(card.history.length(), 10);
            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault());
            for (int i = 0; i < show; i++) {
                try {
                    org.json.JSONArray row = card.history.getJSONArray(i);
                    TextView h = text(cardHistoryLine(row, sdf), 13);
                    h.setTextColor(theme.cText);
                    root.addView(h);
                } catch (Exception ignored) {}
            }
        } else {
            TextView empty = text("暂无运动记录", 14);
            empty.setTextColor(theme.cMuted);
            root.addView(empty);
        }

        if (playerCards.size() > 1) {
            Button del = button("删除此卡（含运动记录）");
            del.setOnClickListener(v -> {
                final String delName = card.name;
                gameConfirm("删除玩家档案",
                        "确定删除「" + delName + "」吗？该角色的全部运动记录会一并删除，不可恢复。",
                        () -> {
                            playerCards.remove(idx);
                            savePlayerCards();
                            playerCardScreen();
                        });
            });
            root.addView(del);
        }
        Button back = button("返回");
        back.setOnClickListener(v -> playerCardScreen());
        root.addView(back);
    }

    private SongAdminServer songAdminApi() {
        if (songAdmin == null) {
            songAdmin = new SongAdminServer(this, new SongAdminServer.Api() {
                @Override public String listSongsJson() { return adminListSongs(); }
                @Override public String versionNamesJson() { return adminVersionNames(); }
                @Override public byte[] coverBytes(String key) { return adminCover(key); }
                @Override public byte[] verLogoBytes(String id) { return adminVerLogo(id); }
                @Override public String songInfoJson(String key) { return adminInfo(key); }
                @Override public boolean deleteSong(String key) { return adminDelete(key); }
                @Override public boolean uploadSong(String fileName, byte[] data) { return adminUpload(fileName, data); }
                @Override public String rootLabel() { return currentSourceLine(); }
            });
        }
        return songAdmin;
    }

    /** 稳定标识：本地用绝对路径，SMB 用 smb:// 路径，SAF 用 uri。网页回传后用同一标志反查。 */
    private static String adminKey(SongRef r) {
        if (r.legacy != null) {
            String path = r.localFile != null ? r.localFile.getAbsolutePath() : r.smb.getPath();
            return path + "#" + r.legacy.id;
        }
        if (r.webdavUrl != null) return r.webdavUrl;
        if (r.localFile != null) return r.localFile.getAbsolutePath();
        if (r.smb != null) { try { return r.smb.getPath(); } catch (Exception e) { return String.valueOf(r.smb); } }
        if (r.uri != null) return r.uri.toString();
        return r.name;
    }
    private SongRef adminFindRef(String key) {
        if (key == null || allRefs == null) return null;
        for (SongRef r : allRefs) {
            if (r == null) continue;
            if (key.equals(adminKey(r))) return r;
            if (key.equals(r.idxId)) return r;
        }
        return null;
    }

    private String adminVersionNames() {
        // 按 versionOrder(后台sort升序) 输出 [[id,name],...]，后台版本下拉按排序显示。
        org.json.JSONArray arr = new org.json.JSONArray();
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        if (versionOrder != null) for (String k : versionOrder) if (k != null && !k.isEmpty()) keys.add(k);
        for (String k : versionNames.keySet()) if (k != null && !k.isEmpty()) keys.add(k);
        for (String k : keys) {
            String name = versionNames.get(k);
            try {
                org.json.JSONArray pair = new org.json.JSONArray();
                pair.put(k);
                pair.put(name == null || name.isEmpty() ? k : name);
                arr.put(pair);
            } catch (Exception ignored) {}
        }
        return arr.toString();
    }

    /** 全部歌曲 → JSON 数组。字段：key/title/artist/version(原始号)/versionName/difficulty/file/cover。 */
    private String adminListSongs() {
        org.json.JSONArray arr = new org.json.JSONArray();
        if (allRefs == null) return arr.toString();
        for (SongRef r : allRefs) {
            if (r == null) continue;
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("key", adminKey(r));
                o.put("readOnly", r.readOnly());
                if (r.legacy != null) o.put("map", r.idxId);
                o.put("duplicateTitle", r.duplicateTitle);
                String title = r.idxTitle != null && !r.idxTitle.isEmpty() ? r.idxTitle : r.name;
                o.put("title", title == null ? "" : title);
                o.put("name", r.name == null ? "" : r.name);
                o.put("artist", r.idxArtist == null ? "" : r.idxArtist);
                String orig = r.idxOriginal == null ? "" : r.idxOriginal;
                o.put("version", orig);
                String vn = r.originalName != null && !r.originalName.isEmpty() ? r.originalName : versionNames.get(orig);
                o.put("versionName", vn == null || vn.isEmpty() ? (orig.isEmpty() ? "" : ("版本" + orig)) : vn);
                o.put("difficulty", r.idxDifficulty == null ? "" : r.idxDifficulty);
                o.put("sweat", r.idxSweat == null ? "" : r.idxSweat);
                String src = r.localFile != null ? r.localFile.getName()
                        : (r.smb != null ? r.smb.getName() : r.name);
                o.put("file", src == null ? "" : src);
                o.put("cover", r.idxCover != null && !r.idxCover.isEmpty());
                arr.put(o);
            } catch (Exception ignored) {}
        }
        return arr.toString();
    }

    /** 详情 JSON：从 SongRef 的索引元数据直接取，不打开 IPK，秒回。 */
    private String adminInfo(String key) {
        org.json.JSONObject o = new org.json.JSONObject();
        SongRef r = adminFindRef(key);
        if (r == null) return o.toString();
        try {
            String title = r.idxTitle != null && !r.idxTitle.isEmpty() ? r.idxTitle : r.name;
            o.put("title", title == null ? "" : title);
            o.put("artist", r.idxArtist == null ? "" : r.idxArtist);
            o.put("year", r.idxYear == null ? "" : r.idxYear);
            o.put("coach", r.idxCoach == null ? "" : r.idxCoach);
            String orig = r.idxOriginal == null ? "" : r.idxOriginal;
            String vn = r.originalName != null && !r.originalName.isEmpty() ? r.originalName : versionNames.get(orig);
            o.put("versionName", vn == null || vn.isEmpty() ? (orig.isEmpty() ? "" : ("版本" + orig)) : vn);
            o.put("difficulty", r.idxDifficulty == null ? "" : r.idxDifficulty);
            o.put("sweat", r.idxSweat == null ? "" : r.idxSweat);
            o.put("file", r.localFile != null ? r.localFile.getName()
                    : (r.smb != null ? r.smb.getName() : r.name));
            String path = "";
            if (r.localFile != null) path = r.localFile.getAbsolutePath();
            else if (r.smb != null) path = String.valueOf(r.smb);
            else if (r.uri != null) path = String.valueOf(r.uri);
            o.put("path", path);
            long size = 0;
            try {
                if (r.localFile != null) size = r.localFile.length();
                else if (r.smb != null) size = r.smb.getContentLengthLong();
            } catch (Exception ignored) {}
            o.put("size", size > 0 ? (size / 1024 / 1024 + 1) + " MB" : "");
        } catch (Exception ignored) {}
        return o.toString();
    }

    /** 封面字节：本地读 list/<idxCover>，SMB 同理；索引无 cover 时回退从 IPK 抽。 */
    private byte[] adminCover(String key) {
        SongRef r = adminFindRef(key);
        if (r == null) return null;
        String rel = r.idxCover;
        if (rel != null && !rel.isEmpty()) {
            try {
                if (r.localFile != null || localRoot != null) {
                    byte[] b = readLibFile("list/" + rel, 4_000_000);
                    if (b != null && b.length > 0) return b;
                }
                if (r.smb != null && indexRootSmb != null) {
                    byte[] b = readAll(new SmbFile(indexRootSmb, "list/" + rel).getInputStream(), 4_000_000);
                    if (b != null && b.length > 0) return b;
                }
                if (r.webdavUrl != null && webdavCfg != null) {
                    byte[] b = webdavCfg.readSmall("list/" + rel);
                    if (b != null && b.length > 0) return b;
                }
            } catch (Exception ignored) {}
        }
        // 回退：打开 IPK 抽封面缩略图
        Ipk ipk = null;
        try {
            ipk = open(r);
            Bitmap bm = coverOfNewIpk(ipk);
            if (bm == null) return null;
            Bitmap scaled = Bitmap.createScaledBitmap(bm, 640, 320, true);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, bo);
            if (scaled != bm) scaled.recycle();
            bm.recycle();
            return bo.toByteArray();
        } catch (Exception e) { return null; }
        finally { if (ipk != null) try { ipk.close(); } catch (Exception ignored) {} }
    }

    /** 版本logo字节：选定版本用其缓存图（verLogoRel key，含网络图），未选/找不到用默认 jd.png。返回 PNG。 */
    private byte[] adminVerLogo(String id) {
        Bitmap bm = null;
        try {
            if (id != null && !id.isEmpty() && !"0".equals(id)) {
                bm = iconCache.get(verLogoRel(safeInt(id)));
            }
            if (bm == null) bm = iconCache.get("list/verlogo/jd.png");
            if (bm == null) bm = readIcon("list/verlogo/jd.png");
            if (bm == null) return null;
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            bm.compress(Bitmap.CompressFormat.PNG, 100, bo);
            return bo.toByteArray();
        } catch (Exception e) { return null; }
    }

    /** 硬删除：删 ipk + 侧载视频 + 同名封面，从内存列表移除并刷新；不可恢复。 */
    private boolean adminDelete(final String key) {
        final SongRef r = adminFindRef(key);
        // Deleting one Legacy chart would also remove all other charts in its bundle.
        if (r == null || r.readOnly()) return false;
        final boolean[] ok = {false};
        Thread t = new Thread(() -> {
            try {
                if (r.localFile != null) {
                    File f = r.localFile;
                    ok[0] = f.isFile() && f.delete();
                    // 侧载视频
                    String sname = sidecarName(f.getName(), r.mapDir);
                    if (sname != null) { File sv = new File(f.getParentFile(), sname); if (sv.isFile()) sv.delete(); }
                    // 同名封面
                    File cv = new File(localRoot, "list/" + extraCoverRel(relOf(f)));
                    if (cv.isFile()) cv.delete();
                } else if (r.smb != null) {
                    r.smb.delete(); ok[0] = true;
                    try {
                        String sname = sidecarName(r.smb.getName(), r.mapDir);
                        if (sname != null) new SmbFile(r.smb.getParent() + "/" + sname, r.smb.getContext()).delete();
                    } catch (Exception ignored) {}
                    try {
                        if (indexRootSmb != null && r.idxCover != null && !r.idxCover.isEmpty())
                            new SmbFile(indexRootSmb, "list/" + r.idxCover).delete();
                    } catch (Exception ignored) {}
                } else if (r.uri != null) {
                    try { ok[0] = getContentResolver().delete(r.uri, null, null) > 0; } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
            // 从内存移除（同 key 的所有条目，多舞谱组一首歌可能多条）
            ui.post(() -> {
                if (allRefs != null) {
                    for (int i = allRefs.size() - 1; i >= 0; i--)
                        if (allRefs.get(i) != null && key.equals(adminKey(allRefs.get(i)))) allRefs.remove(i);
                }
                if (currentRefs != null) {
                    for (int i = currentRefs.size() - 1; i >= 0; i--)
                        if (currentRefs.get(i) != null && key.equals(adminKey(currentRefs.get(i)))) currentRefs.remove(i);
                }
                refreshCurrentSongList();
            });
        }, "songadmin-del");
        t.start();
        try { t.join(15000); } catch (Exception ignored) {}
        return ok[0];
    }
    /** localFile 的曲库相对路径（songs/xxx.ipk），用于定位同名封面。 */
    private static String relOf(File f) {
        // 封面按文件名同名，这里只需文件名即可生成 covers/xxx.jpg
        return "songs/" + f.getName();
    }

    /** 上传单曲：写文件到 songs/ → 读元数据+存同名封面 → 追加附加索引 → 加入内存列表。 */
    private boolean adminUpload(final String fileName, final byte[] data) {
        if (fileName != null && !fileName.equals(new File(fileName).getName())) return false;
        if (allRefs != null) {
            for (SongRef ref : allRefs) {
                if (ref != null && ref.readOnly() && ref.legacy.pack.name.equalsIgnoreCase(fileName)) return false;
            }
        }
        if (fileName == null || data == null || data.length == 0) return false;
        String lower = fileName.toLowerCase(java.util.Locale.ROOT);
        if (!lower.endsWith(".ipk") && !lower.endsWith(".jdtv")) return false;
        // 本地 File 源
        if (localRoot != null) {
            try {
                File songsDir = new File(localRoot, "songs");
                if (!songsDir.isDirectory()) songsDir.mkdirs();
                File dst = new File(songsDir, fileName);
                java.io.FileOutputStream fo = new java.io.FileOutputStream(dst);
                try { fo.write(data); } finally { fo.close(); }
                String rel = "songs/" + fileName;
                Ipk ipk = null;
                try {
                    ipk = new Ipk(dst);
                    String coverRel = saveExtraCover(localRoot, ipk, rel);
                    org.json.JSONArray entries = new org.json.JSONArray();
                    buildExtraEntries(ipk, rel, coverRel, entries);
                    if (entries.length() == 0) return false;
                    appendExtraAndRefresh(entries, localRoot, null, null);
                    return true;
                } finally { if (ipk != null) try { ipk.close(); } catch (Exception ignored) {} }
            } catch (Exception e) { Log.i(TAG, "adminUpload(local) failed: " + e.getMessage()); return false; }
        }
        // SMB 源
        if (indexRootSmb != null) {
            try {
                String[] cred = ShareConfig.load(this);
                CIFSContext ctx = SingletonContext.getInstance()
                        .withCredentials(new NtlmPasswordAuthenticator(
                                cred != null ? cred[1] : null, cred != null ? cred[2] : null));
                SmbFile songsDir = new SmbFile(indexRootSmb, "songs");
                if (!songsDir.exists()) songsDir.mkdirs();
                SmbFile dst = new SmbFile(songsDir, fileName);
                java.io.OutputStream os = dst.getOutputStream();
                try { os.write(data); } finally { os.close(); }
                String rel = "songs/" + fileName;
                Ipk ipk = null;
                try {
                    ipk = new Ipk(dst);
                    String coverRel = saveExtraCoverSmb(indexRootSmb, ipk, rel);
                    org.json.JSONArray entries = new org.json.JSONArray();
                    buildExtraEntries(ipk, rel, coverRel, entries);
                    if (entries.length() == 0) return false;
                    appendExtraAndRefresh(entries, null, indexRootSmb, ctx);
                    return true;
                } finally { if (ipk != null) try { ipk.close(); } catch (Exception ignored) {} }
            } catch (Exception e) { Log.i(TAG, "adminUpload(smb) failed: " + e.getMessage()); return false; }
        }
        return false; // SAF 源：浏览器上传暂不支持（无稳定写路径），设置里改用本机/共享曲库
    }

    /** 把新条目追加进附加索引（内存缓存+原子写回），并转 SongRef 加入内存列表、刷新。 */
    private JSONObject extraIndexMem;
    private void appendExtraAndRefresh(org.json.JSONArray entries, File rootFile, SmbFile rootSmb, CIFSContext ctx) {
        try {
            if (extraIndexMem == null) {
                if (rootFile != null) extraIndexMem = readExtraIndex(rootFile);
                else extraIndexMem = readExtraIndexSmb(rootSmb);
            }
            if (extraIndexMem == null) extraIndexMem = new org.json.JSONObject();
            org.json.JSONArray arr = extraIndexMem.optJSONArray("songs");
            if (arr == null) { arr = new org.json.JSONArray(); extraIndexMem.put("songs", arr); }
            for (int i = 0; i < entries.length(); i++) arr.put(entries.getJSONObject(i));
            extraIndexMem.put("version", 1);
            extraIndexMem.put("generated", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(new java.util.Date()));
            if (rootFile != null) writeExtraIndex(rootFile, extraIndexMem);
            else writeExtraIndexSmb(rootSmb, extraIndexMem);
            // 新条目 → SongRef 追加到内存列表
            org.json.JSONObject tmp = new org.json.JSONObject();
            tmp.put("songs", entries);
            final ArrayList<SongRef> added = rootFile != null
                    ? refsFromIndex(tmp, null, null, null, null, rootFile)
                    : refsFromIndex(tmp, rootSmb, null, ctx, null);
            ui.post(() -> {
                if (allRefs != null) allRefs.addAll(added);
                if (currentRefs != null && allRefs != null) {
                    currentRefs.clear(); currentRefs.addAll(allRefs);
                }
                refreshCurrentSongList();
            });
        } catch (Exception e) { Log.i(TAG, "appendExtra failed: " + e.getMessage()); }
    }

    /** 管理后台入口页：显示访问地址 + 二维码 + 启动说明。 */
    private void songAdminScreen() {
        stopPlayback();
        atHome = true;
        inSettingsSub = true;
        screen("舞力全开TV版 · 歌曲管理后台");
        status.setText("正在启动服务...");
        SongAdminServer sv = songAdminApi();
        sv.start();
        String ip = CrashLogServer.localIp(this);
        if (ip == null) {
            status.setText("未取到局域网 IP，请确认已连接 Wi-Fi/网线");
        } else {
            final String url = "http://" + ip + ":" + SongAdminServer.PORT + "/";
            status.setText("同一局域网内，用手机/电脑浏览器打开：\n" + url
                    + "\n\n可查看全部歌曲/封面/信息、按版本难度筛选、\n多选批量上传 ipk、永久删除歌曲。");
            try {
                Bitmap qr = qrBitmap(QrEncoder.encode(url), 4); // 白边收窄到标准4模块(原dp(8)过宽)
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(qr);
                iv.setAdjustViewBounds(true);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(280), dp(280));
                lp.gravity = Gravity.CENTER_HORIZONTAL;
                root.addView(iv, lp);
            } catch (Exception ignored) {}
        }
        // 设置子页都要有可见「返回设置」按钮
        Button adminBack = button("返回设置");
        root.addView(adminBack);
        adminBack.setOnClickListener(v -> settings(false));
        focusNextFrame(adminBack);
    }

    private void crashLogScreen() {
        stopPlayback();
        atHome = true;
        inSettingsSub = true;
        inCrashLog = true;
        crashButtons.clear(); // 重建页面：清空上一页的按钮引用，避免累积
        screen("故障日志");
        status.setText("正在读取日志...");
        if (crashServer == null) crashServer = new CrashLogServer(this);
        crashServer.start();
        String ip = CrashLogServer.localIp(this);
        if (ip == null) {
            status.setText("未取到局域网 IP，请确认已连接 Wi-Fi/网线");
        } else {
            String url = "http://" + ip + ":" + 8899 + "/";
            status.setText("手机扫码查看并复制日志：\n" + url);
            try {
                Bitmap qr = qrBitmap(QrEncoder.encode(url), 4); // 白边收窄到标准4模块(原dp(8)过宽)
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(qr);
                iv.setAdjustViewBounds(true);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(280), dp(280));
                lp.gravity = Gravity.CENTER_HORIZONTAL;
                root.addView(iv, lp);
            } catch (Exception e) {
                status.setText("二维码生成失败：" + e);
            }
        }
        File[] logs = CrashReporter.listCrashFiles(this);
        if (logs.length == 0) {
            TextView none = text("暂无崩溃日志", 16);
            none.setTextColor(theme.cMuted);
            root.addView(none);
        } else {
            for (File f : logs) {
                Button fb = button("查看 " + f.getName());
                root.addView(fb);
                crashButtons.add(fb);
                fb.setOnClickListener(v -> crashDetailScreen(f));
            }
        }
        Button clear = button("清除全部日志");
        root.addView(clear);
        crashButtons.add(clear);
        clear.setOnClickListener(v -> {
            for (File f : CrashReporter.listCrashFiles(this)) f.delete();
            CrashReporter.clearLastCrash(this);
            crashLogScreen();
        });
        Button back = button("返回");
        root.addView(back);
        crashButtons.add(back);
        back.setOnClickListener(v -> { inCrashLog = false; advancedSettings(); });
        crashFocus = 0;
        applyCrashFocus();
    }

    /** 单个崩溃日志详情：显示全文 + 复制提示。 */
    private void crashDetailScreen(File f) {
        crashButtons.clear(); // 同上：详情页重建前清空
        screen(f.getName());
        TextView tv = text(CrashReporter.readText(f), 13);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        Button back = button("返回");
        root.addView(back);
        crashButtons.add(back);
        crashFocus = 0;
        applyCrashFocus();
        back.setOnClickListener(v -> crashLogScreen());
    }

    /** 崩溃页数据驱动焦点：把选中项设成 selected（selector 显示聚焦色）并抢真实焦点。 */
    private boolean inGameDialog = false;
    private android.widget.FrameLayout gameDialogOverlay;
    private final ArrayList<android.view.View> gameDialogViews = new ArrayList<>();
    private int gameDialogFocus = 0;
    private Runnable gameDialogOnBack;

    /**
     * 显示游戏内自建弹框：浮层覆盖当前页，取消后底层原样保留。数据驱动焦点（方向切、确认执行、返回=取消），
     * 默认焦点落在最后一个按钮（通常是"取消"）防误触。extra 可放 EditText/单选项等自定义内容（可为 null）。
     */
    private void gameDialog(String title, String msg, android.view.View extra,
                            String[] labels, Runnable[] actions) {
        closeGameDialog();
        inGameDialog = true;
        final int n = Math.min(labels.length, actions.length);
        android.widget.FrameLayout ov = new android.widget.FrameLayout(this);
        ov.setBackgroundColor(0xB3000000);
        ov.setClickable(true); // 吞掉背景触摸，避免穿透到下层页面
        android.widget.LinearLayout card = new android.widget.LinearLayout(this);
        card.setOrientation(android.widget.LinearLayout.VERTICAL);
        card.setBackgroundColor(theme.cPanel);
        card.setPadding(dp(28), dp(24), dp(28), dp(24));
        android.widget.FrameLayout.LayoutParams cpl = new android.widget.FrameLayout.LayoutParams(dp(760), -2);
        cpl.gravity = android.view.Gravity.CENTER;
        ov.addView(card, cpl);
        if (title != null && !title.isEmpty()) {
            TextView t = text(title, 21); t.setPadding(0, 0, 0, dp(12)); card.addView(t);
        }
        if (msg != null && !msg.isEmpty()) {
            TextView m = text(msg, 15); m.setPadding(0, 0, 0, dp(16)); card.addView(m);
        }
        gameDialogViews.clear();
        if (extra != null) card.addView(extra);
        android.widget.LinearLayout btnRow = new android.widget.LinearLayout(this);
        btnRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        for (int i = 0; i < n; i++) {
            final Runnable a = actions[i];
            Button b = new Button(this);
            b.setText(labels[i]); b.setAllCaps(false);
            b.setTextColor(theme.cText);
            b.setBackground(selector(theme.cPanel, theme.cFocus, theme.cPressed));
            android.widget.LinearLayout.LayoutParams bp = new android.widget.LinearLayout.LayoutParams(0, -2, 1f);
            bp.leftMargin = i > 0 ? dp(12) : 0;
            b.setOnClickListener(v -> { closeGameDialog(); if (a != null) a.run(); });
            btnRow.addView(b, bp);
            gameDialogViews.add(b);
        }
        card.addView(btnRow);
        addContentView(ov, new android.widget.FrameLayout.LayoutParams(-1, -1));
        gameDialogOverlay = ov;
        gameDialogFocus = Math.max(0, gameDialogViews.size() - 1); // 默认落最后（取消）
        gameDialogOnBack = () -> {
            closeGameDialog();
            Runnable a = actions[actions.length - 1];
            if (a != null) a.run();
        };
        applyGameDialogFocus();
    }

    /** 便捷：双按钮确认框（左"确认"执行，右"取消"，默认焦点取消）。 */
    private void gameConfirm(String title, String msg, Runnable onConfirm) {
        gameDialog(title, msg, null,
                new String[]{"确认", "取消"},
                new Runnable[]{onConfirm, null});
    }

    private void applyGameDialogFocus() {
        if (gameDialogViews.isEmpty()) return;
        if (gameDialogFocus < 0) gameDialogFocus = 0;
        if (gameDialogFocus >= gameDialogViews.size()) gameDialogFocus = gameDialogViews.size() - 1;
        for (int i = 0; i < gameDialogViews.size(); i++)
            gameDialogViews.get(i).setSelected(i == gameDialogFocus);
        focusNextFrame(gameDialogViews.get(gameDialogFocus));
    }

    /** 数据驱动导航：返回 true 已消费。三条按键路径都以最高优先级调用。 */
    private boolean gameDialogNav(int key) {
        if (!inGameDialog || gameDialogViews.isEmpty()) return false;
        if (key == KeyEvent.KEYCODE_BACK) {
            if (gameDialogOnBack != null) gameDialogOnBack.run();
            return true;
        }
        int size = gameDialogViews.size();
        if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_UP) {
            gameDialogFocus = (gameDialogFocus - 1 + size) % size;
            applyGameDialogFocus(); return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_RIGHT || key == KeyEvent.KEYCODE_DPAD_DOWN) {
            gameDialogFocus = (gameDialogFocus + 1) % size;
            applyGameDialogFocus(); return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
            gameDialogViews.get(gameDialogFocus).performClick(); return true;
        }
        return true; // 弹框模态：吞掉其余键
    }

    private void closeGameDialog() {
        inGameDialog = false;
        if (gameDialogOverlay != null) {
            android.view.ViewParent p = gameDialogOverlay.getParent();
            if (p instanceof android.view.ViewGroup) ((android.view.ViewGroup) p).removeView(gameDialogOverlay);
            gameDialogOverlay = null;
        }
        gameDialogViews.clear();
        gameDialogOnBack = null;
    }

    private void applyCrashFocus() {
        if (crashButtons.isEmpty()) return;
        if (crashFocus < 0) crashFocus = 0;
        if (crashFocus >= crashButtons.size()) crashFocus = crashButtons.size() - 1;
        for (int i = 0; i < crashButtons.size(); i++) {
            Button b = crashButtons.get(i);
            b.setSelected(i == crashFocus);
        }
        focusNextFrame(crashButtons.get(crashFocus));
    }

    private boolean crashNav(int nav) {
        if (!inCrashLog || crashButtons.isEmpty()) return false;
        if (nav == KeyEvent.KEYCODE_DPAD_UP || nav == KeyEvent.KEYCODE_DPAD_LEFT) {
            crashFocus = (crashFocus - 1 + crashButtons.size()) % crashButtons.size();
            applyCrashFocus(); return true;
        }
        if (nav == KeyEvent.KEYCODE_DPAD_DOWN || nav == KeyEvent.KEYCODE_DPAD_RIGHT) {
            crashFocus = (crashFocus + 1) % crashButtons.size();
            applyCrashFocus(); return true;
        }
        if (nav == KeyEvent.KEYCODE_DPAD_CENTER || nav == KeyEvent.KEYCODE_ENTER) {
            crashButtons.get(crashFocus).performClick(); return true;
        }
        return false;
    }

    /** 把 QR 布尔矩阵画成带静区的黑白位图。 */
    private Bitmap qrBitmap(QrEncoder qr, int quiet) {
        int n = qr.size();
        int scale = 6;
        int dim = (n + quiet * 2) * scale;
        Bitmap bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        Paint p = new Paint();
        p.setColor(Color.BLACK);
        p.setStyle(Paint.Style.FILL);
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (qr.get(x, y)) {
                    c.drawRect((x + quiet) * scale, (y + quiet) * scale,
                            (x + quiet + 1) * scale, (y + quiet + 1) * scale, p);
                }
            }
        }
        return bmp;
    }
    private boolean inSelectScreen;
    // 选角页确认开跳到播放结束：这段游玩期间只允许已认领参赛玩家的手柄按键生效。
    private boolean inPlaySession;
    // 游玩中未参赛玩家按键提示：时长与文字由当前主题的 lateJoinHint 配置决定（默认淡入0.5s→显示3s→淡出0.5s）。
    // 显示期间重复按键不刷新，消失后再按才重显。
    private boolean lateJoinHintShowing;
    private long lateJoinHintStartMs = -1L;
    /** 主题里配 0 时按 1ms 处理，避免淡入/淡出阶段除零。 */
    private static long lateHintMs(long v) { return v > 0 ? v : 1L; }
    private final Runnable lateJoinHintTick = new Runnable() {
        @Override public void run() {
            if (timeline != null) timeline.invalidate();
            if (lateJoinHintShowing) ui.postDelayed(this, 33);
        }
    };
    private SongRef selectRef;
    private int selectNumCoach = 1;
    private int selectGen;
    /** 一个玩家 = 一个设备（src+pid），每人独立选 coach，允许两人选同一角色。 */
    private static final class SelPlayer {
        String src; int pid; int coach; String name; int no;
        int chipPos = -1;   // 名牌显示位置：玩家1=数字规则默认位，其余=多人模式随机位；单人歌曲恒为0
        int color = 0;      // 玩家色卡色 ARGB（0=用主题色）。来自绑定的玩家档案
        String avatar;      // 玩家头像名(皮肤相对路径，可空)；来自绑定的玩家档案
        String cardId;      // 绑定的玩家档案 id（卡库 playerCards 里的一张），与角色位无关
    }
    private final ArrayList<SelPlayer> selPlayers = new ArrayList<>();
    // 从歌曲目录按确认进选角页的设备：直接登记为玩家1，使名牌一进来就贴在人物身上
    private String pendingEntrySrc;
    private int pendingEntryPid = -1;
    private long pendingEntryAt;
    private int selNextNo;
    private ImageView[] selCards;                        // 角色卡立绘
    private LinearLayout[] selCardChipBoxes;             // 每张角色卡内靠下的玩家胶囊容器（竖排，贴在人物上）
    private Button selStartBtn;                          // 选角页开始按钮
    private Button selFavBtn;                            // 底部左侧"加入收藏/取消收藏"

    private TextView selCountdownTv;                     // 全曲随机模式选角页的15秒倒计时提示
    private Runnable selCountdownRun;                    // 倒计时每秒刷新任务
    private long selCountdownEndAt;                      // 倒计时结束时刻(uptimeMillis)
    private int selBottomFocus; // 0 收藏，1 开始
    private long edgeBurstAtMs;
    private int selFocus;                                // 选角页当前焦点角色卡下标
    private int selRow;                                  // 选角页焦点行：0=角色卡行，1=底部功能栏
    private boolean selChipsReady;                       // 人物升起动画完成后才贴玩家名牌（否则空白卡先亮名牌=bug）
    private android.view.View[] selCardViews;            // 角色卡容器（焦点高亮 + 系统焦点同步）
    private ImageView selArtBgView;                      // 选角页游戏背景图（真图，淡入替换占位）
    private Bitmap selectBgBitmap;                       // 选角页已解码的游戏背景：过场复用一次，淡出后回收（非跨页缓存）
    private ImageView selPlaceholderBg;                  // 选角页占位背景（列表页已缓存封面临时铺底，不写磁盘）
    private Bitmap gameCoverCache;                       // 选角页顺带读出的游戏包原图封面，供准备页用（比列表缩略图清晰）
    private String gameCoverCacheKey;                    // 缓存对应的歌曲标识，切歌即失效
    private final ArrayList<ValueAnimator> selLoadAnims = new ArrayList<>(); // 角色卡加载呼吸动画
    private boolean selBeatOn;                           // 选角页人物"咚哒"节拍是否开启
    private ImageView[] selCardEchoes;                   // 每张立绘下层的"哒"影子层：放大淡出
    // 选角页歌曲预览（仅普通游玩页）——独立播放器，加载当前歌曲 ogg，从30秒处淡入播放；
    //  角色跳动改用该曲真实 BPM。失败全部静默，绝不影响游戏主链路。
    private MediaPlayer previewPlayer;                   // 预览播放器（独立，不碰 audio/bgmPlayer）
    private File previewTempFile;                        // 预览音频落盘临时文件
    private int previewGen;                              // 预览加载代次：切歌/离开即作废旧结果
    private float previewBpm;                            // 当前歌曲真实 BPM（>0 有效），0=未知回退主题 BPM
    private long previewStartPosMs = 30000L;             // 预览起始位置：30 秒
    private boolean bgmDuckedByPreview;                  // 预览播放期间列表 BGM 被淡出，离开时恢复
    private final Handler previewFadeHandler = new Handler(Looper.getMainLooper());
    private Runnable previewFadeTask;
    /** 选角页"咚哒咚哒"：半拍一交替——咚=前景立绘轻微跳动；哒=下层影子图放大淡出。背景图完全不动。 */
    private final Runnable selBeatTick = new Runnable() {
        public void run() {
            if (!selBeatOn || !inSelectScreen) return;
            float dong = 0f;  // 咚强度 0~1（半拍内 0→1→0）
            float da = -1f;   // 哒进度 0~1（<0 表示当前是咚拍）
            // 优先跟预览播放器的真实 BPM/位置；没有预览则回退 bgmPlayer + 主题 BPM。
            float beatBpm = (previewBpm > 0 && previewPlayer != null) ? previewBpm : theme.bpm;
            long p = 0;
            boolean haveClock = false;
            if (previewBpm > 0 && previewPlayer != null) {
                try { if (previewPlayer.isPlaying()) { p = previewPlayer.getCurrentPosition(); haveClock = true; } }
                catch (IllegalStateException ignored) {}
            }
            if (!haveClock && bgmPlayer != null) {
                try { p = bgmPlayer.isPlaying() ? bgmPlayer.getCurrentPosition() : 0; haveClock = true; }
                catch (IllegalStateException ignored) {}
            }
            if (haveClock && beatBpm > 0) {
                long beatMs = Math.max(100, Math.round(60000f / beatBpm));
                long halfMs = Math.max(50, beatMs / 2);   // 半拍：咚、哒各占一半
                long beatIdx = p / beatMs;                  // 第几拍
                long halfIdx = p / halfMs;
                float phase = (p % halfMs) / (float) halfMs; // 0→1
                if ((halfIdx & 1) == 0) dong = (float) Math.sin(Math.PI * phase); // 咚：每拍跳一下
                else if ((beatIdx & 1) == 0) da = phase;     // 哒：影子放大淡出，频率减半（每两拍一次）
            }
            float s = 1f + 0.010f * dong;  // 咚：立绘轻微跳动（极小幅，不喧宾夺主）
            if (selCards != null) {
                for (ImageView iv : selCards) {
                    if (iv != null && iv.getParent() != null) { iv.setScaleX(s); iv.setScaleY(s); }
                }
            }
            // 哒：下层同一张立绘放大(1.0→1.16)并淡出(0.5→0)；咚拍影子完全透明。
            // 降频到 ~30fps：大立绘每帧缩放+透明合成在老电视 GPU 上开销大，33ms 肉眼几乎无差、负载减半。
            if (selCardEchoes != null) {
                for (ImageView echo : selCardEchoes) {
                    if (echo == null || echo.getParent() == null) continue;
                    if (da < 0f) { echo.setAlpha(0f); echo.setScaleX(1f); echo.setScaleY(1f); }
                    else {
                        echo.setAlpha(0.5f * (1f - da));
                        float es = 1f + 0.16f * da;
                        echo.setScaleX(es); echo.setScaleY(es);
                    }
                }
            }
            ui.postDelayed(this, 33);
        }
    };
    private void startSelBeat() {
        if (selBeatOn) return;
        selBeatOn = true;
        ui.removeCallbacks(selBeatTick);
        ui.post(selBeatTick);
        startSongPreview(selectRef, selectGen); // 入场完成→加载歌曲并从30秒处淡入预览
    }
    private void stopSelBeat() {
        selBeatOn = false;
        ui.removeCallbacks(selBeatTick);
        stopSongPreview();
        if (selCards != null) for (ImageView iv : selCards) if (iv != null) {
            iv.setScaleX(1f); iv.setScaleY(1f);
        }
        if (selCardEchoes != null) for (ImageView echo : selCardEchoes) if (echo != null) {
            echo.setAlpha(0f); echo.setScaleX(1f); echo.setScaleY(1f);
        }
    }

    // ==================== 选角页歌曲预览（仅普通游玩页） ====================
    /** 释放预览播放器（不淡出，立即停）：切歌/离开/失败路径走这里，恢复 BGM。 */
    private void stopSongPreview() { stopSongPreview(true); }

    /** 切歌或离开选角页时恢复菜单音乐。直接开跳时传入 false，避免两段音乐之间插入菜单音乐。 */
    private void stopSongPreview(boolean restoreBgm) {
        previewGen++;
        if (previewFadeTask != null) { previewFadeHandler.removeCallbacks(previewFadeTask); previewFadeTask = null; }
        final MediaPlayer old = previewPlayer; previewPlayer = null;
        final File oldFile = previewTempFile; previewTempFile = null;
        previewBpm = 0f;
        if (old != null) {
            try { if (old.isPlaying()) old.stop(); } catch (Exception ignored) {}
            try { old.release(); } catch (Exception ignored) {}
        }
        final File del = oldFile;
        work.execute(() -> { if (del != null && del.exists()) deleteTemp(del); });
        if (restoreBgm) {
            restoreBgmAfterPreview(); // 切歌/返回选角页/离开：恢复被让位淡出的列表 BGM
        } else {
            bgmDuckedByPreview = false; // 开歌：清除让位标志，BGM 保持静音直到游戏流程接管
        }
    }

    /** 预览停止后恢复被让位淡出的列表 BGM；播放/暂停态由各自流程接管，绝不在这里抢恢复。 */
    private void restoreBgmAfterPreview() {
        if (!bgmDuckedByPreview) return;
        bgmDuckedByPreview = false;
        if (bgmPlayer == null || !bgmOn()) return;
        if (bgmPausedByPlayback || bgmPlayingOnPause || songLoading) return; // 游戏流程已接管，交给 ensureBgm
        fadeBgm(1f, 800, false);
    }

    /** 淡出预览后停止（歌曲加载完成时用，约 400ms）。restoreBgm=false：不淡入背景音，直接接游戏音乐。 */
    private void fadeOutSongPreview() {
        final MediaPlayer mp = previewPlayer;
        if (mp == null) { stopSongPreview(false); return; }
        if (previewFadeTask != null) previewFadeHandler.removeCallbacks(previewFadeTask);
        final long start = System.currentTimeMillis();
        final int gen = ++previewGen;
        previewFadeTask = new Runnable() {
            public void run() {
                if (gen != previewGen || previewPlayer != mp) return;
                float t = Math.min(1f, (System.currentTimeMillis() - start) / 400f);
                try { mp.setVolume(1f - t, 1f - t); } catch (Exception ignored) {}
                if (t < 1f) previewFadeHandler.postDelayed(this, 30);
                else stopSongPreview(false); // 开歌路径：不恢复 BGM
            }
        };
        previewFadeHandler.post(previewFadeTask);
    }

    /** 后台加载当前歌曲 ogg + 真实 BPM，主线程从 30 秒处淡入播放预览。失败静默。 */
    private void startSongPreview(SongRef ref, final int gen) {
        if (ref == null) return;
        final int myGen = ++previewGen;
        artWork.execute(() -> {
            Ipk ipk = null;
            byte[] audioBytes = null;
            float bpm = 0f;
            try {
                ipk = open(ref);
                // 真实 BPM：musictrack markers 前两拍间隔（与 playSong 同源算法）
                try {
                    JSONObject track = ref.legacy != null ? ref.legacy.music(ipk).structure
                            : json(ipk, ref, "musictrack.tpl.ckd").getJSONArray("COMPONENTS")
                            .getJSONObject(0).getJSONObject("trackData").getJSONObject("structure");
                    JSONArray marks = track.getJSONArray("markers");
                    if (marks.length() > 1) {
                        double beatMs = marks.getDouble(1) / 48.0 - marks.getDouble(0) / 48.0;
                        if (beatMs > 100 && beatMs < 2000) bpm = (float) (60000.0 / beatMs);
                    }
                } catch (Exception ignored) {}
                // Legacy previews may have their own Ogg even when the main track is NX Opus.
                try {
                    Ipk.Entry preview = ref.legacy == null ? entry(ipk, ref, ".ogg")
                            : ref.legacy.preview();
                    audioBytes = ipk.read(preview, 24_000_000);
                }
                catch (Exception ignored) {}
            } catch (Exception ignored) {
            } finally { if (ipk != null) try { ipk.close(); } catch (Exception ignored) {} }

            if (myGen != previewGen || !inSelectScreen || audioBytes == null || audioBytes.length == 0) return;
            File tmp = null;
            MediaPlayer mp = null;
            try {
                tmp = File.createTempFile("jdtv_preview_", ".ogg", getCacheDir());
                java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp);
                try { fos.write(audioBytes); fos.flush(); } finally { fos.close(); }
                mp = new MediaPlayer();
                mp.setDataSource(tmp.getAbsolutePath());
                mp.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
                mp.prepare();
                if (mp.getDuration() > previewStartPosMs) mp.seekTo((int) previewStartPosMs);
                final int seekGen = myGen;
                final File finalTmp = tmp;
                final MediaPlayer finalMp = mp;
                final float finalBpm = bpm;
                ui.post(() -> {
                    if (seekGen != previewGen || !inSelectScreen) {
                        try { finalMp.release(); } catch (Exception ignored) {}
                        deleteTemp(finalTmp);
                        return;
                    }
                    previewPlayer = finalMp; previewTempFile = finalTmp; previewBpm = finalBpm;
                    try { finalMp.setVolume(0f, 0f); finalMp.setLooping(true); finalMp.start(); }
                    catch (Exception ignored) { stopSongPreview(); return; }
                    // 预览真正起播→列表 BGM 淡出让位（不释放、不回开头）；离开时由 stopSongPreview 恢复。
                    if (!bgmDuckedByPreview) {
                        bgmDuckedByPreview = true;
                        fadeBgm(0f, 600, true);
                    }
                    // 1 秒淡入到 60% 音量（预览不盖过操作提示）
                    final long t0 = System.currentTimeMillis();
                    previewFadeTask = new Runnable() {
                        public void run() {
                            if (previewPlayer != finalMp) return;
                            float t = Math.min(1f, (System.currentTimeMillis() - t0) / 1000f);
                            try { finalMp.setVolume(0.6f * t, 0.6f * t); } catch (Exception ignored) {}
                            if (t < 1f) previewFadeHandler.postDelayed(this, 40);
                            else previewFadeTask = null;
                        }
                    };
                    previewFadeHandler.post(previewFadeTask);
                });
            } catch (Exception e) {
                Log.w(TAG, "song preview failed: " + e.getMessage());
                if (mp != null) try { mp.release(); } catch (Exception ignored) {}
                if (tmp != null && tmp.exists()) deleteTemp(tmp);
            }
        });
    }
    private ImageView selHintOverlay;                   // 居中白色发光大字提示（皮肤随机）
    private ImageView selVerIv;                         // 顶栏左上：歌曲所属版本 logo
    private final ArrayList<ValueAnimator> selHintAnims = new ArrayList<>();
    private final ArrayList<Runnable> selHintPosts = new ArrayList<>();
    private long selectStartMs;

    /** 真实评分槽：centerMs=动作中心(相对歌曲起点)，windowMs=Duration 对应毫秒，grade=A/B/C/D。 */
    private static final class ScoreSlot {
        long centerMs; long windowMs; volatile String grade;
        boolean gold;   // 黄金动作（曲谱 GoldMove=1）：命中算 2.0 权重，额外高额加分
    }
    private final ArrayList<ArrayList<ScoreSlot>> gameSlots = new ArrayList<>();
    private volatile boolean scoringActive;
    private boolean inScoreScreen;
    private Runnable scoreCountdownRun;                // 评分页 15 秒自动返回选歌
    private TextView scoreCountdownTv;

    // ===== 多人玩家环：数据源=真实接入玩家(selPlayers) + 真实评分(gameSlots) =====
    // 每个环对应一个真实设备(src+pid)认领的角色，名字/色卡来自玩家档案(后期首页"创建角色"填充)，
    // 分数/星级/判定全部走真实评分逻辑，环只是把真实数据可视化。玩家数不固定(2~6)，按接入数动态显示。
    private static final class RoundPlayer {
        int perfectRun, shownRun;
        String src; int pid;         // 真实设备标识，用于把判定帧归到这个玩家
        String name;                 // 玩家名（玩家档案）
        int color;                   // 玩家色卡 ARGB（名牌/进度条用）
        String avatar;               // 头像（皮肤相对路径，可空）；紧凑条圆内优先显示，无则色卡底
        String cardId;               // 绑定的玩家档案 id（卡库的一张），与角色位无关
        int coach;                   // 认领的角色位（名牌贴在哪个人物上，与评分槽解耦）
        int scoreSlot;               // 独立评分槽（按设备认领序号），取分/判定向它索引 gameSlots
        int score;                   // 累计分（满 SONG_MAX_SCORE），驱动能量弧/星级/星级颜色
        String grade;                // 该角色最近一次真实判定档位 A/B/C/D/X/Y
        long gradeAtMs;              // 判定显示时刻（uptimeMillis）
        long lastGradeShowMs;        // 每个玩家独立的判定图节流时刻（多人同时判定也能各自弹图）
    }
    private final ArrayList<RoundPlayer> roundPlayers = new ArrayList<>(); // 动态：真实接入几个就显示几个环
    private static final String[] GRADE_KEYS = {"A", "B", "C", "D", "X", "Y"};
    private static final String[] GRADE_WORDS = {"完美", "很棒", "不错", "还行", "失误", "黄金"};
    private int scoreNumCoach = 1;
    private boolean[] gShaking = new boolean[2];
    private long[] gShakeStart = new long[2];
    private double[] gShakePeak = new double[2];    // 本次晃动过程中的角速度峰值
    private synchronized void onGameFrame(int coach, float gx, float gy, float gz, long sample) {
        // 暂停期间音频 getCurrentPosition 冻结在某一值，若继续判定会把所有挥手判给同一槽→全是假 D。
        if (!scoringActive || waitingForMedia || showPause || audio == null || coach < 0 || coach >= scoreNumCoach
                || coach >= gShaking.length || coach >= gameSlots.size()) return;
        // 取三轴角速度模长：按动作时机和峰值幅度评分。
        double mag = Math.sqrt(gx * gx + gy * gy + gz * gz);
        // 用当前歌曲播放位置作为判定时刻，与评分槽 centerMs（相对歌曲起点）同一时间轴。
        // 音频播放位置由主线程 frameCallback 每帧刷新到 audioClockMs（volatile）：
        // ExoPlayer 回退时它必须在创建它的主线程访问，判定线程直接读缓存，避免 wrong-thread 崩溃。
        long anchor = clockReadAt;
        long pos = audioClockMs;
        long age = SystemClock.elapsedRealtime() - sample;
        if (sample > 0 && age >= -25 && age <= 350 && Math.abs(sample - anchor) <= 400)
            pos += sample - anchor;
        // 前5秒动作图不显示、评分槽也不创建(SONG_INTRO_SKIP_MS)，
        // 这段时间的挥手一律忽略——不归槽、不记DISCARD、不计起手、不弹判定，
        // 避免保护期内的挥手被判给5秒后第一个槽、把那个槽坑成"补判失误"。
        if (pos < SONG_INTRO_SKIP_MS) return;
        // 起手只记录，挥手结束时统一判定——因为幅度分级要拿到整次挥手的峰值才公平。
        // 时间判定点仍用【起手时刻 gShakeStart】，峰值只用来做幅度封顶。
        if (!gShaking[coach] && mag >= SHAKE_ON) {
            gShaking[coach] = true;
            gShakeStart[coach] = pos;

            gShakePeak[coach] = mag;
        } else if (gShaking[coach]) {
            if (mag > gShakePeak[coach]) { gShakePeak[coach] = mag; }   // 追踪本次挥手峰值（幅度分级用）
            // 门控：等角速度落回阈值以下（或零漂超时）才结束本次挥手并判定。
            boolean timedOut = pos - gShakeStart[coach] > 900;
            if (mag < SHAKE_OFF || timedOut) {
                gShaking[coach] = false;
                judgeGameSlot(coach, gShakeStart[coach], gShakePeak[coach]);
            }
        }
    }

    private synchronized void checkMissedSlots(long pos) {
        if (!scoringActive || waitingForMedia || showPause || inScoreScreen) return;
        for (int c = 0; c < gameSlots.size(); c++) {
            ArrayList<ScoreSlot> slots = gameSlots.get(c);
            if (slots == null) continue;
            for (ScoreSlot s : slots) {
                if (s.grade != null) continue;
                long window = JoyScoring.acceptMs(s.windowMs);
                if (pos <= s.centerMs + window + 350) continue;
                if (gShaking[c] && Math.abs(gShakeStart[c] - s.centerMs) <= window && pos - gShakeStart[c] <= 1250) continue; // 窗口还没过完，再等等
                s.grade = "X";                                         // 失误：0 分
                final int coach = c;  // 此处 c=设备评分槽号（非角色位）
                ui.post(() -> {
                    long nowMs = SystemClock.uptimeMillis();
                    int realScore = (coach >= 0 && coach < gameSlots.size())
                            ? calcScore(gameSlots.get(coach)) : 0;
                    for (RoundPlayer sp : roundPlayers) {
                        if (sp.scoreSlot != coach) continue;   // 按设备槽归分
                        sp.score = realScore;
                        sp.perfectRun = sp.shownRun = 0;
                        if (nowMs - sp.lastGradeShowMs >= 900L) {
                            sp.lastGradeShowMs = nowMs;
                            sp.grade = "X";
                            sp.gradeAtMs = nowMs;
                        }
                    }
                    if (timeline != null) timeline.invalidate();
                });
            }
        }
    }

    /** 每首歌满分固定 13333（Just Dance 经典满分）。动作只留评级，结算按评级权重换算。 */
    private static final int SONG_MAX_SCORE = 13333;

    /** 全曲按判定权重归一化，黄金动作权重翻倍，漏挥扣分。 */
    private int calcScore(ArrayList<ScoreSlot> slots) {
        if (slots == null || slots.isEmpty()) return 0;
        double got = 0, max = 0;
        for (ScoreSlot s : slots) {
            String g = s.grade;
            // ABCDE五档——A/B/C加分、D不加分(0)、E失误扣分(-5)。
            // 未判定和失误的动作也计入总数。
            got += JoyScoring.points(g) / 10.0;  // null=0 / D=0 / E=-0.5(扣分)
            max += s.gold ? 2.0 : 1.0;                 // 该槽满权重（黄金2.0）
        }
        if (max <= 0) return 0;
        // 全完美+黄金全中=13333；扣分可能让 got 为负，clamp 到 0 防止负分。
        int score = (int) Math.round(SONG_MAX_SCORE * got / max);
        return Math.max(0, score);
    }

    /** 星级档位：10-3999 / 24000-5999 / 36000-7999 / 48000-9999 /
     *  510000-10999(金黄) / 超级星11000-11999(蓝紫发光) / 百万星12000+(玫红炫彩，最高13333)。 */
    private static int starLevel(int score) {
        if (score >= 12000) return 7;
        if (score >= 11000) return 6;
        if (score >= 10000) return 5;
        if (score >= 8000) return 4;
        if (score >= 6000) return 3;
        if (score >= 4000) return 2;
        return 1;
    }

    private static String starLabel(int lv) {
        switch (lv) {
            case 7: return "百万星 MEGASTAR";
            case 6: return "超级星 SUPERSTAR";
            case 5: return "★★★★★";
            case 4: return "★★★★";
            case 3: return "★★★";
            case 2: return "★★";
            default: return "★";
        }
    }
    /** 封面右下角评级1~4星与5星低段一律金黄；11000~11999 蓝紫；12000+ 玫红。
     *  此色仅封面右下角(starLevel 路径)使用；评分页只传 5/7、游戏内名牌走 ringStarColor，均不受影响。 */
    private static int starColor(int lv) {
        switch (lv) {
            case 7: return 0xffff4fb0; // 玫红 12000+
            case 6: return 0xff7b8cff; // 蓝紫 11000~11999
            case 5: return 0xffffcc33; // 金黄 10000~10999
            default: return 0xffffcc33; // 1~4星 金黄
        }
    }

    /** 播完：没挥手的槽记 E/X（失误 0 分），停止判定，显示评分页。 */
    private synchronized void finishGameAndScore() {
        if (!active) return;

        // 歌曲在挥动途中结束时保留最后一次有效起手。
        if (scoringActive) {
            for (int i=0; i<gameSlots.size() && i<gShaking.length; i++) {
                if (gShaking[i]) { gShaking[i]=false; judgeGameSlot(i,gShakeStart[i],gShakePeak[i]); }
            }
        }
        scoringActive = false;
        // 未挥手的动作按零分结算，与实时得分保持一致。
        for (ArrayList<ScoreSlot> slots : gameSlots)
            for (ScoreSlot s : slots) if (s.grade == null) s.grade = "X";
        String songName = playingRef != null
                ? (playingRef.idxTitle != null && !playingRef.idxTitle.isEmpty()
                    ? playingRef.idxTitle : playingRef.name) : "未知歌曲";
        int bestScore = 0;
        if (playingRef != null) {
            for (ArrayList<ScoreSlot> slots : gameSlots) bestScore = Math.max(bestScore, calcScore(slots));
            saveSongScore(playingRef, bestScore);
        }
        long workoutDurMs = 0;
        // Joy-Con 不采集心率，保留历史记录的字段布局。
        int avgHr = 0, maxHr = 0;
        if (workoutStartMs > 0) {
            long nowMs = System.currentTimeMillis();
            long pauseMs = workoutPauseAccumMs + (workoutPauseStartMs > 0 ? nowMs - workoutPauseStartMs : 0);
            workoutDurMs = Math.max(0, nowMs - workoutStartMs - pauseMs);
            workoutStartMs = 0; // 防止 replay/重复结算二次写入
        }
        for (RoundPlayer sp : roundPlayers) {
            if (sp.cardId == null || sp.cardId.isEmpty()) continue;
            int sc = (sp.scoreSlot >= 0 && sp.scoreSlot < gameSlots.size())
                    ? calcScore(gameSlots.get(sp.scoreSlot)) : sp.score;
            // 临时玩家只有本局真的拿到成绩（分数>0）才转成正式卡入库并落盘，否则丢弃。
            if (sp.cardId.startsWith("tmp_")) {
                if (sc <= 0) continue;
                PlayerCard formal = newPlayerCard(shortPlayerName(sp.name),
                        sp.color != 0 ? sp.color : CARD_PALETTE[0]);
                formal.avatar = sp.avatar;
                playerCards.add(formal);
                sp.cardId = formal.id;
                savePlayerCards(); // 立刻落盘，进卡库
            }
            if (workoutDurMs > 0) {
                PlayerCard pc = findCard(sp.cardId);
                recordWorkout(workoutDurMs, sc, songName, avgHr, maxHr,
                        pc != null ? pc.name : sp.name, pc != null ? pc.weightKg : 0, sp.cardId);
                recordCardResult(sp.cardId, songName, sc, workoutDurMs, avgHr, maxHr,
                        pc != null ? pc.weightKg : 0);
            }
        }
        stopPlayback(); // 释放播放器并让 active=false，评分页返回键才正常；不清 gameSlots
        showScoreScreen();
    }

    private void showScoreScreen() {
        inPlaySession = false; // 评分页不是游玩界面，手柄恢复操作
        clearLateJoinHint();   // 离开游玩页：提示立即消失
        inScoreScreen = true;
        fadeBgm(1f, 900, false); // 评分页淡入背景音乐
        screen(null);
        status.setVisibility(View.GONE);
        root.setPadding(0,0,0,0);
        RoundStage stage = new RoundStage(this,theme);
        root.addView(stage,new LinearLayout.LayoutParams(-1,-1));
        String songTitle = playingRef != null
                ? (playingRef.idxTitle != null && !playingRef.idxTitle.isEmpty() ? playingRef.idxTitle : playingRef.name)
                : "未知歌曲";
        String songArtist = (playingRef != null && playingRef.idxArtist != null) ? playingRef.idxArtist : "";

        scoreCountdownTv = stage.results(songTitle,songArtist,scoreTimer(15));
        String[] grades = {gradeWord("Y"),gradeWord("A"),gradeWord("B"),
                gradeWord("C"),gradeWord("D"),gradeWord("X")};
        int n = Math.min(6,roundPlayers.isEmpty() ? Math.min(scoreNumCoach,gameSlots.size()) : roundPlayers.size());
        if (n == 0) stage.empty();
        for (int i=0;i<n;i++) {
            String name;
            String avatar = "";
            int score, coach;
            if (i < roundPlayers.size()) {
                RoundPlayer sp = roundPlayers.get(i);
                //   游戏内顶部名牌仍用裁剪的 sp.name，两处互不影响；临时卡无档案时回退 sp.name。
                PlayerCard scorePc = findCard(sp.cardId);
                name = (scorePc != null && scorePc.name != null && !scorePc.name.isEmpty()) ? scorePc.name : sp.name;
                coach = sp.scoreSlot;   // 评分页按设备槽取分
                avatar = sp.avatar == null ? "" : sp.avatar;
                score = (coach >= 0 && coach < gameSlots.size())
                        ? calcScore(gameSlots.get(coach)) : sp.score;
            } else {
                name = "舞者 " + (i + 1);
                coach = i;
                score = i < gameSlots.size() ? calcScore(gameSlots.get(i)) : 0;
            }
            int[] cnt = new int[6];
            if (coach >= 0 && coach < gameSlots.size()) {
                for (ScoreSlot s : gameSlots.get(coach)) {
                    if ("Y".equals(s.grade)) cnt[0]++;
                    else if ("A".equals(s.grade)) cnt[1]++;
                    else if ("B".equals(s.grade)) cnt[2]++;
                    else if ("C".equals(s.grade)) cnt[3]++;
                    else if ("D".equals(s.grade)) cnt[4]++;
                    else cnt[5]++;
                }
            }
            Drawable portrait = "鬼鬼".equals(name) ? getDrawable(R.drawable.home_red)
                    : "蛋蛋".equals(name) ? getDrawable(R.drawable.home_plaid) : tabAvatarDrawable(avatar,dp(42));
            int stars = score > 0 ? scoreStars(score) : 0;
            stage.player(i,n,name,portrait,score,stars,ringStarColor(stars,score),grades,cnt);
        }
        Button replay = stage.action("再来一次",604,451,144,false);
        replay.setOnClickListener(v -> replaySong());
        Button back = stage.action(fromQuickNav ? "下一首" : "返回列表",764,451,144,false);
        back.setOnClickListener(v -> { cancelScoreCountdown(); inScoreScreen = false; afterScore(); });
        back.requestFocus();
        startScoreCountdown();
    }

    private String scoreTimer(int seconds) {
        return seconds + (fromQuickNav ? " 秒后进入下一首" : " 秒后返回列表");
    }

    /** 评分页结束后的去向：全曲随机→随机下一首进选角页（带15秒倒计时）；否则回歌曲列表。 */
    private void afterScore() {
        if (fromQuickNav) { quickRandomPlay(); return; }
        returnToSongs();
    }

    /** 评分页 15 秒倒计时：每秒刷新提示，到 0 自动返回选歌界面。 */
    private void startScoreCountdown() {
        cancelScoreCountdown();
        final int[] left = {15};
        scoreCountdownRun = new Runnable() {
            @Override public void run() {
                if (!inScoreScreen) return;
                if (backgrounded || pairing != null) { ui.postDelayed(this,1000); return; }
                left[0]--;
                if (left[0] <= 0) {
                    inScoreScreen = false;
                    afterScore();
                    return;
                }
                if (scoreCountdownTv != null) scoreCountdownTv.setText(scoreTimer(left[0]));
                ui.postDelayed(this, 1000L);
            }
        };
        ui.postDelayed(scoreCountdownRun, 1000L);
    }

    private void cancelScoreCountdown() {
        if (scoreCountdownRun != null) { ui.removeCallbacks(scoreCountdownRun); scoreCountdownRun = null; }
        // 不置空 scoreCountdownTv：显示对象在评分页存活期间一直有效。
    }

    /** 把一次晃动（起点时刻）判给时间上最近的评分槽（按球判，不按“未判槽”逐个吃）。
     *  不能跳过已判槽去找下一个未判槽——那样一旦开头误触占了 slot0，
     *  后面每次正确挥手都被推给更靠后的槽，偏差滚雪球（明明差6ms却判到-19000ms的槽）。 */
    private void judgeGameSlot(int coach, long shakeMs, double peak) {
        if (coach < 0 || coach >= gameSlots.size()) return;
        ArrayList<ScoreSlot> slots = gameSlots.get(coach);
        if (slots.isEmpty()) return;
        int best = -1; long bestDelta = Long.MAX_VALUE;
        for (int i = 0; i < slots.size(); i++) {
            ScoreSlot s = slots.get(i);
            long d = Math.abs(shakeMs - s.centerMs);
            if (d < bestDelta) { bestDelta = d; best = i; }
        }
        ScoreSlot s = slots.get(best);
        if (s.grade != null) return;
        String g = JoyScoring.judge(bestDelta, s.windowMs, peak, s.gold);
        if (g == null) return;
        s.grade = g;
        ui.post(() -> {
            {
                int realScore = (coach >= 0 && coach < gameSlots.size())
                        ? calcScore(gameSlots.get(coach)) : 0;
                long nowMs = SystemClock.uptimeMillis();
                // 仅 G 触发金色全屏边缘爆发
                if ("Y".equals(g) || "G".equals(g)) edgeBurstAtMs = nowMs;
                // 分数每次判定都真实累计（环/五星照常涨）。判定图按“每个玩家独立”节流：
                // 多人同时判定时每人各自的 lastGradeShowMs，保证人人都能弹图；单个玩家每 900ms 最多一张。
                for (RoundPlayer sp : roundPlayers) {
                    if (sp.scoreSlot != coach) continue;   // 按设备槽归分，同一角色的两名玩家独立计分
                    if (joyInput != null && JOY.equals(sp.src) && JoyScoring.points(g) > 0
                            && scoringActive && !backgrounded && !showPause)
                        joyInput.hit(sp.pid - 1, "Y".equals(g));
                    sp.score = realScore;
                    sp.perfectRun = ("A".equals(g) || "Y".equals(g)) ? sp.perfectRun + 1 : 0;
                    if (nowMs - sp.lastGradeShowMs >= 900L || "Y".equals(g)) {
                        sp.shownRun = sp.perfectRun;
                        sp.lastGradeShowMs = nowMs;
                        sp.grade = g;
                        sp.gradeAtMs = nowMs;
                    }
                }
            }
            if (timeline != null) timeline.invalidate();
        });
    }

    private static final double SHAKE_ON = 1.2;        // 挥手起手阈值(rad/s)：1.2（轻挥没反应→再降，覆盖轻动作峰值1.16+，仍高于噪声0.8）
    private static final double SHAKE_OFF = 0.6;       // 挥手结束阈值(滞回)：0.6
    private String settingsThemeName(String name) {
        return "default".equalsIgnoreCase(name) ? "默认主题" : name;
    }

    private void themeSettings() {
        OptionsPage page = new OptionsPage("游戏主题",this::uiSettings);
        String cur = SkinTheme.currentName(this);
        if (themeNames.isEmpty()) themeNames.add("default");
        for (String folder : themeNames) {
            boolean active = folder.equals(cur);
            if (active) settingsFocus.put(page.title,page.rows.getChildCount());
            String label = active ? theme.displayName : themeDisplayName(folder);
            page.option(SettingsIcon.Kind.COLOR,settingsThemeName(label),active ? "当前" : "",
                    active ? "正在使用这个主题。" : "选择后会重新加载游戏并应用新的配色和背景。", () -> {
                if (!active) {
                    SkinTheme.saveName(this,folder);
                    recreate();
                } else uiSettings();
            });
        }
        page.show();
    }

    /** 界面设置入口：提示大小 + 歌词/彩线颜色。 */
    private void uiSettings() {
        OptionsPage page = new OptionsPage("画面与提示",this::settingsMenu);
        page.option(SettingsIcon.Kind.SCREEN,"舞步提示大小",figureName().split("（")[0],"调整跳舞时动作提示的大小。",this::figureSizeSettings);
        page.option(SettingsIcon.Kind.COLOR,"歌词与提示颜色",colorModeName(),"设置歌词高亮和判定线的颜色。",this::colorSettings);
        page.option(SettingsIcon.Kind.COLOR,"游戏主题",settingsThemeName(theme.displayName),"更换菜单配色和背景。",this::themeSettings);
        page.option(SettingsIcon.Kind.LIBRARY,"导入主题",null,"从设备中选择 ZIP 主题包。",this::pickSkinZip);
        page.show();
    }

    /** 提示大小：小1.15 / 中1.25 / 大1.35 / 加大1.45。 */
    private void figureSizeSettings() {
        OptionsPage page = new OptionsPage("舞步提示大小",this::uiSettings);
        for (int i=0; i<FIGURE_SCALES.length; i++) {
            int size = FIGURE_SCALES[i];
            page.option(SettingsIcon.Kind.SCREEN,FIGURE_NAMES[i].split("（")[0],figureScale()==size ? "当前" : "",
                    "下次进入歌曲时生效。", () -> { saveFigureScale(size); uiSettings(); });
            if (size==figureScale()) settingsFocus.put(page.title,i);
        }
        page.show();
    }

    private void colorSettings() {
        OptionsPage page = new OptionsPage("歌词与提示颜色",this::uiSettings);
        page.option(SettingsIcon.Kind.COLOR,"霓虹蓝",colorMode()==2 ? "当前" : "","与左侧玩家的蓝色光环一致。",
                () -> { saveColorMode(2); uiSettings(); });
        page.option(SettingsIcon.Kind.COLOR,"随机",colorMode()==0 ? "当前" : "","每首歌随机换一种颜色。",
                () -> { saveColorMode(0); uiSettings(); });
        settingsFocus.put(page.title,colorMode()==0 ? 1 : 0);
        for (int i=0; i<PRESET_COLORS.length; i++) {
            int color = PRESET_COLORS[i];
            boolean chosen = colorMode()==1 && color==fixedColor();
            if (chosen) settingsFocus.put(page.title,i+2);
            page.option(SettingsIcon.Kind.COLOR,PRESET_NAMES[i],chosen ? "当前" : "","下次进入歌曲时生效。",
                    () -> { saveColorMode(1); saveFixedColor(color); uiSettings(); });
        }
        page.show();
    }

    private int figureScale() {
        return getSharedPreferences(PREF_UI, 0).getInt(KEY_FIGURE_SCALE, 125);
    }
    private void saveFigureScale(int v) {
        getSharedPreferences(PREF_UI, 0).edit().putInt(KEY_FIGURE_SCALE, v).apply();
    }
    private String figureName() {
        int v = figureScale();
        for (int k = 0; k < FIGURE_SCALES.length; k++) if (FIGURE_SCALES[k] == v) return FIGURE_NAMES[k];
        return "中（1.25）";
    }
    private int colorMode() {
        return getSharedPreferences(PREF_UI, 0).getInt(KEY_COLOR_MODE, 2);
    }
    private void saveColorMode(int m) {
        getSharedPreferences(PREF_UI, 0).edit().putInt(KEY_COLOR_MODE, m).apply();
    }
    private int fixedColor() {
        return getSharedPreferences(PREF_UI, 0).getInt(KEY_FIXED_COLOR, PRESET_COLORS[0]);
    }
    private void saveFixedColor(int c) {
        getSharedPreferences(PREF_UI, 0).edit().putInt(KEY_FIXED_COLOR, c).apply();
    }
    private String colorModeName() {
        if (colorMode() == 2) return "霓虹蓝";
        if (colorMode() == 0) return "随机";
        int c = fixedColor();
        for (int k = 0; k < PRESET_COLORS.length; k++) if (PRESET_COLORS[k] == c) return PRESET_NAMES[k];
        return "固定";
    }


    /** 解码设置：视频解码 + 音频解码合并页，改完重新进入歌曲生效。 */
    private void decoderSettings() {
        OptionsPage page = new OptionsPage("播放兼容性",this::advancedSettings);
        String[] video = {"自动","优先硬件解码","优先软件解码"};
        String[] audio = {"自动","系统播放器","兼容模式"};
        for (int i=0; i<video.length; i++) {
            int mode = i;
            page.option(SettingsIcon.Kind.SCREEN,"画面 · " + video[i],decodeMode()==i ? "当前" : "",
                    "通常选择自动。画面卡顿时可尝试其他方式。",() -> { saveDecodeMode(mode); decoderSettings(); });
        }
        for (int i=0; i<audio.length; i++) {
            int mode = i;
            page.option(SettingsIcon.Kind.MUSIC,"声音 · " + audio[i],audioMode()==i ? "当前" : "",
                    "有画面却没有声音时，试试兼容模式。",() -> { saveAudioMode(mode); decoderSettings(); });
        }
        page.show();
    }

    private int decodeMode() {
        return getSharedPreferences(PREF_DECODE, 0).getInt(KEY_DECODE_MODE, 0);
    }

    private void saveDecodeMode(int mode) {
        getSharedPreferences(PREF_DECODE, 0).edit().putInt(KEY_DECODE_MODE, mode).apply();
    }

    private int audioMode() {
        return getSharedPreferences(PREF_AUDIO, 0).getInt(KEY_AUDIO_MODE, 0);
    }
    private void saveAudioMode(int mode) {
        getSharedPreferences(PREF_AUDIO, 0).edit().putInt(KEY_AUDIO_MODE, mode).apply();
    }

    /** 音频设置：系统播放器 / ExoPlayer 兼容模式。峰米等 Amlogic 设备播 Ogg 会「假成功但无声」，
     *  自动模式下识别到这类设备直接用 ExoPlayer；其他设备保持系统播放器。改完重新进歌生效。 */
    private void audioSettings() {
        atHome = true;
        inSettingsSub = true;
        int mode = audioMode();
        screen("舞力全开TV版 · 音频设置");
        status.setText("有画面没声音时选「ExoPlayer 兼容模式」。改完重新进入歌曲生效。\n"
                + "自动：峰米/Formovie 等设备自动用 ExoPlayer，其他设备用系统播放器。");
        status.setVisibility(View.VISIBLE);
        final String[] names = {"自动（推荐）", "系统播放器", "ExoPlayer 兼容模式"};
        final Button[] bs = new Button[names.length];
        for (int k = 0; k < names.length; k++) {
            final int m = k;
            bs[k] = button((m == mode ? "● " : "○ ") + names[m]);
            root.addView(bs[k]);
            bs[k].setOnClickListener(v -> {
                saveAudioMode(m);
                audioSettings(); // 刷新选中标记
            });
        }
        Button back = button("返回");
        root.addView(back);
        back.requestFocus();
        back.setOnClickListener(v -> settingsMenu());
        focusNextFrame(bs[mode]);
    }

    /** 是否用 ExoPlayer 播主音频：自动模式按设备判断；手动模式直接按用户选择。 */
    private boolean useExoAudio() {
        int m = audioMode();
        if (m == 1) return false;                 // 系统播放器
        if (m == 2) return true;                  // ExoPlayer 兼容模式
        return fakeAudioPrepareDevice();          // 自动
    }

    private String scanSummary = "";
    private final ArrayList<String> scanIssues = new ArrayList<>();

    private void scanDetails() {
        screen("曲库扫描结果");
        status.setText(scanSummary);
        root.setTag("scanDetails");
        Button back = button("返回曲库维护");
        back.setOnClickListener(v -> libraryMaintenance());
        root.addView(back);
        ListView list = new ListView(this);
        list.setAdapter(new BaseAdapter() {
            public int getCount() { return scanIssues.size(); }
            public Object getItem(int i) { return scanIssues.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View old, ViewGroup parent) {
                TextView row = text(scanIssues.get(i), 15);
                row.setPadding(dp(12), dp(8), dp(12), dp(8));
                row.setBackground(rowSelector());
                return row;
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        focusNextFrame(back);
    }

    private void settings(boolean first) {
        stopPlayback();
        atHome = true;
        OptionsPage page = new OptionsPage(first ? "选择曲库来源" : "我的曲库",this::settingsMenu);
        boolean canScan = cachedCreds != null && cachedCreds.length >= 3 && cachedCreds[0] != null
                && (cachedCreds[0].startsWith("smb://") || cachedCreds[0].startsWith("file://"));
        if (canScan) {
            page.option(SettingsIcon.Kind.REFRESH,"刷新曲库",null,"扫描当前文件夹，查找新添加的歌曲。", () -> {
                inSettingsSub = false;
                connect(cachedCreds[0], cachedCreds[1], cachedCreds[2], false);
            });
        }
        page.option(SettingsIcon.Kind.LIBRARY,"局域网共享",null,"连接同一网络中电脑或存储设备的共享文件夹。",this::gameFileLan);
        page.option(SettingsIcon.Kind.CLOUD,"网络云盘",null,"通过 WebDAV 连接云盘。",this::gameFileWebDav);
        page.option(SettingsIcon.Kind.LIBRARY,"本地文件夹",null,"选择电视内存中的歌曲文件夹。",() -> withStorage(() -> browseLocalDir(new File("/storage/emulated/0"))));
        page.option(SettingsIcon.Kind.LIBRARY,"移动存储",null,"读取 U 盘或移动硬盘中的歌曲。",() -> withStorage(this::browseMobileRoots));
        page.option(SettingsIcon.Kind.PHONE,"远程管理歌曲",null,"用同一网络中的其他设备管理歌曲。",this::songAdminScreen);
        if (canScan) page.option(SettingsIcon.Kind.OPTIONS,"曲库维护",null,"查看扫描结果，排查缺少歌曲的问题。",this::libraryMaintenance);
        page.show();
    }

    private void libraryMaintenance() {
        OptionsPage page = new OptionsPage("曲库维护",() -> settings(false));
        if (cachedCreds != null && cachedCreds.length >= 3) {
            page.option(SettingsIcon.Kind.REFRESH,"重新扫描全部歌曲",null,"刷新后仍缺少歌曲时使用，扫描可能需要几分钟。",() -> {
                inSettingsSub = false;
                connect(cachedCreds[0], cachedCreds[1], cachedCreds[2], false,true);
            });
            if (!scanSummary.isEmpty() || !scanIssues.isEmpty()) page.option(SettingsIcon.Kind.INFO,"扫描结果",null,"查看上次扫描的详细信息。",this::scanDetails);
        }
        page.show();
    }

    /** 网络云盘设置：填标准 WebDAV 服务地址 + 账号 + 密码（不限定具体服务端）。 */
    private void gameFileWebDav() {
        inSettingsSub = true;
        screen("网络云盘");
        String[] c = null;
        try { c = loadWebDav(); } catch (Exception ignored) {}
        status.setText("输入云盘的 WebDAV 地址和登录信息，建议优先使用 HTTPS。播放歌曲需要保持联网。");
        final EditText path = field("http://服务器:端口/dav/", c != null ? c[0] : "http://", false);
        final EditText user = field("用户名", c != null ? c[1] : "", false);
        final EditText pass = field("密码", c != null ? c[2] : "", true);
        Button test = button("测试连接");
        Button save = button("连接并使用");
        Button back = button("返回");
        root.addView(test); root.addView(path); root.addView(user); root.addView(pass);
        root.addView(save); root.addView(back);
        back.setOnClickListener(v -> settings(false));
        test.requestFocus();
        test.setOnClickListener(v -> {
            final String url = path.getText().toString().trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                status.setText("地址必须以 http:// 或 https:// 开头"); return;
            }
            status.setText("正在测试连接…");
            final String u = user.getText().toString(), p = pass.getText().toString();
            work.execute(() -> {
                try {
                    WebDavSource.Config cfg = new WebDavSource.Config(url, u, p, getCacheDir());
                    cfg.test();
                    ui.post(() -> status.setText("连接成功：可点「确认使用此选项」保存并扫描曲库"));
                } catch (Exception e) {
                    ui.post(() -> status.setText("连接失败：" + e.getMessage()));
                }
            });
        });
        save.setOnClickListener(v -> {
            String url = path.getText().toString().trim();
            if (!url.endsWith("/")) url += "/";
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                status.setText("地址必须以 http:// 或 https:// 开头"); return;
            }
            final String target = url, u = user.getText().toString(), p = pass.getText().toString();
            status.setText("正在保存并连接…");
            work.execute(() -> {
                try {
                    WebDavSource.Config cfg = new WebDavSource.Config(target, u, p, getCacheDir());
                    cfg.test();
                    saveWebDav(target, u, p);
                    clearLocalSource();
                    try { ShareConfig.save(MainActivity.this, "", "", ""); } catch (Exception ignored) {}
                } catch (Exception e) {
                    ui.post(() -> status.setText("连接失败：" + e.getMessage())); return;
                }
                ui.post(() -> { cachedCreds = new String[]{target, u, p}; connectWebDav(target, u, p, false); });
            });
        });
    }

    /** 连接 WebDAV 曲库：递归列目录 → 逐个打开 IPK 读歌名/舞谱 → 显示列表（等价无索引的本地扫描路径）。 */
    private void connectWebDav(String url, String user, String pass, boolean auto) {
        localRoot = null;
        bgmFile = null; bgmSmb = null; bgmUri = null;
        atHome = false;
        loadingScreen();
        final WebDavSource.Config cfg = new WebDavSource.Config(url, user, pass, getCacheDir());
        webdavCfg = cfg;
        work.execute(() -> {
            try {
                // WebDAV 模式首页/列表背景音乐无声：WebDAV 没有 bgmFile/bgmSmb/bgmUri，
                // ensureBgm() 三源全空直接 return。这里把曲库根目录的 bgm.mp3 拉到缓存落地成 File，
                // 复用现有本地文件 BGM 播放链路（不影响游戏歌曲音频，那条本就有 WebDAV 分支）。
                loadWebDavBgm(cfg);
                // 加载 WebDAV 曲库的版本表和网络版本表。
                loadVersionNamesWebDav(cfg);
                // 秒开路径：优先读曲库自带 list/song_index.json，元数据/封面齐全，无需逐包联网打开 IPK
                ArrayList<SongRef> idxRefs = refsFromIndexWebDav(cfg);
                if (idxRefs != null && !idxRefs.isEmpty()) {
                    final ArrayList<SongRef> frefs = idxRefs;
                    afterLaunch(() -> showSongs(frefs, "网络云盘 WebDAV", true));
                    return;
                }
                // 回退：无索引时逐包扫描（慢），拿到 {url, name, size}
                final ArrayList<String[]> found = new ArrayList<>(); // {url, name, size}
                ArrayList<String> errors = new ArrayList<>();
                collectWebDav(cfg, cfg.base + "/", found, 0, new java.util.HashSet<>(), errors);
                if (found.isEmpty() && !errors.isEmpty()) throw new IOException(errors.get(0));
                if (found.isEmpty()) {
                    ui.post(() -> error("WebDAV 目录里没找到 .jdtv/.ipk 歌曲包",
                            new IOException("请确认地址指向曲库根目录，且文件可从该 WebDAV 账号读取")));
                    return;
                }
                // 2) 读本地文本索引缓存（按地址隔离）
                org.json.JSONObject cache = readWebDavCache(cfg.base);
                org.json.JSONObject fresh = new org.json.JSONObject();
                ArrayList<SongRef> refs = new ArrayList<>();
                int reused = 0, probed = 0;
                for (String[] f : found) {
                    String curl = f[0], n = f[1];
                    long size = 0;
                    try { size = Long.parseLong(f[2]); } catch (Exception ignored) {}
                    boolean jdtv = n.toLowerCase(Locale.ROOT).endsWith(".jdtv");
                    ArrayList<String> dirs = new ArrayList<>();
                    // 命中缓存且大小未变 → 直接用，不联网打开包
                    org.json.JSONObject hit = cache.optJSONObject(curl);
                    if (hit != null && hit.optLong("size", -1) == size) {
                        org.json.JSONArray ja = hit.optJSONArray("dirs");
                        if (ja != null) for (int i = 0; i < ja.length(); i++) dirs.add(ja.optString(i));
                        reused++;
                    } else {
                        SongRef probeRef = SongRef.webdav(n, curl, null, jdtv);
                        try (Ipk probe = open(probeRef)) { dirs.addAll(probe.songDirs()); }
                        catch (Exception failed) { errors.add(n + " " + failed.getMessage()); continue; }
                        probed++;
                    }
                    if (dirs.isEmpty()) dirs.add("");
                    // 写回新缓存（只存文本，封面不落地）
                    org.json.JSONObject e = new org.json.JSONObject();
                    e.put("size", size);
                    org.json.JSONArray ja = new org.json.JSONArray();
                    for (String d : dirs) ja.put(d);
                    e.put("dirs", ja);
                    try { fresh.put(curl, e); } catch (Exception ignored) {}
                    for (String d : dirs) {
                        String label = dirs.size() == 1 ? n : n + " · " + shortMap(d);
                        refs.add(SongRef.webdav(label, curl, d.isEmpty() ? null : d, jdtv));
                    }
                }
                // 3) 写回缓存（删掉远端已不存在/已改名的旧条目，天然实现差异移除）
                if (refs.isEmpty() && !errors.isEmpty()) throw new IOException(errors.get(0));
                if (errors.isEmpty()) writeWebDavCache(cfg.base, fresh);
                Collections.sort(refs, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name));
                final ArrayList<SongRef> frefs = refs;
                final int freused = reused, fprobed = probed;
                afterLaunch(() -> {
                    showSongs(frefs, "网络云盘 WebDAV", true);
                    Toast.makeText(MainActivity.this,
                            (errors.isEmpty() ? "" : "扫描不完整，" + errors.size() + " 项失败，可重新扫描。首项 " + errors.get(0) + "\n") + "WebDAV 已载入 " + frefs.size() + " 首（缓存 " + freused + " · 新读 " + fprobed + "）",
                            Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                error("读取 WebDAV 曲库失败", e);
            }
        });
    }

    /** WebDAV 背景音乐落地：把曲库根目录 bgm.mp3 拉到本地缓存文件，设为 bgmFile，
     *  让 ensureBgm() 走既有 FileMediaSource 链路播放。候选顺序：主题目录 → skin/bgm.mp3 → 索引 bgm 字段。 */
    private void loadWebDavBgm(WebDavSource.Config cfg) {
        ArrayList<String> cands = new ArrayList<>();
        try {
            String themeName = SkinTheme.currentName(this);
            String bgmName = theme.bgmFile != null && !theme.bgmFile.isEmpty() ? theme.bgmFile : "bgm.mp3";
            cands.add("skin/" + themeName + "/" + bgmName);
            cands.add("skin/" + themeName + "/bgm.mp3");
        } catch (Exception ignored) {}
        cands.add("skin/bgm.mp3");
        // 索引里若有 bgm 相对路径，追加到候选末尾
        try {
            byte[] ib = cfg.readSmall("list/song_index.json");
            if (ib != null && ib.length > 0) {
                JSONObject idx = new JSONObject(new String(ib, StandardCharsets.UTF_8));
                String bgmRel = idx.optString("bgm", "");
                if (!bgmRel.isEmpty() && !cands.contains(bgmRel)) cands.add(bgmRel);
            }
        } catch (Exception ignored) {}
        for (String rel : cands) {
            try {
                byte[] data = cfg.readSmall(rel);
                if (data == null || data.length < 1024) continue; // 太小不算有效 mp3
                java.io.File f = java.io.File.createTempFile("jdtv_webdav_bgm_", ".mp3", getCacheDir());
                java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                try { fos.write(data); } finally { fos.close(); }
                bgmFile = f;
                Log.i(TAG, "WebDAV BGM loaded: " + rel + " size=" + data.length);
                // 落地是异步的，可能晚于页面首次 ensureBgm()，这里主动补一次启动。
                ui.post(() -> ensureBgm());
                break;
            } catch (Exception ignored) {}
        }
    }

    /** WebDAV 版本对照表：读曲库 list/versions.json 填 versionNames，
     *  网络版本表由 loadVersionsFromNet() 异步覆盖。缺文件时静默（仍可用网络表）。 */
    private void loadVersionNamesWebDav(WebDavSource.Config cfg) {
        try {
            byte[] b = cfg.readSmall("list/versions.json");
            if (b == null || b.length == 0) return; // 不 clear：保留网络缓存表
            parseVersions(new String(b, StandardCharsets.UTF_8));
            Log.i(TAG, "VERSIONS loaded (WEBDAV): " + versionNames.size());
        } catch (Exception e) {
            Log.i(TAG, "VERSIONS unavailable (WEBDAV): " + e.getMessage());
        }
    }

    /** 递归收集 WebDAV 目录下所有歌曲包：{url, name, size}。 */
    private void collectWebDav(WebDavSource.Config cfg, String dir, ArrayList<String[]> out, int depth,
                               java.util.Set<String> seen, ArrayList<String> errors) throws Exception {
        if (!seen.add(dir)) return;
        if (depth > 8) { errors.add("目录超过 8 层"); return; }
        java.util.List<WebDavSource.Entry> list;
        try { list = cfg.list(dir); }
        catch (Exception failure) {
            if (depth == 0) throw failure;
            errors.add(new java.net.URL(dir).getPath() + " " + failure.getMessage());
            return;
        }
        for (WebDavSource.Entry e : list) {
            if (e.dir) collectWebDav(cfg, e.url, out, depth + 1, seen, errors);
            else if (isPackage(e.name) && seen.add(e.url))
                out.add(new String[]{e.url, e.name, String.valueOf(e.size)});
        }
    }

    /** WebDAV 文本索引缓存目录（按地址 hash 隔离，仅存歌名/URL/曲目，绝不存封面）。 */
    private java.io.File webDavCacheFile(String base) {
        int h = base == null ? 0 : base.hashCode();
        java.io.File dir = new java.io.File(getCacheDir(), "webdav_index");
        if (!dir.exists()) dir.mkdirs();
        return new java.io.File(dir, "idx_" + Integer.toHexString(h) + ".json");
    }
    private org.json.JSONObject readWebDavCache(String base) {
        try {
            java.io.File f = webDavCacheFile(base);
            if (!f.exists()) return new org.json.JSONObject();
            byte[] b = readAll(new java.io.FileInputStream(f), 40_000_000);
            return new org.json.JSONObject(new String(b, StandardCharsets.UTF_8));
        } catch (Exception e) { return new org.json.JSONObject(); }
    }
    private void writeWebDavCache(String base, org.json.JSONObject obj) {
        try {
            java.io.File f = webDavCacheFile(base);
            java.io.File tmp = new java.io.File(f.getParentFile(), f.getName() + ".tmp");
            java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp);
            fos.write(obj.toString().getBytes(StandardCharsets.UTF_8)); fos.flush(); fos.close();
            if (f.exists()) f.delete();
            tmp.renameTo(f);
        } catch (Exception ignored) {}
    }
    /** 清除所有 WebDAV 文本缓存（清除功能调用）。 */
    private void clearWebDavCache() {
        java.io.File dir = new java.io.File(getCacheDir(), "webdav_index");
        java.io.File[] fs = dir.listFiles();
        if (fs != null) for (java.io.File f : fs) f.delete();
    }

    /** 局域网共享设置：扫描或手动填写地址，确认使用。 */
    private void gameFileLan() {
        inSettingsSub = true;
        screen("局域网共享");
        status.setText("扫描同一网络中的共享文件夹，或输入以 smb:// 开头的地址和登录信息。");
        // 只读持久化的 SMB 凭据，且必须是 smb:// 地址；本地 file:// 源不会串到这里
        String[] c = null;
        try { c = ShareConfig.load(this); } catch (Exception ignored) {}
        boolean smbOk = c != null && c[0] != null && c[0].startsWith("smb://");
        final EditText path = field("smb://服务器/共享/目录/", smbOk ? c[0] : "smb://", false);
        final EditText user = field("用户名", smbOk ? c[1] : "", false);
        final EditText pass = field("密码", smbOk ? c[2] : "", true);
        Button scan = button("扫描局域网共享");
        root.addView(scan);
        root.addView(path); root.addView(user); root.addView(pass);
        Button save = button("连接并使用");
        Button back = button("返回");
        root.addView(save); root.addView(back);
        back.setOnClickListener(v -> settings(false));
        scan.requestFocus();
        scan.setOnClickListener(v -> discover(user.getText().toString().trim(),
                pass.getText().toString(), false));
        save.setOnClickListener(v -> {
            String url = path.getText().toString().trim().replace('\\', '/');
            if (!url.endsWith("/")) url += "/";
            if (!url.startsWith("smb://")) { status.setText("地址必须以 smb:// 开头"); return; }
            final String target = url, u = user.getText().toString(), p = pass.getText().toString();
            status.setText("正在保存并连接…");
            work.execute(() -> {
                try {
                    ShareConfig.save(MainActivity.this, target, u, p);
                    clearLocalSource();   // 改用 NAS 后清掉本地源，避免下次又自动连回 U 盘
                } catch (Exception e) { error("保存凭据失败", e); return; }
                ui.post(() -> { cachedCreds = new String[]{target, u, p}; connect(target, u, p, false); });
            });
        });
    }

    /** 移动存储：只列 USB / SD 卡，逐级浏览后确认使用。 */
    private void browseMobileRoots() {
        screen("游戏文件设置 · 移动存储");
        status.setText("以下是检测到的 USB / SD 卡；进入后逐级翻文件夹，找到曲库目录再确认使用。");
        final ArrayList<File> roots = new ArrayList<>();
        for (File f : localRoots()) {
            String p = f.getAbsolutePath().toLowerCase(Locale.ROOT);
            if (!p.contains("emulated")) roots.add(f);   // 排除内部存储
        }
        final BaseAdapter adapter = new BaseAdapter() {
            public int getCount() { return roots.size(); }
            public Object getItem(int p) { return roots.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup par) {
                File f = roots.get(p);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                row.setBackground(rowSelector());
                row.addView(text(storageLabel(f), 19));
                row.addView(text(f.getAbsolutePath(), 13));
                return row;
            }
        };
        Button back = button("返回");
        root.addView(back);
        back.setOnClickListener(v -> settings(false));
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setFocusable(true);
        list.setItemsCanFocus(false);
        list.setOnItemClickListener((p, view, position, id) -> browseLocalDir(roots.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (roots.isEmpty()) status.setText("没检测到 USB / SD 卡。请确认移动存储已插好，或改用“本地文件夹 / 局域网共享”。");
        else list.requestFocus();
    }

    /** 列出本机所有可用存储设备（内部存储 / USB / SD 卡），点进去再逐级浏览文件夹。 */
    private void browseLocalRoots() {
        screen("本地文件夹 · 选择存储设备");
        status.setText("先选曲库所在的存储设备（U 盘显示为“USB 存储”，并标注容量）；进去后可像局域网一样逐级翻文件夹。");
        final ArrayList<File> roots = localRoots();
        final BaseAdapter adapter = new BaseAdapter() {
            public int getCount() { return roots.size(); }
            public Object getItem(int p) { return roots.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup par) {
                File f = roots.get(p);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                row.setBackground(rowSelector());
                row.addView(text(storageLabel(f), 19));
                row.addView(text(f.getAbsolutePath(), 13));
                return row;
            }
        };
        File usbFound = null;
        for (File f : roots) if (isUsbRoot(f)) { usbFound = f; break; }
        final File usb = usbFound;
        if (usb != null) {
            Button usbBtn = button("检测到 USB 存储 → 直接进入");
            root.addView(usbBtn);
            usbBtn.setOnClickListener(v -> browseLocalDir(usb));
            status.setText("检测到 USB 存储，按上方按钮可直接进入；曲库若在内部存储，请在下面选“内部存储”。");
        }
        Button backSettings = button("返回");
        root.addView(backSettings);
        backSettings.setOnClickListener(v -> settings(false));
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setFocusable(true);
        list.setItemsCanFocus(false);
        list.setOnItemClickListener((p, view, position, id) -> browseLocalDir(roots.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (roots.isEmpty()) status.setText("没检测到可读的本地存储。请确认 U 盘插好，或改用局域网 NAS。");
        else list.requestFocus();
    }

    /** 收集所有可访问的存储根：内部存储 + 外置 USB/SD 卡（跨品牌，不依赖 DocumentsUI）。 */
    private ArrayList<File> localRoots() {
        java.util.LinkedHashSet<String> paths = new java.util.LinkedHashSet<>();
        File internal = new File("/storage/emulated/0");
        if (internal.isDirectory()) paths.add(internal.getAbsolutePath());
        try {
            File[] ext = getExternalFilesDirs(null);
            if (ext != null) for (File d : ext) {
                if (d == null) continue;
                String s = d.getAbsolutePath();
                int i = s.indexOf("/Android/data/");
                if (i > 0) paths.add(s.substring(0, i));
            }
        } catch (Throwable ignored) {}
        addMountChildren(paths, "/storage");
        addMountChildren(paths, "/mnt/media_rw");
        addMountChildren(paths, "/mnt/usb");
        addMountChildren(paths, "/mnt/external_sd");
        ArrayList<File> out = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (String s : paths) {
            File f = new File(s);
            if (!f.isDirectory() || !f.canRead()) continue;
            String cp;
            try { cp = f.getCanonicalPath(); } catch (Exception e) { cp = f.getAbsolutePath(); }
            if (seen.add(cp)) out.add(new File(cp));
        }
        Collections.sort(out, (a, b) -> {
            int pa = storagePriority(a), pb = storagePriority(b);
            if (pa != pb) return pa - pb;
            return String.CASE_INSENSITIVE_ORDER.compare(a.getAbsolutePath(), b.getAbsolutePath());
        });
        return out;
    }

    private static int storagePriority(File f) {
        if (isUsbRoot(f)) return 0;                       // U 盘排最前
        if (f.getAbsolutePath().toLowerCase(Locale.ROOT).contains("emulated")) return 1; // 内部存储其次
        return 2;
    }

    private static void addMountChildren(java.util.LinkedHashSet<String> paths, String base) {
        File[] fs = new File(base).listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (!f.isDirectory()) continue;
            String n = f.getName();
            if (n.startsWith(".") || n.equals("self") || n.equals("shell")) continue;
            if (n.equals("emulated")) {
                File[] users = f.listFiles();
                if (users != null) for (File u : users) if (u.isDirectory()) paths.add(u.getAbsolutePath());
            } else paths.add(f.getAbsolutePath());
        }
    }

    private static boolean isUsbRoot(File f) {
        String p = f.getAbsolutePath().toLowerCase(Locale.ROOT);
        if (p.contains("media_rw") || p.contains("usb") || p.contains("udisk")) return true;
        // Android 标准外置卷挂载在 /storage/<卷标>（如 96D84100D840E05B / 2310-19D9），
        // 这类是 U 盘或 SD 卡；emulated 才是内部存储。
        String norm = p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
        if (norm.startsWith("/storage/")) {
            String rest = norm.substring("/storage/".length());
            if (!rest.isEmpty() && !rest.contains("/") && !rest.startsWith("emulated")
                    && !rest.equals("self") && !rest.equals("shell")) return true;
        }
        return false;
    }

    private static String storageLabel(File f) {
        String p = f.getAbsolutePath().toLowerCase(Locale.ROOT);
        String kind;
        if (p.contains("emulated")) kind = "内部存储";
        else if (isUsbRoot(f)) kind = "USB / 移动存储";
        else if (p.contains("sdcard") || p.contains("extsd")) kind = "SD 卡";
        else kind = "本地存储";
        long total = f.getTotalSpace(), free = f.getUsableSpace();
        String freeStr = total > 0 ? humanSize(free) + " / " + humanSize(total) : "";
        return kind + (freeStr.isEmpty() ? "" : "　可用 " + freeStr);
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024L * 1024) return String.format(Locale.ROOT, "%.0f MB", bytes / 1048576.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f GB", bytes / 1048576.0 / 1024);
        return String.format(Locale.ROOT, "%.1f TB", bytes / 1073741824.0 / 1024);
    }

    /**
     * 应用内目录浏览器：用 File API 逐级浏览本地目录，选中曲库根目录。
     * 完全不依赖系统文件选择器 / DocumentsUI，任何品牌电视都能用。
     */
    private void browseLocalDir(final File dir) {
        screen("游戏文件设置 · 选择曲库目录");
        File effectiveRoot = guessLibraryRoot(dir);
        String hint = "当前：" + dir.getAbsolutePath() + "　（请选择曲库根目录或存放 IPK 的文件夹）";
        if (!effectiveRoot.getAbsolutePath().equals(dir.getAbsolutePath()))
            hint += "　[防呆] 当前不是曲库根目录，确认时会自动改用上级：" + effectiveRoot.getAbsolutePath();
        status.setText(hint);
        final ArrayList<File> dirs = new ArrayList<>();
        File[] all = dir.listFiles();
        if (all != null) {
            java.util.Arrays.sort(all, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName()));
            for (File f : all) if (f.isDirectory() && !f.getName().startsWith(".")) dirs.add(f);
        }
        final File parent = dir.getParentFile();

        Button useHere = button("连接并使用");
        root.addView(useHere);
        Button up = button(parent != null ? "返回上级目录 ▲" : "返回上级目录（已在根）");
        Button toRoots = button("选择其他存储设备");
        Button toSettings = button("返回");
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.addView(up);
        nav.addView(toRoots);
        nav.addView(toSettings);
        root.addView(nav);

        final BaseAdapter adapter = new BaseAdapter() {
            public int getCount() { return dirs.size(); }
            public Object getItem(int p) { return dirs.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup par) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                row.setBackground(rowSelector());
                TextView t = text(dirs.get(p).getName(), 18);
                row.addView(t);
                return row;
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setFocusable(true);
        list.setItemsCanFocus(false);
        // ListView(itemsCanFocus=false)在列表顶部会吞掉 DPAD_UP，
        // 焦点跳不回上方"返回上级目录/选择其他存储设备/返回"行。显式指定焦点出入口，
        // 并在顶部 UP 时主动把焦点交回 nav 行（根目录时 up 被禁用，改交 toRoots）。
        final View navUpTarget = (parent != null) ? up : toRoots;
        if (navUpTarget.getId() == View.NO_ID) navUpTarget.setId(View.generateViewId());
        if (list.getId() == View.NO_ID) list.setId(View.generateViewId());
        list.setNextFocusUpId(navUpTarget.getId());
        up.setNextFocusDownId(list.getId());
        toRoots.setNextFocusDownId(list.getId());
        toSettings.setNextFocusDownId(list.getId());
        list.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && keyCode == KeyEvent.KEYCODE_DPAD_UP
                    && list.getSelectedItemPosition() <= 0) {
                navUpTarget.requestFocus();
                return true;
            }
            return false;
        });
        list.setOnItemClickListener((p, view, position, id) -> browseLocalDir(dirs.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        useHere.setOnClickListener(v -> {
            File chosen = guessLibraryRoot(dir);  // 防呆：选到 songs/ 子目录时自动改用曲库根
            String target = "file://" + chosen.getAbsolutePath();
            if (!chosen.getAbsolutePath().equals(dir.getAbsolutePath()))
                Toast.makeText(MainActivity.this, "已自动修正曲库目录为上级：" + chosen.getAbsolutePath(), Toast.LENGTH_LONG).show();
            saveLocalSource(target);          // 本地路径单独存，不覆盖 SMB 凭据
            cachedCreds = new String[]{target, "", ""};
            connect(target, "", "", false);
        });
        up.setEnabled(parent != null);
        up.setOnClickListener(v -> { if (parent != null) browseLocalDir(parent); });
        toRoots.setOnClickListener(v -> browseLocalRoots());
        toSettings.setOnClickListener(v -> settings(false));
        if (dirs.isEmpty()) useHere.requestFocus(); else list.requestFocus();
    }

    private void discover(String user, String password, boolean first) {
        stopPlayback();
        atHome = true;
        inSettingsSub = true;
        scanUser = user == null ? "" : user;
        scanPass = password == null ? "" : password;
        final int token = ++scanGeneration;
        screen("舞力全开TV版 · 发现共享");
        status.setText(first ? "首次使用：正在自动查找局域网共享…" : "正在查找局域网共享…");
        Button rescan = button("重新扫描");
        Button manual = button(first ? "选择曲库位置" : "手动输入");
        Button back = button("返回");
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.addView(rescan); bar.addView(manual); bar.addView(back);
        root.addView(bar);
        back.setOnClickListener(v -> settings(false));
        // 原常驻 5 行文字在 NAS 扫出多个共享时会把 ListView 挤到只剩一行、滚动区极矮。
        if (first) {
            ui.post(() -> {
                try {
                    gameDialog("第一次使用",
                            "本应用本身不含歌曲，请先指定歌曲库的位置：\n"
                                    + "1. 点「选择曲库位置」，选择来源：\n"
                                    + "   · 局域网共享(NAS/电脑)：扫描，或填 smb://服务器/共享/目录\n"
                                    + "   · U盘 / 本地文件夹：逐级找到曲库目录\n"
                                    + "2. 选择含 songs 的曲库根目录，或直接存放 IPK 的文件夹。\n"
                                    + "3. 选好后会自动返回这里，开始加载歌曲。", null,
                            new String[]{"去选择曲库位置", "知道了"},
                            new Runnable[]{ () -> settings(true), null });
                } catch (Exception ignored) {}
            });
        }

        final ArrayList<SmbDiscovery.Share> shares = new ArrayList<>();
        final BaseAdapter shareAdapter = new BaseAdapter() {
            public int getCount() { return shares.size(); }
            public Object getItem(int p) { return shares.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup parent) {
                SmbDiscovery.Share s = shares.get(p);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                row.setBackground(rowSelector());
                TextView a = text(s.title(), 21);
                TextView b = text(s.subtitle(), 14);
                b.setTextColor(theme.cMuted);
                row.addView(a); row.addView(b);
                return row;
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(shareAdapter);
        list.setDividerHeight(dp(1));
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setFocusable(true);
        list.setItemsCanFocus(false);
        list.setOnItemClickListener((parent, view, position, id) ->
                selectShare(shares.get(position), user, password));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        rescan.setOnClickListener(v -> discover(user, password, false));
        manual.setOnClickListener(v -> settings(first));
        list.requestFocus();

        work.execute(() -> SmbDiscovery.scan(user, password, new SmbDiscovery.Listener() {
            public void progress(String message) {
                ui.post(() -> { if (token == scanGeneration) status.setText(message); });
            }
            public void found(SmbDiscovery.Share share) {
                ui.post(() -> {
                    if (token != scanGeneration) return;
                    shares.add(share);
                    shareAdapter.notifyDataSetChanged();
                    if (shares.size() == 1) list.requestFocus();
                });
            }
            public void done(int hosts, int count) {
                ui.post(() -> {
                    if (token != scanGeneration) return;
                    status.setText(count == 0
                            ? (first ? "未自动发现共享。请点「选择曲库位置」指定曲库；若用 NAS，请确认已开机且与电视在同一局域网。"
                                     : "未发现共享，请点“手动输入”或确认服务器已开启。")
                            : "找到 " + count + " 个共享（" + hosts + " 台设备），用遥控器选择。");
                });
            }
        }));
    }

    private void selectShare(SmbDiscovery.Share share, String user, String password) {
        if (share.needsAuth) {
            // 需要认证：直接在当前流程弹出用户名/密码输入（预填扫描时填的），
            // 确认后用该凭据下钻并保存，不用返回设置表单二次输入。
            promptSmbLogin(share);
            return;
        }
        CIFSContext ctx = SingletonContext.getInstance().withCredentials(
                new NtlmPasswordAuthenticator(null, user, password));
        try {
            browseSmbDir(new SmbFile(share.url, ctx), ctx, user, password);
        } catch (Exception e) {
            status.setText("打开共享失败：" + e.getMessage());
        }
    }

    /** 需要认证的共享：就地输入用户名密码，确认后保存凭据并进入子目录浏览。 */
    private void promptSmbLogin(final SmbDiscovery.Share share) {
        screen("游戏文件设置 · NAS 登录");
        status.setText("共享「" + share.title() + "」需要用户名密码。输入后自动记住，下次不用再填。");
        final EditText user = field("用户名", scanUser, false);
        final EditText pass = field("密码", scanPass, true);
        root.addView(user); root.addView(pass);
        Button ok = button("确认并进入目录");
        Button back = button("返回");
        root.addView(ok); root.addView(back);
        ok.requestFocus();
        back.setOnClickListener(v -> discover(scanUser, scanPass, false));
        ok.setOnClickListener(v -> {
            final String u = user.getText().toString().trim();
            final String p = pass.getText().toString();
            scanUser = u; scanPass = p;
            status.setText("正在验证并进入…");
            work.execute(() -> {
                try { ShareConfig.save(MainActivity.this, share.url, u, p); clearLocalSource(); }
                catch (Exception e) { ui.post(() -> status.setText("保存凭据失败：" + e.getMessage())); return; }
                final CIFSContext ctx = SingletonContext.getInstance().withCredentials(
                        new NtlmPasswordAuthenticator(null, u, p));
                ui.post(() -> {
                    try { browseSmbDir(new SmbFile(share.url, ctx), ctx, u, p); }
                    catch (Exception e) { status.setText("打开共享失败：" + e.getMessage()); }
                });
            });
        });
    }

    private static String trimmed(String s) {
        if (s == null) return "";
        String r = s;
        while (r.endsWith("/")) r = r.substring(0, r.length() - 1);
        return r;
    }

    /** SMB 目录浏览器：逐级下钻共享子目录，选中曲库根目录后连接。 */
    private void browseSmbDir(final SmbFile dir, final CIFSContext ctx,
                              final String user, final String password) {
        screen("局域网 · 选择曲库目录");
        final String path = dir.getPath();
        status.setText("当前：" + path + "　（请选择曲库根目录或存放 IPK 的文件夹）");
        final ArrayList<SmbFile> dirs = new ArrayList<>();
        work.execute(() -> {
            final ArrayList<String> names = new ArrayList<>();
            try {
                SmbFile[] all = dir.listFiles();
                if (all != null) {
                    java.util.Arrays.sort(all, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName()));
                    for (SmbFile f : all) {
                        try {
                            if (f.isDirectory()) { String n = trimmed(f.getName()); if (!n.isEmpty() && !n.startsWith(".")) { dirs.add(f); names.add(n); } }
                        } catch (Exception ignored) {}
                    }
                }
            } catch (Exception ignored) {}
            ui.post(() -> renderSmbBrowser(dir, dirs, ctx, user, password));
        });
    }

    private void renderSmbBrowser(final SmbFile here, final ArrayList<SmbFile> dirs, final CIFSContext ctx,
                                  final String user, final String password) {
        Button useHere = button("连接并使用");
        root.addView(useHere);
        Button backSettings = button("返回");
        root.addView(backSettings);
        backSettings.setOnClickListener(v -> settings(false));
        try {
            String pp = here.getParent();
            if (pp != null && !trimmed(pp).isEmpty() && !trimmed(pp).equals(trimmed(here.getPath()))) {
                final SmbFile parent = new SmbFile(pp, ctx);
                Button up = button("返回上级目录 ▲");
                root.addView(up);
                up.setOnClickListener(v -> browseSmbDir(parent, ctx, user, password));
            }
        } catch (Exception ignored) {}
        final BaseAdapter adapter = new BaseAdapter() {
            public int getCount() { return dirs.size(); }
            public Object getItem(int p) { return dirs.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int p, View cv, ViewGroup par) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                row.setBackground(rowSelector());
                row.addView(text(trimmed(dirs.get(p).getName()), 18));
                return row;
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setFocusable(true);
        list.setItemsCanFocus(false);
        list.setOnItemClickListener((p, view, position, id) -> browseSmbDir(dirs.get(position), ctx, user, password));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (dirs.isEmpty()) {
            status.setText("此目录列不出子文件夹。若 NAS 需要登录，请点“返回”填写用户名密码后重新扫描；"
                    + "若此目录就是曲库根，直接按“确认使用此选项”。");
        }
        useHere.setOnClickListener(v -> {
            // 防呆：NAS 上也会多选一层进到 songs/，自动回到它的父目录
            SmbFile chosen = here;
            try {
                boolean hasSongs = false, hasList = false;
                for (SmbFile d : dirs) {
                    String n = trimmed(d.getName());
                    if (n.equalsIgnoreCase("songs")) hasSongs = true;
                    if (n.equalsIgnoreCase("list")) hasList = true;
                }
                if (!hasSongs && !hasList && trimmed(here.getName()).equalsIgnoreCase("songs")) {
                    String pp = here.getParent();
                    if (pp != null && !trimmed(pp).isEmpty() && !trimmed(pp).equals(trimmed(here.getPath()))) {
                        chosen = new SmbFile(pp, ctx);
                        Toast.makeText(MainActivity.this, "已自动修正曲库目录为上级：" + chosen.getPath(), Toast.LENGTH_LONG).show();
                    }
                }
            } catch (Exception ignored) {}
            String target = chosen.getPath();
            if (!target.endsWith("/")) target += "/";
            final String t = target;
            status.setText("正在保存并连接…");
            work.execute(() -> {
                try {
                    ShareConfig.save(MainActivity.this, t, user, password);
                    clearLocalSource();   // 改用 NAS 后清掉本地源
                } catch (Exception e) { ui.post(() -> status.setText("保存失败：" + e.getMessage())); return; }
                ui.post(() -> { cachedCreds = new String[]{t, user, password}; connect(t, user, password, false); });
            });
        });
        if (dirs.isEmpty()) useHere.requestFocus(); else list.requestFocus();
    }

    // Indexed libraries keep their songs/ import path. Loose IPKs at the root are scanned separately.
    /** 本地 File 模式：从曲库根目录读相对路径的字节；不存在或超限返回 null。 */
    private byte[] readLibFile(String rel, int limit) {
        if (localRoot == null || rel == null) return null;
        try {
            File f = new File(localRoot, rel.replace('/', File.separatorChar));
            if (!f.isFile()) return null;
            if (f.length() > limit) return null;
            return readAll(new FileInputStream(f), limit);
        } catch (Exception e) { return null; }
    }

    /** 本地 File 模式：按文件名在曲库根下递归找第一个匹配文件（覆盖 / 大小写不敏感）。 */
    private File findLibFile(String rel) {
        if (localRoot == null || rel == null) return null;
        String norm = rel.replace('\\', '/');
        String[] parts = norm.split("/");
        String last = parts[parts.length - 1].toLowerCase(Locale.ROOT);
        File direct = new File(localRoot, norm.replace('/', File.separatorChar));
        if (direct.isFile()) return direct;
        File[] hits = localRoot.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).equals(last));
        if (hits != null && hits.length > 0) return hits[0];
        return null;
    }

    private static byte[] readAll(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
            total += n;
            if (total > limit) break;
        }
        return bo.toByteArray();
    }

    // 版本对照表：list/versions.json 里"数字ID → 版本名称"，用户可自行编辑（如加 8888）
    private HashMap<String, String> versionNames = new HashMap<>();
    private ArrayList<String> versionOrder = new ArrayList<>(); // 保留文件里的先后顺序，列表页按此分组
    private static int safeInt(String s) {
        try { return Integer.parseInt(s); } catch (Exception e) { return 0; }
    }

    /**
     * 启动时拉后台版本表 {id,sort,name,image}，成功则覆盖本地 versionNames/versionOrder（按 sort 升序），
     * 并为每个版本异步加载带阴影的网络图；失败静默保留本地 list/versions.json 的内容。
     */
    private void parseVersions(String txt) {
        HashMap<String, String> m = new HashMap<>();
        ArrayList<String> order = new ArrayList<>();
        java.util.regex.Matcher mm = java.util.regex.Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"").matcher(txt);
        while (mm.find()) {
            String k = mm.group(1), v = mm.group(2);
            if (!m.containsKey(k)) order.add(k);
            m.put(k, v);
        }
        versionNames = m;
        versionOrder = order;
    }

    /** 读版本对照表（数字ID → 名称）。SMB 源。 */
    private void loadVersionNamesSmb(SmbFile root) {
        try {
            SmbFile vf = new SmbFile(root, "list/versions.json");
            if (!vf.exists()) { versionNames.clear(); return; }
            String vtxt = new String(readAll(vf.getInputStream(), 2_000_000), StandardCharsets.UTF_8);
            parseVersions(vtxt);
            Log.i(TAG, "VERSIONS loaded (SMB): " + versionNames.size());
        } catch (Exception e) {
            Log.i(TAG, "VERSIONS unavailable (SMB): " + e.getMessage());
        }
    }

    /** 读版本对照表。本地 File 源（跨品牌）。 */
    private void loadVersionNamesFile() {
        try {
            byte[] b = readLibFile("list/versions.json", 2_000_000);
            if (b == null) { versionNames.clear(); return; }
            parseVersions(new String(b, StandardCharsets.UTF_8));
            Log.i(TAG, "VERSIONS loaded (LOCAL FILE): " + versionNames.size());
        } catch (Exception e) {
            Log.i(TAG, "VERSIONS unavailable (LOCAL FILE): " + e.getMessage());
        }
    }

    /** 读版本对照表。本地 SAF 源。 */
    private void loadVersionNamesLocal(HashMap<String, Uri> byName) {
        try {
            Uri vu = byName.get("versions.json");
            if (vu == null) { versionNames.clear(); return; }
            String vtxt = new String(readAll(getContentResolver().openInputStream(vu), 2_000_000), StandardCharsets.UTF_8);
            parseVersions(vtxt);
            Log.i(TAG, "VERSIONS loaded (LOCAL): " + versionNames.size());
        } catch (Exception e) {
            Log.i(TAG, "VERSIONS unavailable (LOCAL): " + e.getMessage());
        }
    }

    /** 从 SMB 根目录读取索引 JSON；null 表示没有索引。 */
    private JSONObject readIndexSmb(SmbFile root, CIFSContext ctx) {
        try {
            SmbFile idx = new SmbFile(root, "list/song_index.json");
            if (!idx.exists()) return null;
            String txt = new String(readAll(idx.getInputStream(), 40_000_000), StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(txt);
            if (obj.optInt("version", 0) < 1) return null;
            Log.i(TAG, "INDEX FOUND (SMB): " + obj.optInt("count") + " songs, generated " + obj.optString("generated"));
            return obj;
        } catch (Exception e) {
            Log.i(TAG, "INDEX unavailable (SMB): " + e.getMessage());
            return null;
        }
    }

    /** 从本地 File 目录读取索引 JSON；null 表示没有索引。 */
    private JSONObject readIndexFile() {
        try {
            byte[] b = readLibFile("list/song_index.json", 40_000_000);
            if (b == null) return null;
            String txt = new String(b, StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(txt);
            if (obj.optInt("version", 0) < 1) return null;
            Log.i(TAG, "INDEX FOUND (LOCAL FILE): " + obj.optInt("count") + " songs");
            return obj;
        } catch (Exception e) {
            Log.i(TAG, "INDEX unavailable (LOCAL FILE): " + e.getMessage());
            return null;
        }
    }

    /** 从本地 SAF 目录读取索引 JSON；null 表示没有索引。 */
    private JSONObject readIndexLocal(Uri tree, HashMap<String, Uri> byName) {
        try {
            Uri idxUri = byName.get("song_index.json");
            if (idxUri == null) return null;
            String txt = new String(readAll(getContentResolver().openInputStream(idxUri), 40_000_000),
                    StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(txt);
            if (obj.optInt("version", 0) < 1) return null;
            Log.i(TAG, "INDEX FOUND (LOCAL): " + obj.optInt("count") + " songs");
            return obj;
        } catch (Exception e) {
            Log.i(TAG, "INDEX unavailable (LOCAL): " + e.getMessage());
            return null;
        }
    }

    /**
     * 按索引构建歌曲列表。SMB / 本地统一走这里。
     * path 相对根目录（如 songs/xxx.ipk）；side/cover 相对 list/ 目录。
     */
    private ArrayList<SongRef> refsFromIndex(JSONObject obj, SmbFile smbRoot, Uri treeRoot,
                                              CIFSContext ctx, HashMap<String, Uri> byName) {
        return refsFromIndex(obj, smbRoot, treeRoot, ctx, byName, null);
    }

    /** localRoot 非空时走本地 File 路径（跨品牌），否则按 smbRoot / treeRoot 分流。 */
    private ArrayList<SongRef> refsFromIndex(JSONObject obj, SmbFile smbRoot, Uri treeRoot,
                                              CIFSContext ctx, HashMap<String, Uri> byName, File localRoot) {
        ArrayList<SongRef> refs = new ArrayList<>();
        JSONArray arr = obj.optJSONArray("songs");
        if (arr == null) return refs;
        String base = smbRoot != null ? smbRoot.getPath() : null;
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject s = arr.getJSONObject(i);
                String path = s.optString("path", "");   // songs/xxx.ipk
                String map = s.optString("map", "");
                String name = s.optString("name", "");
                if (name.isEmpty()) {
                    String[] parts = path.split("/");
                    name = parts[parts.length - 1];
                }
                boolean jdtv = s.optBoolean("jdtv", false) || name.toLowerCase(Locale.ROOT).endsWith(".jdtv");

                SmbFile songSmb = null, sideSmb = null;
                Uri songUri = null, sideUri = null;
                File songFile = null, sideFile = null;
                String relSide = s.optString("side", "");   // 相对根目录
                String fileName = name;
                if (localRoot != null) {
                    songFile = new File(localRoot, path.replace('/', File.separatorChar));
                    if (!relSide.isEmpty() && !jdtv)
                        sideFile = new File(localRoot, relSide.replace('/', File.separatorChar));
                } else if (smbRoot != null && ctx != null) {
                    songSmb = new SmbFile(smbRoot, path);
                    if (!relSide.isEmpty() && !jdtv) sideSmb = new SmbFile(smbRoot, relSide);
                } else if (treeRoot != null) {
                    songUri = byName.get(fileName);
                    if (!relSide.isEmpty() && !jdtv) {
                        String[] pp = relSide.split("/");
                        sideUri = byName.get(pp[pp.length - 1]);
                    }
                }
                if (songSmb == null && songUri == null && songFile == null) continue;

                String label = name;
                if (!map.isEmpty()) label = name + " · " + shortMap(map);
                SongRef ref = songFile != null
                        ? new SongRef(label, songFile, sideFile, map.isEmpty() ? null : map, jdtv)
                        : new SongRef(label, songSmb, songUri, sideSmb, sideUri,
                                map.isEmpty() ? null : map, jdtv);
                ref.fromIndex(s.optString("title", ""), s.optString("artist", ""),
                        s.optString("year", ""), s.optString("coach", ""));
                // 唯一 id：优先 id 字段，回退 map
                ref.idxId = s.optString("id", "");
                if (ref.idxId.isEmpty()) ref.idxId = map;
                ref.idxUid = s.optString("uid", "");
                ref.idxOriginal = s.optString("original", "");  // 原始版本/分组号，如 9999
                if (!ref.idxOriginal.isEmpty() && !"0".equals(ref.idxOriginal))
                    ref.originalName = versionNames.get(ref.idxOriginal);
                ref.idxDifficulty = s.optString("difficulty", "");
                ref.idxSweat = s.optString("sweat", "");
                ref.idxCover = s.optString("cover", "");
                refs.add(ref);
            } catch (Exception ignored) {}
        }
        Collections.sort(refs, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name));
        return refs;
    }

    /** WebDAV 秒开：读 list/song_index.json，用现成元数据直接构建列表（等价本地索引模式），
     *  避免逐包联网打开 IPK（1448 首会卡很久）。返回 null 表示无索引，调用方回退旧扫描路径。 */
    private ArrayList<SongRef> refsFromIndexWebDav(WebDavSource.Config cfg) {
        try {
            byte[] b = cfg.readSmall("list/song_index.json");
            if (b == null || b.length == 0) return null;
            JSONObject obj = new JSONObject(new String(b, StandardCharsets.UTF_8));
            if (obj.optInt("version", 0) < 1) return null;
            JSONArray arr = obj.optJSONArray("songs");
            if (arr == null) return null;
            String root = cfg.base; // 已 normalize 去掉末尾 /
            ArrayList<SongRef> refs = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                try {
                    JSONObject s = arr.getJSONObject(i);
                    String path = s.optString("path", "");   // songs/xxx.jdtv
                    String map = s.optString("map", "");
                    String name = s.optString("name", "");
                    if (name.isEmpty()) {
                        String[] parts = path.split("/");
                        name = parts[parts.length - 1];
                    }
                    if (path.isEmpty()) continue;
                    boolean jdtv = s.optBoolean("jdtv", false) || name.toLowerCase(Locale.ROOT).endsWith(".jdtv");
                    // URL 编码路径里的空格/中文等；保留 / 分隔符
                    String encPath = encodeWebDavPath(path);
                    String url = root + "/" + encPath;
                    String label = map.isEmpty() ? name : name + " · " + shortMap(map);
                    SongRef ref = SongRef.webdav(label, url, map.isEmpty() ? null : map, jdtv);
                    ref.fromIndex(s.optString("title", ""), s.optString("artist", ""),
                            s.optString("year", ""), s.optString("coach", ""));
                    ref.idxId = s.optString("id", "");
                    if (ref.idxId.isEmpty()) ref.idxId = map;
                    ref.idxUid = s.optString("uid", "");
                    ref.idxOriginal = s.optString("original", "");
                    if (!ref.idxOriginal.isEmpty() && !"0".equals(ref.idxOriginal))
                        ref.originalName = versionNames.get(ref.idxOriginal);
                    ref.idxDifficulty = s.optString("difficulty", "");
                    ref.idxSweat = s.optString("sweat", "");
                    ref.idxCover = s.optString("cover", "");
                    refs.add(ref);
                } catch (Exception ignored) {}
            }
            Log.i(TAG, "WebDAV INDEX: " + refs.size() + " songs from song_index.json");
            return refs;
        } catch (Exception e) {
            Log.i(TAG, "WebDAV INDEX unavailable: " + e.getMessage());
            return null;
        }
    }

    /** WebDAV 相对路径转 URL 编码：保留 / 与各段分隔符，仅编码段内特殊字符。 */
    private static String encodeWebDavPath(String rel) {
        String[] segs = rel.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segs.length; i++) {
            if (i > 0) sb.append('/');
            try { sb.append(java.net.URLEncoder.encode(segs[i], "UTF-8").replace("+", "%20")); }
            catch (Exception e) { sb.append(segs[i]); }
        }
        return sb.toString();
    }

    // ============ 自由导入 ipk：扫描 songs/ 目录，自动增量补进列表 + 同名封面 ============
    // 设计：不动外部工具生成的主 song_index.json。新增/删除的 ipk 差异记在独立附加索引
    //   list/song_index_extra.json；封面抽成同名小图存 list/covers/<ipk同名>.jpg。
    //   任何一步失败都静默跳过，绝不影响主索引和老歌；下次启动会重新比对再补。
    private static final String EXTRA_INDEX_REL = "list/song_index_extra.json";

    /** IPK 相对路径（相对曲库根，如 songs/xxx.ipk）集合：本机 File 源。 */
    private void collectPkgPathsFile(File dir, String sub, java.util.Set<String> out, int depth) {
        if (depth > 8) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            String rel = sub.isEmpty() ? f.getName() : sub + "/" + f.getName();
            if (f.isDirectory()) collectPkgPathsFile(f, rel, out, depth + 1);
            else if (isPackage(f.getName())) out.add(rel);
        }
    }

    /** IPK 相对路径集合：SMB 源。 */
    private void collectPkgPathsSmb(SmbFile dir, String sub, java.util.Set<String> out, int depth) {
        if (depth > 8) return;
        SmbFile[] list;
        try { list = dir.listFiles(); } catch (Exception e) { return; }
        for (SmbFile f : list) {
            String n = f.getName();
            // jcifs-ng 2.1.10 在此 SMB 共享上 getName()/URL 末段会把相对路径 songs/xxx
            // 变成去斜杠的 songsmaps_xxx（根目录伪包同名），导致扫描误判。统一还原为真实包文件名 xxx。
            if (n.toLowerCase(java.util.Locale.ROOT).startsWith("songsmaps_"))
                n = n.substring(5); // 去掉 "songs" 前缀，还原 maps_xxx.jdtv
            else if (n.toLowerCase(java.util.Locale.ROOT).startsWith("songs") && !n.toLowerCase(java.util.Locale.ROOT).startsWith("songs/"))
                n = n.substring(5);
            if (n.equals(".") || n.equals("..")) continue;
            String rel = sub.isEmpty() ? n : sub + "/" + n;
            try {
                if (f.isDirectory()) collectPkgPathsSmb(f, rel, out, depth + 1);
                else if (isPackage(n)) out.add(rel);
            } catch (Exception ignored) {}
        }
    }

    /** 过滤掉本地/网络曲库里文件已被删除的歌曲，避免列表留幽灵歌。
     *  只查 localFile(本机File源) 与 smb(SMB源)；SAF(Uri) 无法低成本判存在，跳过。返回保留数。 */
    private int filterMissingFiles(ArrayList<SongRef> refs) {
        if (refs == null) return 0;
        int removed = 0;
        for (int i = refs.size() - 1; i >= 0; i--) {
            SongRef r = refs.get(i);
            if (r == null) { refs.remove(i); removed++; continue; }
            boolean missing = false;
            try {
                if (r.legacy != null) continue;
                if (r.webdavUrl != null) missing = false; // WebDAV：联网过滤交给专用流程，避免网络抖动误删
                else if (r.localFile != null) missing = !r.localFile.isFile();
                else if (r.smb != null) missing = !r.smb.exists();
            } catch (Exception ignored) { missing = false; } // 网络抖动判不出 → 保留，避免误删
            if (missing) { refs.remove(i); removed++; }
        }
        if (removed > 0) Log.i(TAG, "FILTER missing songs removed: " + removed);
        return removed;
    }

    /** 后台过滤已删除歌曲，不阻塞启动页；若列表已显示则原地更新。 */
    private void filterMissingFilesAsync(ArrayList<SongRef> refs) {
        if (refs == null) return;
        work.execute(() -> {
            int removed = filterMissingFiles(refs);
            if (removed <= 0) return;
            ui.post(() -> {
                if (currentRefs != refs || currentSongs == null) return; // 已切到别的列表：下次进入自然生效
                java.util.HashSet<SongRef> keep = new java.util.HashSet<>(refs);
                for (int i = currentSongs.size() - 1; i >= 0; i--) {
                    Song s = currentSongs.get(i);
                    if (s != null && !s.placeholder && s.ref != null && !keep.contains(s.ref)) currentSongs.remove(i);
                }
                songGridRealCount = refs.size();
                applySongSort(currentSongs);
                refreshAllAdapters();
            });
        });
    }

    /** 主索引里已有的 ipk path 集合（大小写不敏感）。 */
    private java.util.Set<String> indexPathSet(JSONObject idx) {
        java.util.Set<String> set = new HashSet<>();
        if (idx == null) return set;
        JSONArray arr = idx.optJSONArray("songs");
        if (arr == null) return set;
        for (int i = 0; i < arr.length(); i++) {
            try {
                String p = arr.getJSONObject(i).optString("path", "");
                if (!p.isEmpty()) set.add(p.toLowerCase(Locale.ROOT));
            } catch (Exception ignored) {}
        }
        return set;
    }

    /** 读附加索引（记录用户导入的 ipk 条目）；不存在/损坏返回 null。 */
    private JSONObject readExtraIndex(File root) {
        try {
            byte[] b = readLibFile(EXTRA_INDEX_REL, 40_000_000);
            if (b == null) return null;
            return new JSONObject(new String(b, StandardCharsets.UTF_8));
        } catch (Exception e) { return null; }
    }
    private JSONObject readExtraIndexSmb(SmbFile root) {
        try {
            SmbFile f = new SmbFile(root, EXTRA_INDEX_REL);
            if (!f.exists()) return null;
            return new JSONObject(new String(readAll(f.getInputStream(), 40_000_000), StandardCharsets.UTF_8));
        } catch (Exception e) { return null; }
    }

    /** 原子写附加索引：先写 .tmp 再改名，避免写一半损坏。 */
    private void writeExtraIndex(File root, JSONObject obj) {
        java.io.FileOutputStream fo = null;
        try {
            File dst = new File(root, EXTRA_INDEX_REL);
            File tmp = new File(root, "list/song_index_extra.tmp");
            File parent = tmp.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            fo = new java.io.FileOutputStream(tmp);
            fo.write(obj.toString().getBytes(StandardCharsets.UTF_8));
            fo.close(); fo = null;
            if (dst.exists() && !dst.delete()) return;
            tmp.renameTo(dst);
        } catch (Exception e) {
            Log.i(TAG, "EXTRA INDEX write failed: " + e.getMessage());
        } finally {
            if (fo != null) try { fo.close(); } catch (Exception ignored) {}
        }
    }
    private void writeExtraIndexSmb(SmbFile root, JSONObject obj) {
        java.io.OutputStream os = null;
        try {
            SmbFile dst = new SmbFile(root, EXTRA_INDEX_REL);
            SmbFile tmp = new SmbFile(root, "list/song_index_extra.tmp");
            os = tmp.getOutputStream();
            os.write(obj.toString().getBytes(StandardCharsets.UTF_8));
            os.close(); os = null;
            if (dst.exists()) dst.delete();
            tmp.renameTo(dst);
        } catch (Exception e) {
            Log.i(TAG, "EXTRA INDEX(SMB) write failed: " + e.getMessage());
        } finally {
            if (os != null) try { os.close(); } catch (Exception ignored) {}
        }
    }

    /** 不依赖 SongRef 读 ipk 封面：直接按后缀前缀匹配entries（用于新导入ipk抽封面）。 */
    private Bitmap coverOfNewIpk(Ipk ipk) {
        for (String suffix : COVER_SUFFIXES) {
            Ipk.Entry best = null;
            for (Ipk.Entry e : ipk.entries) {
                String p = e.path.toLowerCase(Locale.ROOT);
                if (!p.endsWith(suffix.toLowerCase(Locale.ROOT))) continue;
                // 同一封面可能多舞谱组各一份，取体积最大的那张
                if (best == null || e.size > best.size) best = e;
            }
            if (best == null) continue;
            try { return decodeArt(ipk.read(best, 4_000_000)); }
            catch (Exception ignored) {}
        }
        return null;
    }

    /** ipk 同名封面相对路径：list/covers/<去扩展名>.jpg（存在 list/ 下，cover 字段写 covers/...）。 */
    private static String extraCoverRel(String ipkRel) {
        String name = ipkRel.substring(ipkRel.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return "covers/" + name + ".jpg";
    }

    /** 从 ipk 抽封面缩略图（320x160 JPEG）存成同名小图。返回 cover 相对路径，失败 null。 */
    private String saveExtraCover(File root, Ipk ipk, String ipkRel) {
        String coverRel = extraCoverRel(ipkRel);
        try {
            File dst = new File(root, "list/" + coverRel);
            File parent = dst.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            Bitmap bm = coverOfNewIpk(ipk);
            if (bm == null) return null;
            Bitmap scaled = Bitmap.createScaledBitmap(bm, 320, 160, true);
            if (scaled != bm) bm.recycle();
            java.io.FileOutputStream fo = new java.io.FileOutputStream(dst);
            try { scaled.compress(Bitmap.CompressFormat.JPEG, 82, fo); }
            finally { fo.close(); scaled.recycle(); }
            return coverRel;
        } catch (Exception e) { return null; }
    }
    private String saveExtraCoverSmb(SmbFile root, Ipk ipk, String ipkRel) {
        String coverRel = extraCoverRel(ipkRel);
        try {
            Bitmap bm = coverOfNewIpk(ipk);
            if (bm == null) return null;
            Bitmap scaled = Bitmap.createScaledBitmap(bm, 320, 160, true);
            if (scaled != bm) bm.recycle();
            SmbFile dst = new SmbFile(root, "list/" + coverRel);
            java.io.OutputStream os = dst.getOutputStream();
            try { scaled.compress(Bitmap.CompressFormat.JPEG, 82, os); }
            finally { os.close(); scaled.recycle(); }
            return coverRel;
        } catch (Exception e) { return null; }
    }

    /** 用单个 ipk 生成一个或多个索引条目（每个舞谱组一条），填进传入数组。 */
    private void buildExtraEntries(Ipk ipk, String rel, String coverRel, JSONArray out) {
        String baseName = rel.substring(rel.lastIndexOf('/') + 1);
        boolean isJdtv = baseName.toLowerCase(Locale.ROOT).endsWith(".jdtv");
        ArrayList<String> dirs = ipk.songDirs();
        if (dirs.isEmpty()) dirs.add("");
        for (String dir : dirs) {
            try {
                JSONObject e = new JSONObject();
                e.put("path", rel);
                e.put("map", dir);
                String label = dirs.size() == 1 ? baseName : baseName + " · " + shortMap(dir);
                e.put("name", label);
                e.put("jdtv", isJdtv);
                String id = baseName, artist = "", year = "", coach = "", original = "", difficulty = "";
                try {
                    SongRef probe = new SongRef(baseName, null, null, null, null, dir);
                    JSONObject desc = json(ipk, probe, "songdesc.tpl.ckd");
                    JSONArray comps = desc.optJSONArray("COMPONENTS");
                    if (comps != null) for (int i = 0; i < comps.length(); i++) {
                        JSONObject c = comps.getJSONObject(i);
                        if (!"JD_SongDescTemplate".equals(c.optString("__class"))) continue;
                        id = c.optString("MapName", baseName);
                        artist = c.optString("Artist", "");
                        year = String.valueOf(c.optInt("JDVersion", 0));
                        coach = String.valueOf(c.optInt("NumCoach", 0));
                        original = String.valueOf(c.optInt("OriginalJDVersion", 0));
                        difficulty = String.valueOf(c.optInt("Difficulty", 0));
                        break;
                    }
                } catch (Exception ignored) {}
                e.put("id", id);
                e.put("uid", id + "|" + rel + "|" + dir);
                e.put("title", label);
                e.put("artist", artist);
                e.put("year", year);
                e.put("coach", coach);
                e.put("original", original);
                e.put("difficulty", difficulty);
                if (coverRel != null && !coverRel.isEmpty()) e.put("cover", coverRel);
                out.put(e);
            } catch (Exception ignored) {}
        }
    }

    /**
     * 增量同步（本机 File 源）：扫 songs/ 找主索引+附加索引都没有的 ipk，读元数据+存同名封面，
     * 追加进附加索引并写回；新条目转成 SongRef 追加到 refs。返回新增条目数。
     */
        private int syncExtraSongs(File root, JSONObject mainIdx, ArrayList<SongRef> refs, ExtraScanProgress cb) {
        try {
            java.util.Set<String> all = new java.util.HashSet<>();
            collectPkgPathsFile(new File(root, "songs"), "", all, 0);
            if (all.isEmpty()) return 0;
            java.util.Set<String> mainPaths = indexPathSet(mainIdx);
            JSONObject extra = readExtraIndex(root);
            JSONArray oldExtra = extra != null ? extra.optJSONArray("songs") : null;
            // 找出主索引+附加索引都没有的新 ipk（纯路径比对，很快）
            java.util.Set<String> known = new java.util.HashSet<>(mainPaths);
            if (oldExtra != null) for (int i = 0; i < oldExtra.length(); i++) {
                try {
                    String p = oldExtra.getJSONObject(i).optString("path", "");
                    if (!p.isEmpty()) known.add(p.toLowerCase(Locale.ROOT));
                } catch (Exception ignored) {}
            }
            ArrayList<String> pending = new ArrayList<>();
            for (String rel : all) if (!known.contains(rel.toLowerCase(Locale.ROOT))) pending.add(rel);
            java.util.Collections.sort(pending, String.CASE_INSENSITIVE_ORDER);
            if (cb != null) cb.onBegin(pending.size()); // 总数已知 → 先显示"正在导入 0/N"
            // 重建附加索引数组：保留文件仍在的旧条目
            JSONArray extraArr = new JSONArray();
            if (oldExtra != null) for (int i = 0; i < oldExtra.length(); i++) {
                try {
                    JSONObject e = oldExtra.getJSONObject(i);
                    String p = e.optString("path", "");
                    if (p.isEmpty() || mainPaths.contains(p.toLowerCase(Locale.ROOT))) continue;
                    if (!all.contains(p)) continue; // 文件已删除 → 丢弃
                    extraArr.put(e);
                } catch (Exception ignored) {}
            }
            if (extraArr.length() > 0) {
                JSONObject tmp = new JSONObject();
                tmp.put("songs", extraArr);
                refs.addAll(refsFromIndex(tmp, null, null, null, null, root));
            }
            // 逐个慢速导入（读元数据+存封面），每导入一个回传进度
            ArrayList<String> added = new ArrayList<>();
            int total = pending.size();
            for (int idx = 0; idx < pending.size(); idx++) {
                String rel = pending.get(idx);
                if (cb != null) cb.onImport(idx + 1, total, rel.substring(rel.lastIndexOf('/') + 1));
                Ipk ipk = null;
                try {
                    ipk = new Ipk(new File(root, rel));
                    String coverRel = saveExtraCover(root, ipk, rel);
                    JSONArray entries = new JSONArray();
                    buildExtraEntries(ipk, rel, coverRel, entries);
                    if (entries.length() == 0) continue;
                    for (int i = 0; i < entries.length(); i++) extraArr.put(entries.getJSONObject(i));
                    JSONObject tmp = new JSONObject();
                    tmp.put("songs", entries);
                    refs.addAll(refsFromIndex(tmp, null, null, null, null, root));
                    added.add(rel);
                } catch (Exception e) {
                    Log.i(TAG, "EXTRA add failed " + rel + ": " + e.getMessage());
                } finally {
                    if (ipk != null) try { ipk.close(); } catch (Exception ignored) {}
                }
            }
            boolean changed = !added.isEmpty();
            if (oldExtra == null || oldExtra.length() != extraArr.length()) changed = true;
            if (changed) {
                JSONObject out = new JSONObject();
                out.put("version", 1);
                out.put("songs", extraArr);
                out.put("generated", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new java.util.Date()));
                writeExtraIndex(root, out);
                Log.i(TAG, "EXTRA songs added: " + added.size());
            }
            if (cb != null) cb.onDone(added.size());
            return added.size();
        } catch (Exception e) {
            Log.i(TAG, "syncExtraSongs failed: " + e.getMessage());
            if (cb != null) cb.onDone(0);
            return 0;
        }
    }

    /** 增量同步（SMB 源），逻辑同 syncExtraSongs。 */
        private int syncExtraSongsSmb(SmbFile root, CIFSContext ctx, JSONObject mainIdx, ArrayList<SongRef> refs, ExtraScanProgress cb) {
        try {
            java.util.Set<String> all = new java.util.HashSet<>();
            collectPkgPathsSmb(new SmbFile(root, "songs"), "songs", all, 0);
            if (all.isEmpty()) return 0;
            java.util.Set<String> mainPaths = indexPathSet(mainIdx);
            JSONObject extra = readExtraIndexSmb(root);
            JSONArray oldExtra = extra != null ? extra.optJSONArray("songs") : null;
            java.util.Set<String> known = new java.util.HashSet<>(mainPaths);
            if (oldExtra != null) for (int i = 0; i < oldExtra.length(); i++) {
                try {
                    String p = oldExtra.getJSONObject(i).optString("path", "");
                    if (!p.isEmpty()) known.add(p.toLowerCase(Locale.ROOT));
                } catch (Exception ignored) {}
            }
            ArrayList<String> pending = new ArrayList<>();
            for (String rel : all) if (!known.contains(rel.toLowerCase(Locale.ROOT))) pending.add(rel);
            java.util.Collections.sort(pending, String.CASE_INSENSITIVE_ORDER);
            if (cb != null) cb.onBegin(pending.size());
            JSONArray extraArr = new JSONArray();
            if (oldExtra != null) for (int i = 0; i < oldExtra.length(); i++) {
                try {
                    JSONObject e = oldExtra.getJSONObject(i);
                    String p = e.optString("path", "");
                    if (p.isEmpty() || mainPaths.contains(p.toLowerCase(Locale.ROOT))) continue;
                    if (!all.contains(p)) continue;
                    extraArr.put(e);
                } catch (Exception ignored) {}
            }
            if (extraArr.length() > 0) {
                JSONObject tmp = new JSONObject();
                tmp.put("songs", extraArr);
                refs.addAll(refsFromIndex(tmp, root, null, ctx, null));
            }
            ArrayList<String> added = new ArrayList<>();
            int total = pending.size();
            for (int idx = 0; idx < pending.size(); idx++) {
                String rel = pending.get(idx);
                if (cb != null) cb.onImport(idx + 1, total, rel.substring(rel.lastIndexOf('/') + 1));
                Ipk ipk = null;
                try {
                    ipk = new Ipk(new SmbFile(root, rel));
                    String coverRel = saveExtraCoverSmb(root, ipk, rel);
                    JSONArray entries = new JSONArray();
                    buildExtraEntries(ipk, rel, coverRel, entries);
                    if (entries.length() == 0) continue;
                    for (int i = 0; i < entries.length(); i++) extraArr.put(entries.getJSONObject(i));
                    JSONObject tmp = new JSONObject();
                    tmp.put("songs", entries);
                    refs.addAll(refsFromIndex(tmp, root, null, ctx, null));
                    added.add(rel);
                } catch (Exception e) {
                    Log.i(TAG, "EXTRA add(SMB) failed " + rel + ": " + e.getMessage());
                } finally {
                    if (ipk != null) try { ipk.close(); } catch (Exception ignored) {}
                }
            }
            boolean changed = !added.isEmpty();
            if (oldExtra == null || oldExtra.length() != extraArr.length()) changed = true;
            if (changed) {
                JSONObject out = new JSONObject();
                out.put("version", 1);
                out.put("songs", extraArr);
                out.put("generated", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new java.util.Date()));
                writeExtraIndexSmb(root, out);
                Log.i(TAG, "EXTRA songs added(SMB): " + added.size());
            }
            if (cb != null) cb.onDone(added.size());
            return added.size();
        } catch (Exception e) {
            Log.i(TAG, "syncExtraSongsSmb failed: " + e.getMessage());
            if (cb != null) cb.onDone(0);
            return 0;
        }
    }

    private void closeIn(InputStream in) {
        if (in == null) return;
        try { in.close(); } catch (Exception ignored) {}
    }

    /** 只读取当前主题的 skin.json（配色/文件名），不复制视频、不扫描目录，保证启动快。 */
    private void loadThemeSync(SmbFile smbRoot, Uri treeRoot) {
        themeRootSmb = smbRoot;
        themeTreeUri = treeRoot;
        themeBgFile = null;
        // 先列一次 skin/ 一级目录：既供设置页显示，也用于校验当前保存的主题是否还存在。
        // 目录名用英文，界面显示 skin.json 里的 name（见 themeDisplayName）。
        ArrayList<String> found = listThemesSync(smbRoot, treeRoot);
        if (!found.isEmpty()) {
            themeNames.clear();
            themeNames.addAll(found);
            SkinTheme.saveList(this, themeNames);
            Log.i(TAG, "THEMES found: " + themeNames.size() + " -> " + TextUtils.join(",", themeNames));
        } else if (themeNames.isEmpty()) {
            themeNames.addAll(SkinTheme.loadList(this));
        }
        String tname = SkinTheme.currentName(this);
        // 旧主题被移除/改名后，不能把已不存在的目录当成当前主题，退回 default（没有则第一个）。
        if (!themeNames.isEmpty() && !themeNames.contains(tname)) {
            tname = themeNames.contains("default") ? "default" : themeNames.get(0);
            SkinTheme.saveName(this, tname);
        }
        if (!themeNames.contains(tname)) themeNames.add(0, tname);
        String dir = "skin/" + tname + "/";
        SkinTheme t = new SkinTheme();
        t.name = tname;
        InputStream in = null;
        try {
            if (localRoot != null) {
                File cf = findLibFile(dir + "skin.json");
                if (cf != null) in = new FileInputStream(cf);
            } else if (smbRoot != null) {
                SmbFile cf = new SmbFile(smbRoot, dir + "skin.json");
                if (cf.exists()) in = cf.getInputStream();
            } else {
                Uri cu = findLocalUri(treeRoot, dir + "skin.json");
                if (cu != null) in = getContentResolver().openInputStream(cu);
            }
            t = SkinTheme.parse(tname, in);
        } catch (Exception e) {
            Log.w(TAG, "THEME config: " + e);
        } finally {
            closeIn(in);
        }
        theme = t;
        clubLights = null;
    }

    /** 皮肤在界面上显示 skin.json 的 name（如「白蓝灰 · Win10蓝」），而不是英文目录名。 */
    private String themeDisplayName(String folder) {
        String rel = "skin/" + folder + "/skin.json";
        InputStream in = null;
        try {
            if (localRoot != null) {
                File cf = findLibFile(rel);
                if (cf != null) in = new FileInputStream(cf);
            } else if (themeRootSmb != null) {
                SmbFile cf = new SmbFile(themeRootSmb, rel);
                if (cf.exists()) in = cf.getInputStream();
            } else if (themeTreeUri != null) {
                Uri cu = findLocalUri(themeTreeUri, rel);
                if (cu != null) in = getContentResolver().openInputStream(cu);
            }
            if (in != null) {
                JSONObject o = new JSONObject(new String(readAll(in, 200_000), StandardCharsets.UTF_8));
                String nm = o.optString("name", "");
                if (!nm.isEmpty()) return nm;
            }
        } catch (Exception ignored) {
        } finally {
            closeIn(in);
        }
        return "default".equals(folder) ? "默认 · 深粉" : folder;
    }

    /** 列表显示后异步把 bg.mp4 复制到本地缓存（几百 KB），再硬解循环播放，不阻塞启动。 */
    private void loadThemeGifAsync(final SmbFile smbRoot, final Uri treeRoot) {
        final String tname = SkinTheme.currentName(this);
        final SkinTheme t = theme;
        if (t == null || t.bgFile == null || t.bgFile.isEmpty()) return;
        Log.i(TAG, "THEME BG start: " + tname + " / " + t.bgFile);
        themeWork.execute(() -> {
            File cached = null;
            String dir = "skin/" + tname + "/";
            InputStream gi = null;
            java.io.FileOutputStream fo = null;
            try {
                if (localRoot != null) {
                    File gf = findLibFile(dir + t.bgFile);
                    if (gf != null) gi = new FileInputStream(gf);
                } else if (smbRoot != null) {
                    SmbFile gf = new SmbFile(smbRoot, dir + t.bgFile);
                    if (gf.exists()) gi = gf.getInputStream();
                } else {
                    Uri gu = findLocalUri(treeRoot, dir + t.bgFile);
                    if (gu != null) gi = getContentResolver().openInputStream(gu);
                }
                if (gi != null) {
                    // 视频只有几百 KB，复制到内部缓存后用本地路径硬解播放，避开 SMB 流随机读取不稳的问题
                    File dst = new File(getCacheDir(), "bg_" + tname + ".mp4");
                    fo = new java.io.FileOutputStream(dst);
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = gi.read(buf)) > 0) fo.write(buf, 0, n);
                    fo.flush();
                    cached = dst;
                    Log.i(TAG, "THEME BG cached: " + dst.getAbsolutePath() + " " + dst.length() + " bytes");
                }
            } catch (Exception e) {
                Log.w(TAG, "THEME bg async: " + e);
            } finally {
                closeIn(gi);
                if (fo != null) try { fo.close(); } catch (Exception ignored) {}
            }
            final File f = cached;
            ui.post(() -> {
                if (f != null && tname.equals(SkinTheme.currentName(this))) {
                    attachGifBackground(f);
                    Log.i(TAG, "THEME BG ready: " + dir + t.bgFile);
                }
            });
        });
    }

    /** 把本地视频挂到当前屏幕底层循环播放（无需重建列表，不丢焦点）。 */
    private void attachGifBackground(File f) {
        themeBgFile = f;
        if (screenContainer == null || root == null) return;
        if (bgView != null) { bgView.release(); screenContainer.removeView(bgView); bgView = null; }
        bgView = new SkinTheme.VideoBgView(this, f);
        screenContainer.addView(bgView, 0, new FrameLayout.LayoutParams(-1, -1));
        root.setBackgroundColor(Color.TRANSPARENT);
    }

    /** SAF 树里按相对路径逐级查 document Uri。 */
    private Uri findLocalUri(Uri tree, String rel) {
        if (tree == null || rel == null) return null;
        String id = DocumentsContract.getTreeDocumentId(tree);
        for (String part : rel.split("/")) {
            if (part.isEmpty()) continue;
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
            String next = null;
            try (Cursor c = getContentResolver().query(children,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (c != null) while (c.moveToNext()) {
                    if (part.equals(c.getString(1))) { next = c.getString(0); break; }
                }
            } catch (Exception e) { return null; }
            if (next == null) return null;
            id = next;
        }
        return DocumentsContract.buildDocumentUriUsingTree(tree, id);
    }

    /** 扫描 skin/ 下一级目录作为可用主题。 */
    private ArrayList<String> listThemesSync(SmbFile smbRoot, Uri treeRoot) {
        ArrayList<String> out = new ArrayList<>();
        try {
            if (localRoot != null) {
                File skin = new File(localRoot, "skin");
                File[] fs = skin.listFiles();
                if (fs != null) for (File f : fs) {
                    String n = f.getName();
                    if (f.isDirectory() && !n.isEmpty() && !n.startsWith(".")) out.add(n);
                }
            } else if (smbRoot != null) {
                SmbFile skin = new SmbFile(smbRoot, "skin");
                SmbFile[] fs = skin.listFiles(); // 一次网络往返取回全部条目
                if (fs != null) for (SmbFile f : fs) {
                    String n = f.getName();
                    if (n.endsWith("/")) n = n.substring(0, n.length() - 1);
                    // jcifs 此版本 getName() 返回父目录名拼接（skindefault / skingif01），去掉 skin 前缀
                    if (n.startsWith("skin") && n.length() > 4) n = n.substring(4);
                    if (!n.isEmpty() && !n.startsWith(".")) out.add(n);
                }
            } else if (treeRoot != null) {
                Uri skin = findLocalUri(treeRoot, "skin");
                if (skin != null) {
                    String id = DocumentsContract.getDocumentId(skin);
                    Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeRoot, id);
                    try (Cursor c = getContentResolver().query(children,
                            new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                                    DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
                        if (c != null) while (c.moveToNext()) {
                            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(1)))
                                out.add(c.getString(0));
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "THEME list: " + e);
        }
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        if (!out.contains("default")) out.add(0, "default");
        return out;
    }

    /**
     * 防呆：曲库根目录 = 同时含 songs/ 与 list/ 的文件夹。
     * 很多人会多选一层、直接进到 songs/ 里确认，这里自动回退到它的父目录（最多向上找两级）。
     * 找不到标准结构就原样返回，兼容只有歌曲包、没有 list/ 索引的老曲库。
     */
    private static File guessLibraryRoot(File dir) {
        if (dir == null) return null;
        if (new File(dir, "secure_fat.gf").isFile()) return dir;
        File cur = dir;
        for (int i = 0; i < 2 && cur != null; i++) {
            if (new File(cur, "songs").isDirectory() && new File(cur, "list").isDirectory()) return cur;
            cur = cur.getParentFile();
        }
        return dir;
    }

    private volatile LibraryFiles lastScan;
    private SmbFile scannedShare;
    private final java.util.concurrent.atomic.AtomicBoolean checkingLibrary =
            new java.util.concurrent.atomic.AtomicBoolean();

    private void checkLibraryChanges() {
        LibraryFiles previous = lastScan;
        String[] creds = cachedCreds;
        File local = localRoot;
        SmbFile remote = scannedShare;
        if (previous == null || creds == null || creds.length < 3 || (local == null && remote == null)
                || !checkingLibrary.compareAndSet(false, true)) return;
        work.execute(() -> {
            try {
                LibraryFiles files = new LibraryFiles();
                collectLibrary(files, local, remote, previous.indexed, 0);
                if (previous != lastScan || (!files.stamps.differs(previous.stamps)
                        && !previous.retry && files.jdtv.size() == previous.jdtv.size())) return;
                if (previous.indexed || !files.jdtv.isEmpty() || !previous.jdtv.isEmpty()) {
                    ui.post(() -> {
                        if (previous == lastScan && !active && !inSelectScreen && !songLoading)
                            connect(creds[0], creds[1], creds[2], false);
                    });
                    return;
                }
                LegacyLibrary library = updateIndex(local, remote, files, false, local == null ? creds[1] : "", false, null);
                ui.post(() -> {
                    if (previous != lastScan || isFinishing() || isDestroyed()) return;
                    ArrayList<SongRef> refs = new ArrayList<>();
                    publishLibrary(local, remote, refs, false, files, library);
                    ArrayList<SongRef> old = allRefs;
                    allRefs = refs;
                    if (currentRefs == old && !active && !inSelectScreen && !songLoading
                            && songGridView != null && songGridView.isAttachedToWindow())
                        showSongs(refs, fullLabel, false);
                });
            } catch (Exception ex) {
                Log.w(TAG, "Cannot refresh library", ex);
                ui.post(() -> {
                    if (previous == lastScan) scanSummary = "刷新失败，已保留上次曲库。" + ex.getMessage();
                });
            } finally {
                checkingLibrary.set(false);
            }
        });
    }

    private boolean restoreLibrary(File local, SmbFile remote, String account, String label) {
        long started = android.os.SystemClock.elapsedRealtime();
        LibraryFiles files = new LibraryFiles();
        LegacyLibrary library;
        try (LibraryDatabase db = new LibraryDatabase(this, local, remote, account, false, true)) {
            if (!db.standalone) return false;
            for (LegacyLibrary.Pack pack : db.restoreFiles(local, remote)) files.add(pack, false);
            if (files.ipks.isEmpty()) return false;
            library = LegacyLibrary.scan(files.ipks, files::sidecar, null, db);
            if (!library.failures.isEmpty() || library.reused != files.ipks.size()) return false;
        } catch (Exception ex) {
            Log.w(TAG, "Cannot restore library index", ex);
            return false;
        }
        ArrayList<SongRef> refs = new ArrayList<>();
        publishLibrary(local, remote, refs, false, files, library);
        Log.i(TAG, "Library restore ms=" + (android.os.SystemClock.elapsedRealtime() - started));
        afterLaunch(() -> {
            if (lastScan != files) return;
            showSongs(refs, label, true);
            checkLibraryChanges();
            work.execute(() -> {
                if (lastScan != files) return;
                loadThemeSync(remote, null);
                String music = "skin/" + SkinTheme.currentName(this) + "/" + theme.bgmFile;
                if (local != null) {
                    bgmFile = findLibFile(music);
                    if (bgmFile == null) bgmFile = findLibFile("skin/bgm.mp3");
                } else try {
                    SmbFile file = new SmbFile(remote, music);
                    if (file.exists()) bgmSmb = file;
                } catch (IOException ex) { Log.w(TAG, "Cannot load theme music", ex); }
                ui.post(() -> { if (lastScan == files) loadThemeGifAsync(remote, null); });
            });
        });
        return true;
    }

    private static final class LibraryFiles {
        boolean indexed, retry;
        final ArrayList<LegacyLibrary.Pack> ipks = new ArrayList<>();
        final ArrayList<LegacyLibrary.Pack> jdtv = new ArrayList<>();
        final Map<String, LegacyLibrary.Pack> videos = new HashMap<>();

        final LegacyLibrary.Snapshot stamps = new LegacyLibrary.Snapshot();

        void add(LegacyLibrary.Pack file, boolean indexed) throws IOException {
            String name = file.name.toLowerCase(Locale.ROOT);
            if (name.startsWith("._")) return;
            if (LegacyLibrary.tracked(name)) {
                if (file.modified < 0) file.stamp();
                stamps.remember(file);
            }
            if (LegacyLibrary.isIpk(name)) {
                ipks.add(file);
            } else if (!indexed && name.endsWith(".jdtv")) jdtv.add(file);
            else if (name.endsWith(".mp4") || name.endsWith(".webm") || name.endsWith(".mkv"))
                videos.put(file.parent + "/" + name, file);
        }

        LegacyLibrary.Pack sidecar(LegacyLibrary.Pack pack, String dir, boolean multi) {
            String name = pack.name.toLowerCase(Locale.ROOT);
            String map = "." + shortMap(dir).toLowerCase(Locale.ROOT) + ".";
            for (String candidate : sidecarCandidates(name, dir)) {
                if (multi && !candidate.contains(map)) continue;
                LegacyLibrary.Pack hit = videos.get(pack.parent + "/" + candidate);
                if (hit != null) return hit;
            }
            return null;
        }
    }

    private void collectLibrary(LibraryFiles files, File local, SmbFile remote, boolean indexed, int depth)
            throws IOException {
        if (depth > 8) return;
        if (local != null) {
            File[] children = local.listFiles();
            if (children == null) throw new IOException("无法列出目录 " + local.getName());
            for (File child : children) {
                if (!child.isDirectory()) files.add(new LegacyLibrary.Pack(child, null), indexed);
                else if (!indexed) {
                    collectLibrary(files, child, null, false, depth + 1);
                }
            }
        } else {
            for (SmbFile child : remote.listFiles()) {
                String name = child.getName();
                if (name.equals(".") || name.equals("..")) continue;
                try {
                    if (child.isDirectory()) {
                        if (!indexed) collectLibrary(files, null, child, false, depth + 1);
                    } else {
                        if (bgmSmb == null && isBgmPath(child.getPath())) bgmSmb = child;
                        files.add(new LegacyLibrary.Pack(null, child), indexed);
                    }
                } catch (IOException ex) { throw new IOException(name + " 无法读取", ex); }
            }
        }
    }

    private synchronized void scanLibrary(File local, SmbFile remote, ArrayList<SongRef> refs,
                                          boolean indexed, String account, boolean rebuild) throws IOException {
        long started = android.os.SystemClock.elapsedRealtime();
        LibraryFiles files = new LibraryFiles();
        collectLibrary(files, local, remote, indexed, 0);
        LegacyLibrary library = updateIndex(local, remote, files, indexed, account, rebuild, libraryProgress);
        publishLibrary(local, remote, refs, indexed, files, library);
        Log.i(TAG, "Library scan ms=" + (android.os.SystemClock.elapsedRealtime() - started));
    }

    private synchronized LegacyLibrary updateIndex(File local, SmbFile remote, LibraryFiles files,
                        boolean indexed, String account, boolean rebuild, TextView progress) throws IOException {
        LegacyLibrary library;
        try (LibraryDatabase db = new LibraryDatabase(this, local, remote, account, rebuild, false)) {
            library = LegacyLibrary.scan(files.ipks, files::sidecar, progress == null ? null : (current, total) ->
                    ui.post(() -> progress.setText("正在检查 IPK " + current + " / " + total)), db);
            LibraryFiles check = new LibraryFiles();
            collectLibrary(check, local, remote, indexed, 0);
            if (files.stamps.differs(check.stamps)) throw new IOException("曲库正在更新，请稍后刷新");
            db.commit(library, files.videos.values(), !indexed && files.jdtv.isEmpty());
        }
        return library;
    }

    private void publishLibrary(File local, SmbFile remote, ArrayList<SongRef> refs, boolean indexed,
                                LibraryFiles files, LegacyLibrary library) {
        scanIssues.clear();
        scanIssues.addAll(library.issues);
        HashSet<String> known = new HashSet<>();
        if (indexed) {
            // A root IPK may already have stale rows in song_index.json.
            for (int i = refs.size() - 1; i >= 0; i--) {
                SongRef ref = refs.get(i);
                boolean atRoot = ref.localFile != null ? local.equals(ref.localFile.getParentFile())
                        : remote != null && ref.smb != null && remote.getPath().equals(ref.smb.getParent());
                if (atRoot && !ref.isJdtv) refs.remove(i);
                else if (ref.idxId != null) known.add(ref.idxId.toLowerCase(Locale.ROOT));
            }
        }
        HashSet<String> titles = new HashSet<>(), repeated = new HashSet<>();
        for (LegacyLibrary.Chart chart : library.charts.values()) {
            if (!known.add(chart.id)) {
                library.duplicates++;
                continue;
            }
            LegacyLibrary.Pack pack = chart.pack, side = chart.sidecar;
            String label = pack.name + " · " + chart.id;
            SongRef ref = pack.file != null
                    ? new SongRef(label, pack.file, side == null ? null : side.file, chart.dir, false)
                    : new SongRef(label, pack.smb, null, side == null ? null : side.smb, null, chart.dir);
            ref.legacy = chart;
            ref.playlists = library.playlists;
            ref.fromIndex(chart.title, chart.artist, chart.year, chart.coaches);
            ref.idxId = chart.id;
            ref.idxOriginal = chart.original;
            ref.idxDifficulty = chart.difficulty;
            ref.idxSweat = chart.sweat;
            refs.add(ref);
            String title = chart.title.trim().toLowerCase(Locale.ROOT);
            if (!titles.add(title)) repeated.add(title);
        }
        for (SongRef ref : refs) {
            if (ref.legacy != null) ref.duplicateTitle = repeated.contains(ref.idxTitle.trim().toLowerCase(Locale.ROOT));
        }
        for (LegacyLibrary.Pack pack : files.jdtv) {
            ArrayList<String> dirs = new ArrayList<>();
            try (Ipk ipk = pack.file != null ? new Ipk(pack.file) : new Ipk(pack.smb)) {
                dirs.addAll(ipk.songDirs());
            } catch (IOException ex) {
                scanIssues.add(pack.name + " 无法读取 JDTV 曲包");
                continue;
            }
            if (dirs.isEmpty()) dirs.add(null);
            for (String dir : dirs) {
                String label = dirs.size() == 1 ? pack.name : pack.name + " · " + shortMap(dir);
                refs.add(pack.file != null ? new SongRef(label, pack.file, null, dir, true)
                        : new SongRef(label, pack.smb, null, null, null, dir, true));
            }
        }
        files.indexed = indexed;
        files.retry = !library.failures.isEmpty();
        scannedShare = remote;
        lastScan = files;
        int errors = scanIssues.size();
        Map<String, ArrayList<String>> missing = new LinkedHashMap<>();
        for (Map.Entry<String, LegacyLibrary.Playlist> item : library.playlists.entrySet()) {
            for (String id : item.getValue().maps) {
                if (Albums.resolve(item.getKey(), id, known) != null) continue;
                if (!missing.containsKey(id)) missing.put(id, new ArrayList<>());
                missing.get(id).add(Albums.label(Albums.PLAY + item.getKey()));
            }
        }
        for (Map.Entry<String, ArrayList<String>> item : missing.entrySet())
            scanIssues.add("缺少舞谱 " + item.getKey() + "（" + TextUtils.join("、", item.getValue()) + "）");
        scanSummary = "扫描 " + files.ipks.size() + " 个 IPK，收录 " + refs.size() + " 张舞谱，合并 "
                + library.duplicates + " 个重复项，复用 " + library.reused + " 个包，读取 " + library.playlists.size()
                + " 个歌单，扫描问题 " + errors + " 项，歌单缺少 " + missing.size() + " 张舞谱";
        Log.i(TAG, scanSummary);
        for (String issue : scanIssues) Log.w(TAG, issue);
        if (errors > 0) {
            String message = "扫描发现 " + errors + " 个问题，可在文件设置中查看";
            ui.post(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
        }
    }

    /** 本地曲库连接（跨品牌通用）：纯 File API，不依赖 SAF/DocumentsUI。 */
    private void connectLocal(String path, boolean auto, boolean rebuild) {
        atHome = false;
        bgmSmb = null; bgmUri = null; bgmFile = null;
        indexRootSmb = null;
        currentTreeUri = null;
        final File picked = new File(path);
        final File root = guessLibraryRoot(picked);
        if (!root.getAbsolutePath().equals(picked.getAbsolutePath())) {
            final String fixed = "file://" + root.getAbsolutePath();
            Log.i(TAG, "LIBROOT GUARD: " + picked.getAbsolutePath() + " -> " + root.getAbsolutePath());
            saveLocalSource(fixed); // 把纠正后的根写回，下次启动直接用对的
            ui.post(() -> {
                cachedCreds = new String[]{fixed, "", ""};
                Toast.makeText(MainActivity.this, "已自动修正曲库目录：" + root.getAbsolutePath(), Toast.LENGTH_LONG).show();
            });
        }
        localRoot = root;
        loadingScreen();
        work.execute(() -> {
            try {
                if (auto && restoreLibrary(root, null, "", "本地文件夹")) return;
                if (!root.isDirectory()) throw new IOException("目录不存在：" + path);
                // 主题（skin.json 已在 loadThemeSync 内按 localRoot 读取）
                loadThemeSync(null, null);
                applyLaunchCover(null, null);
                String themeBgm = "skin/" + SkinTheme.currentName(this) + "/" + theme.bgmFile;
                File tf = findLibFile(themeBgm);
                if (tf != null) bgmFile = tf;

                // 优先走启动索引
                JSONObject idx = readIndexFile();
                if (idx != null) {
                    loadVersionNamesFile();
                    ArrayList<SongRef> refs = refsFromIndex(idx, null, null, null, null, root);
                    scanLibrary(root, null, refs, true, "", rebuild);
                    filterMissingFilesAsync(refs); // 后台过滤，不阻塞启动页
                    if (bgmFile == null) {
                        String bgmRel = idx.optString("bgm", "");
                        if (!bgmRel.isEmpty()) bgmFile = findLibFile(bgmRel);
                    }
                    final ArrayList<SongRef> frefs = refs; // 老列表：先用它秒开显示
                    afterLaunch(() -> {
                        showSongs(frefs, "本地文件夹（索引）", true); // 打开 APP 即按开关随机排序
                        loadThemeGifAsync(null, null);
                        // 歌单秒开后，后台异步扫描导入新 ipk，进度只更新右上角文字
                        startExtraImportAsync(() -> syncExtraSongs(root, idx, frefs, new ExtraScanProgress() {
                            public void onBegin(int total) { if (total > 0) updateSongCountProgress(0, total); }
                            public void onImport(int cur, int total, String name) { updateSongCountProgress(cur, total); }
                            public void onDone(int added) {
                                finishSongCount(frefs.size());
                                if (added > 0) refreshCurrentSongList(); // 导完用新列表刷新
                            }
                        }));
                    });
                    return;
                }

                if (bgmFile == null) bgmFile = findLibFile("skin/bgm.mp3");
                ArrayList<SongRef> refs = new ArrayList<>();
                scanLibrary(root, null, refs, false, "", rebuild);
                final ArrayList<SongRef> frefs = refs;
                afterLaunch(() -> {
                    showSongs(frefs, "本地文件夹", true); // 打开 APP 即按开关随机排序
                    loadThemeGifAsync(null, null);
                });
            } catch (Exception e) {
                error("读取本地目录失败", e);
            }
        });
    }

    private void connect(String url, String user, String password, boolean auto) {
        connect(url, user, password, auto, false);
    }

    private void connect(String url, String user, String password, boolean auto, boolean rebuild) {
        if (url != null && url.startsWith("file://")) { connectLocal(url.substring(7), auto, rebuild); return; }
        localRoot = null;
        bgmFile = null;
        atHome = false;
        bgmSmb = null; bgmUri = null;
        indexRootSmb = null;
        loadingScreen();
        work.execute(() -> {
            try {
                CIFSContext ctx = SingletonContext.getInstance().withCredentials(new NtlmPasswordAuthenticator(null, user, password));
                SmbFile dir = new SmbFile(url, ctx);

                if (auto && restoreLibrary(null, dir, user, url)) return;
                // 先加载当前主题（skin/<主题名>/skin.json + bg.gif），背景音乐取主题目录
                loadThemeSync(dir, null);
                applyLaunchCover(dir, null); // 主题决定是否叠加全屏启动大图
                String themeBgm = "skin/" + SkinTheme.currentName(this) + "/" + theme.bgmFile;
                try {
                    SmbFile tf = new SmbFile(dir, themeBgm);
                    if (tf.exists()) bgmSmb = tf;
                } catch (Exception ignored) {}

                // 已有索引负责 songs/，根目录中的 IPK 单独扫描。
                JSONObject idx = readIndexSmb(dir, ctx);
                if (idx != null) {
                    indexRootSmb = dir;
                    loadVersionNamesSmb(dir);
                    ArrayList<SongRef> refs = refsFromIndex(idx, dir, null, ctx, null);
                    scanLibrary(null, dir, refs, true, user, rebuild);
                    filterMissingFilesAsync(refs); // 后台过滤，不阻塞启动页
                    // 主题没有 bgm.mp3 时回退索引里带的 BGM 相对路径
                    if (bgmSmb == null) {
                        String bgmRel = idx.optString("bgm", "");
                        if (!bgmRel.isEmpty()) {
                            try { bgmSmb = new SmbFile(dir, bgmRel); } catch (Exception ignored) {}
                        }
                    }
                    final ArrayList<SongRef> frefs = refs;
                    afterLaunch(() -> {
                        showSongs(frefs, url + "（索引）", true); // 打开 APP 即按开关随机排序
                        loadThemeGifAsync(dir, null); // 列表出来后再解码背景 GIF
                        // 歌单秒开后后台异步导入，进度只更新右上角
                        startExtraImportAsync(() -> syncExtraSongsSmb(dir, ctx, idx, frefs, new ExtraScanProgress() {
                            public void onBegin(int total) { if (total > 0) updateSongCountProgress(0, total); }
                            public void onImport(int cur, int total, String name) { updateSongCountProgress(cur, total); }
                            public void onDone(int added) {
                                finishSongCount(frefs.size());
                                if (added > 0) refreshCurrentSongList();
                            }
                        }));
                    });
                    return;
                }

                ArrayList<SongRef> refs = new ArrayList<>();
                scanLibrary(null, dir, refs, false, user, rebuild);
                afterLaunch(() -> {
                    showSongs(refs, url, true); // 打开 APP 即按开关随机排序
                    loadThemeGifAsync(dir, null);
                });
            } catch (Exception e) { error("连接失败", e); }
        });
    }

    // ===== 导入 ZIP 皮肤：把皮肤文件夹打包的 zip 解压到曲库 skin/<name>/ =====
    private void pickSkinZip() {
        browseSkinZipRoots();
    }

    /** 像加曲库一样，用应用内嵌浏览器逐级找 zip（跨品牌电视通用，遥控器可操作）。 */
    private void browseSkinZipRoots() {
        screen("导入 ZIP 皮肤 · 选择存储设备");
        status.setText("先选 zip 所在的存储设备（U盘显示为“USB 存储”），进去后逐级翻文件夹，找到 .zip 皮肤包点它即可导入。");
        final ArrayList<File> roots = localRoots();
        final BaseAdapter adapter = new BaseAdapter() {
            public int getCount() { return roots.size(); }
            public Object getItem(int pos) { return roots.get(pos); }
            public long getItemId(int pos) { return pos; }
            public View getView(int pos, View cv, ViewGroup par) {
                File f = roots.get(pos);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                row.setBackground(rowSelector());
                row.addView(text(storageLabel(f), 19));
                row.addView(text(f.getAbsolutePath(), 13));
                return row;
            }
        };
        Button back = button("返回");
        root.addView(back);
        back.setOnClickListener(v -> uiSettings());
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setFocusable(true);
        list.setItemsCanFocus(false);
        list.setOnItemClickListener((p, view, position, id) -> browseSkinZipDir(roots.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (roots.isEmpty()) status.setText("没检测到可读的存储设备。请确认 U 盘插好。");
        else list.requestFocus();
    }

    /** 逐级浏览目录：文件夹可进入，.zip/.jdtv 文件点一下直接导入。 */
    private void browseSkinZipDir(final File dir) {
        screen("导入 ZIP 皮肤 · 选择文件");
        status.setText("当前：" + dir.getAbsolutePath() + "　（点文件夹进入，点 .zip 文件导入皮肤）");
        final ArrayList<File> dirs = new ArrayList<>();
        final ArrayList<File> zips = new ArrayList<>();
        File[] all = dir.listFiles();
        if (all != null) {
            java.util.Arrays.sort(all, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName()));
            for (File x : all) {
                if (x.isDirectory() && !x.getName().startsWith(".")) dirs.add(x);
                else if (x.isFile()) {
                    String n = x.getName().toLowerCase(Locale.ROOT);
                    if (n.endsWith(".zip") || n.endsWith(".jdtv")) zips.add(x);
                }
            }
        }
        final File parent = dir.getParentFile();
        Button up = button(parent != null ? "返回上级目录 ▲" : "返回上级目录（已在根）");
        Button toRoots = button("选择其他存储设备");
        Button toSettings = button("返回");
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.addView(up); nav.addView(toRoots); nav.addView(toSettings);
        root.addView(nav);

        final BaseAdapter adapter = new BaseAdapter() {
            public int getCount() { return dirs.size() + zips.size(); }
            public Object getItem(int pos) { return pos < dirs.size() ? dirs.get(pos) : zips.get(pos - dirs.size()); }
            public long getItemId(int pos) { return pos; }
            public View getView(int pos, View cv, ViewGroup par) {
                boolean isDir = pos < dirs.size();
                File x = (File) getItem(pos);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                row.setBackground(rowSelector());
                row.addView(text((isDir ? "[文件夹] " : "[压缩包] ") + x.getName(), 18));
                return row;
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setFocusable(true);
        list.setItemsCanFocus(false);
        list.setOnItemClickListener((pw, view, position, id) -> {
            if (position < dirs.size()) browseSkinZipDir(dirs.get(position));
            else importSkinZipFile(zips.get(position - dirs.size()));
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        up.setEnabled(parent != null);
        up.setOnClickListener(v -> { if (parent != null) browseSkinZipDir(parent); });
        toRoots.setOnClickListener(v -> browseSkinZipRoots());
        toSettings.setOnClickListener(v -> uiSettings());
        if (adapter.getCount() == 0) status.setText("此目录没有文件夹或 .zip 文件，请返回上级或换存储设备。");
        else list.requestFocus();
    }

    /** 从本地 File 读 zip 字节并解压到曲库 skin/<name>/（写入仍走 writeSkinFile，读写源解耦）。 */
    private void importSkinZipFile(final File zipFile) {
        status.setText("正在读取皮肤压缩包…");
        work.execute(() -> {
            byte[] zipBytes;
            try {
                java.io.FileInputStream fis = new java.io.FileInputStream(zipFile);
                try { zipBytes = readAll(fis, 60_000_000); } finally { fis.close(); }
            } catch (Exception e) {
                ui.post(() -> status.setText("读取失败：" + e.getMessage()));
                return;
            }
            if (zipBytes == null || zipBytes.length == 0) {
                ui.post(() -> status.setText("压缩包为空或过大")); return;
            }
            String fileName = zipFile.getName();
            String rootName = fileName.toLowerCase(Locale.ROOT).endsWith(".zip")
                    ? fileName.substring(0, fileName.length() - 4)
                    : (fileName.toLowerCase(Locale.ROOT).endsWith(".jdtv")
                        ? fileName.substring(0, fileName.length() - 5) : fileName);
            rootName = rootName.replaceAll("[^A-Za-z0-9_\u4e00-\u9fa5-]", "_");
            if (rootName.isEmpty()) rootName = "skinzip";
            final String skinName = rootName;
            final int[] written = {0};
            try {
                java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(
                        new java.io.ByteArrayInputStream(zipBytes));
                java.util.zip.ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    if (ze.isDirectory()) { zis.closeEntry(); continue; }
                    String en = ze.getName().replace('\\', '/');
                    String rel = en.contains("/") ? en.substring(en.lastIndexOf('/') + 1) : en;
                    if (rel.isEmpty() || rel.equals(".")) { zis.closeEntry(); continue; }
                    rel = rel.replaceAll("[^A-Za-z0-9_.\u4e00-\u9fa5-]", "_");
                    byte[] data = readAll(zis, 40_000_000);
                    writeSkinFile(skinName, rel, data);
                    written[0]++;
                    zis.closeEntry();
                }
                zis.close();
            } catch (Exception e) {
                ui.post(() -> status.setText("解压失败：" + e.getMessage())); return;
            }
            ui.post(() -> {
                Toast.makeText(this, "皮肤导入完成：" + skinName + "（" + written[0] + " 个文件），正在重载…", Toast.LENGTH_LONG).show();
                recreate();
            });
        });
    }

    /** 读取 zip 到内存→解压到曲库 skin/<name>/；只支持本地/SAF 源，SMB 源提示用管理工具导入。 */
    private void importSkinZip(Uri uri) {
        status.setText("正在读取皮肤压缩包…");
        work.execute(() -> {
            byte[] zipBytes = null;
            String fileName = "skin.zip";
            try {
                Cursor c = getContentResolver().query(uri, null, null, null, null);
                if (c != null) {
                    try { if (c.moveToNext()) {
                        int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        if (ni >= 0 && c.getString(ni) != null) fileName = c.getString(ni);
                    } } finally { c.close(); }
                }
                java.io.InputStream is = getContentResolver().openInputStream(uri);
                try { zipBytes = readAll(is, 60_000_000); } finally { if (is != null) is.close(); }
            } catch (Exception e) {
                ui.post(() -> status.setText("读取失败：" + e.getMessage()));
                return;
            }
            if (zipBytes == null || zipBytes.length == 0) {
                ui.post(() -> status.setText("压缩包为空或过大")); return;
            }
            // 根名：zip 文件名去掉 .zip，经过安全清洗
            String rootName = fileName.toLowerCase(Locale.ROOT).endsWith(".zip")
                    ? fileName.substring(0, fileName.length() - 4) : fileName;
            rootName = rootName.replaceAll("[^A-Za-z0-9_\\u4e00-\\u9fa5-]", "_");
            if (rootName.isEmpty()) rootName = "skinzip";
            final String skinName = rootName;
            final int[] written = {0};
            try {
                java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(
                        new java.io.ByteArrayInputStream(zipBytes));
                java.util.zip.ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    if (ze.isDirectory()) { zis.closeEntry(); continue; }
                    String en = ze.getName().replace('\\', '/');
                    // 去掉 zip 内可能的顶层文件夹，保证 skin.json 直接落在 skin/<name>/ 下
                    String rel = en.contains("/") ? en.substring(en.lastIndexOf('/') + 1) : en;
                    if (rel.isEmpty() || rel.equals(".")) { zis.closeEntry(); continue; }
                    rel = rel.replaceAll("[^A-Za-z0-9_.\\u4e00-\\u9fa5-]", "_");
                    byte[] data = readAll(zis, 40_000_000);
                    writeSkinFile(skinName, rel, data);
                    written[0]++;
                    zis.closeEntry();
                }
                zis.close();
            } catch (Exception e) {
                ui.post(() -> status.setText("解压失败：" + e.getMessage())); return;
            }
            ui.post(() -> {
                Toast.makeText(this, "皮肤导入完成：" + skinName + "（" + written[0] + " 个文件），正在重载…", Toast.LENGTH_LONG).show();
                recreate();
            });
        });
    }

    /** 把一个皮肤文件写进当前曲库的 skin/<name>/<rel>。本地 File / SAF 源可用；SMB 抛异常提示。 */
    private void writeSkinFile(String name, String rel, byte[] data) throws Exception {
        if (localRoot != null) {
            File dir = new File(localRoot, "skin/" + name);
            if (!dir.isDirectory()) dir.mkdirs();
            java.io.FileOutputStream fo = new java.io.FileOutputStream(new File(dir, rel));
            try { fo.write(data); } finally { fo.close(); }
            return;
        }
        if (themeTreeUri != null) {
            // SAF：在 skin 树里找/建 name 目录，再建文件
            Uri skinUri = findLocalUri(themeTreeUri, "skin");
            if (skinUri == null) throw new Exception("找不到 skin 目录");
            Uri nameUri = ensureDoc(skinUri, name, true);
            Uri fileUri = ensureDoc(nameUri, rel, false);
            java.io.OutputStream os = getContentResolver().openOutputStream(fileUri);
            try { os.write(data); } finally { if (os != null) os.close(); }
            return;
        }
        throw new Exception("当前曲库来源不支持写入皮肤，请用本地文件夹/移动存储源后再导入");
    }

    /** SAF：在父目录下找同名子项，存在返回，不存在按目录/文件创建。 */
    private Uri ensureDoc(Uri parent, String displayName, boolean dir) throws Exception {
        String id = DocumentsContract.getDocumentId(parent);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(themeTreeUri, id);
        try (Cursor c = getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null) while (c.moveToNext()) {
                if (displayName.equals(c.getString(1)))
                    return DocumentsContract.buildDocumentUriUsingTree(themeTreeUri, c.getString(0));
            }
        }
        String mime = dir ? DocumentsContract.Document.MIME_TYPE_DIR : "application/octet-stream";
        return DocumentsContract.createDocument(getContentResolver(), parent, mime, displayName);
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == PICK_SKIN_ZIP) {
            if (result == RESULT_OK && data != null && data.getData() != null)
                importSkinZip(data.getData());
            return;
        }
        if (req != PICK_FOLDER || result != RESULT_OK || data == null) return;
        Uri tree = data.getData();
        if (tree == null) return;
        try { getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (SecurityException ignored) {}
        listLocal(tree);
    }

    /** SAF 递归收集：按 document id 下钻子目录，byName 供侧载匹配，pkgs 收集歌曲包。 */
    private void collectLocal(Uri tree, String docId, HashMap<String, Uri> byName,
                              ArrayList<Uri> pkgs, int depth, String dirPath) {
        if (depth > 8) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        try (Cursor c = getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                if (id == null || name == null) continue;
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                byName.put(name, docUri);
                String ln = name.toLowerCase(Locale.ROOT);
                // 支持 skin/bgm.mp3 和 skin/主题名/bgm.mp3（用相对根路径判断）
                String here = dirPath.isEmpty() ? name : dirPath + "/" + name;
                if (bgmUri == null && ln.equals("bgm.mp3") && isBgmPath(here))
                    { bgmUri = docUri; Log.i(TAG, "BGM FOUND (LOCAL): " + here); }
                if (ln.endsWith(".mp4") || ln.endsWith(".mkv") || ln.endsWith(".webm"))
                    Log.i(TAG, "DIR MEDIA: " + name);
                if (mime != null && mime.equals(DocumentsContract.Document.MIME_TYPE_DIR))
                    collectLocal(tree, id, byName, pkgs, depth + 1, here);
                else if (isPackage(name)) pkgs.add(docUri);
            }
        } catch (Exception ignored) {}
    }

    private void listLocal(Uri tree) {
        atHome = false;
        bgmSmb = null; bgmUri = null;
        loadingScreen();
        work.execute(() -> {
            try {
                currentTreeUri = tree;
                localNameCache = null;
                loadThemeSync(null, tree);
                applyLaunchCover(null, tree); // 主题决定是否叠加全屏启动大图
                String themeBgm = "skin/" + SkinTheme.currentName(this) + "/" + theme.bgmFile;
                Uri tbu = findLocalUri(tree, themeBgm);
                if (tbu != null) bgmUri = tbu;

                ArrayList<SongRef> refs = new ArrayList<>();
                HashMap<String, Uri> byName = new HashMap<>();
                ArrayList<Uri> pkgs = new ArrayList<>();
                collectLocal(tree, DocumentsContract.getTreeDocumentId(tree), byName, pkgs, 0, "");

                // 优先走启动索引（本地 list/song_index.json）
                JSONObject idx = readIndexLocal(tree, byName);
                if (idx != null) {
                    loadVersionNamesLocal(byName);
                    refs.addAll(refsFromIndex(idx, null, tree, null, byName));
                    if (bgmUri == null) {
                        String bgmRel = idx.optString("bgm", "");
                        if (!bgmRel.isEmpty()) {
                            String[] pp = bgmRel.split("/");
                            bgmUri = byName.get(pp[pp.length - 1]);
                        }
                    }
                    afterLaunch(() -> {
                        showSongs(refs, "本地文件夹（索引）", true); // 打开 APP 即按开关随机排序
                        loadThemeGifAsync(null, tree);
                    });
                    return;
                }

                for (Uri pkgUri : pkgs) {
                    String name = pkgUri.getLastPathSegment();
                    if (name == null) continue;
                    if (!isPackage(name)) continue;
                    boolean jdtv = name.toLowerCase(Locale.ROOT).endsWith(".jdtv");
                    ArrayList<String> dirs = new ArrayList<>();
                    try (Ipk probe = new Ipk(new UriSources.Reader(this, pkgUri))) {
                        dirs.addAll(probe.songDirs());
                    } catch (Exception ignored) {}
                    if (dirs.isEmpty()) dirs.add("");
                    for (String dir : dirs) {
                        String label = dirs.size() == 1 ? name : name + " · " + shortMap(dir);
                        Uri sideUri = null;
                        if (!jdtv) { // jdtv 内置 H.264，无需侧载
                            for (String cand : sidecarCandidates(name, dir)) {
                                Uri hit = byName.get(cand);
                                if (hit != null) { sideUri = hit; Log.i(TAG, "SIDECAR HIT: " + name + " -> " + cand); break; }
                            }
                        }
                        refs.add(new SongRef(label, null, pkgUri, null, sideUri,
                                dir.isEmpty() ? null : dir, jdtv));
                    }
                }
                Collections.sort(refs, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name));
                afterLaunch(() -> {
                    showSongs(refs, "本地文件夹", true); // 打开 APP 即按开关随机排序
                    loadThemeGifAsync(null, tree);
                });
            } catch (Exception e) { error("读取目录失败", e); }
        });
    }

    private boolean menuVisible;
    private MenuBeat menuBeat;
    private SongRef previousMenuSong;
    private int menuFailures;
    private static final float MENU_VOLUME = .32f;

    private void setMenuMusic(boolean enabled) {
        menuVisible = enabled;
        if (!enabled) {
            stopBgm();
            menuFailures = 0;
        } else {
            ensureBgm();
        }
    }

    private void loadMenuSong(SongRef ref, int token) {
        File local = null;
        try {
            LegacyLibrary.Asset audio;
            JSONObject track;
            try (Ipk ipk = open(ref)) {
                if (ref.legacy != null) {
                    LegacyLibrary.Music music = ref.legacy.music(ipk);
                    audio = music.audio;
                    track = music.structure;
                } else {
                    audio = new LegacyLibrary.Asset(null, entry(ipk, ref, ".ogg"));
                    track = json(ipk, ref, "musictrack.tpl.ckd").getJSONArray("COMPONENTS")
                            .getJSONObject(0).getJSONObject("trackData").getJSONObject("structure");
                }
            }
            MenuBeat beats = new MenuBeat(track.getJSONArray("markers"));
            if (token != bgmGeneration) return;
            local = File.createTempFile("menu_", ".ogg", getCacheDir());
            try (MediaDataSource input = source(ref, audio, false);
                 FileOutputStream out = new FileOutputStream(local)) {
                long size = input.getSize();
                if (size <= 0 || size > 64000000) throw new IOException("菜单音轨长度异常");
                NxOpus.Reader reader = (pos, buf, offset, len) -> {
                    if (token != bgmGeneration) throw new IOException("已离开菜单");
                    return input.readAt(pos, buf, offset, len);
                };
                if (NxOpus.isNx(reader)) {
                    NxOpus.remux(reader, size, out);
                } else {
                    byte[] buf = new byte[65536];
                    for (long pos = 0; pos < size;) {
                        int n = reader.read(pos, buf, 0, (int) Math.min(size - pos, buf.length));
                        if (n <= 0) throw new IOException("菜单音轨不完整");
                        out.write(buf, 0, n);
                        pos += n;
                    }
                }
            }
            File ready = local;
            ui.post(() -> {
                if (token != bgmGeneration) {
                    deleteTemp(ready);
                    return;
                }
                bgmStarting = false;
                bgmTempFile = ready;
                try {
                    AudioHandle handle = prepareExoAudio(ready);
                    bgmPlayer = handle;
                    menuBeat = beats;
                    updateHomeMusic();
                    handle.setOnEnd(() -> ui.post(() -> nextMenuSong(token, false)));
                    handle.setOnError(() -> ui.post(() -> nextMenuSong(token, true)));
                    handle.setVolume(0f);
                    bgmCurVol = 0f;
                    if (!backgrounded) fadeBgm(MENU_VOLUME, 750, false);
                } catch (Exception failure) {
                    nextMenuSong(token, true);
                }
            });
        } catch (Exception failure) {
            deleteTemp(local);
            if (token == bgmGeneration) {
                Log.w(TAG, "无法读取菜单音轨", failure);
                ui.post(() -> nextMenuSong(token, true));
            }
        }
    }

    private void nextMenuSong(int token, boolean failed) {
        if (token != bgmGeneration) return;
        menuFailures = failed ? menuFailures + 1 : 0;
        stopBgm();
        ensureBgm();
    }

    private double clubBeat() {
        if (bgmPlayer != null) {
            int pos = bgmPlayer.getCurrentPosition();
            if (menuBeat != null) return menuBeat.at(pos);
            return pos * theme.bpm / 60000.0;
        }
        return SystemClock.uptimeMillis() % 8000 / 500.0;
    }

    private void ensureBgm() {
        if (!menuVisible || !bgmOn() || backgrounded || isFinishing() || isDestroyed()) return;
        if (bgmPlayer != null) {
            // 播放页暂停时保持 30% 音量，别被通用逻辑拉回 100%。
            if (bgmPlayingOnPause) {
                if (!bgmPlayer.isPlaying()) fadeBgm(0.3f, 300, false);
                return;
            }
            // 点歌准备/播放期间绝不能在这里恢复 BGM（onResume 等路径会调用本方法）。
            if (songLoading || active) return;
            if (bgmPausedByPlayback) resumeBgm(); // 从播放返回：淡入恢复
            else { try { if (!bgmPlayer.isPlaying()) bgmPlayer.start(); } catch (Exception ignored) {} }
            return;
        }
        if (bgmStarting) return;
        ArrayList<SongRef> library = allRefs != null && !allRefs.isEmpty() ? allRefs : currentRefs;
        if (menuFailures < 4 && library != null && !library.isEmpty()) {
            int index = new Random().nextInt(library.size());
            if (library.size() > 1 && library.get(index) == previousMenuSong)
                index = (index + 1) % library.size();
            SongRef pick = library.get(index);
            previousMenuSong = pick;
            bgmStarting = true;
            int token = ++bgmGeneration;
            work.execute(() -> loadMenuSong(pick, token));
            return;
        }
        final SmbFile smb = bgmSmb;
        final Uri uri = bgmUri;
        final File bgf = bgmFile;
        if (smb == null && uri == null && bgf == null) return;
        bgmStarting = true;
        final int token = ++bgmGeneration;
        work.execute(() -> {
            MediaDataSource ds = null;
            MediaPlayer mp = null;
            File[] bgmTmp = new File[1];
            try {
                ds = smb != null ? new SmbMediaSource(smb)
                        : (bgf != null ? new FileMediaSource(bgf) : new UriSources.Media(this, uri));
                // 峰米等 Amlogic 设备的系统 MediaPlayer 被换成 FMPlayer(libVLC)：
                // MediaDataSource 不支持、本地文件 prepare 也失败（假成功），只能走 ExoPlayer。
                // 支持 MediaDataSource 的设备直接读取音频。
                final boolean useExo = useExoAudio();
                if (useExo) {
                    File bgmLocal = cacheAudioToLocalFile(ds, ".mp3");
                    bgmTmp[0] = bgmLocal;
                    Log.i(TAG, "BGM cached for ExoPlayer size=" + bgmLocal.length());
                } else {
                    mp = new MediaPlayer();
                    try {
                        mp.setDataSource(ds);
                        mp.prepare();
                    } catch (Exception direct) {
                        Log.w(TAG, "BGM MediaDataSource failed, fallback to cached .mp3", direct);
                        mp.release();
                        mp = new MediaPlayer();
                        File bgmLocal = cacheAudioToLocalFile(ds, ".mp3");
                        bgmTmp[0] = bgmLocal;
                        mp.setDataSource(bgmLocal.getAbsolutePath());
                        mp.prepare();
                        Log.i(TAG, "BGM fallback OK via cached .mp3 size=" + bgmLocal.length());
                    }
                    mp.setLooping(true);
                }
                final MediaDataSource fds = ds;
                final MediaPlayer fmp = mp;
                final File ftmp = bgmTmp[0];
                final boolean fexo = useExo;
                ui.post(() -> {
                    if (token != bgmGeneration) {
                        if (fmp != null) fmp.release();
                        closeQuietly(fds);
                        if (ftmp != null) try { ftmp.delete(); } catch (Exception ignored) {}
                        return;
                    }
                    bgmStarting = false;
                    AudioHandle handle;
                    if (fexo) {
                        // ExoPlayer 必须在主线程创建；不抢音频焦点（峰米焦点被系统占用）
                        ExoPlayer exo = new ExoPlayer.Builder(MainActivity.this).build();
                        DataSource.Factory factory = new DefaultDataSource.Factory(MainActivity.this);
                        MediaSource src = new ProgressiveMediaSource.Factory(factory)
                                .createMediaSource(MediaItem.fromUri(Uri.fromFile(ftmp)));
                        exo.setMediaSource(src);
                        exo.setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false);
                        exo.setRepeatMode(Player.REPEAT_MODE_ALL);
                        exo.prepare();
                        handle = new ExoAudio(exo);
                        Log.i(TAG, "BGM via ExoPlayer (system MediaPlayer unsupported)");
                    } else {
                        handle = new MpAudio(fmp);
                    }
                    bgmPlayer = handle;
                    bgmTempFile = ftmp;
                    bgmSource = fds;
                    if (backgrounded) return;
                    if (bgmPlayingOnPause) {
                        bgmCurVol = 0.3f;
                        try { handle.setVolume(0.3f); handle.start(); } catch (Exception ignored) {}
                        Log.i(TAG, "BGM ready at 30% while playback paused");
                    } else if (bgmPausedByPlayback) {
                        bgmCurVol = 0f;
                        try { handle.setVolume(0f); } catch (Exception ignored) {}
                        Log.i(TAG, "BGM ready but suppressed for playback");
                    } else if (bgmDuckedByPreview) {
                        // BGM 异步加载期间预览已起播，加载完不能突然响起盖过预览；保持静音等离开时恢复。
                        bgmCurVol = 0f;
                        try { handle.setVolume(0f); handle.start(); } catch (Exception ignored) {}
                        Log.i(TAG, "BGM ready but ducked for song preview");
                    } else {
                        bgmCurVol = MENU_VOLUME;
                        try { handle.setVolume(MENU_VOLUME); handle.start(); } catch (Exception ignored) {}
                        Log.i(TAG, "BGM started");
                    }
                });
            } catch (Exception e) {
                ui.post(() -> { if (token == bgmGeneration) bgmStarting = false; });
                if (mp != null) try { mp.release(); } catch (Exception ignored) {}
                if (bgmTmp[0] != null) try { bgmTmp[0].delete(); } catch (Exception ignored) {}
                closeQuietly(ds);
                Log.i(TAG, "BGM unavailable: " + e.getMessage());
            }
        });
    }

    /** BGM 音量渐变：to=1 淡入（先 start），to=0 淡出（结束 pause）。duration 毫秒。 */
    private void fadeBgm(final float to, final int duration, final boolean pauseWhenDone) {
        if (bgmFadeTask != null) bgmFadeHandler.removeCallbacks(bgmFadeTask);
        final AudioHandle mp = bgmPlayer;
        if (mp == null) return;
        if (to > 0f && (!menuVisible || backgrounded)) return;
        if (to > 0f) { try { if (!mp.isPlaying()) mp.start(); } catch (Exception ignored) {} }
        final long start = System.currentTimeMillis();
        final float from = bgmCurVol;
        bgmFadeTask = new Runnable() {
            public void run() {
                if (bgmPlayer != mp) return; // BGM 已被更换，停止渐变
                float t = Math.min(1f, (System.currentTimeMillis() - start) / (float) duration);
                float v = from + (Math.min(to, MENU_VOLUME) - from) * t;
                bgmCurVol = v;
                try { mp.setVolume(v); } catch (Exception ignored) {}
                if (t < 1f) {
                    bgmFadeHandler.postDelayed(this, 30);
                } else if (pauseWhenDone) {
                    try { if (mp.isPlaying()) mp.pause(); } catch (Exception ignored) {}
                }
            }
        };
        bgmFadeHandler.post(bgmFadeTask);
    }

    /**
     * 进入播放画面 1 秒后把 BGM 淡出（准备页期间仍正常播放）。
     * 不释放、不回到开头；标记“播放占用”，返回列表时可淡入恢复。
     */
    private void fadeOutBgmForPlayback() {
        // 先标记再判断：BGM 可能还在异步 prepare，bgmPlayer 此刻还是 null。
        // 这个标记会让 ensureBgm 的异步回调加载完也保持静音。
        bgmPausedByPlayback = true;
        if (bgmPlayer == null) return;
        fadeBgm(0f, 1000, true); // 淡出时长统一 1 秒
    }

    /** 进入播放页后延迟 1 秒再淡出 BGM；期间若退出播放则取消。 */
    private final Runnable bgmFadeOutAfterEnter = new Runnable() {
        public void run() {
            if (!active) return; // 1 秒内已经退出播放，不必再淡出
            fadeOutBgmForPlayback();
        }
    };

    private void stopBgm() {
        menuBeat = null;
        updateHomeMusic();
        bgmGeneration++; // 让在途 startBgm 回调失效
        bgmStarting = false;
        if (bgmFadeTask != null) { bgmFadeHandler.removeCallbacks(bgmFadeTask); bgmFadeTask = null; }
        bgmCurVol = 1f;
        bgmPausedByPlayback = false;
        bgmPlayingOnPause = false;
        bgmDuckedByPreview = false;
        if (bgmPlayer != null) {
            try { if (bgmPlayer.isPlaying()) bgmPlayer.stop(); } catch (Exception ignored) {}
            bgmPlayer.release();
            bgmPlayer = null;
        }
        if (bgmTempFile != null) {
            try { bgmTempFile.delete(); } catch (Exception ignored) {}
            bgmTempFile = null;
        }
        closeQuietly(bgmSource);
        bgmSource = null;
    }

    private void resumeBgm() {
        if (!menuVisible || backgrounded) return;
        if (bgmPlayer != null && bgmOn() && bgmPausedByPlayback) {
            bgmPausedByPlayback = false;
            fadeBgm(1f, 900, false); // 返回列表：淡入背景音乐
        } else if (bgmPlayer != null && bgmOn()) {
            try { if (!bgmPlayer.isPlaying()) bgmPlayer.start(); } catch (Exception ignored) {}
        }
    }

    /** 收藏键：索引曲优先用 uid；普通曲用 id/路径/舞谱拼稳定键。 */
    private String favoriteKey(SongRef r) {
        if (r == null) return null;
        if (r.legacy != null) return adminKey(r);
        if (r.idxUid != null && !r.idxUid.isEmpty()) return r.idxUid;
        String id = r.idxId != null ? r.idxId : "";
        String map = r.mapDir != null ? r.mapDir : "";
        String p = r.smb != null ? r.smb.getPath() : (r.uri != null ? r.uri.toString() : r.name);
        return id + "|" + map + "|" + p;
    }

    private boolean isFavorite(SongRef r) {
        String k = favoriteKey(r);
        return k != null && favoriteKeys.contains(k);
    }

    private void loadFavorites() {
        try {
            java.util.Set<String> saved = getSharedPreferences(PREF_FAVORITES, MODE_PRIVATE)
                    .getStringSet(KEY_FAVORITES, new HashSet<String>());
            favoriteKeys.clear();
            if (saved != null) favoriteKeys.addAll(saved);
            // 收藏时刻：老数据没有时间戳，回退按曲库原序（时间=0）。
            favoriteTimes.clear();
            java.util.Map<String, ?> all = getSharedPreferences(PREF_FAV_TIMES, MODE_PRIVATE).getAll();
            if (all != null) for (java.util.Map.Entry<String, ?> e : all.entrySet()) {
                if (e.getValue() instanceof Long) favoriteTimes.put(e.getKey(), (Long) e.getValue());
            }
        } catch (Exception ignored) {}
    }

    private void saveFavorites() {
        try {
            getSharedPreferences(PREF_FAVORITES, MODE_PRIVATE).edit()
                    .putStringSet(KEY_FAVORITES, new HashSet<String>(favoriteKeys)).apply();
            SharedPreferences.Editor te = getSharedPreferences(PREF_FAV_TIMES, MODE_PRIVATE).edit();
            for (java.util.Map.Entry<String, Long> e : favoriteTimes.entrySet()) te.putLong(e.getKey(), e.getValue());
            te.apply();
        } catch (Exception ignored) {}
    }

    /** 读取某首歌本地记录的最高分（0=从未玩过）。 */
    private int getSongScore(SongRef r) {
        String k = favoriteKey(r);
        if (k == null) return 0;
        try { return getSharedPreferences(PREF_SCORES, MODE_PRIVATE).getInt(k, 0); }
        catch (Exception e) { return 0; }
    }

    /** 结算保存分数：①只保留历史最高分+其生成时间；②每局追加一条历史(分数+时间戳)供网络提交/排名。 */
    private void saveSongScore(SongRef r, int score) {
        String k = favoriteKey(r);
        if (k == null) return;
        long now = System.currentTimeMillis();
        try {
            SharedPreferences sp = getSharedPreferences(PREF_SCORES, MODE_PRIVATE);
            if (score > sp.getInt(k, 0)) {
                sp.edit().putInt(k, score).apply();
                getSharedPreferences(PREF_SCORE_META, MODE_PRIVATE).edit().putLong(k, now).apply();
            }
        } catch (Exception ignored) {}
        appendScoreHistory(k, score, now);
    }

    /** 追加一条分数历史(分数+时间戳)，保留最近 MAX_SCORE_RECORDS 条。 */
    private void appendScoreHistory(String key, int score, long ts) {
        try {
            SharedPreferences sp = getSharedPreferences(PREF_SCORE_HISTORY, MODE_PRIVATE);
            org.json.JSONArray arr = new org.json.JSONArray(sp.getString(key, "[]"));
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("score", score);
            o.put("ts", ts);
            arr.put(o);
            while (arr.length() > MAX_SCORE_RECORDS) arr.remove(0);
            sp.edit().putString(key, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    // ==================== 运动记录（时长 + 卡路里估算 + 历史统计） ====================
    /** 体重 kg，缺省 60。用于卡路里估算。 */
    private int workoutWeightKg() {
        try { return getSharedPreferences(PREF_WORKOUT, MODE_PRIVATE).getInt(KEY_WORKOUT_WEIGHT, 60); }
        catch (Exception e) { return 60; }
    }

    private void recordWorkout(long durMs, int score, String song, int avgHr, int maxHr,
                               String player, int weightKg, String cardId) {
        if (durMs < 1000L) return; // 太短（如误触立即返回）不计
        try {
            int kg = weightKg > 0 ? weightKg : workoutWeightKg();
            // 按身高/体重/年龄/性别+心率算（档案全参数）；缺档案退化为体重法。
            PlayerCard card = findCard(cardId);
            int kcal = (card != null) ? calcWorkoutKcal(card, avgHr, durMs)
                    : Math.round(WORKOUT_MET * kg * (durMs / 3_600_000f));
            SharedPreferences sp = getSharedPreferences(PREF_WORKOUT, MODE_PRIVATE);
            org.json.JSONArray arr = new org.json.JSONArray(sp.getString(KEY_WORKOUT_HISTORY, "[]"));
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("ts", System.currentTimeMillis());
            o.put("durMs", durMs);
            o.put("kcal", kcal);
            o.put("score", score);
            o.put("song", song == null ? "" : song);
            if (playingRef != null) o.put("songId", playingRef.idxId);
            o.put("player", player == null ? "" : player);
            o.put("cardId", cardId == null ? "" : cardId); // 归属玩家档案 id（老记录无此字段，按 player 名兜底）
            o.put("weightKg", kg);
            o.put("avgHr", avgHr);
            o.put("maxHr", maxHr);
            arr.put(o);
            while (arr.length() > MAX_WORKOUT_RECORDS) arr.remove(0);
            sp.edit().putString(KEY_WORKOUT_HISTORY, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** 读取全部运动记录 JSONArray（旧→新）。 */
    private org.json.JSONArray getWorkoutHistory() {
        try { return new org.json.JSONArray(getSharedPreferences(PREF_WORKOUT, MODE_PRIVATE).getString(KEY_WORKOUT_HISTORY, "[]")); }
        catch (Exception e) { return new org.json.JSONArray(); }
    }

    /** 首页统计：今日/昨日/本周(周一~周日)/本月/累计，每组 {局数,毫秒,千卡}，共 15 项。 */
    private long[] workoutStatsHome(org.json.JSONArray arr) {
        long[] r = new long[15];
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0); cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0);
        cal.setFirstDayOfWeek(java.util.Calendar.MONDAY);
        long dayStart = cal.getTimeInMillis();
        long yesterdayStart = dayStart - 24L * 3600 * 1000;
        // 本周一起点：从周日(1)回推6天，周一(2)回推0天
        int dow = cal.get(java.util.Calendar.DAY_OF_WEEK);
        int back = (dow == java.util.Calendar.SUNDAY) ? 6 : (dow - java.util.Calendar.MONDAY);
        long weekStart = dayStart - back * 24L * 3600 * 1000;
        java.util.Calendar mc = java.util.Calendar.getInstance();
        mc.set(java.util.Calendar.DAY_OF_MONTH, 1);
        mc.set(java.util.Calendar.HOUR_OF_DAY, 0); mc.set(java.util.Calendar.MINUTE, 0);
        mc.set(java.util.Calendar.SECOND, 0); mc.set(java.util.Calendar.MILLISECOND, 0);
        long monthStart = mc.getTimeInMillis();
        for (int i = 0; i < arr.length(); i++) {
            try {
                org.json.JSONObject o = arr.getJSONObject(i);
                long ts = o.optLong("ts"), dur = o.optLong("durMs"), kcal = o.optLong("kcal");
                r[12]++; r[13] += dur; r[14] += kcal;                              // 累计
                if (ts >= dayStart)      { r[0]++; r[1] += dur; r[2] += kcal; }     // 今日
                if (ts >= yesterdayStart && ts < dayStart) { r[3]++; r[4] += dur; r[5] += kcal; } // 昨日
                if (ts >= weekStart)     { r[6]++; r[7] += dur; r[8] += kcal; }     // 本周
                if (ts >= monthStart)    { r[9]++; r[10] += dur; r[11] += kcal; }   // 本月
            } catch (Exception ignored) {}
        }
        return r;
    }

    /** 毫秒转「X分YY秒」/「X小时Y分ZZ秒」（首页统计显示「运动时长 1分23秒」）。 */
    private static String workoutDurationText(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long sec = totalSec % 60L;
        String ss = String.format(java.util.Locale.getDefault(), "%02d", sec);
        if (h > 0) return h + "小时" + m + "分" + ss + "秒";
        return m + "分" + ss + "秒";
    }

    /** 每首歌曲线：心率（红）+ 每首单局千卡（主题色），双 Y 轴、横轴为歌曲序号(第1首/第2首...)。
     *  每首歌一个点，跳几首歌就有几个点。无数据显示提示。 */
    private static final class TrendChartView extends View {
        private final float[][] hr, kcal;
        private final int textColor, mutedColor, accentColor, lineHr, lineKcal, gridColor;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        TrendChartView(android.content.Context c, float[][] hr, float[][] kcal,
                       int textColor, int mutedColor, int accentColor) {
            super(c);
            this.hr = hr; this.kcal = kcal;
            this.textColor = textColor; this.mutedColor = mutedColor; this.accentColor = accentColor;
            this.lineHr = 0xfff0524a;                       // 心率：红系，醒目
            this.lineKcal = accentColor;                     // 卡路里：主题高亮色
            this.gridColor = (mutedColor & 0x00ffffff) | 0x33000000; // 网格浅色
        }
        @Override protected void onMeasure(int wm, int hm) {
            int w = MeasureSpec.getSize(wm);
            setMeasuredDimension(w, dpStatic(getContext(), 190));
        }
        private static int dpStatic(android.content.Context c, int v) {
            return (int) (v * c.getResources().getDisplayMetrics().density);
        }
        private static void drawLine(Canvas c, Paint p, float x1, float y1, float x2, float y2, int color, float width) {
            p.setColor(color); p.setStrokeWidth(width); p.setStyle(Paint.Style.STROKE);
            c.drawLine(x1, y1, x2, y2, p);
        }
        private static void drawSeries(Canvas c, Paint p, float[][] pts, long tMin, long tMax,
                                       float vMax, float left, float top, float right, float bottom,
                                       int color) {
            if (pts == null || pts.length < 1) return;
            float span = Math.max(1L, tMax - tMin);
            p.setStyle(Paint.Style.FILL); p.setColor(color);
            float prevX = 0, prevY = 0;
            for (int i = 0; i < pts.length; i++) {
                float x = left + (float) ((pts[i][0] - tMin) / (double) span) * (right - left);
                float y = bottom - Math.min(1f, pts[i][1] / vMax) * (bottom - top);
                if (i > 0) drawLine(c, p, prevX, prevY, x, y, color, 3f);
                c.drawCircle(x, y, 4f, p);
                prevX = x; prevY = y;
            }
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth(), h = getHeight();
            float left = dpStatic(getContext(), 46), right = w - dpStatic(getContext(), 12);
            float top = dpStatic(getContext(), 30), bottom = h - dpStatic(getContext(), 28);
            p.setAntiAlias(true);
            // 标题 + 图例
            p.setStyle(Paint.Style.FILL);
            p.setTextSize(dpStatic(getContext(), 13)); p.setColor(textColor);
            p.setTextAlign(Paint.Align.LEFT);
            c.drawText("每首歌曲线", dpStatic(getContext(), 4), dpStatic(getContext(), 17), p);
            boolean hasHr = hr != null && hr.length > 0;
            // 当日无心率只显示卡路里图例/曲线，不画心率图例。
            float lx = right - dpStatic(getContext(), (hasHr ? 148 : 74));
            if (hasHr) {
                drawLine(c, p, lx, dpStatic(getContext(), 13), lx + dpStatic(getContext(), 16), dpStatic(getContext(), 13), lineHr, 3f);
                p.setColor(textColor); c.drawText("心率", lx + dpStatic(getContext(), 20), dpStatic(getContext(), 17), p);
                lx += dpStatic(getContext(), 74);
            }
            drawLine(c, p, lx, dpStatic(getContext(), 13), lx + dpStatic(getContext(), 16), dpStatic(getContext(), 13), lineKcal, 3f);
            p.setColor(textColor); c.drawText("千卡", lx + dpStatic(getContext(), 20), dpStatic(getContext(), 17), p);
            if (!hasHr && (kcal == null || kcal.length == 0)) {
                p.setColor(mutedColor); p.setTextSize(dpStatic(getContext(), 13));
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText("跳舞后自动生成每首歌曲线", w / 2f, (top + bottom) / 2f, p);
                return;
            }
            // 横轴范围：歌曲序号 1..N（取两条序列并集）
            long tMin = Long.MAX_VALUE, tMax = Long.MIN_VALUE;
            float hrMax = 0, kcalMax = 0;
            if (hr != null) for (float[] pt : hr) {
                tMin = Math.min(tMin, (long) pt[0]); tMax = Math.max(tMax, (long) pt[0]);
                hrMax = Math.max(hrMax, pt[1]);
            }
            if (kcal != null) for (float[] pt : kcal) {
                tMin = Math.min(tMin, (long) pt[0]); tMax = Math.max(tMax, (long) pt[0]);
                kcalMax = Math.max(kcalMax, pt[1]);
            }
            if (tMin > tMax) { tMin = 1; tMax = 2; }
            if (tMax - tMin < 1) { tMin = Math.max(1, tMin - 1); tMax = tMax + 1; } // 单点也居中可见
            hrMax = Math.max(100f, hrMax * 1.15f);
            kcalMax = Math.max(50f, kcalMax * 1.15f);
            // 网格 3 条横线
            for (int i = 0; i <= 3; i++) {
                float y = top + (bottom - top) * i / 3f;
                drawLine(c, p, left, y, right, y, gridColor, 1f);
            }
            // Y 轴刻度：左心率（仅当日有心率时画）、右千卡
            p.setTextSize(dpStatic(getContext(), 11));
            if (hasHr) {
                p.setTextAlign(Paint.Align.RIGHT); p.setColor(lineHr);
                c.drawText(String.valueOf(Math.round(hrMax)), left - dpStatic(getContext(), 4), top + dpStatic(getContext(), 4), p);
                c.drawText("0", left - dpStatic(getContext(), 4), bottom, p);
            }
            p.setTextAlign(Paint.Align.LEFT); p.setColor(lineKcal);
            c.drawText(String.valueOf(Math.round(kcalMax)), right + dpStatic(getContext(), 4), top + dpStatic(getContext(), 4), p);
            // X 轴起止：歌曲序号
            p.setColor(mutedColor); p.setTextAlign(Paint.Align.LEFT);
            c.drawText("第" + tMin + "首", left, h - dpStatic(getContext(), 8), p);
            p.setTextAlign(Paint.Align.RIGHT);
            c.drawText("第" + tMax + "首", right, h - dpStatic(getContext(), 8), p);
            drawSeries(c, p, kcal, tMin, tMax, kcalMax, left, top, right, bottom, lineKcal);
            drawSeries(c, p, hr, tMin, tMax, hrMax, left, top, right, bottom, lineHr);
        }
    }

    /** 取所有运动记录按 ymd(yyyy-MM-dd) 分组：返回 有记录的 ymd -> 该日记录列表。 */
    private java.util.LinkedHashMap<String, java.util.ArrayList<org.json.JSONObject>> workoutDaysFromHistory() {
        java.util.LinkedHashMap<String, java.util.ArrayList<org.json.JSONObject>> map = new java.util.LinkedHashMap<>();
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault());
        org.json.JSONArray arr = getWorkoutHistory();
        for (int i = 0; i < arr.length(); i++) {
            try {
                org.json.JSONObject o = arr.getJSONObject(i);
                long ts = o.optLong("ts", 0);
                if (ts <= 0) continue;
                String ymd = sdf.format(new java.util.Date(ts));
                if (!map.containsKey(ymd)) map.put(ymd, new java.util.ArrayList<>());
                map.get(ymd).add(o);
            } catch (Exception ignored) {}
        }
        return map;
    }

    /** 从某日记录列表生成曲线点：每首歌一个点，横轴为歌曲序号(1,2,3...)，
     *  kcal = 该首歌单局消耗（不累计），心率 = 该首歌 avgHr（<=0 不画）。返回 {hr点集, kcal点集}。 */
    private static float[][][] buildDayCurve(java.util.ArrayList<org.json.JSONObject> recs) {
        java.util.ArrayList<org.json.JSONObject> sorted = new java.util.ArrayList<>(recs);
        java.util.Collections.sort(sorted, (a, b) -> Long.compare(a.optLong("ts"), b.optLong("ts")));
        java.util.ArrayList<float[]> hr = new java.util.ArrayList<>(), kcal = new java.util.ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            org.json.JSONObject o = sorted.get(i);
            int idx = i + 1;                                   // 歌曲序号，从 1 开始
            kcal.add(new float[]{idx, o.optLong("kcal")});     // 单局千卡，不累计
            int avg = o.optInt("avgHr", 0);
            if (avg > 0) hr.add(new float[]{idx, avg});        // 该首歌心率
        }
        return new float[][][]{hr.toArray(new float[hr.size()][]), kcal.toArray(new float[kcal.size()][])};
    }

    /** 运动日历月视图：按月排布日期，有记录的日期高亮可点击，点进某日看当天曲线。 */
    private void workoutCalendarScreen() {
        inWorkoutSub = true;
        workoutCalDay = null;
        if (workoutCalMonth == null) workoutCalMonth = java.util.Calendar.getInstance();
        final java.util.LinkedHashMap<String, java.util.ArrayList<org.json.JSONObject>> dayMap = workoutDaysFromHistory();

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.cBg);
        root.setPadding(dp(28), dp(14), dp(28), dp(14));

        TextView title = text("运动日历", 22);
        title.setTextColor(theme.cText); title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2) {{ bottomMargin = dp(10); }});

        java.text.SimpleDateFormat ymSdf = new java.text.SimpleDateFormat("yyyy 年 MM 月", java.util.Locale.getDefault());
        final TextView ymLabel = text(ymSdf.format(workoutCalMonth.getTime()), 17);
        ymLabel.setTextColor(theme.cText);
        ymLabel.setGravity(Gravity.CENTER);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        Button prev = button("‹ 上月");
        Button next = button("下月 ›");
        bar.addView(prev, new LinearLayout.LayoutParams(dp(130), -1));
        bar.addView(ymLabel, new LinearLayout.LayoutParams(0, -1, 1f));
        bar.addView(next, new LinearLayout.LayoutParams(dp(130), -1));
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2) {{ bottomMargin = dp(8); }});

        // 星期表头
        String[] weeks = {"日", "一", "二", "三", "四", "五", "六"};
        LinearLayout weekRow = new LinearLayout(this);
        weekRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String wk : weeks) {
            TextView t = text(wk, 13); t.setTextColor(theme.cMuted); t.setGravity(Gravity.CENTER);
            weekRow.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(weekRow, new LinearLayout.LayoutParams(-1, -2) {{ bottomMargin = dp(4); }});

        // 日期网格：42 格（6行×7列），空格占位
        final java.util.Calendar cal = (java.util.Calendar) workoutCalMonth.clone();
        cal.set(java.util.Calendar.DAY_OF_MONTH, 1);
        int firstDow = cal.get(java.util.Calendar.DAY_OF_WEEK) - 1; // 0=周日
        int daysInMonth = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH);
        final java.text.SimpleDateFormat ymdSdf = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault());
        GridView grid = new GridView(this);
        grid.setNumColumns(7);
        grid.setVerticalSpacing(dp(4)); grid.setHorizontalSpacing(dp(4));
        grid.setGravity(Gravity.CENTER);
        final String[] cells = new String[42];
        for (int i = 0; i < 42; i++) {
            int day = i - firstDow + 1;
            cells[i] = (day >= 1 && day <= daysInMonth) ? String.valueOf(day) : "";
        }
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return cells.length; }
            @Override public Object getItem(int p) { return cells[p]; }
            @Override public long getItemId(int p) { return p; }
            @Override public View getView(int p, View conv, ViewGroup parent) {
                TextView t = conv instanceof TextView ? (TextView) conv : text("", 15);
                t.setGravity(Gravity.CENTER);
                String day = cells[p];
                String ymd = "";
                int d = 0;
                try { d = Integer.parseInt(day);
                    java.util.Calendar c2 = (java.util.Calendar) cal.clone();
                    c2.set(java.util.Calendar.DAY_OF_MONTH, d);
                    ymd = ymdSdf.format(c2.getTime());
                } catch (Exception ignored) {}
                boolean has = dayMap.containsKey(ymd);
                t.setText(day);
                if (day.isEmpty()) { t.setTextColor(theme.cMuted); t.setBackground(null); }
                else if (has) {
                    t.setTextColor(0xffffffff);
                    t.setBackgroundColor(theme.cAccent);       // 有记录：主题色高亮
                    t.setTypeface(null, android.graphics.Typeface.BOLD);
                } else { t.setTextColor(theme.cText); t.setBackground(null); }
                return t;
            }
        });
        grid.setOnItemClickListener((parent, v, p, id) -> {
            String day = cells[p];
            try {
                int d = Integer.parseInt(day);
                java.util.Calendar c2 = (java.util.Calendar) cal.clone();
                c2.set(java.util.Calendar.DAY_OF_MONTH, d);
                String ymd = ymdSdf.format(c2.getTime());
                if (dayMap.containsKey(ymd)) workoutCalendarDayScreen(ymd, dayMap.get(ymd));
                else Toast.makeText(this, "当日无运动记录", Toast.LENGTH_SHORT).show();
            } catch (Exception ignored) {}
        });
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1f));

        Button back = button("返回运动首页");
        root.addView(back, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = dp(6); }});
        prev.setOnClickListener(v -> { workoutCalMonth.add(java.util.Calendar.MONTH, -1); workoutCalendarScreen(); });
        next.setOnClickListener(v -> { workoutCalMonth.add(java.util.Calendar.MONTH, 1); workoutCalendarScreen(); });
        back.setOnClickListener(v -> backFromWorkoutSub());
        installScreen();
    }

    /** 运动日历某日详情：显示当日心率/累计千卡曲线，无心率只显示千卡曲线。 */
    private void workoutCalendarDayScreen(String ymd, java.util.ArrayList<org.json.JSONObject> recs) {
        inWorkoutSub = true;
        workoutCalDay = ymd;
        float[][][] curve = buildDayCurve(recs);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.cBg);
        root.setPadding(dp(28), dp(14), dp(28), dp(14));

        TextView title = text(ymd + " 运动详情", 20);
        title.setTextColor(theme.cText); title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2) {{ bottomMargin = dp(6); }});

        int totalKcal = 0; long totalDur = 0; int maxHr = 0;
        for (org.json.JSONObject o : recs) {
            totalKcal += o.optInt("kcal"); totalDur += o.optLong("durMs");
            maxHr = Math.max(maxHr, o.optInt("maxHr", 0));
        }
        TextView sum = text("共 " + recs.size() + " 次 · " + workoutDurationText(totalDur) + " · " + totalKcal + " 千卡"
                + (maxHr > 0 ? " · 最高心率 " + maxHr : ""), 15);
        sum.setTextColor(theme.cMuted);
        root.addView(sum, new LinearLayout.LayoutParams(-1, -2) {{ bottomMargin = dp(8); }});

        TrendChartView chart = new TrendChartView(this, curve[0], curve[1], theme.cText, theme.cMuted, theme.cAccent);
        root.addView(chart, new LinearLayout.LayoutParams(-1, -2) {{ bottomMargin = dp(10); }});

        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault());
        for (org.json.JSONObject o : recs) {
            try {
                String song = o.optString("song", "");
                if (song.length() > 12) song = song.substring(0, 12) + "…";
                String line = sdf.format(new java.util.Date(o.optLong("ts")))
                        + "  " + o.optString("player", "") + "  " + workoutDurationText(o.optLong("durMs"))
                        + "  " + o.optInt("kcal") + " 千卡  " + o.optInt("score") + " 分"
                        + (o.optInt("avgHr", 0) > 0 ? "  心率" + o.optInt("avgHr") : "")
                        + (song.isEmpty() ? "" : "  " + song);
                TextView row = text(line, 13); row.setTextColor(theme.cMuted);
                row.setPadding(0, dp(2), 0, dp(2));
                root.addView(row);
            } catch (Exception ignored) {}
        }

        Button back = button("返回日历");
        root.addView(back, new LinearLayout.LayoutParams(-1, -2) {{ topMargin = dp(10); }});
        back.setOnClickListener(v -> workoutCalendarScreen());
        installScreen();
    }

    private Bitmap stageArt, pugArt;
    private View playerMenu;
    private TextView nowPlaying;
    private int recentReturn = -1;

    private FrameLayout.LayoutParams homeBox(int x, int y, int width, int height) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width < 0 ? width : dp(width),
                height < 0 ? height : dp(height));
        lp.leftMargin = dp(x);
        lp.topMargin = dp(y);
        return lp;
    }

    private TextView homeLabel(String value, int size) {
        TextView v = text(value, size);
        v.setTextColor(theme.homeText);
        v.setTypeface(null, android.graphics.Typeface.BOLD);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setShadowLayer(dp(3), 0, dp(1), theme.blackColor);
        return v;
    }

    private Drawable homeAvatar(PlayerCard card, int size) {
        if (card != null && !"鬼鬼".equals(card.name) && !"蛋蛋".equals(card.name)) {
            Drawable original = tabAvatarDrawable(card.avatar, dp(size));
            if (original != null) return original;
        }
        Drawable avatar = getDrawable(card != null && "蛋蛋".equals(card.name)
                ? R.drawable.home_plaid : R.drawable.home_red);
        avatar.setBounds(0,0,dp(size),dp(size));
        return avatar;
    }

    private void updateHomeMusic() {
        if (nowPlaying == null) return;
        SongRef song = previousMenuSong;
        boolean playing = bgmPlayer != null && menuBeat != null && song != null;
        nowPlaying.setVisibility(playing ? View.VISIBLE : View.GONE);
        if (!playing) return;
        String name = song.idxTitle == null ? song.name : song.idxTitle;
        String artist = song.idxArtist;
        if (artist != null && artist.contains(" · ")) artist = artist.substring(artist.indexOf(" · ")+3);
        nowPlaying.setText("♫  正在播放    " + name + (artist == null || artist.isEmpty() ? "" : " · " + artist));
    }

    private void workoutHomeScreen() {
        stopPlayback();
        atHome = true;
        inWorkoutSub = inList = inListDetail = inSearch = inFavorites = false;
        if (findCard(homeSelectedCardId) == null) homeSelectedCardId = pickDefaultHomeCardId();
        pendingNavFocus = -1;
        root = new LinearLayout(this);
        root.setTag("workoutHome");
        FrameLayout stage = new FrameLayout(this);
        FrameLayout viewport = new FrameLayout(this) {
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed,l,t,r,b);
                stage.setPivotX(0);
                stage.setPivotY(0);
                stage.setScaleX((r-l)/(float)stage.getWidth());
                stage.setScaleY((b-t)/(float)stage.getHeight());
            }
        };
        viewport.addView(stage, homeBox(0,0,960,540));
        root.addView(viewport, new LinearLayout.LayoutParams(-1,-1));
        if (stageArt == null) {
            stageArt = BitmapFactory.decodeResource(getResources(), R.drawable.home_stage);
            pugArt = BitmapFactory.decodeResource(getResources(), R.drawable.home_pugs);
        }
        ImageView backdrop = new ImageView(this);
        backdrop.setScaleType(ImageView.ScaleType.FIT_XY);
        backdrop.setImageBitmap(stageArt);
        stage.addView(backdrop,homeBox(HomeStage.STAGE_OFFSET,0,977,540));
        stage.addView(new HomeStage(this, pugArt, theme, this::clubBeat));
        int nav = Math.max(0, homeReturnNavIdx);
        stage.addView(navBar(nav),homeBox(0,0,100,-1));
        PlayerCard current = findCard(homeSelectedCardId);
        TextView profile = homeLabel(current == null ? "玩家" : current.name,23);
        Drawable arrow = getDrawable(R.drawable.ic_player_expand).mutate();
        arrow.setBounds(0,0,dp(12),dp(8));
        arrow.setTint(theme.homeText);
        profile.setCompoundDrawables(homeAvatar(current,56),null,arrow,null);
        profile.setCompoundDrawablePadding(dp(8));
        profile.setMaxWidth(dp(238));
        profile.setId(View.generateViewId());
        profile.setFocusable(true);
        profile.setOnFocusChangeListener((v,on) -> {
            profile.setTextColor(on ? theme.homeCyan : theme.homeText);
            arrow.setTint(profile.getCurrentTextColor());
            profile.setShadowLayer(dp(on ? 6 : 2),0,0,on ? theme.clubViolet : theme.blackColor);
        });
        profile.setContentDescription(profile.getText() + "，切换玩家");
        LinearLayout playerRow = new LinearLayout(this);
        playerRow.setBaselineAligned(false);
        playerRow.setGravity(Gravity.CENTER_VERTICAL);
        stage.addView(playerRow, homeBox(128,20,410,66));
        playerRow.addView(profile, new LinearLayout.LayoutParams(-2,-1));
        homeFirstTab = profile;
        android.widget.TextClock time = new android.widget.TextClock(this);
        time.setFormat12Hour("HH:mm");
        time.setFormat24Hour("HH:mm");
        time.setTextColor(theme.homeText);
        time.setTextSize(18);
        time.setTypeface(null, android.graphics.Typeface.BOLD);
        time.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams clockLayout = new LinearLayout.LayoutParams(-2,-1);
        clockLayout.leftMargin = dp(18);
        playerRow.addView(time, clockLayout);

        org.json.JSONArray history = homeWorkoutHistory();
        String goalKey = "dailyGoal." + homeSelectedCardId;
        SharedPreferences prefs = getSharedPreferences(PREF_WORKOUT,MODE_PRIVATE);
        int goal = prefs.getInt(goalKey,100);
        HomeStage.Stats stats = new HomeStage.Stats(this,theme,history,workoutStatsHome(history),goal);
        stage.addView(stats);
        status = text("",14);
        nowPlaying = homeLabel("",14);
        nowPlaying.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        stage.addView(nowPlaying,homeBox(582,337,350,42));
        View recent = homeRecent(stage,history,profile);
        playerMenu = null;
        profile.setOnClickListener(v -> openHomePlayers(stage,profile,prefs,goalKey,goal));
        View focus = homeReturnNavIdx >= 0 ? navButtons[nav] : recentReturn >= 0 && recent != null ? recent : profile;
        homeReturnNavIdx = recentReturn = -1;
        installScreen(true);
        updateHomeMusic();
        focusNextFrame(focus);
    }

    private void openHomePlayers(FrameLayout stage, TextView profile, SharedPreferences prefs, String key, int goal) {
        if (playerMenu != null) return;
        ScrollView list = new ScrollView(this);
        playerMenu = list;
        LinearLayout items = new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        items.setBackground(songSurface(withAlpha(theme.cSide,0xfc),16));
        items.setPadding(dp(10),dp(10),dp(10),dp(10));
        list.addView(items);
        View selected = null;
        for (PlayerCard card : playerCards) {
            Button item = libraryButton(card.name,Color.TRANSPARENT);
            item.setCompoundDrawables(homeAvatar(card,36),null,null,null);
            item.setPadding(dp(8),0,dp(8),0);
            item.setSingleLine(true);
            items.addView(item,new LinearLayout.LayoutParams(-1,dp(50)));
            item.setOnClickListener(v -> {
                homeSelectedCardId = card.id;
                workoutHomeScreen();
            });
            if (card.id.equals(homeSelectedCardId)) selected = item;
        }
        Button target = libraryButton("每日目标  " + goal + " 千卡",theme.cCard);
        items.addView(target,new LinearLayout.LayoutParams(-1,dp(46)));
        target.setOnClickListener(v -> {
            items.removeAllViews();
            for (int value : new int[]{50,100,150,200,300,500}) {
                Button option = libraryButton(value + " 千卡", Color.TRANSPARENT);
                items.addView(option,new LinearLayout.LayoutParams(-1,dp(45)));
                option.setOnClickListener(button -> {
                    prefs.edit().putInt(key,value).apply();
                    workoutHomeScreen();
                });
                if (value == goal) option.requestFocus();
            }
        });
        stage.addView(list,homeBox(126,87,224,Math.min(375,Math.max(300,playerCards.size()*50+66))));
        list.getViewTreeObserver().addOnGlobalFocusChangeListener((old,next) -> {
            if (playerMenu == list && !list.hasFocus() && next != null) {
                list.post(() -> {
                    if (playerMenu == list && !list.hasFocus()) {
                        stage.removeView(list);
                        playerMenu = null;
                    }
                });
            }
        });
        (selected == null ? target : selected).requestFocus();
    }

    private View homeRecent(FrameLayout stage, org.json.JSONArray history, View profile) {
        ArrayList<SongRef> pool = allRefs != null ? allRefs : currentRefs;
        if (pool == null || pool.isEmpty()) return null;
        ArrayList<SongRef> refs = new ArrayList<>();
        ArrayList<Integer> scores = new ArrayList<>();
        for (int i=history.length()-1; i>=0 && refs.size()<10; i--) {
            JSONObject o = history.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("songId"), name = o.optString("song");
            for (SongRef ref : pool) {
                if (!id.isEmpty() ? id.equals(ref.idxId) : name.equals(ref.idxTitle) || name.equals(ref.name)) {
                    if (!refs.contains(ref)) {
                        refs.add(ref);
                        scores.add(o.optInt("score"));
                    }
                    break;
                }
            }
        }
        int n = refs.size();
        if (n > 0) stage.addView(homeLabel("最近游玩",22),homeBox(125,338,194,44));
        for (SongRef ref : pool) {
            if (refs.size()>=4) break;
            if (!refs.contains(ref)) refs.add(ref);
        }
        if (n == 3 && refs.size() > 3) nowPlaying.setLayoutParams(homeBox(246,338,384,42));
        if (n < refs.size() && n < 4)
            stage.addView(homeLabel("为你推荐",n==0 ? 22 : 18),homeBox(125+204*n,338,194,44));
        android.widget.HorizontalScrollView strip = new android.widget.HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setOverScrollMode(View.OVER_SCROLL_NEVER);
        strip.setFocusable(false);
        LinearLayout row = new LinearLayout(this);
        strip.addView(row);
        stage.addView(strip,homeBox(119,382,816,140));
        View target = null;
        for (int index=0; index<refs.size(); index++) {
            SongRef ref = refs.get(index);
            final int pos = index;
            FrameLayout tile = new FrameLayout(this);
            tile.setFocusable(true);
            tile.setId(View.generateViewId());
            tile.setNextFocusUpId(profile.getId());
            if (index==0) profile.setNextFocusDownId(tile.getId());
            ImageView art = new HomeStage.Cover(this);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(art, homeBox(0,0,204,124));
            android.graphics.drawable.GradientDrawable fade = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.TRANSPARENT,Color.TRANSPARENT, Color.TRANSPARENT,
                              withAlpha(theme.blackColor,0x88),withAlpha(theme.blackColor,0xdc)});
            art.setForeground(fade);
            String title = ref.idxTitle == null || ref.idxTitle.isEmpty() ? ref.name : ref.idxTitle;
            int translation = title.indexOf(" (");
            if (translation > 0 && Character.UnicodeBlock.of(title.charAt(0)) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS)
                title = title.substring(0,translation);
            tile.addView(homeLabel(title,17),homeBox(10,94,index<n ? 148 : 185,34));
            if (index<n) {
                TextView stars = homeLabel("★"+Math.min(5,starLevel(scores.get(index))),14);
                stars.setTextColor(theme.homeStar);
                tile.addView(stars,homeBox(164,94,40,34));
            }
            View underline = new View(this);
            underline.setBackground(songSurface(theme.homeCyan,2));
            underline.setVisibility(View.INVISIBLE);
            tile.addView(underline,homeBox(9,129,186,3));
            tile.setOnFocusChangeListener((v,on) -> {
                underline.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
                if (on) strip.smoothScrollTo(dp(204*Math.max(0,pos-2)),0);
            });
            tile.setOnClickListener(v -> {
                playReturnListGroup = null;
                playReturnSource = 4;
                playReturnPos = pos;
                fromQuickNav = false;
                atHome = false;
                selectScreen(ref);
            });
            row.addView(tile,new LinearLayout.LayoutParams(dp(204),dp(140)));
            Song song = new Song();
            song.ref = ref;
            requestIndexCover(song,art);
            if (target == null || index==recentReturn) target = tile;
        }
        return target;
    }

    /** 首页当前选中的玩家档案 id：始终精确到某个人；null 仅在没有任何玩家卡时出现。 */
    private String homeSelectedCardId = null;

    /** 默认选中最近一次运动记录对应的玩家；没有记录则退回第一张玩家卡。 */
    private String pickDefaultHomeCardId() {
        org.json.JSONArray hist = getWorkoutHistory();
        for (int i = hist.length() - 1; i >= 0; i--) {
            try {
                org.json.JSONObject o = hist.getJSONObject(i);
                String cid = o.optString("cardId", "");
                if (!cid.isEmpty() && findCard(cid) != null) return cid;
                String pn = o.optString("player", "");
                if (!pn.isEmpty()) {
                    for (PlayerCard c : playerCards) if (pn.equals(c.name)) return c.id;
                }
            } catch (Exception ignored) {}
        }
        return playerCards.isEmpty() ? null : playerCards.get(0).id;
    }

    private org.json.JSONArray homeWorkoutHistory() {
        org.json.JSONArray all = getWorkoutHistory();
        if (playerCards.isEmpty()) return all;
        PlayerCard card = findCard(homeSelectedCardId);
        if (card == null) {
            homeSelectedCardId = pickDefaultHomeCardId();
            card = findCard(homeSelectedCardId);
        }
        if (card == null) return all;
        org.json.JSONArray out = new org.json.JSONArray();
        for (int i = 0; i < all.length(); i++) {
            try {
                org.json.JSONObject o = all.getJSONObject(i);
                String cid = o.optString("cardId", "");
                String pname = o.optString("player", "");
                if (homeSelectedCardId.equals(cid) || (cid.isEmpty() && card.name.equals(pname))) out.put(o);
            } catch (Exception ignored) {}
        }
        return out;
    }

    /** 从运动记录子页返回：日历详情→日历月视图→运动首页；体重等子页回运动首页。 */
    private void backFromWorkoutSub() {
        if (workoutCalDay != null) { workoutCalendarScreen(); return; } // 详情→月视图
        workoutCalDay = null;
        workoutHomeScreen();
    }

    /** 切换收藏：暂停页收藏按钮与播放页左下角收藏按钮共用。 */
    private void toggleFavoriteRef(SongRef ref) {
        String key = favoriteKey(ref);
        if (key == null) return;
        boolean removed = favoriteKeys.remove(key);
        if (!removed) favoriteKeys.add(key);
        if (removed) favoriteTimes.remove(key);
        else favoriteTimes.put(key, System.currentTimeMillis()); // 收藏时刻：新收藏记当前时间
        saveFavorites();
        refreshAllAdapters();
        Toast.makeText(this, removed ? "已取消收藏" : "已加入收藏", Toast.LENGTH_SHORT).show();
    }

    private ArrayList<SongRef> favoriteRefs() {
        ArrayList<SongRef> out = new ArrayList<>();
        ArrayList<SongRef> src = allRefs != null ? allRefs : currentRefs;
        if (src == null) return out;
        // 缺少时间戳的收藏按曲库顺序排列，时间早于所有带时间戳的收藏。
        final java.util.HashMap<String, Long> keyTime = new java.util.HashMap<>();
        final boolean[] timesDirty = {false};
        for (int i = 0; i < src.size(); i++) {
            SongRef r = src.get(i);
            if (!isFavorite(r)) continue;
            out.add(r);
            String k = favoriteKey(r);
            if (k == null) continue;
            Long real = favoriteTimes.get(k);
            if (real == null || real <= 0) {
                // 保存排序键，避免曲库顺序变化影响收藏顺序。
                real = (long) i;
                favoriteTimes.put(k, real);
                timesDirty[0] = true;
            }
            keyTime.put(k, real);
        }
        if (timesDirty[0]) saveFavorites(); // 一次性落盘，避免排序遍历里反复写
        final boolean newestFirst = favSortMode() == 0;
        Collections.sort(out, (a, b) -> {
            long ta = keyTime.containsKey(favoriteKey(a)) ? keyTime.get(favoriteKey(a)) : 0L;
            long tb = keyTime.containsKey(favoriteKey(b)) ? keyTime.get(favoriteKey(b)) : 0L;
            int c = Long.compare(ta, tb);
            if (c == 0) return 0; // 稳定：保持曲库原序
            return newestFirst ? -c : c;
        });
        return out;
    }

    /** 左侧“收藏”页：展示已收藏歌曲，空的给明确提示。 */
    private void favoritesScreen() {
        inListDetail = false;
        showSongs(favoriteRefs(), "收藏");
    }

    private final class FavoriteBanner extends LinearLayout {
        final TextView title = text("", 26);
        final TextView subtitle = text("", 16);

        FavoriteBanner(boolean empty) {
            super(MainActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            android.graphics.drawable.GradientDrawable backdrop = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    new int[]{withAlpha(theme.cAccent, 0x99), withAlpha(theme.cSide, 0xf2), withAlpha(theme.cCard, 0xee)});
            backdrop.setCornerRadius(dp(20));
            setBackground(backdrop);
            int width = dp(empty ? 326 : 168);
            addView(new View(MainActivity.this) {
                @Override protected void onDraw(Canvas canvas) {
                    float x = getWidth()/2f, y = getHeight()/2f;
                    float r = Math.min(x, y) * .82f;
                    Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
                    ink.setShader(new android.graphics.SweepGradient(x, y, new int[]{
                            0xff0b0920, 0xff49437e, 0xff16132a, 0xff09091b,
                            0xff0b0920, 0xff655083, 0xff16132a, 0xff09091b, 0xff0b0920}, null));
                    canvas.drawCircle(x,y,r,ink);
                    ink.setShader(null);
                    ink.setStyle(Paint.Style.STROKE);
                    ink.setColor(0x30ffffff);
                    ink.setStrokeWidth(dp(1));
                    for (int i=9; i<=20; i++) canvas.drawCircle(x,y,r*i/20f,ink);
                    ink.setStyle(Paint.Style.FILL);
                    ink.setColor(theme.cAccent);
                    canvas.drawCircle(x,y,r*.41f,ink);
                    Drawable heart = getDrawable(R.drawable.ic_favorite).mutate();
                    heart.setTint(readableOn(theme.cAccent));
                    int size = (int)(r*.24f);
                    heart.setBounds((int)x-size,(int)y-size,(int)x+size,(int)y+size);
                    heart.draw(canvas);
                }
            }, new LinearLayout.LayoutParams(width, -1));
            LinearLayout info = new LinearLayout(MainActivity.this);
            info.setOrientation(VERTICAL);
            info.setPadding(0, 0, dp(24), 0);
            addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.addView(title);
            subtitle.setPadding(0, dp(6), 0, 0);
            info.addView(subtitle);
            if (!empty) {
                subtitle.setSingleLine(true);
                subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
                return;
            }
            title.setText("还没有收藏歌曲");
            subtitle.setText("在选角页点亮爱心，歌曲就会出现在这里。");
            LinearLayout actions = new LinearLayout(MainActivity.this);
            actions.setPadding(0, dp(24), 0, 0);
            info.addView(actions);
            Button browse = libraryButton("去选歌", theme.cCard);
            browse.setOnClickListener(v -> showSongs(allRefs, fullLabel != null ? fullLabel : "全部歌曲", true));
            browse.setEnabled(allRefs != null && !allRefs.isEmpty());
            actions.addView(browse, new LinearLayout.LayoutParams(dp(130), dp(46)));
            Button search = libraryButton("搜索歌曲", theme.cCard);
            search.setOnClickListener(v -> searchScreen());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(130), dp(46));
            lp.leftMargin = dp(12);
            actions.addView(search, lp);
            post(() -> (browse.isEnabled() ? browse : search).requestFocus());
        }

        void showSong(Song song) {
            title.setText(song.title);
            String album = song.original > 0 ? groupName(String.valueOf(song.original)) : "";
            subtitle.setText(song.artist + (album.isEmpty() ? "" : "   ·   " + album));
        }
    }

    /** 把 refs 转成当前列表用的 Song（元数据预填充，封面按需加载）。 */
    /** 取歌曲用于排序的显示名（索引 title 优先，回退文件名）。 */
    private static String sortTitle(Song s) {
        String t = s.ref != null ? s.ref.idxTitle : null;
        if (t == null || t.isEmpty()) t = s.title;
        if (t == null || t.isEmpty() || "读取中…".equals(t)) t = s.ref != null ? s.ref.name : "";
        return t != null ? t : "";
    }

    private void groupByAlbum(ArrayList<Song> songs, boolean reverse, java.text.Collator coll) {
        Albums<Song> albums = new Albums<>();
        for (Song song : songs) {
            String id = song.ref.idxId;
            albums.add(id == null ? null : id.toLowerCase(Locale.ROOT), song.original, song,
                    versionNames.containsKey(String.valueOf(song.original)));
        }
        albums.finish(Collections.emptyMap(), versionOrder);
        songs.clear();
        for (String key : SongSections.primaryKeys(albums, reverse)) {
            while (songs.size() % SongSections.COLUMNS != 0) {
                Song gap = new Song();
                gap.placeholder = true;
                songs.add(gap);
            }
            ArrayList<Song> group = albums.songs.get(key);
            Collections.sort(group, (a, b) -> coll.compare(sortTitle(a), sortTitle(b)));
            String title = groupName(key);
            group.get(0).albumHeading = title;
            songs.addAll(group);
        }
    }

    /**
     * 对【内存里的展示数组】按当前模式排序，不打开 IPK、不读封面、不碰网络。
     * 1452 首只是内存 Collections.sort，毫秒级。调用方必须传 adapter 持有的那份数组本身。
     */
    private void applySongSort(ArrayList<Song> list) {
        if (list == null || list.isEmpty()) return;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).placeholder) list.remove(i);
            else list.get(i).albumHeading = null;
        }
        final int mode = songSortMode();
        final boolean rev = songSortReverse();
        final java.text.Collator coll = java.text.Collator.getInstance(java.util.Locale.CHINA);
        if (mode == 0) {
            groupByAlbum(list, rev, coll);
            return;
        }
        Collections.sort(list, (a, b) -> {
            if (a.diffUnknown != b.diffUnknown) return a.diffUnknown ? 1 : -1;
            int diff = Integer.compare(a.difficulty, b.difficulty);
            if (diff != 0) return rev ? -diff : diff;
            return coll.compare(sortTitle(a), sortTitle(b));
        });
    }

    private void sortListVersionByName(ArrayList<Song> list) {
        if (list == null || list.size() < 2) return;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).placeholder) list.remove(i);
        }
        final java.text.Collator coll = java.text.Collator.getInstance(java.util.Locale.CHINA);
        Collections.sort(list, (a, b) -> coll.compare(sortTitle(a), sortTitle(b)));
    }

    /** 封面角标位图加柔和投影（跟随 alpha，软件层绘制）。 */
    private android.graphics.drawable.BitmapDrawable shadowDrawable(Bitmap bmp) {
        if (bmp == null) return null;
        int pad = dp(4);
        Bitmap out = Bitmap.createBitmap(bmp.getWidth() + pad * 2, bmp.getHeight() + pad * 2,
                Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(out);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColorFilter(new android.graphics.PorterDuffColorFilter(0x66000000,
                android.graphics.PorterDuff.Mode.SRC_IN));
        cv.drawBitmap(bmp, pad + dp(1), pad + dp(2), p); // 手动阴影，避开小米6.0 setShadowLayer 崩溃
        p.setColorFilter(null);
        cv.drawBitmap(bmp, pad, pad, p);
        cv.setBitmap(null);
        return new android.graphics.drawable.BitmapDrawable(getResources(), out);
    }

    private String difficultyLabel(Song song) {
        return SongSections.level(song.diffUnknown ? -1 : song.difficulty);
    }

    private Drawable songSurface(int color, int radius) {
        android.graphics.drawable.GradientDrawable surface = new android.graphics.drawable.GradientDrawable();
        surface.setCornerRadius(dp(radius));
        surface.setColor(color);
        return surface;
    }

    private void addDifficulty(FrameLayout cover, Song song) {
        int level = song.diffUnknown ? -1 : song.difficulty;
        int tint = level < 0 || level >= theme.difficultyColors.length
                ? theme.cMuted : theme.difficultyColors[level];
        TextView label = text(difficultyLabel(song), 12);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        label.setGravity(Gravity.CENTER);
        label.setIncludeFontPadding(false);
        label.setTextColor(tint);
        android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
        pill.setColor(withAlpha(theme.difficultyBase, 0xee));
        pill.setStroke(Math.max(1, dp(1)), tint);
        pill.setCornerRadius(dp(14));
        label.setBackground(pill);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(48), dp(23), Gravity.TOP | Gravity.END);
        lp.topMargin = lp.rightMargin = dp(5);
        cover.addView(label, lp);
    }

    private void refreshSongSortTitle() {
        if (isSongGridPage() && songSortTitleView != null) {
            String head = songSortMode() == 2 ? "按难度" : "按合辑";
            songSortTitleView.setText(head + (songSortReverse() ? "  ·  倒序" : "  ·  正序"));
        }
    }

    private ArrayList<Song> songsFromRefs(ArrayList<SongRef> refs) {
        ArrayList<Song> out = new ArrayList<>();
        if (refs == null) return out;
        for (SongRef r : refs) {
            Song s = new Song();
            s.ref = r;
            if (r.fromIndex) {
                s.title = r.idxTitle != null && !r.idxTitle.isEmpty() ? r.idxTitle : r.name;
                s.artist = r.idxArtist != null ? r.idxArtist : "";
                s.versionName = r.originalName != null ? r.originalName : "";
                try { s.year = Integer.parseInt(r.idxYear); } catch (Exception ignored) {}
                try { s.coaches = Integer.parseInt(r.idxCoach); } catch (Exception ignored) {}
                try { s.original = Integer.parseInt(r.idxOriginal); } catch (Exception ignored) {}
                try {
                    if (r.idxDifficulty == null || r.idxDifficulty.isEmpty()) s.diffUnknown = true;
                    else {
                        s.difficulty = Integer.parseInt(r.idxDifficulty);
                        s.diffUnknown = s.difficulty < 0 || s.difficulty > 4;
                    }
                } catch (Exception e) { s.diffUnknown = true; }
                s.loaded = true;
            }
            out.add(s);
        }
        return out;
    }

    /** 把增量扫描放到独立后台线程，不占启动 work 线程、不阻塞歌单显示。 */
    private void startExtraImportAsync(Runnable job) {
        new Thread(() -> { try { job.run(); } catch (Exception ignored) {} }, "extra-import").start();
    }
    /** 导入完成后用当前 allRefs 重建歌曲页（保持来源标签；仅当用户仍在歌曲列表时刷新，避免打断其它页）。 */
    private void refreshCurrentSongList() {
        ui.post(() -> {
            if (!atHome && currentRefs != null && allRefs != null && !inSearch && !inList && !inFavorites) {
                showSongs(allRefs, currentLabel != null ? currentLabel : "本地文件夹（索引）", false);
            }
        });
    }

    /** 导入进度：整段替换右上角文字为"发现新文件 正在导入 x/y"。 */
    private void updateSongCountProgress(final int cur, final int total) {
        ui.post(() -> {
            if (songCountView != null) songCountView.setText("发现新文件 正在导入 " + cur + "/" + total);
        });
    }
    /** 导入完成：显示新的歌曲总数。 */
    private void finishSongCount(final int newCount) {
        ui.post(() -> {
            if (songCountView != null) songCountView.setText("当前有 " + newCount + " 首歌曲");
        });
    }

    private void showSongs(ArrayList<SongRef> refs, String label) {
        showSongs(refs, label, false); // 默认不洗牌（播放返回/返回键保持原顺序，光标才对得上）
    }

    /** shuffle=true 导航点进“歌曲”页时随机打乱顺序；不碰 allRefs/磁盘/SMB，只打乱内存展示数组。 */
    private void showSongs(ArrayList<SongRef> refs, String label, boolean shuffle) {
        stopPlayback();
        atHome = false;
        inSearch = false;
        inList = false;
        inFavorites = "收藏".equals(label);
        if (!inFavorites && label != null && !label.isEmpty()) fullLabel = label;
        songScreen(refs.size());
        currentRefs = refs;
        currentLabel = label;
        if (!inFavorites) allRefs = refs;

        // 歌曲页一律重建 adapter，不复用——多次切页/切排序后旧数组可能被
        //   applySongSort 原地删除占位格 + padSongGroups 反复改写污染，出现"1452首却全空白"。
        //   1452 首只是内存排序(毫秒级)，重建代价可忽略；光标仍由 lastPositions/restorePlayPos 恢复。
        boolean reuse = false;
        if (!reuse) {
            currentSongs = songsFromRefs(refs);
            songGridRealCount = refs.size();
            if (!inFavorites) {
                applySongSort(currentSongs);
                appliedSortMode = songSortMode();
            } else {
                // 收藏页顺序由 favoriteRefs() 已按收藏时刻排好，这里只记录已应用模式。
                appliedFavSortMode = favSortMode();
            }
            adapter = new SongAdapter(currentSongs);
            adapterLabel = label;
        }
        // 点击取 shownAdapter 那份，标题/滚动也基于同一份，绝不重新构造列表。
        FavoriteBanner banner = inFavorites ? new FavoriteBanner(refs.isEmpty()) : null;
        if (banner != null) {
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, refs.isEmpty() ? -1 : dp(144));
            if (!refs.isEmpty()) {
                banner.showSong(adapter.getSong(0));
                bp.bottomMargin = dp(12);
            }
            contentArea.addView(banner, bp);
        }
        GridView grid = new GridView(this) {
            @Override public boolean onKeyDown(int key, KeyEvent event) {
                int pos = getSelectedItemPosition();
                SongAdapter shown = (SongAdapter) getAdapter();
                if (shown != null && pos >= 0 && pos < shown.getCount()) {
                    if (key == KeyEvent.KEYCODE_DPAD_RIGHT && pos + 1 < shown.getCount()
                            && !shown.isEnabled(pos + 1)) return true;
                    if (key == KeyEvent.KEYCODE_DPAD_DOWN || key == KeyEvent.KEYCODE_DPAD_UP) {
                        int step = key == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1;
                        int target = SongSections.rowTarget(pos, shown.getCount(), step, shown::isEnabled);
                        if (target != pos && target != pos + step * SongSections.COLUMNS) {
                            setSelection(target);
                            return true;
                        }
                    }
                }
                return super.onKeyDown(key, event);
            }
        };
        songGridView = grid;
        final String posKey = inFavorites ? "favorites" : (label != null ? label : "songs");
        // 歌曲页/收藏页一行四首（等比缩小列宽），列表一级版本入口仍三首。
        grid.setNumColumns(4);
        grid.setColumnWidth(dp(220));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setVerticalSpacing(dp(10));
        grid.setHorizontalSpacing(dp(10));
        grid.setGravity(Gravity.CENTER);
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setFocusable(true);
        grid.setFocusableInTouchMode(false);
        grid.setAdapter(adapter);
        // 捕获本页实际显示的 adapter：Grid 显示的就是这份 list，点击必须取同一份，绝不能从
        // 可能被后续页面（搜索等）重新赋值的 currentSongs 取，否则会出现显示 A 进 B。
        final SongAdapter shownAdapter = adapter;
        grid.setOnItemClickListener((parent, view, position, id) -> {
            playReturnListGroup = null; // 歌曲页进入：返回回歌曲页
            playReturnSource = 1;       // 歌曲页
            playReturnPos = position;   // 记住播放前的光标位置
            lastPositions.put(posKey, position);
            Song clicked = shownAdapter.getSong(position); // 所见即所得：界面显示哪首就进哪首
            if (clicked == null || clicked.placeholder) return; // 分组换行空位：忽略点击
            selectScreen(clicked.ref);
        });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                lastPositions.put(posKey, position);
                if (banner != null) banner.showSong(shownAdapter.getSong(position));
                // 标题跟随光标所在歌曲：position 即光标选中项，光标到哪首就显示那首的分组。
                refreshSongSortTitle();
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        grid.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            public void onScrollStateChanged(android.widget.AbsListView v, int s) {}
            public void onScroll(android.widget.AbsListView v, int first, int vis, int total) {
                // 标题跟随焦点所在歌曲的分组。
            }
        });
        contentArea.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));

        if (refs.isEmpty()) {
            if (inFavorites) {
                restorePlayPos = false;
                grid.setVisibility(View.GONE);
                return;
            }
            status.setVisibility(View.VISIBLE);
            status.setText("没有找到 IPK 歌曲包。");
            return;
        }
        // 返回列表时恢复上次的焦点。
        int saved = lastPositions.containsKey(posKey) ? lastPositions.get(posKey) : 0;
        int savedPosition = (restorePlayPos && playReturnSource == 1 && playReturnPos >= 0)
                ? Math.min(playReturnPos, Math.max(0, adapter.getCount() - 1))
                : Math.min(saved, Math.max(0, adapter.getCount() - 1));
        while (savedPosition > 0 && !shownAdapter.isEnabled(savedPosition)) savedPosition--;
        final int restore = savedPosition;
        restorePlayPos = false;
        grid.requestFocus();
        grid.setSelection(restore);
        grid.post(() -> {
            grid.requestFocus();
            grid.setSelection(restore);
            // 标题跟随光标：用归位后的真实选中项，别用可见首行。
            refreshSongSortTitle();
        });
        fitSongGridRows(grid, adapter, inFavorites ? 2 : 3);
    }

    /** 封面进入可视区：登记到 LRU 尾部；超出上限时淘汰最久未访问的封面（滚出视野的先走）。
     *  只解除引用、不主动 recycle：GridView 复用 view 可能仍持有该 bitmap，recycle 会触发
     *  「Canvas: trying to use a recycled bitmap」崩溃；解除引用后由 GC 回收，像素回到堆。 */
    private void touchCover(Song s) {
        if (s == null || s.cover == null) return;
        coverLru.put(s, Boolean.TRUE);           // accessOrder：已存在则移到尾部
        while (coverLru.size() > COVER_CACHE_MAX) {
            Song eldest = coverLru.keySet().iterator().next(); // 最久未访问
            coverLru.remove(eldest);
            releaseSongCover(eldest);
        }
    }

    /** 解除一首歌的封面引用（不 recycle，避免复用 view 持有已回收 bitmap）。 */
    private void releaseSongCover(Song s) {
        if (s == null) return;
        coverLru.remove(s);
        s.cover = null;
        s.coverLoading = false;                   // 允许滚回视野后重新加载
    }

    /** 按需加载一首歌的元数据与封面（由 getView 对进入可视区的卡片调用）。 */
    private void requestLoadSong(final Song s) {
        if (s.coverLoading) return;
        // 索引歌曲：元数据已在 showSongs 填好，只需加载封面缩略图（list/covers/NNNN.jpg）
        if (s.ref.fromIndex) { requestIndexCover(s); return; }
        if (s.loaded) return;
        s.coverLoading = true;
        work.execute(() -> {
            Ipk ipk = null;
            try {
                ipk = open(s.ref);
                loadSong(s, ipk);
            } catch (Exception e) {
                s.title = s.ref.name;
                s.artist = "无法读取歌曲信息";
                s.loaded = true;
            } finally {
                if (ipk != null) try { ipk.close(); } catch (Exception ignored) {}
            }
            ui.post(() -> {
                if (adapter != null) adapter.notifyDataSetChanged();
                if (searchAdapter != null) searchAdapter.notifyDataSetChanged();
                for (SongAdapter a : listGroupAdapters) a.notifyDataSetChanged();
            });
        });
    }

    /** 索引封面：优先读 list/covers/NNNN.jpg 小图；没有则回退从 IPK 读封面。 */
    private void requestIndexCover(final Song s) {
        requestIndexCover(s,null);
    }

    private void requestIndexCover(final Song s, ImageView homeArt) {
        if (s.cover != null || s.coverLoading) return;
        s.coverLoading = true;
        work.execute(() -> {
            Bitmap bmp = null;
            String coverRel = s.ref.idxCover;
            // 1) 索引里带了封面路径：读小图，不打开 IPK（最快）
            if (coverRel != null && !coverRel.isEmpty()) {
                try {
                    byte[] bytes = null;
                    if (localRoot != null) {
                        bytes = readLibFile("list/" + coverRel, 2_000_000);
                    } else if (s.ref.smb != null && indexRootSmb != null) {
                        SmbFile cv = new SmbFile(indexRootSmb, "list/" + coverRel);
                        bytes = readAll(cv.getInputStream(), 2_000_000);
                    } else if (s.ref.uri != null) {
                        String[] pp = coverRel.split("/");
                        Uri cu = findLocalByName(pp[pp.length - 1]);
                        if (cu != null) bytes = readAll(getContentResolver().openInputStream(cu), 2_000_000);
                    } else if (s.ref.webdavUrl != null && webdavCfg != null) {
                        // WebDAV 索引封面：从 list/<coverRel> GET 小图，不打开 IPK
                        bytes = webdavCfg.readSmall("list/" + coverRel);
                    }
                    if (bytes != null) bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                } catch (Exception e) {
                    Log.i(TAG, "INDEX cover load failed: " + e.getMessage());
                }
            }
            // 2) 索引没带封面（如只生成了元数据）：回退打开 IPK 读封面，保证不空白
            if (bmp == null) {
                Ipk ipk = null;
                try {
                    ipk = open(s.ref);
                    Bitmap raw = cover(ipk, s.ref);
                    if (raw != null) {
                        Bitmap scaled = Bitmap.createScaledBitmap(raw, 320, 160, true);
                        if (scaled != raw) raw.recycle();
                        bmp = scaled.copy(Bitmap.Config.RGB_565, false);
                        scaled.recycle();
                    }
                } catch (Exception e) {
                    Log.i(TAG, "INDEX cover fallback failed: " + e.getMessage());
                } finally {
                    if (ipk != null) try { ipk.close(); } catch (Exception ignored) {}
                }
            }
            final Bitmap fb = bmp;
            ui.post(() -> {
                if (homeArt != null) {
                    if (fb != null && homeArt.isAttachedToWindow()) homeArt.setImageBitmap(fb);
                    return;
                }
                s.cover = fb;
                s.coverLoading = false;
                if (fb == null && s.ref.legacy != null) return;
                if (fb != null) touchCover(s); // 登记进封面 LRU，超限淘汰滚出视野最久的
                if (adapter != null) adapter.notifyDataSetChanged();
                if (searchAdapter != null) searchAdapter.notifyDataSetChanged();
                for (SongAdapter a : listGroupAdapters) a.notifyDataSetChanged();
            });
        });
    }
    /**
     * 异步加载角标图标（版本 logo / 难度 / 人数）。
     * rel 相对曲库根目录，如 list/verlogo/1.png、skin/default/v2.png、skin/default/p3.png。
     * 同名图标只加载一次，结果进 iconCache 复用；加载完成后刷新所有列表。
     */
    private void requestIcon(final String rel) { requestIcon(rel, null); }

    /** fallback：主图加载失败/不存在时改用的相对路径（如版本 logo 回退 jd.png）。 */
    private void requestIcon(final String rel, final String fallback) {
        if (rel == null || rel.isEmpty()) return;
        if (iconCache.containsKey(rel) || iconLoading.contains(rel)) return;
        iconLoading.add(rel);
        work.execute(() -> {
            Bitmap bmp = readIcon(rel);
            if (bmp == null && fallback != null && !fallback.equals(rel)) bmp = readIcon(fallback);
            final Bitmap fb = bmp;
            ui.post(() -> {
                iconLoading.remove(rel);
                if (fb != null) iconCache.put(rel, fb); // 回退图也缓存到主 key 下，避免反复尝试
                refreshAllAdapters();
            });
        });
    }

    /** 同步读一张图标（相对根路径），失败返回 null。 */
    private Bitmap readIcon(String rel) {
        try {
            byte[] bytes = null;
            if (localRoot != null) {
                bytes = readLibFile(rel, 2_000_000);
            }
            if (bytes == null && indexRootSmb != null) {
                try {
                    SmbFile f = new SmbFile(indexRootSmb, rel);
                    if (f.exists()) bytes = readAll(f.getInputStream(), 2_000_000);
                } catch (Exception ignored) {}
            }
            if (bytes == null && currentTreeUri != null) {
                Uri u = findLocalUri(currentTreeUri, rel);
                if (u == null) {
                    String[] pp = rel.split("/");
                    u = findLocalByName(pp[pp.length - 1]);
                }
                if (u != null) bytes = readAll(getContentResolver().openInputStream(u), 2_000_000);
            }
            if (bytes != null) {
                Bitmap raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (raw != null) return raw.copy(Bitmap.Config.ARGB_8888, false);
            }
        } catch (Exception e) {
            Log.i(TAG, "ICON load failed: " + rel + " / " + e.getMessage());
        }
        return null;
    }

    /** 根据网格可用高度分配三行歌曲卡片的空间。 */
    private void fitSongGridThreeRows(final GridView grid, final SongAdapter ad) {
        fitSongGridRows(grid, ad, 3);
    }

    private void fitSongGridRows(GridView grid, SongAdapter ad, int rows) {
        if (grid == null || ad == null) return;
        grid.post(() -> {
            if (grid.getAdapter() != ad) return;
            int h = grid.getHeight();
            if (h <= 0) return;
            int spacing = grid.getVerticalSpacing();
            boolean grouped = ad.getCount() > 0 && ad.getSong(0).albumHeading != null;
            int rowH = (h - (rows - 1) * spacing - (grouped ? dp(29) : 0)) / rows;
            // 从实际卡片高度减去封面框高度，给标题、歌手和内边距留出空间。
            int nonCover = 0;
            // 找第一张真实歌曲卡（跳过分组换行占位格：占位是裸 View 不是 ViewGroup）
            View sample = null;
            for (int i = 0; i < grid.getChildCount(); i++) {
                View c = grid.getChildAt(i);
                if (c instanceof android.view.ViewGroup && ((android.view.ViewGroup) c).getChildCount() > 0) {
                    sample = c instanceof AlbumRowCell ? ((AlbumRowCell) c).getChildAt(0) : c;
                    break;
                }
            }
            if (sample instanceof android.view.ViewGroup) {
                android.view.ViewGroup card = (android.view.ViewGroup) sample;
                if (card.getChildCount() > 0) {
                    View coverBox = card.getChildAt(0); // getView 里第一个 addView 的就是 coverBox
                    int coverRealH = coverBox.getMeasuredHeight();
                    if (coverRealH > 0) nonCover = sample.getMeasuredHeight() - coverRealH;
                }
            }
            if (nonCover <= 0 || nonCover > rowH) nonCover = dp(58); // 兜底估算(上下padding+标题+歌手+余量)
            // 再留 2dp 安全余量，避免行距/四舍五入把第三行歌手挤出屏幕底边。
            int coverH = rowH - nonCover - dp(2);
            if (coverH < dp(30)) coverH = dp(30); // 保底但尽量小，确保三行塞得进 GridView
            if (ad.coverHpx != coverH) {
                ad.coverHpx = coverH;
                ad.notifyDataSetChanged();
            }
        });
    }

    /** 图标/封面异步到位后刷新所有可见列表。 */
    private void refreshAllAdapters() {
        if (adapter != null) adapter.notifyDataSetChanged();
        if (searchAdapter != null) searchAdapter.notifyDataSetChanged();
        if (versionAdapter != null) versionAdapter.notifyDataSetChanged();
        for (SongAdapter a : listGroupAdapters) a.notifyDataSetChanged();
        // 版本 logo 是异步从 list/verlogo 读的：加载完成后要立刻重绘播放页，否则前奏期间看不到。
        if (timeline != null) timeline.invalidate();
    }

    /** 版本 logo 相对路径：优先按原始版本编号，找不到用通用 jd.png（由加载处回退）。 */
    private static String verLogoRel(int original) {
        if (original <= 0) return "list/verlogo/jd.png";
        return "list/verlogo/" + original + ".png";
    }

    /** 当前主题目录（相对根，带尾斜杠），用于拼难度/人数图标路径。 */
    private String themeDirRel() {
        String tname = SkinTheme.currentName(this);
        return "skin/" + tname + "/";
    }

    private SmbFile indexRootSmb; // 当前索引的根目录（用于拼封面路径）

    /** 本地 SAF：在已授权的 tree 下按文件名找 Uri（遍历一次缓存）。 */
    private HashMap<String, Uri> localNameCache;
    private Uri findLocalByName(String name) {
        if (localNameCache != null) return localNameCache.get(name);
        HashMap<String, Uri> m = new HashMap<>();
        localNameCache = m;
        // 使用 showSongs 时保存的当前 tree
        if (currentTreeUri == null) return null;
        collectLocal(currentTreeUri, DocumentsContract.getTreeDocumentId(currentTreeUri),
                m, new ArrayList<>(), 0, "");
        return m.get(name);
    }
    private Uri currentTreeUri;

    private final class AlbumRowCell extends FrameLayout {
        AlbumRowCell(View card, String title) {
            super(MainActivity.this);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(29);
            addView(card, lp);
            if (title != null) {
                TextView heading = text(title, 17);
                heading.setTypeface(null, android.graphics.Typeface.BOLD);
                heading.setSingleLine(true);
                heading.setEllipsize(TextUtils.TruncateAt.END);
                if (android.os.Build.VERSION.SDK_INT >= 26)
                    heading.setAutoSizeTextTypeUniformWithConfiguration(11, 17, 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
                addView(heading, new FrameLayout.LayoutParams(-1, dp(25)));
            }
        }
    }

    private class SongAdapter extends BaseAdapter {
        final ArrayList<Song> songs;
        int coverHpx = -1;   // 封面高度按 GridView 高度动态算，令一屏正好 3 行均分；-1=用默认 w/2
        SongAdapter(ArrayList<Song> songs) { this.songs = songs; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int p) { return !songs.get(p).placeholder; }
        public int getCount() { return songs.size(); }
        public Object getItem(int p) { return songs.get(p); }
        public long getItemId(int p) { return p; }
        Song getSong(int p) { return songs.get(p); } // 点击一律取本 adapter 显示的那份，保证所见即所得
        public View getView(int p, View cv, ViewGroup parent) {
            Song s = songs.get(p);
            boolean headingRow = songs.get(p - p % SongSections.COLUMNS).albumHeading != null;
            // 分组换行占位格：空白、不可点、不可聚焦，仅占一格把下一组顶到行首。
            //   高度必须≈真实卡片(coverHpx + 上下padding + 两行文字)，否则 MATCH_PARENT 会被
            //     GridView 当成整屏高撑乱行高，导致同组真实卡封面被拉高与歌名重叠。
            if (s.placeholder) {
                View blank = new View(MainActivity.this);
                int h = (coverHpx > 0 ? coverHpx : dp(110)) + dp(58);
                if (headingRow) h += dp(29);
                blank.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, h));
                blank.setEnabled(false);
                blank.setFocusable(false);
                blank.setClickable(false);
                return blank;
            }
            // 只加载进入可视区的歌曲，避免一次性加载全部封面。
            // 索引歌曲 loaded=true 但封面还没读，必须单独触发 requestIndexCover。
            if (!s.loaded) requestLoadSong(s);
            else if (s.cover == null && !s.coverLoading) requestIndexCover(s);
            // 用 final 局部变量承载标题 TextView，供 setSelected 重写里启停滚动。
            final TextView t = text(s.title, 18);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setTag(s.title);
            String sub = s.artist != null ? s.artist : "";
            if (s.ref != null && s.ref.duplicateTitle)
                sub = s.ref.idxId + (sub.isEmpty() ? "" : " · " + sub);
            TextView a = text(sub, 13);
            a.setTextColor(theme.cMuted);
            a.setSingleLine(true);
            a.setEllipsize(TextUtils.TruncateAt.END);
            a.setTag(a.getText().toString());
            final TextView[] rows = {t, a};
            final View[] beatTarget = new View[1]; // 只让封面框脉冲，标题/歌手行保持不动
            LinearLayout card = new LinearLayout(MainActivity.this) {
                @Override public void setSelected(boolean selected) {
                    super.setSelected(selected);
                    // 封面跟着 BPM 呼吸；卡片背景切成主题高亮色（与左侧导航一致），同样随节拍脉冲。
                    // 歌名/歌手不缩放，避免整张卡片抖动。
                    if (selected && beatTarget[0] != null) {
                        beatCard = beatTarget[0];
                        android.graphics.drawable.GradientDrawable bg =
                                new android.graphics.drawable.GradientDrawable();
                        bg.setCornerRadius(dp(14));
                        bg.setColor(theme.cAccent); // 实心蓝底：白字对比达标（半透明会把蓝冲淡，灰字更看不清）
                        beatCardBg = bg;
                        setBackground(bg);
                        // 蓝底必须配白字；未选中时才恢复主题主/次文字色，绝不能高亮前后一个色。
                        t.setTextColor(0xFFFFFFFF);
                        a.setTextColor(0xFFFFFFFF);
                        ui.removeCallbacks(beatTick);
                        ui.post(beatTick);
                    } else {
                        if (beatCard == beatTarget[0]) { beatCard = null; ui.removeCallbacks(beatTick); }
                        beatCardBg = null;
                        setBackground(songSurface(withAlpha(theme.cCard, 0xe6), 14));
                        t.setTextColor(theme.cText);
                        a.setTextColor(theme.cMuted);
                        if (beatTarget[0] != null) {
                            beatTarget[0].setScaleX(1f);
                            beatTarget[0].setScaleY(1f);
                        }
                    }
                    ui.removeCallbacks(marqueeTick);
                    marqueeViews = null;
                    for (TextView tv : rows) tv.scrollTo(0, 0);
                    if (!selected) {
                        for (TextView tv : rows) {
                            tv.setEllipsize(TextUtils.TruncateAt.END);
                            tv.setText(String.valueOf(tv.getTag()));
                        }
                        return;
                    }
                    // 用最终选中态判断（GridView 首次 setSelected(true) 时 isSelected() 可能仍为 false）。
                    final boolean on = selected;
                    // 延迟到 layout 完成后测量；不依赖 isSelected()，只看传入的选中态。
                    rows[0].post(() -> {
                        ui.removeCallbacks(marqueeTick);
                        if (!on || marqueeViews != null) return;
                        ArrayList<TextView> moving = new ArrayList<>();
                        ArrayList<Float> periods = new ArrayList<>();
                        float colW = dp(284); // GridView 列宽 300dp - 卡片内边距 16dp
                        for (TextView tv : rows) {
                            String full = String.valueOf(tv.getTag());
                            String spaced = full + "    ";
                            float textW = tv.getPaint().measureText(full);
                            float viewW = tv.getWidth() - tv.getPaddingLeft() - tv.getPaddingRight();
                            if (viewW <= 0) viewW = colW;
                            if (textW > viewW + 4) {
                                // 文本拼两遍：滚过一遍后，第二遍文字正好从右边续进来，无缝循环。
                                tv.setEllipsize(null);
                                tv.setText(spaced + spaced);
                                moving.add(tv);
                                periods.add(tv.getPaint().measureText(spaced));
                            } else {
                                tv.setEllipsize(TextUtils.TruncateAt.END);
                                tv.setText(full);
                            }
                        }
                        if (moving.isEmpty()) return;
                        marqueeViews = moving.toArray(new TextView[0]);
                        marqueePeriod = new float[periods.size()];
                        marqueePos = new float[periods.size()];
                        for (int k = 0; k < periods.size(); k++) marqueePeriod[k] = periods.get(k);
                        ui.postDelayed(marqueeTick, 600);
                    });
                }
            };
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(8), dp(8), dp(8), dp(8));
            card.setBackground(songSurface(withAlpha(theme.cCard, 0xe6), 14));
            card.setClipToOutline(true);
            card.setFocusable(false); // 焦点归 GridView，确认键才能打开歌曲
            // 封面严格 2:1：高度由实际列宽 / 2 决定（列宽会随 Stretch 变化，固定 150dp 会变形）。
            FrameLayout coverBox = new FrameLayout(MainActivity.this) {
                @Override protected void onMeasure(int wm, int hm) {
                    int w = MeasureSpec.getSize(wm);
                    if (w <= 0) w = dp(300); // 首轮未定宽时用默认列宽，避免 0×0
                    int ch = coverHpx > 0 ? coverHpx : w / 2; // 动态行高时封面高固定，否则保持 2:1
                    super.onMeasure(wm, MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
                }
            };
            coverBox.setBackground(songSurface(theme.cSide, 9));
            coverBox.setClipToOutline(true);
            ImageView iv = new ImageView(MainActivity.this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(theme.cSide);
            if (s.cover != null) {
                iv.setImageBitmap(s.cover);
                touchCover(s); // UI 线程：卡片进入视野即登记，滚出视野最久的封面优先淘汰
            }
            coverBox.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            // 只缩放封面图片本身；版本 logo / 难度 / 人数是 coverBox 的兄弟 View，保持不动。
            beatTarget[0] = iv;

            // 左上角：原始版本 logo（list/verlogo/<版本>.png，缺失回退 jd.png）
            String verRel = verLogoRel(s.original);
            Bitmap verBmp = iconCache.get(verRel);
            if (verBmp == null) requestIcon(verRel, "list/verlogo/jd.png");
            if (verBmp != null) {
                ImageView badge = new ImageView(MainActivity.this);
                badge.setScaleType(ImageView.ScaleType.FIT_START);
                badge.setImageDrawable(shadowDrawable(verBmp));
                // 版本标以 2024 图(200×59)的显示尺寸为上限框——
                //   最宽 = 30dp×200/59≈102dp，最高 = 30dp。任何版本图等比 contain 缩放：
                //   宽度会超过基准的→按宽度缩(高度等比变小)；高度会超过基准的→按高度缩(宽度等比变小)。
                //   这样 2024 本身正好填满基准框，其它长短比例的版本标都不会比它更宽/更高。
                float vMaxH = dp(30);
                float vMaxW = vMaxH * 200f / 59f;
                float vScale = Math.min(vMaxW / verBmp.getWidth(), vMaxH / verBmp.getHeight());
                int bh = Math.max(1, Math.round(verBmp.getHeight() * vScale));
                int bw = Math.max(1, Math.round(verBmp.getWidth() * vScale));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(bw, bh,
                        Gravity.TOP | Gravity.START);
                // 四角素材统一 4dp 边距。
                lp.leftMargin = dp(4);
                lp.topMargin = dp(4);
                coverBox.addView(badge, lp);
            }
            addDifficulty(coverBox, s);

            if (s.coaches > 0) {
                String coachRel = themeDirRel() + "p" + Math.min(s.coaches, 6) + ".png";
                Bitmap coachBmp = iconCache.get(coachRel);
                if (coachBmp == null) requestIcon(coachRel);
                if (coachBmp != null) {
                    ImageView people = new ImageView(MainActivity.this);
                    people.setScaleType(ImageView.ScaleType.FIT_START);
                    people.setImageDrawable(shadowDrawable(coachBmp));
                    int ph = dp(24), pw = ph * coachBmp.getWidth() / coachBmp.getHeight();
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(pw, ph,
                            Gravity.BOTTOM | Gravity.START);
                    // 四角素材统一 4dp 边距。
                    lp.leftMargin = dp(4);
                    lp.bottomMargin = dp(4);
                    coverBox.addView(people, lp);
                }
            }
            if (s.ref != null && isFavorite(s.ref)) {
                ImageView heart = new ImageView(MainActivity.this);
                heart.setImageResource(R.drawable.ic_favorite);
                heart.setScaleType(ImageView.ScaleType.FIT_START);
                int hh = dp(24), hw = hh;
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(hw, hh,
                        Gravity.TOP | Gravity.START);
                lp.leftMargin = dp(4);
                lp.topMargin = dp(38); // logo 高 30dp + top4，下方紧接
                coverBox.addView(heart, lp);
            }
            // 右下角：本地最高分 + 符合星级颜色的五星（星级标准：金黄/蓝紫/玫红炫彩）。
            int best = getSongScore(s.ref);
            if (best > 0) {
                int lv = starLevel(best);
                int scoreColor = best >= 12000 ? 0xffff4fb0 : (best >= 11000 ? 0xff4fc3f7 : 0xff1a1a1a);
                // 分数在上、五星在正下方紧凑排列（参考图样式）。上方留白，供后期加玩家昵称/头像。
                LinearLayout scoreBox = new LinearLayout(MainActivity.this);
                scoreBox.setOrientation(LinearLayout.VERTICAL);
                scoreBox.setGravity(Gravity.END);
                ImageView score = new ImageView(MainActivity.this);
                score.setImageBitmap(outlinedScoreText(String.valueOf(best), scoreColor));
                score.setScaleType(ImageView.ScaleType.FIT_END);
                scoreBox.addView(score);
                ImageView stars = new ImageView(MainActivity.this);
                // 三处统一：5星及以上统一五星；1~4星按数量显示金黄星。带光照扫过动画。
                stars.setImageDrawable(animatedStars(lv));
                stars.setScaleType(ImageView.ScaleType.FIT_END);
                LinearLayout.LayoutParams starLp = new LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                starLp.topMargin = -dp(13); // 抵消两图透明边距(分数底7dp+五星顶8dp)，让五星紧贴分数
                scoreBox.addView(stars, starLp);
                scoreBox.setElevation(dp(3));
                // ListView/GridView 复用时同步启动动画
                stars.post(() -> {
                    android.graphics.drawable.Drawable d = stars.getDrawable();
                    if (d instanceof android.graphics.drawable.AnimationDrawable && !((android.graphics.drawable.AnimationDrawable) d).isRunning())
                        ((android.graphics.drawable.AnimationDrawable) d).start();
                });
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.END);
                lp.rightMargin = dp(4);
                lp.bottomMargin = dp(4);
                coverBox.addView(scoreBox, lp);
            }
            // 折角放最上层，才能盖住后加的分数/五星

            card.addView(coverBox, new LinearLayout.LayoutParams(-1, -2));
            card.addView(t, new LinearLayout.LayoutParams(-1, -2));
            card.addView(a, new LinearLayout.LayoutParams(-1, -2));
            return headingRow ? new AlbumRowCell(card, s.albumHeading) : card;
        }
    }

    private Ipk open(SongRef ref) throws IOException {
        if (ref.legacy != null) return ref.legacy.open();
        if (isWebDavRef(ref)) return new Ipk(new WebDavSource.Reader(webdav(), ref.webdavUrl));
        if (ref.smb != null) return new Ipk(ref.smb);
        if (ref.localFile != null) return new Ipk(ref.localFile);
        return new Ipk(new UriSources.Reader(this, ref.uri));
    }

    private Ipk.Entry entry(Ipk ipk, SongRef ref, String suffix) throws IOException {
        // 同一首歌可能同时有完整音频和 autodance 短预览 ogg；按体积取最大的，避免抓到预览。
        if (".ogg".equals(suffix)) {
            String map = ref.mapDir == null ? null : shortMap(ref.mapDir).toLowerCase(Locale.ROOT);
            Ipk.Entry best = null;
            for (Ipk.Entry e : ipk.entries) {
                String p = e.path.toLowerCase(Locale.ROOT);
                if (!p.endsWith(".ogg")) continue;
                if (map != null && !p.contains(map)) continue;
                if (best == null || e.size > best.size) best = e;
            }
            if (best != null) return best;
        }
        if (ref.mapDir != null && !ref.mapDir.isEmpty()) {
            try { return ipk.find(ref.mapDir, suffix); }
            catch (IOException ignored) {}
            for (String prefix : new String[]{"cache/itf_cooked/nx/", "cache/itf_cooked/"}) {
                if (ref.mapDir.startsWith(prefix)) {
                    String alt = ref.mapDir.substring(prefix.length());
                    try { return ipk.find(alt, suffix); }
                    catch (IOException ignored) {}
                }
            }
        }
        return ipk.find(suffix);
    }

    private JSONObject json(Ipk ipk, SongRef ref, String suffix) throws Exception {
        return new JSONObject(new String(ipk.read(entry(ipk, ref, suffix), 4_000_000), StandardCharsets.UTF_8));
    }

    // 图片条目兼容解码：PC 端预处理过的包里，图片条目虽仍叫 .tga.ckd，但内容已换成 PNG。
    // 靠文件头区分——PNG 魔数 89 50 4E 47 走系统原生解码（快），其余纹理由 Xtx.decode 处理。
    private static Bitmap decodeArt(byte[] data) throws IOException {
        return decodeArt(data, false);
    }

    // thumbnail=true：动作提示图专用，解码阶段就按 1/4 出图，避免全尺寸 1024x512 的 2MB 分配
    // （视频播放时堆紧张会 OOM）。封面/背景等需要清晰原图的地方仍走全尺寸 decodeArt(data)。
    private static Bitmap decodeArt(byte[] data, boolean thumbnail) throws IOException {
        if (data.length >= 8 && (data[0] & 0xff) == 0x89 && data[1] == 0x50
                && data[2] == 0x4e && data[3] == 0x47 && data[4] == 0x0d
                && data[5] == 0x0a && data[6] == 0x1a && data[7] == 0x0a) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            if (thumbnail) {
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                if (o.outWidth <= 0 || o.outHeight <= 0 || o.outWidth > 4096 || o.outHeight > 4096)
                    throw new IOException("Invalid PNG dimensions");
                o.inJustDecodeBounds = false;
                o.inSampleSize = 2;
                while (Math.max(o.outWidth, o.outHeight) > 512 * o.inSampleSize) o.inSampleSize *= 2;
            }
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        }
        return Xtx.decode(data, thumbnail);
    }

    private Bitmap cover(Ipk ipk, SongRef ref) {
        for (String suffix : COVER_SUFFIXES) {
            try {
                Ipk.Entry e = entry(ipk, ref, suffix);
                return decodeArt(ipk.read(e, 4_000_000));
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static final String TAG = "DanceDiag";

    private MediaDataSource source(SongRef ref, LegacyLibrary.Asset asset, boolean video) throws IOException {
        Ipk.Entry e = asset.entry;
        if (asset.pack != null) {
            return asset.pack.file != null ? new FileMediaSource(asset.pack.file, e)
                    : new SmbMediaSource(asset.pack.smb, e);
        }
        if (isWebDavRef(ref)) return new WebDavSource.Media(webdav(), ref.webdavUrl, e);
        if (video && !ref.isJdtv) {
            if (ref.videoSmb != null) {
                MediaDataSource ds = new SmbMediaSource(ref.videoSmb);
                Log.i(TAG, "VIDEO SOURCE = SIDECAR/SMB, size=" + ds.getSize() + ", name=" + ref.videoSmb.getName());
                return ds;
            }
            if (ref.videoFile != null) {
                MediaDataSource ds = new FileMediaSource(ref.videoFile);
                Log.i(TAG, "VIDEO SOURCE = SIDECAR/FILE, size=" + ds.getSize() + ", file=" + ref.videoFile);
                return ds;
            }
            if (ref.videoUri != null) {
                MediaDataSource ds = new UriSources.Media(this, ref.videoUri);
                Log.i(TAG, "VIDEO SOURCE = SIDECAR/URI, size=" + ds.getSize() + ", uri=" + ref.videoUri);
                return ds;
            }
        }
        if (video && e == null)
            throw new IOException("没有可用视频：未找到同名侧载文件，IPK 内也没有内置视频");
        if (video) Log.i(TAG, "VIDEO SOURCE = IPK BUILTIN, size=" + (e != null ? e.size : -1)
                + ", sideSmb=" + (ref.videoSmb != null) + ", sideUri=" + (ref.videoUri != null));
        if (ref.smb != null) return new SmbMediaSource(ref.smb, e);
        if (ref.localFile != null) return new FileMediaSource(ref.localFile, e);
        return new UriSources.Media(this, ref.uri, e);
    }

    private void loadSong(Song s, Ipk ipk) throws Exception {
        JSONObject desc = json(ipk, s.ref, "songdesc.tpl.ckd");
        JSONArray comps = desc.getJSONArray("COMPONENTS");
        for (int i = 0; i < comps.length(); i++) {
            JSONObject c = comps.getJSONObject(i);
            if (!"JD_SongDescTemplate".equals(c.optString("__class"))) continue;
            s.title = c.optString("Title", s.title);
            s.artist = c.optString("Artist", "");
            s.year = c.optInt("JDVersion", 0);
            s.coaches = c.optInt("NumCoach", 0);
            s.original = c.optInt("OriginalJDVersion", 0);
            s.difficulty = c.optInt("Difficulty", -1);
            s.diffUnknown = s.difficulty < 0 || s.difficulty > 4;
            s.mapName = c.optString("MapName", "");
            break;
        }
        Bitmap cover = cover(ipk, s.ref);
        if (cover != null) {
            // 缩略图用 320×160 RGB_565：275 首常驻内存从 ~111MB 降到 ~27MB，
            // 避免进入播放加载动作图时堆耗尽闪退。
            Bitmap scaled = Bitmap.createScaledBitmap(cover, 320, 160, true);
            if (scaled != cover) cover.recycle();
            Bitmap thumb = scaled.copy(Bitmap.Config.RGB_565, false);
            scaled.recycle();
            s.cover = thumb;
        }
        s.loaded = true;
    }

    private void quickRandomPlay() {
        ArrayList<SongRef> pool = (allRefs != null && !allRefs.isEmpty()) ? allRefs : currentRefs;
        if (pool == null || pool.isEmpty()) {
            if (fromQuickNav) returnToSongs();
            Toast.makeText(this, "没有可播放的歌曲", Toast.LENGTH_SHORT).show();
            return;
        }
        fromQuickNav = true; // 快速入口无列表页：本次流程返回时回首页
        // 快速入口没有列表上下文，随机范围=全部曲库；清掉上一次残留的列表/收藏来源，

        playReturnListGroup = null;
        playReturnListKey = null;
        playReturnSource = 1;

        quickLastIndex = pickRandomIndex(pool.size(), quickLastIndex);
        selectScreen(pool.get(quickLastIndex));
    }

    private int pickRandomIndex(int size, int avoid) {
        if (size <= 1) return 0;
        int i = new Random().nextInt(size);
        if (i == avoid) i = (i + 1) % size; // 避免连着抽到同一首
        return i;
    }

    private int coachOf(String src, int pid) {
        for (SelPlayer p : selPlayers) if (p.src.equals(src) && p.pid == pid) return p.coach;
        return -1;
    }

    /** 返回设备认领时分配的独立评分槽（与角色位解耦）。
     *  直接读 roundPlayers 中该设备 RoundPlayer.scoreSlot——与取分/名牌显示完全同源，一人一槽。 */
    private int scoreSlotOf(String src, int pid) {
        for (RoundPlayer sp : roundPlayers) {
            if (sp.src != null && sp.src.equals(src) && sp.pid == pid) return sp.scoreSlot;
        }
        return -1;
    }

    private boolean playHasClaimedPlayers() {
        for (SelPlayer p : selPlayers) if (p.coach >= 0) return true;
        return false;
    }

    /**
     * 游玩期间手柄按键准入：只有已按 OK 认领角色的设备才可以操作任何按键。
     * 未认领手柄（包括刚接入和没按 OK 的）所有按键在这里直接丢弃，
     * 不会进入暂停菜单、不会注入系统导航。退出游玩界面后（inPlaySession=false）全部恢复。
     */
    private boolean remoteKeyAllowedInPlay(String src, int pid) {
        if (!inPlaySession || !playHasClaimedPlayers()) return true;
        if (src == null) return false;
        for (SelPlayer p : selPlayers) {
            if (p.src.equals(src) && p.pid == pid && p.coach >= 0) return true;
        }
        return false;
    }

    /** 未参赛玩家按键被拦截时的提示：时长/文字取当前主题 lateJoinHint 配置。
     *  显示期间继续按键不重置计时，必须等本轮完全消失后再按键才重新显示。 */
    private void showLateJoinHint() {
        if (lateJoinHintShowing) return;
        lateJoinHintShowing = true;
        lateJoinHintStartMs = SystemClock.uptimeMillis();
        ui.removeCallbacks(lateJoinHintTick);
        ui.post(lateJoinHintTick);
    }

    /** 退出游玩/重播/评分时清掉提示，避免下一局残留。 */
    private void clearLateJoinHint() {
        lateJoinHintShowing = false;
        lateJoinHintStartMs = -1L;
        ui.removeCallbacks(lateJoinHintTick);
        if (timeline != null) timeline.invalidate();
    }

    private void onRemoteKey(String src, int pid, int kc, int action) {
        if (pairing != null) {
            if (action == 1 && !(JOY.equals(src) && kc == KeyEvent.KEYCODE_BACK)) pairingKey(kc);
            return;
        }
        if (action == 0) {
            stopLongPressNav();
            return;
        }
        // 只处理按下：确认键由 injectNativeKey 发完整 DOWN+UP 一对，GridView/按钮正常点击。
        if (action != 1) return;
        // 只接受本局玩家的手柄输入。
        // 放在最前面，确保不会误进按键学习、换卡、暂停菜单或注入原生导航。
        if (!remoteKeyAllowedInPlay(src, pid)) {
            showLateJoinHint(); // 动作提示上方淡入提示：本局结束后可加入
            return;
        }
        if (handleSongKey(kc, true)) return;
        int nav = kc;
        if (inGameDialog) { gameDialogNav(nav); armDataRepeat(nav, () -> gameDialogNav(nav)); return; }
        if (inCrashLog) {
            if (nav == KeyEvent.KEYCODE_BACK) {
                inCrashLog = false;
                advancedSettings();
                return;
            }
            if (crashNav(nav)) { armDataRepeat(nav, () -> crashNav(nav)); return; }
        }
        // ② 选角页遥控：两行导航（行0=角色卡，行1=底部功能栏“开始”）
        if (inSelectScreen) {
            // 设备一按键就登记为未认领玩家，玩家档案上先显示"玩家N"（无 OK）
            SelPlayer me = ensureSelPlayer(src, pid);
            final boolean claimed = me.coach >= 0;
            if (!claimed && JOY.equals(src) && selRow == 1 && selBottomFocus == 1
                    && hasSelPlayerOk()
                    && (nav == KeyEvent.KEYCODE_DPAD_CENTER || nav == KeyEvent.KEYCODE_ENTER
                    || nav == KeyEvent.KEYCODE_DPAD_LEFT || nav == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                selRow = 0;
            }

            // 已认领玩家：选人操作锁死，左右只能切底部功能栏按钮；想换人必须回选人行按返回取消认领。
            // 名牌卡永远只认自己的手柄：未认领玩家左右只移动自己的 chipPos，绝不动别人。
            if (claimed) {
                if (nav == KeyEvent.KEYCODE_DPAD_LEFT || nav == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    selRow = 1;
                    selBottomFocus = selBarNextFocus(selBottomFocus);
                    refreshSelFocus(); return;
                }
                if (nav == KeyEvent.KEYCODE_DPAD_UP || nav == KeyEvent.KEYCODE_DPAD_DOWN) {
                    selRow = (selRow == 0) ? 1 : 0; refreshSelFocus(); return;
                }
                if (nav == KeyEvent.KEYCODE_DPAD_CENTER || nav == KeyEvent.KEYCODE_ENTER) {
                    // 已认领再按 OK = 点击底部当前按钮（默认"开始跳舞"）；在选人行按 OK 也直接开始。
                    if (selBottomFocus == 0 && selFavBtn != null) selFavBtn.performClick();

                    else tryStartSelect();
                    return;
                }
                if (nav == KeyEvent.KEYCODE_BACK) { selectBack(src, pid); return; }
                return;
            }

            if (selRow == 0) {
                if (nav == KeyEvent.KEYCODE_DPAD_LEFT) { moveSelChip(src, pid, -1); armDataRepeat(nav, () -> moveSelChip(src, pid, -1)); return; }
                if (nav == KeyEvent.KEYCODE_DPAD_RIGHT) { moveSelChip(src, pid, 1); armDataRepeat(nav, () -> moveSelChip(src, pid, 1)); return; }
                if (nav == KeyEvent.KEYCODE_DPAD_UP || nav == KeyEvent.KEYCODE_DPAD_DOWN) {
                    selRow = 1; refreshSelFocus(); return;   // 下移到功能栏
                }
                if (nav == KeyEvent.KEYCODE_DPAD_CENTER || nav == KeyEvent.KEYCODE_ENTER) {
                    int claimCoach = me.chipPos >= 0 ? me.chipPos : selFocus;
                    onPlayerSelect(src, claimCoach, pid);
                    // 按 OK 锁定领舞后，光标自动跳到右下角「开始跳舞」按钮。
                    focusSelStartBtn();
                    return;
                }
                if (nav == KeyEvent.KEYCODE_BACK) { selectBack(src, pid); return; }
            } else {
                // 左右切换收藏和开始，上下回到选角区。
                if (nav == KeyEvent.KEYCODE_DPAD_LEFT) {
                    selBottomFocus = selBarNextFocus(selBottomFocus); refreshSelFocus(); armDataRepeat(nav, () -> { selBottomFocus = selBarNextFocus(selBottomFocus); refreshSelFocus(); }); return;
                }
                if (nav == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    selBottomFocus = selBarNextFocus(selBottomFocus); refreshSelFocus(); armDataRepeat(nav, () -> { selBottomFocus = selBarNextFocus(selBottomFocus); refreshSelFocus(); }); return;
                }
                if (nav == KeyEvent.KEYCODE_DPAD_UP || nav == KeyEvent.KEYCODE_DPAD_DOWN) {
                    selRow = 0; refreshSelFocus(); return;
                }
                if (nav == KeyEvent.KEYCODE_DPAD_CENTER || nav == KeyEvent.KEYCODE_ENTER) {
                    if (selBottomFocus == 0 && selFavBtn != null) selFavBtn.performClick();

                    else {
                        // 每位玩家都要先确认档案才能开始。
                        // 拦回选人行，让该手柄先按 OK 选择人物。
                        selRow = 0; refreshSelFocus();
                        Toast.makeText(this, "请先按[确认]选择人物", Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                if (nav == KeyEvent.KEYCODE_BACK) { selectBack(src, pid); return; }
            }
            return;
        }
        if (nav == KeyEvent.KEYCODE_DPAD_CENTER || nav == KeyEvent.KEYCODE_ENTER) {
            pendingEntrySrc = src; pendingEntryPid = pid; pendingEntryAt = SystemClock.uptimeMillis();
            stopLongPressNav(); // 确认键不连发
        }
        // 长按连发：歌曲/列表/搜索页方向键按住不放=连续移动（搜索页额外左右）。
        // 首次按下注入一次；手柄物理重复 DOWN 交给定时器，避免双份导致速度翻倍。
        boolean wasRepeating = (lpKey == nav && lpRunnable != null);
        ddRepeatAction = null; // 原生焦点页：清掉数据驱动动作，走注入原生键
        if (longPressAllowed(nav)) startLongPressNav(nav);
        else stopLongPressNav();
        if (!wasRepeating) injectNativeKey(JOY.equals(src) && nav == KeyEvent.KEYCODE_BACK
                ? KeyEvent.KEYCODE_BUTTON_B : nav);
    }

    private boolean canExitSelectByBack() {
        return !hasSelPlayerOk();
    }

    /** 选角页返回键：该设备若已认领角色则先取消认领并让光标回到上一步的人物；否则在满足退出条件时退出选角页。
     *  所有返回都回到上一步的位置。按 OK 认领后光标自动跳到右下角开始键，
     *  此时按返回=撤销认领，光标必须回到刚才认领的那个玩家档案上（不是停在开始键）。 */
    private void selectBack(String src, int pid) {
        boolean claimed = false;
        int claimedCoach = -1;
        for (SelPlayer p : selPlayers) {
            if (p.src.equals(src) && p.pid == pid && p.coach >= 0) {
                claimed = true; claimedCoach = p.coach; break;
            }
        }
        if (claimed) {
            onPlayerSelect(src, -1, pid);   // 取消本设备认领（名牌保留、去 OK）
            // 回到上一步：焦点从功能栏「开始」回到玩家档案行，并落在刚认领的那个人物上。
            selRow = 0;
            if (claimedCoach >= 0 && claimedCoach < selectNumCoach) selFocus = claimedCoach;
            refreshSelFocus();
        } else if (canExitSelectByBack()) {
            exitSelectScreen();                  // 无人认领：退出选角页
        } else {
            // 有人已 OK 认领：别人按返回也不能退回上一界面，需先让认领者取消认领。
            Toast.makeText(this, "已有玩家确认，请先取消其认领", Toast.LENGTH_SHORT).show();
        }
    }

    /** 退出选角页，回歌曲列表。物理返回与透传返回共用。 */
    private void exitSelectScreen() {
        if (!inSelectScreen) return;
        inSelectScreen = false;
        selectGen++;
        cancelSelLoadAnims();
        cancelSelectHint();
        cancelSelectCountdown();
        stopStartBtnPulse();
        stopSelBeat();
        returnToSongs();
    }

    /** 当前是否允许方向键长按连发：歌曲/列表/搜索页上下；搜索页额外左右。 */
    private boolean longPressAllowed(int kc) {
        if (active) return false; // 游戏中方向键有其它语义，不连发；其余所有界面统一连发
        boolean vertical = kc == KeyEvent.KEYCODE_DPAD_UP || kc == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean horizontal = kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_DPAD_RIGHT;
        // 长按方向键连续移动焦点。
        return vertical || horizontal;
    }

    private void stopLongPressNav() {
        if (lpRunnable != null) { lpHandler.removeCallbacks(lpRunnable); lpRunnable = null; }
        lpKey = -1;
        ddRepeatAction = null;
    }

    private void armDataRepeat(final int nav, final Runnable action) {
        if (nav == KeyEvent.KEYCODE_DPAD_CENTER || nav == KeyEvent.KEYCODE_ENTER
                || nav == KeyEvent.KEYCODE_BACK) { stopLongPressNav(); return; } // 确认/返回不连发
        if (!longPressAllowed(nav)) { stopLongPressNav(); return; }
        ddRepeatAction = action;
        startLongPressNav(nav); // 内部按 lpKey 去重：物理键重复 DOWN 不重启定时器
    }

    /** 长按连发：DOWN 后延迟 420ms 起每 95ms 注入一次原生键，UP 或切页即停。 */
    private void startLongPressNav(final int kc) {
        if (lpKey == kc && lpRunnable != null) return; // 物理键重复 DOWN：不重启、不重复注入，交给定时器统一节奏
        stopLongPressNav();
        lpKey = kc;
        lpRunnable = new Runnable() {
            @Override public void run() {
                if (lpKey != kc || lpRunnable != this) return;
                if (!longPressAllowed(kc)) { stopLongPressNav(); return; }
                if (ddRepeatAction != null) ddRepeatAction.run(); // 数据驱动页：重复执行同一导航动作
                else injectNativeKey(kc);                          // 原生焦点页：注入原生键
                lpHandler.postDelayed(this, LP_REPEAT_MS);
            }
        };
        lpHandler.postDelayed(lpRunnable, LP_HOLD_DELAY_MS);
    }

    private boolean handleSongKey(int key, boolean down) {
        boolean change = key == KeyEvent.KEYCODE_BUTTON_Y || key == KeyEvent.KEYCODE_Y;
        boolean reverse = key == KeyEvent.KEYCODE_BUTTON_X || key == KeyEvent.KEYCODE_X;
        if (reverse && isFavGridPage() && songGridView.isAttachedToWindow() && !inGameDialog) {
            if (down && songGridView.getCount() > 1) cycleFavSort();
            return true;
        }
        if ((!change && !reverse) || !isSongGridPage() || !songGridView.isAttachedToWindow()
                || inGameDialog) return false;
        if (down) {
            if (change) switchSongMode(songSortMode() == 0 ? 2 : 0);
            else toggleSongSortDesc();
        }
        return true;
    }

    private void toggleSongSortDesc() {
        saveSongSortReverse(!songSortReverse());
        refreshSongOrder();
    }

    private void switchSongMode(int mode) {
        saveSongSortMode(mode);
        refreshSongOrder();
    }

    private void refreshSongOrder() {
        if (adapter == null || currentSongs == null || songGridView == null) return;
        stopLongPressNav();
        applySongSort(currentSongs);
        appliedSortMode = songSortMode();
        adapter.notifyDataSetChanged();
        refreshSongSortTitle();
        GridView grid = songGridView;
        grid.setSelection(0);
        fitSongGridThreeRows(grid, adapter);
        grid.post(() -> {
            if (grid == songGridView && grid.isAttachedToWindow()) {
                grid.requestFocus();
                grid.setSelection(0);
            }
        });
    }

    private void cycleFavSort() {
        int next = (favSortMode() + 1) % FAV_SORT_NAMES.length;
        saveFavSortMode(next);
        if (inFavorites) {
            favoritesScreen(); // 重建：favoriteRefs() 会按新顺序重排
            if (songGridView != null) songGridView.post(() -> songGridView.setSelection(0));
        }
        Toast.makeText(this, "收藏顺序：" + FAV_SORT_NAMES[next], Toast.LENGTH_SHORT).show();
    }

    private void injectNativeKey(int kc) {
        View before = getCurrentFocus();
        int selBefore = -1;
        if (before instanceof android.widget.AdapterView) {
            selBefore = ((android.widget.AdapterView<?>) before).getSelectedItemPosition();
        }
        long now = SystemClock.uptimeMillis();
        dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, kc, 0));
        dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, kc, 0));
        // 手动 dispatchKeyEvent 不经过 ViewRootImpl 的 post-IME 分发，跨 View 的焦点搜索
        // (focusSearch)不会自动发生：方向键只在当前 GridView 内滚动选中项，到边界就被吞掉，
        // 永远到不了左侧导航栏。这里在“焦点 View 和列表选中项都没变化”时补一次焦点搜索。
        int dir = 0;
        if (kc == KeyEvent.KEYCODE_DPAD_LEFT) dir = View.FOCUS_LEFT;
        else if (kc == KeyEvent.KEYCODE_DPAD_RIGHT) dir = View.FOCUS_RIGHT;
        else if (kc == KeyEvent.KEYCODE_DPAD_UP) dir = View.FOCUS_UP;
        else if (kc == KeyEvent.KEYCODE_DPAD_DOWN) dir = View.FOCUS_DOWN;
        if (dir != 0) {
            View after = getCurrentFocus();
            int selAfter = -1;
            if (after instanceof android.widget.AdapterView) {
                selAfter = ((android.widget.AdapterView<?>) after).getSelectedItemPosition();
            }
            if (after == before && selAfter == selBefore) {
                View anchor = (after != null) ? after : getWindow().getDecorView();
                View next = anchor.focusSearch(dir);
                if (next != null && next != anchor && next.isFocusable()) next.requestFocus();
            }
        }
    }

    /** 左右换人：移动该设备玩家的名牌位置 chipPos，并让焦点高亮同步到新位置。 */
    private void moveSelChip(String src, int pid, int delta) {
        SelPlayer me = null;
        for (SelPlayer p : selPlayers) if (p.src.equals(src) && p.pid == pid) { me = p; break; }
        if (me == null) return;
        int cur = me.coach >= 0 ? me.coach : me.chipPos;
        if (cur < 0) cur = (selectNumCoach - 1) / 2;
        int next = (cur + delta + selectNumCoach) % selectNumCoach;
        if (me.coach >= 0) me.coach = next;
        else me.chipPos = next;
        selFocus = next;
        refreshSelFocus();
        refreshSelChips();
    }

    private boolean hasSelPlayerOk() {
        if (selPlayers == null) return false;
        for (SelPlayer p : selPlayers) if (p.coach >= 0) return true;
        return false;
    }

    private void tryStartSelect() {
        if (!inSelectScreen) return;
        if (!hasSelPlayerOk()) return;
        cancelSelectCountdown();

        // 在过场前更新玩家名单，避免前奏显示上一局的名牌。
        preparePlayers();
        // 全曲随机走正常流程（选角→播放→评分页），评分页结束后才随机下一首，不跳过评分。
        // 保留选歌来源和光标位置，供播放结束后返回。
        inSelectScreen = false;
        // 从选角页确认开跳这一刻起进入游玩会话：未认领手柄的按键立即全部屏蔽。
        inPlaySession = true;
        selectGen++;
        cancelSelLoadAnims();
        cancelSelectHint();
        stopStartBtnPulse();
        // 预览音乐不在开歌瞬间停，持续播放到歌曲加载完成（startPlayback）才淡出，
        // 且淡出不恢复 BGM——去掉"预览停→放背景音→放游戏音乐"的中间背景音环节。
        selBeatOn = false; ui.removeCallbacks(selBeatTick); // 只停节拍循环，预览继续播到歌曲加载完成
        // 过场：人物/名牌淡出的同时，封面+歌名放大淡入（盖在游戏背景上）。
        final SongRef startRef = selectRef;
        final ArrayList<View> fadeViews = new ArrayList<>();
        if (selCards != null) for (ImageView iv : selCards) if (iv != null) fadeViews.add(iv);
        if (selCardChipBoxes != null) for (LinearLayout cb : selCardChipBoxes) if (cb != null) fadeViews.add(cb);
        final int startGen = generation;
        prepareSkipEnterAnim = false;
        View preview = null;
        if (startRef != null && selectBgBitmap != null && !selectBgBitmap.isRecycled()
                && gameCoverCache != null && !gameCoverCache.isRecycled() && screenContainer != null) {
            LinearLayout pv = new LinearLayout(this);
            pv.setOrientation(LinearLayout.VERTICAL);
            pv.setGravity(Gravity.CENTER);
            ImageView pc = new ImageView(this);
            pc.setScaleType(ImageView.ScaleType.FIT_XY);
            int cw = dp(480), ch = cw / 2, pad = dp(24);
            // 与准备页同一处理：黑色发光封面，发光从过场淡入第一帧就在。
            // 合成结果缓存下来给准备页直接复用，避免过场移除→准备页异步就位之间空一帧"闪一下"。
            Bitmap glowBmp = glowCover(gameCoverCache, cw, ch, pad, theme.cAccent);
            pc.setImageBitmap(glowBmp);
            prepareCoverGlowCache = glowBmp;
            prepareCoverGlowKey = startRef.idxUid != null && !startRef.idxUid.isEmpty()
                    ? startRef.idxUid : (startRef.name + "|" + startRef.mapDir);
            pv.addView(pc, new LinearLayout.LayoutParams(cw + pad * 2, ch + pad * 2));
            // 三行文字与准备页完全一致：歌名 / 歌手 / 版本，带阴影
            String tt = startRef.idxTitle != null && !startRef.idxTitle.isEmpty() ? startRef.idxTitle : startRef.name;
            ImageView pt = new ImageView(this);
            pt.setScaleType(ImageView.ScaleType.CENTER);
            pt.setImageBitmap(shadowTextBitmap(tt, 30, coverMetaTextColor(), cw, coverMetaTextShadow()));
            LinearLayout.LayoutParams ptp = new LinearLayout.LayoutParams(cw, -2);
            ptp.topMargin = dp(20);
            pv.addView(pt, ptp);
            String ta = startRef.idxArtist != null ? startRef.idxArtist : "";
            ImageView pa = new ImageView(this);
            pa.setScaleType(ImageView.ScaleType.CENTER);
            pa.setImageBitmap(shadowTextBitmap(ta, 20, coverMetaTextColor(), cw, coverMetaTextShadow()));
            pv.addView(pa, new LinearLayout.LayoutParams(cw, -2));
            String tv = startRef.originalName != null && !startRef.originalName.isEmpty() ? startRef.originalName
                    : (startRef.idxOriginal != null && !startRef.idxOriginal.isEmpty() ? startRef.idxOriginal : "");
            ImageView pv3 = new ImageView(this);
            pv3.setScaleType(ImageView.ScaleType.CENTER);
            pv3.setImageBitmap(shadowTextBitmap(tv, 16, coverMetaTextColor(), cw, coverMetaTextShadow()));
            LinearLayout.LayoutParams pvp = new LinearLayout.LayoutParams(cw, -2);
            pvp.topMargin = dp(6);
            pv.addView(pv3, pvp);
            screenContainer.addView(pv, new FrameLayout.LayoutParams(-1, -1));
            pv.bringToFront();
            pv.setAlpha(0f); pv.setScaleX(0.86f); pv.setScaleY(0.86f);
            prepareSkipEnterAnim = true; // 准备页沿用已放大的封面
            preview = pv;
        }
        final View finalPreview = preview;
        ValueAnimator fa = ValueAnimator.ofFloat(0f, 1f);
        fa.setDuration(320);
        fa.addUpdateListener(a -> {
            float v = (Float) a.getAnimatedValue();
            for (View vv : fadeViews) vv.setAlpha(1f - v);
            if (finalPreview != null) {
                finalPreview.setAlpha(v);
                finalPreview.setScaleX(0.86f + 0.14f * v);
                finalPreview.setScaleY(0.86f + 0.14f * v);
            }
        });
        fa.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                // 先让准备页（复用过场封面、已完整就位）建好，再移除过场预览，避免中间空一帧闪一下。
                boolean ok = startGen == generation && startRef != null;
                if (ok) playSong(startRef);
                else prepareSkipEnterAnim = false;
                if (finalPreview != null && finalPreview.getParent() != null)
                    ((ViewGroup) finalPreview.getParent()).removeView(finalPreview);
            }
        });
        fa.start();
    }

    /** 冠军评分层浮层对齐：贴到 screenContainer 右上、歌手行正下方。浮层不占 root 垂直空间，人物卡片不被压矮。
     *  右缘按歌手位图实测右边缘对齐——冠军行各行与歌名/歌手同为 shadowTextBitmap（相同透明边距），
     *  故位图右缘对齐即等于可见文字右缘对齐。 */
    private int selBarNextFocus(int cur) {
        return cur == 0 && selStartBtn != null && selStartBtn.isEnabled() ? 1 : 0;
    }

    private void refreshSelFocus() {

        if (selRow == 0 && selCardViews != null && selFocus < selCardViews.length
                && selCardViews[selFocus] != null && !selCardViews[selFocus].hasFocus()) {
            selCardViews[selFocus].requestFocus();
        }
        if (selCardViews != null) {
            for (int i = 0; i < selCardViews.length; i++) {
                if (!(selCardViews[i] instanceof android.view.View)) continue;
                android.view.View card = selCardViews[i];
                boolean lit = selRow == 0 && i == selFocus;
                for (SelPlayer player : selPlayers) if (player.coach == i) lit = true;
                card.setBackground(selCardBorder(lit));
            }
        }
        Button[] barBtns = { selFavBtn, selStartBtn };

        for (int i = 0; i < barBtns.length; i++) {
            Button b = barBtns[i];
            if (b == null || b.getVisibility() != View.VISIBLE) continue;
            boolean on = selRow == 1 && selBottomFocus == i;
            b.setSelected(on && (i >= 1 ? b.hasFocus() : true));
            if (i < 1) b.animate().scaleX(on ? 1.10f : 1f).scaleY(on ? 1.10f : 1f).setDuration(140).start();
            if (on && !b.hasFocus()) b.requestFocus();
        }
        syncStartBtnPulse();
        // 未认领玩家的胶囊跟随焦点卡移动
        refreshSelChips();
    }

    /** 右下角开始按钮的白粗边/跳动只跟随真实焦点；焦点不在它身上时保持可用态细描边、不跳。 */
    private void syncStartBtnPulse() {
        boolean startOn = selStartBtn != null && selStartBtn.isEnabled() && selStartBtn.hasFocus();
        if (startOn) startStartBtnPulse();
        else stopStartBtnPulse();
    }

    /** 确认舞者后将焦点移至开始跳舞。
     *  单次 requestFocus 可能被系统焦点遍历或按钮启用时序覆盖，当前帧抢一次 + 下一帧兜底一次。 */
    private void focusSelStartBtn() {
        if (selStartBtn == null) return;
        selRow = 1;
        selBottomFocus = 1;
        if (!selStartBtn.isEnabled()) selStartBtn.setEnabled(true);
        Runnable grab = () -> {
            if (!inSelectScreen || selStartBtn == null || !selStartBtn.isEnabled()) return;
            if (!selStartBtn.hasFocus()) selStartBtn.requestFocus();
            refreshSelFocus();
        };
        grab.run();
        ui.post(grab);
    }

    private void selectScreen(SongRef ref) {
        if (joyInput != null && JOY.equals(pendingEntrySrc) && SystemClock.uptimeMillis()-pendingEntryAt < 1200L)
            joyInput.songSelected(pendingEntryPid - 1);
        setMenuMusic(false);
        stopSongPreview(); // 切歌先停上一首预览
        stopPlayback();
        if (selectBgBitmap != null && !selectBgBitmap.isRecycled()) selectBgBitmap.recycle();
        selectBgBitmap = null;
        inSelectScreen = true;
        selectRef = ref;
        cancelSelLoadAnims(); // 上一次页面残留的呼吸动画必须停掉，否则会压住新卡片的淡入
        cancelSelectHint();
        stopSelBeat(); // 上一次选角页背景的跟拍循环必须停掉
        final int gen = ++selectGen;
        int nc = 1;
        try { if (ref.idxCoach != null && !ref.idxCoach.isEmpty()) nc = Integer.parseInt(ref.idxCoach); }
        catch (Exception ignored) {}
        selectNumCoach = Math.max(1, Math.min(6, nc)); // 角色卡数量按舞谱人数，最多6人（预留6人舞蹈）
        selPlayers.clear();
        selNextNo = 0;
        selChipsReady = false; // 人物未升起前不显示名牌
        // 焦点默认落在中间人物：单数正中、双数中间靠左（4人→索引1，即第2个位置）。
        selFocus = (selectNumCoach - 1) / 2;
        selRow = 0;
        pendingEntrySrc = null; pendingEntryPid = -1;
        registerJoyPlayers();
        screen(null);
        status.setVisibility(View.GONE);
        root.setBackgroundColor(Color.TRANSPARENT); // 选角页透出底层全屏游戏背景图

        // 过渡动画①：先用列表页已缓存的封面铺一张暗占位背景（纯内存、零等待、不写磁盘），
        // 真背景从 SMB 读完解码好后淡入替换，用户看到画面逐步清晰而不是黑屏干等。
        selArtBgView = null;
        selPlaceholderBg = null;
        Bitmap placeholder = ref.idxCover != null ? iconCache.get(ref.idxCover) : null;
        if (placeholder != null && !placeholder.isRecycled()) {
            selPlaceholderBg = new ImageView(this);
            selPlaceholderBg.setImageBitmap(placeholder);
            selPlaceholderBg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            selPlaceholderBg.setAlpha(70); // 压暗，避免封面直铺太亮、盖住前景文字
            int pidx = screenContainer.indexOfChild(root);
            if (pidx < 0) pidx = 0;
            screenContainer.addView(selPlaceholderBg, pidx, new FrameLayout.LayoutParams(-1, -1));
        }



        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.TOP);
        top.setPadding(dp(12), dp(8), dp(12), dp(8));
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout songMeta = new LinearLayout(this);
        songMeta.setOrientation(LinearLayout.VERTICAL);
        songMeta.setGravity(Gravity.START | Gravity.TOP);

        final int selMetaShadow = 0xB3000000;
        String t = ref.idxTitle != null && !ref.idxTitle.isEmpty() ? ref.idxTitle : ref.name;
        final ImageView songTitle = new ImageView(this);
        songTitle.setImageBitmap(shadowTextBitmap(t, 22, 0xFFFFFFFF, Integer.MAX_VALUE, selMetaShadow));
        songTitle.setAdjustViewBounds(true);
        String artist = ref.idxArtist != null ? ref.idxArtist : "";
        final ImageView songArtist = new ImageView(this);
        songArtist.setImageBitmap(shadowTextBitmap(artist, 15, 0xFFFFFFFF, Integer.MAX_VALUE, selMetaShadow));
        songArtist.setAdjustViewBounds(true);
        songMeta.addView(songTitle, new LinearLayout.LayoutParams(-2, -2));
        // 两张文字位图各带上下 12dp 透明边距，负 margin 抵消相邻透明边得到紧凑行距。
        songMeta.addView(songArtist, new LinearLayout.LayoutParams(-2, -2) {
            { topMargin = dp(-14); }
        });
        top.addView(songMeta, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView heading = text("选择舞者", 25);
        heading.setTextColor(Color.WHITE);
        heading.setShadowLayer(dp(5),0,dp(2),0x99000000);
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        top.addView(heading, new LinearLayout.LayoutParams(dp(180), dp(62)));
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        // ===== 中部：教练立绘大图卡（可左右选、确认认领）=====
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(Gravity.CENTER);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        cards.setGravity(Gravity.CENTER);
        body.addView(cards, new LinearLayout.LayoutParams(-1, -1));
        selCards = new ImageView[selectNumCoach];
        selCardEchoes = new ImageView[selectNumCoach];
        selCardChipBoxes = new LinearLayout[selectNumCoach];
        selCardViews = new android.view.View[selectNumCoach];
        for (int i = 0; i < selectNumCoach; i++) {
            final int idx = i;
            FrameLayout card = new FrameLayout(this);
            card.setPadding(dp(4), dp(4), dp(4), dp(4));
            card.setClickable(true);
            card.setFocusable(true);
            card.setOnClickListener(v -> { selFocus = idx; refreshSelFocus(); });
            // 名牌卡只认自己的手柄：焦点落到哪张卡绝不移动任何玩家的名牌。
            // 名牌位置只由 moveSelChip(src,pid,…) 按设备独立修改。
            card.setOnFocusChangeListener((v, has) -> {
                if (!has || !inSelectScreen) return;
                selRow = 0;
                selFocus = idx;
                refreshSelFocus(); // 焦点回到卡片行：清掉功能栏残留的高亮/放大
            });
            // “哒”影子层：与前景同一张立绘，放在下层，节拍 tick 里放大淡出。
            ImageView echo = new ImageView(this);
            echo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            echo.setAlpha(0f);
            card.addView(echo, new FrameLayout.LayoutParams(-1, -1));
            selCardEchoes[i] = echo;
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            // 加载中：角色卡占位做缓慢呼吸，让"正在读图"肉眼可见；真图到位后立刻停掉并淡入。
            card.setBackground(selCardBorder(false)); // 无黑底，仅焦点描边
            iv.setAlpha(0.35f);
            ValueAnimator pulse = ValueAnimator.ofFloat(0.28f, 0.72f, 0.28f);
            pulse.setDuration(1100);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.addUpdateListener(a -> { if (iv.getParent() != null) iv.setAlpha((Float) a.getAnimatedValue()); });
            selLoadAnims.add(pulse);
            pulse.start();
            card.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            // 玩家胶囊容器：贴在这张玩家档案靠下位置，多人竖着排一列
            LinearLayout chipBox = new LinearLayout(this);
            chipBox.setOrientation(LinearLayout.VERTICAL);
            chipBox.setGravity(Gravity.CENTER_HORIZONTAL);
            card.addView(chipBox, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            // 1-3人：等宽均分。4-6人：先占位，布局完成后按固定宽度+负margin层叠。
            cards.addView(card, new LinearLayout.LayoutParams(0, -1, selectNumCoach <= 3 ? 1f : 0f));
            selCards[i] = iv;
            selCardChipBoxes[i] = chipBox;
            selCardViews[i] = card;
        }

        // 4-6人排版：卡片保持3人时的大小（父容器宽/3），从左向右缩进重叠，
        // 左边最前（z 最高）、右边最后；整排正好铺满容器宽。1-3人不改。
        if (selectNumCoach >= 4) {
            final int nCards = selectNumCoach;
            cards.setVisibility(android.view.View.INVISIBLE);
            cards.post(() -> {
                int parentW = cards.getWidth();
                if (parentW <= 0) { cards.setVisibility(android.view.View.VISIBLE); return; }
                int cardW = parentW / 3;              // 固定为 3 人时的单卡宽度
                int step = (parentW - cardW) / (nCards - 1); // 相邻卡左边缘间距，整排铺满
                for (int i = 0; i < nCards; i++) {
                    android.view.View card = selCardViews[i];
                    if (card == null) continue;
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW, -1);
                    lp.leftMargin = i == 0 ? 0 : step - cardW; // 负 margin 实现重叠
                    card.setLayoutParams(lp);
                    card.setZ(nCards - i);            // 左边卡在上层
                }
                cards.setVisibility(android.view.View.VISIBLE);
            });
        }

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.TRANSPARENT);
        // 高亮按钮会放大 10%，关掉裁切并让父容器也不裁切，否则最左/最右按钮发光描边会被切断
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        root.setClipChildren(false);
        root.addView(bar, new LinearLayout.LayoutParams(-1, dp(66)));

        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        selFavBtn = button("");
        selFavBtn.setPadding(0,0,0,0);
        selFavBtn.setMinimumWidth(0);
        bar.addView(selFavBtn, new LinearLayout.LayoutParams(dp(theme.selBtnH), dp(theme.selBtnH)));

        selFavBtn.setOnFocusChangeListener((v, has) -> { if (has && inSelectScreen) { selRow = 1; selBottomFocus = 0; refreshSelFocus(); } });
        selFavBtn.setOnClickListener(v -> { toggleFavoriteRef(ref); refreshSelectUi(); });

        // 开始按钮包一层 FrameLayout：下层放"哒"扩散光晕，上层是按钮本体。
        FrameLayout startWrap = new FrameLayout(this);
        startWrap.setClipChildren(false);
        startBtnEcho = new View(this);
        startBtnEcho.setBackground(startBtnActiveBg());
        startBtnEcho.setAlpha(0f);
        startWrap.addView(startBtnEcho, new FrameLayout.LayoutParams(-1, -1));
        selStartBtn = button(theme.selStartText);
        try { selStartBtn.setDefaultFocusHighlightEnabled(false); } catch (Throwable ignored) {}
        selStartBtn.setTextSize(theme.selBtnTextSp);
        selStartBtn.setEnabled(false);
        startWrap.addView(selStartBtn, new FrameLayout.LayoutParams(-1, -1));
        // 留右边距，避免高亮放大后右侧描边被屏幕边缘裁掉
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(dp(theme.selStartBtnW), dp(theme.selBtnH));
        startLp.leftMargin = dp(18); startLp.rightMargin = dp(12);
        bar.addView(startWrap, startLp);
        selStartBtn.setOnFocusChangeListener((v, has) -> { if (has && inSelectScreen) { selRow = 1; selBottomFocus = 1; refreshSelFocus(); } });
        selStartBtn.setOnClickListener(v -> tryStartSelect());

        selBottomFocus = 0;
        refreshSelectUi();
        startSelectHint(gen); // 提示先出来，图片在后台同时预加载
        startSelectCountdown(gen); // 全曲随机模式：启动15秒实时倒计时

        // 异步读背景与角色立绘，不阻塞页切换。
        // 不做任何跨页面缓存：每次进选角页都从歌曲包重新读文件，用户替换图片后返回再点歌立刻生效。
        // 提速：读字节串行(ipk 非线程安全)、解码并行(CPU 密集)、解码后立即降采样（背景长边1280/立绘480）。
        artWork.execute(() -> {
            final byte[][] bgBytes = new byte[1][];
            final byte[][] chBytes = new byte[selectNumCoach][];
            Ipk ipk = null;
            try {
                ipk = open(ref);
                try { bgBytes[0] = ipk.read(entry(ipk, ref, "map_bkg.tga.ckd"), 4_000_000); }
                catch (Exception ignored) {}
                for (int i = 0; i < selectNumCoach; i++) {
                    try { chBytes[i] = ipk.read(entry(ipk, ref, "coach_" + (i + 1) + ".tga.ckd"), 4_000_000); }
                    catch (Exception ignored) {}
                }
                // 顺带读游戏包原图封面（同一 IPK 会话，零额外开包）：准备页用它替代列表缩略图，画质更好。
                try {
                    Bitmap gc = cover(ipk, ref);
                    if (gc != null) {
                        Bitmap small = scaleLongEdge(gc, 1280);
                        if (small != gc) gc.recycle();
                        gameCoverCache = small;
                        gameCoverCacheKey = ref.idxUid != null && !ref.idxUid.isEmpty()
                                ? ref.idxUid : (ref.name + "|" + ref.mapDir);
                    }
                } catch (Exception ignored) {}
            } catch (Exception e) {
                Log.w(TAG, "selectScreen read: " + e.getMessage());
            } finally { if (ipk != null) try { ipk.close(); } catch (Exception ignored) {} }

            int need = 0;
            if (bgBytes[0] != null) need++;
            for (int i = 0; i < selectNumCoach; i++) if (chBytes[i] != null) need++;
            if (need == 0) {
                ui.post(() -> showSelectArt(gen, null, new Bitmap[selectNumCoach]));
                return;
            }
            final Bitmap[] outBg = new Bitmap[1];
            final Bitmap[] outCh = new Bitmap[selectNumCoach];
            final AtomicInteger done = new AtomicInteger(need);
            Runnable oneDone = () -> {
                if (done.decrementAndGet() == 0) {
                    ui.post(() -> {
                        if (gen != selectGen || !inSelectScreen) {
                            recycleSelectArt(outBg[0], outCh);
                            if (outBg[0] == selectBgBitmap) selectBgBitmap = null;
                            return;
                        }
                        showSelectArt(gen, outBg[0], outCh);
                    });
                }
            };
            if (bgBytes[0] != null) artWork.execute(() -> {
                try {
                    Bitmap raw = decodeArt(bgBytes[0]);
                    Bitmap bg = scaleLongEdge(raw, 1280);
                    if (raw != bg) raw.recycle();
                    outBg[0] = bg;
                } catch (Exception ignored) {}
                oneDone.run();
            });
            for (int i = 0; i < selectNumCoach; i++) {
                if (chBytes[i] == null) continue;
                final int ci = i;
                artWork.execute(() -> {
                    try {
                        Bitmap raw = decodeArt(chBytes[ci]);
                        Bitmap small = scaleLongEdge(raw, 480);
                        if (raw != small) raw.recycle();
                        outCh[ci] = small;
                    } catch (Exception ignored) {}
                    oneDone.run();
                });
            }
        });
        refreshSelFocus();

    }

    /** 选角页贴背景/立绘（主线程调用）。gen 校验防止快速切歌时旧图贴到新页。 */
    private void showSelectArt(int gen, Bitmap bg, Bitmap[] ch) {
        if (gen != selectGen || !inSelectScreen) return;
        if (bg != null && !bg.isRecycled()) {
            ImageView bgi = new ImageView(this);
            bgi.setImageBitmap(bg);
            bgi.setScaleType(ImageView.ScaleType.CENTER_CROP);
            // 先藏好：等提示淡出、人物升起那一刻，再和人物一起从两侧向内收拢淡入
            bgi.setAlpha(0f);
            bgi.setScaleX(1.35f); // 初始横向放大→收拢到1，视觉上从两侧向中间聚拢
            bgi.setScaleY(1.12f);
            // 插在 root 之下、占位背景之上：视频背景 < 占位封面 < 游戏背景图 < root(UI)。
            int idx = screenContainer.indexOfChild(root);
            if (idx < 0) idx = screenContainer.getChildCount();
            screenContainer.addView(bgi, idx, new FrameLayout.LayoutParams(-1, -1));
            selArtBgView = bgi;
            selectBgBitmap = bg; // 过场期间继续用这张已解码的游戏背景
        }
        cancelSelLoadAnims(); // 呼吸占位停掉：人物先藏起来，等提示淡出后再从底部入场
        for (int i = 0; i < ch.length && i < selCards.length; i++) {
            if (selCards[i] != null) {
                selCards[i].setAlpha(0f);
                selCards[i].setTranslationY(dp(56));
            }
        }
        finishSelectHint(gen, () -> revealSelectCards(gen, ch));
    }

    /** 提示淡出后：人物 0.5s 从底部上移 + 淡入；背景同时从两侧向内收拢淡入。 */
    private void revealSelectCards(int gen, Bitmap[] ch) {
        if (gen != selectGen || !inSelectScreen) return;
        // 背景与人物同一时刻入场：横向从 1.35→1（两侧向内）、纵向 1.12→1，alpha 0→0.84
        final ImageView bgv = selArtBgView;
        final ImageView toRemove = selPlaceholderBg;
        if (bgv != null && bgv.getParent() == screenContainer) {
            ValueAnimator ba = ValueAnimator.ofFloat(0f, 1f);
            ba.setDuration(700);
            ba.addUpdateListener(a -> {
                float v = (Float) a.getAnimatedValue();
                bgv.setAlpha(v * (215f / 255f));
                bgv.setScaleX(1.35f - 0.35f * v);
                bgv.setScaleY(1.12f - 0.12f * v);
            });
            ba.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    bgv.setAlpha(215f / 255f);
                    bgv.setScaleX(1f); bgv.setScaleY(1f);
                    if (toRemove != null && toRemove.getParent() == screenContainer)
                        screenContainer.removeView(toRemove);
                    if (selPlaceholderBg == toRemove) selPlaceholderBg = null;
                    if (gen == selectGen && inSelectScreen) startSelBeat(); // 入场完成→跟拍跳动
                }
            });
            ba.start();
            // 兜底：动画未跑时强制到位（切页竞争时 gen 校验已在上面挡掉）
            bgv.postDelayed(() -> {
                if (bgv.getParent() == screenContainer) {
                    bgv.setAlpha(215f / 255f); bgv.setScaleX(1f); bgv.setScaleY(1f);
                    if (toRemove != null && toRemove.getParent() == screenContainer)
                        screenContainer.removeView(toRemove);
                    if (selPlaceholderBg == toRemove) selPlaceholderBg = null;
                    if (gen == selectGen && inSelectScreen) startSelBeat();
                }
            }, 900);
        } else if (toRemove != null && toRemove.getParent() == screenContainer) {
            // 无背景图：直接移除占位
            screenContainer.removeView(toRemove);
            selPlaceholderBg = null;
        }
        for (int i = 0; i < ch.length && i < selCards.length; i++) {
            final ImageView iv = selCards[i];
            if (iv == null) continue;
            if (ch[i] != null && !ch[i].isRecycled()) {
                iv.setImageBitmap(ch[i]);
                if (selCardEchoes != null && i < selCardEchoes.length && selCardEchoes[i] != null)
                    selCardEchoes[i].setImageBitmap(ch[i]); // 哒层用同一张立绘
            }
            final float fromY = dp(56);
            iv.setAlpha(0f);
            iv.setTranslationY(fromY);
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(500);
            anim.setStartDelay(i * 60L);
            anim.addUpdateListener(a -> {
                float v = (Float) a.getAnimatedValue();
                iv.setAlpha(v);
                iv.setTranslationY(fromY * (1f - v));
            });
            anim.start();
            // 兜底：动画未跑/切页竞争时强制完全显示，绝不停在透明。
            iv.postDelayed(() -> {
                if (gen == selectGen && inSelectScreen) {
                    anim.cancel();
                    iv.setAlpha(1f);
                    iv.setTranslationY(0f);
                }
            }, 620L + i * 60L);
        }
        // 人物全部升起后才允许贴玩家名牌：在此之前 chipBox 保持空，避免空白卡先亮名牌。
        final long chipsDelay = 640L + ch.length * 60L;
        ui.postDelayed(() -> {
            if (gen == selectGen && inSelectScreen) {
                selChipsReady = true;
                refreshSelChips();
            }
        }, chipsDelay);
    }

    /**
    private static Bitmap scaleLongEdge(Bitmap src, int maxEdge) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        int longest = Math.max(w, h);
        if (longest <= maxEdge) return src;
        float s = maxEdge / (float) longest;
        return Bitmap.createScaledBitmap(src, Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true);
    }

    /** 切页竞争：解码完成但页面已换，立即回收本次解码的位图，避免无缓存后内存堆积。 */
    private static void recycleSelectArt(Bitmap bg, Bitmap[] ch) {
        if (bg != null && !bg.isRecycled()) bg.recycle();
        if (ch != null) for (Bitmap b : ch) if (b != null && !b.isRecycled()) b.recycle();
    }

    /** 停止角色卡加载呼吸动画（真图到位或离开页面时调用）。 */
    private void cancelSelLoadAnims() {
        for (ValueAnimator a : selLoadAnims) {
            try { a.cancel(); } catch (Exception ignored) {}
        }
        selLoadAnims.clear();
    }

    /** 取消居中提示的淡入淡出与定时任务，离页时调用。 */
    private void cancelSelectHint() {
        for (ValueAnimator a : selHintAnims) {
            try { a.cancel(); } catch (Exception ignored) {}
        }
        selHintAnims.clear();
        for (Runnable r : selHintPosts) ui.removeCallbacks(r);
        selHintPosts.clear();
        if (selHintOverlay != null) {
            Object p = selHintOverlay.getParent();
            if (p instanceof ViewGroup) ((ViewGroup) p).removeView(selHintOverlay);
            selHintOverlay = null;
        }
        cancelSelectCountdown();
    }

    /** 快速模式倒计时结束时，用已连接的手柄认领角色。 */
    private void startSelectCountdown(int gen) {
        cancelSelectCountdown();
        if (!fromQuickNav || !inSelectScreen || screenContainer == null) return;
        final int[] left = {theme.countdownSeconds};
        TextView tv = new TextView(this);
        tv.setText(theme.countdownSeconds + " " + theme.countdownText);
        tv.setTextSize(theme.countdownTextSp);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setTextColor(theme.countdownTextColor);
        tv.setBackground(songSurface(theme.countdownBgColor, 20));
        tv.setPadding(dp(16), dp(8), dp(16), dp(8));
        tv.setFocusable(false);
        tv.setClickable(false);
        selCountdownTv = tv;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        lp.topMargin = dp(28);
        lp.rightMargin = dp(30);
        screenContainer.addView(tv, lp);
        selCountdownEndAt = SystemClock.uptimeMillis() + theme.countdownSeconds * 1000L;
        selCountdownRun = new Runnable() {
            @Override public void run() {
                if (!inSelectScreen || gen != selectGen || !fromQuickNav) { cancelSelectCountdown(); return; }
                if (backgrounded || pairing != null) {
                    selCountdownEndAt = SystemClock.uptimeMillis()+left[0]*1000L;
                    ui.postDelayed(this,theme.countdownRefreshMs);
                    return;
                }
                long remain = selCountdownEndAt - SystemClock.uptimeMillis();
                if (remain <= 0) {
                    cancelSelectCountdown();
                    autoConfirmAndStart();
                    return;
                }
                left[0] = (int) ((remain + 999) / 1000);
                if (selCountdownTv != null) selCountdownTv.setText(left[0] + " " + theme.countdownText);
                ui.postDelayed(this, theme.countdownRefreshMs); // 皮肤可配刷新间隔，跳秒及时
            }
        };
        ui.post(selCountdownRun);
    }

    /** 取消选角页倒计时并移除提示。 */
    private void cancelSelectCountdown() {
        if (selCountdownRun != null) { ui.removeCallbacks(selCountdownRun); selCountdownRun = null; }
        if (selCountdownTv != null) {
            Object p = selCountdownTv.getParent();
            if (p instanceof ViewGroup) ((ViewGroup) p).removeView(selCountdownTv);
            selCountdownTv = null;
        }
    }

    private void autoConfirmAndStart() {
        if (!inSelectScreen) return;
        boolean anyClaimed = false;
        for (SelPlayer p : selPlayers) if (p.coach >= 0) { anyClaimed = true; break; }
        if (!anyClaimed && selFocus >= 0 && selFocus < selectNumCoach) {
            for (int side = 0; side < joyOnline.length; side++) {
                if (joyOnline[side]) {
                    onPlayerSelect(JOY, selFocus, side + 1);
                    break;
                }
            }
        }
        tryStartSelect();
    }

    /**
     * 霓虹发光大字：外层蓝色柔光 → 贴身蓝色实描边 → 白色实心核心字。
     * 蓝边蓝发光统一用主题色 cAccent，字恒为白。
     * 不用 setShadowLayer（小米6.0 原生 SIGSEGV），也不用 BlurMaskFilter（这台电视糊成一团）。
     * 纯 Canvas 描边叠加，边缘锐利、层次干净。
     */
    private Bitmap glowHintBitmap(String s) {
        float size = dp(theme.hintTextSp);
        android.graphics.Typeface tf = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        Paint m = new Paint(Paint.ANTI_ALIAS_FLAG);
        m.setTextSize(size);
        m.setTypeface(tf);
        float w = m.measureText(s);
        Paint.FontMetrics fm = m.getFontMetrics();
        int glow = dp(26);
        int pad = glow + dp(10);
        int bw = Math.max(1, (int) Math.ceil(w) + pad * 2);
        int bh = Math.max(1, (int) Math.ceil(fm.descent - fm.ascent) + pad * 2);
        Bitmap out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        float x = pad, y = pad - fm.ascent;

        Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        halo.setTypeface(tf);
        halo.setTextSize(size);
        halo.setStyle(Paint.Style.STROKE);
        halo.setStrokeJoin(Paint.Join.ROUND);
        halo.setStrokeCap(Paint.Cap.ROUND);
        // 三层蓝色柔光：由外向内，宽度递减、透明度递增，只用一个色相，干净不花。
        int[] glowColors = {
                withAlpha(theme.cAccent, 40),
                withAlpha(theme.cAccent, 95),
                withAlpha(theme.cAccent, 155)
        };
        float[] glowWidths = { dp(24), dp(16), dp(9) };
        for (int i = 0; i < glowColors.length; i++) {
            halo.setColor(glowColors[i]);
            halo.setStrokeWidth(glowWidths[i]);
            c.drawText(s, x, y, halo);
        }
        // 贴身实心蓝描边：一圈干净的主题蓝边，把白字从光晕里勾勒出来。
        halo.setColor(theme.cAccent);
        halo.setStrokeWidth(dp(5));
        c.drawText(s, x, y, halo);
        // 白色实心核心字，清晰锐利（皮肤 loadingHint.textColor 可配，缺省白）。
        Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
        core.setTypeface(tf);
        core.setTextSize(size);
        core.setColor(theme.hintTextColor);
        c.drawText(s, x, y, core);
        return out;
    }

    /** 封面/准备页文字色：皮肤 cover.textColor 可覆盖，缺省跟随 colors.text。 */
    private int coverTextColor() {
        return theme.coverTextColor >= 0 ? theme.coverTextColor : theme.cText;
    }

    /** 歌曲封面下方三行（标题/歌手/版本）文字配色，全部读 skin.json 的 cover 段：
     *  有背景图用 metaHasBg*，无背景图用 metaNoBg*；无背景图文字色配 -1(自动)时按过渡色 blackColor 亮度取色，
     *  无背景图阴影色配 -1(自动)时跟随 cover.textShadowColor。 */
    private boolean prepareHasBg() {
        return selectBgBitmap != null && !selectBgBitmap.isRecycled();
    }
    private int coverMetaTextColor() {
        if (prepareHasBg()) return theme.coverMetaHasBgTextColor;
        return theme.coverMetaNoBgTextColor >= 0
                ? theme.coverMetaNoBgTextColor : readableOn(theme.blackColor);
    }
    private int coverMetaTextShadow() {
        if (prepareHasBg()) return theme.coverMetaHasBgShadowColor;
        return theme.coverMetaNoBgShadowColor >= 0
                ? theme.coverMetaNoBgShadowColor : theme.coverTextShadowColor;
    }

    /** 带阴影的文字位图：偏移半透明黑字做阴影 + 实心主字，避开会崩溃的 setShadowLayer。 */
    private Bitmap shadowTextBitmap(String s, int sizeDp, int color) {
        return shadowTextBitmap(s, sizeDp, color, Integer.MAX_VALUE);
    }

    /** 可指定阴影色：选角页右上角歌名/歌手锁死白字+深黑阴影，不随主题变。 */
    private Bitmap shadowTextBitmap(String s, int sizeDp, int color, int maxWPx, int shadowColor) {
        return shadowTextBitmapImpl(s, sizeDp, color, maxWPx, shadowColor);
    }

    /** 限宽版：文字总宽超过 maxWPx 时等比缩小字号，避免长歌名/歌手在固定宽度 ImageView 里被裁切。 */
    private Bitmap shadowTextBitmap(String s, int sizeDp, int color, int maxWPx) {
        return shadowTextBitmapImpl(s, sizeDp, color, maxWPx, theme.coverTextShadowColor);
    }

    private Bitmap shadowTextBitmapImpl(String s, int sizeDp, int color, int maxWPx, int shadowColor) {
        android.graphics.Typeface tf = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        float size = dp(sizeDp);
        Paint m = new Paint(Paint.ANTI_ALIAS_FLAG);
        m.setTextSize(size); m.setTypeface(tf);
        float w = m.measureText(s);
        int sh = dp(2);
        int pad = dp(10) + sh;
        int avail = maxWPx - pad * 2;
        if (avail > 0 && w > avail) {
            size = Math.max(6f, size * avail / w);
            m.setTextSize(size);
            w = m.measureText(s);
        }
        Paint.FontMetrics fm = m.getFontMetrics();
        int bw = Math.max(1, (int) Math.ceil(w) + pad * 2);
        int bh = Math.max(1, (int) Math.ceil(fm.descent - fm.ascent) + pad * 2);
        Bitmap out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        float x = pad, y = pad - fm.ascent;
        // 柔和半透明过渡阴影：软件 Canvas + BlurMaskFilter 羽化（同 glowCover，稳定生效），
        // 边缘由深到浅自然过渡，偏移 dp(2)，alpha 已随阴影色半透明。
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setTextSize(size); shadow.setTypeface(tf); shadow.setColor(shadowColor);
        shadow.setMaskFilter(new BlurMaskFilter(dp(3), BlurMaskFilter.Blur.NORMAL));
        c.drawText(s, x + sh, y + sh, shadow);
        Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
        core.setTextSize(size); core.setTypeface(tf); core.setColor(color);
        c.drawText(s, x, y, core);
        // 关键：位图像素已按当前 density 生成（dp），若再保留默认 density=160，
        // ImageView 会按 density 二次缩放 → 占屏比随分辨率变化（density 平方效应）。
        // 设为 NONE 让 ImageView 以原始像素显示，保证任意分辨率下占屏比恒定。
        out.setDensity(Bitmap.DENSITY_NONE);
        return out;
    }

    /** 进选角页：随机提示 0.5s 淡入，白色发光大字，无底板。 */
    private void startSelectHint(int gen) {
        cancelSelectHint();
        selectStartMs = SystemClock.uptimeMillis();
        ImageView hint = new ImageView(this);
        hint.setImageBitmap(glowHintBitmap("正在准备舞台"));
        hint.setAdjustViewBounds(true);
        hint.setAlpha(0f);
        hint.setFocusable(false);
        hint.setClickable(false);
        selHintOverlay = hint;
        screenContainer.addView(hint, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        ValueAnimator in = ValueAnimator.ofFloat(0f, 1f);
        in.setDuration(theme.hintFadeInMs);
        in.addUpdateListener(a -> { if (hint.getParent() != null) hint.setAlpha((Float) a.getAnimatedValue()); });
        selHintAnims.add(in);
        in.start();
        Runnable guard = () -> { if (gen == selectGen && inSelectScreen && hint.getParent() != null) hint.setAlpha(1f); };
        selHintPosts.add(guard);
        ui.postDelayed(guard, theme.hintFadeInMs + 120);
    }

    /** 人物图就绪：提示淡出与人物上升同时进行（重叠 0.5s）。 */
    private void finishSelectHint(int gen, Runnable after) {
        // 保证淡入至少被看到 0.5s，避免秒加载时提示一闪而过
        long delay = Math.max(0L, theme.hintMinShowMs - (SystemClock.uptimeMillis() - selectStartMs));
        Runnable go = () -> {
            if (gen != selectGen || !inSelectScreen) {
                if (after != null) ui.post(after);
                return;
            }
            // 人物上升：与下面文字淡出同一时刻开始
            if (after != null) after.run();
            final ImageView hv = selHintOverlay;
            if (hv == null) return;
            final boolean[] removed = new boolean[1];
            Runnable remove = () -> {
                if (removed[0]) return;
                removed[0] = true;
                if (selHintOverlay == hv) selHintOverlay = null;
                Object p = hv.getParent();
                if (p instanceof ViewGroup) ((ViewGroup) p).removeView(hv);
            };
            ValueAnimator out = ValueAnimator.ofFloat(hv.getAlpha(), 0f);
            out.setDuration(theme.hintFadeOutMs);
            out.addUpdateListener(a -> hv.setAlpha((Float) a.getAnimatedValue()));
            out.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) { remove.run(); }
            });
            selHintAnims.add(out);
            out.start();
            Runnable guard = remove;
            selHintPosts.add(guard);
            ui.postDelayed(guard, theme.hintFadeOutMs + 120);
        };
        selHintPosts.add(go);
        ui.postDelayed(go, delay);
    }

    /**
     * 名牌默认显示位置：
     * 单人歌曲(仅1个角色)：所有人只能贴中间(0)；
     * 玩家1：数字规则位置 (n-1)/2 —— 双人左0、三人中1、四人左1、五人中2；
     * 其余玩家：多人模式随机分配，优先挑还没被占用的位置，避免重叠。
     */
    private int assignChipPos(int no) {
        if (selectNumCoach <= 1) return 0;
        int def = (selectNumCoach - 1) / 2;
        if (no == 1) return def;
        boolean[] used = new boolean[selectNumCoach];
        for (SelPlayer q : selPlayers) if (q.chipPos >= 0 && q.chipPos < selectNumCoach) used[q.chipPos] = true;
        java.util.ArrayList<Integer> free = new java.util.ArrayList<>();
        for (int i = 0; i < selectNumCoach; i++) if (!used[i]) free.add(i);
        if (free.isEmpty()) return new Random().nextInt(selectNumCoach);
        return free.get(new Random().nextInt(free.size()));
    }

    /** 某张玩家档案是否已被别的玩家占用。 */
    private boolean cardTaken(String cardId, String src, int pid) {
        if (cardId == null || cardId.isEmpty()) return false;
        for (SelPlayer p : selPlayers) {
            if (src != null && p.src.equals(src) && p.pid == pid) continue; // 自己不算占用
            if (cardId.equals(p.cardId)) return true;
        }
        // 选角页阶段 roundPlayers 可能是上一局残留，不能拿来判断占用；只在游戏/评分阶段看它。
        if (!inSelectScreen) {
            for (RoundPlayer sp : roundPlayers) {
                if (src != null && sp.src.equals(src) && sp.pid == pid) continue;
                if (cardId.equals(sp.cardId)) return true;
            }
        }
        return false;
    }

    /** 从 startIdx 起循环找第一张没被占用的玩家档案；全被占满返回 null。 */
    private PlayerCard freeCardFrom(int startIdx, String src, int pid) {
        if (playerCards.isEmpty()) return null;
        int n = playerCards.size();
        int start = ((startIdx % n) + n) % n;
        for (int k = 0; k < n; k++) {
            PlayerCard c = playerCards.get((start + k) % n);
            if (!cardTaken(c.id, src, pid)) return c;
        }
        return null;
    }

    /** X 切换到下一个空闲档案，确认角色后锁定本局档案。 */
    private void switchSelCharacter(String src, int pid) {
        if (playerCards.isEmpty()) return;
        SelPlayer player = ensureSelPlayer(src, pid);
        if (player.coach >= 0) return;
        int index = playerCards.indexOf(findCard(player.cardId));
        PlayerCard card = freeCardFrom(index + 1, src, pid);
        if (card == null) assignGuestCard(player);
        else {
            player.cardId = card.id;
            player.name = card.name;
            player.color = card.color;
            player.avatar = card.avatar;
        }
        refreshSelectUi();
    }

    /** 设备第一次按键时先登记为"未认领玩家"（coach=-1），玩家档案上显示玩家名、无 OK；确认后才贴 OK。 */
    private SelPlayer ensureSelPlayer(String src, int pid) {

        for (SelPlayer p : selPlayers) if (p.src.equals(src) && p.pid == pid) return p;
        SelPlayer p = new SelPlayer();
        p.src = src; p.pid = pid; p.coach = -1;
        p.no = ++selNextNo;
        PlayerCard card = freeCardFrom(selPlayers.size(), null, -1);
        if (card != null) {
            p.cardId = card.id; p.name = card.name; p.color = card.color; p.avatar = card.avatar;
        } else {
            // 卡库为空(首启0张/或全被占)时发临时卡，玩出成绩才转正落盘；昵称「舞者+数字」。
            assignGuestCard(p);
        }
        p.chipPos = assignChipPos(p.no);
        selPlayers.add(p);
        return p;
    }

    /** 无可用档案时的临时玩家：不落盘、昵称「舞者+数字」，本局拿到成绩(>0)才在结算转正成正式卡。 */
    private void assignGuestCard(SelPlayer p) {
        p.name = "舞者" + p.no;
        p.cardId = "tmp_" + p.no + "_" + System.currentTimeMillis();
        p.color = CARD_PALETTE[(p.no - 1) % CARD_PALETTE.length];
        p.avatar = null;
    }

    /** 收到选角帧：一个设备=一名玩家；同一 coach 可被多人选。coach<0 表示该设备取消。 */
    private void onPlayerSelect(String src, int coach, int pid) {
        if (!inSelectScreen || coach >= selectNumCoach) return;
        cancelSelectCountdown();
        SelPlayer player = ensureSelPlayer(src, pid);
        if (coach < 0 && player.coach >= 0) player.chipPos = player.coach;
        player.coach = coach;
        refreshSelectUi();
        refreshSelFocus();
        if (JOY.equals(src)) Log.i("DanceJoy", "player=" + pid + " coach=" + coach);
    }
    private PlayerCard findCard(String cardId) {
        for (PlayerCard c : playerCards) if (cardId != null && cardId.equals(c.id)) return c;
        return null;
    }

    /** 角色卡无底色、无描边：焦点不画任何彩色框，人物直接透出背景。 */
    private Drawable selCardBorder(boolean focused) {
        if (!focused || Build.VERSION.SDK_INT < 26) return new ColorDrawable(Color.TRANSPARENT);
        android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
        ring.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        ring.setColor(0x4448cfff);
        ring.setStroke(dp(2), 0xff82efff);
        return new android.graphics.drawable.InsetDrawable(ring,0.17f,0.79f,0.17f,0.115f);
    }

    /** 圆角矩形背景（用于"开始游戏"按钮）。 */
    private Drawable roundRect(int color) {
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        gd.setCornerRadius(dp(28));
        gd.setColor(color);
        return gd;
    }

    private Drawable selBarBtnBg(int baseColor) {
        int radius = dp(24);
        // 浅色底上白边等于没边；聚焦描边按底色亮度取主题蓝或白，保证高亮看得见。
        float lum = 0.299f * Color.red(baseColor) + 0.587f * Color.green(baseColor) + 0.114f * Color.blue(baseColor);
        int strokeColor = lum > 150f ? theme.cAccent : 0xFFFFFFFF;
        android.graphics.drawable.GradientDrawable sel = new android.graphics.drawable.GradientDrawable();
        sel.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        sel.setCornerRadius(radius);
        sel.setColor(baseColor); // 聚焦只改描边，底色保持原样（开启态由 baseColor 传入主题色体现）
        sel.setStroke(dp(3), strokeColor); // 聚焦粗描边，与底色有对比才明显
        android.graphics.drawable.GradientDrawable normal = new android.graphics.drawable.GradientDrawable();
        normal.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        normal.setCornerRadius(radius);
        normal.setColor(baseColor);
        normal.setStroke(dp(1), withAlpha(strokeColor, 0x40));
        android.graphics.drawable.StateListDrawable d = new android.graphics.drawable.StateListDrawable();
        d.addState(new int[]{android.R.attr.state_selected}, sel);
        d.addState(new int[]{android.R.attr.state_focused}, sel);
        d.addState(new int[]{}, normal);
        return d;
    }

    private android.content.res.ColorStateList barBtnTextColors(int baseColor, int normalColor) {
        float lum = 0.299f * Color.red(baseColor) + 0.587f * Color.green(baseColor) + 0.114f * Color.blue(baseColor);
        int focusText = lum > 150f ? theme.cText : 0xFFFFFFFF; // 浅底用深色字，深底用白字
        return new android.content.res.ColorStateList(
                new int[][]{
                        {android.R.attr.state_selected},
                        {android.R.attr.state_focused},
                        {}
                },
                new int[]{focusText, focusText, normalColor});
    }

    /** 球形 OK 徽标：主题色底 + 白字，玩家认领后贴在名牌右侧。 */
    private TextView okBadge() {
        TextView ok = text("OK", 13);
        ok.setGravity(Gravity.CENTER);
        ok.setTextColor(0xFFFFFFFF); // 白字
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        gd.setColor(theme.cAccent);
        gd.setStroke(dp(2), 0xFFFFFFFF); // 白色描边，球形更立体
        ok.setBackground(gd);
        return ok;
    }

    /** 玩家胶囊贴到玩家档案下方：未认领(coach<0)跟随当前焦点卡、只显示玩家名；认领后固定在该卡并贴 OK。 */
    private void refreshSelChips() {
        if (selCardChipBoxes == null) return;
        // 人物立绘还没升起：清空所有名牌，绝不让空白卡先亮出玩家1。
        if (!selChipsReady) {
            for (int i = 0; i < selCardChipBoxes.length; i++)
                if (selCardChipBoxes[i] != null) selCardChipBoxes[i].removeAllViews();
            return;
        }
        for (int i = 0; i < selCardChipBoxes.length; i++) {
            LinearLayout box = selCardChipBoxes[i];
            if (box == null) continue;
            box.removeAllViews();
            for (SelPlayer p : selPlayers) {
                // 已认领玩家固定在认领的卡上并贴 OK；未认领玩家贴在分配给它的 chipPos（玩家1默认位，其余随机位）。
                int pos = (p.coach >= 0) ? p.coach : p.chipPos;
                if (pos != i) continue;
                LinearLayout chip = new LinearLayout(this);
                chip.setOrientation(LinearLayout.HORIZONTAL);
                chip.setGravity(Gravity.CENTER_VERTICAL);
                int chipColor = p.color != 0 ? p.color : theme.cAccent;
                android.graphics.drawable.GradientDrawable chipBg = new android.graphics.drawable.GradientDrawable();
                chipBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                chipBg.setCornerRadius(dp(22));
                chipBg.setColor(chipColor);
                // 名牌白边只给焦点所在的领舞卡；焦点不在这张卡上时无白边，
                //   一眼就能看出光标落在哪个名牌上（与首页名牌"选中才高亮"规则一致）。
                //   未认领名牌贴在当前焦点卡上→恒有白边；已认领名牌焦点移走后白边消失。
                boolean chipFocused = (selRow == 0 && i == selFocus);
                chipBg.setStroke(chipFocused ? dp(2) : 0, 0xFFFFFFFF);
                chip.setBackground(chipBg);
                // 玩家名左右留白加宽：没 OK 时左右对称，有 OK 时右侧留稍多给球形标
                chip.setPadding(dp(26), dp(5), p.coach >= 0 ? dp(8) : dp(26), dp(5));
                TextView who = text(p.name, 16);
                who.setTextColor(0xFFFFFFFF); // 白字（色卡底上更醒目）
                chip.addView(who);
                if (p.coach >= 0) {
                    TextView ok = okBadge(); // 球形 OK 确认
                    chip.addView(ok, new LinearLayout.LayoutParams(dp(30), dp(30)) {
                        { leftMargin = dp(10); }
                    });
                }
                box.addView(chip, new LinearLayout.LayoutParams(-2, dp(40)) {
                    { topMargin = dp(4); }
                });
            }
        }
    }

    private void refreshSelectUi() {
        refreshSelChips();
        if (selFavBtn != null) {
            boolean saved = isFavorite(selectRef);
            selFavBtn.setContentDescription(saved ? theme.selFavOnText : theme.selFavText);
            selFavBtn.setBackground(new HeartButtonBackground(saved));
        }

        boolean hasOk = hasSelPlayerOk();  // 有一张名牌按 OK 认领即可亮起开跳按钮
        if (selStartBtn != null) {
            boolean canStart = hasOk;
            if (!canStart && selBottomFocus == 1) {
                selBottomFocus = 0;
                if (selRow == 1) selFavBtn.requestFocus();
            }
            selStartBtn.setEnabled(canStart);
            selStartBtn.setText(canStart ? "开始跳舞" : "请选择舞者");

            if (canStart) selStartBtn.setBackground(startBtnActiveBg());
            else selStartBtn.setBackground(selBarBtnBg(theme.cPanel));
            selStartBtn.setTextColor(barBtnTextColors(canStart ? theme.cAccent : theme.cPanel, canStart ? 0xFFFFFFFF : theme.cText));
            // 白粗边+跳动由真实焦点决定（见 syncStartBtnPulse），可用但没焦点时保持细白边、不跳。
            syncStartBtnPulse();
        }
    }

    /** 右下角开始按钮底：常态=主题色实心+细白描边（可用但未聚焦）；
     *  焦点态=主题色实心+白色粗描边（配合跳动，明确表示焦点在此按钮）。 */
    private Drawable startBtnActiveBg() {
        int radius = dp(24);
        android.graphics.drawable.GradientDrawable focusOn = new android.graphics.drawable.GradientDrawable();
        focusOn.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        focusOn.setCornerRadius(radius);
        focusOn.setColor(theme.cAccent);
        focusOn.setStroke(dp(3), 0xFFFFFFFF);
        android.graphics.drawable.GradientDrawable normal = new android.graphics.drawable.GradientDrawable();
        normal.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        normal.setCornerRadius(radius);
        normal.setColor(theme.cAccent);
        normal.setStroke(dp(1), withAlpha(0xFFFFFFFF, 0x80));
        android.graphics.drawable.StateListDrawable d = new android.graphics.drawable.StateListDrawable();
        d.addState(new int[]{android.R.attr.state_selected}, focusOn);
        d.addState(new int[]{android.R.attr.state_focused}, focusOn);
        d.addState(new int[]{}, normal);
        return d;
    }

    // “开始跳舞”：咚哒半拍交替，和人物立绘同一个节拍源。咚=按钮轻微跳动；哒=下层光晕放大淡出。
    private boolean startBtnBeatOn;
    private View startBtnEcho;
    private final Runnable startBtnBeatTick = new Runnable() {
        public void run() {
            if (!startBtnBeatOn || !inSelectScreen || selStartBtn == null) return;
            float dong = 0f, da = -1f;
            AudioHandle mp = bgmPlayer;
            if (mp != null && theme.bpm > 0) {
                long beatMs = Math.max(100, Math.round(60000f / theme.bpm));
                long halfMs = Math.max(50, beatMs / 2);
                int p;
                try { p = mp.isPlaying() ? mp.getCurrentPosition() : 0; }
                catch (IllegalStateException e) { p = 0; }
                long halfIdx = p / halfMs;
                float phase = (p % halfMs) / (float) halfMs;
                if ((halfIdx & 1) == 0) dong = (float) Math.sin(Math.PI * phase);
                else da = phase;
            }
            float s = 1f + 0.035f * dong; // 咚：按钮轻跳
            if (selStartBtn != null) {
                float v = selStartBtn.hasFocus() ? s : 1f;
                selStartBtn.setScaleX(v); selStartBtn.setScaleY(v);
            }
                if (startBtnEcho != null) {
                if (da < 0f) { startBtnEcho.setAlpha(0f); startBtnEcho.setScaleX(1f); startBtnEcho.setScaleY(1f); }
                else {
                    startBtnEcho.setAlpha(0.55f * (1f - da)); // 哒：光晕放大淡出
                    float es = 1f + 0.28f * da;
                    startBtnEcho.setScaleX(es); startBtnEcho.setScaleY(es);
                }
            }
            ui.postDelayed(this, 33); // ~30fps，老电视 GPU 负载减半
        }
    };
    private void stopStartBtnPulse() {
        startBtnBeatOn = false;
        ui.removeCallbacks(startBtnBeatTick);
        if (selStartBtn != null) { selStartBtn.setAlpha(1f); selStartBtn.setScaleX(1f); selStartBtn.setScaleY(1f); }
        if (startBtnEcho != null) { startBtnEcho.setAlpha(0f); startBtnEcho.setScaleX(1f); startBtnEcho.setScaleY(1f); }
    }
    private void startStartBtnPulse() {
        stopStartBtnPulse();
        if (selStartBtn == null) return;
        startBtnBeatOn = true;
        ui.post(startBtnBeatTick);
    }

    private void playSong(SongRef ref) {
        songRequestedAt = SystemClock.elapsedRealtime();
        playingRef = ref;       // 记住当前曲目，供暂停菜单“重播”
        // 所有播放入口统一进入游玩会话；回放/随机下一首也会重新置位。
        inPlaySession = true;
        clearLateJoinHint();    // 新一局清掉上一局可能残留的未参赛提示
        firstLyricMs = -1;      // 清掉上一首的歌词时间点，解析完成前不画歌词（避免闪旧歌词）
        restorePlayPos = false; // 新一轮点歌：清掉上次播放返回留下的恢复标记
        setMenuMusic(false);
        final int token = ++generation;
        prepareSongScreen(ref);
        work.execute(() -> {
            Ipk ipk = null;
            try {
                if (ref.legacy != null) {
                    try { ref.legacy.verifyMedia(); }
                    catch (IOException stale) {
                        ui.post(this::checkLibraryChanges);
                        throw stale;
                    }
                }
                ipk = open(ref);
                final LegacyLibrary.Asset audioEntry, videoEntry;
                final JSONObject track;
                if (ref.legacy != null) {
                    LegacyLibrary.Music music = ref.legacy.music(ipk);
                    track = music.structure;
                    audioEntry = music.audio;
                    videoEntry = ref.legacy.sidecar == null ? ref.legacy.video : new LegacyLibrary.Asset(null, null);
                } else {
                    audioEntry = new LegacyLibrary.Asset(null, entry(ipk, ref, ".ogg"));
                    Ipk.Entry foundVideo = null;
                    try { foundVideo = entry(ipk, ref, ".webm"); }
                    catch (IOException noWebm) {
                        if (ref.videoSmb == null && ref.videoUri == null && ref.videoFile == null)
                            throw noWebm;
                    }
                    videoEntry = new LegacyLibrary.Asset(null, foundVideo);
                    track = json(ipk, ref, "musictrack.tpl.ckd").getJSONArray("COMPONENTS")
                            .getJSONObject(0).getJSONObject("trackData").getJSONObject("structure");
                }
                // 当前播放歌曲的原始版本：用于歌词出现前在歌词位置显示版本logo。
                int orig = 0;
                try { if (ref.idxOriginal != null) orig = Integer.parseInt(ref.idxOriginal); } catch (Exception ignored) {}
                if (orig <= 0) {
                    try {
                        JSONObject sd = json(ipk, ref, "songdesc.tpl.ckd").getJSONArray("COMPONENTS")
                                .getJSONObject(0);
                        orig = sd.optInt("OriginalJDVersion", 0);
                    } catch (Exception ignored) {}
                }
                final int finalOrig = orig;
                ui.post(() -> {
                    playOriginal = finalOrig;
                    String verRel = verLogoRel(playOriginal);
                    if (iconCache.get(verRel) == null) requestIcon(verRel, "list/verlogo/jd.png");
                });
                JSONArray m = track.getJSONArray("markers");
                double[] times = new double[m.length()];
                for (int i = 0; i < m.length(); i++) times[i] = m.getDouble(i) / 48.0;
                int offset = (int) Math.round(-track.optDouble("videoStartTime", 0) * 1000);
                if (Math.abs(offset) > 120000) offset = 0;
                // 前奏环境音起点（游戏文件决定）：前奏窗口 - 倒数时长。
                // 倒数时长 = |startBeat| × 每拍毫秒；开头静音 = 窗口 - 倒数，每首歌不同。
                double beatMsTrack = times.length > 1 ? (times[1] - times[0]) : 468.75;
                long countInMs = Math.round(Math.abs(track.optDouble("startBeat", 0)) * beatMsTrack);
                long introDelay = offset - countInMs;   // 视频走到此刻才开始播前奏环境音
                if (introDelay < 0) introDelay = 0;      // 倒数已覆盖整个窗口时，前奏从 0 播
                final long finalIntroDelay = introDelay;
                Log.i(TAG, "AUDIO TIMELINE: window=" + offset + "ms countIn=" + countInMs
                        + "ms introDelay=" + introDelay + "ms");

                // 舞谱人数：songdesc.tpl.ckd 的 NumCoach。1人=1倍宽度，2人=2倍，3人及以上=3倍。
                int numCoach = 1;
                try {
                    JSONObject sd = json(ipk, ref, "songdesc.tpl.ckd");
                    // NumCoach 在 COMPONENTS[0]（JD_SongDescTemplate）里，不在顶层。
                    JSONArray comps = sd.optJSONArray("COMPONENTS");
                    if (comps != null && comps.length() > 0) {
                        numCoach = comps.getJSONObject(0).optInt("NumCoach", 1);
                    }
                    if (numCoach < 1) numCoach = 1;
                } catch (Exception ignored) {}
                final int finalCoach = numCoach;
                Log.i(TAG, "NumCoach=" + numCoach);

                JSONArray a = json(ipk, ref, ".dtape.ckd").getJSONArray("Clips");
                final PictoLoader loader = new PictoLoader(ipk, ref.legacy, a);
                ArrayList<Clip> parsed = new ArrayList<>();
                for (int i = 0; i < a.length(); i++) {
                    JSONObject c = a.getJSONObject(i);
                    if (!"PictogramClip".equals(c.optString("__class")) || c.optInt("IsActive", 1) == 0) continue;
                    Clip clip = new Clip();
                    double tick = c.getDouble("StartTime");
                    clip.start = toMs(tick, times);
                    clip.end = toMs(tick + c.optDouble("Duration", 24), times);
                    // 开场保护期内不显示动作图（封面文字尚未消失时避免抢先冒出来）
                    if (clip.start < SONG_INTRO_SKIP_MS) continue;
                    clip.path = c.getString("PictoPath");
                    clip.side = parsed.size() % 2;
                    parsed.add(clip);
                }
                Collections.sort(parsed, (x, y) -> Double.compare(x.start, y.start));

                // 真实评分槽：MotionClip 按 (StartTime,Duration) 去重，按 CoachId 分组。
                int slotsCoach = Math.max(1, Math.min(6, finalCoach)); // 评分槽按舞谱人数，最多6人（与选角卡上限一致）
                ArrayList<ArrayList<ScoreSlot>> slots = new ArrayList<>();
                for (int c = 0; c < slotsCoach; c++) slots.add(new ArrayList<>());
                for (int i = 0; i < a.length(); i++) {
                    JSONObject c = a.getJSONObject(i);
                    if (!"MotionClip".equals(c.optString("__class")) || c.optInt("IsActive", 1) == 0) continue;
                    int coach = c.optInt("CoachId", 0);
                    if (coach < 0 || coach >= slotsCoach) continue;
                    double tick = c.optDouble("StartTime", 0), dur = c.optDouble("Duration", 0);
                    long start = Math.round(toMs(tick, times));
                    long end = Math.round(toMs(tick + dur, times));
                    // 开场保护期内的评分槽不计分也不判定，与动作图隐藏保持一致
                    if (start < SONG_INTRO_SKIP_MS) continue;
                    // 判定点回到动作段正中心 0.5。
                    // 玩家跟判定轨道球挥手，球到中心圈 = centerMs，必须一致。
                    // 0.6/0.70 会把判定后移、导致跟球挥手全 D。歌与歌的偏差用放宽窗口消化。
                    long center = (start + end) / 2;
                    boolean dup = false;
                    for (ScoreSlot s : slots.get(coach))
                        if (Math.abs(s.centerMs - center) < 2 && Math.abs(s.windowMs - (end - start)) < 2) { dup = true; break; }
                    if (dup) continue;
                    ScoreSlot s = new ScoreSlot();
                    s.centerMs = center;
                    s.windowMs = Math.max(1, end - start);
                    s.grade = null;
                    s.gold = c.optInt("GoldMove", 0) == 1; // 黄金动作标记
                    slots.get(coach).add(s);
                }
                for (ArrayList<ScoreSlot> list : slots) Collections.sort(list, (x, y) -> Long.compare(x.centerMs, y.centerMs));
                Log.i(TAG, "SCORE slots=" + slots.size() + " counts=" + slots.get(0).size()
                        + (slots.size() > 1 ? ("/" + slots.get(1).size()) : ""));
                final ArrayList<ArrayList<ScoreSlot>> finalSlots = slots;

                // 相邻动作的时间间隔（中位数），用于把动作提示按等间距槽位排布，
                // 避免时间挨得近的动作在屏幕上贴成一团、显示不完整。
                double stepMs = 0;
                if (parsed.size() > 1) {
                    ArrayList<Double> gaps = new ArrayList<>();
                    for (int i = 1; i < parsed.size(); i++) {
                        double gap = parsed.get(i).start - parsed.get(i - 1).start;
                        if (gap > 120 && gap < 4000) gaps.add(gap);
                    }
                    if (!gaps.isEmpty()) {
                        Collections.sort(gaps);
                        stepMs = gaps.get(gaps.size() / 2);
                    }
                }
                final double finalStepMs = stepMs;

                ArrayList<Lyric> parsedLyrics = new ArrayList<>();
                ArrayList<Line> parsedLines = new ArrayList<>();
                try {
                    JSONArray words = json(ipk, ref, ".ktape.ckd").getJSONArray("Clips");
                    for (int i = 0; i < words.length(); i++) {
                        JSONObject c = words.getJSONObject(i);
                        String val = c.optString("Lyrics", "");
                        if (!"KaraokeClip".equals(c.optString("__class")) || val.contains("\ufffd")) continue;
                        Lyric word = new Lyric();
                        double t = c.getDouble("StartTime");
                        word.start = toMs(t, times);
                        word.end = toMs(t + c.optDouble("Duration", 1), times);
                        word.value = val;
                        word.lineEnd = c.optInt("IsEndOfLine", 0) != 0;
                        parsedLyrics.add(word);
                    }
                    Collections.sort(parsedLyrics, (x, y) -> Double.compare(x.start, y.start));
                    parsedLines = buildLines(parsedLyrics);
                } catch (Exception ignored) {}

                byte[] introWav = null;
                try { introWav = ipk.read(entry(ipk, ref, "_intro.wav.ckd"), 4_000_000); }
                catch (Exception ignored) {}
                final Ipk opened = ipk;
                final ArrayList<Line> finalLines = parsedLines;
                final byte[] finalIntro = introWav;
                final int finalOffset = offset;
                final int coachForUi = finalCoach;
                final long coachIntroDelay = finalIntroDelay;
                ui.post(() -> {
                    if (token != generation) { try { opened.close(); } catch (Exception ignored) {} return; }
                    archive = opened;
                    markers = times;
                    clips = parsed;
                    pictures = loader;
                    pictureRetries = new PictoLoader.Retries();
                    pictureBusy = false;
                    pictureLowMemory = false;
                    images.resize(PICTURE_BUDGET);
                    ui.removeCallbacks(preloadTick);
                    ui.post(preloadTick);
                    // 评分槽按【设备】建。
                    // 每个认领设备取自己角色位的谱面副本，各自 grade 独立——两人选同一角色也各算各的分。
                    // 名牌显示位（coach）与此解耦，仍贴在你选的人物身上。
                    if (!roundPlayers.isEmpty()) preparePlayers();
                    gameSlots.clear();
                    int scorePlayers = roundPlayers.isEmpty() ? finalSlots.size() : roundPlayers.size();
                    for (int i = 0; i < scorePlayers; i++) {
                        int srcCoach = 0;
                        if (i < roundPlayers.size()) {
                            int c = roundPlayers.get(i).coach;
                            if (c >= 0 && c < finalSlots.size()) srcCoach = c;
                        } else if (i < finalSlots.size()) srcCoach = i;
                        ArrayList<ScoreSlot> copy = new ArrayList<>();
                        for (ScoreSlot s : finalSlots.get(srcCoach)) {
                            ScoreSlot n = new ScoreSlot();
                            n.centerMs = s.centerMs; n.windowMs = s.windowMs; n.gold = s.gold; n.grade = s.grade;
                            copy.add(n);
                        }
                        gameSlots.add(copy);
                    }
                    scoreNumCoach = gameSlots.size();
                    scoringActive = false;
                    // 舞者数可能超过初始长度2，按评分槽数量扩容，避免判定瞬间数组越界崩溃。
                    if (gShaking.length < scoreNumCoach) {
                        gShaking = new boolean[scoreNumCoach];
                        gShakeStart = new long[scoreNumCoach];
                        gShakePeak = new double[scoreNumCoach];
                    }
                    for (int c = 0; c < scoreNumCoach; c++) {
                        gShaking[c] = false; gShakeStart[c] = 0;
                        gShakePeak[c] = 0;
                    }
                    // 评分需要 m 帧：选角页已启动服务，此处确保它在播放期继续运行
                    pictoStepMs = finalStepMs;
                    lyrics = parsedLyrics;
                    lyricLines = finalLines;
                    // 第一个歌词字的时间点（已按 start 排序），用于提前 3 秒淡入
                    firstLyricMs = parsedLyrics.isEmpty() ? -1 : (long) parsedLyrics.get(0).start;
                    Log.i(TAG, "LYRIC ready first=" + firstLyricMs + "ms words=" + parsedLyrics.size()
                            + " lines=" + finalLines.size() + " original=" + finalOrig);
                    videoOffsetMs = finalOffset;
                    // 彩色判定线半宽：1人0.04w、≥2人0.08w。
                    // 彩色线右侧的白色细线单独按人数缩放（单人100%、多人120%）。
                    segHalfWidth = coachForUi <= 1 ? 0.04f : 0.08f;
                    introDelayMs = coachIntroDelay;
                    // 准备页封面+文字停留满 5 秒、1 秒淡出后再进游戏画面。
                    enterPlaybackAfterPrepare(token,
                            () -> startPlayback(ref, videoEntry, audioEntry, finalIntro));
                });
                ipk = null;
            } catch (Exception e) { error("歌曲准备失败", e, token); }
            finally { if (ipk != null) try { ipk.close(); } catch (Exception ignored) {} }
        });
    }

    private static double toMs(double ticks, double[] markers) {
        double beat = ticks / 24.0;
        int i = (int) Math.floor(beat);
        if (markers.length < 2) return 0;
        if (i < 0) return markers[0] + beat * (markers[1] - markers[0]);
        if (i >= markers.length - 1) return markers[markers.length - 1]
                + (beat - markers.length + 1) * (markers[markers.length - 1] - markers[markers.length - 2]);
        return markers[i] + (beat - i) * (markers[i + 1] - markers[i]);
    }

    /**
     * Media3 在解码器初始化失败时尝试下一个候选。模式 0 和 1 优先硬解，模式 2 优先软解。
     */
    private ExoPlayer buildVideoPlayer(boolean streaming) {
        int mode = decodeMode();
        final boolean preferHardware = mode != 2; // 0 自动、1 硬解优先，都把硬解排前
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this);
        rf.setEnableDecoderFallback(true); // 关键：硬解失败自动回退到软解
        rf.setMediaCodecSelector(new androidx.media3.exoplayer.mediacodec.MediaCodecSelector() {
            @Override
            public java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> getDecoderInfos(
                    String mimeType, boolean secure, boolean tunneling) {
                java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> all;
                try {
                    all = DEFAULT.getDecoderInfos(mimeType, secure, tunneling);
                } catch (Exception e) {
                    return java.util.Collections.emptyList();
                }
                // softwareOnly=true 是纯软解。硬解优先时把硬解排前面，软解仍保留在列表里做回退。
                boolean preferredIsSoftware = !preferHardware;
                java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> out = new ArrayList<>();
                for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo info : all)
                    if (info.softwareOnly == preferredIsSoftware) out.add(info);
                for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo info : all)
                    if (info.softwareOnly != preferredIsSoftware) out.add(info);
                return out;
            }
        });
        ExoPlayer.Builder builder = new ExoPlayer.Builder(this).setRenderersFactory(rf);
        if (streaming) {
            // Leave the rest of the 15-second window in reusable SMB blocks.
            builder.setLoadControl(new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(RollingMediaCache.LOW_MS, 6000,
                            RollingMediaCache.START_MS, RollingMediaCache.START_MS)
                    .setTargetBufferBytes(8 * 1024 * 1024)
                    .build());
        }
        ExoPlayer p = builder.build();
        // 视频只出画面（音量恒为 0），声音由独立的主音频播放器负责。
        // 关键：让视频播放器不处理音频焦点（第二参 false），否则国产电视上它会抢占
        // 焦点，导致后起的主音频（尤其 ExoPlayer 回退）被压制而完全没声音。
        // 同时用 setVolume(0) 保证即使它有音轨也不输出任何声音。
        p.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), false);
        p.setVolume(0f);
        return p;
    }

    /** 主音频播放抽象：正常设备用系统 MediaPlayer；系统打不开 Ogg（部分 Amlogic 电视裁剪了
     *  系统 MediaExtractor 的 Ogg 容器支持）时回退 Media3 ExoPlayer（自带 Ogg 解析，不依赖系统提取器）。
     *  两个实现对调用方暴露同一组方法，评分时钟 getCurrentPosition() 语义保持完全一致。 */
    private interface AudioHandle {
        int getCurrentPosition();
        int getDuration();               // 歌曲总时长(ms)，运动模式浮层据此在结束前2秒淡出
        void start();
        void pause();
        boolean isPlaying();
        void release();
        void setOnEnd(Runnable r);
        void setOnError(Runnable r);        // 前奏出错兜底：不影响正式播放
        void setVolume(float v);            // BGM 淡入淡出用（0~1）
        void setLooping(boolean loop);      // BGM 循环
        void stop();                        // stopBgm 用
    }
    private static final class MpAudio implements AudioHandle {
        private final MediaPlayer mp;
        MpAudio(MediaPlayer mp) { this.mp = mp; }
        @Override public int getCurrentPosition() { return mp.getCurrentPosition(); }
        @Override public int getDuration() { try { return mp.getDuration(); } catch (Exception e) { return 0; } }
        @Override public void start() { mp.start(); }
        @Override public void pause() { mp.pause(); }
        @Override public boolean isPlaying() { return mp.isPlaying(); }
        @Override public void release() { mp.release(); }
        @Override public void setOnEnd(Runnable r) { mp.setOnCompletionListener(x -> r.run()); }
        @Override public void setOnError(Runnable r) {
            mp.setOnErrorListener((m, what, extra) -> { r.run(); return true; });
        }
        @Override public void setVolume(float v) { mp.setVolume(v, v); }
        @Override public void setLooping(boolean loop) { mp.setLooping(loop); }
        @Override public void stop() { mp.stop(); }
    }
    private static final class ExoAudio implements AudioHandle {
        private final ExoPlayer exo;
        ExoAudio(ExoPlayer exo) { this.exo = exo; }
        @Override public int getCurrentPosition() { return (int) exo.getCurrentPosition(); }
        @Override public int getDuration() { long d = exo.getDuration(); return d < 0 ? 0 : (int) d; }
        @Override public void start() { exo.setPlayWhenReady(true); }
        @Override public void pause() { exo.setPlayWhenReady(false); }
        @Override public boolean isPlaying() { return exo.isPlaying(); }
        @Override public void release() { exo.release(); }
        @Override public void setOnEnd(Runnable r) {
            exo.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_ENDED) r.run();
                }
            });
        }
        @Override public void setOnError(Runnable r) {
            exo.addListener(new Player.Listener() {
                @Override public void onPlayerError(PlaybackException e) { r.run(); }
            });
        }
        @Override public void setVolume(float v) { exo.setVolume(v); }
        @Override public void setLooping(boolean loop) {
            exo.setRepeatMode(loop ? Player.REPEAT_MODE_ALL : Player.REPEAT_MODE_OFF);
        }
        @Override public void stop() { exo.setPlayWhenReady(false); exo.seekTo(0); }
    }

    /** 准备主音频/前奏播放器。
     * 默认通过 MediaDataSource 读取音频。
     *  兼容回退：部分设备（如峰米 Peppa 投影 Android 9）的系统 MediaPlayer 不接受
     *  MediaDataSource，prepare() 抛 "Not support"；此时把数据读到应用私有缓存，
     *  改用本地文件路径重播——同样的 ogg/PCM 数据，走系统最通用的文件解码路径。
     *  tempOut[0] 回填落盘文件，供停止播放/出错时删除。 */
    /** 把 MediaDataSource 全量数据落盘到应用私有缓存文件（指定扩展名）。
     *  国产电视的播放器按文件扩展名嗅探格式，扩展名必须对（BGM 是 mp3 不能写成 ogg）。 */
    private File cacheAudioToLocalFile(MediaDataSource ds, String ext) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try {
            byte[] buf = new byte[64 * 1024];
            long pos = 0, size = ds.getSize();
            while (pos < size) {
                int n = ds.readAt(pos, buf, 0, buf.length);
                if (n <= 0) break;
                bos.write(buf, 0, n);
                pos += n;
            }
        } finally { try { bos.close(); } catch (Exception ignored) {} }
        byte[] bytes = bos.toByteArray();
        File tmp = File.createTempFile("jdtv_audio_", ext, getCacheDir());
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(tmp);
            fos.write(bytes);
            fos.flush();
        } finally {
            if (fos != null) try { fos.close(); } catch (Exception ignored) {}
        }
        return tmp;
    }

    private MediaPlayer prepareAudioPlayer(MediaDataSource ds, File[] tempOut) throws Exception {
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            mp.setDataSource(ds);
            mp.prepare();
            return mp;
        } catch (Exception direct) {
            Log.w(TAG, "MediaDataSource prepare failed (" + direct.getMessage()
                    + "), fallback to cached file", direct);
            if (mp != null) { try { mp.release(); } catch (Exception ignored) {} }
            // 一次性把音频数据读到内存，随后按多种扩展名尝试本地文件回退：
            //  .ogg —— 部分 Amlogic 电视（小明 Q2Pro）的 MediaExtractor 依赖扩展名嗅探；
            //  .media —— 部分峰米投影仪可识别该后缀。
            //  两种后缀都试，覆盖不同厂商裁剪过的 MediaExtractor，任一 prepare 成功即用。
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            try {
                byte[] buf = new byte[64 * 1024];
                long pos = 0, size = ds.getSize();
                while (pos < size) {
                    int n = ds.readAt(pos, buf, 0, buf.length);
                    if (n <= 0) break;
                    bos.write(buf, 0, n);
                    pos += n;
                }
            } finally { try { bos.close(); } catch (Exception ignored) {} }
            byte[] audioBytes = bos.toByteArray();
            String[] exts = {".ogg", ".media"};
            IOException lastErr = null;
            for (String ext : exts) {
                File tmp = File.createTempFile("jdtv_audio_", ext, getCacheDir());
                FileOutputStream fos = null;
                try {
                    fos = new FileOutputStream(tmp);
                    fos.write(audioBytes);
                    fos.flush();
                } finally {
                    if (fos != null) try { fos.close(); } catch (Exception ignored) {}
                }
                MediaPlayer mp2 = new MediaPlayer();
                try {
                    mp2.setDataSource(tmp.getAbsolutePath());
                    mp2.prepare();
                    tempOut[0] = tmp;
                    Log.i(TAG, "Audio fallback OK via cached file ext=" + ext + ", size=" + tmp.length());
                    return mp2;
                } catch (Exception e2) {
                    lastErr = new IOException("本地文件回退失败(" + ext + "): " + e2.getMessage(), e2);
                    try { mp2.release(); } catch (Exception ignored) {}
                    try { tmp.delete(); } catch (Exception ignored) {}
                }
            }
            throw new IOException("音频解码失败(数据源与本地文件均不支持): "
                    + (lastErr != null ? lastErr.getMessage() : ""), lastErr);
        }
    }

    /** 系统 MediaPlayer 播 Ogg "prepare 成功但无声"的设备（峰米/Formovie Olaf 等 Amlogic Android 9）。
     *  这类设备 prepare()/start() 都不抛异常，但音频根本不输出，导致原有"靠异常触发"的
     *  ExoPlayer 回退永远走不到。必须直接跳过系统 MediaPlayer，改用 ExoPlayer。 */
    private static boolean fakeAudioPrepareDevice() {
        String brand = Build.BRAND != null ? Build.BRAND.toLowerCase() : "";
        String manuf = Build.MANUFACTURER != null ? Build.MANUFACTURER.toLowerCase() : "";
        String model = Build.MODEL != null ? Build.MODEL.toLowerCase() : "";
        String device = Build.DEVICE != null ? Build.DEVICE.toLowerCase() : "";
        return brand.contains("fengmi") || brand.contains("formovie")
                || manuf.contains("fengmi") || manuf.contains("formovie")
                || model.contains("formovie") || model.contains("olaf")
                || device.contains("olaf");
    }

    /** 主音频准备（后台线程）：先走系统 MediaPlayer 两种路径；都失败则返回 null，
     *  由调用方在主线程用 ExoPlayer 回退（ExoPlayer 有主线程约束，不能在这里创建）。 */
    private AudioHandle prepareMainAudio(MediaDataSource ds, File[] tempOut) {
        if (useExoAudio()) {
            Log.w(TAG, "ExoPlayer audio (mode=" + audioMode() + ", device=" + Build.BRAND + "/" + Build.MODEL
                    + "): skip system MediaPlayer for main audio");
            // 本方法运行在后台线程：SMB 读数据必须在这里完成，主线程只能拿现成文件建播放器
            try { tempOut[0] = cacheAudioToLocalFile(ds, ".ogg"); }
            catch (Exception e) { Log.e(TAG, "Exo 音频落盘失败", e); }
            return null; // 调用方在主线程走 ExoPlayer（自带 Ogg 解析，不依赖系统提取器）
        }
        try {
            return new MpAudio(prepareAudioPlayer(ds, tempOut));
        } catch (Exception e) {
            Log.w(TAG, "系统 MediaPlayer 均无法播放主音频，主线程回退 ExoPlayer: " + e.getMessage());
            deleteTemp(tempOut[0]); tempOut[0] = null;
            // 同样在后台线程先落盘，供主线程 ExoPlayer 直接读本地文件秒起播
            try { tempOut[0] = cacheAudioToLocalFile(ds, ".ogg"); }
            catch (Exception e2) { Log.e(TAG, "Exo 音频落盘失败", e2); }
            return null;
        }
    }

    /** 在主线程用 ExoPlayer 播放主音频：Media3 自带 Ogg/Vorbis 容器解析，
     *  不依赖被国产 Amlogic 电视裁掉的系统 MediaExtractor。
     *  关键：先把数据落盘成真实 .ogg 文件再播。峰米等设备上用 ExoVideo.Adapter
     *  直读 IPK 内 Ogg 起播极慢（start 后数秒 pos 仍为 0），画面（独立视频播放器）
     *  会超前音频导致音画不同步；读本地文件则秒起播，与视频从同一起点对齐。 */
    private AudioHandle prepareExoAudio(File local) throws Exception {
        if (local == null || !local.exists()) throw new IOException("音频缓存文件不存在");
        ExoPlayer exo = new ExoPlayer.Builder(this).setRenderersFactory(new DefaultRenderersFactory(this)).build();
        DataSource.Factory factory = new DefaultDataSource.Factory(this);
        MediaSource src = new ProgressiveMediaSource.Factory(factory)
                .createMediaSource(MediaItem.fromUri(Uri.fromFile(local)));
        Log.i(TAG, "Exo audio from local file size=" + local.length());
        exo.setMediaSource(src);
        // 明确声明为音乐并请求音频焦点：否则在国产电视上可能被同应用的视频播放器
        // 或其它音频占用焦点而静音（有画面没声音）。
        // 关键：handleAudioFocus 必须 false。峰米/部分国产电视上系统媒体进程长期占着音频焦点，
        // 请求焦点会失败，ExoPlayer 被压住不播（pos=0 playing=false 有画面没声音）。
        // 视频播放器同样用 false，两者都只管出声、不抢焦点。
        exo.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false);
        exo.setPlayWhenReady(false);
        exo.prepare();
        Log.i(TAG, "Audio via ExoPlayer (system MediaPlayer unsupported)");
        return new ExoAudio(exo);
    }

    private static void deleteTemp(File f) {
        if (f != null) try { f.delete(); } catch (Exception ignored) {}
    }

    private void startPlayback(SongRef ref, LegacyLibrary.Asset videoEntry, LegacyLibrary.Asset audioEntry, byte[] introWav) {
        songLoading = false; // 准备页结束，下面进入真正的播放页
        fadeOutSongPreview(); // 歌曲已加载出来→此刻才淡出预览（400ms），不恢复BGM直接接游戏音乐
        playbackEnterMs = System.currentTimeMillis();
        // 运动计时起点：与播放页同步起算，暂停时累计扣除，结算时落一条运动记录。
        workoutStartMs = playbackEnterMs;
        workoutPauseAccumMs = 0;
        workoutPauseStartMs = 0;
        // 多人运动HUD：进歌时按 pid 缓存每个玩家自己的档案卡（每帧只算公式不查卡库）。
        sportHudCardsByPid.clear();
        for (RoundPlayer sp : roundPlayers) {
            if (sp.cardId == null || sp.cardId.isEmpty()) continue;
            PlayerCard pc = findCard(sp.cardId);
            if (pc != null) sportHudCardsByPid.put(sp.pid, pc);
        }
        // 进入播放画面 3 秒后，主题 BGM 才开始淡出（BGM 播放进度不重置）。
        ui.removeCallbacks(bgmFadeOutAfterEnter);
        ui.postDelayed(bgmFadeOutAfterEnter, 3000);
        active = true;
        releasingVideo = false; // 新一局开始：视频错误要正常提示
        songStarted = false;
        introJumpDone = false;
        playPaused = false;
        hasIntro = introWav != null && introWav.length > 0;
        songFadeStart = 0;
        // 注意：firstLyricMs 已在 playSong() 解析歌词时设置，绝不能在这里重置，
        // 否则 TimelineView 会认为没有歌词，版本 logo 不画、歌词也不按 3 秒淡入。
        // 强调色：按界面设置，随机=每首歌生成一次固定色，固定=用预设色。歌词高亮与红线统一使用。
        if (colorMode() == 0) {
            float hue = (float) (Math.random() * 360.0);
            float sat = 0.85f + (float) Math.random() * 0.15f;   // 0.85~1.0 保证鲜艳
            float val = 0.72f + (float) Math.random() * 0.16f;   // 0.72~0.88 稍深，仍是彩色
            accentColor = Color.HSVToColor(new float[]{hue, sat, val});
        } else {
            accentColor = colorMode()==2 ? theme.homeCyan : fixedColor();
        }
        FrameLayout frame = new FrameLayout(this);
        playbackFrame = frame;
        // 纯黑底、不做整页 alpha 淡入——避免露出窗口白底造成"闪白"。游戏视频自己从黑淡入。
        frame.setBackgroundColor(Color.BLACK);
        TextureView texture = new TextureView(this);
        playbackTexture = texture;
        frame.addView(texture, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        timeline = new TimelineView();
        frame.addView(timeline, new FrameLayout.LayoutParams(-1, -1));

        // 三明治结构（下→上）：游戏视频 → 歌词/logo(timeline) → 游戏背景遮罩 → 封面文字。
        // 遮罩画的是选角页已加载好的游戏背景，视频就绪后从中间向两边化开。
        final int tokenOuter = generation;
        CenterOutFadeView blackLayer = new CenterOutFadeView(this);
        blackLayer.setFill(selectBgBitmap);
        blackLayer.setProgress(0f);
        frame.addView(blackLayer, new FrameLayout.LayoutParams(-1, -1));
        coverBlackLayer = blackLayer;
        final View coverOverlay = prepareBox;
        if (coverOverlay != null) {
            if (coverOverlay.getParent() != null)
                ((ViewGroup) coverOverlay.getParent()).removeView(coverOverlay);
            coverOverlay.animate().cancel();
            coverOverlay.setAlpha(1f);
            frame.addView(coverOverlay, new FrameLayout.LayoutParams(-1, -1));
        }

        // 封面文字的淡出由「黑遮罩淡出完成」触发（见 onIntroFrameReady），严格串行：
        // 加载页淡出成黑 → 视频在黑遮罩下播放 → 黑遮罩淡出露出视频 → 封面文字再停留一会 → 淡出。
        // 这里只准备任务，不独立计时，避免封面文字抢在黑遮罩之前消失。
        ui.removeCallbacks(prepareFadeRun);
        final View fadeBox = coverOverlay;
        prepareFadeRun = () -> {
            if (tokenOuter != generation) return;
            if (fadeBox != null && fadeBox.getParent() != null) {
                fadeBox.animate().alpha(0f).setDuration(theme.coverFadeOutMs).withEndAction(() -> {
                    if (fadeBox.getParent() != null)
                        ((ViewGroup) fadeBox.getParent()).removeView(fadeBox);
                }).start();
            }
        };

        // 进入游戏：释放准备页的背景视频播放器（视图即将被替换）
        if (bgView != null) { bgView.release(); bgView = null; }
        setContentView(frame);
        // 视频/音乐还没就绪时也要重绘：先让版本 logo 进入播放即显示。
        ui.removeCallbacks(introFrameTick);
        ui.post(introFrameTick);

        final int token = generation;
        texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
                if (!active || token != generation) return;
                if (playbackCache != null) playbackCache.close();
                final boolean streaming = ref.smb != null || ref.videoSmb != null;
                final RollingMediaCache cache = streaming ? new RollingMediaCache() : null;
                playbackCache = cache;
                final long duration = markers.length > 0 ? Math.round(markers[markers.length - 1]) : 0;
                final long videoDuration = duration > 0 ? duration + videoOffsetMs : 0;
                final ExoPlayer video = buildVideoPlayer(streaming);
                // 直接把已经就绪的 surface 交给 ExoPlayer。若用 setVideoTextureView()，
                // ExoPlayer 会替换 TextureView 的 SurfaceTextureListener，而此时
                // onSurfaceTextureAvailable 已经发生过，新监听器收不到回调 => 视频黑屏。
                videoOutput = new Surface(st);
                video.setVideoSurface(videoOutput);
                video.setVolume(0f);
                media.execute(() -> {
                    MediaDataSource vs = null, as = null, is = null;
                    AudioHandle ap = null, ip = null;
                    final File[] audioTmp = new File[1], introTmp = new File[1];
                    final boolean introExo = useExoAudio();
                    try {
                        vs = source(ref, videoEntry, true);
                        as = source(ref, audioEntry, false);
                        if (cache != null) {
                            if (vs instanceof SmbMediaSource) ((SmbMediaSource) vs).attach(cache, videoDuration);
                            if (as instanceof SmbMediaSource) ((SmbMediaSource) as).attach(cache, duration);
                            cache.start();
                        }
                        final boolean nx = ref.legacy != null && NxOpus.isNx(as::readAt);
                        if (nx) {
                            audioTmp[0] = File.createTempFile("legacy_opus_", ".ogg", getCacheDir());
                            try (FileOutputStream out = new FileOutputStream(audioTmp[0])) {
                                NxOpus.remux(as::readAt, as.getSize(), out);
                            }
                            as.close();
                            as = null;
                        } else {
                            ap = prepareMainAudio(as, audioTmp);
                        }
                        if (introWav != null && introWav.length > 0) {
                            is = IntroAudio.wav(introWav);
                            if (introExo) {
                                // 兼容模式：前奏也走 ExoPlayer（峰米系统播放器不支持 wav 数据源/私有缓存）。
                                // 后台只负责落盘成 .wav，ExoPlayer 必须在主线程创建。
                                introTmp[0] = cacheAudioToLocalFile(is, ".wav");
                            } else {
                                ip = new MpAudio(prepareAudioPlayer(is, introTmp));
                            }
                        }
                        final MediaDataSource vsrc = vs, asrc = as, isrc = is;
                        final AudioHandle mpAudio = ap;
                        final AudioHandle intro = ip;
                        ui.post(() -> {
                            // NX Opus and the MediaPlayer fallback both use the local Ogg file.
                            AudioHandle a = mpAudio;
                            final Exception[] audioErr = new Exception[1];
                            if (a == null && active && token == generation) {
                                try { a = prepareExoAudio(audioTmp[0]); }
                                catch (Exception ex) { audioErr[0] = ex; Log.e(TAG, "ExoPlayer audio fallback failed", ex); }
                            }
                            // 兼容模式的前奏：后台已落盘 .wav，主线程创建 ExoPlayer 播放器
                            AudioHandle introHandle = intro;
                            if (introHandle == null && introExo && introTmp[0] != null
                                    && active && token == generation) {
                                try { introHandle = prepareExoAudio(introTmp[0]); }
                                catch (Exception ex) { Log.w(TAG, "ExoPlayer intro fallback failed", ex); }
                            }
                            if (!active || token != generation || cache != playbackCache || a == null) {
                                if (cache != null) cache.close();
                                video.release(); if (a != null) a.release();
                                if (introHandle != null) introHandle.release();
                                closeQuietly(vsrc); closeQuietly(asrc); closeQuietly(isrc);
                                deleteTemp(audioTmp[0]); deleteTemp(introTmp[0]);
                                if (active && token == generation && cache == playbackCache && a == null)
                                    error("播放准备失败", audioErr[0] != null ? audioErr[0]
                                            : new IOException("音频解码失败(系统播放器与 ExoPlayer 均不支持)"));
                                return;
                            }
                            videoSource = vsrc; audioSource = asrc; audio = a; exoPlayer = video;
                            audioTempFile = audioTmp[0]; introTempFile = introTmp[0];
                            a.setOnEnd(() -> ui.post(() -> {
                                if (!active || video != exoPlayer || token != generation) return;
                                finishGameAndScore();

                            }));
                            if (nx && cache == null) {
                                a.setOnError(() -> error("NX 音频播放失败", new IOException("无法解码 Opus 主音轨"), token));
                            }
                            if (cache != null) {
                                if (asrc instanceof SmbMediaSource) {
                                    ((SmbMediaSource) asrc).updateBuffer(a.getDuration(), 0);
                                }
                                observeAudioBuffering(a, video, token);
                                ui.post(bufferTick);
                            }
                            DataSource.Factory factory = () -> new ExoVideo.Adapter(vsrc);
                            MediaSource mediaSource = new ProgressiveMediaSource.Factory(factory)
                                    .createMediaSource(MediaItem.fromUri("dancetv://video"));
                            video.addListener(new Player.Listener() {
                                public void onPlaybackStateChanged(int state) {
                                    if (video != exoPlayer || !active || token != generation) return;
                                    Log.i(TAG, "Exo state=" + state + " pos=" + video.getCurrentPosition()
                                            + " bufferedMs=" + video.getTotalBufferedDuration()
                                            + " cachePeakBytes=" + (cache == null ? 0 : cache.peakBytes()));
                                    if (cache != null && introRunning) {
                                        setBuffering(state == Player.STATE_BUFFERING, audioBuffering);
                                    }
                                    // 视频就绪后从 0 开始播放，完整保留前奏（前奏音 wav 同步起播）。
                                    if (state == Player.STATE_READY && active && !songStarted && !introJumpDone) {
                                        jumpToIntroStart(video);
                                    }
                                }
                                public void onVideoSizeChanged(androidx.media3.common.VideoSize vs) {
                                    Log.i(TAG, "VIDEO SIZE = " + vs.width + "x" + vs.height
                                            + " (decoded frame available)");
                                }
                                public void onRenderedFirstFrame() {
                                    if (video != exoPlayer || !active || token != generation) return;
                                    Log.i(TAG, "Video frame since playSongMs="
                                            + (SystemClock.elapsedRealtime() - songRequestedAt));
                                    // seek 到前奏起点后，这一帧才是落点的真实画面。此时才开播并启动对齐，
                                    // 避免 seek 刚发出、画面还没切过去就播声音导致卡顿/声画错位。
                                    if (active && !songStarted && introSeekPending) {
                                        introSeekPending = false;
                                        Log.i(TAG, "SEEK first frame rendered, start play pos="
                                                + video.getCurrentPosition());
                                        onIntroFrameReady(video);
                                    }
                                }
                                public void onPlayerError(PlaybackException e) {
                                    if (releasingVideo || video != exoPlayer || token != generation) {
                                        Log.w(TAG, "Exo ERROR ignored during release: " + e.errorCode);
                                        return; // 播完/退出释放解码器时的错误，属正常清理，不提示用户
                                    }
                                    Log.e(TAG, "Exo ERROR code=" + e.errorCode + " : " + e.getMessage(), e);
                                    error("视频播放失败", e, token);
                                }
                            });
                            video.setMediaSource(mediaSource);
                            video.prepare();
                            // 视频先就绪但先不播：jumpToIntroStart() 会从 0 起播，完整保留前奏。
                            video.setPlayWhenReady(false);
                            // 前奏 wav 是游戏自带的前奏音乐，与视频同从 0 起播、严格对齐。
                            // 正式音乐在 videoOffsetMs 由 musicAlignTick 切入，与画面无缝衔接。
                            if (introHandle != null) {
                                final AudioHandle introFinal = introHandle;
                                introPlayer = introFinal;
                                introSource = isrc;
                                introFinal.setOnEnd(() -> {
                                    if (introPlayer != introFinal) return;
                                    introPlayer = null;
                                    closeQuietly(isrc);
                                    introSource = null;
                                    introFinal.release();
                                });
                                // 前奏出错只摘掉前奏，不影响正式播放
                                introFinal.setOnError(() -> {
                                    if (introPlayer != introFinal) return;
                                    introPlayer = null;
                                    closeQuietly(isrc);
                                    introSource = null;
                                });
                            }
                        });
                    } catch (Exception e) {
                        // ExoPlayer 必须在创建它的主线程访问。此处在 media 后台线程，
                        // 直接 release 会抛 IllegalStateException: Player is accessed on the wrong thread
                        // 释放播放器必须切回主线程。
                        if (cache != null) cache.close();
                        ui.post(() -> {
                            video.release();
                            if (active && token == generation && cache == playbackCache)
                                error("播放准备失败", e, token);
                        });
                        if (ap != null) ap.release();
                        if (ip != null) ip.release();
                        closeQuietly(vs); closeQuietly(as); closeQuietly(is);
                        deleteTemp(audioTmp[0]); deleteTemp(introTmp[0]);
                    }
                });
            }
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {}
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
    }

    private void observeAudioBuffering(AudioHandle handle, ExoPlayer video, int token) {
        handle.setOnError(() -> {
            if (handle == audio && video == exoPlayer)
                error("播放准备失败", new IOException("主音轨读取或解码失败"), token);
        });
        if (handle instanceof MpAudio) {
            ((MpAudio) handle).mp.setOnInfoListener((mp, what, extra) -> {
                if (handle != audio || !songStarted) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START)
                    setBuffering(videoBuffering, true);
                else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END)
                    setBuffering(videoBuffering, false);
                return false;
            });
        } else if (handle instanceof ExoAudio) {
            ((ExoAudio) handle).exo.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (handle == audio && songStarted)
                        setBuffering(videoBuffering, state == Player.STATE_BUFFERING);
                }
            });
        }
    }

    private void setBuffering(boolean video, boolean sound) {
        if (videoBuffering == video && audioBuffering == sound) return;
        videoBuffering = video;
        audioBuffering = sound;
        waitingForMedia = video || sound;
        Log.i(TAG, "Buffering video=" + video + " audio=" + sound + " pos=" + audioClockMs);
        if (waitingForMedia) pauseMedia();
        else resumeMedia();
    }

    private void pauseMedia() {
        if (exoPlayer != null) exoPlayer.setPlayWhenReady(false);
        AudioHandle current = songStarted ? audio : introPlayer;
        if (current != null) {
            try { current.pause(); } catch (IllegalStateException ignored) {}
        }
    }

    private void resumeMedia() {
        if (!active || playPaused || backgrounded || pairing != null || waitingForMedia || !introRunning || exoPlayer == null) return;
        exoPlayer.setPlayWhenReady(true);
        if (!songStarted) {
            ui.removeCallbacks(introAlignTick);
            ui.removeCallbacks(musicAlignTick);
            ui.post(introAlignTick);
            ui.post(musicAlignTick);
        } else if (audio != null) {
            clockReadAt = SystemClock.elapsedRealtime();
            try { audio.start(); } catch (IllegalStateException ignored) {}
        }
    }

    /** 正式音频/歌词/动作提示开始。视频已到达对齐点，此时启动音乐与画面严格同步。 */
    private void beginSong() {
        if (!active || songStarted || audio == null) return;
        songStarted = true;
        if (roundPlayers.isEmpty()) preparePlayers();
        songFadeStart = System.currentTimeMillis();
        // 前奏阶段的 logo/歌词淡入重绘到此结束，后续交给 vsync frameCallback。
        ui.removeCallbacks(introFrameTick);
        // 主音频进入：停掉前奏环境音，避免它与正式歌曲重叠（有的 intro wav 长达数十秒）。
        ui.removeCallbacks(introAlignTick);
        if (introPlayer != null) {
            try { if (introPlayer.isPlaying()) introPlayer.stop(); } catch (Exception ignored) {}
            introPlayer.release();
            introPlayer = null;
        }
        closeQuietly(introSource); introSource = null;
        audioClockMs = 0;   // 评分时间轴归零，判定线程从此缓存读位置
        Log.i(TAG, "AUDIO PROBE type=" + audio.getClass().getSimpleName() + " before start");
        audio.start();
        // 主歌开始，评分判定从此刻起按音频播放位置对齐；纯欣赏模式不启用判定/评分
        scoringActive = true;
        // 用 vsync 帧回调驱动重绘，和屏幕刷新同步。
        Choreographer.getInstance().postFrameCallback(frameCallback);
        ui.removeCallbacks(preloadTick);
        ui.post(preloadTick);
    }

    private void closeQuietly(MediaDataSource ds) {
        if (ds != null) try { ds.close(); } catch (Exception ignored) {}
    }

    // 每帧（vsync）只做重绘，位置由 onDraw 实时取 audio.getCurrentPosition()，
    // 动作提示因此和屏幕刷新同步，彻底消除 50ms 轮询造成的滑动顿挫。
    private int frameTickCount;
    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        public void doFrame(long frameTimeNanos) {
            if (!active || !songStarted || audio == null) return;
            try {
                // 主线程刷新音频时钟缓存：判定线程(onGameFrame)只读 volatile，
                // 兼容 ExoPlayer 的主线程约束（正常 MediaPlayer 路径行为不变）。
                if (!waitingForMedia && audio.isPlaying()) {
                    audioClockMs = audio.getCurrentPosition();
                    clockReadAt = SystemClock.elapsedRealtime();
                    // 漏判补判遍历全部评分槽，不必每帧做：降到约每 3 帧(20Hz)一次，
                    // 判定窗口以百毫秒计，20Hz 足够及时，老电视上明显减轻主线程负担。
                    if ((++frameTickCount % 3) == 0) checkMissedSlots(audioClockMs);
                    timeline.invalidate();
                }
            } catch (IllegalStateException ignored) {}
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (pictures == null || level < TRIM_MEMORY_RUNNING_LOW) return;
        pictureLowMemory = true;
        images.resize(PICTURE_BUDGET / 2);
        pictures.requestTrim();
    }

    // Keep only one request in flight. Re-evaluate the deadline after each read or seek.
    private final Runnable preloadTick = new Runnable() {
        public void run() {
            if (pictures == null || clips.isEmpty()) return;
            ui.postDelayed(this, 120);
            if (pictureBusy || backgrounded) return;
            try {
                int position = songStarted && audio != null ? audio.getCurrentPosition() : 0;
                long buffered = exoPlayer == null ? 15000 : exoPlayer.getTotalBufferedDuration();
                RollingMediaCache cache = playbackCache;
                long budget = cache == null ? 15000 : cache.pictureBudgetMs();
                int ahead = PictoLoader.ahead(waitingForMedia || budget == 0,
                        Math.min(buffered, budget), pictureLowMemory);
                if (ahead == 0) return;
                long now = SystemClock.uptimeMillis();
                for (Clip c : clips) {
                    if (c.start > position + ahead) break;
                    if (c.start < position - 500 || images.get(c.path) != null
                            || !pictureRetries.ready(c.path, now)) continue;
                    loadPicto(c.path);
                    break;
                }
            } catch (IllegalStateException ignored) {}
        }
    };

    /** 只裁掉四周透明边，保留整张动作图（蓝+粉两人 + 箭头装饰）的完整内容。 */
    private Bitmap trimTransparent(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int[] pixels = new int[w * h];
        src.getPixels(pixels, 0, w, 0, 0, w, h);
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (((pixels[y * w + x] >>> 24) & 255) > 12) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        if (maxX < 0) return src;
        int pad = 4;
        int left = Math.max(0, minX - pad), top = Math.max(0, minY - pad);
        int right = Math.min(w, maxX + pad + 1), bottom = Math.min(h, maxY + pad + 1);
        return Bitmap.createBitmap(src, left, top, right - left, bottom - top);
    }

    private void loadPicto(String path) {
        PictoLoader current = pictures;
        pictureBusy = true;
        pictoWork.execute(() -> {
            if (current != pictures) return;
            try {
                PictoLoader.Image decoded = current.load(path);
                Bitmap big = decoded.png != null ? decodeArt(decoded.png, true) : decoded.pixels.bitmap();
                if (big == null) throw new IOException("Invalid picture");
                if (big.getWidth() > 256) {
                    int height = Math.max(1, Math.round(big.getHeight() * 256f / big.getWidth()));
                    Bitmap small = Bitmap.createScaledBitmap(big, 256, height, true);
                    big.recycle();
                    big = small;
                }
                int rawH = big.getHeight();
                Bitmap image = trimTransparent(big);
                if (image != big) big.recycle();
                ui.post(() -> {
                    if (current != pictures) {
                        image.recycle();
                        return;
                    }
                    pictureRetries.success(path);
                    pictoAspect = Math.max(pictoAspect, (float) image.getWidth() / image.getHeight());
                    if (pictoRawH <= 0) pictoRawH = rawH;
                    images.put(path, image);
                    if (active && timeline != null) timeline.invalidate();
                    nextPicture();
                });
            } catch (Exception ex) {
                ui.post(() -> {
                    if (current != pictures) return;
                    pictureRetries.failed(path, SystemClock.uptimeMillis(), ex instanceof PictoLoader.Missing);
                    nextPicture();
                });
            }
        });
    }

    private void nextPicture() {
        pictureBusy = false;
        ui.removeCallbacks(preloadTick);
        ui.post(preloadTick);
    }

    private ArrayList<Line> buildLines(ArrayList<Lyric> src) {
        ArrayList<Line> result = new ArrayList<>();
        if (src.isEmpty()) return result;

        // 原版数据缺陷容错：maps_y3_nx 的 Mister / Bo Peep Bo Peep 等歌，原始
        // .ktape.ckd 里所有 KaraokeClip 的 IsEndOfLine 全为 0，只按结束标志断行会把整首
        // 歌词拼成一行，屏幕上就是一长串。这里在「全曲没有任何行尾标记」时改用
        // 相邻字的时间间隔 + 行长上限自动断句。正常歌有行尾标记，走原逻辑不受影响。
        int eolCount = 0;
        for (Lyric l : src) if (l.lineEnd) eolCount++;
        boolean fallback = eolCount == 0 && src.size() > 1;

        double gapThresholdMs = 700.0;
        // 断行上限按「显示宽度」而非字符数——日文全角占2格，
        // 每行最多 32 个显示单位，约 16 个全角字，避免遮挡动作图。
        final int MAX_LINE_WIDTH = 32;
        if (fallback) {
            ArrayList<Double> gaps = new ArrayList<>();
            for (int i = 1; i < src.size(); i++) {
                double g = src.get(i).start - src.get(i - 1).start;
                if (g > 0) gaps.add(g);
            }
            if (!gaps.isEmpty()) {
                Collections.sort(gaps);
                double median = gaps.get(gaps.size() / 2);
                // 中位数×2 作阈值，再钳制到 400~1200ms，适配快歌/慢歌
                gapThresholdMs = Math.max(400.0, Math.min(1200.0, median * 2.0));
            }
            Log.i(TAG, "LYRIC line-end fallback: words=" + src.size()
                    + " gapThreshold=" + Math.round(gapThresholdMs) + "ms");
        }

        Line line = new Line();
        int lineWidth = 0; // 当前行显示宽度（全角=2，半角=1）
        for (int i = 0; i < src.size(); i++) {
            Lyric l = src.get(i);
            if (line.words.isEmpty()) line.first = l.start;
            line.words.add(l);
            line.text.append(l.value);
            line.last = l.end;
            for (int cp = 0; cp < l.value.length();) {
                int ch = l.value.codePointAt(cp);
                lineWidth += (ch >= 0x2E80) ? 2 : 1; // CJK/假名等全角按2格
                cp += Character.charCount(ch);
            }

            boolean split = l.lineEnd;
            if (fallback) {
                // 间隔够大=乐句边界；显示宽度超限=防日文全角行画到人物动作图上
                boolean gapEnd = i + 1 < src.size()
                        && (src.get(i + 1).start - l.start) > gapThresholdMs;
                if (gapEnd || lineWidth >= MAX_LINE_WIDTH) split = true;
            }
            if (split) {
                result.add(line);
                line = new Line();
                lineWidth = 0;
            }
        }
        if (!line.words.isEmpty()) result.add(line);
        return result;
    }

    private Line[] twoLines(int pos) {
        Line[] out = new Line[2];
        if (lyricLines.isEmpty()) return out;
        int index = 0;
        for (int i = 0; i < lyricLines.size(); i++) {
            if (lyricLines.get(i).first > pos) break;
            index = i;
        }
        out[0] = lyricLines.get(index);
        if (index + 1 < lyricLines.size()) out[1] = lyricLines.get(index + 1);
        return out;
    }

    private void drawGradientLine(Canvas c, Paint paint, Line line, int pos, float x, float y,
                                  int sungColor, int restColor, boolean active) {
        if (line == null || line.text.length() == 0) return;
        String full = line.text.toString();
        float fraction = Math.max(0, Math.min(1,(float)((pos-line.first)/Math.max(1,line.last-line.first))));
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSkewX(active ? -.08f : 0);
        float width = paint.measureText(full);
        float limit = c.getWidth() * .46f;
        if (width > limit) paint.setTextSize(paint.getTextSize()*limit/width);
        paint.setShadowLayer(5,0,2,0xee07051c);
        paint.setColor(restColor);
        c.drawText(full,x,y,paint);
        if (active && fraction > 0) {
            c.save();
            c.clipRect(0,0,x+Math.min(width,limit)*fraction,c.getHeight());
            paint.setColor(sungColor);
            c.drawText(full,x,y,paint);
            c.restore();
        }
        paint.clearShadowLayer();
        paint.setTextSkewX(0);
    }

    /**
     * 播放页黑遮罩：不是整层 alpha 淡出，而是从画面中央向左右两边清出透明区域，
     * 边缘用 18% 画宽的渐变羽化，视觉上是“中间先亮、向两边化开”。
     */
    private final class CenterOutFadeView extends View {
        private float progress;
        private Bitmap fill; // 有图时画游戏背景，替代原黑遮罩
        CenterOutFadeView(android.content.Context c) { super(c); }
        void setFill(Bitmap b) { fill = b; invalidate(); }
        void setProgress(float p) {
            progress = Math.max(0f, Math.min(1f, p));
            invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int layer = c.saveLayer(0, 0, w, h, null);
            Paint black = new Paint(Paint.ANTI_ALIAS_FLAG);
            if (fill != null && !fill.isRecycled()) {
                float s = Math.max((float) w / fill.getWidth(), (float) h / fill.getHeight());
                float dw = fill.getWidth() * s, dh = fill.getHeight() * s;
                c.drawBitmap(fill, null, new RectF((w - dw) / 2f, (h - dh) / 2f,
                        (w + dw) / 2f, (h + dh) / 2f), black);
            } else {
                black.setColor(theme.blackColor);
                c.drawRect(0, 0, w, h, black);
            }
            if (progress > 0f) {
                Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
                clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
                float cx = w / 2f;
                float half = w * progress;
                float feather = Math.max(1f, w * 0.18f);
                float left = cx - half - feather, right = cx + half + feather;
                float edge = feather / (right - left);
                LinearGradient g = new LinearGradient(left, 0, right, 0,
                        new int[]{0x00FFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0x00FFFFFF},
                        new float[]{0f, edge, 1f - edge, 1f}, Shader.TileMode.CLAMP);
                clear.setShader(g);
                c.drawRect(left, 0, right, h, clear);
            }
            c.restoreToCount(layer);
        }
    }

    /**
     * 无游戏背景图时（重播/快速试听连播）的过场黑化层：黑色从屏幕中间向两边铺开，
     * 把准备页背景柔和推黑。铺满后交给 startPlayback 的
     * CenterOutFadeView 从中间向两边化开露出视频——两段动画同向衔接，观感连贯。
     * 不读图、不缓存、不占常驻内存，播完即回收。
     */
    private final class CenterInBlackView extends View {
        private float progress;
        CenterInBlackView(android.content.Context c) { super(c); }
        void setProgress(float p) { progress = Math.max(0f, Math.min(1f, p)); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0 || progress <= 0f) return;
            float cx = w / 2f;
            float half = w * progress;                 // 从中心向两边扩张的半宽
            float feather = Math.max(1f, w * 0.18f);  // 边缘羽化，避免硬边
            float left = cx - half - feather, right = cx + half + feather;
            float edge = feather / (right - left);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            int bc = theme.blackColor;
            int bopaque = 0xff000000 | (bc & 0x00ffffff);
            int bclear = bc & 0x00ffffff; // 透明端：保留 RGB、alpha=0
            p.setColor(Color.BLACK);
            LinearGradient g = new LinearGradient(left, 0, right, 0,
                    new int[]{bclear, bopaque, bopaque, bclear},
                    new float[]{0f, edge, 1f - edge, 1f}, Shader.TileMode.CLAMP);
            p.setShader(g);
            c.drawRect(left, 0, right, h, p);
        }
    }

    private final Paint hudPaint = new Paint(Paint.ANTI_ALIAS_FLAG); // 右上角诊断面板复用，避免每帧 new

    private final class TimelineView extends View {
        private final Paint paint = new Paint(3);
        private final Paint fadePaint = new Paint();
        private final Paint logoPaint = new Paint(3);
        // 运动 HUD 图标 Path 复用：drawSportIcon 每帧调用，绝不能每帧 new Path（会 GC 抖动→画面掉帧）。
        private final android.graphics.Path hudFirePath = new android.graphics.Path();
        private final android.graphics.Path hudFireInnerPath = new android.graphics.Path();
        private final DanceHud hud = new DanceHud(theme);

        private void drawPlayers(Canvas c,float w,float h,int pos) {
            long now = SystemClock.uptimeMillis();
            int duration = audio == null ? 0 : audio.getDuration();
            c.save();
            c.scale(w/1600f,h/900f);
            boolean solo = roundPlayers.size()==1;
            hud.clock(c,pos,duration>0 ? pos/(float)duration : 0,solo);
            for (int i=0;i<roundPlayers.size();i++) {
                RoundPlayer sp=roundPlayers.get(i);
                String name=sp.name==null?"":sp.name;
                DanceHud.Slot slot=hud.slot(i);
                if (!name.equals(slot.player)) {
                    slot.player=name;
                    slot.portrait=null;
                    slot.picture=null;
                    if ("鬼鬼".equals(name) || "蛋蛋".equals(name))
                        slot.portrait=getDrawable("蛋蛋".equals(name)?R.drawable.home_plaid:R.drawable.home_red);
                    else slot.picture=avatarBitmap(sp.avatar);
                }
                PlayerCard card=sportHudCardsByPid.get(sp.pid);
                int calories=calcWorkoutKcal(card,0,pos);
                int stars=sp.score>0?scoreStars(sp.score):0;
                hud.player(c,i,name,sp.score,stars,stars==5?ringStarColor(stars,sp.score):theme.homeStar,
                        calories,sp.grade,now-sp.gradeAtMs,sp.shownRun,now,solo);
                c.save();
                if(solo){c.translate(573,28);c.scale(.92f,.92f);}
                drawFlame(c,i==0?179:1395,147,22,255,1);
                c.restore();
            }
            c.restore();
            drawEdgeBurst(c,w,h,now);
        }

        TimelineView() { super(MainActivity.this); setFocusable(false); }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            if (!active) return;
            // 前奏阶段主音频还没 start，不能因为 audio==null 就整页不画：
            // 版本 logo 必须从进入播放就显示，歌词也要能在第一句前 3 秒淡入。
            int pos = 0;
            boolean audioReady = false;
            if (audio != null) {
                try { pos = audio.getCurrentPosition(); audioReady = true; }
                catch (IllegalStateException ignored) {}
            }
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float beatMs = markers.length > 1 ? (float) (markers[1] - markers[0]) : 500f;
            if (beatMs < 100 || beatMs > 2000) beatMs = 500f;
            hud.backdrop(c,w,h);
            float line = w * 0.78f;
            float figureH = h * theme.figureHeightRatio * (figureScale() / 100f), lineY = h * Math.min(.892f,theme.lineYRatio); // 人物大小/判定线位置由皮肤 figure 段配置（缺省 0.18/0.945），倍率按界面设置
            float pulse = 1f - (pos % beatMs) / beatMs;
            float sw = w * segHalfWidth;
            if (segHalfWidth > .0401f) line -= (w - line - sw)*.2f;
            if (songStarted && audioReady) {
            hud.lane(c,line,lineY,sw,h,pulse,accentColor);
            int n = clips.size();
            if (n > 0) {
                // 固定提前量匀速：每张图从画面外 offX 到判定线 line 用恒定时间，
                // 速度=(offX-line)/提前量，与 BPM 无关；图间距=速度×真实动作间隔，快歌密慢歌疏。
                double fadeMs = (pictoStepMs > 120 ? pictoStepMs : 450.0) / 2.0;
                float offX = w + figureH * 1.2f; // 裁剪区右缘之外，整张图在画面外
                double approachMs = (segHalfWidth <= 0.0401f) ? PICTO_APPROACH_SOLO_MS : PICTO_APPROACH_MS;
                float pxPerMs = (float) ((offX - line) / approachMs);
                // 最小间距保护：相邻动作图中心距至少=图宽×0.9（允许约10%轻微重叠）。
                // 只有固定提前量算出的速度不足（宽图/密歌会贴在一起）时才提速；
                // 慢歌间隔大、本来就分开，保持原速不变（丝滑观感不动）。
                // 允许相邻动作图重叠约 10%，限制宽图的加速幅度。
                float figW = figureH * (pictoAspect > 0 ? pictoAspect : 1.6f) * 0.9f;
                double stepForGap = pictoStepMs > 120 ? pictoStepMs : 450.0;
                float needPxPerMs = (float) (figW / stepForGap);
                if (needPxPerMs > pxPerMs) pxPerMs = needPxPerMs;

                int i = 0;
                while (i < n && clips.get(i).start <= pos) i++;

                // 动作线同屏张数：单人4张、2人及以上3张（均含已过线淡出的那张）。
                // 按「远→近」绘制（近处后画盖上层）。
                // scanned 仅作兜底：图未解码时防止每帧遍历整条曲谱几百个 clip；
                int maxVisible = (segHalfWidth <= 0.0401f) ? 4 : 3; // 1人4张，2人及以上3张
                // 回溯窗口必须覆盖整段匀速滑行，而不是写死 5 张：快歌 2600ms 能跨 6 张以上，
                // 固定 5 张会把仍在滑行、尚未到线的图甩出收集范围 = 动作提示半路消失。
                // 正常图在窗口内早已淡出（continue 跳过），扩大窗口不改变同屏张数与观感。
                int back = Math.max(12, Math.min(40, (int) Math.ceil(approachMs / stepForGap) + 6));
                int collectFrom = Math.max(0, i - back);
                int vis = 0;
                int scanned = 0;
                for (int j = collectFrom; j < n && vis < maxVisible && scanned < VISIBLE_CAP; j++, scanned++) {
                    Clip cj = clips.get(j);
                    double dJ = cj.start - pos; // >0 未到红线，<0 已过线
                    // 晚到图按剩余时间加速、准时到线，淡出基准统一回曲谱 start。
                    // 准时到线后按 start 淡出，不会在半路消失。
                    double arriveMs = cj.start;
                    if (pos - arriveMs >= fadeMs) continue;    // 已到线且淡出完毕
                    if (images.get(cj.path) == null) continue; // 图还没加载好
                    // 首次可画时记录入场时机：解码偏晚的图从画面外同速补入，不加速追赶。
                    // 必须在收集阶段、确认已解码后做——绘制阶段可能因为名额已满根本轮不到这张图。
                    if (cj.enterPosMs < 0) {
                        cj.enterPosMs = pos;
                        cj.entersLate = line + (float) Math.max(0, dJ) * pxPerMs <= w;
                    }
                    visibleClips[vis++] = j;
                }

                c.save();
                // 裁剪区只限制动作图绘制在右下区域，绝不能切到图本身。
                // 按判定线和最大动作图尺寸留出淡出动画所需的空间。
                float maxDrawW = figureH * (pictoAspect > 0 ? pictoAspect : 1.6f) * 1.12f * 1.12f;
                float clipLeft = Math.max(0f, Math.min(w * 0.5f, line - maxDrawW * 0.5f - dp(8)));
                float clipTop = Math.max(0f, Math.min(h * 0.68f, lineY - figureH * 1.12f - dp(8)));
                c.clipRect(clipLeft, clipTop, w, h);
                for (int q = vis - 1; q >= 0; q--) { // 远→近：索引大的 delta 大、更靠右
                    int j = visibleClips[q];
                    Clip clip = clips.get(j);
                    Bitmap image = images.get(clip.path);
                    // 淡出基准与收集阶段一致：恢复"追上来"后统一用曲谱 start（晚到图已准时到线，不会半路消失）。
                    double arriveMs = clip.start;
                    double delta = arriveMs - pos;
                    // 淡化按真实时间：越过红线后用同一 fadeMs 淡出，速度一致。
                    double over = -delta;
                    float grow = over > 0 ? (float) Math.min(1, over / fadeMs) : 0f;
                    // 固定放大比例：figureH / pictoRawH。pictoRawH 是原始纹理画布高度，所有 pictogram 一致。
                    float refH = pictoRawH > 0 ? pictoRawH : image.getHeight();
                    float k = figureH / refH * (1 + 0.12f * grow) * (q == 0 ? 1f : .88f);
                    float drawH = image.getHeight() * k;
                    float drawW = image.getWidth() * k;
                    // 正常解码的图：统一从画面外 offX 用固定速度 pxPerMs 匀速滑到判定线。
                    // 延迟解码的图按剩余时间调整速度，确保在 clip.start 到达判定线。
                    float x;
                    if (clip.enterPosMs < 0) {
                        clip.enterPosMs = pos;
                        float xAtEnter = line + (float) Math.max(0, clip.start - pos) * pxPerMs;
                        clip.entersLate = xAtEnter <= w; // 首次可画时匀速位置已在画面内 = 解码偏晚
                    }
                    if (clip.entersLate) {
                        // 晚到图：从 offX 出发，按剩余时间准时滑到判定线。
                        double remain = clip.start - clip.enterPosMs;
                        float t = remain > 0 ? (float) Math.max(0, Math.min(1, (pos - clip.enterPosMs) / remain)) : 1f;
                        x = offX + (line - offX) * t;
                    } else {
                        x = line + (float) Math.max(0, delta) * pxPerMs; // 原匀速
                    }
                    paint.setAlpha((int) ((q == 0 ? 255 : q == 1 ? 193 : 151) * (1 - grow)));
                    // 复用 RectF，避免每帧每张图都 new 一个对象触发 GC（密集歌一屏多张时尤其明显）
                    pictoRect.set(x - drawW / 2, lineY - drawH, x + drawW / 2, lineY);
                    c.drawBitmap(image, null, pictoRect, paint);
                }
                paint.setAlpha(255);
                c.restore();
            }
            } // 正式歌曲才开始画人物/判定线；前奏阶段只画 logo/歌词

            // 统一时间轴：距“第一句歌词”还有多少毫秒。
            // 前奏阶段主音频还没 start（pos 恒为 0），必须用视频位置算；主歌阶段用音频位置算。
            // 这样 logo 淡出与歌词淡入能在同一时刻（第一句前 3 秒）平滑交接。
            final float LYRIC_FADE_MS = 3000f;   // 歌词在第一句前 3 秒开始出现
            final float FADE_DUR_MS = 1000f;     // 所有淡入/淡出过程统一为 1 秒
            final float LOGO_FADE_START_MS = 4000f; // logo 比歌词早 1 秒开始淡出
            float msToLyric;
            if (firstLyricMs >= 0) {
                if (songStarted && audioReady) {
                    msToLyric = firstLyricMs - pos;              // 主歌：pos 是音频位置
                } else if (exoPlayer != null && introJumpDone) {
                    // 前奏：视频从 0 起播，第一句歌词的绝对时间 = videoOffsetMs + firstLyricMs，
                    // 距现在的差 = (videoOffsetMs - videoPos) + firstLyricMs。
                    // 必须等 introJumpDone（视频已就绪并从 0 开播）后才算——刚 build 完、
                    // 还没开始播时 position 停在 0，会算出偏小的值提前闪歌词。
                    msToLyric = (videoOffsetMs - exoPlayer.getCurrentPosition()) + firstLyricMs;
                } else {
                    // exoPlayer 还没就绪/还没开播：保持 logo 档位，不画歌词。
                    // 绝不能把 msToLyric 当成 firstLyricMs —— 第一句早的歌会立刻全亮闪出歌词。
                    msToLyric = LOGO_FADE_START_MS;
                }
            } else {
                // 歌词时间点还没解析出来：让版本 logo 保持全亮、歌词保持不画。
                // 绝不能用 -99999 —— 那既会让 logo 瞬间消失，又会误触发下方
                // "msToLyric <= LYRIC_FADE_MS" 的歌词绘制条件，闪出默认/上一首歌词。
                msToLyric = LOGO_FADE_START_MS;
            }

            // 版本 logo：进入播放后 1 秒淡入；比歌词早 1 秒开始淡出，也用 1 秒淡完。
            // msToLyric > 4000 全亮；4000→3000 淡出；之后完全消失（歌词接管）。
            if (msToLyric > 0f) {
                Bitmap verBmp = playOriginal > 0 ? iconCache.get(verLogoRel(playOriginal)) : null;
                if (verBmp == null) verBmp = iconCache.get("list/verlogo/jd.png");
                if (verBmp != null) {
                    float fadeIn = Math.min(1f, Math.max(0f,
                            (System.currentTimeMillis() - playbackEnterMs) / FADE_DUR_MS));
                    float fadeOut = msToLyric >= LOGO_FADE_START_MS ? 1f
                            : Math.max(0f, (msToLyric - (LOGO_FADE_START_MS - FADE_DUR_MS))
                                    / FADE_DUR_MS);
                    float a = Math.min(fadeIn, fadeOut);
                    logoPaint.setAlpha((int) (255 * a));
                    float lh = h * 0.11f, lw = lh * verBmp.getWidth() / verBmp.getHeight();
                    // 左边距 = 下边距：都以屏幕宽度的 5% 为基准（1920 下约 96px）。
                    float margin = w * 0.05f;
                    float lx = margin, ly = h - margin - lh;
                    c.drawBitmap(verBmp, null, new RectF(lx, ly, lx + lw, ly + lh), logoPaint);
                    logoPaint.setAlpha(255);
                }
            }

            // 歌词：距第一句 3 秒时开始出现，但淡入只用 1 秒（到提前 2 秒时已全亮）。
            int layer = -1;
            if (firstLyricMs >= 0 && msToLyric <= LYRIC_FADE_MS) {
                float fade = (LYRIC_FADE_MS - msToLyric) / FADE_DUR_MS;
                float lyricAlpha = Math.min(1f, Math.max(0f, fade));
                fadePaint.setAlpha((int) (255 * lyricAlpha));
                layer = c.saveLayer(0, 0, w, h, fadePaint);
            }

            // 只有歌词时间点已解析（firstLyricMs>=0）且进入 3 秒窗口才画歌词。
            // 关键：firstLyricMs<0（解析中/无歌词）时绝不画——否则会把默认或上一首
            // 歌词全亮闪出，解析完成后又瞬间消失。这就是"加载后闪现歌词"的根因。
            if (firstLyricMs >= 0 && msToLyric <= LYRIC_FADE_MS) {
                Line[] lines = twoLines(pos);
                paint.clearShadowLayer(); // 歌词不要发光/阴影特效
                paint.setFakeBoldText(true);
                paint.setTextSize(h * 0.042f);
                drawGradientLine(c, paint, lines[0], pos, w * 0.03f, h * 0.871f,
                        accentColor, theme.homeText, true);
                paint.setFakeBoldText(false);
                paint.setTextSize(h * 0.034f);
                // 白描边保留，浅灰字芯 + 白描边在暗背景上清晰可读。
                drawGradientLine(c, paint, lines[1], pos, w * 0.03f, h * 0.923f,
                        theme.homeText, 0xddececf8, false);
                paint.clearShadowLayer();
            }
            // 淡入层只作用于歌词：在此结束，判定线/白线不受影响、始终显示。
            if (layer >= 0) { c.restoreToCount(layer); layer = -1; }

            // 运动模式浮层：左侧歌词上方实时显示心率/当日燃脂/当日运动时长。
            // 进歌 2 秒淡入、结束前 2 秒淡出；文字用歌词高亮色 accentColor。
            if (!roundPlayers.isEmpty()) {
                drawPlayers(c,w,h,songStarted && audioReady ? pos : 0);
            }

            // 游玩中未参与玩家按键提示：动作提示正上方、靠右对齐。
        // 歌词强调色彩字 + 白色描边；淡入/显示/淡出时长与文字均取当前主题 lateJoinHint 配置。
        // 显示期间继续按键不刷新（showLateJoinHint 里直接忽略），消失后再按才重新显示。
        if (lateJoinHintShowing && lateJoinHintStartMs > 0) {
            long age = SystemClock.uptimeMillis() - lateJoinHintStartMs;
            long fi = lateHintMs(theme != null ? theme.lateJoinHintFadeInMs : 500L);
            long hold = lateHintMs(theme != null ? theme.lateJoinHintHoldMs : 3000L);
            long fo = lateHintMs(theme != null ? theme.lateJoinHintFadeOutMs : 500L);
            long total = fi + hold + fo;
            if (age >= total) {
                lateJoinHintShowing = false; // 本轮结束，下次按键才会重新显示
            } else {
                float ha;
                if (age < fi) ha = age / (float) fi;
                else if (age < fi + hold) ha = 1f;
                else ha = 1f - (age - fi - hold) / (float) fo;
                ha = Math.max(0f, Math.min(1f, ha));
                // 关键：setColor() 会连 alpha 一起覆盖，所以不能再单独 setAlpha()。
                // 必须把 alpha 编进颜色里（a8<<24 | RGB），否则淡入淡出被覆盖成全不透明。
                int a8 = (int) (255 * ha);
                paint.setShader(null);
                paint.setFakeBoldText(true);
                paint.setTextSize(h * 0.042f);          // 与歌词主行同字号
                paint.setTextAlign(Paint.Align.RIGHT);
                float hintX = w - w * 0.02f;            // 右对齐，右侧留边距
                // 位置跟随动作图大小变化：动作图底部在判定线 h*0.945，图高随「提示大小」设置 figureScale 变化。
                // 取动作图实际顶部（判定线 - 图高）再往上留一点间距作基线，动作放大缩小时提示自动跟随。
                float actionTopY = lineY - figureH;
                float hintY = actionTopY - h * 0.012f;
                String hintText = theme != null && theme.lateJoinHintText != null && !theme.lateJoinHintText.isEmpty()
                        ? theme.lateJoinHintText : "本局结束后可加入";
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(Math.max(3f, paint.getTextSize() * 0.18f));
                // 轻微缩放配合淡入淡出，出现/消失更明显（锚点在右对齐点）。
                c.save();
                c.translate(hintX, hintY);
                float sc = 0.88f + 0.12f * ha;
                c.scale(sc, sc);
                paint.setStyle(Paint.Style.STROKE);     // 白色描边
                paint.setColor((a8 << 24) | 0xFFFFFF);
                c.drawText(hintText, 0, 0, paint);
                paint.setStyle(Paint.Style.FILL);       // 歌词强调色彩字
                paint.setColor((a8 << 24) | (accentColor & 0x00FFFFFF));
                c.drawText(hintText, 0, 0, paint);
                c.restore();
                paint.setStyle(Paint.Style.FILL);
                paint.setTextAlign(Paint.Align.LEFT);    // 恢复默认，避免污染同帧后续绘制
                paint.setFakeBoldText(false);
                paint.setAlpha(255);
            }
        }
        }
        private void drawFlame(Canvas c, float x, float baseline, float size, int a8, float scale) {
            c.save();
            float sc = size * scale;                       // 心跳放大后的实际边长
            float left = x + size * 0.5f - sc * 0.5f;      // 放大后以图标中心对齐原位
            float top = baseline - sc;
            // 坐标换算：单位 0..1 → 像素 [left, left+sc] / [top, top+sc]
            final float P = sc;
            sportIconPaint.setStrokeJoin(Paint.Join.ROUND);
            sportIconPaint.setStrokeCap(Paint.Cap.ROUND);
            sportIconPaint.setAlpha(a8);

            {
                // 火焰：单位路径逐段映射到像素（不缩放 Canvas），橙色实心 + 深橙描边 + 明黄内焰（Path 复用）
                android.graphics.Path fp = hudFirePath;
                fp.reset();
                fp.moveTo(left + P * 0.52f, top + P * 0.02f);
                fp.cubicTo(left + P * 0.60f, top + P * 0.28f, left + P * 0.92f, top + P * 0.44f, left + P * 0.90f, top + P * 0.72f);
                fp.cubicTo(left + P * 0.89f, top + P * 0.92f, left + P * 0.72f, top + P * 1.02f, left + P * 0.5f, top + P * 1.02f);
                fp.cubicTo(left + P * 0.28f, top + P * 1.02f, left + P * 0.11f, top + P * 0.92f, left + P * 0.10f, top + P * 0.72f);
                fp.cubicTo(left + P * 0.09f, top + P * 0.50f, left + P * 0.28f, top + P * 0.36f, left + P * 0.38f, top + P * 0.16f);
                fp.cubicTo(left + P * 0.42f, top + P * 0.34f, left + P * 0.44f, top + P * 0.42f, left + P * 0.52f, top + P * 0.02f);
                fp.close();
                sportIconPaint.setStyle(Paint.Style.FILL);
                sportIconPaint.setColor(0xFFFF8A1F);
                c.drawPath(fp, sportIconPaint);
                sportIconPaint.setStyle(Paint.Style.STROKE);
                sportIconPaint.setStrokeWidth(dp(1) * 1.2f);
                sportIconPaint.setColor(0xFFC25E10);
                c.drawPath(fp, sportIconPaint);
                android.graphics.Path fi = hudFireInnerPath;
                fi.reset();
                fi.moveTo(left + P * 0.52f, top + P * 0.46f);
                fi.cubicTo(left + P * 0.60f, top + P * 0.62f, left + P * 0.74f, top + P * 0.70f, left + P * 0.72f, top + P * 0.84f);
                fi.cubicTo(left + P * 0.71f, top + P * 0.96f, left + P * 0.62f, top + P * 1.0f, left + P * 0.51f, top + P * 1.0f);
                fi.cubicTo(left + P * 0.38f, top + P * 1.0f, left + P * 0.29f, top + P * 0.92f, left + P * 0.30f, top + P * 0.80f);
                fi.cubicTo(left + P * 0.31f, top + P * 0.68f, left + P * 0.42f, top + P * 0.60f, left + P * 0.52f, top + P * 0.46f);
                fi.close();
                sportIconPaint.setStyle(Paint.Style.FILL);
                sportIconPaint.setColor(0xFFFFD54F);
                c.drawPath(fi, sportIconPaint);
            }
            sportIconPaint.setAlpha(255);
            c.restore();
        }

    }
    private int scoreStars(int score) {
        int lv = starLevel(score);
        return lv >= 5 ? 5 : lv;
    }

    /** 名字框字号自适应：最多 6 汉字 / 12 英文，超长自动缩小到框宽内。 */
    private static final int[] EDGE_GOLD = {0xFFFFF176, 0xFFFFD54F, 0xFFFFB300, 0xFFFF8F00};
    private final Paint edgeBurstPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF edgeBurstRect = new RectF();
    private static final int EDGE_RINGS = 6;   // 从外向内的闪烁边框圈数

    /** 仅 G/Y 触发——金色直角矩形边框从画面最边缘向中心逐圈推进闪烁，持续 2 秒（循环 2 轮）。纯描边，不用 setShadowLayer。 */
    private void drawEdgeBurst(Canvas c, float w, float h, long now) {
        if (edgeBurstAtMs <= 0) return;
        long age = now - edgeBurstAtMs;
        final long DUR = 2000L;
        if (age < 0 || age > DUR) return;
        // 两轮推进：每轮 1000ms，wave=0..1；ring 由外(0)到内(EDGE_RINGS-1)依次点亮
        float wave = (age % 1000L) / 1000f;
        float globalFade = 1f - age / (float) DUR; // 整体缓慢减弱，末尾收尾
        for (int i = 0; i < EDGE_RINGS; i++) {
            float start = i * (0.62f / EDGE_RINGS); // 外圈先亮，内圈依次延后
            float local = (wave - start) / 0.30f;   // 单圈亮起窗口
            if (local < 0f || local > 1f) continue;
            // 快亮慢灭的脉冲
            float pulse = local < 0.3f ? (local / 0.3f) : (1f - (local - 0.3f) / 0.7f);
            if (pulse <= 0f) continue;
            float stroke = dp(14) - i * dp(2);
            float inset = stroke * 0.5f + i * dp(13); // 外圈描边外沿正好贴齐画面边缘
            edgeBurstRect.set(inset, inset, w - inset, h - inset);
            edgeBurstPaint.setStyle(Paint.Style.STROKE);
            edgeBurstPaint.setStrokeWidth(stroke);
            edgeBurstPaint.setColor(withAlpha(EDGE_GOLD[i % EDGE_GOLD.length],
                    (int) (235 * pulse * (0.55f + 0.45f * globalFade))));
            c.drawRect(edgeBurstRect, edgeBurstPaint); // 直角矩形，贴合大屏直角边框
        }
    }

    private static String gradeWord(String key) {
        for (int i = 0; i < GRADE_KEYS.length; i++)
            if (GRADE_KEYS[i].equals(key)) return GRADE_WORDS[i];
        return key;
    }

    /** 载入歌曲时预加载全套判定图到缓存：A-E/G 一定会反复弹，提前读好避免每次判定才现读磁盘。
     *  走 requestIcon 的 iconCache/iconLoading 去重机制，重复调用无副作用。 */
    private static int ringStarColor(int stars, int score) {
        return starColor(starLevel(score));
    }

    /** 判定词位图缓存：白描边+彩字(完美彩虹渐变)，一次烘焙反复用，杜绝每帧 new LinearGradient 卡顿。 */
    private static final class PlayerCard {
        String id;       // 稳定 id（"c1","c2"...），首启生成后不变
        String name;     // 昵称
        int color;       // 色卡 ARGB
        String avatar;   // 头像（皮肤相对路径 / data:image base64，可空）
        String biliUid;
        int weightKg;    // 运动参数：体重 kg（卡路里估算用，0=未设置按默认60）
        int heightCm;    // 运动参数：身高 cm（档案展示）
        int age;         // 运动参数：年龄（档案展示）
        int gender;      // 运动参数：性别（0=未设置/1=男/2=女，档案展示）
        org.json.JSONArray history; // 战绩：[[歌名, 时间字符串, 分数], ...]，最近在前，最多 30 条
    }
    private final ArrayList<PlayerCard> playerCards = new ArrayList<>();
    private static final int[] CARD_PALETTE = {
            0xFF4FC3F7, 0xFFFF6FB5, 0xFFFFA726, 0xFF38E07B, 0xFFB388FF,
            0xFFFF5252, 0xFF00E5FF, 0xFFFFD400
    };

    /** 读取玩家档案库；首次启动（无存档）用名字池生成一批默认卡落盘。 */
    private void loadPlayerCards() {
        playerCards.clear();
        try {
            String json = getSharedPreferences(PREF_PLAYER_CARDS, MODE_PRIVATE)
                    .getString(KEY_CARDS_JSON, "");
            if (json != null && !json.isEmpty()) {
                org.json.JSONArray arr = new org.json.JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject o = arr.getJSONObject(i);
                    PlayerCard c = new PlayerCard();
                    c.id = o.optString("id", "c" + (i + 1));
                    c.name = o.optString("name", "玩家");
                    c.color = o.optInt("color", CARD_PALETTE[i % CARD_PALETTE.length]);
                    c.avatar = o.optString("avatar", "");
                    c.biliUid = o.optString("biliUid", "");
                    c.weightKg = o.optInt("weightKg", 0);
                    c.heightCm = o.optInt("heightCm", 0);
                    c.age = o.optInt("age", 0);
                    c.gender = o.optInt("gender", 0);
                    org.json.JSONArray hist = o.optJSONArray("history");
                    c.history = hist != null ? hist : new org.json.JSONArray();
                    playerCards.add(c);
                }
            }
        } catch (Exception e) {
            playerCards.clear();
        }
        if (playerCards.isEmpty()) {
            // 首次启动时创建默认玩家。
            // 第2个人起接入时分临时卡，只有本局玩出成绩(>0)才转正落盘，昵称默认「舞者+数字」。
            playerCards.add(newPlayerCard("舞者1", CARD_PALETTE[0]));
            savePlayerCards();
        } else {
            // 检测重复/空 id，重新分配唯一 id；同名卡合并战绩后去重。
            dedupePlayerCards();
        }
    }

    /** 重复 id 重新分配，同名卡 history 并集后只留一张。 */
    private void dedupePlayerCards() {
        try {
            java.util.HashSet<String> seenId = new java.util.HashSet<>();
            java.util.LinkedHashMap<String, PlayerCard> byName = new java.util.LinkedHashMap<>();
            java.util.ArrayList<PlayerCard> out = new java.util.ArrayList<>();
            boolean changed = false;
            for (PlayerCard c : playerCards) {
                if (c.id == null || c.id.isEmpty() || seenId.contains(c.id)) {
                    c.id = freshCardId();
                    changed = true;
                }
                seenId.add(c.id);
                String nm = c.name == null ? "" : c.name;
                PlayerCard exist = byName.get(nm);
                if (exist != null) {
                    exist.history = mergeCardHistory(exist.history, c.history); // 同名合并战绩
                    changed = true;
                } else {
                    byName.put(nm, c);
                    out.add(c);
                }
            }
            if (changed) {
                playerCards.clear();
                playerCards.addAll(out);
                savePlayerCards();
            }
        } catch (Exception e) {
            Log.w(TAG, "dedupePlayerCards: " + e);
        }
    }

    private String cardsJson() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (PlayerCard c : playerCards) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", c.id);
                o.put("name", c.name);
                o.put("color", c.color);
                o.put("avatar", c.avatar == null ? "" : c.avatar);
                o.put("biliUid", c.biliUid == null ? "" : c.biliUid);
                o.put("weightKg", c.weightKg);
                o.put("heightCm", c.heightCm);
                o.put("age", c.age);
                o.put("gender", c.gender);
                o.put("history", c.history != null ? c.history : new org.json.JSONArray());
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) { return "[]"; }
    }

    /** 卡库变更自动备份：写 //sdcard/jdtv_cards_backup/cards_<时间戳>.json，保留最近 20 份。 */
    private void backupPlayerCards(String newJson) {
        try {
            String old = getSharedPreferences(PREF_PLAYER_CARDS, MODE_PRIVATE)
                    .getString(KEY_CARDS_JSON, "");
            if (old == null || old.isEmpty() || old.equals(newJson)) return;
            java.io.File dir = new java.io.File(android.os.Environment.getExternalStorageDirectory(),
                    "jdtv_cards_backup");
            if (!dir.exists() && !dir.mkdirs()) return;
            String ts = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
                    .format(new java.util.Date());
            java.io.FileWriter fw = new java.io.FileWriter(new java.io.File(dir, "cards_" + ts + ".json"));
            try { fw.write(old); } finally { fw.close(); }
            java.io.File[] fs = dir.listFiles();
            if (fs != null && fs.length > 20) {
                java.util.Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
                for (int i = 0; i < fs.length - 20; i++) fs[i].delete();
            }
        } catch (Exception e) {
            Log.w(TAG, "backupPlayerCards: " + e);
        }
    }

    private void savePlayerCards() {
        String json = cardsJson();
        backupPlayerCards(json);
        getSharedPreferences(PREF_PLAYER_CARDS, MODE_PRIVATE).edit()
                .putString(KEY_CARDS_JSON, json).apply();
    }

    private static String cardHistoryLine(org.json.JSONArray row, java.text.SimpleDateFormat sdf) {
        String song = row.optString(0, "");
        int score = row.optInt(2, 0);
        long durMs = row.optLong(3, 0);
        int kcal = row.optInt(4, 0);
        int avgHr = row.optInt(5, 0);
        long ts = row.optLong(8, 0);
        String time = ts > 0 ? sdf.format(new java.util.Date(ts)) : row.optString(1, "");
        String line = time + "  " + workoutDurationText(durMs) + "  " + kcal + " 千卡  " + score + " 分"
                + (avgHr > 0 ? "  心率" + avgHr : "") + (song.isEmpty() ? "" : "  " + song);
        return line;
    }

    /** 给一张玩家档案追加运动记录（与首页运动记录同源）：歌名+时间+分数+时长+千卡+心率+体重，最近在前最多30条，立即落盘。
     *  前3项保持旧格式兼容（[歌名,时间字符串,分数]），第4项起为新字段；读取处用 optXXX 兼容旧记录。 */
    private void recordCardResult(String cardId, String songName, int score,
                                  long durMs, int avgHr, int maxHr, int weightKg) {
        if (cardId == null) return;
        PlayerCard card = null;
        for (PlayerCard c : playerCards) if (cardId.equals(c.id)) { card = c; break; }
        if (card == null) return;
        if (card.history == null) card.history = new org.json.JSONArray();
        try {
            long now = System.currentTimeMillis();
            int kg = weightKg > 0 ? weightKg : workoutWeightKg();
            // 新公式：身高/体重/年龄/性别+心率（card 已有全参数）
            int kcal = calcWorkoutKcal(card, avgHr, durMs);
            org.json.JSONArray row = new org.json.JSONArray();
            row.put(songName);                                    // 0 歌名
            row.put(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                    .format(new java.util.Date(now)));            // 1 时间字符串
            row.put(score);                                       // 2 分数（旧格式到此项）
            row.put(durMs);                                       // 3 时长ms
            row.put(kcal);                                        // 4 千卡
            row.put(avgHr);                                       // 5 平均心率
            row.put(maxHr);                                       // 6 最高心率
            row.put(kg);                                          // 7 体重kg
            row.put(now);                                         // 8 时间戳ms
            card.history.put(0, row);
            while (card.history.length() > MAX_WORKOUT_RECORDS) card.history.remove(card.history.length() - 1);
            savePlayerCards();
        } catch (Exception ignored) {}
    }

    /** 新建一张玩家档案（随机名字+颜色），不落盘，由调用方决定何时 save。 */
    private static long cardIdSeq = 0;
    /** 唯一卡 id：毫秒时间戳在首启批量建卡时会撞号（8 张默认卡同毫秒→全同 id），必须加 nanoTime+序号。 */
    private static String freshCardId() {
        return "c" + System.currentTimeMillis() + "_" + Long.toHexString(System.nanoTime())
                + "_" + Long.toHexString(cardIdSeq++);
    }

    private PlayerCard newPlayerCard(String name, int color) {
        PlayerCard c = new PlayerCard();
        c.id = freshCardId();
        c.name = (name == null || name.isEmpty() ? "新玩家" : name);
        c.color = color;
        c.avatar = "";
        c.history = new org.json.JSONArray();
        return c;
    }

    /** 名字限长：最多 6 汉字 或 12 英文字符（汉字按2英文宽度计），超出截断并加 "..."。 */
    private static String shortPlayerName(String s) {
        if (s == null) return "";
        int units = 0;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int w = (cp >= 0x2E80) ? 2 : 1; // CJK 等宽字符按 2 计
            if (units + w > 12) { sb.append("..."); break; }
            sb.appendCodePoint(cp);
            units += w;
            i += Character.charCount(cp);
        }
        return sb.toString();
    }

    /** 每只已确认的手柄独占一个评分槽，两人可选择同一角色。 */
    private void preparePlayers() {
        roundPlayers.clear();
        int ci = 0;
        // 上界用 max(scoreNumCoach, selectNumCoach)：进歌过场早期 scoreNumCoach 可能还是上一首的旧值，
        // 而认领时 coach 已被 onPlayerSelect 限制 < selectNumCoach（本曲舞者数），取大者既不会漏掉本曲
        // 已认领的玩家，也不会放进 coach 越界的玩家。
        int coachBound = Math.max(scoreNumCoach, selectNumCoach);
        for (SelPlayer p : selPlayers) {
            if (p.coach < 0 || p.coach >= coachBound) continue; // 只显示认领了有效角色位的玩家
            RoundPlayer sp = new RoundPlayer();
            sp.src = p.src; sp.pid = p.pid;
            sp.cardId = p.cardId;
            sp.name = shortPlayerName(p.name);
            sp.color = p.color != 0 ? p.color : CARD_PALETTE[ci % CARD_PALETTE.length];
            sp.avatar = p.avatar;
            sp.coach = p.coach;   // 名牌贴图位置（角色位），可与别人相同
            sp.scoreSlot = ci;    // 每个设备独立评分槽=已认领序号，即便 coach 相同也各自计分
            sp.score = 0; sp.grade = null; sp.gradeAtMs = 0;
            roundPlayers.add(sp);
            ci++;
        }
        dedupPlayerCards(); // 一张玩家档案只允许一个玩家，旧存档/换卡重复的换成空闲卡
    }

    /** 兜底：两个玩家若拿到同一张玩家档案，保留先到者，后者换成卡库里空闲卡。 */
    private void dedupPlayerCards() {
        java.util.HashSet<String> used = new java.util.HashSet<>();
        for (int i = 0; i < roundPlayers.size(); i++) {
            RoundPlayer sp = roundPlayers.get(i);
            if (sp.cardId == null || sp.cardId.isEmpty()) continue;
            if (used.add(sp.cardId)) continue;
            PlayerCard free = freeCardFrom(0, sp.src, sp.pid);
            if (free == null) {
                // 卡库空时给临时卡（成绩>0才落盘），不能写 null 否则结算跳过、玩了也建不出档案。
                sp.cardId = "tmp_" + (i + 1) + "_" + System.currentTimeMillis();
                sp.name = "舞者" + (i + 1); sp.color = CARD_PALETTE[i % CARD_PALETTE.length];
                continue;
            }
            sp.cardId = free.id;
            sp.name = shortPlayerName(free.name);
            sp.color = free.color != 0 ? free.color : CARD_PALETTE[i % CARD_PALETTE.length];
            sp.avatar = free.avatar;
            used.add(free.id);
        }
    }

    /** 遥控器提交一次模拟判定：给当前选中玩家按档位加分、显示判定词。档位系数 A10/B8/C6/D4/Y20/X0。 */
    private boolean controllerBack;

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_BUTTON_B || (code == KeyEvent.KEYCODE_BACK
                && event.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD))) {
            if (pairing != null || event.getRepeatCount() > 0) return true;
            lastBackPressMs = 0;
            controllerBack = true;
            try {
                return dispatchGameKey(new KeyEvent(event.getDownTime(),event.getEventTime(),
                        event.getAction(),KeyEvent.KEYCODE_BACK,0));
            } finally {
                controllerBack = false;
            }
        }
        return dispatchGameKey(event);
    }

    private boolean dispatchGameKey(KeyEvent event) {
        int key = event.getKeyCode();
        // 音量键和静音键由系统处理。
        //   统一放在分发最前面，避免各页面 return true 吞键导致部分界面调不了音量。
        if (key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN
                || key == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(event);
        if (pairing != null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) pairingKey(key);
            return true;
        }
        // 游戏内自建弹框：遥控器方向/确认/返回全部走数据驱动焦点，优先于任何页面分发。
        if (inGameDialog) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && gameDialogNav(key)) return true;
            return true; // 弹框期间吞掉其它事件（含 UP），避免落到下层页面按钮
        }
        // 按键学习期间：电视遥控器的键一律不写入映射表（遥控器是原生入口，绝不能被手柄映射取代）。
        if (handleSongKey(key, event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0))
            return true;
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        // 音量键任何界面都交回系统处理，不被各页面吞掉。
        if (key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN
                || key == KeyEvent.KEYCODE_VOLUME_MUTE) return super.onKeyDown(key, event);
        if (inGameDialog) { gameDialogNav(key); return true; }
        if (inCrashLog) {
            if (key == KeyEvent.KEYCODE_BACK) {
                inCrashLog = false; advancedSettings(); return true;
            }
            if (crashNav(key)) return true;
        }
        // 暂停菜单中按确认键执行选中的操作。
        if (active && showPause) {
            // 暂停遮罩淡出期间 pauseButtons 已被置空、showPause 尚未复位，
            // 手柄注入的按键会落进这里。空数组直接取 length 曾导致主线程 NPE 崩溃，
            // 表现为“方向键无效 + 跳完零分”。此时安全吞掉按键即可。
            if (pauseButtons == null || pauseButtons.length == 0) return true;
            if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_LEFT) {
                setPauseSel((pauseSel + pauseButtons.length - 1) % pauseButtons.length); return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_DOWN || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                setPauseSel((pauseSel + 1) % pauseButtons.length); return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
                pauseAction(pauseSel);
                return true;
            }
            // 暂停页的返回键：把光标移到“退出”，再按一次确认才退出（不直接执行）。
            if (key == KeyEvent.KEYCODE_BACK) {
                setPauseSel(pauseButtons.length - 1);
                return true;
            }
            return true; // 暂停时吞掉其余按键，避免误触跳前奏
        }
        if (active) {
            // 播放中：返回/确认键 → 进入暂停遮罩（淡入）
            if (key == KeyEvent.KEYCODE_BACK
                    || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                    || key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                showPauseOverlay();
                return true;
            }
            // 播放中按右键：跳过前奏空白，直接跳到正式歌曲
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT && !songStarted) {
                skipIntro();
                return true;
            }
        }
        return super.onKeyDown(key, event);
    }

    private void setPauseSel(int sel) {
        pauseSel = sel;
        if (pauseButtons == null) return;
        for (int i = 0; i < pauseButtons.length; i++) {
            boolean on = (i == sel);
            Button b = pauseButtons[i];
            b.setSelected(on);
            // 焦点移出时恢复原始尺寸。
            b.animate().scaleX(on ? 1.06f : 1f).scaleY(on ? 1.06f : 1f).setDuration(140).start();
        }
    }

    private void showPauseOverlay() {
        if (showPause || !active) return;
        showPause = true;
        playPaused = true;
        workoutPauseStartMs = System.currentTimeMillis(); // 运动计时：开始暂停
        // 暂停期间背景音乐以 30% 音量播放（歌曲声音/视频已经全部停掉）。
        bgmPlayingOnPause = true;
        if (pairing == null) fadeBgm(0.3f, 400, false);
        pauseMedia();
        if (playbackFrame != null) {
            RoundStage stage = new RoundStage(this,theme);
            SongRef pr = playingRef;
            String pTitle = pr != null ? (pr.idxTitle != null && !pr.idxTitle.isEmpty() ? pr.idxTitle : pr.name) : "未知歌曲";
            String pArtist = (pr != null && pr.idxArtist != null) ? pr.idxArtist : "";
            String pVer = pr != null ? (pr.originalName != null && !pr.originalName.isEmpty() ? pr.originalName
                    : (pr.idxOriginal != null ? pr.idxOriginal : "")) : "";

            int position = songStarted && audio != null ? audio.getCurrentPosition() : 0;
            int duration = audio == null ? 0 : audio.getDuration();
            ImageView cover = stage.pause(pTitle,pArtist,pVer,position,duration);
            loadPauseCover(cover,pr,dp(416),dp(234));
            java.util.ArrayList<String> nameList = new java.util.ArrayList<>();
            nameList.add("重新开始"); nameList.add("继续跳舞"); nameList.add(favoriteBtnLabel());
            pauseNextIdx = -1;
            if (fromQuickNav) { pauseNextIdx = nameList.size(); nameList.add("下一首"); }
            nameList.add("返回列表");
            String[] names = nameList.toArray(new String[0]);
            pauseButtons = new Button[names.length];
            int step = names.length == 5 ? 164 : 178;
            int start = (960-step*names.length)/2+8;
            for (int i=0;i<names.length;i++) {
                final int index = i;
                pauseButtons[i] = stage.action(names[i],start+i*step,404,step-16,true);
                pauseButtons[i].setOnClickListener(v -> pauseAction(index));
            }
            pauseOverlay = stage;
            playbackFrame.addView(stage,new FrameLayout.LayoutParams(-1,-1));
            setPauseSel(1);
            stage.setAlpha(0f);
            stage.animate().alpha(1f).setDuration(200).start();
        }
    }

    private void pauseAction(int index) {
        if (!showPause || pauseButtons == null) return;
        if (index == 0) replaySong();
        else if (index == 1) resumeFromPause();
        else if (index == 2) pauseToggleFavorite();
        else if (index == pauseNextIdx) pauseNextSong();
        else handlePauseReturn();
    }

    private void loadPauseCover(ImageView iv, SongRef ref, int dstW, int dstH) {
        if (iv == null || ref == null) return;
        String key = ref.idxUid != null && !ref.idxUid.isEmpty() ? ref.idxUid : (ref.name + "|" + ref.mapDir);
        if (gameCoverCache != null && !gameCoverCache.isRecycled() && key.equals(gameCoverCacheKey)) {
            iv.setImageBitmap(roundRectCover(gameCoverCache, dstW, dstH));
            return;
        }
        work.execute(() -> {
            Ipk ipk = null;
            Bitmap bmp = null;
            try {
                ipk = open(ref);
                bmp = cover(ipk, ref);
            } catch (Exception ignored) {
            } finally { if (ipk != null) try { ipk.close(); } catch (Exception ignored) {} }
            final Bitmap got = bmp;
            ui.post(() -> {
                if (got != null && iv.getParent() != null && playingRef == ref)
                    iv.setImageBitmap(roundRectCover(got, dstW, dstH));
            });
        });
    }

    /** 把封面按目标尺寸切割成圆角矩形（带一圈半透明黑边，文字叠上去更清楚）。 */
    private Bitmap roundRectCover(Bitmap src, int w, int h) {
        try {
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            float r = dp(18);
            Bitmap scaled = Bitmap.createScaledBitmap(src, w, h, true);
            Paint cp = new Paint(Paint.ANTI_ALIAS_FLAG);
            cp.setShader(new BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            RectF cf = new RectF(0, 0, w, h);
            c.drawRoundRect(cf, r, r, cp);
            Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(dp(2));
            edge.setColor(0x66000000);
            c.drawRoundRect(cf, r, r, edge);
            return out;
        } catch (Exception e) { return src; }
    }

    /** 暂停页收藏按钮文字：已收藏显示“取消收藏”，未收藏显示“加入收藏”。 */
    private String favoriteBtnLabel() {
        return isFavorite(playingRef) ? "取消收藏" : "加入收藏";
    }

    /** 暂停菜单“收藏”：收藏/取消收藏当前曲目，保持暂停状态不动。 */
    private void pauseToggleFavorite() {
        if (playingRef == null) return;
        toggleFavoriteRef(playingRef); // Toast 提示 + 保存 + 刷新收藏页数据
        // 切换后同步按钮文字（收藏↔取消收藏）
        if (pauseButtons != null && pauseButtons.length > 2 && pauseButtons[2] != null)
            pauseButtons[2].setText(favoriteBtnLabel());
    }

    /** 暂停菜单“重播”：从头重新播放当前曲目。遮罩淡出后再重建播放。 */
    private void replaySong() {
        if (!showPause && !inScoreScreen) return;
        cancelScoreCountdown();
        inScoreScreen = false;
        final SongRef ref = playingRef;
        dismissPauseOverlay();
        // 暂停时 BGM 是 30%，重播回到准备页要恢复满音量继续播（进画面 1 秒后再淡出）。
        bgmPlayingOnPause = false;
        bgmPausedByPlayback = false;
        fadeBgm(1f, 400, false);
        ui.postDelayed(() -> {
            stopPlayback();
            if (ref != null) {
                inPlaySession = true; // 重播过场期间继续屏蔽未参赛手柄
                playSong(ref);
            } else returnToSongs();
        }, 220);
    }

    private void pauseNextSong() {
        if (!showPause) return;
        dismissPauseOverlay();
        ui.postDelayed(() -> {
            stopPlayback();
            quickRandomPlay();
        }, 220);
    }

    /** 暂停菜单“返回”：遮罩淡出后回列表，BGM 在返回后淡入恢复。 */
    private void handlePauseReturn() {
        if (!showPause) { returnToSongs(); return; }
        dismissPauseOverlay();
        ui.postDelayed(this::returnToSongs, 220);
    }

    /** 淡出并移除暂停遮罩（BGM 由各动作自行处理）。 */
    private void dismissPauseOverlay() {
        if (pauseOverlay != null) {
            final View ov = pauseOverlay;
            ov.animate().alpha(0f).setDuration(200).withEndAction(() -> {
                if (ov.getParent() != null) ((ViewGroup) ov.getParent()).removeView(ov);
            }).start();
        }
        pauseButtons = null;
    }

    /** 从暂停遮罩恢复播放。 */
    private void resumeFromPause() {
        if (!showPause) return;
        showPause = false;
        playPaused = false;
        if (workoutPauseStartMs > 0) { workoutPauseAccumMs += System.currentTimeMillis() - workoutPauseStartMs; workoutPauseStartMs = 0; }
        // 恢复歌曲前把 30% 的 BGM 淡出并暂停，保持播放页安静。
        bgmPlayingOnPause = false;
        fadeBgm(0f, 300, true);
        if (pauseOverlay != null && pauseOverlay.getParent() != null)
            ((ViewGroup) pauseOverlay.getParent()).removeView(pauseOverlay);
        pauseOverlay = null;
        pauseButtons = null;
        resumeMedia();
    }

    /**
     * 自动删除"前奏前的开头空白"，默认执行、无需按键。
     * 时间线：0 ──开头空白── introDelayMs ──前奏(环境音+倒数)── videoOffsetMs ──正式歌曲
     * 只砍掉开头空白：把视频 seek 到 introDelayMs（前奏起点），前奏与倒数完整保留。
     * seekTo 是异步的，所以不在这里直接播前奏音（会抢跑导致不同步），而是启动
     * introAlignTick：等视频真正 seek 到位（videoPos >= introDelayMs）才播前奏环境音。
     * 之后主音频仍由 musicAlignTick 在 videoOffsetMs 接入，全程音画严格对齐。
     */
    private void jumpToIntroStart(ExoPlayer video) {
        if (!active || songStarted || introJumpDone || video == null) return;
        introJumpDone = true;                          // 只启动一次，杜绝 STATE_READY 反复回调重复触发
        // 跳过开头空白：视频 seek 到 introDelayMs（倒数起点），前奏与倒数完整保留。
        // seekTo 是异步的，落点首帧渲染出来(onRenderedFirstFrame)后才开播，避免声画错位。
        long target = Math.max(0, introDelayMs);
        Log.i(TAG, "SEEK to intro=" + target + "ms (skip leading blank), song at " + videoOffsetMs + "ms");
        ui.removeCallbacks(introAlignTick);
        ui.removeCallbacks(musicAlignTick);
        if (target > 0) {
            introSeekPending = true;
            video.seekTo(target);
        } else {
            onIntroFrameReady(video);                  // 无需跳过，直接开播
        }
    }

    /** 落点首帧渲染后调用：等视频从 seek 缓冲回到 READY 再接音乐，此刻 position 正好在对齐点。 */
    private void onIntroFrameReady(ExoPlayer video) {
        if (!active || songStarted || introReadyStarted || video == null) return;
        introReadyStarted = true;
        waitVideoReady(video, 0);
    }

    /**
     * seek 落点首帧渲染后，ExoPlayer 常短暂停在 BUFFERING(2)，position 卡在对齐点几乎不动；
     * 等它回到 READY(3) 那一刻画面才真正开始推进，position 仍在对齐点附近（误差几十 ms）。
     * 此时起步音乐，音画天然同步——不让视频先跑一段，也不对音频做 seek（SMB 数据源 seek 会错乱触发 completion）。
     */
    private void waitVideoReady(final ExoPlayer video, final int tries) {
        if (!active || songStarted || video != exoPlayer) return;
        int st = video.getPlaybackState();
        long pos = video.getCurrentPosition();
        // SMB 断线时不能用超时替代就绪信号，否则前奏和判分会先于画面推进。
        if (st == Player.STATE_READY || (playbackCache == null && tries >= 100)) {
            Log.i(TAG, "VIDEO READY start pos=" + pos + " state=" + st + " waits=" + tries);
            beginIntroReadySequence(video);
            return;
        }
        videoStableRun = () -> waitVideoReady(video, tries + 1);
        ui.postDelayed(videoStableRun, 20);
    }

    /** 视频真正跑起来后：黑遮罩从中间向两边化开，前奏音与画面同步接入。 */
    private void beginIntroReadySequence(ExoPlayer video) {
        if (!active || songStarted || video == null) return;
        // 游戏视频已加载好（首帧渲染），先让盖在它上面的黑遮罩淡出露出画面；
        // 黑遮罩完全淡出后，封面文字再停留 COVER_HOLD_AFTER_MASK_MS，最后 1 秒淡出——严格串行。
        final CenterOutFadeView layer = coverBlackLayer;
        if (layer != null && layer.getParent() != null) {
            ui.postDelayed(() -> {
                if (layer.getParent() != null) {
                    ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
                    maskFadeAnim = anim;
                    anim.setDuration(theme.maskFadeMs);
                    anim.addUpdateListener(a -> layer.setProgress((Float) a.getAnimatedValue()));
                    anim.addListener(new AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(Animator animation) {
                            if (maskFadeAnim == animation) maskFadeAnim = null;
                            if (layer.getParent() != null)
                                ((ViewGroup) layer.getParent()).removeView(layer);
                            // 游戏背景遮罩已从中间向两边化开：一次性用图结束即回收（不做跨页缓存）
                            if (selectBgBitmap != null && !selectBgBitmap.isRecycled()) {
                                selectBgBitmap.recycle();
                                selectBgBitmap = null;
                            }
                            // 遮罩已化开：封面文字再停留一会才淡出
                            ui.removeCallbacks(prepareFadeRun);
                            ui.postDelayed(prepareFadeRun, theme.coverHoldMs);
                        }
                    });
                    anim.start();
                }
            }, theme.maskDelayMs);
        }
        introRunning = true;
        resumeMedia();
    }

    /** 右键跳过（兼容保留，默认已自动删除开头空白）。 */
    private void skipIntro() {
        if (exoPlayer != null) jumpToIntroStart(exoPlayer);
    }

    private void returnToSongs() {
        // 「快速」入口没有列表页，返回直接显示首页，不切到歌曲列表。
        if (fromQuickNav) { fromQuickNav = false; homeReturnNavIdx = 1; workoutHomeScreen(); return; }

        stopPlayback();
        if (playReturnSource == 4) {
            playReturnSource = 0;
            recentReturn = playReturnPos;
            workoutHomeScreen();
            return;
        }
        restorePlayPos = true; // 本次重建列表页面时把光标恢复到播放前的位置
        // 从列表二级的版本歌曲页进入播放 → 返回该版本歌曲页
        if (playReturnListGroup != null && playReturnListKey != null) {
            String key = playReturnListKey;
            ArrayList<Song> grp = playReturnListGroup;
            playReturnListGroup = null;
            inList = true; inListDetail = true;
            listVersionScreen(key, grp);
            return;
        }
        if (inFavorites) { showSongs(favoriteRefs(), "收藏"); return; }
        if (playReturnSource == 3) { searchScreen(); return; } // 搜索页进入 → 回搜索页并恢复光标
        if (currentRefs != null) showSongs(currentRefs, currentLabel);
        else settings(false);
    }

    @Override public void onBackPressed() {
        if (pairing != null) { finish(); return; }
        if (root instanceof OptionsPage && ((OptionsPage)root).back != null && !inGameDialog) {
            ((OptionsPage)root).back.run();
            return;
        }
        if (atHome && playerMenu != null && playerMenu.isAttachedToWindow()) {
            homeFirstTab.requestFocus();
            return;
        }
        android.view.View focused = getCurrentFocus();
        boolean focusOnNav = false;
        if (navButtons != null && focused != null) {
            for (Button b : navButtons) if (b == focused) { focusOnNav = true; break; }
        }
        if (focusOnNav && controllerBack) {
            if (!"workoutHome".equals(root.getTag())) {
                homeReturnNavIdx = 0;
                workoutHomeScreen();
            } else navButtons[0].requestFocus();
            return;
        }
        if (focusOnNav) {
            long now = System.currentTimeMillis();
            if (now - lastBackPressMs <= 2500L) { super.onBackPressed(); return; }
            lastBackPressMs = now;
            Toast.makeText(this, "再按一次返回退出", Toast.LENGTH_SHORT).show();
            return;
        }
        // 各功能主页 root 打 tag：navHome:N=有左栏的功能页（焦点回 navButtons[N]、不切页，与首页一致）；
        if (root instanceof OptionsPage) { homeReturnNavIdx = 6; workoutHomeScreen(); return; }
        if (root != null && root.getTag() instanceof String) {
            String tag = (String) root.getTag();
            if ("scanDetails".equals(tag)) { libraryMaintenance(); return; }
            if (tag.startsWith("navHome:")) {
                try {
                    int idx = Integer.parseInt(tag.substring(8));
                    if (navButtons != null && idx >= 0 && idx < navButtons.length && navButtons[idx] != null) {
                        final Button tgt = navButtons[idx];
                        // 与首页一致：返回只把焦点移到左栏对应按钮、不切页，避免一律跳到歌曲页。
                        ui.post(() -> { if (tgt.getParent() != null) tgt.requestFocus(); });
                        return;
                    }
                } catch (NumberFormatException ignored) {}
            }
            // 首页旧 tag 兼容
            if ("workoutHome".equals(tag)) {
                if (navButtons != null && navButtons.length > 0 && navButtons[0] != null)
                    ui.post(() -> { if (navButtons[0].getParent() != null) navButtons[0].requestFocus(); });
                return;
            }
        }
        // 运动记录页/体重页/心率扫描页 → 逐级返回
        if (inWorkoutSub) { backFromWorkoutSub(); return; }
        // 评分页 → 回歌曲列表
        if (inScoreScreen) { cancelScoreCountdown(); inScoreScreen = false; afterScore(); return; }
        // 选角页 → 回歌曲列表（有人 OK 认领时不许返回，需先取消认领）
        if (inSelectScreen) {
            if (canExitSelectByBack()) exitSelectScreen();
            else Toast.makeText(this, "已有玩家确认，请先取消其认领", Toast.LENGTH_SHORT).show();
            return;
        }
        // 播放中 → 暂停；暂停中 → 回歌曲列表
        if (active) { if (showPause) returnToSongs(); else showPauseOverlay(); return; }
        // 列表页二级 → 回版本列表
        if (inList && inListDetail) {
            listScreen(albumFolder);
            return;
        }
        if (inList && albumFolder != null) {
            listScreen();
            return;
        }
        // 搜索页 / 列表页 → 回歌曲列表
        if (inSearch || inList) {
            inSearch = false; inList = false;
            if (currentRefs != null) showSongs(currentRefs, currentLabel);
            else settingsMenu();
            return;
        }
        // 收藏页返回完整曲库
        if (inFavorites) {
            ArrayList<SongRef> backRefs = allRefs != null ? allRefs : currentRefs;
            if (backRefs != null) showSongs(backRefs, fullLabel != null ? fullLabel : "全部歌曲");
            else settingsMenu();
            return;
        }
        if (atHome && inCrashLog) { inCrashLog = false; advancedSettings(); return; }
        if (atHome && inSettingsSub) { settingsMenu(); return; }
        // 设置主页 → 回歌曲列表（若有），否则退出
        if (atHome && currentRefs != null && !currentRefs.isEmpty()) {
            showSongs(currentRefs, currentLabel); return;
        }
        if (controllerBack) { workoutHomeScreen(); return; }
        Toast.makeText(this, "再按一次返回退出", Toast.LENGTH_SHORT).show();
    }

    private void stopPlayback() {
        stopSongPreview(); // 加载失败/离开：兜底停掉可能仍在播的预览并恢复 BGM（正常路径已在 startPlayback 停过，幂等）
        generation++;
        active = false;
        inPlaySession = false; // 离开游玩画面：所有手柄恢复非游玩界面的正常操作
        clearLateJoinHint();
        releasingVideo = true; // 之后解码器清理可能报 error，抑制掉避免误弹"视频播放失败"
        songLoading = false;
        ui.removeCallbacks(bufferTick);
        if (playbackCache != null) {
            playbackCache.close();
            Log.i(TAG, "SMB cache peakBytes=" + playbackCache.peakBytes());
            playbackCache = null;
        }
        scoringActive = false;
        videoBuffering = audioBuffering = waitingForMedia = false;
        introRunning = introSeekPending = introReadyStarted = false;
        if (videoStableRun != null) { ui.removeCallbacks(videoStableRun); videoStableRun = null; }
        bgmPlayingOnPause = false;
        songStarted = false;
        introJumpDone = false;
        playPaused = false;
        showPause = false;
        if (pauseOverlay != null && pauseOverlay.getParent() != null)
            ((ViewGroup) pauseOverlay.getParent()).removeView(pauseOverlay);
        pauseOverlay = null;
        playbackFrame = null;
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        ui.removeCallbacks(preloadTick);
        ui.removeCallbacks(musicAlignTick);
        ui.removeCallbacks(introAlignTick);
        ui.removeCallbacks(introFrameTick);
        ui.removeCallbacks(beatTick);
        ui.removeCallbacks(bgmFadeOutAfterEnter);
        ui.removeCallbacks(prepareFadeRun);
        prepareFadeRun = null;
        if (prepareBox != null) {
            prepareBox.animate().cancel();
            if (prepareBox.getParent() != null)
                ((ViewGroup) prepareBox.getParent()).removeView(prepareBox);
        }
        prepareBox = null;
        if (maskFadeAnim != null) { maskFadeAnim.cancel(); maskFadeAnim = null; }
        if (coverBlackLayer != null) {
            coverBlackLayer.animate().cancel();
            if (coverBlackLayer.getParent() != null)
                ((ViewGroup) coverBlackLayer.getParent()).removeView(coverBlackLayer);
        }
        coverBlackLayer = null;
        // 过场背景只在选角页→歌曲这一跳复用，退出/重播立即回收
        if (selectBgBitmap != null && !selectBgBitmap.isRecycled()) selectBgBitmap.recycle();
        selectBgBitmap = null;
        playbackTexture = null;
        beatCard = null;
        gameCoverCache = null; gameCoverCacheKey = null;
        // 先清除本局引用，避免释放解码器时影响评分页显示。
        final ExoPlayer oldVideo = exoPlayer;   exoPlayer = null;
        final AudioHandle oldAudio = audio;    audio = null;
        final AudioHandle oldIntro = introPlayer; introPlayer = null;
        final File oldAudioTmp = audioTempFile; audioTempFile = null;
        final File oldIntroTmp = introTempFile; introTempFile = null;
        final MediaDataSource oldVideoSrc = videoSource; videoSource = null;
        final MediaDataSource oldAudioSrc = audioSource; audioSource = null;
        final MediaDataSource oldIntroSrc = introSource; introSource = null;
        final Surface oldOutput = videoOutput;  videoOutput = null;
        Ipk old = archive;
        archive = null;
        if (old != null) pictoWork.execute(() -> {
            try { old.close(); } catch (IOException ignored) {}
        });
        work.execute(() -> {
            // 先关数据源，尽快把 SMB 连接/credit 归还给列表页封面加载，
            // 否则二次加载会一直 "Failed to acquire credits in time" 反复超时。
            // 注意：绝不能在这里调 ExoPlayer.stop()——stop 会触发解码器 native 操作
            // (dequeueInputBuffer)，在后台线程与渲染线程打架会抛 IllegalStateException
            // 并误报"视频播放失败"。
            closeQuietly(oldVideoSrc); closeQuietly(oldAudioSrc); closeQuietly(oldIntroSrc);
            try { if (oldOutput != null) oldOutput.release(); } catch (Exception ignored) {}
        });
        // ExoPlayer 必须在创建它的主线程释放，并且释放任务要排在下一首初始化之前。
        ui.post(() -> {
            try { if (oldIntro != null) oldIntro.release(); } catch (Exception ignored) {}
            try { if (oldAudio != null) oldAudio.release(); } catch (Exception ignored) {}
            try { if (oldVideo != null) oldVideo.release(); } catch (Exception ignored) {}
            deleteTemp(oldAudioTmp); deleteTemp(oldIntroTmp);
        });
        pictures = null;
        images.evictAll();
        pictoRawH = 0;
        pictoAspect = 0;
    }

    private void error(String prefix, Exception e) {
        error(prefix, e, -1);
    }

    private void error(String prefix, Exception e, int playbackToken) {
        final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        ui.post(() -> {
            if (isFinishing() || (playbackToken != -1 && playbackToken != generation)) return;
            stopPlayback();
            screen(prefix);
            status.setText(msg);
            final boolean hasSongs = currentRefs != null && !currentRefs.isEmpty();
            Button back = button(hasSongs ? "返回歌曲列表" : "返回设置");
            root.addView(back);
            back.setOnClickListener(v -> {
                if (hasSongs) showSongs(currentRefs, currentLabel);
                else settings(false);
            });
            back.requestFocus();
        });
    }

    private boolean joyConnected() { return joyOnline[0] || joyOnline[1]; }

    private void registerJoyPlayers() {
        for (int side = 0; side < 2; side++)
            if (joyOnline[side]) ensureSelPlayer(JOY, side + 1);
    }

    private JoyPairingView pairing;
    private boolean pairingOverContent;

    // onStop releases both temporary links. Keep the previous screen under the gate on warm starts.
    @Override protected void onRestart() {
        super.onRestart();
        if (startupHomePending || pairing != null || Build.VERSION.SDK_INT < 26) return;
        stopLongPressNav();
        lastBackPressMs = 0;
        pairingOverContent = true;
        pairing = new JoyPairingView(this);
        pairing.setClickable(true);
        pairing.setFocusable(false);
        pairing.setBackgroundColor(theme.roundInk);
        ((ViewGroup)getWindow().getDecorView()).addView(pairing,new FrameLayout.LayoutParams(-1,-1));
        updatePairing();
    }

    private void showJoyPairing() {
        pendingNavFocus = -1;
        root = new LinearLayout(this);
        pairing = new JoyPairingView(this);
        root.addView(pairing, new LinearLayout.LayoutParams(-1,-1));
        installScreen(false);
        updatePairing();
    }

    private void updatePairing() {
        if (pairing == null) return;
        android.bluetooth.BluetoothManager manager = getSystemService(android.bluetooth.BluetoothManager.class);
        boolean enabled = hasBtPermission() && manager != null && manager.getAdapter() != null
                && manager.getAdapter().isEnabled();
        pairing.update(joyOnline[0], joyOnline[1], hasBtPermission(), enabled);
    }

    private void pairingKey(int key) {
        if (key == KeyEvent.KEYCODE_BACK) { finish(); return; }
        if (key != KeyEvent.KEYCODE_DPAD_CENTER && key != KeyEvent.KEYCODE_ENTER && key != KeyEvent.KEYCODE_BUTTON_A) return;
        updatePairing();
        if (joyConnected()) {
            if (pairingOverContent) {
                ((ViewGroup)pairing.getParent()).removeView(pairing);
                pairingOverContent = false;
                pairing = null;
                if (inSelectScreen) { registerJoyPlayers(); refreshSelectUi(); }
                resumeForegroundMedia();
            } else {
                pairing = null;
                workoutHomeScreen();
            }
        } else if (!hasBtPermission() || !pairing.enabled) {
            openBluetoothSettings();
        } else startJoyInput();
    }

    private void openBluetoothSettings() {
        android.content.Intent settings = hasBtPermission()
                ? new android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                : new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + getPackageName()));
        try { startActivity(settings); }
        catch (android.content.ActivityNotFoundException e) { startActivity(new android.content.Intent(android.provider.Settings.ACTION_SETTINGS)); }
    }

    private void startJoyInput() {

        if (Build.VERSION.SDK_INT < 26 || backgrounded || isFinishing() || isDestroyed()) return;
        if (!hasBtPermission()) {
            if (!joyPermissionRequested && pendingAfterBtPermission == null && pendingAfterPermission == null
                    && getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
                joyPermissionRequested = true;
                withBtPermission(this::startJoyInput);
            }
            return;
        }
        if (joyInput == null) joyInput = new com.ggdd.joytest.JoyInput(this, new com.ggdd.joytest.JoyInput.Sink() {
            @Override public void connected(int side, boolean online) {
                joyOnline[side] = online;
                if (root instanceof JoyPage) ((JoyPage)root).refresh(side);
                else if (!backgrounded && pairing == null && root instanceof OptionsPage) {
                    String title = ((OptionsPage)root).title;
                    if ("手柄设置".equals(title)) joySettings();
                    if ("设置".equals(title)) settingsMenu();
                }
                if (pairing != null) { updatePairing(); return; }
                if (online && side == 1 && joyOnline[0] && joySongBrowser()) {
                    stopLongPressNav();
                    if (JOY.equals(pendingEntrySrc) && pendingEntryPid == 1) pendingEntrySrc = null;
                }
                int pid = side + 1;
                if (!online) {
                    int slot = scoreSlotOf(JOY, pid);
                    if (slot >= 0 && slot < gShaking.length) gShaking[slot] = false;
                    if (JOY.equals(pendingEntrySrc) && pendingEntryPid == pid) pendingEntrySrc = null;
                }
                if (inSelectScreen) {
                    if (online) registerJoyPlayers();
                    else {
                        for (int i = selPlayers.size() - 1; i >= 0; i--) {
                            SelPlayer player = selPlayers.get(i);
                            if (JOY.equals(player.src) && player.pid == pid) selPlayers.remove(i);
                        }
                    }
                    refreshSelectUi();
                }
                if (!backgrounded) Toast.makeText(MainActivity.this,
                        (side == 0 ? "左手柄" : "右手柄") + (online ? "已连接" : "已断开，长按 SYNC 重新连接"),
                        Toast.LENGTH_SHORT).show();
            }

            @Override public void key(int side, int code, int action) {
                if (backgrounded) return;
                if (pairing != null) {
                    if (action == 1 && code == KeyEvent.KEYCODE_DPAD_CENTER) pairingKey(code);
                    return;
                }
                if (!com.ggdd.joytest.JoyKeys.canBrowse(side, joySongBrowser(), joyOnline[0], joyOnline[1])) return;
                boolean dancing = inPlaySession;
                boolean bothPlaying = dancing && coachOf(JOY, 1) >= 0 && coachOf(JOY, 2) >= 0;
                int mapped = com.ggdd.joytest.JoyKeys.forGame(side, code, dancing, showPause || inGameDialog, bothPlaying);
                if (mapped == 0) return;
                code = mapped;
                if (inSelectScreen && code == KeyEvent.KEYCODE_BUTTON_X) {
                    if (action == 1) switchSelCharacter(JOY,side+1);
                    return;
                }
                if (inSelectScreen && code == KeyEvent.KEYCODE_BUTTON_Y) return;
                if (action == 1) Log.i("DanceJoy", "side=" + side + " key=" + code);
                onRemoteKey(JOY, side + 1, code, action);
            }

            @Override public void motion(int side, long time, float x, float y, float z, float ax, float ay, float az) {
                if (backgrounded || pairing != null) return;
                if (root instanceof JoyPage) { ((JoyPage)root).sample(side,x,y,z); return; }
                if (!scoringActive || coachOf(JOY,side+1)<0) return;
                int slot = scoreSlotOf(JOY,side+1);
                onGameFrame(slot,x,y,z,time);
            }
        });
        joyInput.setVibration(vibrationEnabled());
        joyInput.start();
    }

    @Override protected void onStop() {
        stopLongPressNav();
        if (joyInput != null) joyInput.stop();
        super.onStop();
    }

    @Override protected void onPause() {
        super.onPause();
        if (previewPlayer != null) { try { if (previewPlayer.isPlaying()) previewPlayer.pause(); } catch (Exception ignored) {} }
        if (bgmFadeTask != null) bgmFadeHandler.removeCallbacks(bgmFadeTask);
        if (bgmPlayer != null) { try { bgmPlayer.pause(); } catch (Exception ignored) {} }
        backgrounded = true;
        if (active) pauseMedia();
    }

    @Override protected void onResume() {
        super.onResume();
        backgrounded = false;
        if (pairingOverContent && active && !showPause) showPauseOverlay();
        startJoyInput();
        updatePairing();
        if (pairing == null) resumeForegroundMedia();
    }

    private void resumeForegroundMedia() {
        resumeMedia();
        if (previewPlayer != null && selBeatOn) { try { if (!previewPlayer.isPlaying()) previewPlayer.start(); } catch (Exception ignored) {} }
        if (bgmPlayingOnPause) fadeBgm(0.3f, 200, false);
        else if (menuVisible && !songLoading && !active) {
            if (bgmPlayer == null) ensureBgm();
            else fadeBgm(MENU_VOLUME, 450, false);
        }
    }

    private ClubLights clubLights;

    private final class AmbientBgView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ValueAnimator anim;
        private float phase = 0f;
        private long lastDraw = 0L;
        private final long frameMs;

        private final ClubLights lights;

        AmbientBgView(android.content.Context c, SkinTheme t, ClubLights lights) {
            super(c);
            this.lights = lights;
            frameMs = lights != null ? 30L : (t.ambientFrameMs > 0 ? t.ambientFrameMs : 45L);
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(t.ambientAnimMs);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setRepeatMode(ValueAnimator.REVERSE);
            anim.addUpdateListener(a -> {
                long now = SystemClock.uptimeMillis();
                if (now - lastDraw >= frameMs) {
                    phase = (Float) a.getAnimatedValue();
                    lastDraw = now;
                    invalidate();
                }
            });
            int accent = t.cAccent;
            int n = Math.max(0, Math.min(8, t.ambientGlowCount));
            int[] alphas = t.ambientGlowAlpha;
            glowColors = new int[n];
            for (int i = 0; i < n; i++) {
                if (!t.ambientGlowColors.isEmpty()) {
                    // 皮肤直接给了颜色（可含 #AARRGGBB 的 alpha），按其配置
                    int src = t.ambientGlowColors.get(i % t.ambientGlowColors.size());
                    int a = Color.alpha(src);
                    if (a == 0 || a == 255) a = (i < alphas.length ? alphas[i] : 40);
                    glowColors[i] = Color.argb(a, Color.red(src), Color.green(src), Color.blue(src));
                } else {
                    // 默认：强调色 + 两个低饱和混色，避免太花
                    int rgb;
                    if (i == 0) rgb = accent;
                    else if (i == 1) rgb = Color.rgb(
                            Math.min(255, Color.red(accent) + 40),
                            Math.min(255, Color.green(accent) + 20),
                            Math.min(255, Color.blue(accent) + 60));
                    else rgb = Color.rgb(
                            Math.max(0, Color.red(accent) - 30),
                            Math.min(255, Color.green(accent) + 50),
                            Math.min(255, Color.blue(accent) + 40));
                    int a = i < alphas.length ? alphas[i] : 30;
                    glowColors[i] = Color.argb(a, Color.red(rgb), Color.green(rgb), Color.blue(rgb));
                }
            }
            speed = t.ambientSpeed;
            speedStep = t.ambientSpeedStep;
            driftX = t.ambientDriftX;
            driftY = t.ambientDriftY;
            radius = t.ambientRadius;
            radiusWave = t.ambientRadiusWave;
            baseColor = t.cBg;
        }

        private final int[] glowColors;
        private final int baseColor;
        private final float speed, speedStep, driftX, driftY, radius, radiusWave;

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!anim.isRunning()) anim.start();
        }

        @Override protected void onDetachedFromWindow() {
            anim.cancel();
            super.onDetachedFromWindow();
        }

        void release() {
            anim.cancel();
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (lights != null) {
                lights.draw(c, w, h, clubBeat());
                return;
            }
            c.drawColor(baseColor);
            float t = phase * (float) (2 * Math.PI);
            int n = glowColors.length;
            for (int i = 0; i < n; i++) {
                // 每团光晕各自沿不同李萨如轨迹缓慢漂移（速度/幅度/半径由皮肤 ambient 段配置）
                float sp = speed + i * speedStep;
                float cx = w * (0.5f + driftX * (float) Math.sin(t * sp + i * 2.1f));
                float cy = h * (0.5f + driftY * (float) Math.cos(t * sp * 0.8f + i * 1.4f));
                float r = Math.min(w, h) * (radius + radiusWave * (float) Math.sin(t * sp + i));
                if (r <= 1f) continue;
                int color = glowColors[i];
                // 呼吸：整体透明度缓慢起伏
                int a = (int) (255 * (0.65f + 0.35f * (0.5f + 0.5f * (float) Math.sin(t * 1.2f + i))));
                int gc = Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
                RadialGradient g = new RadialGradient(cx, cy, r, gc, Color.TRANSPARENT, Shader.TileMode.CLAMP);
                p.setShader(g);
                c.drawCircle(cx, cy, r, p);
            }
            p.setShader(null);
        }
    }

    private AmbientBgView ambientBg;        // 轻量动态背景（替代被禁用的主题视频）

    @Override protected void onDestroy() {
        stopSongPreview(); // 销毁时释放预览播放器与临时文件
        stopBgm();
        if (crashServer != null) { crashServer.stop(); crashServer = null; }
        if (songAdmin != null) { songAdmin.stop(); songAdmin = null; }
        if (bgView != null) { bgView.release(); bgView = null; }
        if (ambientBg != null) { ambientBg.release(); ambientBg = null; }
        stopPlayback();
        work.shutdown();
        pictoWork.shutdown();
        artWork.shutdown();
        media.shutdown();
        super.onDestroy();
        // finish() 只结束 Activity，进程仍留后台缓存 → 静态变量/单例状态残留，
        //   重进又回到异常界面。清理全部完成后主动结束进程，
        //   保证下次启动一定全新。设置「退出游戏」/双击返回/系统返回都会走这里。
        try { android.os.Process.killProcess(android.os.Process.myPid()); } catch (Throwable ignored) {}
        try { System.exit(0); } catch (Throwable ignored) {}
    }
}
