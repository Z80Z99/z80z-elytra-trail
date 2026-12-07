package com.github.z80z.elytratrail;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.CommonInputs;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraftforge.common.ForgeConfigSpec;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * 游戏内配置界面：左侧分类页签，右侧选项行（开关 / 滑条 / 循环按钮）。
 * 数值改动即时生效并写回配置文件；联机时"触发条件"页只读。
 * 游戏内按 K（可改键）打开。
 */
public final class TrailConfigScreen extends Screen {
    private static final int OVERLAY = 0x9004090F;
    static final int PANEL_BG = 0xF20D1524;
    static final int PANEL_BORDER = 0xFF27496E;
    static final int ACCENT = 0xFF66CCFF;
    private static final int ACCENT_SOFT = 0xFF9FDCFF;
    private static final int ACCENT_DARK = 0xFF2E7FB8;
    private static final int TEXT = 0xFFE9F3FC;
    static final int TEXT_DIM = 0xFF8FA6BF;
    private static final int WARN = 0xFFFFB86B;
    private static final int ROW_HOVER = 0x12FFFFFF;
    private static final int SLOT_BG = 0xFF18263A;
    private static final int SLOT_BG_HOVER = 0xFF223550;
    private static final int TRACK = 0xFF2A3B58;
    private static final int DISABLED_BG = 0xFF232D3E;

    private static final int ROW_HEIGHT = 26;
    private static final int SLIDER_W = 124;
    private static final int VALUE_W = 42;
    private static final int DOT_COUNT = 26;

    /** 调色盘浮层：饱和度 / 明度面板 + 色相条 + 预设色。 */
    static final int PICKER_W = 190;
    static final int PICKER_H = 120;
    private static final int PICKER_SV_W = 132;
    private static final int PICKER_SV_H = 72;
    private static final int PICKER_HUE_W = 10;
    private static final int PRESET_Y = 86;
    private static final int PRESET_STEP = 16;
    private static final int[] COLOR_PRESETS = {
            0xF2F9FF, 0x9FDCFF, 0x66CCFF, 0x00E5FF, 0x7CFC00, 0xFFE54A,
            0xFF9A3C, 0xFF4A4A, 0xFF4AE0, 0x9B59FF, 0x20242C};

    private enum Tab { VISUALS, AFTERIMAGE, AUDIO, PERFORMANCE, ACTIVATION }

    private static final ColorBinding TRAIL_PALETTE = new ColorBinding(
            ClientTrailPaletteSync::pickerColor, color -> setClient(TrailConfig.TRAIL_COLOR, color),
            ClientTrailPaletteSync::preview, ClientTrailPaletteSync::clearPreview);
    private static final ColorBinding AFTERIMAGE_PALETTE = new ColorBinding(
            TrailConfig.AFTERIMAGE_COLOR::get, color -> setClient(TrailConfig.AFTERIMAGE_COLOR, color), null, null);

    /** 无独立预览通道时直接写给绑定目标（残影配置或渐变草稿）。 */
    private record ColorBinding(IntSupplier getter, IntConsumer setter, IntConsumer preview, Runnable clearPreview) {
        void drag(int color) {
            (preview == null ? setter : preview).accept(color);
        }

        void finishDrag(int color) {
            if (preview != null) {
                commit(color);
            }
        }

        void commit(int color) {
            setter.accept(color);
            cancelPreview();
        }

        void cancelPreview() {
            if (clearPreview != null) {
                clearPreview.run();
            }
        }
    }

    private static final class Row {
        final Component label;
        final Component tip;
        final OptionWidget control;
        final Supplier<String> valueText;
        Supplier<Component> status;
        boolean labelAbove;
        int y;

        Row(Component label, Component tip, OptionWidget control, Supplier<String> valueText) {
            this.label = label;
            this.tip = tip;
            this.control = control;
            this.valueText = valueText;
        }
    }

    private Tab tab = Tab.VISUALS;
    private final List<Row> rows = new ArrayList<>();
    private final List<TabButton> tabButtons = new ArrayList<>();
    private final List<ActionButton> footerButtons = new ArrayList<>();
    private int panelX, panelY, panelW, panelH;
    private int contentX, contentRight, contentTop, contentBottom;
    private int scrollY, maxScroll;
    private boolean activationUnloaded;
    private boolean activationReadOnly;

    /** 只在“单色残影”开启时可用；不在残影页时为 null。 */
    private Row monoColorRow, monoStyleRow;
    private Row trailColorRow;
    private ColorSwatch picker;
    private ColorBinding pickerBinding;
    private TrailGradientEditor gradientEditor;
    private boolean paletteMouseDown;
    /** 0 无，1 饱和度 / 明度面板，2 色相条。 */
    private int pickerDrag;
    private int pickerRgb;
    private float pickerHue, pickerSaturation, pickerValue;
    private float pickerScale;
    private int pickerX, pickerY;

    private final float[] dotSeedX = new float[DOT_COUNT];
    private final float[] dotSeedY = new float[DOT_COUNT];
    private final float[] dotSpeed = new float[DOT_COUNT];
    private final float[] dotPhase = new float[DOT_COUNT];

    private final Screen parent;

    public TrailConfigScreen() {
        this(null);
    }

    public TrailConfigScreen(Screen parent) {
        super(Component.translatable("config.z80z_elytra_trail.title"));
        this.parent = parent;
        Random random = new Random(20261016L);
        for (int i = 0; i < DOT_COUNT; i++) {
            dotSeedX[i] = random.nextFloat();
            dotSeedY[i] = random.nextFloat();
            dotSpeed[i] = 0.010F + random.nextFloat() * 0.022F;
            dotPhase[i] = random.nextFloat() * 6.2832F;
        }
    }

    static Component tr(String key, Object... args) {
        return Component.translatable("config.z80z_elytra_trail." + key, args);
    }

    @Override
    protected void init() {
        closePalette();
        setFocused(null);
        setDragging(false);
        clearWidgets();
        rows.clear();

        panelW = Math.min(width - 24, 470);
        panelH = Math.min(height - 16, 300);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;
        int tabWidth = Math.min(92, Math.max(46, panelW - 126));
        contentX = panelX + tabWidth + 16;
        contentRight = panelX + panelW - 14;
        contentTop = panelY + 40;
        contentBottom = panelY + panelH - 30;
        scrollY = 0;

        tabButtons.clear();
        Tab[] tabs = Tab.values();
        int tabStep = Mth.clamp((panelH - 62) / tabs.length, 10, 21);
        for (int i = 0; i < tabs.length; i++) {
            tabButtons.add(new TabButton(panelX + 8, panelY + 36 + i * tabStep, tabWidth, Math.min(18, tabStep), tabs[i]));
        }
        for (TabButton button : tabButtons) {
            addRenderableWidget(button);
        }
        footerButtons.clear();
        int footerY = panelY + panelH - 24;
        int doneX = contentRight - 56;
        Component resetLabel = tr("reset");
        int resetW = Math.min(Math.max(78, font.width(resetLabel) + 8), Math.max(1, doneX - panelX - 18));
        footerButtons.add(new ActionButton(panelX + 12, footerY, resetW, 16, resetLabel, false, false, this::resetAll));
        footerButtons.add(new ActionButton(doneX, footerY, 56, 16, tr("done"), true, false, this::onClose));
        for (ActionButton button : footerButtons) {
            addRenderableWidget(button);
        }

        buildRows();
    }

    private void selectTab(Tab target) {
        if (tab == target) {
            return;
        }
        tab = target;
        buildRows();
    }

    private void buildRows() {
        closePalette();
        for (Row row : rows) {
            clearRowFocus(row.control);
            removeWidget(row.control);
        }
        rows.clear();
        scrollY = 0;
        monoColorRow = null;
        monoStyleRow = null;
        trailColorRow = null;

        if (tab == Tab.ACTIVATION) {
            activationUnloaded = !TrailConfig.SERVER_SPEC.isLoaded();
            activationReadOnly = !activationUnloaded && (minecraft == null || !minecraft.hasSingleplayerServer());
        } else {
            activationUnloaded = false;
            activationReadOnly = false;
        }

        switch (tab) {
            case VISUALS -> buildVisualRows();
            case AFTERIMAGE -> buildAfterimageRows();
            case AUDIO -> buildAudioRows();
            case PERFORMANCE -> buildPerformanceRows();
            case ACTIVATION -> buildActivationRows();
        }
        updateMonoRows();
        layoutRows();
    }

