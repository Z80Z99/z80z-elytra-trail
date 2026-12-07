package com.github.z80z.elytratrail;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientTrailPaletteSync {
    private static final Map<Integer, RemoteGradient> REMOTE_GRADIENTS = new HashMap<>();
    private static Connection activeConnection;
    private static ClientLevel activeLevel;
    private static SentOverride lastSent;
    private static int latestServerColor = TrailServerEvents.DEFAULT_COLOR;
    private static int previewColor = -1;
    private static TrailGradient gradientPreview;
    private static String savedGradientText;
    private static TrailGradient parsedGradient;

    private record RemoteGradient(UUID uuid, TrailGradient gradient) {
    }

    private record SentOverride(int color, TrailGradient gradient) {
    }

    private ClientTrailPaletteSync() {
    }

    /** 仅本机取色；需要单个 RGB 的调用方使用渐变头色。 */
    static int renderColor(int serverColor) {
        if (previewColor >= 0) {
            return previewColor;
        }
        if (gradientPreview != null) {
            return gradientPreview.headColor();
        }
        return switch (TrailConfig.effectiveColorMode()) {
            case LEGACY, SOLID -> {
                int savedColor = TrailConfig.TRAIL_COLOR.get();
                yield savedColor >= 0 ? savedColor : serverColor;
            }
            case GRADIENT -> {
                TrailGradient gradient = savedGradient();
                yield gradient != null ? gradient.headColor() : serverColor;
            }
            case DYE -> serverColor;
        };
    }

    static TrailGradient renderGradient(AbstractClientPlayer player) {
        Minecraft minecraft = Minecraft.getInstance();
        if (player == minecraft.player) {
            if (gradientPreview != null) {
                return gradientPreview;
            }
            return previewColor < 0 && TrailConfig.effectiveColorMode() == TrailConfig.TrailColorMode.GRADIENT
                    ? savedGradient() : null;
        }
        if (player.isRemoved() || player.level() != activeLevel || activeLevel != minecraft.level) {
            return null;
        }
        RemoteGradient cached = REMOTE_GRADIENTS.get(player.getId());
        return cached != null && cached.uuid().equals(player.getUUID()) ? cached.gradient() : null;
    }

    static int pickerColor() {
        refreshConnection();
        return renderColor(latestServerColor);
    }

    static boolean isSyncAvailable() {
        Connection connection = currentConnection();
        return TrailNetwork.isPaletteSyncAvailable(connection)
                || (TrailConfig.effectiveColorMode() == TrailConfig.TrailColorMode.GRADIENT
                && TrailNetwork.isGradientSyncAvailable(connection));
    }

    static void preview(int rgb) {
        if (rgb >= 0 && rgb <= 0xFFFFFF) {
            refreshConnection();
            clearGradientPreview();
            previewColor = rgb;
        }
    }

    static void clearPreview() {
        previewColor = -1;
    }

    static void previewGradient(TrailGradient gradient) {
        refreshConnection();
        if (gradient != null) {
            clearPreview();
        }
        gradientPreview = gradient;
    }

    static void clearGradientPreview() {
        gradientPreview = null;
    }

    private static TrailGradient savedGradient() {
        String text = TrailConfig.TRAIL_GRADIENT.get();
        if (!Objects.equals(text, savedGradientText)) {
            savedGradientText = text;
            try {
                parsedGradient = TrailGradient.parse(text);
            } catch (IllegalArgumentException invalidConfig) {
                parsedGradient = null;
            }
        }
        return parsedGradient;
    }

    static void acceptState(Connection source, TrailNetwork.TrailStatePacket packet) {
        if (source == null || source != refreshConnection()) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null && player.getId() == packet.entityId()) {
            // 保留本人最近的广播色，不受渲染状态超时淘汰影响。
            latestServerColor = packet.color();
        }
        ClientTrailManager.accept(packet);
    }

    static void acceptGradient(Connection source, int entityId, UUID uuid, TrailGradient gradient) {
        if (source == null || source != refreshConnection() || activeLevel == null
                || !(activeLevel.getEntity(entityId) instanceof AbstractClientPlayer player)
                || player instanceof LocalPlayer || !player.getUUID().equals(uuid)) {
            return;
        }
        if (gradient == null) {
            removeGradient(entityId, uuid);
        } else {
            REMOTE_GRADIENTS.put(entityId, new RemoteGradient(uuid, gradient));
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Connection connection = refreshConnection();
        if (connection == null || activeLevel == null || !TrailConfig.CLIENT_SPEC.isLoaded()) {
            return;
        }
        syncSavedColor(connection);
    }

    private static void syncSavedColor(Connection connection) {
        boolean sync = TrailConfig.SYNC_TRAIL_COLOR.get();
        if (!sync && lastSent == null) {
            return; // 本次连接从未同步，无须发送清除。
        }

        // 只读已提交的配置：草稿不会进入任何出站包。
        TrailGradient gradient = null;
        int color = -1;
        if (sync) {
            switch (TrailConfig.effectiveColorMode()) {
                case GRADIENT -> {
                    TrailGradient saved = savedGradient();
                    if (saved != null) {
                        if (TrailNetwork.isGradientSyncAvailable(connection)) {
                            gradient = saved;
                        } else {
                            color = saved.headColor();
                        }
                    }
                }
                case LEGACY, SOLID -> color = TrailConfig.TRAIL_COLOR.get();
                case DYE -> { }
            }
        }
        if (color >= 0 && !TrailNetwork.isPaletteSyncAvailable(connection)) {
            color = -1;
        }
        if (lastSent != null && lastSent.color() == color && Objects.equals(lastSent.gradient(), gradient)) {
            return;
        }
        // 有新覆盖时服务器原子替换；恢复染料时只清除前一种覆盖。
        boolean viaGradient = gradient != null || (color == -1 && lastSent != null && lastSent.gradient() != null);
        boolean sent = viaGradient ? TrailNetwork.trySendGradient(connection, gradient)
                : TrailNetwork.trySendPaletteColor(connection, color);
        if (sent) {
            lastSent = new SentOverride(color, gradient);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        resetConnection(null);
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel level && level == activeLevel) {
            resetLevel(null);
        }
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof AbstractClientPlayer player && event.getLevel() == activeLevel) {
            removeGradient(player.getId(), player.getUUID());
        }
    }

    private static void removeGradient(int entityId, UUID uuid) {
        RemoteGradient cached = REMOTE_GRADIENTS.get(entityId);
        if (cached != null && cached.uuid().equals(uuid)) {
            REMOTE_GRADIENTS.remove(entityId);
        }
    }

    private static Connection currentConnection() {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (listener == null) {
            return null;
        }
        Connection connection = listener.getConnection();
        return connection.isConnected() ? connection : null;
    }

    private static Connection refreshConnection() {
        Connection connection = currentConnection();
        if (connection != activeConnection) {
            resetConnection(connection);
        }
        ClientLevel level = connection == null ? null : Minecraft.getInstance().level;
        if (level != activeLevel) {
            resetLevel(level);
        }
        return connection;
    }

    private static void resetConnection(Connection connection) {
        activeConnection = connection;
        lastSent = null;
        latestServerColor = TrailServerEvents.DEFAULT_COLOR;
        resetLevel(null);
    }

    private static void resetLevel(ClientLevel level) {
        activeLevel = level;
        REMOTE_GRADIENTS.clear();
        clearPreview();
        clearGradientPreview();
    }
}
