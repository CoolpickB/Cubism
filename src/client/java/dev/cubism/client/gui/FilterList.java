package dev.cubism.client.gui;

import com.ibm.icu.text.Collator;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;

/**
 * 带复选框的项目，位于标题之下。勾选的项目为必需项：种子搜索会持续进行，直到找到拥有全部必需项的种子。当前
 * 显示的种子拥有的项目为白色并带绿色标记，缺少的为灰色。
 *
 * <p>当列表编辑另一个集合时（参见 {@link #edit}），复选框显示并修改该集合。
 *
 * <p>固定项目（参见 {@link #addFixed}）存在于每个世界中：它保持勾选且存在，只有其标记可以点击。
 */
final class FilterList<T> extends ObjectSelectionList<FilterList<T>.Row> {
	private static final Identifier CHECKBOX = Identifier.withDefaultNamespace("widget/checkbox");
	private static final Identifier CHECKBOX_SELECTED = Identifier.withDefaultNamespace("widget/checkbox_selected");
	private static final int PRESENT_COLOR = 0xFFFFFFFF;
	private static final int ABSENT_COLOR = 0xFF707070;
	private static final int HAS_MARK_COLOR = 0xFF55AA55;
	private static final int RATE_COLOR = 0xFFB0A060;
	private static final int NO_HITS_COLOR = 0xFFCC5555;

	private final Set<T> required;
	private final Runnable onChange;
	private final Function<T, Component> names;
	private final @Nullable ToIntFunction<T> swatches;
	private Component title = Component.empty();
	private @Nullable Set<T> present;
	private @Nullable ToDoubleFunction<T> rates;
	private Predicate<T> blocking = item -> false;
	private @Nullable Consumer<T> markAction;
	private @Nullable T highlighted;
	private @Nullable Set<T> edited;
	private Predicate<T> editable = item -> true;
	private Runnable onEdit = () -> {};
	private @Nullable Function<T, Component> ids;
	private boolean disabled;

	/**
	 * 玩家勾选时，列表在 {@code required} 中添加或移除项目，然后调用 {@code onChange}。
	 * 使用 {@code swatches} 时，每行显示一个小方块，颜色由该函数给出。
	 */
	FilterList(
		Minecraft minecraft, Collection<T> items, Set<T> required, Function<T, Component> names, @Nullable ToIntFunction<T> swatches, Runnable onChange
	) {
		super(minecraft, 0, 0, 0, Checkbox.getBoxSize(minecraft.font) + 4);
		this.required = required;
		this.names = names;
		this.swatches = swatches;
		this.onChange = onChange;
		this.addEntry(new Heading(), minecraft.font.lineHeight + 8);
		Collator collator = Collator.getInstance(Locale.getDefault());
		items.stream().map(Row::new).sorted(Comparator.comparing(row -> row.name.getString(), collator)).forEach(this::addEntry);
	}

	/** 悬停时显示项目的 id，以便区分同名的两个模组。 */
	void setIds(Function<T, Component> ids) {
		this.ids = ids;
	}

	/** 在列表底部添加一个每个世界都有的项目。 */
	void addFixed(T item) {
		this.addEntry(new Row(item, true));
	}

	/** 禁用的列表将每行显示为灰色，没有标记，复选框也不会改变。 */
	void setDisabled(boolean disabled) {
		this.disabled = disabled;
	}

	/** 标题为列表命名，并统计种子拥有的项目数。 */
	void setTitle(Component title) {
		this.title = title;
	}

	/** 当前显示种子的项目；尚无种子时为 null。 */
	void setPresent(@Nullable Set<T> present) {
		this.present = present;
	}

	/**
	 * 搜索中见到每个勾选项的频率，为 0 到 1 的比例；种子太少时低于 0。null 不显示任何内容。
	 * 比率为 0 或被 {@code blocking} 指名的项目显示为红色，表示它拖住了搜索。
	 */
	void setRates(@Nullable ToDoubleFunction<T> rates, Predicate<T> blocking) {
		this.rates = rates;
		this.blocking = blocking;
	}

	/** 点击种子所拥有项目的绿色标记时，调用该操作而不是勾选该项。 */
	void setMarkAction(@Nullable Consumer<T> markAction) {
		this.markAction = markAction;
	}

	/** 标记显示轮廓的项目，或 null。 */
	void setHighlighted(@Nullable T highlighted) {
		this.highlighted = highlighted;
	}

	/**
	 * 让复选框编辑 {@code set}，每次更改后调用 {@code onEdit}。被 {@code editable} 拒绝的项目显示为灰色
	 * 且不会改变。null 则回到必需项。
	 */
	void edit(@Nullable Set<T> set, Predicate<T> editable, Runnable onEdit) {
		this.edited = set;
		this.editable = editable;
		this.onEdit = onEdit;
	}

	private Set<T> checked() {
		return this.edited != null ? this.edited : this.required;
	}

	/** 滚动条位于列表右边缘内侧，行在其前面截止。 */
	@Override
	protected int scrollBarX() {
		return this.getRight() - this.scrollbarWidth() - 1;
	}

	@Override
	public int getRowLeft() {
		return this.getX() + 4;
	}

	@Override
	public int getRowWidth() {
		return this.width - 4 - this.scrollbarWidth() - 1 - 4;
	}

	private final class Heading extends Row {
		Heading() {
			super(null, false);
		}

