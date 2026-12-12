package com.mentalfrostbyte.jello.module.impl.gui.jello;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.event.impl.game.network.EventSendPacket;
import com.mentalfrostbyte.jello.managers.GuiManager;
import com.mentalfrostbyte.jello.module.Draggable;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.data.ModuleCategory;
import com.mentalfrostbyte.jello.module.data.ModuleWithModuleSettings;
import com.mentalfrostbyte.jello.module.impl.combat.KillAura;
import com.mentalfrostbyte.jello.module.impl.gui.jello.targethud.AbstractTargetHUDStyle;
import com.mentalfrostbyte.jello.module.impl.gui.jello.targethud.MoonLightTargetHUD;
import com.mentalfrostbyte.jello.module.impl.gui.jello.targethud.SigmaNGTargetHUD;
import com.mentalfrostbyte.jello.module.settings.impl.BooleanSetting;
import com.mentalfrostbyte.jello.module.settings.impl.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.play.client.CUseEntityPacket;
import net.minecraft.scoreboard.Score;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.Scoreboard;
import team.sdhq.eventBus.annotations.EventTarget;

/**
 * TargetHUD 父模块（ModuleWithModuleSettings 多样式架构）。
 * <p>
 * 统一管理坐标 (X/Y)、缩放、毛玻璃开关、目标解析与聊天栏拖拽命中判定，
 * 通过 "Style" 切换具体渲染子模块：
 * - SigmaNG：SigmaNG 原版风格完整移植
 * - MoonLight：MoonLight Type 2 紧凑布局 + Jello 配色适配
 */
public class TargetHUD extends ModuleWithModuleSettings implements Draggable {

    private static final long MANUAL_TARGET_HOLD_MS = 2500L;

    public final NumberSetting<Float> x;
    public final NumberSetting<Float> y;
    public final NumberSetting<Float> scale;
    public final BooleanSetting blur;
    public final BooleanSetting healthBypass;

    private LivingEntity manualAttackTarget;
    private long lastManualAttackTime;

    public TargetHUD() {
        super(
                ModuleCategory.GUI,
                "TargetHud",
                "Target HUD",
                "Style",
                new SigmaNGTargetHUD(),
                new MoonLightTargetHUD()
        );
        this.setAvailableOnClassic(false);
        this.x = new NumberSetting<>("X", "Horizontal position", 420.0F, 0.0F, 10000.0F, 1.0F);
        this.y = new NumberSetting<>("Y", "Vertical position", 300.0F, 0.0F, 10000.0F, 1.0F);
        this.scale = new NumberSetting<>("Scale", "HUD scale", 1.0F, 0.5F, 2.0F, 0.05F);
        this.blur = new BooleanSetting("Blur", "Enable Jello frosted glass blur", true);
        this.healthBypass = new BooleanSetting("Health Bypass", "Read scoreboard health when available", false);
        this.registerSetting(this.x, this.y, this.scale, this.blur, this.healthBypass);
    }

    @Override
    public void onDisable() {
        super.onDisable();
        this.manualAttackTarget = null;
    }

    @EventTarget
    public void onSendPacket(EventSendPacket event) {
        if (!this.isEnabled() || mc.world == null || mc.player == null) {
            return;
        }
        if (event.packet instanceof CUseEntityPacket packet
                && packet.getAction() == CUseEntityPacket.Action.ATTACK) {
            Entity entity = packet.getEntityFromWorld(mc.world);
            if (entity instanceof LivingEntity && entity != mc.player) {
                this.manualAttackTarget = (LivingEntity) entity;
                this.lastManualAttackTime = System.currentTimeMillis();
            }
        }
    }

    public boolean shouldUseBlur() {
        return this.blur.getCurrentValue();
    }

    public LivingEntity resolveTarget() {
        if (KillAura.targetEntity instanceof LivingEntity auraTarget && isValidLivingTarget(auraTarget)) {
            return auraTarget;
        }
        if (KillAura.targetData != null
                && KillAura.targetData.getEntity() instanceof LivingEntity timedTarget
                && isValidLivingTarget(timedTarget)) {
            return timedTarget;
        }
        if (this.manualAttackTarget != null) {
            boolean expired = System.currentTimeMillis() - this.lastManualAttackTime > MANUAL_TARGET_HOLD_MS;
            if (!expired && isValidLivingTarget(this.manualAttackTarget)
                    && mc.player.getDistance(this.manualAttackTarget) <= 12.0F) {
                return this.manualAttackTarget;
            }
            this.manualAttackTarget = null;
        }
        if (mc.currentScreen instanceof ChatScreen) {
            return mc.player;
        }
        return null;
    }

    public float getEffectiveHealth(LivingEntity target) {
        float health = target.getHealth();
        if (this.healthBypass.getCurrentValue() && target instanceof PlayerEntity player && mc.world != null) {
            Scoreboard scoreboard = player.getWorldScoreboard();
            ScoreObjective objective = scoreboard.getObjectiveInDisplaySlot(2);
            if (objective != null) {
                Score score = scoreboard.getOrCreateScore(player.getScoreboardName(), objective);
                health = (float) score.getScorePoints();
            }
        }
        return health;
    }

    private static boolean isValidLivingTarget(LivingEntity entity) {
        return entity != null && entity.isAlive() && entity.getHealth() > 0.0F;
    }

    @Override
    public void setX(float v) {
        this.x.setCurrentValue(Math.max(0.0F, v));
    }

    @Override
    public void setY(float v) {
        this.y.setCurrentValue(Math.max(0.0F, v));
    }

    @Override
    public float getX() {
        return this.x.getCurrentValue();
    }

    @Override
    public float getY() {
        return this.y.getCurrentValue();
    }

    /**
     * renderWatermark 的 GL 缩放系数：1/guiScale * GuiManager.scaleFactor。
     * 绘制坐标在渲染空间，鼠标坐标在标准 GUI 空间，两者相差此系数。
     */
    public static float getRenderScale() {
        return (1.0F / (float) Minecraft.getInstance().getMainWindow().getGuiScaleFactor()) * GuiManager.scaleFactor;
    }

    @Override
    public boolean isHover(double mx, double my) {
        float rs = getRenderScale();
        double mxR = mx / rs;
        double myR = my / rs;
        float s = this.scale.getCurrentValue();
        float xPos = this.getX();
        float yPos = this.getY();

        float baseW = 240.0F;
        float baseH = 80.0F;
        Module active = this.getModWithTypeSetToName();
        if (active instanceof AbstractTargetHUDStyle style) {
            baseW = style.getBaseWidth();
            baseH = style.getBaseHeight();
        }
        return mxR >= xPos && mxR <= xPos + baseW * s && myR >= yPos && myR <= yPos + baseH * s;
    }

    public static boolean isClickable(double x, double y, double dx, double dy, double mx, double my) {
        return mx >= x && mx <= dx && my >= y && my <= dy;
    }
}
