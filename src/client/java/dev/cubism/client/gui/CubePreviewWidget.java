package dev.cubism.client.gui;

import dev.cubism.worldgen.FlatLayers;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.cubism.worldgen.CubeBiomeMap;
import dev.cubism.core.CoreCavern;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.biome.Biome;
import org.joml.Matrix3f;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/**
 * 从外部以透视方式看到的立方体表面生物群系。立方体绕一根倾斜的轴缓慢转动，使每个面都能进入视野。拖动可用手
 * 绕任意轴自由转动它，从立方体外开始的拖动则让它翻滚。被甩出的立方体会继续转动并逐渐减速。暂停一会儿后，
 * 立方体会从被留下时的朝向，再次绕与开始时相同的轴转动。鼠标下的生物群系以提示框显示，被高亮的生物群系保持
 * 其颜色，其他的则变暗。
 *
 * <p>分层视图把立方体转到正对一个角，并把该角所在的卦限一直切到中心。切面显示石头、深板岩和基岩核心，拖动
 * 某层顶部的六边形可设置其深度。视图打开时，该卦限像方块一样被挖掉，关闭时再放回。
 */
final class CubePreviewWidget extends AbstractWidget {
	private static final float TURN_PER_MS = 0.0003F;
	/** 拖动之后，立方体静止这么久才再次转动。 */
	private static final long PAUSE_AFTER_DRAG_MS = 3000L;
	private static final float DRAG_SPEED = 0.015F;
	/** 被甩出的立方体以此时间常数减速。 */
	private static final float SPIN_DECAY_MS = 1000.0F;
	/** 被甩出的立方体转速低于此值（弧度每毫秒）时停止。 */
	private static final float MIN_SPIN = 0.0004F;
	private static final float MAX_SPIN = 0.1F;
	/** 手的速度取约这么长时间（毫秒）内的平均值，以免一帧内的两次移动使其失真。 */
	private static final float SPEED_WINDOW_MS = 20.0F;
	/**
	 * 松开时以手的速度减去此值（弧度每毫秒）甩出立方体。手慢时不会甩出，使立方体停在手停下的地方，甩出的速度
	 * 随手速从零开始增长。
	 */
	private static final float THROW_DEADZONE = 0.003F;
	/** 在最后一次拖动移动之后这么久才松开，则不会甩出。 */
	private static final long THROW_WINDOW_MS = 100L;
	private static final float START_YAW = Mth.PI / 4.0F;
	private static final float START_PITCH = Mth.PI / 12.0F;
	/** 立方体转动的轴，在视图坐标中。 */
	private static final Vector3f TURN_AXIS = new Matrix3f().rotateX(START_PITCH).transform(new Vector3f(0.0F, 1.0F, 0.0F));
	private static final float DIMMED = 0.35F;
	private static final int PIN_COLOR = 0xFFFFD83A;
	private static final int PIN_COLOR_DIMMED = 0x60FFD83A;
	/** 方向标签在立方体中心之上的高度，以立方体半径为单位。 */
	private static final float LABEL_HEIGHT = 1.3F;
	private static final int DIMMED_LABEL = 0x90FFFFFF;
	private static final int SELECTED_LABEL = 0xFFFFD83A;
	private static final Direction[] LABEL_FACES = {Direction.UP, Direction.DOWN, Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH};
	private static final Component[] DIRECTION_LABELS = new Component[LABEL_FACES.length];
	private static final Vector3f[] DIRECTION_AXES = new Vector3f[LABEL_FACES.length];
	static {
		for (int i = 0; i < LABEL_FACES.length; i++) {
			DIRECTION_LABELS[i] = Component.translatable("cubism.customize.preview." + LABEL_FACES[i].getSerializedName());
			DIRECTION_AXES[i] = vector(LABEL_FACES[i].getUnitVec3i());
		}
	}
	/** 选中的面要转到的方向：朝向观察者，并略微向上，使其上棱可见。 */
	private static final Vector3f FOCUS = new Vector3f(0.0F, 0.45F, 1.0F).normalize();
	private static final float FOCUS_MS = 180.0F;
	/** 鼠标移动小于此值的点击算作点击，而非拖动。 */
	private static final double CLICK_SLOP = 3.0;
	private static final Vector3f LIGHT = new Vector3f(-0.4F, 0.7F, 0.6F).normalize();
	/**
	 * 立方体在其转轴上的倾斜。视图向下看的角度小于此值，因此底面在每一圈中也会进入视野一次。
	 */
	private static final float LEAN = Mth.PI / 6.0F;
	/** 视点到中心的距离，以立方体半径为单位。越小透视越强。 */
	private static final float EYE_DISTANCE = 5.0F;
	private static final int CRACK_TEXELS = 16;
	private static final float SEAM_GROW_PIXELS = 0.5F;
	private static final float CUBE_CORNER = Mth.sqrt(3.0F);
	/** 分层视图沿对角线看向角 (+X, +Y, +Z)，立方体的上方在屏幕上仍然朝上。 */
	private static final Matrix3f CUT_VIEW = new Matrix3f()
		.setRow(0, new Vector3f(1.0F, 0.0F, -1.0F).normalize())
		.setRow(1, new Vector3f(-1.0F, 2.0F, -1.0F).normalize())
		.setRow(2, new Vector3f(1.0F, 1.0F, 1.0F).normalize());
	private static final Quaternionf CUT_POSE = new Quaternionf().setFromNormalized(CUT_VIEW);
	/** 立方体转到分层视图的角并转回所需的时间。 */
	private static final float CUT_TURN_MS = 500.0F;
	/** 立方体转向该角到这个程度时开始挖掘。 */
	private static final float MINE_FROM_TURN = 0.3F;
	/**
	 * 在比最深地壳还深的立方体上，切面中地壳占半径的这一比例，其余为核心。若按真实比例，大立方体的地壳薄得看不见。
	 */
	private static final float CRUST_SHARE = 0.75F;
	private static final int STONE = 0xFF7D7D7D;
	private static final int DEEPSLATE = 0xFF4A4A52;
	private static final int BEDROCK = 0xFF262626;
	private static final int LAVA = 0xFFD9661A;
	/**
	 * 主世界的主要矿石及其原版高度范围，分层视图将其显示为格子。世界按相同规则放置它们：相对底部的范围从核心起算，
	 * 绝对范围则随各层移动。
	 */
	private static final Ore COAL = new Ore(0xFF2B2B2B, false, 0, 192);
	private static final Ore COPPER = new Ore(0xFFE0734D, false, -16, 112);
	private static final Ore IRON = new Ore(0xFFD8AF93, false, -24, 56);
	private static final Ore LAPIS = new Ore(0xFF3459C9, false, -32, 32);
	private static final Ore GOLD = new Ore(0xFFFCEE4B, false, -64, 32);
	private static final Ore REDSTONE = new Ore(0xFFE01515, true, -32, 32);
	private static final Ore DIAMOND = new Ore(0xFF4AEDD9, true, -80, 80);
	/**
	 * 每个切面上条带中的矿石，按该面的轴区分：一种是世界放置在深处的，从核心向上；一种是放置在高处的，从地表向下。
	 * 青金石位于红石和煤之间。切面底部有钻石。
	 */
	private static final Ore[][] ORE_STRIPS = {{GOLD, IRON}, {DIAMOND, COPPER}, {REDSTONE, LAPIS, COAL}};

