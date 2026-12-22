package com.ggdd.dancetv;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;

final class StorageRoots {
    static final class Device {
        final File path;
        final String label, state;
        final boolean readable;
        Device(File path, String label, String state, boolean readable) {
            this.path = path;
            this.label = label;
            this.state = state;
            this.readable = readable;
        }
    }

    final LinkedHashMap<String, Device> devices = new LinkedHashMap<>();
    final StringBuilder details = new StringBuilder();

    static String key(String path) {
        // 同一卷的系统挂载点和应用可见路径通常共用卷标。
        if (path.matches("/(storage|mnt/media_rw)/[^/]+"))
            return "volume:" + new File(path).getName();
        return path;
    }

    void include(Device device) {
        String id = device.path == null ? device.label : key(device.path.getPath());
        Device old = devices.get(id);
        if (old == null || (!old.readable && device.readable)) devices.put(id, device);
    }

    static boolean internal(String path, String primary) {
        return path.equals(primary) || path.equals("/storage/emulated") || path.startsWith("/storage/emulated/");
    }

    private static File canonical(File f) {
        try { return f.getCanonicalFile(); }
        catch (IOException | SecurityException e) { return f.getAbsoluteFile(); }
    }

    private void probe(File path, String label, String state, boolean volume) {
        File f = path == null ? null : canonical(path);
        boolean readable = false;
        try { readable = f != null && f.isDirectory() && f.canRead() && f.list() != null; }
        catch (SecurityException ignored) {}
        details.append("\n").append(label).append("  ").append(state).append("  ")
                .append(f == null ? "系统未提供路径" : f.getPath())
                .append(readable ? "  可读取" : "  无法读取");
        if (volume || readable || (f != null && f.isDirectory()))
            include(new Device(f, label, state, readable));
    }

    static StorageRoots scan(Context context, boolean external) {
        StorageRoots result = new StorageRoots();
        File primary = canonical(Environment.getExternalStorageDirectory());
        if (!external) result.probe(primary, "内部存储", "", true);
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                StorageManager manager = context.getSystemService(StorageManager.class);
                for (StorageVolume v : manager.getStorageVolumes()) {
                    if (v.isPrimary() && !v.isRemovable()) continue;
                    File path = Build.VERSION.SDK_INT >= 30 ? v.getDirectory() : null;
                    if (path == null && v.getUuid() != null) path = new File("/storage", v.getUuid());
                    result.probe(path, v.getDescription(context), v.getState(), true);
                }
            } catch (RuntimeException e) { result.details.append("\n无法查询系统存储卷"); }
        }
        ArrayList<File> candidates = new ArrayList<>();
        try {
            for (File dir : context.getExternalFilesDirs(null)) {
                if (dir == null) continue;
                int i = dir.getPath().indexOf("/Android/data/");
                if (i > 0) candidates.add(new File(dir.getPath().substring(0, i)));
            }
        } catch (RuntimeException e) { result.details.append("\n无法查询外部应用目录"); }
        for (String base : new String[]{"/storage", "/mnt/media_rw", "/mnt/usb", "/mnt/usb_storage",
                "/mnt/usbhost", "/mnt/udisk", "/mnt/external_sd"}) {
            File parent = new File(base);
            if (base.startsWith("/mnt/") && !base.equals("/mnt/media_rw") && parent.isDirectory())
                candidates.add(parent);
            File[] children = parent.listFiles();
            if (children == null) continue;
            for (File child : children) {
                String name = child.getName();
                if (name.startsWith(".") || name.equals("self") || name.equals("shell") || name.equals("emulated")) continue;
                if (child.isDirectory() && (base.equals("/storage") || base.equals("/mnt/media_rw")
                        || partition(name))) candidates.add(child);
            }
        }
        File[] mounts = new File("/mnt").listFiles();
        if (mounts != null) for (File f : mounts) if (partition(f.getName())) candidates.add(f);
        for (File candidate : candidates) {
            File f = canonical(candidate);
            if (internal(f.getPath(), primary.getPath())) continue;
            result.probe(f, f.getName(), "", false);
        }
        return result;
    }

    static boolean partition(String name) {
        return name.toLowerCase(Locale.ROOT).matches("(sd[a-z][0-9]*|usb[0-9]+|udisk[0-9]+|[0-9a-f]{4}-[0-9a-f]{4}|[0-9a-f]{16})");
    }
}
