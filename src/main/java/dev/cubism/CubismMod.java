package dev.cubism;

import dev.cubism.core.CoreBlocks;
import dev.cubism.core.CoreCavern;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.gravity.GravityLock;
import dev.cubism.loot.ExtraItemSources;
import dev.cubism.network.CubeNetworking;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamLight;
import dev.cubism.seam.SeamTrackingView;
import dev.cubism.worldgen.CubePregen;
import dev.cubism.worldgen.structure.LegLanding;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import dev.cubism.debug.StructureAudit;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


public class CubismMod implements ModInitializer {
	public static final String MOD_ID = "cubism";
	private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	public static final ResourceKey<WorldPreset> CUBE_PRESET = ResourceKey.create(
		Registries.WORLD_PRESET,
		Identifier.fromNamespaceAndPath(MOD_ID, "cube")
	);

	public static final ResourceKey<DimensionType> CUBE_OVERWORLD_TYPE = ResourceKey.create(
		Registries.DIMENSION_TYPE,
		Identifier.fromNamespaceAndPath(MOD_ID, "cube_overworld")
	);

	/** 一种立方体主世界的类型，其柱向下延伸到 {@code minY}，见 {@link CubePlanetMath#columnMinY}。 */
	public static ResourceKey<DimensionType> cubeOverworldType(int minY) {
		return minY == CubePlanetMath.COLUMN_MIN_Y
			? CUBE_OVERWORLD_TYPE
			: ResourceKey.create(Registries.DIMENSION_TYPE, Identifier.fromNamespaceAndPath(MOD_ID, "cube_overworld_" + -minY));
	}

	public static boolean isCubeOverworld(Holder<DimensionType> type) {
		return type.unwrapKey().filter(key -> key.identifier().getNamespace().equals(MOD_ID) && key.identifier().getPath().startsWith("cube_overworld")).isPresent();
	}

	/** 使原版噪声生成器将立方体存储为六个由接缝连接的面区域的噪声设置。 */
	public static final ResourceKey<NoiseGeneratorSettings> SEAM_SETTINGS = ResourceKey.create(
		Registries.NOISE_SETTINGS,
		Identifier.fromNamespaceAndPath(MOD_ID, "seam")
	);

	/** 位于一个小核心各面上的原版下界，见 {@code SeamLayout#nether}。 */
	public static final ResourceKey<NoiseGeneratorSettings> NETHER_SEAM_SETTINGS = ResourceKey.create(
		Registries.NOISE_SETTINGS,
		Identifier.fromNamespaceAndPath(MOD_ID, "seam_nether")
	);

	/** 保持接缝区块加载。除非 {@link SeamTrackingView#refreshTickets} 在其超时时间内再次运行，否则它会过期。 */
	public static final TicketType SEAM_TICKET = new TicketType(3L * SeamTrackingView.REFRESH_TICKS, TicketType.FLAG_LOADING);
	/** 在模拟距离内的接缝区块中运行实体和方块刻，刷新方式与 {@link #SEAM_TICKET} 相同。 */
	public static final TicketType SEAM_SIMULATION_TICKET = new TicketType(
		3L * SeamTrackingView.REFRESH_TICKS, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION
	);

	/** 添加到每个生物群系。该地物只在立方体世界的主世界和下界中起作用。 */
	public static final ResourceKey<PlacedFeature> CORE_CAVERN = ResourceKey.create(
		Registries.PLACED_FEATURE,
		Identifier.fromNamespaceAndPath(MOD_ID, "core_cavern")
	);

	@Override
	public void onInitialize() {
		Registry.register(BuiltInRegistries.TICKET_TYPE, Identifier.fromNamespaceAndPath(MOD_ID, "seam"), SEAM_TICKET);
		Registry.register(BuiltInRegistries.TICKET_TYPE, Identifier.fromNamespaceAndPath(MOD_ID, "seam_simulation"), SEAM_SIMULATION_TICKET);
		Registry.register(BuiltInRegistries.TICKET_TYPE, Identifier.fromNamespaceAndPath(MOD_ID, "pregen"), CubePregen.TICKET);
		Registry.register(BuiltInRegistries.FEATURE_TYPE, Identifier.fromNamespaceAndPath(MOD_ID, "core_cavern"), CoreCavern.CODEC);
		CoreBlocks.register();
		BiomeModifications.addFeature(BiomeSelectors.all(), GenerationStep.Decoration.RAW_GENERATION, CORE_CAVERN);
		ExtraItemSources.register();
		GravityLock.register();
		CubeNetworking.register();
		if (StructureAudit.ENABLED) {
			CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> dispatcher.register(
				Commands.literal("cubeaudit").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
					.executes(command -> StructureAudit.print(command.getSource()))
					.then(Commands.literal("reset").executes(command -> {
						StructureAudit.reset();
						return 1;
					}))));
		}
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
			SeamLight.onChunkLoad(level, chunk);
			LegLanding.onChunkLoad(level, chunk.getPos());
		});
		ServerTickEvents.END_LEVEL_TICK.register(level -> {
			SeamCrossing.tick(level);
			if (level.getGameTime() % SeamTrackingView.REFRESH_TICKS == 0) {
				SeamTrackingView.refreshTickets(level);
			}
		});
	}
}
