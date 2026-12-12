package cn.lanprint.assistant;

import android.content.SharedPreferences;

final class PrintOptions {
    static final String[] KEYS = {"scan_sec","connect_sec","query_sec","transfer_sec"};
    static final String[] LABELS = {"搜索打印机","连接打印机","IPP 查询响应","发送任务（含等待回执）"};
    static final int[] DEFAULTS = {15,5,8,120}, MIN = {5,2,2,15}, MAX = {60,30,60,600};
    final int scanMs, connectMs, queryMs, sendSeconds;
    final boolean lit, resultDialog;
    final int band;

    PrintOptions(SharedPreferences prefs) {
        scanMs = get(prefs,0) * 1000;
        connectMs = get(prefs,1) * 1000;
        queryMs = get(prefs,2) * 1000;
        sendSeconds = get(prefs,3);
        lit = prefs.getBoolean("stay_lit",true);
        resultDialog = prefs.getBoolean("result_dialog",true);
        band = prefs.getBoolean("small_bands",false) ? 32 : 192;
    }

    static int get(SharedPreferences prefs, int i) {
        return Math.max(MIN[i], Math.min(MAX[i], prefs.getInt(KEYS[i],DEFAULTS[i])));
    }
}