	/** 矿石条带在其切面对角线两侧各占的格子数。 */
	private static final int ORE_STRIP_CELLS = 6;
	/** 切面中细带的最小高度，以立方体半径为单位，使其保持可见。 */
	private static final float MIN_BAND = 0.015F;
	/** 切面顶部的地表条带，以立方体半径为单位。 */
	private static final float SURFACE_STRIP = 0.03F;
	/** 立方体转到该角之后，挖掉卦限所需的时间。 */
	private static final float MINE_MS = 700.0F;
	private static final int CRACK_STAGES = 10;
	private static final Identifier[] CRACKS = new Identifier[CRACK_STAGES];
	static {
		for (int i = 0; i < CRACK_STAGES; i++) {
			CRACKS[i] = Identifier.withDefaultNamespace("textures/block/destroy_stage_" + i + ".png");
		}
	}
	/** 环每步最多移动这么多方块。按住 Shift 时逐方块移动。 */
	private static final int RING_SNAP = 8;
	private static final int KNOB = 2;
	private static final int RING = 0xFFB0B0B0;
	private static final int RING_ACTIVE = 0xFFFFFFFF;
	/** 在距离环这么近（像素）的位置按下即可抓住它。 */
	private static final float RING_GRAB = 6.0F;
	/** 三个切面，各以面的轴及沿其的两根轴表示。每个面都朝向切口内。 */
	private static final int[][] CUT_FACES = {{0, 1, 2}, {1, 2, 0}, {2, 0, 1}};

	private @Nullable CubeBiomeMap map;
	private Component placeholder = Component.empty();
	private boolean loading;
	private final Quaternionf orientation = startPose();
	/** 被甩出的立方体的转动，以每毫秒的旋转向量表示，在视图坐标中。 */
	private final Vector3f spin = new Vector3f();
	private boolean dragging;
	private List<Vector3f> pins = List.of();
	private boolean showDirections = true;
	/** 上一帧中每个方向标签的屏幕框，格式为 {x0, y0, x1, y1}；未绘制时为 null。 */
	private final int[][] labelBoxes = new int[LABEL_FACES.length][];
	private @Nullable Direction selectedFace;
	private @Nullable FaceListener faceListener;
	private Function<Direction, int[]> faceMarks = face -> new int[0];
	private boolean labelPressed;
	private double pressX;
	private double pressY;
	private final List<AbstractWidget> overlays = new ArrayList<>();
	/** 正在进行的拖动是否从立方体外开始，从而让立方体翻滚而非倾斜。 */
	private boolean rolling;
	private long lastFrame;
	private long lastActive;
	private long lastDragMove;
	private @Nullable Holder<Biome> highlighted;
	/** 高亮的生物群系是否位于地图表面；尚未知道时为 null。 */
	private @Nullable Boolean highlightOnSurface;
	private boolean cutaway;
	/** 立方体转向分层视图的程度：0 为完全没有，1 为已到位。 */
	private float cutBlend;
	/** 卦限被挖掉的程度，从 0 到 1。为 1 时它已消失。 */
	private float mined;
	private int radiusBlocks = 1;
	private int defaultDeepslateDepth = CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH;
	private int defaultCoreDepth = CubePlanetMath.DEFAULT_CORE_DEPTH;
	private int deepslateDepth = 1;
	private int coreDepth = 2;
	/** 平坦立方体的方块，切面中显示它们以代替石头、深板岩、矿石和熔岩；普通地形为 null。 */
	private @Nullable FlatLayers flat;
	private @Nullable LayerListener layerListener;
	/** 拖动所移动的环：0 为深板岩，1 为核心，-1 为无。 */
	private int draggedRing = -1;

	/** 对环的拖动结束时，接收深板岩和核心的深度（以方块计）。 */
	interface LayerListener {
		void layersChanged(int deepslateDepth, int coreDepth);
	}

	CubePreviewWidget() {
		super(0, 0, 0, 0, Component.translatable("cubism.customize.preview"));
	}

	void setMap(@Nullable CubeBiomeMap map) {
		if (map != this.map) {
			this.highlightOnSurface = null;
		}
		this.map = map;
	}

	/** 保持颜色而其他变暗的生物群系，或 null。仅存在于地下的生物群系不会使任何东西变暗。 */
	void setHighlighted(@Nullable Holder<Biome> highlighted) {
		if (highlighted != this.highlighted) {
			this.highlighted = highlighted;
			this.highlightOnSurface = null;
		}
	}

	/** 在立方体表面上标记位置，以半径为 1 的立方体上的点表示。它们显示在可见的面上。 */
	void setPins(List<Vector3f> pins) {
		this.pins = pins;
	}

	/** 点击标签时以该标签的面调用，点击立方体旁边时以 null 调用。 */
	interface FaceListener {
		void faceClicked(@Nullable Direction face);
	}

	void setFaceListener(FaceListener listener) {
		this.faceListener = listener;
	}

	/** 立方体转向的、其标签被标记的面，或 null。 */
	void setSelectedFace(@Nullable Direction face) {
		this.selectedFace = face;
	}

	/** 面标签下方小标记的颜色：该面限定的每种生物群系各一个。 */
	void setFaceMarks(Function<Direction, int[]> marks) {
		this.faceMarks = marks;
	}

	void setShowDirections(boolean showDirections) {
		this.showDirections = showDirections;
	}

	/** 绘制在预览上方的控件。点击它时交给该控件，而不是立方体。 */
	void addOverlay(AbstractWidget overlay) {
		this.overlays.add(overlay);
	}

	@Override
	public boolean isMouseOver(double x, double y) {
		return super.isMouseOver(x, y) && this.overlays.stream().noneMatch(overlay -> overlay.isMouseOver(x, y));
	}

	/** 把立方体转到分层视图，或转回它自己的转动。 */
	void setCutaway(boolean cutaway) {
		this.cutaway = cutaway;
		this.draggedRing = -1;
		if (!cutaway) {
			if (this.mined >= 1.0F) {
				playSound(SoundEvents.STONE_PLACE, 0.8F);
			}
			this.mined = 0.0F;
		}
	}

