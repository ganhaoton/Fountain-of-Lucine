package com.ganhaoton.lucine.network;

import com.ganhaoton.lucine.Debug;
import com.ganhaoton.lucine.Lucine;
import com.ganhaoton.lucine.client.ClientHandler;
import com.ganhaoton.lucine.data.DataManager;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 网络载荷：内容统一用 UTF-8 字符串承载，编解码简单可靠。 */
public final class ModPayloads {
    private ModPayloads() {
    }

    /**
     * 字符串长度上限（字符数），编解码必须使用同一个值：
     * 无参 writeUtf 默认上限只有 32767，超过就会在编码阶段抛 EncoderException。
     * 注意：单包仍受原版 2 MiB 包体上限约束，4M 只是编解码层的上限。
     */
    private static final int MAX_JSON = 4_000_000;

    private static StreamCodec<RegistryFriendlyByteBuf, List<String>> stringListCodec() {
        return new StreamCodec<>() {
            @Override
            public List<String> decode(RegistryFriendlyByteBuf buf) {
                int size = buf.readVarInt();
                List<String> list = new ArrayList<>();
                for (int i = 0; i < size; i++) list.add(buf.readUtf(MAX_JSON));
                return list;
            }

            @Override
            public void encode(RegistryFriendlyByteBuf buf, List<String> value) {
                buf.writeVarInt(value.size());
                for (String s : value) buf.writeUtf(s == null ? "" : s, MAX_JSON);
            }
        };
    }

    private static StreamCodec<RegistryFriendlyByteBuf, Map<String, String>> stringMapCodec() {
        return new StreamCodec<>() {
            @Override
            public Map<String, String> decode(RegistryFriendlyByteBuf buf) {
                int size = buf.readVarInt();
                Map<String, String> map = new LinkedHashMap<>();
                for (int i = 0; i < size; i++) {
                    map.put(buf.readUtf(MAX_JSON), buf.readUtf(MAX_JSON));
                }
                return map;
            }

            @Override
            public void encode(RegistryFriendlyByteBuf buf, Map<String, String> value) {
                buf.writeVarInt(value.size());
                for (Map.Entry<String, String> entry : value.entrySet()) {
                    buf.writeUtf(entry.getKey() == null ? "" : entry.getKey(), MAX_JSON);
                    buf.writeUtf(entry.getValue() == null ? "" : entry.getValue(), MAX_JSON);
                }
            }
        };
    }

    /** S→C：打开同步页面。 */
    public record OpenSyncScreenPayload() implements CustomPacketPayload {
        public static final Type<OpenSyncScreenPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Lucine.MODID, "open_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, OpenSyncScreenPayload> CODEC =
                StreamCodec.unit(new OpenSyncScreenPayload());

        @Override
        public Type<OpenSyncScreenPayload> type() {
            return TYPE;
        }
    }

    /** S→C：服务端对话列表清单，文件名 → 内容 sha256。 */
    public record SyncListPayload(Map<String, String> hashes) implements CustomPacketPayload {
        public static final Type<SyncListPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Lucine.MODID, "sync_list"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SyncListPayload> CODEC =
                new StreamCodec<>() {
                    private final StreamCodec<RegistryFriendlyByteBuf, Map<String, String>> inner = stringMapCodec();

                    @Override
                    public SyncListPayload decode(RegistryFriendlyByteBuf buf) {
                        return new SyncListPayload(inner.decode(buf));
                    }

                    @Override
                    public void encode(RegistryFriendlyByteBuf buf, SyncListPayload value) {
                        inner.encode(buf, value.hashes());
                    }
                };

        @Override
        public Type<SyncListPayload> type() {
            return TYPE;
        }
    }

    /** C→S：客户端按 sha256 比对后，只请求缺失或内容不同的文件。 */
    public record SyncRequestPayload(List<String> names) implements CustomPacketPayload {
        public static final Type<SyncRequestPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Lucine.MODID, "sync_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SyncRequestPayload> CODEC =
                new StreamCodec<>() {
                    private final StreamCodec<RegistryFriendlyByteBuf, List<String>> inner = stringListCodec();

                    @Override
                    public SyncRequestPayload decode(RegistryFriendlyByteBuf buf) {
                        return new SyncRequestPayload(inner.decode(buf));
                    }

                    @Override
                    public void encode(RegistryFriendlyByteBuf buf, SyncRequestPayload value) {
                        inner.encode(buf, value.names());
                    }
                };

        @Override
        public Type<SyncRequestPayload> type() {
            return TYPE;
        }
    }

    /** S→C：按需下发的对话列表文件，文件名与内容成对传输。 */
    public record SyncFilesPayload(List<String> names, List<String> contents) implements CustomPacketPayload {
        public static final Type<SyncFilesPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Lucine.MODID, "sync_files"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SyncFilesPayload> CODEC =
                new StreamCodec<>() {
                    private final StreamCodec<RegistryFriendlyByteBuf, List<String>> inner = stringListCodec();

                    @Override
                    public SyncFilesPayload decode(RegistryFriendlyByteBuf buf) {
                        return new SyncFilesPayload(inner.decode(buf), inner.decode(buf));
                    }

                    @Override
                    public void encode(RegistryFriendlyByteBuf buf, SyncFilesPayload value) {
                        inner.encode(buf, value.names());
                        inner.encode(buf, value.contents());
                    }
                };

        @Override
        public Type<SyncFilesPayload> type() {
            return TYPE;
        }
    }

