package dev.cubism.mixin.navigation;

import com.mojang.datafixers.util.Pair;
import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.SeamPaths;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.commands.LocateCommand;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.time.Duration;

/**
 * /locate 的回复使用立方体坐标，以便与接收立方体坐标的命令保持一致（见 {@link WorldCoordinatesMixin}），
 * 并附带沿表面的距离。与原版一样，结构的高度显示为 {@code ~}。在侧面上，高度沿 x 或 z 轴，
 * 因此 {@code ~} 放在结构所在面的轴上。点击时保留发送者在该面之上的高度。
 */
@Mixin(LocateCommand.class)
public abstract class LocateCommandMixin {
	@Inject(
		method = "showLocateResult(Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/core/BlockPos;Lcom/mojang/datafixers/util/Pair;Ljava/lang/String;ZLjava/lang/String;Ljava/time/Duration;)I",
		at = @At("HEAD"),
		cancellable = true
	)
	private static void cubism$showCubeCoordinates(
		CommandSourceStack source, BlockPos sourcePos, Pair<BlockPos, ? extends Holder<?>> found, String successMessageKey,
		boolean includeY, String foundName, Duration taskDuration, CallbackInfoReturnable<Integer> cir
	) {
		SeamLayout layout = SeamLayout.of(source.getLevel());
		if (layout == null) {
			return;
		}
		BlockPos foundPos = found.getFirst();
		Vec3 from = source.getPosition();
		Vec3 target = new Vec3(foundPos.getX() + 0.5, includeY ? foundPos.getY() + 0.5 : from.y, foundPos.getZ() + 0.5);
		Vec3 cube = layout.storageToCube(target);
		double surface = SeamPaths.distance(layout, from, target);
		if (cube == null || surface < 0.0) {
			return;
		}
		int distance = Mth.floor(includeY ? Math.hypot(surface, target.y - from.y) : surface);
		int x = Mth.floor(cube.x);
		int y = Mth.floor(cube.y);
		int z = Mth.floor(cube.z);
		Object[] shown = {x, y, z};
		if (!includeY) {
			shown[SeamLayout.FACES[layout.regionAt(Mth.floor(target.x), Mth.floor(target.z))].getAxis().ordinal()] = "~";
		}
		Component coordinates = ComponentUtils.wrapInSquareBrackets(Component.translatable("chat.coordinates", shown))
			.withStyle(
				s -> s.withColor(ChatFormatting.GREEN)
					.withClickEvent(new ClickEvent.SuggestCommand("/tp @s " + x + " " + y + " " + z))
					.withHoverEvent(new HoverEvent.ShowText(Component.translatable("chat.coordinates.tooltip")))
			);
		source.sendSuccess(() -> Component.translatable(successMessageKey, foundName, coordinates, distance), false);
		cir.setReturnValue(distance);
	}
}
