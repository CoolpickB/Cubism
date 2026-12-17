package dev.cubism.client.compat.iris;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.irisshaders.iris.pipeline.transform.ShaderResourceLayout;
import net.irisshaders.iris.uniforms.buffer.FrameUniforms;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * From Iris 1.12.4 a program of the pack can read the frame values from one buffer per frame, which no uniform call
 * reaches. While a folded face draws, such a program gets a copy of that buffer with the values of the face, turned
 * as {@link IrisFaceUniforms} turns the loose ones. Only load this class with Iris 1.12 or later.
 */
public final class IrisFaceFrame {
	/** The usage that Iris gives its own frame buffer. */
	private static final int USAGE = 136;

	private static final ArrayDeque<Made> BUFFERS = new ArrayDeque<>();
	private static final List<int[]> MOTIONS = new ArrayList<>();
	private static final List<float[]> REGIONS = new ArrayList<>();
	private static final List<GpuBufferSlice> SLICES = new ArrayList<>();
	private static FrameUniforms frame;
	private static int revision = -1;
	private static ByteBuffer copy;

	private IrisFaceFrame() {}

	private record Made(GpuBuffer buffer, long made) {}

	public static GpuBufferSlice slice(FrameUniforms frameUniforms, GpuBufferSlice original) {
		int[] m = IrisFaceUniforms.motion();
		if (m == null) {
			return original;
		}
		if (frameUniforms != frame || frameUniforms.revision() != revision) {
			frame = frameUniforms;
			revision = frameUniforms.revision();
			MOTIONS.clear();
			REGIONS.clear();
			SLICES.clear();
		}
		float[] region = IrisFaceUniforms.region().clone();
		// The faces of Sodium and of DH share their motions, and only DH has a region.
		for (int i = 0; i < MOTIONS.size(); i++) {
			if (MOTIONS.get(i) == m && Arrays.equals(REGIONS.get(i), region)) {
				return SLICES.get(i);
			}
		}
		ByteBuffer source = frameUniforms.data();
		int size = source.remaining();
		if (copy == null || copy.capacity() < size) {
			MemoryUtil.memFree(copy);
			copy = MemoryUtil.memAlloc(size);
		}
		ByteBuffer data = copy.clear().limit(size);
		MemoryUtil.memCopy(MemoryUtil.memAddress(source), MemoryUtil.memAddress(data), size);
		turn(frameUniforms.getLayout().uniforms(), data, m);
		ShaderResourceLayout.Uniform regionAt = frameUniforms.getLayout().uniforms().get("cubism_dhRegion");
		ShaderResourceLayout.Uniform dhCameraAt = frameUniforms.getLayout().uniforms().get("cubism_dhCamera");
		for (int i = 0; i < 4; i++) {
			if (regionAt != null) {
				data.putFloat(regionAt.offset() + i * 4, region[i]);
			}
			if (dhCameraAt != null) {
				data.putFloat(dhCameraAt.offset() + i * 4, region[4 + i]);
			}
		}

		// Sodium binds the program inside its render pass, where no buffer can be written, so each face frame is a new
		// buffer made with its data. The GPU may still read one for a few frames, so it closes after a second.
		long now = System.nanoTime();
		while (!BUFFERS.isEmpty() && now - BUFFERS.peekFirst().made > 1_000_000_000L) {
			BUFFERS.pollFirst().buffer.close();
		}
		GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "Cubism face frame", USAGE, data);
		BUFFERS.addLast(new Made(buffer, now));
		GpuBufferSlice slice = buffer.slice();
		MOTIONS.add(m);
		REGIONS.add(region);
		SLICES.add(slice);
		return slice;
	}

	private static void turn(Map<String, ShaderResourceLayout.Uniform> uniforms, ByteBuffer data, int[] m) {
		Matrix4f turn = new Matrix4f(m[0], m[3], m[6], 0, m[1], m[4], m[7], 0, m[2], m[5], m[8], 0, 0, 0, 0, 1);
		for (String name : IrisFaceUniforms.MATRICES) {
			ShaderResourceLayout.Uniform uniform = uniforms.get(name);
			if (uniform != null) {
				new Matrix4f().set(uniform.offset(), data).mul(turn).get(uniform.offset(), data);
			}
		}
		for (String name : IrisFaceUniforms.INVERSES) {
			ShaderResourceLayout.Uniform uniform = uniforms.get(name);
			if (uniform != null) {
				new Matrix4f(turn).transpose().mul(new Matrix4f().set(uniform.offset(), data)).get(uniform.offset(), data);
			}
		}
		ShaderResourceLayout.Uniform normal = uniforms.get("iris_NormalMat");
		if (normal != null) {
			putMatrix3(data, normal.offset(), getMatrix3(data, normal.offset()).mul(new Matrix3f(turn)));
		}
		ShaderResourceLayout.Uniform faceTurn = uniforms.get("cubism_faceTurn");
		if (faceTurn != null) {
			putMatrix3(data, faceTurn.offset(), new Matrix3f(turn));
		}
		for (String name : IrisFaceUniforms.POSITIONS) {
			ShaderResourceLayout.Uniform uniform = uniforms.get(name);
			if (uniform != null) {
				int at = uniform.offset();
				float x = data.getFloat(at) - m[9], y = data.getFloat(at + 4) - m[10], z = data.getFloat(at + 8) - m[11];
				data.putFloat(at, m[0] * x + m[3] * y + m[6] * z);
				data.putFloat(at + 4, m[1] * x + m[4] * y + m[7] * z);
				data.putFloat(at + 8, m[2] * x + m[5] * y + m[8] * z);
			}
		}
	}

	// In a uniform buffer each column of a 3 by 3 matrix takes the room of four floats.
	private static Matrix3f getMatrix3(ByteBuffer data, int at) {
		Matrix3f matrix = new Matrix3f();
		for (int column = 0; column < 3; column++) {
			for (int row = 0; row < 3; row++) {
				matrix.set(column, row, data.getFloat(at + column * 16 + row * 4));
			}
		}
		return matrix;
	}

	private static void putMatrix3(ByteBuffer data, int at, Matrix3f matrix) {
		for (int column = 0; column < 3; column++) {
			for (int row = 0; row < 3; row++) {
				data.putFloat(at + column * 16 + row * 4, matrix.get(column, row));
			}
		}
	}
}
