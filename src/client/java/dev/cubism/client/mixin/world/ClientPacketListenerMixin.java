package dev.cubism.client.mixin.world;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.client.CrossingCarts;
import dev.cubism.client.CubeFlight;
import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.debug.LoadTrace;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundMoveMinecartPacket;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 跨接缝的移动距离太远而无法插值，因此原版把旧位置设为新位置。于是实体会静止到下一刻，
 * 跳过一两帧。这里旧位置经过相同的面变换，实体在新区域中平滑地继续移动。
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	/** 跨接缝时，实体与面变换所放置的位置之间的偏移小于此距离，单位为方块。 */
	@Unique private static final double MAX_CROSSING_JUMP = 8.0;
	/** 被携带的位置，从 {@code setPos} 调用到其后的 {@code setOldPosAndRot} 调用。 */
	@Unique private static CrossingCarts.@Nullable Carried cubism$crossed;
	/** 玩家的载具是否刚刚跨越并带着玩家一起旋转，直到原版放置骑乘者为止。 */
	@Unique private static boolean cubism$riderCarried;

	@Inject(method = "handleLogin", at = @At("TAIL"))
	private void cubism$traceLogin(CallbackInfo ci) {
		LoadTrace.event("client: login packet handled");
	}

	/** 原版会在主线程上再次运行处理器。第一次运行在网络线程上，不会执行到末尾。 */
	@Inject(method = "handleLevelChunkWithLight", at = @At("TAIL"))
	private void cubism$countChunk(CallbackInfo ci) {
		LoadTraceClient.CHUNK_PACKETS.incrementAndGet();
	}

	@Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V", shift = At.Shift.AFTER))
	private void cubism$traceMovePlayer(net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
		if (LoadTrace.active()) {
			LoadTrace.event("client: player position packet " + packet.change().position() + " passenger=" + net.minecraft.client.Minecraft.getInstance().player.isPassenger());
		}
	}

	@Inject(method = "handleTeleportEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V", shift = At.Shift.AFTER))
	private void cubism$traceTeleportEntity(net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket packet, CallbackInfo ci) {
		if (LoadTrace.active()) {
			LoadTrace.event("client: teleport entity " + packet.id() + " to " + packet.change().position());
		}
	}

	@WrapOperation(method = "setValuesFromPositionPacket", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setPos(Lnet/minecraft/world/phys/Vec3;)V"))
	private static void cubism$carryOldPosition(Entity entity, Vec3 pos, Operation<Void> original) {
		Vec3 before = entity.position();
		Vec3 oldBefore = entity.oldPosition();
		original.call(entity, pos);
		cubism$crossed = cubism$carried(entity, before, oldBefore);
	}

	@WrapOperation(method = "setValuesFromPositionPacket", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setOldPosAndRot(Lnet/minecraft/world/phys/Vec3;FF)V"))
	private static void cubism$setCarriedOldPosition(Entity entity, Vec3 oldPos, float yRot, float xRot, Operation<Void> original) {
		if (cubism$crossed == null) {
			original.call(entity, oldPos, yRot, xRot);
		} else {
			cubism$easeFrom(entity, cubism$crossed, yRot, xRot);
		}
		cubism$crossed = null;
	}

	@WrapOperation(method = "handleEntityPositionSync", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;snapTo(Lnet/minecraft/world/phys/Vec3;FF)V"))
	private void cubism$carryOldPositionOnSync(Entity entity, Vec3 pos, float yRot, float xRot, Operation<Void> original) {
		Vec3 before = entity.position();
		Vec3 oldBefore = entity.oldPosition();
		original.call(entity, pos, yRot, xRot);
		CrossingCarts.Carried carried = cubism$carried(entity, before, oldBefore);
		if (carried != null) {
			cubism$easeFrom(entity, carried, yRot, xRot);
		}
	}

	/**
	 * 把实体放回其原来所在的位置（已携带到新区域），并像原版平滑普通移动那样，将其平滑过渡到服务端放置的位置。
	 * 矿车会从棱前的铁轨走到棱另一侧的铁轨，沿弯道走一两个方块，而其客户端落后于服务端：
	 * 瞬间跳变会立即移动骑乘者并旋转棱处的相机。
	 */
	@Unique
	private static void cubism$easeFrom(Entity entity, CrossingCarts.Carried carried, float yRot, float xRot) {
		if (entity == Minecraft.getInstance().player || entity.isLocalInstanceAuthoritative()) {
			entity.setOldPosAndRot(carried.old(), yRot, xRot);
			return;
		}
		Vec3 target = entity.position();
		entity.setPos(carried.position());
		entity.setOldPosAndRot(carried.old(), yRot, xRot);
		// 实验性矿车物理会沿其步骤继续平滑，而服务端接下来发送的步骤终止于它放置矿车的位置。
		// 平滑到那个位置后，矿车会在剩余步骤上后退一个方块，骑乘者也会上下晃动。
		if (entity instanceof AbstractMinecart cart) {
			if (cart.getBehavior() instanceof NewMinecartBehavior) {
				return;
			}
			CrossingCarts.easing(cart, carried.railWay());
		}
		entity.moveOrInterpolateTo(target, entity.getYRot(), entity.getXRot());
	}

	@Inject(method = {"handleTeleportEntity", "handleEntityPositionSync"}, at = @At("TAIL"))
	private void cubism$endRiderCarry(CallbackInfo ci) {
		cubism$riderCarried = false;
	}

	/**
	 * 服务端会旋转骑乘者的视角，但客户端会忽略服务端发送给骑乘中玩家的位置和视角。于是骑乘者
	 * 保留了旧区域的视角和最后位置：视图立即旋转 90 度，相机在一刻内穿过区域之间的虚空。
	 */
	@Unique
	private static void cubism$carryRider(Entity vehicle, int from, int to, double pivotY) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player != null && vehicle.hasIndirectPassenger(player)) {
			CubeFlight.carriedAcross(player, from, to, pivotY);
			cubism$riderCarried = true;
		}
	}

	/** 原版把骑乘者的最后位置设为新位置，相机会静止一刻。 */
	@WrapOperation(method = {"handleTeleportEntity", "handleEntityPositionSync"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;setOldPosAndRot()V"))
	private void cubism$keepCarriedRider(LocalPlayer player, Operation<Void> original) {
		if (!cubism$riderCarried) {
			original.call(player);
		}
		cubism$riderCarried = false;
	}

	/**
	 * 实验性矿车物理中，与之前的步骤位于不同区域的步骤属于此处绘制的矿车尚未到达的跨越，
	 * 参见 {@link CrossingCarts#crossWhenThere}。在矿车到达之前，这些步骤会移回矿车所在的区域。
	 */
	@Inject(method = "handleMinecartAlongTrack", at = @At(value = "INVOKE", target = "Ljava/util/List;addAll(Ljava/util/Collection;)Z", shift = At.Shift.AFTER))
	private void cubism$holdMinecartSteps(ClientboundMoveMinecartPacket packet, CallbackInfo ci, @Local AbstractMinecart cart, @Local NewMinecartBehavior behavior) {
		SeamLayout layout = SeamLayout.of(cart.level());
		int count = packet.lerpSteps().size();
		if (layout == null || count == 0) {
			return;
		}
		List<NewMinecartBehavior.MinecartStep> steps = behavior.lerpSteps;
		int first = steps.size() - count;
		Vec3 last = first > 0 ? steps.get(first - 1).position()
			: !behavior.currentLerpSteps.isEmpty() ? behavior.currentLerpSteps.getLast().position() : cart.position();
		Vec3 next = steps.get(first).position();
		int from = SeamInteraction.regionFace(layout, last.x, last.z);
		int to = SeamInteraction.regionFace(layout, next.x, next.z);
		if (from >= 0 && to >= 0 && from != to) {
			CrossingCarts.holdCrossing(cart, from, to);
		}
		int[] back = CrossingCarts.heldMotionBack(cart, layout);
		if (back != null) {
			for (int i = first; i < steps.size(); i++) {
				steps.set(i, SeamCrossing.turnedStep(back, steps.get(i), cart));
			}
		}
	}

	/**
	 * 实体原来所在的位置及其旧位置（已携带到新区域）；若从 {@code before} 开始的移动
	 * 不是跨接缝，则为 null。
	 */
	@Unique
	private static CrossingCarts.@Nullable Carried cubism$carried(Entity entity, Vec3 before, Vec3 oldBefore) {
		SeamLayout layout = SeamLayout.of(entity.level());
		int[] m = layout == null ? null : SeamInteraction.regionMotion(layout, before.x, before.z, entity.getX(), entity.getZ());
		// 矿车会在接下来的几刻中平滑移向服务端发送的位置，而传送不会停止这一过程。
		// 于是矿车会继续驶向旧区域中的目标：要么回到那里，要么沿着穿过两区域间虚空的直线前进。
		if (m != null) {
			entity.getInterpolation().cancel();
			// 客户端绘制实验性物理的矿车时，最多比服务端落后三刻，位于棱之前。
			// 若立即移到新区域，它会沿着其步骤在那里越过对角线继续前进：它平躺在棱的墙面上，
			// 骑乘者坐在矿车外面。因此它会留在原处，到达时再跨越。
			if (entity instanceof AbstractMinecart cart && cart.getBehavior() instanceof NewMinecartBehavior && !cart.isLocalInstanceAuthoritative()) {
				CrossingCarts.holdCrossing(cart, SeamInteraction.regionFace(layout, before.x, before.z), SeamInteraction.regionFace(layout, entity.getX(), entity.getZ()));
				// 原版现在把骑乘者的最后位置设为其当前位置，相机会静止一刻。
				cubism$riderCarried = entity.hasIndirectPassenger(Minecraft.getInstance().player);
				return new CrossingCarts.Carried(before, oldBefore, null);
			}
			cubism$carryRider(entity, SeamInteraction.regionFace(layout, before.x, before.z), SeamInteraction.regionFace(layout, entity.getX(), entity.getZ()), before.y + entity.getBbHeight() / 2.0);
		}
		double maxSqr = MAX_CROSSING_JUMP * MAX_CROSSING_JUMP;
		// 新实体还没有旧位置：它位于原点。
		Vec3 turned = m == null ? null : SeamCrossing.turnedFeet(m, entity, before);
		if (turned == null || turned.distanceToSqr(entity.position()) > maxSqr || oldBefore.distanceToSqr(before) > maxSqr) {
			return null;
		}
		return new CrossingCarts.Carried(turned, SeamCrossing.turnedFeet(m, entity, oldBefore), cubism$turnedRail(m, entity, before));
	}

	/**
	 * 旧物理的矿车离开时沿铁轨的路径，已转入新区域，或为 null。跨越后客户端等待服务端时，
	 * 矿车会静止几刻，若没有路径，它会被平放绘制。
	 */
	@Unique
	private static @Nullable Vec3 cubism$turnedRail(int[] m, Entity entity, Vec3 before) {
		if (!(entity instanceof AbstractMinecart cart) || !(cart.getBehavior() instanceof OldMinecartBehavior)) {
			return null;
		}
		// 原版的路径，从前到后，但按形状计算：沿路径 0.3 个方块处的点可能已越过铁轨。
		BlockPos pos = BlockPos.containing(before);
		BlockState state = cart.level().getBlockState(pos.below()).is(BlockTags.RAILS) ? cart.level().getBlockState(pos.below()) : cart.level().getBlockState(pos);
		if (!BaseRailBlock.isRail(state)) {
			return null;
		}
		return SeamInteraction.rotate(m, SeamCrossing.railWay(SeamCrossing.railShape(state)));
	}
}
