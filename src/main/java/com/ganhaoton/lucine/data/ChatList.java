package com.ganhaoton.lucine.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 一个对话列表：config/lucine/chatlist/&lt;对话列表ID&gt;.json 的内容。 */
public final class ChatList {
    /** 与 Listen to me 一致：不带命名空间的 ID 补 listentome: */
    public static final String DEFAULT_NAMESPACE = "listentome";

    /** 与 Listen to me TextEntry 的默认颜色保持一致。 */
    public static final String DEFAULT_TITLE_COLOR = "#E6C875";
    public static final String DEFAULT_TEXT_COLOR = "#FFFFFF";
    public static final String DEFAULT_ACHIEVEMENT_TITLE_COLOR = "#000000";

    private final String id;
    private String ver = "1.0.0";
    private String title = "";
    private final List<Content> contents = new ArrayList<>();
    private Achievement achievement;
    /** 该列表是从哪个文件读来的（仅文件名）；删除时按它删，避免文件内 id 与文件名不一致时删不到。 */
    private String sourceFile;

    /** 一段正文：文本 + 颜色（颜色可为 null，生成时走前置默认色）。 */
    public record Segment(String text, String color) {
    }

    /** 一组触发物品 + 对应的对话页。 */
    public record Content(List<String> items, List<Dialog> dialogs) {
    }

    /**
     * 一页对话：page 页码，title 为 [讲述者, 颜色?]，
     * text 为正文段落列表：单段可写 ["文本", "颜色?"]，多段写 [{"text":"...","color":"#..."}, ...]。
     */
    public record Dialog(int page, List<String> title, List<Segment> text) {
    }

    /** 读完对话后弹出的成就：id + [大标题, 颜色?]。 */
    public record Achievement(String id, List<String> title) {
    }

