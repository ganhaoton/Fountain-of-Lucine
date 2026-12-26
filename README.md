# 露景泉 / Fountain of Lucine

基于 **Listen to me / 听我说** 提供的跨模组 API，为 Minecraft 增加一套「方块坐标 + 掷出物品 → 对话」的触发机制。本模组只负责触发层；对话显示、成就 HUD、移动锁定等行为全部由 Listen to me 提供。

- Minecraft 1.21.1 + NeoForge
- 依赖（可选）：Listen to me / 听我说。未安装时本模组照常加载，触发层静默降级。
- 包名：`com.ganhaoton.lucine`

## 机制

当某个方块坐标被绑定到对话列表 ID，且玩家向该方块掷出对话列表中 `item` 指定的物品时，触发该物品对应的 `Dialog` 对话页；读完对话后可按配置弹出成就。

本模组把每个对话列表里「物品 → 对话页」的组合生成成 Listen to me 1.2.0 格式的对话文件，写进它的 `config/listentome/chat/`（成就写进 `config/listentome/achievement/`），再调用它的显示 API。正文支持一行内多段不同颜色。因此对话 UI 与成就横幅的观感与 Listen to me 完全一致。

触发判定看掉落物的**实际位置**：玩家丢出的物品只要进入绑定方块那一格就触发一次对话，飞行途中经过也算，不要求落地。不受视角偏差影响。没移动过的掉落物（原地丢下、卡住）不触发；进入目标格后按丢出时的玩家反查归属，一次投掷只触发一次。

## 配置同步

服务器是对话列表的权威来源。玩家连入服务器、`/lucine sync` 上传成功、`/lucine reload` 执行后，服务端下发「文件名 → 内容 sha256」清单；客户端比对本地副本，只请求缺失或 sha256 不同的文件，服务端按需回传并按 512 KB 分片。清单缓存在 `config/lucine/server/<服务器IP的SHA-256>.json`。

本地 `config/lucine/chatlist/` 只存放玩家自己的文件，作为上传源；服务端下发的副本写入按服务器区分的 `config/lucine/chatlist_server/<服务器IP的SHA-256>/`，不覆盖本地文件。对话显示不依赖本地文件——触发时服务端把对话内容直接通过网络包发给客户端。

## 命令

| 命令 | 作用 | 权限 |
| --- | --- | --- |
| `/lucine sync` | 打开同步页面：勾选本地对话列表文件上传到服务器；服务器副本可导入到本地修改后再上传。未开放局域网的单人游戏无效，提示「你和你自己同步?这不对吧?」 | 管理员 |
| `/lucine create <对话列表id>` | 创建 ID 为 `<对话列表id>` 的对话列表 | 管理员 |
| `/lucine add <对话列表id> <坐标>` | 使该坐标可触发该对话列表。坐标写法与 `fill` 一致：三个整数 `x y z`，也支持 `~ ~ ~` 等相对坐标，Tab 可补全 | 管理员 |
| `/lucine del <对话列表id> <坐标>` | 清除该坐标的触发绑定，坐标写法同上 | 管理员 |
| `/lucine clean <对话列表id>` | 删除该对话列表的注册及绑定，并清理它生成在 Listen to me 目录里的对话文件 | 管理员 |
| `/lucine debug <对话列表id> <物品命名空间>` | 向执行者展示掷出该物品后的触发效果，无需实际投掷。只能由玩家执行 | 管理员 |
| `/lucine reload` | 重载本模组数据；同时向所有在线玩家重新下发全部对话列表文件 | 所有人 |

「管理员」指具有 OP/管理员权限（permission level 2）的玩家。没有管理员权限的玩家上传时，服务器只在聊天栏提示「你没有权限上传对话列表」，不会断开连接。`<物品命名空间>` 使用物品 ID，例如 `minecraft:apple`，Tab 会从已配置的物品中补全。坐标参数支持 `~ ~ ~`、`~1 ~ ~-2` 等相对写法，行为与 `fill` 一致。

## 数据文件

全部位于 `config/lucine/` 下（旧版散落在 `config/` 根目录的文件会在首次加载时自动复制进新目录，不删旧文件）：

```text
config/lucine/
├── chatlist/
│   └── <对话ID>.json
├── chatlist_server/
│   └── <服务器IP的SHA-256>/
│       └── <对话ID>.json
├── server/
│   └── <服务器IP的SHA-256>.json
├── bindings.json
└── lucine_achievements.json
```

- `chatlist/<对话ID>.json`：对话列表本体。服务器上是权威数据；客户端上是玩家自己的文件，用于上传。
- `chatlist_server/<服务器IP的SHA-256>/<对话ID>.json`：客户端保存的服务器副本，按 sha256 比对后更新。
- `server/<服务器IP的SHA-256>.json`：服务端下发的清单，`{"chatlist":{"<文件名>":"<sha256>"}}`，用于校验按需下发的文件内容。
- `bindings.json`：坐标绑定表，`{"bindings":[{"x":..,"y":..,"z":..,"list":"..."}]}`。
- `lucine_achievements.json`：本模组自动创建过的成就 ID 清单，`{"owned":["..."]}`，用于清理不再使用的成就文件。

