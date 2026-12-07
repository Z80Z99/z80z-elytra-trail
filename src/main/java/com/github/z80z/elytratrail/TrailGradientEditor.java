package com.github.z80z.elytratrail;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static com.github.z80z.elytratrail.TrailConfigScreen.ACCENT;
import static com.github.z80z.elytratrail.TrailConfigScreen.PANEL_BG;
import static com.github.z80z.elytratrail.TrailConfigScreen.PANEL_BORDER;
import static com.github.z80z.elytratrail.TrailConfigScreen.TEXT_DIM;
import static com.github.z80z.elytratrail.TrailConfigScreen.drawActionButton;
import static com.github.z80z.elytratrail.TrailConfigScreen.tr;

/** 只持有渐变草稿与色标交互；选中色标的颜色由共用 HSV 浮层修改。 */
final class TrailGradientEditor {
    static final int WIDTH = 236;
    static final int PICKER_X = (WIDTH - TrailConfigScreen.PICKER_W) / 2;
    static final int PICKER_Y = 79;
    private static final int FOOTER_Y = PICKER_Y + TrailConfigScreen.PICKER_H + 6;
    static final int HEIGHT = FOOTER_Y + 23;

    private static final int BAR_X = 14, BAR_Y = 34, BAR_SPAN = WIDTH - BAR_X * 2 - 1;
    private static final int HANDLE_Y = 48, HANDLE_H = 9, HANDLE_RADIUS = 5;
    private static final Button ADD = new Button(12, 59, 72, "add", false);
    private static final Button REMOVE = new Button(WIDTH - 84, 59, 72, "remove", false);
    private static final Button CANCEL = new Button(WIDTH - 132, FOOTER_Y, 56, "cancel", false);
    private static final Button APPLY = new Button(WIDTH - 68, FOOTER_Y, 56, "apply", true);

    enum Action { NONE, SELECTED, APPLY, CANCEL }

    private final Consumer<TrailGradient> preview;
    private TrailGradient draft;
    private int selected;
    private boolean draggingStop;
    private double dragOffset;

    TrailGradientEditor(TrailGradient initial, Consumer<TrailGradient> preview) {
        this.draft = initial;
        this.preview = preview;
    }

    TrailGradient draft() {
        return draft;
    }

    int selectedColor() {
        return selectedStop().rgb();
    }

    void setSelectedColor(int rgb) {
        replaceSelected(selectedStop().position(), rgb);
    }

    Action click(double x, double y) {
        if (APPLY.contains(x, y)) {
            return Action.APPLY;
        }
        if (CANCEL.contains(x, y)) {
            return Action.CANCEL;
        }
        if (ADD.contains(x, y) && canAdd()) {
            addStop();
            return Action.SELECTED;
        }
        if (REMOVE.contains(x, y) && canMoveOrRemove()) {
            List<TrailGradient.Stop> stops = new ArrayList<>(draft.stops());
            stops.remove(selected);
            update(stops); // 原下标改为选中右侧色标。
            return Action.SELECTED;
        }
        int hit = hitStop(x, y);
        if (hit < 0) {
            return Action.NONE;
        }
        boolean changed = selected != hit;
        selected = hit;
        draggingStop = canMoveOrRemove();
        dragOffset = x - stopX(selectedStop().position());
        return changed ? Action.SELECTED : Action.NONE;
    }

    void drag(double x) {
        if (draggingStop) {
            List<TrailGradient.Stop> stops = draft.stops();
            int position = (int) Math.round((x - dragOffset - BAR_X) * 100 / BAR_SPAN);
            position = Mth.clamp(position, stops.get(selected - 1).position() + 1, stops.get(selected + 1).position() - 1);
            replaceSelected(position, selectedColor());
        }
    }

    void release() {
        draggingStop = false;
    }

    private boolean canAdd() {
        return draft.stops().size() < TrailGradient.MAX_STOPS;
    }

    private boolean canMoveOrRemove() {
        return selected > 0 && selected < draft.stops().size() - 1;
    }

    private TrailGradient.Stop selectedStop() {
        return draft.stops().get(selected);
    }

