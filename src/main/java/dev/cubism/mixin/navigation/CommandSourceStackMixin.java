package dev.cubism.mixin.navigation;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.cube.SeamLayout;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.Map;
import java.util.function.Supplier;

/**
 * 指明某个位置的命令，其回复以立方体坐标打印该位置，以便与接收立方体坐标的命令保持一致
 * （见 {@link WorldCoordinatesMixin}）。原版消息在构建时不带 level，因此在这里按键进行转换。
 */
@Mixin(CommandSourceStack.class)
public abstract class CommandSourceStackMixin {
	/** 消息键到三个位置参数中第一个的索引的映射，以及它们是方块（int）数值还是精确（文本）数值。 */
	private static final Map<String, Integer> POSITION_AT = Map.of(
		"commands.teleport.success.location.single", 1,
		"commands.teleport.success.location.multiple", 1,
		"commands.spawnpoint.success.single", 0,
		"commands.spawnpoint.success.multiple", 0,
		"commands.setworldspawn.success", 0,
		"commands.setblock.success", 0
	);

	@Shadow
	public abstract net.minecraft.server.level.ServerLevel getLevel();

	@Shadow
	public abstract Vec3 getPosition();

	/**
	 * {@code execute in} 会保留位置，并像原版传送门那样按 8 比 1 缩放。两个立方体的存储坐标
	 * 并不按这种方式对齐，因此位置会落到另一个面上或立方体之外。现在它按立方体的传送门映射方式进行映射。
	 */
	@ModifyReturnValue(method = "withLevel", at = @At("RETURN"))
	private CommandSourceStack cubism$positionInCube(CommandSourceStack moved) {
		net.minecraft.server.level.ServerLevel from = this.getLevel();
		if (moved == (Object) this || from == null) {
			return moved;
		}
		SeamLayout fromLayout = SeamLayout.of(from);
		SeamLayout toLayout = SeamLayout.of(moved.getLevel());
		if (fromLayout == null || toLayout == null) {
			return moved;
		}
		Vec3 position = this.getPosition();
		return moved.withPosition(toLayout.portalPosition(fromLayout, position.x, position.y, position.z));
	}

	@ModifyVariable(method = "sendSuccess", at = @At("HEAD"), argsOnly = true)
	private Supplier<Component> cubism$cubeCoordinates(Supplier<Component> supplier) {
		// 服务器启动时控制台源还没有 level，而此时 LuckPerms 等模组已经在发送消息（#72）。
		net.minecraft.server.level.ServerLevel level = this.getLevel();
		SeamLayout layout = level == null ? null : SeamLayout.of(level);
		if (layout == null) {
			return supplier;
		}
		return () -> {
			Component message = supplier.get();
			if (!(message.getContents() instanceof TranslatableContents contents) || !POSITION_AT.containsKey(contents.getKey())) {
				return message;
			}
			int at = POSITION_AT.get(contents.getKey());
			Object[] args = contents.getArgs().clone();
			Vec3 cube;
			boolean block = args[at] instanceof Integer;
			if (block) {
				int[] out = new int[3];
				int x = (Integer) args[at];
				int z = (Integer) args[at + 2];
				if (!layout.inRegion(x, z)) {
					return message;
				}
				layout.toCube(layout.faceIndexAt(x), x, (Integer) args[at + 1], z, out);
				cube = new Vec3(out[0], out[1] - layout.centerY, out[2]);
			} else {
				Vec3 storage = new Vec3(Double.parseDouble((String) args[at]), Double.parseDouble((String) args[at + 1]), Double.parseDouble((String) args[at + 2]));
				cube = layout.storageToCube(storage);
				if (cube == null) {
					return message;
				}
			}
			for (int i = 0; i < 3; i++) {
				double value = i == 0 ? cube.x : i == 1 ? cube.y : cube.z;
				args[at + i] = block ? (Object) (int) value : String.format(java.util.Locale.ROOT, "%f", value);
			}
			return Component.translatable(contents.getKey(), args).withStyle(message.getStyle());
		};
	}
}
