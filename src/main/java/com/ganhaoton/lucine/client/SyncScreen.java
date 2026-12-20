package com.ganhaoton.lucine.client;

import com.ganhaoton.lucine.Lucine;
import com.ganhaoton.lucine.data.ChatList;
import com.ganhaoton.lucine.data.DataManager;
import com.ganhaoton.lucine.network.ModPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 同步页面。上半部分是本地 chatlist 文件，勾选后上传到服务器；
 * 下半部分是服务器下发到本地的副本（chatlist_server/&lt;sha256&gt;），可导入到本地修改后再上传。
 */
public final class SyncScreen extends Screen {
    /** 勾选状态与滚动位置跨重建保留（重建用 minecraft.setScreen）。 */
    private static final Map<String, Boolean> SELECTED = new LinkedHashMap<>();
    private static int scrollOffset;

    /** 列表中的一行：本地文件可勾选上传，服务器副本可导入到本地。 */
    private record Row(String name, boolean local) {
    }

    private static final int HALF_WIDTH = 150;
    private static final int ROW_HEIGHT = 22;
    private static final int TOP = 48;

    private final List<Row> rows = new ArrayList<>();
    private final Set<String> localNames = new LinkedHashSet<>();
    private final Path serverDir;

    public SyncScreen() {
        super(Component.literal("露景泉 - 同步对话列表"));
        serverDir = DataManager.INSTANCE.serverChatListDir(ClientHandler.serverKey());
        rebuildRows();
    }

    /** 重新列出本地文件与服务器副本；磁盘上已不存在的本地文件会从勾选表里移除。 */
    private void rebuildRows() {
        localNames.clear();
        localNames.addAll(listJson(DataManager.INSTANCE.chatListDir()));
        SELECTED.keySet().removeIf(name -> !localNames.contains(name));
        rows.clear();
        for (String name : localNames) {
            SELECTED.putIfAbsent(name, false);
            rows.add(new Row(name, true));
        }
        for (String name : listJson(serverDir)) {
            rows.add(new Row(name, false));
        }
    }

    private static List<String> listJson(Path dir) {
        List<String> names = new ArrayList<>();
        if (!Files.isDirectory(dir)) return names;
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(p -> p.toString().endsWith(".json"))
                    .map(p -> p.getFileName().toString())
                    .sorted()
                    .forEach(names::add);
        } catch (IOException e) {
            Lucine.LOGGER.error("列出对话列表文件失败: {}", dir, e);
        }
        return names;
    }

    @Override
    protected void init() {
        super.init();
        int mid = this.width / 2;
        int visible = visibleRows();
        int maxOffset = Math.max(0, rows.size() - visible);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxOffset));

        for (int i = 0; i < visible; i++) {
            int index = scrollOffset + i;
            if (index >= rows.size()) break;
            Row row = rows.get(index);
            int y = TOP + i * ROW_HEIGHT;
            if (row.local()) {
                String label = (Boolean.TRUE.equals(SELECTED.get(row.name())) ? "[✓] " : "[ ] ")
                        + ChatList.idFromFileName(row.name());
                this.addRenderableWidget(Button.builder(Component.literal(label), btn -> {
                    SELECTED.put(row.name(), !Boolean.TRUE.equals(SELECTED.get(row.name())));
                    rebuild();
                }).bounds(mid - HALF_WIDTH, y, 225, 20).build());
            } else {
                // 服务器副本的文字在 render 里画，这里只放"导入"按钮
                String label = localNames.contains(row.name()) ? "覆盖本地" : "导入";
                this.addRenderableWidget(Button.builder(Component.literal(label), btn -> importToLocal(row))
                        .bounds(mid - HALF_WIDTH + 230, y, 70, 20).build());
            }
        }

        int bottom = this.height - 44;
        int step = Math.max(1, visible / 2);
        this.addRenderableWidget(Button.builder(Component.literal("▲"), btn -> scrollBy(-step))
                .bounds(mid - HALF_WIDTH, bottom, 40, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("▼"), btn -> scrollBy(step))
                .bounds(mid - HALF_WIDTH + 45, bottom, 40, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("上传勾选"), btn -> upload())
                .bounds(mid - 60, bottom, 105, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("取消"), btn -> this.onClose())
                .bounds(mid + 50, bottom, 100, 20).build());
    }

    private int visibleRows() {
        return Math.max(1, (this.height - TOP - 60) / ROW_HEIGHT);
    }

    private void rebuild() {
        Minecraft.getInstance().setScreen(new SyncScreen());
    }

    private void scrollBy(int delta) {
        scrollOffset = Math.max(0, scrollOffset + delta);
        rebuild();
    }

    /** 把服务器副本复制到本地 chatlist（同名覆盖），之后可以本地修改再上传。 */
    private void importToLocal(Row row) {
        Path from = serverDir.resolve(row.name());
        Path to = DataManager.INSTANCE.chatListDir().resolve(row.name());
        try {
            Files.createDirectories(to.getParent());
            Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Lucine.LOGGER.error("导入服务器副本失败: {}", row.name(), e);
            return;
        }
        rebuild();
    }

    private void upload() {
        List<String> names = new ArrayList<>();
        List<String> contents = new ArrayList<>();
        for (Map.Entry<String, Boolean> entry : SELECTED.entrySet()) {
            if (!Boolean.TRUE.equals(entry.getValue())) continue;
            Path file = DataManager.INSTANCE.chatListDir().resolve(entry.getKey());
            try {
                // 先读内容，成功后文件名与内容成对加入，保证两个列表一一对应
                String content = Files.readString(file, StandardCharsets.UTF_8);
                names.add(entry.getKey());
                contents.add(content);
            } catch (IOException e) {
                Lucine.LOGGER.error("读取待上传文件失败: {}", file, e);
            }
        }
        if (names.isEmpty()) return;
        PacketDistributor.sendToServer(new ModPayloads.UploadPayload(names, contents));
        // 上传后服务端会下发最新文件，本地勾选状态清空
        SELECTED.replaceAll((name, checked) -> false);
        this.onClose();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(this.font, this.title, this.width / 2, 16, 0xFFFFFF);
        g.drawCenteredString(this.font,
                Component.literal("勾选本地文件上传到服务器；服务器副本可导入到本地修改后再上传"),
                this.width / 2, 30, 0xAAAAAA);

        int mid = this.width / 2;
        int visible = visibleRows();
        for (int i = 0; i < visible; i++) {
            int index = scrollOffset + i;
            if (index >= rows.size()) break;
            Row row = rows.get(index);
            if (!row.local()) {
                g.drawString(this.font, "[服务器] " + ChatList.idFromFileName(row.name()),
                        mid - HALF_WIDTH, TOP + i * ROW_HEIGHT + 6, 0xE0E0E0);
            }
        }
        if (rows.isEmpty()) {
            g.drawCenteredString(this.font, Component.literal("本地和服务器都没有对话列表文件。"),
                    mid, TOP + 6, 0xAAAAAA);
        } else if (!hasServerRows()) {
            g.drawCenteredString(this.font, Component.literal("服务器没有下发对话列表副本。"),
                    mid, TOP + rows.size() * ROW_HEIGHT + 6, 0xAAAAAA);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    private boolean hasServerRows() {
        for (Row row : rows) {
            if (!row.local()) return true;
        }
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
