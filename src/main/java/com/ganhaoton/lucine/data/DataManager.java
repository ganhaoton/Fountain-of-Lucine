package com.ganhaoton.lucine.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ganhaoton.lucine.Lucine;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** 本模组数据 + 生成给 Listen to me 的对话/成就文件。双端各持一个实例。 */
public final class DataManager {
    public static final DataManager INSTANCE = new DataManager();

    /** 生成给 Listen to me 的对话 ID 固定带此前缀，清理孤儿文件时以此判断归属。 */
    private static final String GENERATED_PREFIX = "lucine:";

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting().disableHtmlEscaping().create();

    private final Map<String, ChatList> chatLists = new LinkedHashMap<>();
    private final Map<String, Binding> bindings = new LinkedHashMap<>();

    /** 数据变更后置位；下一次 ensureGenerated 才重新生成 Listen to me 文件。 */
    private boolean generatedDirty = true;

    private DataManager() {
    }

    public Path chatListDir() {
        return FMLPaths.CONFIGDIR.get().resolve("chatlist");
    }

    /** 服务端下发到本地的对话列表副本：按服务器区分目录，不与本地 chatlist 混放。 */
    public Path serverChatListDir(String serverKey) {
        return FMLPaths.CONFIGDIR.get().resolve("chatlist_server").resolve(sha256(serverKey));
    }

    public Path bindingsFile() {
        return FMLPaths.CONFIGDIR.get().resolve("bindings.json");
    }

    /** Listen to me 自己的数据目录：本模组把对话/成就文件直接写进这里。 */
    public Path listenToMeChatDir() {
        return FMLPaths.CONFIGDIR.get().resolve("chat");
    }

    public Path listenToMeAchievementDir() {
        return FMLPaths.CONFIGDIR.get().resolve("achievement");
    }

    /** 本模组自动创建过的成就 ID 清单；清理时只删清单里且已无人引用的成就。 */
    private Path ownedAchievementsFile() {
        return FMLPaths.CONFIGDIR.get().resolve("lucine_achievements.json");
    }

    public Map<String, ChatList> chatLists() {
        return chatLists;
    }

    public Map<String, Binding> bindings() {
        return bindings;
    }

    public ChatList chatList(String id) {
        return chatLists.get(id);
    }

    public Binding bindingAt(int x, int y, int z) {
        return bindings.get(Binding.key(x, y, z));
    }

    /** 重新扫描全部数据，并重新生成 Listen to me 的对话/成就文件。 */
    public void load() {
        chatLists.clear();
        bindings.clear();
        ensureDirs();
        loadChatLists();
        loadBindings();
        markDirty();
        ensureGenerated();
        Lucine.LOGGER.info("露景泉数据已加载：对话列表 {} 个，坐标绑定 {} 处",
                chatLists.size(), bindings.size());
    }

    /** 数据变更后调用：让下一次 ensureGenerated 重新生成文件。 */
    public void markDirty() {
        generatedDirty = true;
    }

    /**
     * 仅在数据变更后重新生成 Listen to me 文件，返回本次是否执行了生成。
     * 正常投掷触发时数据没有变化，这里不做任何磁盘读写。
     */
    public boolean ensureGenerated() {
        if (!generatedDirty) return false;
        generatedDirty = false;
        ensureDirs();
        Set<String> expected = new LinkedHashSet<>();
        int count = 0;
        for (ChatList list : chatLists.values()) {
            for (ChatList.Content content : list.contents()) {
                for (String item : content.items()) {
                    if (item == null || item.isBlank()) continue;
                    Path file = listenToMeChatDir().resolve(
                            ChatList.fileName(ChatList.dialogueId(list.id(), item)));
                    writeJson(file, toListenToMeChat(list, content, item));
                    expected.add(file.getFileName().toString());
                    count++;
                }
            }
        }
        deleteOrphanChats(expected);
        generateAchievements();
        Lucine.LOGGER.debug("已生成 {} 份 Listen to me 对话文件", count);
        return true;
    }