    public ChatList(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public String ver() {
        return ver;
    }

    public void ver(String ver) {
        this.ver = ver == null ? "1.0.0" : ver;
    }

    public String title() {
        return title;
    }

    public void title(String title) {
        this.title = title == null ? "" : title;
    }

    public List<Content> contents() {
        return contents;
    }

    public Achievement achievement() {
        return achievement;
    }

    public void achievement(Achievement achievement) {
        this.achievement = achievement;
    }

    public String sourceFile() {
        return sourceFile;
    }

    public void sourceFile(String sourceFile) {
        this.sourceFile = sourceFile;
    }

    /**
     * 校验并解析一份对话列表 JSON；文件内的 id 字段优先，否则用 fallbackId。
     * 结构不合格时抛出 IllegalArgumentException，消息为具体的中文原因。
     * 只校验类型与必需字段，不要求 item/Dialog 非空（新建的空列表也要能上传）。
     */
    public static ChatList parse(String json, String fallbackId) {
        JsonElement rootEl;
        try {
            rootEl = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("不是合法的 JSON");
        }
        if (!rootEl.isJsonObject()) throw new IllegalArgumentException("根节点必须是 JSON 对象");
        JsonObject root = rootEl.getAsJsonObject();
        JsonElement contentEl = root.get("Content");
        if (contentEl == null || !contentEl.isJsonArray()) {
            throw new IllegalArgumentException("缺少 Content 数组");
        }
        int index = 0;
        for (JsonElement el : contentEl.getAsJsonArray()) {
            String where = "Content[" + index++ + "]";
            if (!el.isJsonObject()) throw new IllegalArgumentException(where + " 必须是对象");
            JsonObject co = el.getAsJsonObject();
            JsonElement itemEl = co.get("item");
            if (itemEl == null || !itemEl.isJsonArray()) {
                throw new IllegalArgumentException(where + " 的 item 必须是数组");
            }
            for (JsonElement s : itemEl.getAsJsonArray()) {
                if (!s.isJsonPrimitive() || s.getAsString().isBlank()) {
                    throw new IllegalArgumentException(where + " 的 item 只能是非空字符串");
                }
            }
            JsonElement dialogEl = co.get("Dialog");
            if (dialogEl != null && !dialogEl.isJsonArray()) {
                throw new IllegalArgumentException(where + " 的 Dialog 必须是数组");
            }
            if (dialogEl != null) {
                int dIndex = 0;
                for (JsonElement de : dialogEl.getAsJsonArray()) {
                    String dWhere = where + ".Dialog[" + dIndex++ + "]";
                    if (!de.isJsonObject()) throw new IllegalArgumentException(dWhere + " 必须是对象");
                    JsonElement textEl = de.getAsJsonObject().get("text");
                    if (textEl != null && !textEl.isJsonPrimitive() && !textEl.isJsonArray()) {
                        throw new IllegalArgumentException(dWhere + " 的 text 必须是字符串或数组");
                    }
                    if (textEl != null && textEl.isJsonArray()) {
                        for (JsonElement seg : textEl.getAsJsonArray()) {
                            if (seg.isJsonObject()) {
                                JsonObject so = seg.getAsJsonObject();
                                if (!so.has("text") || !so.get("text").isJsonPrimitive()) {
                                    throw new IllegalArgumentException(dWhere + " 的对象段缺少 text 字符串");
                                }
                            } else if (!seg.isJsonPrimitive()) {
                                throw new IllegalArgumentException(dWhere + " 的 text 段必须是字符串或对象");
                            }
                        }
                    }
                }
            }
        }
        String id = root.has("id") && root.get("id").isJsonPrimitive() && !root.get("id").getAsString().isBlank()
                ? root.get("id").getAsString() : fallbackId;
        if (id == null || id.isBlank()) throw new IllegalArgumentException("缺少对话列表 id");
        // 与命令、绑定保持一致：不带命名空间的 ID 补 listentome:，否则按命令里的 ID 查不到它
        return fromJson(normalizeId(id), json);
    }

    /** 按物品 ID 找匹配的内容项；同一物品出现在多项时取第一项。 */
    public Content findContent(String itemId) {
        if (itemId == null) return null;
        for (Content c : contents) {
            if (c.items().contains(itemId)) return c;
        }
        return null;
    }

    /** 把内容项的对话页按 page 升序返回。 */
    public static List<Dialog> sortedDialogs(Content content) {
        List<Dialog> copy = new ArrayList<>(content.dialogs());
        copy.sort(Comparator.comparingInt(Dialog::page));
        return copy;
    }

    /** ID 不带命名空间时补 listentome: */
    public static String normalizeId(String raw) {
        if (raw == null || raw.isBlank()) return DEFAULT_NAMESPACE + ":unnamed";
        return raw.contains(":") ? raw : DEFAULT_NAMESPACE + ":" + raw;
    }

    /** Windows 文件名不允许 ':' 与 '/'，与 Listen to me 的 DataManager.fileName 保持一致。 */
    public static String fileName(String id) {
        return id.replace(":", "__").replace("/", "$$") + ".json";
    }

    /** 从文件名反推 ID；JSON 内带 id 字段时优先用字段值。 */
    public static String idFromFileName(String fileName) {
        String base = fileName.endsWith(".json")
                ? fileName.substring(0, fileName.length() - 5) : fileName;
        return base.replace("$$", "/").replace("__", ":");
    }

    /**
     * 生成供 Listen to me 使用的对话 ID：lucine:&lt;列表短ID&gt;_&lt;物品ID&gt;。
     * 列表 ID 的默认命名空间 {@code listentome:} 会被剥掉，避免生成的 ID 里出现 listentome。
     * 例如 listId=listentome:0、item=minecraft:stick → lucine:0_minecraft:stick。
     * 非默认命名空间（如 foo:bar）原样保留，防止跨命名空间撞 ID。
     */
    public static String dialogueId(String listId, String itemId) {
        String base = listId == null ? "unnamed" : listId;
        String prefix = DEFAULT_NAMESPACE + ":";
        if (base.startsWith(prefix)) base = base.substring(prefix.length());
        return "lucine:" + base + "_" + itemId;
    }

    public static ChatList create(String id, String title) {
        ChatList list = new ChatList(id);
        list.title(title == null || title.isBlank() ? id : title);
        return list;
    }

    public static ChatList fromJson(String id, String json) {
        ChatList list = new ChatList(id);
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (root.has("ver") && root.get("ver").isJsonPrimitive()) {
            list.ver(root.get("ver").getAsString());
        }
        if (root.has("title") && root.get("title").isJsonPrimitive()) {
            list.title(root.get("title").getAsString());
        }
        JsonElement contentEl = root.get("Content");
        if (contentEl != null && contentEl.isJsonArray()) {
            for (JsonElement el : contentEl.getAsJsonArray()) {
                if (!el.isJsonObject()) continue;
                JsonObject co = el.getAsJsonObject();
                List<String> items = strings(co.get("item"));
                List<Dialog> dialogs = new ArrayList<>();
                JsonElement dEl = co.get("Dialog");
                if (dEl != null && dEl.isJsonArray()) {
                    for (JsonElement de : dEl.getAsJsonArray()) {
                        if (!de.isJsonObject()) continue;
                        JsonObject d = de.getAsJsonObject();
                        int page = d.has("page") && d.get("page").isJsonPrimitive()
                                ? d.get("page").getAsInt() : 0;
                        dialogs.add(new Dialog(page, strings(d.get("title")), segments(d.get("text"))));
                    }
                }
                list.contents.add(new Content(items, dialogs));
            }
        }
        JsonElement achEl = root.get("achievement");
        if (achEl != null && achEl.isJsonObject()) {
            JsonObject ao = achEl.getAsJsonObject();
            String achId = ao.has("id") && ao.get("id").isJsonPrimitive()
                    ? normalizeId(ao.get("id").getAsString()) : null;
            if (achId != null) {
                list.achievement = new Achievement(achId, strings(ao.get("title")));
            }
        }
        return list;
    }

    private static List<String> strings(JsonElement el) {
        List<String> result = new ArrayList<>();
        if (el == null || el.isJsonNull()) return result;
        if (el.isJsonPrimitive()) {
            result.add(el.getAsString());
        } else if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) {
                result.add(e.isJsonNull() ? "" : e.getAsString());
            }
        }
        return result;
    }

    /** 解析正文：对象段数组 → 多段；其余按旧 ["文本","颜色?"] / 纯字符串处理。 */
    private static List<Segment> segments(JsonElement el) {
        List<Segment> result = new ArrayList<>();
        if (el == null || el.isJsonNull()) return result;
        if (el.isJsonPrimitive()) {
            result.add(new Segment(el.getAsString(), null));
            return result;
        }
        if (!el.isJsonArray()) return result;
        JsonArray array = el.getAsJsonArray();
        if (!array.isEmpty() && array.get(0).isJsonObject()) {
            for (JsonElement seg : array) {
                if (!seg.isJsonObject()) continue;
                JsonObject so = seg.getAsJsonObject();
                String text = so.has("text") && !so.get("text").isJsonNull()
                        ? so.get("text").getAsString() : "";
                String color = so.has("color") && so.get("color").isJsonPrimitive()
                        ? so.get("color").getAsString() : null;
                result.add(new Segment(text, color));
            }
            return result;
        }
        String text = array.size() > 0 && !array.get(0).isJsonNull()
                ? array.get(0).getAsString() : "";
        String color = array.size() > 1 && array.get(1).isJsonPrimitive()
                ? array.get(1).getAsString() : null;
        result.add(new Segment(text, color));
        return result;
    }

    /** 源列表序列化：单段沿用 ["文本","#颜色"]，多段写对象段数组。 */
    public String toJsonString() {
        JsonObject root = new JsonObject();
        root.addProperty("ver", ver);
        root.addProperty("title", title);
        JsonArray contentArray = new JsonArray();
        for (Content c : contents) {
            JsonObject co = new JsonObject();
            co.add("item", arrayOf(c.items()));
            JsonArray dialogs = new JsonArray();
            for (Dialog d : c.dialogs()) {
                JsonObject dJson = new JsonObject();
                dJson.addProperty("page", d.page());
                dJson.add("title", arrayOf(d.title()));
                dJson.add("text", segmentsJson(d.text(), DEFAULT_TEXT_COLOR));
                dialogs.add(dJson);
            }
            co.add("Dialog", dialogs);
            contentArray.add(co);
        }
        root.add("Content", contentArray);
        if (achievement != null) {
            JsonObject ao = new JsonObject();
            ao.addProperty("id", achievement.id());
            ao.add("title", arrayOf(achievement.title()));
            root.add("achievement", ao);
        }
        return GSON.toJson(root);
    }

    private static JsonArray arrayOf(List<String> values) {
        JsonArray array = new JsonArray();
        for (String v : values) array.add(v == null ? "" : v);
        return array;
    }

    /** 生成给 Listen to me 的一页正文：单段 → ["文本","#颜色"]，多段 → 对象段数组。 */
    public static JsonArray segmentsJson(List<Segment> segments, String defaultColor) {
        JsonArray array = new JsonArray();
        if (segments == null || segments.isEmpty()) {
            array.add("");
            array.add(colorHex(defaultColor, defaultColor));
            return array;
        }
        if (segments.size() == 1) {
            Segment s = segments.get(0);
            array.add(s.text() == null ? "" : s.text());
            array.add(colorHex(s.color(), defaultColor));
            return array;
        }
        for (Segment s : segments) {
            JsonObject o = new JsonObject();
            o.addProperty("text", s.text() == null ? "" : s.text());
            o.addProperty("color", colorHex(s.color(), defaultColor));
            array.add(o);
        }
        return array;
    }

    /** 与 Listen to me TextEntry.parseColor 一致：#RRGGBB / RRGGBB / 十进制 ARGB / 8 位 ARGB。 */
    public static int parseColor(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        String s = raw.trim();
        try {
            if (s.startsWith("#")) {
                return 0xFF000000 | (Integer.parseUnsignedInt(s.substring(1), 16) & 0xFFFFFF);
            }
            if (s.length() == 8 && s.matches("[0-9a-fA-F]{8}")) {
                return (int) Long.parseLong(s, 16);
            }
            return 0xFF000000 | (Integer.parseUnsignedInt(s) & 0xFFFFFF);
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    /** 把任意可解析颜色归一为 Listen to me 使用的 "#RRGGBB" 大写形式。 */
    public static String colorHex(String raw, String fallback) {
        int fallbackArgb = parseColor(fallback, 0xFFFFFFFF);
        return String.format("#%06X", parseColor(raw, fallbackArgb) & 0xFFFFFF);
    }

    private static final com.google.gson.Gson GSON = new com.google.gson.GsonBuilder()
            .setPrettyPrinting().disableHtmlEscaping().create();

    /** 读文件时用：从磁盘 JSON 读取并保留原始 id 字段（若存在）。 */
    public static ChatList fromDisk(String fallbackId, java.nio.file.Path path) throws java.io.IOException {
        String json = java.nio.file.Files.readString(path, StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        String id = root.has("id") && root.get("id").isJsonPrimitive()
                ? root.get("id").getAsString() : fallbackId;
        ChatList list = fromJson(normalizeId(id), json);
        list.sourceFile = path.getFileName().toString();
        return list;
    }
}
