package dev.cubism.seam;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.entity.ContainerUser;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * 一个带侧面的容器，如同接缝对面的漏斗所看到的那样。漏斗以自己所在面的坐标系命名侧面，所以相邻面的熔炉
 * 会得到旋转后的侧面：燃料仍从侧面进入，物品仍从底部出来。
 */
public record TurnedContainer(WorldlyContainer container, int[] motion) implements WorldlyContainer {
	private Direction turn(Direction direction) {
		return SeamInteraction.rotate(this.motion, direction);
	}

	@Override
	public int[] getSlotsForFace(Direction direction) {
		return this.container.getSlotsForFace(this.turn(direction));
	}

	@Override
	public boolean canPlaceItemThroughFace(int slot, ItemStack itemStack, @Nullable Direction direction) {
		return this.container.canPlaceItemThroughFace(slot, itemStack, direction == null ? null : this.turn(direction));
	}

	@Override
	public boolean canTakeItemThroughFace(int slot, ItemStack itemStack, Direction direction) {
		return this.container.canTakeItemThroughFace(slot, itemStack, this.turn(direction));
	}

	@Override
	public int getContainerSize() {
		return this.container.getContainerSize();
	}

	@Override
	public boolean isEmpty() {
		return this.container.isEmpty();
	}

	@Override
	public ItemStack getItem(int slot) {
		return this.container.getItem(slot);
	}

	@Override
	public ItemStack removeItem(int slot, int count) {
		return this.container.removeItem(slot, count);
	}

	@Override
	public ItemStack removeItemNoUpdate(int slot) {
		return this.container.removeItemNoUpdate(slot);
	}

	@Override
	public void setItem(int slot, ItemStack itemStack) {
		this.container.setItem(slot, itemStack);
	}

	@Override
	public int getMaxStackSize() {
		return this.container.getMaxStackSize();
	}

	@Override
	public int getMaxStackSize(ItemStack itemStack) {
		return this.container.getMaxStackSize(itemStack);
	}

	@Override
	public void setChanged() {
		this.container.setChanged();
	}

	@Override
	public boolean stillValid(Player player) {
		return this.container.stillValid(player);
	}

	@Override
	public void startOpen(ContainerUser containerUser) {
		this.container.startOpen(containerUser);
	}

	@Override
	public void stopOpen(ContainerUser containerUser) {
		this.container.stopOpen(containerUser);
	}

	@Override
	public List<ContainerUser> getEntitiesWithContainerOpen() {
		return this.container.getEntitiesWithContainerOpen();
	}

	@Override
	public boolean canPlaceItem(int slot, ItemStack itemStack) {
		return this.container.canPlaceItem(slot, itemStack);
	}

	@Override
	public boolean canTakeItem(Container into, int slot, ItemStack itemStack) {
		return this.container.canTakeItem(into, slot, itemStack);
	}

	@Override
	public void clearContent() {
		this.container.clearContent();
	}
}
