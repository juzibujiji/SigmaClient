package com.mentalfrostbyte.jello.module.impl.gui.jello.targethud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.player.AbstractClientPlayerEntity;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingRenderer;
import net.minecraft.client.renderer.entity.model.*;
import net.minecraft.client.renderer.model.ModelRenderer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.monster.DrownedEntity;
import net.minecraft.entity.monster.StrayEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.opengl.GL11;

/**
 * 玩家与全生物 2D 圆角像素头像精确渲染器。
 * <p>
 * 依据 Minecraft 1.16 原版各 {@link EntityModel} 的真实 {@code texOff + depth} 正脸 UV 布局，
 * 完整还原史莱姆（内核 + 左右眼 + 嘴 + 半透明果冻外层）、岩浆怪（熔岩发光眼切片）、
 * 蜘蛛/洞穴蜘蛛（八眼正脸 + 发光红眼图层）、末影人（脸 + 发光紫眼）、村民/铁傀儡/女巫/猪灵/各类动物等全部头像，
 * 并通过 {@link TargetHudShader#drawClippedTextureRegion} 保持外圈像素级抗锯齿圆角。
 */
public final class EntityHeadRenderer {

    private static final Minecraft mc = Minecraft.getInstance();

    private static final ResourceLocation SPIDER_EYES = new ResourceLocation("textures/entity/spider_eyes.png");
    private static final ResourceLocation ENDERMAN_EYES = new ResourceLocation("textures/entity/enderman/enderman_eyes.png");
    private static final ResourceLocation PHANTOM_EYES = new ResourceLocation("textures/entity/phantom_eyes.png");
    private static final ResourceLocation DROWNED_OUTER = new ResourceLocation("textures/entity/zombie/drowned_outer_layer.png");
    private static final ResourceLocation STRAY_OVERLAY = new ResourceLocation("textures/entity/skeleton/stray_overlay.png");

