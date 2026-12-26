package com.ganhaoton.lucine.client;

import com.ganhaoton.lucine.Debug;
import com.ganhaoton.lucine.data.DataManager;
import com.ganhaoton.lucine.network.ModPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.neoforged.neoforge.network.PacketDistributor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 客户端网络回调。 */
public final class ClientHandler {
    private ClientHandler() {
    }

    public static void openSyncScreen() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.setScreen(new SyncScreen()));
    }

    /**
     * 收到服务端清单（文件名 → sha256）：先落盘缓存，再与本地副本逐一比对，
     * 只请求缺失或 sha256 不同的文件，避免每次连接都全量传一遍。
     */
    public static void onServerManifest(Map<String, String> hashes) {
        String key = serverKey();
        DataManager.INSTANCE.saveServerManifest(key, hashes);
        Path dir = DataManager.INSTANCE.serverChatListDir(key);
        List<String> needed = new ArrayList<>();
        for (Map.Entry<String, String> entry : hashes.entrySet()) {
            String name = entry.getKey();
            if (name == null || !name.endsWith(".json") || name.contains("..")
                    || name.contains("/") || name.contains("\\")) continue;
            String expected = entry.getValue();
            if (!safeEquals(expected, DataManager.fileSha256(dir.resolve(name)))) {
                needed.add(name);
            }
        }
        if (!needed.isEmpty()) {
            PacketDistributor.sendToServer(new ModPayloads.SyncRequestPayload(needed));
        }
        Debug.log("SYNC", "清单 {} 项，需要同步 {} 个文件，服务器={}", hashes.size(), needed.size(), key);
    }

    private static boolean safeEquals(String a, String b) {
        return a != null && a.equals(b);
    }

    /** 收到服务端按需下发的差异文件：按清单 sha256 校验后写入服务器副本目录。 */
    public static void onServerChatLists(List<String> names, List<String> contents) {
        String key = serverKey();
        Map<String, String> manifest = DataManager.INSTANCE.loadServerManifest(key);
        int count = DataManager.INSTANCE.applyServerChatLists(names, contents, key, manifest);
        Debug.log("SYNC", "已同步服务端对话列表到本地 {} 个文件，服务器={}", count, key);
    }

    /** 与 Listen to me 一致：按当前服务器 IP 作为 key，本地用 "local"。 */
    public static String serverKey() {
        Minecraft mc = Minecraft.getInstance();
        ServerData data = mc.getCurrentServer();
        return data != null && data.ip != null ? data.ip : "local";
    }
}
