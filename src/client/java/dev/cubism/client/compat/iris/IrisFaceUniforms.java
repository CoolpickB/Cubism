package dev.cubism.client.compat.iris;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.FloatBuffer;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL46C;

/**
 * 光影包通过每帧一个坐标系来读取世界：gbuffer 和阴影的模型视图矩阵以及相机位置。紧挨相机面折叠绘制的面
 * 在其存储坐标系中保留自己的上方，但在相机面的坐标系中它的地面朝向侧面，光影包会把它当作墙来照亮。
 * 当折叠面绘制时，光影包的程序会获得该面的矩阵和相机位置，因此它的地面朝上。视图空间不变，所以太阳、
 * 阴影查找和屏幕位置保持不变。仅在 Iris 存在时加载此类。
 */
public final class IrisFaceUniforms {
	private static final String[] MATRICES = {"gbufferModelView", "gbufferPreviousModelView", "shadowModelView"};
	private static final String[] INVERSES = {"gbufferModelViewInverse", "shadowModelViewInverse"};
	private static final String[] POSITIONS = {"cameraPosition", "previousCameraPosition"};

	/** 正在绘制的面的运动 {@code s_camera = R s_face + t}；不在折叠面中时为 null。 */
	private static int @Nullable [] motion;
	/** 本次绘制中折叠面修改过的每个程序里相机面的值，用于之后还原。 */
	private static final Int2ObjectOpenHashMap<Saved> SAVED = new Int2ObjectOpenHashMap<>();
	/** Iris 最后设置的程序，在管线改变之前一直保持绑定。 */
	private static int lastProgram = -1;

	private IrisFaceUniforms() {}

	public static void beginFace(int[] faceMotion) {
		motion = faceMotion;
		// 后端只在管线改变时才绑定管线，Iris 也只在那时设置其程序。Sodium 先绘制
		// 相机面，而每个面的半透明通道使用同一管线，因此之后的折叠面不会再运行任何设置。
		// 这些值直接写入当前绑定的程序以及迄今为止设置过的每个程序。
		if (lastProgram >= 0) {
			SAVED.computeIfAbsent(lastProgram, Saved::new);
		}
		for (Saved saved : SAVED.values()) {
			saved.apply(faceMotion);
		}
	}

	public static void endFaces() {
		motion = null;
		for (Saved saved : SAVED.values()) {
			saved.restore();
		}
		SAVED.clear();
		lastProgram = -1;
	}

	/** Iris 为每次绘制设置程序，所以这会在 Iris 写入相机面的值之后运行。 */
	public static void onSetup(int program) {
		lastProgram = program;
		int[] m = motion;
		if (m != null) {
			SAVED.computeIfAbsent(program, Saved::new).apply(m);
		}
	}

	private static final class Saved {
		private final int program;
		private final int[] matrixAt = new int[MATRICES.length];
		private final Matrix4f[] matrices = new Matrix4f[MATRICES.length];
		private final int[] inverseAt = new int[INVERSES.length];
		private final Matrix4f[] inverses = new Matrix4f[INVERSES.length];
		private final int normalAt;
		private final @Nullable Matrix3f normalMatrix;
		private final int faceTurnAt;
		private final int[] positionAt = new int[POSITIONS.length];
		private final float[][] positions = new float[POSITIONS.length][3];
		private final FloatBuffer floats = BufferUtils.createFloatBuffer(16);

