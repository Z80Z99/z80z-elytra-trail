package com.github.z80z.elytratrail;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class TrailServerEvents {
    public static final String COLOR_TAG = GeneratedMod.MOD_ID + ":trail_color";
    private static final String ROCKET_TICKS_TAG = GeneratedMod.MOD_ID + ":rocket_ticks";
    static final int DEFAULT_COLOR = DyeColor.LIGHT_BLUE.getFireworkColor();

    /** 激活期间的心跳间隔（tick）；客户端收到上次状态后宽限 30 刻，远大于此间隔。 */
    private static final int HEARTBEAT_TICKS = 6;

    /** 每个玩家上次已发送的状态；只在状态跳变或心跳到期时发包，避免对不滑翔的玩家持续广播。 */
    private static final Map<UUID, SentState> SENT = new HashMap<>();
    /** 服务端线程独占；每个会话至多一种覆盖，重生保留而重连不继承。 */
    private static final Map<ServerGamePacketListenerImpl, ColorOverride> COLOR_OVERRIDES = new HashMap<>();
    /** 跟踪事件维护支持渐变通道的观察者；按实例区分重生时复用 ID 的玩家。 */
    private static final Map<ServerPlayer, Set<ServerPlayer>> GRADIENT_TRACKERS = new IdentityHashMap<>();

    private record SentState(boolean active, boolean rocketBoost, int color, long tick) {
    }

    private record ColorOverride(int color, TrailGradient gradient) {
    }

    private TrailServerEvents() {
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.player.level().isClientSide()) {
            return;
        }

        int rocketTicks = event.player.getPersistentData().getInt(ROCKET_TICKS_TAG);
        if (rocketTicks > 0) {
            event.player.getPersistentData().putInt(ROCKET_TICKS_TAG, rocketTicks - 1);
        }

        if (!(event.player instanceof ServerPlayer serverPlayer)) {
            return;
        }

        boolean rocketBoost = rocketTicks > 0;
        double speed = serverPlayer.getDeltaMovement().length() * 20.0D;
        boolean active = shouldShowTrail(serverPlayer.isFallFlying(), speed, rocketBoost);
        ColorOverride override = COLOR_OVERRIDES.get(serverPlayer.connection);
        int color = override != null ? override.color() : dyeColor(serverPlayer);

        // 状态跳变立即发包；激活期间按心跳间隔续发；不活跃且已通知过则静默。
        SentState sent = SENT.get(serverPlayer.getUUID());
        boolean changed = sent == null || sent.active() != active
                || sent.rocketBoost() != rocketBoost || sent.color() != color;
        boolean heartbeatDue = active && sent != null && serverPlayer.tickCount - sent.tick() >= HEARTBEAT_TICKS;
        if (!changed && !heartbeatDue) {
            return;
        }

        SENT.put(serverPlayer.getUUID(), new SentState(active, rocketBoost, color, serverPlayer.tickCount));
        TrailNetwork.sendToTracking(serverPlayer,
                new TrailNetwork.TrailStatePacket(serverPlayer.getId(), active, rocketBoost, speed, color));
    }

    private static int dyeColor(ServerPlayer player) {
        return player.getPersistentData().contains(COLOR_TAG)
                ? player.getPersistentData().getInt(COLOR_TAG)
                : DEFAULT_COLOR;
    }

    static void setPaletteOverride(ServerPlayer sender, int color) {
        if (!isActiveSession(sender)) {
            return;
        }
        if (color == -1) {
            clearOverride(sender, false);
        } else {
            updateOverride(sender, new ColorOverride(color, null));
        }
    }

    static void setGradientOverride(ServerPlayer sender, TrailGradient gradient) {
        if (!isActiveSession(sender)) {
            return;
        }
        if (gradient == null) {
            clearOverride(sender, true);
        } else {
            updateOverride(sender, new ColorOverride(gradient.headColor(), gradient));
        }
    }

    private static boolean isActiveSession(ServerPlayer sender) {
        // 退出后仍可能有排队的包，不能重新创建会话覆盖。
        return sender.connection != null && sender.connection.connection.isConnected()
                && sender.server.getPlayerList().getPlayer(sender.getUUID()) == sender;
    }

    private static void clearOverride(ServerPlayer sender, boolean gradient) {
        ColorOverride current = COLOR_OVERRIDES.get(sender.connection);
        if (current != null && (current.gradient() != null) == gradient) {
            updateOverride(sender, null);
        }
    }

    private static void updateOverride(ServerPlayer player, ColorOverride override) {
        ColorOverride previous = override == null ? COLOR_OVERRIDES.remove(player.connection)
                : COLOR_OVERRIDES.put(player.connection, override);
        TrailGradient oldGradient = previous == null ? null : previous.gradient();
        TrailGradient newGradient = override == null ? null : override.gradient();
        if (!Objects.equals(oldGradient, newGradient)) {
            for (ServerPlayer tracker : GRADIENT_TRACKERS.getOrDefault(player, Set.of())) {
                TrailNetwork.sendGradientState(tracker, player, newGradient);
            }
        }
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer tracker) || !(event.getTarget() instanceof ServerPlayer target)
                || tracker.connection == null || !TrailNetwork.isGradientSyncAvailable(tracker.connection.connection)) {
            return;
        }
        GRADIENT_TRACKERS.computeIfAbsent(target, ignored -> Collections.newSetFromMap(new IdentityHashMap<>()))
                .add(tracker);
        ColorOverride override = COLOR_OVERRIDES.get(target.connection);
        if (override != null && override.gradient() != null) {
            TrailNetwork.sendGradientState(tracker, target, override.gradient());
        }
    }

    @SubscribeEvent
    public static void onStopTracking(PlayerEvent.StopTracking event) {
        if (event.getEntity() instanceof ServerPlayer tracker && event.getTarget() instanceof ServerPlayer target) {
            Set<ServerPlayer> trackers = GRADIENT_TRACKERS.get(target);
            if (trackers != null && trackers.remove(tracker) && trackers.isEmpty()) {
                GRADIENT_TRACKERS.remove(target);
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SENT.remove(event.getEntity().getUUID());
        if (event.getEntity() instanceof ServerPlayer player) {
            COLOR_OVERRIDES.remove(player.connection);
            GRADIENT_TRACKERS.remove(player);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SENT.clear();
        COLOR_OVERRIDES.clear();
        GRADIENT_TRACKERS.clear();
    }

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (event.getLevel().isClientSide()) {
            return;
        }

        ItemStack stack = event.getItemStack();
        if (stack.getItem() instanceof DyeItem dyeItem) {
            int color = dyeItem.getDyeColor().getFireworkColor();
            event.getEntity().getPersistentData().putInt(COLOR_TAG, color);
            event.getEntity().displayClientMessage(
                    Component.translatable("message.z80z_elytra_trail.color_set",
                            Component.translatable("color.minecraft." + dyeItem.getDyeColor().getName())), true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
            return;
        }

        if (stack.is(Items.FIREWORK_ROCKET) && event.getEntity().isFallFlying()) {
            event.getEntity().getPersistentData().putInt(ROCKET_TICKS_TAG, TrailConfig.ROCKET_MEMORY_TICKS.get());
        }
    }

    private static boolean shouldShowTrail(boolean fallFlying, double speed, boolean rocketBoost) {
        if (!fallFlying) {
            return false;
        }
        return switch (TrailConfig.ACTIVATION_MODE.get()) {
            case GLIDE -> speed > TrailConfig.GLIDE_SPEED.get();
            case HIGH_SPEED -> speed > TrailConfig.HIGH_SPEED.get();
            case ROCKET_ONLY -> rocketBoost;
            case CUSTOM -> speed > TrailConfig.CUSTOM_SPEED.get()
                    && (!TrailConfig.CUSTOM_REQUIRES_ROCKET.get() || rocketBoost);
        };
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (event.getOriginal().getPersistentData().contains(COLOR_TAG)) {
            event.getEntity().getPersistentData().putInt(COLOR_TAG,
                    event.getOriginal().getPersistentData().getInt(COLOR_TAG));
        }
    }
}
