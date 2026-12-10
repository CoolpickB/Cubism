package dev.cubism.mixin.navigation;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.seam.SpreadArea;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.function.Supplier;

/**
 * /spreadplayers 的位置位于 {@link SpreadArea} 的平面上，因此它读取其折叠到的那一列的地面。
 * 不代表表面上任何地点的位置没有地面，原版会把它移到别处。
 */
@Mixin(targets = "net.minecraft.server.commands.SpreadPlayersCommand$Position")
public abstract class SpreadPlayersPositionMixin {
	@Shadow
	private double x;
	@Shadow
	private double z;
	@Unique
	private boolean cubism$onColumn;

	@WrapMethod(method = "getSpawnY")
	private int cubism$spawnYOnColumn(BlockGetter level, int maxHeight, Operation<Integer> original) {
		return this.cubism$onColumn(() -> original.call(level, maxHeight), maxHeight + 1);
	}

	@WrapMethod(method = "isSafe")
	private boolean cubism$safeOnColumn(BlockGetter level, int maxHeight, Operation<Boolean> original) {
		return this.cubism$onColumn(() -> original.call(level, maxHeight), false);
	}

	/** 在折叠后的列上执行读取。isSafe 会调用 getSpawnY，后者随即已在该列上读取。 */
	@Unique
	private <T> T cubism$onColumn(Supplier<T> read, T noGround) {
		if (this.cubism$onColumn) {
			return read.get();
		}
		Vec3 column = SpreadArea.column(this.x, this.z);
		if (column == null) {
			return noGround;
		}
		double x = this.x;
		double z = this.z;
		this.x = column.x;
		this.z = column.z;
		this.cubism$onColumn = true;
		try {
			return read.get();
		} finally {
			this.x = x;
			this.z = z;
			this.cubism$onColumn = false;
		}
	}
}