		Saved(int program) {
			this.program = program;
			for (int i = 0; i < MATRICES.length; i++) {
				this.matrixAt[i] = GL46C.glGetUniformLocation(program, MATRICES[i]);
				this.matrices[i] = this.readMatrix(this.matrixAt[i]);
			}
			for (int i = 0; i < INVERSES.length; i++) {
				this.inverseAt[i] = GL46C.glGetUniformLocation(program, INVERSES[i]);
				this.inverses[i] = this.readMatrix(this.inverseAt[i]);
			}
			this.normalAt = GL46C.glGetUniformLocation(program, "iris_NormalMat");
			if (this.normalAt >= 0) {
				this.floats.clear();
				GL46C.glGetUniformfv(program, this.normalAt, this.floats);
				this.normalMatrix = new Matrix3f().set(this.floats);
			} else {
				this.normalMatrix = null;
			}
			// 经过修补的光影包借助它在相机面的坐标系中布置其体素体积。Iris 将其保持为单位矩阵。
			this.faceTurnAt = GL46C.glGetUniformLocation(program, "cubism_faceTurn");
			for (int i = 0; i < POSITIONS.length; i++) {
				this.positionAt[i] = GL46C.glGetUniformLocation(program, POSITIONS[i]);
				if (this.positionAt[i] >= 0) {
					this.floats.clear();
					GL46C.glGetUniformfv(program, this.positionAt[i], this.floats);
					this.floats.get(0, this.positions[i]);
				}
			}
		}

		private @Nullable Matrix4f readMatrix(int location) {
			if (location < 0) {
				return null;
			}
			this.floats.clear();
			GL46C.glGetUniformfv(this.program, location, this.floats);
			return new Matrix4f().set(this.floats);
		}

		void apply(int[] m) {
			// 旋转的列就是 R 的列，即把该面折叠到相机面的同一个旋转。
			Matrix4f turn = new Matrix4f(m[0], m[3], m[6], 0, m[1], m[4], m[7], 0, m[2], m[5], m[8], 0, 0, 0, 0, 1);
			for (int i = 0; i < MATRICES.length; i++) {
				if (this.matrices[i] != null) {
					this.writeMatrix(this.matrixAt[i], new Matrix4f(this.matrices[i]).mul(turn));
				}
			}
			for (int i = 0; i < INVERSES.length; i++) {
				if (this.inverses[i] != null) {
					this.writeMatrix(this.inverseAt[i], new Matrix4f(turn).transpose().mul(this.inverses[i]));
				}
			}
			if (this.normalMatrix != null) {
				// 程序从相机面取法线矩阵，因为它不读取本次绘制的矩阵。
				this.writeNormal(new Matrix3f(this.normalMatrix).mul(new Matrix3f(turn)));
			}
			if (this.faceTurnAt >= 0) {
				this.writeMatrix3(this.faceTurnAt, new Matrix3f(turn));
			}
			for (int i = 0; i < POSITIONS.length; i++) {
				if (this.positionAt[i] >= 0) {
					float[] p = this.positions[i];
					float x = p[0] - m[9], y = p[1] - m[10], z = p[2] - m[11];
					GL46C.glProgramUniform3f(this.program, this.positionAt[i],
						m[0] * x + m[3] * y + m[6] * z, m[1] * x + m[4] * y + m[7] * z, m[2] * x + m[5] * y + m[8] * z);
				}
			}
		}

		void restore() {
			if (this.normalMatrix != null) {
				this.writeNormal(this.normalMatrix);
			}
			if (this.faceTurnAt >= 0) {
				this.writeMatrix3(this.faceTurnAt, new Matrix3f());
			}
			for (int i = 0; i < MATRICES.length; i++) {
				if (this.matrices[i] != null) {
					this.writeMatrix(this.matrixAt[i], this.matrices[i]);
				}
			}
			for (int i = 0; i < INVERSES.length; i++) {
				if (this.inverses[i] != null) {
					this.writeMatrix(this.inverseAt[i], this.inverses[i]);
				}
			}
			for (int i = 0; i < POSITIONS.length; i++) {
				if (this.positionAt[i] >= 0) {
					float[] p = this.positions[i];
					GL46C.glProgramUniform3f(this.program, this.positionAt[i], p[0], p[1], p[2]);
				}
			}
		}

		private void writeNormal(Matrix3f value) {
			this.writeMatrix3(this.normalAt, value);
		}

		private void writeMatrix3(int location, Matrix3f value) {
			this.floats.clear();
			value.get(this.floats);
			GL46C.glProgramUniformMatrix3fv(this.program, location, false, this.floats);
		}

		private void writeMatrix(int location, Matrix4f value) {
			this.floats.clear();
			value.get(this.floats);
			GL46C.glProgramUniformMatrix4fv(this.program, location, false, this.floats);
		}
	}
}
