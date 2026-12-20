package com.ganhaoton.lucine.event;

import com.ganhaoton.lucine.Debug;
import com.ganhaoton.lucine.Lucine;
import com.ganhaoton.lucine.bridge.ListenToMeBridge;
import com.ganhaoton.lucine.data.Binding;
import com.ganhaoton.lucine.data.ChatList;
import com.ganhaoton.lucine.data.DataManager;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 掷物触发：玩家丢出的掉落物**进入绑定方块那一格**时触发一次对话。
 *
 * 不要求落地——飞行途中只要落到目标格就触发。不预判射线，跟踪掉落物本身：
 * 每 tick 用精确 blockPosition 查绑定，命中后用登记时记下的丢出者 UUID 反查玩家。
 * 没移动过的掉落物不理；触发一次后立即停止追踪，避免重复弹对话。
 */
@EventBusSubscriber(modid = Lucine.MODID)
public final class TossHandler {
    private TossHandler() {
    }

    /** 判定掉落物"动过"的最小位移（平方），滤掉初始抖动。 */
    private static final double MOVED_EPS_SQ = 0.04D; // 0.2 格
    /** 追踪超时（毫秒），防止掉落物卡住/被捡导致集合泄漏。 */
    private static final long TRACK_TIMEOUT_MS = 10_000L;
    /** 定期清扫的间隔（tick）。掉落物被捡走/合并后不再 tick，单靠实体 tick 里的超时判断清不掉它们。 */
    private static final int SWEEP_INTERVAL_TICKS = 200;

    /** 被追踪的掉落物：记录初始位置、是否动过、丢出者 UUID、开始时间。 */
    private record Tracked(Vec3 start, boolean moved, UUID thrower, long startMs) {
    }

    private static final Map<UUID, Tracked> TRACKED = new LinkedHashMap<>();
    private static int tickCounter;

    /** 每 200 tick 清一次过期记录：掉落物被捡走、合并、清除，或投掷被其他模组取消时，都不会再 tick。 */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        tickCounter = (tickCounter + 1) % SWEEP_INTERVAL_TICKS;
        if (tickCounter != 0 || TRACKED.isEmpty()) return;
        long now = Util.getMillis();
        int before = TRACKED.size();
        TRACKED.entrySet().removeIf(e -> now - e.getValue().startMs() > TRACK_TIMEOUT_MS);
        if (TRACKED.size() != before) {
            Debug.log("TOSS", "清扫过期追踪 {} 条，剩余 {}", before - TRACKED.size(), TRACKED.size());
        }
    }

    /** 丢出瞬间只做登记，真正判定在 EntityTickEvent。 */
    @SubscribeEvent
    public static void onToss(ItemTossEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)) return;
        if (player.level().isClientSide()) return;
        ItemEntity item = event.getEntity();
        TRACKED.put(item.getUUID(), new Tracked(
                item.position(), false, player.getUUID(), Util.getMillis()));
        Debug.log("TOSS", "登记掉落物 player={} item={} uuid={} pos={}",
                player.getGameProfile().getName(),
                BuiltInRegistries.ITEM.getKey(item.getItem().getItem()), item.getUUID(), item.position());
    }

    /** 每 tick 检查被追踪的掉落物是否进入绑定方块格。 */
    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Post event) {
        if (TRACKED.isEmpty()) return;
        Entity entity = event.getEntity();
        if (!(entity instanceof ItemEntity item)) return;
        if (entity.level().isClientSide()) return;

        UUID uuid = item.getUUID();
        Tracked tracked = TRACKED.get(uuid);
        if (tracked == null) return;

        // 超时清理：掉落物被捡走、卡住或玩家离开，都不能让追踪集无限增长
        long now = Util.getMillis();
        if (now - tracked.startMs() > TRACK_TIMEOUT_MS) {
            TRACKED.remove(uuid);
            Debug.log("TOSS", "追踪超时，放弃 uuid={}", uuid);
            return;
        }

        Vec3 pos = item.position();
        boolean moved = tracked.moved() || pos.distanceToSqr(tracked.start()) > MOVED_EPS_SQ;
        TRACKED.put(uuid, new Tracked(tracked.start(), moved, tracked.thrower(), tracked.startMs()));

        // 没动过的掉落物不理（原地丢下、卡住）
        if (!moved) return;

        // 掉落物当前所在格：飞行途中经过绑定格也算，不要求落地
        BlockPos current = item.blockPosition();
        Binding binding = DataManager.INSTANCE.bindingAt(current.getX(), current.getY(), current.getZ());
        if (binding == null) return; // 还没进目标格，继续追踪

        // 进入目标格：用登记时记下的丢出者 UUID 反查玩家（比 getOwner 更可靠）
        ServerPlayer player = entity.level().getServer().getPlayerList().getPlayer(tracked.thrower());
        if (player == null) {
            TRACKED.remove(uuid);
            Debug.log("TOSS", "进入目标格但丢出者已离线，忽略 uuid={}", uuid);
            return;
        }

        String itemId = BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).toString();
        ChatList list = DataManager.INSTANCE.chatList(binding.list());
        ChatList.Content content = list == null ? null : list.findContent(itemId);
        if (content != null) {
            // 正常投掷不做磁盘读写；仅当数据变更过时桥接层才重新生成并刷新 Listen to me
            ListenToMeBridge.showChat(ChatList.dialogueId(list.id(), itemId), player);
            Debug.log("TOSS", "进入方块触发 player={} item={} list={} 方块={}",
                    player.getGameProfile().getName(), itemId, list.id(), current);
            Lucine.LOGGER.info("进入方块触发：玩家={} 物品={} 列表={} 方块={}",
                    player.getGameProfile().getName(), itemId, list.id(), current);
        } else {
            Debug.log("TOSS", "目标格有绑定但物品不匹配 uuid={} item={} 方块={}", uuid, itemId, current);
        }
        // 进入目标格就停止追踪：无论物品是否匹配，同一掉落物只判一次，避免反复弹对话
        TRACKED.remove(uuid);
    }
}
