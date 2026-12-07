package com.github.z80z.elytratrail;

import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientTrailManager {
    private static final Map<Integer, TrailState> STATES = new ConcurrentHashMap<>();
    static final int RELEASE_TICKS = 10;
    /** 服务端每 6 刻发一次心跳；加载区块或网络抖动时沿用上次状态，超过宽限才开始淡出，避免整条尾迹被清空。 */
    static final int PACKET_GRACE_TICKS = 30;
    private static final double MAX_SAMPLE_STEP_SQR = 16.0D * 16.0D;
    private static final long NO_STOP = Long.MIN_VALUE;
    /** 客户端自己的计时刻：单人暂停时停走，也不受服务端校正世界时间影响。 */
    private static long clock;
    private static int particleBudget;

    private ClientTrailManager() {
    }

    public static void accept(TrailNetwork.TrailStatePacket packet) {
        Minecraft minecraft = Minecraft.getInstance();
        TrailState state = STATES.computeIfAbsent(packet.entityId(), TrailState::new);
        state.active = packet.active();
        state.speed = packet.speed();
        state.color = packet.color();
        state.lastPacketTime = clock;
        if (packet.rocketBoost() && !state.rocketBoost && TrailConfig.ROCKET_SOUND.get() && minecraft.level != null) {
            Entity entity = minecraft.level.getEntity(packet.entityId());
            if (entity != null) {
                minecraft.level.playLocalSound(entity.getX(), entity.getY(), entity.getZ(),
                        SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 0.75F, 0.85F, false);
            }
        }
        state.rocketBoost = packet.rocketBoost();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        while (TrailKeys.OPEN_CONFIG.consumeClick()) {
            if (minecraft.screen == null) {
                minecraft.setScreen(new TrailConfigScreen());
            }
        }
        ClientLevel level = minecraft.level;
        if (level == null || minecraft.player == null) {
            STATES.clear();
            return;
        }
        if (minecraft.isPaused()) {
            // 单人打开配置时保留冻结的轨迹，调色盘还能预览颜色。
            return;
        }

        clock++;
        TrailConfig.TrailShape shape = TrailConfig.TRAIL_SHAPE.get();
        TrailConfig.TrailStyle style = TrailConfig.TRAIL_STYLE.get().visualStyle();
        int sampleLimit = TrailTuning.sampleCount(TrailConfig.TRAIL_LENGTH.get());
        particleBudget = getParticleBudget(minecraft);
        long now = clock;
        Iterator<TrailState> iterator = STATES.values().iterator();
        while (iterator.hasNext()) {
            TrailState state = iterator.next();
            long packetAge = now - state.lastPacketTime;
            if (!(level.getEntity(state.entityId) instanceof AbstractClientPlayer player) || packetAge > PACKET_GRACE_TICKS + RELEASE_TICKS) {
                iterator.remove();
                continue;
            }
            if (state.anchorPlayer != player) {
                state.clearPaths();
                state.afterimages.clear();
                state.lastAfterimageTick = Long.MIN_VALUE / 2;
                state.anchorPlayer = player;
                state.wingPose.reset();
            }
            if (state.shape != shape) {
                state.clearPaths();
                state.shape = shape;
            }

            if (!ClientTrailAnchors.hasVanillaElytra(player)) {
                state.paths.keySet().removeIf(TrailAnchor::onWing);
                state.clearWingSpans();
            }
            if (!state.active || packetAge > PACKET_GRACE_TICKS) {
                state.rocketBoost = false;
                state.release(now);
                continue;
            }

            if (player.isFallFlying()) {
                // 历史以玩家的本地采样刻计时；服务器校正世界时间时不应截断一条正常的尾迹。
                updateAnchors(player, state, player.tickCount, sampleLimit);
                emitParticles(level, player, player == minecraft.player, state, style);
            } else {
                state.release(now);
            }
            ClientAfterimageRenderer.tick(player, state);
        }
    }

    private static int getParticleBudget(Minecraft minecraft) {
        int budget = TrailConfig.PARTICLE_LIMIT.get();
        if (!TrailConfig.SMART_LOAD_SHEDDING.get()) {
            return budget;
        }
        ParticleStatus status = (ParticleStatus) minecraft.options.particles().get();
        int fps = minecraft.getFps();
        if (status != ParticleStatus.ALL || (fps > 0 && fps < TrailConfig.LOW_FPS_THRESHOLD.get())) {
            budget /= 2;
        }
        return Math.max(10, budget);
    }

    private static void updateAnchors(AbstractClientPlayer player, TrailState state, long sampleTick, int sampleLimit) {
        if (state.stoppedAt != NO_STOP) {
            // 重新激活时不在停飞前后的两个位置之间拉一条线。
            state.clearPaths();
        }
        state.sampling = true;
        state.previousMomentum = state.momentum;
        double speed = player == Minecraft.getInstance().player ? player.getDeltaMovement().length() * 20.0D : state.speed;
        state.momentum = updateMomentum(state.momentum, speed);

        ClientTrailAnchors.Anchors points = ClientTrailAnchors.forTick(player, state.wingPose, state.shape);
        if (state.shape == TrailConfig.TrailShape.WING_SPAN) {
            appendWingSection(state.leftWingSpan, points.at(TrailAnchor.LEFT_ROOT), points.at(TrailAnchor.LEFT_TIP), sampleTick, sampleLimit);
            appendWingSection(state.rightWingSpan, points.at(TrailAnchor.RIGHT_ROOT), points.at(TrailAnchor.RIGHT_TIP), sampleTick, sampleLimit);
            return;
        }
        for (TrailAnchor anchor : TrailAnchor.forShape(state.shape)) {
            Vec3 point = points.at(anchor);
            if (point == null) {
                state.paths.remove(anchor);
                continue;
            }
            Deque<TrailPoint> path = state.paths.computeIfAbsent(anchor, ignored -> new ArrayDeque<>());
            TrailPoint previous = path.peekFirst();
            if (previous != null && (sampleTick < previous.tick() || sampleTick - previous.tick() > 1L
                    || previous.position().distanceToSqr(point) > MAX_SAMPLE_STEP_SQR)) {
                path.clear();
            } else if (previous != null && sampleTick == previous.tick()) {
                path.removeFirst();
            }
            path.addFirst(new TrailPoint(point, sampleTick));
            while (path.size() > sampleLimit) {
                path.removeLast();
            }
        }
    }

    private static void appendWingSection(Deque<WingSection> history, Vec3 inner, Vec3 outer, long sampleTick, int sampleLimit) {
        if (!isFinite(inner) || !isFinite(outer)) {
            history.clear();
            return;
        }
        WingSection previous = history.peekFirst();
        if (previous != null && (sampleTick < previous.tick() || sampleTick - previous.tick() > 1L
                || previous.inner().distanceToSqr(inner) > MAX_SAMPLE_STEP_SQR
                || previous.outer().distanceToSqr(outer) > MAX_SAMPLE_STEP_SQR)) {
            history.clear();
        } else if (previous != null && sampleTick == previous.tick()) {
            // 本地采样刻尚未推进时更新当前截面，不在两个等时点之间连面。
            history.removeFirst();
        }
        history.addFirst(new WingSection(inner, outer, sampleTick));
        while (history.size() > sampleLimit) {
            history.removeLast();
        }
    }

    private static boolean isFinite(Vec3 point) {
        return point != null && Double.isFinite(point.x) && Double.isFinite(point.y) && Double.isFinite(point.z);
    }

    /** 只用于改变光带外观，不改动实体速度或助推状态。 */
    static float updateMomentum(float current, double speed) {
        float target = Double.isFinite(speed) ? (float) Mth.clamp((speed - 3.0D) / 26.0D, 0.0D, 1.0D) : 0.0F;
        return Mth.lerp(target > current ? 0.13F : 0.22F, current, target);
    }

    private static void emitParticles(ClientLevel level, AbstractClientPlayer player, boolean self, TrailState state,
                                      TrailConfig.TrailStyle style) {
        if (particleBudget <= 0) {
            return;
        }

        if (TrailConfig.STARDUST.get() && level.random.nextDouble() < TrailConfig.STARDUST_DENSITY.get()) {
            ParticleSample sample = sampleParticle(level, state, style);
            if (sample != null) {
                TrailGradient gradient = ClientTrailPaletteSync.renderGradient(player);
                int color = gradient != null ? gradient.sample(sample.progress())
                        : self ? ClientTrailPaletteSync.renderColor(state.color) : state.color;
                if (color != 0) {
                    float size = style == TrailConfig.TrailStyle.STARDUST ? 0.58F : 0.42F;
                    spawn(level, dust(color, size), sample.position(), 0.0D, 0.005D, 0.0D);
                }
            }
        }

        if (TrailConfig.WATER_DROPS.get()) {
            Vec3 waterOrigin = player.position().add(0.0D, 0.1D, 0.0D);
            boolean raining = level.isRainingAt(player.blockPosition());
            int attempts = raining ? 3 : 1;
            double chance = raining ? 0.7D : 0.08D;
            for (int i = 0; i < attempts; i++) {
                if (level.random.nextDouble() < chance) {
                    spawn(level, ParticleTypes.BUBBLE_POP, waterOrigin.add(randomSpread(level, 0.15D)),
                            0.0D, -0.015D, 0.0D);
                }
            }
        }
    }

    /** 命中发射概率后只选一条路径，在同样的限长范围内沿弧长取色。 */
    private static ParticleSample sampleParticle(ClientLevel level, TrailState state, TrailConfig.TrailStyle style) {
        int lengthPercent = TrailConfig.TRAIL_LENGTH.get();
        boolean shortTrail = style == TrailConfig.TrailStyle.MOMENTUM;
        int ageLimit = shortTrail ? TrailTuning.momentumTicks(lengthPercent) : Integer.MAX_VALUE;
        double arcLimit = shortTrail ? TrailTuning.momentumArcLimit(state.momentum, lengthPercent) : Double.POSITIVE_INFINITY;
        ParticleArc arc = PARTICLE_ARC;
        arc.count = 0;
        boolean wing = state.shape == TrailConfig.TrailShape.WING_SPAN;
        if (wing) {
            boolean left = state.leftWingSpan.size() >= 2;
            boolean right = state.rightWingSpan.size() >= 2;
            if (!left && !right) {
                return null;
            }
            Deque<WingSection> history = left && (!right || level.random.nextBoolean()) ? state.leftWingSpan : state.rightWingSpan;
            long newest = history.getFirst().tick();
            for (WingSection section : history) {
                if (newest - section.tick() > ageLimit) {
                    break;
                }
                if (arc.add(section.inner(), section.outer()) >= arcLimit) {
                    break;
                }
            }
        } else {
            Deque<TrailPoint> path = null;
            int candidates = 0;
            for (Deque<TrailPoint> candidate : state.paths.values()) {
                if (candidate.size() >= 2 && level.random.nextInt(++candidates) == 0) {
                    path = candidate;
                }
            }
            if (path == null) {
                return null;
            }
            long newest = path.getFirst().tick();
            for (TrailPoint point : path) {
                if (newest - point.tick() > ageLimit) {
                    break;
                }
                if (arc.add(point.position(), point.position()) >= arcLimit) {
                    break;
                }
            }
        }
        if (arc.count < 2) {
            return null;
        }
        double length = Math.min(arcLimit, arc.distance[arc.count - 1]);
        if (length < 0.04D) {
            return null;
        }
        double progress = TrailStyleProfile.particleProgress(style, length, level.random.nextDouble());
        double distance = progress * length;
        int i = 1;
        while (i + 1 < arc.count && arc.distance[i] < distance) {
            i++;
        }
        double span = arc.distance[i] - arc.distance[i - 1];
        double t = span > 1.0E-8D ? (distance - arc.distance[i - 1]) / span : 0.0D;
        Vec3 origin = arc.inner[i - 1].lerp(arc.inner[i], t);
        if (wing) {
            Vec3 outer = arc.outer[i - 1].lerp(arc.outer[i], t);
            double across = style == TrailConfig.TrailStyle.RIBBON ? (level.random.nextBoolean() ? 0.14D : -0.14D)
                    : (level.random.nextDouble() - 0.5D) * 0.22D;
            float width = TrailStyleProfile.width(style, progress, state.momentum, true, 1.0F);
            origin = origin.lerp(outer, 0.5D + across * width);
        }
        // 脉冲火花只在实段内，不能用随机扩散填上间隙。
        if (style == TrailConfig.TrailStyle.STARDUST) {
            origin = origin.add(randomSpread(level, 0.26D));
        } else if (style != TrailConfig.TrailStyle.ION_PULSE) {
            origin = origin.add(randomSpread(level, 0.07D));
        }
        return new ParticleSample(origin, progress);
    }

    private static final ParticleArc PARTICLE_ARC = new ParticleArc();

    private record ParticleSample(Vec3 position, double progress) {
    }

    private static final class ParticleArc {
        final Vec3[] inner = new Vec3[TrailTuning.MAX_SAMPLES], outer = new Vec3[TrailTuning.MAX_SAMPLES];
        final double[] distance = new double[TrailTuning.MAX_SAMPLES];
        int count;

        double add(Vec3 a, Vec3 b) {
            int index = count++;
            inner[index] = a;
            outer[index] = b;
            if (index == 0) {
                return distance[0] = 0.0D;
            }
            Vec3 priorA = inner[index - 1], priorB = outer[index - 1];
            double dx = (a.x - priorA.x + b.x - priorB.x) * 0.5D;
            double dy = (a.y - priorA.y + b.y - priorB.y) * 0.5D;
            double dz = (a.z - priorA.z + b.z - priorB.z) * 0.5D;
            return distance[index] = distance[index - 1] + Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    private static Vec3 randomSpread(ClientLevel level, double radius) {
        return new Vec3(
                (level.random.nextDouble() - 0.5D) * radius * 2.0D,
                (level.random.nextDouble() - 0.5D) * radius * 2.0D,
                (level.random.nextDouble() - 0.5D) * radius * 2.0D
        );
    }

    private static DustParticleOptions dust(int color, float size) {
        float red = ((color >> 16) & 255) / 255.0F;
        float green = ((color >> 8) & 255) / 255.0F;
        float blue = (color & 255) / 255.0F;
        return new DustParticleOptions(new Vector3f(red, green, blue), size);
    }

    private static void spawn(ClientLevel level, ParticleOptions particle, Vec3 position,
                              double velocityX, double velocityY, double velocityZ) {
        if (particleBudget <= 0) {
            return;
        }
        level.addParticle(particle, position.x, position.y, position.z, velocityX, velocityY, velocityZ);
        particleBudget--;
    }

    public static Collection<TrailState> trails() {
        return STATES.values();
    }

    static TrailState stateFor(int entityId) {
        return STATES.get(entityId);
    }

    /** 渲染端用于淡入淡出的同一计时刻。 */
    static long clock() {
        return clock;
    }

    record TrailPoint(Vec3 position, long tick) {
    }

    record WingSection(Vec3 inner, Vec3 outer, long tick) {
    }

    static final class TrailState {
        final int entityId;
        final ClientTrailAnchors.WingPose wingPose = new ClientTrailAnchors.WingPose();
        final EnumMap<TrailAnchor, Deque<TrailPoint>> paths = new EnumMap<>(TrailAnchor.class);
        /** 每侧翼面的横截面，按新到旧排列。 */
        final Deque<WingSection> leftWingSpan = new ArrayDeque<>();
        final Deque<WingSection> rightWingSpan = new ArrayDeque<>();
        AbstractClientPlayer anchorPlayer;
        TrailConfig.TrailShape shape;
        boolean sampling;
        long stoppedAt = NO_STOP;
        float previousMomentum, momentum;
        boolean active;
        boolean rocketBoost;
        double speed;
        int color = 0x66CCFF;
        long lastPacketTime;
        /** 姿态快照队列（旧在前）；拖尾结束后不清空，由残影渲染器按寿命淘汰。 */
        final ArrayDeque<AfterimageSnapshot> afterimages = new ArrayDeque<>();
        long lastAfterimageTick = Long.MIN_VALUE / 2;

        TrailState(int entityId) {
            this.entityId = entityId;
        }

        private void release(long now) {
            if (sampling) {
                sampling = false;
                stoppedAt = now;
                previousMomentum = momentum;
            } else if (stoppedAt != NO_STOP && now - stoppedAt >= RELEASE_TICKS) {
                clearPaths();
            }
        }

        float fade(long now, float partialTick) {
            if (sampling) {
                return 1.0F;
            }
            if (stoppedAt == NO_STOP) {
                return 0.0F;
            }
            return Mth.clamp(1.0F - (now - stoppedAt + partialTick) / RELEASE_TICKS, 0.0F, 1.0F);
        }

        private void clearWingSpans() {
            leftWingSpan.clear();
            rightWingSpan.clear();
        }

        private void clearPaths() {
            paths.clear();
            clearWingSpans();
            sampling = false;
            stoppedAt = NO_STOP;
            previousMomentum = momentum = 0.0F;
        }
    }
}
