package com.mentalfrostbyte.jello.module.impl.gui.jello.targethud;

import com.mentalfrostbyte.jello.event.impl.game.render.EventRender2DOffset;
import com.mentalfrostbyte.jello.gui.base.animations.Animation;
import com.mentalfrostbyte.jello.module.impl.gui.jello.TargetHUD;
import com.mentalfrostbyte.jello.module.settings.impl.BooleanSetting;
import com.mentalfrostbyte.jello.module.settings.impl.ColorSetting;
import com.mentalfrostbyte.jello.util.client.render.SkijaFontRenderer;
import com.mentalfrostbyte.jello.util.client.render.theme.ClientColors;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil;
import com.mentalfrostbyte.jello.util.game.render.RenderUtil2;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.opengl.GL11;
import team.sdhq.eventBus.annotations.EventTarget;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 样式 2：MoonLight Type 2 布局 + Jello 配色适配版。
 * <p>
 * 1:1 对齐 MoonLight Type 2 动画与几何结构：
 * - 175ms DecelerateAnimation 中心缩放开合；
 * - 独立实时高斯模糊 SDF 圆角毛玻璃卡片；
 * - 固定圆角真实头像（无乱加的缩放抖动）+ 原版受击粒子爆散效果；
 * - 极细竖向分割线、纯鸿蒙（HarmonyOS Sans SC）玩家名与 HP；
 * - 动态撑开卡片宽度，保证全部装备（主手/副手 + 4 件护甲，最多 6 件）100% 完整展示不截断；
 * - 底部保留 SDF 圆角渐变血条。
 */
public class MoonLightTargetHUD extends AbstractTargetHUDStyle {

    private static final float CARD_HEIGHT = 72.0F;
    private static final float CARD_RADIUS = 8.0F;
    private static final float MIN_CARD_WIDTH = 216.0F;
    private static final float MAX_CARD_WIDTH = 340.0F;
    private static final float HEAD_X = 12.0F;
    private static final float HEAD_Y = 12.0F;
    private static final float HEAD_SIZE = 48.0F;
    private static final float HEAD_RADIUS = 5.0F;

    private final ColorSetting accentStart;
    private final ColorSetting accentEnd;
    private final BooleanSetting showArmor;
    private final BooleanSetting particlesEnabled;

    // MoonLight 原版 DecelerateAnimation(175, 1)
    private final Animation openAnimation = new Animation(175, 175, Animation.Direction.BACKWARDS);
    private final List<HitParticle> particles = new ArrayList<>();
    private boolean sentParticlesForCurrentHit = false;

    private LivingEntity activeTarget;
    private float currentWidth = MIN_CARD_WIDTH;
    private float animatedHealthRatio = 1.0F;
    private float delayedHealthRatio = 1.0F;
    private int lastTargetId = Integer.MIN_VALUE;
    private long lastFrameNs = 0L;

    public MoonLightTargetHUD() {
        super("MoonLight", "Compact MoonLight Type 2 layout adapted to Jello palette");
        this.accentStart = new ColorSetting("Accent Start", "Health bar start color", 0xFFD9EEFF);
        this.accentEnd = new ColorSetting("Accent End", "Health bar end color", 0xFF6AB8FF);
        this.showArmor = new BooleanSetting("Show Armor", "Render equipment icons beside HP", true);
        this.particlesEnabled = new BooleanSetting("Particles", "Spawn hit particles from head on damage", true);
        this.registerSetting(this.accentStart, this.accentEnd, this.showArmor, this.particlesEnabled);
    }

    @Override
    public void onDisable() {
        super.onDisable();
        this.activeTarget = null;
        this.lastTargetId = Integer.MIN_VALUE;
        this.particles.clear();
        this.sentParticlesForCurrentHit = false;
        this.openAnimation.changeDirection(Animation.Direction.BACKWARDS);
    }

    @Override
    public float getBaseWidth() {
        return this.currentWidth;
    }

    @Override
    public float getBaseHeight() {
        return CARD_HEIGHT;
    }

