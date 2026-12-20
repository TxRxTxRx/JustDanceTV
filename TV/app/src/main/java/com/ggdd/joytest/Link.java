package com.ggdd.joytest;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.Context;
import android.os.*;
import android.util.Log;
import java.util.UUID;

@SuppressLint("MissingPermission")
final class Link extends BluetoothGattCallback {
    static final UUID INPUT = UUID.fromString("ab7de9be-89fe-49ad-828f-118f09df7fd2");
    static final UUID COMMAND = UUID.fromString("649d4ac9-8eb7-4e6c-af44-1ea54fe5f005");
    static final UUID RESPONSE = UUID.fromString("c765a961-d9d8-4d36-a20a-5315b111836a");
    static final UUID CCC = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final String label;
    BluetoothGatt gatt;
    private BluetoothGattCharacteristic command, motor;
    private static final UUID LEFT_MOTOR = UUID.fromString("289326cb-a471-485d-a8f4-240c14f18241");
    private static final UUID RIGHT_MOTOR = UUID.fromString("fa19b0fb-cd1f-46a7-84a1-bbb09e00c149");
    private Rumble effect;
    private long effectStart;
    private int sequence;
    private boolean writing;
    private final Runnable pulse = this::writePulse;

    void vibrate(Rumble next) {
        if (gatt == null || motor == null || step != 3) return;
        if (effect == Rumble.GOLD && next == Rumble.HIT) return;
        handler.removeCallbacks(pulse);
        effect = next;
        effectStart = SystemClock.uptimeMillis();
        Log.i("DanceJoy",label+" vibration="+next);
        writePulse();
    }

    private void writePulse() {
        if (effect == null || motor == null || gatt == null) return;
        long elapsed = SystemClock.uptimeMillis()-effectStart;
        if (elapsed > effect.duration + 300) {
            effect = null;
            Log.w("DanceJoy",label+" vibration timeout");
            return;
        }
        if (!writing) {
            motor.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            motor.setValue(Rumble.packet(sequence, effect.amplitude(elapsed)));
            try {
                writing = gatt.writeCharacteristic(motor);
            } catch (SecurityException | IllegalStateException e) {
                effect = null;
                Log.w("DanceJoy",label+" vibration unavailable",e);
                return;
            }
            if (writing) {
                sequence++;
                if (elapsed >= effect.duration) {
                    effect = null;
                    return;
                }
            }
        }
        handler.postDelayed(pulse,20);
    }
    String stage = "等待连接";
    int mtu, drops, step;
    private boolean settingLights;
    private final Runnable lightsTimeout = () -> finishLights("timeout");

    static byte[] steadyLights() {
        return new byte[]{9,(byte)0x91,1,7,0,8,0,0,0x0f,0,0,0,0,0,0,0};
    }

    private void finishLights(String result) {
        if (!settingLights) return;
        settingLights = false;
        handler.removeCallbacks(lightsTimeout);
        handler.removeCallbacks(timeout);
        Log.i("DanceJoy", label + " LEDs=1111 write=" + result);
        step = 3;
        state("已连接");
    }
    Report report = new Report();
    private final Runnable timeout = () -> close(stage + "超时");

    interface Listener {
        void input(Report report, byte[] data, boolean fresh);
        void closed(String reason);
    }
    Listener listener;

    Link(String label) { this.label = label; }

    void state(String value) {
        stage = value;
        Log.i("JoyTest", label + " " + value);
    }

    private Runnable pending;
    private long started;
    private boolean established;
    private Context app;
    private int retries;

    boolean busy() { return pending != null || (gatt != null && step < 3); }

    void schedule(Context context, BluetoothDevice device) {
        app = context.getApplicationContext();
        retries = 0;
        enqueue(device);
    }

    private void enqueue(BluetoothDevice device) {
        state(retries == 0 ? "已发现 · 等待扫描停止" : "首次连接失败 · 等待重试 " + retries + "/2");
        pending = () -> {
            pending = null;
            start(app,device);
        };
        handler.postDelayed(pending, retries == 0 ? 650 : 4000L * retries);
    }

