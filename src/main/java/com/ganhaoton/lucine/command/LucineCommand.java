package com.ganhaoton.lucine.command;

import com.ganhaoton.lucine.Debug;
import com.ganhaoton.lucine.Lucine;
import com.ganhaoton.lucine.bridge.ListenToMeBridge;
import com.ganhaoton.lucine.data.ChatList;
import com.ganhaoton.lucine.data.DataManager;
import com.ganhaoton.lucine.network.ModPayloads;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import java.util.concurrent.CompletableFuture;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = Lucine.MODID)
public final class LucineCommand {
    private LucineCommand() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        DataManager.INSTANCE.load();

        // /lucine sync —— 打开同步页面（仅管理员；纯单人游戏没有同步对象）
        var sync = Commands.literal("sync")
                .requires(src -> src.hasPermission(2))
                .executes(LucineCommand::sync);

        // /lucine create <id>
        var create = Commands.literal("create")
                .requires(src -> src.hasPermission(2))
                .then(Commands.argument("id", IdArgument.id()).executes(LucineCommand::create));

        // /lucine add <id> <pos> —— pos 用原版 BlockPosArgument，与 fill 同款坐标补全（支持 ~ ~ ~）
        var add = Commands.literal("add")
                .requires(src -> src.hasPermission(2))
                .then(Commands.argument("id", IdArgument.id())
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(LucineCommand::add)));

        // /lucine del <id> <pos>
        var del = Commands.literal("del")
                .requires(src -> src.hasPermission(2))
                .then(Commands.argument("id", IdArgument.id())
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(LucineCommand::del)));

        // /lucine clean <id>
        var clean = Commands.literal("clean")
                .requires(src -> src.hasPermission(2))
                .then(Commands.argument("id", IdArgument.id()).executes(LucineCommand::clean));

        // /lucine debug <id> <物品命名空间> —— item 参数从已配置物品中补全
        var debug = Commands.literal("debug")
                .requires(src -> src.hasPermission(2))
                .then(Commands.argument("id", IdArgument.id())
                        .then(Commands.argument("item", IdArgument.id())
                                .suggests(LucineCommand::suggestItems)
                                .executes(LucineCommand::debug)));

        // /lucine reload
        var reload = Commands.literal("reload").executes(LucineCommand::reload);

        event.getDispatcher().register(Commands.literal("lucine")
                .then(sync).then(create).then(add).then(del).then(clean).then(debug).then(reload));
        Debug.log("CMD", "命令树注册完成");
    }

    private static int sync(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("该命令只能由玩家执行。"));
            return 0;
        }
        // 单人且未开放局域网：自己和自己没有同步的意义。开放局域网的房主可以向加入的玩家同步。
        if (ctx.getSource().getServer().isSingleplayer() && !ctx.getSource().getServer().isPublished()) {
            ctx.getSource().sendFailure(Component.literal("你和你自己同步?这不对吧?"));
            return 0;
        }
        PacketDistributor.sendToPlayer(player, new ModPayloads.OpenSyncScreenPayload());
        ctx.getSource().sendSuccess(() -> Component.literal("已打开同步页面。"), false);
        return 1;
    }

    private static int create(CommandContext<CommandSourceStack> ctx) {
        String raw = IdArgument.getId(ctx, "id");
        if (raw.isBlank()) {
            ctx.getSource().sendFailure(Component.literal("对话列表 ID 不能为空。"));
            return 0;
        }
        String id = ChatList.normalizeId(raw);
        boolean ok = DataManager.INSTANCE.createChatList(id, id);
        ctx.getSource().sendSuccess(() -> Component.literal(ok
                ? "已创建对话列表 '" + id + "'。"
                : "对话列表 '" + id + "' 已存在。"), false);
        return ok ? 1 : 0;
    }

    private static int add(CommandContext<CommandSourceStack> ctx) {
        String id = ChatList.normalizeId(IdArgument.getId(ctx, "id"));
        if (DataManager.INSTANCE.chatList(id) == null) {
            ctx.getSource().sendFailure(Component.literal("对话列表 '" + id + "' 不存在。"));
            return 0;
        }
        BlockPos pos = BlockPosArgument.getBlockPos(ctx, "pos");
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        DataManager.INSTANCE.addBinding(x, y, z, id);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "已绑定方块 (" + x + ", " + y + ", " + z + ") → '" + id + "'。"), false);
        return 1;
    }

    private static int del(CommandContext<CommandSourceStack> ctx) {
        String id = ChatList.normalizeId(IdArgument.getId(ctx, "id"));
        BlockPos pos = BlockPosArgument.getBlockPos(ctx, "pos");
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        boolean ok = DataManager.INSTANCE.deleteBinding(x, y, z, id);
        ctx.getSource().sendSuccess(() -> Component.literal(ok
                ? "已清除方块 (" + x + ", " + y + ", " + z + ") 的绑定。"
                : "该坐标未绑定到 '" + id + "'。"), false);
        return ok ? 1 : 0;
    }

    private static int clean(CommandContext<CommandSourceStack> ctx) {
        String id = ChatList.normalizeId(IdArgument.getId(ctx, "id"));
        boolean ok = DataManager.INSTANCE.deleteChatList(id);
        if (ok) {
            // 重新生成并清掉该列表遗留的 Listen to me 对话/成就文件，再让 Listen to me 重读
            DataManager.INSTANCE.ensureGenerated();
            ListenToMeBridge.refresh();
        }
        ctx.getSource().sendSuccess(() -> Component.literal(ok
                ? "已删除对话列表 '" + id + "' 的注册。"
                : "对话列表 '" + id + "' 不存在。"), false);
        return ok ? 1 : 0;
    }

    private static int debug(CommandContext<CommandSourceStack> ctx) {
        String id = ChatList.normalizeId(IdArgument.getId(ctx, "id"));
        String item = IdArgument.getId(ctx, "item");
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            // player 为 null 时 Listen to me 会广播给所有玩家，与"向执行者展示"不符
            ctx.getSource().sendFailure(Component.literal("该命令只能由玩家执行。"));
            return 0;
        }
        ChatList list = DataManager.INSTANCE.chatList(id);
        if (list == null) {
            ctx.getSource().sendFailure(Component.literal("对话列表 '" + id + "' 不存在。"));
            return 0;
        }
        ChatList.Content content = list.findContent(item);
        if (content == null) {
            ctx.getSource().sendFailure(Component.literal(
                    "对话列表 '" + id + "' 中没有物品 '" + item + "' 的对话。"));
            return 0;
        }
        ListenToMeBridge.showChat(ChatList.dialogueId(id, item), player);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "已展示对话列表 '" + id + "' 中物品 '" + item + "' 的触发效果。"), false);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        DataManager.INSTANCE.load();
        ListenToMeBridge.refresh();
        ctx.getSource().getServer().getPlayerList().getPlayers().forEach(ModPayloads::sendChatListsTo);
        ctx.getSource().sendSuccess(() -> Component.literal("露景泉数据已重载，已同步给所有在线玩家。"), false);
        return 1;
    }

    /** debug 的 item 参数补全：优先给当前列表已配置的物品，否则给全部列表的物品。 */
    private static CompletableFuture<Suggestions> suggestItems(
            CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        java.util.Set<String> items = new java.util.LinkedHashSet<>();
        try {
            String id = ChatList.normalizeId(ctx.getArgument("id", String.class));
            ChatList selected = DataManager.INSTANCE.chatList(id);
            if (selected != null) {
                for (ChatList.Content content : selected.contents()) items.addAll(content.items());
            }
        } catch (IllegalArgumentException ignored) {
            // id 还没输入完，回退到全部列表的物品
        }
        if (items.isEmpty()) {
            for (ChatList list : DataManager.INSTANCE.chatLists().values()) {
                for (ChatList.Content content : list.contents()) items.addAll(content.items());
            }
        }
        return SharedSuggestionProvider.suggest(items, builder);
    }
}
