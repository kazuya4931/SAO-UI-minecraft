package com.saoui.mixin;

import com.saoui.combat.SaoSwordSkillClient;
import com.saoui.combat.SaoWeaponGlowRenderer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.feature.FeatureRendererContext;
import net.minecraft.client.render.entity.feature.HeldItemFeatureRenderer;
import net.minecraft.client.render.entity.model.EntityModel;
import net.minecraft.client.render.entity.model.ModelWithArms;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Arm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Renders the single-color luminous SAO Sword Skill aura on a player's bare main hand in 3rd-person view. */
@Mixin(HeldItemFeatureRenderer.class)
public abstract class HeldItemFeatureRendererMixin<T extends LivingEntity, M extends EntityModel<T> & ModelWithArms>
        extends FeatureRenderer<T, M> {
    protected HeldItemFeatureRendererMixin(FeatureRendererContext<T, M> context) {
        super(context);
    }

    @Inject(
            method = "render(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;ILnet/minecraft/entity/LivingEntity;FFFFFF)V",
            at = @At("HEAD")
    )
    private void saoui$renderThirdPersonBareHandGlow(MatrixStack matrices, VertexConsumerProvider vertexConsumers,
                                                     int light, T entity, float limbAngle, float limbDistance,
                                                     float tickDelta, float animationProgress, float headYaw,
                                                     float headPitch, CallbackInfo ci) {
        if (!(entity instanceof PlayerEntity player)) return;
        if (!player.getMainHandStack().isEmpty()) return;
        if (!SaoSwordSkillClient.isGlowing(player.getUuid())) return;

        Arm mainArm = player.getMainArm();
        matrices.push();
        if (this.getContextModel().child) {
            matrices.translate(0.0f, 0.75f, 0.0f);
            matrices.scale(0.5f, 0.5f, 0.5f);
        }
        this.getContextModel().setArmAngle(mainArm, matrices);
        SaoWeaponGlowRenderer.renderBareHandGlow(player, mainArm, false, matrices, vertexConsumers);
        matrices.pop();
    }
}