    private void addStop() {
        List<TrailGradient.Stop> stops = new ArrayList<>(draft.stops());
        int widest = 0;
        int position = 0;
        for (int i = 1; i < stops.size(); i++) {
            int left = stops.get(i - 1).position();
            int gap = stops.get(i).position() - left;
            if (gap > widest) {
                widest = gap;
                position = left + gap / 2;
                selected = i;
            }
        }
        // 插入时取该位置的预览色，用户可再使用 HSV 调整。
        stops.add(selected, new TrailGradient.Stop(position, draft.sample(position / 100.0D)));
        update(stops);
    }

    private void replaceSelected(int position, int rgb) {
        TrailGradient.Stop replacement = new TrailGradient.Stop(position, rgb);
        if (!replacement.equals(selectedStop())) {
            List<TrailGradient.Stop> stops = new ArrayList<>(draft.stops());
            stops.set(selected, replacement);
            update(stops);
        }
    }

    private void update(List<TrailGradient.Stop> stops) {
        draft = new TrailGradient(stops);
        preview.accept(draft);
    }

    private static int stopX(int position) {
        return BAR_X + Math.round(position * BAR_SPAN / 100.0F);
    }

    private int hitStop(double x, double y) {
        if (y < BAR_Y || y >= HANDLE_Y + HANDLE_H + 1) {
            return -1;
        }
        // 紧邻的色标按中心距离命中，不按绘制顺序吞掉另一个色标。
        int hit = -1;
        double best = HANDLE_RADIUS + 1;
        for (int i = 0; i < draft.stops().size(); i++) {
            double distance = Math.abs(x - stopX(draft.stops().get(i).position()));
            if (distance < best) {
                hit = i;
                best = distance;
            }
        }
        return hit;
    }

    void render(GuiGraphics graphics, Font font, double mouseX, double mouseY) {
        graphics.fill(0, 0, WIDTH, HEIGHT, PANEL_BORDER);
        graphics.fill(1, 1, WIDTH - 1, HEIGHT - 1, PANEL_BG);
        graphics.drawCenteredString(font, tr("gradient.edit"), WIDTH / 2, 8, ACCENT);
        graphics.drawString(font, tr("gradient.head"), BAR_X, 22, TEXT_DIM);
        var tail = tr("gradient.tail");
        graphics.drawString(font, tail, BAR_X + BAR_SPAN + 1 - font.width(tail), 22, TEXT_DIM);

        graphics.fill(BAR_X - 1, BAR_Y - 1, BAR_X + BAR_SPAN + 2, BAR_Y + 12, PANEL_BORDER);
        for (int i = 0; i <= BAR_SPAN; i++) {
            int color = 0xFF000000 | draft.sample(i / (double) BAR_SPAN);
            graphics.fill(BAR_X + i, BAR_Y, BAR_X + i + 1, BAR_Y + 11, color);
        }
        int hoveredStop = hitStop(mouseX, mouseY);
        for (int i = 0; i < draft.stops().size(); i++) {
            if (i != selected) {
                renderHandle(graphics, i, i == hoveredStop ? 0xFFFFFFFF : TEXT_DIM);
            }
        }
        renderHandle(graphics, selected, ACCENT);
        graphics.drawCenteredString(font, selectedStop().position() + "%", WIDTH / 2, 63, ACCENT);
        ADD.render(graphics, font, mouseX, mouseY, canAdd());
        REMOVE.render(graphics, font, mouseX, mouseY, canMoveOrRemove());
        CANCEL.render(graphics, font, mouseX, mouseY, true);
        APPLY.render(graphics, font, mouseX, mouseY, true);
    }

    private void renderHandle(GuiGraphics graphics, int index, int border) {
        TrailGradient.Stop stop = draft.stops().get(index);
        int x = stopX(stop.position());
        graphics.fill(x, BAR_Y + 8, x + 1, HANDLE_Y, border);
        graphics.fill(x - 4, HANDLE_Y, x + 5, HANDLE_Y + HANDLE_H, border);
        graphics.fill(x - 3, HANDLE_Y + 1, x + 4, HANDLE_Y + HANDLE_H - 1, 0xFF000000 | stop.rgb());
    }

    private record Button(int x, int y, int width, String key, boolean primary) {
        private static final int HEIGHT = 16;

        boolean contains(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + HEIGHT;
        }

        void render(GuiGraphics graphics, Font font, double mouseX, double mouseY, boolean active) {
            drawActionButton(graphics, font, tr("gradient." + key), x, y, width, HEIGHT,
                    primary, active, contains(mouseX, mouseY));
        }
    }
}