    private void buildVisualRows() {
        List<TrailConfig.TrailShape> shapes = List.of(TrailConfig.TrailShape.values());
        List<Component> shapeLabels = shapes.stream()
                .map(shape -> tr("enum.shape." + shape.name().toLowerCase(Locale.ROOT)))
                .toList();
        addRow(tr("opt.shape.name"), tr("opt.shape.tip"),
                new CycleControl(cycleX(), 0, 116, shapeLabels,
                        () -> shapes.indexOf(TrailConfig.TRAIL_SHAPE.get()),
                        index -> setClient(TrailConfig.TRAIL_SHAPE, shapes.get(index))), null);
        List<TrailConfig.TrailStyle> styles = List.of(TrailConfig.TrailStyle.RIBBON, TrailConfig.TrailStyle.ION_PULSE,
                TrailConfig.TrailStyle.STARDUST, TrailConfig.TrailStyle.MOMENTUM);
        List<Component> styleLabels = styles.stream()
                .map(style -> tr("enum.style." + style.name().toLowerCase(Locale.ROOT)))
                .toList();
        addRow(tr("opt.style.name"), tr("opt.style.tip"),
                new CycleControl(cycleX(), 0, 116, styleLabels,
                        () -> styles.indexOf(TrailConfig.TRAIL_STYLE.get().visualStyle()),
                        index -> setClient(TrailConfig.TRAIL_STYLE, styles.get(index))), null);
        List<TrailConfig.TrailColorMode> colorModes = List.of(TrailConfig.TrailColorMode.DYE,
                TrailConfig.TrailColorMode.SOLID, TrailConfig.TrailColorMode.GRADIENT);
        List<Component> colorModeLabels = colorModes.stream()
                .map(mode -> tr("enum.trail_color_mode." + mode.name().toLowerCase(Locale.ROOT)))
                .toList();
        addRow(tr("opt.trail_color_mode.name"), tr("opt.trail_color_mode.tip"),
                new CycleControl(cycleX(), 0, 116, colorModeLabels,
                        () -> colorModes.indexOf(TrailConfig.effectiveColorMode()),
                        index -> setTrailColorMode(colorModes.get(index))), null);
        trailColorRow = addRow(tr("opt.trail_color.name"), null, new TrailColorControl(cycleX()), null);
        updateTrailColorRow();
        addRow(tr("opt.sync_trail_color.name"), tr("opt.sync_trail_color.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.SYNC_TRAIL_COLOR::get,
                        value -> setClient(TrailConfig.SYNC_TRAIL_COLOR, value)), null)
                .status = () -> ClientTrailPaletteSync.isSyncAvailable() ? null : tr("opt.sync_trail_color.local_only");
        addPercentRow("opt.trail_length", TrailConfig.TRAIL_LENGTH, 25, 200);
        addPercentRow("opt.trail_opacity", TrailConfig.TRAIL_OPACITY, 0, 100);
        addPercentRow("opt.trail_brightness", TrailConfig.TRAIL_BRIGHTNESS, 0, 200);
        addRow(tr("opt.stardust.name"), tr("opt.stardust.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.STARDUST::get,
                        value -> setClient(TrailConfig.STARDUST, value)), null);
        addRow(tr("opt.stardust_density.name"), tr("opt.stardust_density.tip"),
                new AccentSlider(sliderX(), 0, SLIDER_W, 0.0D, 1.0D, 0.01D,
                        TrailConfig.STARDUST_DENSITY::get, value -> setClient(TrailConfig.STARDUST_DENSITY, value)),
                () -> Math.round(TrailConfig.STARDUST_DENSITY.get() * 100.0D) + "%");
        addRow(tr("opt.water_drops.name"), tr("opt.water_drops.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.WATER_DROPS::get,
                        value -> setClient(TrailConfig.WATER_DROPS, value)), null);
    }

    private void addPercentRow(String key, ForgeConfigSpec.IntValue config, int min, int max) {
        addRow(tr(key + ".name"), tr(key + ".tip"),
                new AccentSlider(sliderX(), 0, SLIDER_W, min, max, 1.0D,
                        config::get, value -> setClient(config, (int) Math.round(value))),
                () -> config.get() + "%");
    }