    private EntityHeadRenderer() {
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void drawHead(LivingEntity target, float x, float y, float size, float radius, float alpha, boolean hurtTint) {
        if (target == null || size <= 0.0F) {
            return;
        }

        float hurtRatio = hurtTint ? MathHelper.clamp(target.hurtTime / 10.0F, 0.0F, 1.0F) : 0.0F;
        float gb = 1.0F - hurtRatio * 0.42F;

        // 1. 玩家皮肤（兼容 64x64、旧版 64x32 以及 128x/256x/512x 高清皮肤）
        if (target instanceof AbstractClientPlayerEntity player) {
            ResourceLocation skin = player.getLocationSkin();
            bindNearest(skin);
            int texW = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int texH = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            boolean legacyTwoToOne = texW > 0 && texH > 0 && Math.abs((float) texW / (float) texH - 2.0F) < 0.25F;
            float vw = 64.0F;
            float vh = legacyTwoToOne ? 32.0F : 64.0F;

            drawFull(x, y, size, radius, 8.0F, 8.0F, 8.0F, 8.0F, vw, vh, 1.0F, gb, gb, alpha);
            bindNearest(skin);
            drawFull(x, y, size, radius, 40.0F, 8.0F, 8.0F, 8.0F, vw, vh, 1.0F, gb, gb, alpha);
            return;
        }

        // 2. 获取生物 Renderer、真实贴图与 EntityModel
        EntityRenderer rawRenderer = null;
        ResourceLocation tex = null;
        EntityModel model = null;
        try {
            rawRenderer = mc.getRenderManager().getRenderer((Entity) target);
            if (rawRenderer != null) {
                tex = rawRenderer.getEntityTexture(target);
                if (rawRenderer instanceof LivingRenderer livingRenderer) {
                    model = livingRenderer.getEntityModel();
                }
            }
        } catch (Throwable ignored) {
        }

        if (tex == null) {
            tex = DefaultPlayerSkin.getDefaultSkinLegacy();
        }

        float tw = model != null && model.textureWidth > 0 ? (float) model.textureWidth : 64.0F;
        float th = model != null && model.textureHeight > 0 ? (float) model.textureHeight : 32.0F;

        // 3. 按原版 EntityModel 类型精确合成正脸
        if (model instanceof SlimeModel) {
            // 史莱姆：果冻底 (8,8,8,8) + 内核 (6,22,6,6) + 右眼 (34,2,2,2) + 左眼 (34,6,2,2) + 嘴 (33,9,1,1) + 半透明外层果冻
            bindNearest(tex);
            drawFull(x, y, size, radius, 8.0F, 8.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 1.0F, 1.0F, 6.0F, 6.0F, 6.0F, 22.0F, 6.0F, 6.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 1.25F, 2.0F, 2.0F, 2.0F, 34.0F, 2.0F, 2.0F, 2.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 4.75F, 2.0F, 2.0F, 2.0F, 34.0F, 6.0F, 2.0F, 2.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 4.0F, 5.0F, 1.0F, 1.0F, 33.0F, 9.0F, 1.0F, 1.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawFull(x, y, size, radius, 8.0F, 8.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha * 0.55F);
            return;
        }

        if (model instanceof MagmaCubeModel) {
            // 岩浆怪：底脸 (8,8,8,8) + 第 2、3 层发光熔岩眼睛切片 (32,18,8,1) 与 (32,27,8,1)
            bindNearest(tex);
            drawFull(x, y, size, radius, 8.0F, 8.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 0.0F, 2.0F, 8.0F, 1.0F, 32.0F, 18.0F, 8.0F, 1.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 0.0F, 3.0F, 8.0F, 1.0F, 32.0F, 27.0F, 8.0F, 1.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof SpiderModel) {
            // 蜘蛛 & 洞穴蜘蛛：头部 (32,4) 8x8x8 -> 正脸 (40,12,8,8) + 发光红眼图层
            bindNearest(tex);
            drawFull(x, y, size, radius, 40.0F, 12.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(SPIDER_EYES);
            drawFull(x, y, size, radius, 40.0F, 12.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof EndermanModel) {
            // 末影人：内颌 (8,8,8,8) + 面部外层 (8,24,8,8) + 发光紫眼
            bindNearest(tex);
            drawFull(x, y, size, radius, 8.0F, 8.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawFull(x, y, size, radius, 8.0F, 24.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(ENDERMAN_EYES);
            drawFull(x, y, size, radius, 8.0F, 8.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof IronGolemModel) {
            // 铁傀儡 (128x128)：脸 (8,8,8,10) 取核心 (8,9,8,8) + 鼻子 (26,2,2,4)
            bindNearest(tex);
            drawFull(x, y, size, radius, 8.0F, 8.5F, 8.0F, 8.5F, 128.0F, 128.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 3.0F, 4.8F, 2.0F, 3.2F, 26.0F, 2.0F, 2.0F, 4.0F, 128.0F, 128.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof VillagerModel || model instanceof IllagerModel || model instanceof ZombieVillagerModel) {
            // 村民 / 流浪商人 / 卫道士 / 掠夺者 / 唤魔者 / 女巫 (WitchModel 继承 VillagerModel, th=128)
            bindNearest(tex);
            drawFull(x, y, size, radius, 8.0F, 8.5F, 8.0F, 8.5F, tw, th, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 3.0F, 4.6F, 2.0F, 3.4F, 26.0F, 2.0F, 2.0F, 4.0F, tw, th, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof PiglinModel) {
            // 猪灵 / 猪灵蛮兵 / 僵尸猪灵 (64x64)：宽头 (8,8,10,8) 居中取 (9,8,8,8) + 猪鼻 (32,2,4,4) + 獠牙
            bindNearest(tex);
            drawFull(x, y, size, radius, 9.0F, 8.0F, 8.0F, 8.0F, tw, th, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 2.0F, 4.0F, 4.0F, 4.0F, 32.0F, 2.0F, 4.0F, 4.0F, tw, th, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 1.0F, 6.0F, 1.0F, 2.0F, 3.0F, 1.0F, 1.0F, 2.0F, tw, th, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 6.0F, 6.0F, 1.0F, 2.0F, 3.0F, 5.0F, 1.0F, 2.0F, tw, th, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof PigModel) {
            // 猪 (64x32)：(8,8,8,8) + 猪鼻 (17,17,4,3)
            bindNearest(tex);
            drawFull(x, y, size, radius, 8.0F, 8.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 2.0F, 4.0F, 4.0F, 3.0F, 17.0F, 17.0F, 4.0F, 3.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof CowModel) {
            // 牛 & 哞菇 (64x32)：d=6 -> 正脸 (6,6,8,8)
            bindNearest(tex);
            drawFull(x, y, size, radius, 6.0F, 6.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof SheepModel) {
            // 羊 (64x32)：6x6x8 -> 正脸 (8,8,6,6)
            bindNearest(tex);
            drawFull(x, y, size, radius, 8.0F, 8.0F, 6.0F, 6.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof ChickenModel) {
            // 鸡 (64x32)：头 (3,3,4,6) 取上方正方形居中 + 黄嘴 (16,2,4,2) + 红肉垂 (16,6,2,2)
            bindNearest(tex);
            drawFull(x, y, size, radius, 3.0F, 3.0F, 4.0F, 6.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 6.0F, 0.0F, 2.0F, 6.0F, 2.0F, 16.0F, 2.0F, 4.0F, 2.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 6.0F, 1.5F, 4.0F, 3.0F, 2.0F, 16.0F, 6.0F, 2.0F, 2.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof WolfModel) {
            // 狼 (64x32)：头 (4,4,6,6)
            bindNearest(tex);
            drawFull(x, y, size, radius, 4.0F, 4.0F, 6.0F, 6.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof OcelotModel) {
            // 猫 & 豹猫 (64x32)：头 (5,5,5,4) + 口鼻 (2,26,3,2)
            bindNearest(tex);
            drawFull(x, y, size, radius, 5.0F, 5.0F, 5.0F, 4.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 5.0F, 1.0F, 2.5F, 3.0F, 2.0F, 2.0F, 26.0F, 3.0F, 2.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof FoxModel) {
            // 狐狸 (48x32)：头 (7,11,8,6) + 口鼻 (9,21,4,2)
            bindNearest(tex);
            drawFull(x, y, size, radius, 7.0F, 11.0F, 8.0F, 6.0F, 48.0F, 32.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 8.0F, 2.0F, 5.3F, 4.0F, 2.2F, 9.0F, 21.0F, 4.0F, 2.0F, 48.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof PandaModel) {
            // 熊猫 (64x64)：头 (9,15,13,10) + 口鼻 (47,18,7,5)
            bindNearest(tex);
            drawFull(x, y, size, radius, 9.0F, 15.0F, 13.0F, 10.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 13.0F, 3.0F, 6.5F, 7.0F, 5.0F, 47.0F, 18.0F, 7.0F, 5.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof PolarBearModel) {
            // 北极熊 (128x64)：头 (7,7,7,7) + 口鼻 (3,47,5,3)
            bindNearest(tex);
            drawFull(x, y, size, radius, 7.0F, 7.0F, 7.0F, 7.0F, 128.0F, 64.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 7.0F, 1.0F, 3.8F, 5.0F, 3.0F, 3.0F, 47.0F, 5.0F, 3.0F, 128.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof BeeModel) {
            // 蜜蜂 (64x64)：正脸 (10,10,7,7)
            bindNearest(tex);
            drawFull(x, y, size, radius, 10.0F, 10.0F, 7.0F, 7.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof GhastModel) {
            // 恶魂 (64x32)：正脸 (16,16,16,16)
            bindNearest(tex);
            drawFull(x, y, size, radius, 16.0F, 16.0F, 16.0F, 16.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof GuardianModel) {
            // 守卫者 & 远古守卫者 (64x64)：主体 (16,16,12,12) + 独眼珠 (9,1,2,2)
            bindNearest(tex);
            drawFull(x, y, size, radius, 16.0F, 16.0F, 12.0F, 12.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            bindNearest(tex);
            drawSubGrid(x, y, size, radius, 12.0F, 5.0F, 5.0F, 2.0F, 2.0F, 9.0F, 1.0F, 2.0F, 2.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof ShulkerModel) {
            // 潜影贝 (64x64)：内头 (6,58,6,6)
            bindNearest(tex);
            drawFull(x, y, size, radius, 6.0F, 58.0F, 6.0F, 6.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof RavagerModel) {
            // 劫掠兽 (128x128)：头 (16,16,16,18)
            bindNearest(tex);
            drawFull(x, y, size, radius, 16.0F, 17.0F, 16.0F, 16.0F, 128.0F, 128.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof BoarModel) {
            // 疣猪兽 & 僵尸疣猪兽 (128x64)：头部上正脸 (80,1,14,14)
            bindNearest(tex);
            drawFull(x, y, size, radius, 80.0F, 1.0F, 14.0F, 14.0F, 128.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof StriderModel) {
            // 炽足兽 (64x128)：正脸 (16,16,16,14)
            bindNearest(tex);
            drawFull(x, y, size, radius, 16.0F, 16.0F, 16.0F, 14.0F, 64.0F, 128.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof PhantomModel) {
            // 幻翼 (64x64)：头部 (9,17,5,3) + 发光绿眼
            bindNearest(tex);
            drawFull(x, y, size, radius, 9.0F, 17.0F, 5.0F, 3.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            bindNearest(PHANTOM_EYES);
            drawFull(x, y, size, radius, 9.0F, 17.0F, 5.0F, 3.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof RabbitModel) {
            // 兔子 (64x32)：头 (37,5,5,4)
            bindNearest(tex);
            drawFull(x, y, size, radius, 37.0F, 5.0F, 5.0F, 4.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof HorseModel) {
            // 马 / 驴 / 骡 (64x64)：上部面庞 (7,20,6,5)
            bindNearest(tex);
            drawFull(x, y, size, radius, 7.0F, 20.0F, 6.0F, 5.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof LlamaModel) {
            // 羊驼 (128x64)：脸 (6,20,8,8)
            bindNearest(tex);
            drawFull(x, y, size, radius, 6.0F, 20.0F, 8.0F, 8.0F, 128.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof TurtleModel) {
            // 海龟 (128x64)：头 (9,6,6,5)
            bindNearest(tex);
            drawFull(x, y, size, radius, 9.0F, 6.0F, 6.0F, 5.0F, 128.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof BatModel) {
            // 蝙蝠 (64x64)：头 (6,6,6,6)
            bindNearest(tex);
            drawFull(x, y, size, radius, 6.0F, 6.0F, 6.0F, 6.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof ParrotModel) {
            // 鹦鹉 (32x32)：头 (4,4,2,3)
            bindNearest(tex);
            drawFull(x, y, size, radius, 4.0F, 4.0F, 2.0F, 3.0F, 32.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof DolphinModel) {
            // 海豚 (64x64)：头 (35,13,8,7)
            bindNearest(tex);
            drawFull(x, y, size, radius, 35.0F, 13.0F, 8.0F, 7.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof SquidModel) {
            // 鱿鱼 (64x32)：头/躯干 (12,12,12,12)
            bindNearest(tex);
            drawFull(x, y, size, radius, 12.0F, 12.0F, 12.0F, 12.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        if (model instanceof SilverfishModel || model instanceof EndermiteModel) {
            // 蠹虫 & 末影螨 (64x32)：头节 (2,2,3,2) / (2,2,4,3)
            float fw = model instanceof EndermiteModel ? 4.0F : 3.0F;
            float fh = model instanceof EndermiteModel ? 3.0F : 2.0F;
            bindNearest(tex);
            drawFull(x, y, size, radius, 2.0F, 2.0F, fw, fh, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
            return;
        }

        // 4. 标准类人/Biped/苦力怕/骷髅/僵尸/烈焰人/凋灵/雪傀儡等 + 特殊外层叠加（溺尸 / 流浪者）
        bindNearest(tex);
        drawFull(x, y, size, radius, 8.0F, 8.0F, 8.0F, 8.0F, tw, th, 1.0F, gb, gb, alpha);

        if (target instanceof DrownedEntity) {
            bindNearest(DROWNED_OUTER);
            drawFull(x, y, size, radius, 40.0F, 8.0F, 8.0F, 8.0F, 64.0F, 64.0F, 1.0F, gb, gb, alpha);
        } else if (target instanceof StrayEntity) {
            bindNearest(STRAY_OVERLAY);
            drawFull(x, y, size, radius, 40.0F, 8.0F, 8.0F, 8.0F, 64.0F, 32.0F, 1.0F, gb, gb, alpha);
        } else if (model instanceof BipedModel && th >= 64.0F) {
            // 拥有 64x64 皮肤的双足生物（如僵尸/尸壳/盔甲架等）叠加头部外层 (40,8,8,8)
            bindNearest(tex);
            drawFull(x, y, size, radius, 40.0F, 8.0F, 8.0F, 8.0F, tw, th, 1.0F, gb, gb, alpha);
        } else if (model instanceof IHasHead headModel) {
            // 若未来扩展未知 IHasHead 模型且主区域不为空，确保已覆盖
            ModelRenderer head = headModel.getModelHead();
            if (head != null && head.textureWidth > 0 && head.textureHeight > 0 && (head.textureWidth != tw || head.textureHeight != th)) {
                bindNearest(tex);
                drawFull(x, y, size, radius, 8.0F, 8.0F, 8.0F, 8.0F, head.textureWidth, head.textureHeight, 1.0F, gb, gb, alpha);
            }
        }
    }

    private static void bindNearest(ResourceLocation loc) {
        mc.getTextureManager().bindTexture(loc);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
    }

    private static void drawFull(
            float x, float y, float size, float radius,
            float px, float py, float pw, float ph, float tw, float th,
            float r, float g, float b, float a) {
        TargetHudShader.drawClippedTextureRegion(
                x, y, size, size, radius,
                x, y, size, size,
                px / tw, py / th, (px + pw) / tw, (py + ph) / th,
                r, g, b, a
        );
    }

    /**
     * 在 gridUnits x gridUnits 的头像网格内按虚拟像素坐标绘制子图层，并受外层圆角框 (x, y, size, size, radius) 抗锯齿裁剪。
     */
    private static void drawSubGrid(
            float boxX, float boxY, float boxSize, float radius, float gridUnits,
            float gx, float gy, float gw, float gh,
            float px, float py, float pw, float ph, float tw, float th,
            float r, float g, float b, float a) {
        float unit = boxSize / gridUnits;
        float dx = boxX + gx * unit;
        float dy = boxY + gy * unit;
        float dw = gw * unit;
        float dh = gh * unit;
        TargetHudShader.drawClippedTextureRegion(
                boxX, boxY, boxSize, boxSize, radius,
                dx, dy, dw, dh,
                px / tw, py / th, (px + pw) / tw, (py + ph) / th,
                r, g, b, a
        );
    }
}