		@Override
		public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float a) {
			Font font = FilterList.this.minecraft.font;
			graphics.text(
				font, FilterList.this.title.copy().withStyle(ChatFormatting.UNDERLINE), this.getContentX(), this.getContentY() + 4,
				FilterList.this.disabled ? ABSENT_COLOR : PRESENT_COLOR
			);
		}

		@Override
		public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
			return false;
		}

		@Override
		public boolean keyPressed(KeyEvent event) {
			return false;
		}

		@Override
		public Component getNarration() {
			return FilterList.this.title;
		}
	}

	class Row extends ObjectSelectionList.Entry<Row> {
		private final @Nullable T item;
		private final Component name;
		private final boolean fixed;
		/** 上一帧标记的左边缘；该行未显示标记时为 -1。 */
		private int markX = -1;

		Row(@Nullable T item) {
			this(item, false);
		}

		Row(@Nullable T item, boolean fixed) {
			this.item = item;
			this.fixed = fixed;
			this.name = item == null ? Component.empty() : FilterList.this.names.apply(item);
		}

		private void toggle() {
			if (this.fixed || FilterList.this.disabled) {
				return;
			}
			if (FilterList.this.edited != null) {
				if (FilterList.this.editable.test(this.item)) {
					if (!FilterList.this.edited.remove(this.item)) {
						FilterList.this.edited.add(this.item);
					}
					FilterList.this.onEdit.run();
				}
				return;
			}
			if (!FilterList.this.required.remove(this.item)) {
				FilterList.this.required.add(this.item);
			}
			FilterList.this.onChange.run();
		}

		@Override
		public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float a) {
			Font font = FilterList.this.minecraft.font;
			int box = Checkbox.getBoxSize(font);
			int x = this.getContentX();
			int y = this.getContentYMiddle();
			graphics.blitSprite(
				RenderPipelines.GUI_TEXTURED, this.fixed || FilterList.this.checked().contains(this.item) ? CHECKBOX_SELECTED : CHECKBOX, x, y - box / 2, box, box
			);
			x += box + 4;
			ToIntFunction<T> swatches = FilterList.this.swatches;
			if (swatches != null) {
				graphics.fill(x, y - 4, x + 8, y + 4, 0xFF000000);
				graphics.fill(x + 1, y - 3, x + 7, y + 3, swatches.applyAsInt(this.item));
				x += 12;
			}
			Set<T> present = FilterList.this.present;
			boolean has = !FilterList.this.disabled && present != null && (this.fixed || present.contains(this.item));
			int right = this.getContentRight() - 10;
			String rate = null;
			double share = -1.0;
			ToDoubleFunction<T> rates = FilterList.this.rates;
			if (rates != null && !this.fixed && FilterList.this.edited == null && FilterList.this.required.contains(this.item)) {
				share = rates.applyAsDouble(this.item);
				if (share >= 0.0) {
					rate = share == 0.0 ? "0%" : share < 0.01 ? String.format(Locale.ROOT, "%.1f%%", share * 100.0) : String.format(Locale.ROOT, "%.0f%%", share * 100.0);
					right -= font.width(rate) + 4;
				}
			}
			String shown = fit(font, this.name.getString(), right - x);
			boolean locked = FilterList.this.disabled || FilterList.this.edited != null && !FilterList.this.editable.test(this.item);
			graphics.text(font, shown, x, y - 4, !locked && (present == null || has) ? PRESENT_COLOR : ABSENT_COLOR);
			if (rate != null) {
				graphics.text(font, rate, right + 4, y - 4, share == 0.0 || FilterList.this.blocking.test(this.item) ? NO_HITS_COLOR : RATE_COLOR);
				right += font.width(rate) + 4;
			}
			this.markX = has ? right + 2 : -1;
			if (has) {
				if (this.item != null && this.item.equals(FilterList.this.highlighted)) {
					graphics.fill(right + 1, y - 3, right + 7, y + 3, PRESENT_COLOR);
				}
				graphics.fill(right + 2, y - 2, right + 6, y + 2, HAS_MARK_COLOR);
			}
			// 为适应列宽而被截短的名称在悬停时完整显示。
			if (hovered && this.item != null) {
				List<Component> lines = new ArrayList<>();
				if (!shown.equals(this.name.getString())) {
					lines.add(this.name);
				}
				Function<T, Component> ids = FilterList.this.ids;
				if (ids != null) {
					lines.add(ids.apply(this.item).copy().withStyle(ChatFormatting.GRAY));
				}
				if (!lines.isEmpty()) {
					graphics.setComponentTooltipForNextFrame(font, lines, mouseX, mouseY);
				}
			}
		}

		@Override
		public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
			Consumer<T> markAction = FilterList.this.markAction;
			if (markAction != null && this.item != null && this.markX >= 0 && event.x() >= this.markX - 3 && event.x() <= this.markX + 9) {
				markAction.accept(this.item);
				return true;
			}
			FilterList.this.setSelected(this);
			this.toggle();
			return true;
		}

		@Override
		public boolean keyPressed(KeyEvent event) {
			if (event.isSelection()) {
				this.toggle();
				return true;
			}
			return super.keyPressed(event);
		}

		@Override
		public Component getNarration() {
			return this.name;
		}
	}

	/** 文本，比空间宽时用省略号截短。 */
	private static String fit(Font font, String text, int width) {
		if (font.width(text) <= width) {
			return text;
		}
		return font.plainSubstrByWidth(text, Math.max(0, width - font.width("..."))) + "...";
	}
}
