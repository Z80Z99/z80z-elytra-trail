package com.github.z80z.elytratrail;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.PlayerItemInHandLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.DyeableLeatherItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.List;

/**
 * 身姿残影：滑翔期间每隔若干 tick 留下一份"当时姿态"的玩家模型拷贝，半透明绘制在历史位置，
 * 随时间淡出，并按身体高度从下往上渐变。
 *
 * <p>用自有的模型实例，不碰原版渲染器——原版模型每帧都用于渲染真人，恢复残影姿态会污染真人显示。
 * 姿态在客户端 tick 末尾由原版 setupAnim 摆出：传入的输入逐项复刻原版 render 的取值
 * （partialTick = 1），所以第一人称下真人没被渲染时也能留下自己的残影。
 *
 * <p>高度渐变靠包装 VertexConsumer：原版逐顶点提交的是相机相对坐标（已含滑翔旋转），
 * 所以先把根矩阵求逆、还原到身体局部空间再取"离脚高度"重写 alpha——渐变轴始终沿着身体，
 * 人横着飞时也是"脚亮头淡"。
 *
 * <p>盔甲与手持物直接复用原版图层，只是把它请求的渲染类型改道成"同贴图的半透明类型"，
 * 这样它们和身体一样可透、同样参与高度渐变；装备取自玩家当前身上（残影只存活一两秒，足够）。
 * 鞘翅翅膀的角度取原版逐帧平滑后存在实体上的 elytraRotX/Y/Z，不需要自己复刻。
 *
 * <p>手持物里由自定义渲染器绘制的（TACZ 枪械、盾、旗帜等）不画：这类渲染器可能无视传入的缓冲，
 * 直接往原版的全局缓冲里画成不透明。判断依据与原版 ItemRenderer 相同，即物品模型 isCustomRenderer()。
 *
 * <p>单色残影走 {@link GhostRenderType}：状态与 entityTranslucent 相同，只换着色器，见 {@link GhostShader}。
 */
