package com.github.z80z.elytratrail;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.ElytraOnPlayerSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.client.event.sound.SoundEngineLoadEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** 自己的风声跟随本地滑翔；附近玩家的风声沿用拖尾状态，作为位置声播放。 */
@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientWindAudio {
    private static final ResourceLocation WIND_ID = ResourceLocation.fromNamespaceAndPath(GeneratedMod.MOD_ID, "elytra_wind");
    private static final SoundEvent WIND = SoundEvent.createVariableRangeEvent(WIND_ID);
    private static final int REMOTE_LIMIT = 4;
    private static final double REMOTE_RANGE_SQR = 24.0D * 24.0D;
    private static final int RELEASE_TICKS = 10;
    private static final int RETRY_TICKS = 20;
    private static final float SELF_GAIN = 0.76F;
    private static final float REMOTE_GAIN = 0.36F;

    private static final Map<AbstractClientPlayer, WindLoop> REMOTE = new IdentityHashMap<>();
    private static ClientLevel level;
    private static LocalPlayer player;
    private static WindLoop self;
    private static ElytraOnPlayerSoundInstance vanilla;
    private static boolean ownsFlight;
    private static boolean foreignFlight;
    private static volatile boolean engineReloaded;

    private ClientWindAudio() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlaySound(PlaySoundEvent event) {
        SoundInstance original = event.getOriginalSound();
        if (!(original instanceof ElytraOnPlayerSoundInstance elytra)
                || original.getClass() != ElytraOnPlayerSoundInstance.class
                || !original.getLocation().equals(SoundEvents.ELYTRA_FLYING.getLocation())) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        SoundManager sounds = minecraft.getSoundManager();
        syncContext(minecraft, sounds);
        if (!isGliding()) {
            return;
        }

        // 先让其他监听器处理；不重新播放或屏蔽它们已经接管的风声。
        if (event.getSound() != original) {
            foreignFlight = true;
            ownsFlight = false;
            vanilla = null;
            stopSelf(sounds);
            return;
        }
        if (foreignFlight || !enabled(sounds)) {
            vanilla = elytra;
            return;
        }

        takeOver(sounds);
        long now = level.getGameTime();
        float gain = windGain(minecraft);
        if (gain <= 0.0F || self != null && !self.finished(sounds, now)) {
            event.setSound(null);
        } else {
            stopSelf(sounds);
            self = new WindLoop(player, true, now);
            self.target(selfSpeed(), gain * SELF_GAIN);
            event.setSound(self);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        SoundManager sounds = minecraft.getSoundManager();
        syncContext(minecraft, sounds);
        if (level == null || player == null || minecraft.isPaused()) {
            return;
        }

        boolean enabled = enabled(sounds);
        float gain = enabled ? windGain(minecraft) : 0.0F;
        long now = level.getGameTime();
        tickSelf(sounds, minecraft, enabled, gain, now);
        if (gain > 0.0F) {
            tickRemote(sounds, minecraft, gain, now);
        } else {
            stopRemote(sounds);
        }
    }

    private static void syncContext(Minecraft minecraft, SoundManager sounds) {
        if (engineReloaded) {
            // 声音引擎已经清空旧声道。保留本次飞行归属，下一次未暂停的 tick 再恢复。
            engineReloaded = false;
            self = null;
            vanilla = null;
            REMOTE.clear();
        }
        if (level != minecraft.level || player != minecraft.player) {
            stopSelf(sounds);
            stopRemote(sounds);
            level = minecraft.level;
            player = minecraft.player;
            vanilla = null;
            ownsFlight = false;
            foreignFlight = false;
        }
    }

    private static boolean enabled(SoundManager sounds) {
        return TrailConfig.CLIENT_SPEC.isLoaded() && TrailConfig.WIND_SOUND.get() && sounds.getSoundEvent(WIND_ID) != null;
    }

    private static boolean mixerAudible(Minecraft minecraft) {
        return minecraft.options.getSoundSourceVolume(SoundSource.MASTER) > 0.0F
                && minecraft.options.getSoundSourceVolume(SoundSource.PLAYERS) > 0.0F;
    }

    private static float windGain(Minecraft minecraft) {
        return mixerAudible(minecraft) ? TrailConfig.WIND_VOLUME.get() / 100.0F : 0.0F;
    }

    private static boolean isGliding() {
        return level != null && player != null && player.isAlive() && !player.isSpectator() && player.isFallFlying();
    }

    private static double selfSpeed() {
        return player.getDeltaMovement().length() * 20.0D;
    }

    private static void takeOver(SoundManager sounds) {
        if (vanilla != null) {
            sounds.stop(vanilla);
            vanilla = null;
        }
        ownsFlight = true;
    }

    private static void tickSelf(SoundManager sounds, Minecraft minecraft, boolean enabled, float gain, long now) {
        if (self != null && self.finished(sounds, now)) {
            stopSelf(sounds);
        }
        if (!isGliding()) {
            vanilla = null;
            ownsFlight = false;
            foreignFlight = false;
            if (self != null) {
                if (gain > 0.0F) {
                    self.release();
                } else {
                    stopSelf(sounds);
                }
            }
            return;
        }
        if (!enabled) {
            stopSelf(sounds);
            // 原版只在起飞时发起播放；关掉已接管的风声时，飞行中只补回一次。
            if (ownsFlight && mixerAudible(minecraft)) {
                ownsFlight = false;
                if (vanilla == null || vanilla.isStopped() || !sounds.isActive(vanilla)) {
                    sounds.play(new ElytraOnPlayerSoundInstance(player));
                }
            }
            return;
        }
        if (foreignFlight) {
            return;
        }
        takeOver(sounds);
        if (gain <= 0.0F) {
            stopSelf(sounds);
            return;
        }
        boolean start = self == null;
        if (start) {
            self = new WindLoop(player, true, now);
        }
        self.target(selfSpeed(), gain * SELF_GAIN);
        if (start) {
            sounds.play(self);
        }
    }

    private static void tickRemote(SoundManager sounds, Minecraft minecraft, float gain, long now) {
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 listener = camera.isInitialized() ? camera.getPosition() : player.position();
        List<RemoteFlight> flights = new ArrayList<>();
        for (ClientTrailManager.TrailState state : ClientTrailManager.trails()) {
            long packetAge = now - state.lastPacketTime;
            if (!state.active || packetAge < 0L || packetAge > 8L
                    || !(level.getEntity(state.entityId) instanceof AbstractClientPlayer other)
                    || other == player || !other.isAlive() || other.isSpectator()) {
                continue;
            }
            double distance = other.position().distanceToSqr(listener);
            if (distance < REMOTE_RANGE_SQR) {
                flights.add(new RemoteFlight(other, state.speed, distance));
            }
        }
        flights.sort(Comparator.comparingDouble(RemoteFlight::distanceSqr).thenComparingInt(flight -> flight.player().getId()));
        List<RemoteFlight> closest = flights.subList(0, Math.min(REMOTE_LIMIT, flights.size()));

        // 落选的旧声源可以淡出，但不能挤占最近玩家的声道，也不能超出总数上限。
        int spare = REMOTE_LIMIT - closest.size();
        var iterator = REMOTE.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            AbstractClientPlayer other = entry.getKey();
            WindLoop loop = entry.getValue();
            if (level.getEntity(other.getId()) != other || loop.finished(sounds, now)) {
                loop.stopNow(sounds);
                iterator.remove();
            } else if (closest.stream().noneMatch(flight -> flight.player() == other)) {
                if (spare-- > 0) {
                    loop.release();
                } else {
                    loop.stopNow(sounds);
                    iterator.remove();
                }
            }
        }
        for (RemoteFlight flight : closest) {
            WindLoop loop = REMOTE.get(flight.player());
            boolean start = loop == null;
            if (start) {
                loop = new WindLoop(flight.player(), false, now);
                REMOTE.put(flight.player(), loop);
            }
            loop.target(flight.speed(), gain * REMOTE_GAIN);
            if (start) {
                sounds.play(loop);
            }
        }
    }

    private static void stopSelf(SoundManager sounds) {
        if (self != null) {
            self.stopNow(sounds);
            self = null;
        }
    }

    private static void stopRemote(SoundManager sounds) {
        for (WindLoop loop : REMOTE.values()) {
            loop.stopNow(sounds);
        }
        REMOTE.clear();
    }

    private record RemoteFlight(AbstractClientPlayer player, double speed, double distanceSqr) {
    }

    private static final class WindLoop extends AbstractTickableSoundInstance {
        private final AbstractClientPlayer source;
        private final long createdTick;
        private float targetVolume;
        private float targetPitch = 0.90F;
        private int releaseTicks;

        WindLoop(AbstractClientPlayer source, boolean self, long createdTick) {
            super(WIND, SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
            this.source = source;
            this.createdTick = createdTick;
            looping = true;
            delay = 0;
            volume = 0.0F;
            pitch = targetPitch;
            relative = self;
            attenuation = self ? Attenuation.NONE : Attenuation.LINEAR;
            updatePosition();
        }

        void target(double speed, float gain) {
            float t = Double.isFinite(speed) ? (float) Mth.clamp((speed - 3.0D) / 42.0D, 0.0D, 1.0D) : 0.0F;
            float eased = t * t * (3.0F - 2.0F * t);
            targetVolume = gain * (0.25F * t + 0.75F * eased);
            targetPitch = Mth.lerp(t, 0.90F, 1.16F);
            releaseTicks = 0;
        }

        void release() {
            if (releaseTicks == 0) {
                releaseTicks = RELEASE_TICKS;
            }
        }

        boolean finished(SoundManager sounds, long now) {
            // 留出声道建立的时间；设备不可用时也不会每一刻都重试。
            return isStopped() || now - createdTick >= RETRY_TICKS && !sounds.isActive(this);
        }

        void stopNow(SoundManager sounds) {
            stop();
            sounds.stop(this);
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            // 声音引擎会先 tick 再检查 isStopped()；已结束的声源不再回升音量。
            if (isStopped()) {
                return;
            }
            if (source.isRemoved()) {
                stop();
                return;
            }
            updatePosition();
            if (releaseTicks > 0) {
                volume *= (releaseTicks - 1.0F) / releaseTicks;
                if (--releaseTicks == 0) {
                    stop();
                }
            } else {
                volume = Mth.lerp(targetVolume > volume ? 0.22F : 0.15F, volume, targetVolume);
                pitch = Mth.lerp(0.16F, pitch, targetPitch);
            }
        }

        private void updatePosition() {
            if (!relative) {
                x = source.getX();
                y = source.getEyeY();
                z = source.getZ();
            }
        }
    }

    @Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class ReloadListener {
        private ReloadListener() {
        }

        @SubscribeEvent
        public static void onSoundEngineLoad(SoundEngineLoadEvent event) {
            engineReloaded = true;
        }
    }
}
