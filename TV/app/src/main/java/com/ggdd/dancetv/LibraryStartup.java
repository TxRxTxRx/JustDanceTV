package com.ggdd.dancetv;

final class LibraryStartup {
    private LibraryStartup() {}

    static boolean isLocal(String path) {
        return path != null && (path.startsWith("file:///") || path.matches("content://[^/]+/tree/.+"));
    }

    /** 本地曲库与 SMB 登录信息分别保存。切回 SMB 时会清空本地路径。 */
    static String[] savedSource(String local, String[] share) {
        if (isLocal(local)) return new String[]{local, "", ""};
        if (share != null && share.length == 3 && share[0] != null
                && share[0].startsWith("smb://") && share[0].length() > 6) return share;
        return null;
    }
}
