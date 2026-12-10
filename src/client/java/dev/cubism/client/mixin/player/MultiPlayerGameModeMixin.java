package dev.cubism.client.mixin.player;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.network.CubeNetworking;
import dev.cubism.seam.ItemAim;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.prediction.PredictiveAction;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
	// 服务端将命中读取为相对实体的偏移。跨接缝的命中显示在实体所在区域之外。
	@ModifyExpressionValue(method = "interact", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/EntityHitResult;getLocation()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 cubism$hitInEntityRegion(Vec3 location, @Local(argsOnly = true) Entity entity) {
		SeamLayout layout = SeamLayout.of(entity.level());
		return layout == null ? location : SeamInteraction.intoRegionOf(layout, location, entity.getX(), entity.getZ());
	}

	/**
	 * 客户端使用与服务端相同的方块逻辑来预测使用操作。在接缝旁，该逻辑会读取楔形之外的方块，
	 * 例如比较器下方或火焰周围的方块，因此预测会像服务端一样跨接缝读取。参见 {@code LevelMixin}。
	 */
	@WrapMethod(method = "useItemOn")
	private InteractionResult cubism$predictUseOnAcrossSeams(LocalPlayer player, InteractionHand hand, BlockHitResult hit, Operation<InteractionResult> original) {
		return SeamInteraction.predict(() -> original.call(player, hand, hit));
	}

	@WrapMethod(method = "useItem")
	private InteractionResult cubism$predictUseAcrossSeams(Player player, InteractionHand hand, Operation<InteractionResult> original) {
		return SeamInteraction.predict(() -> original.call(player, hand));
	}

	/** 服务端从相机的眼睛位置瞄准物品，与准星一致。参见 {@link ItemAim}。 */
	@WrapOperation(method = "useItem", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;startPrediction(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/client/multiplayer/prediction/PredictiveAction;)V"))
	private void cubism$sendItemEye(MultiPlayerGameMode gameMode, ClientLevel level, PredictiveAction prediction, Operation<Void> original, @Local(argsOnly = true) Player player) {
		if (SeamLayout.of(level) == null || !ClientPlayNetworking.canSend(CubeNetworking.ItemEyePayload.TYPE)) {
			original.call(gameMode, level, prediction);
			return;
		}
		original.call(gameMode, level, (PredictiveAction) sequence -> {
			ClientPlayNetworking.send(new CubeNetworking.ItemEyePayload(sequence, ItemAim.eye(player, player.getEyePosition()).subtract(player.position())));
			return prediction.predict(sequence);
		});
	}
}
