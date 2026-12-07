# 鞘翅飞行拖尾特效 (Elytra Trail)

一个 Minecraft 1.20.1 Forge 模组：滑翔时绘制光带、星尘、水珠和身姿残影，支持四种拖尾造型、七种拖尾位置和游戏内调色盘。

Minecraft 1.20.1 · Forge 47.4.0 · Java 17 · 客户端与服务端

**[English](#english) | [简体中文](#简体中文)**

## 怎么玩

1. 把模组 jar 放进客户端和服务器的 `mods` 文件夹。
2. 穿上鞘翅开始滑翔，达到配置的速度后会出现拖尾。
3. 手持任意染料对空气点右键，就能把自己的拖尾改成该染料颜色；染料不会被消耗。
4. 周围安装了本模组的玩家会看到你的颜色、拖尾、星尘、水珠和残影。
5. 游戏内按 `K` 打开配置界面（可在「按键绑定」里修改），左侧切换视觉 / 残影 / 音效 / 性能 / 触发条件。大多数设置会立即生效并保存，渐变编辑则需点「确定」。联机时「触发条件」由服务器决定，本机只读。

## 默认效果

- 滑翔速度超过 0.6 格/秒后显示拖尾。
- 默认同时显示从背部发出的极光丝带和贴合原版鞘翅的翼尖双线。动势光带会随飞速逐渐变亮、展开，停飞后淡出。
- 星尘密度为 0.05。
- 雨天会出现更多气泡水珠。
- 每 0.5 秒在身后 2 格处留下一个当时姿态的半透明身姿残影，带着盔甲、鞘翅和手持物，1.5 秒内淡出。
- 滑翔风声连续播放，低速轻、高速更饱满，停飞时淡出。烟花推进开始时照常播放独立的轰鸣。
- 每个客户端每刻最多生成 200 个本模组粒子；低帧率或游戏粒子设置降低时自动减半。

## 安装

1. 安装 [Minecraft Forge 1.20.1-47.4.0](https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html)。
2. 从 [Releases](https://github.com/Z80Z99/z80z-elytra-trail/releases) 下载最新的 `z80z-elytra-trail-<版本>.jar`。
3. 放入客户端和服务端的 `mods` 文件夹。

模组没有必须安装的第三方前置。单人游戏只需本机安装；联机时服务器和客户端都要安装。安装 Do a Barrel Roll 后，拖尾挂点会跟随鞘翅模型滚转，已验证其 Forge 3.5.6 版。

## 配置

首次启动后，Forge 会生成两个配置文件：

- 单人世界存档或服务器世界里的 `serverconfig/elytra_trails-server.toml`：服务器统一的生成条件，可选 `GLIDE`、`HIGH_SPEED`、`ROCKET_ONLY`、`CUSTOM`。
- 游戏目录 `config/elytra_trails-client.toml`：每位玩家自己的外形、星尘、水珠、残影、音效和性能选项。

`CUSTOM` 模式可以单独设置速度门槛，并选择是否必须在烟花推进期间才显示。

「视觉」页可以独立选择拖尾的**造型、位置和颜色**：

- **样式**：极光丝带（扩展后渐收的亮芯）、离子脉冲（真正分离的短节）、星屑余辉（细丝与沿尾段散开的光屑）、动势光带（随速度增强的短尖尾）。换样式不改选色。
- **位置**：背部、翼尖、背部＋翼尖、翼根、翼中、腰侧、全翼面。全翼面从每侧翼根到翼尖扫出半透明尾迹，左右不跨中缝。翼片挂点只适配原版鞘翅网格。
- **拖尾颜色**：颜色方案可选染料、单色或渐变。渐变沿拖尾从头到尾插值，可编辑首尾和最多三个中间色标；点「确定」才保存。联机同步默认关闭。开启后，支持渐变的服务端同步整条配色；只支持单色同步的旧服回退成头色，完全不支持同步时仅本机显示。关掉同步或退出会撤销会话覆盖，不改染料存档。样式和位置仍是各客户端的设置。
- **拖尾长度 / 不透明度 / 亮度**：分别可调 25–200%、0–100%、0–200%，默认均为 100%。长度按样式缩放；改长后随飞行逐渐积累。不透明度控制透出背景的程度，亮度控制发光色，不改调色盘选色。不透明度或亮度为 0% 时不画光带，星尘和水珠仍由各自的开关控制。窄线和全翼面均生效。

残影的选项在界面「残影」页和 `elytra_trails-client.toml` 的 `[afterimage]` 段：

- **残影间隔 / 残影后移 / 残影存留**：默认每 0.5 秒留下一个，沿玩家朝向后移 2 格，每个在 1.5 秒内淡出（可调 0.05–2 秒 / 0–6 格 / 0.5–5 秒）。后移可减少残影和玩家模型重叠引起的闪烁；每位玩家同时最多显示 32 个残影，间隔很短时会相应缩短存留时间。
- **仅烟花推进时生成**：只在烟花助推期间留下新残影，已有的照常淡出。
- **残影高度**（33%–100%）：从脚向上渲染，顶部渐变消失；33% 时只显示到腿，100% 为完整身体。
- **单色残影 / 残影颜色 / 单色细节**：残影只用一种颜色绘制，颜色可点击色块打开调色盘随意选取（含预设色）；画风可选「纯色剪影」（只保留受光明暗）或「保留明暗细节」（带上皮肤、装备花纹的深浅）。
- **自己的残影 / 他人的残影**：分别控制是否显示自己和其他玩家留下的残影。残影不做网络同步，完全由本机渲染——你只会在本机看到，别人看到什么取决于他们自己的设置。
- **显示盔甲 / 显示鞘翅 / 显示手持物**：残影佩戴玩家当前的装备；使用自定义渲染器的物品（旗帜、盾牌、TACZ 枪械等）不会出现在残影上。隐身状态的玩家不留残影。

「音效」页对应客户端配置的 `[audio]`：

- **滑翔风声**（`windSound`）：自己的风声按实际滑翔速度渐入、渐出，不受服务端拖尾触发条件限制。附近已同步的其他玩家有较轻的定位风声。关闭后恢复原版自玩家鞘翅风声。
- **风声音量**（`windVolume`）：0–100%，默认 100%；只调本模组的风声，仍受游戏的主音量和玩家音量控制。烟花轰鸣有自己的开关（`rocketSound`）。

## 从源码构建

需要 JDK 17，项目自带 Gradle Wrapper：

```bash
./gradlew build
```

产物位于 `build/libs/z80z-elytra-trail-<版本>.jar`。开发调试：`./gradlew runClient`。

## 许可证

MIT，详见 [LICENSE](LICENSE)。

## English

A Minecraft 1.20.1 Forge mod (Java 17, client & server) with glowing elytra trails, stardust, water droplets, flight audio, and pose afterimages. Choose from four trail styles and seven attachment layouts, and customize the color in game.

### How to play

1. Put the jar in the client's and the server's `mods` folders.
2. Wear an elytra and glide — the trail appears once you reach the configured speed.
3. Right-click into the air with any dye to recolor your trail; the dye isn't consumed.
4. Nearby players with the mod installed see your color, trail, stardust, droplets and afterimages.
5. Press `K` to open config (rebindable): Visuals / Afterimages / Audio / Performance / Trigger. Most settings apply and save immediately; gradient edits are saved on Apply. The Trigger page is read-only on servers (the server decides).

### Default behavior

- Trail shows above 0.6 blocks/second glide speed
- A ribbon from the back and two streams attached to the vanilla elytra wingtips. Momentum Trail strengthens as you speed up and fades after you stop gliding.
- Stardust density 0.05; more bubbles in rain; a translucent afterimage of your pose every 0.5s, 2 blocks behind you, wearing armor, elytra and held items, fading out within 1.5s
- Continuous glide wind gets stronger with speed and fades when you stop. The separate firework blast still plays when a boost begins.
- At most 200 mod particles per client per tick; auto-halved at low FPS or reduced particle settings

### Install

1. Install [Minecraft Forge 1.20.1-47.4.0](https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html).
2. Download the latest `z80z-elytra-trail-<version>.jar` from [Releases](https://github.com/Z80Z99/z80z-elytra-trail/releases).
3. Put it in the `mods` folder on client and server.

No required third-party mods. For single-player, install locally; for multiplayer, install on both server and clients. With Do a Barrel Roll installed, trail anchors follow the elytra model during rolls (tested with its Forge 3.5.6 release).

### Config

Two files after first launch:
- `serverconfig/elytra_trails-server.toml` (per world) — server-wide trigger mode: `GLIDE`, `HIGH_SPEED`, `ROCKET_ONLY`, `CUSTOM`
- `config/elytra_trails-client.toml` — your own visuals, stardust, droplets, afterimages, audio and performance options

`CUSTOM` sets its own speed threshold and can require firework boosting.

The Visuals page separates trail **style, position, and color**:

- **Style**: Aurora Ribbon expands and tapers around a bright core; Ion Pulse breaks into progressively shorter segments; Stardust Afterglow narrows to a filament and scatters sparks along its tail; Momentum Trail is a short, pointed streak that strengthens with speed. Changing style does not change the color.
- **Position**: back, wingtips, back + wingtips, wing roots, mid-wings, waist sides, or full wing surfaces. Each wing sweeps its own translucent trail from root to tip, leaving a gap in the center. Wing attachment points target the vanilla elytra mesh.
- **Trail color**: choose dye, solid color, or an editable head-to-tail gradient. The gradient has fixed endpoints and up to three movable intermediate stops. Apply commits the preview. Color sync is off by default; compatible servers share the gradient for the current connection, older palette servers use its head color, and servers without color sync leave it local. Disabling sync restores the dye color without overwriting it. Style and position remain each viewer's own settings.

- **Trail length / opacity / brightness**: 25–200%, 0–100%, and 0–200%, respectively; all default to 100%. Longer trails build up as you fly. Opacity changes transparency, and brightness scales the drawn RGB without changing the selected color. Zero opacity or brightness hides the light band; separate stardust and water-drop settings still apply. These controls work with narrow trails and full wing surfaces.

Afterimage options live on the Afterimages page and in the `[afterimage]` section of `elytra_trails-client.toml`:

- **Interval / back offset / lifetime**: one every 0.5s by default, shifted 2 blocks behind the player along their facing, each fading out in 1.5s (adjustable 0.05–2s / 0–6 blocks / 0.5–5s). The offset reduces flicker from overlapping models. At most 32 afterimages are shown per player; with very short intervals the lifetime shrinks accordingly.
- **Firework boosts only**: leave new afterimages only while a firework boost is active; existing ones still fade out normally.
- **Height** (33%–100%): drawn from the feet upwards with a gradient at the top; 33% shows the legs only, 100% the whole body
- **Monochrome afterimages / color / detail**: draw afterimages in a single color instead of their real textures. Click the color chip to open a full color picker (with presets); choose **Silhouette** (flat color, light and shade only) or **Shaded detail** (also keeps the light and dark pattern of the skin and gear).
- **Own / other players' afterimages**: whether to show the afterimages you leave and those left by other players. Afterimages are rendered entirely on your side and never synced — you only ever see your own settings, and other players see theirs
- **Armor / elytra / held items**: afterimages wear what the player currently has equipped; items with custom renderers (banners, shields, TACZ guns…) don't appear on them. Invisible players leave none.

The Audio page uses the `[audio]` section of the client config:

- **Glide wind** (`windSound`): your wind follows actual glide speed, regardless of server trail triggers. Nearby synced players have quieter, positional wind. Turning the option off restores vanilla elytra wind for your own player.
- **Wind volume** (`windVolume`): 0–100%, 100% by default. It adjusts only the mod's wind, which also follows the game's Master and Players volume controls. The firework blast has its own toggle (`rocketSound`).

### License

MIT, see [LICENSE](LICENSE).