### 生成文件的清理

本模组只在数据变更（重载、创建、删除、上传）后重新生成 Listen to me 的对话与成就文件；正常投掷触发时不读写磁盘。

- 对话：`config/listentome/chat/` 中 ID 以 `lucine:` 开头、但已没有对应数据的文件会被删除（列表被 `clean`、物品被移除或改名后遗留的文件）。其他模组或 Listen to me 自己的对话不会被触碰。
- 成就：`config/listentome/achievement/` 中已存在的成就不会被覆盖。由本模组自动创建、且已没有任何列表引用的成就会被删除；清单建立之前生成的旧成就文件无法判断归属，需要手动清理。

### 上传校验

上传（以及服务端下发）的对话列表必须满足：根节点是 JSON 对象，`Content` 是数组，每项的 `item` 是字符串数组（元素不能为空字符串）、`Dialog` 是数组。不合格的文件不会写入，上传者会在聊天栏看到被拒绝的文件名。文件统一按列表 `id` 换算的文件名保存（JSON 内的 `id` 字段优先于原文件名）。

### 对话列表格式

```json
{
  "ver": "1.0.0",
  "title": "示例对话列表",
  "Content": [
    {
      "item": ["minecraft:apple", "minecraft:golden_apple"],
      "Dialog": [
        { "page": 1, "title": ["system", "#E6C875"], "text": [{"text": "你掷出了", "color": "#FFFFFF"}, {"text": "苹果", "color": "#FF5555"}, {"text": "。", "color": "#FFFFFF"}] },
        { "page": 2, "title": ["system", "#E6C875"], "text": ["露景泉回应了你。", "#FFFFFF"] }
      ]
    },
    {
      "item": ["minecraft:bread"],
      "Dialog": [
        { "page": 1, "title": ["$playername$", "#E6C875"], "text": ["这啥玩意？", "#FFFFFF"] }
      ]
    }
  ],
  "achievement": {
    "id": "listentome:debug",
    "title": ["hello world", "#000000"]
  }
}
```

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `ver` | string | 否 | 列表文件版本，建议 `X.X.X` |
| `title` | string | 否 | 列表简要描述 |
| `Content` | array | 是 | 内容项列表，每项把一组触发物品与一组对话页关联 |
| `Content[].item` | string[] | 是 | 触发该组对话的物品 ID，可填多个 |
| `Content[].Dialog` | object[] | 是 | 该组物品对应的对话页 |
| `Dialog[].page` | number | 是 | 页码，显示时按升序排列 |
| `Dialog[].title` | `[string, string?]` | 是 | `[讲述者, RGB颜色]`，颜色省略默认金黄 |
| `Dialog[].text` | `[string, string?]` 或 `object[]` | 是 | 单段 `[对话内容, RGB颜色]`；一行内多段不同颜色写 `[{"text":"...","color":"#RRGGBB"}, ...]`，兼容旧写法 |
| `achievement` | object | 否 | 读完对话后弹出的成就，省略则不弹 |
| `achievement.id` | string | 是 | 成就 ID，示例复用 `listentome:debug` |
| `achievement.title` | `[string, string?]` | 是 | `[成就大标题, RGB颜色]`，颜色省略默认黑色 |

补充说明：

- 颜色可填 `#RRGGBB`、`RRGGBB` 或十进制 ARGB。正文对象段每段独立着色，单段与旧写法等价；`$playername$` 在每段文本中都会被替换为当前账号名。
- 成就横幅底色为深黑，渲染时纯黑会自动改为白色，避免文字不可见。
- `Content`、`Dialog` 字段名大小写敏感，请保持原样。
- 同一物品不建议在多个 `Content` 项中重复出现；匹配时取第一项。
- `achievement` 已存在时不覆盖（例如 `listentome:debug`），避免与 Listen to me 或其他模组的成就冲突。

### ID 与文件名规则

- ID 不带命名空间时自动补 `listentome:`。
- Windows 文件名不允许 `:`，因此 `listentome:debug` 落盘为 `listentome__debug.json`；JSON 内写入 `id` 字段保真，读取时优先采用。ID 中的 `/` 转义为 `$$`。
- 生成的 Listen to me 对话 ID 形如 `lucine:<列表短ID>_<物品ID>`，其中列表 ID 的默认命名空间 `listentome:` 会被去掉。例如列表 `listentome:0` 配物品 `minecraft:stick` → `lucine:0_minecraft:stick`（落盘为 `lucine__0_minecraft__stick.json`）。非默认命名空间（如 `foo:bar`）原样保留。

## 调试

```
/lucine debug <对话列表id> <物品命名空间>
```

例如 `/lucine debug example:lucine_list minecraft:apple`，可向执行者展示「掷出该物品后触发该对话列表」的效果，便于在不实际投掷物品的情况下检查对话页与成就配置。

## 构建

JDK 21：

```bash
./gradlew build
```

产物在 `build/libs/`。
