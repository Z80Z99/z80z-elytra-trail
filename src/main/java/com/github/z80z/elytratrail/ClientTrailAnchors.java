package com.github.z80z.elytratrail;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.IdentityHashMap;
import java.util.Map;

/** 把玩家背部、左右翼挂点变换到世界坐标，不改动真人模型的姿态。 */
@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientTrailAnchors {
    private static final int ANCHOR_COUNT = TrailAnchor.values().length;
    private static final Map<AbstractClientPlayer, Anchors> FRAME_POINTS = new IdentityHashMap<>();
    private static final Matrix4f VIEW_INVERSE = new Matrix4f();
    private static final Matrix4f WORLD_RELATIVE = new Matrix4f();
    private static final PoseStack SAMPLE = new PoseStack();
    private static final Vector3f POINT = new Vector3f();
    private static PoseStack frameStack;
    private static Camera frameCamera;
    private static ClientLevel frameLevel;
    private static Vec3 frameOrigin;
    private static boolean collecting;
    private static ModelPart leftWing;
    private static ModelPart rightWing;
    private static PlayerModel<AbstractClientPlayer> wideBody;
    private static PlayerModel<AbstractClientPlayer> slimBody;

    private ClientTrailAnchors() {
    }

    record Anchors(TrailConfig.TrailShape shape, Vec3[] points) {
        Vec3 at(TrailAnchor anchor) {
            return points[anchor.ordinal()];
        }
    }

    @SubscribeEvent
    public static void onWorldStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            FRAME_POINTS.clear();
            frameLevel = Minecraft.getInstance().level;
            frameCamera = event.getCamera();
            frameStack = event.getPoseStack();
            collecting = frameLevel != null && !ClientTrailManager.trails().isEmpty();
            if (collecting) {
                frameOrigin = frameCamera.getPosition();
                VIEW_INVERSE.set(frameStack.last().pose()).invert();
                collecting = VIEW_INVERSE.isFinite();
            }
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            collecting = false;
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            collecting = false;
            FRAME_POINTS.clear();
            frameLevel = null;
            frameCamera = null;
            frameStack = null;
            frameOrigin = null;
        }
    }

    static Anchors forFrame(RenderLevelStageEvent event, AbstractClientPlayer player, WingPose wings, TrailConfig.TrailShape shape) {
        Anchors drawn = frameLevel == player.level() && frameCamera == event.getCamera() && frameStack == event.getPoseStack()
                ? FRAME_POINTS.get(player) : null;
        return drawn == null || drawn.shape() != shape ? reconstruct(player, wings, shape, event.getPartialTick()) : drawn;
    }

    static Anchors forTick(AbstractClientPlayer player, WingPose wings, TrailConfig.TrailShape shape) {
        if (hasVanillaElytra(player)) {
            wings.advance(player);
        }
        return reconstruct(player, wings, shape, 1.0F);
    }

    /** 第一人称不绘制自己的模型；按原版绘制的插值和变换顺序重建挂点。 */
    private static Anchors reconstruct(AbstractClientPlayer player, WingPose wings, TrailConfig.TrailShape shape, float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 offset = minecraft.getEntityRenderDispatcher().getRenderer(player).getRenderOffset(player, partialTick);
        Vec3 origin = offset.add(Mth.lerp(partialTick, player.xOld, player.getX()),
                Mth.lerp(partialTick, player.yOld, player.getY()), Mth.lerp(partialTick, player.zOld, player.getZ()));
        SAMPLE.pushPose();
        float yaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
        boolean spinning = player.isAutoSpinAttack();
        float barrelRoll = player.isFallFlying() && !spinning ? BarrelRollCompat.roll(player, partialTick) : Float.NaN;
        GlideModelTransforms.rotate(SAMPLE, yaw, player.getXRot(), player.getFallFlyingTicks() + partialTick,
                player.tickCount + (player.isFullyFrozen() ? 0.0F : partialTick), spinning, player.isFullyFrozen(),
                player.getViewVector(partialTick), player.getDeltaMovementLerped(partialTick), barrelRoll);
        GlideModelTransforms.alignPlayer(SAMPLE);
        ModelPart body = null;
        if (shape == TrailConfig.TrailShape.WAIST_SIDES) {
            PlayerModel<AbstractClientPlayer> model = "slim".equals(player.getModelName()) ? slimBody : wideBody;
            if (model != null) {
                ClientAfterimageRenderer.pose(model, player, partialTick);
                body = model.body;
            }
        }
        Anchors points = sample(player, body, origin, shape, wings.pitch(partialTick), wings.yaw(partialTick), wings.roll(partialTick));
        SAMPLE.popPose();
        return points;
    }

    private static Anchors sample(AbstractClientPlayer player, ModelPart body, Vec3 origin, TrailConfig.TrailShape shape,
                                  float xRot, float yRot, float zRot) {
        Vec3[] points = new Vec3[ANCHOR_COUNT];
        boolean hasWings = leftWing != null && rightWing != null && hasVanillaElytra(player);
        boolean posedWings = false;
        TrailAnchor.Part sampledPart = null;
        for (TrailAnchor anchor : TrailAnchor.forShape(shape)) {
            if (anchor.onWing() && !hasWings) {
                continue;
            }
            // 同一部件上相邻的挂点（如同侧翼根和翼尖）共用一个姿态矩阵。
            if (anchor.part != sampledPart) {
                if (sampledPart != null) {
                    SAMPLE.popPose();
                }
                SAMPLE.pushPose();
                sampledPart = anchor.part;
                if (anchor.onWing()) {
                    // 翼片跟随模型的父矩阵，而不是躯干部件自己的旋转矩阵。
                    if (!posedWings) {
                        GlideModelTransforms.setWings(leftWing, rightWing, xRot, yRot, zRot, GlideModelTransforms.wingOffsetY(player));
                        posedWings = true;
                    }
                    GlideModelTransforms.alignElytra(SAMPLE);
                    (anchor.part == TrailAnchor.Part.LEFT_WING ? leftWing : rightWing).translateAndRotate(SAMPLE);
                } else if (body != null) {
                    body.translateAndRotate(SAMPLE);
                }
            }
            SAMPLE.last().pose().transformPosition(anchor.x, anchor.y, anchor.z, POINT);
            if (POINT.isFinite()) {
                // 用 double 添加世界偏移；矩阵保持相机相对／实体局部坐标。
                points[anchor.ordinal()] = origin.add(POINT.x, POINT.y, POINT.z);
            }
        }
        if (sampledPart != null) {
            SAMPLE.popPose();
        }
        return new Anchors(shape, points);
    }

    static boolean hasVanillaElytra(AbstractClientPlayer player) {
        return player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
    }

    /** 无实绘的刻里独立平滑到原版翼角目标，不调用会写回真人字段的 ElytraModel.setupAnim。 */
    static final class WingPose {
        private float prevX, prevY, prevZ;
        private float x, y, z;
        private boolean initialized;

        void advance(AbstractClientPlayer player) {
            if (!initialized) {
                syncRendered(player);
            }
            prevX = x;
            prevY = y;
            prevZ = z;
            float pitch = 0.2617994F, yaw = 0.0F, roll = -0.2617994F;
            if (player.isFallFlying()) {
                Vec3 movement = player.getDeltaMovement();
                float spread = movement.y < 0.0D ? 1.0F - (float) Math.pow(-movement.normalize().y, 1.5D) : 1.0F;
                pitch = Mth.lerp(spread, pitch, 0.34906584F);
                roll = Mth.lerp(spread, roll, -1.5707964F);
            } else if (player.isCrouching()) {
                pitch = 0.6981317F;
                yaw = 0.08726646F;
                roll = -0.7853982F;
            }
            // 约等于 60 FPS 下原版每帧推进 10% 的三帧；与实际帧率无关。
            x = Mth.lerp(0.271F, x, pitch);
            y = Mth.lerp(0.271F, y, yaw);
            z = Mth.lerp(0.271F, z, roll);
        }

        private void syncRendered(AbstractClientPlayer player) {
            prevX = x = player.elytraRotX;
            prevY = y = player.elytraRotY;
            prevZ = z = player.elytraRotZ;
            initialized = true;
        }

        void reset() {
            initialized = false;
        }

        private float pitch(float partialTick) { return Mth.lerp(partialTick, prevX, x); }
        private float yaw(float partialTick) { return Mth.lerp(partialTick, prevY, y); }
        private float roll(float partialTick) { return Mth.lerp(partialTick, prevZ, z); }
    }

    /** 追加在原版图层之后，仅记录姿态，不提交任何模型或顶点。 */
    private static final class CaptureLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
        CaptureLayer(PlayerRenderer renderer) {
            super(renderer);
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                           float swing, float swingAmount, float partialTick, float age, float yaw, float pitch) {
            // 用同一个世界用栈隔离物品栏、预览和其他模型绘制。
            if (!collecting || pose != frameStack || player.level() != frameLevel || frameLevel.getEntity(player.getId()) != player) {
                return;
            }
            // 原版侧倾的 acos 可能因浮点舍入得到 NaN。这时不用坏矩阵，交给有夹取保护的重建路径。
            if (!pose.last().pose().isFinite()) {
                return;
            }
            ClientTrailManager.TrailState state = ClientTrailManager.stateFor(player.getId());
            if (state == null || !state.sampling || state.anchorPlayer != player || state.shape == null) {
                return;
            }
            if (hasVanillaElytra(player)) {
                state.wingPose.syncRendered(player);
            }
            SAMPLE.pushPose();
            SAMPLE.mulPoseMatrix(WORLD_RELATIVE.set(VIEW_INVERSE).mul(pose.last().pose()));
            Anchors points = sample(player, getParentModel().body, frameOrigin, state.shape,
                    player.elytraRotX, player.elytraRotY, player.elytraRotZ);
            SAMPLE.popPose();
            FRAME_POINTS.put(player, points);
        }
    }

    @Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class LayerRegistration {
        private LayerRegistration() {
        }

        @SubscribeEvent
        public static void onAddLayers(EntityRenderersEvent.AddLayers event) {
            ModelPart root = event.getEntityModels().bakeLayer(ModelLayers.ELYTRA);
            leftWing = root.getChild(AfterimageParts.LEFT_WING);
            rightWing = root.getChild(AfterimageParts.RIGHT_WING);
            wideBody = new PlayerModel<>(event.getEntityModels().bakeLayer(ModelLayers.PLAYER), false);
            slimBody = new PlayerModel<>(event.getEntityModels().bakeLayer(ModelLayers.PLAYER_SLIM), true);
            for (String skin : event.getSkins()) {
                if (event.getSkin(skin) instanceof PlayerRenderer renderer) {
                    renderer.addLayer(new CaptureLayer(renderer));
                }
            }
        }
    }
}