    /** 删除本模组生成、但已没有对应数据的对话文件（列表被删、物品被移除或改名后遗留）。 */
    private void deleteOrphanChats(Set<String> expected) {
        List<Path> files;
        try (Stream<Path> stream = Files.list(listenToMeChatDir())) {
            files = stream.filter(p -> p.toString().endsWith(".json")).toList();
        } catch (IOException e) {
            Lucine.LOGGER.error("扫描 Listen to me 对话目录失败", e);
            return;
        }
        for (Path path : files) {
            String name = path.getFileName().toString();
            if (expected.contains(name)) continue;
            String id = readIdField(path);
            if (id == null || !id.startsWith(GENERATED_PREFIX)) continue;
            try {
                Files.deleteIfExists(path);
                Lucine.LOGGER.info("已清理遗留的对话文件 {}", name);
            } catch (IOException e) {
                Lucine.LOGGER.error("删除遗留对话文件失败: {}", path, e);
            }
        }
    }

    /** 读对话文件里的 id 字段；没有该字段或文件损坏时返回 null（不猜测归属）。 */
    private static String readIdField(Path path) {
        try {
            JsonElement root = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
            if (!root.isJsonObject()) return null;
            JsonElement id = root.getAsJsonObject().get("id");
            return id != null && id.isJsonPrimitive() ? id.getAsString() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 成就：Listen to me 尚无该文件时才写入（不覆盖别人的成就），并记入归属清单。
     * 清单中已没有任何列表引用的成就会被删除，避免列表删除后成就一直残留。
     */
    private void generateAchievements() {
        Set<String> referenced = new LinkedHashSet<>();
        for (ChatList list : chatLists.values()) {
            ChatList.Achievement ach = list.achievement();
            if (ach != null && !ach.id().isBlank()) referenced.add(ach.id());
        }
        Set<String> owned = loadOwnedAchievements();
        boolean changed = false;
        for (String id : referenced) {
            Path file = listenToMeAchievementDir().resolve(ChatList.fileName(id));
            if (Files.exists(file)) continue;
            for (ChatList list : chatLists.values()) {
                ChatList.Achievement ach = list.achievement();
                if (ach != null && id.equals(ach.id())) {
                    writeJson(file, toListenToMeAchievement(ach));
                    break;
                }
            }
            owned.add(id);
            changed = true;
        }
        for (Iterator<String> it = owned.iterator(); it.hasNext(); ) {
            String id = it.next();
            if (referenced.contains(id)) continue;
            try {
                if (Files.deleteIfExists(listenToMeAchievementDir().resolve(ChatList.fileName(id)))) {
                    Lucine.LOGGER.info("已清理不再使用的成就文件 {}", id);
                }
            } catch (IOException e) {
                Lucine.LOGGER.error("删除遗留成就文件失败: {}", id, e);
                continue;
            }
            it.remove();
            changed = true;
        }
        if (changed) saveOwnedAchievements(owned);
    }

    private Set<String> loadOwnedAchievements() {
        Set<String> owned = new LinkedHashSet<>();
        Path file = ownedAchievementsFile();
        if (!Files.isRegularFile(file)) return owned;
        try {
            JsonObject root = JsonParser.parseString(
                    Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray array = root.has("owned") && root.get("owned").isJsonArray()
                    ? root.get("owned").getAsJsonArray() : new JsonArray();
            array.forEach(e -> owned.add(e.getAsString()));
        } catch (Exception e) {
            Lucine.LOGGER.error("读取成就归属清单失败", e);
        }
        return owned;
    }

    private void saveOwnedAchievements(Set<String> owned) {
        JsonObject root = new JsonObject();
        JsonArray array = new JsonArray();
        owned.forEach(array::add);
        root.add("owned", array);
        writeJson(ownedAchievementsFile(), root);
    }

    private void ensureDirs() {
        try {
            Files.createDirectories(chatListDir());
            Files.createDirectories(listenToMeChatDir());
            Files.createDirectories(listenToMeAchievementDir());
        } catch (IOException e) {
            Lucine.LOGGER.error("创建露景泉配置目录失败", e);
        }
    }

    private void loadChatLists() {
        try (Stream<Path> stream = Files.list(chatListDir())) {
            stream.filter(p -> p.toString().endsWith(".json")).sorted().forEach(path -> {
                try {
                    String fallback = ChatList.idFromFileName(path.getFileName().toString());
                    ChatList list = ChatList.fromDisk(fallback, path);
                    chatLists.put(list.id(), list);
                } catch (Exception e) {
                    Lucine.LOGGER.error("读取对话列表失败: {}", path, e);
                }
            });
        } catch (IOException e) {
            Lucine.LOGGER.error("扫描 chatlist 目录失败", e);
        }
    }

    private void loadBindings() {
        Path file = bindingsFile();
        if (!Files.isRegularFile(file)) return;
        try {
            JsonObject root = JsonParser.parseString(
                    Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray array = root.has("bindings") && root.get("bindings").isJsonArray()
                    ? root.get("bindings").getAsJsonArray() : new JsonArray();
            for (var el : array) {
                if (!el.isJsonObject()) continue;
                Binding b = Binding.fromJson(el.getAsJsonObject());
                if (!b.list().isBlank()) bindings.put(b.key(), b);
            }
        } catch (Exception e) {
            Lucine.LOGGER.error("读取 bindings.json 失败", e);
        }
    }

    private JsonObject toListenToMeChat(ChatList list, ChatList.Content content, String item) {
        JsonObject root = new JsonObject();
        root.addProperty("id", ChatList.dialogueId(list.id(), item));
        List<ChatList.Dialog> dialogs = ChatList.sortedDialogs(content);
        root.addProperty("page", Math.max(1, dialogs.size()));
        if (list.achievement() != null && !list.achievement().id().isBlank()) {
            root.addProperty("achievement", list.achievement().id());
        }
        JsonArray titles = new JsonArray();
        JsonArray texts = new JsonArray();
        for (ChatList.Dialog d : dialogs) {
            titles.add(stringArray(d.title()));
            texts.add(stringArray(d.text()));
        }
        root.add("title", titles);
        root.add("text", texts);
        return root;
    }

    private JsonObject toListenToMeAchievement(ChatList.Achievement ach) {
        JsonObject root = new JsonObject();
        root.addProperty("id", ach.id());
        root.add("title", stringArray(ach.title()));
        return root;
    }

    private static JsonArray stringArray(List<String> values) {
        JsonArray array = new JsonArray();
        if (values == null || values.isEmpty()) {
            array.add("");
        } else {
            for (String v : values) array.add(v == null ? "" : v);
        }
        return array;
    }

    private void writeJson(Path path, JsonObject root) {
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(root) + System.lineSeparator(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Lucine.LOGGER.error("写入配置失败: {}", path, e);
        }
    }

    /* ---------------- 写操作（命令用） ---------------- */

    /** 创建空对话列表；已存在返回 false。 */
    public boolean createChatList(String id, String title) {
        if (id == null || id.isBlank() || chatLists.containsKey(id)) return false;
        ChatList list = ChatList.create(id, title);
        list.contents().add(new ChatList.Content(new ArrayList<>(), new ArrayList<>()));
        list.sourceFile(ChatList.fileName(id));
        chatLists.put(id, list);
        saveChatList(list);
        markDirty();
        return true;
    }

    public void saveChatList(ChatList list) {
        writeJson(chatListDir().resolve(ChatList.fileName(list.id())),
                JsonParser.parseString(list.toJsonString()).getAsJsonObject());
    }

    /** 给坐标绑定对话列表；同一坐标重复绑定会覆盖。 */
    public void addBinding(int x, int y, int z, String listId) {
        Binding b = new Binding(x, y, z, listId);
        bindings.put(b.key(), b);
        saveBindings();
    }

    /** 删除坐标绑定；listId 为空表示不校验列表 ID 直接删。 */
    public boolean deleteBinding(int x, int y, int z, String listId) {
        Binding existing = bindings.get(Binding.key(x, y, z));
        if (existing == null) return false;
        if (listId != null && !listId.isBlank() && !existing.list().equals(listId)) return false;
        bindings.remove(Binding.key(x, y, z));
        saveBindings();
        return true;
    }

    /** 删除对话列表注册（含其文件与相关坐标绑定）。生成的 Listen to me 文件在下次 ensureGenerated 时清理。 */
    public boolean deleteChatList(String id) {
        ChatList removed = chatLists.remove(id);
        if (removed == null) return false;
        String file = removed.sourceFile() != null ? removed.sourceFile() : ChatList.fileName(id);
        try {
            Files.deleteIfExists(chatListDir().resolve(file));
        } catch (IOException e) {
            Lucine.LOGGER.error("删除对话列表文件失败", e);
        }
        bindings.values().removeIf(b -> b.list().equals(id));
        saveBindings();
        markDirty();
        return true;
    }

    private void saveBindings() {
        JsonObject root = new JsonObject();
        JsonArray array = new JsonArray();
        bindings.values().forEach(b -> array.add(b.toJson()));
        root.add("bindings", array);
        writeJson(bindingsFile(), root);
    }

    /** 上传结果：接收数与被拒绝的文件名。 */
    public record UploadResult(int accepted, List<String> rejected) {
    }

    /** 接收客户端上传的对话列表文件内容（sync 页面）。不合格的文件不落盘。 */
    public UploadResult acceptUploads(List<Map.Entry<String, String>> files) {
        int count = 0;
        List<String> rejected = new ArrayList<>();
        for (Map.Entry<String, String> entry : files) {
            if (storeChatList(entry.getKey(), entry.getValue(), chatListDir()) != null) count++;
            else rejected.add(entry.getKey());
        }
        if (count > 0) load();
        return new UploadResult(count, rejected);
    }

    /** 客户端接收服务端下发的对话列表，写入按服务器区分的副本目录；返回写入数。 */
    public int applyServerChatLists(List<String> names, List<String> contents, String serverKey) {
        Path dir = serverChatListDir(serverKey);
        int count = 0;
        for (int i = 0; i < names.size() && i < contents.size(); i++) {
            if (storeChatList(names.get(i), contents.get(i), dir) != null) count++;
        }
        return count;
    }

    /**
     * 校验后把一份对话列表写入 dir，文件名统一由列表 id 换算（文件内 id 优先于原文件名）。
     * 返回列表 id；文件名不安全或内容不合格时返回 null 并记录原因。
     */
    private String storeChatList(String name, String content, Path dir) {
        if (name == null || !name.endsWith(".json") || name.contains("..")
                || name.contains("/") || name.contains("\\")) return null;
        ChatList list;
        try {
            list = ChatList.parse(content, ChatList.idFromFileName(name));
        } catch (IllegalArgumentException e) {
            Lucine.LOGGER.warn("拒绝不合格的对话列表 {}: {}", name, e.getMessage());
            return null;
        }
        try {
            Path target = dir.resolve(ChatList.fileName(list.id()));
            Files.createDirectories(target.getParent());
            Files.writeString(target, content, StandardCharsets.UTF_8);
            return list.id();
        } catch (IOException e) {
            Lucine.LOGGER.error("保存对话列表失败: {}", name, e);
            return null;
        }
    }

    /** 读取服务端自己的全部 chatlist 文件，供下发客户端。 */
    public List<Map.Entry<String, String>> serverChatListFiles() {
        List<Map.Entry<String, String>> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(chatListDir())) {
            stream.filter(p -> p.toString().endsWith(".json")).sorted().forEach(path -> {
                try {
                    files.add(Map.entry(path.getFileName().toString(),
                            Files.readString(path, StandardCharsets.UTF_8)));
                } catch (IOException e) {
                    Lucine.LOGGER.error("读取待下发对话列表失败: {}", path, e);
                }
            });
        } catch (IOException e) {
            Lucine.LOGGER.error("扫描待下发对话列表失败", e);
        }
        return files;
    }

    public static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b & 0xFF));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-256", e);
        }
    }
}
