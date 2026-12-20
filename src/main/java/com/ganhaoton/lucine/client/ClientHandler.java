package com.ganhaoton.lucine.client;

import com.ganhaoton.lucine.Debug;
import com.ganhaoton.lucine.data.DataManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.util.List;

/** 客户端网络回调。 */
public final class ClientHandler {
    private ClientHandler() {
    }

    public static void openSyncScreen() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.setScreen(new SyncScreen()));
    }

    /**
     * 收到服务端下发的对话列表文件，写入按服务器区分的副本目录（chatlist_server/<sha256>）。
     * 不碰本地 chatlist：玩家本地改过但还没上传的文件不会被覆盖，不同服务器的列表也不会混在一起。
     */
    public static void onServerChatLists(List<String> names, List<String> contents) {
        int count = DataManager.INSTANCE.applyServerChatLists(names, contents, serverKey());
        Debug.log("SYNC", "已同步服务端对话列表到本地 {} 个文件，服务器={}", count, serverKey());
    }

    /** 与 Listen to me 一致：按当前服务器 IP 作为 key，本地用 "local"。 */
    public static String serverKey() {
        Minecraft mc = Minecraft.getInstance();
        ServerData data = mc.getCurrentServer();
        return data != null && data.ip != null ? data.ip : "local";
    }
}
