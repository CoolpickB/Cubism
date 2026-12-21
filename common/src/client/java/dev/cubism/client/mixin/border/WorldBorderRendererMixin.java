package dev.cubism.client.mixin.border;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import dev.cubism.border.SurfaceBorder;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.client.renderer.WorldBorderRenderer;
import net.minecraft.client.renderer.state.level.WorldBorderRenderState;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.Mth;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Vanilla draws the four sides of a square. On a cube each face draws the lines of the border on it (see
 * SurfaceBorder.faceLines) as walls that stand up from that face, cut to its wedge so that the walls of two faces meet
 * at their edge. Under the surface the border can also run down the slope between two faces (see
 * SurfaceBorder.slopePieces). The walls of other faces move into view with the same motion as their terrain. They keep
 * the texture, color and fade of vanilla, from a buffer of their own.
 */
@Mixin(WorldBorderRenderer.class)
public abstract class WorldBorderRendererMixin {
	/**
	 * The size of the buffer, far more than a border needs. Each part of a wall is one quad: the pipeline draws both
	 * sides and writes depth, so a second quad on top would flicker.
	 */
	@Unique
	private static final int CUBISM$MAX_QUADS = 1024;
	/** How high the walls reach above the center of the cube, past the radius: well above the sky of a face. */
	@Unique
	private static final double CUBISM$ABOVE = 448.0;
	/** How far from a slope it starts to show, see the fade in extract. */
	@Unique
	private static final double CUBISM$SLOPE_FADE = 32.0;

	@Shadow
	private double lastMinX;
	@Shadow
	private double lastMinZ;
	@Shadow
	private @Nullable TextureHandle texture;
	@Shadow
	@Final
	private RenderSystem.AutoStorageIndexBuffer indices;
	@Shadow
	@Final
	private TextureManager textureManager;

	/**
	 * The walls of the last extracted frame, each four corners {@code {x, y, z, u, v}} in the frame of the camera
	 * region, or null when the border is drawn as vanilla.
	 */
	@Unique
	private @Nullable List<double[][]> cubism$walls;
	@Unique
	private @Nullable GpuBuffer cubism$buffer;
	@Unique
	private int cubism$quads;

	@Inject(method = "extract", at = @At("HEAD"), cancellable = true)
	private void cubism$extractWalls(WorldBorder border, float partialTick, Vec3 cameraPos, double renderDistance, WorldBorderRenderState state, CallbackInfo ci) {
		SurfaceBorder.Wrap wrap = SurfaceBorder.wrap(border);
		if (wrap == null && SurfaceBorder.beyond(border)) {
			ci.cancel();
			this.cubism$walls = List.of();
			state.alpha = 0.0;
			return;
		}
		if (wrap == null) {
			this.cubism$walls = null;
			return;
		}
		ci.cancel();
		SeamLayout layout = wrap.layout();
		List<double[][]> walls = new ArrayList<>();
		int cameraFace = SeamInteraction.regionFace(layout, cameraPos.x, cameraPos.z);
		double slope = Double.MAX_VALUE;
		if (cameraFace >= 0 && cameraFace < SeamLayout.FACES.length) {
			double top = layout.radius + CUBISM$ABOVE;
			for (int face = 0; face < SeamLayout.FACES.length; face++) {
				int[] motion = face == cameraFace ? null : layout.motion(face, cameraFace);
				for (double[] line : SurfaceBorder.faceLines(layout.radius, wrap.center(), wrap.half(), face, top)) {
					cubism$addWall(walls, layout, face, motion, line, top, cameraPos, renderDistance);
				}
				for (int neighbor = face + 1; neighbor < SeamLayout.FACES.length; neighbor++) {
					for (SurfaceBorder.SlopePiece piece : SurfaceBorder.slopePieces(layout.radius, wrap.center(), wrap.half(), face, neighbor)) {
						slope = Math.min(slope, cubism$addSlope(walls, layout, face, motion, piece, cameraPos, renderDistance));
					}
				}
			}
		}
		this.cubism$walls = walls;
		// The state keeps a square for vanilla's choice of sides, which the walls do not use.
		state.minX = cameraPos.x - renderDistance * 2.0;
		state.maxX = cameraPos.x + renderDistance * 2.0;
		state.minZ = cameraPos.z - renderDistance * 2.0;
		state.maxZ = cameraPos.z + renderDistance * 2.0;
		// The walls fade in as vanilla, by the distance from the column of the camera to the line of the border. The slopes
		// lie under the surface, often nearer than the walls, so they fade in over a shorter range of their own, by how
		// near the camera is to them.
		double distance = border.getDistanceToBorder(cameraPos.x, cameraPos.z);
		double alpha = Math.max(cubism$fade(distance, renderDistance), cubism$fade(slope, Math.min(renderDistance, CUBISM$SLOPE_FADE)));
		state.alpha = walls.isEmpty() ? 0.0 : alpha;
		state.tint = border.getStatus().getColor();
	}