	private static void playSound(SoundEvent sound, float pitch) {
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, 0.5F));
	}

	/** 分层视图所显示的立方体半径及其各层深度，以方块计。 */
	void setLayers(int radiusBlocks, int defaultDeepslateDepth, int defaultCoreDepth, int deepslateDepth, int coreDepth) {
		if (this.draggedRing < 0) {
			this.radiusBlocks = Math.max(1, radiusBlocks);
			this.defaultDeepslateDepth = defaultDeepslateDepth;
			this.defaultCoreDepth = defaultCoreDepth;
			this.deepslateDepth = deepslateDepth;
			this.coreDepth = coreDepth;
		}
	}

	void setFlat(@Nullable FlatLayers flat) {
		this.flat = flat;
	}

	void setLayerListener(LayerListener listener) {
		this.layerListener = listener;
	}

	/** 像拖动那样让立方体保持静止，之后再次转动。 */
	void pause() {
		this.spin.zero();
		this.lastActive = Util.getMillis();
	}

	private static Quaternionf startPose() {
		return new Quaternionf().rotateX(START_PITCH).rotateY(START_YAW).rotateZ(LEAN);
	}

	/** 地图过时期间为真：占位内容显示在上一张地图的立方体上方。 */
	void setLoading(boolean loading) {
		this.loading = loading;
	}

	/** 没有地图时代替立方体显示的文本，加载时则覆盖在其上方。 */
	void setPlaceholder(Component placeholder) {
		this.placeholder = placeholder;
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
		long now = Util.getMillis();
		this.advance(now, this.lastFrame == 0L ? 0L : Math.min(now - this.lastFrame, 100L));
		this.lastFrame = now;
		CubeBiomeMap map = this.map;
		if (map == null) {
			graphics.centeredText(Minecraft.getInstance().font, this.placeholder, this.getX() + this.width / 2, this.getY() + this.height / 2 - 4, -1);
			return;
		}
		boolean cut = this.mined >= 1.0F && this.cutBlend >= 1.0F;
		Matrix3f view = new Matrix3f().set(this.cutBlend <= 0.0F ? this.orientation : new Quaternionf(this.orientation).slerp(CUT_POSE, smooth(this.cutBlend)));
		int side = map.cells;
		Holder<Biome> highlighted = this.highlightsSurface(map) ? this.highlighted : null;
		// 最多显示三个面，每个面每格至多一段，切面还会多几段。
		int capacity = 3 * side * side + 3 * side + 64 + 3 * (2 * ORE_STRIP_CELLS + 1) * side;
		float[] quads = new float[capacity * 8];
		int[] colors = new int[capacity];
		int count = 0;
		Holder<Biome> hovered = null;
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			Holder<Biome>[] cells = map.surface[face];
			Vector3f normal = view.transform(vector(SeamLayout.FACES[face].getUnitVec3i()));
			// 面平面距中心为 1。
			if (cells[0] == null || normal.z * EYE_DISTANCE <= 1.0F) {
				continue;
			}
			float[] grid = this.projectGrid(view, face, side);
			float grow = SEAM_GROW_PIXELS / (float) Minecraft.getInstance().getWindow().getGuiScale();
			float shade = 0.65F + 0.35F * Math.max(0.0F, normal.dot(LIGHT));
			boolean[] inCut = cut ? cutCells(face, side) : null;
			for (int s = 0; s < side; s++) {
				int start = 0;
				for (int t = 1; t <= side; t++) {
					if (t == side || cut && inCut[s * side + t] != inCut[s * side + start]
						|| cells[s * side + t] != cells[s * side + start]) {
						if (!cut || !inCut[s * side + start]) {
							addQuad(quads, count, grid, side, s, start, t);
							grow(quads, count, grow);
							Holder<Biome> biome = cells[s * side + start];
							colors[count++] = this.cellColor(biome, highlighted, shade);
						}
						start = t;
					}
				}
			}
			if (this.isHovered() && this.draggedRing < 0) {
				Holder<Biome> under = this.cellAt(view, normal, face, cells, side, mouseX, mouseY, cut);
				if (under != null) {
					hovered = under;
				}
			}
		}
		int hoveredRing = -1;
		if (cut) {
			count = this.addCutFaces(quads, colors, count, view, map, highlighted);
			hoveredRing = this.draggedRing >= 0 ? this.draggedRing : this.isHovered() ? this.ringAt(view, mouseX, mouseY) : -1;
			for (int ring = 0; ring < 2; ring++) {
				count = this.addRing(quads, colors, count, view, this.ringTop(ring), ring == hoveredRing);
			}
			if (hoveredRing >= 0) {
				hovered = null;
				graphics.requestCursor(CursorTypes.RESIZE_ALL);
			}
		}
		ScreenRectangle area = new ScreenRectangle(this.getX(), this.getY(), this.width, this.height);
		ScreenRectangle scissor = graphics.scissorStack.peek();
		graphics.guiRenderState.addGuiElement(new QuadsRenderState(
			new Matrix3x2f(graphics.pose()), quads, colors, count, scissor, scissor != null ? scissor.intersection(area) : area
		));
		if (this.mined > 0.0F && this.mined < 1.0F) {
			this.extractCracks(graphics, view, scissor != null ? scissor.intersection(area) : area);
		}
		if (cut) {
			this.extractRingLabels(graphics, view, hoveredRing);
		}
		this.extractPins(graphics, view);
		// 分层视图没有标签，以免它们遮住环的标签。
		if (this.showDirections && this.cutBlend <= 0.0F) {
			this.extractDirectionMarkers(graphics, view, mouseX, mouseY);
		}
		if (this.loading) {
			Font font = Minecraft.getInstance().font;
			int x = this.getX() + this.width / 2;
			int y = this.getY() + this.height / 2;
			int half = font.width(this.placeholder) / 2 + 4;
			graphics.fill(x - half, y - 7, x + half, y + 7, 0xA0000000);
			graphics.centeredText(font, this.placeholder, x, y - 4, -1);
		}
		if (hovered != null) {
			graphics.setTooltipForNextFrame(BiomeColors.name(hovered), mouseX, mouseY);
		}
		if (cut && this.radiusBlocks > CubePlanetMath.MAX_CRUST_DEPTH) {
			Font font = Minecraft.getInstance().font;
			Component note = Component.translatable("cubism.customize.layers.scale");
			graphics.text(font, note, this.getX() + this.width - font.width(note) - 3, this.getY() + this.height - 11, 0x90FFFFFF);
		}
	}

	private static float smooth(float t) {
		return t * t * (3.0F - 2.0F * t);
	}

	/** 面上某格的中点是否位于分层视图切掉的卦限内。 */
	private static boolean inCut(int face, int side, int s, int t) {
		Vec3i n = SeamLayout.FACES[face].getUnitVec3i();
		Vec3i[] axes = CubeBiomeMap.axes(face);
		float u = -1.0F + (s + 0.5F) * 2.0F / side;
		float v = -1.0F + (t + 0.5F) * 2.0F / side;
		return n.getX() + axes[0].getX() * u + axes[1].getX() * v > 0.0F
			&& n.getY() + axes[0].getY() * u + axes[1].getY() * v > 0.0F
			&& n.getZ() + axes[0].getZ() * u + axes[1].getZ() * v > 0.0F;
	}

	/** 对一个面的每个格子计算 {@link #inCut}，使每帧每格只算一次。 */
	private static boolean[] cutCells(int face, int side) {
		boolean[] cells = new boolean[side * side];
		for (int s = 0; s < side; s++) {
			for (int t = 0; t < side; t++) {
				cells[s * side + t] = inCut(face, side, s, t);
			}
		}
		return cells;
	}

	/**
	 * 某深度（以方块计）处一层顶部到中心的距离，以立方体半径为单位。不深于最深地壳的立方体按真实比例显示。
	 * 更大的立方体上，地壳占半径的 {@link #CRUST_SHARE}。
	 */
	private float ringRadius(float depth) {
		return 1.0F - depth * this.radiiPerBlock();
	}

	/** 环的半径：0 为深板岩顶部，1 为核心顶部。 */
	private float ringTop(int ring) {
		return this.ringRadius(ring == 0 ? this.deepslateDepth : this.coreDepth);
	}

	private float ringDepth(float radius) {
		return (1.0F - radius) / this.radiiPerBlock();
	}

	/**
	 * 每个环顶角上的旋钮，以及其旁边各环的名称和深度。核心还会显示其宽度，因为在大立方体上切面并不按真实比例
	 * 显示它；以及它何时会让区块生成变慢。
	 */
	private void extractRingLabels(GuiGraphicsExtractor graphics, Matrix3f view, int activeRing) {
		Font font = Minecraft.getInstance().font;
		int coreLabel = Integer.MAX_VALUE;
		for (int ring = 1; ring >= 0; ring--) {
			float[] hexagon = this.ring(view, this.ringTop(ring));
			// 角 0 是六边形的顶部。
			int x = Math.round(hexagon[0]);
			int y = Math.round(hexagon[1]);
			int color = ring == activeRing ? RING_ACTIVE : RING;
			graphics.fill(x - KNOB - 1, y - KNOB - 1, x + KNOB + 2, y + KNOB + 2, 0xFF000000);
			graphics.fill(x - KNOB, y - KNOB, x + KNOB + 1, y + KNOB + 1, color);
			Component label = ring == 0
				? this.flat != null
				? Component.translatable("cubism.customize.layers.band", BlockPickerScreen.name(this.flat.lower()), this.deepslateDepth)
				: Component.translatable("cubism.customize.layers.deepslate", this.deepslateDepth)
				: Component.translatable("cubism.customize.layers.core", this.coreDepth, 2 * (this.radiusBlocks - this.coreDepth) + 1);
			// 深板岩环在外侧，因此两者相遇时它的标签盖在核心的标签之上。
			int labelY = Math.min(y - 4, coreLabel - 10);
			coreLabel = labelY;
			graphics.text(font, label, x + KNOB + 4, labelY, ring == activeRing ? 0xFFFFFFFF : 0xC0FFFFFF, true);
			// 位于默认柱高以下的核心会使每个区块生成更深的柱。
			if (ring == 1 && this.coreDepth > CubePlanetMath.CRUST_THICKNESS) {
				graphics.text(font, Component.translatable("cubism.customize.layers.slower"), x + KNOB + 4, labelY + 10, 0x90FFFFFF, true);
			}
		}
	}

	/** 挖掘阶段的裂纹，画在卦限的三个外侧象限上，仿佛整个卦限是一个方块。 */
	private void extractCracks(GuiGraphicsExtractor graphics, Matrix3f view, ScreenRectangle bounds) {
		int stage = Math.min(CRACK_STAGES - 1, (int) (this.mined * CRACK_STAGES));
		// GUI 映射纹理时不做透视，因此每面一个四边形会使裂纹沿对角线弯折。每个纹素一个四边形
		// 可把弯折控制在一个纹素以内。
		float[] quads = new float[3 * CRACK_TEXELS * CRACK_TEXELS * 8];
		float[] uvs = new float[quads.length];
		int count = 0;
		float[] square = {0.0F, 0.0F, 1.0F, 0.0F, 1.0F, 1.0F, 0.0F, 1.0F};
		for (int[] axes : CUT_FACES) {
			Vector3f normal = new Vector3f();
			normal.setComponent(axes[0], 1.0F);
			// 立方体仍在转动时，某个面可能背向，其裂纹会透过前面的面显示出来。
			if (view.transform(normal).z * EYE_DISTANCE <= 1.0F) {
				continue;
			}
			for (int u = 0; u < CRACK_TEXELS; u++) {
				for (int v = 0; v < CRACK_TEXELS; v++) {
					for (int i = 0; i < 4; i++) {
						float a = (u + square[2 * i]) / CRACK_TEXELS;
						float b = (v + square[2 * i + 1]) / CRACK_TEXELS;
						Vector3f p = new Vector3f();
						p.setComponent(axes[0], 1.0F);
						p.setComponent(axes[1], a);
						p.setComponent(axes[2], b);
						this.project(view, p, quads, count * 4 + i);
						uvs[count * 8 + 2 * i] = a;
						uvs[count * 8 + 2 * i + 1] = b;
					}
					count++;
				}
			}
		}
		ScreenRectangle scissor = graphics.scissorStack.peek();
		var texture = Minecraft.getInstance().getTextureManager().getTexture(CRACKS[stage]);
		graphics.guiRenderState.addGuiElement(new CrackRenderState(
			new Matrix3x2f(graphics.pose()), Arrays.copyOf(quads, count * 8), Arrays.copyOf(uvs, count * 8), TextureSetup.singleTexture(texture.getTextureView(), texture.getSampler()), scissor, bounds
		));
	}

	/**
	 * 切口的三个面，每个面分为石头、深板岩和核心。在轴为 {@code a} 的面上，一个点属于哪一层取决于其另外两个坐标中
	 * 较大的那个，因此每层是围绕核心角的一个 L 形，而一层的三个 L 形相接成一个六边形。
	 */
	private int addCutFaces(float[] quads, int[] colors, int count, Matrix3f view, CubeBiomeMap map, @Nullable Holder<Biome> highlighted) {
		float deepslate = this.ringRadius(this.deepslateDepth);
		float core = this.ringRadius(this.coreDepth);
		float strip = Math.min(SURFACE_STRIP, (1.0F - deepslate) / 2.0F);
		float[][] bands = {{deepslate, 1.0F - strip}, {core, deepslate}};
		FlatLayers flat = this.flat;
		int[] bandColors = flat == null ? new int[] {STONE, DEEPSLATE} : new int[] {blockColor(flat.top()), blockColor(flat.lower())};
		for (int[] axes : CUT_FACES) {
			Vector3f normal = new Vector3f();
			normal.setComponent(axes[0], 1.0F);
			float shade = 0.65F + 0.35F * Math.max(0.0F, view.transform(normal).dot(LIGHT));
			for (int b = 0; b < bands.length; b++) {
				float lo = bands[b][0];
				float hi = bands[b][1];
				if (bandColors[b] == 0) {
					continue;
				}
				int color = ARGB.scaleRGB(bandColors[b], shade);
				count = this.addCutRect(quads, colors, count, view, axes, lo, hi, 0.0F, hi, color);
				count = this.addCutRect(quads, colors, count, view, axes, 0.0F, lo, lo, hi, color);
			}
			if (flat == null) {
				count = this.addOreCells(quads, colors, count, view, axes, core, 1.0F - strip, shade, map.cells);
			}
			count = this.addCutRect(quads, colors, count, view, axes, 0.0F, core, 0.0F, core, ARGB.scaleRGB(BEDROCK, shade));
			if (flat == null) {
				count = this.addLavaSea(quads, colors, count, view, axes, core, shade);
			}
			count = this.addSurfaceStrip(quads, colors, count, view, axes, strip, shade, map, highlighted);
		}
		return count;
	}

	/**
	 * 沿切面对角线、穿过该面上各环角点的条带中的矿石格。这些格子就是表面地图的格子，每种矿石越靠近其范围中部
	 * （世界放置最多之处）填充的格子越多。
	 */
	private int addOreCells(float[] quads, int[] colors, int count, Matrix3f view, int[] axes, float core, float top, float shade, int side) {
		float cell = 2.0F / side;
		int cells = side / 2;
		for (int i = 0; i < cells; i++) {
			for (int j = Math.max(0, i - ORE_STRIP_CELLS); j <= Math.min(cells - 1, i + ORE_STRIP_CELLS); j++) {
				float inner = Math.max(i, j) * cell;
				if (inner <= core || inner + cell >= top) {
					continue;
				}
				float depth = this.ringDepth(inner + cell / 2.0F);
				// 每格一个固定的随机数，使环移动时格子保持不动。
				float pick = (Mth.murmurHash3Mixer(i * 7919 + j * 104729) >>> 8) / (float) (1 << 24);
				for (Ore ore : ORE_STRIPS[axes[0]]) {
					float shallow = this.oreDepth(ore, ore.max);
					float deep = this.oreDepth(ore, ore.min);
					float share = ORE_SHARE * Math.max(0.0F, 1.0F - Math.abs(2.0F * depth - shallow - deep) / (deep - shallow));
					if (pick < share) {
						count = this.addCutRect(quads, colors, count, view, axes, i * cell, (i + 1) * cell, j * cell, (j + 1) * cell, ARGB.scaleRGB(ore.color, shade));
						break;
					}
					pick -= share;
				}
			}
		}
		return count;
	}

	/** 矿石的原版 Y 值在地表以下的深度，与世界放置时相同：参见 {@code VanillaHeights}。 */
	private float oreDepth(Ore ore, int y) {
		if (ore.fromBottom) {
			return this.coreDepth - y;
		}
		int vanillaDepth = CubePlanetMath.TOP_SURFACE_Y - y;
		return vanillaDepth <= 0 ? vanillaDepth : CubePlanetMath.crustDepth(vanillaDepth, this.deepslateDepth, this.coreDepth);
	}

	/**
	 * 分层视图中的一种矿石。其范围从 {@code min} 到 {@code max}，两者都相对底部或都为绝对值。
	 */
	private record Ore(int color, boolean fromBottom, int min, int max) {}

	/** 矿石在其范围中部填充的格子比例。 */
	private static final float ORE_SHARE = 0.45F;

	/** 切面中每个立方体半径对应的地壳方块数，参见 {@link #ringRadius}。 */
	private float radiiPerBlock() {
		int span = Math.min(this.radiusBlocks, CubePlanetMath.MAX_CRUST_DEPTH);
		return (this.radiusBlocks <= CubePlanetMath.MAX_CRUST_DEPTH ? 1.0F : CRUST_SHARE) / span;
	}

	/**
	 * 核心上方的熔岩海，位于切面所穿过的核心的两个面上。它像世界中的海一样远离核心的棱，太小而容不下边距的核心
	 * 则没有熔岩海。
	 */
	private int addLavaSea(float[] quads, int[] colors, int count, Matrix3f view, int[] axes, float core, float shade) {
		if (this.radiusBlocks - this.coreDepth <= CoreCavern.LAVA_SEA_EDGE_MARGIN) {
			return count;
		}
		float height = Math.max(MIN_BAND, CoreCavern.LAVA_SEA_HEIGHT * this.radiiPerBlock());
		float end = core - CoreCavern.LAVA_SEA_EDGE_MARGIN * this.radiiPerBlock();
		if (end <= 0.0F) {
			return count;
		}
		int color = ARGB.scaleRGB(LAVA, shade);
		count = this.addCutRect(quads, colors, count, view, axes, core, core + height, 0.0F, end, color);
		return this.addCutRect(quads, colors, count, view, axes, 0.0F, end, core, core + height, color);
	}

	/**
	 * 切面顶部逐格采用其旁边地表的生物群系颜色，使切面看起来像外侧各面所显示地表的一个切片。
	 */
	private int addSurfaceStrip(
		float[] quads, int[] colors, int count, Matrix3f view, int[] axes, float strip, float shade, CubeBiomeMap map, @Nullable Holder<Biome> highlighted
	) {
		int side = map.cells;
		float cell = 2.0F / side;
		for (int edge = 1; edge <= 2; edge++) {
			int along = edge == 1 ? 2 : 1;
			int face = faceIndex(axes[edge]);
			Holder<Biome>[] cells = map.surface[face];
			for (float t0 = 0.0F; t0 < 1.0F - strip; t0 += cell) {
				float t1 = Math.min(t0 + cell, 1.0F - strip);
				// 外侧面上恰好位于切口实心一侧、在这段棱中点处的格子。
				Vector3f p = new Vector3f();
				p.setComponent(axes[0], -cell / 2.0F);
				p.setComponent(axes[edge], 1.0F);
				p.setComponent(axes[along], (t0 + t1) / 2.0F);
				Holder<Biome> biome = cells[surfaceCell(face, side, p)];
				if (biome == null) {
					continue;
				}
				int color = this.cellColor(biome, highlighted, shade);
				count = edge == 1
					? this.addCutRect(quads, colors, count, view, axes, 1.0F - strip, 1.0F, t0, t1, color)
					: this.addCutRect(quads, colors, count, view, axes, t0, t1, 1.0F - strip, 1.0F, color);
			}
		}
		// 两条棱相交的角。
		Vector3f corner = new Vector3f();
		corner.setComponent(axes[0], -cell / 2.0F);
		corner.setComponent(axes[1], 1.0F);
		corner.setComponent(axes[2], 1.0F);
		int face = faceIndex(axes[1]);
		Holder<Biome> biome = map.surface[face][surfaceCell(face, side, corner)];
		if (biome != null) {
			int color = this.cellColor(biome, highlighted, shade);
			count = this.addCutRect(quads, colors, count, view, axes, 1.0F - strip, 1.0F, 1.0F - strip, 1.0F, color);
		}
		return count;
	}

	/** 地表格子的颜色，当另一生物群系被高亮时变暗。 */
	private int cellColor(Holder<Biome> biome, @Nullable Holder<Biome> highlighted, float shade) {
		return ARGB.scaleRGB(this.surfaceColor(biome), highlighted == null || biome == highlighted ? shade : shade * DIMMED);
	}

	/**
	 * 地表格子的颜色。平坦立方体显示其顶部方块，即地表方块，若该层为空心则为其下方第一层。草方块取生物群系的
	 * 草颜色，与世界中一样。
	 */
	private int surfaceColor(Holder<Biome> biome) {
		FlatLayers flat = this.flat;
		if (flat == null) {
			return BiomeColors.color(biome);
		}
		for (int band = 0; band < 3; band++) {
			Block block = flat.band(band);
			if (block == Blocks.GRASS_BLOCK) {
				return ARGB.opaque(biome.value().getGrassColor(0.0, 0.0));
			}
			if (block != Blocks.AIR) {
				return blockColor(block);
			}
		}
		return BEDROCK;
	}

	/** 方块的地图颜色，空气为 0，切面中留空。 */
	private static int blockColor(Block block) {
		return block == Blocks.AIR ? 0 : ARGB.opaque(block.defaultMapColor().col);
	}

	/** 立方体某轴正方向上的面在 {@link SeamLayout#FACES} 中的索引。 */
	private static int faceIndex(int axis) {
		return SeamLayout.indexOf(Direction.fromAxisAndDirection(Direction.Axis.VALUES[axis], Direction.AxisDirection.POSITIVE));
	}

	/** 面上包含面平面某点的地表格子的索引，限制在面内。 */
	private static int surfaceCell(int face, int side, Vector3f p) {
		Vec3i[] axes = CubeBiomeMap.axes(face);
		int s = Mth.clamp(Mth.floor((p.dot(vector(axes[0])) + 1.0F) * side / 2.0F), 0, side - 1);
		int t = Mth.clamp(Mth.floor((p.dot(vector(axes[1])) + 1.0F) * side / 2.0F), 0, side - 1);
		return s * side + t;
	}

	/** 切面上的一个矩形，沿第一根轴从 u0 到 u1，沿第二根轴从 v0 到 v1。 */
	private int addCutRect(float[] quads, int[] colors, int count, Matrix3f view, int[] axes, float u0, float u1, float v0, float v1, int color) {
		if (u1 <= u0 || v1 <= v0) {
			return count;
		}
		float[] corners = new float[8];
		float[][] uv = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
		for (int i = 0; i < 4; i++) {
			Vector3f p = new Vector3f();
			p.setComponent(axes[1], uv[i][0]);
			p.setComponent(axes[2], uv[i][1]);
			this.project(view, p, corners, i);
		}
		addPolygon(quads, count, corners);
		colors[count] = color;
		return count + 1;
	}

	/** 切面与半径为 {@code r} 的层顶相交形成的六边形在屏幕上的六个角。 */
	private float[] ring(Matrix3f view, float r) {
		float[][] points = {{0, r, 0}, {0, r, r}, {0, 0, r}, {r, 0, r}, {r, 0, 0}, {r, r, 0}};
		float[] screen = new float[12];
		for (int i = 0; i < 6; i++) {
			this.project(view, new Vector3f(points[i][0], points[i][1], points[i][2]), screen, i);
		}
		return screen;
	}

	private int addRing(float[] quads, int[] colors, int count, Matrix3f view, float r, boolean active) {
		float[] hexagon = this.ring(view, r);
		float width = active ? 1.5F : 1.0F;
		for (int i = 0; i < 6; i++) {
			float x0 = hexagon[2 * i];
			float y0 = hexagon[2 * i + 1];
			float x1 = hexagon[2 * ((i + 1) % 6)];
			float y1 = hexagon[2 * ((i + 1) % 6) + 1];
			float length = Math.max(1.0E-3F, Mth.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0)));
			// 两端各延伸一个宽度，使角闭合。
			float dx = (x1 - x0) / length * width;
			float dy = (y1 - y0) / length * width;
			addPolygon(quads, count, new float[] {
				x0 - dx + dy, y0 - dy - dx, x1 + dx + dy, y1 + dy - dx, x1 + dx - dy, y1 + dy + dx, x0 - dx - dy, y0 - dy + dx
			});
			colors[count++] = active ? RING_ACTIVE : RING;
		}
		return count;
	}

	/** 屏幕位置所抓住的环：在 {@link #RING_GRAB} 范围内两者中较近的那个，或 -1。 */
	private int ringAt(Matrix3f view, double x, double y) {
		int best = -1;
		float bestDistance = RING_GRAB;
		for (int ring = 0; ring < 2; ring++) {
			float[] hexagon = this.ring(view, this.ringTop(ring));
			for (int i = 0; i < 6; i++) {
				float distance = segmentDistance((float) x, (float) y, hexagon, i, (i + 1) % 6);
				if (distance < bestDistance) {
					bestDistance = distance;
					best = ring;
				}
			}
		}
		return best;
	}

	private static float segmentDistance(float x, float y, float[] points, int a, int b) {
		float ax = points[2 * a];
		float ay = points[2 * a + 1];
		float bx = points[2 * b] - ax;
		float by = points[2 * b + 1] - ay;
		float t = Mth.clamp(((x - ax) * bx + (y - ay) * by) / Math.max(1.0E-6F, bx * bx + by * by), 0.0F, 1.0F);
		float dx = x - (ax + t * bx);
		float dy = y - (ay + t * by);
		return Mth.sqrt(dx * dx + dy * dy);
	}

	/** 经过某屏幕位置的环的半径：六边形随半径增大，因此可以通过搜索找到它。 */
	private float ringThrough(Matrix3f view, double x, double y) {
		float lo = 0.0F;
		float hi = 1.0F;
		for (int i = 0; i < 20; i++) {
			float mid = (lo + hi) / 2.0F;
			if (inside(this.ring(view, mid), (float) x, (float) y)) {
				hi = mid;
			} else {
				lo = mid;
			}
		}
		return (lo + hi) / 2.0F;
	}

	private static boolean inside(float[] polygon, float x, float y) {
		boolean in = false;
		int n = polygon.length / 2;
		for (int i = 0, j = n - 1; i < n; j = i++) {
			float xi = polygon[2 * i];
			float yi = polygon[2 * i + 1];
			float xj = polygon[2 * j];
			float yj = polygon[2 * j + 1];
			if (yi > y != yj > y && x < (xj - xi) * (y - yi) / (yj - yi) + xi) {
				in = !in;
			}
		}
		return in;
	}

	/** 将半径为 1 的立方体上一点的屏幕位置存入 {@code out[2 * i]}。 */
	private void project(Matrix3f view, Vector3f point, float[] out, int i) {
		Vector3f p = view.transform(point);
		float k = this.scale() / (EYE_DISTANCE - p.z);
		out[2 * i] = this.getX() + this.width / 2.0F + p.x * k;
		out[2 * i + 1] = this.getY() + this.height / 2.0F - p.y * k;
	}

	/** 添加一个四角任意的四边形，绕序与 GUI 绘制矩形的方式相同。 */
	private static void addPolygon(float[] quads, int index, float[] corners) {
		float area = 0.0F;
		for (int i = 0; i < 4; i++) {
			int n = (i + 1) % 4;
			area += corners[2 * i] * corners[2 * n + 1] - corners[2 * n] * corners[2 * i + 1];
		}
		for (int i = 0; i < 4; i++) {
			int c = area < 0.0F ? i : 3 - i;
			quads[index * 8 + 2 * i] = corners[2 * c];
			quads[index * 8 + 2 * i + 1] = corners[2 * c + 1];
		}
	}

	private void extractPins(GuiGraphicsExtractor graphics, Matrix3f view) {
		float scale = this.scale();
		float cx = this.getX() + this.width / 2.0F;
		float cy = this.getY() + this.height / 2.0F;
		for (Vector3f pin : this.pins) {
			// 一个位置所在的面是其最大坐标所指向的面。位于背向面上的图钉会变暗。
			float ax = Math.abs(pin.x);
			float ay = Math.abs(pin.y);
			float az = Math.abs(pin.z);
			Vector3f normal = ax >= ay && ax >= az ? new Vector3f(Math.signum(pin.x), 0.0F, 0.0F)
				: ay >= az ? new Vector3f(0.0F, Math.signum(pin.y), 0.0F) : new Vector3f(0.0F, 0.0F, Math.signum(pin.z));
			boolean visible = view.transform(normal).z * EYE_DISTANCE > 1.0F;
			Vector3f p = view.transform(new Vector3f(pin));
			float k = scale / (EYE_DISTANCE - p.z);
			int x = Math.round(cx + p.x * k);
			int y = Math.round(cy - p.y * k);
			graphics.fill(x - 3, y - 3, x + 3, y + 3, visible ? 0xFF000000 : 0x60000000);
			graphics.fill(x - 2, y - 2, x + 2, y + 2, visible ? PIN_COLOR : PIN_COLOR_DIMMED);
		}
	}

	/**
	 * 六个方向的标签，每个悬浮在其面的中间上方，不遮挡任何生物群系。面背向观察者时其标签变暗。点击标签会选中
	 * 其面，其下方的标记显示该面限定的生物群系。
	 */
	private void extractDirectionMarkers(GuiGraphicsExtractor graphics, Matrix3f view, int mouseX, int mouseY) {
		float scale = this.scale();
		float cx = this.getX() + this.width / 2.0F;
		float cy = this.getY() + this.height / 2.0F;
		Font font = Minecraft.getInstance().font;
		int hovered = this.labelAt(mouseX, mouseY);
		for (int i = 0; i < DIRECTION_LABELS.length; i++) {
			Vector3f axis = DIRECTION_AXES[i];
			boolean facing = view.transform(new Vector3f(axis)).z * EYE_DISTANCE > 1.0F;
			int color = LABEL_FACES[i] == this.selectedFace ? SELECTED_LABEL : facing || i == hovered ? 0xFFFFFFFF : DIMMED_LABEL;
			Vector3f p = view.transform(new Vector3f(axis).mul(LABEL_HEIGHT));
			float k = scale / (EYE_DISTANCE - p.z);
			int half = font.width(DIRECTION_LABELS[i]) / 2;
			int x = Mth.clamp(Math.round(cx + p.x * k), this.getX() + half + 2, this.getX() + this.width - half - 2);
			int y = Mth.clamp(Math.round(cy - p.y * k) - 4, this.getY() + 2, this.getY() + this.height - 14);
			if (i == hovered) {
				graphics.fill(x - half, y + 9, x + half, y + 10, color);
			}
			graphics.centeredText(font, DIRECTION_LABELS[i], x, y, color);
			this.labelBoxes[i] = new int[] {x - half - 2, y - 2, x + half + 2, y + 13};
			int[] marks = this.faceMarks.apply(LABEL_FACES[i]);
			int left = x - (marks.length * 4 - 1) / 2;
			for (int m = 0; m < marks.length; m++) {
				graphics.fill(left + 4 * m, y + 10, left + 4 * m + 3, y + 13, facing ? marks[m] : ARGB.color(0x90, marks[m]));
			}
		}
		if (hovered >= 0) {
			graphics.requestCursor(CursorTypes.POINTING_HAND);
		}
	}

	/** 屏幕位置下的标签，以 {@link #LABEL_FACES} 中的索引表示，或 -1。前方的标签优先。 */
	private int labelAt(double x, double y) {
		if (!this.showDirections || this.cutBlend > 0.0F) {
			Arrays.fill(this.labelBoxes, null);
			return -1;
		}
		for (int i = LABEL_FACES.length - 1; i >= 0; i--) {
			int[] box = this.labelBoxes[i];
			if (box != null && x >= box[0] && x < box[2] && y >= box[1] && y < box[3]) {
				return i;
			}
		}
		return -1;
	}

	/** 让立方体走一帧：被甩出的旋转，或暂停后它自己的转动，均从当前朝向开始。 */
	private void advance(long now, long dt) {
		this.cutBlend = Mth.clamp(this.cutBlend + (this.cutaway ? dt : -dt) / CUT_TURN_MS, 0.0F, 1.0F);
		if (this.cutaway && this.cutBlend >= MINE_FROM_TURN && this.mined < 1.0F) {
			int before = (int) (this.mined * CRACK_STAGES);
			this.mined = Math.min(1.0F, this.mined + dt / MINE_MS);
			int after = (int) (this.mined * CRACK_STAGES);
			if (this.mined >= 1.0F) {
				playSound(SoundEvents.STONE_BREAK, 0.8F);
			} else if (after != before && after % 2 == 0) {
				playSound(SoundEvents.STONE_HIT, 0.5F);
			}
		}
		if (this.cutaway || this.cutBlend > 0.0F) {
			// 立方体在分层视图中以及往返途中保持静止，暂停后再次转动。
			this.spin.zero();
			this.lastActive = now;
			return;
		}
		if (this.dragging) {
			this.lastActive = now;
			return;
		}
		if (this.selectedFace != null) {
			// 选中的面沿最短路径转向观察者，立方体随后在那里保持静止。
			this.spin.zero();
			this.lastActive = now;
			Vector3f facing = this.orientation.transform(vector(this.selectedFace.getUnitVec3i()));
			Quaternionf step = new Quaternionf().slerp(new Quaternionf().rotationTo(facing, FOCUS), 1.0F - (float) Math.exp(-dt / FOCUS_MS));
			this.orientation.set(step.mul(new Quaternionf(this.orientation)));
			return;
		}
		float speed = this.spin.length();
		if (speed > MIN_SPIN) {
			this.turn(new Vector3f(this.spin).normalize(), speed * dt);
			this.spin.mul((float) Math.exp(-dt / SPIN_DECAY_MS));
			this.lastActive = now;
			return;
		}
		this.spin.zero();
		if (now - this.lastActive > PAUSE_AFTER_DRAG_MS) {
			this.turn(TURN_AXIS, dt * TURN_PER_MS);
		}
	}

	/** 让立方体在视图中绕某轴转动一个角度。 */
	private void turn(Vector3f axis, float angle) {
		if (angle > 0.0F) {
			this.orientation.set(new Quaternionf().rotationAxis(angle, axis).mul(new Quaternionf(this.orientation)));
		}
	}

	private boolean highlightsSurface(CubeBiomeMap map) {
		if (this.highlighted == null) {
			return false;
		}
		if (this.highlightOnSurface == null) {
			boolean found = false;
			for (Holder<Biome>[] face : map.surface) {
				for (Holder<Biome> biome : face) {
					found |= biome == this.highlighted;
				}
			}
			this.highlightOnSurface = found;
		}
		return this.highlightOnSurface;
	}

	/** 中心处一个立方体半径的屏幕比例，使整个立方体从任何角度看都能放进控件。 */
	private float scale() {
		return Math.min(this.width, this.height) / 2.0F * Mth.sqrt(EYE_DISTANCE * EYE_DISTANCE - 3.0F) / CUBE_CORNER;
	}

	/**
	 * 面上各格角点的屏幕位置，角 (s, t) 的 x 和 y 位于 {@code 2 * (s * (side + 1) + t)}。
	 * 立方体半径为 1，角 (0, 0) 位于 {@code n - a - b}。
	 */
	private float[] projectGrid(Matrix3f view, int face, int side) {
		Vec3i[] axes = CubeBiomeMap.axes(face);
		Vector3f a = view.transform(vector(axes[0]));
		Vector3f b = view.transform(vector(axes[1]));
		Vector3f origin = view.transform(vector(SeamLayout.FACES[face].getUnitVec3i())).sub(a).sub(b);
		float step = 2.0F / side;
		float scale = this.scale();
		float cx = this.getX() + this.width / 2.0F;
		float cy = this.getY() + this.height / 2.0F;
		float[] grid = new float[2 * (side + 1) * (side + 1)];
		Vector3f p = new Vector3f();
		for (int s = 0; s <= side; s++) {
			for (int t = 0; t <= side; t++) {
				origin.fma(s * step, a, p).fma(t * step, b);
				float k = scale / (EYE_DISTANCE - p.z);
				int i = 2 * (s * (side + 1) + t);
				// 屏幕 y 向下增长。
				grid[i] = cx + p.x * k;
				grid[i + 1] = cy - p.y * k;
			}
		}
		return grid;
	}

	/**
	 * 把四边形的每条边向外移动一段距离。相邻行的连续段止于不同的格子，光栅化器会沿这些接合处留下单像素的斑点。
	 * 让各段略微重叠即可盖住它们。
	 */
	private static void grow(float[] quads, int index, float distance) {
		int o = index * 8;
		float cx = (quads[o] + quads[o + 2] + quads[o + 4] + quads[o + 6]) / 4.0F;
		float cy = (quads[o + 1] + quads[o + 3] + quads[o + 5] + quads[o + 7]) / 4.0F;
		float[] moved = new float[8];
		for (int i = 0; i < 4; i++) {
			for (int edge : new int[] {(i + 3) % 4, i}) {
				int a = o + 2 * edge;
				int b = o + 2 * ((edge + 1) % 4);
				float nx = quads[b + 1] - quads[a + 1];
				float ny = quads[a] - quads[b];
				float length = Mth.sqrt(nx * nx + ny * ny);
				if (length > 0.0F) {
					// 无论绕序如何，让法线背离四边形的中心。
					float sign = nx * (quads[a] - cx) + ny * (quads[a + 1] - cy) < 0.0F ? -1.0F : 1.0F;
					moved[2 * i] += sign * nx / length * distance;
					moved[2 * i + 1] += sign * ny / length * distance;
				}
			}
		}
		for (int i = 0; i < 8; i++) {
			quads[o + i] += moved[i];
		}
	}

	/** 把第 s 行从 t0 到 t1 的一段格子作为一个四边形添加，绕序与 GUI 绘制矩形的方式相同。 */
	private static void addQuad(float[] quads, int index, float[] grid, int side, int s, int t0, int t1) {
		int[] corners = {s * (side + 1) + t0, (s + 1) * (side + 1) + t0, (s + 1) * (side + 1) + t1, s * (side + 1) + t1};
		float area = 0.0F;
		for (int i = 0; i < 4; i++) {
			int c = 2 * corners[i];
			int n = 2 * corners[(i + 1) % 4];
			area += grid[c] * grid[n + 1] - grid[n] * grid[c + 1];
		}
		// GUI 会剔除另一种绕序的四边形。
		for (int i = 0; i < 4; i++) {
			int c = 2 * corners[area < 0.0F ? i : 3 - i];
			quads[index * 8 + 2 * i] = grid[c];
			quads[index * 8 + 2 * i + 1] = grid[c + 1];
		}
	}

	/** 屏幕位置下的面上格子：从视点穿过该位置的射线与面平面的交点。 */
	private @Nullable Holder<Biome> cellAt(Matrix3f view, Vector3f normal, int face, Holder<Biome>[] cells, int side, double x, double y, boolean cut) {
		float scale = this.scale();
		Vector3f ray = new Vector3f(
			(float) (x - (this.getX() + this.width / 2.0)) / scale, (float) -(y - (this.getY() + this.height / 2.0)) / scale, -1.0F
		);
		float along = ray.dot(normal);
		if (along >= 0.0F) {
			return null;
		}
		float distance = (1.0F - EYE_DISTANCE * normal.z) / along;
		Vector3f hit = ray.mul(distance).add(0.0F, 0.0F, EYE_DISTANCE);
		Vector3f onCube = new Matrix3f(view).transpose().transform(hit);
		Vec3i[] axes = CubeBiomeMap.axes(face);
		int s = Mth.floor((onCube.dot(vector(axes[0])) + 1.0F) * side / 2.0F);
		int t = Mth.floor((onCube.dot(vector(axes[1])) + 1.0F) * side / 2.0F);
		return s >= 0 && s < side && t >= 0 && t < side && !(cut && inCut(face, side, s, t)) ? cells[s * side + t] : null;
	}

	private static Vector3f vector(Vec3i v) {
		return new Vector3f(v.getX(), v.getY(), v.getZ());
	}

	/** 从视点穿过某屏幕位置的射线是否与立方体相交，立方体各面距中心为 1。 */
	private boolean overCube(double x, double y) {
		float scale = this.scale();
		Matrix3f toCube = new Matrix3f().set(this.orientation).transpose();
		Vector3f origin = toCube.transform(new Vector3f(0.0F, 0.0F, EYE_DISTANCE));
		Vector3f ray = toCube.transform(new Vector3f(
			(float) (x - (this.getX() + this.width / 2.0)) / scale, (float) -(y - (this.getY() + this.height / 2.0)) / scale, -1.0F
		));
		float near = Float.NEGATIVE_INFINITY;
		float far = Float.POSITIVE_INFINITY;
		for (int axis = 0; axis < 3; axis++) {
			float o = origin.get(axis);
			float d = ray.get(axis);
			if (d == 0.0F) {
				if (Math.abs(o) > 1.0F) {
					return false;
				}
				continue;
			}
			float t0 = (-1.0F - o) / d;
			float t1 = (1.0F - o) / d;
			near = Math.max(near, Math.min(t0, t1));
			far = Math.min(far, Math.max(t0, t1));
		}
		return near <= far && far > 0.0F;
	}

	/** 在分层视图的环上右键点击，会把该层恢复为默认深度。 */
	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != InputConstants.MOUSE_BUTTON_RIGHT || !this.cutaway || this.mined < 1.0F || this.layerListener == null
			|| !this.isMouseOver(event.x(), event.y())) {
			return super.mouseClicked(event, doubleClick);
		}
		int ring = this.ringAt(CUT_VIEW, event.x(), event.y());
		if (ring < 0) {
			return false;
		}
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.6F, 0.2F));
		int deepslate = ring == 0 ? this.defaultDeepslateDepth : this.deepslateDepth;
		int core = ring == 1 ? this.defaultCoreDepth : this.coreDepth;
		this.layerListener.layersChanged(deepslate, core);
		return true;
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		this.pressX = event.x();
		this.pressY = event.y();
		int label = this.cutaway ? -1 : this.labelAt(event.x(), event.y());
		this.labelPressed = label >= 0;
		if (this.labelPressed) {
			Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.6F, 0.2F));
			if (this.faceListener != null) {
				this.faceListener.faceClicked(LABEL_FACES[label] == this.selectedFace ? null : LABEL_FACES[label]);
			}
			return;
		}
		if (this.cutaway) {
			this.draggedRing = this.mined >= 1.0F ? this.ringAt(CUT_VIEW, event.x(), event.y()) : -1;
			return;
		}
		this.rolling = !this.overCube(event.x(), event.y());
		this.spin.zero();
		this.dragging = true;
		this.lastDragMove = Util.getMillis();
	}

	/**
	 * 拖动使立方体绕垂直于移动方向的轴转动。从立方体外开始的拖动则让它绕视线转动，角度为鼠标绕中心转过的角度。
	 * 立方体把最后一次移动的转动保留为速度。该模式在整个拖动期间保持不变，因此鼠标移动多远都不会结束转动。
	 */
	@Override
	protected void onDrag(MouseButtonEvent event, double dx, double dy) {
		if (this.labelPressed) {
			return;
		}
		if (this.cutaway) {
			this.dragRing(event.x(), event.y());
			return;
		}
		long now = Util.getMillis();
		Vector3f turn;
		if (this.rolling) {
			float radius = Math.min(this.width, this.height) / 2.0F;
			float x1 = (float) (event.x() - (this.getX() + this.width / 2.0)) / radius;
			float y1 = -(float) (event.y() - (this.getY() + this.height / 2.0)) / radius;
			float x0 = x1 - (float) dx / radius;
			float y0 = y1 + (float) dy / radius;
			turn = new Vector3f(0.0F, 0.0F, (float) Math.atan2(x0 * y1 - y0 * x1, x0 * x1 + y0 * y1));
		} else {
			turn = new Vector3f((float) dy * DRAG_SPEED, (float) dx * DRAG_SPEED, 0.0F);
		}
		float angle = turn.length();
		if (angle > 0.0F) {
			this.turn(turn.div(angle), angle);
			float ms = Math.max(1L, now - this.lastDragMove);
			this.spin.lerp(new Vector3f(turn).mul(angle / ms), 1.0F - (float) Math.exp(-ms / SPEED_WINDOW_MS));
			if (this.spin.length() > MAX_SPIN) {
				this.spin.normalize(MAX_SPIN);
			}
		}
		this.lastDragMove = now;
		this.lastActive = now;
	}

	@Override
	public void onRelease(MouseButtonEvent event) {
		if (this.labelPressed) {
			this.labelPressed = false;
			return;
		}
		if (this.cutaway) {
			if (this.draggedRing >= 0 && this.layerListener != null) {
				this.draggedRing = -1;
				this.layerListener.layersChanged(this.deepslateDepth, this.coreDepth);
			}
			this.draggedRing = -1;
			return;
		}
		long now = Util.getMillis();
		this.dragging = false;
		this.lastActive = now;
		// 在立方体旁边点击且不拖动，会取消选中的面。
		if (this.rolling && this.selectedFace != null && this.faceListener != null
			&& Math.abs(event.x() - this.pressX) < CLICK_SLOP && Math.abs(event.y() - this.pressY) < CLICK_SLOP) {
			this.faceListener.faceClicked(null);
		}
		float speed = this.spin.length();
		if (now - this.lastDragMove > THROW_WINDOW_MS || speed <= THROW_DEADZONE) {
			this.spin.zero();
		} else {
			this.spin.mul((speed - THROW_DEADZONE) / speed);
		}
	}

	/**
	 * 把被拖动的环移到鼠标处。深板岩保持在核心之上，核心半径至少为 1，且不深于最深地壳。
	 */
	private void dragRing(double x, double y) {
		if (this.draggedRing < 0) {
			return;
		}
		int depth = Math.round(this.ringDepth(this.ringThrough(CUT_VIEW, x, y)));
		if (!Minecraft.getInstance().hasShiftDown()) {
			// 小立方体的步长更细，使一步仍只占半径的一小部分。
			int span = Math.min(this.radiusBlocks, CubePlanetMath.MAX_CRUST_DEPTH);
			int step = Math.max(1, Math.min(RING_SNAP, Integer.highestOneBit(Math.max(1, span / 32))));
			depth = Math.round((float) depth / step) * step;
		}
		int deepest = Math.min(this.radiusBlocks - 1, CubePlanetMath.MAX_CRUST_DEPTH);
		if (this.draggedRing == 0) {
			this.deepslateDepth = Mth.clamp(depth, 1, this.coreDepth - 1);
		} else {
			this.coreDepth = Mth.clamp(depth, this.deepslateDepth + 1, deepest);
		}
	}

	@Override
	public void playDownSound(SoundManager soundManager) {
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		this.defaultButtonNarrationText(output);
	}

	/** 四角任意的带纹理四边形，每个都覆盖整张纹理。 */
	private record CrackRenderState(
		Matrix3x2fc pose, float[] quads, float[] uvs, TextureSetup textureSetup, @Nullable ScreenRectangle scissorArea, @Nullable ScreenRectangle bounds
	) implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer vertexConsumer) {
			for (int q = 0; q < this.quads.length / 8; q++) {
				float area = 0.0F;
				for (int i = 0; i < 4; i++) {
					int n = (i + 1) % 4;
					area += this.quads[q * 8 + 2 * i] * this.quads[q * 8 + 2 * n + 1] - this.quads[q * 8 + 2 * n] * this.quads[q * 8 + 2 * i + 1];
				}
				// GUI 会剔除另一种绕序的四边形。
				for (int k = 0; k < 4; k++) {
					int i = area < 0.0F ? k : 3 - k;
					vertexConsumer.addVertexWith2DPose(this.pose, this.quads[q * 8 + 2 * i], this.quads[q * 8 + 2 * i + 1])
						.setUv(this.uvs[q * 8 + 2 * i], this.uvs[q * 8 + 2 * i + 1]).setColor(0xFFFFFFFF);
				}
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return RenderPipelines.GUI_TEXTURED;
		}
	}

	/** 四角任意的纯色四边形。GUI 的矩形采用仿射变换，没有透视。 */
	private record QuadsRenderState(
		Matrix3x2fc pose, float[] quads, int[] colors, int count, @Nullable ScreenRectangle scissorArea, @Nullable ScreenRectangle bounds
	) implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer vertexConsumer) {
			for (int q = 0; q < this.count; q++) {
				for (int i = 0; i < 4; i++) {
					vertexConsumer.addVertexWith2DPose(this.pose, this.quads[q * 8 + 2 * i], this.quads[q * 8 + 2 * i + 1]).setColor(this.colors[q]);
				}
			}
		}

		@Override
		public RenderPipeline pipeline() {
			return RenderPipelines.GUI;
		}

		@Override
		public TextureSetup textureSetup() {
			return TextureSetup.noTexture();
		}
	}
}
