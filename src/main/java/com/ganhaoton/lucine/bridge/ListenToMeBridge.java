package com.ganhaoton.lucine.bridge;

import com.ganhaoton.lucine.Debug;
import com.ganhaoton.lucine.Lucine;
import com.ganhaoton.lucine.data.DataManager;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 到 Listen to me / 听我说 的桥接层。全部用类名字符串 + 反射，编译期零耦合：
 * 对方没装时静默降级，CI 没有它的 jar 也能编译。
 *
 * 对话/成就文件由本模组按 1.2.0 语法写进它的 config/listentome/chat、config/listentome/achievement 目录；
 * 这里负责刷新它的数据并调用它的显示 API。
 */
public final class ListenToMeBridge {
    private ListenToMeBridge() {
    }

    private static final String LISTEN_TO_ME = "com.ganhaoton.listentome.ListenToMe";
    private static final String DATA_MANAGER = "com.ganhaoton.listentome.data.DataManager";

    private static boolean probed;
    private static boolean available;
    private static Method showChatTo;
    private static Method showAchievementTo;
    private static Method dmLoad;
    private static Object dmInstance;

    public static boolean available() {
        probe();
        return available;
    }

    /** 轻量探测：只判断模组是否安装，不触发第三方类静态初始化。 */
    private static synchronized void probe() {
        if (probed) return;
        probed = true;
        Debug.log("BRIDGE", "探测开始 listentomeLoaded={}", ModList.get().isLoaded("listentome"));
        if (!ModList.get().isLoaded("listentome")) {
            Debug.warn("BRIDGE", "未检测到 Listen to me / 听我说，触发层降级");
            Lucine.LOGGER.warn("未检测到 Listen to me / 听我说，露景泉触发层已降级为空操作");
            available = false;
            return;
        }
        try {
            ClassLoader loader = ListenToMeBridge.class.getClassLoader();
            Class<?> ltm = Class.forName(LISTEN_TO_ME, false, loader);
            Class<?> dm = Class.forName(DATA_MANAGER, false, loader);
            showChatTo = ltm.getMethod("showChatTo", String.class, ServerPlayer.class);
            showAchievementTo = ltm.getMethod("showAchievementTo", String.class, ServerPlayer.class);
            Field instance = dm.getField("INSTANCE");
            dmInstance = instance.get(null);
            dmLoad = dm.getMethod("load");
            available = true;
            Debug.log("BRIDGE", "桥接就绪 showChatTo={} dmLoad={}", showChatTo != null, dmLoad != null);
            Lucine.LOGGER.info("Listen to me 桥接就绪");
        } catch (Throwable t) {
            available = false;
            Debug.error("BRIDGE", "桥接初始化失败，触发层降级", t);
            Lucine.LOGGER.error("Listen to me 桥接初始化失败，触发层降级", t);
        }
    }

    /** 让 Listen to me 重新扫描它的数据目录，看到本模组刚写入的对话/成就文件。 */
    public static void refresh() {
        if (!available()) return;
        try {
            dmLoad.invoke(dmInstance);
        } catch (Throwable t) {
            Lucine.LOGGER.error("刷新 Listen to me 数据失败", t);
        }
    }

    /** 向指定玩家显示对话。player 为 null 时由 Listen to me 广播给所有在线玩家。
     *  只有本模组数据变更过（刚重新生成了文件）才让 Listen to me 重读磁盘。 */
    public static void showChat(String id, ServerPlayer player) {
        if (!available()) return;
        if (DataManager.INSTANCE.ensureGenerated()) refresh();
        try {
            showChatTo.invoke(null, id, player);
            Lucine.LOGGER.info("已触发对话 id={} player={}", id,
                    player == null ? "ALL" : player.getGameProfile().getName());
        } catch (Throwable t) {
            Lucine.LOGGER.error("调用 Listen to me 显示对话失败 id=" + id, t);
        }
    }

    /** 直接弹出成就。对话读完后 Listen to me 会自己弹，这里供 debug 命令直接使用。 */
    public static void showAchievement(String id, ServerPlayer player) {
        if (!available()) return;
        if (DataManager.INSTANCE.ensureGenerated()) refresh();
        try {
            showAchievementTo.invoke(null, id, player);
        } catch (Throwable t) {
            Lucine.LOGGER.error("调用 Listen to me 显示成就失败 id=" + id, t);
        }
    }
}