	/**
	 * The wall of one line of a face, from the diagonals of the wedge of the face up to {@code top} above the center of
	 * the cube. Below the diagonals the space belongs to the next face, so the bottom of the wall bends at the two
	 * points where the line meets them.
	 */
	@Unique
	private static void cubism$addWall(
		List<double[][]> walls, SeamLayout layout, int face, int @Nullable [] motion, double[] line, double top, Vec3 camera, double reach
	) {
		boolean alongV = line[0] == line[2];
		double at = alongV ? line[0] : line[1];
		double from = alongV ? line[1] : line[0];
		double to = alongV ? line[3] : line[2];
		// As in vanilla, the texture runs to the left of a viewer inside who faces the wall, so that its stripes move
		// the same way around the whole border.
		double flow = alongV ? -line[4] : line[4];
		double base = 2.0 * Math.floor(Math.min(from * flow, to * flow) / 2.0);
		double[] cuts = {from, -Math.abs(at), Math.abs(at), to};
		double last = from;
		for (int i = 1; i < cuts.length; i++) {
			double next = i == cuts.length - 1 ? to : Math.min(Math.max(cuts[i], last), to);
			if (next <= last) {
				continue;
			}
			double[][] corners = new double[4][];
			corners[0] = cubism$corner(layout, face, motion, alongV, at, last, Math.max(Math.abs(at), Math.abs(last)), flow, base);
			corners[1] = cubism$corner(layout, face, motion, alongV, at, next, Math.max(Math.abs(at), Math.abs(next)), flow, base);
			corners[2] = cubism$corner(layout, face, motion, alongV, at, next, top, flow, base);
			corners[3] = cubism$corner(layout, face, motion, alongV, at, last, top, flow, base);
			last = next;
			cubism$addIfNear(walls, corners, camera, reach);
		}
	}

	/**
	 * A part of the wall that runs down the slope between two faces, cut into quads. A three-sided part repeats its
	 * last corner. The texture keeps its squares on the slope, which is longer than its depth by the root of two.
	 */
	@Unique
	private static double cubism$addSlope(
		List<double[][]> walls, SeamLayout layout, int face, int @Nullable [] motion, SurfaceBorder.SlopePiece piece, Vec3 camera, double reach
	) {
		double flow = piece.alongV() ? -piece.out() : piece.out();
		double base = Double.MAX_VALUE;
		for (double[] c : piece.corners()) {
			base = Math.min(base, c[3] * flow);
		}
		base = 2.0 * Math.floor(base / 2.0);
		double[][] points = new double[piece.corners().length][];
		for (int k = 0; k < points.length; k++) {
			double[] c = piece.corners()[k];
			Vec3 p = new Vec3(layout.offsetX(face) + 0.5 + c[0], layout.centerY + 0.5 + c[1], 0.5 + c[2]);
			if (motion != null) {
				p = SeamInteraction.move(motion, p);
			}
			points[k] = new double[] {p.x, p.y, p.z, (c[3] * flow - base) / 2.0, -c[4] * Math.sqrt(2.0) / 2.0};
		}
		double nearest = Double.MAX_VALUE;
		for (int k = 1; k + 1 < points.length; k += 2) {
			double[] last = k + 2 < points.length ? points[k + 2] : points[k + 1];
			double[][] quad = {points[0], points[k], points[k + 1], last};
			if (cubism$addIfNear(walls, quad, camera, reach)) {
				nearest = Math.min(nearest, Math.min(cubism$toTriangle(camera, quad[0], quad[1], quad[2]), cubism$toTriangle(camera, quad[0], quad[2], quad[3])));
			}
		}
		return nearest;
	}