@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientAfterimageRenderer {

    private static final float BASE_ALPHA = 0.55F;

    /** 减慢新残影的出现，让位置间隔很小时也能平滑显现。 */
    private static final float FADE_IN_TICKS = 3.0F;

    /** 身体局部空间的头顶高度（脚 = 0）：头方块顶 32 单位 × 1/16 × 玩家模型的 0.9375 缩放。 */
    private static final float BODY_HEIGHT = 1.875F;

    /** 渲染占比顶部这一段高度做渐变，其余实心。 */
    private static final float FADE_FRACTION = 0.25F;

    /** 残影躯干离相机这么近就开始淡出，到 NEAR_FADE_END 才完全显现。 */
    private static final float NEAR_FADE_START = 0.6F;
    private static final float NEAR_FADE_END = 2.0F;

    private static final double CULL_DISTANCE_SQR = 64.0D * 64.0D;

    /** 每个玩家同时存在的残影上限：间隔很短且存留很长时，用来限制每帧的绘制开销。 */
    private static final int MAX_AFTERIMAGES = 32;

    /** 原版 ElytraLayer.WINGS_LOCATION（私有），未装鞘翅贴图 / 披风时用。 */
    private static final ResourceLocation VANILLA_WINGS =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/entity/elytra.png");

    private static final EquipmentSlot[] ARMOR_SLOTS =
            {EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.HEAD};

    private static PlayerModel<AbstractClientPlayer> wideModel;
    private static PlayerModel<AbstractClientPlayer> slimModel;
    private static List<ModelPart> wideParts;
    private static List<ModelPart> slimParts;
    private static ModelPart rightWing;
    private static ModelPart leftWing;

    /** 原版图层看的是"父模型"的当前姿态；画残影时把它指向已恢复姿态的自有模型。 */
    private static PlayerModel<AbstractClientPlayer> layerParent;

    private static final RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> PARENT =
            new RenderLayerParent<>() {
                @Override
                public PlayerModel<AbstractClientPlayer> getModel() {
                    return layerParent;
                }

                @Override
                public ResourceLocation getTextureLocation(AbstractClientPlayer entity) {
                    return entity.getSkinTextureLocation();
                }
            };

    private static HumanoidArmorLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>, HumanoidModel<AbstractClientPlayer>> armorWide;
    private static HumanoidArmorLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>, HumanoidModel<AbstractClientPlayer>> armorSlim;
    private static GhostHeldItems heldItems;

    private static final GhostBuffers GHOST = new GhostBuffers();
    private static final HeightFadeConsumer FADE = new HeightFadeConsumer();
    private static final Matrix4f ROOT = new Matrix4f();
    private static final BlockPos.MutableBlockPos LIGHT_POS = new BlockPos.MutableBlockPos();
    private static final Vector3f NEAR_A = new Vector3f();
    private static final Vector3f NEAR_B = new Vector3f();

    /** 本帧生效的配置，每次进渲染阶段读一遍。 */
    private static float optBodyFraction = 1.0F;
    private static boolean optArmor = true;
    private static boolean optElytra = true;
    private static boolean optHeldItems = true;
    private static boolean optMono = false;

    private ClientAfterimageRenderer() {
    }

    /** 实际生效的存留时长：按间隔生成时，在达到数量上限之前让最旧的残影完全淡出。 */
    private static int effectiveLifetime(int interval) {
        return Math.min(TrailConfig.AFTERIMAGE_LIFETIME.get(), MAX_AFTERIMAGES * interval);
    }

    /**
     * 客户端 tick 末尾、拖尾激活期间调用：淘汰过期快照，并按间隔留下一个此刻姿态的快照。
     * 快照队列只在这里写（与轨迹历史一致），渲染阶段只读。
     */
    static void tick(AbstractClientPlayer player, ClientTrailManager.TrailState state) {
        ArrayDeque<AfterimageSnapshot> snapshots = state.afterimages;
        int interval = TrailConfig.AFTERIMAGE_INTERVAL.get();
        int lifetime = effectiveLifetime(interval);
        int now = player.tickCount;
        while (!snapshots.isEmpty() && snapshots.peekFirst().expired(now, lifetime)) {
            snapshots.removeFirst();
        }

        if (!TrailConfig.AFTERIMAGES.get() || hidden(player)
                || TrailConfig.AFTERIMAGE_ROCKET_ONLY.get() && !state.rocketBoost) {
            return;
        }
        boolean self = player == Minecraft.getInstance().player;
        if (self ? !TrailConfig.AFTERIMAGE_SELF.get() : !TrailConfig.AFTERIMAGE_OTHERS.get()) {
            return;
        }
        if (now - state.lastAfterimageTick < interval) {
            return;
        }
        state.lastAfterimageTick = now;
        ensureModels();

        boolean slim = "slim".equals(player.getModelName());
        PlayerModel<AbstractClientPlayer> model = slim ? slimModel : wideModel;
        List<ModelPart> parts = slim ? slimParts : wideParts;
        pose(model, player, 1.0F);

        // 沿玩家朝向的水平反方向后移：刚生成的残影不再和真人模型重合（深度相同会闪烁），第一人称下也落在相机后方。
        // 用朝向而不是速度方向：转弯时身体跟着视线走、速度会滞后，沿朝向后移才保证两者分开。
        double offset = TrailConfig.AFTERIMAGE_BACK_OFFSET.get();
        float yawRad = player.yBodyRot * Mth.DEG_TO_RAD;
        double x = player.getX() + Math.sin(yawRad) * offset;
        double z = player.getZ() - Math.cos(yawRad) * offset;

        state.afterimages.addLast(new AfterimageSnapshot(
                AfterimageParts.capture(parts), AfterimageParts.visibleMask(parts),
                x, player.getY(), z,
                player.yBodyRot, player.getXRot(), player.getFallFlyingTicks(),
                player.isAutoSpinAttack(), player.isFullyFrozen(),
                player.getViewVector(1.0F), player.getDeltaMovementLerped(1.0F),
                player.elytraRotX, player.elytraRotY, player.elytraRotZ, wingOffsetY(player),
                slim, player.getSkinTextureLocation(), elytraTexture(player),
                now));
        int max = (lifetime + interval - 1) / interval;
        while (snapshots.size() > max) {
            snapshots.removeFirst();
        }
    }

    /** 隐身 / 旁观状态的玩家不留残影：否则残影会暴露隐身玩家的位置。 */
    private static boolean hidden(AbstractClientPlayer player) {
        return player.isInvisible() || player.isSpectator();
    }

    /** 这只手里的物品是否由自定义渲染器绘制；这类物品不画在残影上。判定方式与原版 renderStatic → render 一致。 */
    private static boolean customRendered(AbstractClientPlayer player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) {
            return false;
        }
        boolean main = hand == InteractionHand.MAIN_HAND;
        boolean right = (player.getMainArm() == HumanoidArm.RIGHT) == main;
        ItemDisplayContext display = right ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
        BakedModel model = Minecraft.getInstance().getItemRenderer().getModel(stack, player.level(), player,
                player.getId() + display.ordinal());
        return model.isCustomRenderer() || stack.is(Items.TRIDENT);
    }

    /** 复刻原版 ElytraModel.setupAnim 的翼根高度偏移（模型像素）：只有"没在飞且在潜行"时才把翅膀下移。 */
    private static float wingOffsetY(AbstractClientPlayer player) {
        return !player.isFallFlying() && player.isCrouching() ? 3.0F : 0.0F;
    }

    /**
     * 给自有模型摆出玩家此刻的姿态。输入逐项等价于原版 PlayerRenderer.setModelProperties
     * 与 LivingEntityRenderer.render 在给定 partialTick 下喂给模型的值；tick 末尾调用时传 1。
     */
    private static void pose(PlayerModel<AbstractClientPlayer> model, AbstractClientPlayer player, float partialTick) {
        model.setAllVisible(true);
        model.hat.visible = player.isModelPartShown(PlayerModelPart.HAT);
        model.jacket.visible = player.isModelPartShown(PlayerModelPart.JACKET);
        model.leftPants.visible = player.isModelPartShown(PlayerModelPart.LEFT_PANTS_LEG);
        model.rightPants.visible = player.isModelPartShown(PlayerModelPart.RIGHT_PANTS_LEG);
        model.leftSleeve.visible = player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE);
        model.rightSleeve.visible = player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE);
        model.crouching = player.isCrouching();

        HumanoidModel.ArmPose main = armPose(player, InteractionHand.MAIN_HAND);
        HumanoidModel.ArmPose off = armPose(player, InteractionHand.OFF_HAND);
        if (main.isTwoHanded()) {
            off = player.getOffhandItem().isEmpty() ? HumanoidModel.ArmPose.EMPTY : HumanoidModel.ArmPose.ITEM;
        }
        if (player.getMainArm() == HumanoidArm.RIGHT) {
            model.rightArmPose = main;
            model.leftArmPose = off;
        } else {
            model.rightArmPose = off;
            model.leftArmPose = main;
        }

        boolean riding = player.isPassenger() && player.getVehicle() != null && player.getVehicle().shouldRiderSit();
        model.riding = riding;
        model.young = player.isBaby();
        model.attackTime = player.getAttackAnim(partialTick);
        float limbSwingAmount = 0.0F;
        float limbSwing = 0.0F;
        if (!riding && player.isAlive()) {
            limbSwingAmount = player.walkAnimation.speed(partialTick);
            limbSwing = player.walkAnimation.position(partialTick);
            if (player.isBaby()) {
                limbSwing *= 3.0F;
            }
            if (limbSwingAmount > 1.0F) {
                limbSwingAmount = 1.0F;
            }
        }
        float bodyRot = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
        float headRot = Mth.rotLerp(partialTick, player.yHeadRotO, player.yHeadRot);
        float headPitch = Mth.lerp(partialTick, player.xRotO, player.getXRot());
        model.prepareMobModel(player, limbSwing, limbSwingAmount, partialTick);
        model.setupAnim(player, limbSwing, limbSwingAmount, player.tickCount + partialTick,
                headRot - bodyRot, headPitch);
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS
                || !TrailConfig.AFTERIMAGES.get()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            return;
        }
        int interval = TrailConfig.AFTERIMAGE_INTERVAL.get();
        int lifetime = effectiveLifetime(interval);
        optBodyFraction = TrailConfig.AFTERIMAGE_HEIGHT.get() / 100.0F;
        optArmor = TrailConfig.AFTERIMAGE_ARMOR.get();
        optElytra = TrailConfig.AFTERIMAGE_ELYTRA.get();
        optHeldItems = TrailConfig.AFTERIMAGE_HELD_ITEMS.get();
        // 着色器还没加载好（或加载失败）时退回普通贴图渲染
        optMono = TrailConfig.AFTERIMAGE_MONOCHROME.get() && GhostShader.instance() != null;
        if (optMono) {
            GhostShader.configure(TrailConfig.AFTERIMAGE_COLOR.get(),
                    TrailConfig.AFTERIMAGE_MONO_STYLE.get() == TrailConfig.MonoStyle.SHADED);
        }

        Vec3 camPos = event.getCamera().getPosition();
        float partialTick = event.getPartialTick();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        boolean pushed = false;
        RenderType pending = null;
        for (ClientTrailManager.TrailState state : ClientTrailManager.trails()) {
            ArrayDeque<AfterimageSnapshot> snapshots = state.afterimages;
            if (snapshots.isEmpty() || !(level.getEntity(state.entityId) instanceof AbstractClientPlayer player)
                    || hidden(player)) {
                continue;
            }
            boolean self = player == minecraft.player;
            if (self ? !TrailConfig.AFTERIMAGE_SELF.get() : !TrailConfig.AFTERIMAGE_OTHERS.get()) {
                continue;
            }
            float now = player.tickCount + partialTick;
            double dx = player.getX() - camPos.x, dy = player.getY() - camPos.y, dz = player.getZ() - camPos.z;
            if (dx * dx + dy * dy + dz * dz > CULL_DISTANCE_SQR) {
                continue;
            }
            // 装备每个玩家每帧只判定一次，下面的残影共用；手持物判定需在调用原版图层之前完成。
            boolean drawArmor = optArmor && hasArmor(player);
            boolean drawMainHand = optHeldItems && !player.getMainHandItem().isEmpty() && !customRendered(player, InteractionHand.MAIN_HAND);
            boolean drawOffHand = optHeldItems && !player.getOffhandItem().isEmpty() && !customRendered(player, InteractionHand.OFF_HAND);
            for (AfterimageSnapshot snapshot : snapshots) {
                // 过期的快照已完全透明；真正的淘汰在 tick 侧做，这里只读
                float alpha = snapshot.alpha(now, lifetime, BASE_ALPHA, FADE_IN_TICKS);
                if (alpha <= 0.0F) {
                    continue;
                }
                if (!pushed) {
                    pose.pushPose();
                    pose.translate(-camPos.x, -camPos.y, -camPos.z);
                    pushed = true;
                }
                RenderType drawn = draw(pose, buffers, level, snapshot, player, alpha, drawArmor, drawMainHand, drawOffHand);
                if (drawn != null) {
                    pending = drawn;
                }
            }
        }
        if (pushed) {
            pose.popPose();
        }
        // 只 flush 自己最后一批：BufferSource.endBatch(type) 仅在该类型是当前批次时生效
        if (pending != null) {
            buffers.endBatch(pending);
        }
    }

    /** 画一个残影；返回最后提交的渲染类型（供调用方 flush），离相机太近时跳过并返回 null。 */
    private static RenderType draw(PoseStack pose, MultiBufferSource.BufferSource buffers, ClientLevel level,
                                   AfterimageSnapshot snapshot, AbstractClientPlayer player, float alpha,
                                   boolean drawArmor, boolean drawMainHand, boolean drawOffHand) {
        boolean slim = snapshot.slim;
        PlayerModel<AbstractClientPlayer> model = slim ? slimModel : wideModel;
        List<ModelPart> parts = slim ? slimParts : wideParts;
        AfterimageParts.restore(parts, snapshot.bodyPose);
        AfterimageParts.applyVisible(parts, snapshot.visibleMask);

        pose.pushPose();
        pose.translate(snapshot.x, snapshot.y, snapshot.z);
        setupRotations(pose, snapshot.bodyYaw, snapshot.pitch, snapshot.fallFlyingTicks + 1.0F,
                snapshot.bornTick + 1.0F, snapshot.autoSpin, snapshot.shaking,
                snapshot.viewVector, snapshot.lerpedVelocity);
        // 身体局部坐标系取在原版翻转 / 缩放之前：这里脚在 y = 0、头顶 y = BODY_HEIGHT，坐标轴随滑翔姿态一起转。
        // （取在 translate 之后是 y 朝下的模型原始坐标，高度方向会反过来。）
        // 必须拷贝：last().pose() 返回的是活矩阵，后面的 scale / translate 会原地改写它。
        Matrix4f root = ROOT.set(pose.last().pose());
        pose.scale(-1.0F, -1.0F, 1.0F);
        pose.scale(0.9375F, 0.9375F, 0.9375F);
        pose.translate(0.0F, -1.501F, 0.0F);

        // 相机离躯干太近就不画：第一人称下刚留下的残影与相机重叠，画出来就是满屏贴脸的半透明身体
        alpha *= Mth.clamp((cameraDistance(root) - NEAR_FADE_START) / (NEAR_FADE_END - NEAR_FADE_START), 0.0F, 1.0F);
        if (alpha <= 0.01F) {
            pose.popPose();
            return null;
        }

        int light = LevelRenderer.getLightColor(level, LIGHT_POS.set(snapshot.x, snapshot.y + 1.0D, snapshot.z));
        float cutY = BODY_HEIGHT * optBodyFraction;
        // 100% = 完整身体，不做渐变
        float fadeInv = optBodyFraction >= 1.0F ? 0.0F : 1.0F / Math.max(1.0E-3F, cutY * FADE_FRACTION);
        FADE.begin(root, alpha, cutY, fadeInv);

        RenderType skin = translucent(snapshot.skinTexture);
        FADE.target = buffers.getBuffer(skin);
        model.renderToBuffer(pose, FADE, light, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, 1.0F);
        RenderType last = skin;

        if (drawArmor) {
            layerParent = model;
            GHOST.begin(buffers);
            routeArmor(player);
            (slim ? armorSlim : armorWide).render(pose, GHOST, light, player, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F);
            RenderType gear = GHOST.takeLast();
            if (gear != null) {
                last = gear;
            }
        }
        if (optElytra && snapshot.elytraTexture != null) {
            pose.pushPose();
            pose.translate(0.0F, 0.0F, 0.125F);
            // 与原版 ElytraModel.setupAnim 末尾一致：右翼的 yRot / zRot 取左翼相反数，xRot 与高度偏移相同
            leftWing.xRot = rightWing.xRot = snapshot.wingXRot;
            leftWing.yRot = snapshot.wingYRot;
            rightWing.yRot = -snapshot.wingYRot;
            leftWing.zRot = snapshot.wingZRot;
            rightWing.zRot = -snapshot.wingZRot;
            leftWing.y = rightWing.y = snapshot.wingOffsetY;
            RenderType wings = translucent(snapshot.elytraTexture);
            FADE.target = buffers.getBuffer(wings);
            rightWing.render(pose, FADE, light, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, 1.0F);
            leftWing.render(pose, FADE, light, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, 1.0F);
            pose.popPose();
            last = wings;
        }
        if (drawMainHand || drawOffHand) {
            layerParent = model;
            GHOST.begin(buffers);
            routeItems();
            heldItems.renderHands(player, pose, GHOST, light, drawMainHand, drawOffHand);
            RenderType gear = GHOST.takeLast();
            if (gear != null) {
                last = gear;
            }
        }
        pose.popPose();
        return last;
    }

    /** 身体 / 鞘翅用的半透明渲染类型；单色模式下换成自己的着色器版本。 */
    private static RenderType translucent(ResourceLocation texture) {
        return optMono ? GhostRenderType.mono(texture) : RenderType.entityTranslucent(texture);
    }

    private static boolean hasArmor(AbstractClientPlayer player) {
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            if (player.getItemBySlot(slot).getItem() instanceof ArmorItem armor && armor.getEquipmentSlot() == slot) {
                return true;
            }
        }
        return false;
    }

    /** 登记原版盔甲层本帧会请求的渲染类型：各槽位贴图（皮革另有 overlay）与盔甲纹饰图集。 */
    private static void routeArmor(AbstractClientPlayer player) {
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = player.getItemBySlot(slot);
            if (stack.getItem() instanceof ArmorItem armor && armor.getEquipmentSlot() == slot) {
                ResourceLocation texture = armorWide.getArmorResource(player, stack, slot, null);
                GHOST.route(RenderType.armorCutoutNoCull(texture), texture);
                if (armor instanceof DyeableLeatherItem) {
                    ResourceLocation overlay = armorWide.getArmorResource(player, stack, slot, "overlay");
                    GHOST.route(RenderType.armorCutoutNoCull(overlay), overlay);
                }
            }
        }
        GHOST.route(Sheets.armorTrimsSheet(), Sheets.ARMOR_TRIMS_SHEET);
    }

    /** 登记普通物品模型会请求的渲染类型：都以方块图集为贴图；自定义渲染器自带的贴图不登记，自然被丢弃。 */
    private static void routeItems() {
        GHOST.route(RenderType.entitySolid(InventoryMenu.BLOCK_ATLAS), InventoryMenu.BLOCK_ATLAS);
        GHOST.route(RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS), InventoryMenu.BLOCK_ATLAS);
        GHOST.route(RenderType.entitySmoothCutout(InventoryMenu.BLOCK_ATLAS), InventoryMenu.BLOCK_ATLAS);
        GHOST.route(RenderType.entityCutoutNoCull(InventoryMenu.BLOCK_ATLAS), InventoryMenu.BLOCK_ATLAS);
        GHOST.route(RenderType.entityTranslucentCull(InventoryMenu.BLOCK_ATLAS), InventoryMenu.BLOCK_ATLAS);
        GHOST.route(RenderType.entityTranslucent(InventoryMenu.BLOCK_ATLAS), InventoryMenu.BLOCK_ATLAS);
    }

    /** 相机（原点）到残影躯干线段（脚 → 头，相机空间）的最短距离。 */
    private static float cameraDistance(Matrix4f root) {
        root.transformPosition(0.0F, 0.0F, 0.0F, NEAR_A);
        root.transformPosition(0.0F, BODY_HEIGHT, 0.0F, NEAR_B);
        float abx = NEAR_B.x - NEAR_A.x, aby = NEAR_B.y - NEAR_A.y, abz = NEAR_B.z - NEAR_A.z;
        float lengthSqr = abx * abx + aby * aby + abz * abz;
        float t = lengthSqr > 1.0E-8F
                ? Mth.clamp(-(NEAR_A.x * abx + NEAR_A.y * aby + NEAR_A.z * abz) / lengthSqr, 0.0F, 1.0F) : 0.0F;
        float cx = NEAR_A.x + abx * t, cy = NEAR_A.y + aby * t, cz = NEAR_A.z + abz * t;
        return Mth.sqrt(cx * cx + cy * cy + cz * cz);
    }

    /**
     * 复刻原版 LivingEntityRenderer.setupRotations + PlayerRenderer.setupRotations 的滑翔分支：
     * 先按身体朝向转身，再随滑翔时间前倾到水平，最后按转向侧倾。
     * {@code glideTicks} 与 {@code tickAge} 已含 partialTick。
     */
    private static void setupRotations(PoseStack pose, float bodyYaw, float pitch, float glideTicks, float tickAge,
                                       boolean autoSpin, boolean shaking, Vec3 view, Vec3 lerped) {
        float yaw = bodyYaw;
        if (shaking) {
            yaw += Math.cos(tickAge * 3.25D) * Math.PI * 0.4D;
        }
        pose.mulPose(Axis.YP.rotationDegrees(180.0F - yaw));
        if (autoSpin) {
            pose.mulPose(Axis.XP.rotationDegrees(-90.0F - pitch));
            pose.mulPose(Axis.YP.rotationDegrees(tickAge * -75.0F));
        }
        float progress = Mth.clamp(glideTicks * glideTicks / 100.0F, 0.0F, 1.0F);
        if (!autoSpin) {
            pose.mulPose(Axis.XP.rotationDegrees(progress * (-90.0F - pitch)));
        }
        double lerpedSqr = lerped.horizontalDistanceSqr();
        double viewSqr = view.horizontalDistanceSqr();
        if (lerpedSqr > 0.0D && viewSqr > 0.0D) {
            double cosine = (lerped.x * view.x + lerped.z * view.z) / Math.sqrt(lerpedSqr * viewSqr);
            double cross = lerped.x * view.z - lerped.z * view.x;
            // 原版这里不夹取：直线飞行时浮点舍入会让 cosine 略大于 1，acos 得到 NaN，那一帧模型整个消失。
            pose.mulPose(Axis.YP.rotation((float) (Math.signum(cross) * Math.acos(Mth.clamp(cosine, -1.0D, 1.0D)))));
        }
    }

    /** 复刻原版 ElytraLayer.render 的贴图选择；未穿鞘翅返回 null。 */
    private static ResourceLocation elytraTexture(AbstractClientPlayer player) {
        if (!player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            return null;
        }
        if (player.isElytraLoaded() && player.getElytraTextureLocation() != null) {
            return player.getElytraTextureLocation();
        }
        if (player.isCapeLoaded() && player.getCloakTextureLocation() != null
                && player.isModelPartShown(PlayerModelPart.CAPE)) {
            return player.getCloakTextureLocation();
        }
        return VANILLA_WINGS;
    }

    /** 复刻原版 PlayerRenderer.getArmPose（private static）。 */
    private static HumanoidModel.ArmPose armPose(AbstractClientPlayer player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) {
            return HumanoidModel.ArmPose.EMPTY;
        }
        if (player.getUsedItemHand() == hand && player.getUseItemRemainingTicks() > 0) {
            UseAnim anim = stack.getUseAnimation();
            if (anim == UseAnim.BLOCK) {
                return HumanoidModel.ArmPose.BLOCK;
            }
            if (anim == UseAnim.BOW) {
                return HumanoidModel.ArmPose.BOW_AND_ARROW;
            }
            if (anim == UseAnim.SPEAR) {
                return HumanoidModel.ArmPose.THROW_SPEAR;
            }
            if (anim == UseAnim.CROSSBOW) {
                return HumanoidModel.ArmPose.CROSSBOW_CHARGE;
            }
            if (anim == UseAnim.SPYGLASS) {
                return HumanoidModel.ArmPose.SPYGLASS;
            }
            if (anim == UseAnim.TOOT_HORN) {
                return HumanoidModel.ArmPose.TOOT_HORN;
            }
            if (anim == UseAnim.BRUSH) {
                return HumanoidModel.ArmPose.BRUSH;
            }
        }
        if (!player.swinging && stack.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(stack)) {
            return HumanoidModel.ArmPose.CROSSBOW_HOLD;
        }
        HumanoidModel.ArmPose forge = IClientItemExtensions.of(stack).getArmPose(player, hand, stack);
        return forge != null ? forge : HumanoidModel.ArmPose.ITEM;
    }

    private static void ensureModels() {
        if (wideModel != null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        EntityModelSet models = minecraft.getEntityModels();
        wideModel = new PlayerModel<>(models.bakeLayer(ModelLayers.PLAYER), false);
        slimModel = new PlayerModel<>(models.bakeLayer(ModelLayers.PLAYER_SLIM), true);
        wideParts = AfterimageParts.bodyParts(wideModel);
        slimParts = AfterimageParts.bodyParts(slimModel);
        ModelPart elytra = models.bakeLayer(ModelLayers.ELYTRA);
        rightWing = elytra.getChild(AfterimageParts.RIGHT_WING);
        leftWing = elytra.getChild(AfterimageParts.LEFT_WING);

        armorWide = new HumanoidArmorLayer<>(PARENT,
                new HumanoidModel<>(models.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(models.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                minecraft.getModelManager());
        armorSlim = new HumanoidArmorLayer<>(PARENT,
                new HumanoidModel<>(models.bakeLayer(ModelLayers.PLAYER_SLIM_INNER_ARMOR)),
                new HumanoidModel<>(models.bakeLayer(ModelLayers.PLAYER_SLIM_OUTER_ARMOR)),
                minecraft.getModelManager());
        heldItems = new GhostHeldItems(minecraft.getEntityRenderDispatcher().getItemInHandRenderer());
    }

    /**
     * 原版 PlayerItemInHandLayer 的按手版本。自定义渲染器的物品（见 {@link #customRendered}）在调用前就被跳过，
     * 其余物品与原版 render 的处理一致：先右手后左手，幼年体缩小。
     */
    private static final class GhostHeldItems
            extends PlayerItemInHandLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {

        GhostHeldItems(ItemInHandRenderer itemInHandRenderer) {
            super(PARENT, itemInHandRenderer);
        }

        void renderHands(AbstractClientPlayer player, PoseStack pose, MultiBufferSource buffer, int light,
                         boolean drawMainHand, boolean drawOffHand) {
            boolean rightHanded = player.getMainArm() == HumanoidArm.RIGHT;
            ItemStack right = rightHanded ? player.getMainHandItem() : player.getOffhandItem();
            ItemStack left = rightHanded ? player.getOffhandItem() : player.getMainHandItem();
            boolean drawRight = rightHanded ? drawMainHand : drawOffHand;
            boolean drawLeft = rightHanded ? drawOffHand : drawMainHand;

            pose.pushPose();
            if (layerParent.young) {
                pose.translate(0.0D, 0.75D, 0.0D);
                pose.scale(0.5F, 0.5F, 0.5F);
            }
            if (drawRight) {
                renderArmWithItem(player, right, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, HumanoidArm.RIGHT,
                        pose, buffer, light);
            }
            if (drawLeft) {
                renderArmWithItem(player, left, ItemDisplayContext.THIRD_PERSON_LEFT_HAND, HumanoidArm.LEFT,
                        pose, buffer, light);
            }
            pose.popPose();
        }
    }

    /**
     * 把原版提交的顶点转到身体局部空间，按"离脚高度"重写 alpha；其余入口原样转发。
     * 模型部件与被改道的图层共用同一个实例——它们是先后提交的，不会同时进行。
     */
    private static final class HeightFadeConsumer implements VertexConsumer {
        private final Matrix4f inverse = new Matrix4f();
        private final Vector3f local = new Vector3f();
        private VertexConsumer target;
        private float alpha;
        private float cutY;
        private float fadeInv;

        void begin(Matrix4f root, float alpha, float cutY, float fadeInv) {
            this.alpha = alpha;
            this.cutY = cutY;
            this.fadeInv = fadeInv;
            if (fadeInv > 0.0F) {
                inverse.set(root).invert();
            }
        }

        /** 输入的顶点是相机相对坐标；仅在高度渐变开启时变换回身体局部空间。 */
        @Override
        public void vertex(float x, float y, float z, float red, float green, float blue, float a,
                           float u, float v, int overlay, int light, float nx, float ny, float nz) {
            float heightFade = 1.0F;
            if (fadeInv > 0.0F) {
                inverse.transformPosition(x, y, z, local);
                heightFade = Mth.clamp((cutY - local.y) * fadeInv, 0.0F, 1.0F);
            }
            target.vertex(x, y, z, red, green, blue, a * alpha * heightFade, u, v, overlay, light, nx, ny, nz);
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            return target.vertex(x, y, z);
        }

        @Override
        public VertexConsumer color(int red, int green, int blue, int alpha) {
            return target.color(red, green, blue, alpha);
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            return target.uv(u, v);
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            return target.overlayCoords(u, v);
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            return target.uv2(u, v);
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            return target.normal(x, y, z);
        }

        @Override
        public void endVertex() {
            target.endVertex();
        }

        @Override
        public void defaultColor(int red, int green, int blue, int alpha) {
            target.defaultColor(red, green, blue, alpha);
        }

        @Override
        public void unsetDefaultColor() {
            target.unsetDefaultColor();
        }
    }

    /**
     * 原版图层拿到的缓冲：把登记过的渲染类型改道为"同贴图的半透明类型"并套上高度渐变；
     * 没登记的类型（附魔光效、自定义渲染器自带的贴图）交出一个丢弃一切的空消费者。
     */
    private static final class GhostBuffers implements MultiBufferSource {
        /** 盔甲最多 4 槽（皮革各多一张 overlay）+ 纹饰 1 + 手持物 6。 */
        private static final int MAX_ROUTES = 16;

        private final RenderType[] from = new RenderType[MAX_ROUTES];
        private final RenderType[] to = new RenderType[MAX_ROUTES];
        private int routeCount;
        private MultiBufferSource.BufferSource real;
        private RenderType last;

        void begin(MultiBufferSource.BufferSource real) {
            this.real = real;
            this.last = null;
            routeCount = 0;
        }

        void route(RenderType fromType, ResourceLocation texture) {
            if (routeCount >= MAX_ROUTES) {
                return;
            }
            from[routeCount] = fromType;
            to[routeCount] = translucent(texture);
            routeCount++;
        }

        /** 图层最后一次真正拿到的渲染类型（供调用方 flush），没有则返回 null。 */
        RenderType takeLast() {
            real = null;
            RenderType taken = last;
            last = null;
            return taken;
        }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            // 先按引用比较：原版渲染类型按贴图缓存，同一帧反复请求到的是同一个对象，
            // 可以避开 RenderType.hashCode()（它要拼接整段状态字符串）。未命中再按 equals 比较一次。
            RenderType target = null;
            for (int i = 0; i < routeCount && target == null; i++) {
                if (from[i] == type) {
                    target = to[i];
                }
            }
            for (int i = 0; i < routeCount && target == null; i++) {
                if (from[i].equals(type)) {
                    target = to[i];
                }
            }
            if (target == null) {
                return NoopConsumer.INSTANCE;
            }
            FADE.target = real.getBuffer(target);
            last = target;
            return FADE;
        }
    }

    private static final class NoopConsumer implements VertexConsumer {
        static final NoopConsumer INSTANCE = new NoopConsumer();

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            return this;
        }

        @Override
        public VertexConsumer color(int red, int green, int blue, int alpha) {
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            return this;
        }

        @Override
        public void endVertex() {
        }

        @Override
        public void defaultColor(int red, int green, int blue, int alpha) {
        }

        @Override
        public void unsetDefaultColor() {
        }
    }
}
