package com.ganhaoton.lucine.event;

import com.ganhaoton.lucine.Lucine;
import com.ganhaoton.lucine.network.ModPayloads;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/** 玩家连入时主动把服务端对话列表下发到本地，保证客户端与服务器一致。 */
@EventBusSubscriber(modid = Lucine.MODID)
public final class LoginSyncHandler {
    private LoginSyncHandler() {
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        // 单人/局域网主机与服务端共用 config 目录，写入同样的内容是幂等的，无需跳过
        ModPayloads.sendManifestTo(player);
    }
}
