package com.ggdd.dancetv;

/** 开跳时确定本局模式。中途连接手柄只影响下次选歌。 */
enum DanceMode {
    REMOTE, CHOOSE_DANCER, SCORED;

    static DanceMode selection(boolean connected, boolean dancerChosen) {
        if (!connected) return REMOTE;
        return dancerChosen ? SCORED : CHOOSE_DANCER;
    }

    boolean canStart() {
        return this != CHOOSE_DANCER;
    }
}
