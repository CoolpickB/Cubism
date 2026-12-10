package dev.cubism.client.mixin.world;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.client.CrossingCarts;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.CubeSky;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 环境方块刻会播放相机附近方块的声音和粒子，例如流水、熔岩、火和火把。它在自己区域中的相机周围
 * 选取位置，而在那里，相邻面的方块在楔形之外是被清除的空气。现在那里的位置会转到它所代表的方块，
 * 该方块的声音和粒子会移到其显示位置，参见 {@link SoundEngineMixin} 和 {@link ParticleEngineMixin}。
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
	@Unique private final int[] cubism$owner = new int[3];

	@WrapOperation(method = "doAnimateTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos$MutableBlockPos;set(III)Lnet/minecraft/core/BlockPos$MutableBlockPos;"))
	private BlockPos.MutableBlockPos cubism$animateAcrossSeam(BlockPos.MutableBlockPos pos, int x, int y, int z, Operation<BlockPos.MutableBlockPos> original) {
		SeamLayout layout = SeamClient.layout;
		int[] owner = this.cubism$owner;
		if (layout != null && layout.inRegion(x, z) && !layout.insideWedge(x, y, z) && layout.ownerStorage(x, y, z, owner)) {
			return original.call(pos, owner[0], owner[1], owner[2]);
		}
		return original.call(pos, x, y, z);
	}

	/** 闪电照亮天气之下的天空。在大气之上，它随雨一起淡出，参见 {@link LevelRainMixin}。 */
	@ModifyReturnValue(method = "getSkyFlashTime", at = @At("RETURN"))
	private int cubism$flashUnderAir(int time) {
		return time <= 0 || !CubeSky.active() ? time : Math.round(time * (1.0F - CubeSky.fogClear()));
	}

	/**
	 * 客户端会对其拥有的每个区块中的实体执行刻，而服务端只在跨接缝方向上视距和模拟距离中较小者的范围内
	 * 对其他面的区块执行刻，参见 ChunkMapMixin。那之外的弹射物在服务端静止不动，而客户端却让它继续飞行：
	 * 带有忠诚的三叉戟会以一个无法跨越接缝、也无法被拾取的副本形式飞回。
	 */
	@Inject(method = "tickNonPassenger", at = @At("HEAD"), cancellable = true)
	private void cubism$holdUnsimulatedProjectile(Entity entity, CallbackInfo ci) {
		SeamLayout layout = SeamClient.layout;
		Entity player = Minecraft.getInstance().player;
		if (layout == null || player == null || !(entity instanceof Projectile)) {
			return;
		}
		// 在玩家所在的面上保持不变，由原版决定。
		Vec3 at = entity.position();
		Vec3 shown = SeamInteraction.intoRegionOf(layout, at, player.getX(), player.getZ());
		if (shown != at && new ChunkPos(Mth.floor(shown.x) >> 4, Mth.floor(shown.z) >> 4).getChessboardDistance(player.chunkPosition())
			> Math.min(Minecraft.getInstance().options.getEffectiveRenderDistance(), ((ClientLevel) (Object) this).getServerSimulationDistance())) {
			ci.cancel();
		}
	}

	/** 在刻的插值之后，参见 {@link CrossingCarts#coast} 和 {@link CrossingCarts#crossWhenThere}。 */
	@Inject(method = "tickNonPassenger", require = 1, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;commonTick()V", shift = At.Shift.AFTER))
	private void cubism$coastCrossingCart(Entity entity, CallbackInfo ci) {
		if (entity instanceof AbstractMinecart cart) {
			CrossingCarts.coast(cart);
			CrossingCarts.crossWhenThere(cart);
		}
	}

	@Shadow private int serverSimulationDistance;

	/** 在另一个面上死亡的实体按其显示位置而非存储位置判定是否在范围内，因此它会倒下并变红。 */
	@ModifyReturnValue(method = "shouldTickDeath", at = @At("RETURN"))
	private boolean cubism$deathAcrossSeam(boolean inRange, @Local(argsOnly = true) Entity entity) {
		SeamLayout layout = SeamClient.layout;
		Entity player = Minecraft.getInstance().player;
		if (inRange || layout == null || player == null) {
			return inRange;
		}
		Vec3 shown = SeamInteraction.intoRegionOf(layout, entity.position(), player.getX(), player.getZ());
		return ChunkPos.containing(BlockPos.containing(shown)).getChessboardDistance(player.chunkPosition()) <= this.serverSimulationDistance;
	}
}