    @EventTarget
    public void onRender2DOffset(EventRender2DOffset event) {
        if (!this.shouldRender()) {
            return;
        }
        TargetHUD parent = this.getParentHud();
        if (parent == null) {
            return;
        }

        LivingEntity resolved = parent.resolveTarget();
        if (resolved != null) {
            this.activeTarget = resolved;
            this.openAnimation.changeDirection(Animation.Direction.FORWARDS);
        } else {
            this.openAnimation.changeDirection(Animation.Direction.BACKWARDS);
        }

        float rawAnim = this.openAnimation.calcPercent();
        // MoonLight DecelerateAnimation: 1 - (x - 1)^2
        float animOutput = 1.0F - (rawAnim - 1.0F) * (rawAnim - 1.0F);
        if (animOutput <= 0.005F || this.activeTarget == null) {
            if (rawAnim <= 0.005F) {
                this.activeTarget = null;
                this.lastTargetId = Integer.MIN_VALUE;
                this.particles.clear();
            }
            this.lastFrameNs = System.nanoTime();
            return;
        }

        long now = System.nanoTime();
        float dt = this.lastFrameNs == 0L ? 0.016F
                : MathHelper.clamp((now - this.lastFrameNs) / 1_000_000_000.0F, 0.001F, 0.1F);
        this.lastFrameNs = now;

        float currentHealth = parent.getEffectiveHealth(this.activeTarget);
        float maxHealth = Math.max(1.0F, this.activeTarget.getMaxHealth());
        float targetRatio = MathHelper.clamp(currentHealth / maxHealth, 0.0F, 1.0F);

        if (this.activeTarget.getEntityId() != this.lastTargetId) {
            this.lastTargetId = this.activeTarget.getEntityId();
            this.animatedHealthRatio = targetRatio;
            this.delayedHealthRatio = targetRatio;
            this.sentParticlesForCurrentHit = false;
        } else {
            float fast = 1.0F - (float) Math.exp(-15.0F * dt);
            float slow = 1.0F - (float) Math.exp(-4.8F * dt);
            this.animatedHealthRatio += (targetRatio - this.animatedHealthRatio) * fast;
            if (targetRatio < this.delayedHealthRatio) {
                this.delayedHealthRatio += (targetRatio - this.delayedHealthRatio) * slow;
            } else {
                this.delayedHealthRatio = this.animatedHealthRatio;
            }
        }

        this.updateParticles(this.activeTarget, dt);
        this.renderMoonLightCard(parent, this.activeTarget, currentHealth, animOutput);
    }