	/** Vanilla's fade: none past the range, full at the border. */
	@Unique
	private static double cubism$fade(double distance, double range) {
		return distance >= range ? 0.0 : Math.clamp(Math.pow(1.0 - distance / range, 4.0), 0.0, 1.0);
	}

	/** The distance from a point to a triangle, from its closest point (Ericson, Real-Time Collision Detection 5.1.5). */
	@Unique
	private static double cubism$toTriangle(Vec3 p, double[] a, double[] b, double[] c) {
		Vec3 va = new Vec3(a[0], a[1], a[2]);
		Vec3 ab = new Vec3(b[0], b[1], b[2]).subtract(va);
		Vec3 ac = new Vec3(c[0], c[1], c[2]).subtract(va);
		Vec3 ap = p.subtract(va);
		double d1 = ab.dot(ap);
		double d2 = ac.dot(ap);
		if (d1 <= 0.0 && d2 <= 0.0) {
			return ap.length();
		}
		Vec3 bp = p.subtract(va.add(ab));
		double d3 = ab.dot(bp);
		double d4 = ac.dot(bp);
		if (d3 >= 0.0 && d4 <= d3) {
			return bp.length();
		}
		double vc = d1 * d4 - d3 * d2;
		if (vc <= 0.0 && d1 >= 0.0 && d3 <= 0.0) {
			double v = d1 / (d1 - d3);
			return ap.subtract(ab.scale(v)).length();
		}
		Vec3 cp = p.subtract(va.add(ac));
		double d5 = ab.dot(cp);
		double d6 = ac.dot(cp);
		if (d6 >= 0.0 && d5 <= d6) {
			return cp.length();
		}
		double vb = d5 * d2 - d1 * d6;
		if (vb <= 0.0 && d2 >= 0.0 && d6 <= 0.0) {
			double w = d2 / (d2 - d6);
			return ap.subtract(ac.scale(w)).length();
		}
		double va2 = d3 * d6 - d5 * d4;
		if (va2 <= 0.0 && d4 - d3 >= 0.0 && d5 - d6 >= 0.0) {
			double w = (d4 - d3) / (d4 - d3 + (d5 - d6));
			return bp.subtract(ac.subtract(ab).scale(w)).length();
		}
		double sum = va2 + vb + vc;
		if (Math.abs(sum) < 1.0E-12) {
			// A side of no length, as the repeated corner of a three-sided part.
			return Math.min(ap.length(), Math.min(bp.length(), cp.length()));
		}
		double v = vb / sum;
		double w = vc / sum;
		return ap.subtract(ab.scale(v)).subtract(ac.scale(w)).length();
	}

	@Unique
	private static boolean cubism$addIfNear(List<double[][]> walls, double[][] corners, Vec3 camera, double reach) {
		double minX = Double.MAX_VALUE;
		double minY = Double.MAX_VALUE;
		double minZ = Double.MAX_VALUE;
		double maxX = -Double.MAX_VALUE;
		double maxY = -Double.MAX_VALUE;
		double maxZ = -Double.MAX_VALUE;
		for (double[] c : corners) {
			minX = Math.min(minX, c[0]);
			minY = Math.min(minY, c[1]);
			minZ = Math.min(minZ, c[2]);
			maxX = Math.max(maxX, c[0]);
			maxY = Math.max(maxY, c[1]);
			maxZ = Math.max(maxZ, c[2]);
		}
		double dx = Math.max(Math.max(minX - camera.x, camera.x - maxX), 0.0);
		double dy = Math.max(Math.max(minY - camera.y, camera.y - maxY), 0.0);
		double dz = Math.max(Math.max(minZ - camera.z, camera.z - maxZ), 0.0);
		if (dx * dx + dy * dy + dz * dz < reach * reach) {
			walls.add(corners);
			return true;
		}
		return false;
	}

	/** A corner of a wall: a point of a line of a face at a height above the center of the cube, in the camera frame. */
	@Unique
	private static double[] cubism$corner(
		SeamLayout layout, int face, int @Nullable [] motion, boolean alongV, double at, double s, double height, double flow, double base
	) {
		double u = alongV ? at : s;
		double v = alongV ? s : at;
		Vec3 p = new Vec3(layout.offsetX(face) + 0.5 + u, layout.centerY + 0.5 + height, 0.5 + v);
		if (motion != null) {
			p = SeamInteraction.move(motion, p);
		}
		return new double[] {p.x, p.y, p.z, (s * flow - base) / 2.0, -height / 2.0};
	}