    /** C→S：客户端上传勾选的对话列表文件。文件名与内容成对传输。 */
    public record UploadPayload(List<String> names, List<String> contents) implements CustomPacketPayload {
        public static final Type<UploadPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(Lucine.MODID, "upload"));
        public static final StreamCodec<RegistryFriendlyByteBuf, UploadPayload> CODEC =
                new StreamCodec<>() {
                    private final StreamCodec<RegistryFriendlyByteBuf, List<String>> inner = stringListCodec();

                    @Override
                    public UploadPayload decode(RegistryFriendlyByteBuf buf) {
                        return new UploadPayload(inner.decode(buf), inner.decode(buf));
                    }

                    @Override
                    public void encode(RegistryFriendlyByteBuf buf, UploadPayload value) {
                        inner.encode(buf, value.names());
                        inner.encode(buf, value.contents());
                    }
                };

        @Override
        public Type<UploadPayload> type() {
            return TYPE;
        }
    }

    /** 服务端下发自己的对话列表清单（文件名 → sha256），由客户端决定要哪些文件。 */
    public static void sendManifestTo(ServerPlayer player) {
        Map<String, String> manifest = DataManager.INSTANCE.chatListManifest();
        PacketDistributor.sendToPlayer(player, new SyncListPayload(manifest));
        Debug.log("SYNC", "下发清单 {} 项给 {}", manifest.size(), player.getGameProfile().getName());
    }

    /** 按客户端请求下发差异文件；按累计大小分片，避免单包超限。 */
    private static void sendFilesTo(ServerPlayer player, List<String> names) {
        List<Map.Entry<String, String>> files = DataManager.INSTANCE.chatListFiles(names);
        if (files.isEmpty()) return;
        List<String> batchNames = new ArrayList<>();
        List<String> batchContents = new ArrayList<>();
        int bytes = 0;
        final int BATCH_LIMIT = 512 * 1024;
        for (var entry : files) {
            int size = entry.getKey().getBytes(StandardCharsets.UTF_8).length
                    + entry.getValue().getBytes(StandardCharsets.UTF_8).length;
            if (!batchNames.isEmpty() && bytes + size > BATCH_LIMIT) {
                PacketDistributor.sendToPlayer(player,
                        new SyncFilesPayload(batchNames, batchContents));
                batchNames = new ArrayList<>();
                batchContents = new ArrayList<>();
                bytes = 0;
            }
            batchNames.add(entry.getKey());
            batchContents.add(entry.getValue());
            bytes += size;
        }
        if (!batchNames.isEmpty()) {
            PacketDistributor.sendToPlayer(player, new SyncFilesPayload(batchNames, batchContents));
        }
        Debug.log("SYNC", "按需下发 {} 个文件给 {}", files.size(), player.getGameProfile().getName());
    }

    @EventBusSubscriber(modid = Lucine.MODID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Registration {
        private Registration() {
        }

        @SubscribeEvent
        public static void register(RegisterPayloadHandlersEvent event) {
            PayloadRegistrar registrar = event.registrar("2");
            registrar.playToClient(OpenSyncScreenPayload.TYPE, OpenSyncScreenPayload.CODEC,
                    (payload, context) -> withClient(context, ClientHandler::openSyncScreen));
            registrar.playToClient(SyncListPayload.TYPE, SyncListPayload.CODEC,
                    (payload, context) -> withClient(context,
                            () -> ClientHandler.onServerManifest(payload.hashes())));
            registrar.playToServer(SyncRequestPayload.TYPE, SyncRequestPayload.CODEC,
                    (payload, context) -> context.enqueueWork(() -> onSyncRequest(context, payload)));
            registrar.playToClient(SyncFilesPayload.TYPE, SyncFilesPayload.CODEC,
                    (payload, context) -> withClient(context,
                            () -> ClientHandler.onServerChatLists(payload.names(), payload.contents())));
            registrar.playToServer(UploadPayload.TYPE, UploadPayload.CODEC,
                    (payload, context) -> context.enqueueWork(() -> onUpload(context, payload)));
        }

        private static void onSyncRequest(IPayloadContext context, SyncRequestPayload payload) {
            if (!(context.player() instanceof ServerPlayer player)) return;
            sendFilesTo(player, payload.names());
        }

        private static void onUpload(IPayloadContext context, UploadPayload payload) {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (!player.hasPermissions(2)) {
                // 没有权限只拒绝这一次上传，不把玩家踢下线
                Lucine.LOGGER.warn("玩家 {} 没有管理员权限，已忽略其上传的对话列表",
                        player.getGameProfile().getName());
                player.sendSystemMessage(Component.literal("你没有权限上传对话列表。"));
                return;
            }
            List<Map.Entry<String, String>> files = new ArrayList<>();
            for (int i = 0; i < payload.names().size() && i < payload.contents().size(); i++) {
                files.add(Map.entry(payload.names().get(i), payload.contents().get(i)));
            }
            DataManager.UploadResult result = DataManager.INSTANCE.acceptUploads(files);
            // 上传后服务端列表已变，给所有在线玩家发新清单，各自按需补齐差异
            MinecraftServer server = player.level().getServer();
            if (server != null) {
                for (ServerPlayer online : server.getPlayerList().getPlayers()) sendManifestTo(online);
            }
            String message = "服务器已接收 " + result.accepted() + " 个对话列表文件。";
            if (!result.rejected().isEmpty()) {
                message += "以下文件内容不合格，未被接收：" + String.join("、", result.rejected());
            }
            player.sendSystemMessage(Component.literal(message));
            Lucine.LOGGER.info("玩家 {} 上传了 {} 个对话列表文件，{} 个被拒绝",
                    player.getGameProfile().getName(), result.accepted(), result.rejected().size());
        }

        private static void withClient(IPayloadContext context, Runnable action) {
            if (!FMLLoader.getDist().isClient()) return;
            context.enqueueWork(action);
        }
    }
}