    private void renderMoonLightCard(TargetHUD parent, LivingEntity target, float currentHealth, float animOutput) {
        float alpha = MathHelper.clamp(animOutput, 0.0F, 1.0F);
        float userScale = parent.scale.getCurrentValue();

        // 计算右侧起点与动态宽度，确保名字和全部装备（最多 6 件：主手/副手 + 4 件护甲）100% 完整装下不截断
        float dividerX = HEAD_X + HEAD_SIZE + 9.0F;
        float contentX = dividerX + 10.0F;
        String rawName = this.getDisplayName(target);
        float nameW = this.measureHarmony(rawName, 16.0F, SkijaFontRenderer.FontWeight.MEDIUM);

        int roundedHalfHp = Math.round((currentHealth + target.getAbsorptionAmount()) * 2.0F) / 2;
        String hpText = roundedHalfHp + "HP";
        float hpW = this.measureHarmony(hpText, 13.0F, SkijaFontRenderer.FontWeight.REGULAR);

        List<ItemStack> items = this.showArmor.getCurrentValue() ? this.collectEquipment(target, false) : List.of();
        float itemStep = 17.0F;
        float middleRowW = hpW + (items.isEmpty() ? 0.0F : (11.0F + items.size() * itemStep));

        float requiredRight = Math.max(nameW, middleRowW);
        float rawWidth = MathHelper.clamp(contentX + requiredRight + 14.0F, MIN_CARD_WIDTH, MAX_CARD_WIDTH);
        float targetWidth = Math.round(rawWidth * 0.5F) * 2.0F;
        this.currentWidth = targetWidth;

        float posX = Math.round(parent.getX());
        float posY = Math.round(parent.getY());
        float scaledW = targetWidth * userScale;
        float scaledH = CARD_HEIGHT * userScale;
        float centerX = posX + scaledW * 0.5F;
        float centerY = posY + scaledH * 0.5F;

        boolean useBlur = parent.shouldUseBlur() && alpha > 0.08F && TargetHudShader.prepareBlur(16, 1.0F);
        boolean useAmbient = !useBlur && alpha > 0.08F && TargetHudShader.prepareAmbientSnapshot();

        // MoonLight 原版整体缩放变换：translate(center) -> scale(animation.getOutput()) -> translate(-center)
        GL11.glPushMatrix();
        GL11.glTranslatef(centerX, centerY, 0.0F);
        GL11.glScalef(userScale * animOutput, userScale * animOutput, 1.0F);
        GL11.glTranslatef(-targetWidth * 0.5F, -CARD_HEIGHT * 0.5F, 0.0F);

        // 1. 柔和外阴影 + Jello 原生背景体系（开启 Blur 用丝滑奶油毛玻璃；关闭 Blur 同 TabGUI 采样真实环境原色垂直平滑渐变）
        RenderUtil.drawRoundedRect(2.0F, 2.0F, targetWidth - 4.0F, CARD_HEIGHT - 4.0F, 12.0F, 0.62F * alpha);
        if (useBlur) {
            TargetHudShader.drawRoundedBlur(0.0F, 0.0F, targetWidth, CARD_HEIGHT, CARD_RADIUS, alpha);
            TargetHudShader.drawRoundedRect(0.0F, 0.0F, targetWidth, CARD_HEIGHT, CARD_RADIUS,
                    RenderUtil2.applyAlpha(ClientColors.MID_GREY.getColor(), 0.08F * alpha));
        } else if (useAmbient) {
            TargetHudShader.drawRoundedAmbientBackdrop(0.0F, 0.0F, targetWidth, CARD_HEIGHT, CARD_RADIUS, alpha);
            TargetHudShader.drawRoundedRect(0.0F, 0.0F, targetWidth, CARD_HEIGHT, CARD_RADIUS,
                    RenderUtil2.applyAlpha(ClientColors.MID_GREY.getColor(), 0.08F * alpha));
        } else {
            TargetHudShader.drawRoundedRect(0.0F, 0.0F, targetWidth, CARD_HEIGHT, CARD_RADIUS,
                    RenderUtil2.applyAlpha(ClientColors.MID_GREY.getColor(), 0.45F * alpha));
        }

        // 2. 左侧三边等距居中圆角头像（x=12, y=12, size=48 -> 上/下/左全部严格 12px 对称居中）
        this.drawRoundedHead(target, HEAD_X, HEAD_Y, HEAD_SIZE, HEAD_RADIUS, alpha, false);

        // 3. 头像右侧极细竖向分割线
        TargetHudShader.drawRoundedRect(dividerX, HEAD_Y + 1.0F, 1.2F, HEAD_SIZE - 2.0F, 0.6F,
                RenderUtil2.applyAlpha(ClientColors.LIGHT_GREYISH_BLUE.getColor(), 0.22F * alpha));

        // 4. 右侧信息区
        float contentRight = targetWidth - 12.0F;
        float barW = Math.max(40.0F, contentRight - contentX);

        // 4.1 玩家名称（上移至 9.0F，与中行拉开舒适呼吸间距）
        String name = this.ellipsizeHarmony(rawName, 16.0F, SkijaFontRenderer.FontWeight.MEDIUM, barW);
        this.drawHarmony(
                name,
                contentX,
                9.0F,
                16.0F,
                RenderUtil2.applyAlpha(ClientColors.LIGHT_GREYISH_BLUE.getColor(), 0.96F * alpha),
                SkijaFontRenderer.FontWeight.MEDIUM
        );

        // 4.2 中行：纯鸿蒙 HP + 极细竖线 + 全部装备紧凑展示
        float midY = 31.0F;
        this.drawHarmony(
                hpText,
                contentX,
                midY + 1.0F,
                13.0F,
                RenderUtil2.applyAlpha(ClientColors.LIGHT_GREYISH_BLUE.getColor(), 0.86F * alpha),
                SkijaFontRenderer.FontWeight.REGULAR
        );

        if (!items.isEmpty()) {
            float sepX = Math.round(contentX + hpW + 5.0F);
            TargetHudShader.drawRoundedRect(sepX, midY + 2.5F, 1.0F, 11.5F, 0.5F,
                    RenderUtil2.applyAlpha(ClientColors.LIGHT_GREYISH_BLUE.getColor(), 0.34F * alpha));

            float itemX = sepX + 5.0F;
            for (ItemStack stack : items) {
                this.renderEquipmentItem(target, stack, itemX, midY, 16.0F);
                itemX += itemStep;
            }
        }

        // 4.3 底部纤细 SDF 圆角渐变血条（底边在 60.0F，与左侧头像底边 60.0F 严格齐平）
        float barY = 52.5F;
        float barH = 7.5F;
        float barR = 3.75F;

        TargetHudShader.drawRoundedRect(contentX, barY, barW, barH, barR,
                RenderUtil2.applyAlpha(0x10131A, 0.54F * alpha));

        float delayedW = this.delayedHealthRatio > 0.005F
                ? Math.max(barH, barW * MathHelper.clamp(this.delayedHealthRatio, 0.0F, 1.0F))
                : 0.0F;
        if (delayedW > 1.0F) {
            TargetHudShader.drawRoundedRect(contentX, barY, delayedW, barH, barR,
                    RenderUtil2.applyAlpha(0xFF7B85, 0.36F * alpha));
        }

        float healthW = currentHealth > 0.01F
                ? Math.max(barH, barW * MathHelper.clamp(this.animatedHealthRatio, 0.0F, 1.0F))
                : 0.0F;
        if (healthW > 1.0F) {
            int startCol = this.accentStart.getCurrentValue();
            int endCol = this.accentEnd.getCurrentValue();
            if (this.animatedHealthRatio < 0.35F) {
                float danger = (0.35F - this.animatedHealthRatio) / 0.35F;
                startCol = interpolateColor(startCol, 0xFFFF9A9E, danger);
                endCol = interpolateColor(endCol, 0xFFFF5E6C, danger);
            }
            TargetHudShader.drawRoundedGradientHorizontal(
                    contentX, barY, healthW, barH, barR,
                    RenderUtil2.applyAlpha(startCol, alpha),
                    RenderUtil2.applyAlpha(endCol, alpha)
            );
        }

        // 5. 受击粒子（1:1 复刻 MoonLight ParticleRenderer：从头像中心向外飘散阻尼衰减）
        if (this.particlesEnabled.getCurrentValue() && !this.particles.isEmpty()) {
            for (HitParticle p : this.particles) {
                if (p.opacity > 0.02F) {
                    int pCol = RenderUtil2.applyAlpha(p.color, p.opacity * alpha);
                    TargetHudShader.drawRoundedRect(p.x, p.y, p.size, p.size, p.size * 0.5F, pCol);
                }
            }
        }

        GL11.glPopMatrix();
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private void updateParticles(LivingEntity target, float dt) {
        if (!this.particlesEnabled.getCurrentValue()) {
            this.particles.clear();
            return;
        }
        if (target.hurtTime == 9 && !this.sentParticlesForCurrentHit) {
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            float originX = HEAD_X + HEAD_SIZE * 0.5F;
            float originY = HEAD_Y + HEAD_SIZE * 0.5F;
            int cStart = this.accentStart.getCurrentValue();
            int cEnd = this.accentEnd.getCurrentValue();
            for (int i = 0; i <= 10; i++) {
                float vx = (float) ((rng.nextDouble() - 0.5) * 2.0 * 165.0);
                float vy = (float) ((rng.nextDouble() - 0.5) * 2.0 * 165.0);
                float size = (float) rng.nextDouble(7.0, 9.5);
                int col = (i % 2 == 0) ? cStart : cEnd;
                this.particles.add(new HitParticle(originX - size * 0.5F, originY - size * 0.5F, vx, vy, size, col));
            }
            this.sentParticlesForCurrentHit = true;
        } else if (target.hurtTime <= 8) {
            this.sentParticlesForCurrentHit = false;
        }

        float stepScale = dt * 60.0F;
        float damping = (float) Math.pow(0.94, stepScale);
        Iterator<HitParticle> it = this.particles.iterator();
        while (it.hasNext()) {
            HitParticle p = it.next();
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.vx *= damping;
            p.vy *= damping;
            p.opacity -= 0.95F * dt;
            if (p.opacity <= 0.01F) {
                it.remove();
            }
        }
    }

    private static final class HitParticle {
        float x;
        float y;
        float vx;
        float vy;
        final float size;
        final int color;
        float opacity = 1.0F;

        HitParticle(float x, float y, float vx, float vy, float size, int color) {
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
            this.size = size;
            this.color = color;
        }
    }
}
