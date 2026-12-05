# 鞘翅飞行拖尾特效 (Elytra Trail)

一个 Minecraft 1.20.1 Forge 模组：滑翔时在身后绘制连续光带、翼尖双线、星尘、水珠和身姿残影，支持 8 种拖尾样式、染料改色和游戏内配置界面。

Minecraft 1.20.1 · Forge 47.4.0 · Java 17 · 客户端与服务端

**[English](#english) | [简体中文](#简体中文)**

## 怎么玩

1. 把模组 jar 放进客户端和服务器的 `mods` 文件夹。
2. 穿上鞘翅开始滑翔，达到配置的速度后会出现拖尾。
3. 手持任意染料对空气点右键，就能把自己的拖尾改成该染料颜色；染料不会被消耗。
4. 周围安装了本模组的玩家会看到你的颜色、拖尾、星尘、水珠和残影。
5. 游戏内按 `K` 打开配置界面（按键可在「按键绑定」里修改）：左侧切换 视觉 / 残影 / 音效 / 性能 / 触发条件 分类，所有改动立即生效并自动写回配置文件；联机到服务器时「触发条件」页为只读（由服务器决定）。

## 默认效果

- 滑翔速度超过 0.6 格/秒后显示拖尾。
- 同时显示流线飘带和翼尖双线；拖尾样式可选 尘埃（跟随染料颜色）、彩虹、烈焰、灵魂之火、星辉、附魔、电光、樱花。
- 星尘密度为 0.05。
- 雨天会出现更多气泡水珠。
- 每 0.5 秒在身后 2 格处留下一个当时姿态的半透明身姿残影，带着盔甲、鞘翅和手持物，1.5 秒内淡出。
- 高速时播放随速度变化的风声，烟花推进开始时播放轰鸣。
- 每个客户端每刻最多生成 200 个本模组粒子；低帧率或游戏粒子设置降低时自动减半。

## 安装

1. 安装 [Minecraft Forge 1.20.1-47.4.0](https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html)。
2. 从 [Releases](https://github.com/Z80Z99/z80z-elytra-trail/releases) 下载最新的 `z80z-elytra-trail-<版本>.jar`。
3. 放入客户端和服务端的 `mods` 文件夹。

模组没有第三方前置。仅客户端安装也能看到自己的拖尾，但其他玩家需要同样安装才能看到你的效果。

## 配置

首次启动后，Forge 会生成两个配置文件：

- 单人世界存档或服务器世界里的 `serverconfig/elytra_trails-server.toml`：服务器统一的生成条件，可选 `GLIDE`、`HIGH_SPEED`、`ROCKET_ONLY`、`CUSTOM`。
- 游戏目录 `config/elytra_trails-client.toml`：每位玩家自己的外形、星尘、水珠、残影、音效和性能选项。

`CUSTOM` 模式可以单独设置速度门槛，并选择是否必须在烟花推进期间才显示。

残影的选项在界面「残影」页和 `elytra_trails-client.toml` 的 `[afterimage]` 段：

- **残影间隔 / 残影后移 / 残影存留**：默认每 0.5 秒留下一个，沿玩家朝向后移 2 格，每个在 1.5 秒内淡出（可调 0.05–2 秒 / 0–6 格 / 0.5–5 秒）。后移可减少残影和玩家模型重叠引起的闪烁；每位玩家同时最多显示 32 个残影，间隔很短时会相应缩短存留时间。
- **仅烟花推进时生成**：只在烟花助推期间留下新残影，已有的照常淡出。
- **残影高度**（33%–100%）：从脚向上渲染，顶部渐变消失；33% 时只显示到腿，100% 为完整身体。
- **单色残影 / 残影颜色 / 单色细节**：残影只用一种颜色绘制，颜色可点击色块打开调色盘随意选取（含预设色）；画风可选「纯色剪影」（只保留受光明暗）或「保留明暗细节」（带上皮肤、装备花纹的深浅）。
- **自己的残影 / 他人的残影**：分别控制是否显示自己和其他玩家留下的残影。残影不做网络同步，完全由本机渲染——你只会在本机看到，别人看到什么取决于他们自己的设置。
- **显示盔甲 / 显示鞘翅 / 显示手持物**：残影佩戴玩家当前的装备；使用自定义渲染器的物品（旗帜、盾牌、TACZ 枪械等）不会出现在残影上。隐身状态的玩家不留残影。

## 从源码构建

需要 JDK 17，项目自带 Gradle Wrapper：

```bash
./gradlew build
```

产物位于 `build/libs/z80z-elytra-trail-<版本>.jar`。开发调试：`./gradlew runClient`。

## 许可证

MIT，详见 [LICENSE](LICENSE)。

## English

A Minecraft 1.20.1 Forge mod (Java 17, client & server) that draws continuous light ribbons, wingtip streams, stardust, water droplets and afterimages of your pose behind you while gliding with an elytra — 8 trail styles, dye recoloring and an in-game config screen.

### How to play

1. Put the jar in the client's and the server's `mods` folders.
2. Wear an elytra and glide — the trail appears once you reach the configured speed.
3. Right-click into the air with any dye to recolor your trail; the dye isn't consumed.
4. Nearby players with the mod installed see your color, trail, stardust, droplets and afterimages.
5. Press `K` in game to open the config (rebindable): Visual / Afterimages / Audio / Performance / Trigger categories, changes apply instantly and save automatically. The Trigger page is read-only on servers (the server decides).

### Default behavior

- Trail shows above 0.6 blocks/second glide speed
- Streamline ribbon + wingtip lines together; styles: Dust (follows dye color), Rainbow, Flame, Soul Fire, Starlight, Enchanted, Electric, Cherry Blossom
- Stardust density 0.05; more bubbles in rain; a translucent afterimage of your pose every 0.5s, 2 blocks behind you, wearing armor, elytra and held items, fading out within 1.5s
- Wind sound scales with speed; a roar when firework boost starts
- At most 200 mod particles per client per tick; auto-halved at low FPS or reduced particle settings

### Install

1. Install [Minecraft Forge 1.20.1-47.4.0](https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html).
2. Download the latest `z80z-elytra-trail-<version>.jar` from [Releases](https://github.com/Z80Z99/z80z-elytra-trail/releases).
3. Put it in the `mods` folder on client and server.

No third-party dependencies. Client-only install still shows your own trail, but other players need the mod to see your effects.

### Config

Two files after first launch:
- `serverconfig/elytra_trails-server.toml` (per world) — server-wide trigger mode: `GLIDE`, `HIGH_SPEED`, `ROCKET_ONLY`, `CUSTOM`
- `config/elytra_trails-client.toml` — your own visuals, stardust, droplets, afterimages, audio and performance options

`CUSTOM` sets its own speed threshold and can require firework boosting.

Afterimage options live on the Afterimages page and in the `[afterimage]` section of `elytra_trails-client.toml`:

- **Interval / back offset / lifetime**: one every 0.5s by default, shifted 2 blocks behind the player along their facing, each fading out in 1.5s (adjustable 0.05–2s / 0–6 blocks / 0.5–5s). The offset reduces flicker from overlapping models. At most 32 afterimages are shown per player; with very short intervals the lifetime shrinks accordingly.
- **Firework boosts only**: leave new afterimages only while a firework boost is active; existing ones still fade out normally.
- **Height** (33%–100%): drawn from the feet upwards with a gradient at the top; 33% shows the legs only, 100% the whole body
- **Monochrome afterimages / color / detail**: draw afterimages in a single color instead of their real textures. Click the color chip to open a full color picker (with presets); choose **Silhouette** (flat color, light and shade only) or **Shaded detail** (also keeps the light and dark pattern of the skin and gear).
- **Own / other players' afterimages**: whether to show the afterimages you leave and those left by other players. Afterimages are rendered entirely on your side and never synced — you only ever see your own settings, and other players see theirs
- **Armor / elytra / held items**: afterimages wear what the player currently has equipped; items with custom renderers (banners, shields, TACZ guns…) don't appear on them. Invisible players leave none.

### License

MIT, see [LICENSE](LICENSE).
