package com.ggdd.joytest;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.*;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.util.Collections;

/** Each foreground session owns two independent GATT connections and one scanner. */
@SuppressLint("MissingPermission")
public final class JoyInput {
    public interface Sink {
        void connected(int side, boolean online);
        void key(int side, int code, int action);
        void motion(int side, long time, float x, float y, float z, float ax, float ay, float az);
    }

    private final Context context;
    private final Sink sink;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Slot[] slots = {new Slot(0), new Slot(1)};
    private BluetoothLeScanner scanner;
    private ScanCallback scan;
    private boolean running;
    private long nextScan;
    private final Runnable tick = this::poll;

    public JoyInput(Context context, Sink sink) {
        this.context = context.getApplicationContext();
        this.sink = sink;
    }

    public void start() {
        if (running) return;
        running = true;
        poll();
    }

    private boolean vibration = true;
    public void setVibration(boolean enabled) { vibration = enabled; }

    public void songSelected(int side) {
        if (vibration && running && side>=0 && side<2 && slots[side].online) slots[side].link.vibrate(Rumble.SONG);
    }

    public void hit(int side, boolean gold) {
        if (vibration && running && side>=0 && side<2 && slots[side].online)
            slots[side].link.vibrate(gold ? Rumble.GOLD : Rumble.HIT);
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(tick);
        stopScan();
        for (Slot s : slots) if (s.link.busy() || s.link.gatt != null) s.link.close("退出游戏");
    }

    private final class Slot implements Link.Listener {
        final int side;
        final Link link;
        int held;
        boolean online;
        long retryAt, lastPacket, lastStats;

        Slot(int side) {
            this.side = side;
            link = new Link(side == 0 ? "L" : "R");
            link.listener = this;
        }

        void changeKey(int code) {
            if (code == held) return;
            int previous = held;
            held = code;
            if (previous != 0) sink.key(side,previous,0);
            if (code != 0) sink.key(side,code,1);
        }

        @Override public void input(Report r, byte[] data, boolean fresh) {
            if (!running || data.length < 60) return;
            lastPacket = SystemClock.elapsedRealtime();
            if (!online) {
                if (!fresh || r.samples < 2) return;
                online = true;
                sink.connected(side,true);
                if (vibration) link.vibrate(Rumble.CONNECT);
            }
            changeKey(JoyKeys.read(side,r.buttons,data,held));
            if (!fresh) return;
            float[] a = r.axes;
            sink.motion(side,r.lastMotion,a[3],a[4],a[5],a[0],a[1],a[2]);
            if (lastPacket-lastStats >= 15000) {
                lastStats = lastPacket;
                Log.i("DanceJoy","side="+side+" samples="+r.samples+" gapMs="+r.maxGap);
            }
        }

        @Override public void closed(String reason) {
            changeKey(0);
            if (online) sink.connected(side,false);
            online = false;
            retryAt = SystemClock.elapsedRealtime() + 3000;
        }

        boolean vacant(long now) {
            return link.gatt == null && !link.busy() && now >= retryAt;
        }
    }

    private void poll() {
        if (!running) return;
        handler.postDelayed(tick,1000);
        long now = SystemClock.elapsedRealtime();
        boolean missing = false;
        for (Slot s : slots) {
            if (s.link.busy()) return;
            if (s.link.gatt != null && (now - s.lastPacket > 10000 ||
                    (s.online && now - s.link.report.lastMotion > 5000))) {
                s.link.close("手柄数据超时");
            }
            missing |= s.vacant(now);
        }
        if (!missing || scan != null || now < nextScan) return;
        if (android.os.Build.VERSION.SDK_INT >= 31 && (context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED
                || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)) return;
        try {
            BluetoothManager manager = context.getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || (scanner = adapter.getBluetoothLeScanner()) == null) return;
            scan = new ScanCallback() {
                @Override public void onScanFailed(int error) {
                    if (scan != this) return;
                    scan = null;
                    nextScan = SystemClock.elapsedRealtime()+30000;
                    Log.w("DanceJoy","scan failed "+error);
                }

                @Override public void onScanResult(int type, ScanResult result) {
                    if (scan != this || !running || !result.isConnectable() || result.getScanRecord()==null) return;
                    byte[] adv = result.getScanRecord().getManufacturerSpecificData(0x0553);
                    if (!Report.pairing(adv)) return;
                    Slot slot = slots[Report.side(adv)];
                    long t = SystemClock.elapsedRealtime();
                    if (!slot.vacant(t)) return;
                    stopScan();
                    slot.lastPacket = t;
                    Log.i("DanceJoy","SYNC side="+slot.side);
                    slot.link.schedule(context,result.getDevice());
                }
            };
            // Android throttles repeated scan starts. Keep a single filtered scan until a SYNC advertisement.
            nextScan = now+7000;
            ScanFilter filter = new ScanFilter.Builder().setManufacturerData(0x0553,new byte[0]).build();
            scanner.startScan(Collections.singletonList(filter),new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_BALANCED).build(),scan);
            Log.i("DanceJoy","scan started");
        } catch (SecurityException | IllegalStateException e) {
            scan = null;
            nextScan = now+30000;
            Log.w("DanceJoy","scan unavailable",e);
        }
    }

    private void stopScan() {
        ScanCallback old = scan;
        scan = null;
        if (old == null) return;
        try { scanner.stopScan(old); }
        catch (SecurityException | IllegalStateException e) { Log.w("DanceJoy","scan stopped by system",e); }
    }
}