    private void start(Context context, BluetoothDevice device) {
        established = false;
        started = SystemClock.elapsedRealtime();
        report = new Report();
        report.windowStart = SystemClock.elapsedRealtime();
        step = mtu = 0;
        state("连接中");
        gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE,
                BluetoothDevice.PHY_LE_1M_MASK, handler);
        if (gatt == null) state("无法发起连接");
        else handler.postDelayed(timeout, 20000);
    }

    void close(String reason) {
        release(reason,true);
    }

    private void release(String reason, boolean disconnect) {
        if (pending != null) handler.removeCallbacks(pending);
        pending = null;
        handler.removeCallbacks(timeout);
        BluetoothGatt old = gatt;
        gatt = null;
        handler.removeCallbacks(lightsTimeout);
        settingLights = false;
        handler.removeCallbacks(pulse);
        effect = null;
        motor = null;
        writing = false;
        sequence = 0;
        command = null;
        state(reason);
        if (old != null) {
            try { if (disconnect) old.disconnect(); } catch (SecurityException ignored) {}
            old.close();
        }
        if (listener != null) listener.closed(reason);
    }

    @Override public void onConnectionStateChange(BluetoothGatt g, int status, int next) {
        if (g != gatt) return;
        if (status != 0 || next == BluetoothProfile.STATE_DISCONNECTED) {
            boolean retry = !established && status == 133 && retries < 2;
            BluetoothDevice device = g.getDevice();
            if (established) drops++;
            long ms = SystemClock.elapsedRealtime()-started;
            release((established ? "连接中断" : "未建立连接") + " · GATT " + status + " · " + ms + " ms",
                    next != BluetoothProfile.STATE_DISCONNECTED);
            if (retry) {
                retries++;
                enqueue(device);
            }
        } else if (next == BluetoothProfile.STATE_CONNECTED) {
            established = true;
            state("协商 MTU");
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
            if (!g.requestMtu(247)) close("无法请求 MTU");
        }
    }

    @Override public void onMtuChanged(BluetoothGatt g, int size, int status) {
        if (g != gatt) return;
        mtu = size;
        if (status != 0 || size < 65) { close("MTU " + size + " · 错误 " + status); return; }
        state("发现服务");
        if (!g.discoverServices()) close("无法查询服务");
    }

    private BluetoothGattCharacteristic find(UUID id) {
        for (BluetoothGattService s : gatt.getServices()) {
            BluetoothGattCharacteristic c = s.getCharacteristic(id);
            if (c != null) return c;
        }
        return null;
    }

    @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
        if (g != gatt) return;
        command = find(COMMAND);
        if (status != 0 || command == null || find(INPUT) == null) {
            close("缺少手柄服务 · GATT " + status);
            return;
        }
        if (listener != null) {
            motor = find("L".equals(label) ? LEFT_MOTOR : RIGHT_MOTOR);
            if (motor == null) Log.w("DanceJoy",label+" missing vibration characteristic");
        }
        state("订阅按键和体感");
        if (!subscribe(find(INPUT))) close("无法订阅输入");
    }

    private boolean subscribe(BluetoothGattCharacteristic c) {
        if (c == null || !gatt.setCharacteristicNotification(c,true)) return false;
        BluetoothGattDescriptor d = c.getDescriptor(CCC);
        return d != null && d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                && gatt.writeDescriptor(d);
    }

    @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
        if (g != gatt) return;
        if (INPUT.equals(d.getCharacteristic().getUuid())) {
            if (status != 0) { close("订阅输入失败 " + status); return; }
            if (subscribe(find(RESPONSE))) return;
        }
        send();
    }

    private void send() {
        byte[] payload;
        if (step == 0) {
            state("读取校准数据");
            payload = new byte[]{0x21,1,0,0x10,0,0x18,0,0,(byte)0xd0,0x3d,6,0,0,0,0,0};
        } else {
            state(step == 1 ? "选择体感传感器" : "启动体感传感器");
            payload = new byte[]{12,(byte)0x91,1,(byte)(step == 1 ? 2 : 4),0,4,0,0,(byte)(motor == null ? 4 : 0x24),0,0,0};
        }
        command.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        command.setValue(payload);
        if (!gatt.writeCharacteristic(command)) close(stage + "失败");
    }

    @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
        if (g != gatt) return;
        if (c == motor) {
            writing = false;
            if (status != 0) Log.w("DanceJoy",label+" vibration status="+status);
            return;
        }
        if (c != command || step >= 3) return;
        if (settingLights) {
            finishLights(String.valueOf(status));
            return;
        }
        if (status != 0) { close(stage + "失败 " + status); return; }
        if (step < 2) {
            step++;
            handler.postDelayed(() -> { if (g == gatt) send(); },500);
            return;
        }
        // 灯光与初始化共用命令通道。写入完成后再触发连接振动，灯光失败不阻塞输入。
        settingLights = true;
        command.setValue(steadyLights());
        handler.postDelayed(lightsTimeout,1000);
        try {
            if (!g.writeCharacteristic(command)) finishLights("rejected");
        } catch (SecurityException | IllegalStateException e) {
            finishLights(e.getClass().getSimpleName());
        }
    }

    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
        if (g == gatt) receive(c,c.getValue());
    }

    @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] data) {
        if (g == gatt) receive(c,data);
    }

    private void receive(BluetoothGattCharacteristic c, byte[] data) {
        if (data == null) return;
        if (RESPONSE.equals(c.getUuid()) && data.length >= 8 && data[0] == 9 && data[3] == 7)
            Log.i("DanceJoy", label + " LED response=" + data[1]);
        if (!INPUT.equals(c.getUuid())) return;
        int previous = report.buttons;
        int count = report.samples;
        report.accept(data, SystemClock.elapsedRealtime());
        if (listener != null && step == 3) listener.input(report, data, count != report.samples);
        if (listener == null && (report.packets == 1 || previous != report.buttons))
            Log.i("JoyTest", label + " bytes=" + data.length + " buttons=" + report.keys);
    }
}
