package dev.cubism.client.mixin.player;

import dev.cubism.client.compat.BarrelRoll;
import dev.cubism.client.CubeFlight;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.seam.SeamContact;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.debug.LoadTrace;
import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 越过接缝的实体会移到另一个面区域，其视角随面运动转动。镜头随后从旧视角开始（经该运动带过来），
 * 在 {@link #SMOOTH_TICKS} 刻内绕实体中心转到新视角。
 *
 * <p>飞行时，镜头在 {@link CubeFlight} 的空中坐标系中直立，该坐标系越过棱时会倾斜。越过时该坐标系
 * 随面运动转动，因此接缝转动接近于零。
 *
 * <p>在地面上靠近棱时，镜头同样在空中坐标系中直立，因此圆角棱看起来是水平的，在接缝上最多 45 度。该转动
 * 是绕视线的翻滚，视点沿空中坐标系的上方放置。
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
	@Unique private static final float SMOOTH_TICKS = 8.0F;
	/** 自由坐标系结束时缓动转半圈所需的刻数。 */
	@Unique private static final float FREE_END_TICKS_PER_TURN = 20.0F;
	/** 在 Do a Barrel Roll 模组让玩家翻滚时越过棱，会留下更大的屏幕转动，它缓动得更慢，使倾侧不会骤然弹回。 */
	@Unique private static final float ROLL_SMOOTH_TICKS = 20.0F;
	@Unique private float cubism$smoothTicks = SMOOTH_TICKS;
	/** 越过接缝时，实体距面运动所放置位置的偏差小于此值（以方块计）。 */
	@Unique private static final double SEAM_TURN_MAX_JUMP = 8.0;

	@Shadow @Final private static Vector3fc FORWARDS;
	@Shadow @Final private static Vector3fc UP;
	@Shadow @Final private static Vector3fc LEFT;

	@Shadow private Entity entity;
	@Shadow private float eyeHeight;
	@Shadow private float eyeHeightOld;
	@Shadow @Final private Quaternionf rotation;
	@Shadow @Final private Vector3f forwards;
	@Shadow @Final private Vector3f up;
	@Shadow @Final private Vector3f left;
	@Shadow private int matrixPropertiesDirty;

	@Shadow protected abstract void setPosition(double x, double y, double z);

	/**
	 * 探针为天空颜色、太阳角度和光照贴图提供其采样点的当地时间。它采样立方体天空所读取的点，否则光影包会在棱附近
	 * 混合两个当地时间。
	 */
	@ModifyArg(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/attribute/EnvironmentAttributeProbe;tick(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/phys/Vec3;)V"), index = 1)
	private Vec3 cubism$probeAtTimeFocus(Vec3 position) {
		SeamLayout layout = SeamLayout.of(this.entity.level());
		return layout == null ? position : layout.ownerStorage(CubeFlight.timeFocus(this.entity, 1.0F));
	}

	/** 光照贴图提取器读取镜头的探针。对于某个面的光照贴图，它取得该面的探针。 */
	@Inject(method = "attributeProbe", at = @At("RETURN"), cancellable = true)
	private void cubism$faceProbe(CallbackInfoReturnable<net.minecraft.world.attribute.EnvironmentAttributeProbe> cir) {
		var probe = dev.cubism.client.render.FaceLightmaps.probeOverride();
		if (probe != null) {
			cir.setReturnValue(probe);
		}
	}

	@Unique private Entity cubism$lastEntity;
	@Unique private final Quaternionf cubism$correction = new Quaternionf();
	@Unique private float cubism$flipTime;
	@Unique private final Quaternionf cubism$frameRotation = new Quaternionf();
	/** 不含转入空中坐标系及倾斜的坐标系旋转，这两者使视角翻滚但不移动视点。 */
	@Unique private final Quaternionf cubism$eyeFrame = new Quaternionf();
	/** 在接缝转动期间让视点绕实体中心转动。它随修正一起缓动到单位旋转。 */
	@Unique private final Quaternionf cubism$eyeCorrection = new Quaternionf();
	@Unique private int cubism$lastFace = -1;
	@Unique private Vec3 cubism$lastPosition = Vec3.ZERO;
	/** 本帧及上一帧中 {@link CubeFlight#viewFrame} 的视图坐标系。视点沿其放置。 */
	@Unique private Quaternionf cubism$view = new Quaternionf();
	@Unique private Quaternionf cubism$lastView = new Quaternionf();
	@Unique private Quaternionf cubism$viewBefore = new Quaternionf();
	/** 上上帧的镜头旋转，以及这两帧的时间，用于计算镜头的转动速率。 */
	@Unique private final Quaternionf cubism$rotationBefore = new Quaternionf();
	@Unique private float cubism$timeBefore;
	@Unique private float cubism$lastTime;
	/**
	 * 显示的视点距原版视点的距离，以方块计。墙壁靠近时立即移入，并以每刻 {@link #EYE_EASE_OUT} 个方块的速度移出。
	 * 被破坏的方块立即失去碰撞，但其区块网格要过几帧才重建，因此跳入空隙的视点会透过旧的面看过去。
	 */
	@Unique private double cubism$eyeReach = Double.MAX_VALUE;
	@Unique private float cubism$eyeReachTime;
	/** 上一个视点是否位于坐标系期望的位置，而未被墙壁或缓动拖住。 */
	@Unique private boolean cubism$eyeFull = true;
	@Unique private static final double EYE_EASE_OUT = 0.15;

	@Inject(method = "alignWithEntity", at = @At("HEAD"))
	private void cubism$updateFrameRotation(float partialTicks, CallbackInfo ci) {
		float now = this.entity.tickCount + partialTicks;
		this.cubism$viewBefore = this.cubism$lastView;
		this.cubism$lastView = this.cubism$view;
		this.cubism$view = CubeFlight.viewFrame(this.entity, partialTicks);
		Quaternionf airTurn = this.cubism$airTurn(partialTicks);
		if (this.entity != this.cubism$lastEntity) {
			this.cubism$lastEntity = this.entity;
			this.cubism$correction.identity();
			this.cubism$eyeCorrection.identity();
			this.cubism$lastFace = -1;
			this.cubism$lastView = this.cubism$view;
			this.cubism$viewBefore = this.cubism$view;
		}
		this.cubism$turnAcrossSeam(partialTicks, now, airTurn);
		// 自由飞行在从太空返回时、越过的那一帧结束。越过本身已经从
		// 越过接缝带过来的上一视角开始缓动。上一旋转本身处于旧面的坐标系中，从它开始
		// 镜头转了半圈。
		if (this.entity instanceof LocalPlayer && CubeFlight.takeFreeEnded() && this.cubism$flipTime != now) {
			this.cubism$easeFrom(this.rotation, partialTicks, now, airTurn);
		}
		this.cubism$rotationBefore.set(this.rotation);
		this.cubism$timeBefore = this.cubism$lastTime;
		this.cubism$lastTime = now;
		this.cubism$frameRotation.set(this.cubism$smoothedCorrection(now).mul(airTurn));
		this.cubism$eyeFrame.set(this.cubism$smoothedCorrection(now));
		SeamClient.lightFrame.set(this.cubism$smoothedCorrection(now).mul(this.cubism$view).mul(cubism$lightTwist(this.entity, this.cubism$view, partialTicks)));
	}

	@Unique
	private static Quaternionf cubism$view(float yRot, float xRot) {
		return new Quaternionf().rotationYXZ((float) Math.PI - yRot * Mth.DEG_TO_RAD, -xRot * Mth.DEG_TO_RAD, 0.0F);
	}

	/**
	 * 从原版视角到在空中坐标系中直立的视角的转动。两者朝向相同，因此这是一次绕视线的翻滚。
	 */
	@Unique
	private Quaternionf cubism$airTurn(float partialTicks) {
		Quaternionf air = this.cubism$view;
		// 保留的屏幕上方在刻内视角倾斜之前的各帧中同样有效。接近正
		// 下方、被第一次倾斜越过的视线，其偏航角与上一个相差半圈，原版的偏航角
		// 曾让屏幕在两者之间旋转。
		Quaternionf now = this.entity instanceof LocalPlayer ? CubeFlight.viewFrame(this.entity, 1.0F) : air;
		float glideRoll = this.entity instanceof LocalPlayer player ? CubeFlight.glideRoll(partialTicks) + CubeFlight.steadfastWobble(player, partialTicks) : 0.0F;
		float yRot = this.entity.getViewYRot(partialTicks);
		float xRot = this.entity.getViewXRot(partialTicks);
		if (Math.abs(air.x) < 1.0E-6F && Math.abs(air.y) < 1.0E-6F && Math.abs(air.z) < 1.0E-6F
			&& Math.abs(now.x) < 1.0E-6F && Math.abs(now.y) < 1.0E-6F && Math.abs(now.z) < 1.0E-6F) {
			return new Quaternionf().rotationAxis(glideRoll, CubeFlight.look(yRot, xRot));
		}
		if (this.entity instanceof LocalPlayer player) {
			// 原版在两刻之间混合面坐标系的偏航角和俯仰角。越过棱时，该坐标系中的视线
			// 转得很快，并经过接近正上方或正下方的位置，那里偏航角会摆动，混合后的视线就偏离了每刻内的
			// 直线转动：一种随速度增大的晃动。现改为在视图坐标系中混合视线，并
			// 随此刻的坐标系转动。从原版视线到它的转动在翻滚之前进行。
			Vector3f vanillaLook = CubeFlight.look(yRot, xRot);
			Vector3f look = this.cubism$lookInFrame(player, partialTicks);
			Quaternionf toLook = new Quaternionf().rotationTo(vanillaLook, look);
			// 绕视线的翻滚，把原版的上方转到屏幕保留的上方。
			Vector3f shown = toLook.transform(CubeFlight.vanillaScreenUp(yRot, xRot));
			Vector3f wanted = CubeFlight.screenUp(player, partialTicks);
			wanted.fma(-wanted.dot(look), look);
			if (wanted.lengthSquared() < 1.0E-8F) {
				return toLook;
			}
			float angle = (float) Math.atan2(new Vector3f(shown).cross(wanted).dot(look), shown.dot(wanted.normalize()));
			return new Quaternionf().rotationAxis(angle + glideRoll, look).mul(toLook);
		}
		float[] angles = CubeFlight.anglesIn(air, yRot, xRot);
		return new Quaternionf(air).mul(cubism$view(angles[0], angles[1])).mul(cubism$view(yRot, xRot).conjugate());
	}

	/** 最近两刻的视线，各自处于其刻的视图坐标系中，混合后再按当前视图坐标系转动。 */
	@Unique
	private Vector3f cubism$lookInFrame(LocalPlayer player, float partialTicks) {
		Vector3f before = CubeFlight.viewFrame(player, 0.0F).conjugate().transform(CubeFlight.look(player.yRotO, player.xRotO));
		Vector3f after = CubeFlight.viewFrame(player, 1.0F).conjugate().transform(CubeFlight.look(player.getYRot(), player.getXRot()));
		Quaternionf turn = new Quaternionf().slerp(new Quaternionf().rotationTo(before, after), partialTicks);
		return this.cubism$view.transform(turn.transform(before)).normalize();
	}

	/**
	 * 当实体在面运动放置其上一位置之处移到另一个面区域时，开始接缝转动。用命令传送也会改变区域，
	 * 但落在别处，不会获得转动。
	 */
	/** 视角越过棱转动时，镜头的光照绕其上方转动，参见 {@link SeamRenderer#lightTwist}。 */
	@Unique
	private static Quaternionf cubism$lightTwist(Entity entity, Quaternionf view, float partialTicks) {
		SeamLayout layout = SeamLayout.of(entity.level());
		Vec3 position = entity.getPosition(partialTicks);
		int region = layout == null ? -1 : SeamInteraction.regionFace(layout, position.x, position.z);
		return SeamRenderer.lightTwist(layout, region, view.transform(new Vector3f(0.0F, 1.0F, 0.0F)));
	}

	@Unique
	private void cubism$turnAcrossSeam(float partialTicks, float now, Quaternionf airTurn) {
		SeamLayout layout = SeamLayout.of(this.entity.level());
		Vec3 position = this.entity.getPosition(partialTicks);
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, position.x, position.z);
		if (face >= 0 && this.cubism$lastFace >= 0 && face != this.cubism$lastFace && this.entity instanceof LocalPlayer player
			&& player.level() instanceof ClientLevel level) {
			// 旧面的区块留在原版存储中，直到服务器移动区块中心，即几刻
			// 之后。视距较大时，新面的原版视野范围会延伸到旧区域中，而
			// 原版曾在那里绘制未转动的旧地形，漂浮在空中。现在中心在本帧之前移动。
			level.getChunkSource().updateViewCenter(SectionPos.blockToSectionCoord(player.getX()), SectionPos.blockToSectionCoord(player.getZ()));
		}
		if (face >= 0 && this.cubism$lastFace >= 0 && face != this.cubism$lastFace) {
			LoadTrace.event(String.format("client: face %d -> %d at %.1f %.1f %.1f", this.cubism$lastFace, face, position.x, position.y, position.z));
			int[] m = layout.motion(this.cubism$lastFace, face);
			Vec3 last = this.cubism$lastPosition;
			Vec3 carried = new Vec3(
				m[0] * last.x + m[1] * last.y + m[2] * last.z + m[9],
				m[3] * last.x + m[4] * last.y + m[5] * last.z + m[10],
				m[6] * last.x + m[7] * last.y + m[8] * last.z + m[11]
			);
			if (carried.distanceToSqr(position) < SEAM_TURN_MAX_JUMP * SEAM_TURN_MAX_JUMP) {
				Quaternionf motion = SeamRenderer.motionRotation(m);
				// 镜头旋转仍保持上一帧的状态，包括正在进行的转动。修正从
				// 镜头按其上次速率到现在已转到的位置开始。若从上一帧本身开始，视角会在
				// 本帧静止然后追上，视角越过棱转动时会出现明显的卡顿。
				Quaternionf shown = new Quaternionf(motion).mul(this.cubism$continued(this.rotation, this.cubism$rotationBefore, now));
				float yRot = this.entity.getViewYRot(partialTicks);
				float xRot = this.entity.getViewXRot(partialTicks);
				// 原版的前视视角会回看实体，上一旋转保持的就是该视角。
				boolean mirrored = Minecraft.getInstance().options.getCameraType().isMirrored();
				// 镜头保持 Do a Barrel Roll 模组的翻滚，越过时保留它。修正只缓动面转动。
				float roll = BarrelRoll.rolling(this.entity) ? BarrelRoll.roll(this.entity) : 0.0F;
				Quaternionf view = new Quaternionf(airTurn).mul(mirrored ? CubeFlight.rolledView(yRot + 180.0F, -xRot, roll) : CubeFlight.rolledView(yRot, xRot, roll));
				this.cubism$correction.set(shown.mul(view.conjugate()));
				CubeFlight.traceLine(String.format(java.util.Locale.ROOT, "  seam correction=%.2f deg", Math.toDegrees(this.cubism$correction.angle())));
				// 视点沿空中坐标系放置。修正让它保持在运动带动上一视点所到之处。这是
				// 两个上方之间最短的转动：两个坐标系来自不同的存储轴，并且还相差一个
				// 绕上方的扭转，越过时这不会移动视点，但缓动到一半时会把视点甩到一旁 15 度。
				// 上一上方也按其上次速率继续转动，与镜头旋转一样，否则视点会静止一帧。
				Quaternionf lastView = this.cubism$continued(this.cubism$lastView, this.cubism$viewBefore, now);
				Vector3f lastUp = motion.mul(this.cubism$smoothed(this.cubism$eyeCorrection, now)).mul(lastView).transform(new Vector3f(UP));
				Vector3f nowUp = this.cubism$view.transform(new Vector3f(UP));
				this.cubism$eyeCorrection.rotationTo(nowUp, lastUp);
				this.cubism$flipTime = now;
				this.cubism$smoothTicks = roll != 0.0F ? ROLL_SMOOTH_TICKS : SMOOTH_TICKS;
			}
		}
		this.cubism$lastFace = face;
		this.cubism$lastPosition = position;
	}

	/**
	 * 让镜头从曾显示过的某个旋转缓动到当前旋转，如越过棱时那样。飞行的自由坐标系在一刻内结束，
	 * 而牵引的视图坐标系可能使屏幕相对它上下颠倒。
	 */
	@Unique
	private void cubism$easeFrom(Quaternionf shown, float partialTicks, float now, Quaternionf airTurn) {
		float yRot = this.entity.getViewYRot(partialTicks);
		float xRot = this.entity.getViewXRot(partialTicks);
		boolean mirrored = Minecraft.getInstance().options.getCameraType().isMirrored();
		Quaternionf view = new Quaternionf(airTurn).mul(mirrored ? CubeFlight.rolledView(yRot + 180.0F, -xRot, 0.0F) : CubeFlight.rolledView(yRot, xRot, 0.0F));
		this.cubism$correction.set(new Quaternionf(shown).mul(view.conjugate()).normalize());
		this.cubism$eyeCorrection.identity();
		this.cubism$flipTime = now;
		// 大的转动耗时更长：8 刻内转半圈会让屏幕打转。
		float angle = 2.0F * (float) Math.acos(Math.min(Math.abs(this.cubism$correction.w), 1.0F));
		this.cubism$smoothTicks = Math.max(SMOOTH_TICKS, FREE_END_TICKS_PER_TURN * angle / (float) Math.PI);
	}

	/** 上一帧的某个旋转，按其自前一帧以来的速率继续转到给定时间。 */
	@Unique
	private Quaternionf cubism$continued(Quaternionf lastRotation, Quaternionf rotationBefore, float now) {
		Quaternionf last = new Quaternionf(lastRotation);
		float span = this.cubism$lastTime - this.cubism$timeBefore;
		float ahead = now - this.cubism$lastTime;
		if (span <= 1.0E-4F || span > 1.0F || ahead <= 0.0F) {
			return last;
		}
		Quaternionf delta = new Quaternionf(lastRotation).mul(new Quaternionf(rotationBefore).conjugate()).normalize();
		// 两帧之间没有转动时，舍入误差可能让 |w| 略大于 1，JOML 随后会给出 NaN 轴。NaN
		// 修正永远不会缓动消失，镜头在下次越过之前什么都不绘制。
		if (Math.abs(delta.w) >= 1.0F - 1.0E-6F) {
			return last;
		}
		AxisAngle4f turn = new AxisAngle4f(delta);
		float angle = turn.angle > (float) Math.PI ? turn.angle - 2.0F * (float) Math.PI : turn.angle;
		return new Quaternionf().rotationAxis(angle * Math.min(ahead / span, 3.0F), turn.x, turn.y, turn.z).mul(last);
	}

	@Unique
	private Quaternionf cubism$smoothedCorrection(float now) {
		return this.cubism$smoothed(this.cubism$correction, now);
	}

	@Unique
	private Quaternionf cubism$smoothed(Quaternionf correction, float now) {
		float t = Mth.clamp((now - this.cubism$flipTime) / this.cubism$smoothTicks, 0.0F, 1.0F);
		float eased = t * t * (3.0F - 2.0F * t);
		return new Quaternionf(correction).slerp(new Quaternionf(), eased);
	}

	@Unique
	private boolean cubism$isTurned() {
		Quaternionf q = this.cubism$frameRotation;
		return Math.abs(q.x) > 1.0E-6F || Math.abs(q.y) > 1.0E-6F || Math.abs(q.z) > 1.0E-6F;
	}

	@Inject(method = "setRotation", at = @At("TAIL"))
	private void cubism$applyFrameRotation(float yRot, float xRot, CallbackInfo ci) {
		if (this.cubism$isTurned()) {
			this.rotation.premul(this.cubism$frameRotation);
			FORWARDS.rotate(this.rotation, this.forwards);
			UP.rotate(this.rotation, this.up);
			LEFT.rotate(this.rotation, this.left);
			this.matrixPropertiesDirty |= 3;
		}
	}

	@Inject(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V", shift = At.Shift.AFTER))
	private void cubism$placeEyeInFrame(float partialTicks, CallbackInfo ci) {
		Vec3 feet = this.entity.getPosition(partialTicks);
		Vec3 seat = this.entity instanceof LocalPlayer player ? CubeFlight.seatShift(player, partialTicks) : null;
		this.cubism$placeEye(partialTicks, seat == null ? feet : feet.add(seat));
	}

	/**
	 * 原版会把实验性物理中矿车乘客的镜头放在矿车缓动经过的位置，视点笔直向上。越过棱时，视点因此偏离曲线的上方：
	 * 矿车移动时视角向一侧偏移；对于静止的矿车，每次服务器更新后也会偏移三刻。
	 */
	@WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(Lnet/minecraft/world/phys/Vec3;)V"))
	private void cubism$placeCartEyeInFrame(Camera camera, Vec3 position, Operation<Void> original, float partialTicks) {
		original.call(camera, position);
		this.cubism$placeEye(partialTicks, position.subtract(0.0, Mth.lerp(partialTicks, this.eyeHeightOld, this.eyeHeight), 0.0));
	}

	/**
	 * 视点处于实心方块中的旁观者在绘制时不做遮挡剔除，能透过岩石看到洞穴。越过对角线后，镜头所在面的存储是空气，
	 * 那里的岩石属于下一个面，因此在距棱一两个方块内剔除会重新开启，远处的洞穴随之消失。
	 */
	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState cubism$eyeBlockAcrossSeam(Level level, BlockPos pos, Operation<BlockState> original) {
		return SeamContact.touched(level, pos, original.call(level, pos));
	}

	/** 沿实体坐标系的上方放置脚位于 {@code feet} 的实体的视点。 */
	@Unique
	private void cubism$placeEye(float partialTicks, Vec3 feet) {
		Quaternionf eyeTurn = this.cubism$smoothed(this.cubism$eyeCorrection, this.entity.tickCount + partialTicks).mul(this.cubism$view);
		if (Math.abs(eyeTurn.x) > 1.0E-6F || Math.abs(eyeTurn.y) > 1.0E-6F || Math.abs(eyeTurn.z) > 1.0E-6F) {
			float halfHeight = this.entity.getBbHeight() / 2.0F;
			float eyeHeight = Mth.lerp(partialTicks, this.eyeHeightOld, this.eyeHeight);
			Vector3f eye = eyeTurn.transform(new Vector3f(0.0F, eyeHeight - halfHeight, 0.0F));
			Vec3 position = feet;
			Vec3 vanillaEye = position.add(0.0, eyeHeight, 0.0);
			Vec3 wantedEye = position.add(eye.x, halfHeight + eye.y, eye.z);
			float now = this.entity.tickCount + partialTicks;
			Vec3 clear = wantedEye;
			double reach = clear.distanceTo(vanillaEye);
			if (this.entity.isSpectator()) {
				this.cubism$eyeReach = Double.MAX_VALUE;
			} else {
				clear = SeamCrossing.clearEye(this.entity, vanillaEye, wantedEye);
				reach = clear.distanceTo(vanillaEye);
				double eased = this.cubism$eyeReach + EYE_EASE_OUT * Math.max(0.0F, now - this.cubism$eyeReachTime);
				// 距离从原版视点起算，越过时它被移到新坐标系：越过棱的乘客
				// 一下子从 0.3 变为 0.75 个方块，缓动会把视点拖后 0.4 个方块达两刻。
				// 自由放置的视点保持在面运动带动它所到之处，这正是期望的视点。
				if (this.cubism$flipTime > this.cubism$eyeReachTime && this.cubism$eyeFull) {
					eased = Double.MAX_VALUE;
				}
				this.cubism$eyeReachTime = now;
				double full = reach;
				if (eased < reach) {
					clear = vanillaEye.add(clear.subtract(vanillaEye).scale(eased / reach));
					reach = eased;
				}
				this.cubism$eyeReach = reach;
				this.cubism$eyeFull = reach >= full - 1.0E-4 && clear.distanceToSqr(wantedEye) < 1.0E-8;
			}
			this.setPosition(clear.x, clear.y, clear.z);
			Vec3 wanted = position.add(eye.x, halfHeight + eye.y, eye.z);
			CubeFlight.traceLine(String.format(java.util.Locale.ROOT,
				"  frame=%.3f wanted=%.3f %.3f %.3f shown=%.3f %.3f %.3f reach=%.3f of %.3f fwd=%.3f %.3f %.3f up=%.3f %.3f %.3f",
				now, wanted.x, wanted.y, wanted.z, clear.x, clear.y, clear.z, reach, wanted.distanceTo(vanillaEye),
				this.forwards.x, this.forwards.y, this.forwards.z, this.up.x, this.up.y, this.up.z));
			return;
		}
		Quaternionf eyeFrame = this.cubism$eyeFrame;
		if (Math.abs(eyeFrame.x) < 1.0E-6F && Math.abs(eyeFrame.y) < 1.0E-6F && Math.abs(eyeFrame.z) < 1.0E-6F) {
			return;
		}
		Vector3f eye = new Vector3f(0.0F, Mth.lerp(partialTicks, this.eyeHeightOld, this.eyeHeight), 0.0F);
		eyeFrame.transform(eye);
		this.setPosition(feet.x + eye.x, feet.y + eye.y, feet.z + eye.z);
	}
}
