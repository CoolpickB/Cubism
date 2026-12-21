package dev.cubism.mixin.navigation;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.cube.SeamLayout;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.Map;
import java.util.function.Supplier;

/**
 * The answer of a command that names a position prints it in cube coordinates, to match the commands that take them
 * (see {@link WorldCoordinatesMixin}). The vanilla messages are built without the level, so they are turned here, by key.
 */
@Mixin(CommandSourceStack.class)
public abstract class CommandSourceStackMixin {
	/**
	 * Message key to the index of the first of three position arguments, block (int) or exact (text) numbers. A key with
	 * two indexes names the corners of a box.
	 */
	private static final Map<String, int[]> POSITION_AT = Map.ofEntries(
		Map.entry("commands.teleport.success.location.single", new int[] {1}),
		Map.entry("commands.teleport.success.location.multiple", new int[] {1}),
		Map.entry("commands.spawnpoint.success.single", new int[] {0}),
		Map.entry("commands.spawnpoint.success.single.new", new int[] {0}),
		Map.entry("commands.spawnpoint.success.multiple", new int[] {0}),
		Map.entry("commands.spawnpoint.success.multiple.new", new int[] {0}),
		Map.entry("commands.setworldspawn.success", new int[] {0}),
		Map.entry("commands.setworldspawn.success.new", new int[] {0}),
		Map.entry("commands.setblock.success", new int[] {0}),
		Map.entry("commands.place.feature.success", new int[] {1}),
		Map.entry("commands.place.feature.success.inline", new int[] {0}),
		Map.entry("commands.place.jigsaw.success", new int[] {0}),
		Map.entry("commands.place.structure.success", new int[] {1}),
		Map.entry("commands.place.template.success", new int[] {1}),
		Map.entry("commands.data.block.get", new int[] {1}),
		Map.entry("commands.data.block.modified", new int[] {0}),
		Map.entry("commands.data.block.query", new int[] {0}),
		Map.entry("commands.item.block.modify.success", new int[] {1}),
		Map.entry("commands.item.block.replace.success", new int[] {1}),
		Map.entry("commands.item.block.replace.success.known_item", new int[] {1}),
		Map.entry("commands.item.block.set.success", new int[] {0}),
		Map.entry("commands.fillbiome.success", new int[] {0, 3}),
		Map.entry("commands.fillbiome.success.count", new int[] {1, 4})
	);

	@Shadow
	public abstract net.minecraft.server.level.ServerLevel getLevel();

	@Shadow
	public abstract Vec3 getPosition();

	// The field, since the client command source of NeoForge throws from getLevel. It passes no level here.
	@Shadow
	@Final
	private net.minecraft.server.level.ServerLevel level;

	/**
	 * {@code execute in} keeps the position, scaled as a vanilla portal scales it: 8 to 1. Storage positions of two cubes do
	 * not line up that way, so the position landed on another face or off the cube. It maps as a portal of the cube maps.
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
		// The console source has no level while the server starts, when mods such as LuckPerms already send messages (#72).
		SeamLayout layout = this.level == null ? null : SeamLayout.of(this.level);
		if (layout == null) {
			return supplier;
		}
		return () -> {
			Component message = supplier.get();
			if (!(message.getContents() instanceof TranslatableContents contents) || !POSITION_AT.containsKey(contents.getKey())) {
				return message;
			}
			Object[] args = contents.getArgs().clone();
			int[] corners = POSITION_AT.get(contents.getKey());
			for (int at : corners) {
				if (!cubism$toCube(layout, args, at)) {
					return message;
				}
			}
			if (corners.length == 2) {
				// A turned box has its corners swapped on some axes; vanilla names the low corner first.
				for (int i = 0; i < 3; i++) {
					Object low = args[corners[0] + i], high = args[corners[1] + i];
					if (low instanceof Integer l && high instanceof Integer h && l > h) {
						args[corners[0] + i] = h;
						args[corners[1] + i] = l;
					}
				}
			}
			return Component.translatable(contents.getKey(), args).withStyle(message.getStyle());
		};
	}

	/** Turns the three storage numbers from {@code at} into cube numbers in place; false when they are in no region. */
	private static boolean cubism$toCube(SeamLayout layout, Object[] args, int at) {
		boolean block = args[at] instanceof Integer;
		Vec3 cube = block
			? layout.storageToCube(Vec3.atCenterOf(new BlockPos((Integer) args[at], (Integer) args[at + 1], (Integer) args[at + 2])))
			: layout.storageToCube(new Vec3(Double.parseDouble((String) args[at]), Double.parseDouble((String) args[at + 1]), Double.parseDouble((String) args[at + 2])));
		if (cube == null) {
			return false;
		}
		for (int i = 0; i < 3; i++) {
			double value = i == 0 ? cube.x : i == 1 ? cube.y : cube.z;
			args[at + i] = block ? (Object) Mth.floor(value) : String.format(java.util.Locale.ROOT, "%f", value);
		}
		return true;
	}
}
