package com.mentalfrostbyte.jello.module.impl.gui.jello.targethud;

import com.mentalfrostbyte.jello.event.impl.game.render.EventRender2DOffset;
import com.mentalfrostbyte.jello.module.impl.gui.jello.TargetHUD;
import com.mentalfrostbyte.jello.module.settings.impl.ColorSetting;
import com.mentalfrostbyte.jello.module.settings.impl.ModeSetting;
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

import java.util.List;

/**
 * 样式 1：SigmaNG TargetHUD 样式。
 * <p>
 * 使用独立实时高斯模糊 SDF 圆角底板、纯鸿蒙（HarmonyOS Sans SC）字体、
 * SDF 抗锯齿圆角真实生物/玩家头像、6 格微圆角装备槽与保留的渐变发光圆角血条。
 */
public class SigmaNGTargetHUD extends AbstractTargetHUDStyle {

    private static final float DESIGN_WIDTH = 120.0F;
    private static final float DESIGN_HEIGHT = 40.0F;
    private static final float BASE_RENDER_SCALE = 2.0F;
    private static final float CARD_RADIUS = 7.0F;

    private final ModeSetting animationMode;
    private final ColorSetting color1;
    private final ColorSetting color2;

    private LivingEntity activeTarget;
    private float animProgress = 0.0F;
    private float alphaProgress = 0.0F;
    private float healthRatio = 0.0F;
    private float absorbRatio = 0.0F;
    private long lastFrameNs = 0L;

    public SigmaNGTargetHUD() {
        super("SigmaNG", "SigmaNG style TargetHUD");
        this.animationMode = new ModeSetting("Animation", "Open/close animation curve", 0, "Jello", "Smooth", "Ease");
        this.color1 = new ColorSetting("Color 1", "Primary gradient color", 0xFF66B2FF);
        this.color2 = new ColorSetting("Color 2", "Secondary gradient color", 0xFFB88CFF);
        this.registerSetting(this.animationMode, this.color1, this.color2);
    }

    @Override
    public void onDisable() {
        super.onDisable();
        this.activeTarget = null;
        this.animProgress = 0.0F;
        this.alphaProgress = 0.0F;
        this.lastFrameNs = 0L;
    }

    @Override
    public float getBaseWidth() {
        return DESIGN_WIDTH * BASE_RENDER_SCALE;
    }

    @Override
    public float getBaseHeight() {
        return DESIGN_HEIGHT * BASE_RENDER_SCALE;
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

        long now = System.nanoTime();
        float dt = this.lastFrameNs == 0L ? 0.016F
                : MathHelper.clamp((now - this.lastFrameNs) / 1_000_000_000.0F, 0.001F, 0.1F);
        this.lastFrameNs = now;

        LivingEntity resolved = parent.resolveTarget();
        boolean closing = false;
        if (resolved != null) {
            this.activeTarget = resolved;
        } else {
            closing = true;
            if (this.animProgress <= 0.005F) {
                this.activeTarget = null;
            }
        }

        float alphaSpeed = 12.0F * dt;
        float scaleSpeed = 7.2F * dt;
        this.alphaProgress = moveTowards(this.alphaProgress, closing ? 0.0F : 1.0F, alphaSpeed);
        this.animProgress = moveTowards(this.animProgress, closing ? 0.0F : 1.0F, scaleSpeed);

        if (this.activeTarget == null || this.animProgress <= 0.005F) {
            return;
        }

        float currentHealth = parent.getEffectiveHealth(this.activeTarget);
        float maxHealth = Math.max(1.0F, this.activeTarget.getMaxHealth());
        float targetHealthRatio = MathHelper.clamp(currentHealth / maxHealth, 0.0F, 1.0F);
        float targetAbsorbRatio = MathHelper.clamp(this.activeTarget.getAbsorptionAmount() / maxHealth, 0.0F, 1.0F);

        float hpFactor = 1.0F - (float) Math.exp(-12.0F * dt);
        this.healthRatio += (targetHealthRatio - this.healthRatio) * hpFactor;
        this.absorbRatio += (targetAbsorbRatio - this.absorbRatio) * hpFactor;

        this.renderSigmaNG(parent, this.activeTarget, currentHealth);
    }

