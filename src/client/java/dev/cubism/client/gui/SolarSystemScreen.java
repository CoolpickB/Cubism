package dev.cubism.client.gui;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.system.PlanetPlace;
import dev.cubism.worldgen.CubeSettings;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldOptions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The first page of Customize for a cube world: the solar system. It shows the sun and the planets in the order of
 * their orbits, and sets how many planets the world has. Each planet opens its own {@link CustomizeCubismScreen}. Done
 * writes the planets into the dimensions of the new world: the home planet is the overworld, and the other planets are
 * the levels that {@link PlanetPlace#planetStem} names.
 */
public final class SolarSystemScreen extends Screen {
	private static final int CONTROLS_WIDTH = 310;
	private static final int SUN_SIZE = 28;
	private static final int SUN_COLOR = 0xFFFFD54A;
	private static final int HOME_COLOR = 0xFFFFD54A;
	private static final int ORBIT_COLOR = 0x50FFFFFF;
	private static final int MIN_PLANET_SIZE = 6;
	private static final int MAX_PLANET_SIZE = 26;
	/** The widest spacing of the orbits, so that a few planets do not stand far apart on a wide screen. */
	private static final int MAX_ORBIT_SPACING = 72;
	private static final int SEED_BOUND = 10_000_000;

	/** One planet as the screen edits it. The seed text is what the player typed, which can be a word. */
	private static final class Planet {
		CubeSettings settings;
		String seedText;
		boolean home;

		Planet(CubeSettings settings, String seedText, boolean home) {
			this.settings = settings;
			this.seedText = seedText;
			this.home = home;
		}
	}

	private record Placed(Planet planet, int orbit) {}

	private final CreateWorldScreen parent;
	private final WorldCreationContext context;
	private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this);
	/** The planets in the order of their orbits, from the sun out. */
	private final List<Planet> planets = new ArrayList<>();
	private int selected;
	/** The squares of the planets as the last frame drew them, as {x0, y0, x1, y1}, for clicks. */
	private int[][] hitBoxes = new int[0][];

	/** Whether the Nether is a cube, see {@link SeamLayout#nether}. Off gives the vanilla Nether. */
	private boolean cubeNether;
	/** False when the Nether of the world has a generator that the toggle cannot switch, such as one of another mod. */
	private final boolean netherSwitchable;

	private Button moveInButton;
	private Button moveOutButton;
	private Button homeButton;

	public SolarSystemScreen(CreateWorldScreen parent, WorldCreationContext context) {
		super(Component.translatable("cubism.system.title"));
		this.parent = parent;
		this.context = context;
		WorldDimensions dimensions = context.selectedDimensions();
		List<Placed> placed = new ArrayList<>();
		ChunkGenerator overworld = dimensions.overworld();
		// An empty seed field gives the world the random seed that the options already hold.
		placed.add(new Placed(new Planet(CubeSettings.of(overworld), parent.getUiState().getSeed(), true), PlanetPlace.of(overworld).orbit()));
		dimensions.dimensions().forEach((key, stem) -> {
			if (PlanetPlace.isPlanetStem(key) && stem.generator() instanceof NoiseBasedChunkGenerator generator) {
				PlanetPlace place = PlanetPlace.of(generator);
				String seed = place.seed().map(Object::toString).orElseGet(SolarSystemScreen::randomSeedText);
				placed.add(new Placed(new Planet(CubeSettings.of(generator), seed, false), place.orbit()));
			}
		});
		// The sort is stable, and the home planet came first, so it stays first among equal orbits.
		placed.sort(Comparator.comparingInt(Placed::orbit));
		placed.forEach(entry -> this.planets.add(entry.planet()));
		this.selected = this.homeIndex();
		ChunkGenerator nether = dimensions.get(LevelStem.NETHER).map(LevelStem::generator).orElse(null);
		this.netherSwitchable = nether instanceof NoiseBasedChunkGenerator;
		this.cubeNether = nether instanceof NoiseBasedChunkGenerator noise && SeamLayout.isNether(noise);
	}

	private static String randomSeedText() {
		return Long.toString(ThreadLocalRandom.current().nextInt(SEED_BOUND));
	}

	private int homeIndex() {
		for (int i = 0; i < this.planets.size(); i++) {
			if (this.planets.get(i).home) {
				return i;
			}
		}
		return 0;
	}

	@Override
	protected void init() {
		this.layout.addTitleHeader(this.title, this.font);
		int left = (this.width - CONTROLS_WIDTH) / 2;
		int top = this.controlsTop();

		this.addRenderableWidget(new AbstractSliderButton(
			left, top, CONTROLS_WIDTH, 20, countText(this.planets.size()), (this.planets.size() - 1.0) / (PlanetPlace.MAX_PLANETS - 1)
		) {
			private int count = SolarSystemScreen.this.planets.size();

			@Override
			protected void updateMessage() {
				this.setMessage(countText(this.count));
			}

			@Override
			protected void applyValue() {
				this.count = 1 + Mth.clamp((int) Math.round(this.value * (PlanetPlace.MAX_PLANETS - 1)), 0, PlanetPlace.MAX_PLANETS - 1);
				SolarSystemScreen.this.setCount(this.count);
			}
		});

		int row = top + 24;
		this.moveInButton = this.addRenderableWidget(Button.builder(Component.literal("<"), button -> this.move(-1))
			.bounds(left, row, 20, 20).tooltip(Tooltip.create(Component.translatable("cubism.system.move_in"))).build());
		this.addRenderableWidget(Button.builder(Component.translatable("cubism.system.customize"), button -> this.customize())
			.bounds(left + 24, row, 158, 20).build());
		this.moveOutButton = this.addRenderableWidget(Button.builder(Component.literal(">"), button -> this.move(1))
			.bounds(left + 186, row, 20, 20).tooltip(Tooltip.create(Component.translatable("cubism.system.move_out"))).build());
		this.homeButton = this.addRenderableWidget(Button.builder(Component.translatable("cubism.system.set_home"), button -> this.setHome())
			.bounds(left + 210, row, 100, 20).tooltip(Tooltip.create(Component.translatable("cubism.system.set_home.tooltip"))).build());

		CycleButton<Boolean> nether = this.addRenderableWidget(CycleButton.onOffBuilder(this.cubeNether)
			.withTooltip(value -> Tooltip.create(Component.translatable("cubism.system.cube_nether.tooltip")))
			.create(left, row + 24, CONTROLS_WIDTH, 20, Component.translatable("cubism.system.cube_nether"), (button, value) -> this.cubeNether = value));
		nether.active = this.netherSwitchable;

		LinearLayout footer = this.layout.addToFooter(LinearLayout.horizontal().spacing(8));
		footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> {
			this.apply();
			this.onClose();
		}).build());
		footer.addChild(Button.builder(CommonComponents.GUI_CANCEL, button -> this.onClose()).build());
		this.layout.visitWidgets(this::addRenderableWidget);
		this.repositionElements();
		this.refreshButtons();
	}

	private static Component countText(int count) {
		return Component.translatable("cubism.system.planets", count);
	}

	/** The top of the three rows of controls under the diagram. */
	private int controlsTop() {
		return this.height - this.layout.getFooterHeight() - 74;
	}

	@Override
	protected void repositionElements() {
		this.layout.arrangeElements();
	}

	private void refreshButtons() {
		this.moveInButton.active = this.selected > 0;
		this.moveOutButton.active = this.selected < this.planets.size() - 1;
		this.homeButton.active = !this.planets.get(this.selected).home;
	}

	/** Adds planets at the outer orbits, or takes the outer planets away. The home planet always stays. */
	private void setCount(int count) {
		while (this.planets.size() < count) {
			Planet home = this.planets.get(this.homeIndex());
			// A new planet starts as a copy of the home planet with its own seed. Pre-generation runs only for the home planet.
			this.planets.add(new Planet(home.settings.withPregen(CubeSettings.Pregen.OFF), randomSeedText(), false));
		}
		while (this.planets.size() > count) {
			int last = this.planets.size() - 1;
			this.planets.remove(this.planets.get(last).home ? last - 1 : last);
		}
		this.selected = Math.min(this.selected, this.planets.size() - 1);
		this.refreshButtons();
	}

	private void move(int direction) {
		int to = this.selected + direction;
		if (to < 0 || to >= this.planets.size()) {
			return;
		}
		Planet planet = this.planets.remove(this.selected);
		this.planets.add(to, planet);
		this.selected = to;
		this.refreshButtons();
	}

	private void setHome() {
		this.planets.forEach(planet -> planet.home = false);
		this.planets.get(this.selected).home = true;
		this.refreshButtons();
	}

	private void customize() {
		Planet planet = this.planets.get(this.selected);
		Component title = Component.translatable("cubism.customize.planet_title", this.selected + 1);
		this.minecraft.gui.setScreen(new CustomizeCubismScreen(this.parent, this, this.context, title, planet.settings, planet.seedText, (settings, seed) -> {
			planet.settings = settings;
			planet.seedText = seed;
		}));
	}

	/** Writes the planets into the dimensions of the new world, and the seed of the home planet into the world options. */
	private void apply() {
		List<Planet> planets = List.copyOf(this.planets);
		boolean cubeNether = this.cubeNether;
		Planet home = planets.get(this.homeIndex());
		this.parent.getUiState().setSeed(home.seedText);
		this.parent.getUiState().updateDimensions((registryAccess, dimensions) -> {
			if (!(dimensions.overworld() instanceof NoiseBasedChunkGenerator overworld)) {
				return dimensions;
			}
			HolderLookup.RegistryLookup<DimensionType> types = registryAccess.lookupOrThrow(Registries.DIMENSION_TYPE);
			Map<ResourceKey<LevelStem>, LevelStem> stems = new LinkedHashMap<>();
			dimensions.dimensions().forEach((key, stem) -> {
				if (!PlanetPlace.isPlanetStem(key)) {
					stems.put(key, stem);
				}
			});
			int next = 1;
			for (int orbit = 0; orbit < planets.size(); orbit++) {
				Planet planet = planets.get(orbit);
				NoiseBasedChunkGenerator generator = new NoiseBasedChunkGenerator(overworld.getBiomeSource(), overworld.generatorSettings());
				CubeSettings.Holder holder = (CubeSettings.Holder) (Object) generator;
				holder.cubism$setSettings(planet.settings);
				// A core deeper than the default column needs the dimension type with a deeper column.
				Holder<DimensionType> type = types.getOrThrow(CubismMod.cubeOverworldType(planet.settings.columnMinY()));
				if (planet.home) {
					holder.cubism$setPlanet(new PlanetPlace(orbit, Optional.empty()));
					Holder<DimensionType> old = stems.get(LevelStem.OVERWORLD).type();
					Map<ResourceKey<LevelStem>, LevelStem> withHome = WorldDimensions.withOverworld(stems, CubismMod.isCubeOverworld(old) ? type : old, generator);
					stems.clear();
					stems.putAll(withHome);
				} else {
					long seed = WorldOptions.parseSeed(planet.seedText).orElseGet(WorldOptions::randomSeed);
					holder.cubism$setPlanet(new PlanetPlace(orbit, Optional.of(seed)));
					stems.put(PlanetPlace.planetStem(next++), new LevelStem(type, generator));
				}
			}
			// The Nether is a cube by its noise settings. It keeps its type and its biomes either way.
			LevelStem nether = stems.get(LevelStem.NETHER);
			if (nether != null && nether.generator() instanceof NoiseBasedChunkGenerator netherGenerator && SeamLayout.isNether(netherGenerator) != cubeNether) {
				HolderLookup.RegistryLookup<NoiseGeneratorSettings> noise = registryAccess.lookupOrThrow(Registries.NOISE_SETTINGS);
				Holder<NoiseGeneratorSettings> settings = noise.getOrThrow(cubeNether ? CubismMod.NETHER_SEAM_SETTINGS : NoiseGeneratorSettings.NETHER);
				stems.put(LevelStem.NETHER, new LevelStem(nether.type(), new NoiseBasedChunkGenerator(netherGenerator.getBiomeSource(), settings)));
			}
			return new WorldDimensions(stems);
		});
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(this.parent);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		for (int i = 0; i < this.hitBoxes.length && i < this.planets.size(); i++) {
			int[] box = this.hitBoxes[i];
			if (event.x() >= box[0] && event.x() < box[2] && event.y() >= box[1] && event.y() < box[3]) {
				this.selected = i;
				this.refreshButtons();
				if (doubleClick) {
					this.customize();
				}
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
		super.extractRenderState(graphics, mouseX, mouseY, a);
		int top = this.layout.getHeaderHeight() + 6;
		int bottom = this.controlsTop() - 30;
		int centerY = (top + bottom) / 2;
		int sunX = 16 + SUN_SIZE / 2;
		this.drawSun(graphics, sunX, centerY);

		int count = this.planets.size();
		int firstX = sunX + SUN_SIZE / 2 + 16;
		int spacing = Math.min(MAX_ORBIT_SPACING, (this.width - 16 - firstX) / count);
		this.hitBoxes = new int[count][];
		for (int i = 0; i < count; i++) {
			Planet planet = this.planets.get(i);
			int x = firstX + spacing * i + spacing / 2;
			drawOrbit(graphics, sunX, centerY, x - sunX, top, bottom);
			int size = planetSize(planet.settings.diameterChunks());
			int x0 = x - size / 2;
			int y0 = centerY - size / 2;
			// The box reaches past a small planet, so that it is easy to click.
			int reach = Math.max(size, 16) / 2;
			this.hitBoxes[i] = new int[] {x - reach, centerY - reach, x + reach, centerY + reach};
			boolean hovered = mouseX >= x - reach && mouseX < x + reach && mouseY >= centerY - reach && mouseY < centerY + reach;
			if (i == this.selected || hovered) {
				graphics.outline(x0 - 3, y0 - 3, size + 6, size + 6, i == this.selected ? 0xFFFFFFFF : 0x80FFFFFF);
			}
			this.drawCube(graphics, x0, y0, size, this.color(planet.settings));
			graphics.centeredText(this.font, Integer.toString(i + 1), x, centerY + reach + 6, 0xFFE0E0E0);
			if (planet.home) {
				graphics.centeredText(this.font, Component.translatable("cubism.system.home"), x, centerY - reach - 16, HOME_COLOR);
			}
		}

		Planet planet = this.planets.get(this.selected);
		Component info = Component.translatable("cubism.system.planet", this.selected + 1)
			.append(" - ").append(CustomizeCubismScreen.sizeName(planet.settings.diameterChunks()));
		if (planet.home) {
			info = info.copy().append(" - ").append(Component.translatable("cubism.system.home"));
		}
		graphics.centeredText(this.font, info, this.width / 2, bottom + 6, 0xFFFFFFFF);
		graphics.centeredText(this.font, Component.translatable("cubism.system.hint"), this.width / 2, bottom + 18, 0xFFA0A0A0);
	}

	private void drawSun(GuiGraphicsExtractor graphics, int x, int y) {
		int half = SUN_SIZE / 2;
		graphics.fill(x - half - 4, y - half - 4, x + half + 4, y + half + 4, ARGB.color(0x30, SUN_COLOR));
		graphics.fill(x - half - 2, y - half - 2, x + half + 2, y + half + 2, ARGB.color(0x60, SUN_COLOR));
		this.drawCube(graphics, x - half, y - half, SUN_SIZE, SUN_COLOR);
	}

	/** The part of a circle about the sun that fits between {@code top} and {@code bottom}, as dots. */
	private static void drawOrbit(GuiGraphicsExtractor graphics, int sunX, int sunY, int radius, int top, int bottom) {
		double reach = Math.min(1.0, (bottom - sunY) / (double) radius);
		double limit = Math.asin(reach);
		int steps = Math.max(8, (int) (radius * limit * 2.0 / 3.0));
		for (int step = 0; step <= steps; step++) {
			double angle = -limit + 2.0 * limit * step / steps;
			int x = sunX + (int) Math.round(Math.cos(angle) * radius);
			int y = sunY + (int) Math.round(Math.sin(angle) * radius);
			if (y >= top && y < bottom) {
				graphics.fill(x, y, x + 1, y + 1, ORBIT_COLOR);
			}
		}
	}

	/** A face of a cube with light on its top and left edges, and shade on the others. */
	private void drawCube(GuiGraphicsExtractor graphics, int x, int y, int size, int color) {
		int edge = Math.max(1, size / 8);
		graphics.fill(x, y, x + size, y + size, color);
		graphics.fill(x, y, x + size, y + edge, ARGB.scaleRGB(color, 1.25F));
		graphics.fill(x, y + edge, x + edge, y + size, ARGB.scaleRGB(color, 1.12F));
		graphics.fill(x + size - edge, y + edge, x + size, y + size, ARGB.scaleRGB(color, 0.7F));
		graphics.fill(x + edge, y + size - edge, x + size - edge, y + size, ARGB.scaleRGB(color, 0.6F));
	}

	/** The width of a planet on the screen, which grows with the log of its size. */
	private static int planetSize(int diameterChunks) {
		double steps = Math.log(Math.max(1, diameterChunks) / 7.0) / Math.log(2.0);
		return Mth.clamp((int) Math.round(MIN_PLANET_SIZE + 2.2 * steps), MIN_PLANET_SIZE, MAX_PLANET_SIZE);
	}

	/** A color for the look of a planet: the biome of its top face if it has its own biomes, else its climate. */
	private int color(CubeSettings settings) {
		if (settings.flat().isPresent()) {
			return 0xFF8A8A8A;
		}
		List<ResourceKey<Biome>> biomes = settings.faceBiomes().getOrDefault(Direction.UP, List.of());
		if (biomes.isEmpty()) {
			biomes = settings.faceBiomes().values().stream().filter(list -> !list.isEmpty()).findFirst().orElse(List.of());
		}
		if (!biomes.isEmpty()) {
			Optional<? extends Holder<Biome>> biome = this.context.worldgenLoadContext().lookupOrThrow(Registries.BIOME).get(biomes.getFirst());
			if (biome.isPresent()) {
				return BiomeColors.color(biome.get());
			}
		}
		if (settings.land() <= -80) {
			return 0xFF2F5FBF;
		}
		if (settings.temperature() >= 40) {
			return 0xFFD8C690;
		}
		if (settings.temperature() <= -40) {
			return 0xFFE8F0F8;
		}
		return settings.humidity() >= 50 ? 0xFF2E8B3A : 0xFF5DA040;
	}
}