	@Inject(method = "prepare", at = @At("HEAD"), cancellable = true)
	private void cubism$prepareWalls(WorldBorderRenderState state, Vec3 cameraPos, double renderDistance, double depthFar, CallbackInfo ci) {
		List<double[][]> walls = this.cubism$walls;
		if (walls == null) {
			return;
		}
		ci.cancel();
		this.cubism$quads = 0;
		if (state.alpha <= 0.0 || walls.isEmpty()) {
			return;
		}
		int vertexSize = DefaultVertexFormat.POSITION_TEX.getVertexSize();
		if (this.cubism$buffer == null) {
			this.cubism$buffer = RenderSystem.getDevice().createBuffer(
				() -> "Cubism world border vertex buffer", GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, (long) CUBISM$MAX_QUADS * 4 * vertexSize
			);
		}
		// Vanilla moves the walls by the camera on X and Z from this origin, and by the camera height on Y.
		double originX = Mth.floor(cameraPos.x);
		double originZ = Mth.floor(cameraPos.z);
		int count = Math.min(walls.size(), CUBISM$MAX_QUADS);
		try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(vertexSize * 4 * count)) {
			BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX);
			for (int i = 0; i < count; i++) {
				double[][] wall = walls.get(i);
				for (int k = 0; k < 4; k++) {
					cubism$vertex(builder, wall[k], originX, originZ);
				}
			}
			try (MeshData mesh = builder.buildOrThrow()) {
				RenderSystem.getDevice().createCommandEncoder().writeToBuffer(this.cubism$buffer.slice(), mesh.vertexBuffer());
			}
		}
		this.lastMinX = originX;
		this.lastMinZ = originZ;
		this.cubism$quads = count;
		this.indices.requestIndexCount(6 * this.cubism$quads);
		this.texture = this.textureManager.getTexture(WorldBorderRenderer.FORCEFIELD_LOCATION);
	}

	@Unique
	private static void cubism$vertex(BufferBuilder builder, double[] corner, double originX, double originZ) {
		builder.addVertex((float) (corner[0] - originX), (float) corner[1], (float) (corner[2] - originZ)).setUv((float) corner[3], (float) corner[4]);
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/WorldBorderRenderer;prepareRenderPass(Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lcom/mojang/renderpearl/api/buffers/GpuBuffer;Lnet/minecraft/client/renderer/texture/TextureHandle;)V")
	)
	private void cubism$bindLines(WorldBorderRenderer renderer, RenderPass pass, GpuBufferSlice transforms, GpuBuffer indexBuffer, TextureHandle texture, Operation<Void> original) {
		original.call(renderer, pass, transforms, indexBuffer, texture);
		if (this.cubism$walls != null && this.cubism$buffer != null) {
			pass.setVertexBuffer(0, this.cubism$buffer.slice());
		}
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/WorldBorderRenderer;draw(Ljava/util/List;DDDLcom/mojang/renderpearl/api/buffers/GpuBuffer;Lcom/mojang/renderpearl/api/commands/RenderPass;)V")
	)
	private void cubism$drawLines(
		WorldBorderRenderer renderer, List<?> distances, double renderDistance, double cameraX, double cameraZ, GpuBuffer indexBuffer, RenderPass pass,
		Operation<Void> original
	) {
		if (this.cubism$walls == null) {
			original.call(renderer, distances, renderDistance, cameraX, cameraZ, indexBuffer, pass);
			return;
		}
		if (this.cubism$buffer == null || this.cubism$quads == 0) {
			return;
		}
		pass.pushDebugGroup(() -> "World Border");
		pass.setVertexBuffer(0, this.cubism$buffer.slice());
		pass.setIndexBuffer(indexBuffer, this.indices.type());
		pass.drawMultipleIndexed(List.of(new RenderPass.Draw<WorldBorderRenderer>(0, 6 * this.cubism$quads, 0)), Collections.emptyList(), renderer);
		pass.popDebugGroup();
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void cubism$closeLines(CallbackInfo ci) {
		if (this.cubism$buffer != null) {
			this.cubism$buffer.close();
			this.cubism$buffer = null;
		}
	}
}