    private void buildAfterimageRows() {
        addRow(tr("opt.afterimages.name"), tr("opt.afterimages.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.AFTERIMAGES::get,
                        value -> setClient(TrailConfig.AFTERIMAGES, value)), null);
        // 生成
        addRow(tr("opt.afterimage_interval.name"), tr("opt.afterimage_interval.tip"),
                new AccentSlider(sliderX(), 0, SLIDER_W, 1.0D, 40.0D, 1.0D,
                        () -> TrailConfig.AFTERIMAGE_INTERVAL.get(),
                        value -> setClient(TrailConfig.AFTERIMAGE_INTERVAL, (int) Math.round(value))),
                () -> seconds(TrailConfig.AFTERIMAGE_INTERVAL.get()));
        int offsetValueW = Math.max(VALUE_W, font.width(blocks(5.75D)));
        addRow(tr("opt.afterimage_back_offset.name"), tr("opt.afterimage_back_offset.tip"),
                new AccentSlider(contentRight - offsetValueW - 6 - SLIDER_W, 0, SLIDER_W, 0.0D, 6.0D, 0.25D,
                        TrailConfig.AFTERIMAGE_BACK_OFFSET::get,
                        value -> setClient(TrailConfig.AFTERIMAGE_BACK_OFFSET, value)),
                () -> blocks(TrailConfig.AFTERIMAGE_BACK_OFFSET.get()));
        addRow(tr("opt.afterimage_lifetime.name"), tr("opt.afterimage_lifetime.tip"),
                new AccentSlider(sliderX(), 0, SLIDER_W, 10.0D, 100.0D, 5.0D,
                        () -> TrailConfig.AFTERIMAGE_LIFETIME.get(),
                        value -> setClient(TrailConfig.AFTERIMAGE_LIFETIME, (int) Math.round(value))),
                () -> seconds(TrailConfig.AFTERIMAGE_LIFETIME.get()));
        addRow(tr("opt.afterimage_rocket_only.name"), tr("opt.afterimage_rocket_only.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.AFTERIMAGE_ROCKET_ONLY::get,
                        value -> setClient(TrailConfig.AFTERIMAGE_ROCKET_ONLY, value)), null);
        // 外观
        addRow(tr("opt.afterimage_height.name"), tr("opt.afterimage_height.tip"),
                new AccentSlider(sliderX(), 0, SLIDER_W, 33.0D, 100.0D, 1.0D,
                        () -> TrailConfig.AFTERIMAGE_HEIGHT.get(),
                        value -> setClient(TrailConfig.AFTERIMAGE_HEIGHT, (int) Math.round(value))),
                () -> TrailConfig.AFTERIMAGE_HEIGHT.get() + "%");
        addRow(tr("opt.afterimage_monochrome.name"), tr("opt.afterimage_monochrome.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.AFTERIMAGE_MONOCHROME::get, value -> {
                    setClient(TrailConfig.AFTERIMAGE_MONOCHROME, value);
                    updateMonoRows();
                }), null);
        monoColorRow = addRow(tr("opt.afterimage_color.name"), tr("opt.afterimage_color.tip"),
                new ColorSwatch(cycleX(), 0, 116, AFTERIMAGE_PALETTE, () -> false), null);
        List<TrailConfig.MonoStyle> monoStyles = List.of(TrailConfig.MonoStyle.SILHOUETTE, TrailConfig.MonoStyle.SHADED);
        List<Component> monoStyleLabels = List.of(tr("enum.mono_style.silhouette"), tr("enum.mono_style.shaded"));
        monoStyleRow = addRow(tr("opt.afterimage_mono_style.name"), tr("opt.afterimage_mono_style.tip"),
                new CycleControl(cycleX(), 0, 116, monoStyleLabels,
                        () -> monoStyles.indexOf(TrailConfig.AFTERIMAGE_MONO_STYLE.get()),
                        index -> setClient(TrailConfig.AFTERIMAGE_MONO_STYLE, monoStyles.get(index))), null);
        addRow(tr("opt.afterimage_armor.name"), tr("opt.afterimage_armor.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.AFTERIMAGE_ARMOR::get,
                        value -> setClient(TrailConfig.AFTERIMAGE_ARMOR, value)), null);
        addRow(tr("opt.afterimage_elytra.name"), tr("opt.afterimage_elytra.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.AFTERIMAGE_ELYTRA::get,
                        value -> setClient(TrailConfig.AFTERIMAGE_ELYTRA, value)), null);
        addRow(tr("opt.afterimage_held_items.name"), tr("opt.afterimage_held_items.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.AFTERIMAGE_HELD_ITEMS::get,
                        value -> setClient(TrailConfig.AFTERIMAGE_HELD_ITEMS, value)), null);
        // 范围
        addRow(tr("opt.afterimage_self.name"), tr("opt.afterimage_self.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.AFTERIMAGE_SELF::get,
                        value -> setClient(TrailConfig.AFTERIMAGE_SELF, value)), null);
        addRow(tr("opt.afterimage_others.name"), tr("opt.afterimage_others.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.AFTERIMAGE_OTHERS::get,
                        value -> setClient(TrailConfig.AFTERIMAGE_OTHERS, value)), null);
    }

    /** 刻数换算成秒：1 刻 = 0.05 秒，奇数刻需要两位小数才准。 */
    private static String seconds(int ticks) {
        String number = String.format(Locale.ROOT, ticks % 2 == 0 ? "%.1f" : "%.2f", ticks / 20.0D);
        return tr("unit.seconds", number).getString();
    }

    private static String blocks(double value) {
        String number = String.format(Locale.ROOT, "%.2f", value).replaceAll("\\.?0+$", "");
        return tr("unit.blocks", number).getString();
    }

    private static String hex(int color) {
        return String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF);
    }

    private void buildAudioRows() {
        addRow(tr("opt.wind_sound.name"), tr("opt.wind_sound.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.WIND_SOUND::get,
                        value -> setClient(TrailConfig.WIND_SOUND, value)), null);
        addRow(tr("opt.wind_volume.name"), tr("opt.wind_volume.tip"),
                new AccentSlider(sliderX(), 0, SLIDER_W, 0.0D, 100.0D, 1.0D,
                        () -> TrailConfig.WIND_VOLUME.get(), value -> setClient(TrailConfig.WIND_VOLUME, (int) Math.round(value))),
                () -> TrailConfig.WIND_VOLUME.get() + "%");
        addRow(tr("opt.rocket_sound.name"), tr("opt.rocket_sound.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.ROCKET_SOUND::get,
                        value -> setClient(TrailConfig.ROCKET_SOUND, value)), null);
    }

    private void buildPerformanceRows() {
        addRow(tr("opt.smart_shedding.name"), tr("opt.smart_shedding.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.SMART_LOAD_SHEDDING::get,
                        value -> setClient(TrailConfig.SMART_LOAD_SHEDDING, value)), null);
        addRow(tr("opt.particle_limit.name"), tr("opt.particle_limit.tip"),
                new AccentSlider(sliderX(), 0, SLIDER_W, 20.0D, 200.0D, 5.0D,
                        () -> TrailConfig.PARTICLE_LIMIT.get(), value -> setClient(TrailConfig.PARTICLE_LIMIT, (int) Math.round(value))),
                () -> Integer.toString(TrailConfig.PARTICLE_LIMIT.get()));
        addRow(tr("opt.low_fps.name"), tr("opt.low_fps.tip"),
                new AccentSlider(sliderX(), 0, SLIDER_W, 20.0D, 120.0D, 5.0D,
                        () -> TrailConfig.LOW_FPS_THRESHOLD.get(), value -> setClient(TrailConfig.LOW_FPS_THRESHOLD, (int) Math.round(value))),
                () -> Integer.toString(TrailConfig.LOW_FPS_THRESHOLD.get()));
    }

    private void buildActivationRows() {
        if (activationUnloaded) {
            return;
        }
        List<TrailConfig.ActivationMode> modes = List.of(TrailConfig.ActivationMode.GLIDE,
                TrailConfig.ActivationMode.HIGH_SPEED, TrailConfig.ActivationMode.ROCKET_ONLY,
                TrailConfig.ActivationMode.CUSTOM);
        List<Component> modeLabels = List.of(tr("enum.mode.glide"), tr("enum.mode.high_speed"),
                tr("enum.mode.rocket_only"), tr("enum.mode.custom"));
        boolean editable = !activationReadOnly;
        addRow(tr("opt.mode.name"), tr("opt.mode.tip"),
                new CycleControl(cycleX(), 0, 116, modeLabels,
                        () -> modes.indexOf(TrailConfig.ACTIVATION_MODE.get()),
                        index -> setServer(TrailConfig.ACTIVATION_MODE, modes.get(index))), null)
                .control.active = editable;
        addRow(tr("opt.glide_speed.name"), tr("opt.glide_speed.tip"),
                speedSlider(TrailConfig.GLIDE_SPEED::get, value -> setServer(TrailConfig.GLIDE_SPEED, value)),
                () -> String.format(Locale.ROOT, "%.1f", TrailConfig.GLIDE_SPEED.get())).control.active = editable;
        addRow(tr("opt.high_speed.name"), tr("opt.high_speed.tip"),
                speedSlider(TrailConfig.HIGH_SPEED::get, value -> setServer(TrailConfig.HIGH_SPEED, value)),
                () -> String.format(Locale.ROOT, "%.1f", TrailConfig.HIGH_SPEED.get())).control.active = editable;
        addRow(tr("opt.custom_speed.name"), tr("opt.custom_speed.tip"),
                speedSlider(TrailConfig.CUSTOM_SPEED::get, value -> setServer(TrailConfig.CUSTOM_SPEED, value)),
                () -> String.format(Locale.ROOT, "%.1f", TrailConfig.CUSTOM_SPEED.get())).control.active = editable;
        addRow(tr("opt.custom_requires_rocket.name"), tr("opt.custom_requires_rocket.tip"),
                new PillToggle(toggleX(), 0, TrailConfig.CUSTOM_REQUIRES_ROCKET::get,
                        value -> setServer(TrailConfig.CUSTOM_REQUIRES_ROCKET, value)), null)
                .control.active = editable;
        addRow(tr("opt.rocket_memory.name"), tr("opt.rocket_memory.tip"),
                new AccentSlider(sliderX(), 0, SLIDER_W, 5.0D, 100.0D, 5.0D,
                        () -> TrailConfig.ROCKET_MEMORY_TICKS.get(),
                        value -> setServer(TrailConfig.ROCKET_MEMORY_TICKS, (int) Math.round(value))),
                () -> Integer.toString(TrailConfig.ROCKET_MEMORY_TICKS.get())).control.active = editable;
    }

    private AccentSlider speedSlider(DoubleSupplier getter, DoubleConsumer setter) {
        return new AccentSlider(sliderX(), 0, SLIDER_W, 0.0D, 20.0D, 0.2D, getter, setter);
    }

    private Row addRow(Component label, Component tip, OptionWidget control, Supplier<String> valueText) {
        if (control.getX() < contentX) {
            control.setWidth(Math.max(1, control.getWidth() - (contentX - control.getX())));
            control.setX(contentX);
        }
        if (control.getMessage().getString().isEmpty()) {
            control.setMessage(label);
        }
        Row row = new Row(label, tip, control, valueText);
        row.labelAbove = contentX + font.width(label) + 6 > control.getX();
        rows.add(row);
        addRenderableWidget(control);
        return row;
    }

    private int sliderX() {
        return contentRight - VALUE_W - 6 - SLIDER_W;
    }

    private int toggleX() {
        return contentRight - 36;
    }

    private int cycleX() {
        return contentRight - 116;
    }

    private void layoutRows() {
        int y = contentTop + noteOffset() - scrollY;
        for (Row row : rows) {
            row.y = y;
            int controlY = y + (row.labelAbove ? 11 : 6);
            row.control.setY(controlY);
            row.control.visible = controlY + row.control.getHeight() > contentTop && controlY < contentBottom;
            if (!row.control.visible) {
                clearRowFocus(row.control);
            }
            y += ROW_HEIGHT;
        }
        int contentHeight = noteOffset() + rows.size() * ROW_HEIGHT;
        Component note = tabNote();
        if (note != null) {
            contentHeight += 2 + font.split(note, contentRight - contentX).size() * 10;
        }
        maxScroll = Math.max(0, contentTop + contentHeight - contentBottom);
    }

    private void clearRowFocus(OptionWidget control) {
        if (getFocused() == control) {
            setFocused(null);
            setDragging(false);
        }
    }

    private int noteOffset() {
        return tab == Tab.ACTIVATION && activationReadOnly ? 22 : 0;
    }

    /** 写入客户端配置值；值未变化时跳过（Forge 配置自带后台自动保存，无需手动落盘）。 */
    private static <T> void setClient(ForgeConfigSpec.ConfigValue<T> value, T newValue) {
        apply(value, newValue);
    }

    /** 写入服务端配置值（仅单人游戏可写）；值未变化时跳过。 */
    private static <T> void setServer(ForgeConfigSpec.ConfigValue<T> value, T newValue) {
        apply(value, newValue);
    }

    /** 写入并返回值是否发生变化。 */
    private static <T> boolean apply(ForgeConfigSpec.ConfigValue<T> value, T newValue) {
        T current = value.get();
        if (current == newValue || current != null && current.equals(newValue)) {
            return false;
        }
        value.set(newValue);
        value.clearCache();
        return true;
    }

    private void setTrailColorMode(TrailConfig.TrailColorMode mode) {
        // 首次使用单色时取当前显示色；已经保存的颜色从不被切换方案覆盖。
        if (mode == TrailConfig.TrailColorMode.SOLID && TrailConfig.TRAIL_COLOR.get() < 0) {
            setClient(TrailConfig.TRAIL_COLOR, ClientTrailPaletteSync.pickerColor() & 0xFFFFFF);
        }
        setClient(TrailConfig.TRAIL_COLOR_MODE, mode);
        updateTrailColorRow();
    }

    private void updateTrailColorRow() {
        if (trailColorRow == null) {
            return;
        }
        TrailConfig.TrailColorMode mode = TrailConfig.effectiveColorMode();
        if ((gradientEditor != null && mode != TrailConfig.TrailColorMode.GRADIENT)
                || (picker == trailColorRow.control && mode != TrailConfig.TrailColorMode.SOLID)) {
            closePalette();
        }
        trailColorRow.control.active = mode != TrailConfig.TrailColorMode.DYE;
        if (!trailColorRow.control.active) {
            clearRowFocus(trailColorRow.control);
        }
    }

    private void resetAll() {
        closePalette();
        setClient(TrailConfig.TRAIL_SHAPE, TrailConfig.TRAIL_SHAPE.getDefault());
        setClient(TrailConfig.TRAIL_STYLE, TrailConfig.TRAIL_STYLE.getDefault());
        setClient(TrailConfig.TRAIL_COLOR_MODE, TrailConfig.TRAIL_COLOR_MODE.getDefault());
        setClient(TrailConfig.TRAIL_COLOR, TrailConfig.TRAIL_COLOR.getDefault());
        setClient(TrailConfig.TRAIL_GRADIENT, TrailConfig.TRAIL_GRADIENT.getDefault());
        updateTrailColorRow();
        setClient(TrailConfig.SYNC_TRAIL_COLOR, TrailConfig.SYNC_TRAIL_COLOR.getDefault());
        setClient(TrailConfig.TRAIL_LENGTH, TrailConfig.TRAIL_LENGTH.getDefault());
        setClient(TrailConfig.TRAIL_OPACITY, TrailConfig.TRAIL_OPACITY.getDefault());
        setClient(TrailConfig.TRAIL_BRIGHTNESS, TrailConfig.TRAIL_BRIGHTNESS.getDefault());
        setClient(TrailConfig.STARDUST, TrailConfig.STARDUST.getDefault());
        setClient(TrailConfig.STARDUST_DENSITY, TrailConfig.STARDUST_DENSITY.getDefault());
        setClient(TrailConfig.WATER_DROPS, TrailConfig.WATER_DROPS.getDefault());
        setClient(TrailConfig.AFTERIMAGES, TrailConfig.AFTERIMAGES.getDefault());
        setClient(TrailConfig.AFTERIMAGE_INTERVAL, TrailConfig.AFTERIMAGE_INTERVAL.getDefault());
        setClient(TrailConfig.AFTERIMAGE_BACK_OFFSET, TrailConfig.AFTERIMAGE_BACK_OFFSET.getDefault());
        setClient(TrailConfig.AFTERIMAGE_LIFETIME, TrailConfig.AFTERIMAGE_LIFETIME.getDefault());
        setClient(TrailConfig.AFTERIMAGE_ROCKET_ONLY, TrailConfig.AFTERIMAGE_ROCKET_ONLY.getDefault());
        setClient(TrailConfig.AFTERIMAGE_HEIGHT, TrailConfig.AFTERIMAGE_HEIGHT.getDefault());
        setClient(TrailConfig.AFTERIMAGE_MONOCHROME, TrailConfig.AFTERIMAGE_MONOCHROME.getDefault());
        setClient(TrailConfig.AFTERIMAGE_COLOR, TrailConfig.AFTERIMAGE_COLOR.getDefault());
        setClient(TrailConfig.AFTERIMAGE_MONO_STYLE, TrailConfig.AFTERIMAGE_MONO_STYLE.getDefault());
        setClient(TrailConfig.AFTERIMAGE_SELF, TrailConfig.AFTERIMAGE_SELF.getDefault());
        setClient(TrailConfig.AFTERIMAGE_OTHERS, TrailConfig.AFTERIMAGE_OTHERS.getDefault());
        setClient(TrailConfig.AFTERIMAGE_ARMOR, TrailConfig.AFTERIMAGE_ARMOR.getDefault());
        setClient(TrailConfig.AFTERIMAGE_ELYTRA, TrailConfig.AFTERIMAGE_ELYTRA.getDefault());
        setClient(TrailConfig.AFTERIMAGE_HELD_ITEMS, TrailConfig.AFTERIMAGE_HELD_ITEMS.getDefault());
        setClient(TrailConfig.WIND_SOUND, TrailConfig.WIND_SOUND.getDefault());
        setClient(TrailConfig.WIND_VOLUME, TrailConfig.WIND_VOLUME.getDefault());
        setClient(TrailConfig.ROCKET_SOUND, TrailConfig.ROCKET_SOUND.getDefault());
        setClient(TrailConfig.SMART_LOAD_SHEDDING, TrailConfig.SMART_LOAD_SHEDDING.getDefault());
        setClient(TrailConfig.PARTICLE_LIMIT, TrailConfig.PARTICLE_LIMIT.getDefault());
        setClient(TrailConfig.LOW_FPS_THRESHOLD, TrailConfig.LOW_FPS_THRESHOLD.getDefault());
        if (TrailConfig.SERVER_SPEC.isLoaded() && !activationReadOnly) {
            setServer(TrailConfig.ACTIVATION_MODE, TrailConfig.ACTIVATION_MODE.getDefault());
            setServer(TrailConfig.GLIDE_SPEED, TrailConfig.GLIDE_SPEED.getDefault());
            setServer(TrailConfig.HIGH_SPEED, TrailConfig.HIGH_SPEED.getDefault());
            setServer(TrailConfig.CUSTOM_SPEED, TrailConfig.CUSTOM_SPEED.getDefault());
            setServer(TrailConfig.CUSTOM_REQUIRES_ROCKET, TrailConfig.CUSTOM_REQUIRES_ROCKET.getDefault());
            setServer(TrailConfig.ROCKET_MEMORY_TICKS, TrailConfig.ROCKET_MEMORY_TICKS.getDefault());
        }
    }

    @Override
    public void onClose() {
        closePalette();
        this.minecraft.setScreen(parent);
    }

    @Override
    public void removed() {
        closePalette();
        super.removed();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (pickerBinding != null) {
            return true;
        }
        if (maxScroll > 0 && mouseX >= contentX - 6 && mouseX <= contentRight
                && mouseY >= contentTop && mouseY < contentBottom) {
            scrollY = Mth.clamp(scrollY - (int) (delta * 18), 0, maxScroll);
            layoutRows();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        double time = Util.getMillis() / 1000.0D;

        graphics.fill(0, 0, width, height, OVERLAY);
        graphics.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, PANEL_BORDER);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, PANEL_BG);
        graphics.fill(panelX - 1, panelY - 1, panelX + 1, panelY + 1, OVERLAY);
        graphics.fill(panelX + panelW - 1, panelY - 1, panelX + panelW + 1, panelY + 1, OVERLAY);
        graphics.fill(panelX - 1, panelY + panelH - 1, panelX + 1, panelY + panelH + 1, OVERLAY);
        graphics.fill(panelX + panelW - 1, panelY + panelH - 1, panelX + panelW + 1, panelY + panelH + 1, OVERLAY);

        renderDots(graphics, time);
        renderHeader(graphics, time);
        for (TabButton button : tabButtons) {
            button.render(graphics, mouseX, mouseY, partialTick);
        }

        graphics.enableScissor(contentX - 6, contentTop, contentRight + 2, contentBottom);
        if (tab == Tab.ACTIVATION && activationUnloaded) {
            renderCenteredNote(graphics, tr("note.activation.unloaded"));
        } else {
            if (tab == Tab.ACTIVATION && activationReadOnly) {
                renderLines(graphics, tr("note.activation.mp"), WARN, contentTop + 2);
            }
            updateMonoRows();
            updateTrailColorRow();
            renderRows(graphics, mouseX, mouseY, partialTick);
            renderTabNote(graphics);
        }
        graphics.disableScissor();

        renderScrollbar(graphics);
        for (ActionButton button : footerButtons) {
            button.render(graphics, mouseX, mouseY, partialTick);
        }

        if (pickerBinding != null) {
            renderPalette(graphics, mouseX, mouseY);
        } else {
            renderTooltip(graphics, mouseX, mouseY);
        }
    }

    private void renderPalette(GuiGraphics graphics, int mouseX, int mouseY) {
        if (pickerDrag == 0) {
            int color = pickerBinding.getter().getAsInt() & 0xFFFFFF;
            if (color != pickerRgb) {
                setPickerColor(color);
            }
        }
        if (gradientEditor != null) {
            graphics.fill(0, 0, width, height, 100, OVERLAY);
        }
        graphics.pose().pushPose();
        graphics.pose().translate(pickerX, pickerY, 200.0F);
        graphics.pose().scale(pickerScale, pickerScale, 1.0F);
        if (gradientEditor != null) {
            gradientEditor.render(graphics, font, popupLocalX(mouseX), popupLocalY(mouseY));
            graphics.pose().translate(TrailGradientEditor.PICKER_X, TrailGradientEditor.PICKER_Y, 0.0F);
        }
        renderColorPicker(graphics);
        graphics.pose().popPose();
    }

    /** “残影颜色”与“单色细节”两行只在单色残影开启时可用。 */
    private void updateMonoRows() {
        if (monoColorRow != null) {
            boolean mono = TrailConfig.AFTERIMAGE_MONOCHROME.get();
            monoColorRow.control.active = mono;
            monoStyleRow.control.active = mono;
            if (!mono) {
                if (picker == monoColorRow.control) {
                    closePalette();
                }
                clearRowFocus(monoColorRow.control);
                clearRowFocus(monoStyleRow.control);
            }
        }
    }

    private void closePalette() {
        if (pickerBinding == null) {
            return;
        }
        pickerBinding.cancelPreview();
        if (gradientEditor != null) {
            ClientTrailPaletteSync.clearGradientPreview();
            gradientEditor = null;
        }
        pickerBinding = null;
        picker = null;
        pickerDrag = 0;
        setDragging(false);
    }

    private void openColorPicker(ColorSwatch swatch) {
        closePalette();
        picker = swatch;
        pickerBinding = swatch.binding;
        setPickerColor(pickerBinding.getter().getAsInt());
        layoutColorPicker();
    }

    private void openGradientEditor() {
        closePalette();
        TrailGradient gradient;
        try {
            gradient = TrailGradient.parse(TrailConfig.TRAIL_GRADIENT.get());
        } catch (IllegalArgumentException ignored) {
            gradient = TrailGradient.parse(TrailGradient.DEFAULT_CONFIG);
        }
        gradientEditor = new TrailGradientEditor(gradient, ClientTrailPaletteSync::previewGradient);
        pickerBinding = new ColorBinding(gradientEditor::selectedColor, gradientEditor::setSelectedColor, null, null);
        setPickerColor(pickerBinding.getter().getAsInt());
        pickerScale = popupScale(TrailGradientEditor.WIDTH, TrailGradientEditor.HEIGHT);
        pickerX = (width - Mth.ceil(TrailGradientEditor.WIDTH * pickerScale)) / 2;
        pickerY = (height - Mth.ceil(TrailGradientEditor.HEIGHT * pickerScale)) / 2;
    }

    private void setPickerColor(int color) {
        pickerRgb = color & 0xFFFFFF;
        float[] hsv = rgbToHsv(pickerRgb);
        pickerHue = hsv[0];
        pickerSaturation = hsv[1];
        pickerValue = hsv[2];
    }

    private float popupScale(int popupW, int popupH) {
        return Math.min(1.0F, Math.min(Math.max(1, width - 8) / (float) popupW,
                Math.max(1, height - 8) / (float) popupH));
    }

    private double popupLocalX(double x) {
        return (x - pickerX) / pickerScale;
    }

    private double popupLocalY(double y) {
        return (y - pickerY) / pickerScale;
    }

    private int pickerOffsetX() {
        return gradientEditor == null ? 0 : TrailGradientEditor.PICKER_X;
    }

    private int pickerOffsetY() {
        return gradientEditor == null ? 0 : TrailGradientEditor.PICKER_Y;
    }

    /** 优先贴在色块下方，其次在上方；空间不足时允许覆盖列表，但不溢出窗口。 */
    private void layoutColorPicker() {
        pickerScale = popupScale(PICKER_W, PICKER_H);
        int popupW = Mth.ceil(PICKER_W * pickerScale);
        int popupH = Mth.ceil(PICKER_H * pickerScale);
        pickerX = Mth.clamp(contentRight - popupW, 4, Math.max(4, width - popupW - 4));
        int below = picker.getY() + picker.getHeight() + 4;
        int above = picker.getY() - popupH - 4;
        int y = below + popupH <= contentBottom ? below : above >= contentTop ? above
                : Math.max(contentTop, contentBottom - popupH);
        pickerY = Mth.clamp(y, 4, Math.max(4, height - popupH - 4));
    }

    private static float[] rgbToHsv(int color) {
        float r = ((color >> 16) & 255) / 255.0F, g = ((color >> 8) & 255) / 255.0F, b = (color & 255) / 255.0F;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), delta = max - min;
        float h;
        if (delta <= 1.0E-6F) {
            h = 0.0F;
        } else if (max == r) {
            h = ((g - b) / delta + 6.0F) % 6.0F;
        } else if (max == g) {
            h = (b - r) / delta + 2.0F;
        } else {
            h = (r - g) / delta + 4.0F;
        }
        return new float[]{h / 6.0F, max <= 1.0E-6F ? 0.0F : delta / max, max};
    }

    /** 使用浮层局部坐标：1、2 对应拖动区，预设色返回下标 + 10。 */
    private int pickerHit(double x, double y) {
        int svX = 8, svY = 8;
        if (x >= svX - 2 && x < svX + PICKER_SV_W + 2 && y >= svY - 2 && y < svY + PICKER_SV_H + 2) {
            return 1;
        }
        int hueX = 148, hueY = 8;
        if (x >= hueX - 2 && x < hueX + PICKER_HUE_W + 2 && y >= hueY - 2 && y < hueY + PICKER_SV_H + 2) {
            return 2;
        }
        if (y >= PRESET_Y - 2 && y < PRESET_Y + 14) {
            int index = (int) Math.floor((x - 6) / PRESET_STEP);
            if (index >= 0 && index < COLOR_PRESETS.length) {
                return 10 + index;
            }
        }
        return 0;
    }

    private void applyColorPicker(double x, double y) {
        if (pickerDrag == 1) {
            pickerSaturation = Mth.clamp(((float) x - 8) / (PICKER_SV_W - 1), 0.0F, 1.0F);
            pickerValue = 1.0F - Mth.clamp(((float) y - 8) / (PICKER_SV_H - 1), 0.0F, 1.0F);
        } else {
            pickerHue = Mth.clamp(((float) y - 8) / (PICKER_SV_H - 1), 0.0F, 1.0F);
        }
        pickerRgb = Mth.hsvToRgb(pickerHue % 1.0F, pickerSaturation, pickerValue);
        pickerBinding.drag(pickerRgb);
    }

    private void renderColorPicker(GuiGraphics graphics) {
        graphics.fill(0, 0, PICKER_W, PICKER_H, PANEL_BORDER);
        graphics.fill(1, 1, PICKER_W - 1, PICKER_H - 1, PANEL_BG);

        // 饱和度 / 明度面板：每列一条从“纯色”到黑的竖向渐变
        int svX = 8, svY = 8;
        float hue = pickerHue % 1.0F;
        for (int i = 0; i < PICKER_SV_W; i++) {
            int top = 0xFF000000 | Mth.hsvToRgb(hue, i / (float) (PICKER_SV_W - 1), 1.0F);
            graphics.fillGradient(svX + i, svY, svX + i + 1, svY + PICKER_SV_H, top, 0xFF000000);
        }
        int cursorX = svX + Math.round(pickerSaturation * (PICKER_SV_W - 1));
        int cursorY = svY + Math.round((1.0F - pickerValue) * (PICKER_SV_H - 1));
        graphics.fill(cursorX - 2, cursorY - 2, cursorX + 3, cursorY + 3, 0xFF000000);
        graphics.fill(cursorX - 1, cursorY - 1, cursorX + 2, cursorY + 2, 0xFFFFFFFF);

        // 色相条：六段渐变
        int hueX = 148, hueY = 8;
        for (int i = 0; i < 6; i++) {
            int from = 0xFF000000 | Mth.hsvToRgb(i / 6.0F, 1.0F, 1.0F);
            int to = 0xFF000000 | Mth.hsvToRgb((i + 1) % 6 / 6.0F, 1.0F, 1.0F);
            graphics.fillGradient(hueX, hueY + PICKER_SV_H * i / 6, hueX + PICKER_HUE_W, hueY + PICKER_SV_H * (i + 1) / 6,
                    from, to);
        }
        int hueMarkY = hueY + Math.round(pickerHue * (PICKER_SV_H - 1));
        graphics.fill(hueX - 2, hueMarkY, hueX, hueMarkY + 1, 0xFFFFFFFF);
        graphics.fill(hueX + PICKER_HUE_W, hueMarkY, hueX + PICKER_HUE_W + 2, hueMarkY + 1, 0xFFFFFFFF);

        int color = pickerRgb;
        for (int i = 0; i < COLOR_PRESETS.length; i++) {
            int chipX = 8 + i * PRESET_STEP, chipY = PRESET_Y;
            graphics.fill(chipX, chipY, chipX + 12, chipY + 12, COLOR_PRESETS[i] == color ? ACCENT : TEXT_DIM);
            graphics.fill(chipX + 1, chipY + 1, chipX + 11, chipY + 11, 0xFF000000 | COLOR_PRESETS[i]);
        }
        String text = hex(color) + "   RGB " + ((color >> 16) & 255) + " " + ((color >> 8) & 255) + " " + (color & 255);
        graphics.drawString(font, text, 8, PICKER_H - 15, TEXT);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (pickerBinding == null) {
            boolean handled = super.mouseClicked(mouseX, mouseY, button);
            if (button == 0) {
                paletteMouseDown = pickerBinding != null;
            }
            return handled;
        }
        if (button == 0) {
            paletteMouseDown = true;
            if (!cancelUnfocusedPreview()) {
                clickPalette(popupLocalX(mouseX), popupLocalY(mouseY));
            }
        }
        return true;
    }

    private void clickPalette(double x, double y) {
        if (gradientEditor == null && (x < 0 || x >= PICKER_W || y < 0 || y >= PICKER_H)) {
            closePalette();
            return;
        }
        double hsvX = x - pickerOffsetX(), hsvY = y - pickerOffsetY();
        int hit = pickerHit(hsvX, hsvY);
        if (hit == 1 || hit == 2) {
            pickerDrag = hit;
            applyColorPicker(hsvX, hsvY);
        } else if (hit >= 10) {
            int color = COLOR_PRESETS[hit - 10];
            setPickerColor(color);
            pickerBinding.commit(color);
        } else if (gradientEditor != null) {
            switch (gradientEditor.click(x, y)) {
                case APPLY -> {
                    // 配置自动保存；同步逻辑只读取这个已提交值，不读取草稿。
                    setClient(TrailConfig.TRAIL_GRADIENT, gradientEditor.draft().encode());
                    closePalette();
                }
                case CANCEL -> closePalette();
                case SELECTED -> setPickerColor(gradientEditor.selectedColor());
                case NONE -> { }
            }
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (pickerBinding != null || (button == 0 && paletteMouseDown)) {
            if (button == 0 && pickerBinding != null && !cancelUnfocusedPreview()) {
                double x = popupLocalX(mouseX);
                if (pickerDrag != 0) {
                    applyColorPicker(x - pickerOffsetX(), popupLocalY(mouseY) - pickerOffsetY());
                } else if (gradientEditor != null) {
                    gradientEditor.drag(x);
                }
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public void tick() {
        cancelUnfocusedPreview();
    }

    /** 窗口失焦不会提交草稿，也不算主动松开单色预览。 */
    private boolean cancelUnfocusedPreview() {
        if (pickerBinding != null && !minecraft.isWindowActive()
                && (gradientEditor != null || (pickerDrag != 0 && pickerBinding.preview() != null))) {
            closePalette();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        // 关闭弹层的点击和抬手属于同一手势，不能再交给底层控件。
        if (pickerBinding != null || (button == 0 && paletteMouseDown)) {
            if (button == 0) {
                paletteMouseDown = false;
                if (pickerBinding != null && !cancelUnfocusedPreview()) {
                    if (pickerDrag != 0) {
                        pickerDrag = 0;
                        pickerBinding.finishDrag(pickerRgb);
                    }
                    if (gradientEditor != null) {
                        gradientEditor.release();
                    }
                }
                setDragging(false);
            }
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (pickerBinding != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                closePalette();
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void renderDots(GuiGraphics graphics, double time) {
        for (int i = 0; i < DOT_COUNT; i++) {
            float drift = (float) (time * dotSpeed[i]);
            float yy = ((dotSeedY[i] - drift) % 1.0F + 1.0F) % 1.0F;
            int x = panelX + 6 + (int) (dotSeedX[i] * (panelW - 12)) + (int) (Math.sin(time * 0.6 + dotPhase[i]) * 3.0D);
            int y = panelY + 6 + (int) (yy * (panelH - 12));
            int alpha = 0x0C + (int) (0x14 * (0.5D + 0.5D * Math.sin(time * 0.8 + dotPhase[i])));
            graphics.fill(x, y, x + 2, y + 2, (alpha << 24) | 0x66CCFF);
        }
    }

    private void renderHeader(GuiGraphics graphics, double time) {
        graphics.pose().pushPose();
        graphics.pose().scale(1.25F, 1.25F, 1.0F);
        graphics.drawString(font, title.getVisualOrderText(), (panelX + 12) / 1.25F, (panelY + 9) / 1.25F, ACCENT, false);
        graphics.pose().popPose();

        int titleW = (int) (font.width(title) * 1.25F);
        int lineY = panelY + 24;
        graphics.fill(panelX + 12, lineY, panelX + 12 + titleW, lineY + 1, ACCENT);
        graphics.fill(panelX + 12 + titleW, lineY, panelX + 12 + titleW + 26, lineY + 1, ACCENT_DARK);

        int waveEnd = panelX + panelW - 14;
        int waveStart = Math.max(panelX + 12 + titleW + 34, waveEnd - 150);
        int centerY = panelY + 14;
        for (int x = waveStart; x < waveEnd; x += 3) {
            float progress = (x - waveStart) / (float) (waveEnd - waveStart);
            int y = centerY + (int) (Math.sin(x * 0.09 + time * 2.2) * 3.5D * progress);
            int alpha = 0x18 + (int) (0x78 * progress);
            graphics.fill(x, y, x + 2, y + 2, (alpha << 24) | 0x66CCFF);
        }
    }

    private void renderRows(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Row hovered = hoveredRow(mouseX, mouseY);
        if (hovered != null) {
            graphics.fill(contentX - 6, hovered.y - 1, contentRight + 1, hovered.y + ROW_HEIGHT - 3, ROW_HOVER);
        }
        for (Row row : rows) {
            if (row.y + ROW_HEIGHT < contentTop || row.y > contentBottom) {
                continue;
            }
            row.control.render(graphics, mouseX, mouseY, partialTick);
            Component status = row.status == null ? null : row.status.get();
            int labelY = row.y + (row.labelAbove ? 0 : status != null ? 3 : 8);
            int sideWidth = row.control.getX() - contentX - 6;
            int labelWidth = row.labelAbove ? contentRight - contentX : sideWidth;
            graphics.drawString(font, fit(row.label, labelWidth), contentX, labelY, row.control.active ? TEXT : TEXT_DIM);
            if (status != null) {
                graphics.drawString(font, fit(status, sideWidth), contentX, row.y + 14, TEXT_DIM);
            }
            if (row.valueText != null) {
                String value = row.valueText.get();
                graphics.drawString(font, value, contentRight - font.width(value), row.control.getY() + 2,
                        row.control.active ? ACCENT_SOFT : TEXT_DIM);
            }
        }
    }

    private String fit(Component text, int maxWidth) {
        return font.plainSubstrByWidth(text.getString(), Math.max(0, maxWidth));
    }

    private void renderTabNote(GuiGraphics graphics) {
        Component note = tabNote();
        if (note == null) {
            return;
        }
        int y = contentTop + noteOffset() + rows.size() * ROW_HEIGHT - scrollY + 2;
        renderLines(graphics, note, TEXT_DIM, y);
    }

    /** 列表底部的页签说明；layoutRows 计算可滚动高度时也要算上它，否则行数多的页签滚到底也看不到。 */
    private Component tabNote() {
        return switch (tab) {
            case AFTERIMAGE -> tr("note.afterimage");
            case AUDIO -> tr("note.audio");
            case PERFORMANCE -> tr("note.performance");
            default -> null;
        };
    }

    private void renderLines(GuiGraphics graphics, Component note, int color, int startY) {
        int y = startY;
        for (FormattedCharSequence line : font.split(note, contentRight - contentX)) {
            graphics.drawString(font, line, contentX, y, color);
            y += 10;
        }
    }

    private void renderCenteredNote(GuiGraphics graphics, Component note) {
        List<FormattedCharSequence> lines = font.split(note, contentRight - contentX - 20);
        int centerX = (contentX + contentRight) / 2;
        int y = (contentTop + contentBottom) / 2 - lines.size() * 5;
        for (FormattedCharSequence line : lines) {
            graphics.drawCenteredString(font, line, centerX, y, TEXT_DIM);
            y += 10;
        }
    }

    private void renderScrollbar(GuiGraphics graphics) {
        if (maxScroll <= 0) {
            return;
        }
        int trackX = contentRight + 4;
        int trackH = contentBottom - contentTop;
        graphics.fill(trackX, contentTop, trackX + 2, contentBottom, 0xFF1C2A40);
        int thumbH = Math.max(12, trackH * trackH / (trackH + maxScroll));
        int thumbY = contentTop + (trackH - thumbH) * scrollY / maxScroll;
        graphics.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, ACCENT_DARK);
    }

    private void renderTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        Row hovered = hoveredRow(mouseX, mouseY);
        if (hovered == null) {
            return;
        }
        Component tip = hovered == trailColorRow ? switch (TrailConfig.effectiveColorMode()) {
            case DYE -> tr("opt.trail_color.dye_tip");
            case SOLID -> tr("opt.trail_color.solid_tip");
            case GRADIENT -> tr("opt.trail_color.gradient_tip");
            case LEGACY -> null;
        } : hovered.tip;
        if (tip != null) {
            int tipWidth = Math.min(220, Math.max(1, width - 16));
            graphics.renderTooltip(font, font.split(tip, tipWidth), mouseX, mouseY);
        }
    }

    private Row hoveredRow(int mouseX, int mouseY) {
        if (mouseX < contentX - 6 || mouseX > contentRight || mouseY < contentTop || mouseY >= contentBottom) {
            return null;
        }
        for (Row row : rows) {
            if (mouseY >= row.y && mouseY < row.y + ROW_HEIGHT - 2) {
                return row;
            }
        }
        return null;
    }

    private static Component tabLabel(Tab tab) {
        return switch (tab) {
            case VISUALS -> tr("tab.visuals");
            case AFTERIMAGE -> tr("tab.afterimage");
            case AUDIO -> tr("tab.audio");
            case PERFORMANCE -> tr("tab.performance");
            case ACTIVATION -> tr("tab.activation");
        };
    }

    private abstract class OptionWidget extends AbstractWidget {
        private final boolean clipToContent;

        OptionWidget(int x, int y, int width, int height, Component message, boolean clipToContent) {
            super(x, y, width, height, message);
            this.clipToContent = clipToContent;
        }

        protected boolean withinContent(double mouseY) {
            return !clipToContent || (mouseY >= contentTop && mouseY < contentBottom);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (!withinContent(mouseY)) {
                return false;
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }

    private abstract class PressControl extends OptionWidget {
        PressControl(int x, int y, int width, int height, Component message, boolean clipToContent) {
            super(x, y, width, height, message, clipToContent);
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (active && visible && isFocused() && CommonInputs.selected(keyCode)) {
                playDownSound(Minecraft.getInstance().getSoundManager());
                onClick(getX() + getWidth() / 2.0D, getY() + getHeight() / 2.0D);
                return true;
            }
            return false;
        }
    }

    private final class TabButton extends PressControl {
        private final Tab target;

        TabButton(int x, int y, int width, int height, Tab target) {
            super(x, y, width, height, tabLabel(target), false);
            this.target = target;
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            selectTab(target);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean selected = tab == target;
            if (selected) {
                graphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), 0xFF16283F);
                graphics.fill(getX(), getY(), getX() + 2, getY() + getHeight(), ACCENT);
            } else if (isHoveredOrFocused()) {
                graphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), 0xFF131F30);
            }
            graphics.drawString(font, fit(getMessage(), getWidth() - 12), getX() + 8,
                    getY() + getHeight() / 2 - 4, selected ? ACCENT : TEXT_DIM);
        }
    }

    private final class ActionButton extends PressControl {
        private final boolean primary;
        private final Runnable action;

        ActionButton(int x, int y, int width, int height, Component label, boolean primary, boolean clipToContent, Runnable action) {
            super(x, y, width, height, label, clipToContent);
            this.primary = primary;
            this.action = action;
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            action.run();
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            drawActionButton(graphics, font, getMessage(), getX(), getY(), getWidth(), getHeight(),
                    primary, active, isHoveredOrFocused());
        }
    }

    static void drawActionButton(GuiGraphics graphics, Font font, Component label, int x, int y, int width, int height,
                                 boolean primary, boolean active, boolean hovered) {
        int bg = !active ? DISABLED_BG
                : primary ? (hovered ? ACCENT : ACCENT_DARK) : (hovered ? SLOT_BG_HOVER : SLOT_BG);
        int textColor = !active ? TEXT_DIM : primary ? 0xFF0B2233 : TEXT;
        graphics.fill(x, y, x + width, y + height, bg);
        graphics.fill(x, y, x + width, y + 1, primary ? 0x44FFFFFF : 0x22FFFFFF);
        String text = font.plainSubstrByWidth(label.getString(), Math.max(0, width - 8));
        graphics.drawCenteredString(font, text, x + width / 2, y + height / 2 - 4, textColor);
    }

    private final class PillToggle extends PressControl {
        private final BooleanSupplier getter;
        private final Consumer<Boolean> setter;
        private float knob;
        private long lastFrame;

        PillToggle(int x, int y, BooleanSupplier getter, Consumer<Boolean> setter) {
            super(x, y, 36, 14, Component.empty(), true);
            this.getter = getter;
            this.setter = setter;
            this.knob = getter.getAsBoolean() ? 1.0F : 0.0F;
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            setter.accept(!getter.getAsBoolean());
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean on = getter.getAsBoolean();
            long now = Util.getMillis();
            if (lastFrame != 0L) {
                float dt = Math.min(0.1F, (now - lastFrame) / 1000.0F);
                knob += ((on ? 1.0F : 0.0F) - knob) * Math.min(1.0F, dt * 14.0F);
            }
            lastFrame = now;

            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            int bg = !active ? DISABLED_BG : on ? ACCENT_DARK : isHoveredOrFocused() ? 0xFF3A4C6B : 0xFF2C3A52;
            graphics.fill(x + 1, y, x + w - 1, y + h, bg);
            graphics.fill(x, y + 1, x + w, y + h - 1, bg);
            if (on && active) {
                graphics.fill(x + 1, y + 1, x + w - 1, y + 2, 0x30FFFFFF);
            }
            int knobW = 8;
            int knobX = x + 2 + Math.round(knob * (w - 4 - knobW));
            int knobColor = active ? 0xFFF2F9FF : 0xFF8A97A8;
            graphics.fill(knobX + 1, y + 2, knobX + knobW - 1, y + h - 2, knobColor);
            graphics.fill(knobX, y + 3, knobX + knobW, y + h - 3, knobColor);
        }
    }

    private final class AccentSlider extends OptionWidget {
        private final double min;
        private final double max;
        private final double step;
        private final DoubleSupplier getter;
        private final DoubleConsumer setter;
        private boolean dragging;

        AccentSlider(int x, int y, int width, double min, double max, double step,
                     DoubleSupplier getter, DoubleConsumer setter) {
            super(x, y, width, 14, Component.empty(), true);
            this.min = min;
            this.max = max;
            this.step = step;
            this.getter = getter;
            this.setter = setter;
        }

        private void setFromMouse(double mouseX) {
            double t = Mth.clamp((mouseX - getX()) / (double) getWidth(), 0.0D, 1.0D);
            double value = min + t * (max - min);
            value = Math.round(value / step) * step;
            value = Mth.clamp(value, min, max);
            if (Math.abs(value - getter.getAsDouble()) > 1.0E-9D) {
                setter.accept(value);
            }
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            dragging = true;
            setFromMouse(mouseX);
        }

        @Override
        protected void onDrag(double mouseX, double mouseY, double dragX, double dragY) {
            if (dragging) {
                setFromMouse(mouseX);
            }
        }

        @Override
        public boolean mouseReleased(double mouseX, double mouseY, int button) {
            if (dragging && button == 0) {
                dragging = false;
                return true;
            }
            return super.mouseReleased(mouseX, mouseY, button);
        }

        @Override
        public void setFocused(boolean focused) {
            super.setFocused(focused);
            if (!focused) {
                dragging = false;
            }
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            double value = Mth.clamp(getter.getAsDouble(), min, max);
            int fillW = (int) Math.round((value - min) / (max - min) * w);
            int trackColor = !active ? DISABLED_BG
                    : isHoveredOrFocused() || dragging ? 0xFF33486A : TRACK;
            graphics.fill(x, y + 5, x + w, y + 9, trackColor);
            graphics.fill(x, y + 6, x + w, y + 8, 0xFF1B2942);
            if (fillW > 0 && active) {
                graphics.fill(x, y + 5, x + fillW, y + 9, ACCENT_DARK);
                graphics.fill(x, y + 6, x + fillW, y + 8, ACCENT);
            }
            int knobX = x + Mth.clamp(fillW, 1, w - 5);
            int knobColor = active ? 0xFFF2F9FF : 0xFF8A97A8;
            graphics.fill(knobX, y + 2, knobX + 4, y + 12, knobColor);
            graphics.fill(knobX + 1, y + 3, knobX + 3, y + 11, active ? ACCENT_DARK : 0xFF5A6B80);
        }
    }

    /** 显示绑定的颜色与来源，点击打开同一个 HSV 调色盘。 */
    private class ColorSwatch extends PressControl {
        private final ColorBinding binding;
        private final BooleanSupplier usesDye;

        ColorSwatch(int x, int y, int width, ColorBinding binding, BooleanSupplier usesDye) {
            super(x, y, width, 14, Component.empty(), true);
            this.binding = binding;
            this.usesDye = usesDye;
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            openColorPicker(this);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            graphics.fill(x, y, x + w, y + h, active ? (isHoveredOrFocused() ? SLOT_BG_HOVER : SLOT_BG) : 0xFF1A2230);
            graphics.fill(x, y + h - 1, x + w, y + h, active ? ACCENT_DARK : 0xFF2A3648);
            int color = (picker == this ? pickerRgb : binding.getter().getAsInt()) & 0xFFFFFF;
            int chip = h - 6;
            graphics.fill(x + 3, y + 2, x + 5 + chip, y + 4 + chip, 0xFF000000);
            graphics.fill(x + 4, y + 3, x + 4 + chip, y + 3 + chip, 0xFF000000 | color);
            boolean dye = (picker != this || pickerDrag == 0) && usesDye.getAsBoolean();
            Component label = dye ? tr("palette.dye_color") : Component.literal(hex(color));
            graphics.drawCenteredString(font, fit(label, w - chip - 12), x + (w + chip + 8) / 2, y + 3,
                    active ? TEXT : TEXT_DIM);
        }
    }

    private final class TrailColorControl extends ColorSwatch {
        TrailColorControl(int x) {
            super(x, 0, 116, TRAIL_PALETTE,
                    () -> TrailConfig.effectiveColorMode() == TrailConfig.TrailColorMode.DYE);
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            if (TrailConfig.effectiveColorMode() == TrailConfig.TrailColorMode.GRADIENT) {
                openGradientEditor();
            } else {
                super.onClick(mouseX, mouseY);
            }
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            if (TrailConfig.effectiveColorMode() == TrailConfig.TrailColorMode.GRADIENT) {
                drawActionButton(graphics, font, tr("gradient.edit"), getX(), getY(), getWidth(), getHeight(),
                        false, active, isHoveredOrFocused());
            } else {
                super.renderWidget(graphics, mouseX, mouseY, partialTick);
            }
        }
    }

    private final class CycleControl extends PressControl {
        private final List<Component> labels;
        private final IntSupplier getter;
        private final IntConsumer setter;

        CycleControl(int x, int y, int width, List<Component> labels, IntSupplier getter,
                     IntConsumer setter) {
            super(x, y, width, 14, Component.empty(), true);
            this.labels = labels;
            this.getter = getter;
            this.setter = setter;
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            setter.accept((getter.getAsInt() + 1) % labels.size());
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (active && visible && button == 1 && withinContent(mouseY) && clicked(mouseX, mouseY)) {
                playDownSound(Minecraft.getInstance().getSoundManager());
                setter.accept((getter.getAsInt() + labels.size() - 1) % labels.size());
                return true;
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            graphics.fill(x, y, x + w, y + h, active ? (isHoveredOrFocused() ? SLOT_BG_HOVER : SLOT_BG) : 0xFF1A2230);
            graphics.fill(x, y + h - 1, x + w, y + h, active ? ACCENT_DARK : 0xFF2A3648);
            Component label = labels.get(Mth.clamp(getter.getAsInt(), 0, labels.size() - 1));
            graphics.drawCenteredString(font, fit(label, w - 28), x + w / 2, y + 3, active ? TEXT : TEXT_DIM);
            int arrow = active ? ACCENT : 0xFF4A5B72;
            graphics.drawString(font, "<", x + 4, y + 3, arrow);
            graphics.drawString(font, ">", x + w - 8, y + 3, arrow);
        }
    }
}