    private void renderSigmaNG(TargetHUD parent, LivingEntity target, float currentHealth) {
        float alpha = MathHelper.clamp(this.alphaProgress, 0.0F, 1.0F);
        float curveScale = this.computeAnimationScale(this.animProgress);
        float userScale = parent.scale.getCurrentValue();

        float posX = Math.round(parent.getX());
        float posY = Math.round(parent.getY());
        float w = this.getBaseWidth();
        float h = this.getBaseHeight();
        float centerX = posX + w * userScale * 0.5F;
        float centerY = posY + h * userScale * 0.5F;

        boolean useBlur = parent.shouldUseBlur() && alpha > 0.08F && TargetHudShader.prepareBlur(16, 1.0F);
        boolean useAmbient = !useBlur && alpha > 0.08F && TargetHudShader.prepareAmbientSnapshot();

        GL11.glPushMatrix();
        GL11.glTranslatef(centerX, centerY, 0.0F);
        GL11.glScalef(userScale * curveScale, userScale * curveScale, 1.0F);
        GL11.glTranslatef(-w * 0.5F, -h * 0.5F, 0.0F);

        // 1. 9-slice 柔和外阴影
        RenderUtil.drawRoundedRect(2.0F, 2.0F, w - 4.0F, h - 4.0F, 12.0F, 0.65F * alpha);

        // 2. 背景层：
        // - 开启 Blur：无网格纹三阶丝滑奶油毛玻璃（还原并强化之前好看的模糊质感）
        // - 关闭 Blur：1:1 复刻 TabGUI 采样屏幕真实环境原色垂直平滑渐变（不掺黑、不偏蓝）
        if (useBlur) {
            TargetHudShader.drawRoundedBlur(0.0F, 0.0F, w, h, CARD_RADIUS, alpha);
            TargetHudShader.drawRoundedRect(0.0F, 0.0F, w, h, CARD_RADIUS,
                    RenderUtil2.applyAlpha(ClientColors.MID_GREY.getColor(), 0.06F * alpha));
        } else if (useAmbient) {
            TargetHudShader.drawRoundedAmbientBackdrop(0.0F, 0.0F, w, h, CARD_RADIUS, alpha);
            TargetHudShader.drawRoundedRect(0.0F, 0.0F, w, h, CARD_RADIUS,
                    RenderUtil2.applyAlpha(ClientColors.MID_GREY.getColor(), 0.06F * alpha));
        } else {
            TargetHudShader.drawRoundedRect(0.0F, 0.0F, w, h, CARD_RADIUS,
                    RenderUtil2.applyAlpha(ClientColors.MID_GREY.getColor(), 0.45F * alpha));
        }

        // 3. 左侧三边等距居中圆角头像（x=11, y=11, size=58 -> 上/下/左全部精确 11px 对称边距）
        this.drawRoundedHead(target, 11.0F, 11.0F, 58.0F, 7.0F, alpha, false);

        // 4. 目标名（上移至 7.5F，消除贴近装备栏的下坠感）
        float contentX = 81.0F;
        float barMaxW = (w - contentX) * 0.90F;
        String displayName = this.ellipsizeHarmony(
                this.getDisplayName(target), 17.0F, SkijaFontRenderer.FontWeight.MEDIUM, w - contentX - 10.0F);
        this.drawHarmony(
                displayName,
                contentX,
                7.5F,
                17.0F,
                RenderUtil2.applyAlpha(ClientColors.LIGHT_GREYISH_BLUE.getColor(), alpha),
                SkijaFontRenderer.FontWeight.MEDIUM
        );

        // 5. 6 格 SDF 圆角装备栏（整数像素对齐 18x18 槽位 + 16x16 原生 1:1 图标）
        List<ItemStack> stacks = this.collectEquipment(target, true);
        int slotCount = Math.min(stacks.size(), 6);
        int slotBg = RenderUtil2.applyAlpha(0xFFFFFF, (50.0F / 255.0F) * alpha);
        float slotY = 30.0F;
        float slotSize = 18.0F;
        float slotStep = 20.0F;
        for (int i = 0; i < slotCount; i++) {
            TargetHudShader.drawRoundedRect(contentX + i * slotStep, slotY, slotSize, slotSize, 3.8F, slotBg);
        }
        for (int i = 0; i < slotCount; i++) {
            this.renderEquipmentItem(target, stacks.get(i), contentX + i * slotStep + 1.0F, slotY + 1.0F, 16.0F);
        }

        // 6. 底部 SDF 渐变发光圆角血条（修复残血如只剩 1 滴血时压扁畸形问题，保持最小饱满圆润胶囊形态）
        float barY = 53.5F;
        float barH = 7.6F;
        float barR = 3.8F;
        float rawHealthW = barMaxW * this.healthRatio;
        float drawHealthW = currentHealth > 0.01F ? Math.max(barH, rawHealthW) : 0.0F;
        float absorbW = this.absorbRatio > 0.005F ? Math.max(barH, barMaxW * this.absorbRatio) : 0.0F;

        int c1 = getAnimatedGradientColor(this.color1.getCurrentValue(), this.color2.getCurrentValue(), 0, 10);
        int c2 = getAnimatedGradientColor(this.color1.getCurrentValue(), this.color2.getCurrentValue(), 100, 10);
        float barAlpha = (float) Math.sqrt(alpha);

        TargetHudShader.drawRoundedRect(contentX, barY, barMaxW, barH, barR, RenderUtil2.applyAlpha(0x161820, 0.72F * alpha));

        if (drawHealthW > 0.5F) {
            float glowSoft = MathHelper.clamp(drawHealthW * 0.45F, 2.2F, 6.0F);
            TargetHudShader.drawRoundedGlowHorizontal(
                    contentX, barY, drawHealthW, barH, barR, glowSoft,
                    RenderUtil2.applyAlpha(c1, barAlpha),
                    RenderUtil2.applyAlpha(c2, barAlpha)
            );
            TargetHudShader.drawRoundedGradientHorizontal(
                    contentX, barY, drawHealthW, barH, barR,
                    RenderUtil2.applyAlpha(c1, barAlpha),
                    RenderUtil2.applyAlpha(c2, barAlpha)
            );
        }

        if (absorbW > 0.5F) {
            int absorbColor = RenderUtil2.applyAlpha(blendWithWhite(c1, 0.5F), barAlpha);
            TargetHudShader.drawRoundedRect(contentX, barY, absorbW, barH, barR, absorbColor);
        }

        // 7. 随血条末端动态居中的超清纯鸿蒙血量数字（去除冗余 .0 尾巴，低血量时与胶囊末端自然居中对齐）
        String hpText = formatCleanHealth(currentHealth);
        float hpW = this.measureHarmony(hpText, 12.0F, SkijaFontRenderer.FontWeight.MEDIUM);
        float anchorX = drawHealthW <= barH + 2.0F ? (contentX + drawHealthW * 0.5F) : (contentX + drawHealthW);
        float hpCenterX = MathHelper.clamp(anchorX, contentX + hpW * 0.5F, contentX + barMaxW - hpW * 0.5F);
        this.drawHarmonyCentered(
                hpText,
                hpCenterX,
                barY + barH + 2.0F,
                12.0F,
                RenderUtil2.applyAlpha(0xFFFFFF, alpha),
                SkijaFontRenderer.FontWeight.MEDIUM
        );

        GL11.glPopMatrix();
        RenderSystem.color4f(1.0F, 1.0F, 1.0F, 1.0F);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private float computeAnimationScale(float t) {
        float clamped = MathHelper.clamp(t, 0.0F, 1.0F);
        String mode = this.animationMode.getCurrentValue();
        if ("Jello".equals(mode)) {
            float eased = cubicBezierY(clamped, 0.17F, 1.0F, 0.51F, 1.0F);
            float scaled = eased * 1.18F;
            if (scaled > 1.09F) {
                scaled = 1.18F - scaled + 1.0F;
            }
            return scaled;
        }
        if ("Ease".equals(mode)) {
            return cubicBezierY(clamped, 0.17F, 1.0F, 0.51F, 1.0F);
        }
        return clamped;
    }

    private static float cubicBezierY(float x, float x1, float y1, float x2, float y2) {
        if (x <= 0.0F) {
            return 0.0F;
        }
        if (x >= 1.0F) {
            return 1.0F;
        }
        float lo = 0.0F;
        float hi = 1.0F;
        float t = x;
        for (int i = 0; i < 12; i++) {
            float inv = 1.0F - t;
            float bx = 3.0F * inv * inv * t * x1 + 3.0F * inv * t * t * x2 + t * t * t;
            if (bx < x) {
                lo = t;
            } else {
                hi = t;
            }
            t = (lo + hi) * 0.5F;
        }
        float inv = 1.0F - t;
        return 3.0F * inv * inv * t * y1 + 3.0F * inv * t * t * y2 + t * t * t;
    }

    private static String formatCleanHealth(float hp) {
        float rounded = Math.round(hp * 10.0F) / 10.0F;
        if (Math.abs(rounded - Math.round(rounded)) < 0.05F) {
            return String.valueOf(Math.round(rounded));
        }
        return String.format("%.1f", rounded);
    }

    private static float moveTowards(float current, float target, float maxDelta) {
        if (Math.abs(target - current) <= maxDelta) {
            return target;
        }
        return current + Math.signum(target - current) * maxDelta;
    }
}
